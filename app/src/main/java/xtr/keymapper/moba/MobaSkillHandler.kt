package xtr.keymapper.moba

import android.os.Handler
import android.os.SystemClock
import xtr.keymapper.keymap.KeymapProfile
import xtr.keymapper.keymap.element.MobaSkill
import xtr.keymapper.server.IInputInterface
import xtr.keymapper.server.InputService
import xtr.keymapper.server.event.KeyEventHandler.KeyEvent
import xtr.keymapper.server.pid.PidProvider
import kotlin.math.hypot

class MobaSkillHandler(private val profile: KeymapProfile) {

    data class SkillConfig(
        val keyCode: String,
        val centerX: Float,
        val centerY: Float,
        val radius: Float,
        val sensitivity: Float = 1.0f,
        val castMode: Int = MobaSkill.CAST_MODE_INDICATOR
    )

    private val skills: Map<String, SkillConfig>
    private val lock = Any()

    private var activeSkill: SkillConfig? = null
    private var activePid: Int = -1
    private var castSequence: Long = 0L
    private var skillDownAtMs: Long = 0L
    private var lastAimX: Float = 0f
    private var lastAimY: Float = 0f
    private var lastInjectedX: Float = Float.NaN
    private var lastInjectedY: Float = Float.NaN
    private var lastInjectAtMs: Long = 0L
    private var overCancel: Boolean = false
    private var cancelEnteredAtMs: Long = 0L
    private var pendingAutoRelease: Boolean = false
    private var lastHandler: Handler? = null

    init {
        val map = mutableMapOf<String, SkillConfig>()

        for (ms in profile.mobaSkills) {
            val fullCode = if (ms.code.startsWith("KEY_")) ms.code else "KEY_${ms.code}"
            map[fullCode] = SkillConfig(
                keyCode = fullCode,
                centerX = ms.x,
                centerY = ms.y,
                radius = ms.radius.coerceAtLeast(40f),
                sensitivity = ms.sensitivity.coerceIn(0.4f, 5.0f),
                castMode = MobaSkill.normalizeCastMode(ms.castMode)
            )
        }

        for (sk in profile.swipeKeys) {
            val c1 = sk.key1.code?.trim().orEmpty()
            val c2 = sk.key2.code?.trim().orEmpty()
            if (c1.isNotEmpty() && (c2.isEmpty() || c1 == c2)) {
                val fullCode = if (c1.startsWith("KEY_")) c1 else "KEY_$c1"
                if (!map.containsKey(fullCode)) {
                    val radius = hypot(sk.key2.x - sk.key1.x, sk.key2.y - sk.key1.y).coerceAtLeast(45f)
                    map[fullCode] = SkillConfig(fullCode, sk.key1.x, sk.key1.y, radius, 1.0f)
                }
            }
        }

        if (profile.mouseWalk != null) {
            val defaultSkillKeys = setOf("Q", "W", "E", "R", "D", "F")
            for (k in profile.keys) {
                val raw = k.code?.trim().orEmpty()
                val shortCode = raw.removePrefix("KEY_")
                if (shortCode in defaultSkillKeys) {
                    val fullCode = "KEY_$shortCode"
                    if (!map.containsKey(fullCode)) {
                        map[fullCode] = SkillConfig(fullCode, k.x + k.offset, k.y + k.offset, 135f, 1.0f)
                    }
                }
            }
        }

        skills = map
    }

    fun isSkillActive(): Boolean = synchronized(lock) { activeSkill != null }

    private fun getCancelZone(screenW: Int, screenH: Int): Triple<Float, Float, Float> {
        val custom = profile.mobaCancel
        if (custom != null) {
            return Triple(custom.x, custom.y, custom.radius.coerceAtLeast(55f))
        }
        val w = if (screenW > 0) screenW.toFloat() else 1920f
        val h = if (screenH > 0) screenH.toFloat() else 1080f
        return Triple(w * 0.875f, h * 0.215f, 95f)
    }

    private fun isCursorOverCancelX(mouseX: Int, mouseY: Int, screenW: Int, screenH: Int): Boolean {
        val (cx, cy, r) = getCancelZone(screenW, screenH)
        return hypot(mouseX - cx, mouseY - cy) <= r
    }

    private fun computeAimPoint(
        skill: SkillConfig,
        mouseX: Int,
        mouseY: Int,
        screenW: Int,
        screenH: Int
    ): Pair<Float, Float> {
        val h = if (screenH > 0) screenH.toFloat() else 1080f
        val heroX = MobaGeometry.heroCenterX(screenWidth = screenW)
        val heroY = MobaGeometry.heroCenterY(screenHeight = screenH)
        val dx = mouseX - heroX
        val dy = mouseY - heroY
        val dist = hypot(dx, dy)

        // Ban kinh vuot toi da tren nut chieu (~142px giup vung dat chieu AoE khong bi day vuot qua chuot)
        val fullSwipeRadius = maxOf(skill.radius * 2.25f, 142f)

        if (dist < 6f) {
            return Pair(skill.centerX, skill.centerY - 12f)
        }

        // Can tam 1:1 theo phoi canh mat dat 2.5D cua Lien Quan Mobile
        val maxCastScreenX = (h * MobaGeometry.CAST_SCREEN_X_RATIO) / skill.sensitivity
        val maxCastScreenY = (h * MobaGeometry.CAST_SCREEN_Y_RATIO) / skill.sensitivity
        val ratio = hypot(dx / maxCastScreenX, dy / maxCastScreenY).coerceIn(0.03f, 1.0f)
        val aimDist = fullSwipeRadius * ratio

        val aimX = skill.centerX + (dx / dist) * aimDist
        val aimY = skill.centerY + (dy / dist) * aimDist
        return Pair(aimX, aimY)
    }

    private fun injectMoveLocked(service: IInputInterface, x: Float, y: Float, pid: Int, nowMs: Long) {
        lastInjectedX = x
        lastInjectedY = y
        lastInjectAtMs = nowMs
        service.injectEvent(x, y, InputService.MOVE, pid)
    }

    private fun clearActiveStateLocked() {
        activeSkill = null
        activePid = -1
        overCancel = false
        cancelEnteredAtMs = 0L
        pendingAutoRelease = false
        lastInjectedX = Float.NaN
        lastInjectedY = Float.NaN
        lastInjectAtMs = 0L
    }

    private fun holdFingerOnCancelLocked(service: IInputInterface, seq: Long) {
        val pid = activePid
        if (pid < 0) return
        val mouse = service.mouseEventHandler
        val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)
        val now = SystemClock.uptimeMillis()

        if (!overCancel) {
            overCancel = true
            cancelEnteredAtMs = now
            val midX = (lastAimX + cx) * 0.5f
            val midY = (lastAimY + cy) * 0.5f
            lastAimX = cx
            lastAimY = cy

            injectMoveLocked(service, midX, midY, pid, now)
            val h = lastHandler
            if (h != null) {
                h.postDelayed({
                    synchronized(lock) {
                        if (castSequence == seq && activePid == pid && overCancel) {
                            injectMoveLocked(service, cx, cy, pid, SystemClock.uptimeMillis())
                        }
                    }
                }, CANCEL_SWIPE_STEP_MS)
            } else {
                injectMoveLocked(service, cx, cy, pid, now)
            }
        } else if (lastInjectedX.isNaN() || hypot(cx - lastInjectedX, cy - lastInjectedY) > 1f) {
            lastAimX = cx
            lastAimY = cy
            injectMoveLocked(service, cx, cy, pid, now)
        }
    }

    /**
     * Finalizes the currently held skill cleanly before starting another skill in a fast combo (Q -> W -> E).
     * Releasing the old PID immediately avoids any collision if the same skill is pressed again right after.
     */
    private fun finalizeActiveForComboLocked(service: IInputInterface, pidProvider: PidProvider) {
        val prev = activeSkill ?: return
        val prevPid = activePid
        val wasOverCancel = overCancel
        val mouse = service.mouseEventHandler

        castSequence++
        clearActiveStateLocked()
        pidProvider.releasePidFor(prev.keyCode)

        if (prev.castMode == MobaSkill.CAST_MODE_TAP) {
            service.injectEvent(prev.centerX, prev.centerY, InputService.UP, prevPid)
            return
        }

        if (wasOverCancel) {
            val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)
            service.injectEvent(cx, cy, InputService.MOVE, prevPid)
            service.injectEvent(cx, cy, InputService.UP, prevPid)
            return
        }

        // Refresh latest cursor aim so fast combo chaining lands exactly where the mouse is
        val (freshX, freshY) = computeAimPoint(prev, mouse.x1, mouse.y1, mouse.width, mouse.height)
        service.injectEvent(freshX, freshY, InputService.MOVE, prevPid)
        service.injectEvent(freshX, freshY, InputService.UP, prevPid)
    }

    fun handleEvent(
        event: KeyEvent,
        service: IInputInterface,
        pidProvider: PidProvider,
        handler: Handler?
    ): Boolean {
        if (handler != null) {
            lastHandler = handler
        }
        val skill = skills[event.code] ?: return false

        if (event.action == InputService.DOWN) {
            synchronized(lock) {
                if (activeSkill?.keyCode == skill.keyCode) {
                    return true
                }
                if (activeSkill != null) {
                    finalizeActiveForComboLocked(service, pidProvider)
                }

                val mouse = service.mouseEventHandler

                // Mode 2: Instant Tap (buffs / self-cast skills) -> zero delay, no drag
                if (skill.castMode == MobaSkill.CAST_MODE_TAP) {
                    val pid = pidProvider.getPid(skill.keyCode)
                    castSequence++
                    activeSkill = skill
                    activePid = pid
                    skillDownAtMs = SystemClock.uptimeMillis()
                    lastAimX = skill.centerX
                    lastAimY = skill.centerY
                    lastInjectedX = skill.centerX
                    lastInjectedY = skill.centerY
                    lastInjectAtMs = skillDownAtMs
                    service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)
                    return true
                }

                // Mode 1: League Quick Cast -> press key casts immediately toward cursor
                if (skill.castMode == MobaSkill.CAST_MODE_QUICK) {
                    if (isCursorOverCancelX(mouse.x1, mouse.y1, mouse.width, mouse.height)) {
                        return true
                    }
                    val pid = pidProvider.getPid(skill.keyCode)
                    val seq = ++castSequence
                    val now = SystemClock.uptimeMillis()
                    val (aimX, aimY) = computeAimPoint(skill, mouse.x1, mouse.y1, mouse.width, mouse.height)

                    activeSkill = skill
                    activePid = pid
                    skillDownAtMs = now
                    overCancel = false
                    cancelEnteredAtMs = 0L
                    pendingAutoRelease = true
                    lastAimX = aimX
                    lastAimY = aimY

                    service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)
                    injectKickLocked(service, skill, aimX, aimY, pid, now)
                    injectMoveLocked(service, aimX, aimY, pid, now)

                    val h = handler ?: lastHandler
                    if (h != null) {
                        h.postDelayed({
                            synchronized(lock) {
                                if (castSequence != seq || activePid != pid) return@synchronized
                                val currentMouse = service.mouseEventHandler
                                val (finalX, finalY) = computeAimPoint(
                                    skill, currentMouse.x1, currentMouse.y1, currentMouse.width, currentMouse.height
                                )
                                clearActiveStateLocked()
                                pidProvider.releasePidFor(skill.keyCode)
                                if (hypot(finalX - lastAimX, finalY - lastAimY) > 0.5f) {
                                    service.injectEvent(finalX, finalY, InputService.MOVE, pid)
                                }
                                service.injectEvent(finalX, finalY, InputService.UP, pid)
                            }
                        }, QUICK_CAST_RELEASE_DELAY_MS)
                    } else {
                        clearActiveStateLocked()
                        pidProvider.releasePidFor(skill.keyCode)
                        service.injectEvent(aimX, aimY, InputService.UP, pid)
                    }
                    return true
                }

                // Mode 0: Indicator Cast -> hold key to aim, release to cast, RMB to cancel & walk
                val pid = pidProvider.getPid(skill.keyCode)
                val seq = ++castSequence
                val now = SystemClock.uptimeMillis()
                activeSkill = skill
                activePid = pid
                skillDownAtMs = now
                overCancel = false
                cancelEnteredAtMs = 0L
                pendingAutoRelease = false

                if (isCursorOverCancelX(mouse.x1, mouse.y1, mouse.width, mouse.height)) {
                    lastAimX = skill.centerX
                    lastAimY = skill.centerY
                    lastInjectedX = skill.centerX
                    lastInjectedY = skill.centerY
                    lastInjectAtMs = now
                    service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)
                    holdFingerOnCancelLocked(service, seq)
                    return true
                }

                val (aimX, aimY) = computeAimPoint(skill, mouse.x1, mouse.y1, mouse.width, mouse.height)
                lastAimX = aimX
                lastAimY = aimY

                // 1. Touch DOWN at skill center
                service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)

                // 2. Break game deadzone immediately along cursor vector to prevent auto-aim snap
                injectKickLocked(service, skill, aimX, aimY, pid, now)

                // 3. Snap virtual finger to exact aim point after 4ms (within the same 16ms frame)
                val h = handler ?: lastHandler
                if (h != null) {
                    h.postDelayed({
                        synchronized(lock) {
                            if (castSequence == seq && activePid == pid && !overCancel && !pendingAutoRelease) {
                                val currentMouse = service.mouseEventHandler
                                val (freshX, freshY) = computeAimPoint(
                                    skill, currentMouse.x1, currentMouse.y1, currentMouse.width, currentMouse.height
                                )
                                lastAimX = freshX
                                lastAimY = freshY
                                injectMoveLocked(service, freshX, freshY, pid, SystemClock.uptimeMillis())
                            }
                        }
                    }, INDICATOR_AIM_SETTLE_MS)
                } else {
                    injectMoveLocked(service, aimX, aimY, pid, now)
                }
            }
            return true
        } else if (event.action == InputService.UP) {
            synchronized(lock) {
                val active = activeSkill ?: return true
                if (active.keyCode != skill.keyCode) return true

                // Quick Cast releases automatically after 1 frame; ignore key UP so fast taps still aim accurately
                if (active.castMode == MobaSkill.CAST_MODE_QUICK) {
                    return true
                }

                val pid = activePid
                if (active.castMode == MobaSkill.CAST_MODE_TAP) {
                    castSequence++
                    clearActiveStateLocked()
                    pidProvider.releasePidFor(skill.keyCode)
                    service.injectEvent(skill.centerX, skill.centerY, InputService.UP, pid)
                    return true
                }

                val wasOverCancel = overCancel
                val enteredAt = cancelEnteredAtMs
                val heldMs = SystemClock.uptimeMillis() - skillDownAtMs
                val mouse = service.mouseEventHandler
                val isCancelRelease = wasOverCancel || isCursorOverCancelX(mouse.x1, mouse.y1, mouse.width, mouse.height)

                if (isCancelRelease) {
                    castSequence++
                    clearActiveStateLocked()
                    // Release PID immediately so pressing the same skill right after gets a fresh PID
                    pidProvider.releasePidFor(skill.keyCode)

                    val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)
                    val dwellMs = if (wasOverCancel) SystemClock.uptimeMillis() - enteredAt else 0L
                    service.injectEvent(cx, cy, InputService.MOVE, pid)

                    val remainingCancelMs = (CANCEL_DWELL_MS - dwellMs).coerceAtLeast(0L)
                    val h = handler ?: lastHandler
                    if (remainingCancelMs > 0L && h != null) {
                        h.postDelayed({
                            service.injectEvent(cx, cy, InputService.UP, pid)
                        }, remainingCancelMs)
                    } else {
                        service.injectEvent(cx, cy, InputService.UP, pid)
                    }
                    return true
                }

                // Normal Indicator release: always sample freshest cursor position
                val (releaseX, releaseY) = computeAimPoint(skill, mouse.x1, mouse.y1, mouse.width, mouse.height)
                lastAimX = releaseX
                lastAimY = releaseY

                val h = handler ?: lastHandler
                val remainingAimMs = MIN_INDICATOR_HOLD_MS - heldMs
                if (remainingAimMs > 0L && h != null && !pendingAutoRelease) {
                    // Ultra-fast tap in Indicator mode: keep finger on exact aim point long enough
                    // (~1 frame) so AoV registers directional aim instead of falling back to auto-aim.
                    pendingAutoRelease = true
                    val seq = castSequence
                    injectMoveLocked(service, releaseX, releaseY, pid, SystemClock.uptimeMillis())
                    h.postDelayed({
                        synchronized(lock) {
                            if (castSequence != seq || activePid != pid) return@synchronized
                            val currentMouse = service.mouseEventHandler
                            val (finalX, finalY) = computeAimPoint(
                                skill, currentMouse.x1, currentMouse.y1, currentMouse.width, currentMouse.height
                            )
                            clearActiveStateLocked()
                            pidProvider.releasePidFor(skill.keyCode)
                            if (hypot(finalX - releaseX, finalY - releaseY) > 0.5f) {
                                service.injectEvent(finalX, finalY, InputService.MOVE, pid)
                            }
                            service.injectEvent(finalX, finalY, InputService.UP, pid)
                        }
                    }, remainingAimMs)
                } else {
                    castSequence++
                    clearActiveStateLocked()
                    pidProvider.releasePidFor(skill.keyCode)
                    if (lastInjectedX.isNaN() || hypot(releaseX - lastInjectedX, releaseY - lastInjectedY) > 0.5f) {
                        service.injectEvent(releaseX, releaseY, InputService.MOVE, pid)
                    }
                    service.injectEvent(releaseX, releaseY, InputService.UP, pid)
                }
            }
            return true
        }
        return false
    }

    private fun injectKickLocked(
        service: IInputInterface,
        skill: SkillConfig,
        aimX: Float,
        aimY: Float,
        pid: Int,
        nowMs: Long
    ) {
        val vx = aimX - skill.centerX
        val vy = aimY - skill.centerY
        val vLen = hypot(vx, vy)
        if (vLen > 1f) {
            val kickDist = minOf(vLen, maxOf(24f, vLen * 0.45f))
            val kickX = skill.centerX + (vx / vLen) * kickDist
            val kickY = skill.centerY + (vy / vLen) * kickDist
            injectMoveLocked(service, kickX, kickY, pid, nowMs)
        }
    }

    fun onMouseMove(mouseX: Int, mouseY: Int, service: IInputInterface) {
        synchronized(lock) {
            val skill = activeSkill ?: return
            if (skill.castMode == MobaSkill.CAST_MODE_TAP) return

            val mouse = service.mouseEventHandler
            if (skill.castMode == MobaSkill.CAST_MODE_QUICK || pendingAutoRelease) {
                val (aimX, aimY) = computeAimPoint(skill, mouseX, mouseY, mouse.width, mouse.height)
                lastAimX = aimX
                lastAimY = aimY
                return
            }

            if (isCursorOverCancelX(mouseX, mouseY, mouse.width, mouse.height)) {
                holdFingerOnCancelLocked(service, castSequence)
                return
            }

            val wasOverCancel = overCancel
            overCancel = false
            cancelEnteredAtMs = 0L

            val (aimX, aimY) = computeAimPoint(skill, mouseX, mouseY, mouse.width, mouse.height)
            lastAimX = aimX
            lastAimY = aimY

            val now = SystemClock.uptimeMillis()
            val delta = if (lastInjectedX.isNaN()) Float.MAX_VALUE else hypot(aimX - lastInjectedX, aimY - lastInjectedY)
            val elapsed = now - lastInjectAtMs

            // Deduplicate micro-jitter from 1000Hz mice while keeping fast flicks and cancel-exit at 0ms latency
            if (wasOverCancel || delta >= FAST_FLICK_THRESHOLD_PX || (delta >= MIN_MOVE_DELTA_PX && elapsed >= MOVE_MIN_INTERVAL_MS)) {
                injectMoveLocked(service, aimX, aimY, activePid, now)
            }
        }
    }

    /**
     * Cancels an Indicator-mode aimed skill (e.g. via Right Click or Stop key).
     * Quick Cast and Tap skills are not cancelled by right-click so League-style cast+walk flows naturally.
     */
    fun cancelActiveSkill(service: IInputInterface, pidProvider: PidProvider): Boolean {
        synchronized(lock) {
            val skill = activeSkill ?: return false
            if (skill.castMode != MobaSkill.CAST_MODE_INDICATOR || pendingAutoRelease) {
                return false
            }
            val pid = activePid
            val wasOverCancel = overCancel
            val enteredAt = cancelEnteredAtMs
            val mouse = service.mouseEventHandler
            val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)

            castSequence++
            clearActiveStateLocked()
            // Release PID immediately so rapid re-cast after cancel uses a distinct pointer ID
            pidProvider.releasePidFor(skill.keyCode)

            val dwellMs = if (wasOverCancel) SystemClock.uptimeMillis() - enteredAt else 0L
            if (!wasOverCancel) {
                val midX = (lastAimX + cx) * 0.5f
                val midY = (lastAimY + cy) * 0.5f
                service.injectEvent(midX, midY, InputService.MOVE, pid)
            }
            service.injectEvent(cx, cy, InputService.MOVE, pid)

            val remainingMs = (CANCEL_DWELL_MS - dwellMs).coerceAtLeast(0L)
            val h = lastHandler
            if (remainingMs > 0L && h != null) {
                h.postDelayed({
                    service.injectEvent(cx, cy, InputService.UP, pid)
                }, remainingMs)
            } else {
                service.injectEvent(cx, cy, InputService.UP, pid)
            }
            return true
        }
    }

    fun stop(service: IInputInterface, pidProvider: PidProvider) {
        synchronized(lock) {
            val skill = activeSkill ?: return
            val pid = activePid
            val releaseX = lastAimX
            val releaseY = lastAimY
            castSequence++
            clearActiveStateLocked()
            pidProvider.releasePidFor(skill.keyCode)
            service.injectEvent(releaseX, releaseY, InputService.UP, pid)
        }
    }

    companion object {
        private const val QUICK_CAST_RELEASE_DELAY_MS = 18L
        private const val MIN_INDICATOR_HOLD_MS = 16L
        private const val INDICATOR_AIM_SETTLE_MS = 4L
        private const val CANCEL_SWIPE_STEP_MS = 5L
        private const val CANCEL_DWELL_MS = 22L
        private const val MOVE_MIN_INTERVAL_MS = 4L
        private const val MIN_MOVE_DELTA_PX = 0.75f
        private const val FAST_FLICK_THRESHOLD_PX = 6.0f
    }
}

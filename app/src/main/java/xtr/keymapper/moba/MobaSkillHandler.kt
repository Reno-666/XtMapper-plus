package xtr.keymapper.moba

import android.os.Handler
import android.os.SystemClock
import xtr.keymapper.keymap.KeymapProfile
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
        val sensitivity: Float = 1.0f
    )

    private val skills: Map<String, SkillConfig>
    private val lock = Any()

    private var activeSkill: SkillConfig? = null
    private var activePid: Int = -1
    private var lastAimX: Float = 0f
    private var lastAimY: Float = 0f
    private var overCancel: Boolean = false
    private var cancelEnteredAtMs: Long = 0L
    private var lastHandler: Handler? = null

    init {
        val map = mutableMapOf<String, SkillConfig>()

        for (ms in profile.mobaSkills) {
            val fullCode = if (ms.code.startsWith("KEY_")) ms.code else "KEY_${ms.code}"
            map[fullCode] = SkillConfig(
                fullCode,
                ms.x,
                ms.y,
                ms.radius.coerceAtLeast(40f),
                ms.sensitivity.coerceIn(0.4f, 5.0f)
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
        val w = if (screenW > 0) screenW.toFloat() else 1920f
        val h = if (screenH > 0) screenH.toFloat() else 1080f

        // Chan tuong nam thap hon tam man hinh ~2.5% trong goc nghieng 2.5D
        val heroX = w * 0.50f
        val heroY = h * 0.525f
        val dx = mouseX - heroX
        val dy = mouseY - heroY
        val dist = hypot(dx, dy)

        // Ban kinh vuot toi da tren nut chieu (~155px)
        val fullSwipeRadius = maxOf(skill.radius * 2.5f, 155f)

        // Neu chuot dat ngay tren chan tuong, giu vuot nhe 14px de khoa che do ngam thu cong (khong auto-aim ra ria)
        if (dist < 8f) {
            return Pair(skill.centerX, skill.centerY - 14f)
        }

        // Can tam 1:1 theo phoi canh mat dat 2.5D (truc doc nen ~0.78 lan truc ngang)
        val maxCastScreenX = (h * 0.38f) / skill.sensitivity
        val maxCastScreenY = (h * 0.295f) / skill.sensitivity
        val ratio = hypot(dx / maxCastScreenX, dy / maxCastScreenY).coerceIn(0.08f, 1.0f)
        val aimDist = fullSwipeRadius * ratio

        val aimX = skill.centerX + (dx / dist) * aimDist
        val aimY = skill.centerY + (dy / dist) * aimDist
        return Pair(aimX, aimY)
    }

    private fun holdFingerOnCancelLocked(service: IInputInterface) {
        val pid = activePid
        if (pid < 0) return
        val mouse = service.mouseEventHandler
        val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)

        if (!overCancel) {
            overCancel = true
            cancelEnteredAtMs = SystemClock.uptimeMillis()
            val midX = (lastAimX + cx) * 0.5f
            val midY = (lastAimY + cy) * 0.5f
            lastAimX = cx
            lastAimY = cy

            service.injectEvent(midX, midY, InputService.MOVE, pid)
            val h = lastHandler
            if (h != null) {
                h.postDelayed({
                    synchronized(lock) {
                        if (activePid == pid && overCancel) {
                            service.injectEvent(cx, cy, InputService.MOVE, pid)
                        }
                    }
                }, 6L)
            } else {
                service.injectEvent(cx, cy, InputService.MOVE, pid)
            }
        } else {
            lastAimX = cx
            lastAimY = cy
            service.injectEvent(cx, cy, InputService.MOVE, pid)
        }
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
                    val prev = activeSkill!!
                    service.injectEvent(lastAimX, lastAimY, InputService.UP, activePid)
                    pidProvider.releasePidFor(prev.keyCode)
                }

                val pid = pidProvider.getPid(skill.keyCode)
                activeSkill = skill
                activePid = pid
                overCancel = false
                cancelEnteredAtMs = 0L

                val mouse = service.mouseEventHandler
                if (isCursorOverCancelX(mouse.x1, mouse.y1, mouse.width, mouse.height)) {
                    lastAimX = skill.centerX
                    lastAimY = skill.centerY
                    service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)
                    holdFingerOnCancelLocked(service)
                    return true
                }

                val (aimX, aimY) = computeAimPoint(skill, mouse.x1, mouse.y1, mouse.width, mouse.height)
                lastAimX = aimX
                lastAimY = aimY

                // 1. Cham DOWN tai tam nut chieu
                service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)

                // 2. Vuot pha deadzone ngay lap tuc (trong cung khung hinh) theo huong chuot de chan Auto-Aim ra ria xa
                val vx = aimX - skill.centerX
                val vy = aimY - skill.centerY
                val vLen = hypot(vx, vy)
                if (vLen > 1f) {
                    val kickDist = minOf(vLen, maxOf(22f, vLen * 0.45f))
                    val kickX = skill.centerX + (vx / vLen) * kickDist
                    val kickY = skill.centerY + (vy / vLen) * kickDist
                    service.injectEvent(kickX, kickY, InputService.MOVE, pid)
                }

                // 3. Dat ngon tay ao toi dung toa do chuot sau 5ms (van nam trong khung hinh 16ms dau tien)
                if (handler != null) {
                    handler.postDelayed({
                        synchronized(lock) {
                            if (activeSkill?.keyCode == skill.keyCode && !overCancel) {
                                service.injectEvent(lastAimX, lastAimY, InputService.MOVE, pid)
                            }
                        }
                    }, 5L)
                } else {
                    service.injectEvent(aimX, aimY, InputService.MOVE, pid)
                }
            }
            return true
        } else if (event.action == InputService.UP) {
            synchronized(lock) {
                if (activeSkill?.keyCode != skill.keyCode) return true

                val pid = activePid
                val wasOverCancel = overCancel
                val enteredAt = cancelEnteredAtMs
                val releaseX = lastAimX
                val releaseY = lastAimY

                activeSkill = null
                activePid = -1
                overCancel = false
                cancelEnteredAtMs = 0L

                val mouse = service.mouseEventHandler
                val isCancelRelease = wasOverCancel || isCursorOverCancelX(mouse.x1, mouse.y1, mouse.width, mouse.height)

                if (isCancelRelease) {
                    val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)
                    val dwellMs = if (wasOverCancel) SystemClock.uptimeMillis() - enteredAt else 0L
                    service.injectEvent(cx, cy, InputService.MOVE, pid)

                    val h = lastHandler
                    if (dwellMs < 25L && h != null) {
                        h.postDelayed({
                            service.injectEvent(cx, cy, InputService.UP, pid)
                            pidProvider.releasePidFor(skill.keyCode)
                        }, 25L)
                    } else {
                        service.injectEvent(cx, cy, InputService.UP, pid)
                        pidProvider.releasePidFor(skill.keyCode)
                    }
                } else {
                    service.injectEvent(releaseX, releaseY, InputService.MOVE, pid)
                    service.injectEvent(releaseX, releaseY, InputService.UP, pid)
                    pidProvider.releasePidFor(skill.keyCode)
                }
            }
            return true
        }
        return false
    }

    fun onMouseMove(mouseX: Int, mouseY: Int, service: IInputInterface) {
        synchronized(lock) {
            val skill = activeSkill ?: return
            val mouse = service.mouseEventHandler
            if (isCursorOverCancelX(mouseX, mouseY, mouse.width, mouse.height)) {
                holdFingerOnCancelLocked(service)
                return
            }
            overCancel = false
            cancelEnteredAtMs = 0L
            val (aimX, aimY) = computeAimPoint(skill, mouseX, mouseY, mouse.width, mouse.height)
            lastAimX = aimX
            lastAimY = aimY
            service.injectEvent(aimX, aimY, InputService.MOVE, activePid)
        }
    }

    fun cancelActiveSkill(service: IInputInterface, pidProvider: PidProvider): Boolean {
        synchronized(lock) {
            val skill = activeSkill ?: return false
            val pid = activePid
            val mouse = service.mouseEventHandler
            val (cx, cy, _) = getCancelZone(mouse.width, mouse.height)

            activeSkill = null
            activePid = -1
            overCancel = false
            cancelEnteredAtMs = 0L

            service.injectEvent(cx, cy, InputService.MOVE, pid)
            val h = lastHandler
            if (h != null) {
                h.postDelayed({
                    service.injectEvent(cx, cy, InputService.UP, pid)
                    pidProvider.releasePidFor(skill.keyCode)
                }, 25L)
            } else {
                service.injectEvent(cx, cy, InputService.UP, pid)
                pidProvider.releasePidFor(skill.keyCode)
            }
            return true
        }
    }

    fun stop(service: IInputInterface, pidProvider: PidProvider) {
        synchronized(lock) {
            val skill = activeSkill ?: return
            service.injectEvent(lastAimX, lastAimY, InputService.UP, activePid)
            pidProvider.releasePidFor(skill.keyCode)
            activeSkill = null
            activePid = -1
            overCancel = false
            cancelEnteredAtMs = 0L
        }
    }
}

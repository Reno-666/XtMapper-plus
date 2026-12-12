package xtr.keymapper.moba

import android.os.Handler
import xtr.keymapper.keymap.KeymapProfile
import xtr.keymapper.server.IInputInterface
import xtr.keymapper.server.InputService
import xtr.keymapper.server.event.KeyEventHandler.KeyEvent
import xtr.keymapper.server.pid.PidProvider
import kotlin.math.hypot

class MobaSkillHandler(profile: KeymapProfile) {

    data class SkillConfig(
        val keyCode: String,
        val centerX: Float,
        val centerY: Float,
        val radius: Float
    )

    private val skills: Map<String, SkillConfig>
    private val lock = Any()

    private var activeSkill: SkillConfig? = null
    private var activePid: Int = -1
    private var lastAimX: Float = 0f
    private var lastAimY: Float = 0f
    private var cancelled: Boolean = false

    init {
        val map = mutableMapOf<String, SkillConfig>()

        // 1. SwipeKey co 2 dau cung phim (hoac dau 2 de trong) -> dung ban kinh chinh xac nguoi dung keo
        for (sk in profile.swipeKeys) {
            val c1 = sk.key1.code?.trim().orEmpty()
            val c2 = sk.key2.code?.trim().orEmpty()
            if (c1.isNotEmpty() && (c2.isEmpty() || c1 == c2)) {
                val fullCode = if (c1.startsWith("KEY_")) c1 else "KEY_$c1"
                val radius = hypot(sk.key2.x - sk.key1.x, sk.key2.y - sk.key1.y).coerceAtLeast(45f)
                map[fullCode] = SkillConfig(fullCode, sk.key1.x, sk.key1.y, radius)
            }
        }

        // 2. Khi co MouseWalk (che do MOBA), cac phim Q/W/E/R/D/F tu dong dinh huong theo chuot
        if (profile.mouseWalk != null) {
            val defaultSkillKeys = setOf("Q", "W", "E", "R", "D", "F")
            for (k in profile.keys) {
                val raw = k.code?.trim().orEmpty()
                val shortCode = raw.removePrefix("KEY_")
                if (shortCode in defaultSkillKeys) {
                    val fullCode = "KEY_$shortCode"
                    if (!map.containsKey(fullCode)) {
                        map[fullCode] = SkillConfig(
                            fullCode,
                            k.x + k.offset,
                            k.y + k.offset,
                            135f
                        )
                    }
                }
            }
        }

        skills = map
    }

    private fun computeAimPoint(
        skill: SkillConfig,
        mouseX: Int,
        mouseY: Int,
        screenW: Int,
        screenH: Int
    ): Pair<Float, Float> {
        val heroX = (if (screenW > 0) screenW else 1920) / 2f
        val heroY = (if (screenH > 0) screenH else 1080) / 2f
        val dx = mouseX - heroX
        val dy = mouseY - heroY
        val dist = hypot(dx, dy)
        if (dist < 2f) return Pair(skill.centerX, skill.centerY)

        val aimX = skill.centerX + (dx / dist) * skill.radius
        val aimY = skill.centerY + (dy / dist) * skill.radius
        return Pair(aimX, aimY)
    }

    fun handleEvent(
        event: KeyEvent,
        service: IInputInterface,
        pidProvider: PidProvider,
        handler: Handler?
    ): Boolean {
        val skill = skills[event.code] ?: return false

        if (event.action == InputService.DOWN) {
            synchronized(lock) {
                if (activeSkill?.keyCode == skill.keyCode && !cancelled) {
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
                cancelled = false
                lastAimX = skill.centerX
                lastAimY = skill.centerY

                service.injectEvent(skill.centerX, skill.centerY, InputService.DOWN, pid)

                val mouse = service.mouseEventHandler
                val (aimX, aimY) = computeAimPoint(skill, mouse.x1, mouse.y1, mouse.width, mouse.height)
                lastAimX = aimX
                lastAimY = aimY

                if (handler != null) {
                    handler.postDelayed({
                        synchronized(lock) {
                            if (activeSkill?.keyCode == skill.keyCode && !cancelled) {
                                service.injectEvent(lastAimX, lastAimY, InputService.MOVE, pid)
                            }
                        }
                    }, 14L)
                } else {
                    service.injectEvent(aimX, aimY, InputService.MOVE, pid)
                }
            }
            return true
        } else if (event.action == InputService.UP) {
            synchronized(lock) {
                if (activeSkill?.keyCode != skill.keyCode) return true

                val pid = activePid
                val wasCancelled = cancelled
                val releaseX = lastAimX
                val releaseY = lastAimY

                activeSkill = null
                activePid = -1
                cancelled = false

                if (!wasCancelled) {
                    service.injectEvent(releaseX, releaseY, InputService.MOVE, pid)
                    service.injectEvent(releaseX, releaseY, InputService.UP, pid)
                }
                pidProvider.releasePidFor(skill.keyCode)
            }
            return true
        }
        return false
    }

    fun onMouseMove(mouseX: Int, mouseY: Int, service: IInputInterface) {
        synchronized(lock) {
            val skill = activeSkill ?: return
            if (cancelled) return
            val mouse = service.mouseEventHandler
            val (aimX, aimY) = computeAimPoint(skill, mouseX, mouseY, mouse.width, mouse.height)
            lastAimX = aimX
            lastAimY = aimY
            service.injectEvent(aimX, aimY, InputService.MOVE, activePid)
        }
    }

    fun cancelActiveSkill(service: IInputInterface, pidProvider: PidProvider): Boolean {
        synchronized(lock) {
            val skill = activeSkill ?: return false
            if (cancelled) return false
            cancelled = true

            val mouse = service.mouseEventHandler
            val w = if (mouse.width > 0) mouse.width.toFloat() else 1920f
            val h = if (mouse.height > 0) mouse.height.toFloat() else 1080f
            val cancelX = w * 0.89f
            val cancelY = h * 0.15f

            service.injectEvent(cancelX, cancelY, InputService.MOVE, activePid)
            service.injectEvent(cancelX, cancelY, InputService.UP, activePid)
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
            cancelled = false
        }
    }
}

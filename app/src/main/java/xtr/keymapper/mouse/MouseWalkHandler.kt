package xtr.keymapper.mouse

import android.os.SystemClock
import xtr.keymapper.keymap.element.MouseWalk
import xtr.keymapper.moba.MobaGeometry
import xtr.keymapper.server.IInputInterface
import xtr.keymapper.server.InputService
import xtr.keymapper.server.pid.PointerId
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

class MouseWalkHandler(private val config: MouseWalk) {
    private var currentX: Float = config.x
    private var currentY: Float = config.y
    private var lastInjectAtMs: Long = 0L
    private var centerX: Float = 0F
    private var centerY: Float = 0F
    private var screenHeight: Int = 1080
    private var service: IInputInterface? = null
    private val pointerIdAim = PointerId.pid2.id
    private val effectiveRadius: Float = config.radius.coerceAtLeast(60f)

    private val lock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xtmapper-mousewalk").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }
    }
    private var stopTask: ScheduledFuture<*>? = null
    private var walkSequence: Long = 0L

    @Volatile
    private var isWalking = false

    // He so thoi gian di chuyen chuan hoa tai 1080p sau khi bu phoi canh 2.5D truc Y
    private val msPerPixelAt1080 = 2.15f

    fun setInterface(input: IInputInterface) {
        this.service = input
    }

    fun setDimensions(width: Int, height: Int) {
        screenHeight = if (height > 0) height else 1080
        // Dong bo chinh xac tam chan tuong Lien Quan Mobile voi MobaSkillHandler
        centerX = MobaGeometry.heroCenterX(width)
        centerY = MobaGeometry.heroCenterY(height)
    }

    fun resetPointer() {
        stop()
        synchronized(lock) {
            walkSequence++
            currentX = config.x
            currentY = config.y
            lastInjectAtMs = SystemClock.uptimeMillis()
            service?.injectEvent(currentX, currentY, InputService.DOWN, pointerIdAim)
            isWalking = true
        }
    }

    fun moveTo(x: Int, y: Int, continuousHold: Boolean = false) {
        val dx = x - centerX
        val dy = y - centerY
        val dist = hypot(dx, dy)

        if (dist < STOP_DEADZONE_PX) {
            stop()
            return
        }

        val joyX = config.x + (dx / dist) * effectiveRadius
        val joyY = config.y + (dy / dist) * effectiveRadius

        synchronized(lock) {
            stopTask?.cancel(false)
            stopTask = null
            val seq = ++walkSequence
            val now = SystemClock.uptimeMillis()

            if (!isWalking) {
                service?.injectEvent(config.x, config.y, InputService.DOWN, pointerIdAim)
                isWalking = true
                currentX = joyX
                currentY = joyY
                lastInjectAtMs = now
                service?.injectEvent(currentX, currentY, InputService.MOVE, pointerIdAim)
            } else {
                val delta = hypot(joyX - currentX, joyY - currentY)
                val elapsed = now - lastInjectAtMs
                // Deduplicate tiny 1000Hz micro-updates while keeping sharp direction reversals (orb-walk / dodging) at 0ms
                val shouldInjectMove = (!continuousHold && delta > 0.5f) ||
                    delta >= FAST_TURN_DELTA_PX ||
                    (delta >= MIN_MOVE_DELTA_PX && elapsed >= MOVE_MIN_INTERVAL_MS)
                if (shouldInjectMove) {
                    currentX = joyX
                    currentY = joyY
                    lastInjectAtMs = now
                    service?.injectEvent(currentX, currentY, InputService.MOVE, pointerIdAim)
                }
            }

            if (!continuousHold) {
                // Compensate 2.5D vertical perspective and normalize across display resolutions
                val groundDist = hypot(dx, dy * MobaGeometry.PERSPECTIVE_Y_COMPENSATION)
                val resolutionScale = 1080f / screenHeight.toFloat()
                val durationMs = (groundDist * resolutionScale * msPerPixelAt1080)
                    .toLong()
                    .coerceIn(MIN_WALK_DURATION_MS, MAX_WALK_DURATION_MS)
                stopTask = scheduler.schedule({ stopIfSequence(seq) }, durationMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun onCursorPosition(x: Int, y: Int) {
        moveTo(x, y, continuousHold = true)
    }

    fun onRightButtonRelease(x: Int, y: Int) {
        moveTo(x, y, continuousHold = false)
    }

    private fun stopIfSequence(expectedSeq: Long) {
        synchronized(lock) {
            if (walkSequence != expectedSeq) return
            stopTask = null
            if (isWalking) {
                service?.injectEvent(currentX, currentY, InputService.UP, pointerIdAim)
                isWalking = false
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            walkSequence++
            stopTask?.cancel(false)
            stopTask = null
            if (isWalking) {
                service?.injectEvent(currentX, currentY, InputService.UP, pointerIdAim)
                isWalking = false
            }
        }
    }

    fun shutdown() {
        stop()
        scheduler.shutdownNow()
    }

    companion object {
        private const val STOP_DEADZONE_PX = 14f
        private const val MOVE_MIN_INTERVAL_MS = 4L
        private const val MIN_MOVE_DELTA_PX = 1.0f
        private const val FAST_TURN_DELTA_PX = 4.5f
        private const val MIN_WALK_DURATION_MS = 70L
        private const val MAX_WALK_DURATION_MS = 3400L
    }
}

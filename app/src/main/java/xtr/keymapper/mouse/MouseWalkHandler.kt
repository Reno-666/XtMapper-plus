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
    private var lastSentX: Float = config.x
    private var lastSentY: Float = config.y
    private var lastInjectAtMs: Long = 0L
    private var centerX: Float = 0F
    private var centerY: Float = 0F
    private var screenWidth: Int = 1920
    private var screenHeight: Int = 1080
    private var service: IInputInterface? = null
    private val pointerIdAim = PointerId.pid2.id
    private val effectiveRadius: Float = config.radius.coerceAtLeast(60f)

    private val lock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xtmapper-mousewalk").apply { isDaemon = true }
    }
    private var settleTask: ScheduledFuture<*>? = null
    private var stopTask: ScheduledFuture<*>? = null
    private var walkSessionId: Long = 0L
    private var stopSequence: Long = 0L
    private var initialMoveSent: Boolean = false

    @Volatile
    private var isWalking = false

    // He so thoi gian di chuyen chuan hoa tai 1080p sau khi bu phoi canh 2.5D truc Y
    private val msPerPixelAt1080 = 2.15f

    fun setInterface(input: IInputInterface) {
        this.service = input
    }

    fun setDimensions(width: Int, height: Int) {
        screenWidth = if (width > 0) width else 1920
        screenHeight = if (height > 0) height else 1080
        // Dong bo chinh xac tam chan tuong Lien Quan Mobile voi MobaSkillHandler
        centerX = MobaGeometry.heroCenterX(screenWidth)
        centerY = MobaGeometry.heroCenterY(screenHeight)
    }

    private fun clampX(x: Float): Float = x.coerceIn(EDGE_MARGIN_PX, (screenWidth - EDGE_MARGIN_PX).coerceAtLeast(EDGE_MARGIN_PX))

    private fun clampY(y: Float): Float = y.coerceIn(EDGE_MARGIN_PX, (screenHeight - EDGE_MARGIN_PX).coerceAtLeast(EDGE_MARGIN_PX))

    fun resetPointer() {
        stop()
        synchronized(lock) {
            walkSessionId++
            stopSequence++
            val ox = clampX(config.x)
            val oy = clampY(config.y)
            currentX = ox
            currentY = oy
            lastSentX = ox
            lastSentY = oy
            initialMoveSent = true
            lastInjectAtMs = SystemClock.uptimeMillis()
            service?.injectEvent(ox, oy, InputService.DOWN, pointerIdAim)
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

        val originX = clampX(config.x)
        val originY = clampY(config.y)
        val joyX = clampX(originX + (dx / dist) * effectiveRadius)
        val joyY = clampY(originY + (dy / dist) * effectiveRadius)

        synchronized(lock) {
            stopTask?.cancel(false)
            stopTask = null
            val stopSeq = ++stopSequence
            val now = SystemClock.uptimeMillis()

            if (!isWalking) {
                settleTask?.cancel(false)
                val session = ++walkSessionId
                isWalking = true
                initialMoveSent = false
                currentX = joyX
                currentY = joyY
                lastSentX = originX
                lastSentY = originY
                lastInjectAtMs = now

                // Separate DOWN at joystick center and MOVE to outer rim by 6ms so Unity floating
                // joysticks (AoV / MLBB) always register the drag even on fast stationary right-clicks.
                service?.injectEvent(originX, originY, InputService.DOWN, pointerIdAim)
                settleTask = scheduler.schedule(
                    { sendInitialMoveIfActive(session) },
                    INITIAL_MOVE_DELAY_MS,
                    TimeUnit.MILLISECONDS
                )
            } else {
                currentX = joyX
                currentY = joyY
                if (initialMoveSent) {
                    val delta = hypot(joyX - lastSentX, joyY - lastSentY)
                    val elapsed = now - lastInjectAtMs
                    val shouldInjectMove = (!continuousHold && delta > 0.5f) ||
                        delta >= FAST_TURN_DELTA_PX ||
                        (delta >= MIN_MOVE_DELTA_PX && elapsed >= MOVE_MIN_INTERVAL_MS)
                    if (shouldInjectMove) {
                        lastSentX = joyX
                        lastSentY = joyY
                        lastInjectAtMs = now
                        service?.injectEvent(joyX, joyY, InputService.MOVE, pointerIdAim)
                    }
                }
            }

            if (!continuousHold) {
                // Compensate 2.5D vertical perspective and normalize across display resolutions
                val groundDist = hypot(dx, dy * MobaGeometry.PERSPECTIVE_Y_COMPENSATION)
                val resolutionScale = 1080f / screenHeight.toFloat()
                val durationMs = (groundDist * resolutionScale * msPerPixelAt1080)
                    .toLong()
                    .coerceIn(MIN_WALK_DURATION_MS, MAX_WALK_DURATION_MS)
                stopTask = scheduler.schedule({ stopIfSequence(stopSeq) }, durationMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun sendInitialMoveIfActive(expectedSession: Long) {
        synchronized(lock) {
            if (walkSessionId != expectedSession || !isWalking || initialMoveSent) return
            settleTask = null
            initialMoveSent = true
            lastSentX = currentX
            lastSentY = currentY
            lastInjectAtMs = SystemClock.uptimeMillis()
            service?.injectEvent(currentX, currentY, InputService.MOVE, pointerIdAim)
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
            if (stopSequence != expectedSeq) return
            stopTask = null
            stopLocked()
        }
    }

    fun stop() {
        synchronized(lock) {
            stopSequence++
            stopTask?.cancel(false)
            stopTask = null
            stopLocked()
        }
    }

    private fun stopLocked() {
        walkSessionId++
        settleTask?.cancel(false)
        settleTask = null
        if (isWalking) {
            service?.injectEvent(lastSentX, lastSentY, InputService.UP, pointerIdAim)
            isWalking = false
            initialMoveSent = false
        }
    }

    fun shutdown() {
        stop()
        scheduler.shutdownNow()
    }

    companion object {
        private const val EDGE_MARGIN_PX = 4f
        private const val STOP_DEADZONE_PX = 14f
        private const val INITIAL_MOVE_DELAY_MS = 6L
        private const val MOVE_MIN_INTERVAL_MS = 4L
        private const val MIN_MOVE_DELTA_PX = 1.0f
        private const val FAST_TURN_DELTA_PX = 4.5f
        private const val MIN_WALK_DURATION_MS = 80L
        private const val MAX_WALK_DURATION_MS = 3400L
    }
}

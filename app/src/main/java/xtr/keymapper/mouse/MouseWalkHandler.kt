package xtr.keymapper.mouse

import xtr.keymapper.keymap.element.MouseWalk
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
    private var centerX: Float = 0F
    private var centerY: Float = 0F
    private var service: IInputInterface? = null
    private val pointerIdAim = PointerId.pid2.id

    private val lock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private var stopTask: ScheduledFuture<*>? = null

    @Volatile
    private var isWalking = false

    // He so thoi gian di chuyen (ms / pixel). Tang neu tuong chay thieu quang duong, giam neu chay lo.
    private val msPerPixel = 2.35f

    fun setInterface(input: IInputInterface) {
        this.service = input
    }

    fun setDimensions(width: Int, height: Int) {
        centerX = width.toFloat() / 2f
        centerY = height.toFloat() / 2f
    }

    fun resetPointer() {
        stop()
        synchronized(lock) {
            currentX = config.x
            currentY = config.y
            service?.injectEvent(currentX, currentY, InputService.DOWN, pointerIdAim)
            isWalking = true
        }
    }

    fun moveTo(x: Int, y: Int, continuousHold: Boolean = false) {
        val dx = x - centerX
        val dy = y - centerY
        val dist = hypot(dx, dy)

        if (dist < 14f) {
            stop()
            return
        }

        val joyX = config.x + (dx / dist) * config.radius
        val joyY = config.y + (dy / dist) * config.radius

        synchronized(lock) {
            stopTask?.cancel(false)
            stopTask = null

            if (!isWalking) {
                service?.injectEvent(config.x, config.y, InputService.DOWN, pointerIdAim)
                isWalking = true
            }
            currentX = joyX
            currentY = joyY
            service?.injectEvent(currentX, currentY, InputService.MOVE, pointerIdAim)

            if (!continuousHold) {
                val durationMs = (dist * msPerPixel).toLong().coerceIn(90L, 3500L)
                stopTask = scheduler.schedule({ stop() }, durationMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun onCursorPosition(x: Int, y: Int) {
        moveTo(x, y, continuousHold = true)
    }

    fun onRightButtonRelease(x: Int, y: Int) {
        moveTo(x, y, continuousHold = false)
    }

    fun stop() {
        synchronized(lock) {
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
}

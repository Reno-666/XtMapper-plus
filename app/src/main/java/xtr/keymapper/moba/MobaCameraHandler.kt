package xtr.keymapper.moba

import android.os.SystemClock
import xtr.keymapper.keymap.element.Camera
import xtr.keymapper.server.IInputInterface
import xtr.keymapper.server.InputService
import xtr.keymapper.server.pid.PointerId
import kotlin.math.hypot

/**
 * League-style smooth camera panning for Liên Quân Mobile (AoV).
 * Hold Middle Mouse Button to pan the map on an independent touch pointer (pid3)
 * without locking the cursor or interrupting right-click movement; release (or press Space/S)
 * to snap the camera right back to your hero.
 */
class MobaCameraHandler(private val cameraConfig: Camera? = null) {
    private val lock = Any()
    private val pointerId = PointerId.pid3.id

    private var service: IInputInterface? = null
    private var screenW: Int = 1920
    private var screenH: Int = 1080

    @Volatile
    var isActive: Boolean = false
        private set

    private var anchorMouseX: Int = 0
    private var anchorMouseY: Int = 0
    private var originTouchX: Float = 0f
    private var originTouchY: Float = 0f
    private var currentTouchX: Float = 0f
    private var currentTouchY: Float = 0f
    private var lastInjectAtMs: Long = 0L

    fun setInterface(input: IInputInterface) {
        service = input
    }

    fun setDimensions(width: Int, height: Int) {
        screenW = if (width > 0) width else 1920
        screenH = if (height > 0) height else 1080
    }

    fun startPan(mouseX: Int, mouseY: Int) {
        val input = service ?: return
        synchronized(lock) {
            if (isActive) {
                stopLocked(input)
            }
            val startX = cameraConfig?.x?.takeIf { it > 1f } ?: (screenW * DEFAULT_PAN_ORIGIN_X_RATIO)
            val startY = cameraConfig?.y?.takeIf { it > 1f } ?: (screenH * DEFAULT_PAN_ORIGIN_Y_RATIO)

            anchorMouseX = mouseX
            anchorMouseY = mouseY
            originTouchX = startX.coerceIn(EDGE_MARGIN_PX, (screenW - EDGE_MARGIN_PX).coerceAtLeast(EDGE_MARGIN_PX))
            originTouchY = startY.coerceIn(EDGE_MARGIN_PX, (screenH - EDGE_MARGIN_PX).coerceAtLeast(EDGE_MARGIN_PX))
            currentTouchX = originTouchX
            currentTouchY = originTouchY
            lastInjectAtMs = SystemClock.uptimeMillis()
            isActive = true

            input.injectEvent(currentTouchX, currentTouchY, InputService.DOWN, pointerId)
        }
    }

    fun onMouseMove(mouseX: Int, mouseY: Int) {
        if (!isActive) return
        val input = service ?: return
        synchronized(lock) {
            if (!isActive) return
            val sensX = (cameraConfig?.xSensitivity ?: DEFAULT_PAN_SENSITIVITY).coerceIn(0.3f, 4.0f)
            val sensY = (cameraConfig?.ySensitivity ?: DEFAULT_PAN_SENSITIVITY).coerceIn(0.3f, 4.0f)

            val maxX = (screenW - EDGE_MARGIN_PX).coerceAtLeast(EDGE_MARGIN_PX)
            val maxY = (screenH - EDGE_MARGIN_PX).coerceAtLeast(EDGE_MARGIN_PX)
            val targetX = (originTouchX + (mouseX - anchorMouseX) * sensX).coerceIn(EDGE_MARGIN_PX, maxX)
            val targetY = (originTouchY + (mouseY - anchorMouseY) * sensY).coerceIn(EDGE_MARGIN_PX, maxY)

            val delta = hypot(targetX - currentTouchX, targetY - currentTouchY)
            val now = SystemClock.uptimeMillis()
            if (delta < MIN_MOVE_DELTA_PX) return
            if (delta < FAST_MOVE_DELTA_PX && now - lastInjectAtMs < MOVE_MIN_INTERVAL_MS) return

            currentTouchX = targetX
            currentTouchY = targetY
            lastInjectAtMs = now
            input.injectEvent(currentTouchX, currentTouchY, InputService.MOVE, pointerId)
        }
    }

    fun stop() {
        val input = service ?: return
        synchronized(lock) {
            stopLocked(input)
        }
    }

    private fun stopLocked(input: IInputInterface) {
        if (!isActive) return
        isActive = false
        input.injectEvent(currentTouchX, currentTouchY, InputService.UP, pointerId)
    }

    companion object {
        // Safe upper-right blank canvas area in Liên Quân Mobile (avoids minimap & skill buttons)
        private const val DEFAULT_PAN_ORIGIN_X_RATIO = 0.70f
        private const val DEFAULT_PAN_ORIGIN_Y_RATIO = 0.34f
        private const val DEFAULT_PAN_SENSITIVITY = 1.35f
        private const val EDGE_MARGIN_PX = 24f
        private const val MOVE_MIN_INTERVAL_MS = 4L
        private const val MIN_MOVE_DELTA_PX = 1.0f
        private const val FAST_MOVE_DELTA_PX = 8.0f
    }
}

package xtr.keymapper.server.event

import android.os.RemoteException
import xtr.keymapper.InputEventCodes.BTN_EXTRA
import xtr.keymapper.InputEventCodes.BTN_MIDDLE
import xtr.keymapper.InputEventCodes.BTN_MOUSE
import xtr.keymapper.InputEventCodes.BTN_RIGHT
import xtr.keymapper.InputEventCodes.BTN_SIDE
import xtr.keymapper.InputEventCodes.REL_WHEEL
import xtr.keymapper.InputEventCodes.REL_X
import xtr.keymapper.InputEventCodes.REL_Y
import xtr.keymapper.log.XtLogger
import xtr.keymapper.keymap.KeymapConfig
import xtr.keymapper.keymap.KeymapProfile
import xtr.keymapper.keymap.element.Key
import xtr.keymapper.moba.MobaCameraHandler
import xtr.keymapper.mouse.MouseAimHandler
import xtr.keymapper.mouse.MousePinchZoom
import xtr.keymapper.mouse.MouseWalkHandler
import xtr.keymapper.mouse.MouseWheelZoom
import xtr.keymapper.server.IInputInterface
import xtr.keymapper.server.InputService
import xtr.keymapper.server.RemoteService
import xtr.keymapper.server.pid.PointerId
import java.util.Objects

class MouseEventHandler(private val mInput: IInputInterface) {

    /* SoufianoDev:
     * Concurrency Design – Cross-Thread Visibility
     * =============================================
     * The native input thread reads mouse state while the main thread updates it.
     * Without proper memory visibility, the native thread may see stale values,
     * leading to missed clicks, stuck pointers, or aim mode not being activated.
     *
     * The following fields are declared volatile to guarantee visibility:
     *   - pointer_down: Ensures the native thread sees the latest press/release.
     *   - mouseAimActive: Toggles aim mode; must be visible to the native thread.
     *   - mouseAimOrCameraHandler: The handler reference assigned before the flag.
     *     Without volatile, the compiler could reorder writes, causing the native
     *     thread to see mouseAimActive == true but a null handler → crash.
     *
     * Additionally, triggerMouseAimOrCamera() uses a synchronized block to make
     * the assignment of mouseAimOrCameraHandler and the flag flip atomic.
     */
    @Volatile
    private var pointer_down = false
    @Volatile
    @JvmField
    var mouseAimActive = false
    @Volatile
    private var mouseAimOrCameraHandler: MouseAimHandler? = null

    internal var sensitivity = 0f
    internal var scroll_speed_multiplier = 0f
    private var pinchZoom: MousePinchZoom? = null
    private var scrollZoomHandler: MouseWheelZoom? = null
    private var mouseAimHandler: MouseAimHandler? = null
    private var mouseCameraHandler: MouseAimHandler? = null
    private var rightClick: Key? = null
    internal var x1 = 100
    internal var y1 = 100
    internal var width = 0
    internal var height = 0

    @Volatile
    private var rmbHeld = false
    private var mouseWalkHandler: MouseWalkHandler? = null
    private var mobaCameraHandler: MobaCameraHandler? = null

    internal var canActivateAim: () -> Boolean = { true }

    fun triggerMouseAim(): Boolean {
        return triggerMouseAimOrCamera(mouseAimHandler)
    }

    fun triggerCamera() {
        triggerMouseAimOrCamera(mouseCameraHandler)
    }

    private fun triggerMouseAimOrCamera(instance: MouseAimHandler?): Boolean {
        if (instance == null || (!mouseAimActive && !canActivateAim())) return false

        synchronized(this) {
            mouseAimOrCameraHandler = instance
            mouseAimActive = !mouseAimActive

            if (mouseAimActive) {
                stopMouseWalk()
                instance.resetPointer()
                try {
                    mInput.callback.alertMouseAimActivated()
                } catch (e: RemoteException) {
                    XtLogger.error(RemoteService.TAG, "Mouse-aim activation callback failed", e)
                }
                mInput.hideCursor()
            } else {
                instance.stop()
                mInput.showCursor()
            }
            return true
        }
    }

    fun init() {
        init(width, height)
    }

    fun init(width: Int, height: Int) {
        this.width = width
        this.height = height

        val profile: KeymapProfile = mInput.keymapProfile
        if (profile.mouseAimConfig != null)
            mouseAimHandler = MouseAimHandler(profile.mouseAimConfig!!)
        if (profile.camera != null)
            mouseCameraHandler = MouseAimHandler(profile.camera!!)
        if (profile.mouseWalk != null) {
            mouseWalkHandler = MouseWalkHandler(profile.mouseWalk!!)
            mobaCameraHandler = MobaCameraHandler(profile.camera)
        } else {
            mouseWalkHandler = null
            mobaCameraHandler = null
        }

        this.rightClick = profile.rightClick

        mouseAimHandler?.let {
            it.setInterface(mInput)
            it.setDimensions(width, height)
        }
        mouseCameraHandler?.let {
            it.setInterface(mInput)
            it.setDimensions(width, height)
        }
        mouseWalkHandler?.let {
            it.setInterface(mInput)
            it.setDimensions(width, height)
        }
        mobaCameraHandler?.let {
            it.setInterface(mInput)
            it.setDimensions(width, height)
        }

        val keymapConfig = mInput.keymapConfig
        sensitivity = keymapConfig.mouseSensitivity!!
        scroll_speed_multiplier = keymapConfig.scrollSpeed!!
    }

    // Consolidated coordinate update – single injection per movement
    private fun updatePositionAndInject(dx: Int, dy: Int) {
        if (dx != 0) {
            x1 += dx
            x1 = maxOf(0, minOf(width, x1))
        }
        if (dy != 0) {
            y1 += dy
            y1 = maxOf(0, minOf(height, y1))
        }

        val cameraPanning = mobaCameraHandler?.isActive == true
        if (pointer_down) {
            mInput.injectEvent(x1.toFloat(), y1.toFloat(), InputService.MOVE, pointerId)
        } else if (!rmbHeld && !cameraPanning && !mInput.keyEventHandler.isMobaSkillActive()) {
            mInput.injectHoverEvent(x1.toFloat(), y1.toFloat(), pointerId)
        }

        if (rmbHeld && mouseWalkHandler != null) {
            mouseWalkHandler!!.onCursorPosition(x1, y1)
        }
        if (cameraPanning) {
            mobaCameraHandler?.onMouseMove(x1, y1)
        }
        mInput.keyEventHandler.onMousePositionChanged(x1, y1)

        mInput.moveCursorX(x1)
        mInput.moveCursorY(y1)
    }

    fun stopMouseWalk() {
        rmbHeld = false
        mouseWalkHandler?.stop()
    }

    fun stopCameraPan() {
        mobaCameraHandler?.stop()
    }

    private fun handleRightClick(value: Int): Boolean {
        if (value == 1) {
            val cancelledSkill = mInput.keyEventHandler.cancelActiveMobaSkill()
            if (mouseWalkHandler != null) {
                if (mouseAimOrCameraHandler != null && mouseAimActive) {
                    triggerMouseAimOrCamera(mouseAimOrCameraHandler)
                }
                // League-style: right-click cancels aimed Indicator skill AND immediately walks there
                rmbHeld = true
                mouseWalkHandler!!.moveTo(x1, y1, continuousHold = true)
                return true
            }
            if (rightClick != null) {
                mInput.injectEvent(rightClick!!.x, rightClick!!.y, InputService.DOWN, PointerId.pid2.id)
                return true
            }
            if (cancelledSkill) {
                return true
            }
            if (mInput.keymapConfig.rightClickMouseAim ||
                Objects.equals(mInput.keymapConfig.mouseAimShortcutKey, "KEY_RMB")
            ) {
                return triggerMouseAim()
            }
        } else if (value == 0) {
            if (mouseWalkHandler != null) {
                if (rmbHeld) {
                    rmbHeld = false
                    mouseWalkHandler!!.onRightButtonRelease(x1, y1)
                }
                return true
            }
            if (rightClick != null) {
                mInput.injectEvent(rightClick!!.x, rightClick!!.y, InputService.UP, PointerId.pid2.id)
                return true
            }
        }
        return false
    }

    fun handleEvent(code: Int, value: Int) {
        if (mouseAimOrCameraHandler != null && mouseAimActive) {
            mouseAimOrCameraHandler!!.handleEvent(code, value) { c, v -> handleMouseEvent(c, v) }
        } else {
            handleMouseEvent(code, value)
        }
    }

    internal fun handleRelativeMove(dx: Int, dy: Int) {
        if (mouseAimOrCameraHandler != null && mouseAimActive) {
            if (dx != 0) mouseAimOrCameraHandler!!.handleEvent(REL_X, dx) { c, v -> handleMouseEvent(c, v) }
            if (dy != 0) mouseAimOrCameraHandler!!.handleEvent(REL_Y, dy) { c, v -> handleMouseEvent(c, v) }
            return
        }
        val keymapConfig = mInput.keymapConfig
        if (mInput.keyEventHandler.ctrlKeyPressed && pointer_down && keymapConfig.ctrlDragMouseGesture) {
            if (dx != 0 && pinchZoom != null) pointer_down = pinchZoom!!.handleEvent(REL_X, dx)
            if (dy != 0 && pinchZoom != null) pointer_down = pinchZoom!!.handleEvent(REL_Y, dy)
            return
        }
        val scaledDx = (dx * sensitivity).toInt()
        val scaledDy = (dy * sensitivity).toInt()
        if (scaledDx != 0 || scaledDy != 0) {
            updatePositionAndInject(scaledDx, scaledDy)
        }
    }

    private fun handleMouseEvent(code: Int, value: Int) {
        val keymapConfig = mInput.keymapConfig
        if (mInput.keyEventHandler.ctrlKeyPressed && pointer_down
            && keymapConfig.ctrlDragMouseGesture
        ) {
            if (pinchZoom != null) pointer_down = pinchZoom!!.handleEvent(code, value)
            return
        }

        var dx = 0
        var dy = 0

        when (code) {
            REL_X -> dx = (value * sensitivity).toInt()
            REL_Y -> dy = (value * sensitivity).toInt()
            BTN_MOUSE -> {
                pointer_down = value == 1
                if (mInput.keyEventHandler.ctrlKeyPressed && keymapConfig.ctrlDragMouseGesture) {
                    pinchZoom = MousePinchZoom(mInput, x1.toFloat(), y1.toFloat())
                    pinchZoom!!.handleEvent(code, value)
                } else {
                    mInput.injectEvent(x1.toFloat(), y1.toFloat(), value, pointerId)
                }
            }
            BTN_RIGHT -> if (!handleRightClick(value)) {
                mInput.injectRightClickEvent(x1.toFloat(), y1.toFloat(), pointerId, value == 1)
            }
            BTN_EXTRA, BTN_SIDE, BTN_MIDDLE -> {
                val mmbBoundToAim = Objects.equals(mInput.keymapConfig.mouseAimShortcutKey, "KEY_MMB")
                val mmbBoundToCamera = Objects.equals(mInput.keymapProfile.camera?.triggerKeyCode, "KEY_MMB")
                if (value == 1 && mmbBoundToAim) {
                    triggerMouseAim()
                } else if (value == 1 && mmbBoundToCamera) {
                    triggerCamera()
                } else if (code == BTN_MIDDLE && mobaCameraHandler != null && !mmbBoundToAim && !mmbBoundToCamera) {
                    if (value == 1) {
                        mobaCameraHandler!!.startPan(x1, y1)
                    } else {
                        mobaCameraHandler!!.stop()
                    }
                } else if (!mmbBoundToAim && !mmbBoundToCamera) {
                    mInput.injectMiddleClickEvent(x1.toFloat(), y1.toFloat(), pointerId, value == 1)
                }
            }
            REL_WHEEL -> if (mInput.keyEventHandler.ctrlKeyPressed && keymapConfig.ctrlMouseWheelZoom) {
                val zoom = scrollZoomHandler ?: MouseWheelZoom(mInput).also { scrollZoomHandler = it }
                zoom.onScrollEvent(value, x1, y1)
            } else {
                var scrollDelta = (value * scroll_speed_multiplier.toInt())
                scrollDelta = maxOf(-32, minOf(32, scrollDelta))
                mInput.injectScroll(x1.toFloat(), y1.toFloat(), scrollDelta.toFloat())
            }
        }

        if (dx != 0 || dy != 0) {
            updatePositionAndInject(dx, dy)
        }
    }

    internal fun absolutePosition(x: Int, y: Int) {
        updatePositionAndInject(x - x1, y - y1)
    }

    fun evAbsY(y: Int) {
        y1 = maxOf(0, minOf(height, y))
        val cameraPanning = mobaCameraHandler?.isActive == true
        if (pointer_down) {
            mInput.injectEvent(x1.toFloat(), y1.toFloat(), InputService.MOVE, pointerId)
        } else if (!rmbHeld && !cameraPanning && !mInput.keyEventHandler.isMobaSkillActive()) {
            mInput.injectHoverEvent(x1.toFloat(), y1.toFloat(), pointerId)
        }
        if (rmbHeld && mouseWalkHandler != null) {
            mouseWalkHandler!!.onCursorPosition(x1, y1)
        }
        if (cameraPanning) {
            mobaCameraHandler?.onMouseMove(x1, y1)
        }
        mInput.keyEventHandler.onMousePositionChanged(x1, y1)
        mInput.moveCursorY(y1)
    }

    fun evAbsX(x: Int) {
        x1 = maxOf(0, minOf(width, x))
        val cameraPanning = mobaCameraHandler?.isActive == true
        if (pointer_down) {
            mInput.injectEvent(x1.toFloat(), y1.toFloat(), InputService.MOVE, pointerId)
        } else if (!rmbHeld && !cameraPanning && !mInput.keyEventHandler.isMobaSkillActive()) {
            mInput.injectHoverEvent(x1.toFloat(), y1.toFloat(), pointerId)
        }
        if (rmbHeld && mouseWalkHandler != null) {
            mouseWalkHandler!!.onCursorPosition(x1, y1)
        }
        if (cameraPanning) {
            mobaCameraHandler?.onMouseMove(x1, y1)
        }
        mInput.keyEventHandler.onMousePositionChanged(x1, y1)
        mInput.moveCursorX(x1)
    }

    internal fun cancelWaylandActions() {
        scrollZoomHandler?.close()
        scrollZoomHandler = null
        mouseAimHandler?.cancelPendingReset()
        mouseCameraHandler?.cancelPendingReset()
        mouseAimOrCameraHandler = null
        mouseAimActive = false
        rmbHeld = false
        mouseWalkHandler?.stop()
        mobaCameraHandler?.stop()
        pointer_down = false
        pinchZoom = null
    }

    fun stop() {
        scrollZoomHandler = null
        pinchZoom = null
        mouseAimHandler = null
        mouseCameraHandler = null
        rmbHeld = false
        mouseWalkHandler?.shutdown()
        mouseWalkHandler = null
        mobaCameraHandler?.stop()
        mobaCameraHandler = null
    }

    companion object {
        @JvmField
        val pointerId: Int = PointerId.pid1.id
    }
}

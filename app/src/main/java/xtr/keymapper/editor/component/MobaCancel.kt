package xtr.keymapper.editor.component

import android.content.Context
import android.view.View
import xtr.keymapper.databinding.MobaCancelBinding
import xtr.keymapper.editor.EditorUiComponent
import xtr.keymapper.editor.EditorUiComponentCallback
import xtr.keymapper.floatingkeys.MovableFrameLayout

class MobaCancel private constructor(
    callback: EditorUiComponentCallback,
    context: Context,
    defaultX: Float,
    defaultY: Float,
    saved: xtr.keymapper.keymap.element.MobaCancel?
) : EditorUiComponent(callback, context, defaultX, defaultY) {

    private var rootView: MovableFrameLayout? = null
    private var mobaCancel: xtr.keymapper.keymap.element.MobaCancel? = null
    private var binding: MobaCancelBinding? = null
    private var positioned = false
    private var pendingCenterX = defaultX
    private var pendingCenterY = defaultY

    init {
        if (saved != null) {
            this.mobaCancel = saved
            addMobaCancel(saved.x, saved.y)
        } else {
            addMobaCancel(defaultX, defaultY)
        }
    }

    constructor(callback: EditorUiComponentCallback, context: Context, defaultX: Float, defaultY: Float) :
        this(callback, context, defaultX, defaultY, null)

    constructor(
        callback: EditorUiComponentCallback,
        context: Context,
        saved: xtr.keymapper.keymap.element.MobaCancel?
    ) : this(callback, context, saved!!.x, saved.y, saved)

    override fun toConfigLine(): String {
        val view = rootView ?: return ""
        if (!positioned) {
            mobaCancel?.let { saved ->
                return "${xtr.keymapper.keymap.element.MobaCancel.TAG} ${saved.x} ${saved.y} ${saved.radius}"
            }
            return "${xtr.keymapper.keymap.element.MobaCancel.TAG} $pendingCenterX $pendingCenterY 55.0"
        }
        view.finishPendingPositionAnimation()
        val radius = ((view.pivotX + view.pivotY) / 2f).coerceAtLeast(45f)
        val cx = view.x + view.pivotX
        val cy = view.y + view.pivotY
        this.mobaCancel = xtr.keymapper.keymap.element.MobaCancel(cx, cy, radius)
        return "${xtr.keymapper.keymap.element.MobaCancel.TAG} $cx $cy $radius"
    }

    private fun addMobaCancel(x: Float, y: Float) {
        binding = MobaCancelBinding.inflate(layoutInflater, callback.keysContainerView, true)
        rootView = binding!!.root
        binding!!.closeButton.setOnClickListener(this::onClose)

        pendingCenterX = x
        pendingCenterY = y
        rootView!!.post {
            val view = rootView ?: return@post
            view.animateToPosition(x - view.pivotX, y - view.pivotY, 400L)
            positioned = true
        }
    }

    private fun onClose(v: View) {
        callback.removeComponent(this, rootView)
        rootView = null
        binding = null
    }
}

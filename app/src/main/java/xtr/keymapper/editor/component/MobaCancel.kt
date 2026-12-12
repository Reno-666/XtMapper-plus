package xtr.keymapper.editor.component

import android.content.Context
import android.view.View
import xtr.keymapper.databinding.MobaCancelBinding
import xtr.keymapper.editor.EditorUI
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

    override fun setDisplayOnly(displayOnly: Boolean) {
        val b = binding ?: return
        val vis = if (displayOnly) View.GONE else View.VISIBLE
        b.closeButton.visibility = vis
        b.resizeHandle.visibility = vis
        b.background.alpha = if (displayOnly) 0.15f else 1.0f
        b.label.alpha = if (displayOnly) 0.65f else 1.0f
    }

    override fun toConfigLine(): String {
        val view = rootView ?: return ""
        if (!positioned) {
            mobaCancel?.let { saved ->
                return "${xtr.keymapper.keymap.element.MobaCancel.TAG} ${saved.x} ${saved.y} ${saved.radius}"
            }
            return "${xtr.keymapper.keymap.element.MobaCancel.TAG} $pendingCenterX $pendingCenterY 85.0"
        }
        view.finishPendingPositionAnimation()
        val radius = ((view.pivotX + view.pivotY) / 2f).coerceAtLeast(50f)
        val cx = view.x + radius
        val cy = view.y + radius
        this.mobaCancel = xtr.keymapper.keymap.element.MobaCancel(cx, cy, radius)
        return "${xtr.keymapper.keymap.element.MobaCancel.TAG} $cx $cy $radius"
    }

    private fun addMobaCancel(x: Float, y: Float) {
        binding = MobaCancelBinding.inflate(layoutInflater, callback.keysContainerView, true)
        rootView = binding!!.root
        binding!!.closeButton.setOnClickListener(this::onClose)
        binding!!.resizeHandle.setOnTouchListener(MouseWalk.ResizeableDpadView(rootView!!))

        pendingCenterX = x
        pendingCenterY = y
        rootView!!.post {
            val view = rootView ?: return@post
            val currentRadius = this.mobaCancel?.radius ?: ((view.pivotX + view.pivotY) / 2f).coerceAtLeast(50f)
            view.animateToPosition(x - currentRadius, y - currentRadius, 400L)
            val dx = (currentRadius * 2f) - view.layoutParams.width
            val dy = (currentRadius * 2f) - view.layoutParams.height
            EditorUI.resizeView(view, dx.toInt(), dy.toInt())
            positioned = true
        }
    }

    private fun onClose(v: View) {
        callback.removeComponent(this, rootView)
        rootView = null
        binding = null
    }
}

package xtr.keymapper.editor.component

import android.content.Context
import android.view.View
import xtr.keymapper.databinding.MobaSkillBinding
import xtr.keymapper.editor.EditorUI
import xtr.keymapper.editor.EditorUiComponent
import xtr.keymapper.editor.EditorUiComponentCallback
import xtr.keymapper.floatingkeys.MovableFrameLayout
import xtr.keymapper.keymap.element.MobaSkill as MobaSkillElement
import java.util.Locale

class MobaSkill private constructor(
    callback: EditorUiComponentCallback,
    context: Context,
    defaultX: Float,
    defaultY: Float,
    saved: MobaSkillElement?
) : EditorUiComponent(callback, context, defaultX, defaultY) {

    private var rootView: MovableFrameLayout? = null
    private var mobaSkill: MobaSkillElement? = null
    private var binding: MobaSkillBinding? = null
    private var positioned = false
    private var pendingCenterX = defaultX
    private var pendingCenterY = defaultY
    private var sensitivity = saved?.sensitivity ?: 1.0f
    private var castMode = MobaSkillElement.normalizeCastMode(saved?.castMode ?: MobaSkillElement.CAST_MODE_INDICATOR)

    private val sensitivitySteps = listOf(0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.25f, 1.4f, 1.6f)
    private val castModeSteps = listOf(
        MobaSkillElement.CAST_MODE_INDICATOR,
        MobaSkillElement.CAST_MODE_QUICK,
        MobaSkillElement.CAST_MODE_TAP
    )

    init {
        if (saved != null) {
            this.mobaSkill = saved
            addMobaSkill(saved.x, saved.y, saved.code.removePrefix("KEY_"))
        } else {
            addMobaSkill(defaultX, defaultY, "Q")
        }
    }

    constructor(callback: EditorUiComponentCallback, context: Context, defaultX: Float, defaultY: Float) :
        this(callback, context, defaultX, defaultY, null)

    constructor(
        callback: EditorUiComponentCallback,
        context: Context,
        saved: MobaSkillElement
    ) : this(callback, context, saved.x, saved.y, saved)

    override fun setDisplayOnly(displayOnly: Boolean) {
        val b = binding ?: return
        val vis = if (displayOnly) View.GONE else View.VISIBLE
        b.closeButton.visibility = vis
        b.resizeHandle.visibility = vis
        b.sensitivityButton.visibility = vis
        b.castModeButton.visibility = vis
        b.background.alpha = if (displayOnly) 0.18f else 1.0f
        b.keyButton.alpha = if (displayOnly) 0.72f else 1.0f
        b.keyButton.isClickable = !displayOnly
        b.keyButton.isFocusable = !displayOnly
    }

    private fun formatSensitivity(value: Float): String =
        String.format(Locale.US, "%.1fx", value)

    override fun toConfigLine(): String {
        val view = rootView ?: return ""
        val shortKey = binding?.keyButton?.text?.toString()?.trim()?.ifEmpty { "Q" } ?: "Q"
        val fullCode = if (shortKey.startsWith("KEY_")) shortKey else "KEY_$shortKey"

        if (!positioned) {
            mobaSkill?.let { saved ->
                return "${MobaSkillElement.TAG} $fullCode ${saved.x} ${saved.y} ${saved.radius} $sensitivity $castMode"
            }
            val params = view.layoutParams
            val width = view.width.takeIf { it > 0 } ?: params.width
            val height = view.height.takeIf { it > 0 } ?: params.height
            val radius = if (width > 0 && height > 0) (width + height) / 4f else 135f
            return "${MobaSkillElement.TAG} $fullCode $pendingCenterX $pendingCenterY $radius $sensitivity $castMode"
        }

        view.finishPendingPositionAnimation()
        val radius = ((view.pivotX + view.pivotY) / 2f).coerceAtLeast(40f)
        val cx = view.x + radius
        val cy = view.y + radius
        this.mobaSkill = MobaSkillElement(fullCode, cx, cy, radius, sensitivity, castMode)
        return "${MobaSkillElement.TAG} $fullCode $cx $cy $radius $sensitivity $castMode"
    }

    private fun addMobaSkill(x: Float, y: Float, keyLabel: String) {
        binding = MobaSkillBinding.inflate(layoutInflater, callback.keysContainerView, true)
        rootView = binding!!.root

        binding!!.keyButton.text = keyLabel
        binding!!.keyButton.setOnClickListener {
            callback.setOnKeyListener(EditorUI.KeyInFocusListener { k ->
                if (!k.isNullOrBlank()) {
                    binding?.keyButton?.text = k.removePrefix("KEY_")
                }
            })
        }

        binding!!.castModeButton.text = MobaSkillElement.castModeLabel(castMode)
        binding!!.castModeButton.setOnClickListener {
            val idx = castModeSteps.indexOf(castMode)
            castMode = castModeSteps[(idx + 1) % castModeSteps.size]
            binding?.castModeButton?.text = MobaSkillElement.castModeLabel(castMode)
        }

        binding!!.sensitivityButton.text = formatSensitivity(sensitivity)
        binding!!.sensitivityButton.setOnClickListener {
            val idx = sensitivitySteps.indexOfFirst { kotlin.math.abs(it - sensitivity) < 0.05f }
            sensitivity = if (idx >= 0) {
                sensitivitySteps[(idx + 1) % sensitivitySteps.size]
            } else {
                1.0f
            }
            binding?.sensitivityButton?.text = formatSensitivity(sensitivity)
        }

        binding!!.closeButton.setOnClickListener(this::onClose)
        binding!!.resizeHandle.setOnTouchListener(MouseWalk.ResizeableDpadView(rootView!!))

        pendingCenterX = x
        pendingCenterY = y
        rootView!!.post {
            val view = rootView ?: return@post
            val currentRadius = this.mobaSkill?.radius ?: ((view.pivotX + view.pivotY) / 2f).coerceAtLeast(40f)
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

package xtr.keymapper.keymap.element

import android.os.Parcel
import android.os.Parcelable
import xtr.keymapper.keymap.KeymapProfileElement
import java.util.Locale

class MobaSkill : KeymapProfileElement {

    @JvmField
    var code: String = "KEY_Q"

    @JvmField
    var x = 0f

    @JvmField
    var y = 0f

    @JvmField
    var radius = 135f

    @JvmField
    var sensitivity = 1.0f

    @JvmField
    var castMode = CAST_MODE_INDICATOR

    constructor()

    constructor(
        code: String,
        x: Float,
        y: Float,
        radius: Float,
        sensitivity: Float = 1.0f,
        castMode: Int = CAST_MODE_INDICATOR
    ) {
        this.code = if (code.startsWith("KEY_")) code else "KEY_$code"
        this.x = x
        this.y = y
        this.radius = radius
        this.sensitivity = sensitivity
        this.castMode = normalizeCastMode(castMode)
    }

    constructor(data: Array<String>) {
        code = if (data[1].startsWith("KEY_")) data[1] else "KEY_${data[1]}"
        x = data[2].toFloat()
        y = data[3].toFloat()
        radius = data[4].toFloat()
        sensitivity = if (data.size >= 6) data[5].toFloatOrNull() ?: 1.0f else 1.0f
        castMode = if (data.size >= 7) parseCastMode(data[6]) else CAST_MODE_INDICATOR
    }

    private constructor(parcel: Parcel) {
        code = parcel.readString() ?: "KEY_Q"
        x = parcel.readFloat()
        y = parcel.readFloat()
        radius = parcel.readFloat()
        sensitivity = parcel.readFloat()
        castMode = if (parcel.dataAvail() > 0) normalizeCastMode(parcel.readInt()) else CAST_MODE_INDICATOR
    }

    override fun scale(scaleX: Float, scaleY: Float) {
        x *= scaleX
        y *= scaleY
        radius = (radius * (scaleX + scaleY)) / 2f
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(code)
        dest.writeFloat(x)
        dest.writeFloat(y)
        dest.writeFloat(radius)
        dest.writeFloat(sensitivity)
        dest.writeInt(castMode)
    }

    companion object {
        const val TAG = "MOBA_SKILL"

        // 0 = Hold to aim with range indicator, release to cast (default for backwards compatibility)
        const val CAST_MODE_INDICATOR = 0
        // 1 = League Quick Cast: press key to cast immediately toward cursor
        const val CAST_MODE_QUICK = 1
        // 2 = Instant tap at skill center (buffs / self-cast / non-directional skills)
        const val CAST_MODE_TAP = 2

        fun normalizeCastMode(mode: Int): Int = when (mode) {
            CAST_MODE_QUICK -> CAST_MODE_QUICK
            CAST_MODE_TAP -> CAST_MODE_TAP
            else -> CAST_MODE_INDICATOR
        }

        fun parseCastMode(token: String): Int = when (token.uppercase(Locale.US)) {
            "1", "QC", "QUICK" -> CAST_MODE_QUICK
            "2", "TAP", "INSTANT" -> CAST_MODE_TAP
            else -> CAST_MODE_INDICATOR
        }

        fun castModeLabel(mode: Int): String = when (normalizeCastMode(mode)) {
            CAST_MODE_QUICK -> "QC"
            CAST_MODE_TAP -> "TAP"
            else -> "IND"
        }

        @JvmField
        val CREATOR: Parcelable.Creator<MobaSkill> = object : Parcelable.Creator<MobaSkill> {
            override fun createFromParcel(parcel: Parcel): MobaSkill = MobaSkill(parcel)
            override fun newArray(size: Int): Array<MobaSkill?> = arrayOfNulls(size)
        }
    }
}

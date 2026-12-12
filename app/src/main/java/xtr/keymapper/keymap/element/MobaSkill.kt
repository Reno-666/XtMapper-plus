package xtr.keymapper.keymap.element

import android.os.Parcel
import android.os.Parcelable
import xtr.keymapper.keymap.KeymapProfileElement

class MobaSkill : KeymapProfileElement {

    @JvmField
    var code: String = "KEY_Q"

    @JvmField
    var x = 0f

    @JvmField
    var y = 0f

    @JvmField
    var radius = 135f

    constructor()

    constructor(code: String, x: Float, y: Float, radius: Float) {
        this.code = if (code.startsWith("KEY_")) code else "KEY_$code"
        this.x = x
        this.y = y
        this.radius = radius
    }

    constructor(data: Array<String>) {
        code = if (data[1].startsWith("KEY_")) data[1] else "KEY_${data[1]}"
        x = data[2].toFloat()
        y = data[3].toFloat()
        radius = data[4].toFloat()
    }

    private constructor(parcel: Parcel) {
        code = parcel.readString() ?: "KEY_Q"
        x = parcel.readFloat()
        y = parcel.readFloat()
        radius = parcel.readFloat()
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
    }

    companion object {
        const val TAG = "MOBA_SKILL"

        @JvmField
        val CREATOR: Parcelable.Creator<MobaSkill> = object : Parcelable.Creator<MobaSkill> {
            override fun createFromParcel(parcel: Parcel): MobaSkill = MobaSkill(parcel)
            override fun newArray(size: Int): Array<MobaSkill?> = arrayOfNulls(size)
        }
    }
}

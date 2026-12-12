package xtr.keymapper.keymap.element

import android.os.Parcel
import android.os.Parcelable
import xtr.keymapper.keymap.KeymapProfileElement

class MobaCancel : KeymapProfileElement {

    @JvmField
    var x = 0f

    @JvmField
    var y = 0f

    @JvmField
    var radius = 55f

    constructor()

    constructor(x: Float, y: Float, radius: Float = 55f) {
        this.x = x
        this.y = y
        this.radius = radius
    }

    constructor(data: Array<String>) {
        x = data[1].toFloat()
        y = data[2].toFloat()
        radius = if (data.size >= 4) data[3].toFloat() else 55f
    }

    private constructor(parcel: Parcel) {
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
        dest.writeFloat(x)
        dest.writeFloat(y)
        dest.writeFloat(radius)
    }

    companion object {
        const val TAG = "MOBA_CANCEL"

        @JvmField
        val CREATOR: Parcelable.Creator<MobaCancel> = object : Parcelable.Creator<MobaCancel> {
            override fun createFromParcel(parcel: Parcel): MobaCancel = MobaCancel(parcel)
            override fun newArray(size: Int): Array<MobaCancel?> = arrayOfNulls(size)
        }
    }
}

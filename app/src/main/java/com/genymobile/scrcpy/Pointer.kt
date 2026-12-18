package com.genymobile.scrcpy

class Pointer(val id: Long, val localId: Int) {
    var x = 0f
    var y = 0f
    var point: Point?
        get() = Point(x, y)
        set(value) {
            if (value != null) {
                x = value.x
                y = value.y
            }
        }
    var pressure = 0f
    var isUp = false

    fun setPosition(x: Float, y: Float) {
        this.x = x
        this.y = y
    }
}

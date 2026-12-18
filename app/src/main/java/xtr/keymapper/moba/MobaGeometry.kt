package xtr.keymapper.moba

/**
 * Shared 2.5D arena geometry constants tuned for Arena of Valor (Liên Quân Mobile).
 * Keeping hero center and perspective compensation identical across movement and skills
 * prevents close-range aim/walk drift.
 */
object MobaGeometry {
    // Hero feet center on screen in Liên Quân Mobile
    const val HERO_CENTER_X_RATIO = 0.50f
    const val HERO_CENTER_Y_RATIO = 0.52f

    // 2.5D top-down camera compresses vertical ground distance by ~0.35 / 0.46
    const val CAST_SCREEN_X_RATIO = 0.46f
    const val CAST_SCREEN_Y_RATIO = 0.35f
    const val PERSPECTIVE_Y_COMPENSATION = CAST_SCREEN_X_RATIO / CAST_SCREEN_Y_RATIO

    fun heroCenterX(screenWidth: Int): Float {
        val w = if (screenWidth > 0) screenWidth.toFloat() else 1920f
        return w * HERO_CENTER_X_RATIO
    }

    fun heroCenterY(screenHeight: Int): Float {
        val h = if (screenHeight > 0) screenHeight.toFloat() else 1080f
        return h * HERO_CENTER_Y_RATIO
    }
}

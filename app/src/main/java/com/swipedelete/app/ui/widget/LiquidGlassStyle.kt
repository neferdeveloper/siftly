package com.swipedelete.app.ui.widget

import android.graphics.Color
import androidx.annotation.ColorInt

/**
 * Kotlin port of liquid_glass_easy `LiquidGlassStyle` /
 * `LiquidGlassAppearance` + `LiquidGlassRefraction` (MIT).
 *
 * Lite path: frost tint + inner rim. Backdrop blur is [LiquidGlassView] (BlurView).
 */
data class LiquidGlassStyle(
    val shape: Shape = Shape.RoundRect,
    val cornerRadiusPx: Float = 24f,
    val appearance: Appearance = Appearance(),
    val refraction: Refraction = Refraction()
) {
    enum class Shape { RoundRect, Oval, Capsule }

    data class Appearance(
        @ColorInt val color: Int = 0x22FFFFFF,
        val saturation: Float = 1.0f,
        val blurSigma: Float = 3f,
        @ColorInt val stroke: Int = 0x26FFFFFF,
        val rimIntensity: Float = 0.55f,
        @ColorInt val rimColor: Int = Color.WHITE
    )

    data class Refraction(
        val distortion: Float = 0.1f,
        val distortionWidth: Float = 30f,
        val chromaticAberration: Float = 0.003f,
        val magnification: Float = 1.0f
    )

    companion object {
        val Regular = LiquidGlassStyle()
        val Clear = LiquidGlassStyle(
            appearance = Appearance(color = 0x14FFFFFF, rimIntensity = 0.4f)
        )
        val Card = LiquidGlassStyle(
            cornerRadiusPx = 28f,
            appearance = Appearance(color = 0x99262626.toInt(), stroke = 0x33FFFFFF, rimIntensity = 0.5f)
        )
        val Pill = LiquidGlassStyle(
            shape = Shape.Capsule,
            appearance = Appearance(color = 0xCC1A1A1A.toInt(), stroke = 0x40FFFFFF, rimIntensity = 0.7f)
        )
        val Circle = LiquidGlassStyle(
            shape = Shape.Oval,
            appearance = Appearance(color = 0x99262626.toInt(), stroke = 0x40FFFFFF, rimIntensity = 0.65f)
        )
        val Keep = LiquidGlassStyle(
            shape = Shape.Oval,
            appearance = Appearance(
                color = 0x668EFF71,
                stroke = 0x888EFF71.toInt(),
                rimColor = 0xFFE8FFD8.toInt(),
                rimIntensity = 0.8f
            )
        )
        val Delete = LiquidGlassStyle(
            shape = Shape.Oval,
            appearance = Appearance(
                color = 0x66FF7166,
                stroke = 0x88FF7166.toInt(),
                rimColor = 0xFFFFE0DC.toInt(),
                rimIntensity = 0.8f
            )
        )
    }
}

package com.skypractice.overlay.overlay

import android.graphics.Color

enum class VisualMode(val label: String, val shortLabel: String) {
    APPROACH("星环缩圈", "缩圈"),
    WATERFALL("治愈瀑布流", "瀑布")
}

enum class OverlaySkin(val label: String, val shortLabel: String) {
    STARLIGHT("云海星光", "星光"),
    DUSK("霞谷暗夜", "霞谷")
}

enum class KeyLabelMode(val label: String, val shortLabel: String) {
    SOLFEGE("简谱 1~7•", "简谱"),
    NUMBERS("数字 1~15", "数字"),
    MINIMAL("极简无字", "极简")
}

data class SkinPalette(
    val panelBg: Int,
    val panelSurface: Int,
    val panelBorder: Int,
    val primaryAccent: Int,
    val secondaryAccent: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val rowColors: IntArray,
    val hitLineColor: Int,
    val scoreBg: Int,
    val ringColor: Int,
    val guideLineColor: Int
)

object OverlayStyle {
    val STARLIGHT_PALETTE = SkinPalette(
        panelBg = Color.argb(232, 18, 28, 42),
        panelSurface = Color.argb(225, 34, 49, 68),
        panelBorder = Color.argb(140, 148, 226, 236),
        primaryAccent = Color.rgb(56, 238, 224),
        secondaryAccent = Color.rgb(255, 212, 102),
        textPrimary = Color.rgb(242, 248, 252),
        textMuted = Color.rgb(164, 186, 204),
        rowColors = intArrayOf(
            Color.rgb(66, 236, 224),  // Row 0: Moonlight Cyan
            Color.rgb(255, 212, 106), // Row 1: Starlight Gold
            Color.rgb(179, 157, 255)  // Row 2: Aurora Lavender
        ),
        hitLineColor = Color.rgb(255, 215, 110),
        scoreBg = Color.argb(205, 16, 25, 38),
        ringColor = Color.rgb(255, 218, 118),
        guideLineColor = Color.argb(135, 162, 240, 248)
    )

    val DUSK_PALETTE = SkinPalette(
        panelBg = Color.argb(234, 34, 21, 32),
        panelSurface = Color.argb(225, 58, 36, 52),
        panelBorder = Color.argb(145, 255, 182, 128),
        primaryAccent = Color.rgb(255, 166, 94),
        secondaryAccent = Color.rgb(255, 118, 144),
        textPrimary = Color.rgb(254, 244, 238),
        textMuted = Color.rgb(212, 178, 174),
        rowColors = intArrayOf(
            Color.rgb(255, 172, 92),  // Row 0: Valley Amber
            Color.rgb(255, 116, 142), // Row 1: Dusk Coral
            Color.rgb(255, 218, 128)  // Row 2: Sunset Peach Gold
        ),
        hitLineColor = Color.rgb(255, 186, 102),
        scoreBg = Color.argb(208, 32, 20, 30),
        ringColor = Color.rgb(255, 198, 118),
        guideLineColor = Color.argb(135, 255, 180, 140)
    )

    fun palette(skin: OverlaySkin): SkinPalette = when (skin) {
        OverlaySkin.STARLIGHT -> STARLIGHT_PALETTE
        OverlaySkin.DUSK -> DUSK_PALETTE
    }

    fun keyLabel(key: Int, mode: KeyLabelMode): String {
        if (key !in 0..14) return ""
        return when (mode) {
            KeyLabelMode.MINIMAL -> ""
            KeyLabelMode.NUMBERS -> (key + 1).toString()
            KeyLabelMode.SOLFEGE -> {
                val degree = key % 7 + 1
                when {
                    key >= 14 -> "$degree••"
                    key >= 7 -> "$degree•"
                    else -> degree.toString()
                }
            }
        }
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}

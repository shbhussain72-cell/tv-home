package com.shabbir.tvhome

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface

/** Fonts (OFL, bundled) and the two colour themes. */
object Fonts {
    private val cache = HashMap<String, Typeface>()
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }

    private fun load(file: String, wght: Int): Typeface = cache.getOrPut("$file$wght") {
        try {
            Typeface.Builder(ctx.assets, "fonts/$file").setFontVariationSettings("'wght' $wght").build()
        } catch (_: Throwable) { Typeface.DEFAULT }
    }

    fun inter(w: Int = 400) = load("inter.ttf", w)
    fun cormorant(w: Int = 600) = load("cormorant.ttf", w)
    fun bebas() = load("bebas.ttf", 400)
    fun playfair(w: Int = 500) = load("playfair.ttf", w)
    fun grotesk(w: Int = 400) = load("spacegrotesk.ttf", w)
}

data class Palette(
    val accent: Int,
    val text: Int,
    val sub: Int,
    val chipBg: Int,
    val cardBorder: Int,
    val glow: Int,
    val radius: Float,
    val display: () -> Typeface,
    val clockColor: Int,
    val overlayTop: Int,
    val overlayMid: Int,
    val overlayBottom: Int,
)

object Themes {
    val luxury = Palette(
        accent = Color.parseColor("#D9B96E"), text = Color.WHITE, sub = Color.parseColor("#E0FFFFFF"),
        chipBg = Color.parseColor("#990C0A06"), cardBorder = Color.parseColor("#D9B96E"), glow = Color.parseColor("#80D9B96E"),
        radius = 14f, display = { Fonts.cormorant(600) }, clockColor = Color.parseColor("#F3E6C4"),
        overlayTop = Color.parseColor("#8C000000"), overlayMid = Color.parseColor("#1A000000"), overlayBottom = Color.parseColor("#D1000000"),
    )
    val neon = Palette(
        accent = Color.parseColor("#FF4FA8"), text = Color.WHITE, sub = Color.parseColor("#E0FFFFFF"),
        chipBg = Color.parseColor("#8C3C0846"), cardBorder = Color.parseColor("#FF4FA8"), glow = Color.parseColor("#CCFF4FA8"),
        radius = 6f, display = { Fonts.bebas() }, clockColor = Color.WHITE,
        overlayTop = Color.parseColor("#8C2B0640"), overlayMid = Color.parseColor("#2EFF8A3D"), overlayBottom = Color.parseColor("#E614021E"),
    )
    val ocean = Palette(
        accent = Color.parseColor("#4FC3F7"), text = Color.WHITE, sub = Color.parseColor("#E0FFFFFF"),
        chipBg = Color.parseColor("#990A1A2A"), cardBorder = Color.parseColor("#4FC3F7"), glow = Color.parseColor("#804FC3F7"),
        radius = 18f, display = { Fonts.grotesk(500) }, clockColor = Color.parseColor("#E6F6FF"),
        overlayTop = Color.parseColor("#8C021220"), overlayMid = Color.parseColor("#1A021220"), overlayBottom = Color.parseColor("#D9021220"),
    )
    val emerald = Palette(
        accent = Color.parseColor("#34D399"), text = Color.WHITE, sub = Color.parseColor("#E0FFFFFF"),
        chipBg = Color.parseColor("#99061A12"), cardBorder = Color.parseColor("#34D399"), glow = Color.parseColor("#8034D399"),
        radius = 12f, display = { Fonts.playfair(500) }, clockColor = Color.parseColor("#E8FFF4"),
        overlayTop = Color.parseColor("#8C03140D"), overlayMid = Color.parseColor("#1A03140D"), overlayBottom = Color.parseColor("#D903140D"),
    )
    val rose = Palette(
        accent = Color.parseColor("#E8A9A0"), text = Color.WHITE, sub = Color.parseColor("#E0FFFFFF"),
        chipBg = Color.parseColor("#991E1414"), cardBorder = Color.parseColor("#E8A9A0"), glow = Color.parseColor("#80E8A9A0"),
        radius = 16f, display = { Fonts.cormorant(600) }, clockColor = Color.parseColor("#FBE9E5"),
        overlayTop = Color.parseColor("#8C1A0E0E"), overlayMid = Color.parseColor("#1A1A0E0E"), overlayBottom = Color.parseColor("#D91A0E0E"),
    )
    val mono = Palette(
        accent = Color.WHITE, text = Color.WHITE, sub = Color.parseColor("#CCFFFFFF"),
        chipBg = Color.parseColor("#99000000"), cardBorder = Color.WHITE, glow = Color.parseColor("#66FFFFFF"),
        radius = 4f, display = { Fonts.inter(300) }, clockColor = Color.WHITE,
        overlayTop = Color.parseColor("#99000000"), overlayMid = Color.parseColor("#26000000"), overlayBottom = Color.parseColor("#E6000000"),
    )
    val sunset = Palette(
        accent = Color.parseColor("#FFB25B"), text = Color.WHITE, sub = Color.parseColor("#E0FFFFFF"),
        chipBg = Color.parseColor("#992A1408"), cardBorder = Color.parseColor("#FFB25B"), glow = Color.parseColor("#80FFB25B"),
        radius = 14f, display = { Fonts.inter(700) }, clockColor = Color.parseColor("#FFF3E2"),
        overlayTop = Color.parseColor("#8C2A1004"), overlayMid = Color.parseColor("#262A1004"), overlayBottom = Color.parseColor("#D92A1004"),
    )

    /** id -> display name, palette */
    val ALL = linkedMapOf(
        "luxury" to ("Luxury" to luxury), "neon" to ("Neon sunset" to neon), "ocean" to ("Ocean" to ocean),
        "emerald" to ("Emerald" to emerald), "rose" to ("Rose gold" to rose), "mono" to ("Mono" to mono), "sunset" to ("Sunset" to sunset),
    )
    fun current() = ALL[Prefs.theme]?.second ?: luxury
    fun currentName() = ALL[Prefs.theme]?.first ?: "Luxury"
}

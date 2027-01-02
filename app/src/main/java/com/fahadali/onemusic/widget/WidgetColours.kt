package com.fahadali.onemusic.widget

import com.fahadali.onemusic.ui.player.BarTint
import com.fahadali.onemusic.ui.player.now.ArtworkTint

/**
 * A widget's colours, each as a [Shade]: its value on a light home screen and on a dark one. The launcher picks between them as the
 * phone's dark mode changes (Android 12 and later), so a widget that follows the phone needs no update to switch. A widget set to
 * light or dark has the same value in both.
 *
 * The card is drawn as One UI's own widgets draw theirs, in two layers that together make the chosen opacity: the root
 * (`@android:id/background`) gets a faint translucent colour, [tint], which One UI Home blurs the wallpaper behind, and the card over it
 * ([surface], shown at [surfaceAlpha]) brings the rest. The card is One UI's card tone (#FCFCFF by day, #17171A at night), or with
 * [WidgetLook.colourful] the plain mean of the song's cover, a tenth darker at night, as One UI's music widget takes it: the widget
 * reads as the same material as the picture in it. White or near-black is written on it by the lightness of the colour, or of the
 * wallpaper where less than half of the card is there, and the card gives way a little until that reads (4.5:1).
 *
 * Pure (colours are ARGB Ints), so it runs in plain JVM tests.
 */
data class WidgetColours(
    /** The root's faint colour, alpha included (transparent with no card, or a card with nothing showing through it). */
    val tint: Shade,
    /** The card's colour, opaque. */
    val surface: Shade,
    /** How much of [surface] shows over [tint], 0 to 255. */
    val surfaceAlpha: Int,
    val text: Shade,
    val secondary: Shade,
    val icon: Shade,
    /** The play / pause glyph on its disc, which is [icon]. */
    val onIcon: Shade,
    /** The progress line's track, under its fill ([icon]). */
    val track: Shade,
    /** The cover's box while it has no picture. */
    val coverFill: Shade,
) {
    /** The same widget with its title and buttons on the foot of its cover ([WidgetArt.Strip]), and nothing behind the picture. */
    fun on(strip: WidgetArt.Strip): WidgetColours {
        fun both(colour: Int) = Shade(colour, colour)
        return copy(
            tint = both(0), surfaceAlpha = 0, text = both(strip.ink), icon = both(strip.ink),
            onIcon = both(ArtworkTint.readable(strip.colour, strip.ink, ArtworkTint.CONTROL_CONTRAST)),
        )
    }

    data class Shade(val light: Int, val dark: Int) {
        fun pick(night: Boolean) = if (night) dark else light
    }

    companion object {

        /**
         * [look]'s colours, on a song whose cover is [cover] on the whole (null: no cover, or not read yet), over a wallpaper that is
         * mostly [wallpaper] (null: not known). [frosted]: the launcher may blur the wallpaper behind the root (Android 12 and later);
         * before, the root stays clear and the card alone makes the opacity.
         */
        fun of(look: WidgetLook, cover: Int?, wallpaper: Int? = null, frosted: Boolean = true): WidgetColours {
            val tint = cover.takeIf { look.colourful }
            val noCard = !look.background
            val opacity = opacity(look)
            val behind = wallpaper ?: UNKNOWN_WALLPAPER
            val most = opacity >= MOST
            // White by day and by night alike, or near-black; null: by the theme.
            val white: Boolean? = when {
                // The cover's colour, where there is more of it than of the wallpaper.
                tint != null && most -> dark(tint)
                // Little or nothing of a card: the wallpaper is what the text stands on.
                !most && wallpaper != null && look.theme == WidgetLook.Theme.SYSTEM -> dark(wallpaper)
                else -> null
            }
            val day = one(night = if (tint == null && white != null) white else false, tint, noCard, white, opacity, behind)
            val night = one(night = if (tint == null && white != null) white else true, tint, noCard, white, opacity, behind)
            val light = when (look.theme) {
                WidgetLook.Theme.DARK -> night
                else -> day
            }
            val dark = when (look.theme) {
                WidgetLook.Theme.LIGHT -> day
                else -> night
            }
            fun shade(role: (Flat) -> Int) = Shade(role(light), role(dark))
            val share = if (frosted) tintShare(opacity, colourful = tint != null) else 0f
            val tintAlpha = (share * 255 + 0.5f).toInt()
            return WidgetColours(
                tint = Shade(withAlpha(light.wash, tintAlpha), withAlpha(dark.wash, tintAlpha)),
                surface = shade(Flat::surface),
                surfaceAlpha = surfaceAlpha(opacity, share),
                text = shade(Flat::text),
                secondary = shade(Flat::secondary),
                icon = shade(Flat::icon),
                onIcon = shade(Flat::onIcon),
                track = shade(Flat::track),
                coverFill = shade(Flat::coverFill),
            )
        }

        /** How solid [look]'s card is on the whole, 0 (there is none) to 1. */
        fun opacity(look: WidgetLook): Float = if (look.background) look.opacity.coerceIn(0, 100) / 100f else 0f

        /**
         * The share of the opacity the root's faint colour carries (what One UI Home blurs the wallpaper behind): [BLUR_TINT], a
         * little less for the song's colour so it does not muddy the blur. None for an opaque card (nothing shows through) or no card.
         */
        fun tintShare(opacity: Float, colourful: Boolean): Float {
            if (opacity <= 0f || opacity >= 1f) return 0f
            return minOf(opacity, if (colourful) COLOURFUL_TINT else BLUR_TINT)
        }

        /** The card's alpha (0 to 255) over a root tint of [tintShare], so that the two together make the [opacity]. */
        fun surfaceAlpha(opacity: Float, tintShare: Float): Int {
            if (opacity <= 0f) return 0
            return (((opacity - tintShare) / (1f - tintShare)).coerceIn(0f, 1f) * 255 + 0.5f).toInt()
        }

        private class Flat(
            val wash: Int, val surface: Int, val text: Int, val secondary: Int, val icon: Int, val onIcon: Int, val track: Int, val coverFill: Int,
        )

        private fun one(night: Boolean, cover: Int?, noCard: Boolean, fixed: Boolean?, opacity: Float, behind: Int): Flat {
            val white = fixed ?: night
            val ink = if (white) WHITE else INK
            // What shows through counts only where the ink was chosen with it.
            val seen = if (cover != null && fixed != null) opacity else 1f
            val base = when {
                cover == null -> if (night) SURFACE_DARK else SURFACE_LIGHT
                else -> held(cover, ink, seen, behind).let { if (night && white) ArtworkTint.blend(it, BLACK, NIGHT_DIM) or OPAQUE else it }
            }
            val stands = over(base, behind, seen)
            val text = ArtworkTint.readable(ink, stands, ArtworkTint.TEXT_CONTRAST)
            // With no card the text stands on the wallpaper: the grey line is kept nearer the text's own colour.
            val secondary = if (noCard) {
                withAlpha(text, NO_CARD_SECONDARY_ALPHA)
            } else {
                val faint = withAlpha(ink, if (cover != null) NO_CARD_SECONDARY_ALPHA else SECONDARY_ALPHA)
                ArtworkTint.readable(BarTint.over(faint, stands), stands, if (cover != null) COVER_SECONDARY_CONTRAST else ArtworkTint.TEXT_CONTRAST)
            }
            return Flat(
                wash = base,
                surface = base,
                text = text,
                secondary = secondary,
                icon = text,
                // The card's colour, as far as it reads on the disc (what shows through the card does not show through that).
                onIcon = if (noCard) (if (white) INK else WHITE) else ArtworkTint.readable(base, text, ArtworkTint.CONTROL_CONTRAST),
                track = withAlpha(text, TRACK_ALPHA),
                coverFill = ArtworkTint.blend(base, text, COVER_FILL_MIX) or OPAQUE,
            )
        }

        /** [colour] at [opacity] with [behind] through it. */
        private fun over(colour: Int, behind: Int, opacity: Float) = ArtworkTint.blend(behind, colour, opacity) or OPAQUE

        /** Whether white goes on [colour] rather than near-black. */
        private fun dark(colour: Int) = ArtworkTint.luminance(colour) < WHITE_BELOW

        /** [colour] drawn away from [ink] just until the ink reads on it with [behind] through it. */
        private fun held(colour: Int, ink: Int, opacity: Float, behind: Int): Int {
            val away = if (ink == WHITE) BLACK else WHITE
            var share = 0f
            var held = colour or OPAQUE
            while (share < HOLD_MOST && ArtworkTint.contrast(ink, over(held, behind, opacity)) < ArtworkTint.TEXT_CONTRAST) {
                share += HOLD_STEP
                held = ArtworkTint.blend(colour, away, share) or OPAQUE
            }
            return held
        }

        private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

        private const val OPAQUE = 0xFF000000.toInt()
        const val WHITE = 0xFFFCFCFF.toInt()
        const val INK = 0xFF010102.toInt()
        private const val BLACK = 0xFF000000.toInt()

        /** White goes on what is darker than this (relative luminance), near-black on the rest. */
        private const val WHITE_BELOW = 0.3f
        /** A card at least this solid decides the ink; below it the wallpaper does. */
        private const val MOST = 0.5f
        /** How much darker the cover's colour is at night. */
        private const val NIGHT_DIM = 0.1f
        private const val HOLD_STEP = 0.02f
        /** The cover's colour is kept recognisable, however little of the card there is to carry the text. */
        private const val HOLD_MOST = 0.7f
        /** A wallpaper nobody has told of: a middling grey. */
        private const val UNKNOWN_WALLPAPER = 0xFF7F7F7F.toInt()
        /** One UI's widget card tone. */
        const val SURFACE_LIGHT = 0xFFFCFCFF.toInt()
        const val SURFACE_DARK = 0xFF17171A.toInt()

        /** The root's faint colour, as a share of the card's opacity (see [tintShare]). */
        const val BLUR_TINT = 0.15f
        const val COLOURFUL_TINT = 0.1f

        private const val SECONDARY_ALPHA = 0xB3
        private const val COVER_SECONDARY_CONTRAST = 3.6
        private const val NO_CARD_SECONDARY_ALPHA = 0xCC
        private const val TRACK_ALPHA = 0x4D
        private const val COVER_FILL_MIX = 0.14f
    }
}

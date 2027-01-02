package org.jouleon.android.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.max

/**
 * Where the input bubble, its menu and its message lie on the screen. Pure geometry in px; the
 * position is kept as a fraction of the free way, so that it also fits after the device is turned.
 */
internal object BubblePlacement {
    /** Top left corner of a bubble with side [bubble] in [area] at [fraction] (0 to 1 in x and y). */
    fun corner(fraction: Offset, area: Size, bubble: Float, margin: Float): Offset {
        val free = free(area, bubble, margin)
        return Offset(margin + fraction.x.coerceIn(0f, 1f) * free.width, margin + fraction.y.coerceIn(0f, 1f) * free.height)
    }

    /** Fraction after a drag by [delta] px from [fraction]; the bubble stays on the screen. */
    fun dragged(fraction: Offset, delta: Offset, area: Size, bubble: Float, margin: Float): Offset {
        val free = free(area, bubble, margin)
        fun moved(f: Float, d: Float, way: Float) = if (way <= 0f) f else (f + d / way).coerceIn(0f, 1f)
        return Offset(moved(fraction.x, delta.x, free.width), moved(fraction.y, delta.y, free.height))
    }

    /**
     * Top left corner of the menu with size [menu]: beside the bubble at [at] where there is room, else
     * above or below it. The menu always stays on the screen.
     */
    fun menu(at: Offset, menu: Size, area: Size, bubble: Float, margin: Float): Offset {
        val beside = when {
            at.x - margin - menu.width >= margin -> at.x - margin - menu.width
            at.x + bubble + margin + menu.width <= area.width - margin -> at.x + bubble + margin
            else -> null
        }
        return if (beside != null) {
            inside(Offset(beside, at.y + bubble / 2f - menu.height / 2f), menu, area, margin)
        } else {
            aboveOrBelow(at, menu, area, bubble, margin)
        }
    }

    /** Top left corner of [box] above the bubble at [at], or below it where there is no room. */
    fun aboveOrBelow(at: Offset, box: Size, area: Size, bubble: Float, margin: Float): Offset {
        val above = at.y - margin - box.height
        val y = if (above >= margin) above else at.y + bubble + margin
        return inside(Offset(at.x + bubble / 2f - box.width / 2f, y), box, area, margin)
    }

    private fun free(area: Size, bubble: Float, margin: Float) =
        Size(max(0f, area.width - bubble - 2 * margin), max(0f, area.height - bubble - 2 * margin))

    private fun inside(corner: Offset, box: Size, area: Size, margin: Float) = Offset(
        corner.x.coerceIn(margin, max(margin, area.width - box.width - margin)),
        corner.y.coerceIn(margin, max(margin, area.height - box.height - margin)),
    )
}

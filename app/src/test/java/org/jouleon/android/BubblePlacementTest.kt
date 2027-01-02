package org.jouleon.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.jouleon.android.layout.DrawTool
import org.jouleon.android.ui.BubblePlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblePlacementTest {
    private val portrait = Size(1000f, 2000f)
    private val landscape = Size(2000f, 1000f)
    private val bubble = 150f
    private val margin = 20f

    private fun assertInside(corner: Offset, box: Size, area: Size) {
        assertTrue("$corner", corner.x >= margin && corner.y >= margin)
        assertTrue("$corner", corner.x + box.width <= area.width - margin && corner.y + box.height <= area.height - margin)
    }

    @Test
    fun `a drag moves the bubble by the way of the finger`() {
        val before = BubblePlacement.corner(Offset(0.5f, 0.5f), portrait, bubble, margin)
        val place = BubblePlacement.dragged(Offset(0.5f, 0.5f), Offset(100f, -250f), portrait, bubble, margin)
        val after = BubblePlacement.corner(place, portrait, bubble, margin)
        assertEquals(before.x + 100f, after.x, 0.1f)
        assertEquals(before.y - 250f, after.y, 0.1f)
    }

    @Test
    fun `the bubble stays on the screen after a far drag and after a turn of the device`() {
        val place = BubblePlacement.dragged(Offset(0.5f, 0.5f), Offset(9000f, 9000f), portrait, bubble, margin)
        for (area in listOf(portrait, landscape)) {
            assertInside(BubblePlacement.corner(place, area, bubble, margin), Size(bubble, bubble), area)
        }
    }

    @Test
    fun `a drag before the screen is measured keeps the place`() {
        assertEquals(Offset(1f, 0.8f), BubblePlacement.dragged(Offset(1f, 0.8f), Offset(50f, 50f), Size.Zero, bubble, margin))
    }

    @Test
    fun `the menu stays on the screen and never covers the bubble where there is room`() {
        val menu = Size(600f, 900f)
        for (x in 0..10) for (y in 0..10) for (area in listOf(portrait, landscape)) {
            val at = BubblePlacement.corner(Offset(x / 10f, y / 10f), area, bubble, margin)
            val corner = BubblePlacement.menu(at, menu, area, bubble, margin)
            assertInside(corner, menu, area)
            val isBeside = corner.x + menu.width <= at.x || corner.x >= at.x + bubble
            val isAboveOrBelow = corner.y + menu.height <= at.y || corner.y >= at.y + bubble
            val hasRoom = at.x - margin >= menu.width + margin || area.width - at.x - bubble >= menu.width + 2 * margin ||
                at.y >= menu.height + 2 * margin || area.height - at.y - bubble >= menu.height + 2 * margin
            if (hasRoom) assertTrue("bubble at $at, menu at $corner", isBeside || isAboveOrBelow)
        }
    }

    @Test
    fun `a message lies above the bubble, or below it at the top of the screen`() {
        val message = Size(700f, 90f)
        for (y in listOf(0f, 1f)) {
            val at = BubblePlacement.corner(Offset(1f, y), portrait, bubble, margin)
            val corner = BubblePlacement.aboveOrBelow(at, message, portrait, bubble, margin)
            assertInside(corner, message, portrait)
            assertTrue(corner.y + message.height <= at.y || corner.y >= at.y + bubble)
        }
    }

    @Test
    fun `the line of each tool starts with its full name, as the tools have no text`() {
        for (tool in DrawTool.entries) for (isEnglish in listOf(true, false)) {
            val name = tool.hint(isEnglish).substringBefore(":")
            assertTrue("$tool: $name", name.length >= 4 && ':' in tool.hint(isEnglish))
        }
    }
}

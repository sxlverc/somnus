package dev.somnus.app

import androidx.compose.ui.graphics.Color
import dev.somnus.app.ui.theme.Accent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * The accent is persisted by string id, so a rename would silently reset
 * everyone's choice to the default. These pin the ids down.
 */
class AccentTest {

    @Test
    fun `every accent round-trips through its id`() {
        Accent.entries.forEach { accent ->
            assertEquals(accent, Accent.fromId(accent.id))
        }
    }

    @Test
    fun `unknown and missing ids fall back to the default`() {
        assertEquals(Accent.DEFAULT, Accent.fromId(null))
        assertEquals(Accent.DEFAULT, Accent.fromId(""))
        assertEquals(Accent.DEFAULT, Accent.fromId("chartreuse"))
    }

    @Test
    fun `ids are unique`() {
        val ids = Accent.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `the default is one of the entries`() {
        assertTrue(Accent.DEFAULT in Accent.entries)
        assertNotNull(Accent.fromId(Accent.DEFAULT.id))
    }

    /**
     * Picked by eye, the four were not equally bright: the green came out
     * 47% more luminous than the lavender, because luminance is mostly the
     * green channel. Switching accent would then have changed how bright the
     * app feels, not just its colour. These two tests hold that line, since
     * nobody will spot it reviewing a hex code.
     */
    @Test
    fun `every accent is dim enough for a dark room`() {
        Accent.entries.forEach { accent ->
            assertTrue(
                "${accent.id} is too bright at ${luminance(accent.accent)}",
                luminance(accent.accent) < 0.30,
            )
            assertTrue(
                "${accent.id} dim is too bright at ${luminance(accent.dim)}",
                luminance(accent.dim) < 0.15,
            )
        }
    }

    @Test
    fun `the accents are all the same brightness`() {
        listOf(
            Accent.entries.map { luminance(it.accent) },
            Accent.entries.map { luminance(it.dim) },
        ).forEach { values ->
            assertTrue(
                "luminance spread too wide: $values",
                values.max() / values.min() < 1.05,
            )
        }
    }

    /**
     * WCAG relative luminance. Channels must be linearised first: averaging
     * raw sRGB bytes overstates how bright a colour actually is.
     */
    private fun luminance(c: Color): Double {
        fun lin(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }
}

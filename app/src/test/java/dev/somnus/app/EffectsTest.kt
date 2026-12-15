package dev.somnus.app

import dev.somnus.app.audio.Effects
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class EffectsTest {

    @Test
    fun `nothing set is neutral, so the processing can be skipped`() {
        assertTrue(Effects.NONE.isNeutral)
        assertFalse(Effects(enclosure = 0.01f).isNeutral)
        assertFalse(Effects(distance = 0.01f).isNeutral)
        assertFalse(Effects(reverb = 0.01f).isNeutral)
    }

    @Test
    fun `out of range values are clamped rather than trusted`() {
        // These come back off disk, where a bad write or an older build could
        // have left anything; a distance of 40 would silence the mix.
        val wild = Effects(enclosure = 5f, distance = -3f, reverb = 2f).coerced()
        assertEquals(1f, wild.enclosure, 0f)
        assertEquals(0f, wild.distance, 0f)
        assertEquals(1f, wild.reverb, 0f)
    }

    @Test
    fun `distance both darkens and quietens`() {
        // Doing only one of the two is a volume knob wearing a different
        // label. Both have to move together or it does not read as distance.
        val far = Effects(distance = 1f)
        assertTrue("distance should muffle", far.distanceEnclosure > 0f)
        assertTrue("distance should attenuate", far.distanceGain < 1f)
    }

    @Test
    fun `being here changes nothing`() {
        val here = Effects(distance = 0f)
        assertEquals(0f, here.distanceEnclosure, 0f)
        assertEquals(1f, here.distanceGain, 0f)
    }

    @Test
    fun `full distance stops short of silence and of full enclosure`() {
        val far = Effects(distance = 1f)
        // Room to be both distant and shut in; if distance alone reached the
        // enclosed extreme, the enclosure slider would have nothing left to do.
        assertTrue("full distance must leave headroom for enclosure", far.distanceEnclosure < 1f)
        // The far end of the control has to remain audible, or the top of the
        // travel is a mute with extra steps.
        val drop = -20f * log10(far.distanceGain)
        assertTrue("full distance should not be near-silent (was -$drop dB)", drop < 15f)
        assertTrue("full distance should be clearly quieter (was -$drop dB)", drop > 3f)
    }

    @Test
    fun `distance derivations are clamped at the extremes too`() {
        // Read through the getters, which coerce, rather than assuming the
        // value was cleaned on the way in.
        assertEquals(0f, Effects(distance = -2f).distanceEnclosure, 0f)
        assertEquals(1f, Effects(distance = -2f).distanceGain, 0f)
        assertEquals(
            Effects(distance = 1f).distanceGain,
            Effects(distance = 9f).distanceGain,
            0f,
        )
    }

    @Test
    fun `effects survive a round trip through storage`() {
        // They are persisted as JSON next to the mix; a change to the field
        // names would otherwise silently reset everyone's settings.
        val json = Json { ignoreUnknownKeys = true }
        val original = Effects(enclosure = 0.3f, distance = 0.6f, reverb = 0.8f)
        val restored = json.decodeFromString<Effects>(json.encodeToString(original))
        assertEquals(original, restored)
    }

    @Test
    fun `a stored value missing a field falls back to neutral`() {
        // Written by a build that predates reverb, say.
        val json = Json { ignoreUnknownKeys = true }
        val restored = json.decodeFromString<Effects>("""{"enclosure":0.5}""")
        assertEquals(0.5f, restored.enclosure, 0f)
        assertEquals(0f, restored.distance, 0f)
        assertEquals(0f, restored.reverb, 0f)
    }
}

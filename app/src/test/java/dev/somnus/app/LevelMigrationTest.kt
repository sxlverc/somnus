package dev.somnus.app

import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.Sound
import dev.somnus.app.data.LevelMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class LevelMigrationTest {

    private companion object {
        val V1_IDS = setOf(
            "rain", "thunderstorm", "muffled_rain", "car", "wipers", "campfire",
            "fireplace", "rainforest", "wind", "ocean", "stream", "crickets",
        )
    }

    private fun db(gain: Float) = 20f * log10(gain)

    private fun migrated(sound: Sound, volume: Float): Float =
        LevelMigration.migrate(Mix(listOf(Layer(sound, volume))), LevelMigration.UNVERSIONED)
            .layers.single().volume

    /** The recordings that existed in levels version 1, so may be in an old mix. */
    private val v1Sounds = Sound.entries.filter { it.id in V1_IDS }

    @Test
    fun `every recording from version 1 has an old default and a measured change`() {
        // A sound missing from either table would silently skip migration and
        // come back at whatever level its file now happens to be.
        assertEquals(V1_IDS.size, v1Sounds.size)
        v1Sounds.forEach {
            assertTrue("${it.id} has no v1 default", it.id in LevelMigration.V1_DEFAULTS)
            assertTrue("${it.id} has no v2 change", it.id in LevelMigration.V2_CHANGE_DB)
        }
    }

    @Test
    fun `recordings added after version 1 are left alone`() {
        // No mix saved before them can contain them, and they were mastered
        // to the version 2 level from the start.
        Sound.entries.filter { !it.isGenerated && it.id !in V1_IDS }.forEach {
            assertEquals(it.id, 0.33f, migrated(it, 0.33f), 0f)
        }
    }

    @Test
    fun `an untouched layer moves to the new default`() {
        // Campfire sat at 1.00 - the most the slider could give - and was still
        // far too quiet. Keeping it there faithfully would keep the bug.
        assertEquals(Sound.CAMPFIRE.defaultVolume, migrated(Sound.CAMPFIRE, 1.00f), 0f)
        assertEquals(Sound.CRICKETS.defaultVolume, migrated(Sound.CRICKETS, 0.39f), 0f)
    }

    @Test
    fun `a moved slider sounds as loud as it did`() {
        // File level plus slider gain is what is heard; that sum must not move.
        v1Sounds.forEach { sound ->
            val before = 0.2f
            val after = migrated(sound, before)
            val change = LevelMigration.V2_CHANGE_DB.getValue(sound.id)
            if (after < 1f) {
                assertEquals(sound.id, db(before), db(after) + change, 0.01f)
            }
        }
    }

    @Test
    fun `a sound whose file got louder never comes back louder`() {
        // The case the migration exists for: a campfire a user had turned up
        // to make up for the old file must not arrive 21 dB hotter at night.
        val before = 0.7f
        val after = migrated(Sound.CAMPFIRE, before)
        val heardBefore = db(before) + 0f
        val heardAfter = db(after) + LevelMigration.V2_CHANGE_DB.getValue("campfire")
        assertTrue("campfire got louder: $heardBefore -> $heardAfter", heardAfter <= heardBefore + 0.01f)
    }

    @Test
    fun `gains stay on the slider`() {
        // Crickets' file went down, so a high slider would need more than 1.
        val after = migrated(Sound.CRICKETS, 0.95f)
        assertTrue(after in 0f..1f)
    }

    @Test
    fun `generated noise is untouched`() {
        assertEquals(0.33f, migrated(Sound.BROWN_NOISE, 0.33f), 0f)
        assertEquals(0.60f, migrated(Sound.PINK_NOISE, 0.60f), 0f)
    }

    @Test
    fun `already migrated mixes are left alone`() {
        // Running it twice would turn every moved slider down twice.
        val mix = Mix(listOf(Layer(Sound.CAMPFIRE, 0.7f)))
        assertSame(mix, LevelMigration.migrate(mix, LevelMigration.CURRENT))
    }

    @Test
    fun `the enclosing sounds keep their defaults`() {
        // Their slider is also how muffled everything else is, so their
        // default position must not move.
        assertEquals(0.45f, Sound.CAR.defaultVolume, 0f)
        assertEquals(0.89f, Sound.MUFFLED_RAIN.defaultVolume, 0f)
        assertEquals(0.45f, migrated(Sound.CAR, 0.45f), 0f)
    }
}

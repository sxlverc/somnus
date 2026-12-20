package dev.somnus.app

import dev.somnus.app.audio.Effects
import dev.somnus.app.audio.Layer
import dev.somnus.app.audio.Mix
import dev.somnus.app.audio.Sound
import dev.somnus.app.data.LevelMigration
import dev.somnus.app.data.MixCodec
import dev.somnus.app.data.SavedMix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixCodecTest {

    private val mix = Mix(listOf(Layer(Sound.RAIN, 0.5f), Layer(Sound.FIREPLACE, 0.3f)))

    @Test
    fun `a saved mix keeps its effects`() {
        val saved = listOf(SavedMix("Cabin", mix, Effects(enclosure = 0.4f, distance = 0.2f, reverb = 0.6f)))
        val back = MixCodec.decodeSaved(MixCodec.encodeSaved(saved), LevelMigration.CURRENT)
        assertEquals(saved, back)
    }

    @Test
    fun `effects that are all off are kept, so loading turns effects off`() {
        val saved = listOf(SavedMix("Plain", mix, Effects.NONE))
        val back = MixCodec.decodeSaved(MixCodec.encodeSaved(saved), LevelMigration.CURRENT)!!
        assertEquals(Effects.NONE, back.single().effects)
    }

    @Test
    fun `a mix saved without effects loads without them`() {
        val saved = listOf(SavedMix("No effects", mix, null))
        val back = MixCodec.decodeSaved(MixCodec.encodeSaved(saved), LevelMigration.CURRENT)!!
        assertNull(back.single().effects)
    }

    @Test
    fun `mixes saved before effects were saved still load, and leave effects alone`() {
        // Exactly what 0.6.0 writes.
        val stored = """{"mixes":[{"name":"Old","mix":{"layers":[{"id":"rain","volume":0.5}]}}]}"""
        val back = MixCodec.decodeSaved(stored, LevelMigration.CURRENT)!!.single()
        assertEquals("Old", back.name)
        assertEquals(Mix(listOf(Layer(Sound.RAIN, 0.5f))), back.mix)
        assertNull(back.effects)
    }

    @Test
    fun `stored effects out of range are clamped`() {
        val stored = """{"mixes":[{"name":"Odd","mix":{"layers":[]},"effects":{"enclosure":3.0,"reverb":-1.0}}]}"""
        val effects = MixCodec.decodeSaved(stored, LevelMigration.CURRENT)!!.single().effects!!
        assertEquals(Effects(enclosure = 1f, distance = 0f, reverb = 0f), effects)
    }

    @Test
    fun `a sound this version does not know is dropped, not the whole mix`() {
        val stored = """{"mixes":[{"name":"Future","mix":{"layers":[{"id":"rain","volume":0.5},{"id":"tuba","volume":0.9}]}}]}"""
        val back = MixCodec.decodeSaved(stored, LevelMigration.CURRENT)!!.single()
        assertEquals(Mix(listOf(Layer(Sound.RAIN, 0.5f))), back.mix)
    }

    @Test
    fun `unreadable storage is reported, so it is left untouched`() {
        assertNull(MixCodec.decodeSaved("not json", LevelMigration.CURRENT))
        assertNull(MixCodec.decodeMix("{", LevelMigration.CURRENT))
    }

    @Test
    fun `migrating old saved mixes keeps their effects`() {
        val effects = Effects(reverb = 0.5f)
        val stored = MixCodec.encodeSaved(listOf(SavedMix("Fire", Mix(listOf(Layer(Sound.CAMPFIRE, 1.0f))), effects)))
        val back = MixCodec.decodeSaved(stored, LevelMigration.UNVERSIONED)!!.single()
        assertEquals(effects, back.effects)
        assertEquals(Sound.CAMPFIRE.defaultVolume, back.mix.layers.single().volume, 0f)
    }
}

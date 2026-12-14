package dev.somnus.app

import dev.somnus.app.update.UpdateChecker.isNewer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun `a higher version is newer`() {
        assertTrue(isNewer("0.2.0", "0.1.0"))
        assertTrue(isNewer("1.0.0", "0.9.9"))
        assertTrue(isNewer("0.1.1", "0.1.0"))
    }

    @Test
    fun `the same version is not an update`() {
        assertFalse(isNewer("0.1.0", "0.1.0"))
    }

    @Test
    fun `an older version is never offered`() {
        // Rolling someone backwards would be worse than not updating at all.
        assertFalse(isNewer("0.1.0", "0.2.0"))
        assertFalse(isNewer("0.9.9", "1.0.0"))
    }

    @Test
    fun `versions compare numerically, not as text`() {
        // The bug this guards: as strings, "0.10.0" sorts below "0.9.0", so
        // a textual compare silently stops offering updates after the ninth
        // minor release and nobody notices for months.
        assertTrue(isNewer("0.10.0", "0.9.0"))
        assertTrue(isNewer("0.2.10", "0.2.9"))
        assertFalse(isNewer("0.9.0", "0.10.0"))
    }

    @Test
    fun `a leading v is ignored`() {
        assertTrue(isNewer("v0.2.0", "0.1.0"))
        assertFalse(isNewer("v0.1.0", "0.1.0"))
    }

    @Test
    fun `differing lengths are treated as trailing zeroes`() {
        assertFalse(isNewer("1.0", "1.0.0"))
        assertTrue(isNewer("1.0.1", "1.0"))
    }

    @Test
    fun `junk does not crash or offer a bogus update`() {
        assertFalse(isNewer("", "0.1.0"))
        assertFalse(isNewer("not-a-version", "0.1.0"))
        assertTrue(isNewer("0.2.0-beta", "0.1.0"))
    }
}

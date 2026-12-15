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

    // ------------------------------------------------- the beta channel

    @Test
    fun `a stable release supersedes the beta that led to it`() {
        // The trap the beta channel would otherwise be. Reading the version by
        // taking digits and dots until something else turned 0.7.0-beta.1 into
        // 0.7.0 - equal to the release, so not an update - and anyone who
        // tried one beta would sit on it until the version after next.
        assertTrue(isNewer("0.7.0", "0.7.0-beta.1"))
        assertTrue(isNewer("0.7.0", "0.7.0-rc.2"))
    }

    @Test
    fun `a beta never replaces the finished version of itself`() {
        assertFalse(isNewer("0.7.0-beta.1", "0.7.0"))
    }

    @Test
    fun `later betas of the same version are offered`() {
        assertTrue(isNewer("0.7.0-beta.2", "0.7.0-beta.1"))
        assertFalse(isNewer("0.7.0-beta.1", "0.7.0-beta.2"))
    }

    @Test
    fun `beta numbers compare numerically too`() {
        // Same bug as 0.10.0 against 0.9.0, one level down, and it bites after
        // nine betas rather than after nine releases - so sooner, in practice.
        assertTrue(isNewer("0.7.0-beta.10", "0.7.0-beta.9"))
        assertFalse(isNewer("0.7.0-beta.9", "0.7.0-beta.10"))
    }

    @Test
    fun `a beta of a higher version still wins`() {
        // Someone on the beta channel asked for the newest thing, even unfinished.
        assertTrue(isNewer("0.8.0-beta.1", "0.7.0"))
        assertFalse(isNewer("0.7.0", "0.8.0-beta.1"))
    }

    @Test
    fun `named stages order as text when they are not numbers`() {
        assertTrue(isNewer("0.7.0-beta", "0.7.0-alpha"))
        assertTrue(isNewer("0.7.0-rc", "0.7.0-beta"))
        assertFalse(isNewer("0.7.0-alpha", "0.7.0-beta"))
    }

    @Test
    fun `a numbered stage precedes a named one, and fewer fields precede more`() {
        // Semver's rule, worth pinning: the shorter is the earlier when every
        // field they share is equal.
        assertTrue(isNewer("0.7.0-beta.1.1", "0.7.0-beta.1"))
        assertFalse(isNewer("0.7.0-beta.1", "0.7.0-beta.1.1"))
    }

    @Test
    fun `build metadata carries no weight`() {
        // Two builds of the same source are the same version.
        assertFalse(isNewer("0.7.0+2", "0.7.0+1"))
        assertFalse(isNewer("0.7.0+1", "0.7.0"))
        assertTrue(isNewer("0.7.1+1", "0.7.0+9"))
    }

    @Test
    fun `the plain releases still compare as they always did`() {
        // The beta rules must not have changed the ordinary case.
        assertTrue(isNewer("0.6.0", "0.5.0"))
        assertFalse(isNewer("0.5.0", "0.6.0"))
        assertFalse(isNewer("0.6.0", "0.6.0"))
    }
}

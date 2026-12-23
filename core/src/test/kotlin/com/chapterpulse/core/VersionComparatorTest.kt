package com.chapterpulse.core

import com.chapterpulse.core.update.VersionComparator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun detectsNewerReleaseVersionsAccurately() {
        assertTrue(VersionComparator.isNewerVersion("v1.1.0", "1.0.1"))
        assertTrue(VersionComparator.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(VersionComparator.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(VersionComparator.isNewerVersion("v1.2.0", "1.2.0-beta.1"))
    }

    @Test
    fun treatsSameOrOlderVersionsAsUpToDate() {
        assertFalse(VersionComparator.isNewerVersion("v1.1.0", "1.1.0"))
        assertFalse(VersionComparator.isNewerVersion("1.0.1", "1.1.0"))
        assertFalse(VersionComparator.isNewerVersion("v1.2.0-beta.1", "1.2.0"))
    }
}

package com.samluiz.gyst.domain.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppUpdateSemVerTest {
    @Test
    fun comparesCoreSemanticVersions() {
        assertTrue(compareSemVer("1.6.0", "1.5.4") > 0)
        assertTrue(compareSemVer("v2.0.0", "1.9.9") > 0)
        assertEquals(0, compareSemVer("1.5.4", "v1.5.4"))
        assertTrue(compareSemVer("1.5.3", "1.5.4") < 0)
    }

    @Test
    fun preReleaseVersionsSortLowerThanFinalRelease() {
        assertTrue(compareSemVer("1.6.0-rc1", "1.6.0") < 0)
        assertTrue(compareSemVer("1.6.0", "1.6.0-rc1") > 0)
        assertTrue(compareSemVer("1.6.0-alpha", "1.6.0-beta") < 0)
        assertEquals(0, compareSemVer("1.6.0-rc1", "1.6.0-rc1"))
    }
}

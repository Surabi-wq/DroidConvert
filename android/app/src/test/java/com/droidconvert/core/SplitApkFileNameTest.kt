package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitApkFileNameTest {
    @Test
    fun bcp47LanguageSplitNameKeepsPlusCharacters() {
        assertEquals("split_config.b+en+US.apk", SplitApkFileName.sessionFileName("config.b+en+US"))
        assertTrue(SplitApkFileName.isSessionFileName("split_config.b+en+US.apk"))
    }

    @Test
    fun abiAndDensitySplitNamesRemainStable() {
        assertEquals("split_config.arm64_v8a.apk", SplitApkFileName.sessionFileName("config.arm64_v8a"))
        assertEquals("split_config.xxhdpi.apk", SplitApkFileName.sessionFileName("config.xxhdpi"))
    }

    @Test
    fun unsafePathCharactersAreRejectedInsteadOfSilentlyRenamed() {
        assertFalse(SplitApkFileName.isSessionFileName("split_../../base.apk"))
    }
}

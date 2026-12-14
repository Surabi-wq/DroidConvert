package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartBuildEngineTest {
    @Test
    fun routesSingleApkToBytePreservingDirectExport() {
        val item = InstalledPackage("Single", "com.example.single", "1", 1L,
            "/base.apk", emptyList(), emptyList(), 10L, emptySet())
        val analysis = InstalledSplitAnalysis("com.example.single", 1L, listOf(
            SplitComponentReport("base.apk", "base", 10L, true, 1, true, 0, emptySet(),
                "com.example.single", 1L, "abc", "Base APK")
        ), emptyList(), true, "single APK")
        val plan = SmartBuildEngine.planInstalled(item, analysis)
        assertEquals(SmartBuildRoute.DIRECT_APK_EXPORT, plan.route)
    }

    @Test
    fun routesCompleteInstalledSplitsToCompletePackageNotUniversalApk() {
        val item = InstalledPackage("Split", "com.example.split", "1", 2L,
            "/base.apk", listOf("/split.apk"), listOf("config.en"), 20L, emptySet())
        val components = listOf(
            SplitComponentReport("base.apk", "base", 10L, true, 1, true, 0,
                emptySet(), "com.example.split", 2L, "abc", "Base APK"),
            SplitComponentReport("split.apk", "config.en", 10L, true, 0, true, 0,
                emptySet(), "com.example.split", 2L, "abc", "Language configuration split")
        )
        val analysis = InstalledSplitAnalysis("com.example.split", 2L, components,
            emptyList(), false, "Original bundle metadata unavailable")
        val plan = SmartBuildEngine.planInstalled(item, analysis)
        assertEquals(SmartBuildRoute.COMPLETE_SPLIT_PACKAGE, plan.route)
        assertTrue(plan.explanation.contains("original AAB"))
    }

    @Test
    fun blocksIncompleteSplitInventory() {
        val item = InstalledPackage("Split", "com.example.split", "1", 2L,
            "/base.apk", listOf("/split.apk"), emptyList(), 20L, emptySet())
        val analysis = InstalledSplitAnalysis("com.example.split", 2L, emptyList(),
            listOf("missing split mapping"), false, "incomplete")
        val plan = SmartBuildEngine.planInstalled(item, analysis)
        assertEquals(SmartBuildRoute.INCOMPLETE_COMPONENT_SET, plan.route)
    }
}

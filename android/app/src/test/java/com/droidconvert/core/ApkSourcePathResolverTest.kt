package com.droidconvert.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkSourcePathResolverTest {
    @Test
    fun publicBasePathIsUsedWhenPrimaryPathIsStale() {
        val dir = Files.createTempDirectory("droidconvert-paths").toFile()
        try {
            val publicBase = File(dir, "base.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val result = ApkSourcePathResolver.resolve(
                File(dir, "missing-base.apk").absolutePath,
                publicBase.absolutePath,
                emptyList(),
                emptyList(),
                emptyList()
            )
            assertEquals(publicBase.absolutePath, result.basePath)
            assertTrue(result.warnings.any { it.contains("publicSourceDir fallback") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun publicSplitPathIsUsedAtTheSameSplitIndex() {
        val dir = Files.createTempDirectory("droidconvert-splits").toFile()
        try {
            val publicSplit = File(dir, "split_config.arm64_v8a.apk")
                .apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val result = ApkSourcePathResolver.resolve(
                File(dir, "base.apk").apply { writeBytes(byteArrayOf(1)) }.absolutePath,
                null,
                listOf(File(dir, "missing-split.apk").absolutePath),
                listOf(publicSplit.absolutePath),
                listOf("config.arm64_v8a")
            )
            assertEquals(listOf(publicSplit.absolutePath), result.splitPaths)
            assertTrue(result.warnings.any { it.contains("splitPublicSourceDirs fallback") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun splitNameAndPathCountMismatchIsNeverSilentlyAccepted() {
        val dir = Files.createTempDirectory("droidconvert-mismatch").toFile()
        try {
            val base = File(dir, "base.apk").apply { writeBytes(byteArrayOf(1)) }
            val result = ApkSourcePathResolver.resolve(
                base.absolutePath, null,
                listOf(File(dir, "split.apk").apply { writeBytes(byteArrayOf(2)) }.absolutePath),
                emptyList(),
                listOf("config.arm64_v8a", "config.en")
            )
            assertEquals(1, result.splitPaths.size)
            assertTrue(result.warnings.any { it.contains("2 split names") })
        } finally {
            dir.deleteRecursively()
        }
    }
}

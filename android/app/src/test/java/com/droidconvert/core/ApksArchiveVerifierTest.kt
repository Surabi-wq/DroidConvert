package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class ApksArchiveVerifierTest {
    @Test fun verifiesAllExportedComponentBytesAndManifest() {
        val base = File.createTempFile("base", ".apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val split = File.createTempFile("split", ".apk").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }
        try {
            val output = ByteArrayOutputStream()
            val receipt = ApksArchiveBuilder.write(
                listOf(ApkArchiveInput("base", base), ApkArchiveInput("config.arm64_v8a", split)),
                output
            )
            val verified = ApksArchiveVerifier.verify(ByteArrayInputStream(output.toByteArray()), receipt)
            assertEquals(2, verified.verifiedComponents)
            assertEquals(7L, verified.verifiedBytes)
            assertTrue(verified.sha256ByEntry.containsKey("base.apk"))
        } finally {
            base.delete()
            split.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsModifiedComponentBytes() {
        val base = File.createTempFile("base", ".apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            val output = ByteArrayOutputStream()
            val receipt = ApksArchiveBuilder.write(listOf(ApkArchiveInput("base", base)), output)
            val damaged = output.toByteArray().clone()
            val zipEntryBytes = damaged.indexOfFirst { it == 1.toByte() }
            if (zipEntryBytes >= 0) damaged[zipEntryBytes] = 9
            ApksArchiveVerifier.verify(ByteArrayInputStream(damaged), receipt)
        } finally {
            base.delete()
        }
    }
}

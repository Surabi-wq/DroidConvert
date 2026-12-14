package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class ApksArchiveVerifierTest {
    @Test fun verifiesAllExportedComponentBytesAndManifest() {
        val base = ApkTestFixture.create("base")
        val split = ApkTestFixture.create("split", manifest = true)
        try {
            val output = ByteArrayOutputStream()
            val receipt = ApksArchiveBuilder.write(
                listOf(ApkArchiveInput("base", base), ApkArchiveInput("split_config.arm64_v8a", split)),
                output
            )
            val verified = ApksArchiveVerifier.verify(ByteArrayInputStream(output.toByteArray()), receipt)
            assertEquals(2, verified.verifiedComponents)
            assertEquals(base.length() + split.length(), verified.verifiedBytes)
            assertTrue(verified.sha256ByEntry.containsKey("base.apk"))
        } finally {
            base.delete()
            split.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsComponentDigestMismatch() {
        val base = ApkTestFixture.create("base")
        try {
            val output = ByteArrayOutputStream()
            val receipt = ApksArchiveBuilder.write(listOf(ApkArchiveInput("base", base)), output)
            val incorrectReceipt = receipt.copy(sha256ByEntry = mapOf("base.apk" to "incorrect-digest"))
            ApksArchiveVerifier.verify(ByteArrayInputStream(output.toByteArray()), incorrectReceipt)
        } finally {
            base.delete()
        }
    }
}

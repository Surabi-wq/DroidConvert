package com.droidconvert.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object ApkTestFixture {
    fun create(name: String, manifest: Boolean = true, nativeAbi: String? = null): File {
        val file = File.createTempFile(name.take(12), ".apk")
        ZipOutputStream(file.outputStream()).use { zip ->
            if (manifest) {
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write(byteArrayOf(0x03, 0x00, 0x08, 0x00))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(byteArrayOf(0x64, 0x65, 0x78, 0x0a))
            zip.closeEntry()
            // Give every fixture a distinct payload so split-selection assertions
            // can distinguish ABI/density/locale APKs with otherwise identical contents.
            zip.putNextEntry(ZipEntry("assets/droidconvert-test-fixtures/$name.txt"))
            zip.write(name.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            nativeAbi?.let { abi ->
                zip.putNextEntry(ZipEntry("lib/$abi/libfixture.so"))
                zip.write(byteArrayOf(0x7f, 0x45, 0x4c, 0x46))
                zip.closeEntry()
            }
        }
        return file
    }
}

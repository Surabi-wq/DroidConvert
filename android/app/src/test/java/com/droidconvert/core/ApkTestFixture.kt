package com.droidconvert.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object ApkTestFixture {
    fun create(name: String, manifest: Boolean = true): File {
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
        }
        return file
    }
}

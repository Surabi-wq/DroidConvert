package com.droidconvert.core

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

data class FileOperationReceipt(val source: String, val destination: String, val bytes: Long, val sha256: String)

class AuthorizedFileOperationManager(private val context: Context) {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyFile(source: File, destination: File): FileOperationReceipt {
        require(source.isFile && source.canRead()) { "Source file is not readable." }
        require(destination.parentFile?.let { it.exists() || it.mkdirs() } == true) { "Destination directory cannot be created." }
        require(!destination.exists()) { "Destination already exists; overwrite requires a separate explicit confirmation." }
        val temp = File(destination.parentFile, ".${destination.name}.partial")
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                    }
                    output.fd.sync()
                }
            }
            val sourceHash = sha256(source)
            require(sha256(temp) == sourceHash) { "SHA-256 verification failed; destination was not committed." }
            require(temp.renameTo(destination)) { "Could not atomically commit copied file." }
            return FileOperationReceipt(source.absolutePath, destination.absolutePath, destination.length(), sourceHash)
        } finally {
            temp.delete()
        }
    }

    fun deleteFile(file: File, explicitConfirmation: Boolean): Boolean {
        require(explicitConfirmation) { "Explicit user confirmation is required before deletion." }
        require(file.isFile && file.canWrite()) { "File is not writable or is not a regular file." }
        return file.delete()
    }

    fun rename(source: File, destination: File, explicitConfirmation: Boolean): Boolean {
        require(explicitConfirmation) { "Explicit user confirmation is required before rename." }
        require(source.exists() && source.canWrite()) { "Source is not writable." }
        require(!destination.exists()) { "Destination already exists." }
        return source.renameTo(destination)
    }
}

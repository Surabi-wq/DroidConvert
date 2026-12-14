package com.droidconvert.core

import android.system.Os
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * Runs only after the user authorizes Shizuku. Its UID is shell (2000) or root (0)
 * according to the Shizuku backend; it is not assumed to be root.
 */
class ShizukuFileAccessUserService : IFileAccessService.Stub() {
    override fun getUid(): Int = Os.getuid()

    override fun canRead(path: String?): Boolean {
        val file = safeFile(path) ?: return false
        return file.exists() && file.canRead()
    }

    override fun canWrite(path: String?): Boolean {
        val file = safeFile(path) ?: return false
        return file.exists() && file.canWrite()
    }

    override fun fileSize(path: String?): Long {
        val file = safeFile(path) ?: return -1L
        return if (file.isFile && file.canRead()) file.length() else -1L
    }

    override fun readFileChunk(path: String?, offset: Long, maxBytes: Int): ByteArray {
        require(maxBytes in 1..1_048_576) { "Chunk size must be between 1 byte and 1 MiB." }
        require(offset >= 0L) { "Offset must not be negative." }
        val file = safeFile(path) ?: throw SecurityException("Invalid source path.")
        require(file.isFile && file.canRead()) { "Shizuku identity cannot read this file." }
        if (offset >= file.length()) return ByteArray(0)
        RandomAccessFile(file, "r").use { input ->
            input.seek(offset)
            val buffer = ByteArray(maxBytes)
            val count = input.read(buffer)
            return if (count <= 0) ByteArray(0) else buffer.copyOf(count)
        }
    }

    override fun listDirectory(path: String?): Array<String> {
        val directory = safeFile(path) ?: return emptyArray()
        if (!directory.isDirectory || !directory.canRead() || Files.isSymbolicLink(directory.toPath())) return emptyArray()
        return directory.listFiles().orEmpty()
            .filterNot { Files.isSymbolicLink(it.toPath()) }
            .map { child -> child.absolutePath + if (child.isDirectory) "/" else "" }
            .toTypedArray()
    }

    override fun destroy() {
        System.exit(0)
    }

    private fun safeFile(path: String?): File? {
        if (path.isNullOrBlank() || path.indexOf('\u0000') >= 0) return null
        return runCatching { File(path).absoluteFile }.getOrNull()
    }
}

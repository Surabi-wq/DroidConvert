package com.droidconvert.core

import android.system.Os
import java.io.File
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

package com.droidconvert.core

import android.os.Environment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.ArrayDeque

enum class DirectoryAccess { READABLE, NOT_READABLE, NOT_DIRECTORY, MISSING, SYMLINK, ERROR }

data class DirectoryProbe(
    val path: String,
    val exists: Boolean,
    val isDirectory: Boolean,
    val canRead: Boolean,
    val canWrite: Boolean,
    val canList: Boolean,
    val isSymbolicLink: Boolean,
    val status: DirectoryAccess,
    val reason: String
)

data class ScannedFile(
    val path: String,
    val name: String,
    val bytes: Long,
    val modifiedMillis: Long,
    val hidden: Boolean,
    val extension: String,
    val mimeType: String
)

data class ScanOptions(
    val maxDepth: Int = 8,
    val includeHidden: Boolean = false,
    val excludedCanonicalPaths: Set<String> = emptySet(),
    val maxEntries: Int = 100_000
)

class AdvancedFileSystemExplorer {
    fun standardTargets(): List<String> = listOf(
        "/", "/system", "/system_ext", "/vendor", "/product", "/data", "/data/app",
        Environment.getExternalStorageDirectory().absolutePath,
        File(Environment.getExternalStorageDirectory(), "Android").absolutePath,
        File(Environment.getExternalStorageDirectory(), "Android/media").absolutePath,
        File(Environment.getExternalStorageDirectory(), "Android/data").absolutePath,
        File(Environment.getExternalStorageDirectory(), "Android/obb").absolutePath
    ).distinct()

    fun probe(path: String): DirectoryProbe {
        val file = File(path)
        val exists = file.exists()
        val symlink = runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)
        val directory = exists && file.isDirectory
        val read = exists && file.canRead()
        val write = exists && file.canWrite()
        val list = directory && read && runCatching { file.list() != null }.getOrDefault(false)
        val status = when {
            !exists -> DirectoryAccess.MISSING
            symlink -> DirectoryAccess.SYMLINK
            !directory -> DirectoryAccess.NOT_DIRECTORY
            !list -> DirectoryAccess.NOT_READABLE
            else -> DirectoryAccess.READABLE
        }
        val reason = when (status) {
            DirectoryAccess.MISSING -> "Path does not exist or is hidden by Android."
            DirectoryAccess.SYMLINK -> "Symbolic link; not followed to prevent traversal loops."
            DirectoryAccess.NOT_DIRECTORY -> "Path is not a directory."
            DirectoryAccess.NOT_READABLE -> "Directory listing denied by filesystem or Android policy."
            else -> if (write) "Read/list/write checks passed." else "Read/list passed; write access was not granted."
        }
        return DirectoryProbe(path, exists, directory, read, write, list, symlink, status, reason)
    }

    fun scan(
        root: File,
        options: ScanOptions = ScanOptions(),
        cancelled: () -> Boolean = { false },
        onEntry: (ScannedFile) -> Unit
    ): Long {
        val queue = ArrayDeque<Pair<File, Int>>()
        val visited = HashSet<String>()
        queue.add(root to 0)
        var count = 0L
        while (queue.isNotEmpty() && count < options.maxEntries && !cancelled()) {
            val (dir, depth) = queue.removeFirst()
            val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: continue
            if (!visited.add(canonical) || canonical in options.excludedCanonicalPaths) continue
            if (Files.isSymbolicLink(dir.toPath()) || !dir.isDirectory || !dir.canRead()) continue
            val children = runCatching { dir.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())
            for (child in children) {
                if (cancelled() || count >= options.maxEntries) break
                if (!options.includeHidden && child.isHidden) continue
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.isDirectory) {
                    if (depth < options.maxDepth) queue.add(child to depth + 1)
                } else if (child.isFile) {
                    val ext = child.extension.lowercase()
                    onEntry(ScannedFile(child.absolutePath, child.name, child.length(), child.lastModified(),
                        child.isHidden, ext, mimeFor(ext)))
                    count++
                }
            }
        }
        return count
    }

    private fun mimeFor(ext: String): String = when (ext) {
        "apk" -> "application/vnd.android.package-archive"
        "aab" -> "application/octet-stream"
        "zip", "apks", "xapk", "apkm" -> "application/zip"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "mp4" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }
}

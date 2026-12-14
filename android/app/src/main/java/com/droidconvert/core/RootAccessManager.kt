package com.droidconvert.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class RootCapability(
    val available: Boolean,
    val uid: Int?,
    val detail: String
)

data class RootScanReport(
    val rootPath: String,
    val entries: Long,
    val samples: List<String>,
    val cancelled: Boolean,
    val detail: String
)

/**
 * Explicit, user-authorized root access for local file inspection and export.
 *
 * Every operation starts a fresh "su -c" process. No root daemon is installed,
 * no boot image is modified, and no command is accepted from external input.
 * Paths are shell-quoted before being passed to a fixed command template.
 */
class RootAccessManager {
    fun inspect(): RootCapability {
        val process = runCatching { ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start() }
            .getOrElse { return RootCapability(false, null, "su could not be started: ${it.message}") }
        return try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return RootCapability(false, null, "Superuser request timed out or was not approved.")
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val uid = output.lineSequence().lastOrNull()?.trim()?.toIntOrNull()
            if (process.exitValue() == 0 && uid == 0) {
                RootCapability(true, uid, "Root access granted (UID 0).")
            } else {
                RootCapability(false, uid, output.ifBlank { "Root permission denied or unavailable." })
            }
        } catch (error: Exception) {
            process.destroyForcibly()
            RootCapability(false, null, "Root check failed: ${error.message}")
        }
    }

    fun listDirectory(path: String, maxEntries: Int = 20_000): List<String> {
        requireSafePath(path)
        require(maxEntries in 1..100_000)
        val command = "find ${shellQuote(path)} -mindepth 1 -maxdepth 1 \\( -type d -o -type f \\) -print0"
        val process = startRoot(command)
        val result = readNulPaths(process.inputStream, maxEntries)
        val truncated = result.size >= maxEntries
        if (truncated) process.destroy()
        val exited = process.waitFor(30, TimeUnit.SECONDS)
        if (!exited) {
            process.destroyForcibly()
            throw IllegalStateException("Root directory listing timed out.")
        }
        if (!truncated && process.exitValue() != 0) {
            val error = process.errorStream.bufferedReader().use { it.readText() }.trim()
            throw SecurityException(error.ifBlank { "Root could not list $path." })
        }
        return result
    }

    fun isDirectory(path: String): Boolean {
        requireSafePath(path)
        val process = startRoot("if [ -d ${shellQuote(path)} ]; then printf 1; else printf 0; fi")
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IllegalStateException("Root path inspection timed out.")
        }
        return process.inputStream.bufferedReader().use { it.readText().trim() } == "1"
    }

    fun scan(
        rootPath: String,
        maxEntries: Int = 250_000,
        cancelled: () -> Boolean = { false },
        onPath: (String) -> Unit
    ): RootScanReport {
        requireSafePath(rootPath)
        require(maxEntries in 1..1_000_000)
        val process = startRoot("find ${shellQuote(rootPath)} -print0")
        val samples = mutableListOf<String>()
        var count = 0L
        var wasCancelled = false
        val current = ByteArrayOutputStream()
        val input = process.inputStream
        try {
            while (true) {
                if (cancelled()) {
                    wasCancelled = true
                    process.destroy()
                    break
                }
                val next = input.read()
                if (next < 0) break
                if (next == 0) {
                    val path = current.toString(Charsets.UTF_8.name())
                    current.reset()
                    if (path.isNotEmpty()) {
                        count++
                        if (samples.size < 250) samples += path
                        onPath(path)
                    }
                    if (count >= maxEntries) {
                        process.destroy()
                        break
                    }
                } else {
                    current.write(next)
                }
            }
        } finally {
            runCatching { input.close() }
        }
        if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly()
        val exit = runCatching { process.exitValue() }.getOrNull()
        return RootScanReport(
            rootPath, count, samples, wasCancelled,
            when {
                wasCancelled -> "Scan cancelled by user."
                count >= maxEntries -> "Entry limit reached ($maxEntries)."
                exit == 0 -> "Root scan completed."
                else -> "Scan stopped; some paths may be restricted or unavailable (exit=$exit)."
            }
        )
    }

    fun copyFileTo(
        sourcePath: String,
        destination: File,
        cancelled: () -> Boolean = { false }
    ): FileOperationReceipt {
        requireSafePath(sourcePath)
        val parent = destination.parentFile
        require(parent != null && (parent.isDirectory || parent.mkdirs())) {
            "Private export workspace is unavailable."
        }
        require(!destination.exists()) { "Temporary destination already exists." }
        val process = startRoot("cat -- ${shellQuote(sourcePath)}")
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    if (cancelled()) throw java.util.concurrent.CancellationException("Root file copy cancelled.")
                    val count = process.inputStream.read(buffer)
                    if (count < 0) break
                    if (count > 0) {
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        copied += count
                    }
                }
                output.fd.sync()
            }
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("Root file copy timed out.")
            }
            if (process.exitValue() != 0) {
                val error = process.errorStream.bufferedReader().use { it.readText() }.trim()
                throw SecurityException(error.ifBlank { "Root could not read $sourcePath." })
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            return FileOperationReceipt(sourcePath, destination.absolutePath, copied, hash)
        } catch (error: Exception) {
            process.destroyForcibly()
            destination.delete()
            throw error
        }
    }

    private fun startRoot(command: String): Process {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(false).start()
        // Drain stderr concurrently so large error output cannot block the root process.
        Thread({
            runCatching { process.errorStream.use { it.copyTo(ByteArrayOutputStream()) } }
        }, "droidconvert-root-stderr").apply {
            isDaemon = true
            start()
        }
        return process
    }

    private fun readNulPaths(input: InputStream, maxEntries: Int): List<String> {
        val result = mutableListOf<String>()
        val current = ByteArrayOutputStream()
        while (result.size < maxEntries) {
            val next = input.read()
            if (next < 0) break
            if (next == 0) {
                val path = current.toString(Charsets.UTF_8.name())
                current.reset()
                if (path.isNotEmpty()) result += path
            } else current.write(next)
        }
        return result
    }

    private fun requireSafePath(path: String) {
        require(path.isNotBlank() && path.startsWith("/") && !path.contains('\u0000')) {
            "An absolute Android filesystem path is required."
        }
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}

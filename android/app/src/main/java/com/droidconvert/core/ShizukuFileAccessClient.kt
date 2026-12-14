package com.droidconvert.core

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import rikka.shizuku.Shizuku

class ShizukuFileAccessClient(private val context: Context) {
    private val args = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShizukuFileAccessUserService::class.java.name)
    ).processNameSuffix("file_access").tag("droidconvert-file-access").version(1).daemon(false).debuggable(false)

    @Volatile private var remote: IFileAccessService? = null
    @Volatile private var stateListener: ((String) -> Unit)? = null
    private var connection: ServiceConnection? = null

    @Synchronized
    fun connect(onState: (String) -> Unit) {
        stateListener = onState
        if (!Shizuku.pingBinder()) {
            onState("Shizuku binder is disconnected.")
            return
        }
        if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            onState("Shizuku permission has not been granted.")
            return
        }
        if (remote != null) {
            onState("Shizuku file service is already connected (UID ${runCatching { remote?.getUid() }.getOrNull() ?: "unknown"}).")
            return
        }
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = IFileAccessService.Stub.asInterface(binder)
                val uid = runCatching { remote?.getUid() ?: -1 }.getOrDefault(-1)
                stateListener?.invoke("Shizuku file service connected. Service UID=$uid (${when (uid) { 0 -> "root"; 2000 -> "ADB shell"; else -> "other" }}).")
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
                stateListener?.invoke("Shizuku file service disconnected. Reconnect to retry.")
            }
        }
        connection = conn
        runCatching { Shizuku.bindUserService(args, conn) }
            .onFailure { remote = null; stateListener?.invoke("Could not bind Shizuku user service: ${it.message}") }
    }

    fun listDirectory(path: String): List<String> {
        val service = remote ?: throw IllegalStateException("Shizuku file service is not connected.")
        require(service.canRead(path)) { "Shizuku identity cannot read this path: $path" }
        return service.listDirectory(path).toList()
    }

    fun copyFileTo(sourcePath: String, destination: File, cancelled: () -> Boolean = { false }): FileOperationReceipt {
        val service = remote ?: throw IllegalStateException("Shizuku file service is not connected.")
        require(service.canRead(sourcePath)) { "Shizuku identity cannot read this file: $sourcePath" }
        val expectedBytes = service.fileSize(sourcePath)
        require(expectedBytes >= 0L) { "Shizuku could not determine a readable regular file size." }
        require(destination.parentFile?.let { it.exists() || it.mkdirs() } == true) { "Private export directory is unavailable." }
        require(!destination.exists()) { "Temporary destination already exists." }
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            FileOutputStream(destination).use { output ->
                while (copied < expectedBytes) {
                    if (cancelled()) throw java.util.concurrent.CancellationException("Shizuku file copy cancelled.")
                    val requested = minOf(524_288L, expectedBytes - copied).toInt()
                    val chunk = service.readFileChunk(sourcePath, copied, requested)
                    require(chunk.isNotEmpty()) { "Shizuku read ended before the expected file size." }
                    output.write(chunk)
                    digest.update(chunk)
                    copied += chunk.size
                }
                output.fd.sync()
            }
            require(destination.length() == expectedBytes) { "Copied file size does not match source metadata." }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            return FileOperationReceipt(sourcePath, destination.absolutePath, copied, hash)
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    fun clearStateListener() { stateListener = null }

    fun isConnected(): Boolean = remote != null

    @Synchronized
    fun disconnect() {
        val conn = connection ?: return
        runCatching { Shizuku.unbindUserService(args, conn, true) }
        connection = null
        remote = null
    }
}

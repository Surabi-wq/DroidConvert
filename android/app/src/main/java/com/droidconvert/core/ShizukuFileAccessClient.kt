package com.droidconvert.core

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import rikka.shizuku.Shizuku

class ShizukuFileAccessClient(private val context: Context) {
    private val args = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShizukuFileAccessUserService::class.java.name)
    ).processNameSuffix("file_access").tag("droidconvert-file-access").version(1).daemon(false).debuggable(false)

    @Volatile private var remote: IFileAccessService? = null
    private var connection: ServiceConnection? = null

    @Synchronized
    fun connect(onState: (String) -> Unit) {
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
                val uid = runCatching { remote?.uid ?: -1 }.getOrDefault(-1)
                onState("Shizuku file service connected. Service UID=$uid (${when (uid) { 0 -> "root"; 2000 -> "ADB shell"; else -> "other" }}).")
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
                onState("Shizuku file service disconnected. Reconnect to retry.")
            }
        }
        connection = conn
        runCatching { Shizuku.bindUserService(args, conn) }
            .onFailure { remote = null; onState("Could not bind Shizuku user service: ${it.message}") }
    }

    fun listDirectory(path: String): List<String> {
        val service = remote ?: throw IllegalStateException("Shizuku file service is not connected.")
        require(service.canRead(path)) { "Shizuku identity cannot read this path: $path" }
        return service.listDirectory(path).toList()
    }

    fun isConnected(): Boolean = remote != null

    @Synchronized
    fun disconnect() {
        val conn = connection ?: return
        runCatching { Shizuku.unbindUserService(args, conn, true) }
        connection = null
        remote = null
    }
}

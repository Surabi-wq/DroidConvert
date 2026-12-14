package com.droidconvert.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import rikka.shizuku.Shizuku

data class CapabilityStatus(val name: String, val available: Boolean, val detail: String)

class PermissionCapabilityAnalyzer(private val context: Context) {
    fun inspect(): List<CapabilityStatus> {
        val storage = SystemWideFileAccessManager(context)
        val shizukuConnected = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val shizukuPermission = if (shizukuConnected) runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false) else false
        val shellUid = if (shizukuConnected) runCatching { Shizuku.getUid() == 2000 }.getOrDefault(false) else false
        val rootUid = if (shizukuConnected) runCatching { Shizuku.getUid() == 0 }.getOrDefault(false) else false
        val external = Environment.getExternalStorageDirectory()
        val packageReadable = context.packageManager.getInstalledApplications(0).isNotEmpty()
        return listOf(
            CapabilityStatus("Standard shared storage", external.canRead(), if (external.canRead()) "Shared storage root is readable." else "Shared storage root is not readable."),
            CapabilityStatus("All files access", storage.hasAllFilesAccess(), if (storage.hasAllFilesAccess()) "MANAGE_EXTERNAL_STORAGE granted." else "Not granted or not supported on this Android version."),
            CapabilityStatus("SAF persisted directory", storage.savedTreeGrant() != null, storage.savedTreeGrant()?.let { "Persisted URI · read=${it.read}, write=${it.write}" } ?: "No persisted directory grant."),
            CapabilityStatus("Shizuku binder", shizukuConnected, if (shizukuConnected) "Shizuku binder responds." else "Shizuku is not connected."),
            CapabilityStatus("Shizuku permission", shizukuPermission, if (shizukuPermission) "Permission granted." else "Permission not granted."),
            CapabilityStatus("ADB shell identity", shellUid, if (shellUid) "Service UID is shell (2000)." else "Not running as shell or identity unavailable."),
            CapabilityStatus("Root identity", rootUid, if (rootUid) "Service UID is root (0)." else "Root identity not available."),
            CapabilityStatus("Package inspection", packageReadable, if (packageReadable) "PackageManager returned installed application records." else "PackageManager returned no visible application records."),
            CapabilityStatus("Private app data", false, "Other applications' private data remains sandboxed unless a separately authorized platform mechanism permits access.")
        )
    }

    fun requestShizukuPermission(requestCode: Int) {
        if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(requestCode)
        }
    }
}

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
        val sharedStorageListable = external.canRead() && runCatching { external.listFiles() != null }.getOrDefault(false)
        val packageReadable = runCatching { context.packageManager.getInstalledApplications(0).isNotEmpty() }.getOrDefault(false)
        val imagePermission = when {
            Build.VERSION.SDK_INT >= 34 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            Build.VERSION.SDK_INT >= 33 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            else -> context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val videoPermission = when {
            Build.VERSION.SDK_INT >= 34 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            Build.VERSION.SDK_INT >= 33 -> context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
            else -> context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        val audioPermission = if (Build.VERSION.SDK_INT >= 33)
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        else context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        return listOf(
            CapabilityStatus("Standard shared storage", sharedStorageListable, if (sharedStorageListable) "Shared storage root can be listed." else "Shared storage listing is denied or unavailable."),
            CapabilityStatus("All files access", storage.hasAllFilesAccess(), if (storage.hasAllFilesAccess()) "MANAGE_EXTERNAL_STORAGE granted." else "Not granted or not supported on this Android version."),
            CapabilityStatus("SAF persisted directory", storage.savedTreeGrant() != null, storage.savedTreeGrant()?.let { "Persisted URI · read=${it.read}, write=${it.write}" } ?: "No persisted directory grant."),
            CapabilityStatus("Shizuku binder", shizukuConnected, if (shizukuConnected) "Shizuku binder responds." else "Shizuku is not connected."),
            CapabilityStatus("Shizuku permission", shizukuPermission, if (shizukuPermission) "Permission granted." else "Permission not granted."),
            CapabilityStatus("ADB shell identity", shellUid, if (shellUid) "Service UID is shell (2000)." else "Not running as shell or identity unavailable."),
            CapabilityStatus("Root identity", rootUid, if (rootUid) "Service UID is root (0)." else "Root identity not available."),
            CapabilityStatus("MediaStore images", imagePermission, if (imagePermission) "Image collection permission is available or not required on this API." else "READ_MEDIA_IMAGES is not granted."),
            CapabilityStatus("MediaStore videos", videoPermission, if (videoPermission) "Video collection permission is available or not required on this API." else "READ_MEDIA_VIDEO is not granted."),
            CapabilityStatus("MediaStore audio", audioPermission, if (audioPermission) "Audio collection permission is available or not required on this API." else "READ_MEDIA_AUDIO is not granted."),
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

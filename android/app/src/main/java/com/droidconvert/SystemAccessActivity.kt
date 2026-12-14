package com.droidconvert

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.droidconvert.core.AdvancedFileSystemExplorer
import com.droidconvert.core.PermissionCapabilityAnalyzer
import com.droidconvert.core.SystemWideFileAccessManager
import com.droidconvert.core.ShizukuFileAccessClient
import com.droidconvert.core.ShizukuFileAccessSession
import rikka.shizuku.Shizuku

class SystemAccessActivity : ComponentActivity() {
    private val treePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            SystemWideFileAccessManager(this).takeTreeGrant(uri, flags)
        }.onSuccess { refresh() }.onFailure { status.text = "SAF grant failed: ${it.message}" }
    }
    private val requestCode = 7301
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, _ -> if (code == requestCode) refresh() }
    private lateinit var status: TextView
    private lateinit var shizukuClient: ShizukuFileAccessClient
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        shizukuClient = ShizukuFileAccessSession.get(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 20, 24, 24) }
        root.addView(TextView(this).apply { text = "System Access Center"; textSize = 23f })
        root.addView(TextView(this).apply {
            text = "Live capability checks. Access remains limited by Android, provider grants, SELinux and the active Shizuku identity."
            textSize = 13f; setPadding(0, 8, 0, 12)
        })
        root.addView(action("Grant directory access (SAF)") { treePicker.launch(null) })
        root.addView(action("Grant MediaStore access") {
            val permissions = when {
                Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
                else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            requestPermissions(permissions, 7302)
        })
        root.addView(action("Manage all files access") {
            val intent = SystemWideFileAccessManager(this).allFilesAccessSettingsIntent()
            if (intent != null) runCatching { startActivity(intent) } else status.text = "Not available on this Android version."
        })
        root.addView(action("Request Shizuku permission") {
            runCatching {
                if (Shizuku.pingBinder()) {
                    if (Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED)
                        status.text = "Shizuku permission is already granted."
                    else Shizuku.requestPermission(requestCode)
                } else status.text = "Shizuku binder is not connected. Start it using its supported ADB or root setup."
            }.onFailure { status.text = "Shizuku unavailable: ${it.message}" }
        })
        root.addView(action("Connect Shizuku file service") {
            shizukuClient.connect { message ->
                runOnUiThread {
                    status.text = message
                    if (shizukuClient.isConnected()) {
                        val entries = runCatching { shizukuClient.listDirectory("/data/app") }
                        status.text = message + "\n\n/data/app inspection: " +
                            entries.fold({ it.take(30).joinToString("\n").ifBlank { "No entries returned." } },
                                { error -> "Access denied or unavailable: ${error.message}" })
                    }
                }
            }
        })
        root.addView(action("Disconnect Shizuku file service") { ShizukuFileAccessSession.disconnect(); refresh() })
        root.addView(action("Recheck capabilities") { refresh() })
        status = TextView(this).apply { textSize = 12f; setPadding(0, 12, 0, 8) }
        root.addView(status)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(action("Close") { finish() })
        setContentView(root)
        refresh()
    }

    private fun action(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { click() }
    }

    private fun refresh() {
        content.removeAllViews()
        val statuses = runCatching { PermissionCapabilityAnalyzer(this).inspect() }.getOrElse {
            status.text = "Capability inspection failed: ${it.message}"; emptyList()
        }
        statuses.forEach { item ->
            content.addView(TextView(this).apply {
                text = (if (item.available) "● AVAILABLE" else "○ LIMITED / DENIED") + "\n${item.name}\n${item.detail}"
                textSize = 13f; setPadding(0, 10, 0, 10)
            }, ViewGroup.LayoutParams(-1, -2))
        }
        content.addView(TextView(this).apply { text = "\nDirectory access probes"; textSize = 17f })
        AdvancedFileSystemExplorer().standardTargets().forEach { path ->
            val probe = AdvancedFileSystemExplorer().probe(path)
            content.addView(TextView(this).apply {
                text = (if (probe.canList) "● READ/LIST" else "○ RESTRICTED") +
                    (if (probe.canWrite) " · WRITE" else " · READ-ONLY") +
                    "\n$path\n${probe.reason}"
                textSize = 12f; setPadding(0, 8, 0, 8)
            }, ViewGroup.LayoutParams(-1, -2))
        }
        val grant = SystemWideFileAccessManager(this).savedTreeGrant()
        status.text = grant?.let { "Persisted SAF directory: ${it.uri}\nRead: ${it.read} · Write: ${it.write}" } ?: "No persisted SAF directory grant."
    }

    @Deprecated("Deprecated in Android API; retained for older Android runtime permission callbacks.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7302) refresh()
    }

    override fun onDestroy() {
        shizukuClient.clearStateListener()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }
}

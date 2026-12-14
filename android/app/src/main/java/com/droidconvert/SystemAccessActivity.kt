package com.droidconvert

import android.Manifest
import android.app.AlertDialog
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
import com.droidconvert.core.RootAccessManager
import com.droidconvert.core.SystemWideFileAccessManager
import com.droidconvert.core.ShizukuFileAccessClient
import com.droidconvert.core.ShizukuFileAccessSession
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

class SystemAccessActivity : ComponentActivity() {
    private val treePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            SystemWideFileAccessManager(this).takeTreeGrant(uri, flags)
        }.onSuccess { refresh() }.onFailure { status.text = "SAF grant failed: ${it.message}" }
    }
    private val mediaPermissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private val requestCode = 7301
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, _ -> if (code == requestCode) refresh() }
    private lateinit var status: TextView
    private lateinit var shizukuClient: ShizukuFileAccessClient
    private lateinit var content: LinearLayout
    private val scanCancelled = AtomicBoolean(false)
    private val rootScanCancelled = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        shizukuClient = ShizukuFileAccessSession.get(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 20, 24, 24) }
        root.addView(TextView(this).apply { text = "System Access Center"; textSize = 23f })
        root.addView(TextView(this).apply {
            text = "Inspect Android storage and protected app paths. Root operations run only after the device superuser manager grants permission."
            textSize = 13f; setPadding(0, 8, 0, 12)
        })
        root.addView(action("Check superuser / root access") { checkRoot() })\n        root.addView(action("Browse protected files with root") {\n            startActivity(Intent(this, RootFileBrowserActivity::class.java))\n        })
        root.addView(action("Deep scan /storage/emulated/0/Android/data (root)") {
            runRootScan("/storage/emulated/0/Android/data", false)
        })
        root.addView(action("Deep scan /storage/emulated/0/Android/obb (root)") {
            runRootScan("/storage/emulated/0/Android/obb", false)
        })
        root.addView(action("Inspect private app data /data/user/0 (root)") {
            runRootScan("/data/user/0", true)
        })
        root.addView(action("Inspect installed APK area /data/app (root)") {
            runRootScan("/data/app", false)
        })
        root.addView(action("Cancel root scan") {
            rootScanCancelled.set(true)
            status.text = "Root scan cancellation requested…"
        })
        root.addView(action("Grant directory access (SAF)") { treePicker.launch(null) })
        root.addView(action("Grant MediaStore access") {
            val permissions = when {
                Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
                else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            mediaPermissionRequest.launch(permissions)
        })
        root.addView(action("Scan selected SAF directory recursively") {
            val grant = SystemWideFileAccessManager(applicationContext).savedTreeGrant()
            if (grant == null || !grant.read) {
                status.text = "Select a directory and grant read access before scanning."
            } else {
                scanCancelled.set(false)
                status.text = "SAF scan started…"
                Thread({
                    val samples = mutableListOf<String>()
                    val count = runCatching {
                        SystemWideFileAccessManager(applicationContext).scanTree(
                            grant.uri, maxDepth = 12, maxEntries = 100_000,
                            cancelled = { scanCancelled.get() }
                        ) { entry, depth ->
                            if (samples.size < 200) samples += "${"  ".repeat(depth.coerceAtMost(8))}${entry.name}${if (entry.isDirectory) "/" else ""}"
                        }
                    }
                    runOnUiThread {
                        status.text = count.fold(
                            { "SAF scan finished: $it entries. " + if (scanCancelled.get()) "Cancelled by user." else "Completed." },
                            { "SAF scan failed: ${it.message}" }
                        )
                        content.addView(TextView(this).apply {
                            text = samples.joinToString("\n").ifBlank { "No readable entries returned." }
                            textSize = 11f; setPadding(0, 12, 0, 12)
                        }, ViewGroup.LayoutParams(-1, -2))
                    }
                }, "droidconvert-saf-scan").start()
            }
        })
        root.addView(action("Cancel SAF scan") { scanCancelled.set(true); status.text = "Cancellation requested…" })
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

    private fun checkRoot() {
        status.text = "Waiting for superuser authorization…"
        Thread({
            val capability = RootAccessManager().inspect()
            runOnUiThread {
                status.text = if (capability.available) {
                    "ROOT AVAILABLE · UID ${capability.uid}\n${capability.detail}"
                } else {
                    "ROOT NOT AVAILABLE\n${capability.detail}\n\nDroidConvert will continue using SAF, All Files Access and Shizuku where available."
                }
            }
        }, "droidconvert-root-check").start()
    }

    private fun runRootScan(path: String, requirePrivateDataConsent: Boolean) {
        val start = {
            rootScanCancelled.set(false)
            status.text = "Requesting root permission and scanning $path…"
            Thread({
                val report = runCatching {
                    RootAccessManager().scan(path, maxEntries = 250_000, cancelled = { rootScanCancelled.get() }) { }
                }
                runOnUiThread {
                    report.fold(
                        { result ->
                            status.text = "ROOT SCAN · ${result.rootPath}\nEntries: ${result.entries}\n${result.detail}"
                            content.removeAllViews()
                            content.addView(TextView(this).apply {
                                text = result.samples.joinToString("\n").ifBlank { "No entries returned." }
                                textSize = 11f; setPadding(0, 12, 0, 12)
                            }, ViewGroup.LayoutParams(-1, -2))
                        },
                        { error -> status.text = "Root scan failed: ${error.message}" }
                    )
                }
            }, "droidconvert-root-scan").start()
        }
        if (requirePrivateDataConsent) {
            AlertDialog.Builder(this)
                .setTitle("Sensitive application data")
                .setMessage("This directory contains private files belonging to installed apps. It may include databases, session tokens, messages, account data and other sensitive information. Scan only data you own or are authorized to inspect. Continue?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue") { _, _ -> start() }
                .show()
        } else start()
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

    override fun onDestroy() {
        scanCancelled.set(true)
        rootScanCancelled.set(true)
        shizukuClient.clearStateListener()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }
}

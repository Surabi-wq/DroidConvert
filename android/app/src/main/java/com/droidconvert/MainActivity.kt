package com.droidconvert

import androidx.activity.ComponentActivity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.droidconvert.core.ApkArchiveInput
import com.droidconvert.core.ApksArchiveBuilder
import com.droidconvert.core.ApksArchiveVerifier
import com.droidconvert.core.ApkExporter
import com.droidconvert.core.CompatibilityInspector
import com.droidconvert.core.InstalledPackage
import com.droidconvert.core.PackageInventory
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var progress: ProgressBar
    private var selected: InstalledPackage? = null

    private val savePackage = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val item = selected
        if (uri == null || item == null) return@registerForActivityResult
        progress.visibility = View.VISIBLE
        worker.execute {
            try {
                val message = if (item.isSplitPackage) {
                    val inputs = item.allApkPaths.mapIndexed { index, path ->
                        ApkArchiveInput(if (index == 0) "base" else File(path).nameWithoutExtension, File(path))
                    }
                    val receipt = contentResolver.openOutputStream(uri)?.use { ApksArchiveBuilder.write(inputs, it) }
                        ?: error("Could not open selected destination")
                    val verification = contentResolver.openInputStream(uri)?.use {
                        ApksArchiveVerifier.verify(it, receipt)
                    } ?: error("Unable to reopen exported archive for verification")
                    check(verification.verifiedComponents == inputs.size) { "Not all APK components were verified" }
                    "Verified export: ${verification.verifiedComponents} APK components, ${verification.verifiedBytes} source bytes."
                } else {
                    val result = ApkExporter.export(File(item.baseApkPath), uri, contentResolver)
                    "Exported ${result.bytes} bytes. SHA-256: ${result.sha256}"
                }
                runOnUiThread {
                    progress.visibility = View.GONE
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress.visibility = View.GONE
                    Toast.makeText(this, "Export failed: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(12))
        }
        root.addView(TextView(this).apply {
            text = "DroidConvert"
            textSize = 28f
            setTextColor(0xFF101B35.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Installed APK inventory • safe package export • compatibility checks"
            textSize = 14f
            setPadding(0, dp(4), 0, dp(12))
        })
        root.addView(Button(this).apply {
            text = "Scan installed applications"
            setOnClickListener { loadPackages() }
            minHeight = dp(48)
        })
        progress = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progress)
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        loadPackages()
    }

    private fun loadPackages() {
        progress.visibility = View.VISIBLE
        content.removeAllViews()
        worker.execute {
            try {
                val apps = PackageInventory(this).listInstalledPackages()
                runOnUiThread {
                    progress.visibility = View.GONE
                    content.addView(TextView(this).apply {
                        text = "${apps.size} visible installed applications"
                        textSize = 13f
                        setPadding(0, dp(12), 0, dp(8))
                    })
                    apps.forEach { addPackageRow(it) }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress.visibility = View.GONE
                    content.addView(TextView(this).apply { text = "Scan failed: ${error.message}" })
                }
            }
        }
    }

    private fun addPackageRow(item: InstalledPackage) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(this).apply {
            setImageDrawable(packageManager.getApplicationIcon(item.packageName))
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            contentDescription = item.label
        }
        row.addView(icon)
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        details.addView(TextView(this).apply { text = item.label; textSize = 16f })
        details.addView(TextView(this).apply {
            text = "${item.packageName}\nVersion ${item.versionName ?: "unknown"} (${item.versionCode}) • ${formatBytes(item.totalSourceBytes)} • ${if (item.isSplitPackage) "Split APK" else "Single APK"} • ABI: ${item.nativeAbis.sorted().joinToString().ifEmpty { "no native libraries" }}"
            textSize = 11f
        })
        row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actions.addView(Button(this).apply {
            text = "Analyze"
            minHeight = dp(44)
            setOnClickListener { analyzePackage(item) }
        })
        actions.addView(Button(this).apply {
            text = "Export"
            minHeight = dp(44)
            setOnClickListener {
                selected = item
                val suffix = if (item.isSplitPackage) ".apks" else ".apk"
                savePackage.launch(item.packageName.replace('.', '_') + suffix)
            }
        })
        card.addView(actions)
        content.addView(card)
        content.addView(View(this).apply { setBackgroundColor(0xFFE3E7ED.toInt()) },
            LinearLayout.LayoutParams(-1, dp(1)))
    }

    private fun analyzePackage(item: InstalledPackage) {
        progress.visibility = View.VISIBLE
        worker.execute {
            try {
                val report = CompatibilityInspector(this).inspect(item.baseApkPath, item.nativeAbis)
                val message = buildString {
                    append("Compatibility: ").append(report.status.name.replace('_', ' '))
                    if (report.reasons.isNotEmpty()) append("\n").append(report.reasons.joinToString("\n"))
                    if (report.missingRequirements.isNotEmpty()) {
                        append("\nEvidence needed: ").append(report.missingRequirements.joinToString("; "))
                    }
                }
                runOnUiThread {
                    progress.visibility = View.GONE
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress.visibility = View.GONE
                    Toast.makeText(this, "Analysis unavailable: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
        else -> "$bytes B"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}

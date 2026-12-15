package com.droidconvert

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.droidconvert.core.*
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.CancellationException

class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var page: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var cancelExportButton: Button
    @Volatile private var activeExportControl: ExportControl? = null
    private var selected: InstalledPackage? = null
    private var apps: List<InstalledPackage> = emptyList()
    private var current = "Home"
    private var pendingOutputName = ""
    private var query = ""
    private var largestFirst = false
    private var packageFilter = "All"
    private var historyQuery = ""
    private var historyFilter = "All"
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val bg get() = if (dark) Color.rgb(16,24,39) else Color.rgb(247,248,250)
    private val surface get() = if (dark) Color.rgb(27,38,56) else Color.WHITE
    private val ink get() = if (dark) Color.rgb(238,242,248) else Color.rgb(24,34,50)
    private val muted get() = if (dark) Color.rgb(163,174,190) else Color.rgb(105,116,132)
    private val accent get() = if (dark) Color.rgb(125,174,255) else Color.rgb(45,105,205)
    private val stroke get() = if (dark) Color.rgb(53,66,85) else Color.rgb(229,233,239)

    private var preparedApksPlan: ApksInstallPlan? = null
    private val openApks = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            status.text = "APKS selection cancelled"
        } else {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            analyzeSelectedApks(uri)
        }
    }

    private fun analyzeSelectedApks(uri: android.net.Uri) {
        status.text = "Reading APKS · analyzing components · matching device configuration…"
        progress.visibility = View.VISIBLE
        worker.execute {
            try {
                val plan = ApksInstallEngine.prepare(this, uri, cacheDir)
                preparedApksPlan = plan
                runOnUiThread {
                    progress.visibility = View.GONE
                    status.text = "APKS analysis completed · ${plan.components.size} compatible components"
                    AlertDialog.Builder(this)
                        .setTitle("APKS analysis completed")
                        .setMessage(plan.toUserReport())
                        .setNegativeButton("Close") { _, _ -> plan.workspace.deleteRecursively() }
                        .setPositiveButton("Install application") { _, _ -> installPreparedApks(plan) }
                        .setOnCancelListener { plan.workspace.deleteRecursively() }
                        .show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress.visibility = View.GONE
                    status.text = "APKS analysis failed"
                    message("APKS could not be prepared", friendlyApksError(error))
                }
            }
        }
    }

    private fun installPreparedApks(plan: ApksInstallPlan) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("Allow package installation")
                .setMessage("Android requires DroidConvert to be authorized as an installation source. Enable this permission in Settings, then select the APKS file again to continue.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open Settings") { _, _ ->
                    runCatching {
                        startActivity(Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:$packageName")
                        ))
                    }.onFailure { message("Permission settings unavailable", it.message ?: "Open Android Settings and allow installs from DroidConvert.") }
                }
                .show()
            return
        }
        status.text = "Preparing Android PackageInstaller session…"
        progress.visibility = View.VISIBLE
        worker.execute {
            try {
                val sessionId = ApksInstallEngine.install(this, plan)
                plan.workspace.deleteRecursively()
                runOnUiThread {
                    progress.visibility = View.GONE
                    status.text = "Installation session $sessionId submitted · awaiting Android result"
                    message("Installation submitted to Android",
                        "Android PackageInstaller is processing ${plan.applicationName}. Confirm any system installation prompt. DroidConvert will report the result returned by Android.")
                }
            } catch (error: Exception) {
                plan.workspace.deleteRecursively()
                runOnUiThread {
                    progress.visibility = View.GONE
                    status.text = "Installation could not be started"
                    message("Installation failed", friendlyApksError(error))
                }
            }
        }
    }

    private fun friendlyApksError(error: Throwable): String {
        val detail = generateSequence(error) { it.cause }
            .mapNotNull { it.message?.takeIf(String::isNotBlank) }
            .distinct().take(4).joinToString("\\n")
        val reason = when {
            detail.contains("toc.pb", true) -> "Invalid or unsupported APKS archive. A bundletool toc.pb index or a recognized DroidConvert APKS manifest is required."
            detail.contains("base APK", true) -> "Missing Base APK. The package cannot be installed without its base component."
            detail.contains("ABI", true) || detail.contains("compatible APK", true) -> "No compatible device variant was found for this CPU architecture, Android version, language or screen density."
            detail.contains("Signature", true) || detail.contains("signer", true) -> "Signature mismatch. All selected components must use the same publisher certificate."
            detail.contains("version", true) -> "Split version mismatch. The package components must have the same version."
            detail.contains("package name", true) -> "Package identity mismatch. Components from different applications cannot be combined."
            else -> "The package could not be validated or prepared for installation."
        }
        return reason + if (detail.isBlank()) "" else "\\n\\nTechnical details:\\n$detail"
    }

    private val savePackage = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = selected
        if (uri == null || item == null) { busy(false, "Export cancelled"); return@registerForActivityResult }
        exportSelectedPackage(uri, item, pendingOutputName)
    }

    private val saveApksArchive = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val item = selected
        if (uri == null || item == null) { busy(false, "APKS export cancelled"); return@registerForActivityResult }
        exportSplitPackageArchive(uri, item, pendingOutputName)
    }

    /** Exports a single APK or a complete, byte-preserving split package set. */
    private fun exportSelectedPackage(uri: android.net.Uri, item: InstalledPackage, outputName: String) {
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val control = newExportControl()
        activeExportControl = control
        showExportProgress(if (item.isSplitPackage) "Reconstructing all split components into one APK…" else "Preparing original APK export…")
        worker.execute {
            var tempDir: File? = null
            try {
                val inaccessibleSources = item.allApkPaths.any { path -> !File(path).let { it.isFile && it.canRead() } }
                val rootManager = RootAccessManager()
                val rootAvailable = inaccessibleSources && rootManager.inspect().available
                val shizuku = ShizukuFileAccessSession.current()
                val summary = if (!item.isSplitPackage) {
                    val installedSource = File(item.baseApkPath)
                    val source = if (installedSource.isFile && installedSource.canRead()) installedSource else {
                        tempDir = File(cacheDir, "single-export-${System.nanoTime()}")
                        require(tempDir!!.mkdirs()) { "Cannot create private APK staging directory." }
                        File(tempDir, "source.apk").also { destination ->
                            if (rootAvailable) {
                                rootManager.copyFileTo(item.baseApkPath, destination) { control.cancelled.get() }
                            } else {
                                val service = shizuku ?: throw SecurityException(
                                    "Installed APK is not readable. Grant DroidConvert root access through a superuser manager, or authorize Shizuku."
                                )
                                service.copyFileTo(item.baseApkPath, destination) { control.cancelled.get() }
                            }
                        }
                    }
                    // A single APK is already a complete installable artifact. Preserve its
                    // original bytes and signer by default: rebuilding it with a new certificate
                    // can break signature-protected APIs, OEM integrations and update identity.
                    // Structural reconstruction remains reserved for actual split packages.
                    val result = ApkExporter.export(source, uri, contentResolver, control)
                    val portabilityReport = runCatching {
                        ApkPortabilityAnalyzer.analyze(source, this, item).toUserReport()
                    }.getOrElse { "Compatibility audit unavailable: ${it.message ?: "unknown diagnostic error"}. The byte-preserving APK export itself completed and its SHA-256 was verified." }
                    "Single APK exported byte-for-byte without re-signing · original publisher signature preserved · ${formatBytes(result.bytes)} · SHA-256 verified.\n\nCross-device compatibility audit (diagnostic only):\n$portabilityReport\n\nThis export preserves the original APK; device-specific libraries, hardware requirements, privileged permissions and OEM services remain properties of the original application."
                } else {
                    require(item.splitApkNames.size == item.splitApkPaths.size) {
                        "PackageManager did not provide a complete split-name mapping."
                    }
                    tempDir = File(cacheDir, "reconstruct-${item.packageName.replace('.', '_')}-${System.nanoTime()}")
                    require(tempDir!!.mkdirs()) { "Cannot create private reconstruction workspace." }
                    val staged = item.allApkPaths.mapIndexed { index, path ->
                        control.checkCancelled()
                        val source = File(path)
                        if (source.isFile && source.canRead()) source else {
                            val name = if (index == 0) "base" else item.splitApkNames[index - 1]
                            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                            File(tempDir, "source-$index-$safe.apk").also { destination ->
                                if (rootAvailable) {
                                    rootManager.copyFileTo(path, destination) { control.cancelled.get() }
                                } else {
                                    val service = shizuku ?: throw SecurityException(
                                        "Installed component is not readable: ${source.name}. Grant root access or authorize Shizuku."
                                    )
                                    service.copyFileTo(path, destination) { control.cancelled.get() }
                                }
                            }
                        }
                    }
                    // User explicitly opted into one-file output. Reconstruct all installed
                    // splits into one standalone APK, accepting that the original signer is
                    // replaced by DroidConvert's local export key and behavior may change.
                    val build = AntiSplitReconstructionEngine.build(
                        item, staged, this, File(tempDir, "build"), control
                    )
                    val portability = runCatching {
                        ApkPortabilityAnalyzer.analyze(build.output, this, item).toUserReport()
                    }.getOrElse { "Post-build portability audit could not complete: ${it.message ?: "unknown error"}." }
                    val exported = ApkExporter.export(build.output, uri, contentResolver, control)
                    "Single APK reconstructed from all installed split components · ${build.componentCount} source components merged · ${build.dexCount} DEX files · ${build.dexClassCount} classes · ${build.dexMethodCount} methods · ${build.dexFieldCount} fields · ${build.nativeLibraries.size} native-library paths · ${formatBytes(exported.bytes)} · SHA-256 read-back verified · export signer SHA-256 ${build.signerSha256}.\n\nRisk accepted: the reconstructed APK is signed with DroidConvert's export certificate, not the original publisher certificate. Signature-bound services, in-app purchases, login providers, updates, anti-tamper checks, DRM, privileged permissions, and other behavior may stop working. Optional/on-demand modules not installed on this device cannot be recovered.\n\nPost-build compatibility audit:\n${portability}"
                }
                addHistory(outputName, uri.toString(), true, summary)
                runOnUiThread {
                    activeExportControl = null
                    busy(false, "APK export complete")
                    message("APK export complete", summary)
                }
            } catch (e: Exception) {
                val cancelled = e is CancellationException
                deletePartialDestination(uri)
                val failureMessage = if (cancelled) "Ekspor dibatalkan. Berkas sementara sudah dibersihkan." else friendlyExportFailure(e)
                val technicalDetails = generateSequence(e as Throwable) { it.cause }
                    .map { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
                    .distinct()
                    .take(5)
                    .joinToString("\n")
                val recordedFailure = if (cancelled) failureMessage else failureMessage + "\nRincian teknis:\n" + technicalDetails
                addHistory(outputName, uri.toString(), false, recordedFailure, if (cancelled) "cancelled" else "failed")
                runOnUiThread {
                    activeExportControl = null
                    busy(false, if (cancelled) "Export cancelled" else "Single APK reconstruction failed")
                    message(
                        if (cancelled) "Export cancelled" else "APK tunggal tidak dapat dibuat",
                        failureMessage + (if (cancelled) "" else "\n\nRincian teknis:\n" + technicalDetails) +
                            "\n\nTidak ada arsip, berkas split, atau APK kosong yang diberikan. Aplikasi asli tetap tidak berubah."
                    )
                }
            } finally {
                tempDir?.deleteRecursively()
            }
        }
    }

    /**
     * Exports installed base + split APKs as a ZIP-based DroidConvert APKS package.
     * Component APK bytes and original publisher signatures are preserved; no merge or re-signing occurs.
     * The resulting archive is directly consumable by ApksInstallEngine's strict manifest fallback.
     */
    private fun exportSplitPackageArchive(uri: android.net.Uri, item: InstalledPackage, outputName: String) {
        require(item.isSplitPackage) { "APKS archive export is only available for split packages." }
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val control = newExportControl()
        activeExportControl = control
        showExportProgress("Collecting original base and split APK components…")
        worker.execute {
            var tempDir: File? = null
            try {
                require(item.splitApkNames.size == item.splitApkPaths.size) {
                    "PackageManager did not provide a complete split-name mapping."
                }
                val workspace = File(cacheDir, "apks-archive-${item.packageName.replace('.', '_')}-${System.nanoTime()}")
                tempDir = workspace
                require(workspace.mkdirs()) { "Cannot create private APKS staging directory." }
                val inaccessibleSources = item.allApkPaths.any { path -> !File(path).let { it.isFile && it.canRead() } }
                val rootManager = RootAccessManager()
                val rootAvailable = inaccessibleSources && rootManager.inspect().available
                val shizuku = ShizukuFileAccessSession.current()

                val staged = item.allApkPaths.mapIndexed { index, path ->
                    control.checkCancelled()
                    val source = File(path)
                    if (source.isFile && source.canRead()) source else {
                        val splitName = if (index == 0) "base" else item.splitApkNames[index - 1]
                        val safe = splitName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
                        File(workspace, "component-${index}_${safe}.apk").also { destination ->
                            if (rootAvailable) {
                                rootManager.copyFileTo(path, destination) { control.cancelled.get() }
                            } else {
                                val service = shizuku ?: throw SecurityException(
                                    "Installed component is not readable: ${source.name}. Grant root access or authorize Shizuku."
                                )
                                service.copyFileTo(path, destination) { control.cancelled.get() }
                            }
                        }
                    }
                }

                val archiveInputs = staged.mapIndexed { index, file ->
                    val role = if (index == 0) "base" else {
                        val split = item.splitApkNames[index - 1]
                            .replace(Regex("[^A-Za-z0-9._-]"), "_")
                            .take(80)
                        "split_${index.toString().padStart(3, '0')}_${split}"
                    }
                    ApkArchiveInput(role, file)
                }
                val sourceLocales = if (Build.VERSION.SDK_INT >= 24) {
                    val localeList = resources.configuration.locales
                    (0 until localeList.size()).map { localeList[it].toLanguageTag() }
                } else @Suppress("DEPRECATION") listOf(resources.configuration.locale.toLanguageTag())
                val sourceDevice = org.json.JSONObject().apply {
                    put("sdk", Build.VERSION.SDK_INT)
                    put("supportedAbis", org.json.JSONArray(Build.SUPPORTED_ABIS.toList()))
                    put("densityDpi", resources.displayMetrics.densityDpi)
                    put("locales", org.json.JSONArray(sourceLocales))
                    put("manufacturer", Build.MANUFACTURER)
                    put("model", Build.MODEL)
                }
                val expected = contentResolver.openOutputStream(uri, "w")?.use { output ->
                    ApksArchiveBuilder.write(archiveInputs, output, control, sourceDevice)
                } ?: error("Unable to open selected APKS destination.")

                control.checkCancelled()
                val verification = contentResolver.openInputStream(uri)?.use { input ->
                    ApksArchiveVerifier.verify(input, expected)
                } ?: error("Unable to read back the exported APKS archive.")

                check(verification.verifiedComponents == item.allApkPaths.size) {
                    "APKS archive verification did not include every installed component."
                }
                val summary = buildString {
                    appendLine("Split package exported as a ZIP-based .apks archive.")
                    appendLine("Application: ${item.label}")
                    appendLine("Package: ${item.packageName}")
                    appendLine("Version code: ${item.versionCode}")
                    appendLine("Components preserved: ${verification.verifiedComponents} (base + ${verification.verifiedComponents - 1} splits)")
                    appendLine("APK payload bytes: ${formatBytes(verification.verifiedBytes)}")
                    appendLine("Archive read-back verification: passed")
                    appendLine("Component SHA-256 checks: passed")
                    appendLine()
                    appendLine("The original APK component bytes and publisher signatures are preserved. DroidConvert does not merge or re-sign this archive.")
                    appendLine("This archive uses the droidconvert-apks-v2 manifest and can be opened by the DroidConvert APKS Installer Engine.")
                    appendLine("Only components installed and readable on this device are included; missing on-demand modules cannot be recovered.")
                }
                addHistory(outputName, uri.toString(), true, summary)
                runOnUiThread {
                    activeExportControl = null
                    busy(false, "APKS archive export complete")
                    message("APKS archive export complete", summary)
                }
            } catch (error: Exception) {
                val cancelled = error is CancellationException
                deletePartialDestination(uri)
                val details = generateSequence(error as Throwable) { it.cause }
                    .map { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
                    .distinct().take(5).joinToString("\n")
                val reason = if (cancelled) "APKS archive export cancelled." else
                    "DroidConvert could not create and verify the complete split package archive. No unverified archive was retained."
                addHistory(outputName, uri.toString(), false, reason + if (details.isBlank()) "" else "\n" + details, if (cancelled) "cancelled" else "failed")
                runOnUiThread {
                    activeExportControl = null
                    busy(false, if (cancelled) "APKS export cancelled" else "APKS export failed")
                    message(if (cancelled) "APKS export cancelled" else "APKS archive export failed",
                        reason + if (details.isBlank()) "" else "\n\nTechnical details:\n" + details)
                }
            } finally {
                tempDir?.deleteRecursively()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20),dp(14),dp(20),dp(14)); setBackgroundColor(surface) }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(text("DroidConvert",21f,true,ink))
        brand.addView(text("APK WORKSPACE · 0.9.2",10f,true,muted))
        header.addView(brand, LinearLayout.LayoutParams(0,-2,1f))
        header.addView(Button(this).apply {
            text = "⚙ Settings"
            textSize = 12f
            isAllCaps = false
            contentDescription = "Open Settings"
            setOnClickListener { current = "Settings"; render() }
        }, LinearLayout.LayoutParams(-2, dp(44)))
        root.addView(header)
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { visibility=View.GONE; isIndeterminate=true }
        root.addView(progress,LinearLayout.LayoutParams(-1,dp(3)))
        cancelExportButton = Button(this).apply { text = "Cancel export"; isAllCaps = false; visibility = View.GONE; setOnClickListener { activeExportControl?.cancelled?.set(true); text = "Cancelling…"; isEnabled = false; status.text = "Cancellation requested; stopping safely…" } }
        root.addView(cancelExportButton, LinearLayout.LayoutParams(-1, dp(44)))
        val scroll = ScrollView(this).apply { clipToPadding=false }
        page = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(20),dp(18),dp(26)) }
        scroll.addView(page)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        status = text("Ready",11f,false,muted).apply { setPadding(dp(18),dp(5),dp(18),dp(5)) }
        root.addView(status)
        root.addView(navigation())
        setContentView(root)
        render()
        requestPackageInventoryConsent()
        handleIncomingApksIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingApksIntent(intent)
    }

    private fun handleIncomingApksIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_VIEW) return
        val uri = incoming.data ?: return
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull().orEmpty()
        val mime = incoming.type.orEmpty()
        if (!name.endsWith(".apks", ignoreCase = true) &&
            mime !in setOf("application/zip", "application/octet-stream")) return
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        analyzeSelectedApks(uri)
    }

    /**
     * Installed-app inventory is sensitive package-visibility data under Google Play policy.
     * Explain the local use before the first scan and let the user decline.
     */
    private fun requestPackageInventoryConsent() {
        val preferences = getSharedPreferences("privacy_consent", MODE_PRIVATE)
        if (preferences.getBoolean("package_inventory_disclosure_accepted", false)) {
            scan()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Installed-app access")
            .setMessage(
                "DroidConvert reads installed app names, package IDs, version details and APK file locations so you can inspect and export app packages on this device. The inventory is processed locally and is not uploaded by this feature. It does not include private app data, passwords or account contents. Android and Google Play may limit which packages are visible. Do you agree to continue?"
            )
            .setPositiveButton("Agree and continue") { _, _ ->
                preferences.edit().putBoolean("package_inventory_disclosure_accepted", true).apply()
                scan()
            }
            .setNegativeButton("Not now") { _, _ ->
                busy(false, "App inventory scan not started")
                apps = emptyList()
                render()
            }
            .setCancelable(false)
            .show()
    }

    private fun navigation() = LinearLayout(this).apply {
        gravity=Gravity.CENTER; setPadding(dp(4),dp(5),dp(4),dp(5)); setBackgroundColor(surface)
        listOf("Home","Apps","Analyze","History").forEach { name ->
            addView(Button(this@MainActivity).apply {
                text=name; textSize=11f; isAllCaps=false; minHeight=dp(48); isSelected=current==name; contentDescription="$name tab"
                setTextColor(if(current==name) accent else muted); setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { current=name; render() }
            },LinearLayout.LayoutParams(0,dp(48),1f))
        }
    }
    private fun render() {
        page.removeAllViews()
        when(current) {
            "Home" -> dashboard()
            "Apps" -> appPage()
            "Analyze" -> analyzePage()
            "History" -> historyPage()
            else -> settingsPage()
        }
        (root.getChildAt(root.childCount-1) as? LinearLayout)?.let { root.removeViewAt(root.childCount-1); root.addView(navigation()) }
    }
    private fun dashboard() {
        heading("Dashboard","A clear view of your installed packages and export workspace.")
        val stats=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        stats.addView(stat("APPS FOUND",apps.size.toString(),"Detected packages"),LinearLayout.LayoutParams(0,-2,1f))
        stats.addView(space(8),LinearLayout.LayoutParams(dp(8),1))
        stats.addView(stat("SOURCE SIZE",formatBytes(apps.sumOf{it.totalSourceBytes}),"APK files"),LinearLayout.LayoutParams(0,-2,1f))
        page.addView(stats)
        section("Package installer")
        action("APKS Installer","Analyze device-compatible Base and Split APKs, then install them together","Select APKS file") {
            openApks.launch(arrayOf("application/octet-stream", "application/zip"))
        }
        section("Quick actions")
        action("Installed applications","Search, inspect and export APK packages","Browse apps") { current="Apps"; render() }
        action("Compatibility analyzer","Review package requirements against this device","Open analyzer") { current="Analyze"; render() }
        section("Storage overview")
        // Measure the device's shared internal data volume, not DroidConvert's private
        // app-data directory. filesDir points into the same volume but obscures the
        // distinction between total capacity, used space, and free space in the UI.
        val fs = runCatching { android.os.StatFs(android.os.Environment.getDataDirectory().absolutePath) }.getOrNull()
        if (fs != null) {
            val totalBytes = fs.totalBytes.coerceAtLeast(0L)
            val freeBytes = fs.availableBytes.coerceIn(0L, totalBytes)
            val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
            val usedPercent = if (totalBytes > 0L) ((usedBytes * 100.0) / totalBytes).toInt().coerceIn(0, 100) else 0
            info(
                "Internal device storage",
                "${formatBytes(usedBytes)} used of ${formatBytes(totalBytes)} · ${formatBytes(freeBytes)} available",
                "Storage usage: $usedPercent%. This reports the shared internal data volume visible to Android, not just DroidConvert's own files. Removable SD cards and other separate volumes are not included."
            )
        } else {
            info("Internal device storage", "Unavailable", "Android did not provide storage-volume statistics.")
        }
        section("Recent activity")
        val historyCount = readHistory().length()
        action("Export history", "${historyCount} recorded export attempts", "View history") { current="History"; render() }
    }
    private fun appPage() {
        heading("Installed applications","${apps.size} packages detected on this device.")
        info("Ekspor satu APK","Pilih aplikasi yang terpasang. DroidConvert menyalin APK tunggal atau menggabungkan base APK dan seluruh split yang tersedia menjadi satu APK.","Aplikasi split akan ditandatangani ulang dengan sertifikat DroidConvert. Pengguna harus menyetujui risiko perubahan perilaku sebelum rekonstruksi. Jika validasi struktur, DEX, resource, native library, atau tanda tangan gagal, ekspor dibatalkan.")
        val search=EditText(this).apply {
            hint="Search app name or package ID"; setSingleLine(true); textSize=14f; setTextColor(ink); setHintTextColor(muted)
            setPadding(dp(14),dp(12),dp(14),dp(12)); background=shape(surface,13,stroke); setText(query)
            addTextChangedListener(object: android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){ query=s?.toString().orEmpty(); renderRows() }
                override fun afterTextChanged(s:android.text.Editable?){}
            })
        }
        val searchRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        searchRow.addView(search,LinearLayout.LayoutParams(0,-2,1f))
        searchRow.addView(button("Refresh") { scan() })
        page.addView(searchRow)
        val filters=Spinner(this).apply {
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("All packages","Single APK","Split APK"))
            setSelection(listOf("All","Single APK","Split APK").indexOf(packageFilter).coerceAtLeast(0))
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {
                    packageFilter=listOf("All","Single APK","Split APK")[position]
                    renderRows()
                }
            }
        }
        page.addView(filters)
        page.addView(Button(this).apply { text=if(largestFirst) "Sort: Largest first" else "Sort: Name A–Z"; isAllCaps=false; setOnClickListener { largestFirst=!largestFirst; text=if(largestFirst) "Sort: Largest first" else "Sort: Name A–Z"; renderRows() } })
        val rows=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; tag="rows" }
        page.addView(rows); renderRows()
    }
    private fun renderRows() {
        val rows=page.findViewWithTag<LinearLayout>("rows") ?: return
        rows.removeAllViews()
        val filtered=apps.filter{(it.label.contains(query,true)||it.packageName.contains(query,true)) &&
            (packageFilter=="All" || (packageFilter=="Split APK" && it.isSplitPackage) || (packageFilter=="Single APK" && !it.isSplitPackage))}
            .let{if(largestFirst) it.sortedByDescending{p->p.totalSourceBytes} else it.sortedBy{p->p.label.lowercase()}}
        if(filtered.isEmpty()){ rows.addView(card("No matching applications","Try another name or package ID.","Packages are limited to those visible to Android.")); return }
        filtered.forEach { item ->
            val c=columnCard()
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            row.addView(ImageView(this).apply{setImageDrawable(packageManager.getApplicationIcon(item.packageName));layoutParams=LinearLayout.LayoutParams(dp(44),dp(44));contentDescription="${item.label} application icon"})
            val details=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),0,0,0)}
            details.addView(text(item.label,15f,true,ink))
            details.addView(text("Version ${item.versionName ?: "Unknown"} · ${formatBytes(item.totalSourceBytes)}",12f,false,muted))
            details.addView(text("${if(item.isSplitPackage) "Split APK" else "Single APK"} · ${item.packageName}",10f,false,muted))
            row.addView(details,LinearLayout.LayoutParams(0,-2,1f)); c.addView(row)
            val actions=LinearLayout(this).apply{gravity=Gravity.END}
            actions.addView(button("Details"){showDetails(item)})
            actions.addView(button("Analyze"){analyze(item)})
            actions.addView(button("Export one APK") {
                selected = item
                pendingOutputName = packageExportFileName(item)
                if (item.isSplitPackage) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Split reconstruction risk")
                        .setMessage("DroidConvert will merge every installed split into one APK and sign it with its own export certificate. The original publisher signature will not be retained. Login, purchases, updates, DRM, signature-protected APIs, anti-tamper checks or other features may fail. Features not installed on this device cannot be recovered. Continue only if you accept these risks.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("I accept — create one APK") { _, _ -> savePackage.launch(pendingOutputName) }
                        .show()
                } else {
                    savePackage.launch(pendingOutputName)
                }
            })
            if (item.isSplitPackage) {
                actions.addView(button("Export split ZIP (.apks)") {
                    selected = item
                    pendingOutputName = packageExportArchiveFileName(item)
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Preserve split package")
                        .setMessage("DroidConvert will export the installed base APK and every installed split as a ZIP-based .apks package. Original APK bytes and publisher signatures are preserved; components are not merged or re-signed. The archive can be opened by APKS Installer Engine. Optional modules that are not installed on this device cannot be included.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Export .apks") { _, _ -> saveApksArchive.launch(pendingOutputName) }
                        .show()
                })
            }
            c.addView(actions); rows.addView(c); rows.addView(space(9))
        }
    }
    private fun friendlyExportFailure(error: Throwable): String {
        val detail = error.message.orEmpty().lowercase()
        return when {
            "shizuku" in detail || "not readable" in detail || "cannot read installed component" in detail ->
                "Android membatasi akses ke berkas aplikasi yang terpasang. Aktifkan akses Shizuku yang diminta, lalu coba lagi."
            "protected" in detail ->
                "Aplikasi sumber memiliki perlindungan terhadap perubahan. DroidConvert tidak akan melewati perlindungan tersebut."
            "unresolved in-package" in detail || "missing component" in detail || "inventory is incomplete" in detail ->
                "Tidak semua komponen atau kode aplikasi tersedia. Perbarui daftar aplikasi dan pastikan seluruh komponen yang terpasang dapat dibaca."
            "different signing" in detail || "signing certificate" in detail || "signer" in detail ->
                "Sertifikat penandatanganan antarbagian aplikasi tidak konsisten. Demi keamanan, proses rekonstruksi dihentikan."
            "conflicting duplicate" in detail || "duplicate class" in detail ->
                "Ditemukan bagian kode atau berkas yang saling bertentangan. Menggabungkannya dapat merusak aplikasi, jadi ekspor dihentikan."
            "native librar" in detail || "abi" in detail ->
                "Pustaka native aplikasi tidak dapat digabungkan secara lengkap. APK hasilnya tidak aman untuk diberikan."
            "resource" in detail || "manifest" in detail ->
                "Struktur resource atau manifest aplikasi tidak dapat direkonstruksi dengan benar."
            "signature verification" in detail || "package manager rejected" in detail ->
                "Android menolak hasil pemeriksaan APK. Berkas hasil rekonstruksi tidak akan disimpan."
            else ->
                "DroidConvert tidak dapat membuktikan bahwa seluruh komponen aplikasi berhasil menjadi satu APK yang valid. Coba perbarui daftar aplikasi dan ulangi ekspor."
        }
    }

    private fun packageExportArchiveFileName(item: InstalledPackage): String {
        val label = item.label.trim()
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
            .take(64)
            .ifBlank { "Application" }
        return "$label.apks"
    }

    private fun packageExportFileName(item: InstalledPackage): String {
        val label = item.label.trim()
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
            .take(64)
            .ifBlank { "Application" }
        return "$label.apk"
    }

    private fun visiblePackages(): List<InstalledPackage> = apps.filter {
        (it.label.contains(query, true) || it.packageName.contains(query, true)) &&
            (packageFilter == "All" || (packageFilter == "Split APK" && it.isSplitPackage) || (packageFilter == "Single APK" && !it.isSplitPackage))
    }

    private fun showDetails(item: InstalledPackage) {
        val splitDetails = if (item.splitApkPaths.isEmpty()) "None" else item.splitApkPaths.mapIndexed { index, path ->
            "${index + 1}. ${File(path).name} · ${formatBytes(File(path).length())}"
        }.joinToString("\n")
        val details = buildString {
            append("Application: ").append(item.label)
            append("\nPackage: ").append(item.packageName)
            append("\nVersion: ").append(item.versionName ?: "Unknown")
            append("\nVersion code: ").append(item.versionCode)
            append("\nFirst installed: ").append(if (item.firstInstallTime > 0L) java.util.Date(item.firstInstallTime).toString() else "Not reported")
            append("\nLast updated: ").append(if (item.lastUpdateTime > 0L) java.util.Date(item.lastUpdateTime).toString() else "Not reported")
            append("\nMinimum SDK: ").append(item.minSdkVersion?.toString() ?: "Not reported")
            append("\nTarget SDK: ").append(item.targetSdkVersion?.toString() ?: "Not reported")
            append("\nNative library directory: ").append(item.nativeLibraryDir ?: "Not reported")
            append("\nShared libraries: ").append(item.sharedLibraryFiles.ifEmpty { listOf("None reported") }.joinToString(", "))
            append("\nPackage layout: ").append(if (item.isSplitPackage) "Base + ${item.splitApkPaths.size} split APK(s)" else "Single APK")
            append("\nTotal source size: ").append(formatBytes(item.totalSourceBytes))
            append("\n\nBase APK\n").append(item.baseApkPath)
            append("\n\nSplit components\n").append(splitDetails)
            if (item.inventoryWarnings.isNotEmpty()) {
                append("\n\nInventory warnings\n").append(item.inventoryWarnings.joinToString("\n"))
            }
            if (item.isSplitPackage) append("\n\nExport format\nOne standalone .apk is built by merging the base APK and all installed split components. It is re-signed with the DroidConvert export certificate; the original publisher signature is not retained and application behavior may change.")
            append("\n\nNative ABIs\n").append(item.nativeAbis.sorted().ifEmpty { listOf("No native libraries detected") }.joinToString(", "))
        }
        AlertDialog.Builder(this).setTitle("Application details").setMessage(details)
            .setPositiveButton("Close", null)
            .setNeutralButton("Analyze") { _, _ -> analyze(item) }
            .show()
    }
    private fun analyzePage() {
        heading("Compatibility analyzer","Static checks of APK requirements against this device. This is not a guarantee of runtime behavior.")
        if(apps.isEmpty()) info("No applications loaded","Scan installed applications first.","Open Apps and refresh the inventory.")
        apps.sortedBy{it.label.lowercase()}.forEach{item->action(item.label,item.packageName,"Run compatibility check"){analyze(item)}}
    }
    private fun historyPage() {
        val entries = readHistory()
        heading("Export history", entries.length().toString() + " export attempts recorded on this device.")
        val search = EditText(this).apply {
            hint = "Search exported filename"; setSingleLine(true); textSize = 14f
            setTextColor(ink); setHintTextColor(muted); setPadding(dp(14), dp(12), dp(14), dp(12))
            background = shape(surface, 13, stroke); setText(historyQuery)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { historyQuery = s?.toString().orEmpty(); renderHistoryRows() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        page.addView(search)
        val filters = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("All outcomes", "Completed", "Failed", "Cancelled"))
            setSelection(listOf("All", "Completed", "Failed", "Cancelled").indexOf(historyFilter).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { historyFilter = listOf("All", "Completed", "Failed", "Cancelled")[position]; renderHistoryRows() }
            }
        }
        page.addView(filters)
        if (entries.length() > 0) page.addView(button("Clear history") {
            AlertDialog.Builder(this).setTitle("Clear export history?")
                .setMessage("This removes local activity records only. Exported APK files will not be deleted.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> getSharedPreferences("export_history", MODE_PRIVATE).edit().remove("entries").apply(); render() }.show()
        })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "history_rows" }
        page.addView(rows); renderHistoryRows()
    }
    private fun renderHistoryRows() {
        val rows = page.findViewWithTag<LinearLayout>("history_rows") ?: return
        rows.removeAllViews()
        val entries = readHistory()
        val matching = (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }.filter { item ->
            val success = item.optBoolean("success", false)
            val outcome = item.optString("outcome", if (success) "completed" else "failed")
            val outcomeMatches = historyFilter == "All" || (historyFilter == "Completed" && success) || (historyFilter == "Failed" && outcome == "failed") || (historyFilter == "Cancelled" && outcome == "cancelled")
            outcomeMatches && item.optString("fileName").contains(historyQuery, ignoreCase = true)
        }.reversed()
        if (matching.isEmpty()) { rows.addView(card("No matching export records", "Adjust the search or outcome filter.", "Cancelled document-picker operations are not recorded as export attempts.")); return }
        matching.forEach { item ->
            val success = item.optBoolean("success", false)
            val outcome = item.optString("outcome", if (success) "completed" else "failed")
            val stamp = java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(item.optLong("timestamp")))
            val fileName = item.optString("fileName", "Export")
            val c = columnCard()
            c.addView(text(fileName, 14f, true, ink))
            c.addView(text(when (outcome) { "cancelled" -> "Cancelled"; "completed" -> "Completed"; else -> "Failed" }, 12f, true, when (outcome) { "cancelled" -> muted; "completed" -> Color.rgb(35, 150, 105); else -> Color.rgb(205, 75, 75) }))
            c.addView(text(stamp, 11f, false, muted)); c.addView(text(item.optString("message"), 11f, false, muted))
            if (success && (fileName.endsWith(".apk", ignoreCase = true) || fileName.endsWith(".apks", ignoreCase = true))) {
                c.addView(button(if (fileName.endsWith(".apks", ignoreCase = true)) "Install complete split package" else "Install APK") {
                    installExportedFile(item.optString("destination"), fileName)
                })
                if (fileName.endsWith(".apk", ignoreCase = true)) {
                    c.addView(button("Open APK") { openExportedFile(item.optString("destination"), fileName) })
                }
            }
            rows.addView(c); rows.addView(space(9))
        }
    }
    private fun installExportedFile(destination: String, fileName: String) {
        val uri = runCatching { android.net.Uri.parse(destination) }.getOrNull()
        if (uri == null || destination.isBlank()) {
            message("File location unavailable", "The saved export destination could not be read.")
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:$packageName")
            )
            try {
                startActivity(settingsIntent)
                message("Allow package installation", "Enable permission for DroidConvert to install APK files, then return to Export history and tap Install package again.")
            } catch (_: Exception) {
                message("Permission required", "Allow installation from this source in Android Settings, then retry.")
            }
            return
        }
        busy(true, "Preparing package installation…")
        worker.execute {
            try {
                val splitArchive = fileName.endsWith(".apks", ignoreCase = true)
                require(splitArchive || fileName.endsWith(".apk", ignoreCase = true)) {
                    "Unsupported export format. Choose a standalone .apk or complete .apks package."
                }
                ApkPackageInstaller.install(this, uri, splitArchive)
                runOnUiThread {
                    busy(false, "Installation handed to Android")
                    message(
                        "Android installer opened",
                        if (splitArchive) "DroidConvert submitted the complete base-and-split APK set to Android Package Installer in one session. Confirm installation in the Android system dialog." else "DroidConvert submitted the standalone APK to Android Package Installer. Confirm installation in the Android system dialog."
                    )
                }
            } catch (error: Exception) {
                runOnUiThread {
                    busy(false, "Installation could not start")
                    message("Installation failed", error.message ?: "Android rejected the exported package.")
                }
            }
        }
    }

    private fun openExportedFile(destination: String, fileName: String) {
        if (destination.isBlank()) { message("File location unavailable", "This history record does not contain a destination URI."); return }
        val uri = runCatching { android.net.Uri.parse(destination) }.getOrNull()
        if (uri == null) { message("Invalid file location", "The saved destination URI could not be read."); return }
        if (!fileName.endsWith(".apk", ignoreCase = true)) { message("Unsupported file", "Only standalone .apk files can be opened directly. Install .apks exports from Export history so Android receives all split components together."); return }
        val mimeType = "application/vnd.android.package-archive"
        val viewIntent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, mimeType); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        try { startActivity(Intent.createChooser(viewIntent, "Open " + fileName)) }
        catch (_: android.content.ActivityNotFoundException) { message("No compatible app", "No installed application can open this file type. The exported file remains in its chosen destination.") }
        catch (_: SecurityException) { message("File access unavailable", "Android or the document provider no longer grants access to this URI. Find the exported file in the destination you selected.") }
    }
    private fun readHistory(): org.json.JSONArray = runCatching {
        org.json.JSONArray(getSharedPreferences("export_history", MODE_PRIVATE).getString("entries", "[]"))
    }.getOrElse { org.json.JSONArray() }
    private fun addHistory(fileName: String, uri: String, success: Boolean, message: String, outcome: String = if (success) "completed" else "failed") {
        val entries = readHistory()
        entries.put(org.json.JSONObject().apply {
            put("fileName", fileName)
            put("destination", uri)
            put("success", success)
            put("outcome", outcome)
            put("message", message)
            put("timestamp", System.currentTimeMillis())
        })
        while (entries.length() > 100) entries.remove(0)
        getSharedPreferences("export_history", MODE_PRIVATE).edit().putString("entries", entries.toString()).apply()
    }
    private fun settingsPage() {
        heading("Settings","Preferences and capability information.")
        action("System Access Center","Inspect SAF, all-files access, Shizuku, ADB-shell and root capabilities.","Open access center") {
            startActivity(Intent(this, SystemAccessActivity::class.java))
        }
        info("Appearance","Follows Android system theme","Light and dark modes follow your device's system setting.")
        info("Export verification","Standalone APK and byte-preserving split APKS exports.","Single APK sources are copied byte-for-byte. Split packages can be exported as a complete .apks archive that preserves each original component and signature, or explicitly reconstructed into one standalone APK using ARSCLib. Reconstruction changes the publisher signing identity and may alter application behavior.")
        val inventory = PackageInventory(this)
        val visibility = if (inventory.hasBroadPackageVisibility()) "Broad package visibility available" else "Limited to packages visible through Android queries"
        info("Package inventory access",visibility,"On Android 11+, complete inventory requires QUERY_ALL_PACKAGES. Google Play requires an approved Permissions Declaration for eligible core use cases; the launcher-query fallback cannot show every installed package.")
        val installPermission = if (android.os.Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) "Allowed by Android" else "Not allowed yet"
        info("Package installation permission",installPermission,"Enable Allow from this source in Android Settings before using Install package. Android always controls the final confirmation and compatibility checks.")
        info("Privacy and access","Android package visibility","DroidConvert exports APK source files; it does not claim access to private app data.")
        info("Version","DroidConvert 0.9.2","APK tunggal diekspor tanpa perubahan. Paket split dapat diekspor sebagai arsip .apks yang mempertahankan komponen dan tanda tangan asli, atau direkonstruksi menjadi satu APK jika pengguna memilihnya. Rekonstruksi satu APK mengganti sertifikat penerbit dan dapat memengaruhi fungsi yang bergantung pada tanda tangan asli.")
    }
    private fun scan() {
        busy(true,"Scanning installed applications…")
        worker.execute {
            try {
                val inventory = PackageInventory(this)
                val found = inventory.listInstalledPackages()
                val broadVisibility = inventory.hasBroadPackageVisibility()
                runOnUiThread {
                    apps = found
                    busy(false, "${found.size} applications detected" + if (broadVisibility) "" else " · limited visibility")
                    render()
                    if (!broadVisibility) {
                        message(
                            "Limited app visibility",
                            "Android is only showing packages visible to this app. DroidConvert includes a launcher-app fallback, but a complete inventory requires QUERY_ALL_PACKAGES to be granted and approved for this app's core use in Google Play Console. This restriction cannot be bypassed by code."
                        )
                    }
                }
            } catch(e:Exception) {
                runOnUiThread {
                    busy(false,"Scan failed")
                    message("Unable to scan",e.message ?: "Check package visibility access and try again.")
                }
            }
        }
    }
    private fun analyze(item:InstalledPackage) {
        busy(true,"Analyzing ${item.label}…")
        worker.execute {
            try {
                val r=CompatibilityInspector(this).inspect(item.baseApkPath,item.nativeAbis)
                val details=buildString {
                    append("Result: ").append(r.status.name.replace('_',' '))
                    if(r.reasons.isNotEmpty()) append("\n\nFindings\n• ").append(r.reasons.joinToString("\n• "))
                    if(r.missingRequirements.isNotEmpty()) append("\n\nEvidence unavailable\n• ").append(r.missingRequirements.joinToString("\n• "))
                    append("\n\nStatic assessment only; no application execution test was performed.")
                }
                runOnUiThread{busy(false,"Analysis complete");message("Compatibility · ${item.label}",details)}
            } catch(e:Exception){runOnUiThread{busy(false,"Analysis unavailable");message("Analysis unavailable",e.message ?: "Try again.")}}
        }
    }
    private fun newExportControl(): ExportControl = ExportControl { completed, total, phase ->
        runOnUiThread {
            progress.isIndeterminate = false
            progress.max = 1000
            progress.progress = if (total <= 0L) 0 else ((completed.coerceAtMost(total) * 1000L) / total).toInt()
            val percent = if (total <= 0L) 0 else ((completed.coerceAtMost(total) * 100L) / total).toInt()
            status.text = "$phase · $percent% (" + formatBytes(completed) + " / " + formatBytes(total) + ")"
            progress.contentDescription = status.text
        }
    }
    private fun showExportProgress(label: String) {
        progress.visibility = View.VISIBLE; progress.isIndeterminate = false; progress.max = 1000; progress.progress = 0
        cancelExportButton.visibility = View.VISIBLE; cancelExportButton.isEnabled = true; cancelExportButton.text = "Cancel export"
        status.text = label; status.announceForAccessibility(label)
    }
    private fun deletePartialDestination(uri: android.net.Uri) {
        runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
            .recoverCatching { contentResolver.delete(uri, null, null) }
    }
    private fun busy(value:Boolean,message:String="Ready"){
        progress.visibility=if(value) View.VISIBLE else View.GONE
        if (!value) { progress.isIndeterminate = true; cancelExportButton.visibility = View.GONE; cancelExportButton.isEnabled = true; activeExportControl = null }
        progress.contentDescription=message;status.text=message;status.announceForAccessibility(message)
    }
    private fun heading(title:String,subtitle:String){page.addView(text(title,25f,true,ink));page.addView(text(subtitle,13f,false,muted).apply{setPadding(0,dp(5),0,dp(18))})}
    private fun section(value:String){page.addView(text(value,16f,true,ink).apply{setPadding(0,dp(20),0,dp(10))})}
    private fun stat(title:String,value:String,foot:String)=columnCard().apply{addView(text(title,9f,true,muted));addView(text(value,22f,true,accent).apply{setPadding(0,dp(8),0,dp(4))});addView(text(foot,10f,false,muted))}
    private fun action(title:String,sub:String,cta:String,click:()->Unit){columnCard().also{it.addView(text(title,15f,true,ink));it.addView(text(sub,12f,false,muted).apply{setPadding(0,dp(5),0,dp(8))});it.addView(button(cta,click));page.addView(it);page.addView(space(9))}}
    private fun info(title:String,value:String,foot:String){page.addView(card(title,value,foot));page.addView(space(9))}
    private fun card(title:String,value:String,foot:String)=columnCard().apply{addView(text(title,14f,true,ink));addView(text(value,13f,true,accent).apply{setPadding(0,dp(5),0,dp(4))});addView(text(foot,11f,false,muted))}
    private fun columnCard()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(14),dp(14),dp(12));background=shape(surface,16,stroke);elevation=dp(1).toFloat()}
    private fun text(s:String,size:Float,bold:Boolean,color:Int)=TextView(this).apply{text=s;textSize=size;setTextColor(color);if(bold)setTypeface(typeface,Typeface.BOLD)}
    private fun button(s:String,click:()->Unit)=Button(this).apply{text=s;textSize=12f;isAllCaps=false;minHeight=dp(48);setOnClickListener{click()}}
    private fun space(h:Int)=View(this).apply{layoutParams=LinearLayout.LayoutParams(-1,dp(h))}
    private fun shape(color:Int,r:Int,border:Int?=null)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat();if(border!=null)setStroke(dp(1),border)}
    private fun message(title:String,body:String){AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("OK",null).show()}
    private fun formatBytes(n:Long)=when{n>=1073741824L->"%.2f GB".format(n/1073741824.0);n>=1048576L->"%.1f MB".format(n/1048576.0);else->"$n B"}
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    override fun onDestroy(){worker.shutdown();super.onDestroy()}
}

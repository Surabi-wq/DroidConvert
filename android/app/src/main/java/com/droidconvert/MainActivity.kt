package com.droidconvert

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
    private var pendingUniversalSource: android.net.Uri? = null
    private var query = ""
    private var largestFirst = false
    private var packageFilter = "All"
    private var historyQuery = ""
    private var historyFilter = "All"
    private val selectedPackageNames = linkedSetOf<String>()
    private var pendingBatchApps: List<InstalledPackage> = emptyList()
    private var pendingBatchOutputName = "DroidConvert_Batch.zip"
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val bg get() = if (dark) Color.rgb(16,24,39) else Color.rgb(247,248,250)
    private val surface get() = if (dark) Color.rgb(27,38,56) else Color.WHITE
    private val ink get() = if (dark) Color.rgb(238,242,248) else Color.rgb(24,34,50)
    private val muted get() = if (dark) Color.rgb(163,174,190) else Color.rgb(105,116,132)
    private val accent get() = if (dark) Color.rgb(125,174,255) else Color.rgb(45,105,205)
    private val stroke get() = if (dark) Color.rgb(53,66,85) else Color.rgb(229,233,239)

    private val savePackage = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        val item = selected
        if (uri == null || item == null) { busy(false, "Export cancelled"); return@registerForActivityResult }
        exportSelectedPackage(uri, item, pendingOutputName, splitArchive = false)
    }

    private val importSplitPackage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        installSplitArchive(uri)
    }

    private val openUniversalApkSet = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        pendingUniversalSource = uri
        saveUniversalApk.launch("DroidConvert_Universal.apk")
    }

    private val saveUniversalApk = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { destination ->
        val source = pendingUniversalSource
        pendingUniversalSource = null
        if (destination == null || source == null) { busy(false, "Universal APK extraction cancelled"); return@registerForActivityResult }
        runUniversalApkExtraction(source, destination)
    }

    private val saveSplitPackage = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val item = selected
        if (uri == null || item == null) { busy(false, "Export cancelled"); return@registerForActivityResult }
        exportSelectedPackage(uri, item, pendingOutputName, splitArchive = true)
    }

    private fun runUniversalApkExtraction(source: android.net.Uri, destination: android.net.Uri) {
        val outputName = "DroidConvert_Universal.apk"
        val control = newExportControl()
        activeExportControl = control
        showExportProgress("Extracting and validating universal.apk…")
        worker.execute {
            try {
                val receipt = ApkSetUniversalExtractor.extract(this, source, destination, control)
                val summary = "Universal APK extracted from APK Set · ${receipt.packageName} · version ${receipt.versionCode} · ${formatBytes(receipt.bytes)} · SHA-256 ${receipt.sha256}. The APK payload was not rebuilt or re-signed."
                addHistory(outputName, destination.toString(), true, summary)
                runOnUiThread {
                    activeExportControl = null
                    busy(false, "Universal APK export complete")
                    message("Universal APK export complete", summary)
                }
            } catch (error: Exception) {
                val cancelled = error is CancellationException
                deletePartialDestination(destination)
                addHistory(outputName, destination.toString(), false, error.message ?: "Universal APK extraction failed.", if (cancelled) "cancelled" else "failed")
                runOnUiThread {
                    activeExportControl = null
                    busy(false, if (cancelled) "Universal APK extraction cancelled" else "Universal APK extraction failed")
                    message("Universal APK extraction failed", error.message ?: "The selected APK Set could not provide a verified universal.apk.")
                }
            }
        }
    }

    /** Exports a single APK or a complete, byte-preserving split package set. */
    private fun exportSelectedPackage(uri: android.net.Uri, item: InstalledPackage, outputName: String, splitArchive: Boolean) {
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val control = newExportControl()
        activeExportControl = control
        showExportProgress(if (splitArchive) "Preparing complete APK set…" else "Preparing APK export…")
        worker.execute {
            try {
                val summary = if (splitArchive) {
                    require(item.isSplitPackage) { "This package is not a split installation." }
                    require(item.splitApkNames.size == item.splitApkPaths.size) {
                        "Android did not provide a complete split-name map for this installation. Refresh the app list and retry; no incomplete file was exported."
                    }
                    require(item.splitApkNames.distinct().size == item.splitApkNames.size) { "Android returned duplicate split names." }
                    val inputs = mutableListOf(ApkArchiveInput("base", File(item.baseApkPath)))
                    item.splitApkPaths.forEachIndexed { index, path ->
                        val splitName = item.splitApkNames[index]
                        require(splitName.matches(Regex("[A-Za-z0-9._-]{1,100}"))) { "Android returned an invalid split name: $splitName" }
                        inputs += ApkArchiveInput("split_${splitName}", File(path))
                    }
                    val receipt = contentResolver.openOutputStream(uri)?.use { output ->
                        ApksArchiveBuilder.write(inputs, output, control)
                    } ?: error("Unable to open the selected .apks destination")
                    val verified = contentResolver.openInputStream(uri)?.use { input ->
                        ApksArchiveVerifier.verify(input, receipt)
                    } ?: error("Unable to read back the exported APK set")
                    check(verified.verifiedComponents == inputs.size) { "APK set verification found missing components." }
                    check(verified.verifiedBytes == receipt.bytesWritten) { "APK set verification found a size mismatch." }
                    "Complete package set exported: ${verified.verifiedComponents} APK components · ${formatBytes(verified.verifiedBytes)} · SHA-256 verified. Use “Install complete APK set” in DroidConvert export history; Android does not install .apks archives by opening them as if they were a single .apk."
                } else {
                    require(!item.isSplitPackage) { "This app requires split components. Export it as a complete .apks package set instead of an incomplete base.apk." }
                    val result = ApkExporter.export(File(item.baseApkPath), uri, contentResolver, control)
                    "Single APK exported · ${formatBytes(result.bytes)} · SHA-256 read-back verified. The original APK bytes and signature were preserved."
                }
                addHistory(outputName, uri.toString(), true, summary)
                runOnUiThread {
                    activeExportControl = null
                    busy(false, "Export complete")
                    message("Export complete", summary)
                }
            } catch (e: Exception) {
                val cancelled = e is CancellationException
                deletePartialDestination(uri)
                addHistory(outputName, uri.toString(), false, e.message ?: "Export failed.", if (cancelled) "cancelled" else "failed")
                runOnUiThread {
                    activeExportControl = null
                    busy(false, if (cancelled) "Export cancelled" else "Export failed")
                    message(if (cancelled) "Export cancelled" else "Export failed", e.message ?: "Choose another destination.")
                }
            }
        }
    }

    private val saveBatch = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val batch = pendingBatchApps.toList()
        val outputName = pendingBatchOutputName
        if (uri == null || batch.isEmpty()) { busy(false, "Batch export cancelled"); return@registerForActivityResult }
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val control = newExportControl()
        activeExportControl = control
        showExportProgress("Preparing batch export…")
        worker.execute {
            try {
                val inputs = batch.map { item -> BatchApkPackage(item.packageName, item.label, item.allApkPaths.map(::File)) }
                val receipt = contentResolver.openOutputStream(uri)?.use { BatchApkArchiveBuilder.write(inputs, it, control) } ?: error("Cannot open the selected destination")
                control.report(receipt.bytesWritten, receipt.bytesWritten, "Verifying saved batch archive")
                val verified = contentResolver.openInputStream(uri)?.use { BatchApkArchiveVerifier.verify(it, receipt) } ?: error("Cannot read the saved archive for verification")
                check(verified.verifiedApplications == batch.size)
                check(verified.verifiedComponents == receipt.componentCount)
                check(verified.verifiedBytes == receipt.bytesWritten)
                val summary = "Verified ${verified.verifiedApplications} apps, ${verified.verifiedComponents} APK components · ${formatBytes(verified.verifiedBytes)} · SHA-256 checked."
                addHistory(outputName, uri.toString(), true, summary)
                runOnUiThread { activeExportControl = null; selectedPackageNames.clear(); busy(false, "Batch export complete"); render(); message("Batch export complete", summary) }
            } catch (e: Exception) {
                val cancelled = e is CancellationException
                if (cancelled) deletePartialDestination(uri)
                addHistory(outputName, uri.toString(), false, e.message ?: "Batch export failed.", if (cancelled) "cancelled" else "failed")
                runOnUiThread { activeExportControl = null; busy(false, if (cancelled) "Batch export cancelled" else "Batch export failed"); message(if (cancelled) "Batch export cancelled" else "Batch export failed", e.message ?: "Choose another destination.") }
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
        brand.addView(text("APK WORKSPACE",10f,true,muted))
        header.addView(brand, LinearLayout.LayoutParams(0,-2,1f))
        header.addView(text("DC",14f,true,Color.WHITE).apply { gravity=Gravity.CENTER; background=shape(accent,12); setPadding(dp(12),dp(9),dp(12),dp(9)) })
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
        listOf("Home","Apps","Analyze","History","Settings").forEach { name ->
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
        section("Quick actions")
        action("Installed applications","Search, inspect and export APK packages","Browse apps") { current="Apps"; render() }
        action("Compatibility analyzer","Review package requirements against this device","Open analyzer") { current="Analyze"; render() }
        action("Install APK set from file","Install a transferred .apks archive with all base and split components. Do not install base.apk by itself.","Choose .apks file") { importSplitPackage.launch(arrayOf("application/zip", "application/octet-stream")) }
        action("Extract Universal APK from APK Set","Extract and validate an existing universal.apk. Device-targeted split archives without universal.apk are not merged.","Choose APK Set") { openUniversalApkSet.launch(arrayOf("application/zip", "application/octet-stream")) }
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
        info("APK export and installation","Single installs use .apk; split installs use .apks.","IMPORTANT: Never extract this archive and tap base.apk. It is only one part of the app and Android will report it as incompatible. Use Install APK set from file to submit every component together.")
        page.addView(button("Install APK set from file") { importSplitPackage.launch(arrayOf("application/zip", "application/octet-stream")) })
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
        val selectionBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        selectionBar.addView(text("0 applications selected", 12f, true, accent).apply { tag = "batch_count" })
        val selectionActions = LinearLayout(this).apply { gravity = Gravity.END; orientation = LinearLayout.HORIZONTAL }
        selectionActions.addView(button("Select visible") { visiblePackages().forEach { selectedPackageNames.add(it.packageName) }; updateBatchSelectionUi(); renderRows() })
        selectionActions.addView(button("Clear") { selectedPackageNames.clear(); updateBatchSelectionUi(); renderRows() })
        selectionActions.addView(button("Export selected (0)") { startBatchExport() }.apply { tag = "batch_export_button" })
        selectionBar.addView(selectionActions)
        page.addView(selectionBar)
        updateBatchSelectionUi()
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
            val check = CheckBox(this).apply {
                isChecked = item.packageName in selectedPackageNames
                contentDescription = "Select ${item.label} for batch export"
                setOnCheckedChangeListener { _, checked -> if (checked) selectedPackageNames.add(item.packageName) else selectedPackageNames.remove(item.packageName); updateBatchSelectionUi() }
            }
            row.addView(check)
            val details=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),0,0,0)}
            details.addView(text(item.label,15f,true,ink))
            details.addView(text("Version ${item.versionName ?: "Unknown"} · ${formatBytes(item.totalSourceBytes)}",12f,false,muted))
            details.addView(text("${if(item.isSplitPackage) "Split APK" else "Single APK"} · ${item.packageName}",10f,false,muted))
            row.addView(details,LinearLayout.LayoutParams(0,-2,1f)); c.addView(row)
            val actions=LinearLayout(this).apply{gravity=Gravity.END}
            actions.addView(button("Details"){showDetails(item)})
            actions.addView(button("Analyze"){analyze(item)})
            if (item.isSplitPackage) {
                actions.addView(button("Universal APK check") {
                    worker.execute {
                        val report = runCatching { InstalledSplitAnalyzer.analyze(item, this).toUserReport() }
                            .getOrElse { "Split analysis failed: ${it.message ?: "unknown error"}" }
                        runOnUiThread { message("Universal APK reconstruction analysis", report) }
                    }
                })
            }
            actions.addView(button(if (item.isSplitPackage) "Export APK set" else "Export APK") {
                selected = item
                pendingOutputName = packageExportFileName(item)
                if (item.isSplitPackage) {
                    AlertDialog.Builder(this)
                        .setTitle("Export complete APK set")
                        .setMessage("This installation contains ${item.splitApkPaths.size + 1} APK components. DroidConvert will first analyze all available components. A standalone Universal APK cannot be safely rebuilt from installed splits without the original bundle metadata. You can export the complete .apks set for split-aware installation.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Analyze first") { _, _ ->
                            worker.execute {
                                val report = runCatching { InstalledSplitAnalyzer.analyze(item, this).toUserReport() }
                                    .getOrElse { "Split analysis failed: ${it.message ?: "unknown error"}" }
                                runOnUiThread {
                                    message("Universal APK reconstruction analysis", report)
                                    AlertDialog.Builder(this)
                                        .setTitle("Export complete APK set?")
                                        .setMessage("A universal APK cannot be proven buildable from this installed split set. Export all components as .apks instead?")
                                        .setNegativeButton("Cancel", null)
                                        .setPositiveButton("Export .apks") { _, _ -> saveSplitPackage.launch(pendingOutputName) }
                                        .show()
                                }
                            }
                        }
                        .setNeutralButton("Export .apks") { _, _ -> saveSplitPackage.launch(pendingOutputName) }
                        .show()
                } else {
                    savePackage.launch(pendingOutputName)
                }
            })
            c.addView(actions); rows.addView(c); rows.addView(space(9))
        }
    }
    private fun packageExportFileName(item: InstalledPackage): String {
        val label = item.label.trim()
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
            .take(64)
            .ifBlank { "Application" }
        val packageId = item.packageName.replace('.', '_')
        return "${label}_${packageId}" + if (item.isSplitPackage) ".apks" else ".apk"
    }

    private fun visiblePackages(): List<InstalledPackage> = apps.filter {
        (it.label.contains(query, true) || it.packageName.contains(query, true)) &&
            (packageFilter == "All" || (packageFilter == "Split APK" && it.isSplitPackage) || (packageFilter == "Single APK" && !it.isSplitPackage))
    }

    private fun updateBatchSelectionUi() {
        page.findViewWithTag<TextView>("batch_count")?.text = "${selectedPackageNames.size} applications selected"
        page.findViewWithTag<Button>("batch_export_button")?.text = "Export selected (${selectedPackageNames.size})"
    }

    private fun startBatchExport() {
        val chosen = apps.filter { it.packageName in selectedPackageNames }
        if (chosen.isEmpty()) { message("Nothing selected", "Select one or more applications using the checkboxes in the app list."); return }
        pendingBatchApps = chosen
        pendingBatchOutputName = "DroidConvert_Batch_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".zip"
        saveBatch.launch(pendingBatchOutputName)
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
            append("\nPackage layout: ").append(if (item.isSplitPackage) "Base + ${item.splitApkPaths.size} split APK(s)" else "Single APK")
            append("\nTotal source size: ").append(formatBytes(item.totalSourceBytes))
            append("\n\nBase APK\n").append(item.baseApkPath)
            append("\n\nSplit components\n").append(splitDetails)
            if (item.isSplitPackage) append("\n\nExport format\nComplete .apks archive containing the base APK and all split components. Use DroidConvert history to install the complete set.")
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
            if (isApkSetFile(fileName)) c.addView(text("PENTING: jangan ekstrak arsip dan jangan pasang base.apk sendiri. Pasang seluruh komponen sekaligus melalui tombol di bawah.", 11f, true, Color.rgb(205, 145, 45)))
            if (success) {
                if (fileName.endsWith(".apk", true) || isApkSetFile(fileName)) {
                    val baseOnly = item.optString("message").contains("base APK only", ignoreCase = true)
                    if (baseOnly) {
                        c.addView(text("Base APK only · not a complete install package", 11f, true, Color.rgb(205, 145, 45)))
                    } else {
                        c.addView(button(if (isApkSetFile(fileName)) "Install complete APK set" else "Install APK") { installExportedFile(item.optString("destination"), fileName) })
                    }
                }
                if (!isApkSetFile(fileName)) c.addView(button("Open exported file") { openExportedFile(item.optString("destination"), fileName) })
            }
            rows.addView(c); rows.addView(space(9))
        }
    }
    private fun installSplitArchive(uri: android.net.Uri) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
                message("Allow package installation", "Enable Allow from this source for DroidConvert, then return and choose the .apks file again.")
            } catch (_: Exception) { message("Permission required", "Allow installation from this source in Android Settings, then retry.") }
            return
        }
        busy(true, "Validating and installing complete APK set…")
        worker.execute {
            try {
                ApkPackageInstaller.install(this, uri, true)
                runOnUiThread {
                    busy(false, "Installation handed to Android")
                    message("Complete APK set submitted", "DroidConvert submitted base.apk and every split component together to Android Package Installer. Confirm the installation in the Android system dialog. Do not install the extracted base.apk separately.")
                }
            } catch (error: Exception) {
                runOnUiThread { busy(false, "Installation could not start"); message("APK set rejected", error.message ?: "Android rejected this package set. It may be incomplete or incompatible with this device.") }
            }
        }
    }

    private fun isApkSetFile(fileName: String): Boolean =
        fileName.endsWith(".apks", ignoreCase = true) || fileName.endsWith(".zip", ignoreCase = true)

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
        // SAF providers and file managers may append .zip to a valid .apks archive name.
        // Detect both extensions so the ZIP is never submitted as if it were a single base APK.
        val splitArchive = isApkSetFile(fileName)
        busy(true, "Preparing package installation…")
        worker.execute {
            try {
                ApkPackageInstaller.install(this, uri, splitArchive)
                runOnUiThread {
                    busy(false, "Installation handed to Android")
                    message(
                        "Android installer opened",
                        if (splitArchive) "DroidConvert verified the APK set and submitted its base and split APKs to Android Package Installer. Confirm the installation in the Android system dialog."
                        else "DroidConvert submitted the APK to Android Package Installer. Confirm the installation in the Android system dialog."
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
        val mimeType = when (fileName.substringAfterLast(".", "").lowercase()) { "apk" -> "application/vnd.android.package-archive"; "apks", "zip" -> "application/zip"; else -> "*/*" }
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
        info("Appearance","Follows Android system theme","Light and dark modes follow your device's system setting.")
        info("Export verification","Single APKs and complete split APK sets are verified after saving with SHA-256.","Split apps are exported as .apks archives containing the original base and split files. Install them from Export history so DroidConvert can stage every component in Android PackageInstaller.")
        val inventory = PackageInventory(this)
        val visibility = if (inventory.hasBroadPackageVisibility()) "Broad package visibility available" else "Limited to packages visible through Android queries"
        info("Package inventory access",visibility,"On Android 11+, complete inventory requires QUERY_ALL_PACKAGES. Google Play requires an approved Permissions Declaration for eligible core use cases; the launcher-query fallback cannot show every installed package.")
        val installPermission = if (android.os.Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) "Allowed by Android" else "Not allowed yet"
        info("Package installation permission",installPermission,"Enable Allow from this source in Android Settings before using Install package. Android always controls the final confirmation and compatibility checks.")
        info("Privacy and access","Android package visibility","DroidConvert exports APK source files; it does not claim access to private app data.")
        info("Version","DroidConvert 0.2.0","Application-data backup and APK repackaging are not implemented yet. Export attempt history is stored locally on this device.")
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

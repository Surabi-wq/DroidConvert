package com.droidconvert.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.DisplayMetrics
import com.android.bundle.Devices.DeviceSpec
import com.android.tools.build.bundletool.commands.ExtractApksCommand
import com.google.common.collect.ImmutableSet
import com.reandroid.apk.ApkModule
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

data class ApksComponent(
    val file: File,
    val splitName: String?,
    val packageName: String,
    val versionCode: Long,
    val signer: String,
    val bytes: Long,
    val kind: String,
    val abi: String?,
    val density: String?,
    val language: String?
)

data class ApksInstallPlan(
    val workspace: File,
    val packageName: String,
    val applicationName: String,
    val versionName: String?,
    val versionCode: Long,
    val components: List<ApksComponent>,
    val deviceSummary: String,
    val totalBytes: Long
) {
    fun toUserReport(): String = buildString {
        appendLine("Application: $applicationName")
        appendLine("Package: $packageName")
        appendLine("Version: ${versionName ?: "unknown"} ($versionCode)")
        appendLine("Selected APK components: ${components.size}")
        components.forEach { c ->
            appendLine("• ${c.kind}: ${c.file.name} · ${c.bytes} bytes" +
                (c.abi?.let { " · ABI $it" } ?: "") +
                (c.density?.let { " · density $it" } ?: "") +
                (c.language?.let { " · language $it" } ?: "") +
                (c.splitName?.let { " · split $it" } ?: " · base"))
        }
        appendLine("Device: $deviceSummary")
        appendLine("Total selected size: $totalBytes bytes")
        appendLine("Signature: all selected APKs have a matching signer")
        appendLine("Integrity: ZIP CRC, APK manifests, package identity and version validated")
    }
}

/**
 * Reads real bundletool APK Set archives and delegates device targeting to bundletool's
 * ApkMatcher through ExtractApksCommand. It never treats an arbitrary ZIP as an APKS file.
 */
object ApksInstallEngine {
    private const val MAX_ARCHIVE_ENTRIES = 100_000
    private const val MAX_APK_COMPONENTS = 512

    fun prepare(context: Context, source: android.net.Uri, cacheDir: File): ApksInstallPlan {
        val workspace = File(cacheDir, "apks-install-${System.nanoTime()}")
        require(workspace.mkdirs()) { "Cannot create APKS temporary workspace." }
        try {
            val archive = File(workspace, "input.apks")
            context.contentResolver.openInputStream(source)?.use { input ->
                archive.outputStream().buffered().use { output -> input.copyTo(output, 128 * 1024) }
            } ?: error("Cannot read selected APKS file.")
            require(archive.length() >= 8L) { "Invalid APKS archive: file is empty or truncated." }

            ZipFile(archive).use { zip ->
                val entries = zip.entries()
                var count = 0
                var toc = false
                var fallbackManifest = false
                var apkCount = 0
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    require(count <= MAX_ARCHIVE_ENTRIES) { "APKS archive contains too many entries." }
                    require(!entry.name.startsWith("/") && !entry.name.split('/').contains("..")) {
                        "APKS archive contains an unsafe path."
                    }
                    if (entry.name == "toc.pb") toc = true
                    if (entry.name == "droidconvert-manifest.json") fallbackManifest = true
                    if (entry.name.endsWith(".apk", true)) apkCount++
                    require(entry.method == 0 || entry.method == 8) { "Unsupported ZIP compression method." }
                }
                require(toc || fallbackManifest) { "Unsupported APKS format: neither bundletool toc.pb nor a recognized DroidConvert package manifest is present." }
                require(apkCount in 1..MAX_APK_COMPONENTS) { "APKS archive has no APK components or exceeds the component limit." }
                if (toc) require(zip.getEntry("toc.pb") != null) { "Invalid APKS archive: toc.pb cannot be read." }
            }

            val device = deviceSpec(context)
            val deviceDensity = context.resources.displayMetrics.densityDpi
            val deviceLocales = if (Build.VERSION.SDK_INT >= 24) {
                val list = context.resources.configuration.locales
                (0 until list.size()).map { list[it].toLanguageTag() }
            } else @Suppress("DEPRECATION") listOf(context.resources.configuration.locale.toLanguageTag())
            val extracted = File(workspace, "selected").apply { mkdirs() }
            // _ALL_ asks bundletool to include feature modules as well as the base module.
            // ApkMatcher still filters each module's ABI, density, language and SDK variants.
            val paths = if (ZipFile(archive).use { it.getEntry("toc.pb") != null }) {
                ExtractApksCommand.builder()
                    .setApksArchivePath(archive.toPath())
                    .setDeviceSpec(device)
                    .setOutputDirectory(extracted.toPath())
                    .setModules(ImmutableSet.of("_ALL_"))
                    .build()
                    .execute()
            } else {
                DroidConvertApksFallback.extract(archive, extracted, Build.SUPPORTED_ABIS.toList(), deviceDensity, deviceLocales).map { it.toPath() }
            }
            require(paths.isNotEmpty()) { "No compatible APK variants were found for this device." }

            val components = paths.map { path -> inspectComponent(context, path.toFile()) }
            val base = components.filter { it.splitName.isNullOrBlank() }
            require(base.size == 1) { "Invalid APKS package: exactly one base APK is required; found ${base.size}." }
            val packageName = base.single().packageName
            val version = base.single().versionCode
            require(components.all { it.packageName == packageName }) { "APKS package contains components with different package names." }
            require(components.all { it.versionCode == version }) { "APKS package contains components with different version codes." }
            require(components.mapNotNull { it.splitName }.distinct().size == components.count { it.splitName != null }) {
                "APKS package contains duplicate split identities."
            }
            val signers = components.map { it.signer }.distinct()
            require(signers.size == 1) { "Signature mismatch: selected APK components are not signed by the same certificate." }

            val archiveInfo = context.packageManager.getPackageArchiveInfo(base.single().file.absolutePath,
                if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
                ?: error("Android PackageManager cannot read base APK metadata.")
            val appName = archiveInfo.applicationInfo?.let { info ->
                info.sourceDir = base.single().file.absolutePath
                info.publicSourceDir = base.single().file.absolutePath
                context.packageManager.getApplicationLabel(info).toString()
            } ?: packageName
            val versionName = archiveInfo.versionName
            val metrics = context.resources.displayMetrics
            val density = metrics.densityDpi
            val locales = if (Build.VERSION.SDK_INT >= 24) {
                context.resources.configuration.locales.toLanguageTags()
            } else @Suppress("DEPRECATION") context.resources.configuration.locale.toLanguageTag()
            val deviceSummary = "Android API ${Build.VERSION.SDK_INT} · ${Build.SUPPORTED_ABIS.joinToString()} · ${density}dpi · $locales"
            return ApksInstallPlan(workspace, packageName, appName, versionName, version, components,
                deviceSummary, components.sumOf { it.bytes })
        } catch (error: Exception) {
            workspace.deleteRecursively()
            throw error
        }
    }

    private fun deviceSpec(context: Context): DeviceSpec {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        val locales = if (Build.VERSION.SDK_INT >= 24) {
            val list = context.resources.configuration.locales
            (0 until list.size()).map { list[it].toLanguageTag() }
        } else @Suppress("DEPRECATION") listOf(context.resources.configuration.locale.toLanguageTag())
        return DeviceSpec.newBuilder()
            .addAllSupportedAbis(Build.SUPPORTED_ABIS.toList())
            .addAllSupportedLocales(locales)
            .setScreenDensity(metrics.densityDpi)
            .setSdkVersion(Build.VERSION.SDK_INT)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun inspectComponent(context: Context, file: File): ApksComponent {
        require(file.isFile && file.length() > 0L) { "Extracted APK is missing or empty." }
        ApkSourceValidator.validate(file, requireManifest = true)
        val module = ApkModule.loadApkFile(file)
        val split = try { module.split?.takeIf { it.isNotBlank() } } finally { module.close() }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: error("Android cannot parse selected component ${file.name}.")
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        require(!signatures.isNullOrEmpty()) { "APK component has no signer certificate: ${file.name}." }
        val signer = signatures.map { sha256(it.toByteArray()) }.sorted().joinToString(",")
        val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val name = split ?: "base"
        val lower = (file.name + " " + name).lowercase(Locale.ROOT)
        val abi = java.util.zip.ZipFile(file).use { zip ->
            val entries = zip.entries()
            var found: String? = null
            while (entries.hasMoreElements() && found == null) {
                val entry = entries.nextElement().name
                val parts = entry.split('/')
                if (parts.size >= 3 && parts[0] == "lib" && parts.last().endsWith(".so")) found = parts[1]
            }
            found
        } ?: Build.SUPPORTED_ABIS.firstOrNull { lower.contains(it.lowercase(Locale.ROOT)) }
        val density = Regex("(ldpi|mdpi|tvdpi|hdpi|xhdpi|xxhdpi|xxxhdpi)").find(lower)?.value
        val language = Regex("(?:^|[._-])([a-z]{2,3}(?:[-_][a-z]{2})?)(?:$|[._-])")
            .find(name.lowercase(Locale.ROOT))?.groupValues?.getOrNull(1)
        val isConfigSplit = name.startsWith("config.", true) ||
            name.contains(".config.", ignoreCase = true)
        return ApksComponent(file, split, info.packageName, version, signer, file.length(),
            when {
                split == null -> "BASE"
                isConfigSplit && abi != null -> "ABI"
                density != null -> "DENSITY"
                language != null -> "LANGUAGE"
                isConfigSplit -> "CONFIGURATION"
                else -> "FEATURE"
            }, abi, density, language)
    }

    fun install(context: Context, plan: ApksInstallPlan): Int {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(plan.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                plan.components.forEach { component ->
                    val sessionName = if (component.splitName.isNullOrBlank()) "base.apk"
                        else "split_${component.splitName}.apk"
                    session.openWrite(sessionName, 0, component.bytes).use { output ->
                        component.file.inputStream().buffered().use { input -> input.copyTo(output, 128 * 1024) }
                        session.fsync(output)
                    }
                }
                val callback = Intent(context, PackageInstallReceiver::class.java)
                    .setAction("com.droidconvert.APksInstall.$sessionId")
                val pending = PendingIntent.getBroadcast(context, sessionId, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(pending.intentSender)
            }
            return sessionId
        } catch (error: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw error
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

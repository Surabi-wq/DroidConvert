package com.droidconvert.core

import android.content.Context
import java.io.File

/**
 * APK-only export gate.
 *
 * A single installed APK is already a standalone package and is copied byte-for-byte.
 * Installed split APKs are inspected as a complete component set and can be
 * reconstructed from the modules actually installed on this device using ARSCLib's
 * binary module merger. The original AAB is not required for this installed-module
 * reconstruction, but features that were never installed cannot be recovered from
 * device files. The final APK is accepted only after structural and signature checks.
 */
object UniversalApkReconstructionEngine {
    fun inspectInstalled(item: InstalledPackage, context: Context): InstalledSplitAnalysis {
        val analysis = inspectWithAuthorizedSources(item, context)
        if (!item.isSplitPackage) return analysis
        val extraFindings = buildList {
            if (item.splitApkNames.size != item.splitApkPaths.size) {
                add("Split inventory is incomplete: split names and file paths do not have a one-to-one mapping.")
            }
            if (analysis.components.size != item.allApkPaths.size) {
                add("Not every installed component could be opened and inspected.")
            }
            if (analysis.components.any { !it.hasManifest }) {
                add("At least one component has no readable AndroidManifest.xml.")
            }
            if (analysis.components.any { it.packageName != null && it.packageName != item.packageName }) {
                add("At least one component belongs to a different package.")
            }
            if (analysis.components.mapNotNull { it.signerSha256 }.distinct().size > 1) {
                add("Components have different signing certificate digests.")
            }
        }
        val canAttemptMerge = extraFindings.isEmpty() &&
            analysis.missingComponents.isEmpty() &&
            analysis.components.size == item.allApkPaths.size
        return analysis.copy(
            missingComponents = (analysis.missingComponents + extraFindings).distinct(),
            canProduceUniversalApk = canAttemptMerge,
            limitation = if (canAttemptMerge) {
                "All installed APK components are present and pass package, version, manifest and signer consistency checks. DroidConvert can attempt an ARSCLib binary reconstruction. The final APK is accepted only after merge, manifest sanitation, signing, structural validation and apksig verification. Features never installed or delivered are not part of the available source set."
            } else {
                analysis.limitation + "\n\nReconstruction preflight: BLOCKED because the installed component inventory is incomplete or inconsistent. No component will be silently omitted."
            }
        )
    }

    /**
     * If Android exposes an installed APK path but the app process cannot read it,
     * use the already-authorized Shizuku User Service to copy it in bounded chunks
     * into a private temporary directory. The service UID is checked by its own binder.
     */
    private fun inspectWithAuthorizedSources(item: InstalledPackage, context: Context): InstalledSplitAnalysis {
        // Prefer the exact source paths supplied by the caller. During export these may
        // already point to verified private staging copies made through root/Shizuku.
        // Re-querying PackageManager first can accidentally replace those readable files
        // with the original protected /data/app paths and incorrectly block reconstruction.
        val suppliedPaths = item.allApkPaths
        require(suppliedPaths.isNotEmpty()) { "No installed APK components were supplied." }

        val suppliedReadable = suppliedPaths.all { File(it).let { file -> file.isFile && file.canRead() } }
        val inventory = if (suppliedReadable) null else {
            runCatching { InstalledApplicationFileInspector(context).inspect(item.packageName) }.getOrNull()
        }
        val inventoryPaths = inventory?.let {
            listOfNotNull(it.baseApk?.absolutePath) + it.splitApks.map(File::getAbsolutePath)
        }?.takeIf { it.size == suppliedPaths.size }
        val paths = if (suppliedReadable) suppliedPaths else (inventoryPaths ?: suppliedPaths)
        val sourceItem = item.copy(
            baseApkPath = paths.first(),
            splitApkPaths = paths.drop(1)
        )
        val inaccessible = paths.filterNot { File(it).let { file -> file.isFile && file.canRead() } }
        if (inaccessible.isEmpty()) {
            return InstalledSplitAnalyzer.analyze(sourceItem, context)
        }

        val root = RootAccessManager()
        val rootAvailable = runCatching { root.inspect().available }.getOrDefault(false)
        val client = ShizukuFileAccessSession.current()
        if (!rootAvailable && client == null) {
            val base = InstalledSplitAnalyzer.analyze(sourceItem, context)
            return base.copy(
                missingComponents = (base.missingComponents + inaccessible.map {
                    "App process cannot read installed component: $it. Grant root access or authorize Shizuku."
                }).distinct(),
                canProduceUniversalApk = false,
                limitation = base.limitation + "\n\nNo authorized root or Shizuku source is available; no privileged file read was attempted."
            )
        }

        val tempDir = File(context.cacheDir, "authorized-inspect-${item.packageName.replace('.', '_')}-${System.nanoTime()}")
        require(tempDir.mkdirs()) { "Could not create private temporary inspection directory." }
        try {
            val mapped = paths.mapIndexed { index, path ->
                val source = File(path)
                if (source.isFile && source.canRead()) path
                else {
                    val target = File(tempDir, "component-${index}.apk")
                    if (rootAvailable) root.copyFileTo(path, target).destination
                    else client!!.copyFileTo(path, target).destination
                }
            }
            val copiedItem = sourceItem.copy(
                baseApkPath = mapped.first(),
                splitApkPaths = mapped.drop(1)
            )
            val inspected = InstalledSplitAnalyzer.analyze(copiedItem, context)
            return inspected.copy(
                limitation = inspected.limitation + "\n\nUnreadable source components were copied in bounded streaming chunks through user-authorized root/Shizuku access into private cache for inspection. Temporary copies are deleted after analysis."
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

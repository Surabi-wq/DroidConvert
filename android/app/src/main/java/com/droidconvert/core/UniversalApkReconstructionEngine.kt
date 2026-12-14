package com.droidconvert.core

import android.content.Context
import java.io.File

/**
 * APK-only export gate.
 *
 * A single installed APK is already a standalone package and is copied byte-for-byte.
 * Installed split APKs are inspected as a complete component set. They are not merged
 * by concatenating ZIP entries: Android does not expose the original AAB module graph,
 * bundle config, resource merge instructions or feature-fusion declarations from the
 * installed files. Until those build inputs are available, creating a universal APK
 * would risk silently dropping resources, code, ABI libraries or dynamic features.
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
        val inventory = runCatching { InstalledApplicationFileInspector(context).inspect(item.packageName) }.getOrNull()
        val paths = inventory?.let { listOfNotNull(it.baseApk?.absolutePath) + it.splitApks.map(File::getAbsolutePath) }
            ?: item.allApkPaths
        val inaccessible = paths.filterNot { File(it).isFile && File(it).canRead() }
        if (inaccessible.isEmpty()) return InstalledSplitAnalyzer.analyze(item, context)

        val client = ShizukuFileAccessSession.current()
        if (client == null) {
            val base = InstalledSplitAnalyzer.analyze(item, context)
            return base.copy(
                missingComponents = (base.missingComponents + inaccessible.map { "App process cannot read installed component: $it. Grant Shizuku access or use an authorized SAF source where applicable." }).distinct(),
                canProduceUniversalApk = false,
                limitation = base.limitation + "\n\nShizuku is not connected or authorized; no privileged file read was attempted."
            )
        }

        val tempDir = File(context.cacheDir, "shizuku-inspect-${item.packageName.replace('.', '_')}-${System.nanoTime()}")
        require(tempDir.mkdirs()) { "Could not create private temporary inspection directory." }
        try {
            val mapped = item.allApkPaths.mapIndexed { index, path ->
                val source = File(path)
                if (source.isFile && source.canRead()) path
                else {
                    val target = File(tempDir, "component-${index}.apk")
                    client.copyFileTo(path, target).destination
                }
            }
            val copiedItem = item.copy(baseApkPath = mapped.first(), splitApkPaths = mapped.drop(1))
            val inspected = InstalledSplitAnalyzer.analyze(copiedItem, context)
            return inspected.copy(
                limitation = inspected.limitation + "\n\nUnreadable source components were copied in 512 KiB streaming chunks through the user-authorized Shizuku service into private cache for inspection. Temporary copies are deleted after analysis."
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

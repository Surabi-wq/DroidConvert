package com.droidconvert.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Installs either one exported APK or every component in a DroidConvert .apks archive
 * through Android's native PackageInstaller session. The system still asks the user
 * to confirm installation and enforces signature/update compatibility.
 */
object ApkPackageInstaller {
    fun install(context: Context, source: Uri, splitArchive: Boolean): Int {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            // Make the installation explicitly user-driven; Play policy and Android both
            // prohibit silently installing packages from this workflow.
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                if (splitArchive) {
                    stageSplitArchive(context, source, session)
                } else {
                    context.contentResolver.openInputStream(source)?.use { input ->
                        session.openWrite("base.apk", 0, -1).use { output ->
                            input.copyTo(output, 64 * 1024)
                            session.fsync(output)
                        }
                    } ?: error("Cannot read exported APK")
                }
                val callback = Intent(context, PackageInstallReceiver::class.java)
                val mutableFlag = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(
                    context, sessionId, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
                )
                session.commit(pending.intentSender)
            }
            return sessionId
        } catch (error: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw error
        }
    }

    private fun stageSplitArchive(context: Context, source: Uri, session: PackageInstaller.Session) {
        val actual = linkedMapOf<String, Pair<Long, String>>()
        var manifest: JSONObject? = null
        var baseSeen = false
        // Do not pre-seed this set with base.apk: the base entry itself must be
        // accepted exactly once when encountered in the archive.
        val sessionNames = linkedSetOf<String>()
        context.contentResolver.openInputStream(source)?.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(!entry.isDirectory) { "Unexpected directory in APK set: ${entry.name}" }
                    when {
                        entry.name == "droidconvert-manifest.json" -> {
                            require(manifest == null) { "Duplicate APK set manifest" }
                            val bytes = zip.readBytes()
                            require(bytes.size <= 1024 * 1024) { "APK set manifest is too large" }
                            manifest = JSONObject(bytes.toString(Charsets.UTF_8))
                        }
                        entry.name == "base.apk" || (entry.name.startsWith("splits/") && entry.name.endsWith(".apk")) -> {
                            require(!actual.containsKey(entry.name)) { "Duplicate APK component: ${entry.name}" }
                            if (entry.name == "base.apk") {
                                require(!baseSeen) { "APK set contains more than one base APK" }
                                baseSeen = true
                            }
                            val digest = MessageDigest.getInstance("SHA-256")
                            var size = 0L
                            // Preserve Android's split_<splitName>.apk convention. The
                            // PackageInstaller session uses the APK file name to associate
                            // each split with its manifest splitName; synthetic split_0.apk
                            // names can make valid Play Store split sets fail to install.
                            val sessionName = entry.name.substringAfterLast('/')
                            require(sessionNames.add(sessionName)) { "Duplicate PackageInstaller entry name: $sessionName" }
                            require(sessionName == "base.apk" || sessionName.matches(Regex("split_[A-Za-z0-9._+-]+\\.apk"))) {
                                "Invalid Android split APK filename: $sessionName"
                            }
                            session.openWrite(sessionName, 0, -1).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    digest.update(buffer, 0, count)
                                    size += count
                                }
                                session.fsync(output)
                            }
                            actual[entry.name] = size to digest.digest().joinToString("") { "%02x".format(it) }
                        }
                        else -> error("Unexpected APK set entry: ${entry.name}")
                    }
                    zip.closeEntry()
                }
            }
        } ?: error("Cannot read exported APK set")

        require(baseSeen) { "APK set is missing base.apk" }
        val root = manifest ?: error("APK set manifest is missing")
        require(root.optString("format") in setOf("droidconvert-apks-v1", "droidconvert-apks-v2")) {
            "Unsupported APK set format"
        }
        val components = root.optJSONArray("components") ?: error("APK set component list is missing")
        val expected = linkedMapOf<String, Pair<Long, String>>()
        for (index in 0 until components.length()) {
            val component = components.getJSONObject(index)
            val path = component.getString("path")
            require(path == "base.apk" || (path.startsWith("splits/") && path.endsWith(".apk"))) {
                "Unsafe APK component path: $path"
            }
            require(!expected.containsKey(path)) { "Duplicate component in APK set manifest" }
            expected[path] = component.getLong("size") to component.getString("sha256")
        }
        require(expected.keys == actual.keys) { "APK set contents do not match its manifest" }
        actual.forEach { (path, value) ->
            require(expected[path] == value) { "APK set integrity check failed: $path" }
        }
    }
}

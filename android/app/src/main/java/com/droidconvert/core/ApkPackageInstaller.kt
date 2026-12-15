package com.droidconvert.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.net.Uri

/**
 * Installs a standalone APK or delegates APKS inspection, device targeting,
 * signature validation and split-session creation to the shared APKS engine.
 */
object ApkPackageInstaller {
    fun install(context: Context, source: Uri, splitArchive: Boolean): Int {
        if (splitArchive) {
            val plan = ApksInstallEngine.prepare(context, source, context.cacheDir)
            return try {
                ApksInstallEngine.install(context, plan)
            } finally {
                // PackageInstaller.install() has synchronously copied every selected APK
                // into its session before returning the session ID.
                plan.workspace.deleteRecursively()
            }
        }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                context.contentResolver.openInputStream(source)?.use { input ->
                    session.openWrite("base.apk", 0, -1).use { output ->
                        input.copyTo(output, 64 * 1024)
                        session.fsync(output)
                    }
                } ?: error("Cannot read exported APK")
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
}

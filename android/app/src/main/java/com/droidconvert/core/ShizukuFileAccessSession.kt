package com.droidconvert.core

import android.content.Context

/** Keeps the explicitly authorized Shizuku connection available to the export workflow. */
object ShizukuFileAccessSession {
    @Volatile private var instance: ShizukuFileAccessClient? = null

    fun get(context: Context): ShizukuFileAccessClient = synchronized(this) {
        instance ?: ShizukuFileAccessClient(context.applicationContext).also { instance = it }
    }

    fun current(): ShizukuFileAccessClient? = instance?.takeIf { it.isConnected() }

    fun disconnect() {
        instance?.disconnect()
        instance = null
    }
}

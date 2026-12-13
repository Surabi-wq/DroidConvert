package com.droidconvert.core

import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

class ExportControl(
    val cancelled: AtomicBoolean = AtomicBoolean(false),
    private val onProgress: (completedBytes: Long, totalBytes: Long, phase: String) -> Unit = { _, _, _ -> }
) {
    fun checkCancelled() {
        if (cancelled.get() || Thread.currentThread().isInterrupted) {
            throw CancellationException("Export cancelled by user")
        }
    }
    fun report(completedBytes: Long, totalBytes: Long, phase: String) {
        checkCancelled()
        onProgress(completedBytes, totalBytes, phase)
    }
}

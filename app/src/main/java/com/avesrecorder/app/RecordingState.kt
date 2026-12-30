package com.avesrecorder.app

import android.os.Handler
import android.os.Looper

object RecordingState {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var isRecording: Boolean = false

    @Volatile
    var startTimeMs: Long = 0L

    @Volatile
    var currentLevel: Int = 0

    @Volatile
    var activeSampleRate: Int = 48000

    @Volatile
    var activeSourceLabel: String = "MIC"

    var pendingFinishedItem: RecordingItem? = null

    var onStateChanged: (() -> Unit)? = null
    var onRecordingFinished: ((RecordingItem) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    fun notifyStateChanged() {
        mainHandler.post {
            onStateChanged?.invoke()
        }
    }

    fun notifyRecordingFinished(item: RecordingItem) {
        pendingFinishedItem = item
        mainHandler.post {
            onRecordingFinished?.invoke(item)
        }
    }

    fun notifyError(message: String) {
        mainHandler.post {
            onError?.invoke(message)
        }
    }
}

package com.avesrecorder.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

class RecordingService : Service() {

    companion object {
        const val ACTION_START = "com.avesrecorder.app.ACTION_START"
        const val ACTION_STOP = "com.avesrecorder.app.ACTION_STOP"
        private const val CHANNEL_ID = "aves_recording_channel"
        private const val NOTIF_ID = 1001
    }

    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null

    @Volatile
    private var keepRecording = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecording()
        }
        return START_NOT_STICKY
    }

    private fun createNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Grabacion de aves",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantiene el microfono activo mientras grabas aves"
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Grabando audio de aves (WAV)")
            .setContentText("Microfono activo en alta fidelidad")
            .setSmallIcon(R.drawable.ic_mic)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(R.drawable.ic_stop, "Detener", stopPending)
            .build()
    }

    private fun startRecording() {
        if (keepRecording) return

        val hasPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            RecordingState.notifyError("Falta permiso de microfono")
            stopSelf()
            return
        }

        val notification = createNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            RecordingState.notifyError("No se pudo iniciar el servicio: ${e.message}")
            stopSelf()
            return
        }

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val supportsUnprocessed = audioManager.getProperty(
            AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED
        ) == "true"

        val audioSource = if (supportsUnprocessed) {
            MediaRecorder.AudioSource.UNPROCESSED
        } else {
            MediaRecorder.AudioSource.MIC
        }
        val sourceLabel = if (supportsUnprocessed) "UNPROCESSED" else "MIC"

        val sampleRates = intArrayOf(48000, 44100)
        var chosenRate = 48000
        var chosenBufferSize = 0
        var createdRecorder: AudioRecord? = null

        for (rate in sampleRates) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf > 0) {
                val bufSize = minBuf * 2
                try {
                    val rec = AudioRecord(
                        audioSource,
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize
                    )
                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        createdRecorder = rec
                        chosenRate = rate
                        chosenBufferSize = bufSize
                        break
                    } else {
                        rec.release()
                    }
                } catch (_: SecurityException) {
                    RecordingState.notifyError("Permiso de microfono denegado")
                    stopSelf()
                    return
                } catch (_: Exception) {
                }
            }
        }

        if (createdRecorder == null) {
            RecordingState.notifyError("No se pudo inicializar el microfono")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        audioRecord = createdRecorder
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "ave_${stamp}.wav"
        val outFile = RecordingStore.getAudioFile(this, fileName)

        keepRecording = true
        RecordingState.isRecording = true
        RecordingState.startTimeMs = System.currentTimeMillis()
        RecordingState.activeSampleRate = chosenRate
        RecordingState.activeSourceLabel = sourceLabel
        RecordingState.currentLevel = 0
        RecordingState.notifyStateChanged()

        recordingThread = Thread {
            writeWavLoop(createdRecorder, outFile, chosenRate, chosenBufferSize, sourceLabel)
        }.apply { start() }
    }

    private fun writeWavLoop(
        recorder: AudioRecord,
        outFile: File,
        sampleRate: Int,
        bufferSizeBytes: Int,
        sourceLabel: String
    ) {
        var totalAudioBytes = 0L
        val shortBuffer = ShortArray(bufferSizeBytes / 2)
        val byteBuffer = ByteArray(shortBuffer.size * 2)

        try {
            FileOutputStream(outFile).use { fos ->
                // 44-byte placeholder header
                fos.write(ByteArray(44))
                recorder.startRecording()

                while (keepRecording) {
                    val shortsRead = recorder.read(shortBuffer, 0, shortBuffer.size)
                    if (shortsRead > 0) {
                        var sumSq = 0.0
                        for (i in 0 until shortsRead) {
                            val s = shortBuffer[i].toInt()
                            byteBuffer[i * 2] = (s and 0xFF).toByte()
                            byteBuffer[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                            sumSq += (s * s).toDouble()
                        }
                        fos.write(byteBuffer, 0, shortsRead * 2)
                        totalAudioBytes += (shortsRead * 2).toLong()

                        val rms = sqrt(sumSq / shortsRead)
                        val db = if (rms > 1.0) 20.0 * log10(rms / 32767.0) else -60.0
                        val normalized = (((db + 60.0) / 60.0) * 100.0).toInt().coerceIn(0, 100)
                        RecordingState.currentLevel = normalized
                        RecordingState.notifyStateChanged()
                    }
                }
            }

            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
            audioRecord = null

            if (totalAudioBytes > 0) {
                writeWavHeader(outFile, totalAudioBytes, sampleRate)
                val durationMs = (totalAudioBytes * 1000L) / (sampleRate.toLong() * 2L)
                val defaultTag = "Ave " + SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
                val item = RecordingItem(
                    fileName = outFile.name,
                    tag = defaultTag,
                    notes = "",
                    timestamp = System.currentTimeMillis(),
                    durationMs = durationMs,
                    sampleRate = sampleRate,
                    audioSource = sourceLabel
                )
                RecordingStore.addOrUpdate(this, item)
                RecordingState.isRecording = false
                RecordingState.currentLevel = 0
                RecordingState.notifyStateChanged()
                RecordingState.notifyRecordingFinished(item)
            } else {
                if (outFile.exists()) outFile.delete()
                RecordingState.isRecording = false
                RecordingState.currentLevel = 0
                RecordingState.notifyStateChanged()
            }
        } catch (e: Exception) {
            try {
                recorder.release()
            } catch (_: Exception) {
            }
            audioRecord = null
            RecordingState.isRecording = false
            RecordingState.currentLevel = 0
            RecordingState.notifyStateChanged()
            RecordingState.notifyError("Error al grabar: ${e.message}")
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopRecording() {
        keepRecording = false
    }

    override fun onDestroy() {
        keepRecording = false
        super.onDestroy()
    }

    private fun writeWavHeader(file: File, totalAudioLen: Long, sampleRate: Int) {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalDataLen = totalAudioLen + 36L

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        putIntLE(header, 4, totalDataLen.toInt())
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        putIntLE(header, 16, 16)
        putShortLE(header, 20, 1)
        putShortLE(header, 22, channels)
        putIntLE(header, 24, sampleRate)
        putIntLE(header, 28, byteRate)
        putShortLE(header, 32, blockAlign)
        putShortLE(header, 34, bitsPerSample)
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        putIntLE(header, 40, totalAudioLen.toInt())

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }

    private fun putIntLE(arr: ByteArray, offset: Int, value: Int) {
        arr[offset] = (value and 0xFF).toByte()
        arr[offset + 1] = ((value shr 8) and 0xFF).toByte()
        arr[offset + 2] = ((value shr 16) and 0xFF).toByte()
        arr[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun putShortLE(arr: ByteArray, offset: Int, value: Int) {
        arr[offset] = (value and 0xFF).toByte()
        arr[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}

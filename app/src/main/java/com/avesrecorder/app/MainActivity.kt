package com.avesrecorder.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvAudioConfig: TextView
    private lateinit var tvTimer: TextView
    private lateinit var tvStatus: TextView
    private lateinit var pbLevel: ProgressBar
    private lateinit var btnRecord: MaterialButton

    private lateinit var cardPlayer: MaterialCardView
    private lateinit var btnPlayerToggle: ImageButton
    private lateinit var btnPlayerClose: MaterialButton
    private lateinit var tvPlayingTag: TextView
    private lateinit var tvPlayingTime: TextView
    private lateinit var seekPlayer: SeekBar

    private lateinit var etSearch: EditText
    private lateinit var tvEmpty: TextView
    private lateinit var rvRecordings: RecyclerView

    private lateinit var adapter: RecordingAdapter
    private var allItems: MutableList<RecordingItem> = mutableListOf()

    private var mediaPlayer: MediaPlayer? = null
    private var currentPlayingItem: RecordingItem? = null
    private var userSeeking = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (RecordingState.isRecording) {
                val elapsedSec = (System.currentTimeMillis() - RecordingState.startTimeMs) / 1000L
                tvTimer.text = formatSeconds(elapsedSec)
            }
            mediaPlayer?.let { mp ->
                if (mp.isPlaying && !userSeeking) {
                    val pos = mp.currentPosition
                    val dur = mp.duration.coerceAtLeast(1)
                    seekPlayer.max = dur
                    seekPlayer.progress = pos
                    tvPlayingTime.text = "${formatSeconds(pos / 1000L)} / ${formatSeconds(dur / 1000L)}"
                }
            }
            uiHandler.postDelayed(this, 250L)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            startRecordingService()
        } else {
            Toast.makeText(this, "Necesitas habilitar el microfono para grabar aves", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvAudioConfig = findViewById(R.id.tvAudioConfig)
        tvTimer = findViewById(R.id.tvTimer)
        tvStatus = findViewById(R.id.tvStatus)
        pbLevel = findViewById(R.id.pbLevel)
        btnRecord = findViewById(R.id.btnRecord)

        cardPlayer = findViewById(R.id.cardPlayer)
        btnPlayerToggle = findViewById(R.id.btnPlayerToggle)
        btnPlayerClose = findViewById(R.id.btnPlayerClose)
        tvPlayingTag = findViewById(R.id.tvPlayingTag)
        tvPlayingTime = findViewById(R.id.tvPlayingTime)
        seekPlayer = findViewById(R.id.seekPlayer)

        etSearch = findViewById(R.id.etSearch)
        tvEmpty = findViewById(R.id.tvEmpty)
        rvRecordings = findViewById(R.id.rvRecordings)

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val hasUnprocessed = audioManager.getProperty(
            AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED
        ) == "true"
        tvAudioConfig.text = if (hasUnprocessed) {
            "WAV 48 kHz PCM 16-bit • Modo Crudo (UNPROCESSED)"
        } else {
            "WAV 48 kHz PCM 16-bit • Microfono estandar (MIC)"
        }

        adapter = RecordingAdapter(
            onPlayClick = { item -> handlePlayClick(item) },
            onEditClick = { item -> showTagDialog(item, isNew = false) },
            onShareClick = { item -> shareRecording(item) },
            onDeleteClick = { item -> confirmDelete(item) }
        )

        rvRecordings.layoutManager = LinearLayoutManager(this)
        rvRecordings.adapter = adapter

        btnRecord.setOnClickListener {
            if (RecordingState.isRecording) {
                stopRecordingService()
            } else {
                stopPlayback()
                requestPermissionsAndStart()
            }
        }

        btnPlayerToggle.setOnClickListener {
            currentPlayingItem?.let { handlePlayClick(it) }
        }

        btnPlayerClose.setOnClickListener {
            stopPlayback()
        }

        seekPlayer.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = mediaPlayer?.duration ?: 0
                    tvPlayingTime.text = "${formatSeconds(progress / 1000L)} / ${formatSeconds(dur / 1000L)}"
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                userSeeking = false
                seekBar?.let { mediaPlayer?.seekTo(it.progress) }
            }
        })

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        reloadList()
        refreshRecordingUi()
    }

    override fun onStart() {
        super.onStart()
        RecordingState.onStateChanged = { refreshRecordingUi() }
        RecordingState.onRecordingFinished = { item ->
            RecordingState.pendingFinishedItem = null
            reloadList()
            showTagDialog(item, isNew = true)
        }
        RecordingState.onError = { msg ->
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            refreshRecordingUi()
        }

        RecordingState.pendingFinishedItem?.let { item ->
            RecordingState.pendingFinishedItem = null
            reloadList()
            showTagDialog(item, isNew = true)
        }

        refreshRecordingUi()
        uiHandler.post(tickerRunnable)
    }

    override fun onStop() {
        super.onStop()
        uiHandler.removeCallbacks(tickerRunnable)
        RecordingState.onStateChanged = null
        RecordingState.onRecordingFinished = null
        RecordingState.onError = null
    }

    override fun onDestroy() {
        stopPlayback()
        super.onDestroy()
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (needed.isEmpty()) {
            startRecordingService()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startRecordingService() {
        val intent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopRecordingService() {
        val intent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_STOP
        }
        startService(intent)
    }

    private fun refreshRecordingUi() {
        if (RecordingState.isRecording) {
            btnRecord.text = "DETENER GRABACION"
            btnRecord.setIconResource(R.drawable.ic_stop)
            btnRecord.setBackgroundColor(ContextCompat.getColor(this, R.color.record_red))
            tvStatus.text = "Grabando (${RecordingState.activeSampleRate / 1000} kHz • ${RecordingState.activeSourceLabel})..."
            pbLevel.progress = RecordingState.currentLevel
        } else {
            btnRecord.text = "GRABAR AVE"
            btnRecord.setIconResource(R.drawable.ic_mic)
            btnRecord.setBackgroundColor(ContextCompat.getColor(this, R.color.primary))
            tvTimer.text = "00:00"
            tvStatus.text = "Toca Grabar para capturar en alta fidelidad"
            pbLevel.progress = 0
        }
    }

    private fun reloadList() {
        allItems = RecordingStore.loadAll(this)
        applyFilter()
    }

    private fun applyFilter() {
        val query = etSearch.text.toString().trim().lowercase(Locale.getDefault())
        val filtered = if (query.isEmpty()) {
            allItems
        } else {
            allItems.filter {
                it.tag.lowercase(Locale.getDefault()).contains(query) ||
                    it.notes.lowercase(Locale.getDefault()).contains(query)
            }
        }
        adapter.submitList(filtered)
        tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun handlePlayClick(item: RecordingItem) {
        if (RecordingState.isRecording) {
            Toast.makeText(this, "Detene la grabacion antes de reproducir", Toast.LENGTH_SHORT).show()
            return
        }

        if (currentPlayingItem?.id == item.id && mediaPlayer != null) {
            val mp = mediaPlayer!!
            if (mp.isPlaying) {
                mp.pause()
                btnPlayerToggle.setImageResource(R.drawable.ic_play)
                adapter.setPlaybackState(item.id, false)
            } else {
                mp.start()
                btnPlayerToggle.setImageResource(R.drawable.ic_pause)
                adapter.setPlaybackState(item.id, true)
            }
            return
        }

        stopPlayback()
        val file = RecordingStore.getAudioFile(this, item.fileName)
        if (!file.exists()) {
            Toast.makeText(this, "Archivo de audio no encontrado", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    btnPlayerToggle.setImageResource(R.drawable.ic_play)
                    adapter.setPlaybackState(item.id, false)
                    seekPlayer.progress = duration
                }
                start()
            }
            mediaPlayer = mp
            currentPlayingItem = item
            cardPlayer.visibility = View.VISIBLE
            tvPlayingTag.text = item.tag
            seekPlayer.max = mp.duration
            seekPlayer.progress = 0
            tvPlayingTime.text = "00:00 / ${formatSeconds(mp.duration / 1000L)}"
            btnPlayerToggle.setImageResource(R.drawable.ic_pause)
            adapter.setPlaybackState(item.id, true)
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo reproducir: ${e.message}", Toast.LENGTH_SHORT).show()
            stopPlayback()
        }
    }

    private fun stopPlayback() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        currentPlayingItem = null
        cardPlayer.visibility = View.GONE
        adapter.setPlaybackState(null, false)
    }

    private fun showTagDialog(item: RecordingItem, isNew: Boolean) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_tag, null)
        val etTag = view.findViewById<EditText>(R.id.etDialogTag)
        val etNotes = view.findViewById<EditText>(R.id.etDialogNotes)

        etTag.setText(item.tag)
        etTag.setSelection(etTag.text.length)
        etNotes.setText(item.notes)

        AlertDialog.Builder(this)
            .setTitle(if (isNew) "Etiquetar grabacion" else "Editar etiqueta")
            .setView(view)
            .setPositiveButton("Guardar") { _, _ ->
                val newTag = etTag.text.toString().trim()
                item.tag = if (newTag.isNotEmpty()) newTag else item.tag
                item.notes = etNotes.text.toString().trim()
                RecordingStore.addOrUpdate(this, item)
                reloadList()
                if (currentPlayingItem?.id == item.id) {
                    tvPlayingTag.text = item.tag
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun shareRecording(item: RecordingItem) {
        val file = RecordingStore.getAudioFile(this, item.fileName)
        if (!file.exists()) {
            Toast.makeText(this, "Archivo no encontrado", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.tag)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "Compartir audio WAV"))
    }

    private fun confirmDelete(item: RecordingItem) {
        AlertDialog.Builder(this)
            .setTitle("Eliminar grabacion")
            .setMessage("¿Seguro que queres borrar "${item.tag}"?")
            .setPositiveButton("Eliminar") { _, _ ->
                if (currentPlayingItem?.id == item.id) {
                    stopPlayback()
                }
                RecordingStore.delete(this, item)
                reloadList()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun formatSeconds(totalSec: Long): String {
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

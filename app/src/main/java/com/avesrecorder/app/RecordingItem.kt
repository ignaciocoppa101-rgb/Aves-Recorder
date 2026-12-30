package com.avesrecorder.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class RecordingItem(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    var tag: String,
    var notes: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val sampleRate: Int = 48000,
    val audioSource: String = "MIC"
)

object RecordingStore {
    private const val META_FILE = "recordings_meta.json"

    fun getRecordingsDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, "recordings")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun getAudioFile(context: Context, fileName: String): File {
        return File(getRecordingsDir(context), fileName)
    }

    fun loadAll(context: Context): MutableList<RecordingItem> {
        val metaFile = File(getRecordingsDir(context), META_FILE)
        val result = mutableListOf<RecordingItem>()
        if (!metaFile.exists()) return result

        try {
            val text = metaFile.readText()
            val array = JSONArray(text)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val fileName = obj.getString("fileName")
                if (getAudioFile(context, fileName).exists()) {
                    result.add(
                        RecordingItem(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            fileName = fileName,
                            tag = obj.optString("tag", "Sin etiqueta"),
                            notes = obj.optString("notes", ""),
                            timestamp = obj.optLong("timestamp", 0L),
                            durationMs = obj.optLong("durationMs", 0L),
                            sampleRate = obj.optInt("sampleRate", 48000),
                            audioSource = obj.optString("audioSource", "MIC")
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        result.sortByDescending { it.timestamp }
        return result
    }

    fun saveAll(context: Context, items: List<RecordingItem>) {
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject().apply {
                put("id", item.id)
                put("fileName", item.fileName)
                put("tag", item.tag)
                put("notes", item.notes)
                put("timestamp", item.timestamp)
                put("durationMs", item.durationMs)
                put("sampleRate", item.sampleRate)
                put("audioSource", item.audioSource)
            }
            array.put(obj)
        }
        val metaFile = File(getRecordingsDir(context), META_FILE)
        metaFile.writeText(array.toString(2))
    }

    fun addOrUpdate(context: Context, item: RecordingItem) {
        val list = loadAll(context)
        val idx = list.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            list[idx] = item
        } else {
            list.add(0, item)
        }
        saveAll(context, list)
    }

    fun delete(context: Context, item: RecordingItem) {
        val list = loadAll(context)
        list.removeAll { it.id == item.id }
        saveAll(context, list)
        val file = getAudioFile(context, item.fileName)
        if (file.exists()) {
            file.delete()
        }
    }
}

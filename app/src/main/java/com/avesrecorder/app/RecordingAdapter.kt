package com.avesrecorder.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingAdapter(
    private val onPlayClick: (RecordingItem) -> Unit,
    private val onEditClick: (RecordingItem) -> Unit,
    private val onShareClick: (RecordingItem) -> Unit,
    private val onDeleteClick: (RecordingItem) -> Unit
) : RecyclerView.Adapter<RecordingAdapter.ViewHolder>() {

    private var items: List<RecordingItem> = emptyList()
    private var playingId: String? = null
    private var isPlayingNow: Boolean = false
    private val dateFormat = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault())

    fun submitList(newItems: List<RecordingItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun setPlaybackState(itemId: String?, playing: Boolean) {
        playingId = itemId
        isPlayingNow = playing
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_recording, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.tvTag.text = item.tag

        val durSec = item.durationMs / 1000
        val durFormatted = String.format(Locale.US, "%02d:%02d", durSec / 60, durSec % 60)
        val dateStr = dateFormat.format(Date(item.timestamp))
        val khz = item.sampleRate / 1000
        holder.tvMeta.text = "$durFormatted • $dateStr • ${khz}kHz ${item.audioSource}"

        if (item.notes.isNotBlank()) {
            holder.tvNotes.visibility = View.VISIBLE
            holder.tvNotes.text = item.notes
        } else {
            holder.tvNotes.visibility = View.GONE
        }

        val isThisPlaying = (item.id == playingId && isPlayingNow)
        holder.btnPlay.setImageResource(if (isThisPlaying) R.drawable.ic_pause else R.drawable.ic_play)

        holder.btnPlay.setOnClickListener { onPlayClick(item) }
        holder.btnEdit.setOnClickListener { onEditClick(item) }
        holder.btnShare.setOnClickListener { onShareClick(item) }
        holder.btnDelete.setOnClickListener { onDeleteClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val btnPlay: ImageButton = view.findViewById(R.id.btnPlayItem)
        val tvTag: TextView = view.findViewById(R.id.tvItemTag)
        val tvMeta: TextView = view.findViewById(R.id.tvItemMeta)
        val tvNotes: TextView = view.findViewById(R.id.tvItemNotes)
        val btnEdit: ImageButton = view.findViewById(R.id.btnEditItem)
        val btnShare: ImageButton = view.findViewById(R.id.btnShareItem)
        val btnDelete: ImageButton = view.findViewById(R.id.btnDeleteItem)
    }
}

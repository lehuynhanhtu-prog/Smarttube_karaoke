package vn.karaoke.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class SongAdapter(
    private val onClick: (Song, Int) -> Unit,
    private val onLongClick: (Song, Int) -> Unit,
    private val badge: (Song) -> String,
) : RecyclerView.Adapter<SongAdapter.VH>() {

    private val items = mutableListOf<Song>()

    fun submit(list: List<Song>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun appended(all: List<Song>, start: Int, count: Int) {
        items.clear()
        items.addAll(all)
        if (count > 0) notifyItemRangeInserted(start, count)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_song, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val s = items[position]
        h.title.text = s.title
        h.channel.text = s.channel
        h.duration.text = s.durationText()
        h.duration.visibility = if (s.duration > 0) View.VISIBLE else View.GONE
        val b = badge(s)
        h.badge.text = b
        h.badge.visibility = if (b.isEmpty()) View.GONE else View.VISIBLE
        h.thumb.load(s.thumb.ifBlank { "https://i.ytimg.com/vi/${s.id}/mqdefault.jpg" }) {
            crossfade(true)
        }
        h.itemView.setOnClickListener {
            val p = h.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onClick(items[p], p)
        }
        h.itemView.setOnLongClickListener {
            val p = h.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onLongClick(items[p], p)
            true
        }
        h.itemView.setOnFocusChangeListener { v, focused ->
            val scale = if (focused) 1.05f else 1f
            v.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
            v.elevation = if (focused) 8f else 0f
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.ivThumb)
        val title: TextView = v.findViewById(R.id.tvTitle)
        val channel: TextView = v.findViewById(R.id.tvChannel)
        val duration: TextView = v.findViewById(R.id.tvDuration)
        val badge: TextView = v.findViewById(R.id.tvBadge)
    }
}

package com.wolf.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class ItemAdapter(
    private val store: Store,
    private val tv: Boolean,
    private val onClick: (Item) -> Unit,
    private val onLong: (Item) -> Unit = {}
) : RecyclerView.Adapter<ItemAdapter.VH>() {

    var items: List<Item> = emptyList()
        set(v) { field = v; notifyDataSetChanged() }

    /** القناة اللي تشتغل الحين (تتلون) */
    var activeKey: String? = null

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val img: ImageView = v.findViewById(R.id.img)
        val name: TextView = v.findViewById(R.id.name)
        val sub: TextView = v.findViewById(R.id.sub)
        val star: TextView = v.findViewById(R.id.star)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_row, parent, false)
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val it = items[position]
        val ctx = h.itemView.context
        h.name.text = it.name
        h.name.setTextColor(ctx.getColor(if (it.key() == activeKey) R.color.acc else R.color.txt))
        // الأفلام والحلقات: وين وقفت / شفتها
        var subTxt = it.sub
        if (it.kind == Kind.EPISODE || it.kind == Kind.MOVIE) {
            val k = it.key()
            val pos = store.getPos(k)
            val mark = when {
                pos > 0 -> "⏯ وقفت عند " + fmtPos(pos)
                store.isDone(k) -> "✓ شفتها"
                else -> null
            }
            if (mark != null) subTxt = if (subTxt.isNullOrBlank()) mark else "$subTxt  ·  $mark"
        }
        if (subTxt.isNullOrBlank()) h.sub.visibility = View.GONE
        else { h.sub.visibility = View.VISIBLE; h.sub.text = subTxt }

        h.star.isFocusable = false
        if (it.kind == Kind.CAT) {
            h.img.visibility = View.GONE
            h.star.text = "‹"
            h.star.setTextColor(ctx.getColor(R.color.mut))
            h.star.setOnClickListener(null)
            h.star.isClickable = false
        } else {
            h.img.visibility = View.VISIBLE
            val d = ctx.resources.displayMetrics.density
            val lp = h.img.layoutParams
            lp.width = (56 * d).toInt()
            lp.height = ((if (it.kind == Kind.MOVIE || it.kind == Kind.SERIES) 80 else 56) * d).toInt()
            h.img.layoutParams = lp
            h.img.scaleType = if (it.kind == Kind.LIVE) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            val icon = it.icon?.trim()?.let { u -> if (u.startsWith("//")) "http:$u" else u.replace(" ", "%20") }
            if (icon.isNullOrBlank() || !icon.startsWith("http")) h.img.setImageDrawable(null)
            else h.img.load(icon) { crossfade(false); error(R.drawable.ph); size(240) }

            if (it.kind == Kind.EPISODE) {
                h.star.text = ""
                h.star.setOnClickListener(null)
                h.star.isClickable = false
            } else {
                val fav = store.isFav(it)
                h.star.text = if (fav) "★" else "☆"
                h.star.setTextColor(ctx.getColor(if (fav) R.color.acc else R.color.mut))
                if (tv) {
                    // في الشاشة: المفضلة من الضغط المطوّل على زر OK
                    h.star.setOnClickListener(null)
                    h.star.isClickable = false
                } else {
                    h.star.setOnClickListener { _ ->
                        val now = store.toggleFav(it)
                        h.star.text = if (now) "★" else "☆"
                        h.star.setTextColor(ctx.getColor(if (now) R.color.acc else R.color.mut))
                    }
                }
            }
        }
        h.itemView.setOnClickListener { _ -> onClick(it) }
        h.itemView.setOnLongClickListener { _ -> onLong(it); true }
    }

    private fun fmtPos(ms: Long): String {
        val t = ms / 1000
        val hh = t / 3600; val mm = (t % 3600) / 60; val ss = t % 60
        return if (hh > 0) String.format("%d:%02d:%02d", hh, mm, ss) else String.format("%02d:%02d", mm, ss)
    }
}

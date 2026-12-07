package com.orbit.browser.ui.history

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.orbit.browser.R
import com.orbit.browser.browser.FaviconStore
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.databinding.ItemHistoryBinding
import com.orbit.browser.util.UrlUtils
import java.util.Locale

/** 방문 기록 목록: 파비콘 | 제목·주소 | 날짜·시간. */
class HistoryAdapter(
    private val onClick: (BrowserDb.Entry) -> Unit,
    private val onLongClick: ((BrowserDb.Entry) -> Unit)? = null
) : RecyclerView.Adapter<HistoryAdapter.Holder>() {

    private val items = ArrayList<BrowserDb.Entry>()

    fun submit(newItems: List<BrowserDb.Entry>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = items[position]
        val b = holder.binding
        val ctx = b.root.context
        val locale: Locale = ctx.resources.configuration.locales[0]
        b.historyTitle.text = UrlUtils.titleOrHost(entry.title, entry.url)
        b.historyUrl.text = UrlUtils.forDisplay(entry.url)
        b.historyDate.text = HistoryFormat.date(
            entry.time, System.currentTimeMillis(), locale,
            ctx.getString(R.string.history_today), ctx.getString(R.string.history_yesterday)
        )
        b.historyTime.text = HistoryFormat.time(entry.time, locale)
        holder.itemView.setOnClickListener { onClick(entry) }
        val long = onLongClick
        if (long != null) {
            holder.itemView.setOnLongClickListener { long(entry); true }
        } else {
            holder.itemView.setOnLongClickListener(null)
            holder.itemView.isLongClickable = false
        }
        bindIcon(holder, b.historyIcon, UrlUtils.host(entry.url))
    }

    private fun bindIcon(holder: Holder, icon: ImageView, host: String) {
        holder.iconHost = host
        val cached = if (host.isEmpty()) null else FaviconStore.cached(host)
        if (cached != null) {
            setFavicon(icon, cached)
            return
        }
        setPlaceholder(icon)
        if (host.isEmpty()) return
        val px = (32 * icon.resources.displayMetrics.density).toInt()
        FaviconStore.iconAsync(icon.context, host, px) { bitmap ->
            // 뷰가 다른 항목에 다시 쓰였으면 버린다.
            if (bitmap != null && holder.iconHost == host) setFavicon(icon, bitmap)
        }
    }

    private fun setPlaceholder(icon: ImageView) {
        val tint = MaterialColors.getColor(icon, com.google.android.material.R.attr.colorOnSurfaceVariant)
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint))
        icon.setImageResource(R.drawable.ic_globe)
    }

    private fun setFavicon(icon: ImageView, bitmap: Bitmap) {
        ImageViewCompat.setImageTintList(icon, null)
        icon.setImageBitmap(bitmap)
    }

    override fun getItemCount(): Int = items.size

    class Holder(val binding: ItemHistoryBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconHost: String = ""
    }
}

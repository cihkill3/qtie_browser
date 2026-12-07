package com.orbit.browser.ui.downloads

import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.orbit.browser.R
import com.orbit.browser.browser.download.DownloadRecord
import com.orbit.browser.browser.download.Downloads
import com.orbit.browser.databinding.ItemDownloadBinding
import com.orbit.browser.ui.history.HistoryFormat
import java.util.Locale

/** 다운로드 목록의 한 줄: 상태 아이콘 | 파일명·크기·시간(또는 진행·실패 이유) | 더 보기. */
class DownloadAdapter(
    private val onClick: (DownloadRecord, View) -> Unit,
    private val onMenu: (DownloadRecord, View) -> Unit,
) : RecyclerView.Adapter<DownloadAdapter.Holder>() {

    private var items: List<DownloadRecord> = emptyList()

    init { setHasStableIds(true) }

    fun submit(list: List<DownloadRecord>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemId(position: Int): Long = items[position].id
    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemDownloadBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val r = items[position]
        val b = holder.binding
        val ctx = b.root.context
        b.dlName.text = r.name
        b.dlIcon.setImageResource(
            when (r.status) {
                DownloadRecord.Status.RUNNING -> R.drawable.ic_download
                DownloadRecord.Status.DONE -> R.drawable.ic_check
                DownloadRecord.Status.FAILED -> R.drawable.ic_warning
                DownloadRecord.Status.CANCELED -> R.drawable.ic_close
            }
        )
        b.dlInfo.text = info(ctx, r)
        val running = r.status == DownloadRecord.Status.RUNNING
        b.dlProgress.visibility = if (running) View.VISIBLE else View.GONE
        if (running) {
            val p = r.percent
            b.dlProgress.isIndeterminate = p < 0
            if (p >= 0) b.dlProgress.progress = p
        }
        b.root.setOnClickListener { onClick(r, b.dlMore) }
        b.dlMore.setOnClickListener { onMenu(r, b.dlMore) }
    }

    class Holder(val binding: ItemDownloadBinding) : RecyclerView.ViewHolder(binding.root)

    companion object {
        fun info(ctx: android.content.Context, r: DownloadRecord): String {
            fun size(n: Long) = Formatter.formatShortFileSize(ctx, n)
            return when (r.status) {
                DownloadRecord.Status.RUNNING -> {
                    val prog = when {
                        r.total > 0 -> size(r.received) + " / " + size(r.total) + " · " + r.percent + "%"
                        r.received > 0 -> size(r.received)
                        else -> ""
                    }
                    listOf(ctx.getString(R.string.dl_running), prog).filter { it.isNotEmpty() }.joinToString(" · ")
                }
                DownloadRecord.Status.DONE -> {
                    val locale: Locale = ctx.resources.configuration.locales[0]
                    val date = HistoryFormat.date(
                        r.startedAt, System.currentTimeMillis(), locale,
                        ctx.getString(R.string.history_today), ctx.getString(R.string.history_yesterday)
                    ) + " " + HistoryFormat.time(r.startedAt, locale)
                    listOf(if (r.total > 0) size(r.total) else "", r.host, date).filter { it.isNotEmpty() }.joinToString(" · ")
                }
                DownloadRecord.Status.FAILED -> ctx.getString(R.string.dl_failed, Downloads.reasonText(ctx, r.reason))
                DownloadRecord.Status.CANCELED -> ctx.getString(R.string.dl_canceled)
            }
        }
    }
}

package com.orbit.browser.ui.bookmarks

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.content.res.ColorStateList
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.orbit.browser.browser.FaviconStore
import com.orbit.browser.R
import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.databinding.ItemEntryBinding
import com.orbit.browser.util.UrlUtils

/** 북마크·폴더 목록. 끌어서 순서 변경은 [move]로 목록만 바꾸고 저장은 화면이 한다. */
class BookmarkAdapter(
    private val onClick: (BookmarkNode) -> Unit,
    private val onMenu: (BookmarkNode, View) -> Unit,
) : RecyclerView.Adapter<BookmarkAdapter.Holder>() {

    private val items = ArrayList<BookmarkNode>()

    val current: List<BookmarkNode> get() = items

    fun submit(nodes: List<BookmarkNode>) {
        items.clear()
        items.addAll(nodes)
        notifyDataSetChanged()
    }

    /** 폴더끼리, 북마크끼리만 자리를 바꾼다. 바꿨으면 true. */
    fun move(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices) return false
        if (items[from].isFolder != items[to].isFolder) return false
        items.add(to, items.removeAt(from))
        notifyItemMoved(from, to)
        return true
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemEntryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val n = items[position]
        val b = holder.binding
        b.entryIcon.visibility = View.VISIBLE
        bindIcon(holder, n)
        b.entryTitle.text = if (n.isFolder) n.title else UrlUtils.titleOrHost(n.title, n.url.orEmpty())
        b.entryUrl.visibility = if (n.isFolder) View.GONE else View.VISIBLE
        b.entryUrl.text = UrlUtils.forDisplay(n.url.orEmpty())
        b.entryMenu.visibility = View.VISIBLE
        b.entryMenu.setOnClickListener { onMenu(n, it) }
        holder.itemView.setOnClickListener { onClick(n) }
    }

    /** 폴더는 폴더 아이콘, 북마크는 사이트 파비콘(없으면 지구본). 방문 기록 목록과 같은 모양. */
    private fun bindIcon(holder: Holder, n: BookmarkNode) {
        val icon = holder.binding.entryIcon
        val host = if (n.isFolder) "" else UrlUtils.host(n.url)
        holder.iconHost = host
        val cached = if (host.isEmpty()) null else FaviconStore.cached(host)
        if (cached != null) {
            ImageViewCompat.setImageTintList(icon, null)
            icon.setImageBitmap(cached)
            return
        }
        val tint = MaterialColors.getColor(icon, com.google.android.material.R.attr.colorOnSurfaceVariant)
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint))
        icon.setImageResource(if (n.isFolder) R.drawable.ic_folder else R.drawable.ic_globe)
        if (host.isEmpty()) return
        val px = (32 * icon.resources.displayMetrics.density).toInt()
        FaviconStore.iconAsync(icon.context, host, px) { bitmap ->
            // 뷰가 다른 항목에 다시 쓰였으면 버린다.
            if (bitmap != null && holder.iconHost == host) {
                ImageViewCompat.setImageTintList(icon, null)
                icon.setImageBitmap(bitmap)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class Holder(val binding: ItemEntryBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconHost: String = ""
    }
}

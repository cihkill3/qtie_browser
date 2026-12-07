package com.orbit.browser.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.orbit.browser.R
import com.orbit.browser.browser.FaviconStore
import com.orbit.browser.browser.Tab
import com.orbit.browser.databinding.ItemTabBinding
import com.orbit.browser.databinding.SheetTabsBinding
import com.orbit.browser.util.UrlUtils

/**
 * Sekme listesi: Google Chrome tarzı alt sayfa sekmeler menüsü.
 */
class TabsSheet(
    private val context: Context,
    /** Canlı sekme listesi ve geçerli sekme; kapatmadan sonra yeniden okunur. */
    private val tabs: () -> List<Tab>,
    private val current: () -> Tab?,
    private val onSelect: (Tab) -> Unit,
    private val onClose: (Tab) -> Unit,
    private val onNew: (incognito: Boolean) -> Unit
) {

    fun show() {
        val dialog = BottomSheetDialog(context)
        val b = SheetTabsBinding.inflate(LayoutInflater.from(dialog.context))
        val header = b.tabsHeader
        header.text = context.getString(R.string.open_tabs_count, tabs().size)
        b.tabsList.layoutManager = LinearLayoutManager(dialog.context)

        val adapter = Adapter(
            items = ArrayList(tabs()),
            current = current(),
            onSelect = { tab ->
                onSelect(tab)
                dialog.dismiss()
            },
            onClose = { tab, position, self ->
                onClose(tab)
                // Liste ve başlık TabManager'ın gerçek durumundan yeniden
                // kurulur. Eskiden başlık açılışta bir kez yazılıyordu ve
                // sekme kapatılınca "2 Açık Sekme" olarak kalıyordu; geçerli
                // sekme kapatıldığında yerine geçen sekme de vurgulanmıyordu.
                val live = tabs()
                val oldCurrent = self.current
                self.current = current()
                self.items.removeAt(position)
                if (self.items == live) {
                    self.notifyItemRemoved(position)
                    if (oldCurrent !== self.current) {
                        val i = self.items.indexOf(self.current)
                        if (i >= 0) self.notifyItemChanged(i)
                    }
                } else {
                    // Son sekme kapandı ve yerine yeni başlangıç sekmesi açıldı.
                    self.items.clear()
                    self.items.addAll(live)
                    self.notifyDataSetChanged()
                }
                header.text = context.getString(R.string.open_tabs_count, live.size)
                if (self.items.isEmpty()) dialog.dismiss()
            }
        )
        b.tabsList.adapter = adapter
        // 탭이 많을 때 현재 탭이 바로 보이게
        adapter.items.indexOf(adapter.current).takeIf { it > 0 }?.let { b.tabsList.scrollToPosition(it) }

        b.tabsNew.setOnClickListener {
            onNew(false)
            dialog.dismiss()
        }
        b.tabsNewPrivate.setOnClickListener {
            onNew(true)
            dialog.dismiss()
        }

        dialog.setContentView(b.root)
        // Yatay ve tablet yerleşiminde sekme listesi peek yüksekliğine
        // sıkışıp yalnızca birkaç satır gösteriyor; genişletilmiş açılış
        // sürüklemeye gerek bırakmıyor.
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private class Adapter(
        val items: ArrayList<Tab>,
        var current: Tab?,
        val onSelect: (Tab) -> Unit,
        val onClose: (Tab, Int, Adapter) -> Unit
    ) : RecyclerView.Adapter<Holder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemTabBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val tab = items[position]
            val b = holder.binding
            // Başlangıç sekmesinin iç adresi (orbit://home) kullanıcıya gösterilmez.
            val ctx = holder.itemView.context
            b.tabTitle.text = if (tab.isHome) {
                ctx.getString(R.string.new_tab)
            } else {
                UrlUtils.titleOrHost(tab.title, tab.displayUrl())
            }
            val url = if (tab.isHome) "" else UrlUtils.forDisplay(tab.displayUrl())
            b.tabUrl.text = url
            b.tabUrl.visibility = if (url.isEmpty() || url == b.tabTitle.text.toString()) View.GONE else View.VISIBLE

            // 선택된 줄: 강조 바탕 + 굵은 제목. 나머지는 바탕 없이 눌림 효과만.
            val isActive = tab === current
            b.tabContainer.setBackgroundResource(
                if (isActive) R.drawable.bg_tab_item_active else R.drawable.bg_tab_item_normal
            )
            val m = com.google.android.material.R.attr.colorOnSurface
            val onActive = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
            b.tabTitle.setTextColor(if (isActive) onActive else MaterialColors.getColor(holder.itemView, m))
            b.tabTitle.typeface = if (isActive) MEDIUM else android.graphics.Typeface.DEFAULT
            b.tabUrl.setTextColor(
                if (isActive) onActive
                else MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant)
            )
            b.tabUrl.alpha = if (isActive) 0.8f else 1f
            bindIcon(holder, tab)

            holder.itemView.setOnClickListener { onSelect(tab) }
            b.tabClose.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) onClose(items[index], index, this)
            }
        }

        /** 파비콘(캐시 → 디스크), 없으면 지구본. 시크릿·새 탭은 고정 아이콘. */
        private fun bindIcon(holder: Holder, tab: Tab) {
            val icon = holder.binding.tabIcon
            val host = if (tab.incognito || tab.isHome) "" else UrlUtils.host(tab.displayUrl())
            holder.iconHost = host
            val cached = if (host.isEmpty()) null else FaviconStore.cached(host)
            if (cached != null) {
                ImageViewCompat.setImageTintList(icon, null)
                icon.setImageBitmap(cached)
                return
            }
            val tint = MaterialColors.getColor(icon, com.google.android.material.R.attr.colorOnSurfaceVariant)
            ImageViewCompat.setImageTintList(icon, android.content.res.ColorStateList.valueOf(tint))
            icon.setImageResource(
                when {
                    tab.incognito -> R.drawable.ic_incognito
                    tab.isHome -> R.drawable.ic_home
                    else -> R.drawable.ic_globe
                }
            )
            if (host.isEmpty()) return
            val px = (HomeView.ICON_DP * icon.resources.displayMetrics.density).toInt()
            FaviconStore.iconAsync(icon.context, host, px) { bitmap ->
                // 뷰가 다른 탭에 다시 쓰였으면 버린다.
                if (bitmap != null && holder.iconHost == host) {
                    ImageViewCompat.setImageTintList(icon, null)
                    icon.setImageBitmap(bitmap)
                }
            }
        }

        override fun getItemCount() = items.size
    }

    private class Holder(val binding: ItemTabBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconHost: String = ""
    }

    private companion object {
        val MEDIUM: android.graphics.Typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
}

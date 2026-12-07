package com.orbit.browser.ui

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command
import com.orbit.browser.browser.command.CommandSink
import com.orbit.browser.databinding.ItemMenuBinding
import com.orbit.browser.ui.bottombar.CommandUi

/**
 * Menü. Adres çubuğu alttayken (telefon) alttan açılan sayfa; üstteyken
 * (tablet, ya da telefonda üst düzen) ⋮ düğmesinin altında açılan menü —
 * Samsung Internet ve masaüstü tarayıcılar gibi. Tablette sayfa ekranın
 * altından açılıyor, ⋮ ise sağ üstte kalıyordu.
 */
class MenuSheet(private val context: Context) {

    data class Item(
        val id: Int,
        val iconRes: Int,
        val label: String,
        val enabled: Boolean = true,
        val active: Boolean = false,
        /** 켜짐 표시 아이콘. 기본은 북마크(이미 북마크한 페이지). */
        val badgeRes: Int = R.drawable.ic_bookmark_filled,
        /** 이 항목 위에 묶음 구분선을 긋는다. */
        val dividerAbove: Boolean = false
    )

    fun show(items: List<Item>, onPick: (Int) -> Unit) {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (12 * density).toInt(), 0, (16 * density).toInt())
        }

        val dragHandle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams((32 * density).toInt(), (4 * density).toInt()).apply {
                bottomMargin = (8 * density).toInt()
            }
            background = ContextCompat.getDrawable(context, R.drawable.bg_sheet_drag_handle)
        }
        root.addView(dragHandle)

        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            setHasFixedSize(true)
        }
        list.adapter = Adapter(items) { id ->
            dialog.dismiss()
            onPick(id)
        }
        root.addView(list)

        dialog.setContentView(root)
        // Tablet ve yatay ekranlarda `BottomSheetDialog` küçük bir "peek"
        // yüksekliğiyle açılıyor; menüde her satırın görünmesi için gerekli
        // sürükleme, tablette kullanıcıyı yorar. Aşağıdaki iki ayar sayfayı
        // yatay yerleşimlerde tümüyle açılmış olarak (skipCollapsed) gösterir
        // ve peek yüksekliğini fiili içeriğine eşitler.
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    /**
     * [anchor]'ın altında, sağ kenarına hizalı açılır menü. Pencerenin altına
     * sığmazsa liste kaydırılır.
     */
    fun showAsDropdown(anchor: View, items: List<Item>, onPick: (Int) -> Unit) {
        val density = context.resources.displayMetrics.density
        val width = (MENU_WIDTH_DP * density).toInt()
        val margin = (8 * density).toInt()

        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, margin, 0, margin)
            clipToPadding = false
        }
        lateinit var popup: android.widget.PopupWindow
        list.adapter = Adapter(items) { id ->
            popup.dismiss()
            onPick(id)
        }
        list.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )

        // Düğmenin altından pencerenin görünür altına kadar olan yer.
        val frame = android.graphics.Rect()
        anchor.getWindowVisibleDisplayFrame(frame)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val available = frame.bottom - (loc[1] + anchor.height) - margin
        val height = minOf(list.measuredHeight, available.coerceAtLeast(margin * 12))

        popup = android.widget.PopupWindow(list, width, height, true).apply {
            // Şekilli zemin hem rengi hem de gölgenin yuvarlak sınırını verir;
            // zemin olmadan eski API'lerde dışarı dokununca kapanmıyor.
            setBackgroundDrawable(ContextCompat.getDrawable(context, R.drawable.bg_popup_menu))
            elevation = 8 * density
            isOutsideTouchable = true
        }
        popup.showAsDropDown(anchor, 0, 0, Gravity.END)
    }

    /**
     * Spec 5.9 fixed menu via [CommandSink]. Opens as a dropdown under [anchor] when given,
     * otherwise as a bottom sheet. Disabled commands stay visible but greyed out.
     */
    fun showCommands(sink: CommandSink, anchor: View? = null, isActive: (Command) -> Boolean = { false }) {
        val items = FIXED_COMMANDS.map { c ->
            Item(c.ordinal, CommandUi.icon(context, c), context.getString(CommandUi.label(c)), sink.isEnabled(c),
                active = isActive(c), badgeRes = R.drawable.ic_check, dividerAbove = c in GROUP_STARTS)
        }
        val onPick = { id: Int -> Command.entries.getOrNull(id)?.let { sink.execute(it) }; Unit }
        if (anchor != null) showAsDropdown(anchor, items, onPick) else show(items, onPick)
    }

    companion object {
        private const val MENU_WIDTH_DP = 280

        /** 묶음의 첫 명령: 그 위에 구분선을 긋는다 (순서는 5.9 그대로). */
        private val GROUP_STARTS = setOf(
            Command.NEW_TAB, Command.BOOKMARKS, Command.ADD_BOOKMARK, Command.SHARE, Command.SITE_SETTINGS
        )

        /** Spec 5.9 order. No translate entry. */
        val FIXED_COMMANDS: List<Command> = listOf(
            // W4 (사용자 요청): ⋮에서 바로 웹 다크 모드 전환
            Command.TOGGLE_DARK_WEB,
            Command.NEW_TAB, Command.NEW_PRIVATE_TAB, Command.BOOKMARKS, Command.HISTORY, Command.DOWNLOADS,
            Command.ADD_BOOKMARK, Command.ADD_TO_LOCAL, Command.FIND_IN_PAGE, Command.DESKTOP_SITE,
            Command.SHARE, Command.PRINT, Command.PIN_SHORTCUT, Command.OPEN_EXTERNALLY,
            Command.SITE_SETTINGS, Command.SWITCH_BAR_ROW, Command.SETTINGS, Command.EXIT
        )
    }

    private class Adapter(
        val items: List<Item>,
        val onPick: (Int) -> Unit
    ) : RecyclerView.Adapter<Holder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemMenuBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.binding.menuIcon.setImageResource(item.iconRes)
            holder.binding.menuLabel.text = item.label
            val row = holder.binding.menuRow
            holder.binding.menuDivider.visibility = if (item.dividerAbove && position > 0) View.VISIBLE else View.GONE
            row.isEnabled = item.enabled
            row.alpha = if (item.enabled) 1f else 0.38f

            if (item.active) {
                holder.binding.menuBadge.visibility = View.VISIBLE
                holder.binding.menuBadge.setImageResource(item.badgeRes)
                val tintPrimary = com.google.android.material.color.MaterialColors.getColor(
                    holder.itemView, androidx.appcompat.R.attr.colorPrimary
                )
                holder.binding.menuBadge.setColorFilter(tintPrimary)
            } else {
                holder.binding.menuBadge.visibility = View.GONE
            }

            val tint = com.google.android.material.color.MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant
            )
            holder.binding.menuIcon.setColorFilter(tint)

            row.setOnClickListener(
                if (item.enabled) View.OnClickListener { onPick(item.id) } else null
            )
            row.isClickable = item.enabled
        }

        override fun getItemCount() = items.size
    }

    private class Holder(val binding: ItemMenuBinding) : RecyclerView.ViewHolder(binding.root)
}

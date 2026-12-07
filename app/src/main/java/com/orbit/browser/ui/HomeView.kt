package com.orbit.browser.ui

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.orbit.browser.R
import com.orbit.browser.browser.FaviconStore
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.Prefs
import com.orbit.browser.data.store.LocalItem
import com.orbit.browser.databinding.ItemHomeHeaderBinding
import com.orbit.browser.databinding.ItemShortcutBinding
import com.orbit.browser.databinding.ViewHomeBinding
import com.orbit.browser.ui.home.HomeRules
import com.orbit.browser.util.UrlUtils
import java.util.concurrent.Executors

/**
 * 격자 위치 계산(순수 함수). 순서: 저장 항목 n개, 추가 칸, (자동 항목이 있으면) 머리글, 자동 항목.
 */
object HomeLayout {
    enum class Kind { LOCAL, ADD, HEADER, AUTO }

    fun count(local: Int, auto: Int): Int = local + 1 + (if (auto > 0) auto + 1 else 0)

    fun kind(pos: Int, local: Int, auto: Int): Kind = when {
        pos < local -> Kind.LOCAL
        pos == local -> Kind.ADD
        auto > 0 && pos == local + 1 -> Kind.HEADER
        else -> Kind.AUTO
    }

    /** 자동 항목 목록 안의 번호. AUTO가 아니면 -1. */
    fun autoIndex(pos: Int, local: Int, auto: Int): Int =
        if (kind(pos, local, auto) == Kind.AUTO) pos - local - 2 else -1

    fun spanSize(pos: Int, local: Int, auto: Int, columns: Int): Int =
        if (kind(pos, local, auto) == Kind.HEADER) columns else 1
}

/** 로컬 페이지 테마 문맥 선택(순수 함수). 웹 다크 모드가 켜졌고 앱이 라이트일 때만 다크 문맥이 필요하다. */
object HomeTheme {
    fun needsDarkContext(forceDarkWeb: Boolean, systemNight: Boolean): Boolean =
        forceDarkWeb && !systemNight
}

/**
 * 로컬 페이지(5.7). WebView가 아닌 기본 View 격자.
 *
 * 항목은 [LocalItem](DB)이고, `showMostVisited`가 켜진 경우에만 뒤에
 * 자주 가는 사이트(기록 기반)가 붙는다. 디스크 접근은 모두 작업 스레드.
 * 격자 전체는 바깥 NestedScrollView가 세로로 스크롤한다.
 */
class HomeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private lateinit var binding: ViewHomeBinding
    private var darkContext = false
    private var themeContext: Context = context
    private var bottomInset = 0
    private val adapter = ShortcutAdapter()
    private val prefs = Prefs(context)
    private val main = Handler(Looper.getMainLooper())

    var onShortcutClick: ((String) -> Unit)? = null

    /** 자동(자주 가는 사이트) 항목을 길게 눌렀을 때. 로컬 항목은 HomeView가 직접 처리한다. */
    var onShortcutLongClick: ((BrowserDb.Entry, Boolean) -> Unit)? = null

    /** 호환용. 더하기 칸은 HomeView가 직접 편집창을 연다. */
    var onAddShortcut: (() -> Unit)? = null

    var onSearchBoxClick: (() -> Unit)? = null

    private var db: BrowserDb? = null

    /** 화면에 있는 로컬 항목 사본(중복 검사·순서 변경용). 메인 스레드에서만 만진다. */
    private var local: List<LocalItem> = emptyList()
    private var reorderMode = false

    private val iconTargetPx: Int = (ICON_DP * context.resources.displayMetrics.density).toInt()

    private val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
    ) {
        override fun isLongPressDragEnabled() = reorderMode

        override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
            if (reorderMode && vh.bindingAdapterPosition in 0 until adapter.localCount) {
                super.getMovementFlags(rv, vh)
            } else 0

        override fun canDropOver(
            rv: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
        ) = target.bindingAdapterPosition in 0 until adapter.localCount

        override fun onMove(
            rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
        ): Boolean {
            val from = vh.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from !in 0 until adapter.localCount || to !in 0 until adapter.localCount) return false
            adapter.moveLocal(from, to)
            return true
        }

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            saveOrder(adapter.localIds())
        }
    })

    init {
        orientation = VERTICAL
        darkContext = wantsDark()
        build()
    }

    private fun wantsDark(): Boolean {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return HomeTheme.needsDarkContext(prefs.forceDarkWeb, night)
    }

    /** 내용을 테마 문맥으로 (다시) 만든다. 다크 문맥이면 값-night 색을 쓴다. */
    private fun build() {
        themeContext = if (darkContext) {
            val cfg = Configuration(context.resources.configuration)
            cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            ContextThemeWrapper(context.createConfigurationContext(cfg), R.style.Theme_Orbit)
        } else context
        setBackgroundColor(
            MaterialColors.getColor(themeContext, com.google.android.material.R.attr.colorSurface, Color.TRANSPARENT)
        )
        binding = ViewHomeBinding.inflate(LayoutInflater.from(themeContext), this)
        val glm = GridLayoutManager(themeContext, HomeRules.clampColumns(prefs.localColumns))
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) =
                HomeLayout.spanSize(position, adapter.localCount, adapter.autoCount, glm.spanCount)
        }
        binding.shortcutGrid.layoutManager = glm
        binding.shortcutGrid.adapter = adapter
        touchHelper.attachToRecyclerView(binding.shortcutGrid)
        binding.homeReorderDone.setOnClickListener { setReorderMode(false) }
        binding.homeReorderDone.visibility = if (reorderMode) View.VISIBLE else View.GONE
        setBottomInset(bottomInset)
    }

    /** 웹 다크 모드·앱 테마가 바뀐 뒤 부른다. 문맥이 그대로면 아무것도 하지 않는다. */
    fun applyTheme() {
        val want = wantsDark()
        if (want == darkContext) return
        darkContext = want
        removeAllViews()
        build()
        applyItems(local, adapterAuto())
    }

    private fun adapterAuto(): List<BrowserDb.Entry> = adapter.autoList()

    /**
     * 화면 아래쪽에서 하단바에 가려지는 높이 (W4: 마지막 줄이 하단바 뒤에 숨어 끝까지 스크롤되지 않던 문제).
     * 그만큼 스크롤 영역 아래 여백을 준다.
     */
    fun setBottomInset(px: Int) {
        bottomInset = px
        val s = binding.homeScroll
        if (s.paddingBottom != px) s.setPadding(s.paddingLeft, s.paddingTop, s.paddingRight, px)
    }

    private var status: String = ""

    fun setStatus(text: String) {
        // 차단 수는 화면에 쓰지 않는다. 빈 안내(applyItems)만 이 칸을 쓴다.
        status = text
    }

    /** 검색창은 없어졌다. MainActivity 호환용으로만 남긴다. */
    @Suppress("UNUSED_PARAMETER")
    fun setSearchHint(hint: String) = Unit

    /** 로컬 항목과 (설정이 켜졌다면) 자주 가는 사이트를 다시 읽는다. */
    fun refresh(db: BrowserDb) {
        this.db = db
        val cols = HomeRules.clampColumns(prefs.localColumns)
        (binding.shortcutGrid.layoutManager as GridLayoutManager).spanCount = cols
        val showTop = prefs.showMostVisited
        val hidden = prefs.hiddenShortcutHosts
        IO.execute {
            val items = try { db.localItemStore.all() } catch (_: Exception) { emptyList() }
            main.post {
                local = items
                if (!showTop) {
                    applyItems(items, emptyList())
                    return@post
                }
                val localHosts = HashSet<String>()
                for (i in items) localHosts.add(HomeRules.hostOf(i.url))
                db.topSitesAsync(cols * 3) { sites ->
                    val auto = ArrayList<BrowserDb.Entry>(sites.size)
                    for (site in sites) {
                        val host = UrlUtils.host(site.url)
                        if (host in hidden || host in localHosts) continue
                        auto.add(site)
                    }
                    applyItems(local, auto)
                }
            }
        }
    }

    private fun applyItems(items: List<LocalItem>, auto: List<BrowserDb.Entry>) {
        adapter.submit(items, auto)
        if (items.isEmpty() && auto.isEmpty()) {
            binding.homeStatus.text = context.getString(R.string.home_empty_local)
            binding.homeStatus.visibility = View.VISIBLE
        } else {
            binding.homeStatus.visibility = View.GONE
        }
    }

    /**
     * 메뉴·하단바용. 검사는 메모리 사본으로 즉시 하고, 저장은 작업 스레드에서
     * 한 번 더 확인한 뒤 한다. 실패하면 [DuplicateItemException] 등을 담아 돌려준다.
     */
    fun addItem(title: String, url: String): Result<Unit> {
        val target = HomeRules.normalizeInput(url)
            ?: return Result.failure(IllegalArgumentException("invalid url"))
        when (val c = HomeRules.check(local, title, target)) {
            HomeRules.Check.Ok -> Unit
            is HomeRules.Check.Duplicate -> return Result.failure(DuplicateItemException(c.existing))
            HomeRules.Check.InvalidUrl -> return Result.failure(IllegalArgumentException("invalid url"))
            HomeRules.Check.TooLong -> return Result.failure(IllegalArgumentException("too long"))
            HomeRules.Check.Full -> return Result.failure(IllegalStateException("full"))
        }
        val store = db?.localItemStore ?: return Result.failure(IllegalStateException("not ready"))
        val finalTitle = HomeRules.titleOrHost(title, target)
        IO.execute {
            val now = store.all()
            if (HomeRules.check(now, finalTitle, target) == HomeRules.Check.Ok) {
                store.add(finalTitle, target)
            }
            main.post { db?.let { refresh(it) } }
        }
        return Result.success(Unit)
    }

    /** 이미 같은 주소가 있을 때 [addItem]이 돌려주는 실패 원인. */
    class DuplicateItemException(val existing: LocalItem) : Exception("duplicate: ${existing.url}")

    // ---- 편집·이동·삭제 ----

    private fun showItemOptions(item: LocalItem) {
        val options = arrayOf(
            context.getString(R.string.home_edit),
            context.getString(R.string.home_move_start),
            context.getString(R.string.home_move_end),
            context.getString(R.string.home_reorder),
            context.getString(R.string.home_delete),
        )
        AlertDialog.Builder(context)
            .setTitle(item.title.ifBlank { HomeRules.hostOf(item.url) })
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEditor(item)
                    1 -> moveItem(item, toStart = true)
                    2 -> moveItem(item, toStart = false)
                    3 -> setReorderMode(true)
                    4 -> deleteItem(item)
                }
            }
            .show()
    }

    private fun moveItem(item: LocalItem, toStart: Boolean) {
        val ids = local.map { it.id }
        val from = ids.indexOf(item.id)
        saveOrder(HomeRules.moved(ids, from, if (toStart) 0 else ids.lastIndex))
    }

    private fun deleteItem(item: LocalItem) {
        val store = db?.localItemStore ?: return
        IO.execute {
            store.remove(item.id)
            main.post { db?.let { refresh(it) } }
        }
    }

    private fun saveOrder(ids: List<String>) {
        val store = db?.localItemStore ?: return
        if (ids == local.map { it.id }) return
        val byId = local.associateBy { it.id }
        local = ids.mapIndexedNotNull { i, id -> byId[id]?.copy(position = i) }
        IO.execute {
            store.reorder(ids)
            main.post { db?.let { refresh(it) } }
        }
    }

    private fun setReorderMode(on: Boolean) {
        reorderMode = on
        binding.homeReorderDone.visibility = if (on) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    /** 추가(null) 또는 편집 대화상자. */
    private fun showEditor(existing: LocalItem?) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val nameInput = EditText(context).apply {
            hint = context.getString(R.string.home_name_hint)
            setSingleLine()
            setText(existing?.title.orEmpty())
        }
        val urlInput = EditText(context).apply {
            hint = context.getString(R.string.home_url_hint)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(existing?.url.orEmpty())
        }
        val form = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(nameInput)
            addView(urlInput)
        }
        AlertDialog.Builder(context)
            .setTitle(if (existing == null) R.string.home_add_title else R.string.home_edit_title)
            .setView(form)
            .setPositiveButton(R.string.home_save) { _, _ ->
                save(existing, nameInput.text.toString(), urlInput.text.toString())
            }
            .setNegativeButton(R.string.home_cancel, null)
            .show()
    }

    private fun save(existing: LocalItem?, name: String, address: String) {
        if (existing == null) {
            addItem(name, address).exceptionOrNull()?.let { toastFor(it) }
            return
        }
        val url = HomeRules.normalizeInput(address) ?: run { toast(R.string.home_url_invalid); return }
        when (val c = HomeRules.check(local, name, url, excludeId = existing.id)) {
            HomeRules.Check.Ok -> Unit
            is HomeRules.Check.Duplicate -> { toastFor(DuplicateItemException(c.existing)); return }
            HomeRules.Check.InvalidUrl -> { toast(R.string.home_url_invalid); return }
            HomeRules.Check.TooLong -> { toast(R.string.home_too_long); return }
            HomeRules.Check.Full -> return
        }
        val store = db?.localItemStore ?: return
        val title = HomeRules.titleOrHost(name, url)
        IO.execute {
            store.update(existing.id, title, url)
            main.post { db?.let { refresh(it) } }
        }
    }

    private fun toastFor(e: Throwable) {
        when {
            e is DuplicateItemException -> Toast.makeText(
                context,
                context.getString(R.string.home_duplicate, e.existing.title),
                Toast.LENGTH_SHORT
            ).show()
            e.message == "full" -> toast(R.string.home_full)
            e.message == "too long" -> toast(R.string.home_too_long)
            else -> toast(R.string.home_url_invalid)
        }
    }

    private fun toast(res: Int) = Toast.makeText(context, res, Toast.LENGTH_SHORT).show()

    // ---- 어댑터 ----

    private inner class ShortcutAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val items = ArrayList<LocalItem>()
        private val auto = ArrayList<BrowserDb.Entry>()

        val localCount get() = items.size
        val autoCount get() = auto.size

        fun autoList(): List<BrowserDb.Entry> = ArrayList(auto)

        fun localIds(): List<String> = items.map { it.id }

        fun submit(newItems: List<LocalItem>, newAuto: List<BrowserDb.Entry>) {
            items.clear(); items.addAll(newItems)
            auto.clear(); auto.addAll(newAuto)
            notifyDataSetChanged()
        }

        fun moveLocal(from: Int, to: Int) {
            items.add(to, items.removeAt(from))
            notifyItemMoved(from, to)
        }

        override fun getItemViewType(position: Int) =
            if (HomeLayout.kind(position, items.size, auto.size) == HomeLayout.Kind.HEADER) TYPE_HEADER else TYPE_TILE

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HEADER) {
                HeaderHolder(ItemHomeHeaderBinding.inflate(inflater, parent, false))
            } else {
                Holder(ItemShortcutBinding.inflate(inflater, parent, false))
            }
        }

        override fun onBindViewHolder(vh: RecyclerView.ViewHolder, position: Int) {
            val holder = vh as? Holder ?: return
            when (HomeLayout.kind(position, items.size, auto.size)) {
                HomeLayout.Kind.LOCAL -> bindLocal(holder, items[position])
                HomeLayout.Kind.ADD -> bindAddTile(holder)
                HomeLayout.Kind.HEADER -> Unit
                HomeLayout.Kind.AUTO -> bindAuto(holder, auto[HomeLayout.autoIndex(position, items.size, auto.size)])
            }
        }

        private fun bindLocal(holder: Holder, item: LocalItem) {
            val label = item.title.ifBlank { HomeRules.hostOf(item.url) }
            bindCommon(holder, label, item.url, auto = false)
            holder.itemView.setOnClickListener { if (!reorderMode) onShortcutClick?.invoke(item.url) }
            if (reorderMode) {
                // 길게 누르기는 끌기에 양보한다.
                holder.itemView.setOnLongClickListener(null)
                holder.itemView.isLongClickable = false
            } else {
                holder.itemView.setOnLongClickListener { showItemOptions(item); true }
            }
        }

        private fun bindAuto(holder: Holder, entry: BrowserDb.Entry) {
            val label = UrlUtils.forDisplay(entry.url).substringBefore('/')
            bindCommon(holder, label, entry.url, auto = true)
            holder.itemView.setOnClickListener { if (!reorderMode) onShortcutClick?.invoke(entry.url) }
            holder.itemView.setOnLongClickListener {
                if (!reorderMode) onShortcutLongClick?.invoke(entry, false)
                true
            }
        }

        private fun bindCommon(holder: Holder, label: String, url: String, auto: Boolean) {
            holder.binding.shortcutInitial.text = HomeRules.initial(label)
            holder.binding.shortcutLabel.text = label
            styleTile(holder, auto)
            bindIcon(holder, HomeRules.hostOf(url))
        }

        /** 캐시에 있으면 바로, 없으면 작업 스레드에서 읽는다. 재활용된 뷰는 host로 확인. */
        private fun bindIcon(holder: Holder, host: String) {
            holder.host = host
            val cached = FaviconStore.cached(host)
            showIcon(holder, cached)
            if (cached != null || host.isEmpty()) return
            FaviconStore.iconAsync(context, host, iconTargetPx) { bitmap ->
                if (bitmap != null && holder.host == host) showIcon(holder, bitmap)
            }
        }

        private fun showIcon(holder: Holder, bitmap: Bitmap?) {
            if (bitmap == null) {
                holder.binding.shortcutIcon.setImageDrawable(null)
                holder.binding.shortcutIcon.visibility = View.GONE
                holder.binding.shortcutInitial.visibility = View.VISIBLE
            } else {
                androidx.core.widget.ImageViewCompat.setImageTintList(holder.binding.shortcutIcon, null)
                holder.binding.shortcutIcon.setImageBitmap(bitmap)
                holder.binding.shortcutIcon.visibility = View.VISIBLE
                holder.binding.shortcutInitial.visibility = View.INVISIBLE
            }
        }

        /** 자동 항목은 채움 대신 테두리 원, 이름은 보조 글자색. 색은 모두 테마 속성. */
        private fun styleTile(holder: Holder, auto: Boolean) {
            val v = holder.itemView
            val onSurface = MaterialColors.getColor(v, com.google.android.material.R.attr.colorOnSurface)
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (auto) {
                    setColor(Color.TRANSPARENT)
                    setStroke(
                        (1.5f * resources.displayMetrics.density).toInt(),
                        MaterialColors.getColor(v, com.google.android.material.R.attr.colorOutlineVariant)
                    )
                } else {
                    // 명세 4.3: 강조색은 선택·진행·스위치·주요 버튼에만. 타일 바탕은 중립색.
                    setColor(MaterialColors.getColor(v, com.google.android.material.R.attr.colorSurfaceContainerHigh))
                }
            }
            holder.binding.shortcutInitial.background = circle
            holder.binding.shortcutIcon.background = circle.constantState?.newDrawable()?.mutate()
            holder.binding.shortcutInitial.setTextColor(
                onSurface
            )
            if (auto) {
                val tv = TypedValue()
                themeContext.theme.resolveAttribute(android.R.attr.textColorSecondary, tv, true)
                ContextCompat.getColorStateList(themeContext, tv.resourceId)?.let {
                    holder.binding.shortcutLabel.setTextColor(it)
                }
            } else {
                holder.binding.shortcutLabel.setTextColor(onSurface)
            }
        }

        private fun bindAddTile(holder: Holder) {
            holder.host = null
            styleTile(holder, false)
            showIcon(holder, null)
            // 추가 타일: 글자 "+" 대신 다른 화면과 같은 아이콘
            holder.binding.shortcutInitial.text = ""
            holder.binding.shortcutInitial.visibility = View.INVISIBLE
            holder.binding.shortcutIcon.setImageResource(R.drawable.ic_add)
            androidx.core.widget.ImageViewCompat.setImageTintList(
                holder.binding.shortcutIcon,
                android.content.res.ColorStateList.valueOf(
                    MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant)
                )
            )
            holder.binding.shortcutIcon.visibility = View.VISIBLE
            holder.binding.shortcutLabel.text = context.getString(R.string.home_add_tile)
            holder.itemView.setOnClickListener { if (!reorderMode) showEditor(null) }
            holder.itemView.setOnLongClickListener(null)
            holder.itemView.isLongClickable = false
        }

        override fun getItemCount() = HomeLayout.count(items.size, auto.size)
    }

    private class HeaderHolder(binding: ItemHomeHeaderBinding) : RecyclerView.ViewHolder(binding.root)

    private class Holder(val binding: ItemShortcutBinding) : RecyclerView.ViewHolder(binding.root) {
        var host: String? = null
    }

    companion object {
        /** `item_shortcut.xml` 칸 크기. 탭 스트립도 같은 크기로 파비콘 캐시를 공유한다. */
        const val ICON_DP = 48
        private const val TYPE_TILE = 0
        private const val TYPE_HEADER = 1

        private val IO = Executors.newSingleThreadExecutor { r ->
            Thread(r, "home-io").apply { isDaemon = true }
        }
    }
}

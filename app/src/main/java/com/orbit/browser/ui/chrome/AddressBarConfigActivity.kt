package com.orbit.browser.ui.chrome

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command
import com.orbit.browser.data.Prefs
import com.orbit.browser.ui.bottombar.CommandUi

/** 주소창 줄 버튼 구성 (W16): 하단바 구성과 같은 방식. 눌러서 추가·삭제, 끌어서 순서, 기본값 복원. 바꾸면 바로 저장. */
class AddressBarConfigActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var model: AddressBarModel
    private lateinit var current: Adapter
    private lateinit var available: Adapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        model = AddressBarModel(prefs.addressBarItems)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = MaterialToolbar(this).apply {
            setTitle(R.string.address_bar_config)
            setNavigationIcon(R.drawable.ic_back)
            setNavigationOnClickListener { finish() }
        }
        root.addView(bar)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), 0, px(16), px(16)) }
        fun label(res: Int) = TextView(this).apply {
            setText(res); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setPadding(0, px(16), 0, px(8))
        }
        body.addView(TextView(this).apply { setText(R.string.address_bar_config_desc); setPadding(0, px(8), 0, 0) })
        body.addView(label(R.string.address_bar_current))
        current = Adapter(model.items) { pos ->
            if (model.removeAt(pos)) changed()
        }
        val currentList = RecyclerView(this).apply { layoutManager = LinearLayoutManager(this@AddressBarConfigActivity); adapter = current; itemAnimator = null; isNestedScrollingEnabled = false }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(r: RecyclerView, v: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean {
                model.move(v.bindingAdapterPosition, t.bindingAdapterPosition)
                current.notifyItemMoved(v.bindingAdapterPosition, t.bindingAdapterPosition)
                return true
            }
            override fun onSwiped(v: RecyclerView.ViewHolder, d: Int) {}
            override fun clearView(r: RecyclerView, v: RecyclerView.ViewHolder) { super.clearView(r, v); save() }
        }).attachToRecyclerView(currentList)
        body.addView(currentList)
        body.addView(MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            setText(R.string.bar_config_reset)
            setOnClickListener { model.reset(); changed() }
        })
        body.addView(label(R.string.address_bar_available))
        val avail = model.available().toMutableList()
        available = Adapter(avail) { pos ->
            val id = avail.getOrNull(pos) ?: return@Adapter
            if (!model.add(id)) {
                Toast.makeText(this, getString(R.string.address_bar_full, AddressBarModel.MAX), Toast.LENGTH_SHORT).show(); return@Adapter
            }
            changed()
        }
        body.addView(RecyclerView(this).apply { layoutManager = LinearLayoutManager(this@AddressBarConfigActivity); adapter = available; itemAnimator = null; isNestedScrollingEnabled = false })
        root.addView(androidx.core.widget.NestedScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val s = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(s.left, s.top, s.right, s.bottom); insets
        }
    }

    private fun changed() {
        save()
        current.notifyDataSetChanged()
        (available.items as MutableList<String>).apply { clear(); addAll(model.available()) }
        available.notifyDataSetChanged()
    }

    private fun save() { if (AddressBarModel.isValid(model.items)) prefs.addressBarItems = model.items.toList() }

    private fun labelOf(id: String): String = when (id) {
        AddressBarModel.URL -> getString(R.string.address_bar_url)
        AddressBarModel.SHIELD -> getString(R.string.address_bar_shield)
        AddressBarModel.BOOKMARK -> getString(R.string.address_bar_bookmark)
        AddressBarModel.PROTECT -> getString(R.string.protect_title)
        else -> Command.fromId(id)?.let { getString(CommandUi.label(it)) } ?: id
    }

    private fun iconOf(id: String): Int = when (id) {
        AddressBarModel.URL -> R.drawable.ic_edit_square
        AddressBarModel.SHIELD -> R.drawable.ic_shield
        AddressBarModel.BOOKMARK -> R.drawable.ic_bookmark
        AddressBarModel.PROTECT -> R.drawable.ic_protect
        else -> Command.fromId(id)?.let { CommandUi.icon(this, it) } ?: 0
    }

    private inner class Adapter(val items: List<String>, private val onTap: (Int) -> Unit) : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.bar_item_icon)
            val label: TextView = v.findViewById(R.id.bar_item_label)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) =
            VH(LayoutInflater.from(p.context).inflate(R.layout.bottombar_config_item, p, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val id = items[pos]
            h.label.text = labelOf(id)
            val ic = iconOf(id)
            if (ic != 0) h.icon.setImageResource(ic) else h.icon.setImageDrawable(null)
            h.itemView.alpha = if (id == AddressBarModel.URL && items === model.items) 0.6f else 1f
            h.itemView.setOnClickListener { val p = h.bindingAdapterPosition; if (p >= 0) onTap(p) }
        }
    }
}

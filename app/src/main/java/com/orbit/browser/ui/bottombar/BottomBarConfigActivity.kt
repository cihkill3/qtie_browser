package com.orbit.browser.ui.bottombar

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command
import com.orbit.browser.data.Prefs

/**
 * Bottom bar config screen (spec 5.6): shows available commands and the main/sub rows,
 * tap to add/remove, drag to reorder, restore defaults. The main row cannot be saved empty.
 * Must be registered in AndroidManifest by INTEG.
 */
class BottomBarConfigActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var model: BottomBarModel
    private lateinit var mainAdapter: RowAdapter
    private lateinit var subAdapter: RowAdapter
    private lateinit var availableAdapter: RowAdapter
    private var targetSub = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_bottombar_config)
        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
            .setNavigationOnClickListener { finish() }
        prefs = Prefs(this)
        model = BottomBarModel(
            BottomBarModel.parse(prefs.bottomMainActions),
            BottomBarModel.parse(prefs.bottomSubActions),
        )

        mainAdapter = RowAdapter(model.main, removable = true) { pos -> model.removeAt(pos, false); refresh() }
        subAdapter = RowAdapter(model.sub, removable = true) { pos -> model.removeAt(pos, true); refresh() }
        availableAdapter = RowAdapter(model.available(), removable = false) { pos -> addToTarget(model.available()[pos]) }

        setupList(R.id.bar_main_list, mainAdapter, sub = false, reorderable = true)
        setupList(R.id.bar_sub_list, subAdapter, sub = true, reorderable = true)
        setupList(R.id.bar_available_list, availableAdapter, sub = false, reorderable = false)

        findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(R.id.bar_target)
            .addOnButtonCheckedListener { _, id, checked ->
                if (checked) targetSub = id == R.id.bar_target_sub
            }
        findViewById<View>(R.id.bar_reset).setOnClickListener { model.reset(); refresh() }
        findViewById<View>(R.id.bar_save).setOnClickListener { save() }
    }

    private fun setupList(id: Int, adapter: RowAdapter, sub: Boolean, reorderable: Boolean) {
        val rv = findViewById<RecyclerView>(id)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter
        rv.itemAnimator = null
        if (reorderable) {
            val cb = object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
                override fun onMove(r: RecyclerView, v: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean {
                    val from = v.bindingAdapterPosition
                    val to = t.bindingAdapterPosition
                    model.move(from, to, sub)
                    adapter.notifyItemMoved(from, to)
                    return true
                }
                override fun onSwiped(v: RecyclerView.ViewHolder, direction: Int) {}
            }
            ItemTouchHelper(cb).attachToRecyclerView(rv)
        }
    }

    private fun addToTarget(c: Command) {
        if (!model.add(c, targetSub)) {
            if (model.row(targetSub).size >= Command.MAX_PER_ROW) {
                Toast.makeText(this, getString(R.string.bar_config_row_full, Command.MAX_PER_ROW), Toast.LENGTH_SHORT).show()
            }
            return
        }
        refresh()
    }

    private fun refresh() {
        mainAdapter.notifyDataSetChanged()
        subAdapter.notifyDataSetChanged()
    }

    private fun save() {
        if (!model.canSave()) {
            Toast.makeText(this, R.string.bar_config_main_empty, Toast.LENGTH_SHORT).show()
            return
        }
        prefs.bottomMainActions = model.main.map { it.id }
        prefs.bottomSubActions = model.sub.map { it.id }
        Toast.makeText(this, R.string.bar_config_saved, Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    /** [items] is the live list owned by the model, so edits show after notify. */
    private class RowAdapter(
        private val items: List<Command>,
        private val removable: Boolean,
        private val onTap: (Int) -> Unit,
    ) : RecyclerView.Adapter<RowAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.bar_item_icon)
            val label: TextView = v.findViewById(R.id.bar_item_label)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.bottombar_config_item, parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val c = items[position]
            val ctx = h.itemView.context
            val name = ctx.getString(CommandUi.label(c))
            h.icon.setImageResource(CommandUi.icon(ctx, c))
            h.label.text = name
            h.itemView.contentDescription =
                if (removable) ctx.getString(R.string.bar_config_remove_desc, name) else name
            h.itemView.setOnClickListener {
                val p = h.bindingAdapterPosition
                if (p != RecyclerView.NO_POSITION) onTap(p)
            }
        }
    }
}

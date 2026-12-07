package com.orbit.browser.ui.gesture

import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command
import com.orbit.browser.data.Prefs
import com.orbit.browser.databinding.ActivityGestureSettingsBinding
import com.orbit.browser.ui.bottombar.CommandUi

/** 스와이프·파이 컨트롤·제스처 설정. 바꾸는 즉시 Prefs에 저장한다. */
class GestureSettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivityGestureSettingsBinding
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGestureSettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        b.toolbar.setNavigationOnClickListener { finish() }

        b.swSwipe.isChecked = prefs.swipeTabs
        b.swPie.isChecked = prefs.pieControl
        b.swGesture.isChecked = prefs.gestures
        b.swVisible.isChecked = prefs.gestureVisible
        b.swHaptics.isChecked = prefs.gestureHaptics
        b.swSwipe.setOnCheckedChangeListener { _, v -> prefs.swipeTabs = v }
        b.swPie.setOnCheckedChangeListener { _, v -> prefs.pieControl = v }
        b.swGesture.setOnCheckedChangeListener { _, v -> prefs.gestures = v }
        b.swVisible.setOnCheckedChangeListener { _, v -> prefs.gestureVisible = v }
        b.swHaptics.setOnCheckedChangeListener { v, on ->
            prefs.gestureHaptics = on
            if (on) Haptics.confirm(v, true)   // 켜는 순간 한 번 울려 느낌을 알려 준다
        }

        setupGestureStart()
        setupPieZone()
        b.btnPieAdd.setOnClickListener {
            val cur = prefs.pieActions
            if (cur.size >= MAX_SLOTS) { toast(R.string.gesture_max_slots); return@setOnClickListener }
            pickCommand { prefs.pieActions = cur + it.id; renderPie() }
        }
        b.btnGestureAdd.setOnClickListener { askPattern() }
        b.btnGestureReset.setOnClickListener { prefs.gestureMap = Prefs.DEFAULT_GESTURES; renderGestures() }
        renderPie()
        renderGestures()
    }

    /** 그리기 제스처 시작 방식과 탭하고 바로 스와이프 감도(D-30). */
    private fun setupGestureStart() {
        val starts = arrayOf(getString(R.string.gesture_start_tapdrag), getString(R.string.gesture_start_edge))
        val sens = arrayOf(getString(R.string.gesture_sens_0), getString(R.string.gesture_sens_1), getString(R.string.gesture_sens_2))
        fun render() {
            b.gestureStartRow.text = getString(R.string.gesture_start_title) + "\n" + starts[prefs.gestureStart] + "\n" + getString(R.string.gesture_start_hint)
            b.gestureSensRow.text = getString(R.string.gesture_sens_title) + "\n" + sens[prefs.gestureSens]
            b.gestureSensRow.isEnabled = prefs.gestureStart == 0
            b.gestureSensRow.alpha = if (prefs.gestureStart == 0) 1f else 0.5f
        }
        render()
        b.gestureStartRow.setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.gesture_start_title)
                .setSingleChoiceItems(starts, prefs.gestureStart) { d, i -> prefs.gestureStart = i; render(); d.dismiss() }
                .setNegativeButton(R.string.gesture_cancel, null).show()
        }
        b.gestureSensRow.setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.gesture_sens_title)
                .setSingleChoiceItems(sens, prefs.gestureSens) { d, i -> prefs.gestureSens = i; render(); d.dismiss() }
                .setNegativeButton(R.string.gesture_cancel, null).show()
        }
    }

    /** 파이 시작 구간: 켜기/끄기, 높이 범위(25~75%), 가장자리 폭, 구간 표시. 바꾸는 즉시 저장한다. */
    private fun setupPieZone() {
        b.swPieRight.isChecked = prefs.pieRight
        b.swPieLeft.isChecked = prefs.pieLeft
        b.swPieZoneVisible.isChecked = prefs.pieZoneVisible
        b.swPieRight.setOnCheckedChangeListener { _, v -> prefs.pieRight = v }
        b.swPieLeft.setOnCheckedChangeListener { _, v -> prefs.pieLeft = v }
        b.swPieZoneVisible.setOnCheckedChangeListener { _, v -> prefs.pieZoneVisible = v }
        b.pieZoneSlider.setMinSeparationValue(PieZone.ZONE_GAP.toFloat())
        b.pieZoneSlider.values = listOf(prefs.pieZoneStart.toFloat(), prefs.pieZoneEnd.toFloat())
        b.pieEdgeSlider.value = prefs.pieEdgeDp.toFloat()
        fun labels() {
            b.pieZoneLabel.text = getString(R.string.pie_zone_label, prefs.pieZoneStart, prefs.pieZoneEnd)
            b.pieEdgeLabel.text = getString(R.string.pie_edge_label, prefs.pieEdgeDp)
        }
        labels()
        b.pieZoneSlider.addOnChangeListener { s, _, fromUser ->
            if (!fromUser) return@addOnChangeListener
            prefs.pieZoneStart = s.values[0].toInt(); prefs.pieZoneEnd = s.values[1].toInt(); labels()
        }
        b.pieEdgeSlider.addOnChangeListener { _, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            prefs.pieEdgeDp = v.toInt(); labels()
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    private fun name(id: String): String =
        Command.fromId(id)?.let { getString(CommandUi.label(it)) } ?: id

    private fun pickCommand(onPick: (Command) -> Unit) {
        val all = Command.entries.filter { it != Command.SWITCH_BAR_ROW }
        AlertDialog.Builder(this)
            .setTitle(R.string.gesture_pick_command)
            .setAdapter(object : android.widget.ArrayAdapter<Command>(this, 0, all) {
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    val c = all[position]
                    // 줄이 clickable이면 눌림을 줄이 먹어 ListView의 항목 선택(onPick)이 오지 않는다.
                    return row(getString(CommandUi.label(c)), c.id).apply { isClickable = false; setPadding((20 * resources.displayMetrics.density).toInt(), 0, (20 * resources.displayMetrics.density).toInt(), 0) }
                }
            }) { _, i -> onPick(all[i]) }
            .setNegativeButton(R.string.gesture_cancel, null)
            .show()
    }

    private fun renderPie() {
        val list = prefs.pieActions
        b.pieList.removeAllViews()
        list.forEachIndexed { i, id ->
            val row = row(name(id), id)
            row.addView(iconBtn(R.drawable.ic_keyboard_arrow_up, R.string.gesture_move_up, i > 0) {
                val m = list.toMutableList(); m.add(i - 1, m.removeAt(i)); prefs.pieActions = m; renderPie()
            })
            row.addView(iconBtn(R.drawable.ic_keyboard_arrow_down, R.string.gesture_move_down, i < list.size - 1) {
                val m = list.toMutableList(); m.add(i + 1, m.removeAt(i)); prefs.pieActions = m; renderPie()
            })
            row.addView(iconBtn(R.drawable.ic_close, R.string.gesture_delete, true) {
                if (list.size <= 1) { toast(R.string.gesture_keep_one); return@iconBtn }
                prefs.pieActions = list.filterIndexed { j, _ -> j != i }; renderPie()
            })
            b.pieList.addView(row)
        }
    }

    private fun renderGestures() {
        val map = prefs.gestureMap
        b.gestureList.removeAllViews()
        for ((g, id) in map) {
            val row = row("${arrows(g)}  ${name(id)}", id)
            row.setOnClickListener { pickCommand { c -> prefs.gestureMap = LinkedHashMap(map).also { m -> m[g] = c.id }; renderGestures() } }
            row.addView(iconBtn(R.drawable.ic_close, R.string.gesture_delete, true) {
                prefs.gestureMap = LinkedHashMap(map).also { m -> m.remove(g) }; renderGestures()
            })
            b.gestureList.addView(row)
        }
    }

    private fun askPattern() {
        val et = EditText(this).apply {
            hint = getString(R.string.gesture_enter_pattern)
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(3))
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(et, LinearLayout.LayoutParams(-1, -2)) }
        AlertDialog.Builder(this)
            .setTitle(R.string.gesture_add)
            .setView(box)
            .setPositiveButton(R.string.gesture_ok) { _, _ ->
                val g = et.text.toString().trim().uppercase()
                if (!GestureLogic.isValidGesture(g)) { toast(R.string.gesture_invalid); return@setPositiveButton }
                pickCommand { c -> prefs.gestureMap = LinkedHashMap(prefs.gestureMap).also { m -> m[g] = c.id }; renderGestures() }
            }
            .setNegativeButton(R.string.gesture_cancel, null)
            .show()
    }

    /** "DR" -> "↓→" */
    private fun arrows(g: String): String = g.map {
        when (it) { 'U' -> '↑'; 'D' -> '↓'; 'L' -> '←'; 'R' -> '→'; else -> it }
    }.joinToString("")

    private fun row(text: String, commandId: String? = null): LinearLayout {
        val dp = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * dp).toInt()
            isClickable = true
            Command.fromId(commandId ?: "")?.let { cmd ->
                addView(android.widget.ImageView(context).apply {
                    setImageResource(CommandUi.icon(context, cmd))
                    imageTintList = android.content.res.ColorStateList.valueOf(
                        com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface),
                    )
                }, LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()).apply { marginEnd = (16 * dp).toInt() })
            }
            addView(TextView(context).apply {
                this.text = text
                textSize = 16f
                setTextColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun iconBtn(icon: Int, desc: Int, enabled: Boolean, onClick: () -> Unit): View {
        val size = (48 * resources.displayMetrics.density).toInt()
        return ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = getString(desc)
            setBackgroundResource(android.R.color.transparent)
            imageTintList = android.content.res.ColorStateList.valueOf(
                com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant),
            )
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.3f
            layoutParams = LinearLayout.LayoutParams(size, size)
            setOnClickListener { onClick() }
        }
    }

    private companion object { const val MAX_SLOTS = 8 }
}

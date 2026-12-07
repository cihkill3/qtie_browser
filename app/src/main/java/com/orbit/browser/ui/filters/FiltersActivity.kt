package com.orbit.browser.ui.filters

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.orbit.browser.R
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.adblock.FilterLists
import com.orbit.browser.adblock.ScriptletBridge
import com.orbit.browser.adblock.UpdateStatus
import com.orbit.browser.data.Prefs
import com.orbit.browser.databinding.ActivityFiltersBinding
import com.orbit.browser.databinding.ItemFilterBinding
import com.orbit.browser.databinding.ItemFilterHeaderBinding
import com.orbit.browser.databinding.ItemFilterCustomBinding

/** 필터 설정: 상태, 목록별 켜기/끄기, 사용자 목록 주소, 사용자 규칙 (명세 10.3, 10.4). */
class FiltersActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFiltersBinding
    private lateinit var prefs: Prefs
    private lateinit var service: AdblockService

    private val listener: (AdblockService.State) -> Unit = {
        runOnUiThread { renderStatus(); renderLists(); renderCustom() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFiltersBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = Prefs(this)
        service = AdblockService.get(this)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setTitle(R.string.filters_title)
        }
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.scriptletWarning.visibility = if (ScriptletBridge.supported) View.GONE else View.VISIBLE
        binding.updateNow.setOnClickListener {
            service.refresh()
            renderStatus()
        }

        binding.intervalSeek.progress = FilterUiLogic.progressFromHours(service.updateIntervalHours)
        renderInterval(service.updateIntervalHours)
        binding.intervalSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                renderInterval(FilterUiLogic.hoursFromProgress(p))
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {
                service.updateIntervalHours = FilterUiLogic.hoursFromProgress(s.progress)
            }
        })

        binding.urlAdd.setOnClickListener { addUrl() }
        binding.rulesEdit.setOnClickListener { editRules() }

        renderStatus()
        renderLists()
        renderCustom()
    }

    override fun onStart() {
        super.onStart()
        service.addListener(listener)
        renderStatus()
    }

    override fun onStop() {
        service.removeListener(listener)
        super.onStop()
    }

    private fun renderInterval(h: Int) {
        binding.intervalText.text = getString(R.string.filters_interval, h)
    }

    private fun renderStatus() {
        val status = service.updateStatus
        val label = getString(
            when (status) {
                UpdateStatus.NOT_READY -> R.string.filters_status_not_ready
                UpdateStatus.UPDATING -> R.string.filters_status_updating
                UpdateStatus.READY -> R.string.filters_status_ready
                UpdateStatus.STALE -> R.string.filters_status_stale
                UpdateStatus.ERROR -> R.string.filters_status_error
            }
        )
        binding.statusText.text = getString(R.string.filters_status_label, label)
        val ago = FilterUiLogic.ago(service.lastSuccessMs, System.currentTimeMillis())
        val agoText = when (ago?.second) {
            null -> getString(R.string.filters_never)
            0 -> getString(R.string.filters_ago_now)
            1 -> getString(R.string.filters_ago_min, ago.first)
            2 -> getString(R.string.filters_ago_hour, ago.first)
            else -> getString(R.string.filters_ago_day, ago.first)
        }
        binding.lastSuccessText.text = getString(R.string.filters_last_success, agoText)
        binding.updateNow.isEnabled = status != UpdateStatus.UPDATING
    }

    private fun renderLists() {
        val counts = service.ruleCounts
        val enabled = prefs.enabledLists
        val box = binding.listContainer
        box.removeAllViews()
        var lastGroup: String? = null
        for (f in FilterLists.ordered) {
            // 출처가 바뀌면 머리글 (W10)
            val g = FilterLists.group(f)
            if (g != lastGroup) {
                val h = ItemFilterHeaderBinding.inflate(LayoutInflater.from(this), box, false)
                h.filterGroup.text = g
                box.addView(h.root)
                lastGroup = g
            }
            val row = ItemFilterBinding.inflate(LayoutInflater.from(this), box, false)
            row.filterTitle.text = FilterLists.displayName(this, f)
            val n = FilterUiLogic.formatCount(counts[f.id])
            row.filterMeta.text = if (f.license.isBlank())
                getString(R.string.filters_item_meta_nolicense, f.source, n)
            else getString(R.string.filters_item_meta, f.source, f.license, n)
            val note = FilterLists.noteRes(f.id)
            if (note != 0) { row.filterNote.setText(note); row.filterNote.visibility = android.view.View.VISIBLE }
            row.filterSwitch.isChecked = f.id in enabled
            row.filterSwitch.setOnCheckedChangeListener { _, on ->
                prefs.enabledLists = if (on) prefs.enabledLists + f.id else prefs.enabledLists - f.id
                // 새로 켠 목록은 내려받아야 하므로 갱신, 끄면 디스크 목록으로 재컴파일.
                if (on) service.refresh() else service.rebuild()
                renderStatus()
            }
            box.addView(row.root)
        }
    }

    private fun renderCustom() {
        val counts = service.ruleCounts
        val box = binding.customContainer
        box.removeAllViews()
        for (url in prefs.customFilterUrls.sorted()) {
            val row = ItemFilterCustomBinding.inflate(LayoutInflater.from(this), box, false)
            row.customUrl.text = url
            row.customMeta.text = getString(
                R.string.filters_custom_rules_count,
                FilterUiLogic.formatCount(counts[FilterUiLogic.customId(url)])
            )
            row.customRemove.setOnClickListener {
                prefs.customFilterUrls = prefs.customFilterUrls - url
                service.rebuild()
                renderCustom()
            }
            box.addView(row.root)
        }
    }

    private fun addUrl() {
        val raw = binding.urlInput.text?.toString().orEmpty().trim()
        val err = when (FilterUiLogic.checkUserUrl(raw)) {
            FilterUiLogic.UrlCheck.OK -> null
            FilterUiLogic.UrlCheck.NOT_HTTPS -> R.string.filters_err_https
            FilterUiLogic.UrlCheck.EXECUTABLE -> R.string.filters_err_exec
            else -> R.string.filters_err_invalid
        }
        if (err != null) {
            binding.urlLayout.error = getString(err)
            return
        }
        binding.urlLayout.error = null
        binding.urlInput.setText("")
        prefs.customFilterUrls = prefs.customFilterUrls + raw
        service.refresh()
        renderCustom()
        renderStatus()
    }

    private fun editRules() {
        val input = EditText(this).apply {
            setText(prefs.customRules)
            setHint(R.string.filters_rules_hint)
            minLines = 6
            gravity = Gravity.TOP
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.filters_rules_dialog_title)
            .setView(input)
            .setPositiveButton(R.string.filters_save) { _, _ ->
                prefs.customRules = input.text.toString()
                service.rebuild()
            }
            .setNegativeButton(R.string.filters_cancel, null)
            .show()
    }
}

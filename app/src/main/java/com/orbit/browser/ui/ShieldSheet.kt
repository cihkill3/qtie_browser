package com.orbit.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.orbit.browser.R
import com.orbit.browser.databinding.DialogShieldBinding

/**
 * Brave Browser tarzı Kalkan &amp; Koruma alt sayfası.
 */
class ShieldSheet(
    private val context: Context,
    private val host: String,
    private val blockedOnPage: Int,
    private val blockedTotal: Long,
    private val isProtectionActive: Boolean,
    /** 진단 (W12): 이 페이지에 주입되는 scriptlet 요약과 내 규칙 줄 수. */
    private val diagnostics: String?,
    /** 이 페이지에서 막은 요청 목록 (최근 것이 위). 차단 수 칸을 누르면 보인다 (W12). */
    private val blockedList: List<String> = emptyList(),
    /** 페이지 안 이동 새로 불러오기(명세 5.15). null이면 칸을 숨긴다(웹 페이지가 아닐 때). */
    private val spaReload: Boolean? = null,
    private val onToggleSpaReload: (on: Boolean) -> Unit = {},
    private val onToggleProtection: (active: Boolean) -> Unit
) {

    private fun showBlockedList() {
        val text = if (blockedList.isEmpty()) context.getString(R.string.shield_blocked_list_empty)
            else blockedList.joinToString("\n")
        val tv = android.widget.TextView(context).apply {
            this.text = text
            setTextIsSelectable(true)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.shield_blocked_list_title, host))
            .setView(android.widget.ScrollView(context).apply { addView(tv) })
            .setPositiveButton(R.string.crash_log_share) { _, _ ->
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, host + "\n" + text)
                context.startActivity(android.content.Intent.createChooser(send, null))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun show() {
        val dialog = BottomSheetDialog(context)
        val binding = DialogShieldBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        binding.shieldHost.text = host
        binding.shieldSettings.setOnClickListener {
            dialog.dismiss()
            context.startActivity(SettingsActivity.intent(context, SettingsActivity.SEC_PROTECT))
        }
        binding.shieldBlockedPageCount.text = blockedOnPage.toString()
        (binding.shieldBlockedPageCount.parent as android.view.View).setOnClickListener { showBlockedList() }
        binding.shieldBlockedTotalCount.text = String.format("%,d", blockedTotal)
        binding.shieldDiag.text = diagnostics.orEmpty()
        binding.shieldDiag.visibility = if (diagnostics.isNullOrEmpty()) android.view.View.GONE else android.view.View.VISIBLE

        fun applyState(active: Boolean) {
            binding.shieldSwitch.isChecked = active
            if (active) {
                binding.shieldStatusBadge.setText(R.string.shield_protection_active)
                binding.shieldStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.status_ok))
                binding.shieldToggleSub.setText(R.string.shield_toggle_sub_active)
                binding.shieldIcon.setImageResource(R.drawable.ic_shield)
                binding.shieldIcon.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(binding.shieldIcon, androidx.appcompat.R.attr.colorPrimary))
            } else {
                binding.shieldStatusBadge.setText(R.string.shield_protection_disabled)
                binding.shieldStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.status_warn))
                binding.shieldToggleSub.setText(R.string.shield_toggle_sub_disabled)
                binding.shieldIcon.setImageResource(R.drawable.ic_shield_off)
                binding.shieldIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.status_warn))
            }
        }

        applyState(isProtectionActive)

        binding.shieldSwitch.setOnCheckedChangeListener { _, isChecked ->
            applyState(isChecked)
            dialog.dismiss()
            onToggleProtection(isChecked)
        }

        if (spaReload != null) {
            binding.shieldSpaRow.visibility = android.view.View.VISIBLE
            binding.shieldSpaSwitch.isChecked = spaReload
            binding.shieldSpaSwitch.setOnCheckedChangeListener { _, on ->
                dialog.dismiss()
                onToggleSpaReload(on)
            }
        }

        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }
}

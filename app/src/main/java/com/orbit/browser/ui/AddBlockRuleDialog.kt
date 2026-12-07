package com.orbit.browser.ui

import android.content.Context
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.orbit.browser.R
import com.orbit.browser.browser.LongPressItems

/** 규칙 후보 3가지를 라디오로 고르고, 입력칸에서 고쳐 "내 규칙"에 넣는 대화상자 (W17, Q2). */
object AddBlockRuleDialog {

    fun show(context: Context, c: LongPressItems.RuleCandidates, onAdd: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_add_block_rule, null)
        val group = view.findViewById<RadioGroup>(R.id.rule_group)
        val edit = view.findViewById<EditText>(R.id.rule_edit)
        val element = view.findViewById<RadioButton>(R.id.rule_element)
        // 요소 숨기기는 선택자를 못 만들었으면 고를 수 없다
        element.isEnabled = c.element != null
        edit.setText(c.domain)
        group.setOnCheckedChangeListener { _, id ->
            val text = when (id) {
                R.id.rule_address -> c.address
                R.id.rule_element -> c.element
                else -> c.domain
            }
            if (text != null) { edit.setText(text); edit.setSelection(text.length) }
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.lp_rule_title)
            .setView(view)
            .setPositiveButton(R.string.lp_rule_add) { _, _ ->
                val rule = edit.text?.toString()?.trim().orEmpty()
                if (rule.isNotEmpty()) onAdd(rule)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}

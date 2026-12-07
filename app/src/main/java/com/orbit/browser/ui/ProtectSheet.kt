package com.orbit.browser.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.orbit.browser.R
import com.orbit.browser.data.Prefs
import com.orbit.browser.protect.ProtectController
import com.orbit.browser.protect.ProtectHosts
import com.orbit.browser.protect.ProtectProxy
import com.orbit.browser.protect.ProtectTest
import com.orbit.browser.protect.Upstream

/**
 * 보호 연결 시트 (W16): 끔/목록 사이트/모든 사이트, 이 사이트 넣기·빼기, 목록 편집(가져오기·내보내기),
 * 방식, 보안 DNS 서버, 상태, 연결 시험. 바꿀 때마다 바로 적용하고, 닫을 때 바뀌었으면 [onChanged].
 */
class ProtectSheet(
    private val context: Context,
    private val prefs: Prefs,
    /** 현재 페이지 호스트 (없으면 빈 문자열). */
    private val host: String,
    /** 연결 시험 기본 주소. */
    private val pageUrl: String,
    private val onChanged: () -> Unit,
) {
    private val dp = context.resources.displayMetrics.density
    private var changed = false
    private lateinit var status: TextView
    private lateinit var siteSwitch: MaterialSwitch
    private lateinit var listButton: MaterialButton
    private lateinit var methodButton: MaterialButton
    private lateinit var dnsButton: MaterialButton

    private val modes = listOf(
        ProtectProxy.Mode.AUTO to R.string.protect_mode_auto,
        ProtectProxy.Mode.DNS_ONLY to R.string.protect_mode_dns_only,
        ProtectProxy.Mode.SPLIT to R.string.protect_mode_split,
        ProtectProxy.Mode.TLSFRAG to R.string.protect_mode_tlsfrag,
        ProtectProxy.Mode.SPLIT_TLSFRAG to R.string.protect_mode_split_tlsfrag,
        ProtectProxy.Mode.UPSTREAM to R.string.protect_mode_upstream,
    )
    private val dnsNames = listOf("Google", "Cloudflare", "Quad9", "AdGuard")

    private fun px(v: Int) = (v * dp).toInt()

    fun show() {
        val dialog = BottomSheetDialog(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(16), px(20), px(24))
        }
        col.addView(TextView(context).apply {
            setText(R.string.protect_title)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_protect, 0, 0, 0)
            compoundDrawablePadding = px(10)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            gravity = Gravity.CENTER_VERTICAL
        })
        col.addView(TextView(context).apply {
            setText(R.string.protect_desc)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setPadding(0, px(4), 0, px(12))
        })

        val group = MaterialButtonToggleGroup(context).apply {
            isSingleSelection = true; isSelectionRequired = true
        }
        val scopeIds = listOf(R.string.protect_scope_off, R.string.protect_scope_sites, R.string.protect_scope_all).mapIndexed { i, res ->
            val b = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                id = View.generateViewId(); setText(res); tag = i
            }
            group.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            b.id
        }
        group.check(scopeIds[prefs.protectScope])
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val i = scopeIds.indexOf(id)
            if (i >= 0 && i != prefs.protectScope) { prefs.protectScope = i; apply() }
        }
        col.addView(group, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        siteSwitch = MaterialSwitch(context).apply {
            text = context.getString(R.string.protect_this_site, host)
            isChecked = host.isNotEmpty() && ProtectHosts.matches(host, prefs.protectHosts)
            visibility = if (host.isEmpty()) View.GONE else View.VISIBLE
            setOnCheckedChangeListener { _, on ->
                val cur = prefs.protectHosts
                val now = ProtectHosts.matches(host, cur)
                if (on == now) return@setOnCheckedChangeListener
                prefs.protectHosts = if (on) cur + (ProtectHosts.normalize(host) ?: host) else ProtectHosts.remove(host, cur)
                // 이 사이트를 켜면 끔 상태에서 목록 사이트로 바꾼다.
                if (on && prefs.protectScope == 0) { prefs.protectScope = 1; group.check(scopeIds[1]) }
                apply()
            }
        }
        col.addView(siteSwitch, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(56)).apply { topMargin = px(8) })

        listButton = rowButton { editList() }
        methodButton = rowButton { pickMethod() }
        dnsButton = rowButton { pickDns() }
        col.addView(listButton); col.addView(methodButton); col.addView(dnsButton)

        status = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, px(12), 0, px(4))
        }
        col.addView(status)
        val result = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextIsSelectable(true)
            visibility = View.GONE
        }
        col.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
            setText(R.string.protect_test)
            setOnClickListener { askTestUrl(result) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(4) })
        col.addView(result)

        refreshLabels()
        dialog.setContentView(ScrollView(context).apply { addView(col) })
        dialog.setOnDismissListener { if (changed) onChanged() }
        dialog.show()
    }

    private fun rowButton(onClick: () -> Unit) =
        MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            isAllCaps = false
            setPadding(0, 0, 0, 0)
            setOnClickListener { onClick() }
        }

    private fun apply() {
        changed = true
        ProtectController.applyPrefs(context, prefs) { refreshLabels() }
        refreshLabels()
    }

    private fun refreshLabels() {
        if (!::status.isInitialized) return
        val mode = ProtectProxy.Mode.valueOf(prefs.protectMode)
        listButton.text = context.getString(R.string.protect_list, prefs.protectHosts.size)
        methodButton.text = context.getString(R.string.protect_method) + ": " +
            context.getString(modes.first { it.first == mode }.second) +
            (if (mode == ProtectProxy.Mode.UPSTREAM) " (" + prefs.protectUpstream.substringAfter('@') + ")" else "")
        val dns = prefs.protectDoh
        dnsButton.text = context.getString(R.string.protect_dns) + ": " +
            (if (dns == "custom") prefs.protectDohUrl.ifEmpty { "Google" } else dnsNames[Prefs.PROTECT_DOH_KEYS.indexOf(dns).coerceIn(0, 3)])
        dnsButton.isEnabled = mode != ProtectProxy.Mode.UPSTREAM
        siteSwitch.isChecked = host.isNotEmpty() && ProtectHosts.matches(host, prefs.protectHosts)
        status.text = when {
            !ProtectController.supported -> context.getString(R.string.protect_status_unsupported)
            prefs.protectScope == 0 -> context.getString(R.string.protect_status_off)
            prefs.protectScope == 1 && prefs.protectHosts.isEmpty() -> context.getString(R.string.protect_status_no_sites)
            else -> context.getString(R.string.protect_status_on,
                context.getString(if (prefs.protectScope == 2) R.string.protect_scope_all else R.string.protect_scope_sites))
        }
    }

    private fun editList() {
        val edit = EditText(context).apply {
            setText(ProtectHosts.toText(prefs.protectHosts))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_URI
            minLines = 6; gravity = Gravity.TOP
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(8), px(20), 0)
            addView(TextView(context).apply { setText(R.string.protect_list_hint); textSize = 12f })
            addView(edit)
            val row = LinearLayout(context)
            row.addView(MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                setText(R.string.protect_list_paste)
                setOnClickListener {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    val t = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (t.isNotEmpty()) edit.append((if (edit.text.isNotEmpty()) "\n" else "") + t)
                }
            })
            row.addView(MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                setText(R.string.protect_list_export)
                setOnClickListener {
                    val text = ProtectHosts.toText(ProtectHosts.parse(edit.text.toString()))
                    context.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                }
            })
            addView(row)
        }
        AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.protect_list, prefs.protectHosts.size))
            .setView(ScrollView(context).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val raw = edit.text.toString()
                val list = ProtectHosts.parse(raw)
                val bad = raw.split('\n', ',', ' ', '\t', ';').count { it.isNotBlank() && !it.trim().startsWith("#") && ProtectHosts.normalize(it) == null }
                prefs.protectHosts = list
                if (bad > 0) android.widget.Toast.makeText(context, context.getString(R.string.protect_list_invalid, bad), android.widget.Toast.LENGTH_LONG).show()
                apply()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickMethod() {
        val cur = modes.indexOfFirst { it.first.name == prefs.protectMode }
        AlertDialog.Builder(context)
            .setTitle(R.string.protect_method)
            .setSingleChoiceItems(modes.map { context.getString(it.second) }.toTypedArray(), cur) { d, i ->
                d.dismiss()
                val m = modes[i].first
                if (m == ProtectProxy.Mode.UPSTREAM) askUpstream() else { prefs.protectMode = m.name; apply() }
            }
            .show()
    }

    private fun askUpstream() {
        val e = EditText(context).apply {
            setText(prefs.protectUpstream); hint = context.getString(R.string.protect_upstream_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; isSingleLine = true
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.protect_mode_upstream)
            .setView(LinearLayout(context).apply { setPadding(px(20), px(8), px(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton(R.string.save) { _, _ ->
                val v = e.text.toString().trim()
                if (!Upstream.isValid(v)) {
                    android.widget.Toast.makeText(context, R.string.protect_upstream_invalid, android.widget.Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                prefs.protectUpstream = v; prefs.protectMode = ProtectProxy.Mode.UPSTREAM.name; apply()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickDns() {
        val items = dnsNames + context.getString(R.string.protect_dns_custom)
        AlertDialog.Builder(context)
            .setTitle(R.string.protect_dns)
            .setSingleChoiceItems(items.toTypedArray(), Prefs.PROTECT_DOH_KEYS.indexOf(prefs.protectDoh)) { d, i ->
                d.dismiss()
                if (i < 4) { prefs.protectDoh = Prefs.PROTECT_DOH_KEYS[i]; apply(); return@setSingleChoiceItems }
                val e = EditText(context).apply {
                    setText(prefs.protectDohUrl); hint = context.getString(R.string.protect_dns_custom_hint)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; isSingleLine = true
                }
                AlertDialog.Builder(context)
                    .setTitle(R.string.protect_dns_custom)
                    .setView(LinearLayout(context).apply { setPadding(px(20), px(8), px(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
                    .setPositiveButton(R.string.save) { _, _ ->
                        val v = e.text.toString().trim()
                        if (v.startsWith("https://") && v.length > 10) { prefs.protectDohUrl = v; prefs.protectDoh = "custom"; apply() }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .show()
    }

    private fun askTestUrl(out: TextView) {
        val e = EditText(context).apply {
            setText(pageUrl.takeIf { it.startsWith("http") } ?: ""); hint = context.getString(R.string.protect_test_url_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; isSingleLine = true
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.protect_test)
            .setView(LinearLayout(context).apply { setPadding(px(20), px(8), px(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton(R.string.ok) { _, _ ->
                var url = e.text.toString().trim()
                if (url.isEmpty()) return@setPositiveButton
                if (!url.startsWith("http")) url = "https://$url"
                runTest(url, out)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 일반 연결과 보호 연결을 비교한다. 보호 연결이 꺼져 있어도 지금 방식으로 잠깐 프록시를 띄워 시험한다. */
    private fun runTest(url: String, out: TextView) {
        out.visibility = View.VISIBLE
        out.text = context.getString(R.string.protect_test_running, url)
        val mode = ProtectProxy.Mode.valueOf(prefs.protectMode)
        val cfg = ProtectProxy.Config(mode, 0, prefs.protectDohEndpoint(), prefs.protectUpstream.takeIf { it.isNotEmpty() })
        Thread {
            val d = ProtectTest.direct(url)
            val running = ProtectController.proxyOrNull()?.takeIf { it.running }
            val p = running ?: ProtectProxy(cfg).also { it.start() }
            val q = ProtectTest.viaProxy(p, url)
            if (running == null) p.stop()
            fun fmt(r: ProtectTest.Result) =
                if (r.ok) context.getString(R.string.protect_test_ok) + " " + r.status else context.getString(R.string.protect_test_fail, r.status)
            out.post { out.text = context.getString(R.string.protect_test_result, fmt(d), d.ms.toInt(), fmt(q), q.ms.toInt()) }
        }.start()
    }
}

package com.orbit.browser.ui.find

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import com.orbit.browser.R

class FindBar(private val root: View) {
    private val input: EditText = root.findViewById(R.id.find_input)
    private val count: TextView = root.findViewById(R.id.find_count)
    private var web: WebView? = null
    private val defaultTextColor = input.currentTextColor
    private val search = Runnable { runSearch() }

    val isShowing: Boolean get() = root.visibility == View.VISIBLE
    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    init {
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                input.removeCallbacks(search)
                input.postDelayed(search, 150)
            }
        })
        input.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_SEARCH ||
                (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)
            ) {
                web?.findNext(true)
                true
            } else false
        }
        root.findViewById<View>(R.id.find_next).setOnClickListener { web?.findNext(true) }
        root.findViewById<View>(R.id.find_prev).setOnClickListener { web?.findNext(false) }
        root.findViewById<View>(R.id.find_close).setOnClickListener { hide() }
    }

    /** 탭이 바뀌면 다시 호출한다. 이전 WebView의 결과와 listener는 정리한다. */
    fun attach(web: WebView) {
        if (this.web === web) return
        this.web?.let { it.clearMatches(); it.setFindListener(null) }
        this.web = web
        web.setFindListener { active, total, _ -> showCount(active, total) }
        if (isShowing) runSearch()
    }

    fun show() {
        val was = isShowing
        root.visibility = View.VISIBLE
        input.requestFocus()
        input.selectAll()
        imm().showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        if (!was) onVisibilityChanged?.invoke(true)
    }

    fun hide() {
        if (!isShowing) return
        input.removeCallbacks(search)
        // 닫힌 탭의 WebView를 붙잡고 있지 않게 놓는다. 다시 열 때 attach가 새로 건다.
        web?.let { it.clearMatches(); it.setFindListener(null) }
        web = null
        imm().hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        root.visibility = View.GONE
        onVisibilityChanged?.invoke(false)
    }

    private fun imm() =
        root.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun runSearch() {
        val w = web ?: return
        val q = input.text.toString()
        if (q.isEmpty()) {
            w.clearMatches()
            count.text = ""
            setError(false)
        } else w.findAllAsync(q)
    }

    private fun showCount(active: Int, total: Int) {
        if (input.text.isEmpty()) { count.text = ""; setError(false); return }
        count.text = FindFormat.count(active, total)
        setError(total == 0)
    }

    private fun setError(err: Boolean) {
        input.setTextColor(
            if (err) MaterialColors.getColor(input, androidx.appcompat.R.attr.colorError)
            else defaultTextColor
        )
    }
}

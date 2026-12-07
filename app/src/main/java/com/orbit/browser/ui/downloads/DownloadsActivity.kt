package com.orbit.browser.ui.downloads

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.orbit.browser.R
import com.orbit.browser.browser.download.DownloadRecord
import com.orbit.browser.browser.download.DownloadStore
import com.orbit.browser.browser.download.Downloads
import com.orbit.browser.databinding.ActivityListBinding

/**
 * 다운로드 목록 (W20-2). 받는 중·완료·실패 항목을 최신순으로 보이고, 열기·공유·다시 시도·취소·지우기를 한다.
 * 다운로드 폴더(시스템 파일 화면)는 메뉴에서 연다.
 */
class DownloadsActivity : AppCompatActivity(), DownloadStore.Listener {

    private lateinit var binding: ActivityListBinding
    private lateinit var store: DownloadStore
    private lateinit var adapter: DownloadAdapter
    private val handler = Handler(Looper.getMainLooper())

    /** 받는 중인 것이 있으면 1초마다 시스템 다운로드의 진행을 읽는다. */
    private val tick = object : Runnable {
        override fun run() {
            Downloads.refreshAsync(this@DownloadsActivity)
            if (store.list().any { it.status == DownloadRecord.Status.RUNNING }) handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = Downloads.store(this)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setTitle(R.string.dl_title)
        }
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.emptyView.setText(R.string.dl_empty)

        adapter = DownloadAdapter(onClick = ::primary, onMenu = ::showMenu)
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        binding.list.itemAnimator = null   // 진행 갱신 때 줄이 깜빡이지 않게
    }

    override fun onResume() {
        super.onResume()
        store.addListener(this)
        reload()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        store.removeListener(this)
        handler.removeCallbacks(tick)
    }

    override fun onChanged() {
        reload()
        handler.removeCallbacks(tick)
        if (store.list().any { it.status == DownloadRecord.Status.RUNNING }) handler.postDelayed(tick, 1000)
    }

    private fun reload() {
        val list = store.list()
        adapter.submit(list)
        binding.emptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    /** 줄을 눌렀을 때: 완료는 열기, 실패·취소는 다시 시도(할 수 있으면), 그 밖에는 메뉴. */
    private fun primary(r: DownloadRecord, anchor: View) {
        when {
            r.status == DownloadRecord.Status.DONE -> open(r)
            r.retryable -> retry(r)
            else -> showMenu(r, anchor)
        }
    }

    private fun open(r: DownloadRecord) = report(Downloads.open(this, r))
    private fun share(r: DownloadRecord) = report(Downloads.share(this, r))

    private fun report(code: Int) {
        when (code) {
            1 -> toast(R.string.dl_missing)
            2 -> toast(R.string.dl_no_app)
        }
    }

    private fun retry(r: DownloadRecord) {
        if (!Downloads.retry(this, r)) toast(R.string.dl_retry_unavailable)
    }

    private fun showMenu(r: DownloadRecord, anchor: View) {
        PopupMenu(this, anchor).apply {
            when (r.status) {
                DownloadRecord.Status.DONE -> {
                    menu.add(0, ID_OPEN, 0, R.string.dl_open)
                    menu.add(0, ID_SHARE, 1, R.string.dl_share)
                    menu.add(0, ID_REMOVE, 2, R.string.dl_remove)
                    menu.add(0, ID_DELETE, 3, R.string.dl_delete)
                }
                DownloadRecord.Status.RUNNING -> menu.add(0, ID_CANCEL, 0, R.string.dl_cancel)
                else -> {
                    if (r.retryable) menu.add(0, ID_RETRY, 0, R.string.dl_retry)
                    menu.add(0, ID_REMOVE, 1, R.string.dl_remove)
                }
            }
            setOnMenuItemClickListener {
                // 메뉴가 떠 있는 동안 상태가 바뀌었을 수 있다: 지금 기록으로 다시 본다
                val cur = store.get(r.id) ?: return@setOnMenuItemClickListener true
                when (it.itemId) {
                    ID_OPEN -> open(cur)
                    ID_SHARE -> share(cur)
                    ID_RETRY -> retry(cur)
                    ID_CANCEL -> Downloads.cancel(this@DownloadsActivity, cur)
                    ID_REMOVE -> Downloads.remove(this@DownloadsActivity, cur, withFile = false)
                    ID_DELETE -> AlertDialog.Builder(this@DownloadsActivity)
                        .setMessage(getString(R.string.dl_delete_confirm, cur.name))
                        .setPositiveButton(R.string.dl_delete) { _, _ -> Downloads.remove(this@DownloadsActivity, cur, withFile = true) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                true
            }
            show()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, ID_FOLDER, 0, R.string.dl_open_folder).setIcon(R.drawable.ic_folder)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        menu.add(0, ID_CLEAR, 1, R.string.dl_clear).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        ID_FOLDER -> { if (!Downloads.openFolder(this)) toast(R.string.dl_no_app); true }
        ID_CLEAR -> {
            AlertDialog.Builder(this)
                .setMessage(R.string.dl_clear_confirm)
                .setPositiveButton(R.string.dl_clear) { _, _ -> store.clearFinished() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    companion object {
        private const val ID_OPEN = 1
        private const val ID_SHARE = 2
        private const val ID_RETRY = 3
        private const val ID_CANCEL = 4
        private const val ID_REMOVE = 5
        private const val ID_DELETE = 6
        private const val ID_FOLDER = 10
        private const val ID_CLEAR = 11
    }
}

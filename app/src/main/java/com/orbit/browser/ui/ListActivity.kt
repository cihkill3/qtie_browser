package com.orbit.browser.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.orbit.browser.R
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.databinding.ActivityListBinding
import com.orbit.browser.ui.bookmarks.BookmarkAdapter
import com.orbit.browser.ui.bookmarks.BookmarkLogic

/** 방문 기록과 북마크(폴더 포함). 선택한 주소는 호출한 화면에 결과로 돌려준다. */
class ListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListBinding
    private lateinit var db: BrowserDb
    /** 방문 기록 목록 (W5: 파비콘·날짜·시간). */
    private lateinit var adapter: com.orbit.browser.ui.history.HistoryAdapter
    private lateinit var bookmarkAdapter: BookmarkAdapter
    private var mode: String = MODE_HISTORY

    /** 현재 북마크 폴더. null이면 최상위. */
    private var folderId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = BrowserDb.get(this)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_HISTORY
        folderId = savedInstanceState?.getString(STATE_FOLDER)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setTitle(if (mode == MODE_BOOKMARKS) R.string.bookmarks else R.string.history)
        }
        binding.toolbar.setNavigationOnClickListener { goUpOrFinish() }

        binding.list.layoutManager = LinearLayoutManager(this)
        if (mode == MODE_BOOKMARKS) {
            setupBookmarks()
        } else {
            adapter = com.orbit.browser.ui.history.HistoryAdapter(onClick = { entry ->
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_URL, entry.url))
                finish()
            })
            binding.list.adapter = adapter
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goUpOrFinish()
        })

        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_FOLDER, folderId)
    }

    private fun goUpOrFinish() {
        val id = folderId
        if (mode == MODE_BOOKMARKS && id != null) {
            db.runIo({ db.bookmarkStore.get(id)?.parentId }) { parent ->
                folderId = parent
                reload()
            }
        } else finish()
    }

    // ------------------------------------------------------------------ bookmarks

    private fun setupBookmarks() {
        bookmarkAdapter = BookmarkAdapter(
            onClick = { n ->
                if (n.isFolder) {
                    folderId = n.id
                    reload()
                } else {
                    setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_URL, n.url))
                    finish()
                }
            },
            onMenu = { n, anchor -> showNodeMenu(n, anchor) },
        )
        binding.list.adapter = bookmarkAdapter

        // 길게 눌러 끌기. 폴더 행 가운데에 올리면 그 폴더 안으로, 가장자리면 순서 바꾸기.
        val touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            private var fingerY = 0f
            private var dropTarget: BookmarkNode? = null
            private var hlView: View? = null
            private var hlBackground: android.graphics.drawable.Drawable? = null

            private fun clearHighlight() {
                hlView?.background = hlBackground
                hlView = null
                hlBackground = null
            }

            private fun findInto(rv: RecyclerView, dragged: RecyclerView.ViewHolder): Pair<BookmarkNode, View>? {
                val me = bookmarkAdapter.current.getOrNull(dragged.bindingAdapterPosition) ?: return null
                for (i in 0 until rv.childCount) {
                    val v = rv.getChildAt(i)
                    if (v === dragged.itemView) continue
                    val pos = rv.getChildAdapterPosition(v)
                    val n = bookmarkAdapter.current.getOrNull(pos) ?: continue
                    if (!n.isFolder) continue
                    if (BookmarkLogic.dropZone(fingerY, v.top.toFloat(), v.height.toFloat()) != BookmarkLogic.DropZone.INTO) continue
                    if (!BookmarkLogic.canDropInto(bookmarkAdapter.current, me.id, n)) continue
                    return n to v
                }
                return null
            }

            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                // 폴더 가운데 위에서는 자리를 바꾸지 않고 넣기 후보로 둔다.
                if (findInto(rv, from) != null) return false
                return bookmarkAdapter.move(from.bindingAdapterPosition, to.bindingAdapterPosition)
            }

            override fun onChildDraw(
                c: android.graphics.Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
                dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean,
            ) {
                super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive)
                if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || !isCurrentlyActive) return
                // 끌던 행의 가운데를 손가락 위치로 본다.
                fingerY = vh.itemView.top + dY + vh.itemView.height / 2f
                val hit = findInto(rv, vh)
                if (hit?.second === hlView) return
                clearHighlight()
                dropTarget = hit?.first
                if (hit != null) {
                    hlView = hit.second
                    hlBackground = hit.second.background
                    hit.second.setBackgroundColor(
                        com.google.android.material.color.MaterialColors.getColor(
                            hit.second, com.google.android.material.R.attr.colorSecondaryContainer
                        )
                    )
                }
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                val target = dropTarget
                dropTarget = null
                clearHighlight()
                val dragged = bookmarkAdapter.current.getOrNull(vh.bindingAdapterPosition)
                if (target != null && dragged != null) {
                    db.runIo({
                        val ok = db.bookmarkStore.move(dragged.id, target.id, db.bookmarkStore.children(target.id).size)
                        ok
                    }) { ok ->
                        if (ok) Toast.makeText(this@ListActivity, getString(R.string.bookmark_moved_into, target.title), Toast.LENGTH_SHORT).show()
                        else Toast.makeText(this@ListActivity, R.string.bookmark_move_failed, Toast.LENGTH_SHORT).show()
                        reload()
                    }
                    return
                }
                val ids = bookmarkAdapter.current.map { it.id }
                val parent = folderId
                db.runIo { db.bookmarkStore.reorder(parent, ids) }
            }
        })
        touch.attachToRecyclerView(binding.list)
    }

    private fun showNodeMenu(n: BookmarkNode, anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.bookmark_rename)
            menu.add(0, 2, 1, R.string.bookmark_move)
            menu.add(0, 3, 2, R.string.bookmark_delete)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> askName(R.string.bookmark_rename, n.title) { name ->
                        db.runIo({ db.bookmarkStore.update(n.id, name, n.url) }) { reload() }
                    }
                    2 -> showMoveDialog(n)
                    3 -> confirmDelete(n)
                }
                true
            }
            show()
        }
    }

    private fun askName(titleRes: Int, initial: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setSelectAllOnFocus(true)
            setSingleLine()
            hint = getString(R.string.bookmark_folder_name)
        }
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) onOk(name)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(n: BookmarkNode) {
        val msg = if (n.isFolder) R.string.bookmark_delete_folder_confirm else R.string.bookmark_delete_confirm
        AlertDialog.Builder(this)
            .setMessage(getString(msg, n.title))
            .setPositiveButton(R.string.bookmark_delete) { _, _ ->
                db.runIo({ db.bookmarkStore.delete(n.id) }) { reload() }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showMoveDialog(n: BookmarkNode) {
        val root = getString(R.string.bookmark_root)
        db.runIo({ BookmarkLogic.moveTargets(db.bookmarkStore.all(), n.id, root) }) { targets ->
            // 그사이 화면이 닫혔으면 대화상자를 띄우지 않는다 (BadTokenException).
            if (isFinishing || isDestroyed) return@runIo
            if (targets.isEmpty()) {
                Toast.makeText(this, R.string.bookmark_no_targets, Toast.LENGTH_SHORT).show()
                return@runIo
            }
            val labels = targets.map { "    ".repeat(it.depth) + it.title }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle(R.string.bookmark_move)
                .setItems(labels) { _, which ->
                    val t = targets[which]
                    db.runIo({
                        // 맨 뒤로 보낸다. 순환이면 store가 false를 돌려준다.
                        db.bookmarkStore.move(n.id, t.id, db.bookmarkStore.children(t.id).size)
                    }) { ok ->
                        if (!ok) Toast.makeText(this, R.string.bookmark_move_failed, Toast.LENGTH_SHORT).show()
                        reload()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    // ------------------------------------------------------------------ common

    private class BookmarkView(val nodes: List<BookmarkNode>, val path: String)

    private fun reload() {
        if (mode == MODE_BOOKMARKS) {
            val parent = folderId
            val root = getString(R.string.bookmark_root)
            db.runIo({
                val store = db.bookmarkStore
                val path = parent?.let { store.path(it) }.orEmpty()
                BookmarkView(BookmarkLogic.foldersFirst(store.children(parent)), BookmarkLogic.breadcrumb(path, root))
            }) { v ->
                bookmarkAdapter.submit(v.nodes)
                binding.pathView.text = v.path
                binding.pathView.visibility = View.VISIBLE
                binding.emptyView.setText(
                    if (folderId == null) R.string.empty_bookmarks else R.string.bookmark_empty_folder
                )
                binding.emptyView.visibility = if (v.nodes.isEmpty()) View.VISIBLE else View.GONE
            }
        } else {
            // DB 스레드에서 읽는다: 메인 스레드를 막지 않고, 바로 앞의 삭제(같은 스레드)가 끝난 뒤의 목록을 받는다.
            db.runIo({ db.history() }) { items ->
                adapter.submit(items)
                binding.emptyView.setText(R.string.empty_history)
                binding.emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (mode == MODE_HISTORY) menu.add(0, ID_CLEAR, 0, R.string.clear)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        else menu.add(0, ID_NEW_FOLDER, 0, R.string.bookmark_new_folder)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == ID_NEW_FOLDER) {
            askName(R.string.bookmark_new_folder, "") { name ->
                val parent = folderId
                db.runIo({ db.bookmarkStore.addFolder(parent, name) }) { reload() }
            }
            return true
        }
        if (item.itemId == ID_CLEAR) {
            AlertDialog.Builder(this)
                .setMessage(R.string.pref_clear_now)
                .setPositiveButton(R.string.clear) { _, _ ->
                    db.clearHistory()
                    reload()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_URL = "url"
        const val MODE_HISTORY = "history"
        const val MODE_BOOKMARKS = "bookmarks"
        private const val ID_CLEAR = 1
        private const val ID_NEW_FOLDER = 2
        private const val STATE_FOLDER = "folder"
    }
}

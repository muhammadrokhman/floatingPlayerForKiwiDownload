package com.rokhman.floatingplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Hal-hal yang harus disediakan pemilik panel catatan (FloatingService). */
interface NotesHost {
    fun positionMs(): Long
    fun durationMs(): Long
    fun seekAndPlay(ms: Long)
    fun focusInput(v: View)
    fun releaseInput()
    fun toast(msg: String)
    fun copyText(label: String, text: String)
    fun shareText(subject: String, text: String)
    fun openImage(ref: String)

    /** Dipanggil saat catatan baru mulai ditulis (true) dan saat selesai atau dibatalkan (false). */
    fun onDraft(open: Boolean)

    fun onCount(n: Int)
}

/**
 * Bagian "Catatan" di bawah video: tulis catatan bertanda waktu, lihat daftar, ketuk untuk
 * lompat ke waktunya, tempel gambar hasil Foto, dan ekspor sebagai Markdown.
 */
class NotesPanel(private val ctx: Context, private val host: NotesHost) {

    val root = LinearLayout(ctx)

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val store = NotesStore(File(ctx.filesDir, "notes"))
    private val thumbs = ThumbLoader(ctx)

    private var book: NoteBook? = null

    private val headerTitle = TextView(ctx)
    private val emptyText = TextView(ctx)
    private val listView = ListView(ctx)
    private val composer = LinearLayout(ctx)
    private val draftLabel = TextView(ctx)
    private val draftThumb = ImageView(ctx)
    private val input = EditText(ctx)

    private var draftOpen = false
    private var draftPaused = false
    private var editId = -1L
    private var draftT = 0L
    private var draftShot: String? = null
    private var draftShotName: String? = null
    private var draftFresh = false

    private val rows = NoteRows(
        ctx,
        thumbs,
        { n -> onImagePressed(n) },
        { n -> onEditPressed(n) },
        { n -> onDeletePressed(n) }
    )

    private val resetConfirm = Runnable {
        rows.confirmId = -1L
        rows.notifyDataSetChanged()
    }

    init {
        build()
    }

    private fun dp(v: Int): Int = Ui.dp(ctx, v)

    // ---------- tampilan ----------

    private fun smallChip(label: String): TextView {
        val c = Ui.chip(ctx, label)
        c.textSize = 11f
        c.setPadding(dp(8), dp(5), dp(8), dp(5))
        return c
    }

    private fun build() {
        root.orientation = LinearLayout.VERTICAL
        root.background = Ui.rounded(Ui.BG, dp(12).toFloat())
        root.setPadding(dp(8), dp(8), dp(8), dp(8))

        val header = LinearLayout(ctx)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        headerTitle.setTextColor(Ui.TEXT)
        headerTitle.textSize = 13f
        headerTitle.setTypeface(headerTitle.typeface, Typeface.BOLD)
        headerTitle.maxLines = 1
        headerTitle.ellipsize = TextUtils.TruncateAt.END
        headerTitle.setPadding(dp(4), 0, dp(4), 0)
        headerTitle.text = "Catatan"
        header.addView(headerTitle, LinearLayout.LayoutParams(0, WRAP, 1f))
        val copy = smallChip("Salin")
        val share = smallChip("Bagikan")
        val save = smallChip("Simpan .md")
        copy.setOnClickListener { onCopy() }
        share.setOnClickListener { onShare() }
        save.setOnClickListener { onSaveFile() }
        for (c in listOf(copy, share, save)) {
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.leftMargin = dp(4)
            header.addView(c, lp)
        }
        root.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        buildComposer()
        val clp = LinearLayout.LayoutParams(MATCH, WRAP)
        clp.topMargin = dp(6)
        root.addView(composer, clp)

        emptyText.text = "Belum ada catatan. Ketuk Catat untuk menulis catatan pada detik yang " +
            "sedang diputar, atau Foto untuk menyimpan gambar layar video."
        emptyText.setTextColor(Ui.TEXT_DIM)
        emptyText.textSize = 12f
        emptyText.setPadding(dp(4), dp(10), dp(4), dp(6))
        root.addView(emptyText, LinearLayout.LayoutParams(MATCH, WRAP))

        listView.adapter = rows
        listView.divider = null
        listView.dividerHeight = 0
        listView.setOnItemClickListener { _, _, position, _ ->
            val n = rows.items.getOrNull(position)
            if (n != null) host.seekAndPlay(n.tMs)
        }
        val llp = LinearLayout.LayoutParams(MATCH, dp(170))
        llp.topMargin = dp(4)
        root.addView(listView, llp)
        refresh()
    }

    private fun buildComposer() {
        composer.orientation = LinearLayout.VERTICAL
        composer.background = Ui.rounded(0x1AFFFFFF, dp(10).toFloat())
        composer.setPadding(dp(8), dp(6), dp(8), dp(8))
        composer.visibility = View.GONE

        val top = LinearLayout(ctx)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        draftLabel.setTextColor(Ui.ACCENT)
        draftLabel.textSize = 12f
        draftLabel.setTypeface(draftLabel.typeface, Typeface.BOLD)
        top.addView(draftLabel, LinearLayout.LayoutParams(0, WRAP, 1f))
        val minus = Ui.roundText(ctx, "-5s")
        val plus = Ui.roundText(ctx, "+5s")
        minus.setOnClickListener { adjustTime(-5000L) }
        plus.setOnClickListener { adjustTime(5000L) }
        for (c in listOf(minus, plus)) {
            val lp = LinearLayout.LayoutParams(WRAP, dp(24))
            lp.leftMargin = dp(4)
            top.addView(c, lp)
        }
        composer.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        val mid = LinearLayout(ctx)
        mid.orientation = LinearLayout.HORIZONTAL
        draftThumb.scaleType = ImageView.ScaleType.CENTER_CROP
        draftThumb.background = Ui.rounded(0x33FFFFFF, dp(6).toFloat())
        draftThumb.clipToOutline = true
        draftThumb.visibility = View.GONE
        draftThumb.setOnClickListener {
            val s = draftShot
            if (s != null) host.openImage(s)
        }
        val tlp = LinearLayout.LayoutParams(dp(64), dp(48))
        tlp.rightMargin = dp(8)
        tlp.topMargin = dp(4)
        mid.addView(draftThumb, tlp)

        input.hint = "Tulis catatan..."
        input.setHintTextColor(Ui.TEXT_DIM)
        input.setTextColor(Ui.TEXT)
        input.textSize = 13f
        input.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.minLines = 2
        input.maxLines = 4
        input.gravity = Gravity.TOP or Gravity.START
        input.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        input.setPadding(dp(10), dp(6), dp(10), dp(6))
        input.background = Ui.rounded(0x33FFFFFF, dp(8).toFloat())
        input.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_DOWN) host.focusInput(v)
            false
        }
        val ilp = LinearLayout.LayoutParams(0, WRAP, 1f)
        ilp.topMargin = dp(4)
        mid.addView(input, ilp)
        composer.addView(mid, LinearLayout.LayoutParams(MATCH, WRAP))

        val bottom = LinearLayout(ctx)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.END
        val cancel = Ui.chip(ctx, "Batal")
        val ok = Ui.chip(ctx, "Simpan")
        Ui.setChipOn(ok, true)
        cancel.setOnClickListener { closeDraft(false, true) }
        ok.setOnClickListener { onSaveDraft() }
        bottom.addView(cancel, LinearLayout.LayoutParams(WRAP, WRAP))
        val olp = LinearLayout.LayoutParams(WRAP, WRAP)
        olp.leftMargin = dp(8)
        bottom.addView(ok, olp)
        val blp = LinearLayout.LayoutParams(MATCH, WRAP)
        blp.topMargin = dp(6)
        composer.addView(bottom, blp)
    }

    // ---------- sumber video ----------

    /** Ganti ke catatan milik video [src]. Catatan yang belum disimpan dibatalkan. */
    fun bind(src: Source) {
        closeDraft(false, false)
        main.removeCallbacks(resetConfirm)
        rows.confirmId = -1L
        var size = 0L
        if (src.kind == Source.LOCAL) {
            try {
                size = File(src.ref).length()
            } catch (e: Exception) {
                size = 0L
            }
        }
        val key = NoteKey.forSource(src.kind, src.ref, size)
        val generic = src.kind == Source.YOUTUBE && src.title.startsWith("YouTube ")
        val b = store.load(key, if (generic) "" else src.title, src.kind, src.ref)
        if (b.title.isBlank()) b.title = src.title
        book = b
        refresh()
    }

    /** Judul asli YouTube baru diketahui setelah pemutar siap. */
    fun setTitle(t: String) {
        val b = book ?: return
        val s = t.trim()
        if (s.isEmpty() || s == b.title) return
        b.title = s
        if (b.notes.isNotEmpty()) store.save(b)
    }

    // ---------- daftar ----------

    private fun refresh() {
        val b = book
        val list: List<Note> = if (b == null) emptyList() else b.sorted()
        rows.items = list
        rows.active = NoteLogic.activeIndex(list, host.positionMs())
        rows.notifyDataSetChanged()
        val n = list.size
        headerTitle.text = "Catatan (" + n + ")"
        emptyText.visibility = if (n == 0) View.VISIBLE else View.GONE
        listView.visibility = if (n == 0) View.GONE else View.VISIBLE
        host.onCount(n)
    }

    private fun persist() {
        val b = book ?: return
        if (!store.save(b)) host.toast("Catatan gagal disimpan ke penyimpanan.")
    }

    /** Dipanggil berkala: menyalakan catatan yang sedang berjalan sesuai posisi video. */
    fun tick(posMs: Long) {
        val idx = NoteLogic.activeIndex(rows.items, posMs)
        if (idx != rows.active) {
            rows.active = idx
            rows.notifyDataSetChanged()
        }
    }

    // ---------- menulis catatan ----------

    fun isEditing(): Boolean = draftOpen && editId >= 0L

    /** Mulai catatan baru di waktu [tMs]; bila sudah ada catatan baru yang terbuka, hanya ganti waktunya. */
    fun startDraft(tMs: Long) {
        if (book == null) return
        if (draftOpen) {
            if (editId >= 0L) {
                host.toast("Simpan atau batalkan ubahan dulu.")
                return
            }
            draftT = NoteLogic.clampTime(tMs, host.durationMs())
            showDraft()
            host.focusInput(input)
            return
        }
        openDraft(tMs, "", null, null, false, -1L, true)
    }

    private fun openDraft(
        t: Long,
        text: String,
        shot: String?,
        shotName: String?,
        fresh: Boolean,
        id: Long,
        pause: Boolean
    ) {
        draftOpen = true
        editId = id
        draftT = NoteLogic.clampTime(t, host.durationMs())
        draftShot = shot
        draftShotName = shotName
        draftFresh = fresh
        input.setText(text)
        input.setSelection(input.text.length)
        showDraft()
        if (pause) {
            draftPaused = true
            host.onDraft(true)
        }
        host.focusInput(input)
    }

    private fun showDraft() {
        composer.visibility = View.VISIBLE
        val prefix = if (editId >= 0L) "Ubah catatan  " else "Catatan baru  "
        draftLabel.text = prefix + TimeFmt.format(draftT)
        val s = draftShot
        if (s != null) {
            draftThumb.visibility = View.VISIBLE
            thumbs.load(s, draftThumb, dp(80))
        } else {
            draftThumb.visibility = View.GONE
            draftThumb.setImageDrawable(null)
        }
    }

    private fun adjustTime(deltaMs: Long) {
        if (!draftOpen) return
        draftT = NoteLogic.clampTime(draftT + deltaMs, host.durationMs())
        showDraft()
    }

    private fun onSaveDraft() {
        val b = book
        if (b == null || !draftOpen) return
        val text = input.text.toString().trim()
        if (editId >= 0L) {
            val n = b.find(editId)
            if (n != null) {
                n.text = text
                n.tMs = draftT
            }
        } else {
            b.notes.add(
                Note(b.nextId(), draftT, text, draftShot, draftShotName, System.currentTimeMillis())
            )
        }
        persist()
        closeDraft(true, true)
        refresh()
    }

    /** Tutup kotak penulisan. Gambar yang baru diambil dan tidak disimpan ikut dihapus. */
    private fun closeDraft(save: Boolean, notify: Boolean) {
        if (!draftOpen) return
        val shot = draftShot
        if (!save && draftFresh && shot != null) deleteShotAsync(shot)
        val paused = draftPaused
        draftOpen = false
        draftPaused = false
        editId = -1L
        draftShot = null
        draftShotName = null
        draftFresh = false
        composer.visibility = View.GONE
        input.setText("")
        host.releaseInput()
        if (notify && paused) host.onDraft(false)
    }

    fun clearFocus() {
        input.clearFocus()
    }

    // ---------- gambar ----------

    /**
     * Simpan gambar hasil tangkapan di waktu [tMs]. Bila catatan baru sedang ditulis, gambar
     * dilampirkan ke sana; bila tidak, gambar menjadi catatan sendiri tanpa teks.
     */
    fun addShot(bmp: Bitmap, tMs: Long, done: () -> Unit) {
        val b = book
        if (b == null) {
            bmp.recycle()
            done()
            return
        }
        val title = b.title
        try {
            io.execute {
                val saved = ShotSaver.save(ctx, bmp, title, tMs)
                bmp.recycle()
                main.post {
                    if (saved == null) {
                        host.toast("Gagal menyimpan gambar. Periksa ruang penyimpanan.")
                    } else {
                        onShotSaved(saved, tMs)
                    }
                    done()
                }
            }
        } catch (e: Exception) {
            done()
        }
    }

    private fun onShotSaved(saved: SavedShot, t: Long) {
        val b = book
        if (b == null) {
            deleteShotAsync(saved.ref)
            return
        }
        if (draftOpen && editId >= 0L) {
            deleteShotAsync(saved.ref)
            host.toast("Simpan atau batalkan ubahan dulu.")
            return
        }
        val stamp = NoteLogic.clampTime(t, host.durationMs())
        if (draftOpen) {
            val old = draftShot
            if (old != null && draftFresh) deleteShotAsync(old)
            draftShot = saved.ref
            draftShotName = saved.name
            draftFresh = true
            draftT = stamp
            showDraft()
            host.toast("Gambar dilampirkan ke catatan.")
            return
        }
        b.notes.add(Note(b.nextId(), stamp, "", saved.ref, saved.name, System.currentTimeMillis()))
        persist()
        refresh()
        host.toast("Foto disimpan di " + TimeFmt.format(stamp) + " (Galeri: Pictures/FloatingPlayer).")
    }

    private fun deleteShotAsync(ref: String) {
        try {
            io.execute { ShotSaver.delete(ctx, ref) }
        } catch (e: Exception) {
        }
    }

    private fun onImagePressed(n: Note) {
        val s = n.shot
        if (s != null) host.openImage(s)
    }

    // ---------- ubah dan hapus ----------

    private fun onEditPressed(n: Note) {
        if (draftOpen) {
            host.toast("Simpan atau batalkan catatan yang sedang ditulis dulu.")
            return
        }
        openDraft(n.tMs, n.text, n.shot, n.shotName, false, n.id, false)
    }

    private fun onDeletePressed(n: Note) {
        if (rows.confirmId != n.id) {
            rows.confirmId = n.id
            rows.notifyDataSetChanged()
            main.removeCallbacks(resetConfirm)
            main.postDelayed(resetConfirm, 3000)
            return
        }
        main.removeCallbacks(resetConfirm)
        rows.confirmId = -1L
        val b = book ?: return
        if (draftOpen && editId == n.id) closeDraft(false, true)
        b.notes.remove(n)
        persist()
        refresh()
    }

    // ---------- ekspor ----------

    private fun exportText(): String? {
        val b = book ?: return null
        if (b.notes.isEmpty()) {
            host.toast("Belum ada catatan untuk diekspor.")
            return null
        }
        return NoteFormat.markdown(b)
    }

    private fun onCopy() {
        val t = exportText() ?: return
        host.copyText("Catatan", t)
        host.toast("Catatan disalin (format Markdown).")
    }

    private fun onShare() {
        val b = book ?: return
        val t = exportText() ?: return
        host.shareText(if (b.title.isBlank()) "Catatan video" else b.title, t)
    }

    private fun onSaveFile() {
        val b = book ?: return
        val t = exportText() ?: return
        val name = NoteLogic.mdName(b.title, b.key)
        try {
            io.execute {
                val where = MdSaver.save(ctx, name, t)
                main.post {
                    host.toast(if (where != null) "Disimpan: " + where else "Gagal menyimpan berkas.")
                }
            }
        } catch (e: Exception) {
            host.toast("Gagal menyimpan berkas.")
        }
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        thumbs.shutdown()
    }
}

/** Baris-baris daftar catatan. */
private class NoteRows(
    private val ctx: Context,
    private val thumbs: ThumbLoader,
    private val onImage: (Note) -> Unit,
    private val onEdit: (Note) -> Unit,
    private val onDelete: (Note) -> Unit
) : BaseAdapter() {

    var items: List<Note> = emptyList()
    var active: Int = -1
    var confirmId: Long = -1L

    private class Holder(
        val time: TextView,
        val edit: TextView,
        val del: TextView,
        val thumb: ImageView,
        val text: TextView
    )

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Any = items[position]

    override fun getItemId(position: Int): Long = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val tag = convertView?.tag
        val root: View
        val h: Holder
        if (convertView != null && tag is Holder) {
            root = convertView
            h = tag
        } else {
            val made = make()
            root = made.first
            h = made.second
        }
        val n = items[position]
        h.time.text = TimeFmt.format(n.tMs)
        val t = n.text.trim()
        if (t.isEmpty()) {
            h.text.text = "(tanpa teks)"
            h.text.setTextColor(Ui.TEXT_DIM)
        } else {
            h.text.text = t
            h.text.setTextColor(Ui.TEXT)
        }
        val shot = n.shot
        if (shot != null) {
            h.thumb.visibility = View.VISIBLE
            thumbs.load(shot, h.thumb, Ui.dp(ctx, 80))
        } else {
            h.thumb.visibility = View.GONE
            h.thumb.tag = null
            h.thumb.setImageDrawable(null)
        }
        val confirm = confirmId == n.id
        h.del.text = if (confirm) "Yakin?" else "Hapus"
        h.del.setTextColor(if (confirm) 0xFFFF8A80.toInt() else Ui.TEXT_DIM)
        h.edit.setOnClickListener { onEdit(n) }
        h.del.setOnClickListener { onDelete(n) }
        h.thumb.setOnClickListener { onImage(n) }
        root.setBackgroundColor(if (position == active) Ui.ROW_ON else Color.TRANSPARENT)
        return root
    }

    private fun action(label: String): TextView {
        val t = TextView(ctx)
        t.text = label
        t.setTextColor(Ui.TEXT_DIM)
        t.textSize = 11f
        t.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8))
        return t
    }

    private fun make(): Pair<View, Holder> {
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 6))

        val line = LinearLayout(ctx)
        line.orientation = LinearLayout.HORIZONTAL
        line.gravity = Gravity.CENTER_VERTICAL
        val time = TextView(ctx)
        time.setTextColor(Ui.ACCENT)
        time.textSize = 12f
        time.setTypeface(time.typeface, Typeface.BOLD)
        line.addView(time, LinearLayout.LayoutParams(0, WRAP, 1f))
        val edit = action("Ubah")
        val del = action("Hapus")
        line.addView(edit, LinearLayout.LayoutParams(WRAP, WRAP))
        line.addView(del, LinearLayout.LayoutParams(WRAP, WRAP))
        root.addView(line, LinearLayout.LayoutParams(MATCH, WRAP))

        val body = LinearLayout(ctx)
        body.orientation = LinearLayout.HORIZONTAL
        val thumb = ImageView(ctx)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = Ui.rounded(0x33FFFFFF, Ui.dp(ctx, 6).toFloat())
        thumb.clipToOutline = true
        val tlp = LinearLayout.LayoutParams(Ui.dp(ctx, 72), Ui.dp(ctx, 54))
        tlp.rightMargin = Ui.dp(ctx, 8)
        body.addView(thumb, tlp)
        val text = TextView(ctx)
        text.textSize = 13f
        text.maxLines = 4
        text.ellipsize = TextUtils.TruncateAt.END
        body.addView(text, LinearLayout.LayoutParams(0, WRAP, 1f))
        val blp = LinearLayout.LayoutParams(MATCH, WRAP)
        blp.rightMargin = Ui.dp(ctx, 4)
        root.addView(body, blp)

        val holder = Holder(time, edit, del, thumb, text)
        root.tag = holder
        return Pair(root, holder)
    }
}

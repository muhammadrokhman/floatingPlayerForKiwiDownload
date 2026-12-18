package com.rokhman.floatingplayer

import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** Satu catatan: waktu di video (ms), teks, dan gambar opsional. */
class Note(
    val id: Long,
    var tMs: Long,
    var text: String,
    var shot: String?,
    var shotName: String?,
    val created: Long
)

/** Semua catatan untuk satu video. */
class NoteBook(val key: String, var title: String, val kind: Int, val ref: String) {
    val notes = ArrayList<Note>()

    fun sorted(): List<Note> = notes.sortedWith(compareBy<Note>({ it.tMs }, { it.id }))

    fun nextId(): Long {
        var max = 0L
        for (n in notes) if (n.id > max) max = n.id
        val now = System.currentTimeMillis()
        return if (now > max) now else max + 1
    }

    fun find(id: Long): Note? {
        for (n in notes) if (n.id == id) return n
        return null
    }
}

/** Kunci stabil per video, dipakai sebagai nama berkas catatan. */
object NoteKey {
    fun sha1(s: String, hexChars: Int): String {
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (b in d) sb.append(String.format(Locale.US, "%02x", b))
        return sb.substring(0, hexChars)
    }

    /** Buang skema, query, dan fragmen supaya token sementara tidak mengubah kunci. */
    fun normalizeUrl(u: String): String {
        var s = u.trim()
        val i = s.indexOf("://")
        if (i >= 0) s = s.substring(i + 3)
        val q = s.indexOfAny(charArrayOf('?', '#'))
        if (q >= 0) s = s.substring(0, q)
        return s.lowercase(Locale.US).trimEnd('/')
    }

    /** Video lokal dikenali dari nama berkas dan ukurannya, jadi pindah folder tidak masalah. */
    fun forSource(kind: Int, ref: String, localSize: Long): String {
        return when (kind) {
            Source.YOUTUBE -> "yt_" + ref.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            Source.LOCAL -> "f_" + sha1(ref.substringAfterLast('/') + "|" + localSize, 12)
            else -> "u_" + sha1(normalizeUrl(ref), 12)
        }
    }
}

/** Format simpan berbasis teks (satu baris per catatan) dan ekspor Markdown. */
object NoteFormat {
    private const val MAGIC = "FP1"

    fun escape(s: String): String {
        val b = StringBuilder(s.length + 8)
        for (c in s) {
            when (c) {
                '\\' -> b.append("\\\\")
                '\t' -> b.append("\\t")
                '\n' -> b.append("\\n")
                '\r' -> b.append("\\r")
                else -> b.append(c)
            }
        }
        return b.toString()
    }

    fun unescape(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                when (n) {
                    't' -> b.append('\t')
                    'n' -> b.append('\n')
                    'r' -> b.append('\r')
                    '\\' -> b.append('\\')
                    else -> {
                        b.append(c)
                        b.append(n)
                    }
                }
                i += 2
            } else {
                b.append(c)
                i += 1
            }
        }
        return b.toString()
    }

    fun serialize(book: NoteBook): String {
        val sb = StringBuilder()
        sb.append(MAGIC).append('\n')
        sb.append("T\t").append(escape(book.title)).append('\n')
        sb.append("K\t").append(book.kind).append('\n')
        sb.append("R\t").append(escape(book.ref)).append('\n')
        for (n in book.sorted()) {
            sb.append("N\t").append(n.id)
            sb.append('\t').append(n.tMs)
            sb.append('\t').append(n.created)
            sb.append('\t').append(escape(n.shot ?: ""))
            sb.append('\t').append(escape(n.shotName ?: ""))
            sb.append('\t').append(escape(n.text))
            sb.append('\n')
        }
        return sb.toString()
    }

    /** Baca hasil [serialize]. Baris rusak dilewati; null bila bukan berkas catatan. */
    fun parse(key: String, text: String): NoteBook? {
        val lines = text.split('\n')
        if (lines.isEmpty() || lines[0].trimEnd('\r').trim() != MAGIC) return null
        var title = ""
        var kind = Source.URL
        var ref = ""
        val notes = ArrayList<Note>()
        for (i in 1 until lines.size) {
            val line = lines[i].trimEnd('\r')
            if (line.length < 2) continue
            when (line[0]) {
                'T' -> {
                    val p = line.split('\t', limit = 2)
                    if (p.size == 2) title = unescape(p[1])
                }
                'K' -> {
                    val p = line.split('\t', limit = 2)
                    if (p.size == 2) kind = p[1].trim().toIntOrNull() ?: kind
                }
                'R' -> {
                    val p = line.split('\t', limit = 2)
                    if (p.size == 2) ref = unescape(p[1])
                }
                'N' -> {
                    val p = line.split('\t', limit = 7)
                    if (p.size == 7) {
                        val id = p[1].toLongOrNull()
                        val t = p[2].toLongOrNull()
                        val created = p[3].toLongOrNull() ?: 0L
                        if (id != null && t != null) {
                            val shot = unescape(p[4])
                            val shotName = unescape(p[5])
                            notes.add(
                                Note(
                                    id,
                                    if (t < 0L) 0L else t,
                                    unescape(p[6]),
                                    if (shot.isEmpty()) null else shot,
                                    if (shotName.isEmpty()) null else shotName,
                                    created
                                )
                            )
                        }
                    }
                }
            }
        }
        val book = NoteBook(key, title, kind, ref)
        book.notes.addAll(notes)
        return book
    }

    /** Tautan yang membuka sumber tepat di detik tertentu; null untuk berkas lokal. */
    fun linkFor(book: NoteBook, tMs: Long): String? {
        val sec = if (tMs < 0L) 0L else tMs / 1000L
        return when (book.kind) {
            Source.YOUTUBE -> "https://youtu.be/" + book.ref + "?t=" + sec
            Source.URL -> book.ref.substringBefore('#') + "#t=" + sec
            else -> null
        }
    }

    fun markdown(book: NoteBook): String {
        val sb = StringBuilder()
        sb.append("# ").append(if (book.title.isBlank()) "Catatan video" else book.title).append("\n\n")
        when (book.kind) {
            Source.YOUTUBE -> sb.append("Sumber: https://youtu.be/").append(book.ref).append("\n\n")
            Source.URL -> sb.append("Sumber: ").append(book.ref).append("\n\n")
            else -> sb.append("Berkas: ").append(book.ref.substringAfterLast('/')).append("\n\n")
        }
        val list = book.sorted()
        if (list.isEmpty()) {
            sb.append("(belum ada catatan)\n")
            return sb.toString()
        }
        for (n in list) {
            val stamp = TimeFmt.format(n.tMs)
            val link = linkFor(book, n.tMs)
            sb.append("- ")
            if (link != null) {
                sb.append('[').append(stamp).append("](").append(link).append(')')
            } else {
                sb.append('[').append(stamp).append(']')
            }
            val t = n.text.trim()
            if (t.isNotEmpty()) sb.append(' ').append(t.replace("\n", "\n  "))
            sb.append('\n')
            val sn = n.shotName
            if (sn != null) sb.append("  (gambar: ").append(sn).append(")\n")
        }
        return sb.toString()
    }
}

/** Logika murni untuk tampilan catatan (diuji di JVM). */
object NoteLogic {
    /** Selisih (ms) yang dimaafkan agar catatan tetap menyala setelah lompat ke waktunya. */
    const val SLACK_MS = 700L

    /**
     * Indeks catatan yang sedang "berjalan": catatan terakhir yang waktunya sudah lewat.
     * [sorted] harus terurut menurut waktu. Mengembalikan -1 bila belum ada yang lewat.
     */
    fun activeIndex(sorted: List<Note>, posMs: Long): Int {
        var idx = -1
        for (i in sorted.indices) {
            if (sorted[i].tMs <= posMs + SLACK_MS) idx = i else break
        }
        return idx
    }

    /** Batasi waktu ke 0 sampai durasi (bila durasi diketahui). */
    fun clampTime(t: Long, durMs: Long): Long {
        var r = if (t < 0L) 0L else t
        if (durMs > 0L && r > durMs) r = durMs
        return r
    }

    fun countLabel(n: Int): String = if (n > 0) "Catatan " + n else "Catatan"

    /** Nama berkas Markdown yang unik per video, tanpa karakter aneh. */
    fun mdName(title: String, key: String): String {
        fun clean(s: String, max: Int): String {
            val c = s.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
            val cut = if (c.length > max) c.substring(0, max).trim('_') else c
            return if (cut.isEmpty()) "video" else cut
        }
        return "Catatan_" + clean(title, 40) + "_" + clean(key, 24)
    }
}

/** Menyimpan satu berkas catatan per video di sebuah folder. */
class NotesStore(private val dir: File) {

    private fun fileFor(key: String): File = File(dir, key + ".txt")

    fun load(key: String, title: String, kind: Int, ref: String): NoteBook {
        try {
            val f = fileFor(key)
            if (f.isFile) {
                val b = NoteFormat.parse(key, f.readText(Charsets.UTF_8))
                if (b != null) {
                    if (title.isNotBlank()) b.title = title
                    return b
                }
            }
        } catch (e: Exception) {
        }
        return NoteBook(key, title, kind, ref)
    }

    fun save(book: NoteBook): Boolean {
        return try {
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, book.key + ".tmp")
            tmp.writeText(NoteFormat.serialize(book), Charsets.UTF_8)
            val dst = fileFor(book.key)
            if (!tmp.renameTo(dst)) {
                dst.delete()
                tmp.renameTo(dst)
            }
            dst.isFile
        } catch (e: Exception) {
            false
        }
    }
}

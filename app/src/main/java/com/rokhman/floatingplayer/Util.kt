package com.rokhman.floatingplayer

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hasil parsing sebuah tautan YouTube. */
class YtRef(val id: String, val startSec: Int, val shorts: Boolean)

/** Satu hal yang bisa diputar: berkas lokal, tautan video langsung, atau video YouTube. */
class Source(
    val kind: Int,
    val ref: String,
    val title: String,
    val startSec: Int = 0,
    val portrait: Boolean = false
) {
    companion object {
        const val LOCAL = 0
        const val URL = 1
        const val YOUTUBE = 2

        /** Buat Source dari teks yang memuat tautan http(s); null bila tidak ada tautan. */
        fun fromText(text: String?): Source? {
            val raw = text?.trim() ?: return null
            val u = UrlUtil.firstUrl(raw) ?: return null
            val yt = UrlUtil.youtube(u)
            if (yt != null) return Source(YOUTUBE, yt.id, "YouTube " + yt.id, yt.startSec, yt.shorts)
            return Source(URL, u, UrlUtil.displayName(u))
        }
    }
}

/** Fungsi murni (tanpa API Android) untuk URL dan teks yang dibagikan. */
object UrlUtil {
    private val URL_IN_TEXT = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
    private val PARTS = Regex(
        "^(https?)://([^/?#]*)([^?#]*)(?:\\?([^#]*))?(?:#(.*))?$",
        RegexOption.IGNORE_CASE
    )
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val TIME = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$", RegexOption.IGNORE_CASE)

    /** Ambil URL http(s) pertama dari teks (mis. hasil Bagikan dari aplikasi YouTube). */
    fun firstUrl(text: String?): String? {
        if (text == null) return null
        val m = URL_IN_TEXT.find(text) ?: return null
        var u = m.value
        while (u.isNotEmpty() && u.last() in ".,;:!?)]}") u = u.dropLast(1)
        return if (u.length > 8) u else null
    }

    fun isHttp(s: String): Boolean =
        s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)

    private val MEDIA_EXT = Regex(
        "\\.(mp4|m4v|m3u8|webm|mkv|mov|3gp|ts|mpd|mp3|m4a|aac|ogg|opus)(?:[?#].*)?$",
        RegexOption.IGNORE_CASE
    )

    /** Tautan yang masuk akal diputar: video YouTube atau alamat berkas/siaran media. */
    fun looksPlayable(url: String): Boolean {
        val u = url.trim()
        if (youtube(u) != null) return true
        return isHttp(u) && MEDIA_EXT.containsMatchIn(u)
    }

    /** Kembalikan id video bila [url] adalah tautan video YouTube, selain itu null. */
    fun youtube(url: String): YtRef? {
        val m = PARTS.find(url.trim()) ?: return null
        val host = m.groupValues[2].lowercase().substringAfterLast('@').substringBefore(':')
        val path = m.groupValues[3]
        val query = m.groupValues[4]
        val frag = m.groupValues[5]
        val segs = path.split('/').filter { it.isNotEmpty() }
        val isYoutuBe = host == "youtu.be"
        val isYouTube = host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
        var id: String? = null
        var shorts = false
        if (isYoutuBe) {
            id = segs.firstOrNull()
        } else if (isYouTube) {
            val first = segs.firstOrNull() ?: ""
            if (first == "watch") {
                id = param(query, "v")
            } else if ((first == "shorts" || first == "live" || first == "embed" || first == "v") && segs.size >= 2) {
                id = segs[1]
                shorts = first == "shorts"
            }
        }
        if (id == null || !ID.matches(id)) return null
        val t = param(query, "t") ?: param(query, "start") ?: param(frag, "t")
        return YtRef(id, parseTime(t), shorts)
    }

    private fun param(q: String, key: String): String? {
        if (q.isEmpty()) return null
        for (kv in q.split('&')) {
            val i = kv.indexOf('=')
            if (i > 0 && kv.substring(0, i) == key) return kv.substring(i + 1)
        }
        return null
    }

    /** "90", "90s", "1m30s", "1h2m3s" menjadi detik. Nilai tidak valid menjadi 0. */
    fun parseTime(t: String?): Int {
        if (t == null || t.isEmpty()) return 0
        val m = TIME.find(t.trim()) ?: return 0
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val mi = m.groupValues[2].toIntOrNull() ?: 0
        val s = m.groupValues[3].toIntOrNull() ?: 0
        val total = h.toLong() * 3600 + mi.toLong() * 60 + s.toLong()
        return if (total in 0L..172800L) total.toInt() else 0
    }

    /** Nama yang enak dibaca untuk sebuah URL: nama file bila ada, kalau tidak nama host. */
    fun displayName(url: String): String {
        val m = PARTS.find(url.trim()) ?: return url
        val host = m.groupValues[2]
        val last = m.groupValues[3].split('/').lastOrNull { it.isNotEmpty() }
        if (last != null && last.contains('.')) {
            return try {
                java.net.URLDecoder.decode(last, "UTF-8")
            } catch (e: Exception) {
                last
            }
        }
        return host
    }
}

object TimeFmt {
    /** 65000 menjadi "01:05", 3725000 menjadi "1:02:05". */
    fun format(ms: Long): String {
        val total = if (ms < 0) 0L else ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}

object Speeds {
    val ALL = floatArrayOf(0.5f, 1f, 1.5f, 2f, 2.5f, 3f)

    /** Kecepatan berikutnya dalam siklus 0.5, 1, 1.5, 2, 2.5, 3, lalu kembali ke 0.5. */
    fun next(cur: Float, max: Float): Float {
        val c = if (cur > max) max else cur
        val usable = ALL.filter { it <= max + 0.001f }
        if (usable.isEmpty()) return 1f
        val i = usable.indexOfFirst { abs(it - c) < 0.01f }
        return if (i < 0 || i + 1 >= usable.size) usable[0] else usable[i + 1]
    }

    fun label(s: Float): String {
        val r = s.roundToInt()
        return if (abs(s - r) < 0.01f) "${r}x" else "${s}x"
    }
}

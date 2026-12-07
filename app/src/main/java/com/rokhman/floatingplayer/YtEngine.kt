package com.rokhman.floatingplayer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.util.Locale

/**
 * Jembatan JavaScript ke Kotlin. Hanya mencatat nilai teks, tidak melakukan apa pun yang
 * berbahaya. Dipanggil dari thread khusus WebView, jadi hasilnya dikirim ke thread utama.
 */
class YtBridge(private val sink: (String, String) -> Unit) {
    @JavascriptInterface
    fun r() {
        sink("r", "")
    }

    @JavascriptInterface
    fun t(s: String) {
        sink("t", s)
    }

    @JavascriptInterface
    fun n(s: String) {
        sink("n", s)
    }

    @JavascriptInterface
    fun e(s: String) {
        sink("e", s)
    }
}

/**
 * Memutar video YouTube lewat pemutar tersemat resmi (IFrame Player API) di dalam WebView.
 * Tidak mengambil atau mengunduh aliran video. Kecepatan maksimum yang diizinkan YouTube
 * untuk pemutar tersemat adalah 2x.
 */
class YtEngine(private val ctx: Context, private val main: Handler) {

    val container = BlockFrame(ctx)

    private var web: WebView? = null
    private var vid = ""
    private var startSec = 0
    private var rate = 1f
    private var mute = false
    private var noCookie = false
    private var retried = false
    private var loadToken = 0
    private var ready = false

    var active = false
        private set
    var stateCode = -1
        private set
    var posMs = 0L
        private set
    var durMs = 0L
        private set

    /** Benar saat video sedang diputar atau sedang buffering untuk diputar. */
    val playing: Boolean
        get() = stateCode == 1 || stateCode == 3

    var onChange: (() -> Unit)? = null
    var onTitle: ((String) -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onEnded: (() -> Unit)? = null

    private val readyTimeout = Runnable {
        if (active && !ready) fail("YouTube tidak merespons. Periksa koneksi internet.")
    }

    // ---------- kendali dari luar ----------

    fun open(id: String, start: Int, speed: Float, muted: Boolean) {
        vid = id
        startSec = start
        rate = speed
        mute = muted
        noCookie = false
        retried = false
        active = true
        container.visibility = View.VISIBLE
        loadPage()
    }

    fun stop() {
        if (!active) return
        active = false
        main.removeCallbacks(readyTimeout)
        loadToken += 1
        ready = false
        stateCode = -1
        posMs = 0L
        durMs = 0L
        container.visibility = View.GONE
        val w = web
        if (w != null) {
            w.loadUrl("about:blank")
            w.onPause()
        }
    }

    fun release() {
        main.removeCallbacks(readyTimeout)
        loadToken += 1
        active = false
        dropWeb()
    }

    fun play() {
        js("fp.play()")
    }

    fun pause() {
        js("fp.pause()")
    }

    fun seekToMs(ms: Long) {
        val safe = if (ms < 0) 0L else ms
        posMs = safe
        js("fp.seek(" + fmt(safe / 1000.0) + ")")
        onChange?.invoke()
    }

    fun setRate(r: Float) {
        rate = r
        js("fp.setRate(" + fmt(r.toDouble()) + ")")
    }

    fun setMuted(m: Boolean) {
        mute = m
        js("fp.setMute(" + (if (m) "true" else "false") + ")")
    }

    // ---------- internal ----------

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun js(code: String) {
        val w = web
        if (w == null || !active) return
        w.evaluateJavascript(code, null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWeb(): WebView {
        val have = web
        if (have != null) return have
        val w = WebView(ctx)
        w.setBackgroundColor(Color.BLACK)
        w.overScrollMode = View.OVER_SCROLL_NEVER
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webChromeClient = WebChromeClient()
        w.webViewClient = object : WebViewClient() {
            // Halaman utama tidak boleh pindah ke mana pun; bingkai YouTube boleh memuat dirinya.
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                return request?.isForMainFrame ?: false
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                dropWeb()
                fail("Mesin web berhenti. Coba putar lagi.")
                return true
            }
        }
        container.addView(
            w,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        web = w
        return w
    }

    private fun dropWeb() {
        val w = web ?: return
        web = null
        ready = false
        try {
            container.removeView(w)
            w.stopLoading()
            w.removeJavascriptInterface("FpBridge")
            w.destroy()
        } catch (e: Exception) {
        }
    }

    private fun loadPage() {
        val w: WebView
        try {
            w = ensureWeb()
        } catch (e: Exception) {
            fail("WebView tidak tersedia di perangkat ini.")
            return
        }
        loadToken += 1
        ready = false
        stateCode = -1
        posMs = 0L
        durMs = 0L
        val token = loadToken
        w.removeJavascriptInterface("FpBridge")
        w.addJavascriptInterface(
            YtBridge { kind, data ->
                main.post {
                    if (token == loadToken) handle(kind, data)
                }
            },
            "FpBridge"
        )
        val host = if (noCookie) "www.youtube-nocookie.com" else "www.youtube.com"
        val src = "https://" + host + "/embed/" + vid +
            "?enablejsapi=1&autoplay=1&playsinline=1&controls=0&rel=0&fs=0" +
            "&iv_load_policy=3&disablekb=1&start=" + startSec +
            "&origin=" + ORIGIN_ENC
        val html = PAGE
            .replace("%SRC%", src.replace("&", "&amp;"))
            .replace("%RATE%", fmt(rate.toDouble()))
            .replace("%MUTE%", if (mute) "true" else "false")
        w.onResume()
        w.loadDataWithBaseURL(ORIGIN, html, "text/html", "utf-8", null)
        main.removeCallbacks(readyTimeout)
        main.postDelayed(readyTimeout, 20000)
    }

    private fun handle(kind: String, data: String) {
        when (kind) {
            "r" -> {
                ready = true
                main.removeCallbacks(readyTimeout)
                js("fp.setRate(" + fmt(rate.toDouble()) + ")")
                js("fp.setMute(" + (if (mute) "true" else "false") + ")")
                onChange?.invoke()
            }
            "t" -> onTick(data)
            "n" -> {
                val t = data.trim()
                if (t.isNotEmpty()) onTitle?.invoke(if (t.length > 120) t.substring(0, 120) else t)
            }
            "e" -> onErr(data)
        }
    }

    private fun onTick(s: String) {
        val p = s.split('|')
        if (p.size < 3) return
        val st = p[0].toIntOrNull() ?: return
        val cur = p[1].toDoubleOrNull() ?: 0.0
        val dur = p[2].toDoubleOrNull() ?: 0.0
        val prev = stateCode
        stateCode = st
        posMs = (cur * 1000.0).toLong().coerceAtLeast(0L)
        durMs = (dur * 1000.0).toLong().coerceAtLeast(0L)
        if (st == 0 && prev != 0) onEnded?.invoke()
        if (st != prev) onChange?.invoke()
    }

    private fun onErr(raw: String) {
        val code = raw.trim().toIntOrNull() ?: -1
        // 153: konfigurasi pemutar/referer ditolak. Coba sekali lewat domain nocookie.
        if (code == 153 && !retried) {
            retried = true
            noCookie = true
            loadPage()
            return
        }
        val msg = when (code) {
            2 -> "Tautan YouTube tidak valid."
            5 -> "Pemutar YouTube bermasalah (kode 5)."
            100 -> "Video tidak ditemukan atau bersifat pribadi."
            101, 150, 152 -> "Pemilik video melarang pemutaran di luar YouTube (kode $code)."
            153 -> "YouTube menolak pemutaran tersemat (kode 153)."
            else -> "Gagal memutar YouTube (kode $code)."
        }
        fail(msg)
    }

    private fun fail(msg: String) {
        stateCode = -1
        onError?.invoke(msg)
        onChange?.invoke()
    }

    companion object {
        private const val ORIGIN = "https://com.rokhman.floatingplayer"
        private const val ORIGIN_ENC = "https%3A%2F%2Fcom.rokhman.floatingplayer"

        private const val PAGE = """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}
iframe{position:absolute;left:0;top:0;width:100%;height:100%;border:0}
</style>
</head>
<body>
<iframe id="p" src="%SRC%" referrerpolicy="strict-origin-when-cross-origin"
 allow="autoplay; encrypted-media; picture-in-picture" allowfullscreen></iframe>
<script>
var fp = {
  pl: null, ok: false, rate: %RATE%, mute: %MUTE%, name: "",
  init: function () {
    try {
      fp.pl = new YT.Player("p", {
        events: { onReady: fp.onReady, onStateChange: fp.tick, onError: fp.onError }
      });
    } catch (e) {
      FpBridge.e("-1");
    }
  },
  onReady: function () {
    fp.ok = true;
    fp.apply();
    FpBridge.r();
    fp.tick();
  },
  onError: function (ev) {
    FpBridge.e(String(ev.data));
  },
  apply: function () {
    try {
      fp.pl.setPlaybackRate(fp.rate);
      if (fp.mute) { fp.pl.mute(); } else { fp.pl.unMute(); }
    } catch (e) {}
  },
  tick: function () {
    if (!fp.ok) return;
    try {
      var p = fp.pl;
      var st = p.getPlayerState();
      var cur = p.getCurrentTime() || 0;
      var dur = p.getDuration() || 0;
      var rt = p.getPlaybackRate() || 1;
      if ((st === 1 || st === 2) && Math.abs(rt - fp.rate) > 0.01) { p.setPlaybackRate(fp.rate); }
      if (!fp.name) {
        var d = p.getVideoData();
        if (d && d.title) { fp.name = d.title; FpBridge.n(d.title); }
      }
      FpBridge.t(st + "|" + cur.toFixed(2) + "|" + dur.toFixed(2) + "|" + rt);
    } catch (e) {}
  },
  play: function () { if (fp.ok) { fp.pl.playVideo(); } },
  pause: function () { if (fp.ok) { fp.pl.pauseVideo(); } },
  seek: function (s) { if (fp.ok) { fp.pl.seekTo(s, true); } },
  setRate: function (r) { fp.rate = r; if (fp.ok) { fp.pl.setPlaybackRate(r); } },
  setMute: function (m) { fp.mute = m; if (fp.ok) { if (m) { fp.pl.mute(); } else { fp.pl.unMute(); } } }
};
function onYouTubeIframeAPIReady() { fp.init(); }
setInterval(fp.tick, 400);
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body>
</html>"""
    }
}

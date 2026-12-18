package com.rokhman.floatingplayer

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import java.util.concurrent.Executors

class PlayerController(context: Context, private val prefs: Prefs) {

    private val main = Handler(Looper.getMainLooper())

    val player: ExoPlayer = buildPlayer(context)
    val yt = YtEngine(context, main)

    private val io = Executors.newSingleThreadExecutor()
    private val shotIo = Executors.newSingleThreadExecutor()
    private var textureRef: TextureView? = null
    private var scanId = 0
    private var all: List<VideoItem> = emptyList()
    private var queue: List<Source> = emptyList()
    private var queueIndex = -1

    var visible: List<VideoItem> = emptyList()
        private set
    var current: Source? = null
        private set
    var currentPath: String? = null
        private set
    var currentTitle: String = ""
        private set
    var status: String = ""
        private set
    var query: String = ""
        private set

    var onList: (() -> Unit)? = null
    var onState: (() -> Unit)? = null
    var onTitle: ((String) -> Unit)? = null
    var onAspect: ((Float) -> Unit)? = null
    var onMode: ((Boolean) -> Unit)? = null

    /** Dipanggil setiap kali video baru mulai diputar (untuk berganti buku catatan). */
    var onSource: ((Source) -> Unit)? = null

    /** Dipanggil saat judul asli video YouTube diketahui (bukan pesan kesalahan). */
    var onNameKnown: ((String) -> Unit)? = null

    val isYoutube: Boolean
        get() = current?.kind == Source.YOUTUBE

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player.setAudioAttributes(attrs, true)
        player.setHandleAudioBecomingNoisy(true)
        player.repeatMode = if (prefs.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.volume = if (prefs.muted) 0f else 1f
        player.setPlaybackSpeed(prefs.speed)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onState?.invoke()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && !isYoutube) advanceAfterEnd()
                onState?.invoke()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    onAspect?.invoke(ratio)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onTitle?.invoke("Gagal diputar (" + error.errorCodeName + "): " + currentTitle)
            }
        })
        yt.onChange = { onState?.invoke() }
        yt.onTitle = { t ->
            currentTitle = t
            onTitle?.invoke(t)
            onNameKnown?.invoke(t)
        }
        yt.onError = { msg -> onTitle?.invoke(msg) }
        yt.onEnded = { onYoutubeEnded() }
    }

    private fun buildPlayer(context: Context): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setUserAgent(USER_AGENT)
        val data = DefaultDataSource.Factory(context, http)
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data))
            .build()
    }

    fun attach(view: TextureView) {
        textureRef = view
        player.setVideoTextureView(view)
    }

    /**
     * Ambil gambar dari frame yang sedang tampil, sebesar video aslinya (maksimal 1920 px).
     * Hanya untuk pemutar biasa; video YouTube diputar di WebView sehingga tidak bisa ditangkap.
     * [done] dipanggil di thread utama dengan hasilnya, atau null bila gagal.
     */
    fun captureFrame(done: (Bitmap?) -> Unit) {
        val src = current
        val view = textureRef
        if (src == null || isYoutube || view == null) {
            done(null)
            return
        }
        val pos = player.currentPosition
        var bmp: Bitmap? = null
        try {
            val vs = player.videoSize
            val par = if (vs.pixelWidthHeightRatio > 0f) vs.pixelWidthHeightRatio else 1f
            var w = (vs.width * par).toInt()
            var h = vs.height
            if (w <= 0 || h <= 0) {
                w = view.width
                h = view.height
            }
            val longest = maxOf(w, h)
            if (longest > MAX_SHOT_SIDE) {
                val k = MAX_SHOT_SIDE.toFloat() / longest
                w = (w * k).toInt()
                h = (h * k).toInt()
            }
            if (w >= 2 && h >= 2) bmp = view.getBitmap(w, h)
        } catch (e: Throwable) {
            bmp = null
        }
        val got = bmp
        if (got != null && !ShotSaver.looksBlack(got)) {
            done(got)
            return
        }
        // Hasil kosong atau hitam. Untuk berkas lokal, coba ambil frame langsung dari berkasnya.
        if (src.kind == Source.LOCAL) {
            try {
                shotIo.execute {
                    val f = ShotSaver.frameFromFile(src.ref, pos)
                    main.post { done(f ?: got) }
                }
                return
            } catch (e: Exception) {
                // Eksekutor sudah ditutup: pakai hasil yang ada.
            }
        }
        done(got)
    }

    // ---------- daftar folder ----------

    fun loadFolder(playFirst: Boolean) {
        scanId += 1
        val id = scanId
        status = "Memuat..."
        onList?.invoke()
        val folder = File(prefs.folder)
        val child = prefs.child
        io.execute {
            val result = VideoScanner.scan(folder, child)
            main.post {
                if (id == scanId) {
                    all = result.items
                    status = result.error
                        ?: (if (result.items.isEmpty()) "Tidak ada video di folder ini." else "")
                    refreshVisible()
                    if (playFirst && visible.isNotEmpty() && current == null) playItem(visible[0])
                }
            }
        }
    }

    fun setFolder(path: String) {
        prefs.folder = path
        if (isYoutube) {
            yt.stop()
            onMode?.invoke(false)
        }
        current = null
        currentPath = null
        queue = emptyList()
        queueIndex = -1
        loadFolder(true)
    }

    fun toggleChild() {
        prefs.child = !prefs.child
        loadFolder(false)
    }

    fun toggleSort() {
        prefs.sortOld = !prefs.sortOld
        refreshVisible()
    }

    fun setQuery(q: String) {
        query = q
        refreshVisible()
    }

    private fun refreshVisible() {
        val q = query.trim().lowercase()
        val filtered: List<VideoItem> =
            if (q.isEmpty()) all else all.filter { it.rel.lowercase().contains(q) }
        visible = if (prefs.sortOld) filtered.sortedBy { it.modified }
        else filtered.sortedByDescending { it.modified }
        onList?.invoke()
    }

    private fun indexOfCurrent(): Int = visible.indexOfFirst { it.path == currentPath }

    // ---------- memulai pemutaran ----------

    /** Putar satu video dari daftar folder. */
    fun playItem(item: VideoItem) {
        queue = emptyList()
        queueIndex = -1
        start(Source(Source.LOCAL, item.path, item.name))
    }

    /** Putar daftar sumber (hasil Bagikan atau Buka dengan). */
    fun playQueue(items: List<Source>) {
        if (items.isEmpty()) return
        queue = items
        queueIndex = 0
        start(items[0])
    }

    /** Putar tautan dari teks. Mengembalikan false bila teks tidak memuat tautan http(s). */
    fun playText(text: String?): Boolean {
        val s = Source.fromText(text) ?: return false
        queue = emptyList()
        queueIndex = -1
        start(s)
        return true
    }

    private fun mediaItemFor(src: Source): MediaItem {
        if (src.kind == Source.LOCAL) return MediaItem.fromUri(Uri.fromFile(File(src.ref)))
        val b = MediaItem.Builder().setUri(src.ref)
        if (src.ref.lowercase().contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    private fun start(src: Source) {
        current = src
        currentPath = if (src.kind == Source.LOCAL) src.ref else null
        currentTitle = src.title
        onTitle?.invoke(src.title)
        onSource?.invoke(src)
        if (src.kind == Source.YOUTUBE) {
            player.stop()
            player.clearMediaItems()
            onMode?.invoke(true)
            onAspect?.invoke(if (src.portrait) 9f / 16f else 16f / 9f)
            yt.open(src.ref, src.startSec, speed(), prefs.muted)
        } else {
            yt.stop()
            onMode?.invoke(false)
            player.setMediaItem(mediaItemFor(src))
            player.prepare()
            player.setPlaybackSpeed(speed())
            player.playWhenReady = true
        }
        onList?.invoke()
        onState?.invoke()
    }

    fun step(delta: Int) {
        if (queue.size > 1) {
            queueIndex = (queueIndex + delta + queue.size) % queue.size
            start(queue[queueIndex])
            return
        }
        if (visible.isEmpty()) return
        val i = indexOfCurrent()
        val n = if (i < 0) 0 else (i + delta + visible.size) % visible.size
        playItem(visible[n])
    }

    private fun advanceAfterEnd() {
        if (prefs.loop) return
        if (queue.size > 1) {
            if (queueIndex + 1 < queue.size) {
                queueIndex += 1
                start(queue[queueIndex])
            }
            return
        }
        val i = indexOfCurrent()
        if (i >= 0 && i + 1 < visible.size) playItem(visible[i + 1])
    }

    private fun onYoutubeEnded() {
        if (prefs.loop) {
            yt.seekToMs(0L)
            yt.play()
        } else {
            advanceAfterEnd()
        }
        onState?.invoke()
    }

    // ---------- kendali yang dipakai tampilan ----------

    fun isPlayingNow(): Boolean = if (isYoutube) yt.playing else player.isPlaying

    /** Niat memutar (termasuk saat sedang buffering). */
    fun wantsPlay(): Boolean = if (isYoutube) yt.playing else player.playWhenReady

    fun play() {
        if (isYoutube) yt.play() else player.play()
    }

    fun pause() {
        if (isYoutube) yt.pause() else player.pause()
    }

    fun togglePlay() {
        if (current == null) {
            if (visible.isNotEmpty()) playItem(visible[0])
            return
        }
        if (isYoutube) {
            if (yt.playing) {
                yt.pause()
            } else {
                if (yt.stateCode == 0) yt.seekToMs(0L)
                yt.play()
            }
            return
        }
        if (player.isPlaying) {
            player.pause()
            return
        }
        if (player.mediaItemCount == 0) {
            if (visible.isNotEmpty()) playItem(visible[0])
            return
        }
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }

    fun positionMs(): Long = if (isYoutube) yt.posMs else player.currentPosition

    fun durationMs(): Long {
        if (isYoutube) return yt.durMs
        val d = player.duration
        return if (d > 0L) d else 0L
    }

    fun seekToMs(ms: Long) {
        if (isYoutube) yt.seekToMs(ms) else player.seekTo(ms)
    }

    fun seekToFraction(f: Float) {
        val d = durationMs()
        if (d > 0L) seekToMs((d * f).toLong())
    }

    /** Lompat maju (positif) atau mundur (negatif) dalam milidetik. */
    fun seekBy(deltaMs: Long) {
        if (current == null) return
        val dur = durationMs()
        var t = positionMs() + deltaMs
        if (t < 0L) t = 0L
        if (dur > 0L && t > dur) t = dur
        seekToMs(t)
    }

    // ---------- kecepatan ----------

    /** YouTube tersemat hanya mengizinkan sampai 2x; pemutar lokal sampai 3x. */
    fun maxSpeed(): Float = if (isYoutube) 2f else 3f

    fun speed(): Float {
        val s = prefs.speed
        return if (s > maxSpeed()) maxSpeed() else s
    }

    fun cycleSpeed() {
        val n = Speeds.next(speed(), maxSpeed())
        prefs.speed = n
        applySpeed()
        onState?.invoke()
    }

    private fun applySpeed() {
        if (isYoutube) yt.setRate(speed()) else player.setPlaybackSpeed(speed())
    }

    // ---------- pengaturan lain ----------

    fun toggleLoop() {
        prefs.loop = !prefs.loop
        player.repeatMode = if (prefs.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        onState?.invoke()
    }

    fun toggleMute() {
        prefs.muted = !prefs.muted
        player.volume = if (prefs.muted) 0f else 1f
        yt.setMuted(prefs.muted)
        onState?.invoke()
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        shotIo.shutdownNow()
        yt.release()
        player.release()
    }

    companion object {
        private const val MAX_SHOT_SIDE = 1920
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}

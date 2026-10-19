package com.rokhman.floatingplayer

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.util.concurrent.Executors

class PlayerController(context: Context, private val prefs: Prefs) {

    val player: ExoPlayer = ExoPlayer.Builder(context).build()

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var scanId = 0
    private var all: List<VideoItem> = emptyList()

    var visible: List<VideoItem> = emptyList()
        private set
    var currentPath: String? = null
        private set
    var status: String = ""
        private set
    var query: String = ""
        private set

    var onList: (() -> Unit)? = null
    var onState: (() -> Unit)? = null
    var onTitle: ((String) -> Unit)? = null
    var onAspect: ((Float) -> Unit)? = null

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player.setAudioAttributes(attrs, true)
        player.setHandleAudioBecomingNoisy(true)
        player.repeatMode = if (prefs.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.volume = if (prefs.muted) 0f else 1f
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onState?.invoke()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) advanceAfterEnd()
                onState?.invoke()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    onAspect?.invoke(ratio)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val name = File(currentPath ?: "").name
                onTitle?.invoke("Gagal diputar: " + name)
            }
        })
    }

    fun attach(view: TextureView) {
        player.setVideoTextureView(view)
    }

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
                    if (playFirst && visible.isNotEmpty()) playItem(visible[0])
                }
            }
        }
    }

    fun setFolder(path: String) {
        prefs.folder = path
        currentPath = null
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

    fun playItem(item: VideoItem) {
        currentPath = item.path
        onTitle?.invoke(item.name)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(item.path))))
        player.prepare()
        player.playWhenReady = true
        onList?.invoke()
        onState?.invoke()
    }

    private fun indexOfCurrent(): Int = visible.indexOfFirst { it.path == currentPath }

    fun step(delta: Int) {
        if (visible.isEmpty()) return
        val i = indexOfCurrent()
        val n = if (i < 0) 0 else (i + delta + visible.size) % visible.size
        playItem(visible[n])
    }

    private fun advanceAfterEnd() {
        if (prefs.loop) return
        val i = indexOfCurrent()
        if (i >= 0 && i + 1 < visible.size) playItem(visible[i + 1])
    }

    fun togglePlay() {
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

    fun toggleLoop() {
        prefs.loop = !prefs.loop
        player.repeatMode = if (prefs.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        onState?.invoke()
    }

    fun toggleMute() {
        prefs.muted = !prefs.muted
        player.volume = if (prefs.muted) 0f else 1f
        onState?.invoke()
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        player.release()
    }
}

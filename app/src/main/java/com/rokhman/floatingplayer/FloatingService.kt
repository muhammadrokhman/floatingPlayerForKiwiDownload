package com.rokhman.floatingplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class FloatingService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var ctl: PlayerController
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var bubble: ImageView
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private lateinit var panel: PanelRoot
    private lateinit var panelLp: WindowManager.LayoutParams
    private lateinit var videoBox: VideoBox
    private lateinit var texture: TextureView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var seek: SeekBar
    private lateinit var btnMute: ImageButton
    private lateinit var btnList: ImageButton
    private lateinit var btnLoop: ImageButton
    private lateinit var btnPlay: ImageButton
    private lateinit var timeText: TextView
    private lateinit var speedChip: TextView
    private lateinit var btnTouch: TextView
    private lateinit var urlRow: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var listSection: LinearLayout
    private lateinit var folderText: TextView
    private lateinit var optionsRow: LinearLayout
    private lateinit var opacityRow: LinearLayout
    private lateinit var chipChild: TextView
    private lateinit var chipSort: TextView
    private lateinit var search: EditText
    private lateinit var messageText: TextView
    private lateinit var listView: ListView
    private val adapter by lazy { RowAdapter(this) }

    private lateinit var strip: LinearLayout
    private lateinit var chipCatat: TextView
    private lateinit var chipFoto: TextView
    private lateinit var chipNotes: TextView
    private var notes: NotesPanel? = null
    private var notesView: View? = null
    private var notesShown = false
    private var noteResume = false
    private var shotBusy = false

    private var panelShown = false
    private var listShown = false
    private var controlsShown = true
    private var aspect = 9f / 16f
    private var scale = 1f
    private var seeking = false
    private var resumeOnShow = false
    private var panelFocusable = false
    private var browseMode = false
    private var browseDir: File = File("/storage")
    private var browseActions: List<() -> Unit> = emptyList()

    private var slop = 8

    private var bDownX = 0f
    private var bDownY = 0f
    private var bStartX = 0
    private var bStartY = 0
    private var bMoved = false

    private var dDownX = 0f
    private var dDownY = 0f
    private var dStartX = 0
    private var dStartY = 0
    private var dDragging = false
    private var dScaling = false
    private var dWasShown = true

    private val scaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                scale = (scale * detector.scaleFactor).coerceIn(0.5f, 3f)
                applyVideoSize()
                scheduleHide()
                return true
            }
        })
    }

    private val hideRunnable = Runnable {
        if (ctl.isPlayingNow() && !seeking && !touchMode()) setControlsVisible(false)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (panelShown && controlsShown && !seeking) updateProgress()
            if (panelShown && notesShown) notes?.tick(ctl.positionMs())
            handler.postDelayed(this, 500)
        }
    }

    private fun dp(v: Int): Int = Ui.dp(this, v)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            if (intent.action == ACTION_STOP) {
                stopSelf()
            } else if (intent.action == ACTION_PLAY) {
                handlePlay(intent)
            }
        }
        return START_NOT_STICKY
    }

    /** Permintaan putar dari OpenActivity (Buka dengan / Bagikan) atau kotak tautan. */
    private fun handlePlay(intent: Intent) {
        startAsForeground()
        val items = ArrayList<Source>()
        val paths = intent.getStringArrayListExtra(EXTRA_PATHS)
        val names = intent.getStringArrayListExtra(EXTRA_NAMES)
        if (paths != null) {
            for (i in paths.indices) {
                val p = paths[i]
                val n = names?.getOrNull(i) ?: File(p).name
                items.add(Source(Source.LOCAL, p, n))
            }
        }
        val fromUrl = Source.fromText(intent.getStringExtra(EXTRA_URL))
        if (fromUrl != null) items.add(fromUrl)
        if (items.isEmpty()) return
        resumeOnShow = false
        showPanel()
        ctl.playQueue(items)
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        slop = ViewConfiguration.get(this).scaledTouchSlop
        scale = prefs.scale
        startAsForeground()

        ctl = PlayerController(this, prefs)
        buildPanel()
        buildBubble()
        wireController()
        applyOpacity()
        showPanel()
        ctl.loadFolder(true)
        handler.post(ticker)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post {
            if (panelShown) applyVideoSize()
            clampTo(bubbleLp, bubble.width, bubble.height)
            try {
                wm.updateViewLayout(bubble, bubbleLp)
            } catch (e: IllegalArgumentException) {
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            if (panelShown) wm.removeView(panel)
        } catch (e: IllegalArgumentException) {
        }
        try {
            wm.removeView(bubble)
        } catch (e: IllegalArgumentException) {
        }
        notes?.release()
        ctl.release()
        UriResolver.clearShared(this)
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Pemutar mengambang", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, FloatingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_close), "Tutup", stopIntent
        ).build()
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle("Floating Player aktif")
            .setContentText("Ketuk bubble untuk menampilkan atau menyembunyikan pemutar.")
            .setContentIntent(openIntent)
            .addAction(action)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    // ---------- bubble ----------

    private fun buildBubble() {
        bubble = ImageView(this)
        bubble.setImageResource(R.drawable.ic_play)
        bubble.background = Ui.oval(0xE61A73E8.toInt())
        val p = dp(13)
        bubble.setPadding(p, p, p, p)
        val size = dp(52)
        bubbleLp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        bubbleLp.gravity = Gravity.TOP or Gravity.START
        val dm = resources.displayMetrics
        bubbleLp.x = if (prefs.bubbleX >= 0) prefs.bubbleX else dm.widthPixels - size - dp(8)
        bubbleLp.y = if (prefs.bubbleY >= 0) prefs.bubbleY else dm.heightPixels / 3
        clampTo(bubbleLp, size, size)

        bubble.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    bDownX = ev.rawX
                    bDownY = ev.rawY
                    bStartX = bubbleLp.x
                    bStartY = bubbleLp.y
                    bMoved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - bDownX
                    val dy = ev.rawY - bDownY
                    if (bMoved || abs(dx) > slop || abs(dy) > slop) {
                        bMoved = true
                        bubbleLp.x = bStartX + dx.toInt()
                        bubbleLp.y = bStartY + dy.toInt()
                        clampTo(bubbleLp, bubble.width, bubble.height)
                        wm.updateViewLayout(bubble, bubbleLp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (bMoved) {
                        prefs.bubbleX = bubbleLp.x
                        prefs.bubbleY = bubbleLp.y
                    } else {
                        togglePanel()
                    }
                }
            }
            true
        }
        wm.addView(bubble, bubbleLp)
    }

    private fun clampTo(lp: WindowManager.LayoutParams, w: Int, h: Int) {
        val dm = resources.displayMetrics
        lp.x = lp.x.coerceIn(0, maxOf(0, dm.widthPixels - w))
        lp.y = lp.y.coerceIn(0, maxOf(0, dm.heightPixels - h))
    }

    // ---------- panel ----------

    private fun buildPanel() {
        panel = PanelRoot(this) { releaseFocus() }
        panel.orientation = LinearLayout.VERTICAL

        videoBox = VideoBox(this)
        videoBox.background = Ui.rounded(Color.BLACK, dp(12).toFloat())
        videoBox.clipToOutline = true
        videoBox.onAnyTouch = { if (controlsShown) scheduleHide() }
        texture = TextureView(this)
        videoBox.addView(texture, FrameLayout.LayoutParams(MATCH, MATCH))
        ctl.yt.container.visibility = View.GONE
        videoBox.addView(ctl.yt.container, FrameLayout.LayoutParams(MATCH, MATCH))

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setBackgroundColor(Ui.SCRIM)
        titleText = TextView(this)
        titleText.setTextColor(Ui.TEXT)
        titleText.textSize = 12f
        titleText.maxLines = 1
        titleText.ellipsize = TextUtils.TruncateAt.END
        titleText.setPadding(dp(10), 0, dp(4), 0)
        topBar.addView(titleText, LinearLayout.LayoutParams(0, WRAP, 1f))
        btnMute = Ui.iconButton(this, R.drawable.ic_volume, 36, "Suara")
        btnList = Ui.iconButton(this, R.drawable.ic_list, 36, "Daftar video")
        val btnClose = Ui.iconButton(this, R.drawable.ic_close, 36, "Sembunyikan pemutar")
        btnTouch = Ui.roundText(this, "Sentuh")
        btnTouch.visibility = View.GONE
        val touchLp = LinearLayout.LayoutParams(WRAP, dp(26))
        touchLp.rightMargin = dp(4)
        topBar.addView(btnTouch, touchLp)
        topBar.addView(btnMute)
        topBar.addView(btnList)
        topBar.addView(btnClose)
        videoBox.addView(topBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.VERTICAL
        bottomBar.setBackgroundColor(Ui.SCRIM)

        val infoRow = LinearLayout(this)
        infoRow.orientation = LinearLayout.HORIZONTAL
        infoRow.gravity = Gravity.CENTER_VERTICAL
        infoRow.setPadding(dp(8), dp(2), dp(8), 0)
        timeText = TextView(this)
        timeText.setTextColor(Ui.TEXT)
        timeText.textSize = 11f
        timeText.maxLines = 1
        timeText.text = "00:00 / --:--"
        infoRow.addView(timeText, LinearLayout.LayoutParams(0, WRAP, 1f))
        btnLoop = Ui.iconButton(this, R.drawable.ic_repeat, 30, "Ulangi")
        infoRow.addView(btnLoop)
        speedChip = Ui.roundText(this, "1x")
        val speedLp = LinearLayout.LayoutParams(WRAP, dp(24))
        speedLp.leftMargin = dp(4)
        infoRow.addView(speedChip, speedLp)
        bottomBar.addView(infoRow, LinearLayout.LayoutParams(MATCH, WRAP))

        seek = SeekBar(this)
        seek.max = 1000
        seek.progressTintList = ColorStateList.valueOf(Ui.ACCENT)
        seek.thumbTintList = ColorStateList.valueOf(Ui.ACCENT)
        bottomBar.addView(seek, LinearLayout.LayoutParams(MATCH, WRAP))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val btnPrev = Ui.iconButton(this, R.drawable.ic_prev, 40, "Sebelumnya")
        val btnBack10 = Ui.roundText(this, "-10")
        btnPlay = Ui.iconButton(this, R.drawable.ic_pause, 40, "Putar atau jeda")
        val btnFwd10 = Ui.roundText(this, "+10")
        val btnNext = Ui.iconButton(this, R.drawable.ic_next, 40, "Berikutnya")
        val cells = listOf<View>(btnPrev, btnBack10, btnPlay, btnFwd10, btnNext)
        for (c in cells) {
            val cellLp = LinearLayout.LayoutParams(0, dp(34), 1f)
            if (c is TextView) {
                cellLp.leftMargin = dp(3)
                cellLp.rightMargin = dp(3)
            }
            c.layoutParams = cellLp
            row.addView(c)
        }
        bottomBar.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        videoBox.addView(bottomBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        btnPrev.setOnClickListener { ctl.step(-1); scheduleHide() }
        btnNext.setOnClickListener { ctl.step(1); scheduleHide() }
        btnPlay.setOnClickListener { ctl.togglePlay(); scheduleHide() }
        btnBack10.setOnClickListener { ctl.seekBy(-10000L); updateProgress(); scheduleHide() }
        btnFwd10.setOnClickListener { ctl.seekBy(10000L); updateProgress(); scheduleHide() }
        speedChip.setOnClickListener { ctl.cycleSpeed(); scheduleHide() }
        btnTouch.setOnClickListener { toggleTouchMode() }
        btnLoop.setOnClickListener { ctl.toggleLoop(); scheduleHide() }
        btnMute.setOnClickListener { ctl.toggleMute(); scheduleHide() }
        btnList.setOnClickListener { setListShown(!listShown); scheduleHide() }
        btnClose.setOnClickListener { hidePanel() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val d = ctl.durationMs()
                    if (d > 0L) {
                        ctl.seekToFraction(progress / 1000f)
                        timeText.text = TimeFmt.format(d * progress / 1000L) + " / " + TimeFmt.format(d)
                    }
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                seeking = true
                handler.removeCallbacks(hideRunnable)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                seeking = false
                scheduleHide()
            }
        })

        videoBox.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dDownX = ev.rawX
                    dDownY = ev.rawY
                    dStartX = panelLp.x
                    dStartY = panelLp.y
                    dDragging = false
                    dScaling = false
                    dWasShown = controlsShown
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    dScaling = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dScaling && ev.pointerCount == 1) {
                        val dx = ev.rawX - dDownX
                        val dy = ev.rawY - dDownY
                        if (dDragging || abs(dx) > slop || abs(dy) > slop) {
                            dDragging = true
                            panelLp.x = dStartX + dx.toInt()
                            panelLp.y = dStartY + dy.toInt()
                            clampTo(panelLp, panel.width, panel.height)
                            wm.updateViewLayout(panel, panelLp)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dScaling) {
                        prefs.scale = scale
                    } else if (dDragging) {
                        prefs.panelX = panelLp.x
                        prefs.panelY = panelLp.y
                    } else {
                        setControlsVisible(!dWasShown)
                    }
                }
            }
            true
        }

        buildListSection()
        buildStrip()
        buildNotesSection()
        val vlp = LinearLayout.LayoutParams(dp(200), dp(356))
        vlp.gravity = Gravity.CENTER_HORIZONTAL
        panel.addView(videoBox, vlp)
        val slp = LinearLayout.LayoutParams(dp(200), WRAP)
        slp.gravity = Gravity.CENTER_HORIZONTAL
        slp.topMargin = dp(4)
        panel.addView(strip, slp)
        val llp = LinearLayout.LayoutParams(dp(300), WRAP)
        llp.gravity = Gravity.CENTER_HORIZONTAL
        llp.topMargin = dp(6)
        panel.addView(listSection, llp)
        listSection.visibility = View.GONE
        val nv = notesView
        if (nv != null) {
            val nlp = LinearLayout.LayoutParams(dp(300), WRAP)
            nlp.gravity = Gravity.CENTER_HORIZONTAL
            nlp.topMargin = dp(6)
            panel.addView(nv, nlp)
            nv.visibility = View.GONE
        }

        panelLp = WindowManager.LayoutParams(
            WRAP, WRAP,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        panelLp.gravity = Gravity.TOP or Gravity.START
        panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        val dm = resources.displayMetrics
        val size = videoSizePx()
        panelLp.x = if (prefs.panelX >= 0) prefs.panelX else (dm.widthPixels - size[0]) / 2
        panelLp.y = if (prefs.panelY >= 0) prefs.panelY else dp(72)
    }

    /** Baris tombol di bawah video: Catat, Foto, dan buka daftar Catatan. */
    private fun buildStrip() {
        strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        strip.gravity = Gravity.CENTER_VERTICAL
        strip.background = Ui.rounded(Ui.BG, dp(12).toFloat())
        strip.setPadding(dp(4), dp(4), dp(4), dp(4))
        chipCatat = stripChip("Catat")
        chipFoto = stripChip("Foto")
        chipNotes = stripChip("Catatan")
        Ui.setChipOn(chipCatat, true)
        strip.addView(chipCatat, stripLp(1f))
        strip.addView(chipFoto, stripLp(1f))
        strip.addView(chipNotes, stripLp(1.5f))
        chipCatat.setOnClickListener { onCatat() }
        chipFoto.setOnClickListener { onFoto() }
        chipNotes.setOnClickListener { setNotesShown(!notesShown) }
    }

    private fun stripChip(label: String): TextView {
        val c = Ui.roundText(this, label)
        c.textSize = 11f
        c.maxLines = 1
        c.ellipsize = TextUtils.TruncateAt.END
        c.setPadding(dp(4), 0, dp(4), 0)
        return c
    }

    private fun stripLp(weight: Float): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(0, dp(30), weight)
        lp.leftMargin = dp(3)
        lp.rightMargin = dp(3)
        return lp
    }

    /** Kegagalan membangun fitur catatan tidak boleh menjatuhkan pemutar. */
    private fun buildNotesSection() {
        try {
            val p = NotesPanel(this, notesHost)
            notes = p
            notesView = p.root
        } catch (e: Exception) {
            notes = null
            notesView = null
        }
    }

    private fun buildListSection() {
        listSection = LinearLayout(this)
        listSection.orientation = LinearLayout.VERTICAL
        listSection.background = Ui.rounded(Ui.BG, dp(12).toFloat())
        listSection.setPadding(dp(8), dp(8), dp(8), dp(8))

        urlRow = LinearLayout(this)
        urlRow.orientation = LinearLayout.HORIZONTAL
        urlRow.gravity = Gravity.CENTER_VERTICAL
        urlInput = EditText(this)
        urlInput.hint = "Tautan YouTube / video"
        urlInput.setHintTextColor(Ui.TEXT_DIM)
        urlInput.setTextColor(Ui.TEXT)
        urlInput.textSize = 13f
        urlInput.setSingleLine(true)
        urlInput.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        urlInput.setPadding(dp(10), dp(4), dp(10), dp(4))
        urlInput.background = Ui.rounded(0x33FFFFFF, dp(8).toFloat())
        urlInput.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_DOWN) {
                setPanelFocusable(true)
                v.post {
                    v.requestFocus()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
                }
            }
            false
        }
        urlInput.setOnEditorActionListener { _, _, _ ->
            playUrlFromInput()
            true
        }
        val pasteChip = Ui.chip(this, "Tempel")
        pasteChip.setOnClickListener { pasteUrl() }
        val goChip = Ui.chip(this, "Putar")
        goChip.setOnClickListener { playUrlFromInput() }
        urlRow.addView(urlInput, LinearLayout.LayoutParams(0, dp(38), 1f))
        val pasteLp = LinearLayout.LayoutParams(WRAP, WRAP)
        pasteLp.leftMargin = dp(4)
        urlRow.addView(pasteChip, pasteLp)
        val goLp = LinearLayout.LayoutParams(WRAP, WRAP)
        goLp.leftMargin = dp(4)
        urlRow.addView(goChip, goLp)
        listSection.addView(urlRow, LinearLayout.LayoutParams(MATCH, WRAP))

        folderText = TextView(this)
        folderText.setTextColor(Ui.TEXT)
        folderText.textSize = 12f
        folderText.maxLines = 1
        folderText.ellipsize = TextUtils.TruncateAt.START
        folderText.setPadding(dp(10), dp(8), dp(10), dp(8))
        folderText.background = Ui.rounded(0x33FFFFFF, dp(8).toFloat())
        folderText.setOnClickListener { toggleBrowse() }
        listSection.addView(folderText, LinearLayout.LayoutParams(MATCH, WRAP))

        optionsRow = LinearLayout(this)
        optionsRow.orientation = LinearLayout.HORIZONTAL
        optionsRow.gravity = Gravity.CENTER_VERTICAL
        chipChild = Ui.chip(this, "Subfolder")
        chipSort = Ui.chip(this, "Terbaru")
        val chipReload = Ui.chip(this, "Muat ulang")
        chipChild.setOnClickListener { ctl.toggleChild(); renderList() }
        chipSort.setOnClickListener { ctl.toggleSort(); renderList() }
        chipReload.setOnClickListener { ctl.loadFolder(false) }
        for (c in listOf(chipChild, chipSort, chipReload)) {
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.rightMargin = dp(6)
            optionsRow.addView(c, lp)
        }
        val optLp = LinearLayout.LayoutParams(MATCH, WRAP)
        optLp.topMargin = dp(6)
        listSection.addView(optionsRow, optLp)

        opacityRow = LinearLayout(this)
        opacityRow.orientation = LinearLayout.HORIZONTAL
        opacityRow.gravity = Gravity.CENTER_VERTICAL
        val opLabel = TextView(this)
        opLabel.text = "Opasitas"
        opLabel.setTextColor(Ui.TEXT_DIM)
        opLabel.textSize = 12f
        opLabel.setPadding(dp(4), 0, dp(8), 0)
        opacityRow.addView(opLabel)
        val opSeek = SeekBar(this)
        opSeek.max = 60
        opSeek.progress = prefs.opacity - 40
        opSeek.progressTintList = ColorStateList.valueOf(Ui.ACCENT)
        opSeek.thumbTintList = ColorStateList.valueOf(Ui.ACCENT)
        opSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    prefs.opacity = 40 + progress
                    applyOpacity()
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        opacityRow.addView(opSeek, LinearLayout.LayoutParams(0, WRAP, 1f))
        listSection.addView(opacityRow, LinearLayout.LayoutParams(MATCH, WRAP))

        search = EditText(this)
        search.hint = "Cari video"
        search.setHintTextColor(Ui.TEXT_DIM)
        search.setTextColor(Ui.TEXT)
        search.textSize = 14f
        search.setSingleLine(true)
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        search.setPadding(dp(10), dp(6), dp(10), dp(6))
        search.background = Ui.rounded(0x33FFFFFF, dp(8).toFloat())
        search.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_DOWN) {
                setPanelFocusable(true)
                v.post {
                    v.requestFocus()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
                }
            }
            false
        }
        search.setOnEditorActionListener { _, _, _ ->
            releaseFocus()
            true
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                ctl.setQuery(s?.toString() ?: "")
            }
        })
        val sLp = LinearLayout.LayoutParams(MATCH, dp(40))
        sLp.topMargin = dp(4)
        listSection.addView(search, sLp)

        messageText = TextView(this)
        messageText.setTextColor(Ui.TEXT_DIM)
        messageText.textSize = 12f
        messageText.setPadding(dp(6), dp(8), dp(6), dp(4))
        messageText.visibility = View.GONE
        listSection.addView(messageText, LinearLayout.LayoutParams(MATCH, WRAP))

        listView = ListView(this)
        listView.adapter = adapter
        listView.divider = null
        listView.dividerHeight = 0
        listView.setOnItemClickListener { _, _, position, _ -> onRowClick(position) }
        listSection.addView(listView, LinearLayout.LayoutParams(MATCH, dp(190)))
    }

    private fun wireController() {
        ctl.attach(texture)
        ctl.onList = { renderList() }
        ctl.onState = { updateStateUi() }
        ctl.onTitle = { t -> titleText.text = t }
        ctl.onMode = { youtube -> applyMode(youtube) }
        ctl.onSource = { src -> notes?.bind(src) }
        ctl.onNameKnown = { t -> notes?.setTitle(t) }
        ctl.onAspect = { r ->
            aspect = r.coerceIn(0.3f, 3f)
            if (panelShown) applyVideoSize()
        }
        updateStateUi()
        renderList()
    }

    // ---------- show / hide ----------

    private fun togglePanel() {
        if (panelShown) hidePanel() else showPanel()
    }

    private fun showPanel() {
        if (panelShown) return
        wm.addView(panel, panelLp)
        panelShown = true
        applyOpacity()
        applyVideoSize()
        setControlsVisible(true)
        if (resumeOnShow) {
            ctl.play()
            resumeOnShow = false
        }
    }

    private fun hidePanel() {
        if (!panelShown) return
        releaseFocus()
        resumeOnShow = ctl.wantsPlay()
        ctl.pause()
        handler.removeCallbacks(hideRunnable)
        wm.removeView(panel)
        panelShown = false
    }

    private fun setListShown(show: Boolean) {
        if (show && notesShown) setNotesShown(false)
        listShown = show
        listSection.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) {
            browseMode = false
            releaseFocus()
        }
        updateStateUi()
        applyVideoSize()
        renderList()
    }

    private fun applyOpacity() {
        val a = prefs.opacity / 100f
        panel.alpha = a
        bubble.alpha = a
    }

    // ---------- sizing ----------

    private fun videoSizePx(): IntArray {
        val dm = resources.displayMetrics
        val baseW = if (aspect < 1f) dp(200) else dp(300)
        val maxW = maxOf(dp(150), dm.widthPixels - dp(16))
        var w = (baseW * scale).toInt().coerceIn(dp(150), maxW)
        var h = (w / aspect).toInt()
        val extraH = if (listShown) dp(420) else if (notesShown) dp(370) else 0
        val maxH = dm.heightPixels - dp(120) - dp(44) - extraH
        if (maxH > dp(120) && h > maxH) {
            h = maxH
            w = (h * aspect).toInt()
        }
        return intArrayOf(w, h)
    }

    private fun applyVideoSize() {
        val s = videoSizePx()
        val lp = videoBox.layoutParams as LinearLayout.LayoutParams
        lp.width = s[0]
        lp.height = s[1]
        videoBox.layoutParams = lp
        val slp = strip.layoutParams as LinearLayout.LayoutParams
        slp.width = maxOf(s[0], dp(200))
        strip.layoutParams = slp
        panel.post {
            if (panelShown) {
                clampTo(panelLp, panel.width, panel.height)
                try {
                    wm.updateViewLayout(panel, panelLp)
                } catch (e: IllegalArgumentException) {
                }
            }
        }
    }

    // ---------- controls ----------

    private fun setControlsVisible(show: Boolean) {
        controlsShown = show
        for (v in listOf<View>(topBar, bottomBar)) {
            v.animate().cancel()
            if (show) {
                v.visibility = View.VISIBLE
                v.animate().alpha(1f).setDuration(150).start()
            } else {
                v.animate().alpha(0f).setDuration(200).withEndAction { v.visibility = View.GONE }.start()
            }
        }
        if (show) scheduleHide()
    }

    /** Mode sentuh YouTube: sentuhan diteruskan ke WebView, kontrol tidak disembunyikan. */
    private fun touchMode(): Boolean = ctl.isYoutube && !ctl.yt.container.block

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        if (controlsShown && ctl.isPlayingNow() && !seeking && !touchMode()) {
            handler.postDelayed(hideRunnable, 3000)
        }
    }

    private fun updateStateUi() {
        btnPlay.setImageResource(if (ctl.isPlayingNow()) R.drawable.ic_pause else R.drawable.ic_play)
        btnMute.setImageResource(if (prefs.muted) R.drawable.ic_volume_off else R.drawable.ic_volume)
        Ui.tint(btnLoop, if (prefs.loop) Ui.ACCENT else Ui.TEXT)
        Ui.tint(btnList, if (listShown) Ui.ACCENT else Ui.TEXT)
        val sp = ctl.speed()
        speedChip.text = Speeds.label(sp)
        Ui.setChipOn(speedChip, sp != 1f)
        scheduleHide()
    }

    private fun updateProgress() {
        val d = ctl.durationMs()
        val p = ctl.positionMs()
        if (d > 0L) seek.progress = (p * 1000L / d).toInt().coerceIn(0, 1000)
        timeText.text = TimeFmt.format(p) + " / " + (if (d > 0L) TimeFmt.format(d) else "--:--")
    }

    /** Ganti tampilan antara pemutar biasa (TextureView) dan YouTube (WebView). */
    private fun applyMode(youtube: Boolean) {
        texture.visibility = if (youtube) View.INVISIBLE else View.VISIBLE
        ctl.yt.container.visibility = if (youtube) View.VISIBLE else View.GONE
        ctl.yt.container.block = true
        btnTouch.visibility = if (youtube) View.VISIBLE else View.GONE
        Ui.setChipOn(btnTouch, false)
        updateStateUi()
    }

    private fun toggleTouchMode() {
        val f = ctl.yt.container
        f.block = !f.block
        Ui.setChipOn(btnTouch, !f.block)
        setControlsVisible(true)
    }

    // ---------- kotak tautan ----------

    private fun playUrlFromInput() {
        val text = urlInput.text.toString().trim()
        if (text.isEmpty()) {
            showMessage("Tempel atau ketik tautan dulu.")
            return
        }
        if (ctl.playText(text)) {
            showMessage("")
            releaseFocus()
            scheduleHide()
        } else {
            showMessage("Tautan tidak dikenali. Harus diawali http:// atau https://")
        }
    }

    private fun pasteUrl() {
        setPanelFocusable(true)
        handler.postDelayed({
            var raw: String? = null
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    raw = clip.getItemAt(0).coerceToText(this)?.toString()
                }
            } catch (e: Exception) {
            }
            val t = raw
            releaseFocus()
            if (t == null || t.isBlank()) {
                showMessage("Clipboard kosong atau tidak bisa dibaca.")
            } else {
                urlInput.setText(t.trim())
                showMessage("")
            }
        }, 250)
    }

    // ---------- keyboard focus for the search box ----------

    private fun setPanelFocusable(on: Boolean) {
        if (panelFocusable == on) return
        panelFocusable = on
        panelLp.flags = if (on) {
            panelLp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            panelLp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (panelShown) wm.updateViewLayout(panel, panelLp)
    }

    private fun releaseFocus() {
        search.clearFocus()
        urlInput.clearFocus()
        notes?.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(search.windowToken, 0)
        setPanelFocusable(false)
    }

    // ---------- list and folder browser ----------

    private fun onRowClick(position: Int) {
        if (browseMode) {
            if (position >= 0 && position < browseActions.size) browseActions[position]()
        } else {
            val item = ctl.visible.getOrNull(position)
            if (item != null) ctl.playItem(item)
        }
    }

    private fun renderList() {
        folderText.text = "Folder: " + (if (browseMode) browseDir.path else prefs.folder)
        Ui.setChipOn(chipChild, prefs.child)
        chipSort.text = if (prefs.sortOld) "Terlama" else "Terbaru"
        val busy = if (browseMode) View.GONE else View.VISIBLE
        urlRow.visibility = busy
        optionsRow.visibility = busy
        opacityRow.visibility = busy
        search.visibility = busy
        if (browseMode) {
            renderBrowse()
            return
        }
        val fmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
        val cur = ctl.currentPath
        adapter.rows = ctl.visible.map {
            Row(it.rel, fmt.format(Date(it.modified)) + "  |  " + Formatter.formatShortFileSize(this, it.size), it.path == cur)
        }
        val msg = if (ctl.status.isNotEmpty()) ctl.status
        else if (ctl.visible.isEmpty()) "Tidak ada hasil." else ""
        showMessage(msg)
    }

    private fun showMessage(msg: String) {
        messageText.text = msg
        messageText.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun toggleBrowse() {
        browseMode = !browseMode
        if (browseMode) {
            var d = File(prefs.folder)
            for (i in 0 until 30) {
                if (d.exists() && d.isDirectory) break
                d = d.parentFile ?: File("/storage")
            }
            if (!d.exists() || !d.isDirectory) d = File("/storage")
            browseDir = d
        }
        renderList()
    }

    private fun volumes(): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>()
        val internal = Environment.getExternalStorageDirectory()
        out.add(Pair("Penyimpanan internal", internal))
        for (d in getExternalFilesDirs(null)) {
            if (d == null) continue
            val p = d.absolutePath
            val i = p.indexOf("/Android/data")
            if (i > 0) {
                val root = File(p.substring(0, i))
                if (root.path != internal.path) out.add(Pair("Kartu SD (" + root.name + ")", root))
            }
        }
        return out
    }

    private fun renderBrowse() {
        val rows = ArrayList<Row>()
        val acts = ArrayList<() -> Unit>()
        val here = browseDir
        rows.add(Row("Pilih folder ini", here.path, true))
        acts.add { chooseFolder(here) }
        val parent = here.parentFile
        if (here.path != "/storage" && parent != null) {
            rows.add(Row(".. (naik satu tingkat)", parent.path, false))
            acts.add { browseDir = parent; renderList() }
        }
        if (here.path == "/storage") {
            for (v in volumes()) {
                val target = v.second
                rows.add(Row(v.first, target.path, false))
                acts.add { browseDir = target; renderList() }
            }
        }
        val dirs = here.listFiles()
        if (dirs == null) {
            showMessage("Folder ini tidak bisa dibaca.")
        } else {
            showMessage("")
            val subs = dirs.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
            for (f in subs) {
                rows.add(Row(f.name, "", false))
                acts.add { browseDir = f; renderList() }
            }
        }
        adapter.rows = rows
        browseActions = acts
    }

    private fun chooseFolder(dir: File) {
        browseMode = false
        search.setText("")
        ctl.setFolder(dir.path)
        renderList()
    }

    // ---------- catatan dan foto ----------

    private val notesHost = object : NotesHost {
        override fun positionMs(): Long = ctl.positionMs()

        override fun durationMs(): Long = ctl.durationMs()

        override fun seekAndPlay(ms: Long) {
            ctl.seekToMs(ms)
            ctl.play()
            updateProgress()
            scheduleHide()
        }

        override fun focusInput(v: View) {
            setPanelFocusable(true)
            v.post {
                v.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
            }
        }

        override fun releaseInput() {
            releaseFocus()
        }

        override fun toast(msg: String) {
            showToast(msg)
        }

        override fun copyText(label: String, text: String) {
            copyToClipboard(label, text)
        }

        override fun shareText(subject: String, text: String) {
            shareAsText(subject, text)
        }

        override fun openImage(ref: String) {
            openImageRef(ref)
        }

        override fun onDraft(open: Boolean) {
            onDraftChanged(open)
        }

        override fun onCount(n: Int) {
            onNotesCount(n)
        }
    }

    private fun setNotesShown(show: Boolean) {
        val v = notesView
        if (v == null) {
            if (show) showToast("Fitur catatan tidak tersedia.")
            return
        }
        if (show && listShown) setListShown(false)
        notesShown = show
        v.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) {
            notes?.clearFocus()
            releaseFocus()
        }
        Ui.setChipOn(chipNotes, show)
        applyVideoSize()
    }

    /** Ketuk Catat: jeda video, lalu tulis catatan di waktu yang sedang diputar. */
    private fun onCatat() {
        val n = notes
        if (n == null) {
            showToast("Fitur catatan tidak tersedia.")
            return
        }
        if (ctl.current == null) {
            showToast("Putar video dulu, lalu ketuk Catat.")
            return
        }
        val t = ctl.positionMs()
        setNotesShown(true)
        n.startDraft(t)
    }

    /** Ketuk Foto: simpan gambar frame yang sedang tampil sebagai catatan bergambar. */
    private fun onFoto() {
        val n = notes
        if (n == null) {
            showToast("Fitur catatan tidak tersedia.")
            return
        }
        if (ctl.current == null) {
            showToast("Putar video dulu, lalu ketuk Foto.")
            return
        }
        if (ctl.isYoutube) {
            showToast("Foto untuk video YouTube belum tersedia. Pakai Catat untuk menandai waktunya.")
            return
        }
        if (n.isEditing()) {
            showToast("Simpan atau batalkan ubahan catatan dulu.")
            return
        }
        if (shotBusy) return
        shotBusy = true
        val t = ctl.positionMs()
        ctl.captureFrame { bmp ->
            if (bmp == null) {
                shotBusy = false
                showToast("Gagal mengambil gambar dari video.")
            } else {
                n.addShot(bmp, t) { shotBusy = false }
            }
        }
    }

    private fun onDraftChanged(open: Boolean) {
        if (open) {
            noteResume = ctl.wantsPlay()
            ctl.pause()
            handler.removeCallbacks(hideRunnable)
        } else {
            if (noteResume) ctl.play()
            noteResume = false
            scheduleHide()
        }
    }

    private fun onNotesCount(n: Int) {
        if (::chipNotes.isInitialized) chipNotes.text = NoteLogic.countLabel(n)
    }

    private fun showToast(msg: String) {
        try {
            val len = if (msg.length > 40) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            Toast.makeText(this, msg, len).show()
        } catch (e: Exception) {
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        } catch (e: Exception) {
            showToast("Gagal menyalin ke clipboard.")
        }
    }

    private fun shareAsText(subject: String, text: String) {
        try {
            val send = Intent(Intent.ACTION_SEND)
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_SUBJECT, subject)
            send.putExtra(Intent.EXTRA_TEXT, text)
            val chooser = Intent.createChooser(send, "Bagikan catatan")
            // Jangan tawarkan aplikasi ini sendiri sebagai tujuan.
            chooser.putExtra(
                Intent.EXTRA_EXCLUDE_COMPONENTS,
                arrayOf(ComponentName(this, OpenActivity::class.java))
            )
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(chooser)
        } catch (e: Exception) {
            showToast("Tidak bisa membuka menu Bagikan.")
        }
    }

    private fun openImageRef(ref: String) {
        if (!ref.startsWith("content:")) {
            showToast("Gambar ada di: " + ref)
            return
        }
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(Uri.parse(ref), "image/*")
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
        } catch (e: Exception) {
            showToast("Tidak ada aplikasi untuk membuka gambar.")
        }
    }

    companion object {
        const val ACTION_PLAY = "com.rokhman.floatingplayer.PLAY"
        const val EXTRA_URL = "url"
        const val EXTRA_PATHS = "paths"
        const val EXTRA_NAMES = "names"
        private const val CHANNEL = "floating_player"
        private const val NOTIF_ID = 1
        private const val ACTION_STOP = "com.rokhman.floatingplayer.STOP"
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

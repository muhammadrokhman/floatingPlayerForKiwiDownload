package com.rokhman.floatingplayer

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var overlayStatus: TextView
    private lateinit var storageStatus: TextView
    private lateinit var urlBox: EditText
    private var autoFilled = ""

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun text(content: String, sizeSp: Float, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = content
        t.textSize = sizeSp
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        return t
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { onClick() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(32), dp(20), dp(24))

        col.addView(text("Floating Player", 24f, true))
        col.addView(text("Pemutar video mengambang untuk video dari Kiwi Browser.", 14f, false))

        overlayStatus = text("", 15f, true)
        overlayStatus.setPadding(0, dp(24), 0, 0)
        col.addView(overlayStatus)
        col.addView(button("Izinkan tampil di atas aplikasi lain") { openOverlaySettings() })

        storageStatus = text("", 15f, true)
        storageStatus.setPadding(0, dp(16), 0, 0)
        col.addView(storageStatus)
        col.addView(button("Izinkan akses file") { openStorageSettings() })

        val start = button("Mulai pemutar") { startPlayer() }
        val startLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        startLp.topMargin = dp(28)
        col.addView(start, startLp)
        col.addView(button("Hentikan pemutar") { stopPlayer() })

        val linkTitle = text("Putar dari tautan", 16f, true)
        linkTitle.setPadding(0, dp(24), 0, 0)
        col.addView(linkTitle)
        urlBox = EditText(this)
        urlBox.hint = "Tempel tautan YouTube atau video"
        urlBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        col.addView(urlBox)
        col.addView(button("Putar tautan") { playLink() })

        val shareTitle = text("Dari YouTube atau aplikasi lain", 16f, true)
        shareTitle.setPadding(0, dp(24), 0, 0)
        col.addView(shareTitle)
        col.addView(
            text(
                "1. Bagikan: di YouTube ketuk Bagikan, lalu pilih Floating Player. Bila belum " +
                    "terlihat, geser daftar aplikasi atau ketuk Lainnya.\n" +
                    "2. Salin tautan: ketuk Salin link di YouTube, lalu buka aplikasi ini. " +
                    "Tautan terisi otomatis, tinggal ketuk Putar tautan.\n" +
                    "3. Sorot tautan di aplikasi apa pun (misalnya di chat), lalu pilih " +
                    "Putar di Floating Player dari menu yang muncul.\n" +
                    "4. Android 12 ke atas hanya menawarkan aplikasi yang sudah disetujui untuk " +
                    "membuka tautan web. Agar Floating Player muncul di menu Buka dengan untuk " +
                    "tautan YouTube, ketuk tombol di bawah, pilih Tambahkan tautan, lalu " +
                    "centang youtu.be dan youtube.com.",
                13f,
                false
            )
        )
        if (Build.VERSION.SDK_INT >= 31) {
            col.addView(button("Izinkan buka tautan YouTube") { openLinkSettings() })
        }

        val note = text(
            "Folder bawaan: " + Prefs.DEFAULT_FOLDER + "\n\n" +
                "Catatan: Android 11 ke atas tidak mengizinkan aplikasi lain membaca folder " +
                "Android/data. Bila daftar video kosong, ubah lokasi unduhan Kiwi Browser ke " +
                "folder biasa (misalnya Download di SD card), lalu pilih folder itu dari " +
                "daftar di pemutar.\n\n" +
                "Tautan YouTube diputar lewat pemutar resmi YouTube (maksimal 2x, iklan bisa " +
                "muncul). Tautan video langsung (mp4, m3u8, dan sejenisnya) diputar oleh " +
                "pemutar sendiri sampai 3x.\n\n" +
                "Catatan belajar: ketuk Catat di bawah video untuk menulis catatan bertanda " +
                "waktu (video dijeda otomatis), Foto untuk menyimpan gambar layar video (belum " +
                "untuk YouTube), dan Catatan untuk melihat, mengubah, menyalin, atau membagikan " +
                "catatan sebagai Markdown. Catatan tersimpan di dalam aplikasi; gambar masuk ke " +
                "Galeri (Pictures/FloatingPlayer).",
            13f,
            false
        )
        note.setPadding(0, dp(24), 0, 0)
        col.addView(note)

        val scroll = ScrollView(this)
        scroll.addView(col)
        setContentView(scroll)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        publishShareTarget()
    }

    /** Clipboard hanya boleh dibaca saat aplikasi sedang fokus, jadi dilakukan di sini. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) prefillFromClipboard()
    }

    /** Bila clipboard berisi tautan video dan kotak tautan masih kosong, isi otomatis. */
    private fun prefillFromClipboard() {
        val cur = urlBox.text.toString()
        // Jangan menimpa tautan yang diketik atau ditempel sendiri oleh pengguna.
        if (cur.isNotEmpty() && cur != autoFilled) return
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return
            if (clip.itemCount < 1) return
            val raw = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
            val link = UrlUtil.firstUrl(raw) ?: return
            if (!UrlUtil.looksPlayable(link) || link == cur) return
            urlBox.setText(link)
            autoFilled = link
            Toast.makeText(this, "Tautan dari clipboard ditempel. Ketuk Putar tautan.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
        }
    }

    /** Halaman "Buka secara default" aplikasi ini (Android 12 ke atas) untuk menyetujui tautan YouTube. */
    private fun openLinkSettings() {
        val uri = Uri.parse("package:$packageName")
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, uri))
                return
            }
        } catch (e: Exception) {
        }
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Buka Pengaturan > Aplikasi > Floating Player > Buka secara default.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** Daftarkan target Bagikan langsung supaya Floating Player muncul di baris atas menu Bagikan. */
    private fun publishShareTarget() {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val sm = getSystemService(ShortcutManager::class.java) ?: return
            val b = ShortcutInfo.Builder(this, "play_link")
                .setShortLabel("Floating Player")
                .setLongLabel("Putar di Floating Player")
                .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                .setCategories(setOf("com.rokhman.floatingplayer.category.PLAY_LINK"))
            if (Build.VERSION.SDK_INT >= 30) b.setLongLived(true)
            sm.setDynamicShortcuts(listOf(b.build()))
        } catch (e: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        overlayStatus.text =
            if (hasOverlay()) "Tampil di atas aplikasi lain: aktif" else "Tampil di atas aplikasi lain: belum diizinkan"
        storageStatus.text =
            if (hasStorage()) "Akses file: aktif" else "Akses file: belum diizinkan"
    }

    private fun hasOverlay(): Boolean = Settings.canDrawOverlays(this)

    private fun hasStorage(): Boolean {
        return if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun openOverlaySettings() {
        val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        startActivity(i)
    }

    private fun openStorageSettings() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    private fun startPlayer() {
        if (!hasOverlay()) {
            Toast.makeText(this, "Izinkan tampil di atas aplikasi lain dulu.", Toast.LENGTH_LONG).show()
            return
        }
        if (!hasStorage()) {
            Toast.makeText(this, "Izinkan akses file dulu.", Toast.LENGTH_LONG).show()
            return
        }
        startForegroundService(Intent(this, FloatingService::class.java))
        moveTaskToBack(true)
    }

    private fun stopPlayer() {
        stopService(Intent(this, FloatingService::class.java))
    }

    private fun playLink() {
        if (!hasOverlay()) {
            Toast.makeText(this, "Izinkan tampil di atas aplikasi lain dulu.", Toast.LENGTH_LONG).show()
            return
        }
        val link = UrlUtil.firstUrl(urlBox.text.toString().trim())
        if (link == null) {
            Toast.makeText(this, "Tempel tautan yang diawali http:// atau https://", Toast.LENGTH_LONG).show()
            return
        }
        val i = Intent(this, FloatingService::class.java)
        i.action = FloatingService.ACTION_PLAY
        i.putExtra(FloatingService.EXTRA_URL, link)
        startForegroundService(i)
        moveTaskToBack(true)
    }
}

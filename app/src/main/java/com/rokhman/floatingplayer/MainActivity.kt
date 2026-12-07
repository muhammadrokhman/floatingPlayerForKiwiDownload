package com.rokhman.floatingplayer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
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

        val note = text(
            "Folder bawaan: " + Prefs.DEFAULT_FOLDER + "\n\n" +
                "Catatan: Android 11 ke atas tidak mengizinkan aplikasi lain membaca folder " +
                "Android/data. Bila daftar video kosong, ubah lokasi unduhan Kiwi Browser ke " +
                "folder biasa (misalnya Download di SD card), lalu pilih folder itu dari " +
                "daftar di pemutar.\n\n" +
                "Dari aplikasi lain: buka atau bagikan video, lalu pilih Floating Player. " +
                "Tautan YouTube diputar lewat pemutar resmi YouTube (maksimal 2x, iklan bisa " +
                "muncul). Tautan video langsung (mp4, m3u8, dan sejenisnya) diputar oleh " +
                "pemutar sendiri sampai 3x.",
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

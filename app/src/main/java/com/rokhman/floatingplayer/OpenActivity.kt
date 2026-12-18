package com.rokhman.floatingplayer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast

/**
 * Pintu masuk tanpa tampilan. Muncul di daftar "Buka dengan" dan "Bagikan" aplikasi lain,
 * lalu meneruskan video atau tautan ke FloatingService dan langsung menutup diri.
 */
class OpenActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val src = intent
        if (src == null) {
            finish()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Izinkan \"tampil di atas aplikasi lain\" untuk Floating Player, lalu coba lagi.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))
            )
            finish()
            return
        }

        val urls = ArrayList<String>()
        val uris = ArrayList<Uri>()
        collect(src, urls, uris)

        if (urls.isEmpty() && uris.isEmpty()) {
            Toast.makeText(this, "Tidak ada video atau tautan yang bisa diputar.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (uris.isEmpty()) {
            launch(urls.firstOrNull(), ArrayList(), ArrayList())
            finish()
            return
        }

        // Berkas: izin baca sementara hanya hidup selama activity ini, jadi selesaikan di sini.
        Toast.makeText(this, "Menyiapkan video...", Toast.LENGTH_SHORT).show()
        val ctx = this
        Thread {
            UriResolver.clearShared(ctx)
            val paths = ArrayList<String>()
            val names = ArrayList<String>()
            for (u in uris) {
                val r = try {
                    UriResolver.resolve(ctx, u)
                } catch (e: Exception) {
                    null
                }
                if (r != null) {
                    paths.add(r.path)
                    names.add(r.name)
                }
            }
            main.post {
                if (paths.isEmpty() && urls.isEmpty()) {
                    Toast.makeText(
                        ctx,
                        "Video ini tidak bisa dibuka. Simpan dulu ke penyimpanan, lalu pilih dari daftar pemutar.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    launch(urls.firstOrNull(), paths, names)
                }
                finish()
            }
        }.start()
    }

    private fun collect(src: Intent, urls: MutableList<String>, uris: MutableList<Uri>) {
        val action = src.action
        if (action == Intent.ACTION_VIEW) {
            val d = src.data
            if (d != null) addUri(d, urls, uris)
        } else if (action == Intent.ACTION_SEND) {
            val stream = streamUri(src)
            if (stream != null) {
                addUri(stream, urls, uris)
            } else {
                val u = UrlUtil.firstUrl(src.getStringExtra(Intent.EXTRA_TEXT))
                if (u != null) urls.add(u)
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            for (u in streamUris(src)) addUri(u, urls, uris)
        } else if (action == Intent.ACTION_PROCESS_TEXT) {
            // Menu seleksi teks: tautan yang disorot pengguna di aplikasi lain.
            val selected = src.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            val u = UrlUtil.firstUrl(selected?.toString())
            if (u != null) urls.add(u)
        }
    }

    private fun addUri(u: Uri, urls: MutableList<String>, uris: MutableList<Uri>) {
        val s = u.toString()
        if (UrlUtil.isHttp(s)) urls.add(s) else uris.add(u)
    }

    @Suppress("DEPRECATION")
    private fun streamUri(src: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= 33) {
            src.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            src.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
    }

    @Suppress("DEPRECATION")
    private fun streamUris(src: Intent): List<Uri> {
        val list: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= 33) {
            src.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            src.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        }
        return list ?: emptyList()
    }

    private fun launch(url: String?, paths: ArrayList<String>, names: ArrayList<String>) {
        val i = Intent(this, FloatingService::class.java)
        i.action = FloatingService.ACTION_PLAY
        if (url != null) i.putExtra(FloatingService.EXTRA_URL, url)
        if (paths.isNotEmpty()) {
            i.putStringArrayListExtra(FloatingService.EXTRA_PATHS, paths)
            i.putStringArrayListExtra(FloatingService.EXTRA_NAMES, names)
        }
        try {
            startForegroundService(i)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memulai pemutar: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }
}

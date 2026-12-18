package com.rokhman.floatingplayer

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.BaseColumns
import android.provider.MediaStore
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Gambar yang sudah tersimpan: [ref] berupa content:// (Android 10+) atau path berkas. */
class SavedShot(val ref: String, val name: String)

object ShotSaver {

    private const val MAX_SIDE = 1920

    fun safeName(s: String): String {
        val c = s.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
        val cut = if (c.length > 40) c.substring(0, 40) else c
        return if (cut.isEmpty()) "video" else cut
    }

    /** Simpan ke Galeri (Pictures/FloatingPlayer). Mengembalikan null bila gagal. */
    fun save(ctx: Context, bmp: Bitmap, title: String, tMs: Long): SavedShot? {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "FP_" + safeName(title) + "_" + TimeFmt.format(tMs).replace(':', '-') + "_" + stamp + ".jpg"
        try {
            if (Build.VERSION.SDK_INT >= 29) return saveMediaStore(ctx, bmp, name)
            val base = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: return null
            val dir = File(base, "FloatingPlayer")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, name)
            var ok = false
            FileOutputStream(f).use { out ->
                ok = bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            if (!ok) {
                f.delete()
                return null
            }
            return SavedShot(f.path, name)
        } catch (e: Exception) {
            return null
        }
    }

    private fun saveMediaStore(ctx: Context, bmp: Bitmap, name: String): SavedShot? {
        val values = ContentValues()
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name)
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FloatingPlayer")
        values.put(MediaStore.Images.Media.IS_PENDING, 1)
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        var ok = false
        try {
            val out = resolver.openOutputStream(uri)
            if (out != null) {
                out.use { ok = bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
        } catch (e: Exception) {
            ok = false
        }
        if (!ok) {
            try {
                resolver.delete(uri, null, null)
            } catch (e: Exception) {
            }
            return null
        }
        val done = ContentValues()
        done.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, done, null, null)
        return SavedShot(uri.toString(), name)
    }

    fun delete(ctx: Context, ref: String) {
        try {
            if (ref.startsWith("content:")) {
                ctx.contentResolver.delete(Uri.parse(ref), null, null)
            } else {
                File(ref).delete()
            }
        } catch (e: Exception) {
        }
    }

    fun open(ctx: Context, ref: String): InputStream? {
        return try {
            if (ref.startsWith("content:")) {
                ctx.contentResolver.openInputStream(Uri.parse(ref))
            } else {
                File(ref).inputStream()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Ambil satu frame dari berkas video lokal pada resolusi aslinya (maksimal 1920 px). */
    fun frameFromFile(path: String, posMs: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val b = r.getFrameAtTime(posMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            return if (b == null) null else scaleDown(b)
        } catch (e: Exception) {
            return null
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }

    /** Cek cepat dengan 100 titik contoh: gambar yang hitam semua biasanya tanda gagal menangkap frame. */
    fun looksBlack(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w < 2 || h < 2) return true
        val n = 10
        for (iy in 0 until n) {
            for (ix in 0 until n) {
                val x = (w - 1) * ix / (n - 1)
                val y = (h - 1) * iy / (n - 1)
                val c = bmp.getPixel(x, y)
                val sum = ((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)
                if (sum > 30) return false
            }
        }
        return true
    }

    fun scaleDown(b: Bitmap): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= MAX_SIDE) return b
        val k = MAX_SIDE.toFloat() / m
        val w = (b.width * k).toInt().coerceAtLeast(1)
        val h = (b.height * k).toInt().coerceAtLeast(1)
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        if (s !== b) b.recycle()
        return s
    }

    /** Decode kecil untuk thumbnail. Tidak melempar galat, termasuk kehabisan memori. */
    fun decodeThumb(ctx: Context, ref: String, maxPx: Int): Bitmap? {
        try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            val s1 = open(ctx, ref) ?: return null
            s1.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            opts.inPreferredConfig = Bitmap.Config.RGB_565
            val s2 = open(ctx, ref) ?: return null
            return s2.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (e: Throwable) {
            return null
        }
    }
}

/** Menyimpan teks Markdown ke Documents/FloatingPlayer (Android 10 ke atas lewat MediaStore). */
object MdSaver {
    private const val REL = "Documents/FloatingPlayer/"

    /** Mengembalikan lokasi yang bisa ditampilkan ke pengguna, atau null bila gagal. */
    fun save(ctx: Context, baseName: String, text: String): String? {
        val name = baseName + ".md"
        try {
            if (Build.VERSION.SDK_INT >= 29) return saveMediaStore(ctx, name, text)
            val base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: return null
            val dir = File(base, "FloatingPlayer")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, name)
            f.writeText(text, Charsets.UTF_8)
            return f.path
        } catch (e: Exception) {
            return null
        }
    }

    private fun saveMediaStore(ctx: Context, name: String, text: String): String? {
        val resolver = ctx.contentResolver
        val files = MediaStore.Files.getContentUri("external")
        var found: Uri? = null
        val c = resolver.query(
            files,
            arrayOf(BaseColumns._ID),
            MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
            arrayOf(name, REL),
            null
        )
        if (c != null) {
            try {
                if (c.moveToFirst()) found = ContentUris.withAppendedId(files, c.getLong(0))
            } finally {
                c.close()
            }
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        val old = found
        if (old != null) {
            try {
                val out = resolver.openOutputStream(old, "wt")
                if (out != null) {
                    out.use { it.write(bytes) }
                    return REL + name
                }
            } catch (e: Exception) {
                // Bukan milik aplikasi ini (misalnya setelah pasang ulang): buat berkas baru di bawah.
            }
        }
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/markdown")
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, REL)
        val uri = resolver.insert(files, values) ?: return null
        try {
            val out = resolver.openOutputStream(uri, "wt")
            if (out == null) {
                resolver.delete(uri, null, null)
                return null
            }
            out.use { it.write(bytes) }
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (e2: Exception) {
            }
            return null
        }
        return REL + name
    }
}

/** Memuat thumbnail di latar belakang dan menyimpannya sebentar di memori. */
class ThumbLoader(private val ctx: Context) {
    private val cache = LruCache<String, Bitmap>(32)
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun load(ref: String, view: ImageView, maxPx: Int) {
        view.tag = ref
        val hit = cache.get(ref)
        if (hit != null) {
            view.setImageBitmap(hit)
            return
        }
        view.setImageDrawable(null)
        try {
            io.execute {
                val bmp = ShotSaver.decodeThumb(ctx, ref, maxPx)
                if (bmp != null) cache.put(ref, bmp)
                main.post {
                    if (bmp != null && view.tag == ref) view.setImageBitmap(bmp)
                }
            }
        } catch (e: Exception) {
            // Eksekutor sudah ditutup (layanan berhenti): tidak perlu memuat gambar lagi.
        }
    }

    fun shutdown() {
        io.shutdownNow()
        cache.evictAll()
    }
}

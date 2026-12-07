package com.rokhman.floatingplayer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream

/** Berkas yang siap dibaca pemutar: path lengkap dan nama tampilan. */
class Resolved(val path: String, val name: String)

/**
 * Mengubah Uri yang diterima dari aplikasi lain (content:// atau file://) menjadi path berkas.
 * Izin baca sementara dari aplikasi pengirim hilang begitu activity penerima selesai, jadi
 * semuanya harus diselesaikan selagi activity masih hidup: cari path aslinya, dan bila
 * tidak bisa, salin ke cache aplikasi.
 */
object UriResolver {

    private var seq = 0

    fun resolve(ctx: Context, uri: Uri): Resolved? {
        val name = displayName(ctx, uri)
        val direct = directPath(ctx, uri)
        if (direct != null) return Resolved(direct, name ?: File(direct).name)
        return copyToCache(ctx, uri, name)
    }

    fun clearShared(ctx: Context) {
        val list = File(ctx.cacheDir, "shared").listFiles() ?: return
        for (f in list) f.delete()
    }

    private fun readable(p: String?): String? {
        if (p == null || p.isEmpty()) return null
        val f = File(p)
        return if (f.isFile && f.canRead()) f.path else null
    }

    private fun directPath(ctx: Context, uri: Uri): String? {
        val scheme = uri.scheme ?: return null
        if (scheme == "file") return readable(uri.path)
        if (scheme != "content") return null
        try {
            if (DocumentsContract.isDocumentUri(ctx, uri)) {
                val id = DocumentsContract.getDocumentId(uri)
                val auth = uri.authority ?: ""
                if (auth == "com.android.externalstorage.documents") {
                    val i = id.indexOf(':')
                    if (i > 0) {
                        val vol = id.substring(0, i)
                        val rel = id.substring(i + 1)
                        val root = if (vol.equals("primary", ignoreCase = true)) {
                            Environment.getExternalStorageDirectory().path
                        } else {
                            "/storage/" + vol
                        }
                        val p = readable(root + "/" + rel)
                        if (p != null) return p
                    }
                } else if (auth == "com.android.providers.downloads.documents") {
                    if (id.startsWith("raw:")) {
                        val p = readable(id.substring(4))
                        if (p != null) return p
                    }
                    if (id.startsWith("msf:")) {
                        val n = id.substring(4).toLongOrNull()
                        if (n != null) {
                            val files = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), n)
                            val p = dataColumn(ctx, files)
                            if (p != null) return p
                        }
                    }
                } else if (auth == "com.android.providers.media.documents") {
                    val i = id.indexOf(':')
                    if (i > 0) {
                        val n = id.substring(i + 1).toLongOrNull()
                        if (n != null) {
                            val base = if (id.startsWith("audio")) {
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                            } else {
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                            }
                            val p = dataColumn(ctx, ContentUris.withAppendedId(base, n))
                            if (p != null) return p
                        }
                    }
                }
            }
        } catch (e: Exception) {
        }
        return dataColumn(ctx, uri)
    }

    private fun dataColumn(ctx: Context, uri: Uri): String? {
        try {
            val c = ctx.contentResolver.query(uri, arrayOf("_data"), null, null, null) ?: return null
            c.use {
                if (it.moveToFirst()) {
                    val idx = it.getColumnIndex("_data")
                    if (idx >= 0) return readable(it.getString(idx))
                }
            }
        } catch (e: Exception) {
        }
        return null
    }

    fun displayName(ctx: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            try {
                val c = ctx.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )
                if (c != null) {
                    c.use {
                        if (it.moveToFirst()) {
                            val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) {
                                val n = it.getString(idx)
                                if (n != null && n.isNotEmpty()) return n
                            }
                        }
                    }
                }
            } catch (e: Exception) {
            }
        }
        val last = uri.lastPathSegment ?: return null
        return last.substringAfterLast('/')
    }

    private fun sizeOf(ctx: Context, uri: Uri): Long {
        try {
            val c = ctx.contentResolver.query(
                uri, arrayOf(OpenableColumns.SIZE), null, null, null
            ) ?: return -1L
            c.use {
                if (it.moveToFirst()) {
                    val idx = it.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !it.isNull(idx)) return it.getLong(idx)
                }
            }
        } catch (e: Exception) {
        }
        return -1L
    }

    private fun safeName(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
        val cut = if (cleaned.length > 80) cleaned.substring(cleaned.length - 80) else cleaned
        return if (cut.isEmpty()) "video" else cut
    }

    private fun copyToCache(ctx: Context, uri: Uri, name: String?): Resolved? {
        val dir = File(ctx.cacheDir, "shared")
        if (!dir.exists()) dir.mkdirs()
        seq += 1
        val out = File(dir, "s" + seq + "_" + safeName(name ?: "video"))
        try {
            val size = sizeOf(ctx, uri)
            if (size > 0L && dir.usableSpace < size + 64L * 1024L * 1024L) return null
            val input = ctx.contentResolver.openInputStream(uri) ?: return null
            input.use { src ->
                FileOutputStream(out).use { dst ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        dst.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            out.delete()
            return null
        }
        return Resolved(out.path, name ?: out.name)
    }
}

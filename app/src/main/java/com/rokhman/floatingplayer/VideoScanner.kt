package com.rokhman.floatingplayer

import java.io.File

data class VideoItem(
    val path: String,
    val name: String,
    val rel: String,
    val modified: Long,
    val size: Long
)

class ScanResult(val items: List<VideoItem>, val error: String?)

object VideoScanner {
    private val EXT = setOf("mp4", "mkv", "webm", "3gp", "mov", "m4v", "avi", "ts", "flv")
    private const val MAX_DEPTH = 8
    private const val MAX_ITEMS = 5000

    fun scan(root: File, recursive: Boolean): ScanResult {
        if (!root.exists()) return ScanResult(emptyList(), "Folder tidak ditemukan.")
        if (!root.isDirectory) return ScanResult(emptyList(), "Path ini bukan folder.")
        val top: Array<File>? = root.listFiles()
        if (top == null) {
            return ScanResult(
                emptyList(),
                "Folder tidak bisa dibaca. Android 11 ke atas memblokir folder Android/data milik aplikasi lain."
            )
        }

        val out = ArrayList<VideoItem>()
        val rootPath = root.absolutePath
        val stack = ArrayList<Pair<File, Int>>()
        stack.add(Pair(root, 0))

        while (stack.isNotEmpty() && out.size < MAX_ITEMS) {
            val entry = stack.removeAt(stack.size - 1)
            val dir = entry.first
            val depth = entry.second
            val files: Array<File> = dir.listFiles() ?: continue
            for (f in files) {
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) {
                    if (recursive && depth < MAX_DEPTH) stack.add(Pair(f, depth + 1))
                } else if (f.extension.lowercase() in EXT) {
                    val rel = f.absolutePath.removePrefix(rootPath).trimStart('/')
                    out.add(VideoItem(f.absolutePath, f.name, rel, f.lastModified(), f.length()))
                }
            }
        }
        return ScanResult(out, null)
    }
}

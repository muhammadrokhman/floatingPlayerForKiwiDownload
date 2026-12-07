package com.rokhman.floatingplayer

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("floating_player", Context.MODE_PRIVATE)

    var folder: String
        get() = sp.getString("folder", DEFAULT_FOLDER) ?: DEFAULT_FOLDER
        set(v) { sp.edit().putString("folder", v).apply() }

    var child: Boolean
        get() = sp.getBoolean("child", false)
        set(v) { sp.edit().putBoolean("child", v).apply() }

    var sortOld: Boolean
        get() = sp.getBoolean("sortOld", false)
        set(v) { sp.edit().putBoolean("sortOld", v).apply() }

    var loop: Boolean
        get() = sp.getBoolean("loop", false)
        set(v) { sp.edit().putBoolean("loop", v).apply() }

    var muted: Boolean
        get() = sp.getBoolean("muted", false)
        set(v) { sp.edit().putBoolean("muted", v).apply() }

    var opacity: Int
        get() = sp.getInt("opacity", 100)
        set(v) { sp.edit().putInt("opacity", v).apply() }

    var scale: Float
        get() = sp.getFloat("scale", 1f)
        set(v) { sp.edit().putFloat("scale", v).apply() }

    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) { sp.edit().putFloat("speed", v).apply() }

    var bubbleX: Int
        get() = sp.getInt("bubbleX", -1)
        set(v) { sp.edit().putInt("bubbleX", v).apply() }

    var bubbleY: Int
        get() = sp.getInt("bubbleY", -1)
        set(v) { sp.edit().putInt("bubbleY", v).apply() }

    var panelX: Int
        get() = sp.getInt("panelX", -1)
        set(v) { sp.edit().putInt("panelX", v).apply() }

    var panelY: Int
        get() = sp.getInt("panelY", -1)
        set(v) { sp.edit().putInt("panelY", v).apply() }

    companion object {
        const val DEFAULT_FOLDER =
            "/storage/F30E-1011/Android/data/com.kiwibrowser.browser/files/Download"
    }
}

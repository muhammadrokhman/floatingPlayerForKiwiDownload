package com.rokhman.floatingplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    val BG = 0xF2202124.toInt()
    val ROW_ON = 0x4D8AB4F8
    val TEXT = Color.WHITE
    val TEXT_DIM = 0xB3FFFFFF.toInt()
    val ACCENT = 0xFF8AB4F8.toInt()
    val SCRIM = 0x99000000.toInt()

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun rounded(color: Int, radiusPx: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = radiusPx
        return d
    }

    fun oval(color: Int): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.OVAL
        d.setColor(color)
        return d
    }

    fun iconButton(ctx: Context, res: Int, sizeDp: Int, description: String): ImageButton {
        val b = ImageButton(ctx)
        b.setImageResource(res)
        b.setBackgroundColor(Color.TRANSPARENT)
        b.scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        b.contentDescription = description
        val p = dp(ctx, 6)
        b.setPadding(p, p, p, p)
        b.layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        b.imageTintList = ColorStateList.valueOf(TEXT)
        return b
    }

    fun tint(b: ImageButton, color: Int) {
        b.imageTintList = ColorStateList.valueOf(color)
    }

    fun chip(ctx: Context, label: String): TextView {
        val t = TextView(ctx)
        t.text = label
        t.setTextColor(TEXT)
        t.textSize = 12f
        t.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
        t.background = rounded(0x33FFFFFF, dp(ctx, 14).toFloat())
        return t
    }

    fun setChipOn(t: TextView, on: Boolean) {
        val ctx = t.context
        t.background = rounded(if (on) 0x668AB4F8 else 0x33FFFFFF, dp(ctx, 14).toFloat())
    }

    /** Tombol teks kecil berlatar bulat, dipakai untuk -10, +10, kecepatan. */
    fun roundText(ctx: Context, label: String): TextView {
        val t = TextView(ctx)
        t.text = label
        t.setTextColor(TEXT)
        t.textSize = 12f
        t.gravity = android.view.Gravity.CENTER
        t.setTypeface(t.typeface, android.graphics.Typeface.BOLD)
        t.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0)
        t.background = rounded(0x33FFFFFF, dp(ctx, 14).toFloat())
        return t
    }
}

/**
 * Pembungkus WebView. Saat [block] aktif, semua sentuhan dicegat dan ditolak, sehingga
 * tidak sampai ke WebView dan jatuh ke VideoBox di belakangnya (geser, cubit, ketuk).
 */
class BlockFrame(ctx: Context) : FrameLayout(ctx) {
    var block = true

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = block

    override fun onTouchEvent(event: MotionEvent): Boolean = false
}

class PanelRoot(ctx: Context, private val onBack: () -> Unit) : LinearLayout(ctx) {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

class VideoBox(ctx: Context) : FrameLayout(ctx) {
    var onAnyTouch: (() -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onAnyTouch?.invoke()
        return super.dispatchTouchEvent(ev)
    }
}

class Row(val title: String, val subtitle: String, val highlighted: Boolean)

class RowAdapter(private val ctx: Context) : BaseAdapter() {
    var rows: List<Row> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): Any = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val box: LinearLayout
        val title: TextView
        val sub: TextView
        if (convertView is LinearLayout) {
            box = convertView
            title = box.getChildAt(0) as TextView
            sub = box.getChildAt(1) as TextView
        } else {
            box = LinearLayout(ctx)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 8), Ui.dp(ctx, 10), Ui.dp(ctx, 8))
            title = TextView(ctx)
            title.setTextColor(Ui.TEXT)
            title.textSize = 13f
            title.maxLines = 1
            title.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            sub = TextView(ctx)
            sub.setTextColor(Ui.TEXT_DIM)
            sub.textSize = 11f
            sub.maxLines = 1
            box.addView(title)
            box.addView(sub)
        }
        val row = rows[position]
        title.text = row.title
        sub.text = row.subtitle
        sub.visibility = if (row.subtitle.isEmpty()) View.GONE else View.VISIBLE
        box.setBackgroundColor(if (row.highlighted) Ui.ROW_ON else Color.TRANSPARENT)
        return box
    }
}

package com.pocketdigicam.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import java.util.Calendar

/** Text shown by the orange date stamp, e.g. "07 12 26  14:05". */
object DateStampText {
    fun format(calendar: Calendar): String = String.format(
        "%02d %02d %02d  %02d:%02d",
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH),
        calendar.get(Calendar.YEAR) % 100,
        calendar.get(Calendar.HOUR_OF_DAY),
        calendar.get(Calendar.MINUTE),
    )
}

/** Seven-segment glyph table. Bit 0 = a (top) … bit 6 = g (middle), as on classic LCD counters. */
object SevenSegment {
    private const val A = 1
    private const val B = 2
    private const val C = 4
    private const val D = 8
    private const val E = 16
    private const val F = 32
    private const val G = 64

    private val masks = intArrayOf(
        A or B or C or D or E or F,          // 0
        B or C,                              // 1
        A or B or D or E or G,               // 2
        A or B or C or D or G,               // 3
        B or C or F or G,                    // 4
        A or C or D or F or G,               // 5
        A or C or D or E or F or G,          // 6
        A or B or C,                         // 7
        A or B or C or D or E or F or G,     // 8
        A or B or C or D or F or G,          // 9
    )

    fun mask(digit: Int): Int {
        require(digit in 0..9) { "digit out of range: $digit" }
        return masks[digit]
    }

    fun isLit(digit: Int, segment: Int): Boolean = mask(digit) and (1 shl segment) != 0
}

/**
 * Draws stamp text as orange seven-segment digits with a faint unlit ghost behind them and a
 * soft glow, on a transparent bitmap with premultiplied alpha, ready for the GL overlay pass.
 */
object DateStampRenderer {
    private const val ORANGE = 0xFFFF8A1F.toInt()
    private const val GHOST = 0x22FF8A1F

    /** @param digitHeight height of one digit in pixels. */
    fun render(text: String, digitHeight: Int): Bitmap {
        val digitW = (digitHeight * 0.58f).toInt()
        val gap = (digitHeight * 0.16f).toInt()
        val colonW = (digitHeight * 0.22f).toInt()
        val spaceW = (digitHeight * 0.36f).toInt()
        val width = text.sumOf { ch ->
            when (ch) {
                ':' -> colonW + gap
                ' ' -> spaceW
                else -> digitW + gap
            }
        } + digitHeight / 4
        val bitmap = Bitmap.createBitmap(width, digitHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ORANGE
            maskFilter = BlurMaskFilter(digitHeight * 0.08f, BlurMaskFilter.Blur.NORMAL)
            alpha = 150
        }
        val lit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE }
        val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GHOST }

        var x = 0f
        val t = digitHeight * 0.13f
        for (ch in text) {
            when {
                ch.isDigit() -> {
                    val d = ch - '0'
                    for (seg in 0 until 7) drawSegment(canvas, x, digitW.toFloat(), digitHeight.toFloat(), t, seg, ghost)
                    for (seg in 0 until 7) if (SevenSegment.isLit(d, seg)) {
                        drawSegment(canvas, x, digitW.toFloat(), digitHeight.toFloat(), t, seg, glow)
                        drawSegment(canvas, x, digitW.toFloat(), digitHeight.toFloat(), t, seg, lit)
                    }
                    x += digitW + gap
                }
                ch == ':' -> {
                    val dot = colonW * 0.5f
                    val cx = x + colonW / 2f
                    canvas.drawCircle(cx, digitHeight * 0.33f, dot, glow)
                    canvas.drawCircle(cx, digitHeight * 0.33f, dot, lit)
                    canvas.drawCircle(cx, digitHeight * 0.67f, dot, glow)
                    canvas.drawCircle(cx, digitHeight * 0.67f, dot, lit)
                    x += colonW + gap
                }
                else -> x += spaceW
            }
        }
        return bitmap
    }

    /** Segments are rectangles inside a digit cell of size (w, h) with bar thickness t. */
    private fun drawSegment(c: Canvas, x: Float, w: Float, h: Float, t: Float, seg: Int, paint: Paint) {
        val mid = h / 2f
        val rect = when (seg) {
            0 -> floatArrayOf(x + t, 0f, x + w - t, t)                           // a
            1 -> floatArrayOf(x + w - t, t, x + w, mid - t / 2f)                 // b
            2 -> floatArrayOf(x + w - t, mid + t / 2f, x + w, h - t)             // c
            3 -> floatArrayOf(x + t, h - t, x + w - t, h)                        // d
            4 -> floatArrayOf(x, mid + t / 2f, x + t, h - t)                     // e
            5 -> floatArrayOf(x, t, x + t, mid - t / 2f)                         // f
            else -> floatArrayOf(x + t, mid - t / 2f, x + w - t, mid + t / 2f)   // g
        }
        c.drawRect(rect[0], rect[1], rect[2], rect[3], paint)
    }
}

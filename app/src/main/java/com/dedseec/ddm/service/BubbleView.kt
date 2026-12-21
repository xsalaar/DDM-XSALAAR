package com.dedseec.ddm.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.min

/**
 * What the floating bubble draws.
 *
 * Three states, and it finds its own way back to the first:
 *  - idle      : the DDM mark, mostly see-through, so it sits over another app without being in the way
 *  - working   : a ring filling up with the live percentage in the middle, and a little more solid so
 *                the number stays readable over whatever is behind it
 *  - held      : the same ring, dimmed, with a pause bar or a stop square instead of the number
 *
 * Drawn rather than assembled from child views: it is a 44dp circle that repaints a few times a second
 * for as long as a download runs, and a canvas costs far less than a layout pass each time.
 */
class BubbleView(ctx: Context) : View(ctx) {

    enum class Mode { IDLE, WORKING, PAUSED, STOPPED }

    private val density = resources.displayMetrics.density

    /** 0..1, or -1 when the size isn't known yet and the ring should sweep instead. */
    var progress: Float = 0f
        set(v) {
            val n = if (v < 0f) -1f else v.coerceIn(0f, 1f)
            if (n != field) {
                field = n
                invalidate()
            }
        }

    var mode: Mode = Mode.IDLE
        set(v) {
            if (v != field) {
                field = v
                alpha = opacityFor(v)
                invalidate()
            }
        }

    /** How many downloads are going, shown as a small count when more than one. */
    var count: Int = 0
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    init {
        alpha = opacityFor(Mode.IDLE)
        contentDescription = "DDM: download the copied link"
    }

    // See-through when there is nothing to report, firmer when it is saying something. Never fully
    // opaque: it is sitting on top of someone else's app.
    private fun opacityFor(m: Mode) = when (m) {
        Mode.IDLE -> 0.62f
        Mode.WORKING -> 0.88f
        Mode.PAUSED, Mode.STOPPED -> 0.78f
    }

    private val lime = Color.parseColor("#C6F432")
    private val ink = Color.parseColor("#0E1014")

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#33C6F432")
        strokeCap = Paint.Cap.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = lime
        strokeCap = Paint.Cap.ROUND
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lime }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lime
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lime }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val arc = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = min(w, h) / 2f
        val cx = w / 2f
        val cy = h / 2f
        val stroke = 3f * density
        track.strokeWidth = stroke
        ring.strokeWidth = stroke

        canvas.drawCircle(cx, cy, r - stroke / 2f, fill)

        if (mode == Mode.IDLE) {
            drawArrow(canvas, cx, cy, r)
            drawCount(canvas, w, r)
            return
        }

        val inset = stroke / 2f + 0.5f
        arc.set(inset, inset, w - inset, h - inset)
        canvas.drawCircle(cx, cy, r - inset, track)

        val dim = mode != Mode.WORKING
        ring.alpha = if (dim) 120 else 255
        if (progress < 0f) {
            // Size unknown: a quarter-ring parked at the top rather than a number that would be a guess.
            canvas.drawArc(arc, -90f, 90f, false, ring)
        } else {
            canvas.drawArc(arc, -90f, 360f * progress, false, ring)
        }

        when (mode) {
            Mode.WORKING -> {
                if (progress < 0f) {
                    drawArrow(canvas, cx, cy, r)
                } else {
                    // No "%" sign: at this size the digits need the room more than the symbol does.
                    label.textSize = if (progress >= 0.995f) r * 0.62f else r * 0.72f
                    val text = (progress * 100).toInt().coerceIn(0, 100).toString()
                    canvas.drawText(text, cx, cy - (label.descent() + label.ascent()) / 2f, label)
                }
            }
            Mode.PAUSED -> {
                val bw = r * 0.16f
                val bh = r * 0.52f
                val gap = r * 0.18f
                glyph.alpha = 220
                canvas.drawRoundRect(cx - gap - bw, cy - bh / 2f, cx - gap, cy + bh / 2f, bw / 2f, bw / 2f, glyph)
                canvas.drawRoundRect(cx + gap, cy - bh / 2f, cx + gap + bw, cy + bh / 2f, bw / 2f, bw / 2f, glyph)
            }
            Mode.STOPPED -> {
                val s = r * 0.42f
                glyph.alpha = 220
                canvas.drawRoundRect(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f, s * 0.22f, s * 0.22f, glyph)
            }
            Mode.IDLE -> Unit
        }
        drawCount(canvas, w, r)
    }

    /** The resting mark: a download arrow. */
    private fun drawArrow(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        glyph.alpha = 255
        val stem = r * 0.10f
        val top = cy - r * 0.46f
        val mid = cy + r * 0.06f
        canvas.drawRoundRect(cx - stem / 2f, top, cx + stem / 2f, mid, stem / 2f, stem / 2f, glyph)
        val head = android.graphics.Path().apply {
            moveTo(cx, cy + r * 0.40f)
            lineTo(cx - r * 0.30f, mid - stem / 2f)
            lineTo(cx + r * 0.30f, mid - stem / 2f)
            close()
        }
        canvas.drawPath(head, glyph)
        canvas.drawRoundRect(cx - r * 0.34f, cy + r * 0.52f, cx + r * 0.34f, cy + r * 0.64f, stem / 2f, stem / 2f, glyph)
    }

    /** A small count when several downloads are going, so the one ring isn't misread as the only one. */
    private fun drawCount(canvas: Canvas, w: Float, r: Float) {
        if (count < 2) return
        val br = r * 0.34f
        val bx = w - br - 1f * density
        val by = br + 1f * density
        canvas.drawCircle(bx, by, br, badge)
        badgeText.textSize = br * 1.25f
        val t = if (count > 9) "9+" else count.toString()
        canvas.drawText(t, bx, by - (badgeText.descent() + badgeText.ascent()) / 2f, badgeText)
    }
}

package com.copydeep.keyslate.feature.appearance

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.SquircleShapePaths
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class DeckGlyphKind { BENCH, CANVAS, SUN, MOON, GITHUB, BILIBILI }

/**
 * Renders the real adaptive launcher icon (`ic_launcher_background` + `ic_launcher_foreground`)
 * cropped to Android's canonical 72/108 safe zone inside a continuous squircle frame.
 */
internal class AboutBrandIconView(
    context: Context,
    initialMetrics: UiMetrics,
) : View(context) {
    private val bgDrawable: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_launcher_background)?.mutate()
    private val fgDrawable: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.mutate()
    private val clipPath = Path()
    private val borderPath = Path()
    private val rect = RectF()
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var metrics: UiMetrics = initialMetrics
    private var borderColor: Int = Color.TRANSPARENT
    private var cachedW: Int = 0
    private var cachedH: Int = 0
    private var cachedStrokePx: Float = -1f

    fun updateStyle(uiMetrics: UiMetrics, strokeColor: Int) {
        metrics = uiMetrics
        borderColor = strokeColor
        invalidate()
    }

    private fun ensureGeometry() {
        val strokePx = metrics.strokePx(StrokeTokens.SUBTLE)
        if (cachedW == width && cachedH == height && cachedStrokePx == strokePx) return
        cachedW = width
        cachedH = height
        cachedStrokePx = strokePx
        val w = width.toFloat()
        val h = height.toFloat()
        val radiusPx = minOf(w, h) * 0.25f
        rect.set(0f, 0f, w, h)
        SquircleShapePaths.buildSquircleForRadius(clipPath, rect, radiusPx)
        val half = strokePx * 0.5f
        rect.set(half, half, w - half, h - half)
        SquircleShapePaths.buildSquircleForRadius(borderPath, rect, (radiusPx - half).coerceAtLeast(0f))
        // Adaptive icon safe zone is 72/108 -> expand layer bounds by 0.25 * size on each side.
        val bleedW = (w * 0.25f).roundToInt()
        val bleedH = (h * 0.25f).roundToInt()
        bgDrawable?.setBounds(-bleedW, -bleedH, width + bleedW, height + bleedH)
        fgDrawable?.setBounds(-bleedW, -bleedH, width + bleedW, height + bleedH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        ensureGeometry()

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)
        bgDrawable?.draw(canvas)
        fgDrawable?.draw(canvas)
        canvas.restoreToCount(saveCount)

        if (Color.alpha(borderColor) > 0) {
            borderPaint.color = borderColor
            borderPaint.strokeWidth = cachedStrokePx
            canvas.drawPath(borderPath, borderPaint)
        }
    }
}

/**
 * DPI-immune crisp vector glyph renderer for Control Deck quick action pills and About links.
 */
internal class DeckGlyphView(
    context: Context,
    initialKind: DeckGlyphKind,
    initialMetrics: UiMetrics,
) : View(context) {

    var metrics: UiMetrics = initialMetrics
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var sizePt: Float = 14f
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var kind: DeckGlyphKind = initialKind
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var iconColor: Int = Color.BLACK
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val cutRect = RectF()
    private val path = Path()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = metrics.px(sizePt)
        setMeasuredDimension(s, s)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        strokePaint.color = iconColor
        strokePaint.strokeWidth = metrics.pxF(if (sizePt <= 14f) 1.45f else 1.6f)

        when (kind) {
            DeckGlyphKind.BENCH -> {
                val gap = w * 0.14f
                val pad = w * 0.10f
                val cell = (w - pad * 2f - gap) / 2f
                val cr = w * 0.11f
                for (row in 0..1) {
                    for (col in 0..1) {
                        val l = pad + col * (cell + gap)
                        val t = pad + row * (cell + gap)
                        rect.set(l, t, l + cell, t + cell)
                        SquircleShapePaths.buildSquircleForRadius(path, rect, cr)
                        canvas.drawPath(path, strokePaint)
                    }
                }
            }
            DeckGlyphKind.CANVAS -> {
                val pad = w * 0.09f
                rect.set(pad, pad + h * 0.05f, w - pad, h - pad - h * 0.05f)
                SquircleShapePaths.buildSquircleForRadius(path, rect, w * 0.17f)
                canvas.drawPath(path, strokePaint)
                val cx = w * 0.34f
                canvas.drawLine(cx, h * 0.32f, cx, h * 0.68f, strokePaint)
                canvas.drawLine(w * 0.50f, h * 0.42f, w * 0.74f, h * 0.42f, strokePaint)
                canvas.drawLine(w * 0.50f, h * 0.58f, w * 0.66f, h * 0.58f, strokePaint)
            }
            DeckGlyphKind.SUN -> {
                val cx = w / 2f
                val cy = h / 2f
                canvas.drawCircle(cx, cy, w * 0.20f, strokePaint)
                val innerR = w * 0.33f
                val outerR = w * 0.45f
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val dx = cos(rad).toFloat()
                    val dy = sin(rad).toFloat()
                    canvas.drawLine(cx + dx * innerR, cy + dy * innerR, cx + dx * outerR, cy + dy * outerR, strokePaint)
                }
            }
            DeckGlyphKind.MOON -> {
                val cx = w * 0.505f
                val cy = h * 0.495f
                val r = w * 0.39f
                val cutR = r * 0.84f
                val offsetDist = r * 0.48f
                val dirDeg = -45.0
                val dirRad = Math.toRadians(dirDeg)
                val cutCx = cx + (offsetDist * cos(dirRad)).toFloat()
                val cutCy = cy + (offsetDist * sin(dirRad)).toFloat()

                val cosAlpha = ((r * r + offsetDist * offsetDist - cutR * cutR) / (2f * r * offsetDist))
                    .toDouble().coerceIn(-1.0, 1.0)
                val alphaDeg = Math.toDegrees(acos(cosAlpha))
                val cosBeta = ((cutR * cutR + offsetDist * offsetDist - r * r) / (2f * cutR * offsetDist))
                    .toDouble().coerceIn(-1.0, 1.0)
                val betaDeg = Math.toDegrees(acos(cosBeta))

                rect.set(cx - r, cy - r, cx + r, cy + r)
                cutRect.set(cutCx - cutR, cutCy - cutR, cutCx + cutR, cutCy + cutR)
                path.reset()
                path.arcTo(rect, (dirDeg + alphaDeg).toFloat(), (360.0 - 2.0 * alphaDeg).toFloat(), true)
                path.arcTo(cutRect, (dirDeg + 180.0 + betaDeg).toFloat(), (-2.0 * betaDeg).toFloat(), false)
                path.close()
                canvas.drawPath(path, strokePaint)
            }
            DeckGlyphKind.GITHUB -> {
                val u = minOf(w, h) / 24f
                val ox = (w - 24f * u) * 0.5f
                val oy = (h - 24f * u) * 0.5f
                path.reset()
                path.moveTo(ox + 15f * u, oy + 21f * u)
                path.lineTo(ox + 15f * u, oy + 17.6f * u)
                path.cubicTo(
                    ox + 15.1f * u, oy + 16.3f * u,
                    ox + 14.7f * u, oy + 15.2f * u,
                    ox + 14f * u, oy + 14.5f * u,
                )
                path.cubicTo(
                    ox + 17.1f * u, oy + 14.2f * u,
                    ox + 20f * u, oy + 12.6f * u,
                    ox + 20f * u, oy + 9.2f * u,
                )
                path.cubicTo(
                    ox + 20f * u, oy + 7.7f * u,
                    ox + 19.5f * u, oy + 6.4f * u,
                    ox + 18.7f * u, oy + 5.5f * u,
                )
                path.cubicTo(
                    ox + 19.1f * u, oy + 4.3f * u,
                    ox + 19f * u, oy + 3.1f * u,
                    ox + 18.6f * u, oy + 2.3f * u,
                )
                path.cubicTo(
                    ox + 17.7f * u, oy + 2.3f * u,
                    ox + 16.5f * u, oy + 2.8f * u,
                    ox + 15.7f * u, oy + 3.6f * u,
                )
                path.cubicTo(
                    ox + 13.3f * u, oy + 3.0f * u,
                    ox + 10.7f * u, oy + 3.0f * u,
                    ox + 8.3f * u, oy + 3.6f * u,
                )
                path.cubicTo(
                    ox + 7.5f * u, oy + 2.8f * u,
                    ox + 6.3f * u, oy + 2.3f * u,
                    ox + 5.4f * u, oy + 2.3f * u,
                )
                path.cubicTo(
                    ox + 5.0f * u, oy + 3.1f * u,
                    ox + 4.9f * u, oy + 4.3f * u,
                    ox + 5.3f * u, oy + 5.5f * u,
                )
                path.cubicTo(
                    ox + 4.5f * u, oy + 6.4f * u,
                    ox + 4f * u, oy + 7.7f * u,
                    ox + 4f * u, oy + 9.2f * u,
                )
                path.cubicTo(
                    ox + 4f * u, oy + 12.6f * u,
                    ox + 6.9f * u, oy + 14.2f * u,
                    ox + 10f * u, oy + 14.5f * u,
                )
                path.cubicTo(
                    ox + 9.3f * u, oy + 15.2f * u,
                    ox + 8.9f * u, oy + 16.3f * u,
                    ox + 9f * u, oy + 17.6f * u,
                )
                path.lineTo(ox + 9f * u, oy + 21f * u)
                path.moveTo(ox + 9f * u, oy + 18.2f * u)
                path.cubicTo(
                    ox + 5.5f * u, oy + 19.5f * u,
                    ox + 4.8f * u, oy + 16.6f * u,
                    ox + 2.6f * u, oy + 16.3f * u,
                )
                canvas.drawPath(path, strokePaint)
            }
            DeckGlyphKind.BILIBILI -> {
                // Classic minimal Bilibili TV: angled antennas + squircle screen + cute eyes
                canvas.drawLine(w * 0.30f, h * 0.13f, w * 0.43f, h * 0.28f, strokePaint)
                canvas.drawLine(w * 0.70f, h * 0.13f, w * 0.57f, h * 0.28f, strokePaint)
                rect.set(w * 0.10f, h * 0.29f, w * 0.90f, h * 0.87f)
                SquircleShapePaths.buildSquircleForRadius(path, rect, w * 0.18f)
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(w * 0.35f, h * 0.51f, w * 0.35f, h * 0.65f, strokePaint)
                canvas.drawLine(w * 0.65f, h * 0.51f, w * 0.65f, h * 0.65f, strokePaint)
            }
        }
    }
}

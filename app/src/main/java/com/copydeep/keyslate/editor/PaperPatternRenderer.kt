package com.copydeep.keyslate.editor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.widget.EditText
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.SurfacePalette
import com.copydeep.keyslate.design.UiMetrics
import kotlin.math.ceil

/**
 * Decoupled renderer for whiteboard paper patterns (ruled baseline paper scrolled 1:1 with text)
 * and adaptive high-contrast capsule vertical scrollbars.
 */
class PaperPatternRenderer(
    private val host: EditText,
    initialMetrics: UiMetrics? = null,
) {
    var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(host.context)
        set(value) {
            if (field != value) {
                field = value
                lastScrollbarDarkBg = null
                lastScrollbarBgColor?.let { applyAdaptiveScrollbar(it) }
                host.invalidate()
            }
        }

    var pattern: CanvasPattern = CanvasPattern.NONE
        private set

    private var backgroundColor: Int = Color.WHITE
    private var lastScrollbarDarkBg: Boolean? = null
    private var lastScrollbarBgColor: Int? = null
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fontMetrics = Paint.FontMetrics()

    fun applyPattern(nextPattern: CanvasPattern, canvasBgColor: Int) {
        if (pattern != nextPattern || backgroundColor != canvasBgColor) {
            pattern = nextPattern
            backgroundColor = canvasBgColor
            host.invalidate()
        }
    }

    fun applyAdaptiveScrollbar(canvasBgColor: Int) {
        lastScrollbarBgColor = canvasBgColor
        val isDarkBg = ColorMath.isDark(canvasBgColor)
        if (lastScrollbarDarkBg == isDarkBg) return
        lastScrollbarDarkBg = isDarkBg

        val thumbWidth = metrics.px(3f).coerceAtLeast(2)
        val thumbColor = if (isDarkBg) {
            SurfacePalette.SCROLLBAR_ON_DARK
        } else {
            SurfacePalette.SCROLLBAR_ON_LIGHT
        }
        val thumbDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = thumbWidth / 2f
            setColor(thumbColor)
            setSize(thumbWidth, -1)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            host.verticalScrollbarThumbDrawable = thumbDrawable
            host.verticalScrollbarTrackDrawable = null
        }
        host.scrollBarSize = thumbWidth
        host.isScrollbarFadingEnabled = true
        host.scrollBarDefaultDelayBeforeFade = 450
        host.scrollBarFadeDuration = 280
        host.invalidate()
    }

    fun drawUnderText(canvas: Canvas) {
        if (pattern == CanvasPattern.NONE || host.width <= 0 || host.height <= 0) return

        val clipLeft = (host.scrollX + host.totalPaddingLeft).toFloat()
        val clipRight = (host.scrollX + host.width - host.totalPaddingRight).toFloat()
        val clipTop = (host.scrollY + host.extendedPaddingTop).toFloat()
        val clipBottom = (host.scrollY + host.height - host.extendedPaddingBottom).toFloat()
        if (clipRight <= clipLeft || clipBottom <= clipTop) return

        val isDarkBg = ColorMath.isDark(backgroundColor)
        val saveCount = canvas.save()
        try {
            canvas.clipRect(clipLeft, clipTop, clipRight, clipBottom)
            when (pattern) {
                CanvasPattern.NONE -> Unit
                CanvasPattern.RULED -> drawRuledPaper(canvas, clipLeft, clipTop, clipRight, clipBottom, isDarkBg)
            }
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    private fun drawRuledPaper(
        canvas: Canvas,
        clipLeft: Float,
        clipTop: Float,
        clipRight: Float,
        clipBottom: Float,
        isDarkBg: Boolean,
    ) {
        val strokeW = metrics.strokePx(StrokeTokens.SUBTLE)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = strokeW
        linePaint.color = if (isDarkBg) SurfacePalette.RULED_LINE_ON_DARK else SurfacePalette.RULED_LINE_ON_LIGHT

        host.paint.getFontMetrics(fontMetrics)
        val textLayout = host.layout
        val baseStep = (host.paint.fontSpacing * host.lineSpacingMultiplier + host.lineSpacingExtra)
            .coerceAtLeast(metrics.pxF(12f))
        val lineDrop = fontMetrics.descent + metrics.pxF(3f)

        if (textLayout != null && textLayout.lineCount > 0) {
            val tailStep = if (textLayout.lineCount >= 2) {
                val lastIdx = textLayout.lineCount - 1
                val delta = (textLayout.getLineBaseline(lastIdx) - textLayout.getLineBaseline(lastIdx - 1)).toFloat()
                if (delta > baseStep * 0.5f) delta else baseStep
            } else {
                baseStep
            }
            val verticalOffset = host.extendedPaddingTop + computeVerticalGravityOffset(textLayout.height.toFloat())
            val firstVisLine = textLayout.getLineForVertical(
                (clipTop - verticalOffset - tailStep).toInt().coerceAtLeast(0),
            )
            val lastVisLine = textLayout.getLineForVertical(
                (clipBottom - verticalOffset + tailStep).toInt().coerceAtLeast(0),
            ).coerceAtMost(textLayout.lineCount - 1)

            var firstLineY: Float? = null
            var lastLineY: Float? = null
            for (line in firstVisLine..lastVisLine) {
                val baseline = verticalOffset + textLayout.getLineBaseline(line)
                val lineBottom = verticalOffset + textLayout.getLineBottom(line)
                val y = if (line < textLayout.lineCount - 1) {
                    (baseline + lineDrop).coerceAtMost(lineBottom - metrics.pxF(1f))
                } else {
                    val rawLastY = baseline + lineDrop
                    if (baseline <= clipBottom && rawLastY > clipBottom) {
                        (clipBottom - strokeW).coerceAtLeast(baseline)
                    } else {
                        rawLastY
                    }
                }
                if (firstLineY == null) firstLineY = y
                lastLineY = y
                if (y >= clipTop && y <= clipBottom) {
                    canvas.drawLine(clipLeft, y, clipRight, y, linePaint)
                }
            }

            val tailAnchor = if (lastVisLine == textLayout.lineCount - 1 && lastLineY != null) {
                lastLineY
            } else {
                val lastIdx = textLayout.lineCount - 1
                verticalOffset + textLayout.getLineBaseline(lastIdx) + lineDrop
            }
            var y = tailAnchor + tailStep
            if (y < clipTop) {
                val skip = ceil(((clipTop - y) / tailStep).toDouble()).toInt().coerceAtLeast(0)
                y += skip * tailStep
            }
            while (y <= clipBottom) {
                canvas.drawLine(clipLeft, y, clipRight, y, linePaint)
                y += tailStep
            }

            if (firstVisLine == 0 && firstLineY != null && firstLineY - tailStep >= clipTop) {
                var upY = firstLineY - tailStep
                if (upY > clipBottom) {
                    val skip = ceil(((upY - clipBottom) / tailStep).toDouble()).toInt().coerceAtLeast(0)
                    upY -= skip * tailStep
                }
                while (upY >= clipTop) {
                    canvas.drawLine(clipLeft, upY, clipRight, upY, linePaint)
                    upY -= tailStep
                }
            }
        } else {
            val singleLineH = fontMetrics.descent - fontMetrics.ascent
            val verticalOffset = host.extendedPaddingTop + computeVerticalGravityOffset(singleLineH)
            var y = verticalOffset - fontMetrics.ascent + lineDrop
            if (y < clipTop) {
                val skip = ceil(((clipTop - y) / baseStep).toDouble()).toInt().coerceAtLeast(0)
                y += skip * baseStep
            }
            while (y <= clipBottom) {
                canvas.drawLine(clipLeft, y, clipRight, y, linePaint)
                y += baseStep
            }
        }
    }

    private fun computeVerticalGravityOffset(contentHeight: Float): Float {
        val availH = (host.height - host.extendedPaddingTop - host.extendedPaddingBottom).toFloat()
        if (availH <= contentHeight) return 0f
        return when (host.gravity and Gravity.VERTICAL_GRAVITY_MASK) {
            Gravity.CENTER_VERTICAL -> (availH - contentHeight) / 2f
            Gravity.BOTTOM -> availH - contentHeight
            else -> 0f
        }
    }
}

package com.copydeep.keyslate.design

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.SystemClock
import kotlin.math.min

/**
 * Hardware-friendly, zero-allocation-in-`draw()` continuous squircle [Drawable].
 * Supports concentric inset strokes, smooth translucent press release overlays, in-place
 * mutation without view relayouts, and analytical RoundRect outlines for artifact-free
 * elevation shadows and clipping.
 */
class SquircleDrawable(
    fillColor: Int = Color.TRANSPARENT,
    cornerRadiusPx: Float = 0f,
    strokeColor: Int? = null,
    strokeWidthPx: Float = 0f,
    control: Float = SquircleShapePaths.DEFAULT_CONTROL,
    pressedOverlayColor: Int = Color.TRANSPARENT,
) : Drawable() {

    private var fillColor: Int = fillColor
    private var cornerRadiusPx: Float = cornerRadiusPx.coerceAtLeast(0f)
    private var strokeColor: Int? = strokeColor
    private var strokeWidthPx: Float = if (strokeColor != null) strokeWidthPx.coerceAtLeast(0f) else 0f
    private var control: Float = control
    private var pressedOverlayColor: Int = pressedOverlayColor

    private var drawableAlpha: Int = 255
    private var pathsDirty: Boolean = true
    private var hasStrokePath: Boolean = false

    private var isPressedState: Boolean = false
    private var pressOverlayFraction: Float = 0f
    private var pressAnimStartFraction: Float = 0f
    private var pressAnimStartMs: Long = 0L
    private var pressAnimRunning: Boolean = false

    private val fillPath = Path()
    private val strokePath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }

    fun getFillColor(): Int = fillColor
    fun getCornerRadiusPx(): Float = cornerRadiusPx
    fun getControl(): Float = control
    fun getStrokeColor(): Int? = strokeColor
    fun getStrokeWidthPx(): Float = strokeWidthPx
    fun getPressedOverlayColor(): Int = pressedOverlayColor

    fun setColor(color: Int) {
        if (fillColor != color) {
            fillColor = color
            invalidateSelf()
        }
    }

    fun setStroke(widthPx: Float, color: Int?) {
        val normalizedWidth = if (color != null) widthPx.coerceAtLeast(0f) else 0f
        val widthChanged = strokeWidthPx != normalizedWidth
        val colorChanged = strokeColor != color
        if (!widthChanged && !colorChanged) return
        strokeWidthPx = normalizedWidth
        strokeColor = color
        if (widthChanged) pathsDirty = true
        invalidateSelf()
    }

    fun updateStyle(
        fillColor: Int,
        cornerRadiusPx: Float,
        strokeColor: Int? = null,
        strokeWidthPx: Float = 0f,
        pressedOverlayColor: Int = Color.TRANSPARENT,
        control: Float = SquircleShapePaths.DEFAULT_CONTROL,
    ) {
        val clampedRadius = cornerRadiusPx.coerceAtLeast(0f)
        val normalizedStrokeWidth = if (strokeColor != null) strokeWidthPx.coerceAtLeast(0f) else 0f

        val geometryChanged = this.cornerRadiusPx != clampedRadius ||
            this.strokeWidthPx != normalizedStrokeWidth ||
            (this.strokeColor == null) != (strokeColor == null) ||
            this.control != control
        val visualChanged = geometryChanged ||
            this.fillColor != fillColor ||
            this.strokeColor != strokeColor ||
            this.pressedOverlayColor != pressedOverlayColor

        if (!visualChanged) return

        this.fillColor = fillColor
        this.cornerRadiusPx = clampedRadius
        this.strokeColor = strokeColor
        this.strokeWidthPx = normalizedStrokeWidth
        this.control = control
        this.pressedOverlayColor = pressedOverlayColor
        if (Color.alpha(pressedOverlayColor) == 0) {
            isPressedState = false
            pressOverlayFraction = 0f
            pressAnimRunning = false
        }
        if (geometryChanged) pathsDirty = true
        invalidateSelf()
    }

    override fun isStateful(): Boolean = Color.alpha(pressedOverlayColor) > 0

    override fun onStateChange(state: IntArray): Boolean {
        if (Color.alpha(pressedOverlayColor) == 0) {
            if (isPressedState || pressOverlayFraction > 0f || pressAnimRunning) {
                isPressedState = false
                pressOverlayFraction = 0f
                pressAnimRunning = false
                invalidateSelf()
                return true
            }
            return false
        }
        val pressed = state.contains(android.R.attr.state_pressed)
        if (pressed == isPressedState) return false
        isPressedState = pressed
        if (pressed) {
            pressAnimRunning = false
            pressOverlayFraction = 1f
        } else if (pressOverlayFraction > 0.001f) {
            pressAnimStartFraction = pressOverlayFraction
            pressAnimStartMs = SystemClock.uptimeMillis()
            pressAnimRunning = true
        }
        invalidateSelf()
        return true
    }

    override fun jumpToCurrentState() {
        super.jumpToCurrentState()
        pressAnimRunning = false
        pressOverlayFraction = if (isPressedState && Color.alpha(pressedOverlayColor) > 0) 1f else 0f
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible) {
            pressAnimRunning = false
            pressOverlayFraction = 0f
            isPressedState = false
        }
        return changed
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        pathsDirty = true
    }

    private fun ensurePaths() {
        if (!pathsDirty) return
        pathsDirty = false
        hasStrokePath = false

        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) {
            fillPath.reset()
            strokePath.reset()
            return
        }

        val left = b.left.toFloat()
        val top = b.top.toFloat()
        val right = b.right.toFloat()
        val bottom = b.bottom.toFloat()

        SquircleShapePaths.buildSquircleForRadius(
            path = fillPath,
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            radiusPx = cornerRadiusPx,
            control = control,
        )

        if (strokeWidthPx > 0f && strokeColor != null) {
            val halfStroke = strokeWidthPx * 0.5f
            val inLeft = left + halfStroke
            val inTop = top + halfStroke
            val inRight = right - halfStroke
            val inBottom = bottom - halfStroke
            if (inRight > inLeft && inBottom > inTop) {
                SquircleShapePaths.buildSquircleForRadius(
                    path = strokePath,
                    left = inLeft,
                    top = inTop,
                    right = inRight,
                    bottom = inBottom,
                    radiusPx = (cornerRadiusPx - halfStroke).coerceAtLeast(0f),
                    control = control,
                )
                hasStrokePath = true
            } else {
                strokePath.reset()
            }
        } else {
            strokePath.reset()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        ensurePaths()

        if (pressAnimRunning) {
            val elapsed = (SystemClock.uptimeMillis() - pressAnimStartMs).coerceAtLeast(0L)
            if (elapsed >= MotionSpec.PRESS_FADE_MS) {
                pressOverlayFraction = 0f
                pressAnimRunning = false
            } else {
                val t = elapsed.toFloat() / MotionSpec.PRESS_FADE_MS.toFloat()
                val eased = 1f - (1f - t) * (1f - t)
                pressOverlayFraction = pressAnimStartFraction * (1f - eased)
            }
        }

        val fillAlpha = combineAlpha(Color.alpha(fillColor), drawableAlpha)
        if (fillAlpha > 0) {
            fillPaint.color = fillColor
            fillPaint.alpha = fillAlpha
            canvas.drawPath(fillPath, fillPaint)
        }

        val overlayBaseAlpha = Color.alpha(pressedOverlayColor)
        if (pressOverlayFraction > 0.001f && overlayBaseAlpha > 0) {
            val layeredAlpha = combineAlpha(overlayBaseAlpha, drawableAlpha)
            val effectiveAlpha = (layeredAlpha * pressOverlayFraction + 0.5f).toInt().coerceIn(0, 255)
            if (effectiveAlpha > 0) {
                fillPaint.color = pressedOverlayColor
                fillPaint.alpha = effectiveAlpha
                canvas.drawPath(fillPath, fillPaint)
            }
        }

        val sColor = strokeColor
        if (hasStrokePath && sColor != null && strokeWidthPx > 0f) {
            val strokeAlpha = combineAlpha(Color.alpha(sColor), drawableAlpha)
            if (strokeAlpha > 0) {
                strokePaint.color = sColor
                strokePaint.alpha = strokeAlpha
                strokePaint.strokeWidth = strokeWidthPx
                canvas.drawPath(strokePath, strokePaint)
            }
        }

        if (pressAnimRunning) {
            invalidateSelf()
        }
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) {
            outline.setEmpty()
            return
        }
        ensurePaths()

        outline.alpha = (combineAlpha(Color.alpha(fillColor), drawableAlpha) / 255f).coerceIn(0f, 1f)
        if (cornerRadiusPx <= 0f) {
            outline.setRect(b)
            return
        }

        // Always use analytical RoundRect outlines for shadows & clipping: SquircleShapePaths
        // calibrates cornerExtent to match the exact 45-degree apex depth of `cornerRadiusPx`,
        // and analytical RoundRect avoids Skia's cubic-Path shadow tessellation holes on wide
        // elevated cards (Android 13–16 HWUI).
        val clampedR = cornerRadiusPx.coerceAtMost(min(b.width(), b.height()) * 0.5f)
        outline.setRoundRect(b, clampedR)
    }

    override fun setAlpha(alpha: Int) {
        val clamped = alpha.coerceIn(0, 255)
        if (drawableAlpha != clamped) {
            drawableAlpha = clamped
            invalidateSelf()
        }
    }

    override fun getAlpha(): Int = drawableAlpha

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun getColorFilter(): ColorFilter? = fillPaint.colorFilter

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private fun combineAlpha(colorAlpha: Int, layerAlpha: Int): Int =
        (colorAlpha * layerAlpha + 127) / 255
}

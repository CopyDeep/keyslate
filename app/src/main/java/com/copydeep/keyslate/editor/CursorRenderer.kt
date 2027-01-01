package com.copydeep.keyslate.editor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.view.Gravity
import android.widget.EditText
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.SquircleShapePaths
import com.copydeep.keyslate.design.SurfacePalette
import com.copydeep.keyslate.design.UiMetrics
import kotlin.math.roundToInt

/**
 * Self-contained cursor rendering delegate supporting all 4 [CursorShape] styles,
 * DPI-immune geometry via [UiMetrics], live preview without focus, clean capture hiding
 * (cursor + selection handles), and API 28–37 parity.
 */
class CursorRenderer(
    private val host: EditText,
    private val setSuperCursorVisible: (Boolean) -> Unit,
    initialMetrics: UiMetrics? = null,
) {
    var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(host.context)
        set(value) {
            if (field != value) {
                val prevW = nativeCursorDrawable.intrinsicWidth
                field = value
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && nativeCursorDrawable.intrinsicWidth != prevW) {
                    host.textCursorDrawable = nativeCursorDrawable
                }
                nativeCursorDrawable.invalidateSelf()
                host.invalidate()
            }
        }

    var cursorShape: CursorShape = CursorShape.IOS_BAR
        private set

    var cursorColor: Int = DesignTokens.of(false).accent
        private set

    var cursorHiddenByUser: Boolean = false
        private set

    private var logicalCursorVisible: Boolean = true
    private val savedHandleCenter: Drawable? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) host.textSelectHandle?.mutate() else null
    private val savedHandleLeft: Drawable? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) host.textSelectHandleLeft?.mutate() else null
    private val savedHandleRight: Drawable? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) host.textSelectHandleRight?.mutate() else null
    private val transparentHandle = ColorDrawable(Color.TRANSPARENT)

    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val inverseGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fontMetrics = Paint.FontMetrics()
    private val tmpLocation = IntArray(2)
    private val cursorRect = RectF()
    private val cursorPath = Path()
    private val nativeCursorDrawable: Drawable = DynamicCursorDrawable()

    private var blinkHandler: Handler? = null
    private var blinkVisible: Boolean = true
    private var blinkRunning: Boolean = false

    private fun ensureBlinkHandler(): Handler =
        blinkHandler ?: Handler(Looper.getMainLooper()).also { blinkHandler = it }

    private val blinkRunnable = object : Runnable {
        override fun run() {
            if (!shouldRenderCustomCursor()) {
                blinkRunning = false
                return
            }
            blinkVisible = !blinkVisible
            host.invalidate()
            ensureBlinkHandler().postDelayed(this, BLINK_INTERVAL_MS)
        }
    }

    fun attachToHost() {
        // Bind one persistent Drawable instance right at construction on API 29+ to avoid
        // AOSP's one-shot mDrawableForCursor == null caching quirk.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            host.textCursorDrawable = nativeCursorDrawable
        } else {
            setSuperCursorVisible(false)
        }
    }

    private fun syncSuperCursorVisibility() {
        setSuperCursorVisible(!usesCustomCanvasCursor() && logicalCursorVisible && !cursorHiddenByUser)
    }

    private fun applyHandleTint() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        savedHandleCenter?.setTint(cursorColor)
        savedHandleLeft?.setTint(cursorColor)
        savedHandleRight?.setTint(cursorColor)
        if (!cursorHiddenByUser) {
            savedHandleCenter?.let { host.setTextSelectHandle(it) }
            savedHandleLeft?.let { host.setTextSelectHandleLeft(it) }
            savedHandleRight?.let { host.setTextSelectHandleRight(it) }
        }
    }

    fun applyStyle(shape: CursorShape, color: Int) {
        val prevIntrinsicW = nativeCursorDrawable.intrinsicWidth
        cursorShape = shape
        cursorColor = color
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && nativeCursorDrawable.intrinsicWidth != prevIntrinsicW) {
            host.textCursorDrawable = nativeCursorDrawable
        }
        applyHandleTint()
        syncSuperCursorVisibility()
        nativeCursorDrawable.invalidateSelf()
        resetBlinkToVisible()
        updateBlinkState()
        host.invalidate()
    }

    fun setCursorHidden(hidden: Boolean) {
        cursorHiddenByUser = hidden
        logicalCursorVisible = !hidden
        syncSuperCursorVisibility()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (hidden) {
                host.setTextSelectHandle(transparentHandle)
                host.setTextSelectHandleLeft(transparentHandle)
                host.setTextSelectHandleRight(transparentHandle)
            } else {
                applyHandleTint()
            }
        }
        resetBlinkToVisible()
        updateBlinkState()
        host.invalidate()
    }

    fun setLogicalCursorVisible(visible: Boolean) {
        logicalCursorVisible = visible
        syncSuperCursorVisibility()
        if (visible) resetBlinkToVisible()
        updateBlinkState()
        host.invalidate()
    }

    fun isEffectivelyVisible(): Boolean = logicalCursorVisible && !cursorHiddenByUser

    fun onHostAttached() = updateBlinkState()

    fun onHostDetached() {
        blinkRunning = false
        blinkHandler?.removeCallbacks(blinkRunnable)
    }

    fun onHostStateInvalidated() {
        resetBlinkToVisible()
        updateBlinkState()
        host.invalidate()
    }

    fun onWindowFocusChanged() {
        updateBlinkState()
        host.invalidate()
    }

    private data class CaretGeometry(
        val displayText: CharSequence,
        val pos: Int,
        val drawX: Float,
        val glyphTop: Float,
        val lineBaseline: Float,
        val glyphBottom: Float,
        val lineBottom: Float,
        val isRtlAtPos: Boolean,
    )

    private fun computeCaretGeometry(): CaretGeometry {
        val content = host.text ?: ""
        val textLayout: Layout? = host.layout
        val displayText: CharSequence = textLayout?.text ?: content
        val pos = if (host.selectionStart >= 0) {
            host.selectionStart.coerceIn(0, displayText.length)
        } else {
            displayText.length
        }

        host.paint.getFontMetrics(fontMetrics)
        val drawX: Float
        val glyphTop: Float
        val lineBaseline: Float
        val glyphBottom: Float
        val lineBottom: Float
        val isRtlAtPos: Boolean

        if (textLayout != null) {
            val line = textLayout.getLineForOffset(pos)
            drawX = host.totalPaddingLeft + textLayout.getPrimaryHorizontal(pos)
            val verticalOffset = host.extendedPaddingTop + computeVerticalGravityOffset(textLayout.height.toFloat())
            val lineTop = verticalOffset + textLayout.getLineTop(line)
            lineBaseline = verticalOffset + textLayout.getLineBaseline(line)
            lineBottom = verticalOffset + textLayout.getLineBottom(line)
            glyphTop = (lineBaseline + fontMetrics.ascent).coerceAtLeast(lineTop)
            glyphBottom = (lineBaseline + fontMetrics.descent).coerceAtMost(lineBottom)
            isRtlAtPos = pos < displayText.length && textLayout.isRtlCharAt(pos)
        } else {
            val textHeight = fontMetrics.descent - fontMetrics.ascent
            val topOffset = host.extendedPaddingTop + computeVerticalGravityOffset(textHeight)
            val hGrav = Gravity.getAbsoluteGravity(host.gravity, host.layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK
            drawX = when (hGrav) {
                Gravity.CENTER_HORIZONTAL -> {
                    val availW = (host.width - host.totalPaddingLeft - host.totalPaddingRight).toFloat().coerceAtLeast(0f)
                    host.totalPaddingLeft + availW / 2f
                }
                Gravity.RIGHT -> (host.width - host.totalPaddingRight).toFloat()
                else -> host.totalPaddingLeft.toFloat()
            }
            glyphTop = topOffset
            lineBaseline = topOffset - fontMetrics.ascent
            glyphBottom = topOffset + textHeight
            lineBottom = glyphBottom + metrics.pxF(3f)
            isRtlAtPos = false
        }
        return CaretGeometry(
            displayText = displayText,
            pos = pos,
            drawX = drawX,
            glyphTop = glyphTop,
            lineBaseline = lineBaseline,
            glyphBottom = glyphBottom,
            lineBottom = lineBottom,
            isRtlAtPos = isRtlAtPos,
        )
    }

    /**
     * Computes the exact screen-space bounding rectangle of the caret for automation/Agent
     * geometric assertions and visual targeting.
     */
    fun computeCursorScreenRect(): Rect? {
        if (host.width <= 0 || host.height <= 0) return null
        val geom = computeCaretGeometry()
        val localX = geom.drawX - host.scrollX
        val glyphTop = geom.glyphTop - host.scrollY
        val glyphBottom = geom.glyphBottom - host.scrollY

        val widthPx = when (cursorShape) {
            CursorShape.IOS_BAR -> metrics.pxF(2.6f).coerceAtLeast(2f)
            CursorShape.THIN_BAR -> metrics.pxF(1.6f).coerceAtLeast(1f)
            CursorShape.TERMINAL_BLOCK,
            CursorShape.TERMINAL_UNDERLINE,
            -> host.paint.measureText("0").coerceIn(host.paint.textSize * 0.48f, host.paint.textSize * 0.62f)
        }
        val shiftedLocalX = if (geom.isRtlAtPos && (cursorShape == CursorShape.TERMINAL_BLOCK || cursorShape == CursorShape.TERMINAL_UNDERLINE)) {
            localX - widthPx
        } else {
            localX
        }
        host.getLocationOnScreen(tmpLocation)
        val left = (tmpLocation[0] + shiftedLocalX).roundToInt()
        val top = (tmpLocation[1] + glyphTop).roundToInt()
        val right = (tmpLocation[0] + shiftedLocalX + widthPx).roundToInt().coerceAtLeast(left + 1)
        val bottom = (tmpLocation[1] + glyphBottom).roundToInt().coerceAtLeast(top + 1)
        return Rect(left, top, right, bottom)
    }

    fun drawOverlayCursor(canvas: Canvas) {
        if (!shouldRenderCustomCursor() || !blinkVisible) return

        val geom = computeCaretGeometry()
        val displayText = geom.displayText
        val pos = geom.pos
        val drawX = geom.drawX
        val glyphTop = geom.glyphTop
        val lineBaseline = geom.lineBaseline
        val glyphBottom = geom.glyphBottom
        val lineBottom = geom.lineBottom
        val textLayout: Layout? = host.layout

        val padV = metrics.pxF(1f)
        val availH = (host.height - host.extendedPaddingTop - host.extendedPaddingBottom).coerceAtLeast(0)
        val maxScrollY = ((textLayout?.height ?: 0) - availH).coerceAtLeast(0)
        val clipLeft = (host.scrollX + host.totalPaddingLeft).toFloat()
        val clipRight = (host.scrollX + host.width - host.totalPaddingRight).toFloat()
        val clipTop = if (host.scrollY <= 0) {
            (host.extendedPaddingTop - padV).coerceAtLeast(0f)
        } else {
            (host.extendedPaddingTop + host.scrollY).toFloat()
        }
        val clipBottom = if (host.scrollY >= maxScrollY) {
            (host.height - host.extendedPaddingBottom + host.scrollY + padV)
                .coerceAtMost((host.height + host.scrollY).toFloat())
        } else {
            (host.height - host.extendedPaddingBottom + host.scrollY).toFloat()
        }
        if (clipRight <= clipLeft || clipBottom <= clipTop) return

        val edgeSnapTol = metrics.pxF(2f)
        cursorPaint.color = cursorColor
        val saveCount = canvas.save()
        try {
            canvas.clipRect(clipLeft, clipTop, clipRight, clipBottom)
            when (cursorShape) {
                CursorShape.IOS_BAR -> {
                    if (usesLegacyCanvasCursor()) {
                        val w = metrics.pxF(2.6f)
                        val barLeft = if (drawX > clipRight - w && drawX <= clipRight + edgeSnapTol) {
                            (clipRight - w).coerceAtLeast(clipLeft)
                        } else {
                            drawX
                        }
                        cursorRect.set(barLeft, glyphTop, barLeft + w, glyphBottom)
                        if (cursorRect.intersects(clipLeft, clipTop, clipRight, clipBottom)) {
                            canvas.drawRoundRect(cursorRect, w / 2f, w / 2f, cursorPaint)
                        }
                    }
                }
                CursorShape.THIN_BAR -> {
                    if (usesLegacyCanvasCursor()) {
                        val w = metrics.pxF(1.6f)
                        val barLeft = if (drawX > clipRight - w && drawX <= clipRight + edgeSnapTol) {
                            (clipRight - w).coerceAtLeast(clipLeft)
                        } else {
                            drawX
                        }
                        cursorRect.set(barLeft, glyphTop, barLeft + w, glyphBottom)
                        if (cursorRect.intersects(clipLeft, clipTop, clipRight, clipBottom)) {
                            canvas.drawRect(cursorRect, cursorPaint)
                        }
                    }
                }
                CursorShape.TERMINAL_BLOCK,
                CursorShape.TERMINAL_UNDERLINE,
                -> {
                    val hasChar = pos < displayText.length && displayText[pos] != '\n'
                    val charEnd = if (hasChar) {
                        nextGraphemeBoundary(displayText, pos)
                    } else {
                        pos
                    }
                    val singleCellWidth = host.paint.measureText("0")
                        .coerceIn(host.paint.textSize * 0.48f, host.paint.textSize * 0.62f)
                    val cellWidth = if (hasChar) {
                        host.paint.measureText(displayText, pos, charEnd).coerceAtLeast(host.paint.textSize * 0.28f)
                    } else {
                        singleCellWidth
                    }
                    val minEndIndicatorW = metrics.pxF(3f)
                    val atFlushRightEnd = !hasChar &&
                        !geom.isRtlAtPos &&
                        drawX > clipRight - minEndIndicatorW &&
                        drawX <= clipRight + edgeSnapTol
                    val cursorLeft = when {
                        atFlushRightEnd -> (clipRight - minEndIndicatorW).coerceAtLeast(clipLeft)
                        geom.isRtlAtPos && hasChar -> drawX - cellWidth
                        else -> drawX
                    }
                    val cursorRight = when {
                        atFlushRightEnd -> clipRight
                        geom.isRtlAtPos && hasChar -> drawX
                        else -> drawX + cellWidth
                    }

                    if (cursorShape == CursorShape.TERMINAL_BLOCK) {
                        cursorRect.set(cursorLeft, glyphTop - padV, cursorRight, glyphBottom + padV)
                        if (cursorRect.intersects(clipLeft, clipTop, clipRight, clipBottom)) {
                            SquircleShapePaths.buildSquircleForRadius(cursorPath, cursorRect, metrics.pxF(2.2f))
                            canvas.drawPath(cursorPath, cursorPaint)
                            if (hasChar) {
                                inverseGlyphPaint.set(host.paint)
                                inverseGlyphPaint.color = if (ColorMath.isDark(cursorColor)) {
                                    Color.WHITE
                                } else {
                                    SurfacePalette.LIGHT_BLOCK_INVERSE_TEXT
                                }
                                canvas.drawText(displayText, pos, charEnd, cursorLeft, lineBaseline, inverseGlyphPaint)
                            }
                        }
                    } else {
                        val barHeight = metrics.pxF(2.6f)
                        val idealBarTop = lineBaseline + metrics.pxF(2.5f)
                        val maxBarTop = maxOf(lineBottom - barHeight, glyphBottom - barHeight + padV)
                        val barTop = idealBarTop.coerceAtMost(maxBarTop)
                        cursorRect.set(cursorLeft, barTop, cursorRight, barTop + barHeight)
                        if (cursorRect.intersects(clipLeft, clipTop, clipRight, clipBottom)) {
                            canvas.drawRoundRect(cursorRect, metrics.pxF(1.3f), metrics.pxF(1.3f), cursorPaint)
                        }
                    }
                }
            }
        } finally {
            canvas.restoreToCount(saveCount)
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

    private fun usesLegacyCanvasCursor(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    private fun usesCustomCanvasCursor(): Boolean =
        usesLegacyCanvasCursor() ||
            cursorShape == CursorShape.TERMINAL_BLOCK ||
            cursorShape == CursorShape.TERMINAL_UNDERLINE

    private fun shouldRenderCustomCursor(): Boolean {
        if (!usesCustomCanvasCursor() || !host.isAttachedToWindow || cursorHiddenByUser) return false
        return host.isShown &&
            host.windowVisibility == android.view.View.VISIBLE &&
            host.isFocused &&
            host.hasWindowFocus() &&
            isEffectivelyVisible() &&
            host.selectionStart >= 0 &&
            host.selectionStart == host.selectionEnd
    }

    private fun resetBlinkToVisible() {
        blinkVisible = true
        if (blinkRunning) {
            val h = ensureBlinkHandler()
            h.removeCallbacks(blinkRunnable)
            h.postDelayed(blinkRunnable, BLINK_INTERVAL_MS)
        }
    }

    private fun updateBlinkState() {
        if (shouldRenderCustomCursor()) {
            if (!blinkRunning) {
                blinkRunning = true
                blinkVisible = true
                val h = ensureBlinkHandler()
                h.removeCallbacks(blinkRunnable)
                h.postDelayed(blinkRunnable, BLINK_INTERVAL_MS)
            }
        } else {
            blinkRunning = false
            blinkHandler?.removeCallbacks(blinkRunnable)
        }
    }

    private inner class DynamicCursorDrawable : Drawable() {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val barRect = RectF()
        private var drawableAlpha: Int = 255

        override fun getIntrinsicWidth(): Int = when (cursorShape) {
            CursorShape.IOS_BAR -> metrics.px(2.6f).coerceAtLeast(2)
            CursorShape.THIN_BAR -> metrics.px(1.6f).coerceAtLeast(1)
            CursorShape.TERMINAL_BLOCK,
            CursorShape.TERMINAL_UNDERLINE,
            -> 1
        }

        override fun getIntrinsicHeight(): Int = -1

        override fun draw(canvas: Canvas) {
            if (cursorHiddenByUser) return
            val b = bounds
            if (b.height() <= 0) return

            barPaint.color = cursorColor
            barPaint.alpha = (Color.alpha(cursorColor) * drawableAlpha) / 255

            when (cursorShape) {
                CursorShape.IOS_BAR -> {
                    val w = metrics.pxF(2.6f).coerceAtLeast(2f)
                    barRect.set(b.left.toFloat(), b.top.toFloat(), b.left + w, b.bottom.toFloat())
                    canvas.drawRoundRect(barRect, w / 2f, w / 2f, barPaint)
                }
                CursorShape.THIN_BAR -> {
                    val w = metrics.pxF(1.6f).coerceAtLeast(1f)
                    barRect.set(b.left.toFloat(), b.top.toFloat(), b.left + w, b.bottom.toFloat())
                    canvas.drawRect(barRect, barPaint)
                }
                CursorShape.TERMINAL_BLOCK,
                CursorShape.TERMINAL_UNDERLINE,
                -> Unit
            }
        }

        override fun setAlpha(alpha: Int) {
            drawableAlpha = alpha.coerceIn(0, 255)
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            barPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    companion object {
        private const val BLINK_INTERVAL_MS = 530L

        internal fun nextGraphemeBoundary(text: CharSequence, pos: Int): Int {
            val len = text.length
            if (pos >= len) return len
            // Slice a bounded local window around pos so BreakIterator never scans a 5200-char doc.
            val windowEnd = (pos + 32).coerceAtMost(len)
            val slice = text.subSequence(pos, windowEnd).toString()
            val bi = java.text.BreakIterator.getCharacterInstance()
            bi.setText(slice)
            val next = bi.following(0)
            return if (next == java.text.BreakIterator.DONE || next <= 0) {
                (pos + Character.charCount(Character.codePointAt(text, pos))).coerceAtMost(len)
            } else {
                (pos + next).coerceAtMost(len)
            }
        }
    }
}

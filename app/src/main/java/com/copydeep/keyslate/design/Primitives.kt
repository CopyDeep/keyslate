package com.copydeep.keyslate.design

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.copydeep.keyslate.i18n.AppStrings
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared atomic styling helpers and lifecycle-safe modal primitives, strictly driven
 * by [UiMetrics] (DPI-immune) and [DesignTokens].
 */
object UiPrimitives {
    val MEDIUM_TYPEFACE: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val MEDIUM_BOLD_TYPEFACE: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)

    fun squircleBg(
        metrics: UiMetrics,
        fillColor: Int,
        radiusPt: Float = RadiusTokens.CARD,
        strokeColor: Int? = null,
        strokePt: Float = 1f,
        pressOverlayColor: Int = Color.TRANSPARENT,
        control: Float = SquircleShapePaths.DEFAULT_CONTROL,
    ): SquircleDrawable = SquircleDrawable(
        fillColor = fillColor,
        cornerRadiusPx = metrics.pxF(radiusPt),
        strokeColor = strokeColor,
        strokeWidthPx = if (strokeColor != null) metrics.strokePx(strokePt) else 0f,
        control = control,
        pressedOverlayColor = pressOverlayColor,
    )

    fun applySquircleBg(
        view: View,
        metrics: UiMetrics,
        fillColor: Int,
        radiusPt: Float = RadiusTokens.CARD,
        strokeColor: Int? = null,
        strokePt: Float = 1f,
        pressOverlayColor: Int = Color.TRANSPARENT,
        control: Float = SquircleShapePaths.DEFAULT_CONTROL,
    ): SquircleDrawable {
        val radiusPx = metrics.pxF(radiusPt)
        val strokePx = if (strokeColor != null) metrics.strokePx(strokePt) else 0f
        val existing = view.background as? SquircleDrawable
        if (existing != null) {
            existing.updateStyle(
                fillColor = fillColor,
                cornerRadiusPx = radiusPx,
                strokeColor = strokeColor,
                strokeWidthPx = strokePx,
                pressedOverlayColor = pressOverlayColor,
                control = control,
            )
            return existing
        }
        return SquircleDrawable(
            fillColor = fillColor,
            cornerRadiusPx = radiusPx,
            strokeColor = strokeColor,
            strokeWidthPx = strokePx,
            control = control,
            pressedOverlayColor = pressOverlayColor,
        ).also { view.background = it }
    }

    fun applySoftElevation(
        view: View,
        metrics: UiMetrics,
        elevationPt: Float,
        darkBackground: Boolean,
    ) {
        view.elevation = metrics.pxF(elevationPt)
        view.outlineAmbientShadowColor = if (darkBackground) {
            Color.argb(170, 0, 0, 0)
        } else {
            Color.argb(115, 0, 0, 0)
        }
        view.outlineSpotShadowColor = if (darkBackground) {
            Color.argb(190, 0, 0, 0)
        } else {
            Color.argb(132, 0, 0, 0)
        }
    }

    fun sectionHeader(
        context: Context,
        text: String,
        tokens: DesignTokens,
        metrics: UiMetrics,
    ): TextView = TextView(context).apply {
        this.text = text
        setScaledTextSize(metrics, 13f)
        typeface = MEDIUM_TYPEFACE
        setTextColor(tokens.textSecondary)
        includeFontPadding = false
        setPadding(metrics.px(4f), metrics.px(16f), metrics.px(4f), metrics.px(8f))
    }

    fun applyModalWindowMetrics(
        dialog: Dialog,
        metrics: UiMetrics,
        maxWidthPt: Float = 360f,
        horizontalMarginPt: Float = 24f,
        dimAmount: Float = 0.36f,
    ) {
        val window = dialog.window ?: return
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(dimAmount)
        val maxW = metrics.px(maxWidthPt)
        val availW = metrics.usableWidthPx - metrics.px(horizontalMarginPt * 2f)
        val width = when {
            availW > 0 -> min(maxW, availW)
            metrics.usableWidthPx > 0 -> min(maxW, metrics.usableWidthPx)
            else -> ViewGroup.LayoutParams.MATCH_PARENT
        }
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.CENTER)
    }
}

/**
 * Lifecycle-aware Dialog registry preventing `WindowLeaked` exceptions when an Activity
 * finishes or recreates while a modal is visible, and propagating live orientation/DPI/theme
 * updates to every open modal since [CanvasActivity] handles configuration changes in place.
 */
class ModalHost {
    private val activeDialogs = LinkedHashMap<Dialog, ((UiMetrics, DesignTokens, AppStrings) -> Unit)?>()

    fun show(
        dialog: Dialog,
        onDismiss: (() -> Unit)? = null,
        onConfigChanged: ((UiMetrics, DesignTokens, AppStrings) -> Unit)? = null,
    ) {
        activeDialogs[dialog] = onConfigChanged
        dialog.setOnDismissListener {
            activeDialogs.remove(dialog)
            onDismiss?.invoke()
        }
        dialog.show()
    }

    fun onConfigurationUpdated(
        metrics: UiMetrics,
        tokens: DesignTokens,
        strings: AppStrings = AppStrings.ZH_CN,
    ) {
        val snapshot = activeDialogs.entries.toList()
        snapshot.forEach { (dialog, updater) ->
            if (dialog.isShowing && updater != null) {
                runCatching { updater(metrics, tokens, strings) }
            }
        }
    }

    fun activeCount(): Int = activeDialogs.keys.count { runCatching { it.isShowing }.getOrDefault(false) }

    fun dismissAll() {
        val snapshot = activeDialogs.keys.toList()
        activeDialogs.clear()
        snapshot.forEach { d ->
            runCatching { if (d.isShowing) d.dismiss() }
        }
    }
}

/**
 * ScrollView capped at a fraction of usable screen height so modals wrap cleanly in portrait
 * and scroll safely without clipping buttons in landscape or split-screen.
 */
class MaxHeightScrollView(
    context: Context,
    initialMetrics: UiMetrics,
    private val maxHeightRatio: Float = 0.78f,
) : ScrollView(context) {
    var metrics: UiMetrics = initialMetrics
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    init {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isVerticalScrollBarEnabled = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxH = (metrics.usableHeightPx * maxHeightRatio).roundToInt()
            .coerceAtLeast(metrics.px(160f))
        val clampedSpec = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
            MeasureSpec.makeMeasureSpec(min(MeasureSpec.getSize(heightMeasureSpec), maxH), MeasureSpec.AT_MOST)
        } else {
            MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
        }
        super.onMeasure(widthMeasureSpec, clampedSpec)
    }
}

/**
 * DPI-immune circular color swatch that elastically adapts its diameter inside tight rows
 * so 7-swatch rows never overlap or clip on narrow split-screens or compact landscape columns.
 */
class ColorSwatchView(
    context: Context,
    private val targetSizePt: Float = 34f,
    initialMetrics: UiMetrics? = null,
) : View(context) {

    var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var overrideDiameterPx: Int? = null
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var swatchColor: Int = Color.WHITE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isSwatchSelected: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var selectionRingAlpha: Float = 1f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var accentColor: Int = DesignTokens.of(false).accent
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var ringGapColor: Int = Color.WHITE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var borderHintColor: Int = Color.TRANSPARENT
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var borderStrokePt: Float = 0.7f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        isClickable = true
        isFocusable = true
        isLongClickable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = overrideDiameterPx ?: metrics.px(targetSizePt)
        val availW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            desired
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val size = min(desired, availW).coerceAtLeast(1)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val inset = metrics.pxF(1.8f)
        val outerR = (min(width, height) / 2f - inset).coerceAtLeast(2f)

        if (isSwatchSelected && selectionRingAlpha > 0.01f) {
            val ringA = (Color.alpha(accentColor) * selectionRingAlpha).roundToInt()
            strokePaint.color = ColorMath.withAlpha(accentColor, ringA)
            strokePaint.strokeWidth = metrics.pxF(1.8f)
            canvas.drawCircle(cx, cy, outerR, strokePaint)

            val gapA = (Color.alpha(ringGapColor) * selectionRingAlpha).roundToInt()
            fillPaint.color = ColorMath.withAlpha(ringGapColor, gapA)
            canvas.drawCircle(cx, cy, (outerR - metrics.pxF(1.8f)).coerceAtLeast(1f), fillPaint)
        }

        val innerR = (outerR - metrics.pxF(3.2f)).coerceAtLeast(2f)
        fillPaint.color = swatchColor
        canvas.drawCircle(cx, cy, innerR, fillPaint)

        if (Color.alpha(borderHintColor) > 0) {
            strokePaint.color = borderHintColor
            strokePaint.strokeWidth = metrics.strokePx(borderStrokePt)
            canvas.drawCircle(cx, cy, innerR - strokePaint.strokeWidth * 0.5f, strokePaint)
        }
    }
}

/**
 * DPI-immune miniature preview glyph for each [CursorShape] (or `null` for hidden cursor).
 */
class CursorShapeGlyphView(
    context: Context,
    private val shape: CursorShape?,
    initialMetrics: UiMetrics? = null,
) : View(context) {

    var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var compact: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var cursorColor: Int = DesignTokens.of(false).accent
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var textColor: Int = Color.BLACK
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT }
    private val rect = RectF()
    private val shapePath = Path()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wPt = if (compact) 25f else 30f
        val hPt = if (compact) 18f else 21f
        setMeasuredDimension(metrics.px(wPt), metrics.px(hPt))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        textPaint.color = textColor
        textPaint.textSize = metrics.textPx(if (compact) 12.5f else 14f)
        val baseline = height * 0.76f
        val sample = "A"
        val sampleW = textPaint.measureText(sample)
        val scale = if (compact) 0.85f else 1f
        val cursorW = when (shape) {
            CursorShape.THIN_BAR -> metrics.pxF(1.6f * scale)
            CursorShape.IOS_BAR -> metrics.pxF(2.5f * scale)
            CursorShape.TERMINAL_BLOCK -> metrics.pxF(5.6f * scale)
            CursorShape.TERMINAL_UNDERLINE -> metrics.pxF(6.2f * scale)
            null -> metrics.pxF(6.5f * scale)
        }
        val gap = metrics.pxF(1.8f * scale)
        val startX = (width - sampleW - gap - cursorW) / 2f
        canvas.drawText(sample, startX, baseline, textPaint)

        val cx = startX + sampleW + gap
        paint.color = cursorColor
        val topY = height * 0.17f
        val botY = height * 0.83f
        when (shape) {
            CursorShape.THIN_BAR -> {
                rect.set(cx, topY, cx + cursorW, botY)
                canvas.drawRect(rect, paint)
            }
            CursorShape.IOS_BAR -> {
                rect.set(cx, topY - metrics.pxF(0.35f), cx + cursorW, botY + metrics.pxF(0.35f))
                canvas.drawRoundRect(rect, metrics.pxF(1.2f * scale), metrics.pxF(1.2f * scale), paint)
            }
            CursorShape.TERMINAL_BLOCK -> {
                rect.set(cx, topY, cx + cursorW, botY)
                SquircleShapePaths.buildSquircleForRadius(shapePath, rect, metrics.pxF(1.6f * scale))
                canvas.drawPath(shapePath, paint)
            }
            CursorShape.TERMINAL_UNDERLINE -> {
                val hBar = metrics.pxF(2.2f * scale)
                rect.set(cx, botY - hBar, cx + cursorW, botY)
                canvas.drawRoundRect(rect, metrics.pxF(1.1f * scale), metrics.pxF(1.1f * scale), paint)
            }
            null -> {
                // Muted ghost vertical caret crossed by a crisp diagonal slash
                val barW = metrics.pxF(1.7f * scale)
                val barLeft = cx + (cursorW - barW) * 0.5f
                paint.color = ColorMath.withAlpha(cursorColor, 90)
                rect.set(barLeft, topY + metrics.pxF(0.5f), barLeft + barW, botY - metrics.pxF(0.5f))
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)

                slashPaint.color = cursorColor
                slashPaint.strokeWidth = metrics.pxF(1.5f * scale)
                val padX = metrics.pxF(0.8f * scale)
                val padY = metrics.pxF(2.0f * scale)
                canvas.drawLine(cx + padX, botY - padY, cx + cursorW - padX, topY + padY, slashPaint)
            }
        }
    }
}

/**
 * DPI-immune miniature paper-texture preview tile for [CanvasPattern].
 */
class CanvasPatternGlyphView(
    context: Context,
    private val pattern: CanvasPattern,
    initialMetrics: UiMetrics? = null,
) : View(context) {

    var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
        set(value) {
            if (field != value) {
                field = value
                pathsDirty = true
                requestLayout()
                invalidate()
            }
        }

    var compact: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
                invalidate()
            }
        }

    var surfaceColor: Int = Color.WHITE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var strokeHintColor: Int = Color.parseColor("#338E8E93")
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val tilePath = Path()
    private val innerClipPath = Path()
    private var pathsDirty: Boolean = true
    private var cachedW: Int = 0
    private var cachedH: Int = 0

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pathsDirty = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wPt = if (compact) 24f else 28f
        val hPt = if (compact) 17f else 19.5f
        setMeasuredDimension(metrics.px(wPt), metrics.px(hPt))
    }

    private fun ensurePaths() {
        if (!pathsDirty && cachedW == width && cachedH == height) return
        cachedW = width
        cachedH = height
        pathsDirty = false
        val inset = metrics.pxF(0.75f)
        val radius = metrics.pxF(5.5f)
        rect.set(inset, inset, width - inset, height - inset)
        SquircleShapePaths.buildSquircleForRadius(tilePath, rect, radius)
        val clipPad = metrics.pxF(2f)
        SquircleShapePaths.buildSquircleForRadius(
            path = innerClipPath,
            left = inset + clipPad,
            top = inset + clipPad,
            right = width - inset - clipPad,
            bottom = height - inset - clipPad,
            radiusPx = (radius - clipPad).coerceAtLeast(0f),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        ensurePaths()

        fillPaint.color = surfaceColor
        canvas.drawPath(tilePath, fillPaint)

        val isDark = ColorMath.isDark(surfaceColor)
        val saveCount = canvas.save()
        canvas.clipPath(innerClipPath)
        when (pattern) {
            CanvasPattern.NONE -> Unit
            CanvasPattern.RULED -> {
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = metrics.strokePx(1f)
                linePaint.color = if (isDark) Color.argb(90, 255, 255, 255) else Color.argb(72, 0, 0, 0)
                val x0 = metrics.pxF(5f)
                val x1 = width - x0
                canvas.drawLine(x0, height * 0.30f, x1, height * 0.30f, linePaint)
                canvas.drawLine(x0, height * 0.54f, x1, height * 0.54f, linePaint)
                canvas.drawLine(x0, height * 0.78f, x1, height * 0.78f, linePaint)
            }
        }
        canvas.restoreToCount(saveCount)

        borderPaint.color = strokeHintColor
        borderPaint.strokeWidth = metrics.strokePx(StrokeTokens.STANDARD)
        canvas.drawPath(tilePath, borderPaint)
    }
}

/**
 * HorizontalScrollView providing an explicit [solidFadeColor] for smooth edge fading
 * over themed page surfaces without requiring opaque backgrounds.
 */
class SolidFadeHorizontalScrollView(context: Context) : HorizontalScrollView(context) {
    var solidFadeColor: Int = Color.TRANSPARENT
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    override fun getSolidColor(): Int = solidFadeColor
}

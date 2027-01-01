package com.copydeep.keyslate.feature.appearance

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.ColorSwatchView
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.MotionSpec
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.session.ThemeStyleProfile
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact horizontal row with `[Label] [CurrentColorDot] [RowControls]`.
 * Preserves a **fixed 7-swatch preset order** for instant spatial muscle memory:
 * - Expanding sweeps a rounded capsule rightward while the active color dot glides smoothly
 *   from slot 0 into its fixed home slot (and stationary row controls fade out in place).
 * - Tapping any swatch glides that chosen dot cleanly back to slot 0 on top of the retracting
 *   capsule while the other 6 dots and capsule chrome fade out, handing off pixel-exact to
 *   `currentDot` with zero color pop or alpha dip.
 */
internal class InlineColorControlRow(
    context: Context,
    label: String,
    dotContentDesc: String,
    initialMetrics: UiMetrics,
    private val onToggleExpand: () -> Unit,
    private val onCollapse: () -> Unit,
    private val onLongPressCurrentDot: () -> Unit,
    private val onSwatchClick: (Int) -> Unit,
    private val onSwatchLongPress: (Int) -> Unit,
) : LinearLayout(context) {

    val controlsHolder: LinearLayout
    val currentDot: ColorSwatchView
    val paletteSwatches: List<ColorSwatchView>

    private val labelTv: TextView
    private val rightStage: FrameLayout
    private val normalLayer: LinearLayout
    private val revealCapsule: RevealCapsuleLayout
    private val swatchRow: AlignedSwatchRow

    private var metrics: UiMetrics = initialMetrics
    private var compactH: Boolean = initialMetrics.isCompactHeight
    private var capPadH: Int = initialMetrics.px(3.5f)
    private var capPadV: Int = initialMetrics.px(2f)
    private var syncedDotPx: Int = initialMetrics.px(28f)
    private var expanded: Boolean = false
    private var heroSlot: Int = 0
    private var collapsingFromTap: Boolean = false
    private var revealProgress: Float = 0f
    private var revealAnimator: ValueAnimator? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = false

        labelTv = TextView(context).apply {
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                if (expanded) onCollapse() else onToggleExpand()
            }
        }

        rightStage = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = false
            isFocusable = false
        }
        rightStage.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            val w = r - l
            if (w > 0 && w != oldR - oldL) {
                syncDotDiameterForStageWidth(w)
            }
        }

        normalLayer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        currentDot = ColorSwatchView(context, targetSizePt = 28f, initialMetrics = initialMetrics).apply {
            contentDescription = dotContentDesc
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onToggleExpand() }
            setOnLongClickListener {
                onLongPressCurrentDot()
                true
            }
        }
        controlsHolder = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        normalLayer.addView(currentDot)
        normalLayer.addView(controlsHolder, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        revealCapsule = RevealCapsuleLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.INVISIBLE
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
        }

        swatchRow = AlignedSwatchRow(context).apply {
            isFocusable = false
        }
        val builtSwatches = ArrayList<ColorSwatchView>(ThemeStyleProfile.PALETTE_SIZE)
        for (fixedIdx in 0 until ThemeStyleProfile.PALETTE_SIZE) {
            val sw = ColorSwatchView(context, targetSizePt = 28f, initialMetrics = initialMetrics).apply {
                isFocusable = false
                isFocusableInTouchMode = false
                setOnClickListener { onSwatchClick(fixedIdx) }
                setOnLongClickListener {
                    onSwatchLongPress(fixedIdx)
                    true
                }
            }
            builtSwatches += sw
            swatchRow.addView(sw)
        }
        paletteSwatches = builtSwatches

        revealCapsule.addView(swatchRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        rightStage.addView(
            normalLayer,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL),
        )
        rightStage.addView(
            revealCapsule,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL),
        )

        addView(labelTv)
        addView(rightStage, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun isExpanded(): Boolean = expanded

    fun updateLabel(label: String, dotContentDesc: String) {
        if (labelTv.text != label) {
            labelTv.text = label
        }
        currentDot.contentDescription = dotContentDesc
    }

    fun measureNaturalLabelWidthPx(): Int =
        labelTv.paint.measureText(labelTv.text?.toString().orEmpty()).roundToInt()

    fun setMinLabelWidthPx(minWidthPx: Int) {
        val target = minWidthPx.coerceAtLeast(0)
        if (labelTv.minWidth != target) {
            labelTv.minWidth = target
        }
    }

    fun prepareExpandHero(activePaletteIndex: Int) {
        heroSlot = if (activePaletteIndex in 0 until ThemeStyleProfile.PALETTE_SIZE) activePaletteIndex else -1
        collapsingFromTap = false
        swatchRow.heroSlot = heroSlot
    }

    fun prepareCollapseHero(tappedPaletteIndex: Int) {
        heroSlot = tappedPaletteIndex.coerceIn(0, ThemeStyleProfile.PALETTE_SIZE - 1)
        collapsingFromTap = true
        swatchRow.heroSlot = heroSlot
    }

    fun updateLabelAccent(tokens: DesignTokens) {
        labelTv.setTextColor(if (expanded) tokens.accent else tokens.textPrimary)
    }

    fun cancelAnimation() {
        revealAnimator?.cancel()
        revealAnimator = null
    }

    private fun applySyncedDotDiameter(dotPx: Int) {
        syncedDotPx = dotPx
        currentDot.overrideDiameterPx = dotPx
        val dotLp = (currentDot.layoutParams as? LayoutParams) ?: LayoutParams(dotPx, dotPx)
        if (dotLp.width != dotPx || dotLp.height != dotPx || dotLp.marginStart != capPadH) {
            dotLp.width = dotPx
            dotLp.height = dotPx
            dotLp.marginStart = capPadH
            currentDot.layoutParams = dotLp
        }
        swatchRow.dotDiameterPx = dotPx
        paletteSwatches.forEach { sw ->
            sw.overrideDiameterPx = dotPx
        }
        revealCapsule.startWidthPx = (dotPx + capPadH * 2).toFloat()
        revealCapsule.cornerRadiusPx = (dotPx + capPadV * 2) * 0.5f
    }

    private fun syncDotDiameterForStageWidth(stageWidthPx: Int) {
        val targetPt = if (compactH) 26f else 28f
        val innerAvail = (stageWidthPx - capPadH * 2).coerceAtLeast(1)
        val fittedDotPx = metrics.fitRowItemPx(
            availWidthPx = innerAvail,
            count = ThemeStyleProfile.PALETTE_SIZE,
            targetItemPt = targetPt,
            minGapPt = 1f,
        )
        if (fittedDotPx != syncedDotPx) {
            applySyncedDotDiameter(fittedDotPx)
        }
    }

    fun applyMetrics(uiMetrics: UiMetrics, compactHeight: Boolean) {
        metrics = uiMetrics
        compactH = compactHeight
        labelTv.setScaledTextSize(metrics, if (compactH) 12.5f else 13f)
        labelTv.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = metrics.px(if (compactH) 5f else 6f)
        }

        // Lock identical horizontal inset and diameter on both collapsed currentDot and
        // expanded swatches so expanding and gliding back never change dot size or slot-0 anchor.
        capPadH = metrics.px(if (compactH) 3f else 3.5f)
        capPadV = metrics.px(if (compactH) 1.5f else 2f)
        val targetPt = if (compactH) 26f else 28f
        val dotPx = if (rightStage.width > 0) {
            metrics.fitRowItemPx(
                availWidthPx = (rightStage.width - capPadH * 2).coerceAtLeast(1),
                count = ThemeStyleProfile.PALETTE_SIZE,
                targetItemPt = targetPt,
                minGapPt = 1f,
            )
        } else {
            metrics.px(targetPt)
        }

        currentDot.metrics = metrics
        paletteSwatches.forEach { sw -> sw.metrics = metrics }
        (controlsHolder.layoutParams as? LayoutParams)?.marginStart = metrics.px(if (compactH) 6.5f else 7.5f)

        revealCapsule.setPadding(capPadH, capPadV, capPadH, capPadV)
        revealCapsule.strokeWidthPx = metrics.strokePx(StrokeTokens.SUBTLE)
        applySyncedDotDiameter(dotPx)
        applyRevealProgress(revealProgress)
    }

    fun bindColors(
        selectedColor: Int,
        palette: List<Int>,
        tokens: DesignTokens,
        sheetFillColor: Int,
    ) {
        labelTv.setTextColor(if (expanded) tokens.accent else tokens.textPrimary)

        currentDot.swatchColor = selectedColor
        currentDot.isSwatchSelected = false
        currentDot.accentColor = tokens.accent
        currentDot.ringGapColor = sheetFillColor
        currentDot.borderHintColor = subtleLowContrastBorder(selectedColor, sheetFillColor)

        val normSel = selectedColor and 0xFFFFFF
        val capsuleBg = tokens.surfaceElevated
        var matchedIdx = -1
        paletteSwatches.forEachIndexed { fixedIdx, sw ->
            val c = palette.getOrElse(fixedIdx) { Color.BLACK }
            val isSel = (c and 0xFFFFFF) == normSel
            if (isSel && matchedIdx < 0) matchedIdx = fixedIdx
            sw.swatchColor = c
            sw.isSwatchSelected = isSel
            sw.accentColor = tokens.accent
            sw.ringGapColor = capsuleBg
            sw.borderHintColor = subtleLowContrastBorder(c, capsuleBg)
        }

        if (expanded && revealAnimator == null) {
            heroSlot = matchedIdx
            swatchRow.heroSlot = heroSlot
            paletteSwatches.forEach { it.selectionRingAlpha = 1f }
        }

        revealCapsule.setCapsuleStyle(
            fillColor = capsuleBg,
            strokeColor = tokens.borderSubtle,
        )
    }

    /**
     * Keeps color dots completely borderless unless the swatch blends into its background
     * (e.g. pure white dot on white sheet), where a whisper-thin hairline preserves legibility.
     */
    private fun subtleLowContrastBorder(swatchColor: Int, behindColor: Int): Int {
        val dr = abs(Color.red(swatchColor) - Color.red(behindColor))
        val dg = abs(Color.green(swatchColor) - Color.green(behindColor))
        val db = abs(Color.blue(swatchColor) - Color.blue(behindColor))
        if (dr + dg + db >= 54) return Color.TRANSPARENT
        return if (ColorMath.isDark(behindColor)) {
            Color.argb(56, 255, 255, 255)
        } else {
            Color.argb(38, 0, 0, 0)
        }
    }

    fun setExpanded(nextExpanded: Boolean, animate: Boolean) {
        if (expanded == nextExpanded && revealAnimator == null &&
            ((nextExpanded && revealProgress >= 0.999f) || (!nextExpanded && revealProgress <= 0.001f))
        ) {
            return
        }
        expanded = nextExpanded
        revealAnimator?.cancel()
        revealAnimator = null

        val target = if (nextExpanded) 1f else 0f
        if (!animate || !isAttachedToWindow || rightStage.width <= 0 || abs(target - revealProgress) < 0.001f) {
            applyRevealProgress(target)
            return
        }

        val start = revealProgress
        val baseMs = if (nextExpanded) MotionSpec.PALETTE_EXPAND_MS else MotionSpec.PALETTE_COLLAPSE_MS
        val scaledMs = (baseMs * abs(target - start)).toLong().coerceAtLeast(90L)
        revealAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = scaledMs
            interpolator = if (nextExpanded) MotionSpec.PALETTE_EXPAND_EASE else MotionSpec.PALETTE_COLLAPSE_EASE
            addUpdateListener { anim ->
                applyRevealProgress(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (revealAnimator === animation) revealAnimator = null
                    if (cancelled) return
                    applyRevealProgress(target)
                }
            })
            start()
        }
    }

    private fun applyRevealProgress(raw: Float) {
        val p = raw.coerceIn(0f, 1f)
        revealProgress = p

        // Original controls remain completely stationary (no translation) and fade smoothly in place.
        controlsHolder.alpha = if (expanded) {
            (1f - p * 1.55f).coerceIn(0f, 1f)
        } else {
            ((1f - p - 0.14f) / 0.86f).coerceIn(0f, 1f)
        }

        if (p <= 0.001f) {
            currentDot.alpha = 1f
            revealCapsule.visibility = View.INVISIBLE
            revealCapsule.revealFraction = 0f
            revealCapsule.chromeAlpha = 0f
            collapsingFromTap = false
            paletteSwatches.forEach { sw ->
                sw.translationX = 0f
                sw.alpha = 1f
                sw.selectionRingAlpha = 1f
            }
            return
        }

        val n = paletteSwatches.size
        val hasHero = heroSlot in 0 until n
        swatchRow.heroSlot = heroSlot
        revealCapsule.visibility = View.VISIBLE
        revealCapsule.revealFraction = p
        revealCapsule.alpha = 1f
        revealCapsule.chromeAlpha = if (expanded) {
            (p / 0.25f).coerceIn(0f, 1f)
        } else {
            (p / 0.30f).coerceIn(0f, 1f)
        }

        currentDot.alpha = if (hasHero) {
            0f
        } else if (expanded) {
            (1f - p * 2.5f).coerceIn(0f, 1f)
        } else {
            (1f - p / 0.30f).coerceIn(0f, 1f)
        }

        for (i in 0 until n) {
            val sw = paletteSwatches[i]
            if (i == heroSlot) {
                sw.translationX = -swatchRow.slotOffsetPx(i) * (1f - p)
                sw.alpha = 1f
                sw.selectionRingAlpha = when {
                    expanded -> ((p - 0.50f) / 0.50f).coerceIn(0f, 1f)
                    collapsingFromTap -> 0f
                    else -> ((p - 0.45f) / 0.55f).coerceIn(0f, 1f)
                }
            } else {
                sw.translationX = 0f
                sw.selectionRingAlpha = if (expanded) 1f else 0f
                sw.alpha = if (expanded) {
                    val stagger = if (n > 1) (i.toFloat() / (n - 1).toFloat()) * 0.46f else 0f
                    val startP = maxOf(0.12f, stagger)
                    ((p - startP) / 0.36f).coerceIn(0f, 1f)
                } else {
                    ((p - 0.38f) / 0.62f).coerceIn(0f, 1f)
                }
            }
        }
    }
}

/**
 * Places swatch 0 flush at left = 0 (exact coordinate match with collapsed `currentDot`)
 * and distributes remaining swatches evenly to the right edge at identical diameter,
 * drawing [heroSlot] last so the gliding active swatch always floats cleanly on top.
 */
private class AlignedSwatchRow(context: Context) : ViewGroup(context) {
    var dotDiameterPx: Int = 72
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    var heroSlot: Int = -1
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        isChildrenDrawingOrderEnabled = true
    }

    override fun getChildDrawingOrder(childCount: Int, drawingPosition: Int): Int {
        val hero = heroSlot
        if (hero !in 0 until childCount) return drawingPosition
        if (drawingPosition == childCount - 1) return hero
        return if (drawingPosition < hero) drawingPosition else drawingPosition + 1
    }

    fun slotOffsetPx(slotIndex: Int): Float {
        val n = childCount
        if (slotIndex <= 0 || n <= 1) return 0f
        val clamped = slotIndex.coerceAtMost(n - 1)
        val first = getChildAt(0)
        val target = getChildAt(clamped)
        if (target.width > 0 && first.width > 0) {
            return (target.left - first.left).toFloat()
        }
        val contentW = (width - paddingLeft - paddingRight).coerceAtLeast(dotDiameterPx)
        val span = (contentW - dotDiameterPx).coerceAtLeast(0).toFloat()
        return (span / (n - 1).toFloat()) * clamped
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val n = childCount
        val effectiveDot = if (n > 0 && availW > 0) {
            minOf(dotDiameterPx, (availW / n).coerceAtLeast(1))
        } else {
            dotDiameterPx
        }
        val exactSpec = MeasureSpec.makeMeasureSpec(effectiveDot, MeasureSpec.EXACTLY)
        for (i in 0 until n) {
            getChildAt(i).measure(exactSpec, exactSpec)
        }
        val measuredW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            effectiveDot * n + paddingLeft + paddingRight
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        setMeasuredDimension(measuredW, effectiveDot + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val n = childCount
        if (n == 0) return
        val contentW = (r - l) - paddingLeft - paddingRight
        val contentH = (b - t) - paddingTop - paddingBottom
        val first = getChildAt(0)
        val dot = first.measuredWidth
        val topY = paddingTop + (contentH - dot) / 2
        if (n == 1) {
            first.layout(paddingLeft, topY, paddingLeft + dot, topY + dot)
            return
        }
        val span = (contentW - dot).coerceAtLeast(0).toFloat()
        val step = span / (n - 1).toFloat()
        for (i in 0 until n) {
            val child = getChildAt(i)
            val x = paddingLeft + (step * i).roundToInt()
            child.layout(x, topY, x + dot, topY + dot)
        }
    }
}

/**
 * Lightweight GPU-friendly stadium capsule that expands smoothly rightward from [startWidthPx]
 * to full width while allowing [chromeAlpha] to fade the pill background/stroke independently
 * of the gliding hero swatch.
 */
private class RevealCapsuleLayout(context: Context) : LinearLayout(context) {
    var startWidthPx: Float = 80f
    var cornerRadiusPx: Float = 24f
    var strokeWidthPx: Float = 2f

    var revealFraction: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var chromeAlpha: Float = 1f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    private var fillColor: Int = Color.TRANSPARENT
    private var strokeColor: Int = Color.TRANSPARENT
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clipPath = Path()

    init {
        setWillNotDraw(false)
    }

    fun setCapsuleStyle(fillColor: Int, strokeColor: Int) {
        if (this.fillColor != fillColor || this.strokeColor != strokeColor) {
            this.fillColor = fillColor
            this.strokeColor = strokeColor
            invalidate()
        }
    }

    private fun currentRightPx(): Float {
        val w = width.toFloat()
        if (w <= 0f) return 0f
        val start = startWidthPx.coerceIn(1f, w)
        return start + (w - start) * revealFraction
    }

    override fun dispatchDraw(canvas: Canvas) {
        val rightPx = currentRightPx()
        val h = height.toFloat()
        if (rightPx <= 1f || h <= 1f) return
        val r = cornerRadiusPx.coerceAtMost(minOf(rightPx, h) * 0.5f)

        val fillA = (Color.alpha(fillColor) * chromeAlpha).roundToInt()
        if (fillA > 0) {
            fillPaint.color = ColorMath.withAlpha(fillColor, fillA)
            canvas.drawRoundRect(0f, 0f, rightPx, h, r, r, fillPaint)
        }

        clipPath.rewind()
        clipPath.addRoundRect(0f, 0f, rightPx, h, r, r, Path.Direction.CW)
        val saveCount = canvas.save()
        canvas.clipPath(clipPath)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(saveCount)

        val strokeA = (Color.alpha(strokeColor) * chromeAlpha).roundToInt()
        if (strokeA > 0 && strokeWidthPx > 0f) {
            val half = strokeWidthPx * 0.5f
            if (rightPx - half > half && h - half > half) {
                strokePaint.color = ColorMath.withAlpha(strokeColor, strokeA)
                strokePaint.strokeWidth = strokeWidthPx
                val sr = (r - half).coerceAtLeast(0f)
                canvas.drawRoundRect(half, half, rightPx - half, h - half, sr, sr, strokePaint)
            }
        }
    }
}

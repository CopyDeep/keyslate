package com.copydeep.keyslate.feature.appearance

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.MotionSpec
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.i18n.AppStrings
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Top-anchored, multi-detent floating control sheet container.
 *
 * - Slides down 1:1 from the top edge during interactive two-finger pull-down or animated show().
 * - Bottom grabber supports 1-finger pull-down expansion across detents, pull-up collapse/dismissal,
 *   rubber-band overscroll, scroll hand-off at maximum detent, and grabber tap cycling.
 * - Blocks descendant focus acquisition so interacting with controls never steals focus from the
 *   active editor or dismisses the soft keyboard.
 */
class DetentSheetLayout(
    context: Context,
    private val onRequestDetents: (cardWidthPx: Int, maxViewportHeightPx: Int) -> IntArray,
    private val onVisibleBottomChanged: (visibleBottomPx: Float) -> Unit = {},
    private val onCanHorizontalSwipeFromChrome: () -> Boolean = { false },
    private val onChromeHorizontalSwipeStart: () -> Unit = {},
    private val onChromeHorizontalSwipeUpdate: (dxPx: Float) -> Unit = {},
    private val onChromeHorizontalSwipeFinish: (dxPx: Float, velocityXPxPerSec: Float, cancelled: Boolean) -> Unit = { _, _, _ -> },
    private val onDismissed: () -> Unit,
    initialMetrics: UiMetrics? = null,
) : FrameLayout(context) {

    val bodyHost: FrameLayout

    private val cardContainer: DragCardLayout
    private val grabberArea: FrameLayout
    private val grabberPill: View
    private val sheetViewport: FrameLayout
    private val sheetScroll: ScrollView

    private var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private fun touchSlopPx(): Float = metrics.pxF(8f)
    private fun minFlingVelPx(): Float = metrics.pxF(50f)
    private var lastChromeTokens: DesignTokens? = null
    private var lastChromeUnderlyingBg: Int? = null
    private var leftInsetPx: Int = 0
    private var topInsetPx: Int = 0
    private var rightInsetPx: Int = 0
    private var bottomInsetPx: Int = 0

    private var detentsPx: IntArray = intArrayOf(0)
    private var currentDetentIdx: Int = 0
    private var currentViewportHeightPx: Float = 0f
    private var currentDismissOffsetPx: Float = 0f
    private var detentAnimator: ValueAnimator? = null
    private var openState: Boolean = false
    private var isDismissing: Boolean = false
    private var isInteractiveOpening: Boolean = false
    private var isInteractiveDismissing: Boolean = false
    private var dismissStartOffsetPx: Float = 0f
    private val relayoutAfterSizeChangeRunnable = Runnable {
        if (!isAttachedToWindow || width <= 0 || height <= 0) return@Runnable
        applyContainerMetrics()
        if (isOpen() && !isInteractiveOpening && !isInteractiveDismissing) {
            recomputeDetents(animate = false)
        }
    }

    init {
        visibility = View.GONE
        clipChildren = false
        clipToPadding = false
        isClickable = false
        isFocusable = false

        cardContainer = DragCardLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            clipToOutline = true
        }

        sheetViewport = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = true
            isFocusable = false
        }
        sheetScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = false
            isFocusableInTouchMode = false
        }
        bodyHost = FrameLayout(context).apply {
            isFocusable = false
        }

        sheetScroll.addView(
            bodyHost,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        sheetViewport.addView(
            sheetScroll,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        grabberArea = FrameLayout(context).apply {
            id = R.id.appearance_sheet_grabber
            contentDescription = AppStrings.ZH_CN.grabberContentDesc
            isFocusable = false
        }
        grabberPill = View(context).apply {
            isFocusable = false
        }
        grabberArea.addView(grabberPill, LayoutParams(metrics.px(38f), metrics.px(4f), Gravity.CENTER))

        cardContainer.addView(
            sheetViewport,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        cardContainer.addView(
            grabberArea,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(cardContainer)
        applyContainerMetrics()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(relayoutAfterSizeChangeRunnable)
        detentAnimator?.cancel()
        detentAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            // Defer layoutParams mutations out of View.layout() so Android never swallows
            // the follow-up requestLayout() during orientation or background-resume transitions.
            removeCallbacks(relayoutAfterSizeChangeRunnable)
            post(relayoutAfterSizeChangeRunnable)
        }
    }

    fun isOpen(): Boolean = openState && visibility == View.VISIBLE && !isDismissing
    fun isShowingOrAnimating(): Boolean = openState || isDismissing || visibility == View.VISIBLE
    fun currentDetentIndex(): Int = currentDetentIdx
    fun detentCount(): Int = detentsPx.size
    fun currentVisibleBottomPx(): Float {
        if (!openState && visibility != View.VISIBLE) return 0f
        return (cardTopMarginPx() + currentViewportHeightPx + grabberHeightPx() - currentDismissOffsetPx)
            .coerceAtLeast(0f)
    }

    fun computeCardWidthPx(): Int =
        computeHorizontalPlacement(
            windowWidthPx = resolveWindowWidthPx(),
            leftInsetPx = leftInsetPx,
            rightInsetPx = rightInsetPx,
            metrics = metrics,
        ).widthPx

    private fun resolveWindowWidthPx(): Int {
        val estW = (metrics.usableWidthPx + leftInsetPx + rightInsetPx).coerceAtLeast(1)
        // Reject stale pre-rotation View bounds whose width diverges sharply from the rotated window,
        // while never falling back to full physical displayWidthPx (which clips split-screen panes).
        if (width > 0 && height > 0 && abs(width - estW) <= estW * 0.35f) return width
        val parentView = parent as? View
        if (parentView != null && parentView.width > 0 && parentView.height > 0 &&
            abs(parentView.width - estW) <= estW * 0.35f
        ) {
            return parentView.width
        }
        return estW
    }

    private fun resolveWindowHeightPx(): Int {
        val estH = (metrics.usableHeightPx + topInsetPx + bottomInsetPx).coerceAtLeast(1)
        if (width > 0 && height > 0 && abs(height - estH) <= estH * 0.45f) return height
        val parentView = parent as? View
        if (parentView != null && parentView.width > 0 && parentView.height > 0 &&
            abs(parentView.height - estH) <= estH * 0.45f
        ) {
            return parentView.height
        }
        return estH
    }

    private fun cardTopMarginPx(): Int = if (metrics.isCompactHeight) {
        if (topInsetPx > 0) (topInsetPx - metrics.px(3f)).coerceAtLeast(metrics.px(2f)) else metrics.px(3f)
    } else {
        topInsetPx + metrics.px(6f)
    }

    private fun grabberHeightPx(): Float {
        val measured = grabberArea.measuredHeight
        return if (measured > 0) measured.toFloat() else metrics.pxF(if (metrics.isCompactHeight) 11.5f else 17f)
    }

    private fun computeMaxViewportHeightPx(): Int {
        val winH = resolveWindowHeightPx()
        val topM = cardTopMarginPx()
        val bottomGap = bottomInsetPx + metrics.px(if (metrics.isCompactHeight) 4f else 12f)
        val availBetween = (winH - topM - bottomGap - grabberHeightPx().roundToInt())
            .coerceAtLeast(metrics.px(88f))
        val ratioCap = (metrics.usableHeightPx * if (metrics.isCompactHeight) 0.84f else 0.72f)
            .roundToInt()
            .coerceAtLeast(metrics.px(110f))
        return min(availBetween, ratioCap).coerceAtLeast(metrics.px(88f))
    }

    fun updateMetricsAndInsets(
        uiMetrics: UiMetrics,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        val metricsChanged = metrics != uiMetrics
        metrics = uiMetrics
        leftInsetPx = left
        topInsetPx = top
        rightInsetPx = right
        bottomInsetPx = bottom
        applyContainerMetrics()
        if (metricsChanged) {
            val t = lastChromeTokens
            val bg = lastChromeUnderlyingBg
            if (t != null && bg != null) {
                styleChrome(t, bg)
            }
        }
        if (isOpen() && !isInteractiveOpening && !isInteractiveDismissing) recomputeDetents(animate = false)
    }

    fun updateStrings(strings: AppStrings) {
        grabberArea.contentDescription = strings.grabberContentDesc
    }

    fun styleChrome(tokens: DesignTokens, underlyingBg: Int) {
        lastChromeTokens = tokens
        lastChromeUnderlyingBg = underlyingBg
        val surface = tokens.floatingSheetSurface(underlyingBg)
        UiPrimitives.applySoftElevation(
            cardContainer,
            metrics,
            elevationPt = 6.5f,
            darkBackground = surface.darkBackground,
        )
        UiPrimitives.applySquircleBg(
            view = cardContainer,
            metrics = metrics,
            fillColor = surface.fill,
            radiusPt = RadiusTokens.SHEET,
            strokeColor = surface.stroke,
            strokePt = 1f,
        )
        UiPrimitives.applySquircleBg(grabberPill, metrics, tokens.grabber, 2f)
    }

    // ======================== Interactive Two-Finger Pull-Down ========================

    fun beginInteractivePull() {
        detentAnimator?.cancel()
        detentAnimator = null
        isDismissing = false
        isInteractiveOpening = true
        isInteractiveDismissing = false
        openState = true
        sheetScroll.scrollTo(0, 0)

        applyContainerMetrics()
        detentsPx = onRequestDetents(computeCardWidthPx(), computeMaxViewportHeightPx())
        currentDetentIdx = 0
        val startH = detentsPx.firstOrNull()?.toFloat() ?: metrics.pxF(120f)
        val hiddenOff = hiddenDismissOffsetPx(startH)
        visibility = View.VISIBLE
        applyGeometry(startH, hiddenOff)
        cardContainer.alpha = 0f
    }

    fun updateInteractivePull(pullDistancePx: Float) {
        if (!isInteractiveOpening || detentsPx.isEmpty()) return
        val h0 = detentsPx[0].toFloat()
        val hiddenOff = hiddenDismissOffsetPx(h0)
        val travel = interactiveRevealTravelPx(h0)
        val clampedPull = pullDistancePx.coerceAtLeast(0f)

        if (clampedPull <= travel) {
            val f = (clampedPull / travel).coerceIn(0f, 1f)
            applyGeometry(h0, hiddenOff * (1f - f))
            cardContainer.alpha = (f * 1.45f).coerceIn(0f, 1f)
        } else {
            val over = ((clampedPull - travel) * 0.16f).coerceAtMost(metrics.pxF(22f))
            applyGeometry(h0 + over, 0f)
            cardContainer.alpha = 1f
        }
    }

    /**
     * Completes an interactive pull-down. Returns `true` if settling open, `false` if retracting closed.
     */
    fun finishInteractivePull(
        pullDistancePx: Float,
        velocityYPxPerSec: Float,
        cancelled: Boolean,
    ): Boolean {
        isInteractiveOpening = false
        if (cancelled || detentsPx.isEmpty()) {
            dismiss(animate = true, notifyDismissed = true)
            return false
        }
        val h0 = detentsPx[0].toFloat()
        val travel = interactiveRevealTravelPx(h0)
        val minVel = minFlingVelPx()
        val shouldOpen = when {
            velocityYPxPerSec > minVel * 2.5f -> true
            velocityYPxPerSec < -minVel * 2.5f -> false
            else -> pullDistancePx >= travel * 0.30f
        }
        if (shouldOpen) {
            currentDetentIdx = 0
            animateTo(h0, 0f, animate = true, dismissing = false)
            return true
        }
        dismiss(animate = true, notifyDismissed = true)
        return false
    }

    private fun hiddenDismissOffsetPx(baseHeightPx: Float): Float =
        baseHeightPx + grabberHeightPx() + cardTopMarginPx() + metrics.pxF(18f)

    private fun interactiveRevealTravelPx(baseHeightPx: Float): Float =
        (baseHeightPx + grabberHeightPx()).coerceIn(metrics.pxF(110f), metrics.pxF(210f))

    // ======================== Interactive Pull-Up Dismiss (2-Finger & Backdrop) ========================

    fun beginInteractiveDismiss() {
        if (!isOpen() || detentsPx.isEmpty()) return
        detentAnimator?.cancel()
        detentAnimator = null
        isInteractiveOpening = false
        isInteractiveDismissing = true
        dismissStartOffsetPx = currentDismissOffsetPx
    }

    fun updateInteractiveDismiss(dragUpDistancePx: Float) {
        if (!isInteractiveDismissing || detentsPx.isEmpty()) return
        val h0 = detentsPx[0].toFloat()
        val hiddenOff = hiddenDismissOffsetPx(h0)
        if (dragUpDistancePx >= 0f) {
            val nextOff = (dismissStartOffsetPx + dragUpDistancePx).coerceIn(0f, hiddenOff)
            applyGeometry(h0, nextOff)
        } else {
            val over = ((-dragUpDistancePx) * 0.16f).coerceAtMost(metrics.pxF(22f))
            applyGeometry(h0 + over, 0f)
        }
    }

    /**
     * Completes an interactive pull-up dismiss. Returns `true` if committing to close,
     * `false` if springing back open.
     */
    fun finishInteractiveDismiss(
        dragUpDistancePx: Float,
        velocityYPxPerSec: Float,
        cancelled: Boolean,
    ): Boolean {
        if (!isInteractiveDismissing) return false
        isInteractiveDismissing = false
        if (detentsPx.isEmpty()) return false
        val h0 = detentsPx[0].toFloat()
        if (cancelled) {
            animateTo(h0, 0f, animate = true, dismissing = false)
            return false
        }
        val hiddenOff = hiddenDismissOffsetPx(h0)
        val dismissThreshold = min(metrics.pxF(56f), hiddenOff * 0.28f)
        val minVel = minFlingVelPx()
        val shouldClose = when {
            velocityYPxPerSec < -minVel * 2.5f -> true
            velocityYPxPerSec > minVel * 2.5f -> false
            else -> currentDismissOffsetPx >= dismissThreshold || dragUpDistancePx >= dismissThreshold
        }
        if (shouldClose) {
            dismiss(animate = true, notifyDismissed = true)
            return true
        }
        animateTo(h0, 0f, animate = true, dismissing = false)
        return false
    }

    fun updateLiveViewportHeight(heightPx: Float) {
        if (!isOpen() || isInteractiveOpening || isInteractiveDismissing) return
        detentAnimator?.cancel()
        detentAnimator = null
        applyGeometry(heightPx.coerceAtLeast(metrics.pxF(44f)), 0f)
    }

    fun currentMaxViewportHeightPx(): Int = computeMaxViewportHeightPx()

    // ======================== Programmatic Show / Dismiss / Detents ========================

    fun show(animate: Boolean = true) {
        detentAnimator?.cancel()
        detentAnimator = null
        isDismissing = false
        isInteractiveOpening = false
        isInteractiveDismissing = false
        openState = true
        sheetScroll.scrollTo(0, 0)

        applyContainerMetrics()
        detentsPx = onRequestDetents(computeCardWidthPx(), computeMaxViewportHeightPx())
        currentDetentIdx = 0
        val startH = detentsPx.firstOrNull()?.toFloat() ?: metrics.pxF(140f)
        visibility = View.VISIBLE

        if (!animate || !isAttachedToWindow) {
            applyGeometry(startH, 0f)
            cardContainer.alpha = 1f
            return
        }

        val slideDist = hiddenDismissOffsetPx(startH).coerceAtMost(metrics.pxF(240f))
        applyGeometry(startH, slideDist)
        cardContainer.alpha = 0f
        detentAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MotionSpec.SHEET_ENTER_MS
            interpolator = MotionSpec.EASE_OUT_EXPO
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                applyGeometry(startH, slideDist * (1f - f), updateAlpha = false)
                cardContainer.alpha = (f * 1.25f).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (detentAnimator === animation) detentAnimator = null
                    if (cancelled) return
                    if (!isDismissing && openState) {
                        applyGeometry(startH, 0f)
                        cardContainer.alpha = 1f
                    }
                }
            })
            start()
        }
    }

    fun dismiss(animate: Boolean = true, notifyDismissed: Boolean = false) {
        isInteractiveOpening = false
        isInteractiveDismissing = false
        if (!openState && visibility != View.VISIBLE) return
        detentAnimator?.cancel()
        detentAnimator = null

        if (!animate || visibility != View.VISIBLE || !isAttachedToWindow) {
            finishDismiss(notifyDismissed)
            return
        }

        isDismissing = true
        val startH = currentViewportHeightPx.coerceAtLeast(detentsPx.firstOrNull()?.toFloat() ?: metrics.pxF(100f))
        val targetOffset = hiddenDismissOffsetPx(startH)
        animateTo(startH, targetOffset, animate = true, dismissing = true, notifyOnEnd = notifyDismissed)
    }

    fun setDetentIndex(index: Int, animate: Boolean = true) {
        if (detentsPx.isEmpty()) return
        val clamped = index.coerceIn(0, detentsPx.lastIndex)
        currentDetentIdx = clamped
        animateTo(detentsPx[clamped].toFloat(), 0f, animate = animate, dismissing = false)
    }

    fun recomputeDetents(animate: Boolean = false) {
        applyContainerMetrics()
        detentsPx = onRequestDetents(computeCardWidthPx(), computeMaxViewportHeightPx())
        if (detentsPx.isEmpty()) return
        currentDetentIdx = currentDetentIdx.coerceIn(0, detentsPx.lastIndex)
        val targetH = detentsPx[currentDetentIdx].toFloat()
        if (animate) {
            animateTo(targetH, 0f, animate = true, dismissing = false)
        } else {
            detentAnimator?.cancel()
            detentAnimator = null
            cardContainer.translationX = 0f
            cardContainer.alpha = 1f
            applyGeometry(targetH, 0f)
            cardContainer.requestLayout()
        }
    }

    fun resetToFirstDetentAndRecompute(animate: Boolean = true) {
        sheetScroll.scrollTo(0, 0)
        detentsPx = onRequestDetents(computeCardWidthPx(), computeMaxViewportHeightPx())
        if (detentsPx.isEmpty()) return
        currentDetentIdx = 0
        val targetH = detentsPx[0].toFloat()
        if (animate) {
            animateTo(targetH, 0f, animate = true, dismissing = false)
        } else {
            detentAnimator?.cancel()
            detentAnimator = null
            applyGeometry(targetH, 0f)
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun applyContainerMetrics() {
        val placement = computeHorizontalPlacement(
            windowWidthPx = resolveWindowWidthPx(),
            leftInsetPx = leftInsetPx,
            rightInsetPx = rightInsetPx,
            metrics = metrics,
        )
        val targetTop = cardTopMarginPx()
        val targetBottom = bottomInsetPx + metrics.px(if (metrics.isCompactHeight) 8f else 10f)
        val cardLp = (cardContainer.layoutParams as? LayoutParams)
            ?: LayoutParams(placement.widthPx, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT)
        if (cardLp.width != placement.widthPx ||
            cardLp.leftMargin != placement.leftMarginPx ||
            cardLp.rightMargin != 0 ||
            cardLp.topMargin != targetTop ||
            cardLp.bottomMargin != targetBottom ||
            cardLp.gravity != (Gravity.TOP or Gravity.LEFT) ||
            cardContainer.layoutParams == null
        ) {
            cardLp.width = placement.widthPx
            cardLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            cardLp.gravity = Gravity.TOP or Gravity.LEFT
            cardLp.leftMargin = placement.leftMarginPx
            cardLp.rightMargin = 0
            cardLp.topMargin = targetTop
            cardLp.bottomMargin = targetBottom
            cardContainer.layoutParams = cardLp
        }
        val padTop = metrics.px(if (metrics.isCompactHeight) 3.5f else 6f)
        val padBot = metrics.px(if (metrics.isCompactHeight) 4.5f else 7.5f)
        if (grabberArea.paddingTop != padTop || grabberArea.paddingBottom != padBot) {
            grabberArea.setPadding(0, padTop, 0, padBot)
        }
        val pillW = metrics.px(if (metrics.isCompactHeight) 34f else 38f)
        val pillH = metrics.px(if (metrics.isCompactHeight) 3.5f else 4f)
        val pillLp = (grabberPill.layoutParams as? LayoutParams)
            ?: LayoutParams(pillW, pillH, Gravity.CENTER)
        if (pillLp.width != pillW || pillLp.height != pillH || grabberPill.layoutParams == null) {
            pillLp.width = pillW
            pillLp.height = pillH
            pillLp.gravity = Gravity.CENTER
            grabberPill.layoutParams = pillLp
        }
    }

    private fun applyGeometry(viewportHeightPx: Float, dismissOffsetPx: Float, updateAlpha: Boolean = true) {
        currentViewportHeightPx = viewportHeightPx
        currentDismissOffsetPx = dismissOffsetPx
        val intH = viewportHeightPx.roundToInt().coerceAtLeast(1)
        val lp = sheetViewport.layoutParams
        if (lp != null && lp.height != intH) {
            lp.height = intH
            sheetViewport.layoutParams = lp
        }
        cardContainer.translationY = -dismissOffsetPx
        if (updateAlpha && !isInteractiveOpening) {
            val baseH = detentsPx.firstOrNull()?.toFloat()?.coerceAtLeast(metrics.pxF(80f)) ?: metrics.pxF(120f)
            val hiddenOff = hiddenDismissOffsetPx(baseH).coerceAtLeast(1f)
            val remain = (1f - dismissOffsetPx / hiddenOff).coerceIn(0f, 1f)
            cardContainer.alpha = (remain * 1.45f).coerceIn(0f, 1f)
        }
        onVisibleBottomChanged(currentVisibleBottomPx())
    }

    private fun animateTo(
        targetHeight: Float,
        targetDismissOffset: Float,
        animate: Boolean,
        dismissing: Boolean,
        notifyOnEnd: Boolean = true,
    ) {
        detentAnimator?.cancel()
        detentAnimator = null
        val startH = currentViewportHeightPx
        val startOff = currentDismissOffsetPx
        val startAlpha = cardContainer.alpha
        if (!animate || !isAttachedToWindow || (abs(targetHeight - startH) < 1f && abs(targetDismissOffset - startOff) < 1f)) {
            if (dismissing) finishDismiss(notifyOnEnd) else {
                cardContainer.alpha = 1f
                applyGeometry(targetHeight, targetDismissOffset)
            }
            return
        }
        val animDurationMs = if (dismissing) {
            val hiddenOff = hiddenDismissOffsetPx(startH.coerceAtLeast(metrics.pxF(80f))).coerceAtLeast(1f)
            val remainRatio = ((targetDismissOffset - startOff) / hiddenOff).coerceIn(0.22f, 1f)
            (MotionSpec.SHEET_DISMISS_MS * remainRatio).roundToLong().coerceIn(75L, MotionSpec.SHEET_DISMISS_MS)
        } else {
            MotionSpec.DETENT_SETTLE_MS
        }
        detentAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = animDurationMs
            interpolator = MotionSpec.EASE_OUT_EXPO
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                applyGeometry(
                    startH + (targetHeight - startH) * f,
                    startOff + (targetDismissOffset - startOff) * f,
                    updateAlpha = false,
                )
                cardContainer.alpha = if (dismissing) {
                    (startAlpha * (1f - f)).coerceIn(0f, 1f)
                } else {
                    (startAlpha + (1f - startAlpha) * f).coerceIn(0f, 1f)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (detentAnimator === animation) detentAnimator = null
                    if (cancelled) return
                    if (dismissing) {
                        finishDismiss(notifyOnEnd)
                    } else {
                        cardContainer.alpha = 1f
                        applyGeometry(targetHeight, targetDismissOffset)
                    }
                }
            })
            start()
        }
    }

    private fun finishDismiss(notifyDismissed: Boolean) {
        val wasActive = openState || isDismissing
        openState = false
        isDismissing = false
        isInteractiveOpening = false
        isInteractiveDismissing = false
        currentDetentIdx = 0
        currentDismissOffsetPx = 0f
        cardContainer.releaseDragTracking()
        visibility = View.GONE
        cardContainer.translationY = 0f
        cardContainer.alpha = 1f
        onVisibleBottomChanged(0f)
        if (notifyDismissed && wasActive) onDismissed()
    }

    private inner class DragCardLayout(context: Context) : LinearLayout(context) {
        private var downRawX = 0f
        private var downRawY = 0f
        private var horizOriginRawX = 0f
        private var activePointerId = MotionEvent.INVALID_POINTER_ID
        private var downInGrabber = false
        private var dragStartCombined = 0f
        private var isDragging = false
        private var isChromeHorizontalSwiping = false
        private var horizontalLocked = false
        private var velocityTracker: VelocityTracker? = null

        override fun onDetachedFromWindow() {
            releaseDragTracking()
            super.onDetachedFromWindow()
        }

        fun releaseDragTracking() {
            isDragging = false
            isChromeHorizontalSwiping = false
            horizontalLocked = false
            activePointerId = MotionEvent.INVALID_POINTER_ID
            velocityTracker?.recycle()
            velocityTracker = null
        }

        private fun addRawVelocityMovement(ev: MotionEvent) {
            val vt = velocityTracker ?: return
            val copy = MotionEvent.obtain(ev)
            copy.offsetLocation(ev.rawX - ev.x, ev.rawY - ev.y)
            vt.addMovement(copy)
            copy.recycle()
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (isDismissing || isInteractiveOpening || isInteractiveDismissing || detentsPx.isEmpty()) return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    detentAnimator?.cancel()
                    detentAnimator = null
                    activePointerId = ev.getPointerId(0)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    horizOriginRawX = ev.rawX
                    downInGrabber = ev.y >= grabberArea.top - metrics.pxF(2f)
                    dragStartCombined = currentViewportHeightPx - currentDismissOffsetPx
                    isDragging = false
                    isChromeHorizontalSwiping = false
                    horizontalLocked = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()
                    addRawVelocityMovement(ev)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (horizontalLocked) return false
                    val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) ev.findPointerIndex(activePointerId) else 0
                    if (pIdx < 0) return false
                    val curRawX = ev.getX(pIdx) + (ev.rawX - ev.x)
                    val curRawY = ev.getY(pIdx) + (ev.rawY - ev.y)
                    addRawVelocityMovement(ev)
                    val dx = curRawX - downRawX
                    val dy = curRawY - downRawY
                    val slop = touchSlopPx()
                    val hSlop = slop * 0.8f
                    if (abs(dx) > hSlop && abs(dx) > abs(dy) * 1.05f) {
                        if (downInGrabber && onCanHorizontalSwipeFromChrome()) {
                            isChromeHorizontalSwiping = true
                            horizOriginRawX = curRawX
                            onChromeHorizontalSwipeStart()
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                        horizontalLocked = true
                        return false
                    }
                    val vSlop = if (downInGrabber) slop * 0.55f else slop
                    if (abs(dy) > vSlop && abs(dy) > abs(dx) * 1.1f) {
                        val atMax = currentDetentIdx == detentsPx.lastIndex && currentDismissOffsetPx <= 0.5f
                        if (!downInGrabber && atMax) {
                            if ((dy < 0f && sheetScroll.canScrollVertically(1)) ||
                                (dy > 0f && sheetScroll.canScrollVertically(-1))
                            ) {
                                return false
                            }
                        }
                        isDragging = true
                        downRawY = curRawY
                        dragStartCombined = currentViewportHeightPx - currentDismissOffsetPx
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    releaseDragTracking()
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isDismissing || isInteractiveOpening || isInteractiveDismissing || detentsPx.isEmpty()) return false
            addRawVelocityMovement(event)
            val hMin = detentsPx.first().toFloat()
            val hMax = detentsPx.last().toFloat()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> return true
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (isChromeHorizontalSwiping) {
                        isChromeHorizontalSwiping = false
                        horizontalLocked = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        onChromeHorizontalSwipeFinish(0f, 0f, true)
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val liftedId = event.getPointerId(event.actionIndex)
                    if (liftedId == activePointerId) {
                        val newIdx = if (event.actionIndex == 0) 1 else 0
                        if (newIdx < event.pointerCount) {
                            activePointerId = event.getPointerId(newIdx)
                            val nextRawY = event.getY(newIdx) + (event.rawY - event.y)
                            downRawY = nextRawY
                            dragStartCombined = currentViewportHeightPx - currentDismissOffsetPx
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) event.findPointerIndex(activePointerId) else 0
                    if (pIdx < 0) return true
                    val curRawX = event.getX(pIdx) + (event.rawX - event.x)
                    val curRawY = event.getY(pIdx) + (event.rawY - event.y)
                    if (isChromeHorizontalSwiping) {
                        onChromeHorizontalSwipeUpdate(curRawX - horizOriginRawX)
                        return true
                    }
                    val dx = curRawX - downRawX
                    val dy = curRawY - downRawY
                    val slop = touchSlopPx()
                    if (!isDragging && abs(dx) > slop * 0.8f && abs(dx) > abs(dy) * 1.05f && onCanHorizontalSwipeFromChrome()) {
                        isChromeHorizontalSwiping = true
                        horizOriginRawX = curRawX
                        onChromeHorizontalSwipeStart()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onChromeHorizontalSwipeUpdate(0f)
                        return true
                    }
                    if (!isDragging && abs(dy) > slop * 0.5f && abs(dy) > abs(dx) * 1.05f) {
                        isDragging = true
                        downRawY = curRawY
                        dragStartCombined = currentViewportHeightPx - currentDismissOffsetPx
                    }
                    if (isDragging) {
                        // Top-anchored: dragging DOWN (dy > 0) expands; dragging UP (dy < 0) shrinks/dismisses.
                        val raw = dragStartCombined + (curRawY - downRawY)
                        when {
                            raw >= hMax -> {
                                val over = ((raw - hMax) * 0.18f).coerceAtMost(metrics.pxF(26f))
                                applyGeometry(hMax + over, 0f)
                            }
                            raw >= hMin -> applyGeometry(raw, 0f)
                            else -> applyGeometry(
                                hMin,
                                (hMin - raw).coerceIn(0f, hiddenDismissOffsetPx(hMin)),
                            )
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) event.findPointerIndex(activePointerId) else 0
                    val endRawX = if (pIdx >= 0) event.getX(pIdx) + (event.rawX - event.x) else event.rawX
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null
                    activePointerId = MotionEvent.INVALID_POINTER_ID

                    if (isChromeHorizontalSwiping) {
                        isChromeHorizontalSwiping = false
                        horizontalLocked = false
                        parent?.requestDisallowInterceptTouchEvent(false)
                        onChromeHorizontalSwipeFinish(
                            endRawX - horizOriginRawX,
                            vx,
                            event.actionMasked == MotionEvent.ACTION_CANCEL,
                        )
                        return true
                    }

                    val wasDragging = isDragging
                    isDragging = false
                    horizontalLocked = false

                    if (!wasDragging) {
                        if (downInGrabber && event.actionMasked == MotionEvent.ACTION_UP) {
                            if (detentsPx.size > 1) {
                                setDetentIndex((currentDetentIdx + 1) % detentsPx.size, animate = true)
                            } else {
                                dismiss(animate = true, notifyDismissed = true)
                            }
                        }
                        return true
                    }

                    if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        if (!isDismissing && !isInteractiveDismissing) {
                            setDetentIndex(currentDetentIdx, animate = true)
                        }
                        return true
                    }

                    val combined = currentViewportHeightPx - currentDismissOffsetPx
                    val dismissThreshold = min(metrics.pxF(54f), hMin * 0.36f)

                    // Fling UP (vy < 0): collapse one detent or dismiss
                    val minVel = minFlingVelPx()
                    val upFlingMultiplier = if (detentsPx.size == 1) 2.6f else 4.5f
                    if (vy < -minVel * upFlingMultiplier) {
                        val superFast = vy < -minVel * 9.5f
                        if (detentsPx.size == 1 || superFast || currentDismissOffsetPx > metrics.pxF(16f) || combined <= hMin + metrics.pxF(16f)) {
                            dismiss(animate = true, notifyDismissed = true)
                            return true
                        }
                        val nextLower = detentsPx.indexOfLast { it < combined - metrics.pxF(12f) }.coerceAtLeast(0)
                        setDetentIndex(nextLower, animate = true)
                        return true
                    }
                    // Fling DOWN (vy > 0): expand to next detent (or max detent on fast flick)
                    if (vy > minVel * 3.8f) {
                        val target = if (vy > minVel * 10f) {
                            detentsPx.lastIndex
                        } else {
                            detentsPx.indexOfFirst { it > combined + metrics.pxF(12f) }
                                .let { if (it >= 0) it else detentsPx.lastIndex }
                        }
                        setDetentIndex(target, animate = true)
                        return true
                    }
                    if (currentDismissOffsetPx > dismissThreshold) {
                        dismiss(animate = true, notifyDismissed = true)
                        return true
                    }
                    var nearestIdx = 0
                    var bestDist = Float.MAX_VALUE
                    detentsPx.forEachIndexed { idx, h ->
                        val d = abs(combined - h)
                        if (d < bestDist) {
                            bestDist = d
                            nearestIdx = idx
                        }
                    }
                    setDetentIndex(nearestIdx, animate = true)
                    return true
                }
            }
            return true
        }
    }

    internal data class HorizontalPlacement(
        val widthPx: Int,
        val leftMarginPx: Int,
    )

    companion object {
        private const val MIN_COMFORT_WIDE_SHEET_PT = 480f

        /**
         * Computes physical-screen-centered card width and left offset while strictly staying
         * clear of asymmetric display cutouts and system bars on either edge (LTR & RTL safe).
         */
        internal fun computeHorizontalPlacement(
            windowWidthPx: Int,
            leftInsetPx: Int,
            rightInsetPx: Int,
            metrics: UiMetrics,
        ): HorizontalPlacement {
            val windowW = windowWidthPx.coerceAtLeast(1)
            val leftInset = leftInsetPx.coerceAtLeast(0)
            val rightInset = rightInsetPx.coerceAtLeast(0)
            val wide = metrics.useWideSheetLayout
            val edgeGap = metrics.px(if (wide) 14f else 12f)

            val rawSafeW = windowW - leftInset - rightInset
            val effectiveGap = if (rawSafeW > edgeGap * 2) edgeGap else (rawSafeW / 4).coerceAtLeast(0)
            val leftSafe = (leftInset + effectiveGap).coerceAtMost(windowW - 1)
            val rightSafe = (windowW - rightInset - effectiveGap).coerceAtLeast(leftSafe + 1)
            val safeAvailW = (rightSafe - leftSafe).coerceAtLeast(1)

            val maxCardW = metrics.px(if (wide) 680f else 460f)
            val targetAvailW = if (wide) {
                val symInset = maxOf(leftInset, rightInset)
                val symAvailW = windowW - (symInset + effectiveGap) * 2
                if (symAvailW >= metrics.px(MIN_COMFORT_WIDE_SHEET_PT)) symAvailW else safeAvailW
            } else {
                safeAvailW
            }

            val cardW = min(maxCardW, targetAvailW).coerceIn(1, safeAvailW)
            val idealLeft = (windowW - cardW) / 2
            val cardLeft = idealLeft.coerceIn(leftSafe, (rightSafe - cardW).coerceAtLeast(leftSafe))
            return HorizontalPlacement(widthPx = cardW, leftMarginPx = cardLeft)
        }
    }
}

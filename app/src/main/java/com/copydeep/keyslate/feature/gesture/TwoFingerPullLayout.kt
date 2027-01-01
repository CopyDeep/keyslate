package com.copydeep.keyslate.feature.gesture

import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.UiMetrics
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Zero-cursor-jump two-finger pull-down / pull-up container for the unified Top Control Deck.
 *
 * - Single-finger touches pass untouched to [contentView] while closed (zero input lag, zero interference).
 * - The instant a 2nd finger lands (`ACTION_POINTER_DOWN` with `pointerCount == 2`) while closed,
 *   this layout unconditionally intercepts and dispatches `ACTION_CANCEL` to children, mathematically
 *   preventing `EditText` cursor jumps, insertion handles, or selection changes.
 * - While open, two-finger pull-up anywhere on screen OR single-finger pull-up on the backdrop
 *   drives symmetric 1:1 follow-finger dismissal; tapping the backdrop cleanly dismisses in one tap.
 * - Immediately yields if a 3rd finger touches (`pointerCount >= 3`) so system 3-finger
 *   screenshot gestures remain completely undisturbed.
 */
class TwoFingerPullLayout(
    context: Context,
    private val contentView: View,
    private val overlayView: View,
    private val isDeckOpen: () -> Boolean,
    private val canStartPullDown: () -> Boolean = { true },
    private val canStartSwipeUpUnfocus: () -> Boolean = { false },
    private val onPullStart: () -> Unit,
    private val onPullUpdate: (pullDistancePx: Float) -> Unit,
    private val onPullFinish: (pullDistancePx: Float, velocityYPxPerSec: Float, cancelled: Boolean) -> Unit,
    private val onTwoFingerSwipeUpUnfocus: () -> Unit = {},
    private val onDismissDragStart: () -> Unit = {},
    private val onDismissDragUpdate: (dragUpDistancePx: Float) -> Unit = {},
    private val onDismissDragFinish: (dragUpDistancePx: Float, velocityYPxPerSec: Float, cancelled: Boolean) -> Unit = { _, _, _ -> },
    private val onBackdropDismiss: () -> Unit,
    initialMetrics: UiMetrics? = null,
) : FrameLayout(context) {

    private enum class TwoFingerMode { NONE, CLOSED_PENDING, PULL_OPEN, SWIPE_UP_UNFOCUS, PULL_CLOSE }

    private var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private fun touchSlopPx(): Float = metrics.pxF(8f)
    private fun minFlingVelPx(): Float = metrics.pxF(50f)

    private val backdropView: View
    private var backdropActive: Boolean = false
    private var backdropDraggingUp: Boolean = false
    private var backdropVelocityTracker: VelocityTracker? = null
    private var backdropActivePointerId: Int = MotionEvent.INVALID_POINTER_ID

    // Single-finger initial record (used only to guard long single-finger drag before 2nd finger)
    private var firstDownX: Float = 0f
    private var firstDownY: Float = 0f
    private var firstDownTimeMs: Long = 0L
    private var stylusBlocked: Boolean = false

    // Active two-finger tracking
    private var trackingMode: TwoFingerMode = TwoFingerMode.NONE
    private var gestureStarted: Boolean = false
    private var gestureAborted: Boolean = false
    private var pointerIdA: Int = MotionEvent.INVALID_POINTER_ID
    private var pointerIdB: Int = MotionEvent.INVALID_POINTER_ID
    private var startCenterX: Float = 0f
    private var startCenterY: Float = 0f
    private var dragOriginY: Float = 0f
    private var lastDistancePx: Float = 0f

    // Lightweight centroid velocity ring buffer (immune to pointer-index swaps on multi-touch lift)
    private val sampleTimes = LongArray(VELOCITY_SAMPLES)
    private val sampleYs = FloatArray(VELOCITY_SAMPLES)
    private var sampleCount: Int = 0
    private var sampleHead: Int = 0

    init {
        id = R.id.keyslate_pull_layout
        clipChildren = false
        clipToPadding = false

        addView(
            contentView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        backdropView = View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.INVISIBLE
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false

            var tapDownRawX = 0f
            var tapDownRawY = 0f
            var dragUpOriginY = 0f
            var lastUpPx = 0f
            var moved = false

            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        backdropActivePointerId = ev.getPointerId(0)
                        tapDownRawX = ev.rawX
                        tapDownRawY = ev.rawY
                        dragUpOriginY = ev.rawY
                        lastUpPx = 0f
                        moved = false
                        backdropDraggingUp = false
                        backdropVelocityTracker?.recycle()
                        backdropVelocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        moved = true
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        val liftedId = ev.getPointerId(ev.actionIndex)
                        if (liftedId == backdropActivePointerId) {
                            val newIdx = if (ev.actionIndex == 0) 1 else 0
                            if (newIdx < ev.pointerCount) {
                                backdropActivePointerId = ev.getPointerId(newIdx)
                                dragUpOriginY = ev.getY(newIdx) + (ev.rawY - ev.y) + lastUpPx
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val pIdx = if (backdropActivePointerId != MotionEvent.INVALID_POINTER_ID) {
                            ev.findPointerIndex(backdropActivePointerId)
                        } else {
                            0
                        }
                        if (pIdx < 0) return@setOnTouchListener true
                        val curRawX = ev.getX(pIdx) + (ev.rawX - ev.x)
                        val curRawY = ev.getY(pIdx) + (ev.rawY - ev.y)
                        backdropVelocityTracker?.addMovement(ev)
                        val dx = curRawX - tapDownRawX
                        val dy = curRawY - tapDownRawY
                        val slop = touchSlopPx()
                        if (dx * dx + dy * dy > slop * slop) {
                            moved = true
                        }
                        if (!backdropDraggingUp && dy < -slop * 0.75f && abs(dy) > abs(dx) * 1.1f) {
                            backdropDraggingUp = true
                            dragUpOriginY = curRawY
                            lastUpPx = 0f
                            onDismissDragStart()
                        }
                        if (backdropDraggingUp) {
                            lastUpPx = dragUpOriginY - curRawY
                            onDismissDragUpdate(lastUpPx)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        backdropVelocityTracker?.addMovement(ev)
                        backdropVelocityTracker?.computeCurrentVelocity(1000)
                        val vy = backdropVelocityTracker?.yVelocity ?: 0f
                        backdropVelocityTracker?.recycle()
                        backdropVelocityTracker = null
                        backdropActivePointerId = MotionEvent.INVALID_POINTER_ID

                        val wasDragging = backdropDraggingUp
                        backdropDraggingUp = false
                        if (wasDragging) {
                            onDismissDragFinish(lastUpPx, vy, false)
                        } else if (!moved) {
                            v.performClick()
                        }
                        moved = false
                        lastUpPx = 0f
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        backdropVelocityTracker?.recycle()
                        backdropVelocityTracker = null
                        backdropActivePointerId = MotionEvent.INVALID_POINTER_ID
                        val wasDragging = backdropDraggingUp
                        backdropDraggingUp = false
                        moved = false
                        if (wasDragging) {
                            onDismissDragFinish(lastUpPx, 0f, true)
                        }
                        lastUpPx = 0f
                        true
                    }
                    else -> false
                }
            }
            setOnClickListener {
                if (backdropActive || isDeckOpen()) {
                    onBackdropDismiss()
                }
            }
        }
        addView(
            backdropView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        addView(
            overlayView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    override fun onDetachedFromWindow() {
        backdropVelocityTracker?.recycle()
        backdropVelocityTracker = null
        backdropActivePointerId = MotionEvent.INVALID_POINTER_ID
        backdropDraggingUp = false
        resetTracking()
        super.onDetachedFromWindow()
    }

    fun updateMetrics(newMetrics: UiMetrics) {
        metrics = newMetrics
    }

    fun setOverlayBackdropActive(active: Boolean) {
        if (backdropActive != active) {
            backdropActive = active
            backdropView.visibility = if (active) View.VISIBLE else View.INVISIBLE
            if (!active) {
                backdropVelocityTracker?.recycle()
                backdropVelocityTracker = null
                backdropActivePointerId = MotionEvent.INVALID_POINTER_ID
                backdropDraggingUp = false
            }
        }
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // TwoFingerPullLayout never intercepts single-finger touches; only 2-finger chords
        // activate it. Ignoring disallowIntercept here preserves child ScrollView/EditText
        // single-finger scroll arbitration while ensuring 2-finger pull-down and swipe-up
        // unfocus stay reliable everywhere on Demo and Bench.
    }

    private fun tryBeginTwoFingerTracking(ev: MotionEvent, openNow: Boolean): Boolean {
        if (stylusBlocked || backdropDraggingUp) return false
        if (!openNow && !canStartPullDown() && !canStartSwipeUpUnfocus()) return false
        if (ev.pointerCount != 2) return false

        // Protect active long-press / single-finger drag if 2nd finger brushes screen much later.
        val elapsed = ev.eventTime - firstDownTimeMs
        val firstMoved = hypot(ev.getX(0) - firstDownX, ev.getY(0) - firstDownY)
        if (elapsed > TWO_FINGER_CHORD_WINDOW_MS && firstMoved > touchSlopPx() * 2f) {
            return false
        }
        if (ev.getToolType(1) == MotionEvent.TOOL_TYPE_STYLUS) {
            stylusBlocked = true
            return false
        }

        pointerIdA = ev.getPointerId(0)
        pointerIdB = ev.getPointerId(1)
        startCenterX = (ev.getX(0) + ev.getX(1)) * 0.5f
        startCenterY = (ev.getY(0) + ev.getY(1)) * 0.5f
        dragOriginY = startCenterY
        lastDistancePx = 0f
        trackingMode = if (openNow) TwoFingerMode.PULL_CLOSE else TwoFingerMode.CLOSED_PENDING
        gestureStarted = false
        gestureAborted = false
        resetVelocitySamples()
        recordVelocitySample(ev.eventTime, startCenterY)
        return true
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        val openNow = isDeckOpen() || backdropActive

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTracking()
                firstDownX = ev.getX(0)
                firstDownY = ev.getY(0)
                firstDownTimeMs = ev.eventTime
                stylusBlocked = ev.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
                return false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Intercept immediately -> Android dispatches ACTION_CANCEL to children
                // (0 cursor jump while closed; cancels accidental presses while open).
                return tryBeginTwoFingerTracking(ev, openNow)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                resetTracking()
                return false
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val openNow = isDeckOpen() || backdropActive
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Reached only when no child consumed ACTION_DOWN (e.g., non-clickable Bench header
                // or whitespace). Accept the stream so a subsequent 2nd finger can still start a
                // two-finger pull-down or swipe-up unfocus gesture anywhere on screen.
                return openNow || canStartPullDown() || canStartSwipeUpUnfocus()
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (trackingMode == TwoFingerMode.NONE && !gestureAborted) {
                    return tryBeginTwoFingerTracking(event, openNow)
                }
                // Immediately yield on 3+ fingers so system 3-finger screenshot gestures never conflict.
                if (event.pointerCount >= 3) {
                    if (gestureStarted) {
                        val mode = trackingMode
                        val dist = lastDistancePx
                        gestureStarted = false
                        trackingMode = TwoFingerMode.NONE
                        gestureAborted = true
                        dispatchGestureFinish(mode, dist, 0f, cancelled = true)
                    } else {
                        trackingMode = TwoFingerMode.NONE
                        gestureAborted = true
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (trackingMode == TwoFingerMode.NONE || gestureAborted) return false
                val idxA = event.findPointerIndex(pointerIdA)
                val idxB = event.findPointerIndex(pointerIdB)
                if (idxA < 0 || idxB < 0) return true

                val cx = (event.getX(idxA) + event.getX(idxB)) * 0.5f
                val cy = (event.getY(idxA) + event.getY(idxB)) * 0.5f
                recordVelocitySample(event.eventTime, cy)

                when (trackingMode) {
                    TwoFingerMode.CLOSED_PENDING -> {
                        val dx = cx - startCenterX
                        val dy = cy - startCenterY
                        val openSlop = metrics.pxF(8f)
                        val unfocusLockSlop = metrics.pxF(10f)
                        if (canStartPullDown() && dy > openSlop && dy > abs(dx) * 0.85f) {
                            trackingMode = TwoFingerMode.PULL_OPEN
                            gestureStarted = true
                            dragOriginY = startCenterY + openSlop
                            lastDistancePx = (cy - dragOriginY).coerceAtLeast(0f)
                            onPullStart()
                            onPullUpdate(lastDistancePx)
                        } else if (canStartSwipeUpUnfocus() && dy < -unfocusLockSlop && abs(dy) > abs(dx) * 0.85f) {
                            trackingMode = TwoFingerMode.SWIPE_UP_UNFOCUS
                            gestureStarted = true
                            dragOriginY = startCenterY
                            lastDistancePx = (startCenterY - cy).coerceAtLeast(0f)
                        }
                    }

                    TwoFingerMode.PULL_OPEN -> {
                        lastDistancePx = (cy - dragOriginY).coerceAtLeast(0f)
                        onPullUpdate(lastDistancePx)
                    }

                    TwoFingerMode.SWIPE_UP_UNFOCUS -> {
                        lastDistancePx = (startCenterY - cy).coerceAtLeast(0f)
                    }

                    TwoFingerMode.PULL_CLOSE -> {
                        if (!gestureStarted) {
                            val dx = cx - startCenterX
                            val dy = cy - startCenterY
                            val closeSlop = metrics.pxF(8f)
                            if (dy < -closeSlop && abs(dy) > abs(dx) * 0.85f) {
                                gestureStarted = true
                                dragOriginY = startCenterY - closeSlop
                                lastDistancePx = 0f
                                onDismissDragStart()
                            }
                        }
                        if (gestureStarted) {
                            lastDistancePx = dragOriginY - cy
                            onDismissDragUpdate(lastDistancePx)
                        }
                    }

                    TwoFingerMode.NONE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (trackingMode == TwoFingerMode.NONE || gestureAborted) return true
                val liftedId = event.getPointerId(event.actionIndex)
                if (liftedId == pointerIdA || liftedId == pointerIdB) {
                    if (gestureStarted) {
                        val mode = trackingMode
                        val dist = lastDistancePx
                        val vy = computeVelocityY()
                        gestureStarted = false
                        trackingMode = TwoFingerMode.NONE
                        gestureAborted = true
                        dispatchGestureFinish(mode, dist, vy, cancelled = false)
                    } else {
                        trackingMode = TwoFingerMode.NONE
                        gestureAborted = true
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (gestureStarted) {
                    val mode = trackingMode
                    val dist = lastDistancePx
                    val vy = if (cancelled) 0f else computeVelocityY()
                    resetTracking()
                    dispatchGestureFinish(mode, dist, vy, cancelled)
                } else {
                    resetTracking()
                }
                return true
            }
        }
        return true
    }

    private fun dispatchGestureFinish(
        mode: TwoFingerMode,
        distancePx: Float,
        velocityYPxPerSec: Float,
        cancelled: Boolean,
    ) {
        when (mode) {
            TwoFingerMode.PULL_OPEN -> onPullFinish(distancePx, velocityYPxPerSec, cancelled)
            TwoFingerMode.SWIPE_UP_UNFOCUS -> {
                if (!cancelled) {
                    val triggerDist = metrics.pxF(26f)
                    val shouldUnfocus = distancePx >= triggerDist ||
                        (distancePx >= metrics.pxF(12f) && velocityYPxPerSec < -minFlingVelPx() * 2.2f)
                    if (shouldUnfocus) {
                        onTwoFingerSwipeUpUnfocus()
                    }
                }
            }
            TwoFingerMode.PULL_CLOSE -> onDismissDragFinish(distancePx, velocityYPxPerSec, cancelled)
            TwoFingerMode.CLOSED_PENDING, TwoFingerMode.NONE -> Unit
        }
    }

    private fun resetTracking() {
        trackingMode = TwoFingerMode.NONE
        gestureStarted = false
        gestureAborted = false
        stylusBlocked = false
        pointerIdA = MotionEvent.INVALID_POINTER_ID
        pointerIdB = MotionEvent.INVALID_POINTER_ID
        lastDistancePx = 0f
        resetVelocitySamples()
    }

    private fun resetVelocitySamples() {
        sampleCount = 0
        sampleHead = 0
    }

    private fun recordVelocitySample(timeMs: Long, y: Float) {
        sampleTimes[sampleHead] = timeMs
        sampleYs[sampleHead] = y
        sampleHead = (sampleHead + 1) % VELOCITY_SAMPLES
        if (sampleCount < VELOCITY_SAMPLES) sampleCount++
    }

    private fun computeVelocityY(): Float {
        if (sampleCount < 2) return 0f
        val newestIdx = (sampleHead - 1 + VELOCITY_SAMPLES) % VELOCITY_SAMPLES
        val newestTime = sampleTimes[newestIdx]
        val newestY = sampleYs[newestIdx]

        var oldestIdx = newestIdx
        for (i in 1 until sampleCount) {
            val idx = (newestIdx - i + VELOCITY_SAMPLES) % VELOCITY_SAMPLES
            val dt = newestTime - sampleTimes[idx]
            if (dt > VELOCITY_WINDOW_MS) break
            oldestIdx = idx
        }
        val dtMs = newestTime - sampleTimes[oldestIdx]
        if (dtMs <= 0L) return 0f
        return ((newestY - sampleYs[oldestIdx]) / dtMs.toFloat()) * 1000f
    }

    companion object {
        private const val TWO_FINGER_CHORD_WINDOW_MS = 450L
        private const val VELOCITY_SAMPLES = 8
        private const val VELOCITY_WINDOW_MS = 90L
    }
}

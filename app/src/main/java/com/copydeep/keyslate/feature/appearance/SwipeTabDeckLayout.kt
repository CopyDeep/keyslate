package com.copydeep.keyslate.feature.appearance

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.LinearLayout
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.session.SheetKind
import kotlin.math.abs

/**
 * Enables smooth 1:1 horizontal drag switching across the ordered stage tabs
 * (`外观 <-> 高级 <-> 关于` on Demo; `工具 <-> 高级 <-> 关于` on Bench), with dynamic mid-drag
 * direction reversal, rubber-band edge resistance, and strict guards against font-size
 * scrubbing, expanded color strips, vertical dismiss drags, and multi-touch gestures.
 */
internal class SwipeTabDeckLayout(
    context: Context,
    private val host: Host,
) : LinearLayout(context) {

    interface Host {
        fun isDeckOpen(): Boolean
        fun currentMetrics(): UiMetrics
        fun currentActiveKind(): SheetKind?
        fun orderedTabs(): List<SheetKind>
        fun primaryTabKind(): SheetKind
        fun normalizeTabKind(kind: SheetKind): SheetKind
        fun bodyViewForTab(kind: SheetKind): View
        fun tabStageWidthPx(): Float
        fun shouldBlockHorizontalSwipe(container: View, localX: Float, localY: Float): Boolean
        fun onPrepareHorizontalSwipe(): Map<SheetKind, Float>
        fun updateLiveViewportHeight(heightPx: Float)
        fun onSwipeCommitted(
            fromKind: SheetKind,
            toKind: SheetKind,
            movingForward: Boolean,
            preparedNeighbor: SheetKind?,
            stageWidthPx: Float,
        )
        fun onSwipeCancelled(
            curKind: SheetKind,
            preparedNeighbor: SheetKind?,
            outgoingForward: Boolean,
            stageWidthPx: Float,
        )
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragOriginRawX = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var isSwiping = false
    private var blockedByChild = false
    private var dragHeightsByTab: Map<SheetKind, Float> = emptyMap()
    private var activeNeighborKind: SheetKind? = null
    private var velocityTracker: VelocityTracker? = null

    private fun touchSlopPx(): Float = host.currentMetrics().pxF(8f)
    private fun minFlingVelPx(): Float = host.currentMetrics().pxF(50f)

    override fun onDetachedFromWindow() {
        releaseVelocityTracker()
        isSwiping = false
        blockedByChild = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeNeighborKind = null
        super.onDetachedFromWindow()
    }

    private fun releaseVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun prepareHorizontalSwipe(originRawX: Float) {
        isSwiping = true
        dragOriginRawX = originRawX
        dragHeightsByTab = host.onPrepareHorizontalSwipe()
        activeNeighborKind = null
    }

    fun beginExternalHorizontalSwipe() {
        if (!host.isDeckOpen()) return
        prepareHorizontalSwipe(0f)
    }

    fun updateExternalHorizontalSwipe(dx: Float) {
        if (!isSwiping) return
        applyHorizontalSwipeDelta(dx)
    }

    fun finishExternalHorizontalSwipe(dx: Float, vx: Float, cancelled: Boolean) {
        if (!isSwiping) return
        finishSwipe(dx = dx, vx = vx, cancelled = cancelled)
    }

    private fun neighborForDirection(tabs: List<SheetKind>, curIdx: Int, dx: Float): SheetKind? = when {
        dx < 0f && curIdx + 1 < tabs.size -> tabs[curIdx + 1]
        dx > 0f && curIdx - 1 >= 0 -> tabs[curIdx - 1]
        else -> null
    }

    private fun applyHorizontalSwipeDelta(dx: Float) {
        val tabs = host.orderedTabs()
        val curKind = host.currentActiveKind()?.let { host.normalizeTabKind(it) } ?: host.primaryTabKind()
        val curIdx = tabs.indexOf(curKind).coerceAtLeast(0)
        val curBody = host.bodyViewForTab(curKind)
        val stageW = host.tabStageWidthPx()
        val fromH = dragHeightsByTab[curKind] ?: 0f

        val desiredNeighbor = neighborForDirection(tabs, curIdx, dx)
        if (activeNeighborKind != desiredNeighbor) {
            activeNeighborKind?.let { prevNeighbor ->
                val prevBody = host.bodyViewForTab(prevNeighbor)
                prevBody.visibility = View.GONE
                prevBody.translationX = 0f
                prevBody.alpha = 1f
            }
            activeNeighborKind = desiredNeighbor
            if (desiredNeighbor != null) {
                host.bodyViewForTab(desiredNeighbor).visibility = View.VISIBLE
            }
        }

        if (desiredNeighbor != null) {
            val nextBody = host.bodyViewForTab(desiredNeighbor)
            val toH = dragHeightsByTab[desiredNeighbor] ?: fromH
            val movingForward = dx < 0f
            val p = (abs(dx) / stageW).coerceIn(0f, 1f)
            nextBody.translationX = if (movingForward) stageW + dx else -stageW + dx
            nextBody.alpha = (0.45f + p * 0.55f).coerceIn(0.45f, 1f)
            curBody.translationX = dx
            curBody.alpha = (1f - p * 0.55f).coerceIn(0.45f, 1f)
            host.updateLiveViewportHeight(fromH + (toH - fromH) * p)
        } else {
            val rubber = (dx * 0.22f).coerceIn(-host.currentMetrics().pxF(34f), host.currentMetrics().pxF(34f))
            curBody.translationX = rubber
            curBody.alpha = 1f
            host.updateLiveViewportHeight(fromH)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!host.isDeckOpen()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                downRawX = ev.rawX
                downRawY = ev.rawY
                dragOriginRawX = ev.rawX
                isSwiping = false
                activeNeighborKind = null
                blockedByChild = host.shouldBlockHorizontalSwipe(this, ev.x, ev.y)
                releaseVelocityTracker()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                blockedByChild = true
                isSwiping = false
                releaseVelocityTracker()
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (blockedByChild) return false
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) ev.findPointerIndex(activePointerId) else 0
                if (pIdx < 0) return false
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                val slop = touchSlopPx()
                if (abs(dy) > slop && abs(dy) > abs(dx) * 1.15f) {
                    blockedByChild = true
                    return false
                }
                if (abs(dx) > slop * 0.8f && abs(dx) > abs(dy) * 1.05f) {
                    prepareHorizontalSwipe(ev.rawX)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isSwiping = false
                blockedByChild = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                activeNeighborKind = null
                releaseVelocityTracker()
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!host.isDeckOpen()) return super.onTouchEvent(event)
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Consume unhandled ACTION_DOWN on non-clickable areas (dividers, row gaps,
                // padding, disabled pills, top-bar spacer) so subsequent horizontal ACTION_MOVE
                // events continue flowing here instead of falling up to DragCardLayout.
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (isSwiping) {
                    finishSwipe(dx = 0f, vx = 0f, cancelled = true)
                }
                blockedByChild = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isSwiping) {
                    if (blockedByChild) return true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > touchSlopPx() * 0.8f && abs(dx) > abs(dy) * 1.05f) {
                        prepareHorizontalSwipe(event.rawX)
                        parent?.requestDisallowInterceptTouchEvent(true)
                    } else {
                        return true
                    }
                }
                applyHorizontalSwipeDelta(event.rawX - dragOriginRawX)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isSwiping) {
                    blockedByChild = false
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    activeNeighborKind = null
                    releaseVelocityTracker()
                    return true
                }
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val dx = event.rawX - dragOriginRawX
                finishSwipe(dx = dx, vx = vx, cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL)
                return true
            }
        }
        return true
    }

    private fun finishSwipe(dx: Float, vx: Float, cancelled: Boolean) {
        isSwiping = false
        blockedByChild = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        releaseVelocityTracker()
        parent?.requestDisallowInterceptTouchEvent(false)

        val tabs = host.orderedTabs()
        val curKind = host.currentActiveKind()?.let { host.normalizeTabKind(it) } ?: host.primaryTabKind()
        val curIdx = tabs.indexOf(curKind).coerceAtLeast(0)
        val stageW = host.tabStageWidthPx()

        val targetKind = neighborForDirection(tabs, curIdx, dx)
        val movingForward = dx < 0f
        val minVel = minFlingVelPx()
        val opposingFling = (movingForward && vx > minVel * 2.0f) ||
            (!movingForward && vx < -minVel * 2.0f)
        val switchTarget = if (!cancelled && !opposingFling && targetKind != null && (
            abs(dx) >= stageW * 0.16f ||
                (movingForward && vx < -minVel * 2.0f) ||
                (!movingForward && vx > minVel * 2.0f)
            )
        ) {
            targetKind
        } else {
            null
        }

        val preparedNeighbor = activeNeighborKind
        activeNeighborKind = null

        if (switchTarget != null) {
            host.onSwipeCommitted(
                fromKind = curKind,
                toKind = switchTarget,
                movingForward = movingForward,
                preparedNeighbor = preparedNeighbor,
                stageWidthPx = stageW,
            )
        } else {
            val outgoingForward = preparedNeighbor != null && tabs.indexOf(preparedNeighbor) > curIdx
            host.onSwipeCancelled(
                curKind = curKind,
                preparedNeighbor = preparedNeighbor,
                outgoingForward = outgoingForward,
                stageWidthPx = stageW,
            )
        }
    }
}

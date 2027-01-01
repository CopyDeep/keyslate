package com.copydeep.keyslate.design

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure, zero-allocation Apple/KeySlate-style continuous squircle ("超矩形") path builder.
 *
 * Each corner uses one symmetric cubic Bezier spanning `cornerExtent` (`a`) along both
 * adjacent straight edges with handle distance `c = a * control`. When sizing from a
 * nominal circular radius `r`, [resolveCornerParams] preserves the exact 45-degree apex
 * depth `(1 - sqrt(2)/2) * r` and smoothly converges to [CIRCLE_CONTROL] as `r -> min(w, h)/2`.
 */
object SquircleShapePaths {

    const val KEYCAP_CONTROL: Float = 0.27f
    val CIRCLE_CONTROL: Float = ((7.0 - 4.0 * sqrt(2.0)) / 3.0).toFloat()
    const val DEFAULT_CONTROL: Float = KEYCAP_CONTROL

    private val APEX_NUMERATOR: Float = (8.0 - 4.0 * sqrt(2.0)).toFloat()

    data class ResolvedCorner(
        val cornerExtentPx: Float,
        val control: Float,
    )

    fun resolveCornerParams(
        width: Float,
        height: Float,
        radiusPx: Float,
        targetControl: Float = DEFAULT_CONTROL,
    ): ResolvedCorner {
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            return ResolvedCorner(0f, CIRCLE_CONTROL)
        }
        if (!radiusPx.isFinite() || radiusPx <= 0f) {
            return ResolvedCorner(0f, CIRCLE_CONTROL)
        }
        val halfMin = min(width, height) * 0.5f
        val r = radiusPx.coerceIn(0f, halfMin)
        val k = if (targetControl.isFinite()) {
            targetControl.coerceIn(0f, CIRCLE_CONTROL)
        } else {
            DEFAULT_CONTROL
        }
        val idealExtent = r * (APEX_NUMERATOR / (1f + 3f * k))
        return if (idealExtent <= halfMin) {
            ResolvedCorner(cornerExtentPx = idealExtent, control = k)
        } else {
            val effectiveControl = ((APEX_NUMERATOR * (r / halfMin) - 1f) / 3f)
                .coerceIn(k, CIRCLE_CONTROL)
            ResolvedCorner(cornerExtentPx = halfMin, control = effectiveControl)
        }
    }

    fun buildSquircleRect(
        path: Path,
        rect: RectF,
        cornerExtent: Float,
        control: Float = DEFAULT_CONTROL,
    ) = buildSquircleRect(path, rect.left, rect.top, rect.right, rect.bottom, cornerExtent, control)

    fun buildSquircleRect(
        path: Path,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        cornerExtent: Float,
        control: Float = DEFAULT_CONTROL,
    ) {
        val w = max(0f, right - left)
        val h = max(0f, bottom - top)
        if (!w.isFinite() || !h.isFinite() || w <= 0f || h <= 0f) {
            path.reset()
            return
        }
        val safeExtent = if (cornerExtent.isFinite()) cornerExtent else 0f
        val a = safeExtent.coerceIn(0f, min(w * 0.5f, h * 0.5f))
        if (a <= 0f) {
            path.reset()
            path.addRect(left, top, right, bottom, Path.Direction.CW)
            return
        }
        val safeControl = if (control.isFinite()) control.coerceIn(0f, 1f) else DEFAULT_CONTROL
        val c = a * safeControl

        val topRightX = right - a
        val topLeftX = left + a
        val bottomY = bottom - a
        val topY = top + a

        path.reset()
        path.moveTo(topLeftX, top)
        if (topRightX > topLeftX) path.lineTo(topRightX, top)
        path.cubicTo(right - c, top, right, top + c, right, topY)
        if (bottomY > topY) path.lineTo(right, bottomY)
        path.cubicTo(right, bottom - c, right - c, bottom, topRightX, bottom)
        if (topRightX > topLeftX) path.lineTo(topLeftX, bottom)
        path.cubicTo(left + c, bottom, left, bottom - c, left, bottomY)
        if (bottomY > topY) path.lineTo(left, topY)
        path.cubicTo(left, top + c, left + c, top, topLeftX, top)
        path.close()
    }

    fun buildSquircleForRadius(
        path: Path,
        rect: RectF,
        radiusPx: Float,
        control: Float = DEFAULT_CONTROL,
    ) = buildSquircleForRadius(path, rect.left, rect.top, rect.right, rect.bottom, radiusPx, control)

    fun buildSquircleForRadius(
        path: Path,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radiusPx: Float,
        control: Float = DEFAULT_CONTROL,
    ) {
        val w = max(0f, right - left)
        val h = max(0f, bottom - top)
        val resolved = resolveCornerParams(w, h, radiusPx, control)
        buildSquircleRect(path, left, top, right, bottom, resolved.cornerExtentPx, resolved.control)
    }
}

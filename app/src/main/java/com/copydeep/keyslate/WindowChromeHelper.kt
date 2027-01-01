package com.copydeep.keyslate

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.copydeep.keyslate.design.ColorMath

/**
 * Shared edge-to-edge window chrome, display cutout, orientation, and rotation helpers
 * reused by both [CanvasActivity] and [RotationRecreateActivity].
 */
internal object WindowChromeHelper {

    fun isSystemDarkMode(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun currentRotationDegrees(activity: Activity): Int {
        val rot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay.rotation
        }
        return when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    fun configureDisplayCutoutMode(activity: Activity) {
        val lp = activity.window.attributes
        val targetMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (lp.layoutInDisplayCutoutMode != targetMode) {
            lp.layoutInDisplayCutoutMode = targetMode
            activity.window.attributes = lp
        }
    }

    fun applyEdgeToEdgeSystemBars(activity: Activity, underlyingBg: Int) {
        val lightIconsNeeded = ColorMath.isDark(underlyingBg)
        @Suppress("DEPRECATION")
        activity.window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        activity.window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = !lightIconsNeeded
        controller.isAppearanceLightNavigationBars = !lightIconsNeeded
    }

    fun applyOrientationMode(activity: Activity, mode: String): String {
        val normalized = mode.trim().lowercase()
        val (key, orientation) = when (normalized) {
            "portrait" -> "portrait" to ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "landscape" -> "landscape" to ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "sensor" -> "sensor" to ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else -> "unspecified" to ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        activity.requestedOrientation = orientation
        return key
    }
}

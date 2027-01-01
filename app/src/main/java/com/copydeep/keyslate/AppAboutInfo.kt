package com.copydeep.keyslate

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Centralized metadata and external links displayed in the Demo Control Deck's "关于" tab.
 */
object AppAboutInfo {
    const val APP_NAME = "KeySlate"
    const val FALLBACK_VERSION_NAME = "1.0.0"
    const val AUTHOR_NAME = "CopyDeep"
    const val LICENSE_LABEL = "MIT"
    const val LICENSE_FULL_NAME = "MIT License"

    const val GITHUB_REPO_LABEL = "GitHub 仓库"
    const val GITHUB_REPO_URL = "https://github.com/CopyDeep/keyslate"

    const val BILIBILI_HOME_LABEL = "哔哩哔哩主页"
    const val BILIBILI_HOME_URL = "https://space.bilibili.com/44988197"

    fun resolveVersionLabel(context: Context): String {
        val raw = runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull() ?: FALLBACK_VERSION_NAME
        return formatVersionLabel(raw)
    }

    internal fun formatVersionLabel(raw: String?): String {
        val trimmed = raw?.trim().orEmpty().ifEmpty { FALLBACK_VERSION_NAME }
        return if (trimmed.startsWith("v", ignoreCase = true)) trimmed else "v$trimmed"
    }
}

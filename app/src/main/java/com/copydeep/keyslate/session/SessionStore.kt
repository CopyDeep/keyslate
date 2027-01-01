package com.copydeep.keyslate.session

import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Unified actions mutating [SessionState] regardless of whether initiated by
 * user UI interaction, launch Intent, or automation Protocol v1.0 RPC.
 */
sealed interface AppAction {
    data class UpdateProfile(
        val isDark: Boolean,
        val persist: Boolean = true,
        val clearOverlayFields: Set<ProfileField> = emptySet(),
        val transform: (ThemeStyleProfile) -> ThemeStyleProfile,
    ) : AppAction

    data class ApplyAppearancePatch(
        val systemIsDark: Boolean,
        val targetDark: Boolean = systemIsDark,
        val fontSizePt: Float? = null,
        val textColor: Int? = null,
        val cursorShape: CursorShape? = null,
        val cursorColor: Int? = null,
        val backgroundColor: Int? = null,
        val backgroundPattern: CanvasPattern? = null,
        val textPalette: List<Int>? = null,
        val cursorPalette: List<Int>? = null,
        val backgroundPalette: List<Int>? = null,
        val replaceSwatchRow: String? = null,
        val replaceSwatchIndex: Int? = null,
        val replaceSwatchColor: Int? = null,
        val resetProfile: Boolean = false,
        val cursorVisible: Boolean? = null,
        val centered: Boolean? = null,
        val hideStatusBar: Boolean? = null,
        val reclaimStatusBarSpace: Boolean? = null,
        val twoFingerSwipeUpUnfocus: Boolean? = null,
        val autoFocusOnLaunch: Boolean? = null,
        val language: AppLanguage? = null,
        val clearOverrides: Boolean = false,
        val persist: Boolean = false,
    ) : AppAction

    data class SetUserCursorHidden(val hidden: Boolean) : AppAction
    data class SetTwoFingerSwipeUpUnfocus(val enabled: Boolean) : AppAction
    data class SetAutoFocusOnLaunch(val enabled: Boolean) : AppAction
    data class SetHideStatusBar(val enabled: Boolean) : AppAction
    data class SetReclaimStatusBarSpace(val enabled: Boolean) : AppAction
    data class SetLanguage(val language: AppLanguage) : AppAction
    data class SetActiveStage(val stage: StageId) : AppAction
    data class SaveCustomGroups(val groups: List<CustomFieldGroup>) : AppAction
    data object ResetSession : AppAction
}

/**
 * Unidirectional Data Flow (UDF) state container coordinating persisted config,
 * transient session overlays, and UI state notifications.
 */
class SessionStore(
    private val repository: ConfigRepository,
) {
    fun interface Listener {
        fun onStateChanged(state: SessionState)
    }

    @Volatile
    var state: SessionState = SessionState(
        persistedConfig = repository.loadConfig(),
        customGroups = repository.loadCustomGroups(),
    )
        private set

    private val dispatchLock = Any()
    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun dispatch(action: AppAction): SessionState {
        var changed = false
        val next = synchronized(dispatchLock) {
            val current = state
            val computed = reduceLocked(current, action)
            if (computed != current) {
                state = computed
                changed = true
            }
            computed
        }
        if (changed) {
            for (listener in listeners) {
                listener.onStateChanged(next)
            }
        }
        return next
    }

    private fun reduceLocked(current: SessionState, action: AppAction): SessionState = when (action) {
        is AppAction.UpdateProfile -> {
            val baseProfile = current.persistedConfig.profileFor(action.isDark)
            val updatedProfile = action.transform(baseProfile)
            val updatedConfig = current.persistedConfig.withProfile(action.isDark, updatedProfile)
            if (action.persist) {
                repository.saveConfig(updatedConfig)
            }
            val nextOverlay = if (action.clearOverlayFields.isNotEmpty()) {
                current.overlay.clearFields(action.clearOverlayFields)
            } else {
                current.overlay
            }
            current.copy(
                persistedConfig = updatedConfig,
                overlay = nextOverlay,
            )
        }

        is AppAction.ApplyAppearancePatch -> {
            var persisted = current.persistedConfig
            var overlay = if (action.clearOverrides) SessionOverlay() else current.overlay
            var userCursorHidden = if (action.clearOverrides) false else current.userCursorHidden
            val affectsCurrentTheme = action.targetDark == action.systemIsDark

            if (action.persist) {
                var prof = if (action.resetProfile) {
                    if (action.targetDark) ThemeStyleProfile.defaultDark() else ThemeStyleProfile.defaultLight()
                } else {
                    persisted.profileFor(action.targetDark)
                }
                action.textPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE }?.let {
                    prof = prof.copy(textPalette = it)
                }
                action.cursorPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE }?.let {
                    prof = prof.copy(cursorPalette = it)
                }
                action.backgroundPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE }?.let {
                    prof = prof.copy(backgroundPalette = it)
                }
                if (action.replaceSwatchRow != null && action.replaceSwatchIndex != null && action.replaceSwatchColor != null) {
                    prof = when (action.replaceSwatchRow) {
                        "text" -> prof.withReplacedTextSwatch(action.replaceSwatchIndex, action.replaceSwatchColor)
                        "cursor" -> prof.withReplacedCursorSwatch(action.replaceSwatchIndex, action.replaceSwatchColor)
                        "background" -> prof.withReplacedBackgroundSwatch(action.replaceSwatchIndex, action.replaceSwatchColor)
                        else -> prof
                    }
                }
                action.fontSizePt?.let {
                    prof = prof.copy(fontSizePt = ThemeStyleProfile.sanitizeFontSize(it, prof.fontSizePt))
                }
                action.textColor?.let { prof = prof.copy(textColor = it) }
                action.cursorShape?.let { prof = prof.copy(cursorShape = it) }
                action.cursorColor?.let { prof = prof.copy(cursorColor = it) }
                action.backgroundColor?.let { prof = prof.copy(backgroundColor = it) }
                action.backgroundPattern?.let { prof = prof.copy(backgroundPattern = it) }
                persisted = persisted.withProfile(action.targetDark, prof)
                action.twoFingerSwipeUpUnfocus?.let { persisted = persisted.copy(twoFingerSwipeUpUnfocus = it) }
                action.autoFocusOnLaunch?.let { persisted = persisted.copy(autoFocusOnLaunch = it) }
                action.hideStatusBar?.let { persisted = persisted.copy(hideStatusBar = it) }
                action.reclaimStatusBarSpace?.let { persisted = persisted.copy(reclaimStatusBarSpace = it) }
                action.language?.let { persisted = persisted.copy(language = it) }
                repository.saveConfig(persisted)

                if (action.resetProfile && affectsCurrentTheme) {
                    overlay = overlay.clearFields(ProfileField.ALL).copy(cursorVisible = null)
                    userCursorHidden = false
                }
                val replacedText = action.replaceSwatchRow == "text"
                val replacedCursor = action.replaceSwatchRow == "cursor"
                val replacedBg = action.replaceSwatchRow == "background"

                // Only clear profile overlay fields when persisting into the currently active theme,
                // so patching Light config while in Dark mode never drops the active Dark overlay.
                overlay = overlay.copy(
                    fontSizePt = if (affectsCurrentTheme && action.fontSizePt != null) null else overlay.fontSizePt,
                    textColor = if (affectsCurrentTheme && (action.textColor != null || replacedText)) null else overlay.textColor,
                    cursorShape = if (affectsCurrentTheme && action.cursorShape != null) null else overlay.cursorShape,
                    cursorColor = if (affectsCurrentTheme && (action.cursorColor != null || replacedCursor)) null else overlay.cursorColor,
                    backgroundColor = if (affectsCurrentTheme && (action.backgroundColor != null || replacedBg)) null else overlay.backgroundColor,
                    backgroundPattern = if (affectsCurrentTheme && action.backgroundPattern != null) null else overlay.backgroundPattern,
                    textPalette = if (affectsCurrentTheme && (action.textPalette != null || replacedText)) null else overlay.textPalette,
                    cursorPalette = if (affectsCurrentTheme && (action.cursorPalette != null || replacedCursor)) null else overlay.cursorPalette,
                    backgroundPalette = if (affectsCurrentTheme && (action.backgroundPalette != null || replacedBg)) null else overlay.backgroundPalette,
                    twoFingerSwipeUpUnfocus = if (action.twoFingerSwipeUpUnfocus != null) null else overlay.twoFingerSwipeUpUnfocus,
                    autoFocusOnLaunch = if (action.autoFocusOnLaunch != null) null else overlay.autoFocusOnLaunch,
                    hideStatusBar = if (action.hideStatusBar != null) null else overlay.hideStatusBar,
                    reclaimStatusBarSpace = if (action.reclaimStatusBarSpace != null) null else overlay.reclaimStatusBarSpace,
                    language = if (action.language != null) null else overlay.language,
                    centered = action.centered ?: overlay.centered,
                    cursorVisible = if (action.cursorVisible != null) null else overlay.cursorVisible,
                )
                if (action.cursorVisible != null) {
                    userCursorHidden = !action.cursorVisible
                }
            } else {
                val baseActive = persisted.profileFor(action.systemIsDark)
                if (action.resetProfile) {
                    val def = if (action.targetDark) ThemeStyleProfile.defaultDark() else ThemeStyleProfile.defaultLight()
                    overlay = overlay.copy(
                        fontSizePt = def.fontSizePt,
                        textColor = def.textColor,
                        cursorShape = def.cursorShape,
                        cursorColor = def.cursorColor,
                        backgroundColor = def.backgroundColor,
                        backgroundPattern = def.backgroundPattern,
                        textPalette = def.textPalette,
                        cursorPalette = def.cursorPalette,
                        backgroundPalette = def.backgroundPalette,
                        cursorVisible = true,
                    )
                }
                var nextTextPal = action.textPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE } ?: overlay.textPalette
                var nextCursorPal = action.cursorPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE } ?: overlay.cursorPalette
                var nextBgPal = action.backgroundPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE } ?: overlay.backgroundPalette
                if (action.replaceSwatchRow != null && action.replaceSwatchIndex != null && action.replaceSwatchColor != null) {
                    val idx = action.replaceSwatchIndex
                    val col = action.replaceSwatchColor or (0xFF shl 24)
                    if (idx in 0 until ThemeStyleProfile.PALETTE_SIZE) {
                        when (action.replaceSwatchRow) {
                            "text" -> {
                                val list = (nextTextPal ?: baseActive.textPalette).toMutableList()
                                list[idx] = col
                                nextTextPal = list
                            }
                            "cursor" -> {
                                val list = (nextCursorPal ?: baseActive.cursorPalette).toMutableList()
                                list[idx] = col
                                nextCursorPal = list
                            }
                            "background" -> {
                                val list = (nextBgPal ?: baseActive.backgroundPalette).toMutableList()
                                list[idx] = col
                                nextBgPal = list
                            }
                        }
                    }
                }
                val swatchTextColor = if (action.replaceSwatchRow == "text") action.replaceSwatchColor else null
                val swatchCursorColor = if (action.replaceSwatchRow == "cursor") action.replaceSwatchColor else null
                val swatchBgColor = if (action.replaceSwatchRow == "background") action.replaceSwatchColor else null
                overlay = overlay.copy(
                    fontSizePt = action.fontSizePt?.let { ThemeStyleProfile.sanitizeFontSize(it) }
                        ?: overlay.fontSizePt,
                    textColor = action.textColor ?: swatchTextColor ?: overlay.textColor,
                    cursorShape = action.cursorShape ?: overlay.cursorShape,
                    cursorColor = action.cursorColor ?: swatchCursorColor ?: overlay.cursorColor,
                    backgroundColor = action.backgroundColor ?: swatchBgColor ?: overlay.backgroundColor,
                    backgroundPattern = action.backgroundPattern ?: overlay.backgroundPattern,
                    textPalette = nextTextPal,
                    cursorPalette = nextCursorPal,
                    backgroundPalette = nextBgPal,
                    cursorVisible = action.cursorVisible ?: overlay.cursorVisible,
                    centered = action.centered ?: overlay.centered,
                    hideStatusBar = action.hideStatusBar ?: overlay.hideStatusBar,
                    reclaimStatusBarSpace = action.reclaimStatusBarSpace ?: overlay.reclaimStatusBarSpace,
                    twoFingerSwipeUpUnfocus = action.twoFingerSwipeUpUnfocus ?: overlay.twoFingerSwipeUpUnfocus,
                    autoFocusOnLaunch = action.autoFocusOnLaunch ?: overlay.autoFocusOnLaunch,
                    language = action.language ?: overlay.language,
                )
            }
            current.copy(
                persistedConfig = persisted,
                overlay = overlay,
                userCursorHidden = userCursorHidden,
            )
        }

        is AppAction.SetUserCursorHidden -> current.copy(
            userCursorHidden = action.hidden,
            overlay = current.overlay.copy(cursorVisible = null),
        )

        is AppAction.SetTwoFingerSwipeUpUnfocus -> {
            val updated = current.persistedConfig.copy(twoFingerSwipeUpUnfocus = action.enabled)
            repository.saveConfig(updated)
            current.copy(
                persistedConfig = updated,
                overlay = current.overlay.copy(twoFingerSwipeUpUnfocus = null),
            )
        }

        is AppAction.SetAutoFocusOnLaunch -> {
            val updated = current.persistedConfig.copy(autoFocusOnLaunch = action.enabled)
            repository.saveConfig(updated)
            current.copy(
                persistedConfig = updated,
                overlay = current.overlay.copy(autoFocusOnLaunch = null),
            )
        }

        is AppAction.SetHideStatusBar -> {
            val updated = current.persistedConfig.copy(hideStatusBar = action.enabled)
            repository.saveConfig(updated)
            current.copy(
                persistedConfig = updated,
                overlay = current.overlay.copy(hideStatusBar = null),
            )
        }

        is AppAction.SetReclaimStatusBarSpace -> {
            val updated = current.persistedConfig.copy(reclaimStatusBarSpace = action.enabled)
            repository.saveConfig(updated)
            current.copy(
                persistedConfig = updated,
                overlay = current.overlay.copy(reclaimStatusBarSpace = null),
            )
        }

        is AppAction.SetLanguage -> {
            val updated = current.persistedConfig.copy(language = action.language)
            repository.saveConfig(updated)
            current.copy(
                persistedConfig = updated,
                overlay = current.overlay.copy(language = null),
            )
        }

        is AppAction.SetActiveStage -> current.copy(activeStage = action.stage)

        is AppAction.SaveCustomGroups -> {
            repository.saveCustomGroups(action.groups)
            current.copy(customGroups = action.groups.toList())
        }

        AppAction.ResetSession -> SessionState(
            persistedConfig = repository.loadConfig(),
            overlay = SessionOverlay(),
            customGroups = repository.loadCustomGroups(),
            activeStage = StageId.DEMO,
            userCursorHidden = false,
        )
    }
}

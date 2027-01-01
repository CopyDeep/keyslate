package com.copydeep.keyslate

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.i18n.CatalogL10n
import com.copydeep.keyslate.i18n.LanguageResolver
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.EditorInfoCodec
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.session.CanvasConfig
import com.copydeep.keyslate.session.SessionOverlay
import com.copydeep.keyslate.session.SessionState
import com.copydeep.keyslate.session.SystemNightModeController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class I18nTest {

    private val cjkRegex = Regex("[\u4e00-\u9fff]")

    @Test
    fun languageResolverMapsSystemLocalesAndExplicitOverridesAccurately() {
        // Simplified Chinese locales -> ZH_CN
        assertEquals(ResolvedLanguage.ZH_CN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.SIMPLIFIED_CHINESE))
        assertEquals(ResolvedLanguage.ZH_CN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-Hans")))
        assertEquals(ResolvedLanguage.ZH_CN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-Hans-CN")))
        assertEquals(ResolvedLanguage.ZH_CN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-SG")))
        assertEquals(ResolvedLanguage.ZH_CN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-Hans-SG")))

        // Traditional Chinese (TW/HK/MO/Hant) and all non-Simplified locales -> EN
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.TRADITIONAL_CHINESE))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-TW")))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-Hant-TW")))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-HK")))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-Hant-HK")))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-MO")))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.forLanguageTag("zh-Hant")))

        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.US))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.UK))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.JAPAN))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.SYSTEM, Locale.GERMANY))

        assertEquals(ResolvedLanguage.ZH_CN, LanguageResolver.resolve(AppLanguage.ZH_CN, Locale.US))
        assertEquals(ResolvedLanguage.EN, LanguageResolver.resolve(AppLanguage.EN, Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun appLanguageKeyParsingSupportsCanonicalKeysAndAliases() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.tryParse("system"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.tryParse("AUTO"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.tryParse("zh_cn"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.tryParse("zh-CN"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.tryParse("zh"))
        assertEquals(AppLanguage.EN, AppLanguage.tryParse("en"))
        assertEquals(AppLanguage.EN, AppLanguage.tryParse("en-US"))

        assertNull(AppLanguage.tryParse("fr_FR"))
        assertNull(AppLanguage.tryParse(""))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromKey("unknown_lang"))
    }

    @Test
    fun catalogL10nCoversEveryFieldCategoryAndQuirkWithoutDrift() {
        val catalogIds = InputCatalog.all.map { it.id }.toSet()
        assertEquals(
            "CatalogL10n.enFields must match InputCatalog.all 1-to-1",
            catalogIds,
            CatalogL10n.enFields.keys,
        )

        val quotedProtocolLabelFieldIds = setOf(
            "action_custom_label",
            "action_custom_label_xml_style",
        )

        for (spec in InputCatalog.all) {
            val enTitle = CatalogL10n.fieldTitle(spec, ResolvedLanguage.EN)
            val enSpecLabel = CatalogL10n.fieldSpecLabel(spec, ResolvedLanguage.EN)
            val enDesc = CatalogL10n.fieldDescription(spec, ResolvedLanguage.EN)
            val enHint = CatalogL10n.fieldHint(spec, ResolvedLanguage.EN)

            assertTrue("EN title blank for ${spec.id}", enTitle.isNotBlank())
            assertTrue("EN specLabel blank for ${spec.id}", enSpecLabel.isNotBlank())
            assertTrue("EN description blank for ${spec.id}", enDesc.isNotBlank())
            assertTrue("EN hint blank for ${spec.id}", enHint.isNotBlank())

            assertFalse("EN title must not contain CJK for ${spec.id}: $enTitle", cjkRegex.containsMatchIn(enTitle))
            if (spec.id !in quotedProtocolLabelFieldIds) {
                assertFalse("EN desc must not contain CJK for ${spec.id}: $enDesc", cjkRegex.containsMatchIn(enDesc))
                assertFalse("EN hint must not contain CJK for ${spec.id}: $enHint", cjkRegex.containsMatchIn(enHint))
            }
            if (!spec.id.startsWith("action_custom_label")) {
                assertFalse("EN specLabel must not contain CJK for ${spec.id}: $enSpecLabel", cjkRegex.containsMatchIn(enSpecLabel))
            }
        }

        val enShortTitles = InputCategory.entries.map { cat ->
            val t = CatalogL10n.categoryTitle(cat, ResolvedLanguage.EN)
            val st = CatalogL10n.categoryShortTitle(cat, ResolvedLanguage.EN)
            assertTrue(t.isNotBlank())
            assertTrue(st.isNotBlank())
            assertFalse(cjkRegex.containsMatchIn(t))
            assertFalse(cjkRegex.containsMatchIn(st))
            st
        }
        assertEquals("English category short titles must be unique", InputCategory.entries.size, enShortTitles.toSet().size)

        for (quirk in EditorQuirk.entries) {
            val badge = CatalogL10n.quirkBadge(quirk, ResolvedLanguage.EN)
            val summary = CatalogL10n.quirkSummary(quirk, ResolvedLanguage.EN)
            assertTrue(badge.isNotBlank())
            assertTrue(summary.isNotBlank())
            assertFalse(cjkRegex.containsMatchIn(badge))
            assertFalse(cjkRegex.containsMatchIn(summary))
        }

        // Default custom spec translates cleanly, while explicit caller titles/hints are preserved verbatim
        val defaultCustom = InputCatalog.customSpec(inputType = InputType.TYPE_CLASS_TEXT)
        assertEquals(CatalogL10n.DEFAULT_CUSTOM_TITLE_EN, CatalogL10n.fieldTitle(defaultCustom, ResolvedLanguage.EN))
        assertEquals(CatalogL10n.DEFAULT_CUSTOM_HINT_EN, CatalogL10n.fieldHint(defaultCustom, ResolvedLanguage.EN))
        assertEquals(CatalogL10n.DEFAULT_CUSTOM_DESC_EN, CatalogL10n.fieldDescription(defaultCustom, ResolvedLanguage.EN))

        val callerCustom = InputCatalog.customSpec(
            inputType = InputType.TYPE_CLASS_TEXT,
            title = "My Custom Box",
            hint = "My Custom Hint",
        )
        assertEquals("My Custom Box", CatalogL10n.fieldTitle(callerCustom, ResolvedLanguage.EN))
        assertEquals("My Custom Hint", CatalogL10n.fieldHint(callerCustom, ResolvedLanguage.EN))
    }

    @Test
    fun appStringsAndActionNamesAreCompleteWithEndonymsInBothLanguages() {
        for (strings in listOf(AppStrings.ZH_CN, AppStrings.EN)) {
            assertEquals("简体中文", strings.optLanguageZh)
            assertEquals("English", strings.optLanguageEn)
            for (shape in CursorShape.entries) {
                assertTrue(strings.cursorShapeLabel(shape).isNotBlank())
            }
            for (pattern in CanvasPattern.entries) {
                assertTrue(strings.canvasPatternLabel(pattern).isNotBlank())
            }
            for (reason in SystemNightModeController.GuidanceReason.entries) {
                val guidance = SystemNightModeController.NightModeResult.NeedsAdbGuidance(
                    targetDark = true,
                    hasSecureSettings = false,
                    reason = "zh fallback",
                    grantCommand = "adb grant",
                    directSwitchCommand = "adb switch",
                    reasonCode = reason,
                    rawDetail = "su: permission denied",
                )
                assertTrue(strings.nightModeGuidanceReason(guidance).isNotBlank())
            }
        }

        assertNotEquals(
            EditorInfoCodec.actionName(EditorInfo.IME_ACTION_SEND, ResolvedLanguage.ZH_CN),
            EditorInfoCodec.actionName(EditorInfo.IME_ACTION_SEND, ResolvedLanguage.EN),
        )
        assertEquals("Send (SEND)", EditorInfoCodec.actionName(EditorInfo.IME_ACTION_SEND, ResolvedLanguage.EN))
        assertEquals("发送 (SEND)", EditorInfoCodec.actionName(EditorInfo.IME_ACTION_SEND, ResolvedLanguage.ZH_CN))
    }

    @Test
    fun sessionOverlayLanguageIsolationPreservesPersistedConfig() {
        val base = SessionState(persistedConfig = CanvasConfig())
        assertEquals(AppLanguage.SYSTEM, base.effectiveLanguage())
        assertTrue(base.overlay.isEmpty)

        val overridden = base.copy(overlay = SessionOverlay(language = AppLanguage.EN))
        assertFalse(overridden.overlay.isEmpty)
        assertEquals(AppLanguage.EN, overridden.effectiveLanguage())
        assertEquals(AppLanguage.SYSTEM, overridden.persistedConfig.language)
    }
}

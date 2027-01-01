package com.copydeep.keyslate

import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.SquircleShapePaths
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.WindowSizeClass
import com.copydeep.keyslate.feature.appearance.DetentSheetLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class DesignAndMetricsTest {

    @Test
    fun strongDpiImmunityProducesIdenticalScaleUnderDensityAndFontScaleOverrides() {
        val baseline = UiMetrics.compute(
            displayWidthPx = 1080,
            displayHeightPx = 2400,
            usableWidthPx = 1080,
            usableHeightPx = 2280,
            xdpi = 420f,
            ydpi = 420f,
            systemDensityDpi = 420,
            systemFontScale = 1.0f,
        )
        val hackedHighDpi = UiMetrics.compute(
            displayWidthPx = 1080,
            displayHeightPx = 2400,
            usableWidthPx = 1080,
            usableHeightPx = 2280,
            xdpi = 420f,
            ydpi = 420f,
            systemDensityDpi = 640, // adb shell wm density 640
            systemFontScale = 1.8f, // system giant font
        )
        val hackedLowDpi = UiMetrics.compute(
            displayWidthPx = 1080,
            displayHeightPx = 2400,
            usableWidthPx = 1080,
            usableHeightPx = 2280,
            xdpi = 420f,
            ydpi = 420f,
            systemDensityDpi = 240, // adb shell wm density 240
            systemFontScale = 0.8f,
        )

        assertEquals(1080f / 390f, baseline.scale, 1e-4f)
        assertEquals(baseline.scale, hackedHighDpi.scale, 1e-5f)
        assertEquals(baseline.scale, hackedLowDpi.scale, 1e-5f)
        assertEquals(baseline.textPx(14f), hackedHighDpi.textPx(14f), 1e-5f)
        assertEquals(baseline.px(52f), hackedLowDpi.px(52f))
        assertEquals(WindowSizeClass.COMPACT, baseline.sizeClass)
    }

    @Test
    fun tabletAndUnfoldedFoldableLockErgonomicScaleAndExpandLayoutClass() {
        val tablet = UiMetrics.compute(
            displayWidthPx = 1600,
            displayHeightPx = 2560,
            usableWidthPx = 1600,
            usableHeightPx = 2480,
            xdpi = 274f,
            ydpi = 274f,
            systemDensityDpi = 280,
            systemFontScale = 1.0f,
        )
        // Must NOT linearly scale to 1600/390 = 4.10; ergonomic scale ~ 1.80
        assertTrue("Tablet scale should stay ergonomic (< 2.2), got ${tablet.scale}", tablet.scale < 2.2f)
        assertEquals(WindowSizeClass.EXPANDED, tablet.sizeClass)
        assertTrue(tablet.useWideSheetLayout)
        assertFalse(tablet.isCompactHeight)
        assertFalse("Portrait tablet keeps top bar (not landscape)", tablet.useBenchLandscapeSidebar)
        assertEquals(2, tablet.benchColumnCount)

        val landscapeTablet = UiMetrics.compute(
            displayWidthPx = 2560,
            displayHeightPx = 1600,
            usableWidthPx = 2560,
            usableHeightPx = 1520,
            xdpi = 274f,
            ydpi = 274f,
            systemDensityDpi = 280,
            systemFontScale = 1.0f,
        )
        assertTrue(landscapeTablet.useBenchLandscapeSidebar)
        assertTrue("Landscape tablet card area should stay >= 780pt", landscapeTablet.benchCardAreaWidthPt >= 780f)
        assertEquals(2, landscapeTablet.benchColumnCount)
        assertTrue("Landscape tablet 2-col card is wide enough for compact inline header", landscapeTablet.useBenchCompactCardHeader)

        // Unfolded foldable just over 2-col threshold: keeps 2 columns but falls back to stacked card header so titles never crush
        val landscapeFoldable = UiMetrics.compute(
            displayWidthPx = 2300,
            displayHeightPx = 1800,
            usableWidthPx = 2300,
            usableHeightPx = 1720,
            xdpi = 374f,
            ydpi = 374f,
            systemDensityDpi = 420,
            systemFontScale = 1.0f,
        )
        assertTrue(landscapeFoldable.useBenchLandscapeSidebar)
        assertEquals(2, landscapeFoldable.benchColumnCount)
        assertFalse(
            "Narrow 2-col foldable card (${landscapeFoldable.benchCardColumnWidthPt}pt < 460pt) must use stacked header",
            landscapeFoldable.useBenchCompactCardHeader,
        )
    }

    @Test
    fun topBottomPhoneSplitScreenAvoidsCrushedWideSheetDespiteLandscapeAspect() {
        val split = UiMetrics.compute(
            displayWidthPx = 1080,
            displayHeightPx = 2400,
            usableWidthPx = 1080,
            usableHeightPx = 960,
            xdpi = 420f,
            ydpi = 420f,
        )
        assertTrue("Aspect is wider than tall", split.isLandscape)
        assertEquals(WindowSizeClass.COMPACT, split.sizeClass)
        assertFalse("Narrow top/bottom split must stay single-column sheet", split.useWideSheetLayout)
        assertFalse("Narrow split must not enable landscape bench sidebar", split.useBenchLandscapeSidebar)
        assertTrue("Vertical height is compact", split.isCompactHeight)
        assertEquals(1, split.benchColumnCount)

        val landscapePhone = UiMetrics.compute(
            displayWidthPx = 2400,
            displayHeightPx = 1080,
            usableWidthPx = 2260,
            usableHeightPx = 1000,
            xdpi = 420f,
            ydpi = 420f,
        )
        assertTrue(landscapePhone.useWideSheetLayout)
        assertTrue(landscapePhone.isCompactHeight)
        assertTrue("Landscape phone enables left single-column sidebar", landscapePhone.useBenchLandscapeSidebar)
        assertTrue("20:9 landscape phone stays spacious single column (<780pt card area)", landscapePhone.benchCardAreaWidthPt < 780f)
        assertEquals(1, landscapePhone.benchColumnCount)
        assertTrue("Spacious single-column landscape phone card uses compact inline header", landscapePhone.useBenchCompactCardHeader)

        val landscape16x9 = UiMetrics.compute(
            displayWidthPx = 1920,
            displayHeightPx = 1080,
            usableWidthPx = 1780,
            usableHeightPx = 1000,
            xdpi = 420f,
            ydpi = 420f,
        )
        assertTrue(landscape16x9.useBenchLandscapeSidebar)
        assertTrue("16:9 landscape phone card area (<780pt) stays spacious single column", landscape16x9.benchCardAreaWidthPt < 780f)
        assertEquals(1, landscape16x9.benchColumnCount)
        assertTrue(landscape16x9.useBenchCompactCardHeader)
    }

    @Test
    fun elasticRowItemGuardPreventsSevenSwatchOverflowInTightContainers() {
        val m = UiMetrics.compute(1080, 2400, xdpi = 420f, ydpi = 420f)
        val narrowAvail = m.px(180f) // tighter than 7 * 34pt = 238pt
        val itemPx = m.fitRowItemPx(narrowAvail, count = 7, targetItemPt = 34f, minGapPt = 2f)
        assertTrue("7 items must fit inside narrow width", itemPx * 7 <= narrowAvail)

        val ultraNarrow = m.px(100f) // tighter than 7 * 22pt = 154pt
        val ultraItemPx = m.fitRowItemPx(ultraNarrow, count = 7, targetItemPt = 34f, minGapPt = 2f)
        assertTrue("7 items must never overflow ultra-narrow width", ultraItemPx * 7 <= ultraNarrow)
    }

    @Test
    fun detentSheetStaysPhysicallyCenteredUnderAsymmetricLandscapeCutoutsAndNavBars() {
        // 1. Standard 20:9 landscape phone with camera cutout on LEFT (120px) and 0 on RIGHT
        val land20x9 = UiMetrics.compute(2400, 1080, usableWidthPx = 2280, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
        val p1 = DetentSheetLayout.computeHorizontalPlacement(
            windowWidthPx = 2400,
            leftInsetPx = 120,
            rightInsetPx = 0,
            metrics = land20x9,
        )
        val center1 = p1.leftMarginPx + p1.widthPx / 2f
        assertTrue("Card center ($center1) must match physical center (1200)", abs(center1 - 1200f) <= 1f)
        assertTrue("Card must stay clear of left cutout", p1.leftMarginPx >= 120 + land20x9.px(14f))
        assertTrue("Card must stay clear of right edge", p1.leftMarginPx + p1.widthPx <= 2400 - land20x9.px(14f))

        // 2. Reverse landscape (ROTATION_270): cutout/3-button nav on RIGHT (144px), 0 on LEFT
        val p2 = DetentSheetLayout.computeHorizontalPlacement(
            windowWidthPx = 2400,
            leftInsetPx = 0,
            rightInsetPx = 144,
            metrics = land20x9,
        )
        val center2 = p2.leftMarginPx + p2.widthPx / 2f
        assertTrue("Card center ($center2) must match physical center (1200)", abs(center2 - 1200f) <= 1f)
        assertTrue("Card must stay clear of right nav/cutout", p2.leftMarginPx + p2.widthPx <= 2400 - 144 - land20x9.px(14f))

        // 3. Narrower 16:9 landscape phone with cutout LEFT (120px) + 3-button nav RIGHT (144px)
        val land16x9 = UiMetrics.compute(1920, 1080, usableWidthPx = 1656, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
        val p3 = DetentSheetLayout.computeHorizontalPlacement(
            windowWidthPx = 1920,
            leftInsetPx = 120,
            rightInsetPx = 144,
            metrics = land16x9,
        )
        val center3 = p3.leftMarginPx + p3.widthPx / 2f
        assertTrue("16:9 card center ($center3) should stay symmetric around 960", abs(center3 - 960f) <= 1f)
        assertTrue(p3.leftMarginPx >= 120 + land16x9.px(14f))
        assertTrue(p3.leftMarginPx + p3.widthPx <= 1920 - 144 - land16x9.px(14f))

        // 4. Side-by-side landscape split-screen with cutout on left only: uses full safe width without clipping
        val sideSplit = UiMetrics.compute(2400, 1080, usableWidthPx = 980, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
        val p4 = DetentSheetLayout.computeHorizontalPlacement(
            windowWidthPx = 1100,
            leftInsetPx = 120,
            rightInsetPx = 0,
            metrics = sideSplit,
        )
        assertTrue(p4.leftMarginPx >= 120 + sideSplit.px(12f))
        assertTrue(p4.leftMarginPx + p4.widthPx <= 1100 - sideSplit.px(12f))

        // 5. Narrow split-screen window (width = usable + insets, NOT displayWidthPx): never overflows windowWidthPx
        val splitWindowW = sideSplit.usableWidthPx + 120
        val p5 = DetentSheetLayout.computeHorizontalPlacement(
            windowWidthPx = splitWindowW,
            leftInsetPx = 120,
            rightInsetPx = 0,
            metrics = sideSplit,
        )
        assertTrue("Sheet right edge must stay inside split window", p5.leftMarginPx + p5.widthPx <= splitWindowW)
        assertTrue("Sheet width must stay strictly positive", p5.widthPx > 0)
    }

    @Test
    fun rotationStageUsesSymmetricHorizontalPaddingInLandscape() {
        // 1. Standard 20:9 landscape phone with camera cutout on LEFT (120px) and 0 on RIGHT
        val land20x9 = UiMetrics.compute(2400, 1080, usableWidthPx = 2280, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
        assertTrue(RotationRecreateActivity.isLandscapeSplitMode(land20x9))
        val (l1, r1) = RotationRecreateActivity.computeHorizontalPaddingsPx(120, 0, land20x9)
        assertEquals(120 + land20x9.px(14f), l1)
        assertEquals("Landscape right padding must symmetrically match left cutout padding", l1, r1)

        // 2. Reverse landscape (ROTATION_270): camera cutout on RIGHT (120px), 0 on LEFT
        val (l2, r2) = RotationRecreateActivity.computeHorizontalPaddingsPx(0, 120, land20x9)
        assertEquals(120 + land20x9.px(14f), r2)
        assertEquals("Reverse landscape left padding must symmetrically match right cutout padding", r2, l2)

        // 3. 16:9 landscape phone with cutout LEFT (120px) + 3-button nav RIGHT (144px)
        val land16x9 = UiMetrics.compute(1920, 1080, usableWidthPx = 1656, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
        assertTrue(RotationRecreateActivity.isLandscapeSplitMode(land16x9))
        val (l3, r3) = RotationRecreateActivity.computeHorizontalPaddingsPx(120, 144, land16x9)
        assertEquals(144 + land16x9.px(14f), l3)
        assertEquals(l3, r3)

        // 4. Portrait phone keeps normal base padding and stacked layout
        val portrait = UiMetrics.compute(1080, 2400, xdpi = 420f, ydpi = 420f)
        assertFalse(RotationRecreateActivity.isLandscapeSplitMode(portrait))
        val (l4, r4) = RotationRecreateActivity.computeHorizontalPaddingsPx(0, 0, portrait)
        assertEquals(portrait.px(14f), l4)
        assertEquals(portrait.px(14f), r4)

        // 5. Narrow side-by-side landscape split-screen stays stacked and does not waste width
        val sideSplit = UiMetrics.compute(2400, 1080, usableWidthPx = 980, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
        assertFalse(RotationRecreateActivity.isLandscapeSplitMode(sideSplit))
        val (l5, r5) = RotationRecreateActivity.computeHorizontalPaddingsPx(120, 0, sideSplit)
        assertEquals(120 + sideSplit.px(14f), l5)
        assertEquals(sideSplit.px(14f), r5)
    }

    @Test
    fun strictHexColorParserValidatesCharactersAndLength() {
        assertEquals(0xFF007AFF.toInt(), ColorMath.parseHex("#007AFF"))
        assertEquals(0xFF007AFF.toInt(), ColorMath.parseHex("007aff"))
        assertEquals(0x80112233.toInt(), ColorMath.parseHex("#80112233"))
        assertNull(ColorMath.parseHex("#GGGGGG"))
        assertNull(ColorMath.parseHex("#12345"))
        assertNull(ColorMath.parseHex(""))
    }

    @Test
    fun squircleCornerParamsPreserveCircleApexAndConvergeToCircleCaps() {
        val circleApexFactor = (1.0 - sqrt(2.0) / 2.0).toFloat()
        for (control in listOf(SquircleShapePaths.KEYCAP_CONTROL, 0.40f, SquircleShapePaths.CIRCLE_CONTROL)) {
            for (r in listOf(6f, 10f, 14f, 20f)) {
                val res = SquircleShapePaths.resolveCornerParams(300f, 200f, r, control)
                assertEquals(control, res.control, 1e-5f)
                val apex = res.cornerExtentPx * (1f + 3f * res.control) / 8f
                assertEquals(r * circleApexFactor, apex, 1e-4f)
            }
        }
        val capsule = SquircleShapePaths.resolveCornerParams(120f, 28f, 14f)
        assertEquals(14f, capsule.cornerExtentPx, 1e-5f)
        assertEquals(SquircleShapePaths.CIRCLE_CONTROL, capsule.control, 1e-5f)
        val nanSafe = SquircleShapePaths.resolveCornerParams(Float.NaN, 100f, 12f)
        assertEquals(0f, nanSafe.cornerExtentPx, 1e-6f)
    }

    @Test
    fun aboutInfoFormatsVersionAndProvidesPlaceholderLinks() {
        assertEquals("KeySlate", AppAboutInfo.APP_NAME)
        assertEquals("CopyDeep", AppAboutInfo.AUTHOR_NAME)
        assertEquals("MIT", AppAboutInfo.LICENSE_LABEL)
        assertEquals("MIT License", AppAboutInfo.LICENSE_FULL_NAME)
        assertEquals("v1.0.0", AppAboutInfo.formatVersionLabel("1.0.0"))
        assertEquals("v1.0.0", AppAboutInfo.formatVersionLabel("v1.0.0"))
        assertEquals("v1.0.0", AppAboutInfo.formatVersionLabel(null))
        assertEquals("v1.0.0", AppAboutInfo.formatVersionLabel("   "))
        assertTrue(AppAboutInfo.GITHUB_REPO_URL.startsWith("https://"))
        assertTrue(AppAboutInfo.BILIBILI_HOME_URL.startsWith("https://"))
    }
}

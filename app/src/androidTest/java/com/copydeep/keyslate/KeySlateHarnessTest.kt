package com.copydeep.keyslate

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.keyslate.automation.HarnessContract
import com.copydeep.keyslate.automation.HostRegistry
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.ModalHost
import com.copydeep.keyslate.design.SquircleDrawable
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.feature.appearance.AppearanceSheetView
import com.copydeep.keyslate.feature.bench.TypeBenchView
import com.copydeep.keyslate.feature.gesture.TwoFingerPullLayout
import com.copydeep.keyslate.feature.stage.DemoStageView
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.protocol.EditorInfoCodec
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.session.AppAction
import com.copydeep.keyslate.session.ConfigRepository
import com.copydeep.keyslate.session.ProfileField
import com.copydeep.keyslate.session.SessionStore
import com.copydeep.keyslate.session.SheetKind
import com.copydeep.keyslate.session.StageId
import com.copydeep.keyslate.session.ThemeStyleProfile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end on-device instrumentation suite verifying:
 * 1. Exact `EditorInfo` fidelity across ALL 80+ catalog specs on [ProtocolEditText].
 * 2. Composable [EditorQuirk] pipeline, synchronous `CHAT_CLEAR_RESTART`, surrogate-safe
 *    selection clamping, and comprehensive `InputConnection` telemetry.
 * 3. Persistent cursor drawable, API 28–37 parity, and continuous `SquircleDrawable` rendering.
 * 4. Lazy [TypeBenchView] instantiation, zero-EditText group picker, and fixed-height inspector.
 * 5. Top-anchored [AppearanceSheetView] and [TwoFingerPullLayout] gesture arbitration.
 * 6. Live Protocol v1.0 RPC (`describe`, `ping`, `list_fields`, `prepare_case`, `wait_for`, `get_state`
 *    with geometry & Binder payload budget truncation, `edit_action`, `host_action`,
 *    `set_appearance` with strict validation, `set_clipboard`, `reset_session`) and
 *    [RotationRecreateActivity] overlay host lifecycle.
 */
@RunWith(AndroidJUnit4::class)
class KeySlateHarnessTest {

    @Test
    fun everyCatalogSpecEmitsExactExpectedEditorInfo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val edit = ProtocolEditText(context)
            for (spec in InputCatalog.all) {
                edit.applyFieldSpec(spec, restartInput = false)
                val info = EditorInfo()
                val ic = edit.onCreateInputConnection(info)
                assertNotNull("InputConnection must be created for ${spec.id}", ic)
                assertEquals(
                    "inputType mismatch for ${spec.id}",
                    spec.inputType,
                    info.inputType,
                )
                val expectedIme = spec.effectiveImeOptions()
                if (spec.clearNoEnterAction) {
                    assertEquals(0, info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                }
                if (spec.exactRawEditorInfo) {
                    assertEquals("exact imeOptions mismatch for ${spec.id}", expectedIme, info.imeOptions)
                } else {
                    val declaredAction = spec.imeOptions and EditorInfo.IME_MASK_ACTION
                    if (declaredAction != EditorInfo.IME_ACTION_UNSPECIFIED) {
                        assertEquals(declaredAction, info.imeOptions and EditorInfo.IME_MASK_ACTION)
                    }
                }
                val actualDecoded = EditorInfoCodec.decode(
                    inputType = info.inputType,
                    imeOptions = info.imeOptions,
                    actionLabel = info.actionLabel,
                    actionId = info.actionId,
                )
                assertEquals(spec.decodedEditorInfo().inputClassName, actualDecoded.inputClassName)
                assertEquals(spec.decodedEditorInfo().variationName, actualDecoded.variationName)
                assertEquals(spec.decodedEditorInfo().noEnterAction, actualDecoded.noEnterAction)
                if (spec.customActionLabel != null) {
                    assertEquals(spec.customActionLabel, info.actionLabel?.toString())
                    assertEquals(spec.customActionId, info.actionId)
                }
                if (spec.privateImeOptions != null) {
                    assertEquals(spec.privateImeOptions, info.privateImeOptions)
                }
            }
        }
    }

    @Test
    fun composableQuirksAndComprehensiveObservabilityWorkAuthentically() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val edit = ProtocolEditText(context)

            // 1. Standard multiline: composing + batchEdit + setSelection + cursorUpdates + correction + contextMenu + text_changed
            edit.applyFieldSpec(InputCatalog.defaultSpec(), restartInput = false)
            val info1 = EditorInfo()
            val ic1 = edit.onCreateInputConnection(info1)!!

            ic1.setComposingText("nihao", 1)
            val compSnap = edit.snapshotState()
            assertEquals("nihao", compSnap.composingText)
            assertEquals(0, compSnap.composingStart)
            assertEquals(5, compSnap.composingEnd)

            ic1.beginBatchEdit()
            ic1.commitText("你好", 1)
            ic1.commitText("\n", 1)
            ic1.endBatchEdit()

            ic1.setSelection(1, 1)
            assertEquals("你", ic1.getTextBeforeCursor(4, 0)?.toString())
            ic1.requestCursorUpdates(1)
            ic1.commitCorrection(CorrectionInfo(0, "你", "您"))
            ic1.performPrivateCommand("com.test.cmd", null)
            ic1.performContextMenuAction(android.R.id.selectAll)

            val snap = edit.snapshotState()
            assertEquals("你好\n", snap.text)
            assertEquals(1, snap.metrics.batchEditCount)
            assertEquals(1, snap.metrics.setSelectionCount)
            assertTrue(snap.metrics.contextReadCount >= 1)
            assertEquals(1, snap.metrics.requestCursorUpdatesCount)
            assertEquals(1, snap.metrics.commitCorrectionCount)
            assertEquals(1, snap.metrics.privateCommandCount)
            assertEquals(1, snap.metrics.contextMenuActionCount)
            assertTrue(snap.metrics.textChangedCount >= 1)
            assertTrue(snap.events.any { it.type == TelemetryEventType.COMMIT_NEWLINE })
            assertTrue(snap.events.any { it.type == TelemetryEventType.TEXT_CHANGED })
            assertTrue(snap.events.any { it.type == TelemetryEventType.REQUEST_CURSOR_UPDATES })

            // 2. Composable multi-quirk: PASSWORD_REBIND + UPPERCASE_STRIP_SPACE simultaneously
            val comboSpec = InputCatalog.customSpec(
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                isPassword = true,
                exactRawEditorInfo = false,
                quirks = setOf(EditorQuirk.PASSWORD_REBIND, EditorQuirk.UPPERCASE_STRIP_SPACE),
            )
            edit.applyFieldSpec(comboSpec, restartInput = false)
            edit.setText("ab cd")
            assertEquals("ABCD", edit.text.toString())
            val hiddenInfo = EditorInfo()
            edit.onCreateInputConnection(hiddenInfo)
            assertEquals(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, hiddenInfo.inputType)
            edit.setPasswordPlainVisible(true, rebindEditorInfo = true)
            val visibleInfo = EditorInfo()
            edit.onCreateInputConnection(visibleInfo)
            assertEquals(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, visibleInfo.inputType)

            // 3. Synchronous CHAT_CLEAR_RESTART has zero async race condition
            edit.applyFieldSpec(InputCatalog.byId("behavior_chat_clear_restart")!!, restartInput = false)
            edit.setTextProgrammatic("Hello world")
            val chatIc = edit.onCreateInputConnection(EditorInfo())!!
            chatIc.performEditorAction(EditorInfo.IME_ACTION_SEND)
            // Must already be cleared synchronously right after performEditorAction returns!
            assertEquals("", edit.text.toString())
            assertTrue(edit.snapshotState().events.any { it.type == TelemetryEventType.QUIRK_TRIGGERED })

            // 4. RAW_STRICT and EMPTY_ECHO_RAW
            edit.applyFieldSpec(InputCatalog.byId("behavior_raw_terminal_strict")!!, restartInput = false)
            edit.setTextProgrammatic("abc")
            val icRaw = edit.onCreateInputConnection(EditorInfo())!!
            assertNull(icRaw.getTextBeforeCursor(10, 0))
            assertFalse(icRaw.deleteSurroundingText(1, 0))
            assertFalse(icRaw.setSelection(1, 1))

            edit.applyFieldSpec(InputCatalog.byId("behavior_termux_empty_echo")!!, restartInput = false)
            edit.setTextProgrammatic("hello")
            val icTermux = edit.onCreateInputConnection(EditorInfo())!!
            assertEquals("", icTermux.getTextBeforeCursor(10, 0)?.toString())

            // 5. Surrogate-pair safe selection clamping
            edit.applyFieldSpec(InputCatalog.defaultSpec(), restartInput = false)
            val emoji = "a😀b" // index 0='a', 1=high surrogate, 2=low surrogate, 3='b'
            edit.setTextProgrammatic(emoji, selectionStart = 2, selectionEnd = 2)
            assertEquals("Selection must snap out of surrogate pair middle", 1, edit.selectionStart)

            // 6. Fine-grained InputConnectionPolicy (selective null/empty/reject/clamp/regex) & extended EditorInfo facts
            edit.id = R.id.demo_editor
            edit.applyFieldSpec(InputCatalog.defaultSpec(), restartInput = false)
            edit.applySimulationConfig(
                policy = com.copydeep.keyslate.protocol.InputConnectionPolicy(
                    nullContextMethods = setOf(com.copydeep.keyslate.protocol.InputConnectionPolicy.METHOD_GET_SURROUNDING_TEXT),
                    emptyContextMethods = setOf(com.copydeep.keyslate.protocol.InputConnectionPolicy.METHOD_GET_TEXT_AFTER_CURSOR),
                    rejectMethods = setOf(com.copydeep.keyslate.protocol.InputConnectionPolicy.METHOD_DELETE_SURROUNDING_TEXT),
                    rejectRegex = "[0-9]+",
                    clampSelectionMax = 3,
                ),
            )
            edit.setTextProgrammatic("abcdef", selectionStart = 3, selectionEnd = 3, resetEvents = true)
            val polInfo = EditorInfo()
            val polIc = edit.onCreateInputConnection(polInfo)!!
            assertEquals(R.id.demo_editor, edit.actualEditorInfo?.fieldId)
            assertEquals("abc", polIc.getTextBeforeCursor(10, 0)?.toString())
            assertEquals("", polIc.getTextAfterCursor(10, 0)?.toString())
            assertNull(polIc.getSurroundingText(4, 4, 0))
            assertFalse(polIc.deleteSurroundingText(1, 0))
            assertTrue(polIc.setSelection(5, 5))
            assertEquals("Selection must clamp to clampSelectionMax=3", 3, edit.selectionStart)
            polIc.commitText("x99y", 1)
            assertEquals("rejectRegex must strip digits while keeping letters", "abcxydef", edit.text.toString())
            val polSnap = edit.snapshotState()
            assertTrue("selection_changed telemetry must be captured", polSnap.metrics.selectionChangedCount >= 1)
            assertTrue(polSnap.events.any { it.type == TelemetryEventType.SELECTION_CHANGED })

            // 7. Event-driven HostTriggerRule (composing cancel on 2nd set_composing & external cancel_composing)
            edit.applyFieldSpec(InputCatalog.defaultSpec(), restartInput = false)
            edit.applySimulationConfig(
                triggers = listOf(
                    com.copydeep.keyslate.protocol.HostTriggerRule(
                        id = "cancel-on-2nd-comp",
                        onEvent = TelemetryEventType.SET_COMPOSING,
                        afterCount = 2,
                        action = com.copydeep.keyslate.protocol.HostTriggerRule.ACTION_CANCEL_COMPOSING,
                    ),
                ),
            )
            edit.clearInput(resetEvents = true, restartIme = false, recordClearedEvent = false)
            val trigIc = edit.onCreateInputConnection(EditorInfo())!!
            trigIc.setComposingText("ni", 1)
            assertTrue("1st composing must remain active", edit.snapshotState().hasComposing)
            trigIc.setComposingText("nihao", 1)
            val afterTrig = edit.snapshotState()
            assertFalse("2nd composing must fire cancel_composing trigger", afterTrig.hasComposing)
            assertEquals(1, afterTrig.metrics.triggerFiredCount)
            assertTrue(afterTrig.events.any { it.type == TelemetryEventType.TRIGGER_FIRED })

            // 8. External insert/delete/replace/finish_composing helpers
            edit.applyFieldSpec(InputCatalog.defaultSpec(), restartInput = false)
            edit.setTextProgrammatic("hello", selectionStart = 5, selectionEnd = 5, resetEvents = true)
            edit.insertTextExternal(5, " world")
            assertEquals("hello world", edit.text.toString())
            edit.deleteRangeExternal(5, 11)
            assertEquals("hello", edit.text.toString())
        }
    }

    @Test
    fun persistentCursorDrawableAndSquircleOutlineWorkCleanly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val metrics = UiMetrics.fromContext(context)
            val edit = ProtocolEditText(context)
            edit.applyVisualStyle(24f, Color.BLACK, Color.GRAY, CursorShape.IOS_BAR, Color.RED, metrics)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                assertNotNull(edit.textCursorDrawable)
            }
            assertTrue(edit.snapshotState().isCursorVisible)
            edit.setCursorHidden(true)
            assertFalse(edit.snapshotState().isCursorVisible)
            edit.setCursorHidden(false)
            assertTrue(edit.snapshotState().isCursorVisible)

            val drawable = SquircleDrawable(
                fillColor = Color.BLUE,
                cornerRadiusPx = metrics.pxF(16f),
                strokeColor = Color.RED,
                strokeWidthPx = metrics.strokePx(2f),
            )
            drawable.setBounds(0, 0, 120, 80)
            val bmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
            drawable.draw(Canvas(bmp))
            assertEquals(Color.BLUE, bmp.getPixel(60, 40))
            assertEquals(0, Color.alpha(bmp.getPixel(0, 0)))

            val outline = Outline()
            drawable.getOutline(outline)
            assertFalse(outline.isEmpty)
        }
    }

    @Test
    fun lazyTypeBenchAndZeroEditTextPickerWorkCleanly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val modalHost = ModalHost()
            val metrics = UiMetrics.fromContext(context)
            val bench = TypeBenchView(
                context = context,
                modalHost = modalHost,
                initialCustomGroups = emptyList(),
                onCustomGroupsChanged = {},
                onPickerVisibilityChanged = {},
            )
            bench.render(
                profile = ThemeStyleProfile.defaultLight(),
                tokens = DesignTokens.of(false),
                metrics = metrics,
                leftInset = 0,
                topInset = 0,
                rightInset = 0,
                bottomInset = 0,
            )
            bench.ensureRendered()

            // Default filter is All: registers all catalog slots while lazily hydrating only the opening viewport
            assertEquals("all", bench.getActiveFilterKey())
            assertFalse("Built-in category chips must be collapsed by default", bench.isCategoriesExpanded())
            assertEquals(InputCatalog.all.size, bench.getVisibleFieldIds().size)
            val instantiatedInitial = bench.getInstantiatedCardCount()
            assertTrue(
                "Slot hydration must avoid eagerly instantiating all 84 cards (got $instantiatedInitial)",
                instantiatedInitial in 1..16,
            )

            // Switching to EXPANDED portrait tablet metrics re-lays out into 2 columns without eagerly inflating all 84 cards
            val tabletMetrics = UiMetrics.compute(
                displayWidthPx = 1600,
                displayHeightPx = 2560,
                usableWidthPx = 1600,
                usableHeightPx = 2480,
                xdpi = 274f,
                ydpi = 274f,
            )
            bench.render(
                profile = ThemeStyleProfile.defaultLight(),
                tokens = DesignTokens.of(false),
                metrics = tabletMetrics,
                leftInset = 0,
                topInset = 0,
                rightInset = 0,
                bottomInset = 0,
            )
            assertFalse(bench.isSidebarMode())
            assertFalse(bench.isInspectorSplitMode())
            assertEquals(2, bench.getRenderedColumnCount())
            assertTrue(bench.getInstantiatedCardCount() < InputCatalog.all.size)
            assertNotNull(bench.focusAndScrollToField("text_email", showIme = false))
            assertNotNull(bench.focusAndScrollToField("behavior_long_paste", showIme = false))

            // Landscape phone enables slim single-column left sidebar + split 2-column inspector + spacious 1-col cards
            val landPhoneMetrics = UiMetrics.compute(
                displayWidthPx = 2400,
                displayHeightPx = 1080,
                usableWidthPx = 2280,
                usableHeightPx = 1000,
                xdpi = 420f,
                ydpi = 420f,
            )
            bench.syncCustomGroups(
                listOf(
                    com.copydeep.keyslate.session.CustomFieldGroup("g1", "#1", listOf("text_email")),
                    com.copydeep.keyslate.session.CustomFieldGroup("g2", "#2", listOf("text_password")),
                    com.copydeep.keyslate.session.CustomFieldGroup("g3", "#3", listOf("number_plain")),
                ),
            )
            bench.render(
                profile = ThemeStyleProfile.defaultLight(),
                tokens = DesignTokens.of(false),
                metrics = landPhoneMetrics,
                leftInset = 120,
                topInset = 0,
                rightInset = 0,
                bottomInset = 48,
            )
            assertTrue(bench.isSidebarMode())
            assertTrue(bench.isInspectorSplitMode())
            assertEquals(1, bench.getRenderedColumnCount())

            // Verify compact landscape card header & symmetric left/right cutout margins
            bench.measure(
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            )
            bench.layout(0, 0, 2400, 1080)
            val landListContainer = bench.findViewById<View>(R.id.bench_list_container)
            val landFilterBar = bench.findViewById<View>(R.id.bench_filter_bar)
            assertEquals(
                "Landscape right edge margin must symmetrically match left cutout margin",
                landFilterBar.paddingLeft,
                landListContainer.paddingRight,
            )
            val sampleCard = bench.findEditorById("text_multiline_default")?.parent?.parent as? com.copydeep.keyslate.feature.bench.FieldCardView
            assertNotNull(sampleCard)
            assertTrue("Landscape card must use compact inline title+badge header", sampleCard!!.isCompactHeaderLayout())
            assertNotNull(bench.findViewById<View>(R.id.bench_add_group_btn))
            assertNotNull(bench.findViewById<View>(R.id.bench_filter_bar))
            assertNotNull(bench.findViewById<View>(R.id.bench_inspector_toggle_btn))
            bench.findViewById<View>(R.id.bench_inspector_toggle_btn).performClick()
            assertEquals(View.VISIBLE, bench.findViewById<View>(R.id.bench_inspector_events_log).visibility)
            bench.findViewById<View>(R.id.bench_inspector_toggle_btn).performClick()
            assertEquals(View.GONE, bench.findViewById<View>(R.id.bench_inspector_events_log).visibility)

            // Landscape tablet combines left sidebar + split inspector + 2-column card grid
            val landTabletMetrics = UiMetrics.compute(
                displayWidthPx = 2560,
                displayHeightPx = 1600,
                usableWidthPx = 2560,
                usableHeightPx = 1520,
                xdpi = 274f,
                ydpi = 274f,
            )
            bench.render(
                profile = ThemeStyleProfile.defaultLight(),
                tokens = DesignTokens.of(false),
                metrics = landTabletMetrics,
                leftInset = 0,
                topInset = 0,
                rightInset = 0,
                bottomInset = 0,
            )
            assertTrue(bench.isSidebarMode())
            assertTrue(bench.isInspectorSplitMode())
            assertEquals(2, bench.getRenderedColumnCount())

            // Switch back to COMPACT portrait 1-column top bar cleanly
            val phoneMetrics = UiMetrics.compute(1080, 2400, xdpi = 420f, ydpi = 420f)
            bench.render(
                profile = ThemeStyleProfile.defaultLight(),
                tokens = DesignTokens.of(false),
                metrics = phoneMetrics,
                leftInset = 0,
                topInset = 0,
                rightInset = 0,
                bottomInset = 0,
            )
            assertFalse(bench.isSidebarMode())
            assertFalse(bench.isInspectorSplitMode())
            assertEquals(1, bench.getRenderedColumnCount())
            assertFalse("Portrait card must restore stacked header", sampleCard.isCompactHeaderLayout())
            assertNotNull(bench.findViewById<View>(R.id.bench_add_group_btn))
            assertNotNull(bench.findViewById<View>(R.id.bench_filter_bar))

            // Built-in category chips start collapsed behind toggle button; expanding reveals all 8 categories
            val filterBar = bench.findViewById<View>(R.id.bench_filter_bar)
            val catToggleBtn = bench.findViewById<View>(R.id.bench_categories_toggle_btn)
            assertNotNull(catToggleBtn)
            assertFalse("Categories must start collapsed", containsTextContaining(filterBar, "密码隐私"))
            catToggleBtn.performClick()
            assertTrue(bench.isCategoriesExpanded())
            assertTrue(
                "Built-in category chips must be directly clickable once expanded",
                containsTextContaining(filterBar, "密码隐私") && containsTextContaining(filterBar, "行为沙盒"),
            )
            bench.selectFilter("behavior_sandbox")
            assertEquals(
                InputCatalog.filter(category = com.copydeep.keyslate.protocol.InputCategory.BEHAVIOR_SANDBOX).size,
                bench.getVisibleFieldIds().size,
            )
            assertTrue(bench.fillSamplesInCurrentScope() > 0)

            val prevBtn = bench.findViewById<View>(R.id.bench_inspector_prev_btn)
            val nextBtn = bench.findViewById<View>(R.id.bench_inspector_next_btn)
            val posTv = bench.findViewById<android.widget.TextView>(R.id.bench_inspector_pos_text)
            assertEquals("-/${bench.getVisibleFieldIds().size}", posTv.text.toString())
            nextBtn.performClick()
            assertEquals(0, bench.getFocusedFieldIndexInVisible())
            assertEquals("1/${bench.getVisibleFieldIds().size}", posTv.text.toString())
            nextBtn.performClick()
            assertEquals(1, bench.getFocusedFieldIndexInVisible())
            assertEquals("2/${bench.getVisibleFieldIds().size}", posTv.text.toString())
            prevBtn.performClick()
            assertEquals(0, bench.getFocusedFieldIndexInVisible())
            assertEquals("1/${bench.getVisibleFieldIds().size}", posTv.text.toString())

            // Bench unfocus via focusSink must release editor focus while preserving inspector readout
            val firstSandboxEditor = bench.getFocusedEditor()!!
            val firstSandboxId = firstSandboxEditor.currentSpec.id
            val inspectorTitleTv = bench.findViewById<android.widget.TextView>(R.id.bench_inspector_title)
            val summaryTv = bench.findViewById<android.widget.TextView>(R.id.bench_summary_text)
            assertTrue(firstSandboxEditor.isFocused)
            bench.unfocusAndHideKeyboard(clearInspector = false)
            assertFalse("Bench unfocus must clear active editor focus without bouncing to another EditText", firstSandboxEditor.isFocused)
            assertTrue(
                "Bench swipe-up unfocus should keep inspector bound to last field for log reading",
                inspectorTitleTv.text.toString().contains(firstSandboxId),
            )

            // Switching group must thoroughly clear text + telemetry, unfocus, and reset inspector to -/N
            firstSandboxEditor.requestFocus()
            firstSandboxEditor.setTextProgrammatic("残留测试", recordTextChange = true)
            assertTrue(firstSandboxEditor.text?.toString()?.isNotEmpty() == true)
            assertTrue(firstSandboxEditor.hasTelemetry())
            bench.selectFilter("password_privacy")
            assertEquals("Switching group must clear previous group text", "", firstSandboxEditor.text?.toString().orEmpty())
            assertFalse("Switching group must clear previous group telemetry", firstSandboxEditor.hasTelemetry())
            assertFalse("Switching group must unfocus previous editor", firstSandboxEditor.isFocused)
            assertNull("Switching group must clear focusedCard", bench.getFocusedEditor())
            assertEquals(-1, bench.getFocusedFieldIndexInVisible())
            assertEquals("-/${bench.getVisibleFieldIds().size}", posTv.text.toString())
            assertTrue("Switching group must reset inspector to idle prompt", inspectorTitleTv.text.toString().contains("点击任意输入框"))
            assertTrue("Switching group must reset summary status to 均为空", summaryTv.text.toString().contains("均为空"))

            // Verify unified clear / reset-events semantics & WYSIWYG summary scope (Scheme 1)
            val summaryClearBtn = bench.findViewById<android.widget.TextView>(R.id.bench_clear_btn)
            val inspectorResetBtn = bench.findViewById<android.widget.TextView>(R.id.bench_inspector_reset_btn)
            assertEquals("全部清空", summaryClearBtn.text.toString())
            assertFalse("Idle summary clear button must be disabled", summaryClearBtn.isEnabled)

            val firstPwId = bench.getVisibleFieldIds().first()
            val secondPwId = bench.getVisibleFieldIds()[1]
            val firstPwEd = bench.findEditorById(firstPwId)!!
            val secondPwEd = bench.findEditorById(secondPwId)!!
            val firstPwCard = firstPwEd.parent.parent as com.copydeep.keyslate.feature.bench.FieldCardView
            val secondPwCard = secondPwEd.parent.parent as com.copydeep.keyslate.feature.bench.FieldCardView
            assertFalse("Idle card clear button must be truly disabled", firstPwCard.clearButtonView().isEnabled)

            // Focus first card & record text + telemetry; verify inspector '清事件' keeps text & syncs summary/card
            firstPwEd.requestFocus()
            firstPwEd.setTextProgrammatic("pw123", recordTextChange = true)
            assertTrue(firstPwEd.hasTelemetry())
            assertTrue("Inspector '清事件' must enable when telemetry exists", inspectorResetBtn.isEnabled)
            assertEquals("全部清空 (1)", summaryClearBtn.text.toString())
            assertTrue(summaryClearBtn.isEnabled)
            assertEquals("清空", firstPwCard.clearButtonView().text.toString())
            assertTrue(firstPwCard.clearButtonView().isEnabled)

            inspectorResetBtn.performClick()
            assertFalse("Inspector '清事件' must reset telemetry and disable itself", inspectorResetBtn.isEnabled)
            assertFalse(firstPwEd.hasTelemetry())
            assertEquals("Inspector '清事件' must preserve editor text", "pw123", firstPwEd.text.toString())
            assertEquals("全部清空 (1)", summaryClearBtn.text.toString())

            // Card with telemetry-only must label its button '清事件' and summary must say '清事件 (1)'
            firstPwCard.clearButtonView().performClick()
            assertEquals("", firstPwEd.text.toString())
            assertFalse(firstPwEd.hasTelemetry())
            assertFalse(firstPwCard.clearButtonView().isEnabled)
            assertFalse(summaryClearBtn.isEnabled)

            firstPwEd.cancelComposingExternal(recordEvent = true)
            assertEquals("清事件", firstPwCard.clearButtonView().text.toString())
            assertEquals("清事件 (1)", summaryClearBtn.text.toString())
            assertTrue(summaryTv.text.toString().contains("有 1 项事件"))

            // Clicking an unfocused card's clear button must NOT steal focus from the active card
            secondPwEd.setTextProgrammatic("other", recordTextChange = false)
            assertTrue(firstPwEd.isFocused)
            secondPwCard.clearButtonView().performClick()
            assertEquals("", secondPwEd.text.toString())
            assertTrue("Clearing an unfocused card must not steal focus from active card", firstPwEd.isFocused)

            // Summary clear button clears visible scope thoroughly (text + events) without ghost events
            summaryClearBtn.performClick()
            assertFalse(firstPwEd.hasTelemetry())
            assertFalse(summaryClearBtn.isEnabled)
            assertEquals("全部清空", summaryClearBtn.text.toString())

            // Open group picker and verify ZERO EditTexts exist inside it
            bench.openCreateGroupPicker()
            assertTrue(bench.isPickerOpen())
            val pickerRoot = bench.findViewById<View>(R.id.bench_group_picker_root)
            assertNotNull(pickerRoot)
            assertFalse("Group picker must contain zero EditTexts", containsAnyEditText(pickerRoot))

            // Hot-switch Bench + open GroupPicker to English in place without losing state
            bench.render(
                profile = ThemeStyleProfile.defaultLight(),
                tokens = DesignTokens.of(false),
                metrics = phoneMetrics,
                leftInset = 0,
                topInset = 0,
                rightInset = 0,
                bottomInset = 0,
                strings = AppStrings.EN,
            )
            assertTrue("Open GroupPicker must live-update to English", containsTextContaining(pickerRoot, "New Test Group"))
            assertTrue(bench.closePicker())
            assertFalse(bench.isPickerOpen())
            assertTrue("Bench filter bar must live-update to English", containsTextContaining(filterBar, "Password"))
            assertEquals("Clear All", summaryClearBtn.text.toString())
            assertTrue("Bound inspector must live-update to English", inspectorTitleTv.text.toString().contains("No IC"))
            bench.unfocusAndHideKeyboard(clearInspector = true)
            assertTrue("Inspector idle prompt must live-update to English", inspectorTitleTv.text.toString().contains("Tap any field"))
            modalHost.dismissAll()
        }
    }

    @Test
    fun twoFingerPullDownAndTopControlDeckWorkCleanlyWithoutCursorJump() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val store = SessionStore(ConfigRepository(context))
            val metrics = UiMetrics.compute(1080, 2400, xdpi = 420f, ydpi = 420f)
            val demo = DemoStageView(context, onStateChanged = {}, initialMetrics = metrics)
            lateinit var layout: TwoFingerPullLayout
            lateinit var sheet: AppearanceSheetView
            val copiedUrls = mutableListOf<Pair<String, String>>()
            sheet = AppearanceSheetView(
                context = context,
                onDispatch = { store.dispatch(it) },
                onResetDemoField = {},
                onRequestColorPicker = { _, _, _, _ -> },
                onRequestConfirmReset = { _, cb -> cb() },
                onCopyExternalUrl = { label, url -> copiedUrls += label to url },
                onDismissed = { layout.setOverlayBackdropActive(false) },
            )
            var twoFingerSwipeUpUnfocusEnabled = true
            layout = TwoFingerPullLayout(
                context = context,
                contentView = demo,
                overlayView = sheet,
                isDeckOpen = { sheet.isOpen() },
                canStartSwipeUpUnfocus = { twoFingerSwipeUpUnfocusEnabled },
                onPullStart = {
                    layout.setOverlayBackdropActive(true)
                    sheet.beginInteractivePull(StageId.DEMO)
                },
                onPullUpdate = { pullPx -> sheet.updateInteractivePull(pullPx) },
                onPullFinish = { pullPx, vy, cancelled ->
                    val opened = sheet.finishInteractivePull(pullPx, vy, cancelled)
                    layout.setOverlayBackdropActive(opened)
                },
                onTwoFingerSwipeUpUnfocus = {
                    demo.unfocusAndHideKeyboard()
                },
                onDismissDragStart = { sheet.beginInteractiveDismiss() },
                onDismissDragUpdate = { upPx -> sheet.updateInteractiveDismiss(upPx) },
                onDismissDragFinish = { upPx, vy, cancelled ->
                    val closing = sheet.finishInteractiveDismiss(upPx, vy, cancelled)
                    if (closing) layout.setOverlayBackdropActive(false)
                },
                onBackdropDismiss = {
                    layout.setOverlayBackdropActive(false)
                    sheet.dismiss(animate = false, notifyDismissed = false)
                },
            )

            val wSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)

            sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)
            sheet.show(SheetKind.APPEARANCE, animate = false)
            assertTrue(sheet.isOpen())
            assertEquals("Ultra-compact Appearance deck fits in a single detent", 1, sheet.detentCount())
            assertEquals(0, sheet.currentDetentIndex())

            // Verify grabber is anchored at the BOTTOM of the top-floating card
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            val portraitGrabber = sheet.findViewById<View>(R.id.appearance_sheet_grabber)
            val portraitCard = portraitGrabber.parent as View
            val portraitHeightBeforeColorExpand = portraitCard.height
            assertTrue("Top Control Deck card must anchor near top", portraitCard.top < 200)
            assertTrue("Bottom grabber must sit below card vertical midpoint", portraitGrabber.top > portraitCard.height / 2)

            // Verify inline rightward color expansion: mutual exclusion, zero card height change, collapse
            assertNull(sheet.expandedColorRowKey())
            sheet.toggleColorRow(AppearanceSheetView.ColorRowKey.TEXT, animate = false)
            assertEquals(AppearanceSheetView.ColorRowKey.TEXT, sheet.expandedColorRowKey())
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            assertEquals("Inline color expansion must NOT change card height", portraitHeightBeforeColorExpand, portraitCard.height)
            sheet.toggleColorRow(AppearanceSheetView.ColorRowKey.BACKGROUND, animate = false)
            assertEquals("Opening another row must mutually exclude previous row", AppearanceSheetView.ColorRowKey.BACKGROUND, sheet.expandedColorRowKey())
            sheet.toggleColorRow(AppearanceSheetView.ColorRowKey.BACKGROUND, animate = false)
            assertNull("Tapping active row again must collapse color strip", sheet.expandedColorRowKey())

            // Verify tab switching inside unified Top Control Deck (外观 <-> 高级 <-> 关于) & clean Advanced footer
            sheet.findViewById<View>(R.id.deck_btn_options).performClick()
            assertEquals(SheetKind.OPTIONS, sheet.activeKind())
            assertFalse("Advanced tab must not display KeySlate footer", containsTextContaining(sheet, "KeySlate"))

            val aboutTabBtn = sheet.findViewById<View>(R.id.deck_btn_about)
            assertEquals("About tab must be visible on Demo stage", View.VISIBLE, aboutTabBtn.visibility)
            aboutTabBtn.performClick()
            assertEquals(SheetKind.ABOUT, sheet.activeKind())
            assertEquals("about", sheet.activeDeckKey())
            assertTrue("About tab must show app name", containsTextContaining(sheet, AppAboutInfo.APP_NAME))
            assertTrue("About tab must show version v1.0.0", containsTextContaining(sheet, "v1.0.0"))
            assertNotNull("About tab must show author name cleanly without prefix", findTextViewWithExactText(sheet, AppAboutInfo.AUTHOR_NAME))
            assertNotNull("About tab must show MIT license badge", findTextViewWithExactText(sheet, AppAboutInfo.LICENSE_LABEL))
            val githubBtn = sheet.findViewById<View>(R.id.deck_about_github_btn)
            val bilibiliBtn = sheet.findViewById<View>(R.id.deck_about_bilibili_btn)
            assertFalse("GitHub button must stay non-focusable", githubBtn.isFocusable)
            assertFalse("Bilibili button must stay non-focusable", bilibiliBtn.isFocusable)
            githubBtn.performClick()
            bilibiliBtn.performClick()
            assertTrue(githubBtn.performLongClick())
            assertEquals(
                listOf(
                    AppAboutInfo.GITHUB_REPO_LABEL to AppAboutInfo.GITHUB_REPO_URL,
                    AppAboutInfo.BILIBILI_HOME_LABEL to AppAboutInfo.BILIBILI_HOME_URL,
                    AppAboutInfo.GITHUB_REPO_LABEL to AppAboutInfo.GITHUB_REPO_URL,
                ),
                copiedUrls,
            )

            sheet.findViewById<View>(R.id.deck_btn_appearance).performClick()
            assertEquals(SheetKind.APPEARANCE, sheet.activeKind())

            // Verify 3-tab horizontal swipe on card (including dividers and bottom grabber): 外观 <-> 高级 <-> 关于
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            val fontResetView = sheet.findViewById<View>(R.id.appearance_font_reset_btn)
            val row1BottomY = relativeTopToAncestor(fontResetView, layout) + fontResetView.height + metrics.pxF(7f)
            dispatchGesture(layout, 780f, row1BottomY, -420f, 0f)
            assertEquals("Swiping left directly on horizontal divider in Appearance must switch to Advanced", SheetKind.OPTIONS, sheet.activeKind())
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            val grabberMidYAfterOptions = relativeTopToAncestor(portraitGrabber, layout) + portraitGrabber.height * 0.5f
            dispatchGesture(layout, 780f, grabberMidYAfterOptions, -420f, 0f)
            assertEquals("Swiping left on bottom grabber from Advanced must switch to About", SheetKind.ABOUT, sheet.activeKind())
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            val grabberMidYAfterAbout = relativeTopToAncestor(portraitGrabber, layout) + portraitGrabber.height * 0.5f
            dispatchGesture(layout, 260f, grabberMidYAfterAbout, 420f, 0f)
            assertEquals("Swiping right on bottom grabber from About must switch back to Advanced", SheetKind.OPTIONS, sheet.activeKind())
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            val grabberMidY = relativeTopToAncestor(portraitGrabber, layout) + portraitGrabber.height * 0.5f
            dispatchGesture(layout, 260f, grabberMidY, 420f, 0f)
            assertEquals("Swiping right on bottom grabber strip must switch back to Appearance", SheetKind.APPEARANCE, sheet.activeKind())

            // Verify unified Bench three-tab Control Deck ([工具 | 高级 | 关于] + [白板] [浅色]) with inline non-focusable tools
            sheet.showForStage(StageId.BENCH, animate = false)
            assertTrue(sheet.isOpen())
            assertTrue(sheet.isBenchBarMode())
            assertEquals("About tab must also be visible on Bench stage", View.VISIBLE, aboutTabBtn.visibility)
            assertEquals(SheetKind.TOOLS, sheet.activeKind())
            assertEquals("tools", sheet.activeDeckKey())
            assertEquals(1, sheet.detentCount())
            assertNotNull(sheet.findViewById<View>(R.id.deck_btn_demo))
            assertNotNull(sheet.findViewById<View>(R.id.deck_btn_color_mode))
            assertNotNull(sheet.findViewById<View>(R.id.deck_btn_tools))
            assertNotNull(sheet.findViewById<View>(R.id.deck_tool_clip_normal))
            assertNotNull(sheet.findViewById<View>(R.id.deck_tool_clip_sensitive))
            assertNotNull(sheet.findViewById<View>(R.id.deck_tool_rotation))
            assertFalse("Inline clip button must be non-focusable to keep IME open", sheet.findViewById<View>(R.id.deck_tool_clip_normal).isFocusable)
            assertFalse("Inline sensitive clip button must be non-focusable to keep IME open", sheet.findViewById<View>(R.id.deck_tool_clip_sensitive).isFocusable)
            sheet.findViewById<View>(R.id.deck_btn_options).performClick()
            assertEquals(SheetKind.OPTIONS, sheet.activeKind())
            assertEquals("options", sheet.activeDeckKey())
            assertEquals("Demo custom-field reset row must remain hidden on Bench", View.GONE, sheet.findViewById<View>(R.id.advanced_reset_field_row).visibility)
            aboutTabBtn.performClick()
            assertEquals("Bench stage must support switching to About tab", SheetKind.ABOUT, sheet.activeKind())
            assertEquals("about", sheet.activeDeckKey())
            sheet.findViewById<View>(R.id.deck_btn_tools).performClick()
            assertEquals(SheetKind.TOOLS, sheet.activeKind())

            // Switch back to Demo Appearance mode for responsive layout checks
            sheet.show(SheetKind.APPEARANCE, animate = false)

            // Top-bottom phone split-screen (narrow width, landscape aspect) must stay single-column
            val splitMetrics = UiMetrics.compute(1080, 2400, usableWidthPx = 1080, usableHeightPx = 960, xdpi = 420f, ydpi = 420f)
            sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = splitMetrics)
            assertFalse("Narrow split-screen must not crush into 2-column sheet", sheet.isWideTwoColumnLayout())
            assertEquals(1, sheet.detentCount())

            // Wide landscape phone with asymmetric left camera cutout must stay physically centered & ultra-compact
            val landscapeMetrics = UiMetrics.compute(2400, 1080, usableWidthPx = 2280, usableHeightPx = 1000, xdpi = 420f, ydpi = 420f)
            layout.measure(
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            )
            layout.layout(0, 0, 2400, 1080)
            sheet.updateInsets(landscapeMetrics, left = 120, top = 0, right = 0, bottom = 48)
            sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = landscapeMetrics)
            assertTrue("Wide landscape phone should use 2-row wide sheet", sheet.isWideTwoColumnLayout())
            layout.measure(
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            )
            layout.layout(0, 0, 2400, 1080)
            val grabber = sheet.findViewById<View>(R.id.appearance_sheet_grabber)
            val cardView = grabber.parent as View
            val cardCenterX = cardView.left + cardView.width / 2f
            val cardHeightPt = cardView.height / landscapeMetrics.scale
            assertTrue("Landscape Appearance deck must stay ultra-compact (<= 140pt), got ${cardHeightPt}pt", cardHeightPt <= 140f)
            assertTrue("Landscape card center ($cardCenterX) must align with screen center (1200)", kotlin.math.abs(cardCenterX - 1200f) <= 2f)
            assertTrue("Landscape card must stay clear of 120px cutout", cardView.left >= 120)

            // Verify wide landscape About tab compresses cleanly into a single ultra-compact row
            sheet.switchTab(SheetKind.ABOUT, animate = false)
            layout.measure(
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            )
            layout.layout(0, 0, 2400, 1080)
            val aboutLandHeightPt = cardView.height / landscapeMetrics.scale
            assertTrue("Landscape About deck must stay ultra-compact (<= 115pt), got ${aboutLandHeightPt}pt", aboutLandHeightPt <= 115f)
            sheet.switchTab(SheetKind.APPEARANCE, animate = false)

            // Verify 5th peer cursor hide tile toggles cursorHidden cleanly without showing an Appearance tab dot,
            // AND activates & resets cleanly via "恢复默认" just like any other cursor option.
            val hideCursorTile = sheet.findViewById<View>(R.id.appearance_cursor_hide_btn)
            val resetAppearanceBtn = sheet.findViewById<View>(R.id.appearance_reset_btn)
            val appearanceTab = sheet.findViewById<android.view.ViewGroup>(R.id.deck_btn_appearance)
            val appearanceTabDot = appearanceTab.getChildAt(1)
            assertFalse(store.state.effectiveCursorHidden())
            hideCursorTile.performClick()
            sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = landscapeMetrics)
            assertTrue(store.state.effectiveCursorHidden())
            assertEquals("Appearance tab must not show yellow dot when cursor is hidden", View.GONE, appearanceTabDot.visibility)
            assertTrue("Hiding cursor must activate 恢复默认 button", resetAppearanceBtn.isEnabled)
            assertTrue("Hiding cursor must make 恢复默认 clickable", resetAppearanceBtn.isClickable)
            val repoForReset = ConfigRepository(context)
            val savedBeforeHideReset = repoForReset.loadConfig()
            try {
                resetAppearanceBtn.performClick()
                sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = landscapeMetrics)
                assertFalse("恢复默认 must clear hidden cursor state back to default visible cursor", store.state.effectiveCursorHidden())
            } finally {
                repoForReset.saveConfig(savedBeforeHideReset)
                store.dispatch(AppAction.ResetSession)
            }

            // Simulate orientation-mismatch update (portrait metrics arriving while view still holds 2400x1080 landscape bounds)
            sheet.updateInsets(metrics, left = 0, top = 0, right = 0, bottom = 0)
            sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)
            val cardAfterPortraitFlip = (sheet.findViewById<View>(R.id.appearance_sheet_grabber).parent as View)
            val portraitLp = cardAfterPortraitFlip.layoutParams as android.widget.FrameLayout.LayoutParams
            assertTrue("Portrait flip must immediately size card to portrait width (<= 1080), got ${portraitLp.width}", portraitLp.width <= 1080)
            assertTrue("Portrait flip must center card within portrait screen (leftMargin < 100), got ${portraitLp.leftMargin}", portraitLp.leftMargin < 100)

            // Restore portrait layout geometry for remaining assertions
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            sheet.updateInsets(metrics, left = 0, top = 0, right = 0, bottom = 0)

            val tabletMetrics = UiMetrics.compute(1600, 2560, usableWidthPx = 1600, usableHeightPx = 2480, xdpi = 274f, ydpi = 274f)
            sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = tabletMetrics)
            assertTrue("Portrait tablet should use 2-column sheet", sheet.isWideTwoColumnLayout())

            // SessionOverlay + field-level UI takeover must clear only modified field without leaking unrelated overlay
            val repo = ConfigRepository(context)
            val savedConfig = repo.loadConfig()
            val persistedBgBefore = store.state.persistedConfig.lightProfile.backgroundColor
            try {
                store.dispatch(
                    AppAction.ApplyAppearancePatch(
                        systemIsDark = false,
                        fontSizePt = 34f,
                        backgroundColor = 0xFF111214.toInt(),
                        persist = false,
                    ),
                )
                sheet.render(store.state, sysDark = false, canvasBg = 0xFF111214.toInt(), fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)
                val fontValTv = sheet.findViewById<android.widget.TextView>(R.id.appearance_font_value)
                assertEquals("34 pt", fontValTv.text.toString())

                sheet.findViewById<View>(R.id.appearance_font_plus_btn).performClick()
                assertEquals(35f, store.state.effectiveDemoProfile(false).fontSizePt, 1e-4f)
                assertEquals(0xFF111214.toInt(), store.state.effectiveDemoProfile(false).backgroundColor)
                assertEquals(persistedBgBefore, store.state.persistedConfig.lightProfile.backgroundColor)

                // persist=true patch must clear stale overlay on the same field
                store.dispatch(AppAction.ApplyAppearancePatch(systemIsDark = false, fontSizePt = 40f, persist = false))
                store.dispatch(AppAction.ApplyAppearancePatch(systemIsDark = false, fontSizePt = 28f, persist = true))
                assertEquals(28f, store.state.effectiveDemoProfile(false).fontSizePt, 1e-4f)
                assertNull(store.state.overlay.fontSizePt)

                // Verify Advanced Options status-bar & reclaim dependency gating
                store.dispatch(AppAction.SetHideStatusBar(false))
                store.dispatch(AppAction.SetReclaimStatusBarSpace(false))
                sheet.show(SheetKind.OPTIONS, animate = false)
                sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)

                val hideStatusRow = sheet.findViewById<View>(R.id.advanced_hide_status_bar_row)
                val reclaimStatusRow = sheet.findViewById<View>(R.id.advanced_reclaim_status_bar_row)
                assertTrue(hideStatusRow.isEnabled)
                assertFalse("Reclaim row must be disabled when hideStatusBar is off", reclaimStatusRow.isEnabled)
                assertFalse(reclaimStatusRow.isClickable)

                hideStatusRow.performClick()
                sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)
                assertTrue(store.state.effectiveStatusBarHidden())
                assertFalse(store.state.isStatusBarSpaceReclaimed())
                assertTrue("Reclaim row must enable once hideStatusBar is on", reclaimStatusRow.isEnabled)
                assertTrue(reclaimStatusRow.isClickable)

                reclaimStatusRow.performClick()
                sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)
                assertTrue(store.state.isStatusBarSpaceReclaimed())

                // Turning off hideStatusBar disables reclaim row again while preserving preference
                hideStatusRow.performClick()
                sheet.render(store.state, sysDark = false, canvasBg = Color.WHITE, fieldId = InputCatalog.DEFAULT_FIELD_ID, uiMetrics = metrics)
                assertFalse(store.state.effectiveStatusBarHidden())
                assertFalse(store.state.isStatusBarSpaceReclaimed())
                assertTrue(store.state.effectiveReclaimStatusBarSpace())
                assertFalse(reclaimStatusRow.isEnabled)

                // Verify non-focusable 3-option language switcher in Advanced tab (System / 简体中文 / English)
                val langSystemBtn = sheet.findViewById<android.widget.TextView>(R.id.advanced_language_system_btn)
                val langZhBtn = sheet.findViewById<android.widget.TextView>(R.id.advanced_language_zh_btn)
                val langEnBtn = sheet.findViewById<android.widget.TextView>(R.id.advanced_language_en_btn)
                assertNotNull(langSystemBtn)
                assertNotNull(langZhBtn)
                assertNotNull(langEnBtn)
                assertFalse("Language System pill must stay non-focusable", langSystemBtn.isFocusable)
                assertFalse("Language ZH pill must stay non-focusable", langZhBtn.isFocusable)
                assertFalse("Language EN pill must stay non-focusable", langEnBtn.isFocusable)

                langEnBtn.performClick()
                assertEquals(AppLanguage.EN, store.state.effectiveLanguage())
                assertEquals(AppLanguage.EN, store.state.persistedConfig.language)
                sheet.render(
                    store.state,
                    sysDark = false,
                    canvasBg = Color.WHITE,
                    fieldId = InputCatalog.DEFAULT_FIELD_ID,
                    uiMetrics = metrics,
                    strings = AppStrings.EN,
                )
                assertEquals("System", langSystemBtn.text.toString())
                assertEquals("简体中文", langZhBtn.text.toString())
                assertEquals("English", langEnBtn.text.toString())
                assertTrue(containsTextContaining(sheet, "Language"))
                assertTrue(containsTextContaining(sheet, "Style"))

                // Measure English Appearance tab in both portrait and compact landscape
                sheet.switchTab(SheetKind.APPEARANCE, animate = false)
                layout.measure(wSpec, hSpec)
                layout.layout(0, 0, 1080, 2400)
                assertTrue(containsTextContaining(sheet, "Text"))
                assertTrue(containsTextContaining(sheet, "Cursor"))
                assertTrue(containsTextContaining(sheet, "BG"))
                assertTrue(containsTextContaining(sheet, "Round"))

                sheet.updateInsets(landscapeMetrics, left = 120, top = 0, right = 0, bottom = 48)
                sheet.render(
                    store.state,
                    sysDark = false,
                    canvasBg = Color.WHITE,
                    fieldId = InputCatalog.DEFAULT_FIELD_ID,
                    uiMetrics = landscapeMetrics,
                    strings = AppStrings.EN,
                )
                layout.measure(
                    View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                )
                layout.layout(0, 0, 2400, 1080)
                val enLandHeightPt = (sheet.findViewById<View>(R.id.appearance_sheet_grabber).parent as View).height / landscapeMetrics.scale
                assertTrue("English landscape Appearance deck must remain ultra-compact (<= 140pt), got ${enLandHeightPt}pt", enLandHeightPt <= 140f)

                // Restore portrait & Chinese strings before closing out
                langZhBtn.performClick()
                assertEquals(AppLanguage.ZH_CN, store.state.effectiveLanguage())
                sheet.updateInsets(metrics, left = 0, top = 0, right = 0, bottom = 0)
                sheet.render(
                    store.state,
                    sysDark = false,
                    canvasBg = Color.WHITE,
                    fieldId = InputCatalog.DEFAULT_FIELD_ID,
                    uiMetrics = metrics,
                    strings = AppStrings.ZH_CN,
                )
            } finally {
                repo.saveConfig(savedConfig)
                store.dispatch(AppAction.ResetSession)
            }

            sheet.dismiss(animate = false)
            layout.setOverlayBackdropActive(false)
            assertFalse(sheet.isOpen())

            // FieldSpec Android Bundle round-trip verification
            val customSpec = InputCatalog.customSpec(
                inputType = 0x00080090,
                imeOptions = EditorInfo.IME_ACTION_SEND,
                maxLength = 16,
                customActionLabel = "发送",
                customActionId = 77,
                privateImeOptions = "nm",
                clearNoEnterAction = true,
                exactRawEditorInfo = true,
                quirks = setOf(EditorQuirk.EMPTY_ECHO_RAW, EditorQuirk.UPPERCASE_STRIP_SPACE),
            )
            assertEquals(customSpec, FieldSpec.fromBundle(customSpec.toBundle()))

            // Prepare demo editor with text & caret at index 3 to verify ZERO cursor jump
            demo.editor.setTextProgrammatic("Hello World", selectionStart = 3, selectionEnd = 3)
            demo.focusEditor(showKeyboard = false)
            layout.measure(wSpec, hSpec)
            layout.layout(0, 0, 1080, 2400)
            assertEquals(3, demo.editor.selectionStart)

            // Single-finger swipe down/right must NOT open the Top Control Deck
            val swipeDist = maxOf(ViewConfiguration.get(context).scaledTouchSlop * 8f, 360f)
            dispatchGesture(layout, 300f, 500f, swipeDist, 0f)
            assertFalse("Single-finger right swipe must not open Top Control Deck", sheet.isOpen())
            dispatchGesture(layout, 300f, 500f, 0f, swipeDist)
            assertFalse("Single-finger down swipe must not open Top Control Deck", sheet.isOpen())

            // Reset caret to 3, then perform two-finger pull-down directly on the editor
            demo.editor.setSelectionSafe(3, 3)
            dispatchTwoFingerPullDown(layout, 360f, 520f, 560f, 520f, swipeDist)
            assertTrue("Two-finger pull-down must open Top Control Deck", sheet.isOpen())
            assertEquals("Two-finger pull-down must NOT move caret start", 3, demo.editor.selectionStart)
            assertEquals("Two-finger pull-down must NOT move caret end", 3, demo.editor.selectionEnd)

            // Live clearance shift should keep line 1 visible below the opened top card
            val shiftPx = demo.computeClearanceShiftPx(sheet.currentVisibleBottomPx(), bottomInsetPx = 800)
            assertTrue("Clearance shift should move top line below deck card, got $shiftPx", shiftPx > 0f)

            // Tapping backdrop below card must dismiss deck without touching editor caret
            dispatchTap(layout, 540f, 1800f)
            assertFalse("Tapping backdrop must dismiss Top Control Deck", sheet.isOpen())
            assertEquals("Dismissing deck via backdrop must NOT move caret", 3, demo.editor.selectionStart)

            // Two-finger pull-up while open must smoothly dismiss deck without moving editor caret
            dispatchTwoFingerPullDown(layout, 360f, 520f, 560f, 520f, swipeDist)
            assertTrue("Two-finger pull-down must re-open Top Control Deck", sheet.isOpen())
            dispatchTwoFingerPullDown(layout, 360f, 1400f, 560f, 1400f, -swipeDist)
            assertFalse("Two-finger pull-up must dismiss Top Control Deck", sheet.isOpen())
            assertEquals("Two-finger pull-up must NOT move caret", 3, demo.editor.selectionStart)

            // Single-finger pull-up on backdrop must drive follow-finger dismiss cleanly
            dispatchTwoFingerPullDown(layout, 360f, 520f, 560f, 520f, swipeDist)
            assertTrue(sheet.isOpen())
            dispatchGesture(layout, 540f, 1750f, 0f, -swipeDist)
            assertFalse("Single-finger pull-up on backdrop must dismiss Top Control Deck", sheet.isOpen())
            assertEquals("Backdrop pull-up dismiss must NOT move caret", 3, demo.editor.selectionStart)

            // Three-finger touch during pull must yield cleanly without opening
            dispatchThreeFingerAbort(layout, 300f, 500f, 500f, 500f, 700f, 500f, swipeDist)
            assertFalse("Three-finger touch must abort pull-down cleanly", sheet.isOpen())
            assertEquals(3, demo.editor.selectionStart)

            // Two-finger swipe UP while closed must unfocus editor cleanly with 0 caret jump when enabled
            demo.focusEditor(showKeyboard = false)
            demo.editor.setSelectionSafe(3, 3)
            assertTrue(demo.isEditorFocused())
            twoFingerSwipeUpUnfocusEnabled = true
            dispatchTwoFingerPullDown(layout, 360f, 1200f, 560f, 1200f, -swipeDist)
            assertFalse("Two-finger swipe-up while closed must NOT open Top Control Deck", sheet.isOpen())
            assertFalse("Two-finger swipe-up must unfocus Demo editor when enabled", demo.isEditorFocused())
            assertEquals("Two-finger swipe-up unfocus must NOT move caret", 3, demo.editor.selectionStart)

            // When disabled, two-finger swipe UP while closed must leave editor focused
            demo.focusEditor(showKeyboard = false)
            demo.editor.setSelectionSafe(3, 3)
            twoFingerSwipeUpUnfocusEnabled = false
            dispatchTwoFingerPullDown(layout, 360f, 1200f, 560f, 1200f, -swipeDist)
            assertTrue("Two-finger swipe-up must preserve focus when disabled", demo.isEditorFocused())
            assertEquals(3, demo.editor.selectionStart)

            // Three-finger abort during swipe-up must NEVER unfocus even when enabled
            twoFingerSwipeUpUnfocusEnabled = true
            dispatchThreeFingerAbort(layout, 300f, 1200f, 500f, 1200f, 700f, 1200f, -swipeDist)
            assertTrue("Three-finger swipe-up must abort cleanly without unfocusing", demo.isEditorFocused())
            assertEquals(3, demo.editor.selectionStart)

            // Verify two-finger swipe-up unfocus works identically on Bench while keeping inspector bound
            val benchModalHost = ModalHost()
            val benchForGesture = TypeBenchView(
                context = context,
                modalHost = benchModalHost,
                initialCustomGroups = emptyList(),
                onCustomGroupsChanged = {},
                onPickerVisibilityChanged = {},
            )
            benchForGesture.ensureRendered()
            var benchSwipeUnfocusedCount = 0
            val benchPullLayout = TwoFingerPullLayout(
                context = context,
                contentView = benchForGesture,
                overlayView = View(context),
                isDeckOpen = { false },
                canStartPullDown = { !benchForGesture.isPickerOpen() },
                canStartSwipeUpUnfocus = { !benchForGesture.isPickerOpen() },
                onPullStart = {},
                onPullUpdate = {},
                onPullFinish = { _, _, _ -> },
                onTwoFingerSwipeUpUnfocus = {
                    benchSwipeUnfocusedCount++
                    benchForGesture.unfocusAndHideKeyboard(clearInspector = false)
                },
                onBackdropDismiss = {},
            )
            benchPullLayout.measure(wSpec, hSpec)
            benchPullLayout.layout(0, 0, 1080, 2400)
            val benchEd = benchForGesture.stepVisibleField(+1, showIme = false)!!
            assertTrue(benchEd.isFocused)
            dispatchTwoFingerPullDown(benchPullLayout, 360f, 1200f, 560f, 1200f, -swipeDist)
            assertEquals("Two-finger swipe-up on Bench must fire onTwoFingerSwipeUpUnfocus once", 1, benchSwipeUnfocusedCount)
            assertFalse("Two-finger swipe-up on Bench must unfocus active card", benchEd.isFocused)
            assertEquals(benchEd, benchForGesture.getFocusedEditor())
            assertEquals(380L, com.copydeep.keyslate.design.MotionSpec.PAGE_ENTER_MS)
            assertEquals(320L, com.copydeep.keyslate.design.MotionSpec.PAGE_EXIT_MS)
            benchModalHost.dismissAll()

            // Verify studio ColorPickerModal renders cleanly in portrait & compact landscape with zero height jump
            val modalHost = ModalHost()
            var pickedColor = Color.TRANSPARENT
            val portraitPicker = com.copydeep.keyslate.feature.appearance.ColorPickerModal(
                context = context,
                modalHost = modalHost,
                title = "编辑光标颜色",
                initialColor = Color.parseColor("#007AFF"),
                defaultColor = Color.parseColor("#007AFF"),
                tokens = DesignTokens.of(false),
                metrics = metrics,
                onColorPicked = { pickedColor = it },
            )
            val portView = portraitPicker.buildContentView {}
            val portW = metrics.px(356f)
            portView.measure(
                View.MeasureSpec.makeMeasureSpec(portW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val portHBefore = portView.measuredHeight
            portView.layout(0, 0, portW, portHBefore)
            val portBmp = Bitmap.createBitmap(portW, portHBefore, Bitmap.Config.ARGB_8888)
            portView.draw(Canvas(portBmp))
            portBmp.recycle()

            findTextViewWithExactText(portView, "RGB")!!.performClick()
            portView.measure(
                View.MeasureSpec.makeMeasureSpec(portW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            assertEquals("Switching 色谱 <-> RGB must keep identical modal height", portHBefore, portView.measuredHeight)

            val hexField = findFirstEditText(portView)!!
            assertTrue(
                "ColorPickerModal hex EditText must disable landscape extract UI",
                (hexField.imeOptions and EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0,
            )
            // Dragging Hue slider all the way past the right edge must stay at 1.0 (360°, red) and never wrap to 0.0
            val hueSliderView = findViewByContentDesc(portView, "色相")!!
            val rightOvershoot = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, hueSliderView.width + 80f, hueSliderView.height * 0.5f, 0)
            hueSliderView.dispatchTouchEvent(rightOvershoot)
            rightOvershoot.recycle()
            val rightUp = MotionEvent.obtain(0L, 16L, MotionEvent.ACTION_UP, hueSliderView.width + 120f, hueSliderView.height * 0.5f, 0)
            hueSliderView.dispatchTouchEvent(rightUp)
            rightUp.recycle()
            assertEquals("Hue dragged to far right must yield pure red #FF0000", "FF0000", hexField.text.toString())

            hexField.setText("34C759")
            findTextViewWithExactText(portView, "应用")!!.performClick()
            assertEquals(Color.parseColor("#34C759"), pickedColor)

            // Landscape two-column ColorPickerModal must stay compact enough for zero scrolling on 390pt screens
            val landPicker = com.copydeep.keyslate.feature.appearance.ColorPickerModal(
                context = context,
                modalHost = modalHost,
                title = "编辑背景颜色",
                initialColor = Color.parseColor("#FEF9EC"),
                defaultColor = Color.WHITE,
                tokens = DesignTokens.of(true),
                metrics = landscapeMetrics,
                onColorPicked = {},
            )
            val landView = landPicker.buildContentView {}
            val landW = landscapeMetrics.px(536f)
            landView.measure(
                View.MeasureSpec.makeMeasureSpec(landW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val landHeightPt = landView.measuredHeight / landscapeMetrics.scale
            assertTrue("Landscape ColorPickerModal must fit cleanly without scrolling (<= 260pt), got ${landHeightPt}pt", landHeightPt <= 260f)
            landView.layout(0, 0, landW, landView.measuredHeight)
            val landBmp = Bitmap.createBitmap(landW, landView.measuredHeight, Bitmap.Config.ARGB_8888)
            landView.draw(Canvas(landBmp))
            landBmp.recycle()

            // Verify MaxHeightScrollView dynamically updates its height cap when metrics rotate
            val scrollProbe = com.copydeep.keyslate.design.MaxHeightScrollView(context, metrics, maxHeightRatio = 0.8f)
            scrollProbe.addView(
                View(context).apply { minimumHeight = 3000 },
                android.view.ViewGroup.LayoutParams(200, 3000),
            )
            scrollProbe.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(3000, View.MeasureSpec.AT_MOST),
            )
            val portScrollCap = scrollProbe.measuredHeight
            scrollProbe.metrics = landscapeMetrics
            scrollProbe.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(3000, View.MeasureSpec.AT_MOST),
            )
            assertTrue(
                "MaxHeightScrollView must shrink height cap on landscape metrics update (port=$portScrollCap, land=${scrollProbe.measuredHeight})",
                portScrollCap > 1000 && scrollProbe.measuredHeight < portScrollCap,
            )
        }
    }

    @Test
    fun rpcContractDescribePrepareCaseWaitForBudgetAndRotationWorkEndToEnd() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver

        val launchIntent = Intent(context, CanvasActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(HarnessContract.EXTRA_RESET_SESSION, true)
        }
        context.startActivity(launchIntent)

        // 1. describe (self-describing Protocol v1.0 schema)
        val descBundle = resolver.call(HarnessContract.CONTENT_URI, HarnessContract.METHOD_DESCRIBE, null, null)!!
        assertTrue(descBundle.getBoolean(HarnessContract.KEY_OK))
        assertEquals(HarnessContract.PROTOCOL_VERSION, descBundle.getString(HarnessContract.KEY_PROTOCOL_VERSION))
        val descJson = JSONObject(descBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals(HarnessContract.PROTOCOL_VERSION, descJson.getString("protocolVersion"))
        assertTrue(descJson.getJSONArray("quirks").length() >= 6)
        assertTrue(descJson.getJSONArray("eventTypes").length() >= 20)
        assertTrue(descJson.getJSONObject("methods").has(HarnessContract.METHOD_MANAGE_GROUPS))
        assertTrue(descJson.getJSONObject("methods").has(HarnessContract.METHOD_UI_ACTION))

        // 2. wait_for(hostReady=true)
        val waitReady = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_WAIT_FOR,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("hostReady", true).put("expectedStage", "demo").put("timeoutMs", 5000).toString(),
                )
            },
        )!!
        assertTrue(waitReady.getBoolean(HarnessContract.KEY_OK))
        assertTrue(JSONObject(waitReady.getString(HarnessContract.KEY_JSON)!!).getBoolean("matched"))

        // 3. list_fields filtered by quirk
        val listRaw = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_LIST_FIELDS,
            null,
            Bundle().apply { putString("quirk", "raw_strict") },
        )!!
        assertTrue(listRaw.getBoolean(HarnessContract.KEY_OK))
        assertTrue(JSONObject(listRaw.getString(HarnessContract.KEY_JSON)!!).getInt("count") >= 1)

        // 4. Atomic prepare_case with custom raw bitmask + multi-quirks + appearance overlay + long text
        val prepPayload = JSONObject().apply {
            put("stage", "demo")
            put("inputType", "0x00080090")
            put("imeOptions", "0x10000000")
            put("exactRaw", true)
            put("quirks", JSONArray(listOf("empty_echo_raw", "uppercase_strip_space")))
            put("note", "v2-atomic-case")
            put("text", "ab cd")
            put("focus", true)
            put("showIme", false)
            put(
                "appearance",
                JSONObject().apply {
                    put("backgroundColor", "#111214")
                    put("backgroundPattern", "ruled")
                    put("fontSize", 30)
                    put("cursorVisible", false)
                    put("persist", false)
                },
            )
            put(
                "clipboard",
                JSONObject().apply {
                    put("text", "Secret-V2-9527")
                    put("sensitive", true)
                },
            )
        }
        val prepBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_PREPARE_CASE,
            null,
            Bundle().apply { putString(HarnessContract.EXTRA_PAYLOAD, prepPayload.toString()) },
        )!!
        assertTrue(prepBundle.getBoolean(HarnessContract.KEY_OK))
        val prepJson = JSONObject(prepBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("demo", prepJson.getJSONObject("host").getString("stage"))
        assertEquals("ABCD", prepJson.getJSONObject("editor").getString("text"))
        assertEquals("v2-atomic-case", prepJson.getJSONObject("editor").getString("callerNote"))
        assertEquals("ruled", prepJson.getJSONObject("appearance").getString("backgroundPattern"))
        assertEquals(false, prepJson.getJSONObject("appearance").getBoolean("cursorVisible"))
        assertTrue(prepJson.getJSONObject("geometry").getDouble("effectiveScale") > 0.5)
        assertFalse(prepJson.getJSONObject("geometry").isNull("editorBoundsPx"))

        // 4b. Verify hideStatusBar + reclaimStatusBarSpace recalculates usableHeightPx upward
        val hideOnlyRes = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("hideStatusBar", true).put("reclaimStatusBarSpace", false).put("persist", false).toString(),
                )
            },
        )!!
        assertTrue(hideOnlyRes.getBoolean(HarnessContract.KEY_OK))
        val hideOnlyJson = JSONObject(hideOnlyRes.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(hideOnlyJson.getJSONObject("appearance").getBoolean("statusBarHidden"))
        assertFalse(hideOnlyJson.getJSONObject("appearance").getBoolean("statusBarSpaceReclaimed"))
        val heightBeforeReclaim = hideOnlyJson.getJSONObject("geometry").getInt("usableHeightPx")

        val reclaimRes = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("hideStatusBar", true).put("reclaimStatusBarSpace", true).put("persist", false).toString(),
                )
            },
        )!!
        assertTrue(reclaimRes.getBoolean(HarnessContract.KEY_OK))
        val reclaimJson = JSONObject(reclaimRes.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(reclaimJson.getJSONObject("appearance").getBoolean("statusBarSpaceReclaimed"))
        val heightAfterReclaim = reclaimJson.getJSONObject("geometry").getInt("usableHeightPx")
        assertTrue(
            "Reclaiming status bar space must not shrink usableHeightPx ($heightAfterReclaim vs $heightBeforeReclaim)",
            heightAfterReclaim >= heightBeforeReclaim,
        )

        // 5. Validation guards: NaN fontSize & invalid JSON must return structured errors (never crash!)
        val badFont = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply { putFloat("fontSize", Float.NaN) },
        )!!
        assertFalse(badFont.getBoolean(HarnessContract.KEY_OK))
        assertEquals(HarnessContract.ErrorCode.INVALID_ARGUMENT.code, badFont.getString(HarnessContract.KEY_ERROR_CODE))

        val badJson = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_PREPARE_CASE,
            "{broken-json",
            null,
        )!!
        assertFalse(badJson.getBoolean(HarnessContract.KEY_OK))
        assertEquals(HarnessContract.ErrorCode.INVALID_JSON.code, badJson.getString(HarnessContract.KEY_ERROR_CODE))

        // 6. Binder payload budget truncation on 5200+ char long paste sample
        val longPrep = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_PREPARE_CASE,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject()
                        .put("stage", "demo")
                        .put("fieldId", "behavior_long_paste")
                        .put("useSample", true)
                        .put("focus", true)
                        .put("showIme", false)
                        .put("maxTextChars", 128)
                        .toString(),
                )
            },
        )!!
        assertTrue(longPrep.getBoolean(HarnessContract.KEY_OK))
        val longEditor = JSONObject(longPrep.getString(HarnessContract.KEY_JSON)!!).getJSONObject("editor")
        assertTrue(longEditor.getInt("textLength") > 4096)
        assertTrue(longEditor.getBoolean("textTruncated"))
        assertEquals(128, longEditor.getString("text").length)
        assertEquals(64, longEditor.getString("textSha256").length)

        // 7. Event-driven wait_for: fire restart_input from background thread and verify wait_for wakes promptly
        val baselineSeq = longEditor.getLong("latestSeq")
        val triggerThread = Thread {
            Thread.sleep(120L)
            resolver.call(
                HarnessContract.CONTENT_URI,
                HarnessContract.METHOD_HOST_ACTION,
                null,
                Bundle().apply { putString("action", "restart_input") },
            )
        }
        triggerThread.start()
        val waited = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_WAIT_FOR,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject()
                        .put("sinceSeq", baselineSeq)
                        .put("eventTypes", JSONArray(listOf(TelemetryEventType.RESTART_INPUT)))
                        .put("timeoutMs", 3000)
                        .toString(),
                )
            },
        )!!
        triggerThread.join(2000L)
        assertTrue(waited.getBoolean(HarnessContract.KEY_OK))
        val waitJson = JSONObject(waited.getString(HarnessContract.KEY_JSON)!!)
        assertTrue("wait_for should match restart_input", waitJson.getBoolean("matched"))
        assertTrue("wait_for should resolve quickly (<1500ms)", waitJson.getLong("waitedMs") < 1500L)

        // 8. Launch RotationRecreateActivity via host_action and verify overlay host attaches cleanly
        val rotBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_HOST_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject()
                        .put("action", "launch_stage")
                        .put("stage", "rotation_recreate")
                        .put("fieldId", "text_email")
                        .put("timeoutMs", 5000)
                        .toString(),
                )
            },
        )!!
        assertTrue(rotBundle.getBoolean(HarnessContract.KEY_OK))
        val rotJson = JSONObject(rotBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("rotation_recreate", rotJson.getJSONObject("host").getString("stage"))
        assertEquals("text_email", rotJson.getJSONObject("editor").getString("fieldId"))
        instrumentation.runOnMainSync {
            val rotAct = HostRegistry.resolveActiveHost().host as RotationRecreateActivity
            val expectedCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            assertEquals(
                "RotationRecreateActivity must enable edge-to-edge display cutout mode",
                expectedCutoutMode,
                rotAct.window.attributes.layoutInDisplayCutoutMode,
            )
            assertNotNull(rotAct.findViewById<View>(R.id.rotation_recreate_btn))
            val rotPull = rotAct.findViewById<TwoFingerPullLayout>(R.id.keyslate_pull_layout)
            val rotEditor = rotAct.findViewById<ProtocolEditText>(R.id.rotation_stage_editor)
            assertNotNull("RotationRecreateActivity must wrap root in TwoFingerPullLayout", rotPull)
            rotEditor.setTextProgrammatic("HelloWorld", selectionStart = 4, selectionEnd = 4)
            rotEditor.requestFocus()
            assertTrue(rotEditor.isFocused)
            val swipeDist = maxOf(ViewConfiguration.get(rotAct).scaledTouchSlop * 8f, 360f)
            val cx1 = (rotPull.width * 0.35f).coerceAtLeast(120f)
            val cx2 = (rotPull.width * 0.65f).coerceAtLeast(cx1 + 120f)
            val cy = (rotPull.height * 0.6f).coerceAtLeast(400f)
            dispatchTwoFingerPullDown(rotPull, cx1, cy, cx2, cy, -swipeDist)
            assertFalse("Two-finger swipe-up must unfocus RotationRecreateActivity editor", rotEditor.isFocused)
            assertEquals("Two-finger swipe-up must not jump caret on RotationRecreateActivity", 4, rotEditor.selectionStart)
            rotAct.triggerRecreate()
        }
        val recreated = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_WAIT_FOR,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject()
                        .put("hostReady", true)
                        .put("expectedStage", "rotation_recreate")
                        .put("minRecreateCount", 1)
                        .put("timeoutMs", 5000)
                        .toString(),
                )
            },
        )!!
        assertTrue(recreated.getBoolean(HarnessContract.KEY_OK))
        val recreatedJson = JSONObject(recreated.getString(HarnessContract.KEY_JSON)!!)
        assertTrue("Manual triggerRecreate must increment recreateCount >= 1", recreatedJson.getBoolean("matched"))
        assertEquals("text_email", recreatedJson.getJSONObject("editor").getString("fieldId"))

        // Close RotationRecreateActivity back to primary CanvasActivity and reset session cleanly
        resolver.call(HarnessContract.CONTENT_URI, HarnessContract.METHOD_RESET_SESSION, null, null)
        val backToDemo = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_WAIT_FOR,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("expectedStage", "demo").put("timeoutMs", 4000).toString(),
                )
            },
        )!!
        assertTrue(JSONObject(backToDemo.getString(HarnessContract.KEY_JSON)!!).getBoolean("matched"))

        // 9. Returning from Bench to Demo via UI honors "进入白板自动聚焦" (autoFocusOnLaunch)
        fun verifyBenchReturnFocus(autoFocusEnabled: Boolean) {
            resolver.call(
                HarnessContract.CONTENT_URI,
                HarnessContract.METHOD_SET_APPEARANCE,
                null,
                Bundle().apply {
                    putString(
                        HarnessContract.EXTRA_PAYLOAD,
                        JSONObject().put("autoFocusOnLaunch", autoFocusEnabled).put("persist", false).toString(),
                    )
                },
            )
            resolver.call(
                HarnessContract.CONTENT_URI,
                HarnessContract.METHOD_HOST_ACTION,
                null,
                Bundle().apply {
                    putString(
                        HarnessContract.EXTRA_PAYLOAD,
                        JSONObject().put("action", "launch_stage").put("stage", "bench").toString(),
                    )
                },
            )
            resolver.call(
                HarnessContract.CONTENT_URI,
                HarnessContract.METHOD_UI_ACTION,
                null,
                Bundle().apply {
                    putString(
                        HarnessContract.EXTRA_PAYLOAD,
                        JSONObject().put("action", "open_deck").toString(),
                    )
                },
            )
            instrumentation.runOnMainSync {
                val act = HostRegistry.resolveActiveHost().host as CanvasActivity
                act.findViewById<View>(R.id.deck_btn_demo).performClick()
            }
            val settled = resolver.call(
                HarnessContract.CONTENT_URI,
                HarnessContract.METHOD_WAIT_FOR,
                null,
                Bundle().apply {
                    putString(
                        HarnessContract.EXTRA_PAYLOAD,
                        JSONObject().put("expectedStage", "demo").put("timeoutMs", 3000).toString(),
                    )
                },
            )!!
            assertTrue(JSONObject(settled.getString(HarnessContract.KEY_JSON)!!).getBoolean("matched"))
            val stateBundle = resolver.call(HarnessContract.CONTENT_URI, HarnessContract.METHOD_GET_STATE, null, null)!!
            val stateJson = JSONObject(stateBundle.getString(HarnessContract.KEY_JSON)!!)
            assertEquals(
                "Returning from Bench with autoFocusOnLaunch=$autoFocusEnabled must set Demo focus accordingly",
                autoFocusEnabled,
                stateJson.getJSONObject("editor").getBoolean("isFocused"),
            )
        }
        verifyBenchReturnFocus(autoFocusEnabled = true)
        verifyBenchReturnFocus(autoFocusEnabled = false)

        // 10. Dual-slot focus-switch sandbox + icPolicy + triggers + external host edit actions over RPC
        val dualPrep = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_PREPARE_CASE,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().apply {
                        put("stage", "demo")
                        put("fieldId", "text_password")
                        put("text", "pw")
                        put("focus", true)
                        put("showIme", false)
                        put(
                            "secondary",
                            JSONObject().apply {
                                put("fieldId", "text_multiline_default")
                                put("text", "sec")
                                put(
                                    "icPolicy",
                                    JSONObject().put("allowRegex", "^[a-zA-Z ]*$"),
                                )
                            },
                        )
                    }.toString(),
                )
            },
        )!!
        assertTrue(dualPrep.getBoolean(HarnessContract.KEY_OK))
        val dualJson = JSONObject(dualPrep.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(dualJson.getJSONObject("host").getBoolean("dualSlotActive"))
        assertEquals("primary", dualJson.getJSONObject("host").getString("activeSlot"))
        assertEquals(R.id.demo_editor, dualJson.getJSONObject("editor").getInt("viewId"))

        // Switch focus to independent secondary slot (distinct View ID R.id.demo_editor_secondary)
        val focusSec = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_EDIT_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("action", "focus").put("slot", "secondary").put("showIme", false).toString(),
                )
            },
        )!!
        assertTrue(focusSec.getBoolean(HarnessContract.KEY_OK))
        val secJson = JSONObject(focusSec.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("secondary", secJson.getJSONObject("host").getString("activeSlot"))
        assertEquals("secondary", secJson.getJSONObject("editor").getString("slot"))
        assertEquals(R.id.demo_editor_secondary, secJson.getJSONObject("editor").getInt("viewId"))
        assertEquals("sec", secJson.getJSONObject("editor").getString("text"))
        assertTrue(secJson.getJSONObject("editor").getBoolean("isFocused"))

        // External insert_text & delete_range on secondary slot (respecting allowRegex)
        val insOk = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_EDIT_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("action", "insert_text").put("slot", "secondary").put("offset", 3).put("text", " ok").toString(),
                )
            },
        )!!
        assertEquals("sec ok", JSONObject(insOk.getString(HarnessContract.KEY_JSON)!!).getJSONObject("editor").getString("text"))
        val insRejected = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_EDIT_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("action", "insert_text").put("slot", "secondary").put("offset", 6).put("text", "123").toString(),
                )
            },
        )!!
        assertEquals(
            "allowRegex must reject digits on secondary slot",
            "sec ok",
            JSONObject(insRejected.getString(HarnessContract.KEY_JSON)!!).getJSONObject("editor").getString("text"),
        )
        val clearClip = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_HOST_ACTION,
            null,
            Bundle().apply { putString("action", "clear_clipboard") },
        )!!
        assertTrue(clearClip.getBoolean(HarnessContract.KEY_OK))

        // 11. Protocol v1.0: payloadB64 + jsonB64 transport, manage_groups CRUD, list_fields(group=...), ui_action full app control, and host_action(recreate, waitForReady=true)
        val b64ReqPayload = JSONObject()
            .put("action", "create")
            .put("name", "回归组-测试")
            .put("fieldIds", JSONArray(listOf("text_password", "text_email", "action_send_multiline")))
            .put("responseEncoding", "base64")
            .toString()
        val createGrpBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_MANAGE_GROUPS,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD_B64,
                    com.copydeep.keyslate.automation.ParamValidator.encodeBase64Utf8(b64ReqPayload),
                )
            },
        )!!
        assertTrue(createGrpBundle.getBoolean(HarnessContract.KEY_OK))
        val jsonB64 = createGrpBundle.getString(HarnessContract.KEY_JSON_B64)
        assertNotNull("responseEncoding=base64 must return jsonB64", jsonB64)
        val createGrpJson = JSONObject(
            com.copydeep.keyslate.automation.ParamValidator.decodeBase64Utf8(jsonB64!!, "jsonB64"),
        )
        val createdGroupId = createGrpJson.getJSONObject("group").getString("id")
        assertEquals("回归组-测试", createGrpJson.getJSONObject("group").getString("name"))

        // Query list_fields by custom group preserves exact tap order
        val grpFieldsBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_LIST_FIELDS,
            null,
            Bundle().apply { putString("group", createdGroupId) },
        )!!
        val grpFieldsJson = JSONObject(grpFieldsBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals(3, grpFieldsJson.getInt("count"))
        assertEquals("text_password", grpFieldsJson.getJSONArray("fields").getJSONObject(0).getString("id"))
        assertEquals("text_email", grpFieldsJson.getJSONArray("fields").getJSONObject(1).getString("id"))

        // Full UI control via ui_action: deck, tab, inline color row, bench stepping, inspector, picker, modals
        val openDeckB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "open_deck"); putString("tab", "options") },
        )!!
        val openDeckJ = JSONObject(openDeckB.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(openDeckJ.getJSONObject("host").getBoolean("deckOpen"))
        assertEquals("options", openDeckJ.getJSONObject("host").getString("deckTab"))

        val aboutDeckB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "deck_tab"); putString("tab", "about") },
        )!!
        val aboutDeckJ = JSONObject(aboutDeckB.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(aboutDeckJ.getJSONObject("host").getBoolean("deckOpen"))
        assertEquals("about", aboutDeckJ.getJSONObject("host").getString("deckTab"))

        val expandRowB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "expand_color_row"); putString("row", "cursor") },
        )!!
        val expandRowJ = JSONObject(expandRowB.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("cursor", expandRowJ.getJSONObject("host").getString("expandedColorRow"))

        val closeDeckB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "close_deck") },
        )!!
        assertFalse(JSONObject(closeDeckB.getString(HarnessContract.KEY_JSON)!!).getJSONObject("host").getBoolean("deckOpen"))

        // Switch Bench to created custom group and step through fields via ui_action
        resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_HOST_ACTION,
            null,
            Bundle().apply { putString("action", "set_bench_filter"); putString("category", createdGroupId) },
        )
        val step1B = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "bench_step"); putString("direction", "next") },
        )!!
        val step1J = JSONObject(step1B.getString(HarnessContract.KEY_JSON)!!)
        assertEquals(0, step1J.getJSONObject("host").getInt("benchFocusedIndex"))
        assertEquals("text_password", step1J.getJSONObject("editor").getString("fieldId"))

        // 11b. Live language hot-switch via set_appearance + localized list_fields / manage_groups / get_state
        val setEnBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("language", "en").put("persist", false).toString(),
                )
            },
        )!!
        assertTrue(setEnBundle.getBoolean(HarnessContract.KEY_OK))
        val setEnJson = JSONObject(setEnBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("en", setEnJson.getJSONObject("appearance").getString("language"))
        assertEquals("en", setEnJson.getJSONObject("appearance").getString("resolvedLanguage"))
        assertEquals("Text Password", setEnJson.getJSONObject("editor").getString("fieldTitle"))

        val enFieldsBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_LIST_FIELDS,
            null,
            Bundle().apply { putString("category", "password_privacy") },
        )!!
        val enFieldsJson = JSONObject(enFieldsBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("en", enFieldsJson.getString("resolvedLanguage"))
        val enPwField = enFieldsJson.getJSONArray("fields").getJSONObject(0)
        assertEquals("text_password", enPwField.getString("id"))
        assertEquals("Text Password", enPwField.getString("title"))

        val enGroupsBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_MANAGE_GROUPS,
            "list",
            null,
        )!!
        val enGroupsJson = JSONObject(enGroupsBundle.getString(HarnessContract.KEY_JSON)!!)
        val enCats = enGroupsJson.getJSONObject("builtIn").getJSONArray("categories")
        assertEquals("Basic Text", enCats.getJSONObject(0).getString("title"))

        val setZhBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("language", "zh_cn").put("persist", false).toString(),
                )
            },
        )!!
        assertTrue(setZhBundle.getBoolean(HarnessContract.KEY_OK))
        val zhFieldsBundle = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_LIST_FIELDS,
            null,
            Bundle().apply { putString("category", "password_privacy") },
        )!!
        val zhFieldsJson = JSONObject(zhFieldsBundle.getString(HarnessContract.KEY_JSON)!!)
        assertEquals("zh_cn", zhFieldsJson.getString("resolvedLanguage"))
        assertEquals("文本密码", zhFieldsJson.getJSONArray("fields").getJSONObject(0).getString("title"))

        val step2B = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "bench_step"); putString("direction", "next") },
        )!!
        val step2J = JSONObject(step2B.getString(HarnessContract.KEY_JSON)!!)
        assertEquals(1, step2J.getJSONObject("host").getInt("benchFocusedIndex"))
        assertEquals("text_email", step2J.getJSONObject("editor").getString("fieldId"))

        val inspB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_UI_ACTION,
            null,
            Bundle().apply { putString("action", "bench_inspector"); putBoolean("expanded", true) },
        )!!
        assertTrue(JSONObject(inspB.getString(HarnessContract.KEY_JSON)!!).getJSONObject("host").getBoolean("inspectorExpanded"))

        // Clean up created custom group
        val delGrpB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_MANAGE_GROUPS,
            null,
            Bundle().apply { putString("action", "delete"); putString("groupId", createdGroupId) },
        )!!
        assertTrue(delGrpB.getBoolean(HarnessContract.KEY_OK))

        // Verify host_action(recreate, waitForReady=true) & close_rotation over RPC
        resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_HOST_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("action", "launch_stage").put("stage", "rotation_recreate").put("fieldId", "number_plain").toString(),
                )
            },
        )
        val rpcRecreateB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_HOST_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("action", "recreate").put("waitForReady", true).put("timeoutMs", 5000).toString(),
                )
            },
        )!!
        val rpcRecreateJ = JSONObject(rpcRecreateB.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(rpcRecreateJ.getBoolean("matched"))
        assertTrue(rpcRecreateJ.getJSONObject("host").getInt("recreateCount") >= 1)
        assertEquals("number_plain", rpcRecreateJ.getJSONObject("editor").getString("fieldId"))

        val closeRotB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_HOST_ACTION,
            null,
            Bundle().apply {
                putString(
                    HarnessContract.EXTRA_PAYLOAD,
                    JSONObject().put("action", "close_rotation").put("waitForReady", true).put("timeoutMs", 4000).toString(),
                )
            },
        )!!
        assertTrue(closeRotB.getBoolean(HarnessContract.KEY_OK))
        val closeRotJ = JSONObject(closeRotB.getString(HarnessContract.KEY_JSON)!!)
        assertTrue(closeRotJ.getBoolean("matched"))
        assertEquals("bench", closeRotJ.getJSONObject("host").getString("stage"))

        // Verify expanded font size bounds (16..60pt) over set_appearance RPC
        val minFontB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply { putString(HarnessContract.EXTRA_PAYLOAD, JSONObject().put("fontSize", 16).toString()) },
        )!!
        assertTrue(minFontB.getBoolean(HarnessContract.KEY_OK))
        assertEquals(16.0, JSONObject(minFontB.getString(HarnessContract.KEY_JSON)!!).getJSONObject("appearance").getDouble("fontSize"), 1e-4)

        val maxFontB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply { putString(HarnessContract.EXTRA_PAYLOAD, JSONObject().put("fontSize", 60).toString()) },
        )!!
        assertTrue(maxFontB.getBoolean(HarnessContract.KEY_OK))
        assertEquals(60.0, JSONObject(maxFontB.getString(HarnessContract.KEY_JSON)!!).getJSONObject("appearance").getDouble("fontSize"), 1e-4)

        val tooSmallFontB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply { putString(HarnessContract.EXTRA_PAYLOAD, JSONObject().put("fontSize", 15).toString()) },
        )!!
        assertFalse(tooSmallFontB.getBoolean(HarnessContract.KEY_OK))
        assertEquals("INVALID_ARGUMENT", tooSmallFontB.getString(HarnessContract.KEY_ERROR_CODE))

        val tooLargeFontB = resolver.call(
            HarnessContract.CONTENT_URI,
            HarnessContract.METHOD_SET_APPEARANCE,
            null,
            Bundle().apply { putString(HarnessContract.EXTRA_PAYLOAD, JSONObject().put("fontSize", 61).toString()) },
        )!!
        assertFalse(tooLargeFontB.getBoolean(HarnessContract.KEY_OK))
        assertEquals("INVALID_ARGUMENT", tooLargeFontB.getString(HarnessContract.KEY_ERROR_CODE))

        val finalReset = resolver.call(HarnessContract.CONTENT_URI, HarnessContract.METHOD_RESET_SESSION, null, null)!!
        assertTrue(finalReset.getBoolean(HarnessContract.KEY_OK))
        val finalJson = JSONObject(finalReset.getString(HarnessContract.KEY_JSON)!!)
        assertEquals(InputCatalog.DEFAULT_FIELD_ID, finalJson.getJSONObject("editor").getString("fieldId"))
        assertFalse(finalJson.getJSONObject("host").getBoolean("dualSlotActive"))
        assertFalse(finalJson.getJSONObject("appearance").getBoolean("hasSessionOverlay"))
    }

    private fun containsAnyEditText(view: View): Boolean {
        if (view is android.widget.EditText) return true
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsAnyEditText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun dispatchGesture(target: View, startX: Float, startY: Float, dx: Float, dy: Float) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY, 0)
        target.dispatchTouchEvent(down)
        down.recycle()
        val steps = 5
        for (i in 1..steps) {
            val f = i.toFloat() / steps
            val move = MotionEvent.obtain(
                downTime,
                downTime + i * 16L,
                MotionEvent.ACTION_MOVE,
                startX + dx * f,
                startY + dy * f,
                0,
            )
            target.dispatchTouchEvent(move)
            move.recycle()
        }
        val up = MotionEvent.obtain(
            downTime,
            downTime + (steps + 1) * 16L,
            MotionEvent.ACTION_UP,
            startX + dx,
            startY + dy,
            0,
        )
        target.dispatchTouchEvent(up)
        up.recycle()
    }

    private fun dispatchTap(target: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 24L, MotionEvent.ACTION_UP, x, y, 0)
        target.dispatchTouchEvent(down)
        target.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun dispatchTwoFingerPullDown(
        target: View,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        dy: Float,
    ) {
        val t0 = SystemClock.uptimeMillis()
        val p0 = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val p1 = MotionEvent.PointerProperties().apply {
            id = 1
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val c0 = MotionEvent.PointerCoords().apply { x = x0; y = y0; pressure = 1f; size = 1f }
        val c1 = MotionEvent.PointerCoords().apply { x = x1; y = y1; pressure = 1f; size = 1f }

        val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 1, arrayOf(p0), arrayOf(c0), 0, 0, 1f, 1f, 0, 0, 0, 0)
        target.dispatchTouchEvent(down0)
        down0.recycle()

        val down1 = MotionEvent.obtain(
            t0,
            t0 + 12L,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2,
            arrayOf(p0, p1),
            arrayOf(c0, c1),
            0, 0, 1f, 1f, 0, 0, 0, 0,
        )
        target.dispatchTouchEvent(down1)
        down1.recycle()

        val steps = 6
        for (i in 1..steps) {
            val f = i.toFloat() / steps
            c0.y = y0 + dy * f
            c1.y = y1 + dy * f
            val move = MotionEvent.obtain(
                t0,
                t0 + 12L + i * 16L,
                MotionEvent.ACTION_MOVE,
                2,
                arrayOf(p0, p1),
                arrayOf(c0, c1),
                0, 0, 1f, 1f, 0, 0, 0, 0,
            )
            target.dispatchTouchEvent(move)
            move.recycle()
        }

        val up1 = MotionEvent.obtain(
            t0,
            t0 + 12L + (steps + 1) * 16L,
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2,
            arrayOf(p0, p1),
            arrayOf(c0, c1),
            0, 0, 1f, 1f, 0, 0, 0, 0,
        )
        target.dispatchTouchEvent(up1)
        up1.recycle()

        val up0 = MotionEvent.obtain(
            t0,
            t0 + 12L + (steps + 2) * 16L,
            MotionEvent.ACTION_UP,
            1,
            arrayOf(p0),
            arrayOf(c0),
            0, 0, 1f, 1f, 0, 0, 0, 0,
        )
        target.dispatchTouchEvent(up0)
        up0.recycle()
    }

    private fun dispatchThreeFingerAbort(
        target: View,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        dy: Float,
    ) {
        val t0 = SystemClock.uptimeMillis()
        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p2 = MotionEvent.PointerProperties().apply { id = 2; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0 = MotionEvent.PointerCoords().apply { x = x0; y = y0; pressure = 1f; size = 1f }
        val c1 = MotionEvent.PointerCoords().apply { x = x1; y = y1; pressure = 1f; size = 1f }
        val c2 = MotionEvent.PointerCoords().apply { x = x2; y = y2; pressure = 1f; size = 1f }

        MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 1, arrayOf(p0), arrayOf(c0), 0, 0, 1f, 1f, 0, 0, 0, 0).also {
            target.dispatchTouchEvent(it); it.recycle()
        }
        MotionEvent.obtain(
            t0, t0 + 10L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0,
        ).also { target.dispatchTouchEvent(it); it.recycle() }

        c0.y = y0 + dy * 0.4f; c1.y = y1 + dy * 0.4f
        MotionEvent.obtain(
            t0, t0 + 26L, MotionEvent.ACTION_MOVE,
            2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0,
        ).also { target.dispatchTouchEvent(it); it.recycle() }

        c2.y = y2 + dy * 0.4f
        MotionEvent.obtain(
            t0, t0 + 36L, MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            3, arrayOf(p0, p1, p2), arrayOf(c0, c1, c2), 0, 0, 1f, 1f, 0, 0, 0, 0,
        ).also { target.dispatchTouchEvent(it); it.recycle() }

        MotionEvent.obtain(
            t0, t0 + 52L, MotionEvent.ACTION_CANCEL,
            3, arrayOf(p0, p1, p2), arrayOf(c0, c1, c2), 0, 0, 1f, 1f, 0, 0, 0, 0,
        ).also { target.dispatchTouchEvent(it); it.recycle() }
    }

    private fun containsTextContaining(view: View, needle: String): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is android.widget.TextView && view.text?.toString()?.contains(needle) == true) return true
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsTextContaining(view.getChildAt(i), needle)) return true
            }
        }
        return false
    }

    private fun relativeTopToAncestor(view: View, ancestor: View): Float {
        var y = 0f
        var cur: View? = view
        while (cur != null && cur !== ancestor) {
            y += cur.top + cur.translationY
            cur = cur.parent as? View
        }
        return y
    }

    private fun findTextViewWithExactText(view: View, expected: String): android.widget.TextView? {
        if (view is android.widget.TextView && view.text?.toString() == expected) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findTextViewWithExactText(view.getChildAt(i), expected)?.let { return it }
            }
        }
        return null
    }

    private fun findFirstEditText(view: View): android.widget.EditText? {
        if (view is android.widget.EditText) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findFirstEditText(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findViewByContentDesc(view: View, desc: String): View? {
        if (view.contentDescription?.toString() == desc) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findViewByContentDesc(view.getChildAt(i), desc)?.let { return it }
            }
        }
        return null
    }
}

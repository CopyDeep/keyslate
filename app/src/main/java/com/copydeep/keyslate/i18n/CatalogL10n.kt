package com.copydeep.keyslate.i18n

import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory

/**
 * Localized catalog display text for all 84 built-in [FieldSpec] entries,
 * 8 [InputCategory] groups, and 6 composable [EditorQuirk] behaviors.
 *
 * Keeps [FieldSpec] itself pure, immutable, and protocol-stable while providing
 * 100% compile-time / unit-test-verified bilingual copy.
 */
object CatalogL10n {

    data class FieldText(
        val title: String,
        val specLabel: String? = null,
        val description: String,
        val hint: String,
    )

    const val DEFAULT_CUSTOM_TITLE_ZH = "自定义输入类型"
    const val DEFAULT_CUSTOM_TITLE_EN = "Custom Input Type"
    const val DEFAULT_CUSTOM_HINT_ZH = "自定义 EditorInfo 测试…"
    const val DEFAULT_CUSTOM_HINT_EN = "Custom EditorInfo test…"
    const val DEFAULT_CUSTOM_DESC_ZH = "测试接口动态下发的自定义 EditorInfo 配置"
    const val DEFAULT_CUSTOM_DESC_EN = "Custom EditorInfo dynamically injected via test API"

    fun defaultCustomTitle(lang: ResolvedLanguage): String =
        if (lang == ResolvedLanguage.EN) DEFAULT_CUSTOM_TITLE_EN else DEFAULT_CUSTOM_TITLE_ZH

    fun defaultCustomHint(lang: ResolvedLanguage): String =
        if (lang == ResolvedLanguage.EN) DEFAULT_CUSTOM_HINT_EN else DEFAULT_CUSTOM_HINT_ZH

    fun categoryTitle(category: InputCategory, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return category.title
        return when (category) {
            InputCategory.TEXT_BASIC -> "Basic Text"
            InputCategory.TEXT_CAPS -> "Auto-Caps & Conflicts"
            InputCategory.TEXT_SEMANTIC -> "Semantic Variations"
            InputCategory.PASSWORD_PRIVACY -> "Password & Privacy"
            InputCategory.NUMBER_PHONE_TIME -> "Number, Phone & Time"
            InputCategory.IME_ACTIONS -> "Enter Actions (ImeOptions)"
            InputCategory.IME_FLAGS_EDGE -> "Ecosystem & Protocol Edge Cases"
            InputCategory.BEHAVIOR_SANDBOX -> "Editor Behavior Sandbox"
        }
    }

    fun categoryShortTitle(category: InputCategory, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return category.shortTitle
        return when (category) {
            InputCategory.TEXT_BASIC -> "Basic"
            InputCategory.TEXT_CAPS -> "Caps"
            InputCategory.TEXT_SEMANTIC -> "Semantic"
            InputCategory.PASSWORD_PRIVACY -> "Password"
            InputCategory.NUMBER_PHONE_TIME -> "Numeric"
            InputCategory.IME_ACTIONS -> "Actions"
            InputCategory.IME_FLAGS_EDGE -> "Edge"
            InputCategory.BEHAVIOR_SANDBOX -> "Sandbox"
        }
    }

    fun quirkBadge(quirk: EditorQuirk, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return quirk.badge
        return when (quirk) {
            EditorQuirk.RAW_STRICT -> "Strict Raw IC"
            EditorQuirk.EMPTY_ECHO_RAW -> "Empty Echo"
            EditorQuirk.CHAT_CLEAR_RESTART -> "Clear+Restart"
            EditorQuirk.UPPERCASE_STRIP_SPACE -> "Filter Rewrite"
            EditorQuirk.WEBVIEW_EMPTY_COMPOSING -> "WebView Edge"
            EditorQuirk.PASSWORD_REBIND -> "Live Pw Rebind"
        }
    }

    fun quirkSummary(quirk: EditorQuirk, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return quirk.summary
        return when (quirk) {
            EditorQuirk.RAW_STRICT ->
                "Context queries return null; deleteSurrounding/setSelection return false to verify virtual key fallback"
            EditorQuirk.EMPTY_ECHO_RAW ->
                "Simulates Termux empty Editable: getTextBeforeCursor returns \"\" to verify raw backspace and arrows"
            EditorQuirk.CHAT_CLEAR_RESTART ->
                "Synchronously clears text and calls imm.restartInput() on editor action to verify Shift/AutoCaps reset"
            EditorQuirk.UPPERCASE_STRIP_SPACE ->
                "Attaches an InputFilter forcing uppercase and stripping whitespace to test ComposingSpan & selection echo"
            EditorQuirk.WEBVIEW_EMPTY_COMPOSING ->
                "Simulates WebView composing edge behavior: collapses empty composing spans and records selection echoes"
            EditorQuirk.PASSWORD_REBIND ->
                "Toggling visibility switches PASSWORD <-> VISIBLE_PASSWORD (or numeric password) and calls restartInput()"
        }
    }

    fun fieldTitle(spec: FieldSpec, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return spec.title
        enFields[spec.id]?.let { return it.title }
        if (spec.id == InputCatalog.CUSTOM_FIELD_ID && spec.title == DEFAULT_CUSTOM_TITLE_ZH) {
            return DEFAULT_CUSTOM_TITLE_EN
        }
        return spec.title
    }

    fun fieldSpecLabel(spec: FieldSpec, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return spec.specLabel
        return enFields[spec.id]?.specLabel ?: spec.specLabel
    }

    fun fieldDescription(spec: FieldSpec, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return spec.description
        enFields[spec.id]?.let { return it.description }
        if (spec.id == InputCatalog.CUSTOM_FIELD_ID && spec.description == DEFAULT_CUSTOM_DESC_ZH) {
            return DEFAULT_CUSTOM_DESC_EN
        }
        return spec.description
    }

    fun fieldHint(spec: FieldSpec, lang: ResolvedLanguage): String {
        if (lang == ResolvedLanguage.ZH_CN) return spec.hint
        enFields[spec.id]?.let { return it.hint }
        if (spec.id == InputCatalog.CUSTOM_FIELD_ID && spec.hint == DEFAULT_CUSTOM_HINT_ZH) {
            return DEFAULT_CUSTOM_HINT_EN
        }
        return spec.hint
    }

    internal val enFields: Map<String, FieldText> = linkedMapOf(
        // ==================== 1. Basic Text ====================
        InputCatalog.DEFAULT_FIELD_ID to FieldText(
            title = "Plain Multi-Line Text",
            description = "Standard multi-line field and whiteboard default; automatically carries NO_ENTER_ACTION",
            hint = "Type multi-line text…",
        ),
        "text_single_line" to FieldText(
            title = "Plain Single-Line Text",
            description = "Standard single-line text input field",
            hint = "Single-line text…",
        ),
        "text_short_message" to FieldText(
            title = "Short Message / Chat",
            description = "Instant messaging variation; multi-line keeps NO_ENTER_ACTION by default",
            hint = "Type a chat message…",
        ),
        "text_long_message" to FieldText(
            title = "Long Message / Email Body",
            description = "Long-form text and email body editing variation",
            hint = "Type long text or email body…",
        ),
        "text_ime_multiline" to FieldText(
            title = "IME Multi-Line Flag",
            description = "Single-line view declaring IME_MULTI_LINE; verifies the IME does not misclassify it as multi-line",
            hint = "Test TYPE_TEXT_FLAG_IME_MULTI_LINE…",
        ),
        "text_auto_correct" to FieldText(
            title = "Auto-Correct Enabled",
            description = "Explicitly requests automatic spelling correction",
            hint = "Test spell correction (e.g. teh -> the)…",
        ),
        "text_auto_complete" to FieldText(
            title = "In-App Auto-Complete",
            description = "Signals that the host editor provides its own auto-complete dropdown",
            hint = "Test TYPE_TEXT_FLAG_AUTO_COMPLETE…",
        ),
        "text_no_suggestions" to FieldText(
            title = "No Suggestions (Single-Line)",
            description = "Declares TYPE_TEXT_FLAG_NO_SUGGESTIONS (IME handling varies; useful for side-by-side comparison)",
            hint = "Test textNoSuggestions…",
        ),
        "text_no_suggestions_multiline" to FieldText(
            title = "No Suggestions (Multi-Line)",
            description = "Multi-line code or command editing without suggestions",
            hint = "Multi-line text without suggestions…",
        ),
        "text_conversion_suggestions" to FieldText(
            title = "Text Conversion Suggestions (API 33+)",
            description = "Enables CJK text conversion candidate suggestions flag (0x00100000)",
            hint = "Test text conversion suggestions…",
        ),

        // ==================== 2. Auto-Caps & Conflicts ====================
        "text_cap_characters" to FieldText(
            title = "All Caps (Characters)",
            description = "Requests all-uppercase auto-capitalization (license plates / promo codes)",
            hint = "e.g. ABCD-1234",
        ),
        "text_cap_words" to FieldText(
            title = "Capitalize Words",
            description = "Requests capitalizing the first letter of every word (titles / names)",
            hint = "e.g. Hello World",
        ),
        "text_cap_sentences" to FieldText(
            title = "Capitalize Sentences",
            description = "Requests capitalizing the first letter of each new sentence",
            hint = "e.g. First sentence. Second sentence.",
        ),
        "caps_email_conflict" to FieldText(
            title = "Email + Cap Sentences (Conflict)",
            description = "Combines email variation with CAP_SENTENCES to test whether auto-caps is suppressed in email fields",
            hint = "name@example.com",
        ),
        "caps_uri_conflict" to FieldText(
            title = "URL + All Caps (Conflict)",
            description = "Combines URI variation with CAP_CHARACTERS to test whether address bars suppress all-caps",
            hint = "https://example.com",
        ),
        "caps_password_conflict" to FieldText(
            title = "Password + Cap Words (Conflict)",
            description = "Combines hidden password with CAP_WORDS to verify passwords strictly suppress auto-caps",
            hint = "Enter password (no auto-caps)…",
        ),

        // ==================== 3. Semantic Variations ====================
        "text_email" to FieldText(
            title = "Email Address",
            description = "Standard email address variation",
            hint = "name@example.com",
        ),
        "text_web_email" to FieldText(
            title = "Web Form Email",
            description = "Browser <input type=\"email\"> form variation",
            hint = "web-user@example.com",
        ),
        "text_email_subject" to FieldText(
            title = "Email Subject",
            description = "Email subject line variation",
            hint = "Enter email subject…",
        ),
        "text_uri" to FieldText(
            title = "URL / URI",
            description = "Browser address bar and link input variation",
            hint = "https://example.com/path",
        ),
        "text_person_name" to FieldText(
            title = "Person Name",
            description = "Contact or user name variation",
            hint = "Enter name…",
        ),
        "text_postal_address" to FieldText(
            title = "Postal Address",
            description = "Multi-line street and shipping address variation",
            hint = "Enter street or mailing address…",
        ),
        "text_phonetic" to FieldText(
            title = "Phonetic / Pronunciation",
            description = "Phonetic reading or pronunciation variation",
            hint = "Enter phonetic text…",
        ),
        "text_filter" to FieldText(
            title = "List Filter",
            description = "Real-time list filtering variation",
            hint = "Filter keywords…",
        ),
        "edge_filter_no_suggestions" to FieldText(
            title = "Filter + No Suggestions",
            description = "Combines FILTER variation with NO_SUGGESTIONS flag",
            hint = "Filter keywords…",
        ),
        "text_web_edit" to FieldText(
            title = "Web Form Text",
            description = "Simulates browser <input type=\"text\">",
            hint = "Web form input…",
        ),

        // ==================== 4. Password & Privacy ====================
        "text_password" to FieldText(
            title = "Text Password",
            description = "Standard masked password (tap Show to rebind VISIBLE_PASSWORD and restart IME)",
            hint = "Enter password…",
        ),
        "text_web_password" to FieldText(
            title = "Web Password",
            description = "Simulates browser <input type=\"password\"> field",
            hint = "Enter web login password…",
        ),
        "text_visible_password" to FieldText(
            title = "Visible Password",
            description = "Visible password variation (e.g. Wi-Fi password) to verify privacy handling and layout fallback",
            hint = "Enter visible password…",
        ),
        "number_password" to FieldText(
            title = "Numeric Password / PIN",
            description = "Masked numeric PIN (toggling visibility switches NUMBER_VARIATION and restarts IME)",
            hint = "Enter numeric PIN…",
        ),
        "ime_incognito" to FieldText(
            title = "Incognito / No Personalized Learning",
            description = "Standard incognito flag (e.g. private browsing tabs)",
            hint = "Incognito input test…",
        ),

        // ==================== 5. Number, Phone & Time ====================
        "number_plain" to FieldText(
            title = "Plain Number",
            description = "Unsigned integer numeric field",
            hint = "0123456789",
        ),
        "number_signed" to FieldText(
            title = "Signed Number",
            description = "Shares 0x1000 bit with TYPE_TEXT_FLAG_CAP_CHARACTERS; verifies no bit-collision misread",
            hint = "-128",
        ),
        "number_decimal" to FieldText(
            title = "Decimal Number",
            description = "Numeric keypad with decimal point for currency or measurements",
            hint = "3.14159",
        ),
        "number_signed_decimal" to FieldText(
            title = "Signed Decimal",
            description = "Allows both +/- sign and decimal point (e.g. -99.5)",
            hint = "-99.50",
        ),
        "number_force_ascii" to FieldText(
            title = "Number + FORCE_ASCII",
            description = "Numeric class with FORCE_ASCII flag to verify fallback priority and initial numeric layout",
            hint = "123456",
        ),
        "number_dirty_multiline" to FieldText(
            title = "Number + Dirty Multi-Line Bit",
            description = "Non-text class carrying stray MULTI_LINE bit; verifies Enter does not act as text newline",
            hint = "Dirty-bit numeric test…",
        ),
        "phone_number" to FieldText(
            title = "Phone Number",
            description = "Dialer / telephone input class",
            hint = "+1 555-010-2026",
        ),
        "datetime_normal" to FieldText(
            title = "Date & Time",
            description = "Combined date and time input class",
            hint = "2026/12/29 15:00",
        ),
        "datetime_date" to FieldText(
            title = "Date Only",
            description = "Date variation (/ - .)",
            hint = "2026-12-29",
        ),
        "datetime_time" to FieldText(
            title = "Time Only",
            description = "Time variation (: am/pm)",
            hint = "09:30",
        ),

        // ==================== 6. Enter Actions (ImeOptions) ====================
        "action_search" to FieldText(
            title = "Search Action",
            description = "Standard search key; triggers performEditorAction(SEARCH)",
            hint = "Type query and tap Search…",
        ),
        "action_send" to FieldText(
            title = "Send Action (Single-Line)",
            description = "Standard send key; triggers performEditorAction(SEND)",
            hint = "Type message and tap Send…",
        ),
        "action_send_multiline" to FieldText(
            title = "Multi-Line + Send Action",
            specLabel = "multiLine · SEND (NO_ENTER_ACTION cleared)",
            description = "Explicitly clears TextView's auto-added NO_ENTER_ACTION to test inline multi-line Send",
            hint = "Test multi-line inline Send…",
        ),
        "action_multiline_done" to FieldText(
            title = "Multi-Line + Done (Translator Style)",
            specLabel = "multiLine · DONE (NO_ENTER_ACTION cleared)",
            description = "Reproduces multi-line Done fields in translator apps; expects performEditorAction(DONE)",
            hint = "Type and tap Done…",
        ),
        "action_no_enter_action" to FieldText(
            title = "Multi-Line + Force Newline",
            description = "Retains IME_FLAG_NO_ENTER_ACTION to suppress action key and commit newline",
            hint = "Enter should insert a newline…",
        ),
        "action_single_no_enter_action" to FieldText(
            title = "Single-Line + Force Enter",
            description = "Single-line with NO_ENTER_ACTION; suppresses action key and sends virtual KEYCODE_ENTER",
            hint = "Tap Enter to observe KEYCODE_ENTER…",
        ),
        "action_go" to FieldText(
            title = "Go Action",
            description = "Standard Go action key",
            hint = "Tap keyboard Go key…",
        ),
        "action_next" to FieldText(
            title = "Next Action",
            description = "Triggers IME_ACTION_NEXT and moves focus to the next visible field",
            hint = "Tap Next to advance focus…",
        ),
        "action_previous" to FieldText(
            title = "Previous Action",
            description = "Triggers IME_ACTION_PREVIOUS and moves focus to the previous visible field",
            hint = "Tap Previous to move back…",
        ),
        "action_done" to FieldText(
            title = "Done Action",
            description = "Standard Done action key",
            hint = "Tap keyboard Done key…",
        ),
        "action_none" to FieldText(
            title = "No Action (NONE)",
            description = "Explicitly declares no action (single-line should dispatch virtual KEYCODE_ENTER)",
            hint = "Test IME_ACTION_NONE…",
        ),
        "action_navigate_next" to FieldText(
            title = "Implicit Next (NAVIGATE_NEXT)",
            description = "Single-line UNSPECIFIED action carrying forward navigation flag",
            hint = "Observe Enter navigation fallback…",
        ),
        "action_navigate_previous" to FieldText(
            title = "Implicit Previous (NAVIGATE_PREVIOUS)",
            description = "Single-line UNSPECIFIED action carrying backward navigation flag",
            hint = "Observe Enter navigation fallback…",
        ),
        "action_multiline_navigate_next" to FieldText(
            title = "Multi-Line + Navigate Flag (No Fallback)",
            description = "Multi-line with NAVIGATE_NEXT and no NO_ENTER_ACTION; should remain plain newline",
            hint = "Multi-line must not fall back to Next…",
        ),
        "action_none_with_navigate" to FieldText(
            title = "Explicit NONE + Navigate Flag",
            description = "Explicit IME_ACTION_NONE must not be overridden by NAVIGATE_NEXT",
            hint = "Should remain plain Enter…",
        ),
        "action_custom_label" to FieldText(
            title = "Custom Action Label",
            description = "Verifies IME displays EditorInfo.actionLabel (\"提交\") and dispatches actionId=DONE",
            hint = "Check action key shows \"提交\"…",
        ),
        "action_custom_label_xml_style" to FieldText(
            title = "XML-Style Custom Label (actionId=0)",
            description = "actionId is UNSPECIFIED(0) paired with standard ACTION_GO mask",
            hint = "Check label \"翻译\" dispatches GO…",
        ),
        "action_custom_label_long" to FieldText(
            title = "Overlong Custom Action Label",
            description = "Tests text shrinking/ellipsizing and custom actionId=101 callback",
            hint = "Check long label layout & id=101…",
        ),
        "action_custom_label_zero_no_mask" to FieldText(
            title = "Invalid Custom Label (id=0, No Mask)",
            description = "actionId=0 with no standard action mask; should safely fall back to plain Enter",
            hint = "Should not highlight custom action…",
        ),
        "action_custom_label_none_with_done" to FieldText(
            title = "Invalid Custom id=NONE + DONE",
            description = "actionId=NONE is unexecutable; should ignore custom label and fall back to ACTION_DONE",
            hint = "Should show standard Done key…",
        ),
        "action_reserved_code" to FieldText(
            title = "Reserved / Unknown Action Code",
            description = "Non-standard reserved action code 8; should safely fall back to plain Enter",
            hint = "Test unknown action fallback…",
        ),

        // ==================== 7. Ecosystem & Protocol Edge Cases ====================
        "edge_classless_multiline_send" to FieldText(
            title = "Classless Multi-Line + Send (Live Chat)",
            description = "Omits TYPE_CLASS_TEXT while setting MULTI_LINE (matches real livestream comment boxes)",
            hint = "Classless live chat box (0x20000)…",
        ),
        "edge_classless_cap_sentences" to FieldText(
            title = "Classless Cap Sentences",
            specLabel = "raw 0x00004000 (no TYPE_CLASS_TEXT)",
            description = "Omits TYPE_CLASS_TEXT while carrying text-exclusive CAP_SENTENCES flag",
            hint = "Classless capSentences (0x4000)…",
        ),
        "edge_classless_multiline_email" to FieldText(
            title = "Classless Multi-Line Email",
            description = "Multi-line email bitmask omitting TYPE_CLASS_TEXT",
            hint = "Classless multi-line email…",
        ),
        "edge_classless_no_suggestions" to FieldText(
            title = "Isolated Classless NO_SUGGESTIONS",
            specLabel = "raw 0x00080000 (no TYPE_CLASS_TEXT)",
            description = "Sets only NO_SUGGESTIONS without a text class; common in custom or terminal views",
            hint = "Isolated 0x80000 test…",
        ),
        "edge_classless_visible_password" to FieldText(
            title = "Classless Visible Password (Termux)",
            description = "Matches Termux enforce-char-based-input (classless VISIBLE_PASSWORD | NO_SUGGESTIONS)",
            hint = "Termux-style 0x00080090…",
        ),
        "edge_classless_hidden_password" to FieldText(
            title = "Classless Masked Password",
            specLabel = "raw 0x00000080 (no TYPE_CLASS_TEXT)",
            description = "Masked password missing TYPE_CLASS_TEXT (visibility toggle switches 0x80 <-> 0x90)",
            hint = "Classless password test…",
        ),
        "edge_unknown_class" to FieldText(
            title = "Unknown Input Class (0xF)",
            description = "Reserved/future input class mask (class=0xF)",
            hint = "Unknown input class 0xF…",
        ),
        "flag_force_ascii" to FieldText(
            title = "Force ASCII Flag",
            description = "Standard text box with IME_FLAG_FORCE_ASCII",
            hint = "Test IME_FLAG_FORCE_ASCII…",
        ),
        "flag_allow_extract_ui" to FieldText(
            title = "Allow Landscape Extract UI",
            specLabel = "no NO_EXTRACT_UI / NO_FULLSCREEN",
            description = "Permits fullscreen landscape extract editing mode",
            hint = "Test Extract UI in landscape…",
        ),
        "flag_no_accessory" to FieldText(
            title = "No Accessory Action",
            description = "Requests the keyboard not to display extra custom accessory buttons",
            hint = "Test NO_ACCESSORY_ACTION…",
        ),
        "edge_max_length_10" to FieldText(
            title = "Max Length 10 (Truncation Edge)",
            description = "Tests composing-span truncation and backspace at max-length boundary",
            hint = "Up to 10 characters…",
        ),
        "edge_otp_6" to FieldText(
            title = "6-Digit OTP / Verification Code",
            description = "SMS OTP scenario (numeric class + 6-character limit)",
            hint = "Enter 6-digit code…",
        ),
        "edge_private_ime_nm" to FieldText(
            title = "Private IME Options",
            description = "Common private option flag (e.g. \"nm\" to hide voice key)",
            hint = "Test privateImeOptions passthrough…",
        ),
        "edge_type_null" to FieldText(
            title = "Raw Key Mode / TYPE_NULL",
            description = "Terminal/game raw key mode (standard Editable with raw 0x0 bitmask)",
            hint = "TYPE_NULL raw key mode…",
        ),

        // ==================== 8. Editor Behavior Sandbox ====================
        "behavior_raw_terminal_strict" to FieldText(
            title = "Strict Raw Terminal (RAW_STRICT)",
            specLabel = "TYPE_NULL · no context / no setSelection",
            description = "Context reads return null; deleteSurrounding/setSelection return false to verify DEL/DPAD/ENTER fallback",
            hint = "Strict terminal/game raw IC…",
        ),
        "behavior_termux_empty_echo" to FieldText(
            title = "Termux Empty Echo (EMPTY_ECHO)",
            description = "Simulates Termux returning \"\" instead of null on empty Editable; verifies backspace never stalls at [0,0]",
            hint = "Termux empty-echo terminal…",
        ),
        "behavior_chat_clear_restart" to FieldText(
            title = "Chat Send: Clear & Restart IME",
            description = "Synchronously clears text and calls restartInput() on Send to verify Shift/AutoCaps reset",
            hint = "Type a sentence and tap Send…",
        ),
        "behavior_uppercase_filter" to FieldText(
            title = "InputFilter Rewrite (AllCaps + NoSpace)",
            description = "Host mutates input on the fly to test ComposingSpan and selection echo resilience",
            hint = "Type lowercase or spaces…",
        ),
        "behavior_webview_empty_composing" to FieldText(
            title = "WebView Empty Composing Sandbox",
            specLabel = "textWebEditText · EmptySpan sim",
            description = "Simulates WebView collapsing empty composing spans with frequent selection echoes",
            hint = "Test composing, commit, and backspace…",
        ),
        "behavior_emoji_grapheme" to FieldText(
            title = "Emoji Grapheme Stepping & Delete",
            specLabel = "Sample: Family ZWJ + Flag + Skin",
            description = "Tap Sample to fill complex Emoji clusters; test grapheme-aware backspace and spacebar cursor trackpad",
            hint = "Tap Sample above to insert test text…",
        ),
        "behavior_autocaps_sentences" to FieldText(
            title = "AutoCaps Sentence & Domain Regression",
            specLabel = "capSentences · sample preset",
            description = "Tap Sample to load domains/abbreviations/quotes and verify sentence-end auto-caps behavior",
            hint = "Tap Sample to test AutoCaps…",
        ),
        "behavior_long_paste" to FieldText(
            title = "Large Text Chunk Paste & Edit (>5K)",
            specLabel = "multiLine · 5200+ char sample",
            description = "Tests large clipboard chunk commits, batchEdit transactions, and long-text cursor performance",
            hint = "Tap Sample or paste large text…",
        ),
    )
}

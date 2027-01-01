package com.copydeep.keyslate.editor

import android.text.InputFilter
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils

/**
 * InputFilter simulating third-party host rewrites (uppercasing ASCII lowercase letters
 * and stripping whitespace) while preserving [Spanned] / IME composing spans and reporting
 * each rewrite so telemetry can surface it.
 */
class UppercaseStripSpaceFilter(
    private val onRewrite: ((original: String, rewritten: String) -> Unit)? = null,
) : InputFilter {

    override fun filter(
        source: CharSequence,
        start: Int,
        end: Int,
        dest: Spanned?,
        dstart: Int,
        dend: Int,
    ): CharSequence? {
        var changed = false
        val sb = StringBuilder(end - start)
        for (i in start until end) {
            val c = source[i]
            when {
                c == ' ' || c == '\t' -> changed = true
                c in 'a'..'z' -> {
                    sb.append(c.uppercaseChar())
                    changed = true
                }
                else -> sb.append(c)
            }
        }
        if (!changed) return null
        val rewritten = sb.toString()
        onRewrite?.invoke(source.subSequence(start, end).toString(), rewritten)
        return preserveSpansIfNeeded(source, start, end, rewritten)
    }
}

/**
 * Dynamic regex-driven `InputFilter` supporting both full-string allow validation
 * ([allowRegex]) and segment stripping ([rejectRegex]), preserving [Spanned] / composing spans
 * and deferring rewrite telemetry until final acceptance/rejection is known.
 */
class RegexInputFilter(
    private val allowRegex: Regex? = null,
    private val rejectRegex: Regex? = null,
    private val onRewrite: ((reason: String, original: String, rewritten: String) -> Unit)? = null,
) : InputFilter {

    override fun filter(
        source: CharSequence,
        start: Int,
        end: Int,
        dest: Spanned?,
        dstart: Int,
        dend: Int,
    ): CharSequence? {
        val incoming = source.subSequence(start, end).toString()
        var current = incoming
        var strippedByReject = false

        if (rejectRegex != null && current.isNotEmpty() && rejectRegex.containsMatchIn(current)) {
            val stripped = rejectRegex.replace(current, "")
            if (stripped != current) {
                current = stripped
                strippedByReject = true
            }
        }

        if (allowRegex != null) {
            val candidate = if (dest != null) {
                val safeDstart = dstart.coerceIn(0, dest.length)
                val safeDend = dend.coerceIn(safeDstart, dest.length)
                buildString(dest.length - (safeDend - safeDstart) + current.length) {
                    append(dest, 0, safeDstart)
                    append(current)
                    append(dest, safeDend, dest.length)
                }
            } else {
                current
            }
            if (!allowRegex.matches(candidate)) {
                val keepExisting = if (dest != null) {
                    val safeDstart = dstart.coerceIn(0, dest.length)
                    val safeDend = dend.coerceIn(safeDstart, dest.length)
                    dest.subSequence(safeDstart, safeDend).toString()
                } else {
                    ""
                }
                onRewrite?.invoke("allow_regex_reject", incoming, keepExisting)
                return keepExisting
            }
        }

        if (strippedByReject) {
            onRewrite?.invoke("reject_regex", incoming, current)
            return preserveSpansIfNeeded(source, start, end, current)
        }
        return null
    }
}

private fun preserveSpansIfNeeded(
    source: CharSequence,
    start: Int,
    end: Int,
    rewritten: String,
): CharSequence {
    if (source !is Spanned || rewritten.isEmpty()) return rewritten
    val spanned = SpannableString(rewritten)
    val copyEnd = minOf(end, start + rewritten.length)
    TextUtils.copySpansFrom(source, start, copyEnd, Any::class.java, spanned, 0)
    return spanned
}

object TextPreviewFormatter {
    fun preview(raw: String, maxChars: Int = 24): String {
        val escaped = raw.replace("\n", "\\n").replace("\r", "\\r")
        val safeMax = maxChars.coerceAtLeast(0)
        return if (escaped.length > safeMax) {
            com.copydeep.keyslate.protocol.TextTruncation.truncateUtf16Safe(escaped, safeMax) + "…"
        } else {
            escaped
        }
    }
}

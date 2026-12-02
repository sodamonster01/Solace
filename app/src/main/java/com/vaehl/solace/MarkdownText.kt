package com.vaehl.solace

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

/**
 * Lightweight, zero-dependency Markdown -> Compose AnnotatedString renderer.
 * Safe during partial streaming (unclosed markers render literally without crashing).
 */
fun parseSolaceMarkdown(raw: String, accent: Color = SolaceColors.Emerald): AnnotatedString {
    return buildAnnotatedString {
        val lines = raw.lines()
        lines.forEachIndexed { lineIdx, origLine ->
            val trimmed = origLine.trimStart()
            when {
                trimmed.startsWith("### ") || trimmed.startsWith("## ") || trimmed.startsWith("# ") -> {
                    val headingText = trimmed.trimStart('#').trim()
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = accent, fontSize = 14.sp)) {
                        appendInlineMarkdown(headingText)
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val indent = origLine.length - trimmed.length
                    if (indent > 0) append(" ".repeat(indent.coerceAtMost(4)))
                    withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
                        append("• ")
                    }
                    appendInlineMarkdown(trimmed.substring(2))
                }
                else -> {
                    appendInlineMarkdown(origLine)
                }
            }
            if (lineIdx < lines.lastIndex) append('\n')
        }
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(line: String) {
    var i = 0
    val n = line.length
    while (i < n) {
        // Inline `code`
        if (line[i] == '`') {
            val end = line.indexOf('`', i + 1)
            if (end > i + 1) {
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        color = SolaceColors.Cyan,
                        background = Color(0xFF1A2233),
                        fontSize = 12.sp,
                    )
                ) {
                    append(" ${line.substring(i + 1, end)} ")
                }
                i = end + 1
                continue
            }
        }
        // **bold**
        if (i + 1 < n && line[i] == '*' && line[i + 1] == '*') {
            val end = line.indexOf("**", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = SolaceColors.Text)) {
                    append(line.substring(i + 2, end))
                }
                i = end + 2
                continue
            }
        }
        // *italic* (avoid matching standalone bullet or spaces right after *)
        if (line[i] == '*' && i + 1 < n && line[i + 1] != ' ' && line[i + 1] != '*') {
            val end = line.indexOf('*', i + 1)
            if (end > i + 1 && line[end - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(line.substring(i + 1, end))
                }
                i = end + 1
                continue
            }
        }
        append(line[i])
        i++
    }
}

package com.yangyx.adbhelper.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

enum class CodeLanguage(val label: String) {
    PLAIN("TEXT"),
    JSON("JSON"),
    XML("XML")
}

data class SyntaxHighlightPalette(
    val defaultText: Color,
    val punctuation: Color,
    val jsonKey: Color,
    val jsonString: Color,
    val jsonNumber: Color,
    val jsonKeyword: Color,
    val xmlTagName: Color,
    val xmlAttrName: Color,
    val xmlAttrValue: Color,
    val xmlProcessing: Color,
    val comment: Color,
    val searchMatchBg: Color,
    val searchActiveMatchBg: Color,
    val searchActiveMatchFg: Color
) {
    companion object {
        fun light(defaultText: Color): SyntaxHighlightPalette = SyntaxHighlightPalette(
            defaultText = defaultText,
            punctuation = Color(0xFF57606A),
            jsonKey = Color(0xFF0550AE),
            jsonString = Color(0xFF116329),
            jsonNumber = Color(0xFF953800),
            jsonKeyword = Color(0xFF8250DF),
            xmlTagName = Color(0xFF0550AE),
            xmlAttrName = Color(0xFF8250DF),
            xmlAttrValue = Color(0xFF116329),
            xmlProcessing = Color(0xFF953800),
            comment = Color(0xFF6E7781),
            searchMatchBg = Color(0xFFFFE58F),
            searchActiveMatchBg = Color(0xFFFA8C16),
            searchActiveMatchFg = Color(0xFFFFFFFF)
        )

        fun dark(defaultText: Color): SyntaxHighlightPalette = SyntaxHighlightPalette(
            defaultText = defaultText,
            punctuation = Color(0xFF8B949E),
            jsonKey = Color(0xFF79C0FF),
            jsonString = Color(0xFF7EE787),
            jsonNumber = Color(0xFFFFA657),
            jsonKeyword = Color(0xFFD2A8FF),
            xmlTagName = Color(0xFF79C0FF),
            xmlAttrName = Color(0xFFD2A8FF),
            xmlAttrValue = Color(0xFF7EE787),
            xmlProcessing = Color(0xFFFFA657),
            comment = Color(0xFF8B949E),
            searchMatchBg = Color(0xFF614700),
            searchActiveMatchBg = Color(0xFFD48806),
            searchActiveMatchFg = Color(0xFF000000)
        )
    }
}

private const val MAX_FORMAT_LENGTH = 500_000
private const val MAX_HIGHLIGHT_LENGTH = 250_000

fun detectCodeLanguage(fileName: String, content: String): CodeLanguage {
    val ext = fileName.lowercase().substringAfterLast('.', "")
    when (ext) {
        "json" -> return CodeLanguage.JSON
        "xml", "svg" -> return CodeLanguage.XML
    }

    if (content.isBlank()) return CodeLanguage.PLAIN
    val trimmedStart = content.trimStart()
    if (trimmedStart.startsWith("<?xml", ignoreCase = true)) {
        return CodeLanguage.XML
    }

    if (ext.isEmpty() || ext == "txt" || ext == "log" || ext == "conf" || ext == "cfg") {
        val trimmedEnd = content.trimEnd()
        if (trimmedStart.startsWith("{") && trimmedEnd.endsWith("}")) {
            if (trimmedStart.contains(':') && trimmedStart.contains('"')) {
                return CodeLanguage.JSON
            }
        } else if (trimmedStart.startsWith("[") && trimmedEnd.endsWith("]")) {
            val afterBracket = trimmedStart.drop(1).trimStart()
            if (afterBracket.startsWith("{") || afterBracket.startsWith("[") ||
                afterBracket.startsWith("\"") || afterBracket.startsWith("]")
            ) {
                return CodeLanguage.JSON
            }
        } else if (trimmedStart.startsWith("<") && trimmedEnd.endsWith(">") &&
            (trimmedStart.contains("</") || trimmedStart.contains("/>"))
        ) {
            return CodeLanguage.XML
        }
    }
    return CodeLanguage.PLAIN
}

fun formatCodeContent(raw: String, language: CodeLanguage): String {
    if (raw.isEmpty() || raw.length > MAX_FORMAT_LENGTH) return raw
    return when (language) {
        CodeLanguage.JSON -> formatJsonPretty(raw)
        CodeLanguage.XML -> formatXmlPretty(raw)
        CodeLanguage.PLAIN -> raw
    }
}

fun buildHighlightedCodeText(
    text: String,
    language: CodeLanguage,
    palette: SyntaxHighlightPalette,
    searchMatches: List<Int> = emptyList(),
    searchQueryLength: Int = 0,
    activeMatchIndex: Int = 0
): AnnotatedString {
    return buildAnnotatedString {
        append(text)

        if (text.length <= MAX_HIGHLIGHT_LENGTH) {
            when (language) {
                CodeLanguage.JSON -> applyJsonSyntaxSpans(text, palette)
                CodeLanguage.XML -> applyXmlSyntaxSpans(text, palette)
                CodeLanguage.PLAIN -> Unit
            }
        }

        if (searchQueryLength > 0 && searchMatches.isNotEmpty()) {
            for (idx in searchMatches.indices) {
                val start = searchMatches[idx]
                val end = (start + searchQueryLength).coerceAtMost(text.length)
                if (start in 0 until end) {
                    if (idx == activeMatchIndex) {
                        addStyle(
                            SpanStyle(
                                background = palette.searchActiveMatchBg,
                                color = palette.searchActiveMatchFg,
                                fontWeight = FontWeight.Bold
                            ),
                            start,
                            end
                        )
                    } else {
                        addStyle(
                            SpanStyle(background = palette.searchMatchBg),
                            start,
                            end
                        )
                    }
                }
            }
        }
    }
}

fun formatJsonPretty(raw: String, indentSize: Int = 2): String {
    val sb = StringBuilder((raw.length * 1.25).toInt().coerceAtLeast(raw.length))
    var indent = 0
    var inString = false
    var escape = false
    var i = 0

    fun appendIndent(level: Int) {
        repeat(level * indentSize) { sb.append(' ') }
    }

    fun nextNonWhitespace(from: Int): Int {
        var idx = from
        while (idx < raw.length && raw[idx].isWhitespace()) {
            idx++
        }
        return if (idx < raw.length) idx else -1
    }

    while (i < raw.length) {
        val ch = raw[i]
        if (inString) {
            sb.append(ch)
            if (escape) {
                escape = false
            } else if (ch == '\\') {
                escape = true
            } else if (ch == '"') {
                inString = false
            }
            i++
            continue
        }

        when {
            ch == '"' -> {
                inString = true
                sb.append(ch)
            }
            ch == '{' || ch == '[' -> {
                sb.append(ch)
                val nextIdx = nextNonWhitespace(i + 1)
                val expectedClose = if (ch == '{') '}' else ']'
                if (nextIdx != -1 && raw[nextIdx] == expectedClose) {
                    sb.append(expectedClose)
                    i = nextIdx + 1
                    continue
                } else {
                    indent++
                    sb.append('\n')
                    appendIndent(indent)
                }
            }
            ch == '}' || ch == ']' -> {
                indent = (indent - 1).coerceAtLeast(0)
                while (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                    sb.deleteCharAt(sb.length - 1)
                }
                if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') {
                    sb.append('\n')
                }
                appendIndent(indent)
                sb.append(ch)
            }
            ch == ',' -> {
                sb.append(',')
                sb.append('\n')
                appendIndent(indent)
            }
            ch == ':' -> {
                sb.append(": ")
            }
            ch.isWhitespace() -> {
                val prevChar = if (sb.isNotEmpty()) sb[sb.length - 1] else '\u0000'
                val nextIdx = nextNonWhitespace(i + 1)
                val nextChar = if (nextIdx != -1) raw[nextIdx] else '\u0000'
                val isPrevStructural = prevChar == '\u0000' || prevChar == '{' || prevChar == '[' ||
                    prevChar == ',' || prevChar == ':' || prevChar == '\n' || prevChar == ' '
                val isNextStructural = nextChar == '\u0000' || nextChar == '}' || nextChar == ']' ||
                    nextChar == ',' || nextChar == ':'
                if (!isPrevStructural && !isNextStructural) {
                    sb.append(' ')
                }
            }
            else -> {
                sb.append(ch)
            }
        }
        i++
    }
    return sb.toString()
}

private fun AnnotatedString.Builder.applyJsonSyntaxSpans(
    text: String,
    palette: SyntaxHighlightPalette
) {
    val keyStyle = SpanStyle(color = palette.jsonKey, fontWeight = FontWeight.Medium)
    val stringStyle = SpanStyle(color = palette.jsonString)
    val numberStyle = SpanStyle(color = palette.jsonNumber)
    val keywordStyle = SpanStyle(color = palette.jsonKeyword, fontWeight = FontWeight.SemiBold)
    val punctStyle = SpanStyle(color = palette.punctuation)

    var i = 0
    val len = text.length
    while (i < len) {
        val ch = text[i]
        when {
            ch == '"' -> {
                val start = i
                i++
                var escape = false
                while (i < len) {
                    val c = text[i]
                    if (escape) {
                        escape = false
                    } else if (c == '\\') {
                        escape = true
                    } else if (c == '"') {
                        i++
                        break
                    }
                    i++
                }
                val end = i
                var peek = end
                while (peek < len && text[peek].isWhitespace()) {
                    peek++
                }
                val isKey = peek < len && text[peek] == ':'
                addStyle(if (isKey) keyStyle else stringStyle, start, end)
            }
            ch == '{' || ch == '}' || ch == '[' || ch == ']' || ch == ':' || ch == ',' -> {
                addStyle(punctStyle, i, i + 1)
                i++
            }
            ch == '-' || ch in '0'..'9' -> {
                val start = i
                if (ch == '-') {
                    if (i + 1 >= len || text[i + 1] !in '0'..'9') {
                        i++
                        continue
                    }
                    i++
                }
                while (i < len) {
                    val c = text[i]
                    if (c in '0'..'9' || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                        if ((c == '+' || c == '-') && text[i - 1] != 'e' && text[i - 1] != 'E') {
                            break
                        }
                        i++
                    } else {
                        break
                    }
                }
                addStyle(numberStyle, start, i)
            }
            ch == 't' || ch == 'f' || ch == 'n' -> {
                val word = when {
                    text.startsWith("true", i) -> "true"
                    text.startsWith("false", i) -> "false"
                    text.startsWith("null", i) -> "null"
                    else -> null
                }
                if (word != null) {
                    val beforeOk = i == 0 || !isJsonIdentChar(text[i - 1])
                    val afterIdx = i + word.length
                    val afterOk = afterIdx >= len || !isJsonIdentChar(text[afterIdx])
                    if (beforeOk && afterOk) {
                        addStyle(keywordStyle, i, afterIdx)
                        i = afterIdx
                        continue
                    }
                }
                i++
            }
            else -> i++
        }
    }
}

private fun isJsonIdentChar(c: Char): Boolean {
    return c.isLetterOrDigit() || c == '_' || c == '$'
}

private sealed class XmlToken {
    data class Processing(val raw: String) : XmlToken()
    data class Comment(val raw: String) : XmlToken()
    data class CData(val raw: String) : XmlToken()
    data class Doctype(val raw: String) : XmlToken()
    data class StartTag(val raw: String) : XmlToken()
    data class SelfClosingTag(val raw: String) : XmlToken()
    data class EndTag(val raw: String) : XmlToken()
    data class Text(val raw: String) : XmlToken()
}

private fun tokenizeXml(raw: String): List<XmlToken> {
    val tokens = ArrayList<XmlToken>(128)
    val len = raw.length
    var i = 0

    while (i < len) {
        if (raw[i] == '<') {
            when {
                raw.startsWith("<!--", i) -> {
                    val closeIdx = raw.indexOf("-->", i + 4)
                    val end = if (closeIdx >= 0) closeIdx + 3 else len
                    tokens.add(XmlToken.Comment(raw.substring(i, end)))
                    i = end
                }
                raw.startsWith("<![CDATA[", i) -> {
                    val closeIdx = raw.indexOf("]]>", i + 9)
                    val end = if (closeIdx >= 0) closeIdx + 3 else len
                    tokens.add(XmlToken.CData(raw.substring(i, end)))
                    i = end
                }
                raw.startsWith("<?", i) -> {
                    val closeIdx = findTagEndRespectingQuotes(raw, i + 2, isProcessing = true)
                    tokens.add(XmlToken.Processing(raw.substring(i, closeIdx)))
                    i = closeIdx
                }
                raw.startsWith("<!", i) -> {
                    val closeIdx = findTagEndRespectingQuotes(raw, i + 2, isProcessing = false)
                    tokens.add(XmlToken.Doctype(raw.substring(i, closeIdx)))
                    i = closeIdx
                }
                raw.startsWith("</", i) -> {
                    val closeIdx = findTagEndRespectingQuotes(raw, i + 2, isProcessing = false)
                    tokens.add(XmlToken.EndTag(raw.substring(i, closeIdx)))
                    i = closeIdx
                }
                else -> {
                    val closeIdx = findTagEndRespectingQuotes(raw, i + 1, isProcessing = false)
                    val tagStr = raw.substring(i, closeIdx)
                    val trimmed = tagStr.trimEnd()
                    if (trimmed.endsWith("/>")) {
                        tokens.add(XmlToken.SelfClosingTag(tagStr))
                    } else {
                        tokens.add(XmlToken.StartTag(tagStr))
                    }
                    i = closeIdx
                }
            }
        } else {
            val nextTag = raw.indexOf('<', i)
            val end = if (nextTag >= 0) nextTag else len
            tokens.add(XmlToken.Text(raw.substring(i, end)))
            i = end
        }
    }
    return tokens
}

private fun findTagEndRespectingQuotes(raw: String, start: Int, isProcessing: Boolean): Int {
    var i = start
    val len = raw.length
    var quote: Char? = null
    while (i < len) {
        val c = raw[i]
        if (quote != null) {
            if (c == quote) {
                quote = null
            }
            i++
        } else {
            if (c == '"' || c == '\'') {
                quote = c
                i++
            } else if (isProcessing && c == '?' && i + 1 < len && raw[i + 1] == '>') {
                return i + 2
            } else if (!isProcessing && c == '>') {
                return i + 1
            } else {
                i++
            }
        }
    }
    return len
}

private fun normalizeXmlTagWhitespace(tag: String): String {
    if (!tag.contains('\n') && !tag.contains('\r') && !tag.contains('\t') && !tag.contains("  ")) {
        return tag.trim()
    }
    val sb = StringBuilder(tag.length)
    var quote: Char? = null
    var lastWasSpace = false
    for (ch in tag.trim()) {
        if (quote != null) {
            sb.append(ch)
            if (ch == quote) {
                quote = null
            }
            lastWasSpace = false
        } else if (ch == '"' || ch == '\'') {
            quote = ch
            sb.append(ch)
            lastWasSpace = false
        } else if (ch.isWhitespace()) {
            if (!lastWasSpace && sb.isNotEmpty()) {
                val last = sb[sb.length - 1]
                if (last != '<' && last != '=') {
                    sb.append(' ')
                    lastWasSpace = true
                }
            }
        } else {
            if (lastWasSpace && (ch == '>' || ch == '=' || (ch == '/' && sb.length > 1))) {
                sb.deleteCharAt(sb.length - 1)
            }
            sb.append(ch)
            lastWasSpace = false
        }
    }
    return sb.toString()
}

fun formatXmlPretty(raw: String, indentSize: Int = 2): String {
    val tokens = tokenizeXml(raw)
    if (tokens.isEmpty() || tokens.all { it is XmlToken.Text }) {
        return raw
    }

    val sb = StringBuilder((raw.length * 1.15).toInt().coerceAtLeast(raw.length))
    var indent = 0

    fun appendIndent(level: Int) {
        repeat(level * indentSize) { sb.append(' ') }
    }

    var idx = 0
    while (idx < tokens.size) {
        when (val tok = tokens[idx]) {
            is XmlToken.Processing -> {
                appendIndent(indent)
                sb.append(normalizeXmlTagWhitespace(tok.raw)).append('\n')
                idx++
            }
            is XmlToken.Doctype -> {
                appendIndent(indent)
                sb.append(tok.raw.trim()).append('\n')
                idx++
            }
            is XmlToken.Comment -> {
                val trimmed = tok.raw.trim()
                if (!trimmed.contains('\n')) {
                    appendIndent(indent)
                    sb.append(trimmed).append('\n')
                } else {
                    trimmed.lines().forEach { line ->
                        appendIndent(indent)
                        sb.append(line.trim()).append('\n')
                    }
                }
                idx++
            }
            is XmlToken.CData -> {
                appendIndent(indent)
                sb.append(tok.raw.trim()).append('\n')
                idx++
            }
            is XmlToken.SelfClosingTag -> {
                appendIndent(indent)
                sb.append(normalizeXmlTagWhitespace(tok.raw)).append('\n')
                idx++
            }
            is XmlToken.StartTag -> {
                val next1 = tokens.getOrNull(idx + 1)
                val next2 = tokens.getOrNull(idx + 2)
                if (next1 is XmlToken.EndTag) {
                    appendIndent(indent)
                    sb.append(normalizeXmlTagWhitespace(tok.raw))
                    sb.append(normalizeXmlTagWhitespace(next1.raw))
                    sb.append('\n')
                    idx += 2
                } else if (next1 is XmlToken.Text && next2 is XmlToken.EndTag) {
                    val trimmedText = next1.raw.trim()
                    if (trimmedText.isEmpty()) {
                        appendIndent(indent)
                        sb.append(normalizeXmlTagWhitespace(tok.raw))
                        sb.append(normalizeXmlTagWhitespace(next2.raw))
                        sb.append('\n')
                        idx += 3
                    } else if (!trimmedText.contains('\n') && trimmedText.length <= 100) {
                        appendIndent(indent)
                        sb.append(normalizeXmlTagWhitespace(tok.raw))
                        sb.append(trimmedText)
                        sb.append(normalizeXmlTagWhitespace(next2.raw))
                        sb.append('\n')
                        idx += 3
                    } else {
                        appendIndent(indent)
                        sb.append(normalizeXmlTagWhitespace(tok.raw)).append('\n')
                        indent++
                        idx++
                    }
                } else {
                    appendIndent(indent)
                    sb.append(normalizeXmlTagWhitespace(tok.raw)).append('\n')
                    indent++
                    idx++
                }
            }
            is XmlToken.EndTag -> {
                indent = (indent - 1).coerceAtLeast(0)
                appendIndent(indent)
                sb.append(normalizeXmlTagWhitespace(tok.raw)).append('\n')
                idx++
            }
            is XmlToken.Text -> {
                val trimmed = tok.raw.trim()
                if (trimmed.isNotEmpty()) {
                    if (!trimmed.contains('\n')) {
                        appendIndent(indent)
                        sb.append(trimmed).append('\n')
                    } else {
                        trimmed.lines().forEach { line ->
                            val clean = line.trim()
                            if (clean.isNotEmpty()) {
                                appendIndent(indent)
                                sb.append(clean).append('\n')
                            }
                        }
                    }
                }
                idx++
            }
        }
    }

    return sb.toString().trimEnd('\n')
}

private fun AnnotatedString.Builder.applyXmlSyntaxSpans(
    text: String,
    palette: SyntaxHighlightPalette
) {
    val punctStyle = SpanStyle(color = palette.punctuation)
    val tagStyle = SpanStyle(color = palette.xmlTagName, fontWeight = FontWeight.SemiBold)
    val attrNameStyle = SpanStyle(color = palette.xmlAttrName)
    val attrValueStyle = SpanStyle(color = palette.xmlAttrValue)
    val procStyle = SpanStyle(color = palette.xmlProcessing, fontWeight = FontWeight.Medium)
    val commentStyle = SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic)

    val len = text.length
    var i = 0

    while (i < len) {
        if (text[i] != '<') {
            i++
            continue
        }

        when {
            text.startsWith("<!--", i) -> {
                val close = text.indexOf("-->", i + 4)
                val end = if (close >= 0) close + 3 else len
                addStyle(commentStyle, i, end)
                i = end
            }
            text.startsWith("<![CDATA[", i) -> {
                addStyle(punctStyle, i, (i + 9).coerceAtMost(len))
                val close = text.indexOf("]]>", i + 9)
                if (close >= 0) {
                    addStyle(procStyle, i + 9, close)
                    addStyle(punctStyle, close, close + 3)
                    i = close + 3
                } else {
                    addStyle(procStyle, (i + 9).coerceAtMost(len), len)
                    i = len
                }
            }
            text.startsWith("<?", i) -> {
                val end = findTagEndRespectingQuotes(text, i + 2, isProcessing = true)
                addStyle(punctStyle, i, (i + 2).coerceAtMost(end))
                val bodyEnd = if (end >= i + 4 && text.startsWith("?>", end - 2)) end - 2 else end
                highlightXmlTagInterior(text, i + 2, bodyEnd, procStyle, attrNameStyle, attrValueStyle, punctStyle)
                if (bodyEnd < end) {
                    addStyle(punctStyle, bodyEnd, end)
                }
                i = end
            }
            text.startsWith("<!", i) -> {
                val end = findTagEndRespectingQuotes(text, i + 2, isProcessing = false)
                addStyle(procStyle, i, end)
                i = end
            }
            else -> {
                val isClosing = text.startsWith("</", i)
                val openEnd = if (isClosing) (i + 2).coerceAtMost(len) else (i + 1).coerceAtMost(len)
                addStyle(punctStyle, i, openEnd)

                val end = findTagEndRespectingQuotes(text, openEnd, isProcessing = false)
                val closeStart = when {
                    end >= openEnd + 2 && text.startsWith("/>", end - 2) -> end - 2
                    end >= openEnd + 1 && text[end - 1] == '>' -> end - 1
                    else -> end
                }
                highlightXmlTagInterior(text, openEnd, closeStart, tagStyle, attrNameStyle, attrValueStyle, punctStyle)
                if (closeStart < end) {
                    addStyle(punctStyle, closeStart, end)
                }
                i = end
            }
        }
    }
}

private fun AnnotatedString.Builder.highlightXmlTagInterior(
    text: String,
    start: Int,
    end: Int,
    nameStyle: SpanStyle,
    attrNameStyle: SpanStyle,
    attrValueStyle: SpanStyle,
    punctStyle: SpanStyle
) {
    if (start >= end) return
    var i = start
    while (i < end && text[i].isWhitespace()) i++
    val nameStart = i
    while (i < end && !text[i].isWhitespace() && text[i] != '=' && text[i] != '/' && text[i] != '>') {
        i++
    }
    if (i > nameStart) {
        addStyle(nameStyle, nameStart, i)
    }

    while (i < end) {
        val ch = text[i]
        when {
            ch.isWhitespace() -> i++
            ch == '=' -> {
                addStyle(punctStyle, i, i + 1)
                i++
            }
            ch == '"' || ch == '\'' -> {
                val quote = ch
                val valStart = i
                i++
                while (i < end && text[i] != quote) {
                    i++
                }
                if (i < end && text[i] == quote) {
                    i++
                }
                addStyle(attrValueStyle, valStart, i)
            }
            else -> {
                val attrStart = i
                while (i < end && !text[i].isWhitespace() && text[i] != '=' && text[i] != '"' && text[i] != '\'') {
                    i++
                }
                if (i > attrStart) {
                    addStyle(attrNameStyle, attrStart, i)
                }
            }
        }
    }
}

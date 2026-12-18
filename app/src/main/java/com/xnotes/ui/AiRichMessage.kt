package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.ui.icons.XnotesIcons

internal sealed class RichBlock {
    data class Heading(val level: Int, val text: String) : RichBlock()
    data class MathBlock(val latex: String, val isComplete: Boolean = true) : RichBlock()
    data class CodeBlock(val lang: String, val code: String) : RichBlock()
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : RichBlock()
    data object Divider : RichBlock()
    data class Paragraph(val text: String) : RichBlock()
}

/**
 * Renders AI responses with proper Math equations, Markdown Tables, Code blocks,
 * Headings, Lists, Bold/Italic, and Inline Math.
 */
@Composable
fun AiRichMessage(
    raw: String,
    textColor: Color,
    mutedColor: Color,
    accent: Color,
    borderColor: Color,
    isStreaming: Boolean = false,
    onCopyCode: (String) -> Unit,
) {
    val blocks = remember(raw) { parseRichBlocks(raw) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is RichBlock.Heading -> {
                    Text(
                        text = formatInline(block.text, accent),
                        color = textColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = when (block.level) {
                            1 -> 16.sp
                            2 -> 15.sp
                            else -> 14.sp
                        },
                        lineHeight = 21.sp,
                    )
                }

                is RichBlock.MathBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent.copy(alpha = 0.06f))
                            .border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        if (block.isComplete && !isStreaming) {
                            KaTeXMathView(
                                latex = block.latex,
                                textColor = textColor,
                            )
                        } else {
                            Text(
                                text = if (block.isComplete) latexToUnicode(block.latex) else "Formatting equation...",
                                color = if (block.isComplete) textColor else mutedColor,
                                fontFamily = if (block.isComplete) FontFamily.Serif else FontFamily.Default,
                                fontSize = if (block.isComplete) 14.sp else 12.sp,
                                fontStyle = if (block.isComplete) FontStyle.Normal else FontStyle.Italic,
                            )
                        }
                    }
                }

                is RichBlock.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.12f))
                            .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = block.lang.ifBlank { "code" },
                                color = mutedColor,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                            Icon(
                                XnotesIcons.copy,
                                contentDescription = "Copy code",
                                tint = mutedColor,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onCopyCode(block.code) },
                            )
                        }
                        Text(
                            text = block.code,
                            color = textColor,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }

                is RichBlock.TableBlock -> {
                    val colCount = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
                    val colWidths = remember(block) {
                        List(colCount) { c ->
                            val headerLen = block.headers.getOrElse(c) { "" }.length
                            val maxRowLen = block.rows.maxOfOrNull { it.getOrElse(c) { "" }.length } ?: 0
                            val chars = maxOf(headerLen, maxRowLen)
                            (chars * 7 + 28).coerceIn(88, 210).dp
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
                    ) {
                        // Header row
                        Row(
                            modifier = Modifier
                                .background(accent.copy(alpha = 0.14f))
                                .height(IntrinsicSize.Min),
                        ) {
                            for (c in 0 until colCount) {
                                Text(
                                    text = formatInline(block.headers.getOrElse(c) { "" }, accent),
                                    color = textColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier
                                        .width(colWidths[c])
                                        .padding(horizontal = 9.dp, vertical = 7.dp),
                                )
                            }
                        }
                        // Data rows
                        block.rows.forEachIndexed { idx, row ->
                            Spacer(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(borderColor.copy(alpha = 0.6f)),
                            )
                            Row(
                                modifier = Modifier
                                    .background(if (idx % 2 == 1) borderColor.copy(alpha = 0.12f) else Color.Transparent)
                                    .height(IntrinsicSize.Min),
                            ) {
                                for (c in 0 until colCount) {
                                    Text(
                                        text = formatInline(row.getOrElse(c) { "" }, accent),
                                        color = textColor,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        modifier = Modifier
                                            .width(colWidths[c])
                                            .padding(horizontal = 9.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                is RichBlock.Divider -> {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(borderColor),
                    )
                }

                is RichBlock.Paragraph -> {
                    Text(
                        text = formatInline(block.text, accent),
                        color = textColor,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }
    }
}

internal fun parseRichBlocks(raw: String): List<RichBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val out = ArrayList<RichBlock>()
    val para = StringBuilder()

    fun flushPara() {
        val s = para.toString().trim()
        if (s.isNotEmpty()) out.add(RichBlock.Paragraph(s))
        para.setLength(0)
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Fenced code block
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[i])
                i++
            }
            out.add(RichBlock.CodeBlock(lang, code.toString()))
            i++
            continue
        }

        // Display math block $$ ... $$ or \[ ... \]
        if (trimmed.startsWith("$$") || trimmed.startsWith("\\[")) {
            flushPara()
            val closeTok = if (trimmed.startsWith("$$")) "$$" else "\\]"
            val openTok = if (trimmed.startsWith("$$")) "$$" else "\\["
            val rest = trimmed.removePrefix(openTok)
            if (rest.endsWith(closeTok) && rest.length >= closeTok.length) {
                out.add(RichBlock.MathBlock(rest.removeSuffix(closeTok).trim()))
                i++
                continue
            }
            val math = StringBuilder(rest)
            var closed = false
            i++
            while (i < lines.size) {
                val cur = lines[i]
                val idx = cur.indexOf(closeTok)
                if (idx >= 0) {
                    if (math.isNotEmpty()) math.append('\n')
                    math.append(cur.substring(0, idx))
                    closed = true
                    i++
                    break
                } else {
                    if (math.isNotEmpty()) math.append('\n')
                    math.append(cur)
                    i++
                }
            }
            out.add(RichBlock.MathBlock(math.toString().trim(), isComplete = closed))
            continue
        }

        // Markdown table
        if (trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            flushPara()
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = ArrayList<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            out.add(RichBlock.TableBlock(headers, rows))
            continue
        }

        // Horizontal rule --- or ***
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            flushPara()
            out.add(RichBlock.Divider)
            i++
            continue
        }

        // Heading
        if (trimmed.startsWith("### ") || trimmed.startsWith("## ") || trimmed.startsWith("# ")) {
            flushPara()
            val level = trimmed.takeWhile { it == '#' }.length
            out.add(RichBlock.Heading(level, trimmed.drop(level).trim()))
            i++
            continue
        }

        // Blank line splits paragraphs
        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }

        if (para.isNotEmpty()) para.append('\n')
        para.append(line)
        i++
    }
    flushPara()
    return out
}

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    if (!t.contains("|") || !t.contains("-")) return false
    val inner = t.trim('|').replace(" ", "")
    return inner.isNotEmpty() && inner.all { it == '-' || it == ':' || it == '|' }
}

/**
 * Splits a Markdown table row on unescaped `|` while ignoring `|` inside inline math (`$...$`, `\(...\)`)
 * or inline code (`` `...` ``), so expressions like `$\ln|x|$` never break table columns.
 */
private fun splitTableRow(line: String): List<String> {
    val s = line.trim().removePrefix("|").removeSuffix("|")
    val cells = ArrayList<String>()
    val cur = StringBuilder()
    var inDollar = false
    var inCode = false
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch == '\\' && i + 1 < s.length && s[i + 1] == '|') {
            cur.append('|')
            i += 2
            continue
        }
        if (ch == '`' && !inDollar) {
            inCode = !inCode
            cur.append(ch)
            i++
            continue
        }
        if (ch == '$' && !inCode) {
            inDollar = !inDollar
            cur.append(ch)
            i++
            continue
        }
        if (ch == '|' && !inDollar && !inCode) {
            cells.add(cur.toString().trim())
            cur.setLength(0)
            i++
            continue
        }
        cur.append(ch)
        i++
    }
    cells.add(cur.toString().trim())
    return cells
}

private fun formatInline(text: String, accent: Color): AnnotatedString = buildAnnotatedString {
    // Convert inline \( ... \) to $ ... $ first
    val normalized = text
        .replace("\\(", "$")
        .replace("\\)", "$")

    var i = 0
    while (i < normalized.length) {
        // Bold **...** (recursively formats inline math inside bold!)
        if (normalized.startsWith("**", i)) {
            val end = normalized.indexOf("**", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(formatInline(normalized.substring(i + 2, end), accent))
                pop()
                i = end + 2
                continue
            }
        }
        // Inline code `...`
        if (normalized[i] == '`') {
            val end = normalized.indexOf('`', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = accent))
                append(normalized.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }
        // Inline math $...$
        if (normalized[i] == '$') {
            val end = normalized.indexOf('$', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, color = accent))
                append(latexToUnicode(normalized.substring(i + 1, end)))
                pop()
                i = end + 1
                continue
            }
        }
        append(normalized[i])
        i++
    }
}

/** Converts common LaTeX math expressions into clean readable Unicode math notation. */
fun latexToUnicode(src: String): String {
    var s = src.trim()

    // Unwrap \boxed{...} and strip display/style directives
    repeat(3) {
        val idx = s.indexOf("\\boxed{")
        if (idx >= 0) {
            var depth = 0
            var end = -1
            for (k in (idx + 6) until s.length) {
                if (s[k] == '{') depth++
                else if (s[k] == '}') {
                    depth--
                    if (depth == 0) {
                        end = k
                        break
                    }
                }
            }
            if (end > idx + 6) {
                s = s.substring(0, idx) + s.substring(idx + 7, end) + s.substring(end + 1)
            }
        }
    }
    s = s.replace("\\displaystyle", "")
        .replace("\\textstyle", "")
        .replace("\\scriptstyle", "")
        .replace("\\begin{cases}", "\n{\n  ")
        .replace("\\end{cases}", "\n}")
        .replace("\\begin{aligned}", "")
        .replace("\\end{aligned}", "")
        .replace("\\begin{align*}", "")
        .replace("\\end{align*}", "")
        .replace("\\begin{align}", "")
        .replace("\\end{align}", "")

    // Line breaks \\[6pt] or \\ -> newline
    s = Regex("""\\\\(?:\[[^\]]*\])?""").replace(s, "\n  ")
    // Alignment ampersands & -> spacing
    s = s.replace("&", "   ")

    // Spacing commands
    s = s.replace("\\,", " ")
        .replace("\\;", " ")
        .replace("\\:", " ")
        .replace("\\!", "")
        .replace("\\quad", "  ")
        .replace("\\qquad", "    ")

    // Fractions: \frac{a}{b} or \dfrac{a}{b} -> (a)/(b)
    val fracRegex = Regex("""\\[dt]?frac\{([^{}]+)\}\{([^{}]+)\}""")
    repeat(3) {
        s = fracRegex.replace(s) { m -> "(${m.groupValues[1].trim()}) / (${m.groupValues[2].trim()})" }
    }
    // Square root: \sqrt{x} -> √(x)
    s = Regex("""\\sqrt\{([^{}]+)\}""").replace(s) { m -> "√(${m.groupValues[1].trim()})" }
    // Text/font wrappers
    s = Regex("""\\(?:text|mathrm|mathbf|mathit|operatorname)\{([^{}]+)\}""").replace(s) { m -> m.groupValues[1] }

    val replacements = listOf(
        "\\left" to "", "\\right" to "",
        "\\ln" to "ln", "\\log" to "log", "\\sin" to "sin", "\\cos" to "cos",
        "\\tan" to "tan", "\\cot" to "cot", "\\sec" to "sec", "\\csc" to "csc",
        "\\exp" to "exp", "\\lim" to "lim", "\\max" to "max", "\\min" to "min",
        "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\delta" to "δ",
        "\\epsilon" to "ε", "\\varepsilon" to "ε", "\\zeta" to "ζ", "\\eta" to "η",
        "\\theta" to "θ", "\\lambda" to "λ", "\\mu" to "μ", "\\nu" to "ν",
        "\\xi" to "ξ", "\\pi" to "π", "\\rho" to "ρ", "\\sigma" to "σ",
        "\\tau" to "τ", "\\phi" to "φ", "\\varphi" to "φ", "\\chi" to "χ",
        "\\psi" to "ψ", "\\omega" to "ω",
        "\\Gamma" to "Γ", "\\Delta" to "Δ", "\\Theta" to "Θ", "\\Lambda" to "Λ",
        "\\Pi" to "Π", "\\Sigma" to "Σ", "\\Phi" to "Φ", "\\Psi" to "Ψ", "\\Omega" to "Ω",
        "\\times" to "×", "\\cdot" to "·", "\\div" to "÷", "\\pm" to "±", "\\mp" to "∓",
        "\\leq" to "≤", "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥",
        "\\neq" to "≠", "\\ne" to "≠", "\\approx" to "≈", "\\equiv" to "≡", "\\propto" to "∝",
        "\\infty" to "∞", "\\partial" to "∂", "\\nabla" to "∇",
        "\\int" to "∫", "\\sum" to "∑", "\\prod" to "∏", "\\sqrt" to "√",
        "\\rightarrow" to "→", "\\to" to "→", "\\leftarrow" to "←", "\\leftrightarrow" to "↔",
        "\\Rightarrow" to "⇒", "\\Leftarrow" to "⇐", "\\Leftrightarrow" to "⇔",
        "\\in" to "∈", "\\notin" to "∉", "\\subset" to "⊂", "\\subseteq" to "⊆",
        "\\cup" to "∪", "\\cap" to "∩", "\\forall" to "∀", "\\exists" to "∃",
        "\\therefore" to "∴", "\\because" to "∵", "\\degree" to "°", "^\\circ" to "°",
    )
    for ((k, v) in replacements) {
        s = s.replace(k, v)
    }

    // Superscripts & subscripts (trim spaces inside braces like ^{ n+1 })
    val supMap = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', 'n' to 'ⁿ', 'i' to 'ⁱ', ' ' to ' ',
    )
    val subMap = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', ' ' to ' ',
    )
    s = Regex("""\^\{\s*([0-9+\-ni\s]+)\s*\}""").replace(s) { m ->
        m.groupValues[1].trim().map { supMap[it] ?: it }.joinToString("")
    }
    s = Regex("""\^([0-9n])""").replace(s) { m -> m.groupValues[1].map { supMap[it] ?: it }.joinToString("") }
    s = Regex("""_\{\s*([0-9+\-\s]+)\s*\}""").replace(s) { m ->
        m.groupValues[1].trim().map { subMap[it] ?: it }.joinToString("")
    }
    s = Regex("""_([0-9])""").replace(s) { m -> m.groupValues[1].map { subMap[it] ?: it }.joinToString("") }

    return s.replace(Regex(" {3,}"), "  ").trim()
}

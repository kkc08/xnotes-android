package com.xnotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRichMessageTest {

    @Test
    fun blockMath_dollarAndBracketDelimiters_parsedAsCompleteMathBlocks() {
        val raw = """
            Here is a fraction:
            $$
            \frac{a+b}{c}
            $$
            And an integral:
            \[
            \int_0^\infty e^{-x^2} dx = \frac{\sqrt{\pi}}{2}
            \]
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        val mathBlocks = blocks.filterIsInstance<RichBlock.MathBlock>()
        assertEquals(2, mathBlocks.size)
        assertTrue(mathBlocks[0].isComplete)
        assertEquals("""\frac{a+b}{c}""", mathBlocks[0].latex)
        assertTrue(mathBlocks[1].isComplete)
        assertTrue(mathBlocks[1].latex.contains("""\int_0^\infty"""))
    }

    @Test
    fun incompleteMathDuringStreaming_markedIncompleteWithoutCrashing() {
        val partial = "Step 1:\n$$\n\\begin{pmatrix} 1 & 2 \\\\ 3 & 4"
        val blocks = parseRichBlocks(partial)
        val math = blocks.filterIsInstance<RichBlock.MathBlock>().single()
        assertFalse(math.isComplete)
    }

    @Test
    fun codeBlockWithDollarSigns_notParsedAsMath() {
        val raw = """
            ```bash
            echo ${'$'}HOME
            echo ${'$'}${'$'}
            ```
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        assertEquals(0, blocks.filterIsInstance<RichBlock.MathBlock>().size)
        val code = blocks.filterIsInstance<RichBlock.CodeBlock>().single()
        assertEquals("bash", code.lang)
        assertTrue(code.code.contains("${'$'}HOME"))
    }

    @Test
    fun markdownTableWithEquations_parsedAsTableBlock() {
        val raw = """
            | Formula | Meaning |
            | --- | --- |
            | ${'$'}E = mc^2${'$'} | Mass-energy |
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        val table = blocks.filterIsInstance<RichBlock.TableBlock>().single()
        assertEquals(listOf("Formula", "Meaning"), table.headers)
        assertEquals(1, table.rows.size)
    }

    @Test
    fun markdownTableWithPipesInsideMath_doesNotSplitColumns() {
        val raw = """
            | Case | Result |
            | --- | --- |
            | ${'$'}n = -1${'$'} | ${'$'}\ln|x| + C${'$'} |
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        val table = blocks.filterIsInstance<RichBlock.TableBlock>().single()
        assertEquals(2, table.headers.size)
        assertEquals(2, table.rows[0].size)
        assertEquals("""${'$'}\ln|x| + C${'$'}""", table.rows[0][1])
    }

    @Test
    fun ordinaryTextWithoutEquations_parsedAsParagraph() {
        val blocks = parseRichBlocks("Hello, this is a normal note without math.")
        val para = blocks.filterIsInstance<RichBlock.Paragraph>().single()
        assertEquals("Hello, this is a normal note without math.", para.text)
    }
}

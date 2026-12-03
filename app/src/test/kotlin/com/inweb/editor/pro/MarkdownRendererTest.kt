package com.inweb.editor.pro

import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownRendererTest {
    @Test
    fun rendersCommonMarkdownBlocks() {
        val html = MarkdownRenderer.document("# Title\n\n**Bold** and *italic*\n\n- one\n- two", markdown = true, dark = false)
        assertTrue(html.contains("<h1>Title</h1>"))
        assertTrue(html.contains("<strong>Bold</strong>"))
        assertTrue(html.contains("<em>italic</em>"))
        assertTrue(html.contains("<ul><li>one</li><li>two</li></ul>"))
    }

    @Test
    fun escapesRawHtmlInMarkdown() {
        val html = MarkdownRenderer.document("<script>alert(1)</script>", markdown = true, dark = false)
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(!html.contains("<script>"))
    }

    @Test
    fun plainTextPreviewPreservesLineBreaksAndEscapesMarkup() {
        val html = MarkdownRenderer.document("<tag>\nsecond line", markdown = false, dark = true)
        assertTrue(html.contains("<pre class=\"plain\">&lt;tag&gt;\nsecond line</pre>"))
    }
}

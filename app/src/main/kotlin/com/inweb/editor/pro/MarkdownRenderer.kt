package com.inweb.editor.pro

/** Small, offline Markdown renderer for the editor preview. Raw HTML is always escaped. */
object MarkdownRenderer {
    fun document(source: String, markdown: Boolean, dark: Boolean): String {
        val background = if (dark) "#111a28" else "#ffffff"
        val foreground = if (dark) "#e8eef7" else "#172337"
        val muted = if (dark) "#9aabc1" else "#5b6c81"
        val accent = if (dark) "#64dfc1" else "#087e6c"
        val codeBackground = if (dark) "#0b1220" else "#eef3f8"
        val body = if (markdown) renderBlocks(source) else "<pre class=\"plain\">${escape(source)}</pre>"
        return """
            <!doctype html>
            <html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
            <style>
              * { box-sizing: border-box; }
              body { margin: 0; padding: 14px 15px 22px; background: $background; color: $foreground;
                     font-family: sans-serif; font-size: 15px; line-height: 1.65; overflow-wrap: anywhere; }
              h1,h2,h3,h4,h5,h6 { line-height: 1.25; margin: 1.15em 0 .55em; color: $foreground; }
              h1 { font-size: 1.65em; border-bottom: 1px solid $muted; padding-bottom: .35em; }
              h2 { font-size: 1.4em; border-bottom: 1px solid $muted; padding-bottom: .25em; }
              p { margin: .65em 0; }
              ul,ol { padding-left: 1.45em; margin: .5em 0; }
              li { padding-left: .15em; margin: .18em 0; }
              blockquote { margin: .8em 0; padding: .15em .85em; color: $muted; border-left: 3px solid $accent; }
              pre,code { font-family: monospace; background: $codeBackground; border-radius: 6px; }
              code { padding: .12em .35em; }
              pre { padding: 12px; white-space: pre-wrap; word-break: break-word; overflow-x: auto; }
              pre code { padding: 0; background: transparent; }
              .plain { min-height: 100vh; margin: 0; padding: 0; white-space: pre-wrap; word-break: break-word; background: transparent; }
              .link { color: $accent; text-decoration: underline; }
              hr { border: 0; border-top: 1px solid $muted; margin: 1em 0; }
              strong { font-weight: 700; }
            </style></head><body>$body</body></html>
        """.trimIndent()
    }

    private fun renderBlocks(source: String): String {
        val out = StringBuilder()
        val paragraph = mutableListOf<String>()
        val quote = mutableListOf<String>()
        val code = StringBuilder()
        var listTag: String? = null
        var inCode = false

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                out.append("<p>").append(paragraph.joinToString(" ") { inline(it) }).append("</p>")
                paragraph.clear()
            }
        }

        fun closeList() {
            listTag?.let { out.append("</").append(it).append('>') }
            listTag = null
        }

        fun flushQuote() {
            if (quote.isNotEmpty()) {
                out.append("<blockquote><p>")
                    .append(quote.joinToString("<br>") { inline(it) })
                    .append("</p></blockquote>")
                quote.clear()
            }
        }

        fun closeBlocks() {
            flushParagraph()
            closeList()
            flushQuote()
        }

        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (line in lines) {
            val trimmed = line.trim()
            if (inCode) {
                if (trimmed.startsWith("```")) {
                    out.append("<pre><code>").append(escape(code.toString().trimEnd('\n'))).append("</code></pre>")
                    code.setLength(0)
                    inCode = false
                } else {
                    code.append(line).append('\n')
                }
                continue
            }

            if (trimmed.startsWith("```")) {
                closeBlocks()
                inCode = true
                continue
            }
            if (trimmed.isEmpty()) {
                closeBlocks()
                continue
            }

            val heading = Regex("^(#{1,6})\\s+(.+?)\\s*#*\\s*$").matchEntire(trimmed)
            if (heading != null) {
                closeBlocks()
                val level = heading.groupValues[1].length
                out.append("<h").append(level).append('>')
                    .append(inline(heading.groupValues[2]))
                    .append("</h").append(level).append('>')
                continue
            }
            if (Regex("^(---+|\\*\\*\\*+|___+)\\s*$").matches(trimmed)) {
                closeBlocks()
                out.append("<hr>")
                continue
            }

            val quoteLine = Regex("^>\\s?(.*)$").matchEntire(trimmed)
            if (quoteLine != null) {
                flushParagraph()
                closeList()
                quote.add(quoteLine.groupValues[1])
                continue
            } else {
                flushQuote()
            }

            val bullet = Regex("^[-*+]\\s+(.+)$").matchEntire(trimmed)
            val ordered = Regex("^\\d+[.)]\\s+(.+)$").matchEntire(trimmed)
            val item = bullet ?: ordered
            if (item != null) {
                flushParagraph()
                val tag = if (bullet != null) "ul" else "ol"
                if (listTag != tag) {
                    closeList()
                    out.append('<').append(tag).append('>')
                    listTag = tag
                }
                out.append("<li>").append(inline(item.groupValues[1])).append("</li>")
                continue
            }

            closeList()
            paragraph.add(trimmed)
        }

        if (inCode) {
            out.append("<pre><code>").append(escape(code.toString().trimEnd('\n'))).append("</code></pre>")
        }
        closeBlocks()
        return out.toString()
    }

    private fun inline(text: String): String {
        val codeTokens = mutableListOf<String>()
        var value = escape(text)
        value = Regex("`([^`]+)`").replace(value) { match ->
            val token = "\u0001${codeTokens.size}\u0001"
            codeTokens.add("<code>${match.groupValues[1]}</code>")
            token
        }

        value = Regex("\\*\\*(.+?)\\*\\*").replace(value, "<strong>$1</strong>")
        value = Regex("__(.+?)__").replace(value, "<strong>$1</strong>")
        value = Regex("~~(.+?)~~").replace(value, "<del>$1</del>")
        value = Regex("\\*([^*]+)\\*").replace(value, "<em>$1</em>")
        value = Regex("_([^_]+)_").replace(value, "<em>$1</em>")
        value = Regex("\\[([^\\]]+)]\\((https?://[^\\s)]+)\\)").replace(value) { match ->
            "<span class=\"link\" title=\"${match.groupValues[2]}\">${match.groupValues[1]}</span>"
        }

        codeTokens.forEachIndexed { index, html -> value = value.replace("\u0001$index\u0001", html) }
        return value
    }

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
}

package com.kzhovn.todoapp.data

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.node.Node
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

// A note's Markdown (bold, italics, lists, headings, links; bare URLs link too), shown rendered on the phone and the
// web while the editors stay plain text. One parser for both, so they agree on what a note says.
object NoteMarkdown {
    // Source spans: where each piece of text sits in the raw note, so a tap on the phone's preview puts the cursor there.
    private val parser = Parser.builder().extensions(listOf(AutolinkExtension.create())).includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()

    fun parse(text: String): Node = parser.parse(text)
}

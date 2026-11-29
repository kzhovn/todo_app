package com.kzhovn.todoapp.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import com.kzhovn.todoapp.data.NoteMarkdown
import com.kzhovn.todoapp.ui.theme.LedgerAccent
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MdText
import org.commonmark.node.Block
import org.commonmark.node.Document
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock

// A note as the phone shows it: its Markdown (NoteMarkdown) as styled text, and for each character where it came
// from in the raw note (-1: added, a bullet or a line break), so a tap on the preview can put the cursor there.
class RenderedNote(val text: AnnotatedString, private val rawAt: IntArray, private val rawLength: Int) {
    // The raw note's offset for a rendered one: its own, or the next real character's (the end, past them all).
    fun rawOffset(at: Int): Int = (at until rawAt.size).firstNotNullOfOrNull { rawAt[it].takeIf { r -> r >= 0 } } ?: rawLength
    fun isLink(at: Int): Boolean = text.getLinkAnnotations(at, at + 1).isNotEmpty()
}

private val linkStyle = TextLinkStyles(SpanStyle(color = LedgerAccent, textDecoration = TextDecoration.Underline))

fun renderNote(raw: String): RenderedNote {
    val rawAt = ArrayList<Int>()
    val text = buildAnnotatedString {
        fun put(s: String, from: Int?) { append(s); s.indices.forEach { rawAt += from?.plus(it) ?: -1 } }
        fun spanStart(node: Node) = node.sourceSpans.firstOrNull()?.inputIndex
        // A list's depth, for indenting nested ones.
        var depth = 0
        fun visit(node: Node) {
            // Blocks after the first start on a new line.
            if (node is Block && node !is Document && node !is ListItem && length > 0 && !(node.parent is ListItem && node.previous == null)) put("\n", null)
            when (node) {
                is MdText -> put(node.literal, spanStart(node))
                is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { put(node.literal, spanStart(node)?.plus(1)) }
                is SoftLineBreak, is HardLineBreak -> put("\n", null)
                is HtmlInline -> put(node.literal, spanStart(node))
                is HtmlBlock -> put(node.literal.trimEnd(), spanStart(node))
                is FencedCodeBlock -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { put(node.literal.trimEnd(), null) }
                is IndentedCodeBlock -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { put(node.literal.trimEnd(), null) }
                is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children(node, ::visit) }
                is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children(node, ::visit) }
                is Heading -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = if (node.level <= 2) 1.15.em else 1.em)) { children(node, ::visit) }
                is Link -> withLink(LinkAnnotation.Url(node.destination, linkStyle)) { children(node, ::visit) }
                is BulletList, is OrderedList -> { depth++; children(node, ::visit); depth-- }
                is ListItem -> {
                    if (node.previous != null) put("\n", null) // the list itself put the first one's
                    val list = node.parent
                    val marker = if (list is OrderedList) "${(list.markerStartNumber ?: 1) + indexIn(node)}. " else "• "
                    put("    ".repeat(depth - 1) + marker, null)
                    children(node, ::visit)
                }
                else -> children(node, ::visit)
            }
        }
        visit(NoteMarkdown.parse(raw))
    }
    return RenderedNote(text, rawAt.toIntArray(), raw.length)
}

private fun children(node: Node, visit: (Node) -> Unit) {
    var child = node.firstChild
    while (child != null) { visit(child); child = child.next }
}

private fun indexIn(item: Node): Int {
    var i = 0
    var n = item.previous
    while (n != null) { i++; n = n.previous }
    return i
}

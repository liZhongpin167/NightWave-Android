package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

internal val LocalDisplayFonts = compositionLocalOf { DisplayFonts() }

/** Only font families change. Lyrics, links and accessibility keep their original UTF-16 offsets. */
@Immutable
internal data class DisplayFonts(
    val chinese: FontFamily? = null, val english: FontFamily? = null, val unavailable: Boolean = false
) {
    val active get() = chinese != null || english != null

    fun annotate(text: String): AnnotatedString = annotate(AnnotatedString(text))

    fun annotate(text: AnnotatedString): AnnotatedString {
        if (!active || text.isEmpty()) return text
        var result: AnnotatedString.Builder? = null
        var start = 0
        var family: FontFamily? = null
        var i = 0
        fun finish() {
            val font = family ?: return
            val builder = result ?: AnnotatedString.Builder(text).also { result = it }
            builder.addStyle(SpanStyle(fontFamily = font), start, i)
        }
        while (i < text.length) {
            val cp = Character.codePointAt(text.text, i)
            val next = when {
                cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code -> english
                cp < 128 -> null // Numbers, timestamps, spaces and symbols keep the theme metrics.
                cp in 0x3400..0x4dbf || cp in 0x4e00..0x9fff || cp in 0x20000..0x2a6df ||
                    cp in 0x2a700..0x2ee5f || cp in 0x30000..0x3347f -> chinese
                cp in 0x3001..0x3003 || cp in 0x3008..0x3011 || cp in 0x3014..0x301b ||
                    cp == 0xff01 || cp == 0xff08 || cp == 0xff09 || cp == 0xff0c ||
                    cp == 0xff1a || cp == 0xff1b || cp == 0xff1f -> chinese
                // Marks can also have script Common (e.g. supplementary musical combining
                // marks). They follow their base. A keycap or an emoji base has no override.
                cp.isCombiningMark() -> family
                !Character.isLetter(cp) -> null // e.g. circled Latin symbols with emoji presentation
                else -> when (Character.UnicodeScript.of(cp)) {
                    Character.UnicodeScript.HAN -> chinese
                    Character.UnicodeScript.LATIN -> english
                    else -> null
                }
            }
            if (next != family) {
                finish()
                family = next
                start = i
            }
            i += Character.charCount(cp)
        }
        finish()
        return result?.toAnnotatedString() ?: text
    }
}

private fun Int.isCombiningMark() = when (Character.getType(this)) {
    Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt() -> true
    else -> false
}

// Retain Material's fast String path when unchanged, including clocks and icon-only labels.
@Composable internal fun Text(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified, fontStyle: FontStyle? = null, fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1, onTextLayout: ((TextLayoutResult) -> Unit)? = null, style: TextStyle = LocalTextStyle.current
) {
    val fonts = LocalDisplayFonts.current
    val styled = if (fonts.active && fontFamily == null && style.fontFamily != FontFamily.Monospace)
        remember(text, fonts) { fonts.annotate(text).takeIf { it.spanStyles.isNotEmpty() } } else null
    if (styled == null) {
        MaterialText(text, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing,
            textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout, style)
    } else {
        MaterialText(styled, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing,
            textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines,
            onTextLayout = onTextLayout ?: {}, style = style)
    }
}

@Composable internal fun Text(
    text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified, fontStyle: FontStyle? = null, fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null, letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null, textAlign: TextAlign? = null, lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip, softWrap: Boolean = true, maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1, inlineContent: Map<String, InlineTextContent> = emptyMap(),
    onTextLayout: (TextLayoutResult) -> Unit = {}, style: TextStyle = LocalTextStyle.current
) {
    val fonts = LocalDisplayFonts.current
    val styled = if (fonts.active && fontFamily == null && style.fontFamily != FontFamily.Monospace)
        remember(text, fonts) { fonts.annotate(text) } else text
    MaterialText(styled, modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing,
        textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, inlineContent, onTextLayout, style)
}

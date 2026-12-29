package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.lizhongpin167.nightwave.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class DisplayFontsTest {
    private val zh = FontFamily.Serif
    private val en = FontFamily.Monospace
    private val fonts = DisplayFonts(zh, en)

    private fun runs(text: AnnotatedString) = text.spanStyles.mapNotNull { span ->
        span.item.fontFamily?.let { family -> text.text.substring(span.start, span.end) to family }
    }

    @Test fun mixedTrackUsesBothFacesAndLeavesTheClockAndIconsAlone() {
        val song = "夜航 · NightWave 23:08 ♪ 🎧"
        val styled = fonts.annotate(song)
        assertEquals(song, styled.text)
        assertEquals(listOf("夜航" to zh, "NightWave" to en), runs(styled))
        assertEquals(listOf("夜航" to zh), runs(DisplayFonts(chinese = zh).annotate(song)))
        assertEquals(listOf("NightWave" to en), runs(DisplayFonts(english = en).annotate(song)))
    }

    @Test fun extendedHanAndCombiningMarksStayWhole() {
        val raw = "𠮷，Cafe\u0301🎧Été・かな Кириллица"
        assertEquals(listOf("𠮷，" to zh, "Cafe\u0301" to en, "Été" to en), runs(fonts.annotate(raw)))
    }

    @Test fun emojiClustersDoNotAcquireTheAdjacentFont() {
        val icons = "👩🏽‍🎤🇨🇳1️⃣Ⓜ️🅰️"
        val raw = "夜${icons}Live"
        val styled = fonts.annotate(raw)
        assertEquals(raw, styled.text)
        assertEquals(listOf("夜" to zh, "Live" to en), runs(styled))
        assertEquals(1 + icons.length, styled.spanStyles.last().start)
    }

    @Test fun spacingAndEnclosingMarksStayWithTheirBaseAcrossSurrogatePairs() {
        val latin = "A\u20ddB\ud834\udd65\ud834\udd7b"
        val ideograph = "𠮷\udb40\udd00"
        assertEquals(listOf(latin to en, ideograph to zh), runs(fonts.annotate(latin + ideograph)))
    }

    @Test fun changingTheFontDoesNotMoveTheParsedLyricHighlight() {
        val line = Lyrics.parse("[00:00]<00:00>👩🏽‍🎤夜<00:01>Cafe\u0301<00:02>🎧航").single()
        val mark = requireNotNull(line.highlightedWord(1500))
        val original = buildAnnotatedString {
            append(line.text)
            addStyle(SpanStyle(color = Color.Magenta), mark.from, mark.until)
            addStyle(SpanStyle(color = Color.Gray), mark.until, line.text.length)
        }
        for (selection in listOf(fonts, DisplayFonts(english = zh), DisplayFonts())) {
            val styled = selection.annotate(original)
            assertEquals(original.spanStyles, styled.spanStyles.take(2))
            assertEquals("Cafe\u0301", styled.text.substring(mark.from, mark.until))
        }
    }

    @Test fun annotationsAndLyricHighlightKeepUtf16Offsets() {
        val original = buildAnnotatedString {
            append("🎧夜航Live")
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), 2, 5)
            addStringAnnotation("line", "first", 2, 8)
        }
        val styled = fonts.annotate(original)
        assertEquals(original.spanStyles.first(), styled.spanStyles.first())
        assertEquals(original.getStringAnnotations("line", 0, 8), styled.getStringAnnotations("line", 0, 8))
        assertEquals(listOf("夜航" to zh, "Live" to en), runs(styled))
        assertSame(original, DisplayFonts().annotate(original))
        val clock = AnnotatedString("03:20 / 04:16 ♪")
        assertSame(clock, fonts.annotate(clock))
    }

    @Test fun fontPreferencesRoundTripIndependentlyAndResetDoesNotTouchOtherSettings() {
        val theme = stringPreferencesKey("theme")
        val data = mutablePreferencesOf(theme to "mono_dark")
        assertEquals(FontSettings(), data.fontSettings())
        val chinese = FontSelection(FontChoice.LOCAL, "a".repeat(32), "楷书.ttf")
        val settings = FontSettings(chinese, FontSelection(FontChoice.UBUNTU))
        data.writeFonts(settings)
        assertEquals(settings, data.fontSettings())
        val second = settings.copy(english = FontSelection(FontChoice.LOCAL, "b".repeat(32), "Sans.otf"))
        data.writeFonts(second)
        assertEquals(second, data.fontSettings())
        data.writeFonts(FontSettings())
        assertEquals(FontSettings(), data.fontSettings())
        assertEquals("mono_dark", data[theme])
    }

    @Test fun unsupportedNamesAndNonPrivateIdsFallBack() {
        val data = mutablePreferencesOf(
            stringPreferencesKey("font.zh") to "LOCAL", stringPreferencesKey("font.zh.id") to "../outside",
            stringPreferencesKey("font.en") to "unknown"
        )
        assertEquals(FontSettings(), data.fontSettings())
    }

    @Test fun copyPreservesActualTtfAndBoundsInputEvenWithNoProviderMetadata() {
        val ttf = File("src/main/res/font/ubuntu_regular.ttf").readBytes()
        val copy = ByteArrayOutputStream()
        copyFont(ttf.inputStream(), copy, ttf.size)
        assertArrayEquals(ttf, copy.toByteArray())
        assertThrows(IllegalArgumentException::class.java) {
            copyFont(ttf.inputStream(), ByteArrayOutputStream(), ttf.size - 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            copyFont("not a font file".byteInputStream(), ByteArrayOutputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            copyFont("OTTO".byteInputStream(), ByteArrayOutputStream())
        }
    }
}

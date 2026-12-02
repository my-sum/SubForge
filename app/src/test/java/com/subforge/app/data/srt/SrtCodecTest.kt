package com.subforge.app.data.srt

import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Test

class SrtCodecTest {

    @Test
    fun parseAndEncodeBilingualSrt() {
        val sample = """
            1
            00:00:01,250 --> 00:00:04,500
            <i>Hello world!</i>

            2
            00:00:05,000 --> 00:00:08,100
            Second line
            with wrap
        """.trimIndent()

        val parsed = SrtCodec.parse(sample)
        assertEquals(2, parsed.size)
        assertEquals(1250L, parsed[0].startMs)
        assertEquals(4500L, parsed[0].endMs)
        assertEquals("Hello world!", parsed[0].originalText)
        assertEquals("Second line\nwith wrap", parsed[1].originalText)

        val bilingual = listOf(
            SubtitleCue(
                cueIndex = 1,
                startMs = 1250L,
                endMs = 4500L,
                originalText = "Hello world!",
                translatedText = "你好世界！"
            )
        )
        val encoded = SrtCodec.encodeSrt(bilingual, SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP)
        assertEquals(
            "1\n00:00:01,250 --> 00:00:04,500\n你好世界！\nHello world!\n\n",
            encoded
        )
    }

    @Test
    fun parseWebVtt() {
        val vtt = """
            WEBVTT

            00:12.300 --> 00:15.800
            テスト字幕
        """.trimIndent()
        val parsed = SrtCodec.parse(vtt)
        assertEquals(1, parsed.size)
        assertEquals(12300L, parsed[0].startMs)
        assertEquals(15800L, parsed[0].endMs)
        assertEquals("テスト字幕", parsed[0].originalText)
    }
}

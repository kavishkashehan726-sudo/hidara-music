package com.nimaa.hidara

import com.nimaa.hidara.data.lyrics.LyricsTranslator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTranslatorTest {
    /** Google's answer to three lines joined by the pilcrow, with the romanisation segment last. */
    private val answer = """
        [[["run at night\n¶\n","夜に駆ける\n¶\n",null,null,3],
          ["hold your hand\n¶\n","君の手を握って\n¶\n",null,null,3],
          ["I love you","사랑해요",null,null,3],
          [null,null,null,"Yoru ni kakeru¶ kimi no te o nigitte¶ salanghaeyo"]],
         null,"ja",null,null,null,1,[],[["ja"],null,[1],["ja"]]]
    """.trimIndent()

    @Test fun eachLineGetsItsOwnTranslationAndRomanisation() {
        val parsed = LyricsTranslator.parse(answer, 3)
        assertEquals(listOf("run at night", "hold your hand", "I love you"), parsed.translated)
        assertEquals(listOf("Yoru ni kakeru", "kimi no te o nigitte", "salanghaeyo"), parsed.romanised)
        assertEquals("ja", parsed.from)
    }

    @Test fun aMismatchedAnswerIsDroppedRatherThanMisaligned() {
        val parsed = LyricsTranslator.parse(answer, 4)
        assertTrue(parsed.translated.all { it == null })
        assertTrue(parsed.romanised.all { it == null })
    }

    @Test fun garbageIsNothing() {
        val parsed = LyricsTranslator.parse("[]", 2)
        assertEquals(listOf(null, null), parsed.translated)
        assertNull(parsed.from)
    }

    @Test fun onlyOtherScriptsNeedRomanising() {
        assertTrue(LyricsTranslator.needsRomanising("夜に駆ける"))
        assertTrue(LyricsTranslator.needsRomanising("Привет"))
        assertTrue(LyricsTranslator.needsRomanising("මම ඔයාට ආදරෙයි"))
        assertTrue(LyricsTranslator.needsRomanising("love you 사랑해"))
        assertFalse(LyricsTranslator.needsRomanising("Te quiero, mañana — ça va?"))
        assertFalse(LyricsTranslator.needsRomanising("123 !?"))
    }
}

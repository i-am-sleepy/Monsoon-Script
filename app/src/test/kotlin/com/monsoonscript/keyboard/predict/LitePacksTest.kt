package com.monsoonscript.keyboard.predict

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cut-down packs of the lite app (E5, tools/trim_packs.py): same format, fewer words, and in step with the full packs. */
class LitePacksTest {
    private fun load(name: String): LangPack {
        val ch = RandomAccessFile(File("src/lite/assets/predict/$name.mslm"), "r").channel
        return LangPack(ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size()))
    }

    private val en = load("en")
    private val bn = load("bn")
    private val rom = load("rom")
    private val bridge by lazy { Bridge(rom, bn, ByteBuffer.wrap(File("src/lite/assets/predict/rom2bn.bin").readBytes())) }

    @Test fun sizesAreWhatTheLiteAppPromises() {
        for (p in listOf(en, bn, rom)) {
            assertEquals(30_000, p.wordCount)
            assertEquals(0, p.trigramCount)
            assertTrue(p.totalCount > 0f)
        }
        assertEquals(30_000, en.bigramCount)
        assertEquals(30_000, bn.bigramCount)
        assertEquals(0, rom.bigramCount)
    }

    @Test fun everyKeptWordIsInTheFullPackWithTheSameCountLevel() {
        for ((lite, full) in listOf(en to Packs.en, bn to Packs.bn, rom to Packs.rom)) {
            for (i in 0 until lite.wordCount step 97) {
                val w = lite.word(i)
                val j = full.indexOf(w)
                assertTrue("$w is missing in the full pack", j >= 0)
                assertEquals(w, full.countLevel(j), lite.countLevel(i))
            }
        }
    }

    @Test fun commonWordsSurviveAndWordsAreLookedUpByTheirNewIds() {
        assertTrue(en.indexOf("the") >= 0)
        assertTrue(en.indexOf("hello") >= 0)
        assertTrue(bn.indexOf("আমি") >= 0)
        assertTrue(rom.indexOf("ami") >= 0)
        for (i in 0 until en.wordCount step 211) assertEquals(i, en.indexOf(en.word(i)))
    }

    @Test fun pairsPointAtRealWordsOfTheLitePack() {
        for (i in 0 until bn.bigramCount step 101) {
            assertTrue(bn.bigramW1(i) in 0 until bn.wordCount)
            assertTrue(bn.bigramW2(i) in 0 until bn.wordCount)
        }
        // a pair the lite pack kept is a pair of the full pack too
        val w1 = en.word(en.bigramW1(0))
        val w2 = en.word(en.bigramW2(0))
        assertTrue(Packs.en.bigramCount(Packs.en.indexOf(w1), Packs.en.indexOf(w2)) > 0f)
    }

    @Test fun bridgeLinksPointToTheSameBanglaWordAsInTheFullApp() {
        assertEquals(bn.indexOf("আমি"), bridge.bnOf(rom.indexOf("ami")))
        for (r in 0 until rom.wordCount step 17) {
            val b = bridge.bnOf(r)
            if (b < 0) continue
            val fullRom = Packs.rom.indexOf(rom.word(r))
            val fullBn = Packs.bn.indexOf(bn.word(b))
            assertTrue(fullRom >= 0 && fullBn >= 0)
            val full = java.nio.ByteBuffer.wrap(File("src/full/assets/predict/rom2bn.bin").readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val p = Bridge.HEADER + 3 * fullRom
            val v = (full.get(p).toInt() and 0xFF) or ((full.get(p + 1).toInt() and 0xFF) shl 8) or ((full.get(p + 2).toInt() and 0xFF) shl 16)
            assertEquals(fullBn, v - 1)
        }
    }

    @Test fun nextWordAndCompletionStillWork() {
        val predictor = Predictor()
        val completions = predictor.predict(Predictor.englishMix(en, rom, null, null, 0) { null }, "th", null, null, 3)
        assertTrue(completions.isNotEmpty())
        assertTrue(completions.all { it.startsWith("th") })
        val next = predictor.predict(Predictor.englishMix(en, rom, "of", null, 0) { null }, "", "of", null, 3)
        assertTrue(next.isNotEmpty())
    }
}

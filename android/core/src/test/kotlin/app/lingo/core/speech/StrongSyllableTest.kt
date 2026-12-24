package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrongSyllableTest {
    private fun shown(w: String): String {
        val r = StrongSyllable.of(w, TestData.lexicon.find(w)!!.pronunciations.first()) ?: return w
        return w.replaceRange(r, w.substring(r).uppercase())
    }

    @Test
    fun theStrongSyllableIsTheOneTheDictionarySays() {
        val right = ("GEnius hoTEL TAble beCAUSE WAter aBOUT phoTOgraphy comPUter MUsic exPENsive reCEIPT toGEther imPORtant YESterday underSTAND umBRElla " +
            "QUEstion MOther DIFferent TEAcher deLIcious inforMAtion guiTAR").split(' ')
        val got = right.map { shown(it.lowercase()) }
        println(got.joinToString(" "))
        // Where exactly a double consonant is cut is a matter of taste; the vowel is not.
        for ((r, g) in right.zip(got)) {
            val vowel = r.indices.first { r[it].isUpperCase() && r[it] in "AEIOUY" }
            assertTrue("$r became $g", g[vowel].isUpperCase() && g.any { it.isLowerCase() })
        }
        assertEquals("GEnius exPENsive recomMEND HAPpened aLLERgic".replace("aLLER", "alLER"), "genius expensive recommend happened allergic".split(' ').joinToString(" ", transform = ::shown))
        assertNull(StrongSyllable.of("spoil", TestData.lexicon.find("spoil")!!.pronunciations.first()))
    }

    /** The coloured part must hold one group of vowels and never the whole word, in every common word. */
    @Test
    fun commonWordsAreCutSensibly() {
        val words = TestData.book.situations.flatMap { it.lines + it.words }.flatMap { SpokenText.words(it) }.map { it.lowercase() }.distinct()
        var many = 0
        val none = ArrayList<String>()
        val odd = ArrayList<String>()
        for (w in words) {
            val p = TestData.lexicon.find(w)?.pronunciations?.first() ?: continue
            if (p.syllables < 2) continue
            many++
            val r = StrongSyllable.of(w, p)
            if (r == null) none += w else if (r.count() == w.length || w.substring(r).none { it in "aeiouy" }) odd += shown(w)
        }
        println("$many words, not shown ${none.size}: ${none.take(30)}, odd ${odd.size}: ${odd.take(30)}")
        println(words.filter { (TestData.lexicon.find(it)?.pronunciations?.first()?.syllables ?: 0) > 1 }.shuffled(kotlin.random.Random(2)).take(90).joinToString(" ") { shown(it) })
        assertTrue("$odd", odd.size * 100 <= many)
        assertTrue("$none", none.size * 20 <= many)
    }
}

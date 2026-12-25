package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.voice.WordList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nobody likes to be called by another name: "João" is no "Joe-oh", and "José" no "Hoh-ZAY". */
class OwnNameTest {
    private fun said(name: String) = Names.own(name)?.let { p -> Names.symbols(p, british = false).replace(" ", "") }

    @Test
    fun aNameIsSaidAsAtHome() {
        assertEquals("ʒoʊˈaʊn", said("João"))
        assertEquals("typed without its mark", said("João"), said("Joao"))
        assertEquals("the mark stands before its vowel, as the voices learned it", "ʒoʊzˈɛ", said("José"))
        assertEquals("luˈiːs", said("Luiz")!!.replace("uː", "u"))
        assertEquals("letters that carry their mark apart", said("José"), said("José"))
        for (n in listOf("Patrícia", "Antônio", "Conceição", "Vitória", "Júlia")) assertNotNull(n, said(n))
    }

    /** Most names are the same in both, or English says them well: then the dictionary knows best. */
    @Test
    fun otherNamesStayWithTheDictionary() {
        for (n in listOf("Ana", "Bruno", "Lucas", "Daniel", "Maria", "Pedro", "Emma", "Tom", "", "123")) assertNull(n, Names.own(n))
    }

    @Test
    fun aVoiceThatReadsLettersGetsLettersItCanRead() {
        fun written(n: String) = Names.spelled(Names.own(n)!!)
        assertEquals("Zhoh-oun", written("João"))
        assertEquals("Zhoh-zeh", written("José"))
        assertEquals("Zhor-zhee", written("Jorge"))
        assertEquals("Loo-ees", written("Luiz"))
        assertEquals("Pedro is Pedro", setOf("joao"), Names.ownWords("João Pedro").keys)
        val forms = Names.forReaders("João Pedro", emptyMap()) { it == "pedro" }
        assertEquals("Hi, Zhoh-oun! Is this Zhoh-oun's book? Hi, Pedro.", Names.written("Hi, João! Is this Joao's book? Hi, Pedro.", forms))
        assertEquals("nothing else changes", "Joan and Joana met José.", Names.written("Joan and Joana met José.", forms))
        assertEquals("Hi, João!", Names.written("Hi, João!", emptyMap()))
        assertEquals("what was heard to be best comes first", mapOf("joao" to "Jwow"), Names.forReaders("Joao", mapOf("joao" to "Jwow")) { true })
        assertEquals("a name that English does not have is spelled too", mapOf("eliane" to "Ay-lee-ah-nay"), Names.forReaders("Eliane", emptyMap()) { false })
        assertEquals(emptyMap<String, String>(), Names.forReaders("Emma", emptyMap()) { true })
    }

    @Test
    fun aVoiceThatReadsAListFindsTheNameInIt() {
        val list = WordList(Homographs.parse(TestData.asset("homographs.txt").readText()), british = true).apply { own = setOf("joao") }
        val n = WordList.ownName("joao")
        assertEquals("Hi, $n! Is this ${WordList.ownName("joao's")} book?", list.write("Hi, Joao! Is this Joao's book?"))
        assertFalse("two names in the list", n == WordList.ownName("joao's"))
        assertTrue("nobody counts it as a word", WordList.isName(n))
        list.own = emptySet()
        assertEquals("another learner", "Hi, Joao!", list.write("Hi, Joao!"))
        assertEquals("the ending of a name that ends with s", "Z", Names.possessive(Names.own("Luiz")!!).sounds.last().phone.name)
        Lexicon.pronunciation("ZH OW0 AW1 N").let { assertEquals(it.sounds.size + 1, Names.possessive(it).sounds.size) }
    }

    /** The list of the app, found by listening to its voices: one way for each name. A "j" that only hisses would be another letter: nobody is called "Choão". */
    @Test
    fun theNamesOfTheApp() {
        val rows = TestData.asset("names.tsv").readLines().filter { it.isNotBlank() }.map { it.split('	') }
        assertTrue("${rows.size}", rows.size >= 60 && rows.all { it.size == 2 && it[1].isNotBlank() })
        assertEquals("each once", rows.size, rows.map { it[0] }.toSet().size)
        for ((name, form) in rows) {
            assertTrue("$name is written in plain small letters", name.all { it in 'a'..'z' })
            assertFalse("$name as $form", name[0] in "jg" && Names.own(name)?.sounds?.first()?.phone?.name in listOf("ZH", "SH") && form.startsWith("Sh"))
        }
        val best = rows.associate { it[0] to it[1] }
        assertEquals("Hi, Dahvee!", Names.written("Hi, Davi!", Names.forReaders("Davi", best) { true }))
        assertEquals("what is right as it stands is left alone", "Hi, Miguel!", Names.written("Hi, Miguel!", Names.forReaders("Miguel", best) { true }))
    }
}

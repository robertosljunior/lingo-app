package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.learning.ModuleFactory
import app.lingo.core.learning.Skills
import app.lingo.core.learning.StepKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What learners are told about how words and sentences are said (V05-18, V05-19), and which voice may not be the example (V05-20). */
class SayingTest {
    private val stress = Stress(TestData.lexicon, Homographs.parse(TestData.asset("homographs.txt").readText()))
    private val planner = SentencePlanner(stress, ConnectedSpeech(TestData.lexicon))

    private fun tip(word: String, simple: Boolean = false) = StressTip.of((stress.of(word) as StressReading.Known).stress, simple)!!

    @Test
    fun theTipSaysWhereAndWhatIsDifferent() {
        tip("hotel").let {
            assertEquals("A força cai no final, em “TEL”. É uma oxítona.", it.where)
            assertEquals("É o mesmo lugar do português: “hoTEL”.", it.unlike)
            assertEquals("hotel. A sílaba forte é a segunda de duas: tel.", it.aloud)
            assertEquals(listOf("ho" to false, "TEL" to true), it.pieces.map { p -> p.text to p.strong })
        }
        assertEquals("A força cai no começo, em “TA”. É uma paroxítona.", tip("table").where)
        assertEquals("A outra sílaba sai curta e apagada.", tip("table").unlike)
        assertEquals("A força cai no começo, em “AN”. É uma proparoxítona.", tip("animal").where)
        assertEquals("Em português dizemos “aniMAL”. Em inglês a força vem antes.", tip("animal").unlike)
        // Portuguese has no name for this place, and none is invented.
        tip("calculator").let {
            assertEquals("A força cai em “CAL”, a primeira de quatro sílabas.", it.where)
            assertFalse(it.where + it.unlike, "oxítona" in it.where + it.unlike)
        }
        assertEquals("A força cai na penúltima sílaba, “MA”. É uma paroxítona.", tip("information").where)
        assertEquals("a small child has not met these names yet", "A força cai no final, em “TEL”.", tip("hotel", simple = true).where)
    }

    @Test
    fun whoeverIsNotSureSaysNothing() {
        assertTrue(stress.of("Zelquorin") is StressReading.Unsure)
        val several = stress.of("record") as StressReading.Several
        val moving = MovingTip.of(several)!!
        assertEquals("A força muda com o sentido.", moving.where)
        assertEquals(listOf("REcord", "reCORD"), moving.ways.map { w -> w.tip.pieces.joinToString("") { it.text } })
        assertEquals("gravar (verbo)", moving.ways[1].meaning)
        // Each example is one in which the word really is that.
        for (w in moving.ways) assertEquals(w.tip.stress.strong, (stress.inSentence(w.reading.example)[ConnectedSpeech.word.findAll(w.reading.example).indexOfFirst { it.value == "record" }] as StressReading.Known).stress.strong)
    }

    /** Every pair is right about both languages, or it would teach the opposite. */
    @Test
    fun wordsThatLookAlikeInBothLanguages() {
        for (w in Cognates.all) {
            val c = Cognates.of(w)!!
            assertTrue("$w: ${c.shown} has one strong syllable", c.before >= 0)
            assertEquals("$w: ${c.shown}", 1, Regex("[A-ZÁÂÃÉÊÍÓÔÕÚÇ]+").findAll(c.shown).count())
            val s = stress.of(w)
            assertTrue("$w is known", s is StressReading.Known)
            assertNotNull(w, StressTip.of((s as StressReading.Known).stress))
        }
        assertEquals("hospiTAL", Cognates.of("Hospital")!!.shown)
        assertNull(Cognates.of("book"))
    }

    /** All words of the app that have a tip have a whole one: syllables that give the word back, and one of them strong. */
    @Test
    fun everyTipOfTheAppIsWhole() {
        var tips = 0
        val words = TestData.bank.sentences.flatMap { ConnectedSpeech.word.findAll(it.english.lowercase()).map { m -> m.value } }.toSet()
        for (w in words) {
            val t = (stress.of(w) as? StressReading.Known)?.let { StressTip.of(it.stress) } ?: continue
            tips++
            assertEquals(w, t.pieces.joinToString("") { it.text }.lowercase())
            assertEquals(w, 1, t.pieces.count { it.strong })
            assertTrue(t.where, t.where.endsWith(".") && t.unlike.endsWith("."))
        }
        println("$tips tips for ${words.size} words")
        assertTrue("$tips", tips > 3500)
    }

    /** The dictionary alone taught "CIRculation" and "OVERcome". The word lists of the voices disagreed, and it was settled by hand. */
    @Test
    fun whatTheDictionaryHadWrong() {
        for ((w, shown) in mapOf("Portuguese" to "por·tu·GUESE", "circulation" to "cir·cu·LA·tion", "overcome" to "o·ver·COME", "underwater" to "un·der·WA·ter", "superhero" to "SU·per·he·ro", "aluminium" to "a·lu·MI·nium", "interpreting" to "in·TER·pre·ting")) {
            val s = (stress.of(w) as StressReading.Known).stress
            assertEquals(w, shown.replace("·", ""), s.shown!!.replace("·", ""))
            assertNotNull(w, StressTip.of(s))
        }
    }

    /** "Re·QUIR·e", with a silent letter for a syllable, was on the first picture of the screen. */
    @Test
    fun aSilentLetterIsNoSyllable() {
        assertEquals("re·QUIRE", (stress.of("require") as StressReading.Known).stress.shown)
        assertEquals(StressPlace.LAST, (stress.of("require") as StressReading.Known).stress.place)
        for (w in listOf("fire", "hour", "tired", "our")) assertTrue(w, stress.of(w) is StressReading.OneSyllable)
        assertEquals("these write a second vowel", 0, (stress.of("flower") as StressReading.Known).stress.strong)
        assertEquals(3, (stress.of("diary") as StressReading.Known).stress.syllables)
        for (w in TestData.bank.sentences.flatMap { ConnectedSpeech.word.findAll(it.english.lowercase()).map { m -> m.value } }.toSet()) {
            val t = (stress.of(w) as? StressReading.Known)?.let { StressTip.of(it.stress) } ?: continue
            assertFalse("$w ${t.pieces.map { it.text }}", t.pieces.last().text == "e" && t.stress.cuts != null)
        }
    }

    /** An arc between two words is how they are said, and no pause: the word after it still knows its sentence. */
    @Test
    fun marksOnTheScreenChangeNothing() {
        fun strong(t: String, w: String) = (stress.inSentence(t)[ConnectedSpeech.word.findAll(t).indexOfFirst { it.value == w }] as StressReading.Known).stress.shown
        assertEquals("re·CORD", strong("Can you‿record‿it?", "record"))
        assertEquals("RE·cord", strong("I kept‿a‿record.", "record"))
    }

    // -- V05-19 ----------------------------------------------------------------------------------

    private fun focus(text: String) = planner.of(text).let { p -> p.words[p.focus!!].text }

    @Test
    fun theForceFallsOnTheLastNewWord() {
        assertEquals("blue", focus("I asked for the blue one."))
        assertEquals("send", focus("Can you send it to me?"))
        assertEquals("a particle and not a preposition", "up", focus("Pick it up."))
        assertEquals("waiting", focus("What are you waiting for?"))
        assertEquals("from", focus("Where are you from?"))
        assertEquals("see", focus("Did you see it?"))
        assertEquals("go", focus("I want to go."))
        assertEquals("coming", focus("You're coming?"))
        assertEquals("tickets", focus("We need two tickets, please."))
        assertEquals("a name that is only called", "Thanks", focus("Thanks, Grace."))
        assertEquals("down", focus("Please sit down."))
    }

    @Test
    fun groupsOfMeaningAndWeakWords() {
        planner.of("After lunch, we can call Ana.").let { p ->
            assertEquals(listOf("After lunch", "we can call Ana"), p.groups.map(p::phrase))
            assertEquals(listOf(Tune.GOES_ON, Tune.FALL), p.groups.map { it.tune })
            assertEquals("Ana", p.words[p.focus!!].text)
            assertEquals("Diga em dois blocos: “After lunch” e “we can call Ana”.", p.hint)
            assertEquals("the text stays as it was written", "After lunch, we can call Ana.", p.text)
        }
        planner.of("Can you send it to me?").let { p ->
            assertEquals(listOf("Can", "you", "it", "to", "me"), p.weakWords)
            assertEquals("kən", p.words[0].weak!!.ipa)
            assertEquals("Chegue logo em “send”. “Can”, “you”, “it” saem rápidas e fracas.", p.hint)
        }
        val negative = planner.of("I can't go.").words[1]
        assertEquals("a negation is always heard", Force.STRONG, negative.force)
        assertNull(negative.weak)
        assertEquals("the same with the apostrophe of a book", Force.STRONG, planner.of("I can’t go.").words[1].force)
        assertEquals("nothing comes after it", Force.FOCUS, planner.of("Yes, I can.").words[2].force)
        assertEquals(Force.STRONG, planner.of("What are you waiting for?").words[4].force)
        assertEquals("a car is had, and not helped", Force.STRONG, planner.of("I have a car.").words[1].force)
    }

    /** Habits of the language, said as habits: nobody is told that every question goes up. */
    @Test
    fun whereTheVoiceGoes() {
        fun tune(t: String) = planner.of(t).groups.last().tune
        assertEquals(Tune.FALL, tune("You're coming."))
        assertEquals(Tune.RISE, tune("You're coming?"))
        assertEquals(Tune.RISE, tune("Are you coming?"))
        assertEquals(Tune.FALL, tune("Where are you going?"))
        assertEquals(Tune.FALL, tune("Do you want tea or coffee?"))
        assertTrue(Tune.entries.all { "costuma" in it.hint || it == Tune.GOES_ON })
    }

    /** T15 and T16: the same words, another mistake put right. */
    @Test
    fun theSameSentenceWithAnotherFocus() {
        val text = "I asked for the blue one."
        val (blue, i) = planner.of(text, 4) to planner.of(text, 0)
        assertEquals(blue.text, i.text)
        assertEquals(blue.words.map { it.text }, i.words.map { it.text })
        assertEquals("blue", blue.words[blue.focus!!].text)
        assertEquals("I", i.words[i.focus!!].text)
        assertEquals("Só “I” sobe. O resto da frase passa mais rápido.", i.hint)
        assertEquals("one word stands out, and no other", 1, i.words.count { it.force == Force.FOCUS })
        assertTrue(i.chosen && !planner.of(text).chosen)
        for (p in FocusPair.all) {
            assertTrue(p.text, p.first.focus != p.second.focus && p.first.because != p.second.because)
            for (s in listOf(p.first, p.second)) assertEquals(p.text, s.focus, planner.of(p.text, s.focus).focus)
        }
    }

    /** No sentence of the app leaves the planner without an answer that fits it. */
    @Test
    fun everySentenceOfTheAppHasAPlan() {
        for (s in TestData.bank.sentences) {
            val p = planner.of(s.english)
            val n = ConnectedSpeech.word.findAll(s.english).count()
            assertEquals(s.english, n, p.words.size)
            assertEquals("every word is in one group", (0 until n).toList(), p.groups.flatMap { it.words })
            assertTrue(s.english, p.focus == null || p.words[p.focus!!].force == Force.FOCUS)
            assertTrue("${s.english}: ${p.hint}", p.hint.isEmpty() || p.hint.endsWith("."))
            for (w in p.words) assertEquals(w.text, s.english.substring(w.at))
        }
    }

    // -- lessons ---------------------------------------------------------------------------------

    @Test
    fun aLessonIsAboutOnePlaceInOtherWordsEachTime() {
        val places = HashMap<StressPlace, Int>()
        var trapped = 0
        for (seed in 1..48) {
            val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed), stress).create(ModuleFactory.Request(Skills["mel.stress"]!!, 2.5, seed % 3 == 0, 1L * seed))
            val taught = m.steps.filter { it.sentenceId != null || it.kind == StepKind.LEARN }
            val words = taught.flatMap { it.words }
            assertTrue("$seed ${taught.map { it.text to it.words }}", taught.isNotEmpty() && taught.all { it.words.isNotEmpty() })
            val here = words.map { (stress.of(it) as StressReading.Known).stress.place }.toSet()
            assertEquals("$seed $words", 1, here.size)
            places.merge(here.single(), 1, Int::plus)
            if (words.any { it in StressTraps.heard || Cognates.of(it) != null }) trapped++
            assertTrue("other words each time: $words", words.toSet().size >= 2)
            assertFalse("a word is never the exercise", m.steps.any { it.kind == StepKind.WORDS || ' ' !in it.text && it.kind != StepKind.MINI_CALL })
            assertTrue(m.steps.first { it.kind == StepKind.LEARN }.hint!!.startsWith("Nas palavras de hoje"))
        }
        assertEquals("all four, also the one that Portuguese does not have", StressPlace.entries.toSet(), places.keys)
        assertTrue("where Brazilians miss it most, most often: $places", places.getValue(StressPlace.EARLIER) > places.getValue(StressPlace.SECOND_LAST))
        assertTrue("with words that they were heard saying in another way: $trapped of 48", trapped >= 40)
    }

    /** Taken from what listeners wrote down: each of them is a word of one strong syllable, and Portuguese would put it elsewhere or has nothing like it. */
    @Test
    fun everyTrapIsAWordWhoseStrongSyllableIsKnown() {
        for (w in StressTraps.heard) {
            val s = stress.of(w)
            assertTrue("$w: $s", s is StressReading.Known || s is StressReading.Several || s is StressReading.Unsure)
        }
        assertTrue(StressTraps.heard.count { stress.of(it) is StressReading.Known } > StressTraps.heard.size * 3 / 4)
        assertEquals(StressPlace.EARLIER, (stress.of("elevator") as StressReading.Known).stress.place)
    }

    // -- V05-20 ----------------------------------------------------------------------------------

    @Test
    fun aVoiceDoesNotTeachWhatItSaysWrongly() {
        val b = VoiceBlocks.parse(
            """
            # made by the laboratory
            piper england 85 | live:verb | sounds like the adjective
            piper england 85 | address | strong in another place
            pocket 0 | "I can't go." | not understood
            """.trimIndent(),
        )
        assertFalse(b.teaches("piper england 85", "live", Role.VERB))
        assertTrue("live music", b.teaches("piper england 85", "live", Role.ADJECTIVE))
        assertFalse("nobody knows which one it would say", b.teaches("piper england 85", "Live"))
        assertFalse(b.teaches("piper england 85", "address"))
        assertTrue("another voice", b.teaches("piper tom 0", "address"))
        assertFalse(b.says("piper england 85", "Where do you live?") { if (it == 3) Role.VERB else null })
        assertTrue(b.says("piper england 85", "We heard live music.") { if (it == 2) Role.ADJECTIVE else null })
        assertFalse("another apostrophe is the same sentence", b.says("pocket 0", "I can’t go."))
        assertTrue(b.says("pocket 0", "I can go."))
        assertEquals(3, b.size)
        assertTrue(VoiceBlocks.NONE.teaches("anybody", "anything"))
        assertTrue("a list without notes is taken at its word", b.examined("pocket 0", "any sound") && !b.examined("piper tom 0"))
        // A voice without a fault is on it as well, by the sound that it had when it was examined.
        val c = VoiceBlocks.parse(
            """
            piper scotland 0 | = piper-3-SCOTLAND-0 | today
            pocket 0 | = pocket-1-0 | long ago
            pocket 0 | hotel | in another place
            """.trimIndent(),
        )
        assertTrue(c.examined("piper scotland 0", "piper-3-SCOTLAND-0") && c.examined("pocket 0"))
        assertFalse("it sounds another way now", c.examined("pocket 0", "pocket-2-0"))
        assertFalse("never", c.examined("pocket 1"))
        assertEquals("the sound is no fault", 1, c.size)
        assertEquals(setOf("piper scotland 0", "pocket 0"), c.voices)
    }

    @Test
    fun theListOfTheAppCanBeRead() {
        val b = VoiceBlocks.parse(TestData.asset("voice-blocks.txt").readText())
        println("${b.size} faults of ${b.voices.size} voices")
        assertTrue("every voice has a name the app knows: ${b.voices}", b.voices.all { Regex("piper [a-z]+ \\d+|pocket \\d|phonon [\\w-]+|words (british|american)").matches(it) })
    }

    @Test
    fun twoRecordingsAreAboutAsLoud() {
        fun tone(loud: Float, n: Int = 16_000) = FloatArray(n) { (loud * 1.414f * sin(2 * PI * 200 * it / 16_000)).toFloat() }
        val soft = tone(0.01f) + FloatArray(16_000)
        val even = EvenVolume.of(soft, 16_000)
        assertEquals(EvenVolume.LOUD, EvenVolume.loudness(even, 16_000), 0.01f)
        assertTrue("the silence stays silent", even.drop(17_000).all { abs(it) < 1e-3f })
        assertEquals("what is loud comes down", EvenVolume.LOUD, EvenVolume.loudness(EvenVolume.of(tone(0.3f), 16_000), 16_000), 0.01f)
        val click = tone(0.02f).also { it[8000] = 0.9f }
        assertTrue("a click does not decide, and does not burst", EvenVolume.of(click, 16_000).let { x -> x.all { abs(it) <= 1f } && EvenVolume.loudness(x, 16_000) > 0.05f })
        val empty = FloatArray(16_000)
        assertSame("nothing was said", empty, EvenVolume.of(empty, 16_000))
    }
}

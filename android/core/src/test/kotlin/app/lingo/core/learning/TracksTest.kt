package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.AccentTarget
import app.lingo.core.speech.Breaths
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.Habit
import app.lingo.core.speech.Hesitation
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.Meeting
import app.lingo.core.speech.Phone
import app.lingo.core.speech.Pronouncer
import app.lingo.core.speech.SentencePlanner
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.Spoken
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Stress
import app.lingo.core.speech.Witness
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sounds, rhythm, joining, melody and the strong syllable each have a track of their own (P1-05). A word that somebody looked for, a pause where the
 * sense allows one, "gonna", or the way they say it in Leeds may show in one of them and is held against nobody in the others: no debt, nothing
 * to review, no lower mark.
 */
class TracksTest {
    private val speech = ConnectedSpeech(TestData.lexicon)

    private fun judged(text: String, s: Spoken) = s.judged(text, Spoken.gaps()) as SpeechAssessment.Assessed

    /** Everything that a sentence of a talk leaves behind as something to work on. */
    private fun debts(a: SpeechAssessment.Assessed, setting: Setting = Setting.CONVERSATION): Set<String> =
        (EvidenceMaker.fromSpeech(a, setting, 0) + EvidenceMaker.fromLinks(LinksHeard.of(speech, a), a.text, setting, 0)).filter { it.outcome < 1.0 }.map { it.skillId }.toSet()

    private fun apart(a: SpeechAssessment.Assessed) = LinksHeard.of(speech, a).apart.map { it.first + " " + it.second }
    private fun close(what: String, a: Int, b: Int, by: Int) = assertTrue("$what: $a and $b", abs(a - b) <= by)
    private fun noLower(what: String, before: Int, now: Int, by: Int = 2) = assertTrue("$what: $now instead of $before", now >= before - by)

    // -- pauses ----------------------------------------------------------------------------------

    /** The sense allows a stop before the word with this number: a new idea, a comma, or somebody who begins to do something. */
    private val fine = listOf(
        "I took my old coat and I went out for a walk." to 5,
        "I stayed at home all day because it was raining." to 6,
        "After lunch, we can call Ana." to 2,
        "If you want I can help you with the bags." to 3,
        "In the morning I like to drink a big coffee." to 3,
        "We had a nice dinner and then we went to bed." to 5,
        "Come in and sit down please." to 2,
        "She said that he was very tired after work." to 2,
        "The bus was late so they walked to the station." to 4,
    )

    @Test
    fun aPauseBetweenTwoIdeasCostsNothing() {
        for ((text, at) in fine) {
            val whole = judged(text, Spoken.plainly(text))
            for (ms in listOf(400, 900, 2500)) {
                val a = judged(text, Spoken.plainly(text, mapOf(at to ms)))
                val what = "$text, $ms ms before “${a.words[at].word}”"
                assertEquals(what, Breaths.Stop.IDEA, Breaths.stops(a)[at])
                assertEquals(what, debts(whole), debts(a))
                assertTrue("$what: ${apart(a)}", apart(a).isEmpty())
                noLower("$what, sounds", whole.scores.pronunciation, a.scores.pronunciation)
                noLower("$what, how fluent", whole.scores.fluency, a.scores.fluency)
                noLower("$what, melody", whole.scores.rhythmAndMelody, a.scores.rhythmAndMelody)
                noLower("$what, all of it", whole.scores.overall, a.scores.overall)
                assertTrue("$what: ${a.fluency.pace}", a.fluency.pace >= FluencyResult.Pace.NATURAL || a.fluency.pace == whole.fluency.pace)
                assertEquals("the pause itself is still measured", 1, a.fluency.pauses)
            }
        }
        for ((what, some) in listOf("between two ideas" to fine[0], "in the middle of one" to search[0])) println("a pause $what costs, by its length: " + listOf(0, 300, 600, 1000, 2000, 3000).joinToString("; ") { ms ->
            judged(some.first, Spoken.plainly(some.first, if (ms == 0) emptyMap() else mapOf(some.second to ms))).let { a -> "$ms ms: sounds ${a.scores.pronunciation}, fluency ${a.scores.fluency}, melody ${a.scores.rhythmAndMelody}, all ${a.scores.overall}, ${a.fluency.pace}" }
        })
    }

    /** Here somebody looks for a word, in the middle of an idea. */
    private val search = listOf(
        "I took my old coat and I went out for a walk." to 3, "She is in the kitchen with my brother now." to 4, "We can open an old window if you want." to 4, "They live in a small house near the beach." to 4, "I usually eat at home on Sunday evening." to 4,
    )

    @Test
    fun lookingForAWordStaysInTheRhythm() {
        for ((text, at) in search) {
            val whole = judged(text, Spoken.plainly(text))
            for (ms in listOf(500, 1200, 2500)) {
                val a = judged(text, Spoken.plainly(text, mapOf(at to ms)))
                val what = "$text, $ms ms before “${a.words[at].word}”"
                assertEquals(what, Breaths.Stop.SEARCH, Breaths.stops(a)[at])
                noLower("$what, sounds", whole.scores.pronunciation, a.scores.pronunciation)
                assertTrue("$what: ${apart(a)}", apart(a).isEmpty())
                // The pauses have a name of their own. Nothing else is owed because of one.
                assertEquals(what, emptySet<String>(), debts(a) - "mel.pauses")
                assertTrue("half a second is nobody's problem", ms > 900 || "mel.pauses" !in debts(a))
                assertTrue("$what: whoever thinks is not slow (${a.fluency.pace})", a.fluency.pace > FluencyResult.Pace.VERY_SLOW)
            }
        }
    }

    /** One stop is a word that did not come; a stop after every word is a way of talking, and then the joining is what is missing. */
    @Test
    fun wordByWordIsNoHesitation() {
        val text = "I live in an old apartment."
        val a = judged(text, Spoken.plainly(text, (1..5).associateWith { 340 }))
        assertTrue(Breaths.stops(a).values.all { it == Breaths.Stop.PIECES })
        assertTrue("${apart(a)}", apart(a).size >= 3)
        assertTrue("mel.link" in debts(a) && "mel.pauses" in debts(a))
        // A short silence that is no pause belongs to the joining, as before.
        val b = judged(text, Spoken.plainly(text, mapOf(4 to 140)))
        assertTrue("${apart(b)}", "an old" in apart(b))
    }

    @Test
    fun whatASilenceIs() {
        fun stop(text: String, before: String): Breaths.Pauses {
            val w = SpokenText.words(text)
            val at = w.indexOf(before)
            return Breaths.pauses(judged(text, Spoken.plainly(text, mapOf(at to 500))))
        }
        for ((text, before) in listOf(
            "I live in a small town near the sea." to "small", "She is waiting at home with the kids." to "home", "Can you call me after lunch today?" to "me", "We have to turn it off right now." to "off", "He was very happy with the new job." to "happy", "I want to buy a new phone." to "buy", "They walked in the park for an hour." to "the", "We know more of that old story." to "that", "It is too hot to go out now." to "too",
        )) assertEquals("$text, before “$before”", 1, stop(text, before).broken.size)
        for ((text, before) in listOf("If you want I can help you tomorrow." to "i", "We went to the beach but it was cold." to "but", "I was at home when you called me." to "when", "I think he knows my older sister." to "he", "The problem is that he never calls." to "that", "You can stay here if you like." to "if", "Could you open the window now please?" to "please"))
            stop(text, before).let { assertEquals("$text, before “$before”", listOf(0, 1, 0), listOf(it.broken.size, it.natural, it.doubtful)) }
        // Nobody can say whether these break something, so nobody is blamed, and nobody is praised either.
        for ((text, before) in listOf("I went to the market with my sister." to "with", "My favourite kind of food is pizza." to "of", "We had dinner at a small place." to "dinner", "You should not do that again today." to "that", "He looked as if he knew me." to "if")) {
            stop(text, before).let { assertEquals("$text, before “$before”", listOf(0, 1, 1), listOf(it.broken.size, it.natural, it.doubtful)) }
            val a = judged(text, Spoken.plainly(text, mapOf(SpokenText.words(text).indexOf(before) to 1500)))
            assertEquals(SoundDiagnosis.Reading.UNKNOWN, SoundDiagnosis.melody(a)["mel.pauses"])
        }
    }

    // -- the sounds of somebody who thinks ----------------------------------------------------------

    @Test
    fun umIsNoWord() {
        for (w in "um umm uhm uh uhh er err erm hm hmm mm mhm ah eh huh oh Um Hmm".split(' ')) assertTrue(w, Hesitation.isOne(w))
        for (w in "hum mum her am uncle ham the a he ohm mute whom room".split(' ')) assertFalse(w, Hesitation.isOne(w))
        // Said as Portuguese says it, and as English does.
        for ((text, arpa) in listOf(
            "Um, I think so." to "AH M | (300) AY | TH IH NG K | S OW", "Um, I think so." to "AA N | (300) AY | TH IH NG K | S OW", "Uh, I think so." to "EH | (300) AY | TH IH NG K | S OW", "I, um, eat a lot." to "AY | (300) EH M | (300) IY T | AH | L AA T",
            "Hmm, I think so." to "HH M | (300) AY | TH IH NG K | S OW", "Oh, I think so." to "AA | (300) AY | TH IH NG K | S OW",
        )) {
            val a = judged(text, Spoken(arpa))
            val um = a.words.single { Hesitation.isOne(it.word) }
            assertNull("$text as $arpa: no mark", um.score)
            assertTrue("and nothing to look at", um.sounds.isEmpty() && SoundDiagnosis.issues(um).isEmpty())
            assertEquals("$text as $arpa", emptySet<String>(), debts(a))
            assertEquals("not counted among the words", a.words.size - 1, CallSummary.of(listOf(SpokenTurn(text, a, null)), TestData.lexicon).judgedWords)
            assertTrue("joined to nothing", speech.of(text).links.none { Hesitation.isOne(speech.of(text).words[it.after]) || Hesitation.isOne(speech.of(text).words[it.after + 1]) })
        }
        assertEquals("only thinking is nothing to judge", true, Spoken("AH M").judged("Um.") is SpeechAssessment.NotAssessed)
    }

    /** An "um" and a second start are no other sentence: the attempt is worth the same, and nobody has to say it all again. */
    @Test
    fun aSecondStartTakesNothingFromAnAttempt() {
        fun matched(target: String, heard: String) = SpokenAnswer.compare(target, heard).matched
        assertEquals(1.0, matched("I think so.", "Um, I think so."), 0.0)
        assertEquals(1.0, matched("I want to go home.", "I, I want to go go home"), 0.0)
        assertEquals(1.0, matched("I want to go home.", "I want, uh, I want to go home"), 0.0)
        assertEquals(1.0, matched("I want to go home.", "I want to go home, I want to go home"), 0.0)
        assertEquals(1.0, matched("I want to go home.", "I wanna go home"), 0.0)
        assertEquals("what the sentence has twice is said twice", 1.0, matched("Knock knock, who is there?", "Knock knock who is there"), 0.0)
        assertTrue("and once is not twice", matched("Knock knock, who is there?", "Knock who is there") < 1.0)
        assertTrue("another word is still another word", matched("I want to go home.", "I want to stay home") < 1.0)
        assertEquals(true, SpokenAnswer.arrived("I want to go home.", "I want to go home, um"))
        val c = SpokenAnswer.compare("She works here every single day.", "Um, she she works here every single day", "works")
        assertTrue(c.hasKey && c.keyAt == 1 && c.extra.isEmpty())
    }

    /** Read aloud with an "um" or a second start in the middle, where the sentence on the screen has none: that is no vowel after a T, and no sound of another word. */
    @Test
    fun thinkingInTheMiddleOfASentenceThatIsRead() {
        val wrong = ArrayList<String>()
        var suspected = 0
        // What the judge would say, if it did not ask where the vowel stands.
        val witness = object : Witness {
            override fun slip(i: Int, habit: Habit, ratio: Double, ear: FloatArray?) = Unit
            override fun vowel(i: Int, before: Boolean, ratio: Double) {
                if (ratio > (if (before) Spoken.habits.vowelBefore else Spoken.habits.vowelAfter).sure) suspected++
            }
        }
        for ((text, arpa) in listOf(
            "She kept the gift at home." to "SH IY | K EH P T | (200) AH M | (260) DH AH | G IH F T | AE T | HH OW M", "She kept the gift at home." to "SH IY | K EH P T | AH:300 | (260) DH AH | G IH F T | AE T | HH OW M", "I bought a big cake." to "AY | B AA T | AH | B IH G | (240) AH M | (240) K EY K",
            "I bought a big cake." to "AY | B AA T | AH | (300) AH | B IH G | K EY K", "I want to go home." to "AY | W AA N T | (300) AY | W AA N T | T AH | G OW | HH OW M", "I want to go home." to "AY | (240) AY | W AA N T | T AH | G OW | HH OW M",
            "The school is next to a park." to "DH AH | (300) EH M | (200) S K UW L | IH Z | N EH K S T | T AH | AH | P AA R K", "We live near the beach." to "W IY | L IH | (200) L IH V | N IY R | DH AH | B IY CH", "My sister works at night." to "M AY | S IH S T ER | W ER K S | (300) AH M | (300) AE T | N AY T",
        )) {
            val a = Spoken(arpa).judged(text, Spoken.gaps(), witness = witness)
            println("$text as $arpa: " + when (a) {
                is SpeechAssessment.NotAssessed -> a.reason.name
                is SpeechAssessment.Assessed -> "${a.scores.pronunciation}, " + a.words.flatMap { w -> SoundDiagnosis.issues(w).map { it.message } + listOfNotNull(w.score?.takeIf { it < 75 }?.let { "${w.word} $it" }) }
            })
            if (a is SpeechAssessment.Assessed) debts(a).let { d -> if (d.any { it != "mel.pauses" }) wrong += "$text as $arpa: $d" }
        }
        println("$suspected vowels stood where Portuguese could have put one")
        assertTrue("$suspected", suspected >= 2)
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /**
     * "Plastic-uh … cup" is how Portuguese ends a word, also before a pause, and it is short. The same "uh" held until the next word comes is somebody
     * thinking. The first of these was taken for the second for a while: it was heard in people who read aloud, and thought of nothing.
     */
    @Test
    fun aShortVowelBeforeAPauseIsNoHesitation() {
        val wrong = ArrayList<String>()
        for ((text, arpa) in listOf(
            "She kept the gift at home." to "SH IY | K EH P T AH:%d | (300) DH AH | G IH F T | AE T | HH OW M", "I like the plastic cup." to "AY | L AY K | DH AH | P L AE S T IH K AH:%d | (400) K AH P", "We like fresh fish." to "W IY | L AY K | F R EH SH AH:%d | (300) F IH SH",
            "My dog can swim." to "M AY | D AO G AH:%d | (700) K AE N | S W IH M", "Is the train late?" to "IH Z | DH AH | T R EY N AH:%d | (300) L EY T", "She kept the gift at home." to "SH IY | K EH P T AH:%d | DH AH | G IH F T | AE T | HH OW M",
        )) for ((ms, told) in listOf(60 to true, 80 to true, 120 to true, 260 to false, 320 to false, 500 to false)) {
            val heard = ArrayList<Int>()
            val a = Spoken(arpa.format(ms)).judged(text, Spoken.gaps(), witness = object : Witness {
                override fun slip(i: Int, habit: Habit, ratio: Double, ear: FloatArray?) = Unit
                override fun vowel(i: Int, before: Boolean, ratio: Double) = Unit
                override fun lasts(i: Int, vowel: Phone, near: Int, held: Int, quiet: Int) { heard += held }
            }) as SpeechAssessment.Assessed
            if (a.words.any { w -> w.sounds.any { it.extraVowel == SoundResult.ExtraVowel.AFTER } } != told) wrong += "$text, $ms ms (heard as $heard): ${if (told) "nothing was said" else "somebody thinks, and is told of a vowel"}"
            for (h in heard) close("$text, how long it was", ms, h, maxOf(40, ms / 6))
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** Nobody thinks with an "ee", and before an S the length of a vowel says nothing: "big-ee" and "eschool" are told however long they are. */
    @Test
    fun bigueeAndEschoolAreHeardHoweverLong() {
        val missed = ArrayList<String>()
        for ((text, arpa) in listOf("I like the big cake." to "AY | L AY K | DH AH | B IH G IY:%d | (300) K EY K", "We work late." to "W IY | W ER K IY:%d | (300) L EY T", "That school is big." to "DH AE T | EH:%d S K UW L | IH Z | B IH G", "We like Spain." to "W IY | L AY K | IH:%d S P EY N"))
            for (ms in listOf(60, 120, 260, 320)) {
                val a = Spoken(arpa.format(ms)).judged(text, Spoken.gaps()) as? SpeechAssessment.Assessed
                if (a == null || a.words.none { w -> w.sounds.any { it.extraVowel != null } }) missed += "$text, $ms ms"
            }
        assertTrue(missed.joinToString("; "), missed.isEmpty())
    }

    // -- reductions, and other people's English -------------------------------------------------------

    private fun blamed(text: String, arpa: String, accent: AccentTarget = AccentTarget.ANY, first: Spoken = Spoken(arpa)): String {
        val a = first.judged(text, accent = accent, second = Spoken(arpa)) as? SpeechAssessment.Assessed ?: return "$text as $arpa was not judged"
        val low = a.words.filter { it.score != null && it.score!! < 75 }.map { "${it.word} ${it.score}" }
        return (a.words.flatMap { w -> SoundDiagnosis.issues(w).map { it.message } } + low).joinToString("; ").let { if (it.isEmpty()) "" else "$text as $arpa: $it" }
    }

    /** "Have" without its V and "with" without its TH: natives say so as soon as nobody hands them a page. What the judge is sure of counts there too, and read aloud every word does. */
    @Test
    fun whatEverybodyBlursInPassingIsHeldAgainstNobody() {
        val text = "We have a small dog with us."
        val a = judged(text, Spoken.plainly(text))
        fun without(sure: Boolean, vararg last: String) = a.copy(words = a.words.map { w ->
            if (w.word.lowercase() !in last) w else w.copy(score = 48, sounds = w.sounds.mapIndexed { i, s -> if (i < w.sounds.lastIndex) s else s.copy(score = 10, verdict = SoundVerdict.MISSING, certain = sure) })
        })
        fun told(x: SpeechAssessment) = (x as SpeechAssessment.Assessed).words.filter { SoundDiagnosis.issues(it).isNotEmpty() }.map { it.word.lowercase() }
        val talk = without(false, "have", "with", "dog")
        assertEquals("read aloud", listOf("have", "dog", "with"), told(talk))
        val eased = InPassing.eased(talk) as SpeechAssessment.Assessed
        assertEquals("in talk only the word that means something", listOf("dog"), told(eased))
        for (w in listOf("have", "with")) assertNull("$w is shown, and was not judged", eased.words.single { it.word.lowercase() == w }.score)
        assertEquals(48, eased.words.single { it.word.lowercase() == "dog" }.score)
        assertEquals("one debt instead of three", 1, EvidenceMaker.fromSpeech(eased, Setting.CONVERSATION, 0).count { it.outcome < .5 })
        assertEquals("the marks of the sentence stay", talk.scores, eased.scores)
        assertEquals("what the judge is sure of", listOf("have", "dog", "with"), told(InPassing.eased(without(true, "have", "with", "dog"))))
        // "And-uh" is somebody thinking more often than not, "dog-uh" is not.
        val vowels = a.copy(words = a.words.map { w -> if (w.word.lowercase() !in setOf("have", "dog")) w else w.copy(sounds = w.sounds.mapIndexed { i, s -> if (i < w.sounds.lastIndex) s else s.copy(extraVowel = SoundResult.ExtraVowel.AFTER) }) })
        assertEquals(listOf("dog"), told(InPassing.eased(vowels)))
        assertSame("nothing to ease, nothing changed", a, InPassing.eased(a))
    }

    /** What the recogniser writes as one word is judged as people say it, not as the one line of the dictionary has it. */
    @Test
    fun reducedFormsAreGoodEnglish() {
        val wrong = listOf(
            "I'm gonna call him." to "AY M | G AH N AH | K AA L | HH IH M", "I'm gonna call him." to "AY M | G AA N AH | K AA L | IH M", "I'm gonna call him." to "AY M | G OW N AH | K AA L | HH IH M", "I wanna go home." to "AY | W AA N AH | G OW | HH OW M", "I wanna go home." to "AY | W AH N AH | G OW | HH OW M",
            "I gotta go home." to "AY | G AA D AH | G OW | HH OW M", "It's kinda cold here." to "IH T S | K AY N D AH | K OW L D | HH IY R", "It's kinda cold here." to "IH T S | K AY N AH | K OW L D | HH IY R", "Lemme see it now." to "L EH M IY | S IY | IH T | N AW", "Gimme a minute please." to "G IH M IY | AH | M IH N AH T | P L IY Z",
            "I used to live here." to "AY | Y UW S | T AH | L IH V | HH IY R", "I used to live here." to "AY | Y UW S T | T AH | L IH V | HH IY R", "You are supposed to wait." to "Y UW | ER | S AH P OW S | T AH | W EY T", "I used your phone." to "AY | Y UW Z D | Y AO R | F OW N",
            "I dunno what to do." to "AY | D AH N OW | W AH T | T AH | D UW", "Get outta the car." to "G EH T | AW D AH | DH AH | K AA R", "Yeah, I think so." to "Y EH | AY | TH IH NG K | S OW", "Yeah, I think so." to "Y EH AH | AY | TH IH NG K | S OW", "I went home cause I was tired." to "AY | W EH N T | HH OW M | K AH Z | AY | W AH Z | T AY ER D",
        ).map { (t, s) -> blamed(t, s) }.filter { it.isNotEmpty() }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun otherPeoplesEnglishIsGoodEnglish() {
        val wrong = listOf(
            "Her car is near the water." to "HH AH | K AA | IH Z | N IY R | DH AH | W AA T AH", "Her car is near the water." to "HH ER | K AA R | IH Z | N IY R | DH AH | W AA D ER", "I can't have a bath now." to "AY | K AA N T | HH AE V | AH | B AA TH | N AW", "What is on your schedule?" to "W AH T | IH Z | AA N | Y ER | SH EH JH UW L",
            "I like either of them." to "AY | L AY K | AY DH ER | AH V | DH EH M", "The new one comes on Tuesday." to "DH AH | N Y UW | W AH N | K AH M Z | AA N | CH UW Z D EY", "We were going to bed." to "W IY | W ER | G OW IH N | T AH | B EH D", "I often see them there." to "AY | AA F AH N | S IY | AH M | DH EH R",
            "I can tell him the answer." to "AY | K AH N | T EH L | IH M | DH IY | AA N S AH", "She ate a tomato for lunch." to "SH IY | EH T | AH | T AH M AA T OW | F ER | L AH N CH", "Get a better bottle of water." to "G EH D | AH | B EH D ER | B AA D AH L | AH V | W AA D ER", "I saw him last week." to "AY | S AA | IH M | L AA S | W IY K",
            "Are you sure about it?" to "AA | Y UW | SH AO | AH B AW T | IH T", "Are you sure about it?" to "AA R | Y UW | SH ER | AH B AW D | IH T", "He married her there." to "HH IY | M AE R IY D | HH ER | DH EH R", "He married her there." to "HH IY | M EH R IY D | HH AH | DH EH",
            "It was a clear night." to "IH T | W AH Z | AH | K L IY R | N AY T", "Stay here this year." to "S T EY | HH IH R | DH IH S | Y IY R", "He was not conscious of it." to "HH IY | W AH Z | N AA T | K AA N CH AH S | AH V | IH T", "I want some more of it." to "AY | W AA N T | S AH | M AO R | AH V | IH T", "It came from me." to "IH T | K EY M | F R AH | M IY", "A lot of men said so." to "AH | L AA T | AH B | M EH N | S EH D | S OW", "I had lunch at home." to "AY | HH AE D | L AH N SH | AE T | HH OW M", "Harry is at home now." to "HH AE R IY | IH Z | AE T | HH OW M | N AW",
            "Harry is at home now." to "HH EH R IY | IH Z | AE T | HH OW M | N AW", "Say something nice." to "S EY | S AH M TH IY NG | N AY S", "It is a good question." to "IH T | IH Z | AH | G UH D | K W EH S SH AH N", "You and I have to go." to "Y AH | AH N | AY | HH AE F | T AH | G OW",
        ).map { (t, s) -> blamed(t, s) }.filter { it.isNotEmpty() }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        // They are accepted because somebody grew up with them, and not because everything is.
        assertTrue(blamed("I think so.", "AY | S IH NG K | S OW").isNotEmpty())
    }

    /**
     * "Haf to", "im Paris", "goin' to": where words meet, sounds give way, and whoever is that natural is never corrected. The first ear knows the text and
     * writes what the dictionary has; so it must do when only the second one hears it.
     */
    @Test
    fun connectedSpeechIsGoodEnglish() {
        val said = listOf(
            "We have to go home now." to "W IY | HH AE F | T UW | G OW | HH OW M | N AW", "She has to work today." to "SH IY | HH AE S | T UW | W ER K | T AH D EY", "He knows all of people." to "HH IY | N OW Z | AO L | AH F | P IY P AH L",
            "The house is in Paris." to "DH AH | HH AW S | IH Z | IH M | P EH R IH S", "Seven people came home." to "S EH V AH M | P IY P AH L | K EY M | HH OW M", "I work on Fridays." to "AY | W ER K | AA M | F R AY D IY Z", "I'm not at home." to "AY N | N AA T | AE T | HH OW M",
            "He is trying to sleep." to "HH IY | IH Z | T R AY IH N | T UW | S L IY P", "Read the review again." to "R EH D | DH AH | R IH V Y UW | AH G EH N", "That is a good idea." to "DH AE T | IH Z | AH | G UH D | AY D IH AH", "They were at home." to "DH EH | W ER | AE T | HH OW M",
            "We will go home now." to "W IY | L | G OW | HH OW M | N AW", "The bread will be ready." to "DH AH | B R EH D | AH L | B IY | R EH D IY", "I would like some water." to "AY | D | L AY K | S AH M | W AA T ER",
            "There was fresh snow today." to "DH EH R | W AA Z | F R EH SH | Z N OW | T AH D EY",
        )
        // What is not there at all is heard by the first ear, or by nobody.
        val shorter = listOf("will", "would")
        val wrong = said.flatMap { (t, s) -> listOf(blamed(t, s), if (shorter.any { it in t }) "" else blamed(t, s, first = Spoken.plainly(t)).let { if (it.isEmpty()) "" else "heard by one ear: $it" }) }.filter { it.isNotEmpty() }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** What the app takes for right when both ears hear it is right when only one does: "been" as in "seen", "again" as in "rain", "bath" with the vowel of "father". */
    @Test
    fun anotherGoodWayIsGoodForEitherEar() {
        val wrong = listOf(
            "I have been there." to "AY | HH AE V | B IY N | DH EH R", "Say it again now." to "S EY | IH T | AH G EY N | N AW", "I need a bath now." to "AY | N IY D | AH | B AA TH | N AW",
            "Get a better job now." to "G EH T | AH | B EH D ER | JH AA B | N AW", "They were not here." to "DH EY | W AH | N AA T | HH IY R",
        ).map { (t, s) -> blamed(t, s, first = Spoken.plainly(t)) }.filter { it.isNotEmpty() }
        assertTrue(wrong.joinToString("; "), wrong.isEmpty())
        assertTrue("nobody says “ship” like that", blamed("The ship is here.", "DH AH | SH IY P | IH Z | HH IY R", first = Spoken.plainly("The ship is here.")).isNotEmpty())
    }

    /** The same change where nothing calls for it is a slip still, and "thin" was never a way of saying "thing". */
    @Test
    fun whatGivesWayDoesSoForAReason() {
        val missed = listOf(
            "They have a dog." to "DH EY | HH AE F | AH | D AO G", "I like ten dogs." to "AY | L AY K | T EH M | D AO G Z", "It is a big thing." to "IH T | IH Z | AH | B IH G | TH IH N", "You can bring it." to "Y UW | K AE N | B R IH N | IH T",
            "We feel good." to "W IY | F IH L | G UH D", "They eat at home." to "DH EY | IH T | AE T | HH OW M", "I like the snow." to "AY | L AY K | DH AH | Z N OW",
            "Will you come home?" to "IH L | Y UW | K AH M | HH OW M",
        ).filter { (t, s) -> blamed(t, s).isEmpty() }.map { it.first }
        assertTrue("nothing was said about: $missed", missed.isEmpty())
        // Over a pause nothing meets: "I have … to think" has a V, and "I have it in … Paris" an N.
        fun f(pause: Int) = Meeting.twins("have", TestData.lexicon.find("have")!!.pronunciations.first().sounds, 2, Phone.T.takeIf { pause < 250 })
        assertEquals(setOf(Phone.F) to emptySet<Phone>(), f(0) to f(600))
        for (w in listOf("thing", "bring", "king", "spring")) assertFalse(w, Meeting.ing(w, TestData.lexicon.find(w)!!.pronunciations.first().sounds))
        for (w in listOf("going", "nothing", "being", "morning")) assertTrue(w, Meeting.ing(w, TestData.lexicon.find(w)!!.pronunciations.first().sounds))
    }

    /** "I'd like" is good, and "I ud like" is a "would" without its W, which a whole lesson is about. */
    @Test
    fun theShortFormsHideNoSlip() {
        val missed = listOf(
            "I would like some water." to "AY | UW D | L AY K | S AH M | W AA T ER", "I would like some water." to "AY | UH D | L AY K | S AH M | W AA T ER", "It will rain today." to "IH T | IY UW | R EY N | T AH D EY", "I will go home now." to "AY | UW L | G OW | HH OW M | N AW",
            // Three of 33 Brazilians read "and we will go meet her" as "and we go meet her".
            "We will go home now." to "W IY | G OW | HH OW M | N AW", "I would like some water." to "AY | L AY K | S AH M | W AA T ER",
        ).filter { (t, s) -> blamed(t, s).isEmpty() }.map { "${it.first} as ${it.second}" } +
            // The first ear knows how "I'm" is written; it is the second one that hears the N.
            listOf("I'm a teacher." to "AY N | AH | T IY CH ER", "I'm Ana." to "AY N | AE N AH", "I'm pretty sure." to "AY N | P R IH T IY | SH UH R").filter { (t, s) -> blamed(t, s, first = Spoken.plainly(t)).isEmpty() }.map { it.first }
        assertTrue("nothing was said about: $missed", missed.isEmpty())
        val wrong = listOf("I would like some water." to "AY | W UH D | L AY K | S AH M | W AA T ER", "I'm going home now." to "AY N | G OW IH NG | HH OW M | N AW", "It would be nice." to "IH T | AH D | B IY | N AY S").map { (t, s) -> blamed(t, s) }.filter { it.isNotEmpty() }
        assertTrue(wrong.joinToString("; "), wrong.isEmpty())
    }

    /** One vowel too many is one mistake: "at eschool" is said to nobody as "at-uh" and "eschool". And two of the same are one sound only while nobody stops between them. */
    @Test
    fun oneThingIsToldOnce() {
        val a = judged("We are at school now.", Spoken("W IY | AA R | AE T | IH S K UW L | N AW"))
        assertEquals(listOf("school"), a.words.filter { w -> w.sounds.any { it.extraVowel != null } }.map { it.word })
        fun some(pause: String) = blamed("We need some more.", "W IY | N IY D | S AH M | $pause M AO R", first = Spoken("W IY | N IY D | S AH M | $pause M AO R"))
        assertEquals("", some(""))
    }

    /** "I kept a REcord" and "please reCORD it", "where do you live" and "live music": whatever it means there, it may be said like that. */
    @Test
    fun aWordWithTwoReadingsMayBeSaidAsItIsMeant() {
        val book = TestData.homographs
        val pronouncer = Pronouncer(TestData.lexicon, book)
        val refused = ArrayList<String>()
        for (w in book.all) for (r in book.readings(w)) {
            val words = SpokenText.words(r.example)
            val at = words.indexOfFirst { it.equals(w, true) }
            fun ways(p: Pronouncer) = p.variants(words, at, AccentTarget.ANY).map { v -> v.pronunciation.sounds.joinToString(" ") { it.phone.name } }.toSet()
            val taken = ways(pronouncer)
            if (r.said.sounds.joinToString(" ") { it.phone.name } !in taken) refused += "$w as ${r.said} in “${r.example}”: only $taken"
            (ways(Pronouncer(TestData.lexicon)) - taken).let { if (it.isNotEmpty()) refused += "$w was accepted as $it, and is no longer" }
        }
        for (w in listOf("adult", "address", "detail", "finance", "research", "garage")) for (p in book.settled(w).orEmpty())
            if (pronouncer.variants(w, null, AccentTarget.ANY).none { it.pronunciation == p }) refused += "$w as $p"
        assertTrue("${refused.size}:\n${refused.joinToString("\n")}", refused.isEmpty())
    }

    // -- the strong syllable and the focus are taught, and nobody is marked by them ---------------------

    @Test
    fun theStrongSyllableOfALearnerIsNobodysBusiness() {
        for (text in listOf("I kept a record of the call.", "Please record the call.", "The hotel is comfortable.", "My photograph is in the kitchen.")) for (ms in listOf(80, 220)) {
            val strong = TestData.lexicon.find(SpokenText.words(text).maxBy { it.length })!!.pronunciations.first().sounds
            // Another syllable is the long one, as in "HOtel" and "comforTAble".
            val s = Spoken(SpokenText.words(text).joinToString(" | ") { w -> TestData.lexicon.find(w)!!.pronunciations.first().sounds.joinToString(" ") { it.phone.name + if (it.phone.isVowel && it.stress <= 0) ":$ms" else "" } })
            val a = judged(text, s)
            assertTrue(a.words.all { it.stressCorrect == null && it.stressedSyllable == null })
            for (setting in Setting.entries) assertTrue("$text, ${strong.size}", EvidenceMaker.fromSpeech(a, setting, 0).none { it.skillId == "mel.stress" })
        }
    }

    /** "I asked for TWO tickets" and "I asked for two TICKETS" are both right, each somewhere. The plan of a sentence proposes one, and holds the other against nobody. */
    @Test
    fun anotherFocusIsNoMistake() {
        val text = "I asked for two tickets for the show."
        val planner = SentencePlanner(Stress(TestData.lexicon, TestData.homographs), speech)
        assertEquals("show", planner.of(text).let { it.words[it.focus!!].text })
        val all = listOf(0, 3, 4, 7).map { at -> judged(text, Spoken.plainly(text, peak = at)) }
        for (a in all) for (setting in listOf(Setting.READING, Setting.CONVERSATION)) assertEquals(emptySet<String>(), debts(a, setting))
        for (a in all) close("sounds", all.first().scores.pronunciation, a.scores.pronunciation, 3)
        // The last word is strong and short: its last consonant cuts the way down. Somebody who really goes up is still heard.
        val cut = "I would like a piece of cake."
        assertEquals(emptySet<String>(), debts(judged(cut, Spoken.plainly(cut, peak = 6)), Setting.READING))
    }

    /** Every track a sentence can say something about, so that a new one is not added without somebody asking what it takes from the others. */
    @Test
    fun whichTracksASentenceTouches() {
        val touched = HashSet<String>()
        for (text in TestData.bank.sentences.filter { it.words in 6..9 }.shuffled(kotlin.random.Random(3)).take(60).map { it.english }) {
            if (SpokenText.words(text).any { TestData.lexicon.find(it) == null }) continue
            for (pauses in listOf(emptyMap(), mapOf(2 to 300, 3 to 300), (1..8).associateWith { 300 })) for (pace in listOf(60, 90, 240)) {
                val a = Spoken.plainly(text, pauses.filterKeys { it < SpokenText.words(text).size }, pace).judged(text, Spoken.gaps()) as? SpeechAssessment.Assessed ?: continue
                touched += EvidenceMaker.fromSpeech(a, Setting.READING, 0).map { it.skillId } + EvidenceMaker.fromLinks(LinksHeard.of(speech, a), text, Setting.READING, 0).map { it.skillId }
                assertEquals(Strictness.NORMAL, a.strictness)
            }
        }
        assertEquals(setOf("mel.link", "mel.slow", "mel.fast", "mel.pauses", "mel.expressive", "mel.question", "mel.statement"), touched.filter { it.startsWith("mel.") }.toSet())
    }
}

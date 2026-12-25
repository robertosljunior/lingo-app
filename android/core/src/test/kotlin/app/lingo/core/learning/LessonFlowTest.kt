package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.AccentTarget
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.LinkKind
import app.lingo.core.speech.Pronouncer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Lessons are mostly sentences and talk, and they change with the learner. Tendencies, not a script. */
class LessonFlowTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private val spoken = setOf(
        StepKind.WORDS, StepKind.CHUNK, StepKind.SAY_SENTENCE, StepKind.LINKED, StepKind.SHADOW, StepKind.FIX_SENTENCE, StepKind.GAP, StepKind.RECALL, StepKind.ANSWER, StepKind.MINI_CALL,
    )

    private fun lesson(skill: Skill, seed: Int, kid: Boolean = false, previous: String? = null) = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(
        ModuleFactory.Request(skill, if (kid) 1.4 else 2.6, kid, 1_800_000_000_000, listOf(OwnExample("I have hungry now", "I am hungry now")), slips = 2, previousShape = previous),
    )

    /** Plays a lesson; [skillOf] says how well a sentence comes out on each try. */
    private fun play(m: LearningModule, seed: Int, score: (Step, Random) -> Int?): Pair<List<Step>, LessonFlow> {
        val r = Random(seed)
        val f = LessonFlow(m, speech, r)
        val seen = ArrayList<Step>()
        while (true) {
            val s = f.current ?: break
            seen += s
            assertTrue("never ends", seen.size < 40)
            val words = s.text.split(' ').filter { it.length > 3 }.map { w -> w.lowercase().trim { !it.isLetter() } }
            f.next(StepResult(score(s, r), words.shuffled(r).take(2), better = null))
        }
        return seen to f
    }

    /** A sound that came out after something was told about it is asked for in a sentence nobody has trained: twice in a lesson, and only when it did come out. */
    @Test
    fun whatWasMendedIsAskedForElsewhere() {
        val new = TestData.bank.sentences.filter { it.words in 5..8 }.take(4)
        val m = LearningModule("snd.th-1", "snd.th", "TH", "", emptyList(), List(5) { Step(StepKind.SAY_SENTENCE, "This is the sentence number $it here.", sentenceId = 90_000 + it) } + Step(StepKind.MINI_CALL, "call"), 2, 1)
        for (seed in 0 until 20) {
            val f = LessonFlow(m, speech, Random(seed))
            assertTrue("not mended yet", f.next(StepResult(60, listOf("this"), elsewhere = new[0]))!!.text != new[0].english)
            val g = LessonFlow(m, speech, Random(seed))
            val asked = ArrayList<Step>()
            var i = 0
            while (g.current?.kind == StepKind.SAY_SENTENCE || g.current?.kind == StepKind.LINKED) {
                val s = g.next(StepResult(92, elsewhere = new[i++ % 4])) ?: break
                if (s.sentenceId == new[(i - 1) % 4].id) {
                    asked += s
                    assertEquals(new[(i - 1) % 4].portuguese, s.translation)
                    assertTrue("the learner is told why: ${g.remark}", "som" in g.remark!!)
                }
            }
            assertEquals("twice in a lesson", 2, asked.size)
            assertTrue("and what was said there is no longer new", g.sentencesSaid.containsAll(asked.map { it.sentenceId!! }))
        }
    }

    @Test
    fun lessonsAreMostlySentencesAndTalk() {
        var words = 0
        var all = 0
        for (s in Skills.all) for (seed in 0 until 6) {
            val (steps, _) = play(lesson(s, seed, kid = seed % 2 == 1), seed) { _, r -> 40 + r.nextInt(60) }
            val said = steps.filter { it.kind in spoken }
            words += said.count { it.kind == StepKind.WORDS }
            all += said.size
            assertTrue("${s.id}: ${said.map { it.kind }}", said.count { it.kind == StepKind.WORDS } <= said.size / 3)
            assertTrue(s.id, said.any { it.kind == StepKind.ANSWER })
            // Only a word round is allowed to be made of single words.
            said.filter { it.kind !in setOf(StepKind.WORDS, StepKind.MINI_CALL) }.forEach { assertTrue("${s.id} ${it.kind} '${it.text}'", ' ' in it.text.trim()) }
        }
        println("isolated words are ${100 * words / all}% of what is said")
        assertTrue(words < all * 0.12)
    }

    @Test
    fun thereIsNoFixedRecipe() {
        val s = Skills["snd.th"]!!
        val shapes = HashSet<List<StepKind>>()
        var previous: String? = null
        repeat(30) { i ->
            val m = lesson(s, i, previous = previous)
            assertFalse(m.shape == previous)
            previous = m.shape
            shapes += m.steps.map { it.kind }
        }
        assertTrue("${shapes.size}", shapes.size >= 5)
        assertTrue(shapes.map { it.first() }.toSet().size >= 3)
    }

    @Test
    fun whoeverDoesWellIsNotDrilled() {
        for (seed in 0 until 40) {
            val m = lesson(Skills["snd.r"]!!, seed)
            val (steps, _) = play(m, seed) { _, _ -> 93 }
            assertTrue(steps.none { it.kind == StepKind.CHUNK })
            assertTrue(steps.size <= m.steps.size + 4)
        }
    }

    @Test
    fun aWordIsIsolatedOnlyToGoBackIntoItsSentence() {
        var zooms = 0
        for (seed in 0 until 60) {
            val (steps, _) = play(lesson(Skills["snd.ih_iy"]!!, seed), seed) { _, r -> 45 + r.nextInt(40) }
            // Nobody plans to say a word alone: it happens only after somebody tripped on it.
            assertTrue(lesson(Skills["snd.ih_iy"]!!, seed).steps.none { it.kind == StepKind.WORDS })
            steps.forEachIndexed { i, s ->
                // A slow chunk is a sentence shortened on purpose for somebody who is struggling.
                if (s.kind == StepKind.CHUNK && !s.slow || s.kind == StepKind.WORDS) {
                    zooms++
                    val rest = steps.drop(i + 1).firstOrNull { it.kind != StepKind.CHUNK && it.kind != StepKind.WORDS }
                    val piece = s.text.lowercase()
                    assertTrue("'$piece' then '${rest?.text}'", rest != null && piece in rest.text.lowercase())
                }
            }
            steps.filter { it.kind == StepKind.SAY_SENTENCE }.groupBy { it.text }.forEach { (t, n) -> assertTrue("$t repeated ${n.size}", n.size <= 3) }
        }
        assertTrue("$zooms", zooms > 30)
    }

    @Test
    fun ownAnswersAreGivenBackCorrected() {
        val m = lesson(Skills["grm.past"]!!, 2)
        val f = LessonFlow(m, speech, Random(1))
        while (f.current!!.kind != StepKind.ANSWER) f.next(StepResult(90))
        val next = f.next(StepResult(said = "Yesterday I go to the beach", better = "Yesterday I went to the beach."))!!
        assertEquals(StepKind.FIX_SENTENCE, next.kind)
        assertEquals("Yesterday I went to the beach.", next.text)
        assertTrue(f.remark != null)
    }

    @Test
    fun unclearAudioIsAskedAgainOnceWithoutBlame() {
        val f = LessonFlow(lesson(Skills["snd.h"]!!, 3), speech, Random(1))
        while (f.current!!.kind != StepKind.SAY_SENTENCE) f.next(StepResult(90))
        val text = f.current!!.text
        assertEquals(text, f.next(StepResult(null))!!.text)
        assertTrue(f.remark != null)
        assertFalse(f.next(StepResult(null))?.text == text)
    }

    @Test
    fun theTeacherDoesNotRepeatItselfAndEasesOff() {
        var eased = 0
        for (seed in 0 until 40) {
            val m = lesson(Skills["snd.ae"]!!, seed)
            val r = Random(seed)
            val f = LessonFlow(m, speech, r)
            val said = ArrayList<String>()
            while (f.current != null) {
                f.next(StepResult(40, f.current!!.text.lowercase().split(' ').take(1)))
                f.remark?.let { said += it }
            }
            assertEquals("$said", said.size, said.toSet().size)
            if (said.any { "encurtar" in it || "menores" in it }) eased++
        }
        assertTrue("$eased", eased >= 20)
    }

    @Test
    fun piecesSoundLikeSomethingPeopleSay() {
        assertEquals("think about it", Chunks.around("I will think about it, but not today.", "think"))
        assertEquals(listOf("When I was young", "I lived near the sea"), Chunks.split("When I was young, I lived near the sea."))
        assertEquals(listOf("Come here now."), Chunks.split("Come here now."))
        val hanging = setOf("the", "a", "an", "my", "your", "to", "of", "and")
        var bad = 0
        var n = 0
        for (s in TestData.bank.sentences.shuffled(Random(3)).take(3000)) {
            for (c in Chunks.split(s.english)) {
                assertTrue("$c / ${s.english}", c in s.english)
                n++
                if (c.lowercase().split(' ').last() in hanging && !s.english.trimEnd('.', '!', '?').endsWith(c)) bad++
            }
        }
        println("pieces ending in a hanging word: $bad of $n")
        assertTrue(bad < n / 50)
    }

    // -- connected speech ------------------------------------------------------------------------

    @Test
    fun wordsStickTogetherLikeInRealSpeech() {
        assertEquals("Pick‿it‿up.", speech.of("Pick it up.").marked)
        assertEquals("I wanna go‿out.", speech.of("I want to go out.").let { it.marked.replace("want‿to", "wanna") })
        assertEquals("I wanna go out.", speech.of("I want to go out.").everyday)
        assertEquals("I'm gonna eat.", speech.of("I'm going to eat.").everyday)
        assertNull(speech.of("I'm going to the beach.").everyday)
        // The word that follows decides, wherever it is in the sentence.
        assertEquals("I hafta go because I wanna eat and I'm going to the store.", speech.of("I have to go because I want to eat and I'm going to the store.").everyday)
        for (x in listOf("I'm going to Lisbon.", "We are going to school.", "He got to the station late.", "What kind of music is it?", "They don't know.")) assertNull(x, speech.of(x).everyday)
        assertNull("nobody can tell a place from a plan here", speech.of("I'm going to work.").everyday)
        assertEquals("I'm gonna work on it.", speech.of("I'm going to work on it.").everyday)
        assertEquals("I’m gonna call her.", speech.of("I’m going to call her.").everyday)
        assertEquals("Didja see it? I dunno.", speech.of("Did you see it? I don't know.").sounding)
        assertEquals("Doncha like it?", speech.of("Don't you like it?").sounding)
        assertEquals("I mishya, and I wanna see you.", speech.of("I miss you, and I want to see you.").sounding)
        assertEquals(LinkKind.BLEND, speech.of("Did you see that?").links.first().kind)
        assertTrue("a pause breaks the link", speech.of("No, it isn't.").links.none { it.after == 0 })
        val linked = TestData.bank.sentences.count { speech.of(it.english).links.size >= 2 }
        println("$linked of ${TestData.bank.sentences.size} sentences have two links or more")
        assertTrue(linked > TestData.bank.sentences.size / 3)
    }

    @Test
    fun naturalSpeechIsNeverAMistake() {
        val p = Pronouncer(TestData.lexicon)
        fun said(w: String, next: String?, previous: String?) = p.variants(w, next, AccentTarget.ANY, previous).map { v -> v.pronunciation.sounds.joinToString(" ") { it.phone.name } }
        assertTrue("W AA N" in said("want", "to", "I"))
        assertTrue("AH" in said("to", "go", "want"))
        assertTrue("D IH JH" in said("did", "you", null))
        assertTrue("UW" in said("you", "see", "did"))
        assertTrue("B IH" in said("big", "game", "a"))
        assertTrue("M IH SH" in said("miss", "you", "I"))
        assertTrue("a quick D between vowels", "G EH D" in said("get", "it", null))
        // "Going to" melts only when a plan follows.
        fun going(x: String) = x.split(' ').let { w -> p.variants(w, w.indexOf("going"), AccentTarget.ANY) }.map { v -> v.pronunciation.sounds.joinToString(" ") { it.phone.name } }
        assertTrue("G AH N" in going("i'm going to call her"))
        assertFalse("G AH N" in going("i'm going to lisbon"))
        // Linking is no excuse for the sounds people came to train.
        assertFalse(said("think", "about", "I").any { it.startsWith("S") || it.startsWith("T ") })
        assertFalse(said("tea", "is", "the").any { it.startsWith("CH") })
    }

    @Test
    fun aSentenceDisappearsLittleByLittle() {
        val s = "I have to work tomorrow, but I can come on Sunday."
        assertEquals(s, Veil.of(s, 0))
        val less = Veil.of(s, 1)
        assertTrue(less, less.count { it == Veil.GAP } in 4..20 && less.startsWith("I have to") && less.length == s.length)
        assertEquals("I ____ ___ ____ ________, ___ ___ ___ ____ ___ ______.", Veil.of(s, 2).replace(" _ ", " ___ "))
    }

    /** The first try from memory failed, the sentence came back to the screen, and the second try read it: that is no "de cabeça". */
    @Test
    fun whatWasReadWasNotRemembered() {
        val m = LearningModule("snd.th-1", "snd.th", "TH", "", emptyList(), listOf(Step(StepKind.SAY_SENTENCE, "They walk home together after school.", sentenceId = 1), Step(StepKind.MINI_CALL, "call")), 2, 1)
        fun veiled(seed: Int) = LessonFlow(m, speech, Random(seed)).takeIf { it.next(StepResult(95))?.veil == 1 }
        val seeds = (0 until 80).filter { veiled(it) != null }
        assertTrue("${seeds.size}", seeds.size > 10)
        for (seed in seeds) {
            val read = veiled(seed)!!
            assertEquals("$seed", StepKind.MINI_CALL, read.next(StepResult(95, read = true))!!.kind)
            assertEquals(setOf("They walk home together after school."), read.owed)
            assertTrue(read.remark.orEmpty(), Regex("De cabeça|Sem ler").containsMatchIn(read.remark.orEmpty()).not())
            val known = veiled(seed)!!
            assertEquals("$seed", Veil.MOST, known.next(StepResult(95))!!.veil)
            assertTrue(known.owed.isEmpty())
        }
        val recall = LearningModule("snd.th-1", "snd.th", "TH", "", emptyList(), listOf(Step(StepKind.RECALL, "I think about it.", sentenceId = 3), Step(StepKind.MINI_CALL, "call")), 2, 1)
        assertEquals(setOf("I think about it."), LessonFlow(recall, speech, Random(1)).also { it.next(StepResult(95, read = true)) }.owed)
        assertTrue(LessonFlow(recall, speech, Random(1)).also { it.next(StepResult(95)) }.owed.isEmpty())
    }

    /** "Essa a gente vê de novo outro dia" is a promise, and what is promised is written down. */
    @Test
    fun promisesAreKept() {
        var promises = 0
        for (seed in 0 until 80) {
            val r = Random(seed)
            val f = LessonFlow(lesson(Skills["snd.ae"]!!, seed), speech, r)
            while (f.current != null) {
                val s = f.current!!
                f.next(StepResult(30 + r.nextInt(60), s.text.lowercase().split(' ').take(1), read = s.veil > 0 && r.nextBoolean()))
                if (Regex("outro dia|na revisão|aparece de novo").containsMatchIn(f.remark.orEmpty())) {
                    promises++
                    assertTrue("$seed: ${s.text}", s.text in f.owed)
                }
            }
            assertTrue("$seed", f.owed.size <= 3)
        }
        assertTrue("$promises", promises > 15)
    }

    private fun one(step: Step, vararg results: StepResult): LessonFlow {
        val f = LessonFlow(LearningModule("snd.th-1", "snd.th", "TH", "", emptyList(), listOf(step), 2, 1), speech, Random(1))
        for (r in results) {
            assertTrue("it is asked for again", f.current != null)
            f.next(r)
        }
        assertNull("and then the lesson is over", f.current)
        return f
    }

    /**
     * Which answers bring a sentence back (P2-02). A mistake that counts was heard and judged, twice, or was forgotten. Nothing is held
     * against anybody because of noise, silence or a sentence that the app took for another one.
     */
    @Test
    fun onlyAMistakeThatCountsComesBack() {
        val read = Step(StepKind.SHADOW, "They walk home together.", sentenceId = 1)
        val gap = Step(StepKind.GAP, "She works here every day.", options = listOf("She ____ here every day."), answer = "works", sentenceId = 2)
        val recall = Step(StepKind.RECALL, "I think about it.", sentenceId = 3)
        val noise = StepResult(null)
        val other = StepResult(null, other = true)
        val missed = StepResult(95, key = KeyWord.Verdict.MISSED)
        fun owed(f: LessonFlow) = f.owed.toList() to f.unheard.size
        for ((name, f, expected) in listOf(
            Triple("wrong twice", one(read, StepResult(40), StepResult(45)), listOf(read.text) to 0),
            Triple("better, and not there yet", one(read, StepResult(40), StepResult(75)), listOf(read.text) to 0),
            Triple("mended", one(read, StepResult(40), StepResult(90)), emptyList<String>() to 0),
            Triple("right", one(read, StepResult(90)), emptyList<String>() to 0),
            Triple("skipped", one(read, StepResult(skipped = true)), emptyList<String>() to 0),
            Triple("noise twice", one(read, noise, noise), emptyList<String>() to 1),
            Triple("another sentence twice", one(read, other, other), emptyList<String>() to 1),
            Triple("noise, and then right", one(read, noise, StepResult(90)), emptyList<String>() to 0),
            Triple("noise, and then wrong", one(read, noise, StepResult(40)), listOf(read.text) to 0),
            Triple("the wrong form twice", one(gap, missed, missed), listOf(gap.text) to 0),
            Triple("the wrong form once", one(gap, missed, StepResult(90, key = KeyWord.Verdict.SAID)), emptyList<String>() to 0),
            Triple("forgotten", one(recall, StepResult(95, read = true)), listOf(recall.text) to 0),
            Triple("remembered", one(recall, StepResult(95)), emptyList<String>() to 0),
        )) assertEquals(name, expected, owed(f))
    }

    /** The last page tells what was written down, and nothing else. */
    @Test
    fun theLastPagePromisesNothingElse() {
        assertEquals("Nada desta aula ficou para a revisão.", LessonEnd(emptyList(), 0).line)
        assertNull(LessonEnd(emptyList(), 0).note)
        assertTrue("amanhã" in LessonEnd(listOf("a"), 0).line && "2 frases" in LessonEnd(listOf("a", "b"), 0).line)
        assertTrue(LessonEnd(emptyList(), 2).note!!.startsWith("2 frases ficaram sem avaliação"))
    }

    /** What went well comes back with less to read, one rung at a time; what was forgotten is not drilled. */
    @Test
    fun whatGoesWellIsSaidWithoutReading() {
        var climbs = 0
        for (seed in 0 until 60) {
            val (steps, _) = play(lesson(Skills["snd.r"]!!, seed), seed) { _, _ -> 93 }
            val veiled = steps.filter { it.veil > 0 }
            assertTrue("$seed", veiled.count { it.veil == 1 } <= 1)
            steps.zipWithNext { a, b -> if (b.veil > 0) assertTrue("$seed: ${a.veil} ${b.veil}", a.text == b.text && b.veil == a.veil + 1) }
            climbs += veiled.count { it.veil == Veil.MOST }
            val (hard, _) = play(lesson(Skills["snd.r"]!!, seed), seed) { st, _ -> if (st.veil > 0) 40 else 93 }
            assertTrue(hard.none { it.veil == Veil.MOST })
        }
        assertTrue("$climbs", climbs in 15..58)
    }
}

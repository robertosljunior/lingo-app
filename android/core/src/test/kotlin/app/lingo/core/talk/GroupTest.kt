package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.remindedLines
import app.lingo.core.content.Decency
import app.lingo.core.people.People
import app.lingo.core.scenario.ScriptLine
import app.lingo.core.scenario.Audience
import app.lingo.core.scenario.Bustle
import app.lingo.core.scenario.GroupFactory
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.Join
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Place
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Recipe
import app.lingo.core.scenario.ScenarioFactory
import app.lingo.core.scenario.SoundBook
import app.lingo.core.speech.SpokenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GroupTest {
    /** Read in the lab, from the real model: a name written twice, the same goodbye twice, and the learner's own words in another mouth. */
    @Test
    fun whatTheModelWritesTwiceIsSaidOnce() {
        fun read(heard: String, raw: String) = GroupLines(listOf(People["marcus"], People["elena"]), "Caio", heard).let { l -> l.add(raw) + l.rest() }.map { it.who!!.name to it.text }
        assertEquals(listOf("Marcus" to "Okay, Caio.", "Elena" to "Good talk today.", "Marcus" to "Take care."), read("No, thank you.", "Marcus: Okay, Caio.\nElena: Elena: Good talk today.\n**Marcus:** Marcus: Take care."))
        assertEquals(listOf("Marcus" to "Bye, Caio.", "Elena" to "Talk soon.", "Elena" to "Bye, Caio."), read("Bye!", "Marcus: Bye, Caio.\nElena: Talk soon.\nMarcus: Bye, Caio.\nElena: Bye, Caio."))
        assertEquals(listOf("Elena" to "Good work, Caio."), read("No, that was everything.", "Marcus: No, that was everything.\nElena: Good work, Caio."))
        assertEquals("this one goes both ways", listOf("Marcus" to "See you next Monday!"), read("See you next Monday!", "Marcus: See you next Monday!"))
        assertEquals("a name inside a line is somebody who is spoken to", listOf("Marcus" to "Be nice, Elena: it's a good plan."), read("Yes.", "Marcus: Be nice, Elena: it's a good plan."))
    }

    /** What people do is not read aloud by their voice; a laugh is a laugh. */
    @Test
    fun nobodySaysWhatSomebodyDoes() {
        val lines = GroupLines(listOf(People["grace"], People["sofia"]), "Caio", "I'm tired")
        val said = lines.add("Grace: Which day can you leave, Caio? [Caio looks at his calendar, trying to find a slot.]\nSofia: [laughs] Take your time! [She smiles] We can wait.\n") + lines.rest()
        assertEquals(listOf("Which day can you leave, Caio?", "Take your time!", "We can wait."), said.map { it.text })
        assertTrue(said[1].laugh)
    }

    private val book = TestData.groups
    private val invites = Regex("[?]|[{]name[}]|\\b([Tt]ell us|[Ss]ay)\\b")
    private val answers = listOf(
        "Yes, I think so.", "No, I don't like it.", "I want to build a castle because it is safe.", "I like cheese and chicken.", "What do you think?", "My brother is very funny and we always play together after school.", "Maybe.",
        "I went to the beach with my family last year and we ate fish.", "It's a good idea.", "Can you repeat, please?", "I don't understand.", "The cat did it!", "I am sad today.", "I love it!", "Two.",
    )

    private fun plays(g: GroupScene): List<Pair<List<String>, GroupTalk>> = g.casts.flatMap { c -> List(6) { seed -> c to GroupTalk(g, c.map { People[it] }, "Ana", Random(seed), meaning = TestData.meaning) } }

    /** Everything said in one call, with a learner who answers anything at all. */
    private fun play(t: GroupTalk, r: Random, silent: Boolean = false): List<Cue> {
        val out = ArrayList(t.open())
        repeat(40) { i ->
            val a = if (silent) t.silence(1 + i % 2) else t.answer(answers.random(r))
            out += a.cues
            if (a.ends) return out
        }
        error("a call that never ends")
    }

    @Test
    fun everySceneIsWellFormed() {
        assertTrue("only ${book.scenes.size} scenes", book.scenes.size >= 30)
        assertEquals("two scenes share an id", book.scenes.size, book.scenes.map { it.situation.id }.toSet().size)
        for (g in book.scenes) {
            val id = g.situation.id
            assertTrue("$id is too short", g.beats.size >= 5)
            assertEquals(id, 3, g.situation.goals.size)
            assertTrue(id, g.situation.words.size in 4..6 && g.situation.mission.endsWith("."))
            for (c in g.casts) {
                assertTrue("$id has an unknown person in $c", c.size in 2..3 && c.all { p -> People.cast.any { it.id == p } })
                assertTrue("$id: nobody plays C", c.size == 2 || g.beats.any { b -> b.lines.any { it.who == 'C' } })
                if (g.situation.audience == Audience.ADULT) assertTrue("$id is for adults and has a child", c.none { People[it].child })
            }
            g.beats.forEachIndexed { i, b ->
                val end = b.lines.filter { it.text.isNotEmpty() && it.who != '!' }.takeLast(3)
                assertTrue("$id, beat $i ends with a line that may be dropped", end.last().who != 'C')
                assertTrue("$id, beat $i leaves nothing to answer: ${end.last().text}", end.any { invites.containsMatchIn(it.text) })
                assertTrue("$id, beat $i starts by cutting somebody", b.lines.first { it.who != '!' }.join == Join.AFTER)
                b.lines.filter { it.who != '!' }.forEach { l -> assertTrue("$id: too long to say at once: ${l.text}", SpokenText.words(l.text).size <= 40) }
            }
        }
    }

    @Test
    fun everyCallMakesSenseUntilTheEnd() {
        val r = Random(5)
        val said = HashMap<String, HashSet<String>>()
        for (g in book.scenes) for ((c, t) in plays(g)) for (cues in listOf(play(t, r), play(GroupTalk(g, c.map { People[it] }, "Ana", Random(9), meaning = TestData.meaning), r, silent = true))) {
            for (q in cues) {
                assertFalse("${g.situation.id}: hole left in ${q.text}", q.text.contains('{') || q.text.contains('}') || q.text.contains('['))
                assertTrue("${g.situation.id}: nothing happens", q.text.isNotEmpty() || q.laugh || q.sound != null)
                if (g.situation.audience != Audience.ADULT) assertTrue("not for children: ${q.text}", Decency.fits(q.text, child = true))
            }
            c.forEach { p -> assertTrue("${g.situation.id}: $p says almost nothing", cues.count { it.who?.id == p && it.text.isNotEmpty() } >= 2) }
            assertTrue("${g.situation.id}: nobody talks over anybody", cues.any { it.join != Join.AFTER && it.sound == null })
            said.getOrPut(g.situation.id) { HashSet() } += cues.joinToString("\n") { it.text }
        }
        // The same scene is never the same call.
        said.forEach { (id, v) -> assertTrue("$id repeats itself: ${v.size}", v.size >= 10) }
    }

    /** A word without a pronunciation would disappear from the voice without anybody noticing. */
    @Test
    fun everyWordCanBeSpoken() {
        val texts = book.scenes.flatMap { g -> g.beats.flatMap { b -> b.lines + b.echoes.map { it.line } }.filter { it.who != '!' }.map { it.text } + g.choices.values.flatten() } +
            TestData.book.situations.flatMap { it.lines } + spokenInScenes().map { it.second } + People.cast.flatMap { it.greetings } + People.cast.map { it.name + " " + it.cityInEnglish } + People.bonds.mapNotNull { it.title }
        fun knows(w: String) = w in TestData.lexicon || w.lowercase() in Names.known
        val unknown = texts.flatMap { t -> SpokenText.words(Names.respell(t.replace(Regex("\\{[^}/]*}('s)?"), " "), ::knows)).map { it to t } }.filter { (w, _) -> !knows(w) }.groupBy({ it.first.lowercase() }, { it.second })
        assertTrue("no pronunciation for ${unknown.map { (w, t) -> "$w (${t.first().take(60)})" }.joinToString("; ")}", unknown.isEmpty())
    }

    /** Everything the people of the scenes may say besides their lines, and whether children play them. */
    private fun spokenInScenes(): List<Pair<Boolean, String>> = TestData.book.situations.flatMap { s ->
        val t = TestData.book.talk(s.id)!!
        (t.easier + t.reactions.flatten().map { it.text } + t.remindedLines().map { it.second } + t.facts.map { it.answer } + t.words.flatMap { listOf(it.word, it.simple) } + t.surprise!!).map { (s.audience != Audience.ADULT) to it }
    } + book.scenes.flatMap { g -> (g.words.flatMap { listOf(it.word, it.simple) } + g.facts.map { ScriptLine.parse(it.answer).text.replace("{who}", "my mother") }).map { (g.situation.audience != Audience.ADULT) to it } }

    @Test
    fun everythingAddedToTheScenesFitsWhoPlaysThem() {
        spokenInScenes().filter { it.first }.forEach { (_, t) -> assertTrue("not for children: $t", Decency.fits(t, child = true)) }
        for (g in book.scenes) assertTrue(g.situation.id, g.goals.size == 3 && g.goals.all { it.size == 3 } && g.words.size >= 2)
    }

    /** "Good question! I think so, yes" to a question nobody understood is what made the talk feel deaf. */
    @Test
    fun nobodyPretendsToKnow() {
        val r = Random(3)
        for (g in book.scenes) repeat(12) {
            val t = GroupTalk(g, g.casts.random(r).map { People[it] }, "Ana", r, meaning = TestData.meaning)
            t.open()
            val a = t.answer(listOf("What time does the museum close on Mondays?", "Why is the sky green over there?", "Where did your cousin buy that?").random(r)).cues.joinToString(" ") { it.text }
            assertFalse("${g.situation.id}: $a", Regex("I think so, yes|I'd say yes|Probably").containsMatchIn(a))
        }
    }

    /** Asked what the scene tells the learner to ask, somebody there knows. */
    @Test
    fun friendsAnswerAboutTheScene() {
        var asked = 0
        for (g in book.scenes) for (f in g.facts) for (q in f.questions) {
            val t = GroupTalk(g, g.casts.first().map { People[it] }, "Ana", Random(2), meaning = TestData.meaning)
            t.open()
            assertTrue("${g.situation.id}: ${f.from}", f.from in 1..g.beats.size && f.questions.all { x -> g.facts.any { it.from == 1 && x in it.questions } })
            repeat(f.from - 1) { t.answer("I think it is a good idea for me") }
            val said = t.answer(q).cues.joinToString(" ") { it.text }
            val answer = ScriptLine.parse(f.answer).text.substringAfterLast('}').trim(' ', '.', ',')
            assertTrue("${g.situation.id}: $q -> $said", answer in said)
            asked++
        }
        assertTrue("$asked", asked > 70)
    }

    @Test
    fun friendsExplainHardWords() {
        val g = book.scenes.first { it.situation.title == "Voo atrasado" }
        val t = GroupTalk(g, g.casts.first().map { People[it] }, "Ana", Random(1), meaning = TestData.meaning)
        t.open()
        val a = t.answer("What does delayed mean?")
        assertTrue(a.cues.first().text, "later than it should be" in a.cues.first().text && a.note?.portuguese == "atrasado" && a.slow)
        assertTrue(a.cues.last().text, "?" in a.cues.last().text)
    }

    @Test
    fun wordsOutsideTheDictionaryAreStillSpoken() {
        fun knows(w: String) = w in TestData.lexicon || w.lowercase() in Names.known
        assertEquals("Who can summarize it? The post woman has goose bumps.", Names.respell("Who can summarise it? The postwoman has goosebumps.", ::knows))
        assertEquals("I love Aoife's soup, Tom.", Names.respell("I love Aoife's soup, Tom.", ::knows))
        // Names as a kind English speaker would say them.
        for ((name, sounds) in listOf("Thiago" to "T IY AA G OW", "L\u00e9o" to "L EH OW", "Let\u00edcia" to "L EY T IY S IY AH", "Guilherme" to "G IY L Y EY R M EY", "Renan" to "HH EY N AA N", "Yuri" to "IY UW R IY"))
            assertEquals(name, sounds, Names.read(name)!!.sounds.joinToString(" ") { it.phone.name })
        assertEquals("ʒ oʊ aʊ n", Names.read("João")!!.sounds.joinToString(" ") { it.symbol })
        assertEquals("l \u02c8 \u025b \u0259 \u028a", Names.symbols(Names.read("L\u00e9o")!!, british = true))
        assertEquals("m \u02c8 e \u026a", Names.symbols(Names.read("Mei")!!, british = false))
        assertEquals("m \u02c8 e \u026a z", Names.symbols(Names.possessive(Names.read("Mei")!!), british = false))
    }

    @Test
    fun peopleAreSheOrHe() {
        val g = book.scenes.first { it.situation.title == "Segredos engraçados" }
        fun first(vararg who: String) = GroupTalk(g, who.map { People[it] }, "Ana", Random(1), meaning = TestData.meaning).open().first { it.text.isNotEmpty() }.text
        assertTrue(first("tom", "dorothy"), "has Mum ever told you about the time she " in first("tom", "dorothy"))
        assertTrue(first("mei", "noah"), "has Noah ever told you about the time he " in first("mei", "noah"))
    }

    @Test
    fun reactionsFollowWhatWasSaid() {
        val g = book.scenes.first { it.situation.title == "Uma pizza para todos" }
        fun first(answer: String) = GroupTalk(g, listOf(People["mei"], People["noah"]), "Leo", Random(1), meaning = TestData.meaning).let { t -> t.open(); t.answer(answer).cues.first() }
        assertEquals("Yes! I love you, Leo!", first("I like pineapple on my pizza").text)
        assertEquals("Mei", first("I like cheese and tomato").who!!.name)
        val t = GroupTalk(g, listOf(People["mei"], People["noah"]), "Leo", Random(1), meaning = TestData.meaning)
        t.open()
        assertTrue(t.answer("Can you say that again please?").let { it.slow && it.cues.single().text.contains("pizza") })
    }

    /** Read in a scene: "The best present you've ever got?" "A book from my sister." "I was thinking the same." */
    @Test
    fun whatSomebodyTellsAboutThemselvesIsNoOpinion() {
        for ((title, said) in listOf("Festa surpresa" to listOf("We can do it at my house.", "I can bring the music.", "Say you are at the dentist.", "She is sleeping now.", "A book from my sister."), "Voo atrasado" to listOf("It says three hours.", "Let's play cards.", "Eight hours, at the hospital."))) for (seed in 1..12) {
            val g = book.scenes.first { it.situation.title == title }
            val t = GroupTalk(g, g.casts.first().map { People[it] }, "Leo", Random(seed), meaning = TestData.meaning)
            t.open()
            val last = said.map { t.answer(it) }.last().cues.first().text
            assertFalse("$title: $last", listOf("the same", "agree", "Good answer", "interesting", "got it").any { it in last })
        }
    }

    @Test
    fun childrenDoNotCallTheirParentsByName() {
        assertEquals("Dad", People.names("zoe", "marcus"))
        assertEquals("Marcus", People.names("mei", "marcus"))
        assertEquals("Mum", People.names("tom", "dorothy"))
        val g = book.scenes.first { "marcus" in it.casts.flatten() && it.situation.title == "Corrida de kart" }
        val lines = List(8) { play(GroupTalk(g, listOf(People["marcus"], People["zoe"]), "Leo", Random(it), meaning = TestData.meaning), Random(it)) }.flatten().filter { it.who?.id == "zoe" }.map { it.text }
        assertTrue(lines.none { "Marcus" in it })
        assertTrue(lines.any { "Dad" in it })
    }

    @Test
    fun theLinesOfAModelFindTheirOwners() {
        val cast = listOf(People["mei"], People["noah"])
        val g = GroupLines(cast, "Ana", "I like it", Random(3))
        val raw = "Mei: Hi, Ana! We are ready.\nNoah: [laughs] No way! She is never ready.\n**Mei:** Be nice, Noah: it's Ana's turn. What do you want to build?\nAna: I want a castle.\nMei: Great!"
        val cues = raw.chunked(7).flatMap(g::add) + g.rest()
        assertEquals(listOf("Mei", "Mei", "Noah", "Noah", "Mei", "Mei"), cues.map { it.who!!.name })
        assertTrue(cues.first { it.who!!.id == "noah" }.laugh)
        assertTrue(g.overstepped)
        assertTrue("spoke for the learner: ${cues.map { it.text }}", cues.none { it.text.contains("castle") || it.text == "Great!" })
        assertTrue(cues.none { it.text.contains("Mei") || it.text.contains('*') || it.text.contains('[') })
        assertEquals("Be nice, Noah: it's Ana's turn.", cues[4].text)
    }

    @Test
    fun repeatingTheLearnerIsNotSpeakingForThem() {
        val g = GroupLines(listOf(People["priya"], People["rohan"]), "Ana", "My mom makes great feijoada", Random(3))
        val cues = g.add("Priya: Feijoada sounds wonderful!\nAna: My mom makes great feijoada.\nRohan: I want some!\n") + g.rest()
        assertFalse(g.overstepped)
        assertEquals(listOf("Feijoada sounds wonderful!", "I want some!"), cues.map { it.text })
        val t = GroupTalk(book.scenes.first(), listOf(People["mei"], People["noah"]), "Ana", Random(1), meaning = TestData.meaning)
        assertTrue(t.invite(People["mei"]).let { it.who!!.name == "Noah" && it.text.endsWith("?") && "Ana" in it.text || "?" in it.text })
        assertFalse(t.leaving("Bye!"))
        assertTrue(listOf("I don't understand", "Can you repeat, please?", "Slower, please").all(t::lost) && !t.lost("I lost my keys at the beach"))
        val all = generateSequence { t.moment().takeIf { it.isNotEmpty() } }.toList()
        assertEquals(book.scenes.first().beats.size, all.size)
        assertTrue(t.leaving("Okay, I have to go. Bye!") && !t.leaving("I said bye to my friend at the airport and I cried a lot"))
        assertTrue(listOf("Are you real?", "are you a robot", "Are you all real people?").all { Prompts.areYouReal.containsMatchIn(it) } && !Prompts.areYouReal.containsMatchIn("Are you really tired?"))
    }

    @Test
    fun childrenAreNeverCalledAloneByAdults() {
        val f = ScenarioFactory(TestData.book, Random(4))
        repeat(300) { assertFalse(f.next(PlayerContext(2.5, isChild = false)).person.child) }
        val met = List(300) { f.next(PlayerContext(1.8, isChild = true)) }
        assertTrue(met.any { it.person.child })
        // Nobody wants a dentist of nine.
        met.filter { it.person.child }.forEach { s -> assertTrue("${s.person.name} as ${s.situation.partnerRole}", s.situation.audience == Audience.KID || Regex("friend|classmate|teammate|neighbour|flatmate").containsMatchIn(s.situation.partnerRole)) }
    }

    @Test
    fun suggestionsSuitTheLearner() {
        val f = GroupFactory(book, Random(2))
        val kid = f.suggestions(PlayerContext(1.5, true), 8)
        assertEquals(8, kid.map { it.situation.id }.toSet().size)
        assertTrue(kid.none { it.situation.audience == Audience.ADULT })
        assertTrue(f.suggestions(PlayerContext(3.0, false), 12).none { it.situation.audience == Audience.KID })
        assertTrue(f.suggestions(PlayerContext(3.0, false), 5).all { it.isGroup && it.cast.size >= 2 })
    }

    @Test
    fun ownScenesGatherPeopleWhoKnowEachOther() {
        val f = GroupFactory(book, Random(6))
        repeat(60) {
            val adult = f.company(3, PlayerContext(3.0, false))
            assertEquals(3, adult.toSet().size)
            assertFalse(adult.first().child)
            val kid = f.company(2, PlayerContext(1.5, true), People["zoe"])
            assertTrue(People["zoe"] in kid && People.bond(kid[0].id, kid[1].id) != null)
        }
        val s = Prompts.situation(Prompts.SceneDraft("Pedra", "Construir.", "a block game", "a player", "the others", listOf("a", "b", "c"), listOf("x"), "Hi! What are we building?"), 2.0, "custom-1")
        val own = GroupScene.improvised(app.lingo.core.scenario.Scenario(s, "zoe", opener = "", others = listOf("noah")))
        // The language model plays all but the first line; without it both of them take turns with lines that fit any subject.
        val free = GroupTalk(own.onlyOpening(), listOf(People["zoe"], People["noah"]), "Leo", Random(1), meaning = TestData.meaning)
        assertEquals("Hi! What are we building?", free.open().single().text)
        assertTrue(free.moment().isEmpty())
        val t = GroupTalk(own, listOf(People["zoe"], People["noah"]), "Leo", Random(1), meaning = TestData.meaning)
        assertEquals("Hi! What are we building?", t.open().single().text)
        val answers = generateSequence { t.answer("I want a castle with a red door") }.take(20).toList()
        assertEquals(s.lines.size, answers.indexOfFirst { it.ends } + 1)
        assertEquals(setOf("Zoe", "Noah"), answers.takeWhile { !it.ends }.flatMap { it.cues }.mapNotNull { it.who?.name }.toSet())
    }

    @Test
    fun theModelIsToldWhoIsWho() {
        val s = GroupFactory(book, Random(2)).cast(book.scenes.first { it.situation.title == "Domingo em família" }, PlayerContext(2.0, false), "dorothy")
        val p = Prompts.group(s, Learner("Ana", false, 2.4))
        assertTrue(p, "For Tom, Dorothy is \"my mum\". For Dorothy, Tom is \"my son\"." in p && "Tom never says \"Dorothy\", but \"Mum\"." in p)
        assertTrue(p, "The note for Dorothy says: \"You are a retired postwoman" in p)
        assertTrue("too long: ${p.length}", p.length < 5200)
    }

    @Test
    fun everySituationHasTheSoundOfItsPlace() {
        val places = TestData.book.situations.associate { it.title to Place.of(it.place, it.domain) }
        println(TestData.book.situations.joinToString("\n") { "${places[it.title]} <- ${it.place}" })
        fun at(words: String) = TestData.book.situations.first { words in it.place }.let { places.getValue(it.title) }
        assertEquals(Place.AIRPORT, at("lost luggage desk"))
        assertEquals(Place.PLANE, at("a long flight"))
        assertEquals(Place.SUPERMARKET, at("a supermarket"))
        assertEquals(Place.MARKET, at("a street market"))
        assertEquals(Place.STREET, at("a busy street in the old town"))
        assertEquals(Place.OFFICE, at("an office on a Monday"))
        assertEquals(Place.PARK, at("a park with many dogs"))
        assertEquals(Place.GYM, at("a gym"))
        assertEquals(Place.SCHOOL, at("science fair"))
        assertEquals(Place.WILD, at("a park full of dinosaurs"))
        assertEquals(Place.HOME, at("a video call"))
        assertEquals(Place.LOBBY, at("a car rental office"))
    }

    @Test
    fun everySoundExists() {
        val sounds = SoundBook.parse(TestData.asset("places/places.json").readText())
        val files = TestData.asset("places").list()!!.toSet()
        assertEquals("places without a sound", Place.entries.map { it.id }.toSet(), sounds.recipes.map { it.place }.toSet())
        for (r in sounds.recipes) {
            assertTrue("${r.place} is silent", r.layers.isNotEmpty() && r.events.isNotEmpty())
            r.layers.forEach { assertTrue("${it.sound} of ${r.place}", "${it.sound}.ogg" in files) }
            r.events.forEach { assertTrue("${it.sound} of ${r.place}", it.sound in sounds.takes) }
        }
        sounds.takes.forEach { (k, n) -> repeat(n) { assertTrue("${k}_$it", "${k}_$it.ogg" in files) } }
        for (g in book.scenes) for (l in g.beats.flatMap { it.lines }.filter { it.who == '!' }) assertTrue("${g.situation.id} wants the sound of ${l.text}", l.text in sounds.takes)
        assertTrue(listOf("laugh_woman", "laugh_man", "laugh_child").all { (sounds.takes[it] ?: 0) >= 5 })
        // Whoever recorded something is named.
        val credits = TestData.asset("licences/sounds.txt").readText()
        assertTrue(credits.lines().count { "freesound.org/s/" in it } > 60 && "DEMAND" in credits)
    }

    @Test
    fun thingsHappenNowAndThenButNeverOnTheBeat() {
        val sounds = SoundBook(mapOf("dog" to 3, "horn" to 1), listOf(Recipe("street", listOf(Recipe.Layer("traffic")), listOf(Recipe.Happening("dog", 12f), Recipe.Happening("horn", 20f)))))
        val b = Bustle(sounds, assertNotNull(sounds[Place.STREET]).let { sounds[Place.STREET]!! }, Random(8))
        val times = ArrayList<Pair<Float, Bustle.Moment>>()
        repeat(36_000) { i -> b.step(0.1f)?.let { times += i * 0.1f to it } }
        val dogs = times.filter { it.second.sound == "dog" }
        assertTrue("${dogs.size} dogs in an hour", dogs.size in 230..420)
        assertTrue(dogs.zipWithNext().all { (a, c) -> c.first - a.first >= 4f && a.second.take != c.second.take })
        assertTrue(dogs.zipWithNext { a, c -> (c.first - a.first).toInt() }.toSet().size > 8)
        assertEquals(Noise.SOFT, Noise.forLevel(1.5, false))
        assertEquals(Noise.REAL, Noise.forLevel(3.0, false))
    }
}

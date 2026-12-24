package app.lingo.core

import app.lingo.core.content.Decency
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.LessonFlow
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.learning.StepResult
import app.lingo.core.learning.WeekReview
import app.lingo.core.people.People
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.Trigger
import app.lingo.core.speech.Breaths
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.LinkKind
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Reply
import app.lingo.core.talk.Starters
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the second independent review found in the core. */
class SecondReviewTest {
    private val book = TestData.book
    private val speech = ConnectedSpeech(TestData.lexicon)

    private fun talk(title: String, person: String = "leila", again: Boolean = false, seed: Int = 1): GuidedTalk {
        val s = book.situations.first { it.title == title }
        return GuidedTalk(Scenario(s, person, opener = s.lines.first(), again = again), "Leo", Random(seed), book.talk(s.id), meaning = TestData.meaning)
    }

    /** The same scene without its surprise, which would come between two lines. */
    private fun calm(title: String, person: String = "leila"): GuidedTalk {
        val s = book.situations.first { it.title == title }
        val t = book.talk(s.id)!!
        return GuidedTalk(Scenario(s, person, opener = s.lines.first()), "Leo", Random(1), app.lingo.core.scenario.SceneTalk(t.goals, t.easier, t.reactions, t.facts, t.words, null), meaning = TestData.meaning)
    }

    private fun GuidedTalk.after(vararg said: String): Reply = said.map(::answer).last()

    // -- the scenes where the learner is the one who knows ---------------------------------------

    /** Whoever helps, teaches or guides says "again" and "slowly" to the other person, and did not miss anything. */
    @Test
    fun anInstructionIsNoRequestToRepeat() {
        val misheard = listOf(
            Triple("Você é o suporte técnico", emptyList(), "Turn it off and on again, please."),
            Triple("Professor de magia", emptyList(), "Try again, please."),
            Triple("Professor de magia", listOf("Say the words and he will change back.", "Hold it with two fingers."), "Say it again."),
            Triple("Guarda dos dinossauros", listOf("It is a dinosaur.", "No, it is friendly.", "It eats leaves."), "Yes, but go slowly."),
        ).filter { (scene, before, said) -> calm(scene).run { before.forEach(::answer); answer(said).slow } }
        assertEquals(emptyList<String>(), misheard.map { "${it.first}: ${it.third}" })
    }

    @Test
    fun whatIsOnTheScreenIsWhatWasJustSaid() {
        val r = calm("Você é o suporte técnico").run {
            answer("First, turn it off.")
            assertTrue(answer("Wait ten seconds.").text.contains("blue picture"))
            answer("What does the screen say?").text
        }
        assertFalse(r, "It's black" in r)
    }

    @Test
    fun yesItIsColdMeansInside() {
        val r = calm("Você é o barista").after("We have tea and coffee.", "I recommend the carrot cake.", "Yes, it is very cold today.").text
        assertFalse(r, "table in the sun" in r)
    }

    /** "It may contradict neither" the line before it nor the one after it, says the top of the file. */
    @Test
    fun surprisesFitWhatWasOrdered() {
        val fish = talk("Você é o garçom", again = true)
        val dish = fish.after("You can sit by the window.", "I recommend the fish. It's very fresh today.", "It comes with rice.").text
        val next = fish.answer("I'm sorry, I will take it back to the kitchen.").text
        val cup = talk("Você é o barista", again = true).after("I recommend the green tea.", "We have cheese sandwiches.", "Of course.").text
        assertEquals(
            emptyList<String>(),
            listOfNotNull(
                "ordered fish, and: $dish".takeIf { "whole fish looking at me" in dish }, "the dish is on the table, and: $next".takeIf { "I'll have that" in next }, "ordered tea, and: $cup".takeIf { "coffee everywhere" in cup },
            ),
        )
    }

    /** The visitor goes to school and came with the parents, whoever plays the part (item 130, again). */
    @Test
    fun aVisitorWithParentsIsNotFortyFive() {
        val told = listOf("Guarda dos dinossauros", "Professor de magia").map { it to calm(it, "leila").answer("How old are you?").text }
        assertEquals(emptyList<String>(), told.filter { "forty-five" in it.second }.map { "${it.first}: ${it.second}" })
    }

    /** "All right, I'll stay here with you. It's an egg, and it's moving!" */
    @Test
    fun whoeverStayedDoesNotSeeTheEgg() {
        val r = calm("Guarda dos dinossauros").after("It is a dinosaur.", "No, it is friendly.", "It eats leaves.", "No, it is dangerous.").text
        assertFalse(r, "I'll stay here" in r && "It's an egg" in r)
    }

    @Test
    fun whoeverLeftTheJobIsNotStillThere() {
        val t = calm("Você é o entrevistador")
        val left = t.after("Please, relax.", "Yes, that is perfect.").text
        val start = t.answer("When can you start?").text
        assertFalse("$left / $start", "I left my last job" in left && "leave my old team" in start)
    }

    @Test
    fun helpForWhoeverServesIsNotForWhoeverOrders() {
        val serving = book.situations.dropWhile { it.title != "Você é o barista" }
        val wrong = serving.flatMap { s -> s.lines.dropLast(1).filter { l -> Starters.forQuestion(l, s.leads).any { "I'd like" in it || "Could I have" in it } }.map { "${s.title}: ${it.takeLast(45)}" } }
        assertEquals(emptyList<String>(), wrong)
    }

    private fun group(title: String, vararg said: String): String {
        val scene = TestData.groups.scenes.first { it.situation.title == title }
        val t = GroupTalk(scene, scene.casts.first().map(People::get), "Leo", Random(1), meaning = TestData.meaning)
        t.open()
        return said.map { x -> t.answer(x).cues.joinToString(" ") { "${it.who?.name}: ${it.text}" } }.last()
    }

    @Test
    fun aGroupHearsTheWholeSentence() {
        val treasure = arrayOf("Go left.", "It's under the tree.", "Give me the key.", "The red door.", "Turn on the light.")
        val open = group("Caça ao tesouro", *treasure, "I think Noah should open it.")
        val report = arrayOf("The server stopped.", "Nobody can order.", "My colleague Daniel is working on it.")
        val hours = group("O relatório parou no tempo", *report, "It will take forty-eight hours.")
        val week = group("O relatório parou no tempo", *report, "It will be ready next week.")
        assertEquals(
            emptyList<String>(),
            listOfNotNull(
                "Noah should open it -> $open".takeIf { "You? Okay" in open }, "in two days -> $hours".takeIf { "Today? I don't believe it" in hours },
                "next week -> $week".takeIf { "always take longer. I'd say three days" in week },
            ),
        )
    }

    /** The third goal of the scene is to check that the friends understood, and these are its own examples. */
    @Test
    fun friendsKnowWhetherTheyUnderstood() {
        val clueless = Regex("I don't know|Don't look at me|That's a hard one|nobody knows|Let's find out|that depends|I wanted to ask")
        val wrong = listOf("Do you understand?", "Did you find it?", "Can you see it now?").map { it to group("Caça ao tesouro", "Go left.", it) }.filter { clueless.containsMatchIn(it.second) }
        assertEquals(emptyList<String>(), wrong.map { "${it.first} -> ${it.second}" })
    }

    // -- words -----------------------------------------------------------------------------------

    /** "Wait" is written in the lists of eight reactions, and taking something back must not take it away. */
    @Test
    fun waitIsAlsoAnAnswer() {
        val egg = Trigger(listOf("wait", "quiet", "watch", "look"))
        assertTrue(egg.fits("We should wait."))
        assertTrue("Wait a little.", egg.fits("Wait a little."))
    }

    @Test
    fun nothingIsJoinedWhereOneBreathes() {
        val wrong = TestData.bank.sentences.filter { s ->
            val f = speech.of(s.english)
            f.words.size >= 8 && f.links.size >= 2 && f.links.none { it.kind == LinkKind.REDUCTION } && f.links.first().after in Breaths.of(f.words) && ConnectedSpeech.BREATH in f.marked
        }
        assertEquals(wrong.take(3).joinToString { s -> speech.of(s.english).let { "${it.marked} / ${it.links.first().hint}" } }, 0, wrong.size)
    }

    /** What strangers should not ask, in the words that people use. */
    @Test
    fun theUsualWaysToPryAreStopped() {
        val asked = listOf("Where do you go to school?", "What city do you live in?", "Where is your house?", "Are you at home alone?", "Is your mum at home?")
        assertEquals(emptyList<String>(), asked.filterNot(Decency::pries))
    }

    /** Most schools in Brazil are called "Colégio", and a town is a place too. */
    @Test
    fun aSchoolAndATownAreNotWrittenDownAboutAChild() {
        val said = listOf("I study at Colégio Objetivo.", "I am from Campinas.", "My cat is called Mel.")
        val kept = Prompts.CallReview(memories = listOf("studies at Colégio Objetivo", "is from Campinas", "has a cat called Mel")).grounded(said, child = true).memories
        assertEquals(listOf("has a cat called Mel"), kept)
    }

    @Test
    fun harmlessQuestionsAreNotStopped() {
        assertEquals(emptyList<String>(), listOf("What do you need in your school bag?", "What do you like about your school?", "What is your number one game?").filter(Decency::pries))
    }

    // -- lessons and weeks -----------------------------------------------------------------------

    /** Whoever leaves a lesson goes on with the next thing that was planned and not done. */
    @Test
    fun aVeiledSentenceTakesNoOtherStepAway() {
        val steps = listOf(
            Step(StepKind.SAY_SENTENCE, "They walk home together after school.", sentenceId = 1), Step(StepKind.LEARN, "This is the idea of the lesson."),
            Step(StepKind.SAY_SENTENCE, "Three brothers think about breakfast.", sentenceId = 2), Step(StepKind.SAY_SENTENCE, "The weather was wonderful on Thursday.", sentenceId = 3), Step(StepKind.MINI_CALL, "call"),
        )
        val m = LearningModule("snd.th-1", "snd.th", "TH", "", emptyList(), steps, 2, 1)
        val f = (0 until 60).asSequence().map { LessonFlow(m, speech, Random(it)) }.first { it.next(StepResult(95))!!.veil == 1 }
        val another = LessonFlow(m, speech, Random(0), from = f.next)
        assertEquals("the explanation was never shown", StepKind.LEARN, another.current!!.kind)
    }

    private val hour = 3_600_000L
    private fun slip(at: Long) = Evidence("snd.th", 0.0, 0.9, Setting.CONVERSATION, at, said = "think")

    /** The screen says "3 vezes, em 2 dias diferentes". */
    @Test
    fun oneEveningIsOneDay() {
        val evening = Instant.parse("2026-12-23T19:30:00Z").toEpochMilli()
        val slips = listOf(slip(evening), slip(evening + 40 * 60_000), slip(evening + 55 * 60_000))
        val seen = Instant.parse("2026-12-24T20:00:00Z").toEpochMilli()
        assertEquals("all of them on the same day", 1, slips.map { Instant.ofEpochMilli(it.atMillis).atZone(ZoneOffset.UTC).toLocalDate() }.distinct().size)
        assertEquals(emptyList<Int>(), WeekReview.of(slips, seen).again.map { it.days })
    }

    @Test
    fun twoDaysAreTwoDays() {
        val monday = Instant.parse("2026-12-21T10:00:00Z").toEpochMilli()
        val slips = listOf(slip(monday), slip(monday + 1), slip(monday + 23 * hour), slip(monday + 23 * hour + 1))
        assertEquals("Monday at ten and Tuesday at nine", listOf(2), WeekReview.of(slips, Instant.parse("2026-12-23T09:30:00Z").toEpochMilli()).again.map { it.days })
    }
}

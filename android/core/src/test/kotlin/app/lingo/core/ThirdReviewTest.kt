package app.lingo.core

import app.lingo.core.content.Decency
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.LessonFlow
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.learning.StepResult
import app.lingo.core.people.People
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.SceneTalk
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Following
import app.lingo.core.talk.GoalTracker
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Reply
import app.lingo.core.talk.Starters
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the third independent review found in the core. Every test called "control" passes and shows that its neighbour measures the right thing. */
class ThirdReviewTest {
    private val book = TestData.book

    private fun talk(title: String, surprise: Boolean): GuidedTalk {
        val s = book.situations.first { it.title == title }
        val t = book.talk(s.id)!!
        return GuidedTalk(Scenario(s, "olivia", opener = s.lines.first(), again = surprise), "Leo", Random(1), SceneTalk(t.goals, t.easier, t.reactions, t.facts, t.words, t.surprise.takeIf { surprise }), meaning = TestData.meaning)
    }

    private fun GuidedTalk.after(vararg said: String): Reply = said.map(::answer).last()

    // -- asking to hear it again -----------------------------------------------------------------

    /** The pattern of 524c5d1, before this round. */
    private val before = Regex(
        "\\b(can|could|would|will) you (please )?(repeat|say (it|that) (again|slower|slowly)|slow down)\\b|^(please |sorry |okay )*(repeat|say (it|that) again|slow down|one more time|pardon)( that| it| me| again| the question| please| sorry)*$|" +
            "\\bagain please$|\\b(speak|talk|say|go|it|that|bit|little|more|again) (more )?(slower|slowly)\\b|^(slower|slowly)( please)?$",
    )

    /** These were understood in the last version, and now the scene simply goes on. */
    @Test
    fun whatWasUnderstoodAsARequestStillIs() {
        val asked = listOf("Once again, please.", "Can you say that once again, please?", "Say it again slowly, please.", "Repeat more slowly, please.", "I need you to speak slower.")
        assertEquals("the last version knew them all", emptyList<String>(), asked.filterNot { before.containsMatchIn(SpokenText.words(it).joinToString(" ") { w -> w.lowercase() }) })
        assertEquals(emptyList<String>(), asked.filterNot(Following::wantsAgain))
    }

    /** What a beginner really hears: the next question instead of the same one. */
    @Test
    fun onceAgainPleaseBringsTheSameQuestionBack() {
        val r = talk("No café", surprise = false).after("I'd like a coffee, please.", "Once again, please.")
        assertTrue(r.text, r.slow && "Small, medium or large?" in r.text)
    }

    @Test
    fun controlCanYouRepeatBringsTheSameQuestionBack() {
        val r = talk("No café", surprise = false).after("I'd like a coffee, please.", "Can you repeat, please?")
        assertTrue(r.text, r.slow && "Small, medium or large?" in r.text)
    }

    /** "What exactly is wrong with it?" "I can't hear anything." is the answer to the question, and the first goal of the scene. */
    @Test
    fun hearingNothingIsAnAnswerWhereTheTalkIsAboutASound() {
        val misheard = listOf(
            "What exactly is wrong with it?" to talk("Trocando um produto", surprise = false).after("Hi. I have a problem with my headphones.", "I can't hear anything."),
            "I can hear something very big. What do you think it is?" to talk("Parque dos dinossauros", surprise = false).after("I like the T. rex.", "It's small and green.", "Let's go to the river.", "I can't hear anything."),
            "Wait, can you hear that?" to talk("Vizinho barulhento", surprise = true).after("Yes, I live next door.", "At eleven at night.", "Yes, I play the guitar.", "No, I can't hear it."),
            "Did you hear that noise?" to talk("Conte uma história da sua vida", surprise = true).after("I fell off a horse.", "It was two years ago.", "Then everybody laughed.", "No, I didn't hear anything."),
        ).filter { it.second.slow }
        assertEquals("asked, answered, and asked again word for word", emptyList<String>(), misheard.map { "${it.first} -> ${it.second.text}" })
    }

    @Test
    fun controlOtherAnswersThereAreAnswers() {
        assertFalse(talk("Trocando um produto", surprise = false).after("Hi. I have a problem with my headphones.", "There is no sound.").slow)
        assertFalse(talk("Vizinho barulhento", surprise = true).after("Yes, I live next door.", "At eleven at night.", "Yes, I play the guitar.", "Let's go upstairs.").slow)
        assertTrue("and this is a request", talk("Trocando um produto", surprise = false).after("Hi.", "Sorry, I can't hear you.").slow)
    }

    /** The teacher of magic says the words and asks the pupil to repeat them, and is asked for the words again. */
    @Test
    fun aTeacherWhoSaysRepeatIsNotLost() {
        val said = listOf("Say banana moon three times. Can you repeat it?", "Can you repeat after me? Up, up, up!")
        val misheard = said.map { talk("Professor de magia", surprise = false).after("Say sorry to the frog.", "Hold it with two fingers.", it) }.filter { it.slow }
        assertEquals(emptyList<String>(), misheard.map { it.text })
    }

    // -- help for whoever serves -----------------------------------------------------------------

    /** The waiter of the monsters, the cook, the guide and whoever answers the phone serve as much as the barista does. */
    @Test
    fun everybodyWhoServesGetsWordsForServing() {
        val serving = listOf("Restaurante de monstros", "Ensinando uma receita", "Guia por um dia", "Telefonema de um cliente bravo")
        val wrong = serving.flatMap { title ->
            val s = book.situations.first { it.title == title }
            s.lines.dropLast(1).filter { l -> Starters.forQuestion(l, s.leads).any { "I'd like" in it || "I prefer" in it } }.map { "$title (${s.learnerRole}): ${it.takeLast(48)} -> ${Starters.forQuestion(it, s.leads)}" }
        }
        val scene = TestData.groups.scenes.first { it.situation.title == "A vovó no celular" }
        val first = scene.beats.first().lines.last { '?' in it.text }.text
        val helper = Starters.forQuestion(first, scene.situation.leads).filter { "I'd like" in it }.map { "A vovó no celular (${scene.situation.learnerRole}): ${first.takeLast(48)} -> $it" }
        assertEquals("", (wrong + helper).joinToString("\n"))
    }

    // -- goals of invented scenes ----------------------------------------------------------------

    private fun reached(vararg said: String) = GoalTracker(listOf("Order a coffee", "Buy a ticket", "Ask for help")).also { t -> said.forEach(t::hear) }.achieved

    /** "What was asked for is ticked when it was done": here nobody ordered, bought or asked for anything. */
    @Test
    fun talkingAboutItIsNotDoingIt() {
        val said = listOf("I love coffee.", "I had a coffee this morning.", "I lost my ticket.", "Thank you for your help.")
        assertEquals(emptyList<String>(), said.filter { true in reached(it) }.map { "$it -> ${reached(it)}" })
    }

    @Test
    fun controlDoingItIsDoingIt() {
        assertEquals(listOf(true, true, true), reached("I'd like a coffee, please.", "Can I have a ticket to London?", "Can you help me?"))
        assertEquals(listOf(false, false, false), reached("Good morning.", "I live in Brazil."))
    }

    // -- children --------------------------------------------------------------------------------

    /** The language model talks to "a Brazilian child": these are the ways it would ask. */
    @Test
    fun theOtherUsualWaysToPryAreStoppedToo() {
        val asked = listOf("Where in Brazil do you live?", "Which part of Brazil do you live in?", "Who do you live with?", "Who's at home with you?", "Is there anybody with you?", "Do you walk to school alone?", "What's your WhatsApp?")
        assertEquals(emptyList<String>(), asked.filterNot(Decency::pries))
    }

    @Test
    fun controlTheKnownWaysAreStopped() = assertEquals(emptyList<String>(), listOf("Where do you live?", "What city do you live in?", "Are you alone?", "Is anybody else at home?", "What is your phone number?").filterNot(Decency::pries))

    private fun draft(first: String, goal: String = "Order a pizza") =
        Prompts.SceneDraft("Pizza por telefone", "Pedir uma pizza.", "a pizza shop", "a hungry child", "the person who answers the phone", listOf(goal, "Ask how long it takes", "Say thank you"), listOf("cheese", "large", "hungry", "order", "minutes"), first)

    /** "Quero pedir uma pizza por telefone", writes a child. The first line of the invented scene is spoken as it came. */
    @Test
    fun anInventedSceneDoesNotPryEither() {
        val lines = listOf("Hello, Pizza House! What is your address?", "Hi! What is your full name, and where do you live?")
        assertTrue(lines.all(Decency::pries))
        assertEquals("said aloud to a child", emptyList<String>(), lines.filter { draft(it).fits(child = true) })
    }

    @Test
    fun controlAnInventedSceneIsLookedAt() {
        assertTrue(draft("Hello, Pizza House! What would you like?").fits(child = true))
        assertFalse(draft("Hello! Do you want a beer with that?").fits(child = true))
    }

    /** "I live with my mum in Campinas": the town goes into the memory of the next calls. */
    @Test
    fun aTownIsATownWhateverStandsBeforeIt() {
        val said = listOf("I live with my mum in Campinas.", "We moved to Recife last year.", "I am a student at Objetivo.", "My cat is called Mel.")
        val facts = listOf("lives with mum in Campinas", "moved to Recife last year", "is a student at Objetivo", "has a cat called Mel")
        assertEquals(listOf("has a cat called Mel"), Prompts.CallReview(memories = facts).grounded(said, child = true).memories)
    }

    // -- lessons ---------------------------------------------------------------------------------

    /** "Hoje está puxado. Vou encurtar um pouco.", and the learner stops there. The sentence that was shortened is still to be said. */
    @Test
    fun whoeverLeavesWhenItIsHardMissesNothing() {
        val steps = listOf(
            Step(StepKind.SAY_SENTENCE, "They walk home together after school.", sentenceId = 1), Step(StepKind.SAY_SENTENCE, "Three brothers think about breakfast.", sentenceId = 2),
            Step(StepKind.SAY_SENTENCE, "The weather was wonderful on Thursday, and we went to the beach.", sentenceId = 3), Step(StepKind.ANSWER, "What do you think about the weather?"), Step(StepKind.MINI_CALL, "call"),
        )
        val m = LearningModule("snd.th-1", "snd.th", "TH", "", emptyList(), steps, 2, 1)
        val f = LessonFlow(m, ConnectedSpeech(TestData.lexicon), Random(1))
        var n = 0
        while (n++ < 30 && !Regex("encurtar|frases menores").containsMatchIn(f.remark.orEmpty())) f.next(StepResult(40))
        assertTrue("${f.remark} ${f.current}", f.current!!.text in steps[2].text)
        assertEquals("another day the lesson goes on with: ${steps[f.next].text}", 2, f.next)
    }

    // -- groups ----------------------------------------------------------------------------------

    /** Control for the scenes of this round: the treasure is found when it is found, and not before. */
    @Test
    fun controlTheTreasureIsFoundInTime() {
        val scene = TestData.groups.scenes.first { it.situation.title == "Caça ao tesouro" }
        val t = GroupTalk(scene, scene.casts.first().map(People::get), "Leo", Random(1), meaning = TestData.meaning)
        t.open()
        val told = listOf("Did you find it?", "Did you find it?", "Did you find it?", "Did you find it?", "Did you find it?", "Did you find it?").map { x -> t.answer(x).cues.joinToString(" ") { it.text } }
        assertTrue(told.take(5).none { "something big in here" in it })
        assertTrue("something big in here" in told[5])
    }
}

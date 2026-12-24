package app.lingo.core

import app.lingo.core.learning.KeyWord
import app.lingo.core.learning.ModuleFactory
import app.lingo.core.learning.SkillArea
import app.lingo.core.learning.Skills
import app.lingo.core.learning.SpokenAnswer
import app.lingo.core.learning.StepKind
import app.lingo.core.people.People
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.ScenarioFactory
import app.lingo.core.scenario.SceneTalk
import app.lingo.core.scenario.Trigger
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Heard
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.StrongSyllable
import app.lingo.core.speech.Transducer
import app.lingo.core.talk.GroupLines
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Reply
import app.lingo.core.talk.Talk
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the review of 2026-12-24 found (evolucao.md, items 119 on). Every one of these failed before it was mended. */
class ReviewTest {
    private val fill = listOf("I think it is a good idea for me", "It was on the table near the window", "My brother told me about this place", "We walked along the river all day", "The green one looks better to me")

    /** The reply to [said] right after line [k] of the scene, 0 being the opener. */
    private fun after(title: String, k: Int, said: String, person: String = "olivia"): Reply {
        val s = TestData.book.situations.first { it.title == title }
        val t = TestData.book.talk(s.id)!!
        val g = GuidedTalk(ScenarioFactory(TestData.book).cast(s, PlayerContext(3.0, false), People[person]), "Ana", Random(7), SceneTalk(t.goals, t.easier, t.reactions, t.facts, t.words, null), meaning = TestData.meaning)
        repeat(k) { g.answer(fill[it]) }
        return g.answer(said)
    }

    /** Collects every wrong case, so one run tells all of them. */
    private fun none(wrong: List<String>) = assertEquals(wrong.joinToString("\n", "\n", "\n"), 0, wrong.size)

    @Test
    fun f01_aNoIsNotAYes() = none(
        listOf(
            listOf("Aula de surfe", 0, "I can't swim.", "the sea is your friend"), listOf("Corte de cabelo", 1, "Please don't cut it too short.", "Very short!"), listOf("Emergência por telefone", 3, "One man. He's not breathing.", "very good news"),
            listOf("Escolhendo um filme", 3, "No, I don't like them.", "You do?"), listOf("Suporte técnico", 4, "It's still not working.", "It works?"), listOf("No café", 2, "No cake for me, thanks.", "You won't be sorry"),
            listOf("Trocando um produto", 3, "No, I didn't drop it.", "Thank you for being honest"), listOf("Alugando um apartamento", 4, "No, I don't have a dog.", "A dog."), listOf("Comprando roupa", 3, "It's not too big, it's perfect.", "Too big?"),
            listOf("Check-in no hotel", 1, "One week.", "Just one night?"), listOf("Clube do livro", 0, "I'm shy.", "Wonderful"), listOf("Pedindo no restaurante", 1, "I need a minute, please.", "rice or potatoes"),
        ).mapNotNull { (title, k, said, wrong) -> after(title as String, k as Int, said as String).text.takeIf { (wrong as String) in it }?.let { "$title: $said => $it" } },
    )

    @Test
    fun f05_theSurpriseAndTheNextLineAgree() {
        val s = TestData.book.situations.first { it.title == "Chamando o encanador" }
        val g = GuidedTalk(ScenarioFactory(TestData.book).cast(s, PlayerContext(3.0, false), People["olivia"]), "Ana", Random(3), TestData.book.talk(s.id), meaning = TestData.meaning)
        val said = (0..5).joinToString("\n") { g.answer(fill[it % fill.size]).text }
        assertFalse(said, "I can only come tomorrow morning" in said && "I can be there at four" in said)
    }

    @Test
    fun f02_onlyAGoodbyeEndsTheCall() {
        none(
            listOf(
                Triple("Colocando o papo em dia", 3, "It's so good to see you!"), Triple("Pedindo informações na rua", 3, "Where do I have to go?"), Triple("Consulta médica", 4, "No, I have to go to work."),
                Triple("Consulta médica", 4, "Can I see you on Friday?"), Triple("Primeira aula na academia", 3, "Do I have to go every day?"), Triple("Convite para uma festa", 3, "I have to go with my kids."),
                Triple("Convite para uma festa", 3, "I think we should go."),
            ).filter { (title, k, said) -> after(title, k, said).ends }.map { "${it.first}: ${it.third} => the call is over" },
        )
        none(listOf("Bye!", "Okay, bye bye, Olivia.", "I have to go now.", "Sorry, I have to go.", "Okay, see you tomorrow!", "I need to go, thank you.", "I've got to go.", "Goodbye, and thank you!").filterNot { after("Convite para uma festa", 3, it).ends }.map { "$it => nobody heard the goodbye" })
    }

    /** Whoever says the sentence of a gap as it is has filled it, and the hole is never inside a word ("I ____'t swim"). */
    @Test
    fun f04_aPerfectAnswerFillsTheGap() {
        val gaps = Skills.all.filter { it.area == SkillArea.GRAMMAR }.flatMap { skill ->
            (0 until 25).flatMap { ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(it)).create(ModuleFactory.Request(skill, 2.5, false, 0L)).steps }.filter { it.kind == StepKind.GAP }.distinctBy { it.text }
        }
        assertTrue("${gaps.size} gaps", gaps.size > 150)
        val judge = KeyWord(TestData.lexicon)
        none(gaps.mapNotNull { m ->
            val shown = m.options.first()
            val c = SpokenAnswer.compare(m.text, m.text, m.answer, SpokenText.words(shown.substringBefore("____")).size)
            if (judge.judge(m.answer!!, c, null) == KeyWord.Verdict.SAID && Regex("(?<![\\w'])____(?![\\w'])").containsMatchIn(shown)) null else "$shown [${m.answer}]"
        })
    }

    @Test
    fun f04b_theOppositeDoesNot() = assertFalse(SpokenAnswer.compare("I can't swim at all.", "I can swim at all.", "can", 1).hasKey)

    @Test
    fun f08_twoWordsAnswerHowMany() = none(
        listOf(Triple("Check-in no hotel", 1, "Two nights."), Triple("Consulta médica", 1, "On Friday."), Triple("Comprando roupa", 1, "Medium."), Triple("Trem cancelado", 1, "At three."), Triple("Chamando o encanador", 3, "Two hours."))
            .map { it to after(it.first, it.second, it.third).text }.filter { (_, a) -> a in setOf("Tell me a bit more!", "Oh? Go on, I'm listening.", "And why is that?", "Interesting. Can you give me an example?") }.map { (x, a) -> "${x.first}: ${x.third} => $a" },
    )

    @Test
    fun f09_ownSceneForTwoPeople() {
        val s = Prompts.situation(Prompts.SceneDraft("Sapato", "Trocar.", "a shop", "a customer", "the assistant", listOf("a", "b", "c"), listOf("x"), "Hi! Is everything all right with those shoes?"), 2.0, "custom-1")
        val own = Scenario(s, "olivia", opener = "", others = listOf("tom"))
        val scene = GroupScene.improvised(own)
        val g = GroupTalk(scene, own.cast, "Ana", meaning = TestData.meaning).apply { open() }
        assertFalse("over after one answer", g.answer("They are too small for me and I want to change them.").ends)
        var n = 1
        while (!g.answer("I bought them last week, and I only wore them once.").ends) assertTrue("it never ends", ++n < 12)
        assertTrue("$n answers", n >= 4)
        // Played by the language model: only the beginning is written, and a goodbye is heard at any moment.
        val free = GroupTalk(scene.onlyOpening(), own.cast, "Ana", meaning = TestData.meaning).apply { open() }
        assertTrue("a goodbye is not heard", free.leaving("Bye, I have to go"))
        assertTrue(free.moment().isEmpty())
    }

    @Test
    fun f07_aCommaIsNotADoubt() {
        // "yes" for sure, and no idea whether a full stop or a comma comes next.
        val m = listOf(floatArrayOf(9f, 0f, 0f, 0f, 0f, 0f, 1f), floatArrayOf(0f, 3f, 2.6f, 2.4f, 0f, 0f, 1f), floatArrayOf(0f, 0f, 0f, 0f, 9f, 0f, 1f))
        val h = Transducer(listOf("▁yes", ".", ",", "?", "")).read<Int>(m.size, { p, _ -> p }) { at, _ -> m[at] }
        assertTrue("${h.text} ${h.certainty}", h.certainty >= Heard.CLEAR)
    }

    @Test
    fun f10_aQuestionIsAnsweredAndAnAnswerIsNotAQuestion() = none(
        listOf(
            listOf("Alugando um apartamento", 0, "What's the rent?", "It means"), listOf("No banco", 1, "What is the monthly fee?", "It means"), listOf("Depois do jogo", 1, "What's the score?", "It means"),
            listOf("Check-in no hotel", 1, "Two nights?", "I'd have to check that"), listOf("Consulta médica", 1, "Two days ago?", "I'd have to check that"),
        ).mapNotNull { (title, k, said, wrong) -> after(title as String, k as Int, said as String).text.takeIf { (wrong as String) in it }?.let { "$title: $said => $it" } },
    )

    @Test
    fun f11_theseWordsAreNotACryForHelp() = none(
        listOf(
            listOf("Na farmácia", 4, "I repeat: one in the morning and one at night.", "Can you repeat that for me?"), listOf("Visita ao museu", 2, "I do not understand modern art.", "What did the artist want to say"),
            listOf("Curso de inglês no exterior", 2, "Listening. I don't understand people when they speak fast.", "What is hard for you"),
        ).mapNotNull { (title, k, said, wrong) -> after(title as String, k as Int, said as String).text.takeIf { (wrong as String) in it }?.let { "$title: $said => $it" } },
    )

    @Test
    fun f12_aClassmateIsNotFortyOne() = after("Primeiro dia de aula", 1, "How old are you?", "marcus").text.let { assertFalse(it, "forty-one" in it) }

    @Test
    fun f13_whatIsSaidIsWhatIsHeard() = none(
        listOf("No problem, thank you." to "sorry to hear", "I won't have time tomorrow." to "sounds great", "I was not happy with the shoes." to "sounds great").mapNotNull { (said, wrong) ->
            // A scene of the learner's own has no reactions: the general ones speak, from the second answer on.
            val s = Prompts.situation(Prompts.SceneDraft("Sapato", "Trocar.", "a shop", "a customer", "the assistant", listOf("a", "b", "c"), listOf("x"), "Hi! Is everything all right with those shoes?"), 2.0, "custom-1")
            (0..30).map { GuidedTalk(Scenario(s, "olivia", opener = "Hi! Is everything all right with those shoes?"), "Ana", Random(it), meaning = TestData.meaning).run { answer(fill[0]); answer(said).text } }.firstOrNull { wrong in it }?.let { "$said => $it" }
        },
    )

    @Test
    fun f01b_groupsHearANoToo() = none(
        listOf(Triple("Um bichinho novo", "do you have a pet", "No, I don't have a pet.") to "I want to meet your pet", Triple("Corrida de kart", "Was it you or me", "It wasn't me!") to "I knew it", Triple("O projeto atrasado", "is that realistic", "I'm not sure.") to "Excellent").mapNotNull { (x, wrong) ->
            val g = TestData.groups.scenes.first { it.situation.title == x.first }
            val t = GroupTalk(g, g.casts.first().map { People[it] }, "Ana", Random(5), meaning = TestData.meaning)
            var cues = t.open()
            while (cues.none { x.second in it.text }) cues = t.moment()
            t.answer(x.third).cues.firstOrNull { wrong in it.text }?.let { "${x.first}: ${x.third} => ${it.text}" }
        },
    )

    @Test
    fun f19_theStrongSyllableOfTheUse() {
        // Strong at the beginning or at the end, by what they mean: better no mark than the wrong one.
        none(listOf("subject", "perfect", "transport", "discount", "record", "present").filter { StrongSyllable.of(it, TestData.lexicon.find(it)!!.pronunciations) != null })
        fun strong(w: String) = StrongSyllable.of(w, TestData.lexicon.find(w)!!.pronunciations)?.let { w.substring(0, it.first) + w.substring(it).uppercase() + w.substring(it.last + 1) }
        assertEquals("GEnius", strong("genius"))
        assertEquals("toMORrow", strong("tomorrow"))
    }

    @Test
    fun f20_kindOfYou() = none(listOf("It's very kind of you to lend me an umbrella.", "What has this got to do with us?").mapNotNull { s -> ConnectedSpeech(TestData.lexicon).of(s).sounding?.takeIf { "kinda you" in it || "gotta do with" in it } })

    @Test
    fun f21_hundredIsNotAPast() = none(
        (0 until 60).flatMap { ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(it)).create(ModuleFactory.Request(Skills["snd.ed"]!!, 2.5, false, 0L)).steps }
            .filter { s -> s.words.any { it in setOf("hundred", "speed", "breed", "exceed", "succeed", "indeed") } }.map { "${it.words}: ${it.text}" }.distinct(),
    )

    @Test
    fun f26_theLearnerMayBeCalledCamila() {
        val l = GroupLines(listOf(People["sofia"], People["camila"]), "Camila", "Hello")
        l.add("Sofia: Hi there!\nCamila: How was your day?\nSofia: Tell us!\n"); l.rest()
        assertFalse("everything after the first line was thrown away", l.overstepped)
    }

    @Test
    fun whatIsDeniedInAPieceOfTheSentence() {
        fun wakes(words: String, said: String) = Trigger(words.split('|')).fits(said)
        assertTrue(wakes("garden", "No, the garden one, please."))
        assertTrue(wakes("perfect", "It's not too big, it's perfect."))
        assertTrue(wakes("love", "I don't know much, but I love it."))
        assertTrue(wakes("no|not", "No."))
        assertTrue(wakes("can't", "I can't see it."))
        assertFalse(wakes("can", "I can't see it."))
        assertFalse(wakes("work|works", "It still doesn't work."))
        assertFalse(wakes("sugar", "Without sugar, please."))
        assertFalse(wakes("sure", "I'm not so sure."))
        assertFalse(wakes("i", "I'm shy."))
    }

    @Test
    fun aMinuteIsAMinute() {
        val s = TestData.book.situations.first { it.title == "Pedindo no restaurante" }
        val g = GuidedTalk(ScenarioFactory(TestData.book).cast(s, PlayerContext(3.0, false), People["olivia"]), "Ana", Random(1), TestData.book.talk(s.id), meaning = TestData.meaning)
        g.answer("A glass of water, please.")
        assertEquals("Take your time. The kitchen isn't going anywhere.", g.answer("I need a minute, please.").text)
        // The question was left open: the order is answered as an order.
        assertTrue("rice or potatoes" in g.answer("Okay, I'll have the chicken.").text)
    }

    @Test
    fun theLastFeelingCounts() {
        assertEquals(true, Talk.feeling("It was difficult at the beginning, but I loved it."))
        assertEquals(false, Talk.feeling("I love my dog, but now he is sick."))
        assertEquals(false, Talk.feeling("I'm not happy with my job."))
        assertEquals(null, Talk.feeling("That's not a good idea."))
        assertEquals(null, Talk.feeling("No problem at all."))
    }

    @Test
    fun aSceneForAChildIsReadWholeBeforeItIsShown() {
        val d = Prompts.SceneDraft("Festa", "Convidar um amigo.", "a garden", "a friend", "a neighbour", listOf("Say hello", "Ask for cake", "Say goodbye"), listOf("cake"), "Hi! Do you want some cake?")
        assertTrue(d.fits(true))
        assertFalse(d.copy(firstLine = "Hi! Do you want some wine?").fits(true))
        assertTrue(d.copy(firstLine = "Hi! Do you want some wine?").fits(false))
        assertFalse(d.copy(goals = listOf("Find the gun", "b", "c")).fits(true))
    }

    @Test
    fun mightIsAsGoodAsMay() {
        val c = SpokenAnswer.compare("It may rain tonight.", "It might rain tonight.", "may", 1)
        assertEquals(KeyWord.Verdict.SAID, KeyWord(TestData.lexicon).judge("may", c, null))
        val d = SpokenAnswer.compare("You must stop here.", "You can stop here.", "must", 1)
        assertEquals(KeyWord.Verdict.MISSED, KeyWord(TestData.lexicon).judge("must", d, null))
    }

    /** A better way of saying something needs something that was said. */
    @Test
    fun suggestionsQuoteTheLearner() {
        val said = listOf("I am agree with you", "Yesterday I go to the beach with my son", "It was very good")
        fun way(a: String, b: String) = Prompts.BetterWay(a, b, "porque sim")
        val r = Prompts.CallReview(
            "Boa!",
            listOf(
                way("I'm agree with you.", "I agree with you."), way("Yesterday I go to beach with my son", "Yesterday I went to the beach with my son."),
                way("I like very much pizza", "I like pizza a lot."), way("It was very good", "It was very good."),
            ),
        ).grounded(said)
        assertEquals(listOf("I am agree with you", "Yesterday I go to the beach with my son"), r.betterWays.map { it.said })
        assertEquals("Boa!", r.praise)
    }

    /** "Tom, are you sure?" is for Tom. */
    @Test
    fun whoIsCalledAnswers() {
        val s = Prompts.situation(Prompts.SceneDraft("Churrasco", "Combinar.", "a garden", "a friend", "two friends", listOf("a", "b", "c"), listOf("x"), "Hi! Who brings the drinks?"), 2.0, "custom-1")
        val own = Scenario(s, "olivia", opener = "", others = listOf("tom", "priya"))
        for (name in listOf("Tom", "Priya", "Olivia")) repeat(12) { seed ->
            val g = GroupTalk(GroupScene.improvised(own), own.cast, "Ana", Random(seed), meaning = TestData.meaning).apply { open() }
            val first = g.answer("$name, I think you always bring the wrong drinks to the party").cues.first { it.who != null && it.text.isNotEmpty() }
            assertEquals("$seed: ${first.text}", name, first.who!!.name)
        }
    }
}

package app.lingo.core.scenario

import app.lingo.core.TestData
import app.lingo.core.people.Accent
import app.lingo.core.people.People
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.speech.SpokenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

class ScenarioTest {
    private val book = TestData.book
    private val invites = Regex("(?i)\\b(tell|give) me\\b")

    /** 78. What went wrong in a café is taken to school, to work or to a game: more often than chance would, and never by force. */
    @Test
    fun aDifficultyIsTakenToAnotherPlace() {
        val f = ScenarioFactory(TestData.book, kotlin.random.Random(5))
        fun share(slipped: Set<Domain>) = (1..3000).count { f.next(PlayerContext(2.5, false, weakSkills = listOf("snd.th"), slippedIn = slipped)).situation.domain == Domain.TRAVEL } / 3000.0
        val usual = share(emptySet())
        val less = share(setOf(Domain.TRAVEL))
        org.junit.Assert.assertTrue("$usual -> $less", less < usual * 0.85 && less > usual * 0.5)
    }

    @Test
    fun everySituationIsComplete() {
        assertTrue(book.situations.size >= 78)
        assertEquals(book.situations.size, book.situations.map { it.id }.toSet().size)
        for (s in book.situations) {
            assertEquals(s.id, 3, s.goals.size)
            assertEquals(s.id, 5, s.words.size)
            assertEquals(s.id, 6, s.lines.size)
            assertTrue(s.id, s.level in 1..5)
            assertTrue("${s.id} must keep the talk going", s.lines.dropLast(1).all { '?' in it || invites.containsMatchIn(it) })
            assertTrue(s.id, s.mission.endsWith("."))
        }
        for (d in Domain.entries - Domain.CUSTOM) assertTrue(d.id, book.situations.any { it.domain == d })
    }

    @Test
    fun thereIsPlentyForBothOfThem() {
        val f = ScenarioFactory(book, Random(1))
        val child = f.allowed(PlayerContext(1.5, true))
        val adult = f.allowed(PlayerContext(3.0, false))
        assertTrue(child.size >= 30)
        assertTrue(adult.size >= 50)
        assertTrue(child.none { it.audience == Audience.ADULT })
        assertTrue(adult.none { it.audience == Audience.KID })
        assertTrue(child.count { it.level <= 2 } >= 15)
    }

    @Test
    fun callsDoNotRepeat() {
        val f = ScenarioFactory(book, Random(3))
        val played = ArrayList<Scenario>()
        repeat(60) {
            played += f.next(PlayerContext(3.0, false, recentSituations = played.map { it.situation.id }.reversed(), recentPeople = played.map { it.personId }.reversed()))
        }
        // No situation comes back within twelve calls and everybody gets to call.
        for (i in played.indices) for (j in i + 1..minOf(i + 10, played.lastIndex)) assertFalse(played[i].situation.id == played[j].situation.id)
        assertEquals(People.cast.filter { !it.child }.map { it.id }.toSet(), played.map { it.personId }.toSet())
        assertTrue(played.map { Triple(it.situation.id, it.personId, it.twistId) }.toSet().size >= played.size - 1)
    }

    @Test
    fun levelIsRespected() {
        val f = ScenarioFactory(book, Random(5))
        val easy = List(200) { f.next(PlayerContext(1.0, false)).situation.level }
        assertTrue(easy.count { it >= 3 } <= 12)
        val adultTwists = List(300) { f.next(PlayerContext(5.0, true)).twistId }.filterNotNull().mapNotNull(ScenarioFactory::twist)
        assertTrue(adultTwists.none { it.adultOnly })
    }

    @Test
    fun suggestionsAreDifferentFromEachOther() {
        val s = ScenarioFactory(book, Random(9)).suggestions(PlayerContext(2.5, false), 6)
        assertEquals(6, s.map { it.situation.id }.toSet().size)
        assertTrue(s.map { it.situation.domain }.toSet().size >= 4)
        assertEquals(6, s.map { it.personId }.toSet().size)
    }

    @Test
    fun openersSoundNatural() {
        val f = ScenarioFactory(book, Random(11))
        for (s in book.situations) for (p in People.all) {
            val o = f.cast(s, PlayerContext(3.0, false), p).opener
            assertTrue(o, o.count { it == '?' } in 1..3 || invites.containsMatchIn(o))
            assertFalse(o, Regex("(?i)^(hello|hi|hey)[^.?!]*[.?!] (hello|hi|hey|good evening|good morning)\\b").containsMatchIn(o))
            assertTrue(o, SpokenText.words(o).size <= 45)
        }
    }

    @Test
    fun everybodyIsWhoTheySay() {
        assertTrue(People.cast.count { it.female } >= 12 && People.cast.count { it.child } >= 5)
        assertEquals(People.all.size, People.all.map { it.id }.toSet().size)
        People.bonds.forEach { b -> assertTrue("${b.a} and ${b.b}", listOf(b.a, b.b).all { x -> People.cast.any { it.id == x } }) }
        // Whoever is from one country and sounds like another says so.
        People.cast.filter { it.flag != it.accent.flag }.forEach { assertTrue(it.id, it.origin!!.text.length > 20) }
        for (a in Accent.entries) assertTrue(a.label, People.with(a).isNotEmpty())
        People.all.forEach { assertNotNull(ZoneId.of(it.timeZone)) }
        assertTrue(People.all.all { it.greetings.size >= 3 && it.localWords.size >= 3 })
    }

    @Test
    fun childInstructionsKeepTheChildSafe() {
        val s = ScenarioFactory(book, Random(2)).next(PlayerContext(1.5, true))
        val kid = Prompts.persona(s, Learner("Leo", true, 1.5))
        assertTrue("Never ask for an address" in kid && "grown-up" in kid && "at most 14 words" in kid)
        val adult = Prompts.persona(s, Learner("Ana", false, 4.2, memories = listOf("has a dog called Max"), practise = listOf("negative sentences")))
        assertFalse("Ana is a child" in adult)
        assertTrue("has a dog called Max" in adult && "negative sentences" in adult && s.person.fullName in adult)
        assertTrue("Never correct" in adult)
    }

    @Test
    fun modelRepliesAreCleanedBeforeBeingSpoken() {
        assertEquals("Great to see you! Bye!" to true, Prompts.clean("*smiles* Great to see you! 😀 Bye! [END]"))
        assertEquals("So, what happened next?" to false, Prompts.clean("\"So, what happened **next**?\""))
        assertEquals("Hello there" to true, Prompts.clean("Hello there [end"))
    }

    @Test
    fun modelJsonIsReadEvenWhenWrapped() {
        val raw = "Sure!\n```json\n{\"praise_pt\":\"Boa!\",\"better_ways\":[{\"said\":\"I have hungry\",\"natural\":\"I'm hungry\",\"why_pt\":\"Fome usa to be.\"}],\"memories\":[\"has a dog\"]}\n```"
        val r = Prompts.decode(raw, Prompts.CallReview.serializer())!!
        assertEquals("I'm hungry", r.betterWays.single().natural)
        assertNull(Prompts.decode("no json here", Prompts.CallReview.serializer()))
        val d = Prompts.decode(
            """{"title_pt":"Pizza na lua","mission_pt":"Pedir uma pizza.","place":"a pizzeria on the moon","learner_role":"a hungry astronaut","partner_role":"the cook","goals":["Order","Ask","Pay"],"words":["a","b","c","d","e"],"first_line":"Hi! Hungry?"}""",
            Prompts.SceneDraft.serializer(),
        )!!
        val s = Prompts.situation(d, 2.4, "custom-1")
        assertEquals(Domain.CUSTOM, s.domain)
        assertEquals(6, s.lines.size)
        assertEquals(2, s.level)
    }

    /** Whoever was served can serve, and the other way round; for the same people, or a child would be offered a scene for adults. */
    @Test
    fun aSceneCanBeTurnedAround() {
        val turned = book.situations.filter { book.otherSide(it.id) != null }
        assertTrue("${turned.size}", turned.size >= 20)
        for (s in turned) {
            val o = book.otherSide(s.id)!!
            assertEquals("${s.id} and back", s, book.otherSide(o.id))
            assertEquals(s.id, s.audience, o.audience)
            assertEquals(s.id, s.domain, o.domain)
        }
        // Serving means asking.
        val serving = book.situations.first { it.title == "Você é o barista" }
        assertEquals("No café", book.otherSide(serving.id)!!.title)
        assertTrue(book.talk(serving.id)!!.goals.flatten().count { it.endsWith("?") } >= 6)
    }

    @Test
    fun onceMoreMeansSomethingElseHappens() {
        val f = ScenarioFactory(book, Random(2))
        val player = PlayerContext(2.0, false)
        for (s in book.situations.filter { it.audience != Audience.KID }.take(40)) {
            val first = f.cast(s, player, null)
            val again = f.again(first, player)
            assertEquals(first.personId, again.personId)
            assertTrue(again.again && again.twistId != null && again.twistId != first.twistId)
            val t = GuidedTalk(again, "Ana", Random(3), book.talk(s.id), meaning = TestData.meaning)
            val said = List(5) { t.answer("I think that one is a good idea for me today").text }
            assertTrue("${s.id}: $said", said.any { book.talk(s.id)!!.surprise!! in it })
        }
    }

    /** "What they ask for first is not available today" is nothing for somebody who came to buy. */
    @Test
    fun aSurpriseSuitsWhoBringsIt() {
        fun fits(id: String, title: String) = ScenarioFactory.twist(id)!!.fits(book.situations.first { it.title == title })
        for (id in listOf("limited", "price", "rule", "boss")) {
            assertTrue(id, fits(id, "Pedindo no restaurante"))
            for (s in book.situations.filter { it.leads }) assertFalse("$id: ${s.title}", ScenarioFactory.twist(id)!!.fits(s))
            for (t in listOf("Ensinando uma receita", "Guia por um dia", "Colocando o papo em dia", "Telefonema de um cliente bravo", "Trabalho em grupo")) assertFalse("$id: $t", fits(id, t))
        }
        assertFalse("nobody sells an entry stamp", fits("price", "Entrevista na imigração"))
        assertTrue(fits("rule", "Entrevista na imigração"))
        val f = ScenarioFactory(book, Random(9))
        for (s in book.situations) repeat(6) {
            val c = f.cast(s, PlayerContext(4.0, false), null)
            assertTrue("${s.title}: ${c.twistId}", ScenarioFactory.twist(c.twistId)?.fits(s) != false)
            assertTrue(ScenarioFactory.twist(f.again(c, PlayerContext(1.0, false)).twistId)!!.fits(s))
        }
    }
}

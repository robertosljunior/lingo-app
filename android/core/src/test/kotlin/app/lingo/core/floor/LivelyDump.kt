package app.lingo.core.floor

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GroupTalk
import java.io.File
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The same scenes as they are written and as people play them who listen to each other, with the same answers of the learner: to
 * build/lively.json, for whoever lets voices say them (tools/lab/lively.py) and for whoever wants to read them.
 */
class LivelyDump {
    @Serializable
    class Line(val who: String, val text: String, val join: String, val laugh: Boolean = false, val act: String? = null, val intent: String = "PLAIN", val listener: String? = null, val after: Int = 0, val pieces: List<String> = emptyList())

    @Serializable
    class Play(val scene: String, val cast: List<String>, val seed: Int, val way: String, val lines: List<Line>)

    private val answers = mapOf(
        "Uma loja primeiro" to (listOf("marcus", "elena") to listOf("I'd pick the small one, because it's cheaper.", "Yes, exactly. If it goes wrong, we lose less.", "No, I think that's fine.", "My colleague Ana could help on Saturdays.", "Let's start next Monday.", "No, that was everything.")),
        "O bolo na festa errada" to (null to listOf("Oh no! What happened then?", "Did they eat it?", "I once went to the wrong wedding.", "Yes, I even danced.", "That's a good idea.", "Bye, see you soon!")),
        "Quatro dias livres" to (null to listOf("I like the lake.", "Yes, let's do it.", "I can bring some food.", "On Friday, after work.", "Maybe some games.", "See you on Friday!")),
        "Cinco minutos para decidir" to (null to listOf("Well, there are many things to think about.", "It depends on a lot of things, I think.", "Okay. Yes, let's go ahead.", "I can talk to them tomorrow.", "Before Friday.", "Thank you, everybody.")),
        "O projeto atrasado" to (null to listOf("I think we need one more week.", "The design took too long.", "I can call the client.", "No, I'll do it today.", "Yes, that's better.", "Okay, thank you.")),
    )

    /** Scenes of before that have got something to decide: once is enough to read them. */
    private val more = mapOf(
        "O mundo de blocos" to listOf("Let's make a tree house!", "I bring wood.", "Close the door!", "I don't like spiders.", "Let's share it.", "I like the door."),
        "Festa surpresa" to listOf("We can do it at my house.", "I can bring the music.", "Say you are at the dentist.", "She is sleeping.", "A book from my sister.", "Surprise!"),
        "Que filme vamos ver?" to listOf("I like funny films.", "Yes, the fridge!", "Yes, always.", "Salt, please.", "I'm very quiet.", "It was good. The next one about space."),
        "Um bichinho novo" to listOf("A cat is better.", "Yes, I have a dog.", "Give it food every day.", "Call him Max.", "Yes, say yes!", "I like dogs."),
        "O projeto atrasado" to listOf("The design changed three times.", "The payments page.", "I need more time.", "We can show the first page.", "Yes, that's fine for me.", "We finish it at the end of the month."),
        "Uma pizza para todos" to listOf("I like cheese.", "I don't eat meat.", "Two, please.", "Water for me.", "Two pizzas and three waters, please.", "This pizza!"),
        "Voo atrasado" to listOf("It says three hours.", "Let's play cards.", "Eight hours, at the hospital.", "Excuse me, when does our plane leave?", "I'd find a hotel.", "I want to swim."),
        "Praia ou montanha?" to listOf("I prefer the mountains.", "I like walking.", "A monkey stole my lunch.", "We can cook at home.", "Yes, near my city.", "In May, all of us."),
    )

    @Test
    fun dump() {
        val plays = ArrayList<Play>()
        for ((title, x) in answers + more.mapValues { null to it.value }) {
            val scene = TestData.groups.scenes.first { it.situation.title == title }
            val cast = x.first ?: scene.casts.first()
            val people = cast.map { People[it] }
            for (seed in 1..if (title in more) 1 else 3) for (way in listOf("written", "lively")) {
                val lively = way == "lively"
                val ideas = Ledger()
                val talk = GroupTalk(scene, people, "Caio", Random(seed), TestData.meaning, ideas, directed = lively)
                val can = Can()
                val mm = cast.flatMap { p -> listOf(Sound(p, Act.LISTEN, "$p-listen-1", 450), Sound(p, Act.LISTEN, "$p-listen-2", 480)) }
                val d = Director(people, "Caio", Floor(cast, scene.mode, child = false, agreed = true, can = can, ideas = ideas), Repartee(people, "Caio", scene.matters, mm, Random(seed)), Random(seed), can, scene.situation.words)
                val out = ArrayList<Line>()
                fun say(cues: List<Cue>) = cues.forEach { c -> c.who?.let { w -> out += Line(w.id, c.text, c.join.name, c.laugh, c.act?.name, c.intent.name, c.murmur?.who?.id, c.murmur?.after ?: 0, if (c.murmur == null) emptyList() else Clauses.of(c.text).map { it.text }) } }
                if (lively) d.begin()
                say(if (lively) talk.open().flatMap(d::add) + d.end() else talk.open())
                for (a in x.second) {
                    out += Line(LEARNER, a, "AFTER")
                    if (!lively) {
                        val r = talk.answer(a)
                        say(r.cues)
                        if (r.ends) break
                        continue
                    }
                    val lost = talk.lost(a)
                    val first = d.heard(Understood.of(a, 0.95, d.question ?: talk.settles, lost = lost, people = people, answers = talk.timeIsTheAnswer(a)))
                    say(first.cues)
                    if (!first.goesOn) continue
                    val r = talk.answer(a)
                    say(r.cues.flatMap(d::add) + if (r.ends) d.rest() else d.end())
                    if (r.ends) break
                }
                plays += Play(title, cast, seed, way, out)
            }
        }
        assertTrue(plays.all { it.lines.size > 8 })
        File("build/lively.json").apply { parentFile.mkdirs() }.writeText(Json { prettyPrint = true }.encodeToString(plays))
    }
}

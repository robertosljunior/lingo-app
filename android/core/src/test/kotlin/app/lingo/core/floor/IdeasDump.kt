package app.lingo.core.floor

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.GroupTalk
import java.io.File
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the app says to the language model on a call in which something is decided, with what holds among them and without: to
 * build/ideas.json, for tools/lab/eval_ideas.py, which lets the real model answer.
 */
class IdeasDump {
    @Serializable
    class Turn(val heard: String, /** What the model gets when nobody keeps the ideas, and when somebody does. */ val plain: String, val told: String, val standing: String)

    @Serializable
    class Play(val scene: String, val cast: List<String>, val path: String, val system: String, val listening: String, val opener: String, val turns: List<Turn>)

    private val answers = mapOf(
        "Uma loja primeiro" to mapOf(
            "yes" to listOf("I'd pick the small one on the corner.", "Because it's cheaper.", "No, that's fine.", "My colleague could help on Saturdays.", "Next Monday.", "No, that was everything."),
            "no" to listOf("No, I think we should wait.", "I'm worried about the price.", "Yes, it is too much.", "I don't know, nobody.", "Maybe next month.", "No, thank you."),
        ),
        "Quatro dias livres" to mapOf(
            "yes" to listOf("Yes, the lake is perfect for me.", "On Friday, after work.", "I can bring some games.", "I like reading when it rains.", "The quiet mornings.", "See you soon!"),
            "no" to listOf("No, I don't like the lake. Let's go to the beach.", "On Friday, after work.", "I can bring some games.", "I like reading when it rains.", "The sea.", "See you soon!"),
        ),
        "Cinco minutos para decidir" to mapOf(
            "yes" to listOf("Yes, let's go ahead.", "Because everything is ready.", "In June, please.", "It is enough for me.", "I need one more person.", "Thank you."),
            "no" to listOf("No, not yet. We should wait.", "Because half of the team is away.", "In September, please.", "It is not enough.", "I need one more person.", "Thank you."),
        ),
    )

    @Test
    fun dump() {
        val plays = ArrayList<Play>()
        for ((title, paths) in answers) for ((path, said) in paths) {
            val scene = TestData.groups.scenes.first { it.situation.title == title }
            val cast = scene.casts.first()
            val people = cast.map { People[it] }
            val s = Scenario(scene.situation, cast.first(), opener = "", others = cast.drop(1), place = scene.place)
            val l = Learner("Caio", false, 2.8)
            val ideas = Ledger()
            val talk = GroupTalk(scene, people, "Caio", Random(3), TestData.meaning, ideas)
            val opener = talk.open().filter { it.who != null && it.text.isNotEmpty() }.joinToString("\n") { "${it.who!!.name}: ${if (it.laugh) "[laughs] " else ""}${it.text}" }
            var last = ""
            val turns = said.map { a ->
                talk.hears(a)
                val standing = Prompts.standing(l, ideas, people).let { if (it == last) "" else it.also { last = it } }
                val next = talk.moment().filter { it.who != null && it.text.isNotEmpty() }
                val note = if (next.isEmpty()) Prompts.farewell(l) else Prompts.moment(l, next.map { it.who!!.name to it.text })
                Turn(a, Prompts.heard(l, a, note), Prompts.heard(l, a, if (standing.isEmpty()) note else "$standing $note"), standing)
            }
            assertTrue("$title, $path: nothing was decided", turns.first().standing.startsWith(if (path == "yes") "It is decided" else "Nobody wants"))
            plays += Play(title, people.map { it.name }, path, Prompts.group(s, l), Prompts.group(s, l, listening = true), opener, turns)
        }
        File("build/ideas.json").apply { parentFile.mkdirs() }.writeText(Json { prettyPrint = true }.encodeToString(plays))
    }
}

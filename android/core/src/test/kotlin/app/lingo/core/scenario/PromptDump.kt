package app.lingo.core.scenario

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.talk.GroupTalk
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Writes the exact prompts of the app to build/prompts.json for tools/lab/eval_talk.py. */
class PromptDump {
    @Serializable
    class Call(
        val id: String, val person: String, val name: String, val child: Boolean, val level: Double, val system: String, val opener: String, val learnerRole: String,
        val goals: List<String>, val wordLimit: Int, val wrapUp: String,
    )

    @Serializable
    class Group(
        val id: String, val people: List<String>, val name: String, val child: Boolean, val level: Double, val system: String, val opener: String, val learnerRole: String, val goals: List<String>, val notes: List<String>,
    )

    @Serializable
    class Scene(val wish: String, val child: Boolean, val prompt: String)

    @Serializable
    class Dump(val calls: List<Call>, val groups: List<Group>, val scenes: List<Scene>, val sceneSchema: String, val review: String, val reviewSchema: String, val hint: String)

    @Test
    fun dump() {
        val book = TestData.book
        val f = ScenarioFactory(book, Random(20))
        val limits = listOf(14, 20, 30, 40, 50)
        val calls = listOf(1.2 to true, 1.8 to true, 2.3 to true, 1.4 to false, 2.2 to false, 2.8 to false, 3.4 to false, 3.9 to false, 4.5 to false, 5.2 to false).mapIndexed { i, (level, child) ->
            val name = if (child) "Leo" else "Ana"
            val l = Learner(name, child, level, memories = if (i % 2 == 0) emptyList() else listOf("has a dog called Max", "likes football"), practise = listOf("things that happened yesterday or last week"))
            val s = f.next(PlayerContext(level, child), person = People.all[i])
            Call(
                s.situation.id, s.personId, name, child, level, Prompts.persona(s, l), s.opener, s.situation.learnerRole, s.situation.goals,
                limits[level.toInt().coerceIn(1, 5) - 1], Prompts.wrapUp(l),
            )
        }
        // On the other side of the counter a small model likes to change sides.
        val serving = book.situations.filter { it.leads }.mapIndexed { i, x ->
            val child = x.audience == Audience.KID
            val level = 1.6 + 0.4 * (i % 5)
            val l = Learner(if (child) "Leo" else "Ana", child, level, memories = if (i % 2 == 0) emptyList() else listOf("has a dog called Max"))
            val s = f.cast(x, PlayerContext(level, child), if (child) null else People.all.filter { !it.child }[i])
            Call(x.id, s.personId, l.name, child, level, Prompts.persona(s, l), s.opener, x.learnerRole, x.goals, limits[level.toInt() - 1], Prompts.wrapUp(l))
        }
        val gf = GroupFactory(TestData.groups, Random(4))
        val groups = listOf("O mundo de blocos" to 1.6, "Domingo em família" to 2.3, "Quem é o espião?" to 3.2, "O projeto atrasado" to 3.6, "Voo atrasado" to 2.8, "Corrida de kart" to 1.9).map { (title, level) ->
            val scene = TestData.groups.scenes.first { it.situation.title == title }
            val child = scene.situation.audience == Audience.KID || level < 2
            val name = if (child) "Leo" else "Ana"
            val l = Learner(name, child, level)
            val s = gf.cast(scene, PlayerContext(level, child))
            val talk = GroupTalk(scene, s.cast, name, Random(3), meaning = TestData.meaning)
            val opener = talk.open().filter { it.who != null && it.text.isNotEmpty() }.joinToString("\n") { "${it.who!!.name}: ${if (it.laugh) "[laughs] " else ""}${it.text}" }
            Group(s.situation.id, s.cast.map { it.name }, name, child, level, Prompts.group(s, l), opener, s.situation.learnerRole, s.situation.goals,
                generateSequence { talk.moment().takeIf { it.isNotEmpty() } }.map { m -> Prompts.moment(l, m.filter { it.who != null && it.text.isNotEmpty() }.map { it.who!!.name to it.text }) }.toList() + Prompts.moment(l, emptyList()) + Prompts.farewell(l),
            )
        }
        val adult = Learner("Ana", false, 2.6)
        val child = Learner("Leo", true, 1.6)
        val scenes = listOf(
            "Quero treinar uma reunião com um cliente americano que está atrasando o pagamento" to adult, "comprar remédio para dor de garganta na farmácia" to adult,
            "conversar com um dragão que perdeu o fogo" to child, "jogar minecraft com um amigo gringo" to child, "entrevista de emprego para programador" to adult,
            "reclamar do barulho do vizinho de cima" to adult, "perdi meu voo no aeroporto e preciso remarcar" to adult, "trocar dinheiro numa casa de câmbio" to adult, "visitar um planeta feito de doces" to child,
            "pedir desculpas para a professora porque esqueci o dever de casa" to child, "ensinar minha avó a usar o celular" to adult,
        ).map { (w, l) -> Scene(w, l.isChild, Prompts.scene(w, l)) }
        val turns = listOf(
            Turn(false, "Hey! How was your weekend?"), Turn(true, "It was good. I go to the beach with my wife and we have a picnic."),
            Turn(false, "That sounds lovely! What did you eat?"), Turn(true, "We ate sandwich and my dog Max stealed one sandwich of me."),
            Turn(false, "Ha! Naughty Max. How old is he?"), Turn(true, "He has three years. I am very happy with him."),
        )
        val d = Dump(calls + serving, groups, scenes, Prompts.SCENE_SCHEMA, Prompts.review(turns, adult, "Grace"), Prompts.REVIEW_SCHEMA, Prompts.hint(f.next(PlayerContext(2.0, false)), turns.dropLast(1), adult))
        File("build").mkdirs()
        File("build/prompts.json").writeText(Json { prettyPrint = true }.encodeToString(Dump.serializer(), d))
        assertTrue((calls + serving).all { it.system.length < 4000 })
        println("longest instructions: ${calls.maxOf { it.system.length }} characters")
    }
}

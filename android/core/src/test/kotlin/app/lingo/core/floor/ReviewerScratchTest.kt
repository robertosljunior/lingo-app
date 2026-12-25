package app.lingo.core.floor

// TEMPORARY, by the reviewer: checks suspicions and is removed again right after it ran. Never to be committed.

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.GroupScene
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Following
import app.lingo.core.talk.GroupTalk
import java.io.File
import kotlin.random.Random
import org.junit.Test

class ReviewerScratchTest {
    private val out = StringBuilder()
    private fun put(s: String) { out.append(s).append('\n') }
    private fun scene(title: String): GroupScene = TestData.groups.scenes.first { it.situation.title == title }
    private fun List<Cue>.words(): String = filter { it.who != null && it.text.isNotEmpty() }.joinToString("\n") { "    ${it.who!!.name}: ${it.text}" + (it.act?.let { a -> "   <$a>" } ?: "") }

    /** What DirectedPartner does, line by line. */
    private class Call(val scene: GroupScene, val cast: List<String>, seed: Int, val learner: String = "Caio", can: Can = Can(), temper: Temper? = null, mode: Mode = scene.mode, val past: Agreement? = null) {
        val people = cast.map { People[it] }
        val ideas = Ledger()
        val talk = GroupTalk(scene, people, learner, Random(seed), TestData.meaning, ideas, true)
        val floor = Floor(cast, mode, false, agreed = true, can = can, ideas = ideas)
        val director = Director(people, learner, floor, Repartee(people, learner, scene.matters, emptyList(), Random(seed + 1)) { temper ?: Temper.of(it) }, Random(seed + 2), can, scene.situation.words)
        var over = false
        var written: List<Cue> = emptyList()

        fun through(lines: List<Cue>, begun: Boolean = false, more: Boolean = true): List<Cue> {
            written = lines
            if (!begun) director.begin()
            return lines.flatMap(director::add) + if (over || !more) director.rest() else director.end()
        }

        private fun settled(a: GroupTalk.Answer): List<Cue> {
            over = a.ends
            return a.cues
        }

        fun open(): List<Cue> = through(past?.let(talk::again) ?: talk.open())
        fun read(text: String, certainty: Double = 1.0): Reply = Understood.of(text, certainty, director.question ?: talk.settles, lost = Following.isLost(text), again = Following.wantsAgain(text, scene.situation.leads), people = people, answers = talk.timeIsTheAnswer(text))
        fun hears(text: String, certainty: Double = 1.0): List<Cue> {
            written = emptyList()
            val r = read(text, certainty)
            if (r.wants == Reply.Wants.AGAIN || r.wants == Reply.Wants.HELP || over) {
                director.heard(r)
                return through(settled(talk.answer(text)))
            }
            val first = director.heard(r)
            if (!first.goesOn) return first.cues
            return first.cues + through(settled(if (first.skips) talk.goOn() else talk.answer(text)), begun = true)
        }

        fun silent(times: Int): List<Cue>? {
            val offered = director.quiet(times * 9000L, Quiet.Because.LEARNER, 9000L)
            if (offered != null && times == 1) return offered
            return if (times > 2) null else through(settled(talk.silence(times)), more = times > 1)
        }

        fun state(): String = ideas.all.joinToString("; ") { "${it.id} ${if (it.yes) "yes" else "no"} ${it.stands} ${it.details.mapValues { d -> d.value.value }}" }
    }

    private fun exp(name: String, work: () -> Unit) {
        put("\n######## $name")
        runCatching(work).onFailure { put("!!! ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** One answer in one place of a scene. */
    private fun one(title: String, before: List<String>, vararg answers: String, seed: Int = 4, cast: List<String>? = null) {
        for (x in answers) {
            val g = scene(title)
            val c = Call(g, cast ?: g.casts.first(), seed)
            c.open()
            before.forEach { c.hears(it) }
            val asked = c.director.question?.text
            put("  $title | $asked | CAIO: $x\n${c.hears(x).take(4).words()}\n    [${c.state()}]")
        }
    }

    @Test
    fun suspicions() {
        exp("G1 begun again: every plan") {
            for (g in TestData.groups.scenes.filter { it.matters.isNotEmpty() }) for (m in g.matters) for (yes in listOf(true, false)) {
                val a = Agreement(g.situation.id, g.situation.title, listOf(Agreement.Settled(m.id, m.what, g.casts.first().first(), yes)))
                runCatching { Call(g, g.casts.first(), 3, past = a).open().words() }.onFailure { put("  ${g.situation.title} ${m.id} $yes: !!! ${it.javaClass.simpleName} ${it.message}") }
            }
        }
        exp("G2 an old no, and yes, it still holds") {
            for (title in listOf("Uma loja primeiro", "Quatro dias livres")) {
                val g = scene(title)
                val c = Call(g, g.casts.first(), 2, past = Agreement(g.situation.id, g.situation.title, listOf(Agreement.Settled(g.matters.first().id, g.matters.first().what, g.casts.first().first(), false))))
                put(c.open().words())
                put("  CAIO: Yes.\n" + c.hears("Yes.").words())
                put("    [${c.state()}]")
            }
        }
        exp("G3 asked whether it still holds, and nobody answers that") {
            val g = scene("Uma loja primeiro")
            val a = Agreement(g.situation.id, g.situation.title, listOf(Agreement.Settled("pilot", "start with one store", "marcus", true, mapOf("store" to "the small one"))))
            for (way in listOf("silence", "skip")) {
                val c = Call(g, g.casts.first(), 2, past = a)
                put("-- $way\n" + c.open().words())
                if (way == "silence") {
                    c.silent(1)
                    put("  (silent twice)\n" + c.silent(2)?.words())
                } else put("  CAIO: Can we skip this one?\n" + c.hears("Can we skip this one?").words())
                put("  CAIO: The big one downtown.\n" + c.hears("The big one downtown.").words())
                put("    [${c.state()}]")
            }
            val p = scene("Festa surpresa")
            val e = Call(p, p.casts.first(), 2, past = Agreement(p.situation.id, p.situation.title, listOf(Agreement.Settled("party", "have a surprise party", "aoife", true, mapOf("place" to "in the park")))))
            put("-- the party\n" + e.open().words())
            put("  CAIO: No.\n" + e.hears("No.").words())
            put("  CAIO: In the garden.\n" + e.hears("In the garden.").words())
            put("-- other ways to say that it holds")
            for (x in listOf("That's right.", "Of course.", "I think so.", "It is.", "Right.")) {
                val c = Call(g, g.casts.first(), 2, past = a)
                c.open()
                put("  CAIO: $x\n" + c.hears(x).take(2).words())
            }
        }
        exp("G4 the learner speaks before the plan was heard") {
            // "Caio, can you hear us?" is the first line, and four more follow it.
            one("Uma loja primeiro", emptyList(), "Yes, I can hear you.", "Yes, I can.")
        }
        exp("G5 the first of the list, or what was meant") {
            one("Praia ou montanha?", emptyList(), "The mountains are cheaper than the beach.", "I hate the beach, so the mountains.")
            one("Quatro dias livres", listOf("The lake, please."), "I work on Friday, so Saturday is better.", "I can't leave before Saturday.", "Let's go on Saturday.")
            one("Quatro dias livres", emptyList(), "I would like something else.", "No, something else.")
            one("Uma loja primeiro", emptyList(), "The small one is too small, so the big one.", "I don't like the big one.")
            one("Uma loja primeiro", listOf("The small one.", "It's cheaper.", "No, it's fine.", "My friend can help."), "I don't think we can start on Monday.")
            one("Uma pizza para todos", listOf("I like cheese.", "I eat everything."), "One big pizza for the three of us.", "One pizza and two juices.")
        }
        exp("G6 answers that are read as wishes") {
            one("Uma loja primeiro", listOf("The small one.", "It's cheaper."), "It's too much.")
            one("O projeto atrasado", listOf("It is late.", "The design is a problem."), "More time!")
            one("O projeto atrasado", listOf("It is late.", "The design is a problem.", "I need two people.", "The first page."), "I need more time.", "It's too hard.")
            one("A torre impossível", listOf("Yes, I have.", "Left!"), "Wait a second!")
        }
        exp("G7 never sure") {
            val g = scene("Uma loja primeiro")
            val c = Call(g, g.casts.first(), 4)
            c.open()
            repeat(6) { put(c.hears("The small one on the corner.", 0.5).words()) }
        }
        exp("G8 a hint? yes") {
            for (seed in 1..12) {
                val g = scene("Uma loja primeiro")
                val c = Call(g, g.casts.first(), seed)
                c.open()
                val offered = c.silent(1)!!.words()
                if ("hint" !in offered) continue
                put("$offered\n  CAIO: Yes, please.\n" + c.hears("Yes, please.").words())
                put("    [${c.state()}]")
                break
            }
        }
        exp("G9 under pressure") {
            one("Cinco minutos para decidir", emptyList(), "Let's launch in May.", "I think we should launch in May.", "Of course we launch it.")
            one("Cinco minutos para decidir", listOf("Yes, let's go ahead.", "The customers are asking for it.", "I need the numbers first."), "Sorry, I have to go. Bye!")
        }
        exp("G10 the names of who asks") {
            var hit = 0
            var calls = 0
            val scenes = HashSet<String>()
            for (g in TestData.groups.scenes) for (cast in g.casts) for (seed in 1..2) {
                val c = Call(g, cast, seed)
                val r = Random(seed * 77 + cast.hashCode())
                calls++
                var any = false
                var cues = c.open()
                var t = 0
                while (true) {
                    if (cues.any { it.act == Act.INVITE } && c.written.any { '?' in it.text }) { any = true; scenes += g.situation.title }
                    if (c.over || t++ > 30) break
                    cues = c.hears(listOf("Yes, I think so.", "I don't know.", "I like it a lot.", "It was in the kitchen.", "My brother is very funny.").random(r))
                }
                if (any) hit++
            }
            put("  a second question behind the one of the scene: $hit of $calls calls, ${scenes.size} scenes")
        }
        exp("G11 another question of the model is taken for the written one") {
            for ((title, id, about) in listOf(Triple("Que filme vamos ver?", "film", "pick"), Triple("O projeto atrasado", "date", "when"), Triple("Um bichinho novo", "pet", "yes"), Triple("Uma pizza para todos", "big", "count"))) {
                val q = scene(title).matters.first { it.id == id }.asks.first { it.about == about }
                val w = listOf(Cue(People["grace"], q.text.replace("{name}", "Caio"), question = q, asks = LEARNER))
                for (t in listOf("Really?", "A fridge?", "Are you hungry, Caio?")) put("  $title, $id.$about: \"$t\" -> ${if (Retold(w).of(Cue(People["leila"], t)).question != null) "taken for it" else "another question"}")
                put("    and then \"No, I'm not.\" says ${q.read("No, I'm not.")}")
            }
        }
        exp("G12 silence that moved the scene on, and then the line was cut") {
            val g = scene("Uma loja primeiro")
            val c = Call(g, g.casts.first(), 5)
            c.open()
            c.silent(1)
            put("  said before the cut:\n" + c.silent(2)!!.words())
            val d = Call(g, g.casts.first(), 5)
            d.open()
            put("  said after it, to 'Because it is cheaper.':\n" + d.hears("Because it is cheaper.").words())
        }
        exp("G13 they insist") {
            var same = 0
            for (seed in 1..40) {
                val g = scene("Festa surpresa")
                val c = Call(g, g.casts.first(), seed)
                c.open()
                if (c.hears("No, I don't like it.").first().text == c.hears("I don't like it, let's not do it.").first().text) same++
            }
            put("  asked twice instead of once; with the very same sentence in $same of 40")
        }
        File("C:/Users/BOB/AppData/Local/Temp/claude/s/211139265913/scratchpad/scratch-out4.txt").writeText(out.toString())
    }
}

package app.lingo.core.floor

import app.lingo.core.people.People
import app.lingo.core.voice.Intent
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 32 cases of docs/android-next/pos-0.5/cenarios.tsv, with a clock and dice of our own, and a thousand calls for each mode that nobody has written. */
class FloorTest {
    /** Beto and Ana of the plan are parts: here Tom proposes and Priya reacts. */
    private val beto = "tom"
    private val ana = "priya"
    private val kind = Temper(eager = 0.5f, doubting = 0f, merry = 0.8f, detail = 0.3f, warm = 1f)
    private val doubter = kind.copy(doubting = 1f)

    private val pilot = Matter(
        "pilot", "start with one store",
        builds = listOf("Good idea, {by}. If we start with one store, we can compare costs before we expand.", "I like that. One store means one team, and we learn fast."),
        doubts = listOf("I see your point, {by}. I'm worried one store won't tell us enough.", "One store is cheap, but we lose a whole month."),
        instead = listOf("Okay, so no test in one store. What would you try instead, {name}?"),
        asks = listOf(
            Question("pilot", "store", "Which store would you pick, {name}?", listOf(listOf("small", "corner") to "+the small one", listOf("big", "downtown") to "+the big one downtown")),
            Question("pilot", "date", "When should we start, {name}?", listOf(listOf("march") to "in March", listOf("may") to "in May", listOf("wait") to "-later")),
        ),
        sums = listOf("Then it's settled. We start with {pilot.store/one store}."),
    )
    private val sounds = listOf(ana, beto, "marcus").flatMap { p -> listOf(Sound(p, Act.LISTEN, "$p-mm", 320), Sound(p, Act.LISTEN, "$p-yeah", 300), Sound(p, Act.LAUGH, "$p-ha", 420), Sound(p, Act.CHEER, "$p-yay", 440)) }

    private fun floor(mode: Mode = Mode.CASUAL, child: Boolean = false, agreed: Boolean = false, can: Can = Can(), people: List<String> = listOf(beto, ana)) = Floor(people, mode, child, agreed, can)
    private fun talk(temper: Temper = kind, sounds: List<Sound> = this.sounds, people: List<String> = listOf(beto, ana)) = Repartee(people.map { People[it] }, "Caio", listOf(pilot), sounds, Random(4)) { temper }
    private val proposes = listOf(Proposes("pilot", pilot.what))

    /** Tom has proposed it, and everybody heard it. */
    private fun Floor.proposed(at: Long = 0): Floor = apply { on(Began(at, beto, "Let's start with one store.", proposes)) }
    private fun Floor.says(m: Move, at: Long) = on(Began(at, m.who, m.wish.text, asks = if (m.act == Act.INVITE) LEARNER else null, says = m.act.says))
    private fun Floor.learner(r: Reply, at: Long, wishes: List<Wish> = emptyList()): List<Move> = on(LearnerTakes(at)).let { on(LearnerAnswered(at + 2000, r), wishes) }
    private fun ask(who: String, text: String = "But what about the weekend? Who works then?") = Wish(who, Act.ASK, beto, text, intent = Intent.CURIOUS)

    private val cases: Map<String, () -> Unit> = mapOf(
        "C01" to {
            val f = floor().proposed().apply { heard() }
            val t = talk()
            val a = f.on(Ended(2500), t.wishes(f, beto)).single()
            assertTrue("$a", a.who == ana && a.act == Act.BUILD && a.wish.idea == "pilot" && "store" in a.wish.text)
            assertTrue("praise alone says nothing: ${a.wish.text}", a.wish.text.split(' ').size > 8)
            f.says(a, 2700)
            val b = f.on(Ended(6000), t.wishes(f, ana)).single()
            assertTrue("$b", b.act == Act.INVITE && b.wish.to == LEARNER && b.wish.text in listOf("Which store would you pick, Caio?", "When should we start, Caio?"))
        },
        "C02" to {
            val f = floor().proposed()
            f.on(Ended(2000))
            f.on(Began(2300, beto, "On second thought, let's not do that.", listOf(Proposes("pilot", pilot.what, yes = false))))
            f.heard()
            val a = f.on(Ended(4500), talk().wishes(f, beto)).single()
            assertTrue("$a", a.act == Act.ASK && "instead" in a.wish.text)
            assertEquals("a line about the plan that is off", Why.AGAINST_THE_FACTS, floor().proposed().apply { on(Ended(1)); ideas.take(Decides("pilot", false), beto, 2) }.on(WantsIn(5, Wish(ana, Act.BUILD, text = "We save money.", idea = "pilot"))).single().why)
        },
        "C03" to {
            val f = floor().proposed()
            f.heard()
            val before = f.ideas["pilot"]
            val a = f.on(Gap(1500, 300, sure = true, danger = false), talk().signs(beto)).single()
            assertTrue("$a", a.who == ana && a.act == Act.LISTEN && a.wish.clip != null)
            assertEquals("Beto goes on", beto, f.holder)
            assertEquals("an mm-hmm agrees to nothing", before, f.ideas["pilot"])
        },
        "C04" to {
            val f = floor().proposed()
            assertEquals(Why.COVERS, f.on(Gap(1500, 300, sure = true, danger = true), talk().signs(beto)).single().why)
            assertEquals(Why.NOT_SURE_WHERE, f.on(Gap(1700, 300, sure = false, danger = false), talk().signs(beto)).single().why)
            for (next in listOf("not this year", "it's thirteen dollars", "\$3,000 a month", "we can't pay", "Tom said so", "on Friday", "the twenty-first")) assertTrue(next, Clauses.danger(Clauses.of("Well, $next").first().next, setOf("tom")))
            assertFalse(Clauses.danger(listOf("and", "the", "team"), setOf("tom")))
        },
        "C05" to {
            val f = floor().proposed()
            val m = f.on(WantsIn(1200, ask(ana)))
            assertEquals(listOf(Act.YIELD, Act.HOLD), m.map { it.act })
            assertTrue("$m", m[0].who == ana && m[1].who == beto && m[1].wish.to == ana && m.none { it.act.says })
            assertEquals("no quarrel about who may quarrel", Why.ENOUGH, f.on(WantsIn(1500, ask(ana, "I said something else now, really"))).single().why)
        },
        "C06" to {
            val f = floor().proposed()
            f.on(WantsIn(1200, ask(ana)))
            val m = f.on(Ended(3000))
            assertEquals(listOf(Act.HAND_OVER, Act.ASK), m.map { it.act })
            assertTrue("$m", m[0].who == beto && m[0].wish.to == ana && m[1].who == ana)
            f.says(m[1], 3500)
            assertTrue("once is enough", f.on(Ended(6000)).none { it.act == Act.HAND_OVER } && f.promise == null)
        },
        "C07" to {
            val f = floor().proposed()
            f.on(Ended(2000))
            val m = f.on(WantsIn(2100, ask(ana))).single()
            assertTrue("$m", m.act == Act.ASK && m.who == ana && f.promise == null)
        },
        "C08" to {
            val f = floor().proposed().apply { heard() }
            val a = f.on(Ended(2500), talk(doubter).wishes(f, beto)).single()
            assertTrue("$a", a.act == Act.OBJECT && a.wish.intent == Intent.SERIOUS && a.wish.text.contains(Regex("worried|cheap, but")))
        },
        "C09" to {
            val f = floor()
            f.on(Began(0, beto, "And then I see that it's the wrong house.", tone = Tone.FUNNY))
            val laugh = talk().signs(beto).filter { it.act == Act.LAUGH }
            assertEquals("nobody laughs before the end", Act.WAIT, f.on(Gap(900, 400, sure = true, danger = false), laugh).single().act)
            assertEquals(Act.LAUGH, f.on(Ended(3000), laugh).single().act)
            val plain = floor().apply { on(Began(0, beto, "We open at nine.")) }
            assertEquals("nothing was funny", Act.WAIT, plain.on(Ended(3000), laugh).single().act)
        },
        "C10" to {
            val f = floor()
            fun news(at: Long) = f.on(Began(at, beto, "We won! $at", tone = Tone.GLAD)).let { f.on(Ended(at + 2000), listOf(Wish(ana, Act.CHEER, beto, clip = "priya-yay", lasts = 440, strength = 1f))).single() }
            val a = news(0)
            assertTrue("$a", a.act == Act.CHEER && a.wish.strength <= 0.8f && a.wish.clip == "priya-yay")
            assertEquals("the same sound at once is a machine", Act.WAIT, news(20_000).act)
        },
        "C11" to {
            val f = floor()
            val laughs = talk().signs(LEARNER).filter { it.act == Act.LAUGH }
            val a = f.learner(Reply(tone = Tone.HARD), 0, laughs).single()
            assertTrue("$a", a.act == Act.SUPPORT && a.wish.intent == Intent.SUPPORT && a.wish.strength < 0.5f)
            assertTrue("nobody laughs at the learner", floor().learner(Reply(tone = Tone.FUNNY), 0, laughs).none { it.act == Act.LAUGH })
        },
        "C12" to {
            val f = floor(Mode.MEETING).proposed()
            f.on(Topic(0, "pilot"))
            f.on(Ended(2000))
            f.ideas.take(Decides("pilot", true), LEARNER, 2)
            f.on(Began(3000, beto, "Okay, next item.", listOf(Closes("pilot")), says = false))
            f.on(Topic(3100, "owner"))
            val back = Wish(ana, Act.BUILD, text = "And one store is cheaper, too.", idea = "pilot")
            val on = Wish(ana, Act.ASK, LEARNER, "Who owns the pilot?", written = true)
            assertEquals("Who owns the pilot?", f.on(Ended(4500), listOf(back, on)).single().wish.text)
            assertEquals(Idea.Stands.CLOSED, f.ideas["pilot"]!!.stands)
        },
        "C13" to {
            val f = floor(Mode.MEETING)
            fun quiet(ms: Long, because: Quiet.Because = Quiet.Because.LEARNER) = f.on(Quiet(ms, ms, because, 9000)).single()
            assertEquals(Why.THINKING, quiet(5000).why)
            val a = quiet(9100)
            assertTrue("$a", a.act == Act.GIVE_TIME && a.wish.intent == Intent.SUPPORT)
            assertEquals("offered once", Act.WAIT, quiet(18_000).act)
        },
        "C14" to {
            val f = floor(Mode.MEETING)
            f.on(Topic(0, "date"))
            val a = f.learner(Reply(wants = Reply.Wants.SKIP), 100).single()
            assertTrue("$a", a.act == Act.NEXT && a.why == Why.SKIPPED && "date" in f.pending)
            f.on(Topic(5000, "date"))
            f.learner(Reply(about = true), 6000)
            assertTrue("they came back to it", f.pending.isEmpty())
        },
        "C15" to {
            val f = floor(Mode.PRESSURE, agreed = true)
            f.on(Topic(0, "go"))
            val acts = (1..4).map { f.learner(Reply(about = false), it * 5000L).map(Move::act) }
            assertEquals("asked for a straight answer once", listOf(1), acts.indices.filter { Act.PRESS in acts[it] })
        },
        "C16" to {
            val f = floor(Mode.PRESSURE, agreed = true).proposed()
            f.on(Ended(2000))
            repeat(3) { assertTrue("long is not beside the point", f.learner(Reply(about = true, claims = listOf(Decides("pilot", true))), 3000L + it * 4000, talk().wishes(f, LEARNER)).none { m -> m.act == Act.PRESS }) }
            assertEquals(Idea.Stands.AGREED, f.ideas["pilot"]!!.stands)
            assertTrue(talk().wishes(f, LEARNER).any { it.act == Act.SUM })
        },
        "C17" to {
            for ((child, agreed) in listOf(true to true, true to false, false to false)) {
                val f = floor(Mode.PRESSURE, child, agreed)
                assertNotEquals(Mode.PRESSURE, f.mode)
                val m = (1..6).flatMap { f.learner(Reply(about = false), it * 5000L) }
                assertTrue("$m", m.none { it.act == Act.PRESS || it.wish.intent == Intent.SERIOUS })
            }
        },
        "C18" to {
            val f = floor(Mode.PRESSURE, agreed = true)
            val m = (1..5).flatMap { f.learner(Reply(sure = false, about = false), it * 5000L) }
            assertTrue("asked for once more: $m", m.first().act == Act.CHECK && m.first().why == Why.UNCLEAR)
            assertTrue("and then they get on, and hold it against nobody: $m", m.drop(1).all { it.act == Act.WAIT })
            assertEquals(Why.PHONE_WORKS, f.on(Quiet(60_000, 30_000, Quiet.Because.PHONE, 9000)).single().why)
        },
        "C19" to {
            val f = floor().proposed()
            val a = f.on(Gap(1500, 300, sure = true, danger = false), talk().signs(beto)).single()
            assertTrue(f.still(a, 1550))
            f.on(LearnerTakes(1600))
            assertFalse("the learner speaks", f.still(a, 1610))
            assertEquals(LEARNER, f.holder)
        },
        "C20" to {
            val f = floor(Mode.PRESSURE, agreed = true).proposed()
            f.heard()
            val before = f.ideas["pilot"]
            val m = (1..4).flatMap { f.learner(Reply(theirs = false, about = false, claims = listOf(Decides("pilot", false))), it * 3000L) }
            assertTrue("$m", m.all { it.act == Act.WAIT && it.why == Why.NOT_THE_LEARNER })
            assertEquals("a cough decides nothing", before, f.ideas["pilot"])
        },
        "C21" to {
            val f = floor().proposed()
            val a = f.on(Gap(1500, 300, sure = true, danger = false), talk(sounds = emptyList()).signs(beto)).single()
            assertTrue("a nod: $a", a.act == Act.LISTEN && a.wish.clip == null && a.wish.text.isEmpty())
        },
        "C22" to {
            val f = floor().proposed()
            val a = f.on(Gap(1500, 300, sure = true, danger = false), talk().signs(beto)).single()
            assertFalse("too late", f.still(a, a.until + 1))
            f.on(Stopped(1550, Stopped.What.PAUSE))
            assertFalse("from before the pause", f.still(a, 1560))
        },
        "C23" to {
            val a = floor().proposed().apply { heard() }
            val b = floor()
            assertNull("another profile knows nothing of it", b.ideas["pilot"])
            b.on(Stopped(1, Stopped.What.PROFILE))
            assertEquals("start with one store", a.ideas["pilot"]!!.what)
        },
        "C24" to {
            val f = floor().proposed()
            f.on(Ended(2000))
            f.on(Began(2100, ana, "Good idea!"))
            val m = f.on(WantsIn(2200, Wish(ana, Act.BUILD, text = "Good idea, Tom. We can compare costs.", idea = "pilot"))).single()
            assertEquals(Why.USED, m.why)
            val clip = Wish(beto, Act.LISTEN, clip = "tom-mm", lasts = 300)
            assertEquals("tom-mm", f.on(Gap(3000, 300, sure = true, danger = false), listOf(clip)).single().wish.clip)
            f.on(Ended(3500))
            f.on(Began(30_000, ana, "Then we go on."))
            assertEquals(Why.USED, f.on(Gap(31_000, 300, sure = true, danger = false), listOf(clip)).single().why)
        },
        "C25" to {
            val f = floor(Mode.PRESSURE, agreed = true)
            f.on(Topic(0, "date"))
            for ((w, act) in listOf(Reply.Wants.TIME to Act.GIVE_TIME, Reply.Wants.AGAIN to Act.AGAIN, Reply.Wants.HELP to Act.SUPPORT)) {
                val m = f.learner(Reply(wants = w, about = false), 1000, talk().wishes(f, LEARNER)).single()
                assertTrue("$m", m.act == act && m.wish.intent == Intent.SUPPORT)
            }
            assertTrue("nothing was left behind", f.pending.isEmpty())
        },
        "C26" to {
            val f = floor().proposed()
            f.on(WantsIn(1000, ask(ana)))
            val a = f.on(Ended(2000)).last()
            f.on(Stopped(2100, Stopped.What.ROUTE))
            assertFalse(f.still(a, 2110))
            assertNull(f.holder)
        },
        "C27" to {
            val f = floor(can = Can(overlap = false)).proposed()
            assertEquals(Why.NOT_FINISHED, f.on(WantsIn(1000, ask(ana))).single().why)
            assertTrue("longer than the pause: only a nod", f.on(Gap(1200, 260, sure = true, danger = false), listOf(Wish(ana, Act.LISTEN, clip = "x", lasts = 320))).single().wish.clip == null)
            assertEquals("and speaks when Beto has finished", ana, f.on(Ended(2000)).last().who)
        },
        "C28" to {
            val f = floor(can = Can(signs = false, sounds = false, overlap = false)).proposed()
            assertEquals(Why.OFF, f.on(Gap(1000, 400, sure = true, danger = false), talk().signs(beto)).single().why)
            val g = floor().proposed()
            val a = g.on(Gap(1000, 400, sure = true, danger = false), talk().signs(beto)).single()
            g.on(Stopped(1100, Stopped.What.SWITCHED_OFF))
            assertFalse(g.still(a, 1110))
            g.on(Began(2000, beto, "We go on as it was written."))
            assertEquals(Why.OFF, g.on(Gap(20_000, 400, sure = true, danger = false), talk().signs(beto)).single().why)
        },
        "C29" to {
            val l = Ledger()
            l.take(Proposes("pilot", pilot.what), beto, 1)
            l.take(Settles("pilot", "date", "in March"), beto, 2)
            pilot.asks[1].read("No, wait, in May. May is better.").forEach { l.take(it, LEARNER, 4) }
            assertEquals("in May" to LEARNER, l["pilot"]!!.details["date"]!!.let { it.value to it.by })
            l.take(Settles("pilot", "date", "in March"), ana, 6)
            assertEquals("the old date stays gone", "in May", l["pilot"]!!.details["date"]!!.value)
        },
        "C30" to {
            val all = listOf(beto, ana, "marcus")
            val f = floor(people = all)
            f.on(Began(0, beto, "Priya, how much is it?", asks = ana))
            val m = f.on(Ended(2000), listOf(Wish("marcus", Act.ANSWER, text = "A lot!"), Wish(ana, Act.ANSWER, text = "Three thousand for each.")))
            assertEquals(listOf(ana), m.map { it.who })
        },
        "C31" to {
            val f = floor().proposed()
            f.on(WantsIn(1000, ask(ana)))
            val answer = Wish(beto, Act.ANSWER, LEARNER, "About three thousand.")
            val m = f.learner(Reply(asks = beto), 1500, listOf(answer))
            assertEquals("the learner first", "About three thousand.", m.single().wish.text)
            f.says(m.single(), 4000)
            assertEquals("and then Ana, who was promised it", ana, f.on(Ended(6000)).last().who)
            val g = floor().proposed()
            g.on(WantsIn(1000, ask(ana)))
            assertEquals(listOf(Act.HAND_OVER, Act.ASK), g.learner(Reply(), 1500).map { it.act })
            val h = floor().proposed()
            h.on(WantsIn(1000, ask(ana)))
            h.on(Topic(1200, "something else"))
            assertTrue("they talk about something else now", h.learner(Reply(), 1500).none { it.act == Act.HAND_OVER })
        },
        "C32" to {
            val f = floor(Mode.PRESSURE, agreed = true)
            f.on(Topic(0, "go"))
            f.learner(Reply(about = false), 0)
            val press = f.learner(Reply(about = false), 5000).single()
            assertEquals(Act.PRESS, press.act)
            f.on(Stopped(7100, Stopped.What.COMFORT))
            assertFalse(f.still(press, 7110))
            assertEquals(Mode.MEETING, f.mode)
            val out = floor(Mode.PRESSURE, agreed = true).let { g -> g.learner(Reply(wants = Reply.Wants.OUT), 0).single() to g.mode }
            assertTrue("$out", out.first.act == Act.SUPPORT && out.second == Mode.MEETING)
            f.on(Topic(8000, "another"))
            assertTrue((1..4).flatMap { f.learner(Reply(about = false), 8000L + it * 3000) }.none { it.act == Act.PRESS })
        },
    )

    @Test
    fun everyCaseOfThePlan() {
        val rows = File("../../docs/android-next/pos-0.5/cenarios.tsv").readLines().drop(1).filter { it.isNotBlank() }.map { it.substringBefore('\t') }
        assertEquals("every case of the table has its test, and no other", rows, cases.keys.toList())
        val wrong = cases.mapNotNull { (id, run) -> runCatching(run).exceptionOrNull()?.let { "$id: ${it.message}" } }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** Whatever happens, in whatever order. */
    @Test
    fun aThousandCallsForEachMode() {
        val people = listOf(beto, ana, "marcus")
        for (mode in Mode.entries) for (seed in 0 until 1000) {
            val r = Random(seed * 7 + mode.ordinal)
            val child = r.nextInt(4) == 0
            val agreed = r.nextInt(3) > 0
            val can = Can(sounds = r.nextInt(4) > 0, overlap = r.nextInt(4) > 0)
            val f = Floor(people, mode, child, agreed, can)
            val t = Repartee(people.map { People[it] }, "Caio", listOf(pilot), sounds, r)
            val where = "$mode, call $seed"
            var at = 0L
            var heardSign = -100_000L
            val lastSounds = ArrayDeque<String>()
            var promised = false
            var items = 0
            val pressed = HashMap<Int, Int>()
            var signsInTurn = 0
            var turn = -1
            repeat(60) {
                at += 200 + r.nextInt(4000)
                val holder = f.holder
                val before = f.promise
                val generation = f.generation
                val dropped: Boolean
                val e: Event = when (r.nextInt(16)) {
                    in 0..3 -> Began(at, people.random(r), "Line number $it.", if (r.nextInt(3) == 0) listOf(if (r.nextInt(3) == 0) Proposes("pilot", pilot.what, false) else proposes.single()) else emptyList(), listOf(null, null, LEARNER, ana).random(r), Tone.entries.random(r))
                    in 4..6 -> Gap(at, 100 + r.nextInt(500), r.nextInt(5) > 0, r.nextInt(3) == 0)
                    in 7..9 -> Ended(at, r.nextInt(6) > 0)
                    10, 11 -> WantsIn(at, ask(people.random(r), "Wish number $it, and what about that?"))
                    12 -> LearnerTakes(at)
                    13 -> LearnerAnswered(at, Reply(Reply.Wants.entries.random(r), r.nextInt(6) > 0, r.nextInt(4) > 0, listOf(null, true, false).random(r), if (r.nextInt(3) == 0) listOf(Decides("pilot", r.nextBoolean())) else emptyList(), listOf(null, ana).random(r), Tone.entries.random(r)))
                    14 -> if (r.nextBoolean()) Quiet(at, r.nextLong(20_000), Quiet.Because.entries.random(r), 9000) else Topic(at, "item ${++items}")
                    else -> Stopped(at, listOf(Stopped.What.PAUSE, Stopped.What.ROUTE, Stopped.What.COMFORT).random(r))
                }
                dropped = e is Topic || e is Stopped
                val moves = f.on(e, t.wishes(f, holder ?: LEARNER))
                assertTrue("$where: generations only go up", f.generation >= generation)
                if (f.turn != turn) signsInTurn = 0.also { turn = f.turn }
                for (m in moves) {
                    val w = "$where, event $it $e: $m"
                    assertTrue(w, m.wish.strength <= 0.8f)
                    assertTrue(w, m.who in people || m.act == Act.WAIT)
                    if (m.act == Act.PRESS) {
                        assertTrue("pressure for whoever did not ask for it, $w", mode == Mode.PRESSURE && !child && agreed)
                        assertEquals("pressed twice about one thing, $w", null, pressed.put(items, it))
                    }
                    if (holder == LEARNER && e !is LearnerAnswered) assertTrue("over the learner, $w", m.act == Act.WAIT || !m.act.says && m.act != Act.HOLD)
                    if (e is Gap) assertTrue("a pause is not an invitation, $w", m.act == Act.WAIT || m.act == Act.LISTEN && !e.danger && e.sure)
                    if (m.act == Act.LAUGH) assertTrue(w, e is Ended)
                    if (m.act.sign) {
                        assertTrue("two signs in a turn, $w", signsInTurn++ == 0)
                        assertTrue("signs in a row, $w", at - heardSign >= 8000)
                        heardSign = at
                        m.wish.clip?.let { c ->
                            assertTrue(w, can.sounds && c !in lastSounds)
                            lastSounds.addLast(c)
                            if (lastSounds.size > 5) lastSounds.removeFirst()
                        }
                    }
                }
                assertTrue("$where: ${moves.map { m -> m.act }}", moves.count { m -> m.act.says } <= 1)
                // A promise ends in the floor, in a reason, or it still stands.
                if (before != null && f.promise == null) assertTrue(
                    "$where, event $it $e: a promise was forgotten: $moves",
                    dropped || moves.any { m -> m.act == Act.HAND_OVER } || moves.any { m -> m.who == before.to } || holder == before.to || f.ideas[before.wish.idea ?: ""]?.yes == false || before.wish.text.isNotEmpty(),
                )
                promised = promised || f.promise != null
            }
            if (f.promise != null) {
                val p = f.promise!!
                f.on(Began(at + 100, p.by, "The last line of all."))
                val m = f.on(Ended(at + 3000))
                assertTrue("$where: nobody gave the floor to ${p.to}: $m", f.promise == null)
            }
        }
    }

    @Test
    fun theSameCallAlwaysTakesTheSameWay() {
        fun run(): String {
            val f = floor()
            val t = talk(Temper())
            f.proposed()
            val a = f.on(Gap(900, 300, sure = true, danger = false), t.wishes(f, beto)) + f.on(Ended(2000), t.wishes(f, beto))
            return a.toString()
        }
        assertEquals(run(), run())
    }

    @Test
    fun whatWasNotHeardWasNotSaid() {
        val f = floor().proposed()
        f.on(LearnerTakes(300))
        assertNull("cut before it was out", f.ideas["pilot"])
        assertTrue("nobody builds on it", talk().wishes(f, beto).none { it.idea != null })
    }

    @Test
    fun whatTheLearnerMeans() {
        val which = pilot.asks[0]
        fun of(s: String, q: Question? = which, sure: Double = 0.9) = Understood.of(s, sure, q, people = listOf(People[beto], People[ana]))
        assertEquals("the small one", (of("I'd pick the small one, I think.").claims[1] as Settles).value)
        assertEquals(true, of("The small one.").about)
        assertEquals("beside the question", false, of("Well, there are many things to think about here.").about)
        assertEquals("nobody can tell from two words", null, of("Hmm, coffee.").about)
        assertEquals("asking back is no way around it", null, of("What do you think about it, Priya?").about)
        assertEquals(ana, of("How much is it, Priya?").asks)
        assertEquals(listOf(Decides("pilot", false)), of("No, let's wait a little.").claims)
        assertEquals(listOf(Decides("pilot", false), Settles("pilot", "date", "later")), of("I think we should wait.", pilot.asks[1]).claims)
        for ((s, w) in listOf(
            "Give me a second." to Reply.Wants.TIME, "Let me think." to Reply.Wants.TIME, "Can we skip this one?" to Reply.Wants.SKIP, "Next question, please." to Reply.Wants.SKIP, "Help me, please." to Reply.Wants.HELP, "What should I say?" to Reply.Wants.HELP,
            "Please stop, this is too much." to Reply.Wants.OUT, "I need more time" to Reply.Wants.TIME, "The small one, next to the station." to Reply.Wants.NOTHING, "I think the second store is better." to Reply.Wants.NOTHING, "We should help the team." to Reply.Wants.NOTHING,
        )) assertEquals(s, w, of(s).wants)
        assertFalse("too unsure to go by it", of("The small one.", sure = 0.3).sure)
        assertFalse("a chair", of("").theirs)
    }
}

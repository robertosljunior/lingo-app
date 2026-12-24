package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.people.People
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Writes what each person says in the app to build/voice-lines.json, for tools/lab/cast_people.py. */
class VoiceLines {
    @Test
    fun write() {
        val lines = People.all.associate { p ->
            val inGroups = TestData.groups.scenes.filter { g -> g.casts.any { p.id in it } }.flatMap { g ->
                val c = g.casts.first { p.id in it }
                val t = GroupTalk(g, c.map { People[it] }, "Anna", Random(1), meaning = TestData.meaning)
                generateSequence { t.moment().takeIf { it.isNotEmpty() } }.flatten().filter { it.who?.id == p.id && it.text.count { c -> c == ' ' } in 5..16 }.map { it.text }.toList()
            }.shuffled(Random(p.id.hashCode())).take(5)
            p.id to p.greetings + inGroups
        }
        assertTrue(lines.values.all { it.size >= 3 })
        File("build").mkdirs()
        File("build/voice-lines.json").writeText(Json.encodeToString(lines))
    }
}

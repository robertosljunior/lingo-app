package app.lingo.speak

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lingo.core.grammar.GrammarIssue
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Skills
import app.lingo.core.learning.StepKind
import app.lingo.core.speech.SpeechAssessment
import app.lingo.speak.data.LingoDb
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.Senses
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The database learned three things: the sentence behind a slip, how sure the ears were, and what the learner put right. */
@RunWith(RobolectricTestRunner::class)
class SecondDatabaseTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun microphone() = allowMicrophone()

    /** The file that 0.2.1 left on a phone, made from the description that Room kept of it. */
    private fun oldFile(name: String): File {
        val f = context.getDatabasePath(name)
        f.parentFile!!.mkdirs()
        f.delete()
        val about = Json.parseToJsonElement(File("schemas/app.lingo.speak.data.LingoDb/1.json").readText()).jsonObject.getValue("database").jsonObject
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            for (e in about.getValue("entities").jsonArray.map { it.jsonObject }) {
                val table = e.getValue("tableName").jsonPrimitive.content
                db.execSQL(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                e["indices"]?.jsonArray?.forEach { db.execSQL(it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            about.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO profile (id, name, isChild, picture, level, levelSamples, strictness, accent, minutesPerDay, domains, captions, selfCamera, voiceSpeed, createdAt) VALUES (7, 'Bob', 0, 1, 2.4, 3, 'NORMAL', 'ANY', 10, '', 1, 0, 1.0, 5)")
            db.execSQL("INSERT INTO session (id, profileId, kind, title, personId, situationId, strictness, startedAt, endedAt, speakingMs, turns, overall, xp) VALUES (3, 7, 'CALL', 'Clube do livro', 'isla', 'culture-clube-do-livro', 'NORMAL', 100, 200, 5000, 1, 82, 30)")
            db.execSQL("INSERT INTO turn (id, sessionId, position, byLearner, text, audio, audioMs) VALUES (11, 3, 1, 1, 'I live in a small house', '3-1.wav', 5000)")
            db.execSQL("INSERT INTO evidence (id, profileId, sessionId, skillId, outcome, weight, setting, atMillis, said, better) VALUES (21, 7, 3, 'snd.th', 0.0, 0.9, 'CONVERSATION', 150, 'think', 'θɪŋk')")
            db.version = about.getValue("version").jsonPrimitive.int
        }
        return f
    }

    @Test
    fun whatWasThereIsStillThere() = runBlocking {
        oldFile("old.db")
        val db = Room.databaseBuilder(context, LingoDb::class.java, "old.db").build()
        try {
            val d = db.dao()
            assertEquals("Bob", d.profileNow(7)!!.name)
            assertEquals(82, d.session(3)!!.overall)
            val t = d.turns(3).single()
            assertEquals("I live in a small house", t.text)
            assertTrue(t.sure == null && t.heard == null)
            val e = d.allEvidence(7).single()
            assertEquals("think", e.said)
            assertNull(e.sentence)
            d.update(t.copy(sure = 0.9, heard = "I leave in a small house"))
            assertEquals(0.9, d.turns(3).single().sure!!, 0.0)
        } finally {
            db.close()
        }
    }

    /** A copy made by 0.2.1 knows nothing of the new columns. */
    @Test
    fun oldCopiesCanStillBeRestored() = runBlocking {
        val ana = newProfile()
        pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a small house", 85, cut = setOf("small")))
        fun older(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(e.filterKeys { it !in setOf("sure", "heard", "sentence") }.mapValues { older(it.value) })
            is JsonArray -> JsonArray(e.map(::older))
            else -> e
        }
        val file = kit.backup.save(ana)
        val text = GZIPInputStream(file.inputStream()).use { it.readBytes() }.decodeToString()
        assertTrue("\"sentence\"" in text)
        val out = java.io.ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(older(Json.parseToJsonElement(text)).toString().encodeToByteArray()) }
        val id = kit.backup.restore(out.toByteArray())
        assertEquals(kit.dao.allTurns(ana.id).map { it.text }, kit.dao.allTurns(id).map { it.text })
        assertEquals(kit.dao.allEvidence(ana.id).size, kit.dao.allEvidence(id).size)
    }

    private val habit = GrammarIssue("grm.sva", "live", "lives", 1, 2)

    /** The lesson on a sound begins with the sentence where it slipped, said right. */
    @Test
    fun lessonsAreMadeOfTheirOwnSentences() = runBlocking {
        val ana = newProfile()
        val said = "She live in a small house near the beach"
        val right = "She lives in a small house near the beach."
        pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said(said, 85, cut = setOf("beach"), grammar = GrammarResult(said, right, listOf(habit))))
        val slip = kit.dao.allEvidence(ana.id).single { it.said == "beach" }
        assertEquals("as it should be said", right, slip.sentence)
        val skill = Skills[slip.skillId]!!
        repeat(8) {
            val m = kit.study.lesson(ana, skill, 1)
            val own = m.steps.filter { it.text == right }
            assertEquals("${m.shape}: ${m.steps.map { it.text }}", 1, own.size)
            assertEquals(StepKind.SAY_SENTENCE, own.single().kind)
            assertEquals("Esta frase é sua. Capriche em “beach”.", own.single().hint)
            assertEquals("Esse som escapou uma vez nas suas falas: em “beach”.", m.reason)
        }
    }

    /** What the ears were not sure of may be a mistake of the ears: it is no mistake of the learner. */
    @Test
    fun aDoubtfulSentenceTeachesNoGrammar() = runBlocking {
        val ana = newProfile()
        suspend fun call(sure: Double): Long {
            val id = kit.study.startCall(ana, kit.study.call(ana, kit.knowledge.situations["culture-clube-do-livro"]!!, "isla"))
            val t = "She live in a small house"
            kit.study.addTurn(id, 1, true, t, FloatArray(16_000), sure = sure)
            kit.study.saveJudgement(id, 1, assessed(kit, t, 88), GrammarResult(t, "She lives in a small house.", listOf(habit)))
            kit.study.finishCall(ana, id, listOf(false, false, false))
            return id
        }
        assertTrue(kit.dao.evidenceOf(call(0.4)).none { it.skillId == "grm.sva" })
        assertTrue(kit.dao.allReviews(ana.id).none { it.said != null })
        assertTrue(kit.dao.evidenceOf(call(0.95)).any { it.skillId == "grm.sva" })
        assertTrue(kit.dao.allReviews(ana.id).any { it.said != null })
    }

    /** "That is not what I said": from the finger on the report to what is believed about the learner. */
    @Test
    fun theLearnerPutsASentenceRight() {
        val ana = runBlocking { newProfile("Gil") }
        val wrong = "He leave in a small house"
        val id = runBlocking {
            pretendCall(
                ana, "culture-clube-do-livro", "isla",
                "Where does he live?" to Said(wrong, 70, cut = setOf("leave"), grammar = GrammarResult(wrong, "He leaves in a small house.", listOf(GrammarIssue("grm.sva", "leave", "leaves", 1, 2)))),
            )
        }
        val points = runBlocking { kit.dao.daysNow(ana.id) }
        assertTrue(runBlocking { kit.dao.allEvidence(ana.id) }.any { it.skillId == "grm.sva" && it.outcome < 0.5 })
        kit.senses = object : Senses by PretendSenses(kit) {
            override suspend fun check(sentence: String) = GrammarResult(sentence, sentence, emptyList())
            override suspend fun judge(text: String, pcm: FloatArray, who: Profile): SpeechAssessment = assessed(kit, text, 91)
        }
        fun seen(t: String) = ui.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
        ui.show { ReportScreen(ana, Report(id, fresh = true), rememberNavController()) }
        ui.waitUntil(20_000) { seen("Não foi isso que eu disse") }
        // The last word is open while the sentence gets other words, and fewer.
        ui.onNode(hasContentDescription("house, ", substring = true, ignoreCase = true)).performScrollTo().performClick()
        ui.waitUntil(20_000) { seen("Ouvir minha voz") || seen("Ouvir o certo") }
        assertFalse("a voice does not repeat what was wrong", seen("Na frase"))
        ui.onNodeWithText("Não foi isso que eu disse").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("He lives in there")
        ui.onNodeWithText("Avaliar de novo").performScrollTo().performClick()
        ui.waitUntil(20_000) { seen("O app tinha entendido: $wrong") }
        ui.waitUntil(20_000) { kit.desk.open.value.isEmpty() }
        ui.shot("frase-corrigida")
        runBlocking {
            val t = kit.dao.turns(id).single { it.byLearner }
            assertEquals("He lives in there", t.text)
            assertEquals(wrong, t.heard)
            assertTrue("judged again", t.assessmentJson != null && t.grammarJson != null)
            assertTrue("the mistake was never theirs", kit.dao.allEvidence(ana.id).none { it.outcome < 0.5 })
            assertTrue(kit.dao.skills(ana.id).none { it.slips > 0 })
            assertEquals("points stay as they were", points, kit.dao.daysNow(ana.id))
            assertTrue(kit.dao.session(id)!!.endedAt > 0)
        }
    }
}

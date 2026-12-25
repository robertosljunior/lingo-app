package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.learning.SoundDiagnosis
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The judge of 0.5.0-beta, held still (P1-01). What tools/lab/judge.py counted is true of these very files and of no others: whoever changes
 * one of them on purpose sits the exam again, and writes data/judge.json, data/judge-decisions.tsv.gz and frozen.tsv anew.
 */
class FrozenJudgeTest {
    @Test
    fun theFilesAreThoseOfTheExam() {
        val record = Json.parseToJsonElement(File("../tools/lab/data/judge.json").readText()).jsonObject
        for (kind in listOf("networks", "limits")) for ((path, sha) in record.getValue(kind).jsonObject) {
            val b = File("../../$path").readBytes().let { if (path.endsWith(".json")) String(it, Charsets.ISO_8859_1).replace("\r\n", "\n").toByteArray(Charsets.ISO_8859_1) else it }
            assertEquals("$path has changed: its exam says nothing about it any more", sha.jsonPrimitive.content, MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) })
        }
    }

    /** Alignment, both ears, limits and rules together: each verdict, for an adult and for a child, on both rulers. Marks may move by a point, these may not. */
    @Test
    fun theSameSentencesGetTheSameVerdicts() {
        assumeTrue("needs a newer Java for Windows", TestData.ear != null)
        val judge = Clips.judge()
        val now = Clips.expected.flatMap { (name, text) ->
            val (pcm, post) = Clips.pcm(name) to Clips.posteriors(name)
            Strictness.entries.flatMap { s ->
                listOf(false, true).map { child ->
                    val a = judge.assess(text, pcm, post, strictness = s, isChild = child, ear = TestData.ear).result
                    val told = when (a) {
                        is SpeechAssessment.NotAssessed -> a.reason.name
                        is SpeechAssessment.Assessed -> a.words.joinToString(" ") { w ->
                            w.word + ":" + w.sounds.joinToString(",") { x -> x.phone.name + if (x.verdict == SoundVerdict.GOOD && x.extraVowel == null) "" else "=" + x.verdict + (if (x.certain) "!" else "") + (x.heardAs?.let { ">$it" } ?: "") + (x.extraVowel?.let { "+$it" } ?: "") } +
                                SoundDiagnosis.issues(w).joinToString("") { "[${it.skill.id}]" }
                        }
                    }
                    "$name\t$s\t${if (child) "child" else "adult"}\t$told"
                }
            }
        }
        val kept = javaClass.getResourceAsStream("/speech/frozen.tsv")?.reader()?.readLines().orEmpty()
        if (kept.isEmpty()) println(now.joinToString("\n"))
        assertEquals(kept.joinToString("\n"), now.joinToString("\n"))
    }
}

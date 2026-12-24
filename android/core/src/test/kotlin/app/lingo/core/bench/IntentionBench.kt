package app.lingo.core.bench

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.TestData
import app.lingo.core.talk.GoalTracker
import app.lingo.core.talk.Intention
import app.lingo.core.talk.WordPieces
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The goals of the scenes with the network that knows what was meant, in the code of the app. Not part of the app.
 *
 * Every scene brings ways to reach its goals. One at a time is hidden and said: is the right goal reached, or another
 * one? And what do sentences from other scenes reach? The network never saw the scenes of the app (tools/lab/intent).
 *
 * usage: java -Dlingo.assets=<assets> -cp "bench/&#42;" app.lingo.core.bench.IntentionBench <folder with intent.onnx, intent-words.txt, intent.json, intent-check.json>
 */
object IntentionBench {
    @Serializable
    private class Check(val goal: String, val said: String, val ids: List<Long>, val sure: Float)

    fun network(dir: File): Intention {
        val env = OrtEnvironment.getEnvironment()
        val session = env.createSession(File(dir, "intent.onnx").path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) })
        val pieces = WordPieces(File(dir, "intent-words.txt").readText().trimEnd().lines())
        val limit = Json.parseToJsonElement(File(dir, "intent.json").readText()).jsonObject.getValue("sure").jsonPrimitive.float
        return object : Intention {
            override val sure = limit
            override fun of(goal: String, said: String): Float {
                val p = pieces.pair(goal, said)
                return OnnxTensor.createTensor(env, arrayOf(p.ids)).use { ids -> OnnxTensor.createTensor(env, arrayOf(p.types)).use { types -> session.run(mapOf("ids" to ids, "types" to types)).use { (it[0] as OnnxTensor).floatBuffer.get(0) } } }
            }
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val dir = File(args[0])
        val net = network(dir)
        val pieces = WordPieces(File(dir, "intent-words.txt").readText().trimEnd().lines())
        val checks = Json { ignoreUnknownKeys = true }.decodeFromString<List<Check>>(File(dir, "intent-check.json").readText())
        val off = checks.filter { c -> pieces.pair(c.goal, c.said).ids.toList() != c.ids || abs(net.of(c.goal, c.said) - c.sure) > 0.02 }
        println("the same as in the lab: ${checks.size - off.size} of ${checks.size}" + off.joinToString("") { "\n  not: ${it.goal} | ${it.said}: ${net.of(it.goal, it.said)} and not ${it.sure}" })

        val random = Random(5)
        val scenes = TestData.book.situations.mapNotNull { s -> TestData.book.talk(s.id)?.let { s to it.goals } } + TestData.groups.scenes.map { it.situation to it.goals }
        for ((name, intention) in listOf("words alone" to null, "with the network" to net)) {
            val t = System.nanoTime()
            var n = 0
            var right = 0
            var other = 0
            val missed = ArrayList<String>()
            val wrong = ArrayList<String>()
            for ((s, goals) in scenes) for (g in goals.indices) for (w in goals[g]) {
                val got = GoalTracker(s.goals, goals.mapIndexed { i, ways -> if (i == g) ways - w else ways }, intention).also { it.hear(w) }.achieved
                n++
                if (got[g]) right++ else missed += "${s.goals[g]} | $w"
                if (got.withIndex().any { (i, v) -> v && i != g }) { other++; wrong += "${s.goals[g]} | $w -> ${s.goals[got.indices.first { got[it] && it != g }]}" }
            }
            val all = scenes.flatMap { (s, goals) -> goals.flatten().map { s.id to it } }
            var m = 0
            var strange = 0
            val odd = ArrayList<String>()
            for ((s, goals) in scenes) for ((_, x) in all.shuffled(random).filter { it.first != s.id }.take(16)) {
                m++
                val got = GoalTracker(s.goals, goals, intention).also { it.hear(x) }.achieved
                if (got.any { it }) { strange++; odd += "$x -> ${s.goals[got.indexOf(true)]}" }
            }
            println("$name: $right of $n ways reach their goal, $other another one of the scene; $strange of $m sentences from elsewhere reach something; ${(System.nanoTime() - t) / 1_000_000 / (n + m)} ms a sentence")
            if (intention != null) {
                missed.shuffled(random).take(25).forEach { println("  missed: $it") }
                wrong.shuffled(random).take(15).forEach { println("  wrong: $it") }
                odd.shuffled(random).take(15).forEach { println("  from elsewhere: $it") }
            }
        }
    }
}

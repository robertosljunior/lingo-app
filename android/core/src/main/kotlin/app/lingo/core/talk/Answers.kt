package app.lingo.core.talk

import app.lingo.core.scenario.Fact
import app.lingo.core.speech.SpokenText

/**
 * What the people of a scene know, with every way to ask it already read.
 *
 * @param meaning the table that knows that "near" and "close" are nearly the same
 */
class Answers(facts: List<Fact>, private val meaning: Meaning) {
    private class Way(val plain: String, val gist: Gist, val sense: FloatArray) {
        val bare = bare(plain)
        val steps = steps(plain)
    }

    private inner class Known(val answer: String, questions: List<String>, val from: Int) {
        val ways = questions.map { q -> plain(q).let { Way(it, Gist.of(q), meaning.of(bare(it))) } }

        /** What all the ways to ask it have in common. */
        val middle = Meaning.ofLengthOne(ways.fold(meaning.of("")) { s, w -> FloatArray(s.size) { s[it] + w.sense[it] } })
        val says = meaning.of(plain(answer))

        /** Everything that is named in its questions and in its answer. */
        val things = (ways.flatMap { Gist.content(it.plain) } + Gist.content(plain(answer))).distinct().map(meaning::of)
        val tells = plain(answer).split(' ').filter { it.length > 2 }.map(Gist::stem).toSet()

        /** "About ten minutes. Five if you run." and "Ten minutes on foot. Five if you run." are one answer, written twice. */
        fun like(o: Known) = (tells intersect o.tells).size * 2 >= minOf(tells.size, o.tells.size)
    }

    private val all by lazy { facts.map { Known(it.answer, it.questions, it.from) } }

    /** What is so at the [line]th line of the scene, the newest first: the computer that was dead shows a blue picture now. */
    private fun known(line: Int): List<Known> {
        val now = all.filter { it.from <= line }.sortedByDescending { it.from }
        return now.filterIndexed { i, f -> now.take(i).none { newer -> newer.from > f.from && newer.ways.any { w -> f.ways.any { it.plain == w.plain } } } }
    }

    /** Word for word a question of the scene, give or take an "excuse me": no general rule may take it for something else. */
    fun expected(sentence: String, line: Int = 1): String? = bare(plain(sentence)).let { p -> known(line).firstOrNull { f -> f.ways.any { it.bare == p } } }?.answer

    /** What was asked, in other words; null when nothing here is surely about it. */
    fun find(sentence: String, line: Int = 1): String? {
        val now = known(line)
        val scores = signs(sentence, now).map(::score)
        return scores.indices.maxByOrNull { scores[it] }?.takeIf { scores[it] > LIMIT }?.let { now[it].answer }
    }

    /** What speaks for each fact, for the laboratory: tools/lab/meanings.py sets [WEIGHTS] from it. */
    internal fun signs(sentence: String, line: Int): List<FloatArray> = signs(sentence, known(line))

    internal fun answers(line: Int): List<String> = known(line).map { it.answer }

    /** For each fact how near the question comes to it, and how far it is ahead of the facts that say something else. */
    private fun signs(sentence: String, now: List<Known>): List<FloatArray> {
        val p = plain(sentence)
        val sense = meaning.of(bare(p))
        val steps = steps(p)
        val gist = Gist.of(sentence)
        val content = Gist.content(bare(p)).map(meaning::of)
        val own = now.map { f ->
            floatArrayOf(
                f.ways.maxOfOrNull { Meaning.near(sense, it.sense) } ?: 0f,
                Meaning.near(sense, f.middle),
                Meaning.near(sense, f.says),
                f.ways.maxOfOrNull { w -> (steps intersect w.steps).size.toFloat() / (steps union w.steps).size } ?: 0f,
                // "How much is this old chair?" is about the price, whatever a chair may be.
                if (gist.precise && f.ways.isNotEmpty()) f.ways.count { gist.asksLike(it.gist) }.toFloat() / f.ways.size else 0f,
                // And what never answers a "when" does not answer this one.
                if (gist.precise && f.ways.none { gist.asksLike(it.gist) }) 1f else 0f,
                // Whether each thing that is named in the question has a relative there, and how far away the strangest of them is.
                if (content.isEmpty()) 0f else content.sumOf { w -> (f.things.maxOfOrNull { Meaning.near(w, it) } ?: 0f).toDouble() }.toFloat() / content.size,
                content.minOfOrNull { w -> f.things.maxOfOrNull { Meaning.near(w, it) } ?: 0f } ?: 0f,
            )
        }
        return own.mapIndexed { i, x ->
            val others = own.filterIndexed { k, _ -> k != i && !now[k].like(now[i]) }
            x + FloatArray(x.size) { s -> x[s] - (others.maxOfOrNull { it[s] } ?: 0f) }
        }
    }

    private fun score(signs: FloatArray): Float = signs.indices.fold(BASE) { s, i -> s + WEIGHTS[i] * signs[i] }

    /** The fact about one thing: "what's the rent?" is answered by what the scene says of the rent. */
    fun about(word: String, line: Int = 1): String? {
        val ideas = Gist.of(word).about
        if (ideas.isEmpty()) return null
        return known(line).flatMap { f -> f.ways.map { f to it.gist.about } }.filter { it.second.containsAll(ideas) }.minByOrNull { it.second.size }?.first?.answer
    }

    companion object {
        /** How much each of the signs counts, and from where on it is likely enough: see [signs]. */
        private val WEIGHTS = floatArrayOf(-0.77f, 2.13f, 1.54f, 1.44f, 0.17f, 0.16f, 0.76f, -0.17f, 0.78f, 5.03f, 0.76f, 3.40f, 1.75f, -0.62f, 1.53f, 0.82f)
        private const val BASE = -1.71f
        private const val LIMIT = 1.75f

        private val short = Regex("\\b(what|where|who|how|when|why|that|it|there|here|he|she)'s\\b")

        /** The words alone, as they are compared: "What's your name?" and "what is your name" are the same question. */
        fun plain(s: String): String = short.replace(SpokenText.words(s).joinToString(" ") { it.lowercase() }, "$1 is").replace("i'm ", "i am ").replace("you're ", "you are ").replace("they're ", "they are ")

        /** "Could you tell me what time it is?" asks "what time it is". */
        private fun bare(plain: String): String = frame.replace(plain, "").removeSuffix(" please").ifEmpty { plain }

        private val frame = Regex("^((excuse me|sorry|hello|hi|hey|okay|well|and|so|but|please) )*((could|can|would) you (please )?(tell|show) me( if| whether)? |do you know( if| whether)? |i (would like|want|need) to know( if| whether)? |(can|could|may) i (ask|know)( you)?( if| whether)? |tell me( if| whether)? )?")

        /** Each word with the one after it: how the sentence is built. */
        private fun steps(plain: String): Set<String> = ("^ $plain $").split(' ').zipWithNext { a, b -> "$a $b" }.toSet()
    }
}

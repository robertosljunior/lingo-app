package app.lingo.core.learning

import app.lingo.core.content.BankSentence
import app.lingo.core.speech.ConnectedSpeech
import java.util.IdentityHashMap
import kotlin.random.Random

/** What happened in one step, as far as it could be measured. */
data class StepResult(
    /** 0..100; null when the audio could not be judged. */
    val score: Int? = null,
    /** Words of the sentence that did not come out well, worst first. */
    val weakWords: List<String> = emptyList(),
    /** For free answers: the same sentence said right, when something was off and all of it was read. */
    val better: String? = null,
    val said: String? = null,
    val skipped: Boolean = false,
    /** For a sentence with a gap: whether the word that solves it was said. How it sounded is [score], another matter. */
    val key: KeyWord.Verdict? = null,
    /** Pairs of words that could touch and came out apart, as far as the sound could tell: "pick" and "it". */
    val apart: List<Pair<String, String>> = emptyList(),
    /** It had to be remembered and was not: what [score] marks was read from the screen after the first try. */
    val read: Boolean = false,
    /** Something was heard well, and it was another sentence. */
    val other: Boolean = false,
    /** Something was told about a sound, and then it came out: a sentence with the same sound that this learner has not met, see [Elsewhere]. */
    val elsewhere: BankSentence? = null,
)

/**
 * Runs a lesson the way a good teacher would. The plan is only a starting point: what goes well is
 * not drilled, a word is isolated only when the learner trips on it, and then it goes straight back
 * into its sentence. Nothing is repeated more than twice; what is still hard comes back another day.
 */
class LessonFlow(module: LearningModule, private val speech: ConnectedSpeech, private val random: Random = Random.Default, /** The planned step to begin with, for a lesson that was left in the middle. */ from: Int = 0) {
    private val plan = module.steps
    private val ahead = ArrayDeque(plan.drop(from.coerceIn(0, plan.lastIndex.coerceAtLeast(0))))
    private val tries = HashMap<String, Int>()
    private var wins = 0
    private var struggles = 0
    private val used = HashSet<String>()
    private var added = 0
    private var climbed = false
    private var moved = 0
    private var finished = 0
    private val practised = LinkedHashSet<Int>()

    /** Sentences of the bank that were really said. What was skipped, or only planned, is still new. */
    val sentencesSaid: Set<Int> get() = practised

    var current: Step? = ahead.removeFirstOrNull()
        private set

    /** One short line in Portuguese about why the next step is what it is; null when it needs no comment. */
    var remark: String? = null
        private set

    val progress: Float get() = if (current == null) 1f else (begun + finished) / (begun + finished + ahead.size + 1f)
    private val begun = plan.size - ahead.size - (if (current == null) 0 else 1)

    /** The first planned step that was not done: somebody who leaves now goes on there another day. What was added on the way is not planned again. */
    val next: Int get() = (listOfNotNull(current) + ahead).map { s -> plan.indexOfFirst { it === s || it === instead[s] } }.firstOrNull { it >= 0 } ?: plan.size

    /** Shorter steps that stand for a planned one. Who leaves before them has not done it. */
    private val instead = IdentityHashMap<Step, Step>()

    /**
     * Sentences that were forgotten, did not come out, or came out in the wrong form, each time after a second try: what the lesson
     * promises to bring back is to come back. What was mended here is not among them, and neither is what nobody could judge.
     */
    val owed: Set<String> get() = promised
    private val promised = LinkedHashSet<String>()

    private fun owe(s: Step): Boolean = s.text in promised || promised.size < MOST_OWED && promised.add(s.text)

    /** Sentences that were said and could not be judged, not even when they were asked for again. That says nothing about the learner. */
    val unheard: Set<String> get() = lost
    private val lost = LinkedHashSet<String>()

    fun next(r: StepResult): Step? {
        val s = current ?: return null
        finished++
        remark = null
        if (!r.skipped) {
            if (r.score != null || r.key != null) {
                s.sentenceId?.let { practised += it }
                lost -= s.text
            }
            react(s, r)
        }
        current = ahead.removeFirstOrNull()
        return current
    }

    private fun react(s: Step, r: StepResult) {
        when (s.kind) {
            StepKind.ANSWER -> r.better?.takeIf { it.isNotBlank() && r.said != null && room() }?.let {
                add(Step(StepKind.FIX_SENTENCE, it, answer = r.said, hint = "Foi o que você quis dizer, do jeito que um nativo diria."))
                remark = pick("Boa resposta! Só um ajuste.", "Deu para entender tudo. Um nativo diria assim:", "Isso! Olha como fica redondo:")
            }
            StepKind.GAP -> if (r.key == KeyWord.Verdict.MISSED) missedKey(s) else sentence(s, r)
            StepKind.SAY_SENTENCE, StepKind.LINKED, StepKind.SHADOW, StepKind.RECALL, StepKind.FIX_SENTENCE -> sentence(s, r)
            else -> Unit
        }
    }

    /** The sounds may have been perfect: without the word that was asked for, the exercise is not done. */
    private fun missedKey(s: Step) {
        wins = 0
        if (tries.merge(s.text, 1, Int::plus)!! >= MAX_TRIES || !room()) {
            remark = if (owe(s)) pick("Essa volta outro dia, na revisão.", "Guarda essa: ela volta na revisão.") else null
            return
        }
        add(s)
        remark = "Faltou “${s.answer}”. Diga a frase inteira outra vez."
    }

    private fun sentence(s: Step, r: StepResult) {
        // Noise says nothing about remembering: then it is asked again, once, as any other sentence.
        val unheard = r.score == null && !r.read
        if (!unheard && (s.veil > 0 || s.kind == StepKind.RECALL && r.read)) return remembered(s, r)
        val n = tries.merge(if (s.veil > 0) "${s.veil} ${s.text}" else s.text, 1, Int::plus)!!
        val score = r.score
        if (score == null) {
            wins = 0
            if (n <= 1 && room()) {
                add(s)
                remark = if (r.other) pick("Entendi outra frase. Vamos de novo, com calma?", "Acho que saiu outra coisa. Mais uma vez?") else pick("Não ouvi bem. Pode dizer de novo?", "O som não chegou direito. Tenta outra vez?")
            } else {
                lost += s.text
            }
            return
        }
        // The sounds may be perfect and the words still stand in a row: here it is about what is between them.
        val open = r.apart.firstOrNull()
        if (open != null && s.kind == StepKind.LINKED && score >= CLOSE && n < MAX_TRIES && room()) {
            wins = 0
            val piece = Chunks.pair(s.text, open.first, open.second)
            add(s)
            if (piece != null) add(Step(StepKind.CHUNK, piece, spoken = speech.of(piece).marked))
            remark = "“${open.first}” e “${open.second}” saíram separadas. " + if (piece == null) "Mais uma vez, sem parar no meio." else "Primeiro só este pedaço."
            return
        }
        if (score >= GOOD) {
            wins++
            struggles = 0
            // What only comes out in the sentence it was trained with was not learned: the same sound once more, where nobody has trained it.
            r.elsewhere?.takeIf { moved < MOST_MOVED && room() }?.let { e ->
                moved++
                add(Step(StepKind.SAY_SENTENCE, e.english, translation = e.portuguese, focus = s.focus, sentenceId = e.id))
                remark = pick("Esse som saiu! Agora numa frase nova.", "Saiu! O mesmo som, em outra frase.")
                return
            }
            // Going well: skip the small steps that were planned as help.
            if (wins >= 2) {
                val easy = ahead.firstOrNull()?.takeIf { it.kind == StepKind.WORDS || it.kind == StepKind.CHUNK }
                if (easy != null) {
                    ahead.removeFirst()
                    remark = pick("Está saindo bem. Vamos direto para a frase.", "Isso você já faz. Pulando uma etapa.")
                }
            }
            if (s.kind == StepKind.SAY_SENTENCE && ahead.firstOrNull()?.kind != StepKind.LINKED && room() && random.nextFloat() < 0.35f) {
                val f = speech.of(s.text)
                if (f.links.size >= 2) {
                    add(s.copy(kind = StepKind.LINKED, spoken = f.marked, hint = f.links.first().hint))
                    remark = pick("Agora no ritmo de quem fala todo dia.", "Mesma frase, só que emendada, como na rua.", "Bom! Agora solta mais, sem parar entre as palavras.")
                    return
                }
            }
            if (climbs(s)) veil(s, 1, pick("Essa já é sua. Agora com menos para ler.", "Saiu bem! Escondi umas palavras."))
            return
        }
        wins = 0
        if (n >= MAX_TRIES || !room()) {
            val back = owe(s)
            if (++struggles >= 2) ease() else remark = pick("Melhorou. Essa a gente vê de novo outro dia.".takeIf { back }, "Está no caminho. Vamos para outra.", null, "Boa tentativa. Próxima!")
            return
        }
        // Almost there: insisting would only be annoying, most of the time.
        if (score >= CLOSE && random.nextFloat() < 0.55f) return
        val weak = r.weakWords.firstOrNull()
        when {
            score < HARD -> {
                val parts = Chunks.split(s.text)
                if (parts.size > 1) {
                    add(s.copy(kind = StepKind.SAY_SENTENCE))
                    parts.reversed().forEach { add(Step(StepKind.CHUNK, it, focus = s.focus, words = r.weakWords.filter { w -> w in it.lowercase() })) }
                    remark = pick("Vamos por partes e depois juntamos.", "Em pedaços fica mais fácil.", "Um pouquinho de cada vez.")
                } else {
                    add(s.copy(slow = true))
                    remark = pick("Ouça devagar e tente outra vez.", "De novo, com calma.")
                }
            }
            weak == null -> Unit
            random.nextFloat() < 0.65f -> {
                val piece = Chunks.around(s.text, weak)
                // In a short sentence the piece would be the sentence again.
                if (piece.length > s.text.length - 4) {
                    add(s.copy(kind = StepKind.SAY_SENTENCE, slow = true))
                    remark = pick("Ouça devagar e tente outra vez.", "De novo, com calma.")
                    return
                }
                add(s.copy(kind = StepKind.SAY_SENTENCE))
                add(Step(StepKind.CHUNK, piece, focus = s.focus, words = listOf(weak)))
                remark = pick("Só este pedaço, e de volta à frase.", "Quase! Só aqui:", "Foi por pouco. Repete este trecho.")
            }
            else -> {
                add(s.copy(kind = StepKind.SAY_SENTENCE))
                add(Step(StepKind.WORDS, weak, focus = s.focus, words = listOf(weak)))
                remark = pick("“$weak” escapou. Uma vez sozinha, depois na frase.", "Olha só o “$weak”:", "Quase tudo certo. Faltou o “$weak”.")
            }
        }
    }

    /** A sentence worth keeping: right the first time, long enough to need memory, short enough to fit in it. One in a lesson is plenty. */
    private fun climbs(s: Step) = !climbed && (s.kind == StepKind.SAY_SENTENCE || s.kind == StepKind.LINKED) && tries[s.text] == 1 && s.text.count { it == ' ' } in 3..10 && room() && random.nextFloat() < 0.4f

    private fun veil(s: Step, veil: Int, why: String?) {
        if (veil == 1) {
            climbed = true
            // Deeper into one sentence instead of on to another: the lesson does not get longer.
            ahead.indexOfLast { it.kind == StepKind.SAY_SENTENCE && it.veil == 0 && it.sentenceId != null }.takeIf { it >= 0 }?.let(ahead::removeAt)
        }
        add(s.copy(kind = StepKind.SAY_SENTENCE, veil = veil, slow = false, earFirst = false, hint = null))
        remark = why
    }

    /** Said with part of it hidden. Forgetting is no mistake: the whole sentence is there again after the try, and the lesson goes on. */
    private fun remembered(s: Step, r: StepResult) {
        val score = r.score.takeIf { !r.read }
        when {
            score != null && score >= CLOSE && s.veil < Veil.MOST && room() -> veil(s, s.veil + 1, pick("Agora de cabeça: só o começo está aí.", "Quase sem ler. Você consegue."))
            score != null && score >= CLOSE -> remark = pick("De cabeça! Essa frase agora é sua.", "Sem ler. É assim que ela sai numa conversa.")
            else -> remark = if (owe(s)) pick("Essa volta outro dia, na revisão.", null) else null
        }
    }

    /** Too hard today: shorten what comes next instead of insisting. */
    private fun ease() {
        struggles = 0
        val i = ahead.indexOfFirst { (it.kind == StepKind.SAY_SENTENCE || it.kind == StepKind.LINKED || it.kind == StepKind.SHADOW) && it.text.count { c -> c == ' ' } >= 5 }
        if (i < 0) return
        val s = ahead.removeAt(i)
        val part = Chunks.split(s.text).maxBy { it.length }
        ahead.add(i, Step(StepKind.CHUNK, part, focus = s.focus, words = s.words.filter { it in part.lowercase() }, slow = true).also { instead[it] = instead[s] ?: s })
        remark = pick("Hoje está puxado. Vou encurtar um pouco.", "Vamos com frases menores agora.")
    }

    /** The same comment twice in a lesson sounds like a machine; silence is better. */
    private fun pick(vararg options: String?): String? = options.filter { it !in used }.randomOrNull(random)?.also { used += it }

    private fun room() = added < MAX_EXTRA

    private fun add(s: Step) {
        ahead.addFirst(s)
        added++
    }

    companion object {
        const val GOOD = 82
        const val CLOSE = 70
        const val HARD = 52
        private const val MAX_TRIES = 2
        private const val MAX_EXTRA = 9

        /** So many times in a lesson a sound that was mended is asked for in another sentence. */
        private const val MOST_MOVED = 2

        /** More of them would turn another day into homework. */
        private const val MOST_OWED = 3
    }
}

/**
 * What a finished lesson leaves for another day, told as it is: only what was written down is promised.
 *
 * @param back the sentences of the review of tomorrow; @param unheard how many could not be judged at all
 */
class LessonEnd(val back: List<String>, private val unheard: Int) {
    /** In Portuguese. The sentences themselves stand below it. */
    val line: String get() = when (back.size) {
        0 -> "Nada desta aula ficou para a revisão."
        1 -> "Esta frase volta amanhã, na revisão:"
        else -> "Estas ${back.size} frases voltam amanhã, na revisão:"
    }

    /** Nothing is known about them, so nothing is said about the learner; they are still new, and another lesson may bring them. */
    val note: String? get() = when (unheard) {
        0 -> null
        1 -> "Uma frase ficou sem avaliação. Não conta como erro, e ela pode aparecer em outra aula."
        else -> "$unheard frases ficaram sem avaliação. Não contam como erro, e podem aparecer em outra aula."
    }
}

/** Cuts sentences where people breathe, so a piece still sounds like something somebody would say. */
object Chunks {
    private val word = Regex("[A-Za-z]+(?:['’][A-Za-z]+)*")
    internal val leaning = ("a an the my your his her our their its to of in on at for with from by about and but or so if that this is are was were be been am do does did have has had can could will would " +
        "should must may might i you he she we they it not very really too as than").split(' ').toSet()
    private val opening = "and but or so because if when while that who which where in on at for with from to about before after than until".split(' ').toSet()

    private class Words(val text: String) {
        val at = word.findAll(text).map { it.range }.toList()
        fun low(i: Int) = text.substring(at[i]).lowercase()
        fun slice(from: Int, to: Int) = text.substring(at[from].first, at[to].last + 1)
        /** A comma or other mark between word i and i + 1. */
        fun stop(i: Int) = i + 1 >= at.size || text.substring(at[i].last + 1, at[i + 1].first).any { it != ' ' }
    }

    /** Two to five words around [target] that belong together, e.g. "think about it". */
    fun around(sentence: String, target: String): String {
        val w = Words(sentence)
        val n = w.at.size
        val i = (0 until n).firstOrNull { w.low(it) == target.lowercase() } ?: return sentence.trimEnd('.', '!', '?')
        if (n <= 4) return sentence.trimEnd('.', '!', '?')
        var best = i to i
        var top = Double.NEGATIVE_INFINITY
        for (a in maxOf(0, i - 4)..i) for (b in i..minOf(n - 1, a + 4)) {
            if (b == a) continue
            var s = -0.6 * kotlin.math.abs(b - a - 2)
            // Crossing a comma is a last resort, for words like "Hey, …" that have no neighbours.
            if ((a until b).any { w.stop(it) }) s -= 5
            if (w.stop(b)) s += 1.6
            if (a == 0 || w.stop(a - 1)) s += 0.8
            if (w.low(a) in opening) s += 0.7
            if (b + 1 < n && w.low(b + 1) in opening) s += 1.1
            if (w.low(b) in leaning && !w.stop(b)) s -= 3
            if (w.low(b) in leaning && w.stop(b)) s -= 0.3
            // "for five years" must not become "five years" cut away from its verb's object: keep determiners with their noun.
            if (a > 0 && w.low(a - 1) in determiners) s -= 2.5
            if (s > top) {
                top = s
                best = a to b
            }
        }
        return w.slice(best.first, best.second)
    }

    /** Two neighbours that did not touch, with one more word on each side; null when that is the whole sentence. */
    fun pair(text: String, first: String, second: String): String? {
        val at = ConnectedSpeech.word.findAll(text).toList()
        val i = (0 until at.size - 1).firstOrNull { at[it].value.equals(first, true) && at[it + 1].value.equals(second, true) } ?: return null
        val (a, b) = maxOf(0, i - 1) to minOf(at.lastIndex, i + 2)
        // Punctuation is a pause: the piece does not reach over it.
        val from = if (a < i && text.substring(at[a].range.last + 1, at[i].range.first).isNotBlank()) i else a
        val to = if (b > i + 1 && text.substring(at[i + 1].range.last + 1, at[b].range.first).isNotBlank()) i + 1 else b
        return if (to - from >= at.size - 1) null else text.substring(at[from].range.first, at[to].range.last + 1)
    }

    /** Two or three thought groups; the whole sentence when it is short. */
    fun split(sentence: String): List<String> {
        val w = Words(sentence)
        val n = w.at.size
        if (n < 5) return listOf(sentence)
        fun cost(cut: Int): Double {
            var c = 0.0
            if (w.stop(cut)) c -= 4
            if (w.low(cut + 1) in opening) c -= 1.5
            if (w.low(cut) in leaning) c += 3
            return c
        }
        fun cut(from: Int, to: Int): Int? = (from + 1..to - 2).minByOrNull { cost(it) + 0.35 * kotlin.math.abs(it - (from + to) / 2.0) }
        val first = cut(0, n - 1) ?: return listOf(sentence)
        val cuts = arrayListOf(first)
        if (n >= 11) (if (first + 1 > n - first - 1) cut(0, first) else cut(first + 1, n - 1))?.let { cuts += it }
        cuts.sort()
        val out = ArrayList<String>()
        var from = 0
        for (c in cuts + (n - 1)) {
            out += w.slice(from, c)
            from = c + 1
        }
        return out
    }

    private val determiners = setOf("a", "an", "the", "my", "your", "his", "her", "our", "their", "this", "that")
}

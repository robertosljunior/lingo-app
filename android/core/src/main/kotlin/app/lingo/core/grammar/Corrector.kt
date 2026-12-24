package app.lingo.core.grammar

import java.nio.FloatBuffer
import java.text.Normalizer

/** Anything able to rewrite a sentence correctly (on the phone: a small T5 network). */
fun interface SentenceCorrector {
    suspend fun correct(sentence: String): Correction
}

/**
 * A rewritten sentence.
 *
 * @param boldness how much likelier (nats) its boldest change was than repeating what was said.
 *   On mistakes this is nearly always above 3; on right sentences that get changed, mostly below.
 */
class Correction(val text: String, val boldness: Float = Float.MAX_VALUE)

/** Takes a sentence through a T5 network piece by piece, always choosing the likeliest one. The network itself lives outside. */
class GreedyCorrector(private val pieces: PieceTokenizer, private val limit: Int = 120) {
    /** Scores of every piece that could follow [soFar]. */
    fun interface Decoder {
        fun next(soFar: IntArray): FloatBuffer
    }

    /** @param encode reads the whole sentence once and returns the decoder for it */
    fun run(sentence: String, encode: (IntArray) -> Decoder): Correction {
        val said = pieces.encode(PieceTokenizer.PREFIX + sentence) + PieceTokenizer.END
        if (said.size > limit) return Correction(sentence, 0f)
        val decoder = encode(said)
        val out = arrayListOf(PieceTokenizer.PAD)
        var at = pieces.encode(PieceTokenizer.PREFIX).size
        var lost = false
        var boldness = 0f
        for (i in 0 until said.size * 2 + 12) {
            val b = decoder.next(out.toIntArray())
            var best = 0
            for (k in 1 until b.remaining()) if (b.get(k) > b.get(best)) best = k
            // Follow what was said with one finger: where the answer leaves it, somebody made a decision.
            val ahead = (at until minOf(at + LOOK_AHEAD, said.size)).firstOrNull { said[it] == best }
            if (ahead != at && !(lost && ahead != null) && at < said.size) boldness = maxOf(boldness, b.get(best) - b.get(said[at]))
            lost = ahead == null
            if (ahead != null) at = ahead + 1
            if (best == PieceTokenizer.END) break
            out += best
        }
        return Correction(pieces.decode(out.toIntArray()), boldness)
    }

    private companion object {
        const val LOOK_AHEAD = 7
    }
}

/** The network only knows plain letters: "São Paulo" would come back as "So Paulo". */
internal object PlainLetters {
    fun of(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Gives the words of [answer] the letters they had in [said]. */
    fun undo(answer: String, said: String): String {
        var out = answer
        for (w in SpokenGrammar.words(said).toSet()) {
            val plain = of(w)
            if (plain != w) out = out.replace(Regex("\\b${Regex.escape(plain)}\\b"), Regex.escapeReplacement(w))
        }
        return out
    }
}

/** "Neighbour" is "neighbor" in our sentences and in the dictionary. */
fun americanSpelling(word: String): String = Spelling.american(word.lowercase())

/** Differences on paper that nobody can hear, or that only depend on the side of the Atlantic. */
internal object Spelling {
    private val british = ("colour color colours colors favourite favorite favourites favorites neighbour neighbor neighbours neighbors behaviour behavior honour honor flavour flavor humour humor " +
        "theatre theater theatres theaters centre center centres centers metre meter metres meters kilometre kilometer kilometres kilometers litre liter litres liters practise practice " +
        "practising practicing practised practiced realise realize realised realized realising realizing organise organize organised organized organising organizing recognise recognize recognised recognized " +
        "apologise apologize apologised apologized memorise memorize travelled traveled travelling traveling traveller traveler travellers travelers cancelled canceled cancelling canceling " +
        "cheque check cheques checks maths math grey gray programme program programmes programs licence license mum mom mums moms pyjamas pajamas jewellery jewelry learnt learned burnt burned " +
        "dreamt dreamed spelt spelled leant leaned towards toward whilst while alright right okay ok tyre tire tyres tires aeroplane airplane analyse analyze catalogue catalog defence defense")
        .split(' ').chunked(2).associate { it[0] to it[1] }

    private val alike = ("their there they're|its it's|your you're|whose who's|to too two|than then|here hear|by buy bye|know no|knows nose|right write|week weak|wear where|our hour|son sun|meet meat|see sea|" +
        "one won|for four|eight ate|passed past|cent sent scent|peace piece|weather whether|affect effect|new knew|through threw|wait weight|break brake|mail male|sale sail|tail tale|hole whole|" +
        "would wood|be bee|red read|made maid|pair pear|plane plain|road rode|flour flower|seen scene|some sum|steal steel|allowed aloud|bored board|principal principle|everyday every-day|anymore any-more|" +
        "maybe may-be|already all-ready|altogether all-together|sometime some-time|someday some-day").split('|').flatMap { set -> set.split(' ').let { all -> all.map { it.replace("-", "") to all.first().replace("-", "") } } }.toMap()

    fun american(w: String): String = british[w] ?: w

    /** True when both would sound the same, so the difference comes from the transcript and not from the learner. */
    fun soundsAlike(a: List<String>, b: List<String>): Boolean {
        fun heard(w: List<String>): String {
            val long = " " + w.joinToString(" ") { american(it.lowercase()) } + " "
            val short = long.replace(" they are ", " they're ").replace(" it is ", " it's ").replace(" you are ", " you're ").replace(" who is ", " who's ")
            return short.trim().split(' ').joinToString("") { alike[it] ?: it.replace("'", "") }
        }
        return heard(a) == heard(b)
    }
}

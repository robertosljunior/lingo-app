package app.lingo.core.speech

import java.text.Normalizer

/**
 * Where the force of a word falls, counted from its end with the names Brazilians learned at school. English writes no
 * accent and has words that are strong even earlier: those get no old name, only their exact place.
 */
enum class StressPlace(val title: String) {
    LAST("oxítona"), SECOND_LAST("paroxítona"), THIRD_LAST("proparoxítona"), EARLIER("antes da antepenúltima");

    companion object {
        /** @param fromEnd 0 for the last syllable */
        fun of(fromEnd: Int): StressPlace = entries[fromEnd.coerceIn(0, 3)]
    }
}

/** Where the answer comes from: what was written and gone through for the app counts more than the dictionary. */
enum class StressSource { DICTIONARY, BOOK, SENTENCE }

/**
 * The strong syllable of one way to say a word.
 *
 * @param strong which syllable, from 0, holds the one main accent; [secondary] are the lesser ones, never shown as the strong one
 * @param letters which letters of [word] are the strong syllable; null when it is not certain, and then none may be coloured
 * @param cuts where each syllable is in the letters; null when that is not certain for all of them
 * @param others other ways to say it that mean the same and are right as well
 */
class WordStress(
    val word: String, val said: Pronunciation, val strong: Int, val secondary: List<Int>, val letters: IntRange?, val cuts: List<IntRange>?, val source: StressSource, val others: List<Pronunciation> = emptyList(),
) {
    val syllables: Int get() = said.syllables

    /** Syllables after the strong one: hoTEL 0, TAble 1, ANimal 2, CALculator 3. Letters and written vowels are never counted. */
    val fromEnd: Int get() = syllables - 1 - strong
    val place: StressPlace get() = StressPlace.of(fromEnd)

    /** "ho·TEL": the strong syllable in capitals, so that it does not depend on seeing a colour. Without the cuts "hoTEL", and null when not even that is certain. */
    val shown: String? get() = cuts?.withIndex()?.joinToString("·") { (i, r) -> word.substring(r).let { if (i == strong) it.uppercase() else it.lowercase() } }
        ?: letters?.let { r -> word.lowercase().replaceRange(r, word.substring(r).uppercase()) }

    /** With how many syllables other people say it: "family" has three in the dictionary and two in the mouth. */
    val otherCounts: List<Int> get() = others.map { it.syllables }.filter { it != syllables }.distinct()
}

/** What can be said about the strong syllable of a word. */
sealed interface StressReading {
    class Known(val stress: WordStress) : StressReading

    /** One syllable: it may be strong or weak in a sentence, and has no place to compare with others. */
    class OneSyllable(val word: String, val said: Pronunciation) : StressReading

    /** It moves with the meaning, "REcord" and "reCORD", and nothing around the word tells which one it is. */
    class Several(val word: String, val options: List<Pair<Reading, WordStress>>) : StressReading

    /** Nothing is claimed: better no help than the wrong one. */
    class Unsure(val word: String, val why: Why) : StressReading

    enum class Why { UNKNOWN_WORD, NO_STRONG_SYLLABLE, SEVERAL_STRONG_SYLLABLES, WAYS_DISAGREE }
}

/** Finds the strong syllable of words, alone or in their sentence. */
class Stress(private val lexicon: Lexicon, private val homographs: Homographs) {

    /** A word by itself. */
    fun of(word: String): StressReading {
        val readings = homographs.readings(word)
        if (readings.isNotEmpty()) {
            val found = readings.mapNotNull { r -> place(word, r.said, StressSource.BOOK)?.let { r to it } }
            if (found.isEmpty()) return StressReading.OneSyllable(word, readings.first().said)
            // "Close" and "use" change a sound and not the force; "graduate" keeps its strong syllable in both.
            if (found.map { it.second.strong }.distinct().size > 1) return StressReading.Several(word, found)
            return StressReading.Known(found.first().second)
        }
        homographs.settled(word)?.let { ways -> return certain(word, ways, StressSource.BOOK) }
        val all = lexicon.find(plain(word))?.pronunciations ?: return StressReading.Unsure(word, StressReading.Why.UNKNOWN_WORD)
        // "It'd", "that'll": a little word with another one leaning on it. The dictionary makes "IT-ud" of it, and nobody says it so.
        val before = leaning.find(plain(word))?.groupValues?.get(1)?.let { lexicon.find(it)?.pronunciations?.first() }
        if (before?.syllables == 1) return StressReading.OneSyllable(word, all.first())
        return certain(word, all, StressSource.DICTIONARY)
    }

    /** The words of [text], each as it is said there. */
    fun inSentence(text: String): List<StressReading> {
        val at = ConnectedSpeech.word.findAll(text).toList()
        val words = at.map { it.value }
        // An arc and a bar show how the words are said; only what is written is a pause between two thoughts.
        return words.mapIndexed { i, w -> inSentence(words, i) { k -> text.substring(at[k].range.last + 1, at[k + 1].range.first).any { !it.isWhitespace() && it != ConnectedSpeech.JOIN && it != ConnectedSpeech.BREATH } } ?: of(w) }
    }

    private fun inSentence(words: List<String>, at: Int, pause: (Int) -> Boolean): StressReading? {
        val r = homographs.inSentence(words, at, pause) ?: return null
        return place(words[at], r.said, StressSource.SENTENCE)?.let { StressReading.Known(it) } ?: StressReading.OneSyllable(words[at], r.said)
    }

    /** All these ways mean the same. The first is taught, if the force falls on the same syllable in all, or a book has settled it. */
    private fun certain(word: String, all: List<Pronunciation>, source: StressSource): StressReading {
        val ways = all.map { asOne(word, it) }
        val first = ways.first()
        if (first.syllables == 1) return StressReading.OneSyllable(word, first)
        val strong = strong(first)
        if (strong.isEmpty()) return StressReading.Unsure(word, StressReading.Why.NO_STRONG_SYLLABLE)
        if (strong.size > 1) return StressReading.Unsure(word, StressReading.Why.SEVERAL_STRONG_SYLLABLES)
        // A way with a syllable less, "FAM-ly", is still strong in the same place from the beginning.
        val others = ways.drop(1).filter { it.syllables > 1 && strong(it).size == 1 }
        if (source == StressSource.DICTIONARY && others.any { strong(it).single() != strong.single() }) return StressReading.Unsure(word, StressReading.Why.WAYS_DISAGREE)
        return StressReading.Known(place(word, first, source, others)!!)
    }

    private fun place(word: String, p: Pronunciation, source: StressSource, others: List<Pronunciation> = emptyList()): WordStress? {
        val strong = strong(p).singleOrNull()?.takeIf { p.syllables > 1 } ?: return null
        return WordStress(word, p, strong, vowels(p).withIndex().filter { it.value == 2 }.map { it.index }, letters(word, p), cuts(word, p), source, others)
    }

    private fun vowels(p: Pronunciation) = p.sounds.filter { it.phone.isVowel }.map { it.stress }

    /** The syllables with a main accent: one in a word that can be explained. */
    private fun strong(p: Pronunciation) = vowels(p).withIndex().filter { it.value == 1 }.map { it.index }

    companion object {
        private val marks = Regex("\\p{Mn}+")
        private val leaning = Regex("^([a-z]+)'(?:d|ll|ve|re)$")

        /** "Café" as "cafe", also when its accent is a letter of its own, and a typographic apostrophe as a plain one. */
        internal fun plain(w: String): String = if (w.all { it.code < 128 }) w.lowercase() else marks.replace(Normalizer.normalize(w, Normalizer.Form.NFD), "").lowercase().replace('’', '\'')

        /**
         * The dictionary counts two syllables in "fire" and "hour" and three in "require". Nobody claps twice for them, and a last E
         * that is not heard would be shown as a syllable of its own. "Flower" and "diary" write theirs, and keep them.
         */
        private fun asOne(word: String, p: Pronunciation): Pronunciation {
            val w = plain(word)
            if ("ire" !in w && "yre" !in w && "our" !in w) return p
            return Pronunciation(p.sounds.mapIndexed { i, s -> if (s.phone == Phone.ER && s.stress <= 0 && i > 0 && (p.sounds[i - 1].phone == Phone.AY || p.sounds[i - 1].phone == Phone.AW)) Lexicon.sound("R") else s })
        }

        /** The letters of each syllable of [word], accents included. */
        fun cuts(word: String, p: Pronunciation): List<IntRange>? = StrongSyllable.cuts(plain(word), p)?.map { asWritten(word, it) ?: return null }

        /** The letters of its strong syllable. */
        fun letters(word: String, p: Pronunciation): IntRange? = StrongSyllable.of(plain(word), p)?.let { asWritten(word, it) }

        /** From the plain letters to those on the paper: an accent that is a letter of its own belongs to the one before it. */
        private fun asWritten(word: String, r: IntRange): IntRange? {
            val starts = word.indices.filter { Character.getType(word[it]) != Character.NON_SPACING_MARK.toInt() } + word.length
            return if (starts.size == plain(word).length + 1) starts[r.first] until starts[r.last + 1] else null
        }
    }
}

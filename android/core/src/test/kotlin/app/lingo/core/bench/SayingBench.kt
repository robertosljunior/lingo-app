package app.lingo.core.bench

import app.lingo.core.content.SentenceBank
import app.lingo.core.speech.Cognates
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FocusPair
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Pronunciation
import app.lingo.core.speech.Stress
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.StressTip
import app.lingo.core.talk.Names
import app.lingo.core.voice.Timbre
import app.lingo.core.voice.WordList
import app.lingo.core.voice.inEngland
import java.io.File

/**
 * What the app teaches about how words are said, written down for the laboratory: tools/lab/voice_check.py then listens whether
 * the voices of the app say it like that (V05-20). Made by the very code of the app, so that nothing is checked against a copy.
 *
 * usage: SayingBench <assets folder> <out folder>
 *   words.tsv  every word of the app whose strong syllable is shown: word, syllables, strong (from 0), how it is shown, sounds
 *   lines.tsv  sentences to be said and heard: id, kind, text, which word (from 0), role, sounds, other readings, strong or -1; then
 *              the word in the marks of the British and of the American voices, as it should be said and as it should not. A voice
 *              that is told to say both shows what the difference looks like in the sound. At last the text as such a voice gets it
 *   names.tsv  the words that the app adds to the lists of these voices, for what has two readings
 *   voices.tsv who speaks with which new voice, and how much time it is asked to take
 *   focus.tsv  sentences with two words that may each be the one that stands out
 */
object SayingBench {
    /** "Mais devagar", next to the pace of a conversation. */
    private const val SLOW = 0.72f

    /** The same sounds with the force on another syllable: the second strongest, or the neighbour. */
    private fun Pronunciation.moved(): Pronunciation {
        val vowels = sounds.indices.filter { sounds[it].phone.isVowel }
        val from = vowels.indexOfFirst { sounds[it].stress == 1 }
        val to = vowels.indexOfFirst { sounds[it].stress == 2 }.takeIf { it >= 0 } ?: if (from + 1 < vowels.size) from + 1 else from - 1
        return Pronunciation(sounds.mapIndexed { i, s -> if (i == vowels[from]) s.copy(stress = 0) else if (i == vowels[to]) s.copy(stress = 1) else s })
    }

    private fun Pronunciation.arpabet() = sounds.joinToString(" ") { it.phone.name + if (it.phone.isVowel) it.stress.coerceAtLeast(0) else "" }

    /** Only one of two neighbouring sentences is meant, and one sound tells which. */
    private val senses = listOf(
        Triple("I can go.", "I can't go.", 1), Triple("She can swim.", "She can't swim.", 1), Triple("We can wait here.", "We can't wait here.", 1), Triple("You can park there.", "You can't park there.", 1),
        Triple("He is ready.", "He isn't ready.", 1), Triple("They are late.", "They aren't late.", 1), Triple("It was cold.", "It wasn't cold.", 1), Triple("We were there.", "We weren't there.", 1),
        Triple("I did call you.", "I didn't call you.", 1), Triple("It does work.", "It doesn't work.", 1), Triple("You should wait.", "You shouldn't wait.", 1), Triple("I could see it.", "I couldn't see it.", 1),
        Triple("They would help.", "They wouldn't help.", 1), Triple("She has finished.", "She hasn't finished.", 1), Triple("We have met.", "We haven't met.", 1),
    )

    /** T15 to T26 of the plan, and others in which a small word is easily lost. */
    private val whole = listOf(
        "I asked for the blue one.", "After lunch, we can call Ana.", "Can you send it to me?", "Pick it up.", "Did you see it?", "I want to go.", "You're coming.", "You're coming?", "What are you waiting for?", "Yes, I can.",
        "Where are you from?", "I'll tell him that you called.", "She's been there for an hour.", "Is it as good as the other one?", "Maybe Bob paid by Monday.", "Five very vivid views.", "We were really ready.", "Take your time.",
        "I have to get up at six.", "What do you do at the weekend?",
    )

    /** Asked for by the plan, T01 to T08. */
    private val asked = listOf("hotel", "relax", "table", "paper", "animal", "cinema", "calculator")

    @JvmStatic
    fun main(a: Array<String>) {
        val assets = File(a[0])
        val out = File(a[1]).apply { mkdirs() }
        val lexicon = File(assets, "lexicon.bin").inputStream().use(Lexicon::load)
        val bank = File(assets, "sentences.bin").inputStream().use(SentenceBank::load)
        val homographs = Homographs.parse(File(assets, "homographs.txt").readText())
        val stress = Stress(lexicon, homographs)

        // Of the scenes only what somebody says: the rest is Portuguese, or notes for the app.
        val spoken = Regex("""^(?:-(?:\w+)?|[ABC][:~=]) (.+)$""")
        val texts = bank.sentences.map { it.english } + listOf("scenarios.txt", "groups.txt").flatMap { File(assets, it).readLines() }.mapNotNull { spoken.find(it.trim())?.groupValues?.get(1) }
        val count = HashMap<String, Int>()
        for (t in texts) for (m in ConnectedSpeech.word.findAll(t)) count.merge(m.value.lowercase().replace('’', '\''), 1, Int::plus)
        val known = count.keys.sorted().mapNotNull { w -> (stress.of(w) as? StressReading.Known)?.stress?.takeIf { StressTip.of(it) != null } }
        File(out, "words.tsv").printWriter().use { o ->
            o.println("word\tsyllables\tstrong\tshown\tsounds")
            known.forEach { s -> o.println("${s.word}\t${s.syllables}\t${s.strong}\t${s.shown}\t${s.said.arpabet()}") }
        }

        // What the voices that read lists are given instead of the text, and what the app adds to their lists for that.
        val written = listOf(true, false).map { WordList(homographs, british = it) }
        File(out, "names.tsv").printWriter().use { o ->
            o.println("word\tbritish\tamerican")
            written[0].names.keys.forEach { n -> o.println("$n\t${Names.symbols(written[0].names.getValue(n), true)}\t${Names.symbols(written[1].names.getValue(n), false)}") }
        }
        // Who speaks with a new voice, and how much time it is asked to take: in a conversation, and slowly.
        File(out, "voices.tsv").printWriter().use { o ->
            o.println("who\tvoice\tpitch\tnatural\tslow")
            Timbre.CAST.forEach { (who, t) -> o.println("$who\t${t.voice}\t${t.pitch}\t${t.delta(1f)}\t${t.delta(SLOW)}") }
        }

        val rows = ArrayList<String>()
        fun add(kind: String, text: String, at: Int, role: String, said: Pronunciation?, others: List<Pronunciation>, strong: Int) {
            val not = others.firstOrNull() ?: said?.takeIf { strong >= 0 }?.moved()
            val marks = listOf(true, false).flatMap { b -> listOf(said, not).map { p -> p?.takeIf { not != null }?.let { Names.symbols(if (b) it.inEngland() else it, b) }.orEmpty() } }
            rows += (listOf("%s-%03d".format(kind, rows.count { it.startsWith(kind) } + 1), kind, text, at, role, said?.arpabet().orEmpty(), others.joinToString(";") { it.arpabet() }, strong) + marks + written.map { it.write(text) }).joinToString("\t")
        }
        fun at(text: String, word: String) = ConnectedSpeech.word.findAll(text).indexOfFirst { it.value.lowercase().replace('’', '\'') == word }
        fun strong(p: Pronunciation) = p.sounds.filter { it.phone.isVowel }.indexOfFirst { it.stress == 1 }.takeIf { p.syllables > 1 } ?: -1
        for (w in homographs.all) for (r in homographs.readings(w)) {
            val k = at(r.example, w)
            if (k >= 0) add("homograph", r.example, k, r.roles.first().name.lowercase(), r.said, homographs.readings(w).filter { it !== r && it.said != r.said }.map { it.said }, strong(r.said))
        }
        val common = known.filter { s -> s.word !in homographs.all && !Habits.isLittle(s.word) && s.word.length > 4 }.sortedByDescending { count.getValue(it.word) }.take(140).map { it.word }
        for (w in (asked + Cognates.all + common).distinct()) {
            val s = (stress.of(w) as? StressReading.Known)?.stress ?: continue
            // A short sentence that everybody may hear, always the same one.
            val line = bank.using(w).filter { it.kidSafe && it.words in 3..9 }.minByOrNull { it.words * 1000 + it.id % 1000 }?.english ?: continue
            add("stress", line, at(line, w).takeIf { it >= 0 } ?: continue, "", s.said, emptyList(), s.strong)
        }
        for ((yes, no, k) in senses) {
            fun said(t: String) = lexicon.find(ConnectedSpeech.word.findAll(t).elementAt(k).value)!!.pronunciations
            add("sense", yes, k, "yes", said(yes).first(), said(no), -1)
            add("sense", no, k, "no", said(no).first(), said(yes), -1)
        }
        // The same words with the apostrophe of a book.
        for ((_, no, k) in senses.take(2)) add("sense", no.replace('\'', '’'), k, "no", lexicon.find(ConnectedSpeech.word.findAll(no).elementAt(k).value)!!.pronunciations.first(), emptyList(), -1)
        for (t in whole) add("whole", t, -1, "", null, emptyList(), -1)
        File(out, "lines.tsv").printWriter().use { o ->
            o.println("id\tkind\ttext\tat\trole\tsaid\tother\tstrong\tright british\twrong british\tright american\twrong american\tbritish\tamerican")
            rows.forEach(o::println)
        }
        File(out, "focus.tsv").printWriter().use { o ->
            o.println("text\tfirst\tsecond")
            FocusPair.all.forEach { o.println("${it.text}\t${it.first.focus}\t${it.second.focus}") }
        }
        println("${known.size} words with a strong syllable, ${rows.size} sentences: ${rows.groupingBy { it.substringBefore('-') }.eachCount()}")
    }
}

package app.lingo.core.bench

import app.lingo.core.content.SentenceBank
import app.lingo.core.speech.Cognates
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Pronunciation
import app.lingo.core.speech.Stress
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.StressTip
import java.io.File

/**
 * What the app teaches about how words are said, written down for the laboratory: tools/lab/voice_check.py then listens whether
 * the voices of the app say it like that (V05-20). Made by the very code of the app, so that nothing is checked against a copy.
 *
 * usage: SayingBench <assets folder> <out folder>
 *   words.tsv  every word of the app whose strong syllable is shown: word, syllables, strong (from 0), how it is shown, sounds
 *   lines.tsv  sentences to be said and heard: id, kind, text, which word (from 0), role, sounds, other readings, strong or -1
 */
object SayingBench {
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

        val texts = bank.sentences.map { it.english } + listOf("scenarios.txt", "groups.txt").flatMap { File(assets, it).readLines() }
        val count = HashMap<String, Int>()
        for (t in texts) for (m in ConnectedSpeech.word.findAll(t)) count.merge(m.value.lowercase().replace('’', '\''), 1, Int::plus)
        val known = count.keys.sorted().mapNotNull { w -> (stress.of(w) as? StressReading.Known)?.stress?.takeIf { StressTip.of(it) != null } }
        File(out, "words.tsv").printWriter().use { o ->
            o.println("word\tsyllables\tstrong\tshown\tsounds")
            known.forEach { s -> o.println("${s.word}\t${s.syllables}\t${s.strong}\t${s.shown}\t${s.said.arpabet()}") }
        }

        val rows = ArrayList<String>()
        fun add(kind: String, text: String, at: Int, role: String, said: Pronunciation?, others: List<Pronunciation>, strong: Int) {
            rows += listOf("%s-%03d".format(kind, rows.count { it.startsWith(kind) } + 1), kind, text, at, role, said?.arpabet().orEmpty(), others.joinToString(";") { it.arpabet() }, strong).joinToString("\t")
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
            o.println("id\tkind\ttext\tat\trole\tsaid\tother\tstrong")
            rows.forEach(o::println)
        }
        println("${known.size} words with a strong syllable, ${rows.size} sentences: ${rows.groupingBy { it.substringBefore('-') }.eachCount()}")
    }
}

package app.lingo.core.learning

import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.WordResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Which corrections may reach somebody (P1-08). The judge hears more than it should say: a difficulty is told once it has passed the exam with
 * Brazilians (AND-07, tools/pilot), one by one, and one that passed where a sentence is read has not passed in free talk. What is not on the list is
 * trained as before, with examples and without a diagnosis: about that sound the app keeps quiet, in good as in bad.
 *
 * Nobody has held that exam yet (P1-07). Until then the list is [TODAY]: everything that 0.5.0-beta corrects, no more and no less.
 *
 * The list stands at the door, where a judgement comes in ([told]), so nothing behind it can forget to ask: neither lesson nor report, neither the
 * training of the ear nor the review. What was kept before stays as it was kept. Going back to another list changes what is told from then on, and not a
 * single line of the history.
 *
 * @param held the day and the number of the exam that the list comes from; null while there was none
 */
class Approved private constructor(val name: String, val held: String?, private val reading: Set<String>, private val talk: Set<String>) {
    /** Grammar has an exam of its own (GrammarTest), and what somebody picks with their ears is not the word of the judge: neither is asked here. */
    fun has(skill: String, setting: Setting): Boolean = skill.startsWith("grm.") || setting == Setting.LISTENING || skill in of(setting)

    /** Told once and no longer, anywhere: slips from before are history, and make no new lesson. */
    fun retired(skill: String): Boolean = (skill in TODAY.reading || skill in TODAY.talk) && skill !in reading && skill !in talk

    /** The difficulties that may be told where somebody talks freely, or where a sentence is read. */
    fun of(setting: Setting): Set<String> = if (setting == Setting.CONVERSATION) talk else reading

    /** The judgement as it may be told. The very same one when nothing in it has to be kept quiet, which with [TODAY] is always. */
    fun told(a: SpeechAssessment, setting: Setting): SpeechAssessment {
        if (a !is SpeechAssessment.Assessed) return a
        val words = a.words.map { told(it, setting) }
        return if (words.indices.all { words[it] === a.words[it] }) a else a.copy(words = words)
    }

    private fun told(w: WordResult, setting: Setting): WordResult {
        val quiet = w.sounds.indices.filter { i -> listOf(w, w.onNormalRuler()).any { r -> SoundDiagnosis.skillFor(r, i)?.let { !has(it.id, setting) } == true } }
        val joins = has("mel.link", setting)
        val reads = has(Skills.letters.id, setting)
        if (quiet.isEmpty() && (joins || w.touch == null) && (reads || w.readAs == null && !w.readWell)) return w
        val left = SoundDiagnosis.quiet(w, quiet).copy(touch = w.touch.takeIf { joins }, readAs = w.readAs.takeIf { reads }, readWell = w.readWell && reads)
        // Its mark was low for the way it was read, and nobody is told so.
        return if (!reads && w.readAs?.certain == true && SoundDiagnosis.issues(left).isEmpty()) left.copy(score = null) else left
    }

    /** What may be remembered. That a sound came out well is a judgement too. */
    fun kept(all: List<Evidence>): List<Evidence> = if (all.all { has(it.skillId, it.setting) }) all else all.filter { has(it.skillId, it.setting) }

    @Serializable
    private class Written(val version: Int, val name: String, val held: String? = null, val reading: List<String>, val talk: List<String>)

    companion object {
        private val sounds = Skills.sounds.map { it.id }.toSet() + Skills.letters.id

        /**
         * What 0.5.0-beta tells about: every sound, the joining, the pace, the pauses and the melody. Never the strong syllable (V05-21). How a talk ends is
         * up to who is talking, so the end of a statement belongs to reading alone. Words that were read by their letters came later, with an exam of their
         * own (C3).
         */
        val TODAY = Approved("0.5.0-beta", null, sounds + setOf("mel.link", "mel.slow", "mel.fast", "mel.pauses", "mel.expressive", "mel.question", "mel.statement"), sounds + setOf("mel.link", "mel.slow", "mel.fast", "mel.pauses", "mel.expressive", "mel.question"))

        /** @param json assets/approved.json */
        fun parse(json: String): Approved {
            val w = Json.decodeFromString(Written.serializer(), json)
            require(w.version == 1) { "a list made for something else" }
            for (id in w.reading + w.talk) requireNotNull(Skills[id]) { "$id is no difficulty of the app" }
            val a = Approved(w.name, w.held, w.reading.toSet(), w.talk.toSet())
            // Without the exam nobody adds to the list, and nobody takes from it.
            require(w.held != null || a.reading == TODAY.reading && a.talk == TODAY.talk) { "another list than today's needs the exam it comes from" }
            return a
        }
    }
}

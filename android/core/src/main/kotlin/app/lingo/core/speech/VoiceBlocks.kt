package app.lingo.core.speech

/**
 * What the voices of the app were caught saying wrongly, by tools/lab/voice_check.py in the sound they really make: "live" with the
 * sound of the adjective in "Where do you live?", a strong syllable in another place than the screen shows, a word that is not
 * there. Such a voice may still talk with the learner. What it may not do is give that word as an example.
 *
 * A voice is known by its engine and what it is called there ("piper england 85", "pocket 0", "phonon YyKcxPG7iIgS3jsK"): people
 * may change their voices, and the faults stay with the voice.
 */
class VoiceBlocks private constructor(private val words: Map<String, Set<String>>, private val lines: Map<String, Set<String>>) {

    /**
     * Whether [voice] may be the example for [word].
     *
     * @param role what the word is there, for those that are written the same and said in another way; without it no fault may be known at all
     */
    fun teaches(voice: String, word: String, role: Role? = null): Boolean {
        val bad = words[voice] ?: return true
        val w = ConnectedSpeech.plain(word)
        return w !in bad && if (role == null) bad.none { it.startsWith("$w:") } else "$w:${role.name.lowercase()}" !in bad
    }

    /** Whether [voice] says [text] as it is written, each of its words as [roles] tells it apart. */
    fun says(voice: String, text: String, roles: (Int) -> Role? = { null }): Boolean =
        plain(text) !in lines[voice].orEmpty() && ConnectedSpeech.word.findAll(text).withIndex().all { (i, m) -> teaches(voice, m.value, roles(i)) }

    val size: Int get() = words.values.sumOf { it.size } + lines.values.sumOf { it.size }
    val voices: Set<String> get() = words.keys + lines.keys

    companion object {
        val NONE = VoiceBlocks(emptyMap(), emptyMap())

        private fun plain(t: String) = ConnectedSpeech.word.findAll(t).joinToString(" ") { ConnectedSpeech.plain(it.value) }

        /** Lines of voice-blocks.txt: "voice | word | why", "voice | word:verb | why" or "voice | "a whole sentence" | why". */
        fun parse(text: String): VoiceBlocks {
            val words = HashMap<String, HashSet<String>>()
            val lines = HashMap<String, HashSet<String>>()
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { l ->
                val (voice, what) = l.split('|').map { it.trim() }.also { require(it.size == 3) { "voice-blocks.txt: $l" } }
                if (what.startsWith('"')) {
                    lines.getOrPut(voice) { HashSet() } += plain(what)
                } else {
                    val (w, r) = what.substringBefore(':') to what.substringAfter(':', "")
                    require(r.isEmpty() || Role.entries.any { it.name.equals(r, true) }) { "voice-blocks.txt: $l" }
                    words.getOrPut(voice) { HashSet() } += if (r.isEmpty()) ConnectedSpeech.plain(w) else "${ConnectedSpeech.plain(w)}:${r.lowercase()}"
                }
            }
            return VoiceBlocks(words, lines)
        }
    }
}

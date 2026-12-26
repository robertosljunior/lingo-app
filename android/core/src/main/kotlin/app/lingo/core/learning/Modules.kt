package app.lingo.core.learning

import app.lingo.core.content.BankSentence
import app.lingo.core.content.Decency
import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.speech.Cognates
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.LinkKind
import app.lingo.core.speech.Phone
import app.lingo.core.speech.Sound
import app.lingo.core.speech.SpellingTraps
import app.lingo.core.speech.Stress
import app.lingo.core.speech.StressPlace
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.StressTip
import app.lingo.core.speech.StressTraps
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlin.random.Random

enum class StepKind {
    /** A short idea shown in a real sentence. */
    LEARN,

    /** Hear a sentence, pick which of two it was. */
    LISTEN_PICK,

    /** One or a few words, once, to feel the sound before (or after) using it. */
    WORDS,

    /** A piece of a sentence the way it is said in one breath. */
    CHUNK,
    SAY_SENTENCE,

    /** The sentence at natural speed, with the words stuck together. */
    LINKED,

    /** Copy the melody of a voice. */
    SHADOW,

    /** Say your own sentence again, now right. */
    FIX_SENTENCE,

    /** Say the whole sentence with the missing word. */
    GAP,

    /** Say in English what is written in Portuguese. */
    RECALL,

    /** Answer a question in your own words. */
    ANSWER,

    /** A short call about it with one of the characters. */
    MINI_CALL,
}

@Serializable
data class Step(
    val kind: StepKind,
    /** English the learner hears or says. */
    val text: String,
    val hint: String? = null,
    val translation: String? = null,
    val options: List<String> = emptyList(),
    /** Right option, missing word or original wrong sentence, depending on the kind. */
    val answer: String? = null,
    val focus: List<Phone> = emptyList(),
    /** Words to notice inside [text]. */
    val words: List<String> = emptyList(),
    /** Words to hear one by one, next to the idea they explain. */
    val chips: List<String> = emptyList(),
    /** [text] with the marks of connected speech, e.g. "pick‿it‿up". */
    val spoken: String? = null,
    val slow: Boolean = false,
    val sentenceId: Int? = null,
    /** Heard before it is read: letters pull the tongue back into Portuguese. */
    val earFirst: Boolean = false,
    /** How much of [text] is hidden until it is said, see [Veil]. */
    val veil: Int = 0,
)

@Serializable
data class OwnExample(val said: String, val better: String?, /** For a word that slipped: the sentence it was in, as it should be said. */ val sentence: String? = null)

/** A lesson built for one person from what that person did. */
@Serializable
data class LearningModule(
    val id: String, val skillId: String, val title: String, /** Why this lesson exists, in Portuguese. */ val reason: String,
    val examples: List<OwnExample>, val steps: List<Step>, val level: Int, val createdMillis: Long, /** Which way of teaching was used, so the next lesson takes another. */ val shape: String = "",
) {
    val skill: Skill get() = Skills[skillId]!!
}

/**
 * Writes lessons out of real sentences. People learn to speak by speaking, so a lesson is mostly
 * sentences and talk: words are isolated only for a moment, and they come from the sentences of the
 * same lesson. There is no fixed recipe: some lessons start with a question, some with the ear, some
 * with a mistake of the learner, and [LessonFlow] changes the plan while it runs.
 */
class ModuleFactory(private val bank: SentenceBank, private val pairs: MinimalPairs, private val lexicon: Lexicon, private val random: Random = Random.Default, /** Finds the strong syllable of words; without it a lesson about them is about longer words of any kind. */ private val stress: Stress? = null) {
    private val speech = ConnectedSpeech(lexicon)

    /** How each word of the bank sounds, looked up once: choosing sentences by where a sound is asks for thousands. */
    private val sounds = ConcurrentHashMap<String, List<Sound>>()
    private fun sounds(w: String): List<Sound> = sounds.getOrPut(w) { lexicon.find(w)?.pronunciations?.first()?.sounds.orEmpty() }

    class Request(
        val skill: Skill, val level: Double, val isChild: Boolean, val now: Long,
        /** Newest first: what this learner said that led here. */
        val examples: List<OwnExample> = emptyList(), val slips: Int = 0, val seenSentences: Set<Int> = emptySet(), val previousShape: String? = null,
        /** Why this lesson exists, when it was not for the slips; in Portuguese. */
        val reason: String? = null,
    )

    /** A word alone is not on the list: only [LessonFlow] isolates one, after the learner tripped on it. */
    private enum class Beat { LEARN, PICK, SENTENCE, LINKED, SHADOW, FIX, GAP, RECALL, ANSWER }

    private class Shape(val id: String, vararg val beats: Beat)

    fun create(r: Request): LearningModule {
        val shape = (if (r.skill.id == LINK) linkShapes else shapes.getValue(r.skill.area)).filter { it.id != r.previousShape && (it.id != "conserto" || fixes(r).isNotEmpty()) }.random(random)
        return LearningModule(
            id = "${r.skill.id}-${r.now}", skillId = r.skill.id, title = r.skill.title, reason = r.reason ?: reason(r), examples = r.examples.take(3), steps = steps(r, shape),
            level = r.level.toInt().coerceIn(1, 5), createdMillis = r.now, shape = shape.id,
        )
    }

    private fun reason(r: Request): String {
        val times = if (r.slips == 1) "uma vez" else "${r.slips} vezes"
        return when {
            r.skill.id == STRESS -> "Sílaba forte fora do lugar é o que mais impede os outros de entender um brasileiro. O app não avalia a sua: aqui você ouve e repete."
            r.skill.id == LETTERS -> "Depois da sílaba forte, ler pela escrita é o que mais impede os outros de entender um brasileiro."
            r.slips <= 0 -> "Uma base que ajuda em qualquer conversa."
            r.skill.area == SkillArea.SOUNDS -> {
                val where = r.examples.map { it.said.lowercase() }.filter { ' ' !in it }.distinct().take(3).map { "“$it”" }
                "Esse som escapou $times nas suas falas" + (if (where.isEmpty()) "." else if (where.size == 1) ": em ${where[0]}." else ": em ${where.dropLast(1).joinToString(", ")} e ${where.last()}.")
            }
            r.skill.area == SkillArea.GRAMMAR -> "Isso apareceu $times quando você falou livremente."
            else -> "Isso apareceu $times no seu jeito de falar."
        }
    }

    private fun fixes(r: Request) = r.examples.filter { it.better != null && ' ' in it.said }.distinctBy { it.better }

    private fun steps(r: Request, shape: Shape): List<Step> {
        // One lesson about the strong syllable is about one place, in other words each time: "hoTEL", "reLAX", "guiTAR".
        val place = if (r.skill.id == STRESS && stress != null) places.random(random) else null
        // The same with letters that mislead: "walk", "talk" and "half", each in a sentence. What Brazilians were counted doing comes more often.
        // Whoever slipped on "walk" gets the L.
        val letters = if (r.skill.id == LETTERS) r.examples.firstNotNullOfOrNull { e -> SpellingTraps.of(e.said)?.takeIf { it.words.size >= 6 } } ?: SpellingTraps.all.filter { it.words.size >= 6 }.flatMap { t -> List(if ((t.measured ?: 0) >= 50) 3 else if (t.measured != null) 2 else 1) { t } }.random(random) else null
        fun hidden(text: String): List<String> = letters?.let { t -> SentenceBank.WORD.findAll(text.lowercase()).map { it.value }.distinct().filter { it in t.words }.toList() }.orEmpty()
        fun noticed(text: String) = if (place != null) alike(text, place).filter { known(it, place) }.take(2) else if (letters != null) hidden(text).take(3) else noticed(text, r.skill)
        fun suits(s: BankSentence) = if (place != null) s.words in 4..10 && alike(s.english, place).any { known(it, place) } else if (letters != null) s.words in 4..10 && hidden(s.english).isNotEmpty() else fits(r.skill, s)
        // The words that Brazilians do say in another place come before those that only have the same rhythm.
        fun trapped(s: BankSentence): String? = place?.let { alike(s.english, it).firstOrNull { w -> trap(w) && known(w, place) } }
        val traps = if (letters != null) bank.pick(24, r.level, r.isChild, r.seenSentences, random, ::suits).distinctBy { hidden(it.english).first() }.take(8)
            else if (place != null) bank.pick(24, r.level, r.isChild, r.seenSentences, random) { it.words in 4..10 && trapped(it) != null }.distinctBy(::trapped).take(6) else emptyList()
        val pool = ArrayDeque((traps + bank.pick(12, r.level, r.isChild, r.seenSentences, random, ::suits)).distinct())
        val fixes = ArrayDeque(fixes(r).take(3))
        // The learner's own sentences, with the word that slipped: where a sound went wrong is where it is worth having.
        val mine = ArrayDeque(if (r.skill.area == SkillArea.SOUNDS) r.examples.filter { e -> e.sentence != null && e.sentence.count { it == ' ' } in 2..12 && Decency.fits(e.sentence, r.isChild) }.distinctBy { it.sentence!!.lowercase() }.take(2) else emptyList())
        // Sentences the learner said right, only word by word: nothing is worth joining more.
        val own = ArrayDeque(if (r.skill.id == LINK) r.examples.map { it.said }.distinct().filter { speech.of(it).links.size >= 2 && it.count { c -> c == ' ' } in 3..12 }.take(2) else emptyList())
        val pairPool = ArrayDeque(r.skill.contrast?.let { pairs[it] }.orEmpty().filter { !r.isChild || it.first.length <= 7 }.take(26).shuffled(random))
        val asked = ArrayDeque(questions(r.skill.id, r.isChild).shuffled(random))
        val out = ArrayList<Step>()
        var last: BankSentence? = null
        val target = r.skill.phones
        fun take(where: (BankSentence) -> Boolean = { true }): BankSentence? = pool.firstOrNull(where)?.also { pool.remove(it) }
        fun say(s: BankSentence, kind: StepKind = StepKind.SAY_SENTENCE) =
            Step(kind, s.english, translation = s.portuguese, focus = target, words = noticed(s.english), sentenceId = s.id).also { last = s }

        fun sentence(): Step? = take()?.let { say(it) } ?: r.skill.examples.filter { ' ' in it }.randomOrNull(random)?.let { Step(StepKind.SAY_SENTENCE, it) }

        for (b in shape.beats) {
            val step: Step? = when (b) {
                Beat.LEARN -> {
                    val real = pool.firstOrNull()?.english ?: r.skill.examples.firstOrNull() ?: r.skill.howTo
                    Step(StepKind.LEARN, real, hint = place?.let(taught::getValue) ?: letters?.rule ?: r.skill.howTo, words = noticed(real), chips = if (target.isEmpty()) emptyList() else r.skill.examples)
                }
                Beat.PICK -> pairPool.removeFirstOrNull()?.let { p ->
                    val frame = frames.random(random)
                    val options = listOf(p.first, p.second).map { frame.replace("*", it) }
                    options.random(random).let { Step(StepKind.LISTEN_PICK, it, options = options, answer = it, focus = target) }
                } ?: sentence()
                Beat.SENTENCE -> mine.removeFirstOrNull()?.let { e ->
                    Step(StepKind.SAY_SENTENCE, e.sentence!!, hint = "Esta frase é sua. Capriche em “${e.said.lowercase()}”.", focus = target, words = listOf(e.said.lowercase()))
                } ?: sentence()
                Beat.LINKED -> own.removeFirstOrNull()?.let { t ->
                    val f = speech.of(t)
                    Step(StepKind.LINKED, t, spoken = f.marked, hint = "Você disse esta frase palavra por palavra. Agora de uma vez só.")
                } ?: run {
                    // Usually the sentence just practised, now the way it really sounds.
                    val again = last?.takeIf { random.nextFloat() < 0.6f && speech.of(it.english).links.size >= 2 }
                    (again ?: take { speech.of(it.english).links.size >= 2 })?.let { s ->
                        val f = speech.of(s.english)
                        say(s, StepKind.LINKED).copy(spoken = f.marked, hint = f.links.firstOrNull { it.kind == LinkKind.REDUCTION }?.hint ?: f.links.first().hint)
                    } ?: sentence()
                }
                Beat.SHADOW -> take()?.let { say(it, StepKind.SHADOW).copy(spoken = speech.of(it.english).marked, earFirst = r.level >= 2 && random.nextFloat() < 0.4f) }
                Beat.FIX -> fixes.removeFirstOrNull()?.let { Step(StepKind.FIX_SENTENCE, it.better!!, answer = it.said, hint = r.skill.problem) } ?: sentence()
                Beat.GAP -> pool.firstNotNullOfOrNull { s -> gap(r.skill.id, s)?.let { s to it } }?.let { (s, g) -> pool.remove(s); g } ?: sentence()
                Beat.RECALL -> take { it.words <= if (r.level < 2.5) 6 else 10 }?.let { say(it, StepKind.RECALL).copy(hint = "Comece com “${it.english.substringBefore(' ')}…”") } ?: sentence()
                Beat.ANSWER -> asked.removeFirstOrNull()?.let { Step(StepKind.ANSWER, it, hint = r.skill.howTo) }
            }
            if (step != null) out += step
        }
        out += Step(StepKind.MINI_CALL, r.skill.english, hint = "Uma conversa curta para usar isso de verdade.")
        return out
    }

    /** Words of a sentence that carry what is being trained, in the very place where it is hard. */
    private fun noticed(text: String, skill: Skill): List<String> = if (skill.phones.isEmpty()) emptyList() else carrying(text, skill).take(3)

    private fun carrying(text: String, skill: Skill): List<String> =
        SentenceBank.WORD.findAll(text.lowercase()).map { it.value }.distinct().filter { w -> w.length >= 3 && w !in tooSmall && skill.places(w, sounds(w)).isNotEmpty() }.toList()

    /** Words of a sentence whose force falls in the same [place], told from their sounds alone: thousands of sentences are asked. */
    private fun alike(text: String, place: StressPlace): List<String> = SentenceBank.WORD.findAll(text.lowercase()).map { it.value }.distinct().filter { w -> w.length >= 5 && w !in linking && !Habits.isLittle(w) && placeOf(w) == place }.toList()

    private fun placeOf(w: String): StressPlace? {
        val v = sounds(w).filter { it.phone.isVowel }.map { it.stress }
        if (v.size < 2 || v.count { it == 1 } != 1) return null
        // "TAble" is what most words of two syllables do: nobody needs a lesson for it. "ComPUter" is worth one.
        return StressPlace.of(v.size - 1 - v.indexOf(1)).takeIf { it != StressPlace.SECOND_LAST || v.size > 2 }
    }

    /** Whether the whole story of a word can be told: "record" moves with its meaning, and of some words nobody is sure. */
    private fun known(w: String, place: StressPlace): Boolean = explained.getOrPut(w) { stress != null && (stress.of(w) as? StressReading.Known)?.let { it.stress.place == place && StressTip.of(it.stress) != null } == true }
    private val explained = ConcurrentHashMap<String, Boolean>()

    /** Whether Brazilians were heard putting the force of this word elsewhere, or would by the word of their own language that looks like it. */
    private fun trap(w: String): Boolean = w in StressTraps.heard || Cognates.of(w)?.let { c -> (stress?.of(w) as? StressReading.Known)?.stress?.strong != c.before } == true

    /** Which real sentences train a skill. */
    private fun fits(skill: Skill, s: BankSentence): Boolean {
        return when (skill.area) {
            SkillArea.SOUNDS -> skill.phones.any(s::has) && carrying(s.english, skill).let { words ->
                when (skill.id) {
                    // Both vowels in one sentence, or nobody hears the difference.
                    "snd.ih_iy", "snd.oo" -> skill.phones.all { p -> words.any { w -> skill.places(w, sounds(w)).any { sounds(w)[it].phone == p } } }
                    // The start of "school" is the hard part; an ending alone is not enough.
                    "snd.extra_vowel" -> words.any { w -> clusters.containsMatchIn(w) }
                    "snd.ed" -> words.any { Skill.isPast(it) }
                    // Two in one sentence would leave a handful of tongue twisters.
                    "snd.snow" -> words.isNotEmpty()
                    else -> words.size >= 2
                }
            }
            SkillArea.GRAMMAR -> skill.tag?.let { it in s.tags && gapPatterns[skill.id]?.containsMatchIn(s.english) != false } ?: structures[skill.id]?.containsMatchIn(s.english) ?: (s.words in 5..9)
            SkillArea.MELODY -> when (skill.id) {
                "mel.question" -> "question_be" in s.tags && !wh.containsMatchIn(s.english) || "request" in s.tags && s.english.endsWith("?")
                LINK -> s.words in 4..9 && speech.of(s.english).links.size >= 3
                "mel.statement" -> s.english.endsWith(".") && s.words in 5..10
                "mel.slow", "mel.pauses" -> s.words >= 8
                "mel.expressive" -> s.english.endsWith("!") || "comparative" in s.tags || s.words in 6..11 && "negative" in s.tags
                "mel.stress" -> s.words in 4..9 && s.english.split(' ').any { it.length >= 8 }
                else -> s.words in 6..12
            }
        }
    }

    /** Hides the word that carries the structure and offers its plain form as a hint. */
    private fun gap(skillId: String, s: BankSentence): Step? {
        val m = gapPatterns[skillId]?.find(s.english) ?: return null
        val g = m.groups.drop(1).firstOrNull { it != null } ?: return null
        val hint = if (skillId in setOf("grm.past", "grm.sva", "grm.perfect")) "(${app.lingo.core.grammar.Verbs.base(g.value)})" else null
        return Step(StepKind.GAP, s.english, hint = hint, translation = s.portuguese, options = listOf(s.english.replaceRange(g.range, "____")), answer = g.value, sentenceId = s.id)
    }

    companion object {
        /** Ways into the same skill. A learner never gets the same one twice in a row. */
        private val shapes = mapOf(
            SkillArea.SOUNDS to listOf(
                Shape("frase", Beat.LEARN, Beat.SENTENCE, Beat.SENTENCE, Beat.LINKED, Beat.PICK, Beat.SENTENCE, Beat.ANSWER),
                Shape("ouvido", Beat.PICK, Beat.PICK, Beat.LEARN, Beat.SENTENCE, Beat.LINKED, Beat.SENTENCE, Beat.RECALL, Beat.ANSWER),
                Shape("contexto", Beat.SENTENCE, Beat.SENTENCE, Beat.LEARN, Beat.LINKED, Beat.SENTENCE, Beat.RECALL, Beat.ANSWER),
                Shape("conversa", Beat.ANSWER, Beat.LEARN, Beat.SENTENCE, Beat.LINKED, Beat.PICK, Beat.SENTENCE, Beat.ANSWER),
                Shape("imitar", Beat.SHADOW, Beat.LEARN, Beat.SHADOW, Beat.SENTENCE, Beat.LINKED, Beat.ANSWER),
            ),
            SkillArea.GRAMMAR to listOf(
                Shape("conserto", Beat.FIX, Beat.LEARN, Beat.SENTENCE, Beat.GAP, Beat.FIX, Beat.LINKED, Beat.ANSWER),
                Shape("descoberta", Beat.SENTENCE, Beat.SENTENCE, Beat.LEARN, Beat.GAP, Beat.RECALL, Beat.FIX, Beat.ANSWER),
                Shape("conversa", Beat.ANSWER, Beat.LEARN, Beat.GAP, Beat.SENTENCE, Beat.LINKED, Beat.ANSWER),
                Shape("traducao", Beat.LEARN, Beat.SENTENCE, Beat.RECALL, Beat.GAP, Beat.RECALL, Beat.ANSWER, Beat.ANSWER),
            ),
            SkillArea.MELODY to listOf(
                Shape("imitar", Beat.SHADOW, Beat.LEARN, Beat.SHADOW, Beat.LINKED, Beat.SHADOW, Beat.ANSWER),
                Shape("conversa", Beat.ANSWER, Beat.LEARN, Beat.SHADOW, Beat.LINKED, Beat.SHADOW, Beat.ANSWER),
                Shape("frase", Beat.LEARN, Beat.SENTENCE, Beat.LINKED, Beat.SHADOW, Beat.SENTENCE, Beat.ANSWER),
            ),
        )

        /** Where the force falls in the words of a lesson, and what the learner is told about it. */
        private val taught = mapOf(
            StressPlace.LAST to "Nas palavras de hoje a força fica para o fim. A última sílaba sai mais alta e mais longa.",
            StressPlace.SECOND_LAST to "Nas palavras de hoje a força cai na penúltima sílaba. Ela sai mais alta e mais longa, e as outras passam depressa.",
            StressPlace.THIRD_LAST to "Nas palavras de hoje a força vem cedo, na antepenúltima sílaba. Depois dela tudo sai curto e fraco.",
            StressPlace.EARLIER to "Nas palavras de hoje a força vem mais cedo do que em qualquer palavra do português, antes da antepenúltima sílaba. Comece forte e deixe o resto correr depressa.",
        )

        /**
         * How often each place gets a lesson, by how often Brazilians miss it. Before the third last, where Portuguese never goes, 73 of 100 words came out
         * strong in another place; at the end 31 to 51; in the middle of longer words 12 (docs/android-next/pos-0.5/erros-de-brasileiros.md).
         */
        private val places = listOf(StressPlace.EARLIER, StressPlace.EARLIER, StressPlace.EARLIER, StressPlace.LAST, StressPlace.LAST, StressPlace.THIRD_LAST, StressPlace.THIRD_LAST, StressPlace.SECOND_LAST)

        /** In every other sentence, and hardly ever strong in it: no words to learn the strong syllable from. */
        private val linking = setOf("about", "above", "across", "after", "again", "against", "along", "already", "although", "among", "another", "around", "because", "before", "behind", "below", "between", "during", "however", "myself", "himself", "herself", "itself", "yourself", "ourselves", "themselves", "until", "without", "within", "together", "whatever", "everything", "everybody", "everyone", "whoever", "wherever", "whenever")
        private const val STRESS = "mel.stress"
        private const val LETTERS = "snd.letters"
        private const val LINK = "mel.link"
        private val linkShapes = listOf(
            Shape("ligar", Beat.LEARN, Beat.LINKED, Beat.LINKED, Beat.SHADOW, Beat.LINKED, Beat.RECALL, Beat.ANSWER),
            Shape("ouvir e ligar", Beat.SHADOW, Beat.LEARN, Beat.LINKED, Beat.SHADOW, Beat.LINKED, Beat.ANSWER),
            Shape("falar e ligar", Beat.ANSWER, Beat.LEARN, Beat.LINKED, Beat.LINKED, Beat.SHADOW, Beat.ANSWER),
        )

        /** Things people really say about a single word, so even listening happens in a sentence. */
        private val frames = listOf("I said *.", "Did you say *?", "No, not that. I said *.", "Sorry, did you say *?", "You mean *, right?")
        private val tooSmall = setOf("the", "and", "you", "for", "that", "this", "with", "was", "are", "not", "but", "his", "her", "him", "she", "they", "them", "there", "their", "has", "had", "have")

        /** Structures without a tag in the sentence bank. */
        private val structures = mapOf(
            "grm.subject" to "^It('s| is| was| takes| looks| seems)\\b", "grm.be_have" to "\\b(am|is|are|was|were|I'm|you're|he's|she's|we're|they're) (hungry|thirsty|cold|hot|afraid|sleepy|right|wrong|lucky|\\w+ years old)\\b",
            "grm.order" to "\\b(very much|always|never|usually|often|sometimes|a lot)\\b", "grm.embedded" to "\\b(know|remember|tell me|wonder|understand|asked|sure) (where|what|when|who|how|why|if)\\b",
            "grm.plural" to "\\b(two|three|four|five|six|seven|ten|many|several|these|those|children|people|men|women|feet|teeth)\\b", "grm.countable" to "\\b(information|advice|homework|furniture|luggage|news|money|work|help)\\b",
            "grm.much_many" to "\\b(how much|how many|too much|too many|so many|so much|not many|much time|many people|a lot of)\\b",
            "grm.want_you" to "\\b(want|wants|wanted|asked|told|need|expect) (me|you|him|her|us|them) to\\b|\\b(make|makes|made|let|lets) (me|you|him|her|us|them) \\w+",
            "grm.say_tell" to "\\b(said|say|says|told|tell|tells|explain|explained)\\b", "grm.make_do" to "\\b(make|makes|made|making|do|does|did|doing|done) (a|an|the|my|your|his|her|some|it|that|this|any)\\b",
            "grm.pronoun" to "\\b(my|your|his|her|our|their) \\w+ (and|is|was|has)\\b|\\b(with|for|to|from) (me|him|her|us|them)\\b", "grm.possessive" to "\\b\\w+'s (?!a\\b|the\\b|not\\b|very\\b)\\w+",
            "grm.ing_now" to "\\b(am|is|are|I'm|you're|he's|she's|it's|we're|they're|isn't|aren't) (?!going to)\\w+ing\\b", "grm.adverb" to "\\b(?!only|family|early|really|reply|july|likely|lonely|friendly)\\w{3,}ly\\b|\\b(very|so|sleep|works?|speaks?) well\\b",
            "grm.ed_ing" to "\\b(bored|boring|interested|interesting|excited|exciting|tired|tiring|surprised|surprising|confused|confusing|disappointed|disappointing|amazed|amazing|worried|scared|relaxed|relaxing)\\b",
            "grm.word_choice" to "\\b(miss(ed)? the|take a|took a|taking a|have a|had a|having a|catch|caught|pay attention|keep in touch|make sure)\\b",
        ).mapValues { Regex(it.value, RegexOption.IGNORE_CASE) }

        private val clusters = Regex("\\bs(?:t|p|k|c[^eihy]|m|n|l)[a-z]+")
        private val wh = Regex("^(what|where|when|why|how|who|which)", RegexOption.IGNORE_CASE)

        private val gapPatterns = mapOf(
            "grm.past" to Regex("\\b(went|saw|bought|ate|took|made|came|got|gave|found|told|said|thought|knew|(?<!\\b(?:my|your|his|her|the|turn|to|on|at|are|is) )left(?! (?:arm|hand|side|leg|foot|eye|ear|turn|or)\\b)|met|ran|wrote|spoke|slept|felt|kept|brought|taught|drove)\\b"),
            "grm.sva" to Regex("\\b(?:[Hh]e|[Ss]he|[Ii]t) (?:always |never |often |usually |really )?(works|lives|likes|plays|wants|needs|looks|goes|has|does|makes|takes|knows|speaks|eats|reads|sleeps|comes|gets|gives|says|thinks|watches|teaches|loves|runs|walks|studies)\\b"),
            "grm.perfect" to Regex("\\b(?:have|has|haven't|hasn't|I've|you've|we've|they've|You've|We've|They've)(?: never| ever| already| just| always)? (been|done|gone|seen|had|made|taken|given|eaten|written|spoken|known|lived|worked|finished|started|visited|heard|lost|found|bought|met|read|told|forgotten)\\b"),
            "grm.prep" to Regex("\\b(?:depend\\w*|listen\\w*|wait\\w*|look\\w*|think\\w*|talk\\w*|belong\\w*|interested|good|afraid|arriv\\w*|worried) (on|to|for|at|of|about|in|after)\\b"),
            "grm.prep_time" to Regex("\\b(in|on|at|under|behind|between|near) (?:the|my|your|his|her|our|a|this|that)\\b"),
            "grm.modal" to Regex("\\b(can't|couldn't|shouldn't|mustn't|can|could|should|must|might|may)(?![\\w'])"),
            "grm.question" to Regex("^(Do|Does|Did)\\b|^\\w+ (do|does|did)\\b"),
            "grm.there_is" to Regex("\\b[Tt]here (is|are|was|were|isn't|aren't)\\b"),
            "grm.article" to Regex("\\b(a|an|the)\\b"),
            "grm.negative" to Regex("\\b(don't|doesn't|didn't|isn't|aren't|wasn't|weren't|won't|can't)\\b"),
            "grm.future" to Regex("\\b(will|won't|going)\\b"),
            "grm.compare" to Regex("\\b(better|worse|than|best|worst|more|most)\\b"),
        )

        private val openQuestions = listOf(
            "What was the best part of your week?", "Can you describe your home to me?", "What did you do yesterday, from morning to night?", "Tell me about someone you admire.",
            "What would you do with a free day tomorrow?", "What is something you are good at?", "Tell me about a place you love.", "What makes you laugh?",
        )

        /** Questions that make a structure hard to avoid. */
        private val eliciting = mapOf(
            "grm.subject" to listOf("What's the weather like today?", "What do you think about learning languages?", "How far is your home from here?"),
            "grm.there_is" to listOf("What is there in your neighbourhood?", "Describe your kitchen. What is in it?", "What can people see in your city?"),
            "grm.be_have" to listOf("How old are you, and how old are the people in your family?", "How do you feel when you skip lunch?", "Are you ever cold at home?"),
            "grm.sva" to listOf("What does your best friend do every day?", "Tell me about your mother. What does she like?", "What does a good teacher do?"),
            "grm.question" to listOf("I'm a famous actor. Ask me three questions!", "You are new at school. What do you ask your classmates?", "Ask me about my last holiday."),
            "grm.negative" to listOf("What don't you like to eat?", "What didn't you do last week?", "What doesn't your best friend like?"),
            "grm.past" to listOf("What did you do last weekend?", "Tell me about your last trip.", "What did you eat yesterday?"),
            "grm.perfect" to listOf("What have you never done but want to try?", "How long have you lived in your home?", "Which countries have you visited?"),
            "grm.since_for" to listOf("How long have you been learning English?", "How long have you known your best friend?"),
            "grm.article" to listOf("What do you do, and what do your parents do?", "What is on your table right now?", "Describe a room in your home."),
            "grm.prep" to listOf("What kind of music do you listen to?", "What are you good at?", "What are you worried about these days?"),
            "grm.prep_time" to listOf("When is your birthday, and what time were you born?", "Where is your phone now, and where do you usually leave it?", "Describe your perfect Saturday with times."),
            "grm.order" to listOf("Describe your favourite piece of clothing.", "What do you like very much, and why?"),
            "grm.embedded" to listOf("You are lost. Politely ask me where the station is.", "What don't you know about the future?"),
            "grm.plural" to listOf("How many people live in your home? Who are they?", "What would you take to a desert island?"),
            "grm.countable" to listOf("What is the best advice you have ever received?", "What do you need to furnish an empty house?"),
            "grm.much_many" to listOf("How much time do you spend on your phone?", "How many friends do you talk to every day?"),
            "grm.verb_to" to listOf("What do you want to learn this year?", "What do you enjoy doing at weekends?", "What should people stop doing?"),
            "grm.modal" to listOf("What can you do very well?", "What should visitors see in Brazil?", "What must a good friend never do?"),
            "grm.want_you" to listOf("What do you want your family to do more often?", "What did your parents make you do as a child?"),
            "grm.say_tell" to listOf("What did your boss or teacher tell you this week?", "Explain a Brazilian game to me."),
            "grm.make_do" to listOf("What do you do at home every day?", "Tell me about a mistake you made."),
            "grm.compare" to listOf("Compare your city with another city.", "Which is better, dogs or cats? Why?", "Who is the funniest person you know?"),
            "grm.pronoun" to listOf("Tell me about your best friend and what you do together.", "Tell me about your family. What do they like?"),
            "grm.possessive" to listOf("Whose house do you like most in your family?", "What is your best friend's job?"),
            "grm.ing_now" to listOf("What are you doing right now, and what are the people near you doing?", "Look around. What is happening?"),
            "grm.future" to listOf("What are you going to do next weekend?", "What will you do when you retire?"),
            "grm.conditional" to listOf("What would you do if you won the lottery?", "If you could change one thing in the world, what would it be?"),
            "grm.adverb" to listOf("How do you drive? How do you cook?", "What do you do slowly, and what do you do fast?"),
            "grm.ed_ing" to listOf("When was the last time you were bored? What was boring?", "What is the most interesting thing you know?"),
            "grm.word_choice" to listOf("Have you ever missed a bus or a flight?", "How do people have fun in your city?"),
        )

        private val openForChildren = listOf(
            "What was the best part of your week?", "Tell me about your favourite game.", "What would you do with a free day tomorrow?", "What is something you are good at?", "What makes you laugh?",
            "Tell me about an animal you love.", "You are making a film. What happens in it?", "You can build anything today. What do you build?",
        )

        /**
         * The same structures for children. Nothing about where they live, who is at home, birthdays or the work of their parents: it
         * stays on the phone, but nobody should learn that strangers may ask.
         */
        private val forChildren = mapOf(
            "grm.subject" to listOf("What's the weather like today?", "What do you think about dinosaurs?", "It's dark and it's raining. What happens next in the story?"),
            "grm.there_is" to listOf("What is there in a perfect playground?", "Describe a treehouse. What is in it?", "What is there under a pirate's bed?"),
            "grm.be_have" to listOf("How do you feel when you skip lunch?", "Are you hungry, thirsty or tired right now?", "How does a dragon feel in the snow?"),
            "grm.sva" to listOf("What does your favourite hero do every day?", "What does a cat do all day?", "What does a good friend do?"),
            "grm.question" to listOf("I'm a famous superhero. Ask me three questions!", "I've just come back from the moon. What do you want to ask me?", "I'm thinking of an animal. Ask me questions about it!"),
            "grm.negative" to listOf("What don't you like to eat?", "What doesn't a robot need?", "What didn't you do last weekend?"),
            "grm.past" to listOf("What did you play last weekend?", "What did you eat yesterday?", "Tell me about a funny day."),
            "grm.perfect" to listOf("What have you never done but want to try?", "Which animals have you seen?", "Which games have you won?"),
            "grm.since_for" to listOf("How long can you stand on one foot?", "How long have you liked your favourite game?"),
            "grm.article" to listOf("What is on your table right now?", "Describe a monster's bedroom.", "What does a detective need?"),
            "grm.prep" to listOf("What kind of music do you listen to?", "What are you good at?", "What are monsters afraid of?"),
            "grm.prep_time" to listOf("Describe your perfect Saturday with times.", "Where does a spider hide in a house?", "Where would you hide a treasure?"),
            "grm.order" to listOf("What do you like very much, and why?", "What do you always do before you go to bed?"),
            "grm.embedded" to listOf("You are lost in a castle. Politely ask me where the door is.", "What don't you know about space?"),
            "grm.plural" to listOf("What would you take to a desert island?", "Which toys does a perfect toy shop have?"),
            "grm.countable" to listOf("What do you need to make a pizza?", "What does a zoo need?"),
            "grm.much_many" to listOf("How much water does an elephant drink?", "How many people can play your favourite game?"),
            "grm.verb_to" to listOf("What do you want to learn this year?", "What do you enjoy doing at weekends?", "What should pirates stop doing?"),
            "grm.modal" to listOf("What can you do very well?", "What must a good friend never do?", "What should visitors see in Brazil?"),
            "grm.want_you" to listOf("What do you want me to do now?", "What does a teacher want everybody to do?"),
            "grm.say_tell" to listOf("Explain a Brazilian game to me.", "What does a pirate say to a friend?"),
            "grm.make_do" to listOf("What do you do when it rains?", "Tell me how you make a sandwich."),
            "grm.compare" to listOf("Which is better, dogs or cats? Why?", "Who is stronger, a shark or a lion?", "What is the funniest animal you know?"),
            "grm.pronoun" to listOf("Tell me about your favourite hero and the hero's friends.", "Tell me about two animals. What do they like?"),
            "grm.possessive" to listOf("What is your favourite hero's best trick?", "Whose hat is bigger, a wizard's or a cowboy's?"),
            "grm.ing_now" to listOf("What are you doing right now?", "Imagine a party. What is everybody doing?", "Look around. What is happening?"),
            "grm.future" to listOf("What are you going to do next weekend?", "What will people do on Mars?"),
            "grm.conditional" to listOf("What would you do if you could fly?", "If you had a dragon, what would it eat?", "If you could change one thing in the world, what would it be?"),
            "grm.adverb" to listOf("How does a mouse walk? How does an elephant walk?", "What do you do slowly, and what do you do fast?"),
            "grm.ed_ing" to listOf("When was the last time you were bored? What was boring?", "What is the most interesting animal you know?"),
            "grm.word_choice" to listOf("How do people have fun at the beach?", "Have you ever missed a party or a game?"),
        )

        fun questions(skillId: String, child: Boolean = false): List<String> = if (child) forChildren[skillId] ?: openForChildren else eliciting[skillId] ?: openQuestions

        /** Every skill that has questions of its own. */
        internal val asking: Set<String> get() = eliciting.keys
        internal val askingChildren: Set<String> get() = forChildren.keys
    }
}

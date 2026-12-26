package app.lingo.core.learning

import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.Phone.*
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.WordResult
import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

/** How the learner was using the language when we saw it. Free speech says more than a drill. */
enum class Setting(val weight: Double) { DRILL(0.6), READING(0.8), CONVERSATION(1.0), LISTENING(0.4) }

/**
 * One observation about one skill. Written once and never edited: every number the app shows can be
 * rebuilt from these.
 */
@Serializable
data class Evidence(
    val skillId: String,
    /** 1 = used well, 0 = went wrong; partial credit in between. */
    val outcome: Double,
    /** How much this observation can be trusted, 0..1. */
    val weight: Double,
    val setting: Setting,
    val atMillis: Long,
    /** What was said and what was better, for "your own examples". */
    val said: String? = null,
    val better: String? = null,
    /** The sentence it happened in. */
    val sentence: String? = null,
)

@Serializable
data class SkillState(
    val skillId: String,
    val good: Double = 0.0,
    val bad: Double = 0.0,
    val lastMillis: Long = 0,
    /** Observations, without decay. */
    val seen: Int = 0,
    val slips: Int = 0,
) {
    /** 0..1 estimate of using the skill well; starts from a mild "probably fine". */
    val mastery: Double get() = (good + PRIOR_GOOD) / (good + bad + PRIOR_GOOD + PRIOR_BAD)

    /** Used to go wrong and does not any more. What was always fine is nothing to celebrate. */
    val mastered: Boolean get() = slips > 0 && seen >= 25 && mastery >= 0.86 && certainty > 0.6

    /** 0..1, how much we really know about it. */
    val certainty: Double get() = 1 - exp(-(good + bad) / 6)

    fun faded(now: Long): SkillState {
        if (lastMillis == 0L || now <= lastMillis) return this
        val k = 0.5.pow((now - lastMillis) / HALF_LIFE)
        return copy(good = good * k, bad = bad * k, lastMillis = now)
    }

    fun plus(e: Evidence): SkillState {
        val f = faded(e.atMillis)
        val w = e.weight * e.setting.weight
        return f.copy(
            good = f.good + w * e.outcome, bad = f.bad + w * (1 - e.outcome) * MISTAKE_WEIGHT, lastMillis = maxOf(e.atMillis, lastMillis),
            seen = seen + 1, slips = slips + if (e.outcome < 0.5) 1 else 0,
        )
    }

    companion object {
        const val PRIOR_GOOD = 2.4
        const val PRIOR_BAD = 0.6
        const val MISTAKE_WEIGHT = 1.6
        const val DAY = 86_400_000.0
        const val HALF_LIFE = 28 * DAY
    }
}

/** What Lingo believes about one learner. Deterministic: same evidence, same picture. */
class LearnerModel(states: Collection<SkillState> = emptyList()) {
    private val states = states.associateByTo(LinkedHashMap()) { it.skillId }

    fun all(): Collection<SkillState> = states.values
    operator fun get(skillId: String): SkillState = states[skillId] ?: SkillState(skillId)

    /** Only what was said counts here. Telling "ship" from "sheep" ten times does not prove that somebody can say them: see [EarAndMouth]. */
    fun add(e: Evidence) {
        if (Skills[e.skillId] != null && e.setting != Setting.LISTENING) states[e.skillId] = this[e.skillId].plus(e)
    }

    fun addAll(es: List<Evidence>) = es.forEach(::add)

    /** Skills worth training now, most useful first. Only skills that really went wrong qualify. */
    fun needs(now: Long, isChild: Boolean = false, level: Double = 3.0): List<Need> = states.values.mapNotNull { s0 ->
        val skill = Skills[s0.skillId] ?: return@mapNotNull null
        val s = s0.faded(now)
        if (s.slips == 0 || s.bad < 0.25) return@mapNotNull null
        val tooHard = if (skill.level > level + 1.2) 0.5 else 1.0
        val child = if (isChild && skill.area == SkillArea.GRAMMAR && skill.level >= 3) 0.4 else 1.0
        Need(skill, s, (1 - s.mastery) * (0.35 + 0.65 * s.certainty) * skill.impact * tooHard * child)
    }.sortedByDescending { it.priority }

    data class Need(val skill: Skill, val state: SkillState, val priority: Double)

    /** Average mastery of the skills seen in an area, or null before there is anything to say. */
    fun area(area: SkillArea): Double? {
        val s = states.values.filter { Skills[it.skillId]?.area == area && it.seen > 0 }
        if (s.sumOf { it.seen } < 5) return null
        val w = s.map { it.good + it.bad + 0.5 }
        return s.indices.sumOf { s[it].mastery * w[it] } / w.sum()
    }
}

/**
 * How often one skill went well, 0..1, when it was heard, when it was read aloud and when it came by itself in a talk; null while
 * there is too little to tell. What only works while reading has not arrived yet.
 */
class EarAndMouth private constructor(val ear: Double?, val reading: Double?, val talking: Double?) {
    companion object {
        private const val ENOUGH = 4

        fun of(evidence: List<Evidence>): EarAndMouth {
            fun share(e: List<Evidence>) = if (e.size < ENOUGH) null else e.sumOf { it.weight * it.outcome } / e.sumOf { it.weight }.coerceAtLeast(1e-6)
            fun of(vararg s: Setting) = share(evidence.filter { it.setting in s })
            return EarAndMouth(of(Setting.LISTENING), of(Setting.READING, Setting.DRILL), of(Setting.CONVERSATION))
        }
    }
}

/** Converts measurements into evidence. Uncertain or missing measurements produce nothing. */
object EvidenceMaker {

    fun fromSpeech(a: SpeechAssessment, setting: Setting, now: Long): List<Evidence> {
        if (a !is SpeechAssessment.Assessed) return emptyList()
        val out = ArrayList<Evidence>()
        for (heard in a.words) {
            if (heard.score == null) continue
            // What is learned does not depend on how strict the learner wants the screen to be.
            val w = heard.onNormalRuler()
            val issues = SoundDiagnosis.issues(w)
            issues.distinctBy { it.skill.id }.forEach { i ->
                val sure = when (i.sound.verdict) {
                    SoundVerdict.WRONG, SoundVerdict.MISSING -> if (i.sound.certain) 0.9 else 0.5
                    SoundVerdict.ACCENTED -> 0.4
                    SoundVerdict.GOOD -> 0.6 // extra vowel around a well-made sound
                }
                out += Evidence(i.skill.id, if (i.sound.verdict == SoundVerdict.ACCENTED) 0.4 else 0.0, sure, setting, now, w.word, w.ipa, a.text)
            }
            // What came out well counts too, once per word: otherwise a difficulty could only ever grow.
            w.sounds.indices.filter { w.sounds[it].verdict == SoundVerdict.GOOD && w.sounds[it].extraVowel == null }.mapNotNull { overcome(w, it) }
                .distinct().filter { id -> issues.none { it.skill.id == id } }.forEach { out += Evidence(it, 1.0, 0.35, setting, now, sentence = a.text) }
            if (w.readAs?.certain == true) out += Evidence(Skills.letters.id, 0.0, 0.7, setting, now, w.word, w.ipa, a.text) else if (w.readWell) out += Evidence(Skills.letters.id, 1.0, 0.35, setting, now, sentence = a.text)
        }
        for ((id, reading) in SoundDiagnosis.melody(a, written = setting != Setting.CONVERSATION)) when (reading) {
            // Questions may fall and statements may rise for good reasons: these two are only hints.
            SoundDiagnosis.Reading.OFF -> out += Evidence(id, 0.0, if (id in optional) 0.25 else 0.5, setting, now, a.text, sentence = a.text)
            SoundDiagnosis.Reading.RIGHT -> out += Evidence(id, 1.0, 0.3, setting, now, sentence = a.text)
            SoundDiagnosis.Reading.UNKNOWN -> Unit
        }
        return out
    }

    private val optional = setOf("mel.question", "mel.statement")

    /**
     * Whether words that could touch did. One place says little, so a sentence needs two that the sound could decide.
     *
     * @param model the sentence is right as it was said, and may come back in a lesson with its words joined
     */
    fun fromLinks(h: LinksHeard, text: String, setting: Setting, now: Long, model: Boolean = false): List<Evidence> {
        if (h.decided < 2) return emptyList()
        return listOf(Evidence("mel.link", h.joined / h.decided.toDouble(), 0.2 + 0.1 * minOf(h.decided, 4), setting, now, text.takeIf { model }, sentence = text))
    }

    /**
     * Evidence from one call or lesson, ready to be kept. The same slip in the same word, over and over,
     * is one difficulty seen well, not many: what counts is meeting it in different words.
     */
    fun settle(all: List<Evidence>): List<Evidence> = all.groupBy { Triple(it.skillId, it.said?.lowercase(), it.outcome < 0.5) }.flatMap { (key, same) ->
        if (!key.third || key.second == null || same.size == 1) same else listOf(same.maxBy { it.weight }.let { it.copy(weight = minOf(1.0, it.weight * (1 + 0.15 * (same.size - 1)))) })
    }

    private val everywhere = setOf(TH, DH, IH, IY, AE, AH, ER, R, HH, UH, UW, SH, CH, JH, Y, W, OW, EY, AY, AW, OY, AA, EH)

    /** The difficulty that a well-made sound speaks against, the same one it would be blamed on; null for sounds nobody struggles with. */
    private fun overcome(w: WordResult, i: Int): String? {
        val p = w.sounds[i].phone
        val next = w.sounds.getOrNull(i + 1)?.phone
        val last = next == null
        return when {
            // "Small" without a vowel before it says something about that vowel; whether the S was all air is the other half.
            i == 0 && p == S && (next == M || next == N || next == L) -> "snd.snow"
            i == 0 && p == S && next?.isVowel == false -> "snd.extra_vowel"
            last && (p == T || p == D) && Skill.isPast(w.word) -> "snd.ed"
            p == T && (next == IY || next == IH) -> "snd.ti"
            p == D && (next == IY || next == IH) -> "snd.di"
            p in everywhere -> Skills.forPhone.getValue(p).id
            !last -> null
            p == L -> "snd.final_l"
            p == M || p == N || p == NG -> "snd.nasal_end"
            p == Z -> "snd.z"
            else -> "snd.final_cons"
        }
    }

    /**
     * Several recordings of the same sentence are one occasion. The first one shows what the learner
     * could do alone, the last one what practice did; what lies between was rehearsal.
     */
    fun occasion(tries: List<List<Evidence>>): List<Evidence> = when (tries.size) {
        0 -> emptyList()
        1 -> tries.single()
        else -> tries.first() + tries.last().map { it.copy(weight = it.weight * REHEARSED) }
    }

    private const val REHEARSED = 0.35

    /**
     * Whether the learner found the form an exercise asked for. When the app could not tell, there is nothing to say.
     *
     * @param confirmed the learner told which word it was: it counts, for less
     */
    fun fromKey(skillId: String, key: KeyWord.Verdict?, heard: String, right: String, setting: Setting, now: Long, confirmed: Boolean = false): List<Evidence> = when (key) {
        KeyWord.Verdict.SAID -> listOf(Evidence(skillId, 1.0, if (confirmed) 0.3 else 0.6, setting, now, sentence = right))
        KeyWord.Verdict.MISSED -> listOf(Evidence(skillId, 0.0, if (confirmed) 0.5 else 0.7, setting, now, heard, right, right))
        KeyWord.Verdict.UNSURE, null -> emptyList()
    }

    /** Grammar shows in what went wrong and, more weakly, in sentences that came out right. */
    fun fromGrammar(g: GrammarResult, setting: Setting, now: Long, usedStructures: Set<String> = emptySet()): List<Evidence> {
        // What our own rules found is wrong for sure, but without the whole sentence read there is no right one to show.
        val bad = g.issues.map { Evidence(it.skillId, 0.0, 0.8, setting, now, g.original, g.model, g.original) }
        val wrong = bad.map { it.skillId }.toSet()
        return bad + usedStructures.filter { it !in wrong }.map { Evidence(it, 1.0, 0.5, setting, now) }
    }
}

/** Learner level from 1.0 (A1) to 5.9 (C1): an app estimate, never presented as a certificate. */
object LevelEstimator {
    data class Sample(
        /** Said aloud. What was typed shows other abilities. */
        val words: Int,
        val wordsPerMinute: Int, val grammarSlips: Int, val pronunciation: Int, val fluency: Int,
        /** Share of the words that are less common (Zipf below 5). */
        val richness: Double,
        val meanSentenceWords: Double,
        /** Of [words], how many were in sentences whose grammar was fully looked at; [grammarSlips] were found there. */
        val checkedWords: Int = words,
    )

    /** How many words, spoken and checked, a level needs. */
    const val LEAST = 40

    /** Null when there is too little speech to say anything, or when nobody looked at the grammar of most of it. */
    fun fromConversation(s: Sample): Double? {
        if (s.words < LEAST || s.checkedWords < maxOf(LEAST / 2, s.words * 6 / 10)) return null
        val slips = s.grammarSlips * 100.0 / s.checkedWords
        val grammar = 5.6 - 1.15 * ln(1 + slips * 1.6)
        val length = 1.2 + 4.2 * (1 - exp(-s.meanSentenceWords / 8))
        val rich = 1.2 + 4.4 * min(1.0, s.richness / 0.32)
        val speed = 1.0 + 4.6 * min(1.0, (s.wordsPerMinute - 30).coerceAtLeast(0) / 110.0)
        val voice = 1.0 + 4.8 * ((s.pronunciation * 0.5 + s.fluency * 0.5) / 100.0).pow(1.5)
        return (0.28 * grammar + 0.2 * length + 0.17 * rich + 0.15 * speed + 0.2 * voice).coerceIn(1.0, 5.9)
    }

    /** New estimates move the level slowly, so one bad day does not undo months. */
    fun update(old: Double, sample: Double, samplesSoFar: Int): Double {
        val k = if (samplesSoFar < 3) 0.45 else if (samplesSoFar < 10) 0.2 else 0.1
        return old + k * (sample - old)
    }
}

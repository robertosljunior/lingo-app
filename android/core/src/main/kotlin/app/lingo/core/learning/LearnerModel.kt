package app.lingo.core.learning

import app.lingo.core.grammar.GrammarResult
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

    fun add(e: Evidence) {
        if (Skills[e.skillId] != null) states[e.skillId] = this[e.skillId].plus(e)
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

/** Converts measurements into evidence. Uncertain or missing measurements produce nothing. */
object EvidenceMaker {

    fun fromSpeech(a: SpeechAssessment, setting: Setting, now: Long): List<Evidence> {
        if (a !is SpeechAssessment.Assessed) return emptyList()
        val out = ArrayList<Evidence>()
        for (w in a.words) {
            if (w.score == null) continue
            val issues = SoundDiagnosis.issues(w)
            issues.distinctBy { it.skill.id }.forEach { i ->
                val sure = when (i.sound.verdict) {
                    SoundVerdict.WRONG, SoundVerdict.MISSING -> if (i.sound.certain) 0.9 else 0.5
                    SoundVerdict.ACCENTED -> 0.4
                    SoundVerdict.GOOD -> 0.6 // extra vowel around a well-made sound
                }
                out += Evidence(i.skill.id, if (i.sound.verdict == SoundVerdict.ACCENTED) 0.4 else 0.0, sure, setting, now, w.word, w.ipa)
            }
            // Success only counts for sounds known to be hard, once per word and skill.
            w.sounds.filter { it.verdict == SoundVerdict.GOOD && it.extraVowel == null }.mapNotNull { hardSkill(w, it.phone.name) }
                .distinct().filter { id -> issues.none { it.skill.id == id } }.forEach { out += Evidence(it, 1.0, 0.35, setting, now) }
        }
        val melody = SoundDiagnosis.melody(a).map { it.id }.toSet()
        if (a.words.size >= 4) {
            melody.forEach { out += Evidence(it, 0.0, 0.5, setting, now, a.text) }
            listOf("mel.slow", "mel.pauses", "mel.expressive").filter { it !in melody }.forEach { out += Evidence(it, 1.0, 0.3, setting, now) }
            if (a.text.trim().endsWith("?") && "mel.question" !in melody && a.intonation != null) out += Evidence("mel.question", 1.0, 0.4, setting, now)
        }
        return out
    }

    private val alwaysHard = setOf("TH", "DH", "IH", "IY", "AE", "AH", "ER", "R", "HH", "UH", "UW")
    private fun hardSkill(w: WordResult, phone: String): String? {
        val p = app.lingo.core.speech.Phone.valueOf(phone)
        if (phone in alwaysHard) return Skills.forPhone.getValue(p).id
        val last = w.sounds.last().phone == p
        return when {
            !last || p.isVowel -> null
            w.word.endsWith("ed") && w.word.length > 4 -> "snd.ed"
            phone == "L" -> "snd.final_l"
            phone in setOf("M", "N", "NG") -> "snd.nasal_end"
            phone == "Z" -> "snd.z"
            else -> "snd.final_cons"
        }
    }

    /** Grammar shows in what went wrong and, more weakly, in sentences that came out right. */
    fun fromGrammar(g: GrammarResult, setting: Setting, now: Long, usedStructures: Set<String> = emptySet()): List<Evidence> {
        val bad = g.issues.map { Evidence(it.skillId, 0.0, 0.8, setting, now, g.original, g.corrected) }
        val wrong = bad.map { it.skillId }.toSet()
        return bad + usedStructures.filter { it !in wrong }.map { Evidence(it, 1.0, 0.5, setting, now) }
    }
}

/** Learner level from 1.0 (A1) to 5.9 (C1): an app estimate, never presented as a certificate. */
object LevelEstimator {
    data class Sample(
        val words: Int, val wordsPerMinute: Int, val grammarSlips: Int, val pronunciation: Int, val fluency: Int,
        /** Share of the words that are less common (Zipf below 5). */
        val richness: Double,
        val meanSentenceWords: Double,
    )

    /** Null when there is too little speech to say anything. */
    fun fromConversation(s: Sample): Double? {
        if (s.words < 25) return null
        val slips = s.grammarSlips * 100.0 / s.words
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

package app.lingo.speak.talk

import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.GoalTracker
import app.lingo.speak.Kit
import app.lingo.speak.audio.Wav
import app.lingo.speak.data.Profile
import app.lingo.speak.data.SessionRow
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Finishes a call that was cut off by the battery or by the system. Every sentence was saved when it
 * was said; here the ones nobody judged yet are heard again, and the call gets its report.
 */
suspend fun Kit.rescue(p: Profile, s: SessionRow) {
    val scenario = s.scenarioJson?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(Scenario.serializer(), it) }.getOrNull() }
    val goals = GoalTracker(scenario?.situation?.goals.orEmpty(), scenario?.let { engines.knowledge.waysToReachGoals(it.situation.id) }.orEmpty(), engines.knowledge.intention)
    dao.turns(s.id).filter { it.byLearner }.forEach { t ->
        goals.hear(t.text)
        if (t.grammarJson == null || t.assessmentJson == null && t.audio != null) {
            val grammar = runCatching { engines.check(t.text) }.getOrNull()
            val speech = t.audio?.let { f -> runCatching { engines.judge(t.text, Wav.read(File(recordings, f)).pcm, p) }.getOrNull() }
            study.saveJudgement(s.id, t.position, speech, grammar)
        }
    }
    study.finishCall(dao.profileNow(p.id) ?: p, s.id, goals.achieved)
}

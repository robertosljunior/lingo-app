package app.lingo.speak.talk

import app.lingo.core.learning.Listening
import app.lingo.core.talk.GoalTracker
import app.lingo.speak.Kit
import app.lingo.speak.audio.Wav
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Study.Companion.scenario
import app.lingo.speak.data.TurnRow
import app.lingo.speak.diagnostics.BlackBox
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Where a call is judged after somebody hangs up. The report opens at once and the marks come in sentence by sentence.
 * The call and its screen are gone by then, so nothing here depends on them: every sentence is read from its file, and a
 * call that was cut off by the battery or by the system is finished in the same way, the next time the app is opened.
 */
class Desk(private val kit: Kit) {
    private val one = Mutex()
    private val waiting = MutableStateFlow<Set<Long>>(emptySet())

    /** Calls whose marks are still coming. */
    val open: StateFlow<Set<Long>> = waiting

    /**
     * @param goals what was reached, when somebody followed the talk; without it the sentences are read again
     * @param ended why the call was over before its time, for the report
     * @param then what may only begin when the last sentence was judged and nobody is on a call
     */
    fun take(p: Profile, session: Long, goals: List<Boolean>? = null, ended: String? = null, listening: Listening? = null, then: suspend () -> Unit = {}): Job {
        waiting.update { it + session }
        return kit.scope.launch {
            try {
                if (goals != null) kit.study.hungUp(session, goals, ended, listening)
                one.withLock { judge(p, session, goals) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The call stays open, and the first screen offers its report again.
                BlackBox.note("as notas da ligação", e)
            } finally {
                waiting.update { it - session }
            }
            while (kit.engines.busy) delay(500)
            then()
        }
    }

    /** The learner says what they really said, in a call whose report is open: that sentence is judged again, and the call counted anew. */
    fun again(p: Profile, session: Long, position: Int, text: String): Job {
        waiting.update { it + session }
        return kit.scope.launch {
            try {
                one.withLock {
                    kit.study.putRight(session, position, text)
                    kit.dao.turns(session).firstOrNull { it.position == position }?.let { judge(p, it) }
                    kit.study.recount(kit.dao.profileNow(p.id) ?: return@withLock, session)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BlackBox.note("a frase corrigida", e)
            } finally {
                waiting.update { it - session }
            }
        }
    }

    private suspend fun judge(p: Profile, t: TurnRow) {
        val grammar = if (t.grammarJson == null) attempt("gramática") { kit.senses.check(t.text) } else null
        val speech = if (t.assessmentJson == null) t.audio?.let { f -> attempt("avaliação da fala") { kit.senses.judge(t.text, Wav.read(File(kit.recordings, f)).pcm, p) } } else null
        kit.study.saveJudgement(t.sessionId, t.position, speech, grammar)
    }

    private suspend fun judge(p: Profile, id: Long, goals: List<Boolean>?) {
        val row = kit.dao.session(id)?.takeIf { it.endedAt == 0L } ?: return
        val began = System.currentTimeMillis()
        val scene = row.scenario()
        val tracker = GoalTracker(scene?.situation?.goals.orEmpty(), scene?.let { kit.knowledge.waysToReachGoals(it.situation.id) }.orEmpty(), kit.knowledge.intention)
        val turns = kit.dao.turns(id).filter { it.byLearner }
        for (t in turns) {
            if (goals == null) tracker.hear(t.text)
            if (t.grammarJson != null && (t.assessmentJson != null || t.audio == null)) continue
            // Whoever calls again right away needs the memory more than the marks of the last call do.
            while (kit.engines.busy && !kit.engines.roomy(kit.engines.mind.loaded)) delay(300)
            judge(p, t)
        }
        kit.study.finishCall(kit.dao.profileNow(p.id) ?: return, id, goals ?: tracker.achieved)
        attempt("revisões antigas") { kit.study.mendOldFixes(p) { t -> attempt("gramática") { kit.senses.check(t) } } }
        BlackBox.note("notas prontas: ${turns.size} falas em ${System.currentTimeMillis() - began} ms, ${BlackBox.memory()}")
    }

    /** One sentence that cannot be judged does not take the others with it. */
    private suspend fun <R> attempt(what: String, work: suspend () -> R): R? = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        BlackBox.note(what, e)
        null
    }
}

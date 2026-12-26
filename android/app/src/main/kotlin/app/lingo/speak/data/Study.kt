package app.lingo.speak.data

import app.lingo.core.floor.Agreement
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Attempt
import app.lingo.core.learning.Badge
import app.lingo.core.learning.Badges
import app.lingo.core.learning.Begun
import app.lingo.core.learning.CallSummary
import app.lingo.core.learning.CameBack
import app.lingo.core.learning.Coming
import app.lingo.core.learning.DayPlanner
import app.lingo.core.learning.EarTraining
import app.lingo.core.learning.Elsewhere
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.EvidenceMaker
import app.lingo.core.learning.LearnerModel
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.LevelEstimator
import app.lingo.core.learning.Listening
import app.lingo.core.learning.Memory
import app.lingo.core.learning.ModuleFactory
import app.lingo.core.learning.NextUp
import app.lingo.core.learning.OwnExample
import app.lingo.core.learning.PlanItem
import app.lingo.core.learning.PlayerStats
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Skill
import app.lingo.core.learning.SkillArea
import app.lingo.core.learning.SkillState
import app.lingo.core.learning.Skills
import app.lingo.core.learning.SoundIssue
import app.lingo.core.learning.SpokenTurn
import app.lingo.core.learning.Streak
import app.lingo.core.learning.WeekReview
import app.lingo.core.learning.Xp
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.scenario.Domain
import app.lingo.core.scenario.GroupBook
import app.lingo.core.scenario.GroupFactory
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.ScenarioFactory
import app.lingo.core.scenario.SceneFinder
import app.lingo.core.scenario.Situation
import app.lingo.core.scenario.fits
import app.lingo.core.speech.Heard
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.ShipAndSheep
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.talk.GoalTracker
import app.lingo.speak.audio.Wav
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.speech.Knowledge
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What the report shows besides the numbers. */
@Serializable
data class CallNotes(
    val praise: String = "", val better: List<Prompts.BetterWay> = emptyList(), val newModules: List<String> = emptyList(), val goals: List<Boolean> = emptyList(),
    val newBadges: List<String> = emptyList(), val levelBefore: Double = 0.0, val levelAfter: Double = 0.0,
    /** Said aloud, and how many of those words could be judged; 0 in reports of older versions. */
    val spokenWords: Int = 0, val judgedWords: Int = 0,
    /** How many points the marks may be off. */
    val margin: Int = 0,
    /** Why the call was over before its time; null when somebody said goodbye. */
    val ended: String? = null,
    /** How the others were heard; null in reports of older versions and when everything was written. */
    val listening: Listening? = null,
)

/**
 * A lesson that is going on, as it was after the last answer. It is written down before the next question is shown: whatever happens to
 * the phone, the lesson goes on from there, and no answer counts twice.
 */
@Serializable
data class LessonDraft(
    /** The planned step that comes next. */
    val next: Int,
    val evidence: List<Evidence> = emptyList(), val scores: List<Int> = emptyList(), val speakingMs: Long = 0,
    /** Sentences of the bank that were really said. */
    val said: Set<Int> = emptySet(),
    /** Sentences that the lesson has promised to bring back. */
    val owed: Set<String> = emptySet(), val atMillis: Long = 0,
)

/** One review as it should be practised today. */
class ReviewTask(val row: ReviewRow, val sentence: String, val translation: String?, val sentenceId: Int?)

/** Remembers what each learner did and decides what is worth doing next. */
class Study(
    private val dao: LingoDao, private val settings: Settings, private val knowledge: Knowledge, private val recordings: File,
    /** Runs everything inside or nothing at all. */
    private val together: suspend (suspend () -> Unit) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val scenarios by lazy { ScenarioFactory(knowledge.situations) }
    private val groups by lazy { GroupFactory(knowledge.groups) }
    private val lessons by lazy { ModuleFactory(knowledge.sentences, knowledge.pairs, knowledge.lexicon, stress = knowledge.stress) }

    fun today(): Long = Streak.today(clock(), zone)

    /** What waits on the first screen for this learner and for nobody else, again whenever something of it changes. */
    fun nextUp(p: Profile, now: Long, calls: List<Begun> = emptyList()): Flow<List<NextUp>> = combine(dao.openModules(p.id), dao.dueCount(p.id, now), settings.left(p.id)) { open, due, left ->
        val begun = open.filter { it.nextStep > 0 }.map { r ->
            val m = decode(r)
            Begun(Begun.Kind.LESSON, r.id, m.title, NextUp.answersLeft(m, r.nextStep), r.nextStep / m.steps.size.coerceAtLeast(1).toFloat(), left?.takeIf { it.first == r.id }?.second ?: r.createdAt)
        }
        NextUp.of(begun + calls, due, now)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    // -- what to do next -------------------------------------------------------------------------

    private suspend fun model(p: Profile) = LearnerModel(dao.skills(p.id).map { SkillState(it.skillId, it.good, it.bad, it.lastMillis, it.seen, it.slips) })

    /** What this learner needs most. Slips from before a difficulty was taken off the list of what may be told are history: they make no new lesson. */
    suspend fun needs(p: Profile): List<LearnerModel.Need> = model(p).needs(clock(), p.isChild, p.level).filter { !knowledge.approved.retired(it.skill.id) }

    suspend fun player(p: Profile): PlayerContext {
        val calls = dao.recentCalls(p.id, 40)
        val weak = needs(p).take(2).map { it.skill.id }
        val slipped = weak.firstOrNull()?.let { id -> dao.scenesOfSlips(p.id, id, clock() - 60 * 86_400_000L) }.orEmpty().mapNotNull { (knowledge.situations[it] ?: knowledge.groups[it]?.situation)?.domain }.toSet()
        return PlayerContext(
            p.level, p.isChild, p.domains.split(',').filter { it.isNotEmpty() }.map(Domain::of).toSet(), calls.mapNotNull { it.situationId }, calls.mapNotNull { it.personId },
            weak, slipped,
        )
    }

    suspend fun suggestions(p: Profile, count: Int): List<Scenario> = withContext(Dispatchers.Default) { scenarios.suggestions(player(p), count) }
    suspend fun call(p: Profile, domain: Domain? = null, personId: String? = null): Scenario = withContext(Dispatchers.Default) { scenarios.next(player(p), domain, personId?.let(People::get)) }
    suspend fun call(p: Profile, s: Situation, personId: String? = null): Scenario = withContext(Dispatchers.Default) { scenarios.cast(s, player(p), personId?.let(People::get)) }
    fun situations(p: Profile): List<Situation> = scenarios.allowed(PlayerContext(p.level, p.isChild))

    private val finder by lazy {
        val k = knowledge
        SceneFinder(k.situations.situations.map { it to k.situations.talk(it.id)?.words.orEmpty() } + k.groups.scenes.map { it.situation to it.words })
    }

    /** Written scenes like the one somebody asked for in Portuguese, for one or for several people. */
    suspend fun near(p: Profile, wish: String): List<Situation> = withContext(Dispatchers.Default) { finder.near(wish, 12).filter { it.audience.fits(p.isChild) }.take(3) }

    /** The scene of [s] with the roles turned around, when there is one for this learner. */
    fun otherSide(p: Profile, s: Scenario): Situation? = if (s.isGroup) null else knowledge.situations.otherSide(s.situation.id)?.takeIf { it.audience.fits(p.isChild) }

    /** The same scene once more, with something unexpected. Only a scene that knows a surprise can promise one. */
    suspend fun again(p: Profile, s: Scenario): Scenario? = if (s.isGroup || knowledge.situations.talk(s.situation.id)?.surprise == null) null else withContext(Dispatchers.Default) { scenarios.again(s, player(p)) }

    suspend fun groupSuggestions(p: Profile, count: Int): List<Scenario> = withContext(Dispatchers.Default) { groups.suggestions(player(p), count) }
    fun groupScenes(p: Profile): List<GroupScene> = groups.allowed(PlayerContext(p.level, p.isChild))
    suspend fun groupCall(p: Profile, s: GroupScene, personId: String? = null): Scenario = withContext(Dispatchers.Default) { groups.cast(s, player(p), personId) }

    /** A scene of the learner's own, played by [size] people who know each other. */
    suspend fun ownCall(p: Profile, s: Situation, size: Int, personId: String? = null): Scenario = withContext(Dispatchers.Default) {
        if (size < 2) return@withContext scenarios.cast(s, player(p), personId?.let(People::get))
        val people = groups.company(size, player(p), personId?.let(People::get))
        Scenario(s, people.first().id, opener = "", others = people.drop(1).map { it.id })
    }

    /** One person at a time to begin with; later, now and then, several ring at once. */
    private suspend fun today(p: Profile, player: PlayerContext): Scenario {
        val last = dao.recentCalls(p.id, 3)
        val group = last.size >= 2 && last.take(2).none { it.situationId.orEmpty().startsWith(GroupBook.PREFIX) } && Random.nextFloat() < 0.4f
        return if (group) groups.suggestions(player, 1).first() else scenarios.next(player)
    }

    suspend fun plan(p: Profile): List<PlanItem> = withContext(Dispatchers.Default) {
        val open = dao.openModulesNow(p.id).associate { it.skillId to it.id }
        // The app cannot hear where somebody puts the force of a word, nor a letter that should not be heard, so no slip would ever ask for these two lessons, and
        // to whoever listens to a Brazilian nothing matters more. The one that was done longest ago comes by itself, each a week after it was done.
        val done = dao.allModules(p.id).groupBy { it.skillId }.mapValues { (_, m) -> m.maxOf { it.doneAt } }
        val strong = listOf("mel.stress", "snd.letters").sortedBy { done[it] ?: 0 }.map { Skills[it]!! }.firstOrNull { restedFrom(p, it, days = 7) }
        DayPlanner.plan(p.minutesPerDay, today(p, player(p)), needs(p), open, dao.due(p.id, clock(), 40).size, firstTime = dao.recentCalls(p.id, 1).isEmpty(), unheard = strong)
    }

    // -- calls -----------------------------------------------------------------------------------

    suspend fun startCall(p: Profile, s: Scenario): Long = dao.insert(
        SessionRow(
            profileId = p.id, kind = SessionKind.CALL, title = s.situation.title, personId = s.personId, situationId = s.situation.id, scenarioJson = json.encodeToString(Scenario.serializer(), s),
            strictness = p.strictness, startedAt = clock(),
        ),
    )

    suspend fun addTurn(session: Long, position: Int, byLearner: Boolean, text: String, pcm: FloatArray? = null, rate: Int = 16_000, sure: Double? = null): Long = withContext(Dispatchers.IO) {
        // The same turn twice would count twice.
        if (dao.turnsAt(session, position) > 0) return@withContext 0L
        // The marks are given from this file, also to those who keep no recordings: for them it is gone right after.
        // Without room for the sound the words are still kept, and the call goes on.
        val name = pcm?.let { "$session-$position.wav" }?.takeIf { n ->
            val f = File(recordings, n)
            runCatching { Wav.write(f, pcm, rate) }.onFailure { BlackBox.note("gravação não coube", it); f.delete() }.isSuccess
        }
        dao.insert(TurnRow(sessionId = session, position = position, byLearner = byLearner, text = text, audio = name, audioMs = (pcm?.size ?: 0) * 1000L / rate, sure = sure))
    }

    /** What is kept of the judgement is what may be told: neither the report nor the lessons see anything else. */
    suspend fun saveJudgement(session: Long, position: Int, speech: SpeechAssessment?, grammar: GrammarResult?) {
        val t = dao.turns(session).firstOrNull { it.position == position } ?: return
        dao.update(
            t.copy(
                assessmentJson = speech?.let(knowledge::inTalk)?.let { json.encodeToString(SpeechAssessment.serializer(), it) } ?: t.assessmentJson,
                grammarJson = grammar?.let { json.encodeToString(GrammarResult.serializer(), it) } ?: t.grammarJson,
            ),
        )
    }

    /** What was reached is known the moment somebody hangs up; the marks come later. */
    suspend fun hungUp(session: Long, goals: List<Boolean>, ended: String?, listening: Listening? = null) = together {
        dao.session(session)?.takeIf { it.endedAt == 0L }?.let { s -> dao.update(s.copy(notesJson = json.encodeToString(CallNotes.serializer(), CallNotes(goals = goals, ended = ended, listening = listening)))) }
    }

    /** What could make the next call a little more like life, or a little easier, after [session]; null when things are fine as they are. */
    suspend fun earTraining(p: Profile, session: Long): EarTraining.Step? {
        val calls = dao.recentCalls(p.id, 6).filter { it.endedAt > 0 }
        // Only the last call may ask for a change: an old report is not the place to decide about tomorrow.
        return if (calls.firstOrNull()?.id != session) null else EarTraining.next(calls.mapNotNull { it.notes().listening })
    }

    /** Calls without a report in which the learner had said something, the last one first. Empty ones are dropped. @param open calls that go on, or are being judged now */
    suspend fun interrupted(p: Profile, open: Set<Long> = emptySet()): List<SessionRow> {
        val (spoken, empty) = dao.unfinishedCalls(p.id).filter { it.id !in open }.partition { s -> dao.turns(s.id).any { it.byLearner } }
        empty.forEach { dao.deleteSession(it.id) }
        return spoken
    }

    /** A call that can go on: it was today, and something of it is still to be done. Null when only its report is left. */
    suspend fun begun(s: SessionRow): Begun? = withContext(Dispatchers.Default) {
        val scene = s.scenario()?.takeIf { clock() - s.startedAt < A_DAY } ?: return@withContext null
        val goals = GoalTracker(scene.situation.goals, knowledge.waysToReachGoals(scene.situation), knowledge.intention)
        dao.turns(s.id).filter { it.byLearner }.forEach { goals.hear(it.text) }
        val reached = goals.achieved.count { it }
        Begun(Begun.Kind.CALL, s.id.toString(), scene.situation.title, goals.achieved.size - reached, reached / goals.achieved.size.coerceAtLeast(1).toFloat(), s.startedAt)
    }

    /** What the people of this call know about the learner: what was said to one of them. */
    suspend fun known(p: Profile, people: List<Person>, count: Int = 5): List<String> {
        val ids = people.map { it.id }.toSet()
        return dao.allFacts(p.id).sortedByDescending { it.atMillis }.filter { f -> f.heardBy.any { it in ids } && !Agreement.isOne(f.text) }.map { it.text }.distinct().take(count)
    }

    /** Something was decided in a scene. Only the last word on each scene stays, and nothing of a child's. */
    suspend fun agree(p: Profile, people: List<Person>, a: Agreement) {
        if (p.isChild) return
        dao.allFacts(p.id).filter { Agreement.read(it.text)?.scene == a.scene }.forEach { dao.deleteFact(it.id) }
        dao.insertFacts(listOf(FactRow(profileId = p.id, personId = people.joinToString(FactRow.AND) { it.id }, text = a.written(), atMillis = clock())))
    }

    /** Nothing of it holds any more: what they had decided with these very people is forgotten. */
    suspend fun disagree(p: Profile, people: List<Person>, scene: String) =
        dao.allFacts(p.id).filter { f -> Agreement.read(f.text)?.scene == scene && people.all { it.id in f.heardBy } }.forEach { dao.deleteFact(it.id) }

    /** What was decided there with these very people, not too long ago. */
    suspend fun agreement(p: Profile, people: List<Person>, scene: String): Agreement? = if (p.isChild) null else
        dao.allFacts(p.id).filter { f -> clock() - f.atMillis < AGREEMENTS_HOLD && people.all { it.id in f.heardBy } }.sortedByDescending { it.atMillis }.firstNotNullOfOrNull { f -> Agreement.read(f.text)?.takeIf { it.scene == scene } }

    /** From now on nothing stays, and what is there goes. */
    suspend fun forgetVoice(p: Profile) = withContext(Dispatchers.IO) {
        val files = dao.recordingsOf(p.id)
        dao.forgetAllRecordingsOf(p.id)
        files.forEach { File(recordings, it).delete() }
    }

    /**
     * Reviews made by 0.2.1 may hold a sentence that was corrected only in part, and would be practised as right. The
     * versions after it do not make them. They are read again when the corrector is awake anyway, once.
     */
    suspend fun mendOldFixes(p: Profile, check: suspend (String) -> GrammarResult?) {
        if (settings.oldFixesRead(p.id)) return
        for (r in dao.allReviews(p.id).filter { it.kind == ReviewKind.FIX }) {
            val better = check(r.text)?.model ?: continue
            // The same sentence may be there already.
            runCatching { dao.update(r.copy(text = better)) }.onFailure { dao.deleteReview(r.id) }
        }
        settings.setOldFixesRead(p.id)
    }

    /** Recordings leave the phone by themselves after a month; what was learned from them stays. */
    suspend fun tidy() = withContext(Dispatchers.IO) {
        dao.forgetRecordings(clock() - KEEP_RECORDINGS)
        val used = dao.allRecordings().toSet()
        recordings.listFiles()?.filter { it.name !in used && it.lastModified() < clock() - 3_600_000 }?.forEach(File::delete)
    }

    /** Closes a call: numbers, evidence, level, new lessons, things to review, points and badges. */
    suspend fun finishCall(p: Profile, sessionId: Long, goals: List<Boolean>) = withContext(Dispatchers.Default) {
        // Cut off in the middle, the call stays open and can be rescued without counting anything twice.
        together { close(p, sessionId, goals) }
        if (!settings.keepRecordings(p.id).first()) forgetSound(sessionId)
    }

    /** What the language model has to say about a call whose report is already open. */
    suspend fun addReview(p: Profile, sessionId: Long, written: Prompts.CallReview) = withContext(Dispatchers.Default) {
        val review = written.grounded(dao.turns(sessionId).filter { it.byLearner }.map { it.text }, p.isChild)
        together {
            dao.session(sessionId)?.let { row ->
                review.memories.filter { it.length in 4..90 }.let { m -> dao.insertFacts(m.map { FactRow(profileId = p.id, personId = (row.scenario()?.cast?.map { c -> c.id } ?: listOfNotNull(row.personId)).joinToString(FactRow.AND), text = it.trim().trimEnd('.'), atMillis = clock()) }) }
                dao.update(row.copy(notesJson = json.encodeToString(CallNotes.serializer(), row.notes().copy(praise = review.praise, better = review.betterWays))))
            }
        }
    }

    /** Whoever does not keep recordings has them only until they were judged. */
    private suspend fun forgetSound(session: Long) {
        val files = dao.turns(session).mapNotNull { it.audio }
        dao.forgetRecordingsOf(session)
        files.forEach { File(recordings, it).delete() }
    }

    private suspend fun close(p: Profile, sessionId: Long, goals: List<Boolean>) {
        val now = clock()
        // Once and for all: whoever comes second finds it closed, and counts nothing twice.
        val row = dao.session(sessionId)?.takeIf { it.endedAt == 0L } ?: return
        val turns = dao.turns(sessionId).filter { it.byLearner }
        val spoken = turns.map(::spoken)
        val sum = CallSummary.of(spoken, knowledge.lexicon)
        learn(p, sessionId, evidence(spoken, now))

        val level = sum.level?.let { LevelEstimator.update(p.level, it, p.levelSamples) } ?: p.level
        dao.update(p.copy(level = level, levelSamples = p.levelSamples + if (sum.level != null) 1 else 0))
        remember(p, spoken, now)
        val made = newLessons(p.copy(level = level), 2)

        val ms = turns.sumOf { it.audioMs }
        val xp = Xp.forCall((ms / 1000).toInt(), turns.size, goals.count { it }, p.strictness == Strictness.ADVANCED)
        dao.addToDay(p.id, today(), xp, ms, 1, 0)
        val done = row.copy(
            endedAt = now, speakingMs = ms, turns = turns.size, overall = sum.overall, pronunciation = sum.pronunciation, fluency = sum.fluency, melody = sum.melody, grammar = sum.grammar,
            wordsPerMinute = sum.wordsPerMinute, xp = xp,
        )
        dao.update(done)
        val badges = award(p)
        val notes = CallNotes(
            newModules = made.map { it.id }, goals = goals, newBadges = badges.map { it.id }, levelBefore = p.level, levelAfter = level,
            spokenWords = sum.spokenWords, judgedWords = sum.judgedWords, margin = sum.margin(p.isChild), ended = row.notes().ended, listening = row.notes().listening,
        )
        dao.update(done.copy(notesJson = json.encodeToString(CallNotes.serializer(), notes)))
    }

    /** A sentence that the ears were not sure of may hold mistakes that nobody made: neither its grammar nor its sounds teach anything about somebody. */
    private fun spoken(t: TurnRow) = ((t.sure ?: 1.0) >= Heard.CLEAR).let { clear -> SpokenTurn(t.text, t.speech(), t.grammar()?.takeIf { clear }, aloud = t.audioMs > 0, clear = clear) }

    /** What a call teaches about somebody. Each slip keeps the sentence it was in, the way it should be said. */
    private fun evidence(spoken: List<SpokenTurn>, now: Long): List<Evidence> = EvidenceMaker.settle(
        spoken.flatMap { t ->
            // The original is what was said without its "um" and its false starts: that is the sentence that may come back in a lesson.
            val right = t.grammar?.let { g -> if (g.isCorrect) g.original.takeIf { g.complete } else g.model }
            val speech = t.speech?.takeIf { t.clear } ?: return@flatMap emptyList()
            // A corrected sentence may have lost the very word.
            EvidenceMaker.fromSpeech(speech, Setting.CONVERSATION, now).map { e -> e.copy(sentence = right?.takeIf { s -> e.said == null || SpokenText.words(s).any { it.equals(e.said, true) } }) }
        } +
            spoken.flatMap { t -> t.grammar?.let { EvidenceMaker.fromGrammar(it, Setting.CONVERSATION, now) }.orEmpty() } +
            spoken.filter { it.clear }.flatMap { t -> (t.speech as? SpeechAssessment.Assessed)?.let { a -> EvidenceMaker.fromLinks(LinksHeard.of(knowledge.connected, a), t.grammar?.original ?: a.text, Setting.CONVERSATION, now, model = t.grammar?.let { it.isCorrect && it.complete } == true) }.orEmpty() },
    )

    /** "That is not what I said": the words are put right, and the sentence waits to be judged again. */
    suspend fun putRight(session: Long, position: Int, text: String) = together {
        dao.turns(session).firstOrNull { it.position == position && it.byLearner }?.let { t ->
            dao.update(t.copy(text = text.trim(), heard = t.heard ?: t.text, sure = 1.0, assessmentJson = null, grammarJson = null))
        }
    }

    /**
     * A sentence of a finished call was put right and judged again: the marks of the call and everything that was
     * learned from it are made anew. Points, days and lessons stay as they were.
     */
    suspend fun recount(p: Profile, sessionId: Long) = together {
        val row = dao.session(sessionId)?.takeIf { it.endedAt > 0 } ?: return@together
        val turns = dao.turns(sessionId).filter { it.byLearner }
        val sum = CallSummary.of(turns.map(::spoken), knowledge.lexicon)
        dao.update(
            row.copy(
                overall = sum.overall, pronunciation = sum.pronunciation, fluency = sum.fluency, melody = sum.melody, grammar = sum.grammar, wordsPerMinute = sum.wordsPerMinute,
                notesJson = json.encodeToString(CallNotes.serializer(), row.notes().copy(spokenWords = sum.spokenWords, judgedWords = sum.judgedWords, margin = sum.margin(p.isChild))),
            ),
        )
        dao.deleteEvidenceOf(sessionId)
        dao.insertEvidence(knowledge.approved.kept(evidence(turns.map(::spoken), row.endedAt)).map { it.row(p, sessionId) })
        // What is believed about a learner is only a sum of the evidence: it is added up again.
        dao.deleteSkills(p.id)
        val m = LearnerModel().apply { addAll(dao.allEvidence(p.id).sortedBy { it.atMillis }.map { Evidence(it.skillId, it.outcome, it.weight, it.setting, it.atMillis, it.said, it.better, it.sentence) }) }
        dao.upsertSkills(m.all().map { SkillRow(p.id, it.skillId, it.good, it.bad, it.lastMillis, it.seen, it.slips) })
    }

    private fun Evidence.row(p: Profile, session: Long?) = EvidenceRow(profileId = p.id, sessionId = session, skillId = skillId, outcome = outcome, weight = weight, setting = setting, atMillis = atMillis, said = said, better = better, sentence = sentence)

    /** Everything that is ever remembered about somebody goes through here, and only what may be told is remembered, see [app.lingo.core.learning.Approved]. */
    private suspend fun learn(p: Profile, session: Long?, all: List<Evidence>) {
        val evidence = knowledge.approved.kept(all)
        if (evidence.isEmpty()) return
        dao.insertEvidence(evidence.map { it.row(p, session) })
        val m = model(p).apply { addAll(evidence) }
        val touched = evidence.map { it.skillId }.toSet()
        dao.upsertSkills(m.all().filter { it.skillId in touched }.map { SkillRow(p.id, it.skillId, it.good, it.bad, it.lastMillis, it.seen, it.slips) })
    }

    /** Own sentences come back corrected; hard words come back inside new sentences, never alone. */
    private suspend fun remember(p: Profile, turns: List<SpokenTurn>, now: Long) {
        val soon = now + 10 * 3_600_000L
        val fixes = turns.mapNotNull { it.grammar }.filter { !it.isCorrect && it.complete }.take(3).map { g ->
            ReviewRow(profileId = p.id, kind = ReviewKind.FIX, text = g.corrected, said = g.original, note = g.issues.first().skill.howTo, skillId = g.issues.first().skillId, due = soon)
        }
        val words = turns.filter { it.clear }.mapNotNull { it.speech as? SpeechAssessment.Assessed }.flatMap { it.words }.filter { w -> w.score != null && w.score!! < 60 && w.word.length > 2 && knowledge.sentences.using(w.word).size >= 3 }
            .sortedBy { it.score }.distinctBy { it.word }.take(2).map { ReviewRow(profileId = p.id, kind = ReviewKind.USE, text = it.word, due = soon) }
        dao.insertReviews(fixes + words)
    }

    /**
     * A word that the learner asked to see again: tomorrow, inside a sentence, as hard words do. It is a wish and no mistake, so it
     * leaves no evidence. False when there are no sentences to bring it back in.
     */
    suspend fun again(p: Profile, word: String): Boolean {
        val w = word.lowercase().replace('’', '\'')
        if (knowledge.sentences.using(w).count { (!p.isChild || it.kidSafe) && it.words in 3..10 } < 2) return false
        promise(p, listOf(ReviewRow(profileId = p.id, kind = ReviewKind.USE, text = w, due = tomorrow())))
        return true
    }

    /**
     * The sound that something was [told] about, in a sentence that this learner has not met yet (P1-08): what only comes out where it was trained was
     * not learned. Null when there is none left, and then nothing is offered.
     */
    suspend fun elsewhere(p: Profile, told: SoundIssue) = withContext(Dispatchers.Default) { Elsewhere.sentence(told, knowledge.sentences, knowledge.lexicon, p.level, p.isChild, dao.seen(p.id).toSet()) }

    /** Somebody was told that it comes back tomorrow: so it does, also when it was in the queue already, for some day next month. */
    private suspend fun promise(p: Profile, rows: List<ReviewRow>) {
        dao.insertReviews(rows)
        for (r in rows) dao.sooner(p.id, r.text, r.due)
    }

    private fun tomorrow(from: Long = clock()): Long = Instant.ofEpochMilli(from).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    // -- lessons ---------------------------------------------------------------------------------

    /** Writes lessons for what went wrong more than once and has no lesson waiting yet. */
    private suspend fun newLessons(p: Profile, limit: Int): List<LearningModule> {
        val open = dao.openModulesNow(p.id)
        if (open.size >= 6) return emptyList()
        val waiting = open.map { it.skillId }.toSet()
        // How a voice moves is harder to measure than a sound or a word, so it needs more proof.
        val again = needs(p).filter { it.state.slips >= (if (it.skill.area == SkillArea.MELODY) 5 else 2) && it.skill.id !in waiting }
        // Two vowels that come out as one show in all the words together, even when no single word was blamed for it.
        val mixed = Skills["snd.ih_iy"]!!.takeIf { it.id !in waiting && again.none { n -> n.skill === it } && restedFrom(p, it) && shipAndSheep(p).verdict == ShipAndSheep.Verdict.ALIKE }
        return (again.map { it.skill to it.state.slips }.toMutableList().apply { mixed?.let { add(minOf(1, size), it to 0) } }).take(limit).map { (skill, slips) -> lesson(p, skill, slips) }
    }

    /** A habit does not change overnight: a lesson that was done gets some days to show. */
    private suspend fun restedFrom(p: Profile, s: Skill, days: Int = 4): Boolean = dao.allModules(p.id).none { it.skillId == s.id && it.doneAt > clock() - days * 86_400_000L }

    /** Whether the learner has one "i" or two, asked of all the words of the last calls together. */
    suspend fun shipAndSheep(p: Profile): ShipAndSheep = withContext(Dispatchers.Default) {
        // Asked of all the words together it is the same judgement as of one.
        if (!knowledge.approved.has("snd.ih_iy", Setting.CONVERSATION)) return@withContext ShipAndSheep.of(emptyList(), p.isChild)
        ShipAndSheep.of(dao.lastJudged(p.id, 200).filter { (it.sure ?: 1.0) >= Heard.CLEAR }.mapNotNull { it.speech() as? SpeechAssessment.Assessed }, p.isChild)
    }

    /** The lesson that is waiting for this skill, and a new one only when there is none. */
    suspend fun lessonFor(p: Profile, skill: Skill, known: Int? = null): String = making.withLock { dao.openModulesNow(p.id).firstOrNull { it.skillId == skill.id }?.id ?: lesson(p, skill, known).id }

    /** Two taps make one lesson. */
    private val making = Mutex()

    suspend fun lesson(p: Profile, skill: Skill, known: Int? = null): LearningModule = withContext(Dispatchers.Default) {
        val now = clock()
        val slips = known ?: model(p)[skill.id].slips
        val whole = settings.wholeSince(now)
        val own = dao.slips(p.id, skill.id, 6).map { e -> OwnExample(e.said!!, e.better?.takeIf { e.atMillis >= whole }, e.sentence) }
        val previous = dao.allModules(p.id).filter { it.skillId == skill.id }.maxByOrNull { it.createdAt }?.let { decode(it).shape }
        val mixed = "Nas suas ligações, os dois “i” do inglês ainda saem parecidos.".takeIf { skill.id == "snd.ih_iy" && shipAndSheep(p).verdict == ShipAndSheep.Verdict.ALIKE }
        val m = lessons.create(ModuleFactory.Request(skill, p.level, p.isChild, now, own, slips, dao.seen(p.id).toSet(), previous, mixed))
        dao.upsert(ModuleRow(m.id, p.id, skill.id, json.encodeToString(LearningModule.serializer(), m), now))
        m
    }

    suspend fun module(id: String): LearningModule? = dao.module(id)?.let(::decode)
    fun decode(r: ModuleRow): LearningModule = json.decodeFromString(LearningModule.serializer(), r.json)

    /** One after the other: whoever opens a lesson again waits until what they have just left is written down. */
    private val sitting = Mutex()

    /** A lesson and the step where it goes on; a lesson that was finished begins again. Null for a lesson of somebody else. */
    suspend fun lessonAt(p: Profile, id: String): Pair<LearningModule, Int>? = sitting.withLock {
        // The app was closed in the middle of it.
        together { dao.openSittings().filter { it.kind == SessionKind.LESSON && it.moduleId == id }.forEach { settle(it) } }
        dao.module(id)?.takeIf { it.profileId == p.id }?.let { decode(it) to if (it.doneAt > 0) 0 else it.nextStep }
    }

    /** Written after every answer, before the next question is shown. @param began when this sitting began */
    suspend fun keepLesson(p: Profile, m: LearningModule, began: Long, d: LessonDraft) = sitting.withLock {
        together {
            if (dao.lessonRun(p.id, m.id, began) != null) return@together
            val text = json.encodeToString(LessonDraft.serializer(), d)
            val row = draft(p, m, began)
            if (row != null) dao.update(row.copy(notesJson = text)) else dao.insert(SessionRow(profileId = p.id, kind = SessionKind.LESSON, title = m.title, moduleId = m.id, strictness = p.strictness, startedAt = began, notesJson = text))
        }
    }

    private suspend fun draft(p: Profile, m: LearningModule, began: Long) = dao.openSittings().firstOrNull { it.profileId == p.id && it.moduleId == m.id && it.startedAt == began }

    /** Left in the middle: what was practised counts at once, and the lesson goes on from there another day. @param speakingMs with the tries since the last answer */
    suspend fun leaveLesson(p: Profile, m: LearningModule, began: Long, speakingMs: Long = 0) = sitting.withLock { together { draft(p, m, began)?.let { settle(it, speakingMs) } } }

    /**
     * Everything that a sitting has left behind goes where it belongs, and its row goes away in the same moment. That row is the only
     * proof that something is still to be counted: leaving the lesson, opening it again and beginning the app may all ask for it, and
     * the first one gets it. It counts for the day on which it was done.
     */
    private suspend fun settle(row: SessionRow, speakingMs: Long = 0) {
        if (dao.deleteSession(row.id) == 0) return
        val d = row.notesJson?.let { runCatching { json.decodeFromString(LessonDraft.serializer(), it) }.getOrNull() } ?: return
        val p = dao.profileNow(row.profileId) ?: return
        val module = row.moduleId?.let { dao.module(it) }?.takeIf { it.profileId == p.id } ?: return
        bringBack(p, module.skillId, d.owed, d.atMillis)
        learn(p, null, EvidenceMaker.settle(d.evidence))
        dao.insertSeen(d.said.map { SeenRow(p.id, it) })
        maxOf(speakingMs, d.speakingMs).let { if (it > 0) dao.addToDay(p.id, Streak.today(d.atMillis, zone), 0, it, 0, 0) }
        // One that was finished before and is done once more begins anew each time: what was said counts, and there is no place to go on from.
        if (module.doneAt > 0) return
        dao.upsert(module.copy(nextStep = d.next, score = average(module, d.scores)))
        settings.setLeft(p.id, module.id, d.atMillis)
    }

    /** The app begins, and nobody is in the middle of anything: whatever was going on when it was closed is put in its place, once. */
    suspend fun settleAll() = sitting.withLock {
        for (row in dao.openSittings()) runCatching { together { if (row.kind == SessionKind.LESSON) settle(row) else endReviews(row) } }.onFailure { BlackBox.note("o que ficou no meio", it) }
    }

    /** "Essa volta outro dia": and it does, from the day after on. */
    private suspend fun bringBack(p: Profile, skill: String, sentences: Set<String>, from: Long = clock()) {
        val due = tomorrow(from)
        promise(p, sentences.map { ReviewRow(profileId = p.id, kind = ReviewKind.SENTENCE, text = it, skillId = skill, due = due) })
    }

    /** The mark of a lesson done in two sittings weighs both. */
    private fun average(row: ModuleRow?, scores: List<Int>): Int? {
        val before = if (row != null && row.doneAt == 0L && row.score != null) row.nextStep else 0
        val n = before + scores.size
        return if (n == 0) null else (before * (row?.score ?: 0) + scores.sum()) / n
    }

    /**
     * Everything a finished lesson leaves behind, or nothing of it.
     *
     * @param said the sentences of the bank that were really said; the others are still new
     * @param began when this sitting began; the same sitting is never counted twice
     * @param owed sentences that the lesson promised to bring back
     */
    suspend fun finishLesson(p: Profile, m: LearningModule, evidence: List<Evidence>, scores: List<Int>, speakingMs: Long, said: Set<Int>, began: Long, owed: Set<String> = emptySet()): Int = sitting.withLock {
        var xp = 0
        together {
            val done = dao.lessonRun(p.id, m.id, began)
            if (done != null) {
                xp = done.xp
                return@together
            }
            draft(p, m, began)?.let { dao.deleteSession(it.id) }
            val now = clock()
            val row = dao.module(m.id)?.takeIf { it.profileId == p.id }
            val mark = average(row, scores)
            xp = Xp.forLesson(m.steps.size, mark ?: 0)
            val session = dao.insert(SessionRow(profileId = p.id, kind = SessionKind.LESSON, title = m.title, moduleId = m.id, strictness = p.strictness, startedAt = began, endedAt = now, speakingMs = speakingMs, turns = scores.size, overall = mark, xp = xp))
            learn(p, session, EvidenceMaker.settle(evidence))
            bringBack(p, m.skillId, owed)
            dao.insertSeen(said.map { SeenRow(p.id, it) })
            row?.let { dao.upsert(it.copy(doneAt = now, score = mark, nextStep = 0)) }
            dao.addToDay(p.id, today(), xp, speakingMs, 0, 1)
            award(p)
        }
        xp
    }

    // -- reviews ---------------------------------------------------------------------------------

    /** What the first of the sentences that are due asks for, in a few words of Portuguese; nothing that would give the answer away. */
    suspend fun firstDue(p: Profile, now: Long): String? = withContext(Dispatchers.Default) {
        val r = dao.due(p.id, now, 1).firstOrNull() ?: return@withContext null
        when (r.kind) {
            ReviewKind.SENTENCE -> knowledge.sentences.sentences.firstOrNull { it.english == r.text }?.let { "Começa por “${it.portuguese}”" }
            ReviewKind.USE -> "Começa por “${r.text}”, numa frase."
            ReviewKind.FIX -> r.said?.let { "Você disse “$it”. Como fica certo?" }
        }
    }

    suspend fun reviews(p: Profile, limit: Int = 12): List<ReviewTask> = withContext(Dispatchers.Default) {
        val seen = dao.seen(p.id).toSet()
        dao.due(p.id, clock(), limit).map { r ->
            val s = when (r.kind) {
                // A word is never reviewed alone: it returns in a sentence the learner has not seen.
                ReviewKind.USE -> knowledge.sentences.using(r.text).filter { (!p.isChild || it.kidSafe) && it.words in 3..10 }.sortedBy { (if (it.id in seen) 100 else 0) + kotlin.math.abs(it.level - p.level) }.take(4).randomOrNull()
                // The very sentence that was forgotten.
                ReviewKind.SENTENCE -> knowledge.sentences.sentences.firstOrNull { it.english == r.text }
                ReviewKind.FIX -> null
            }
            ReviewTask(r, s?.english ?: r.text, s?.portuguese, s?.id)
        }
    }

    /** Only a mark says whether something was remembered. Without one the sentence stays exactly as it was, and in the queue. @param speakingMs how long this [sitting] has been talking */
    suspend fun reviewed(p: Profile, t: ReviewTask, attempt: Attempt, speech: SpeechAssessment?, sitting: Long? = null, speakingMs: Long = 0) = together {
        val score = (attempt as? Attempt.Scored)?.score ?: return@together
        val now = clock()
        val r = t.row
        val m = Memory(r.stability, r.difficulty, r.last, r.due, r.reviews, r.lapses).after(attempt, now)
        dao.update(r.copy(stability = m.stability, difficulty = m.difficulty, last = m.lastMillis, due = m.dueMillis, reviews = m.reviews, lapses = m.lapses))
        t.sentenceId?.let { dao.insertSeen(listOf(SeenRow(p.id, it))) }
        val fix = r.skillId?.takeIf { r.kind == ReviewKind.FIX }?.let { listOf(Evidence(it, if (score >= 70) 1.0 else 0.3, 0.4, Setting.READING, now)) }.orEmpty()
        learn(p, sitting, speech?.let { EvidenceMaker.fromSpeech(it, Setting.READING, now) }.orEmpty() + fix)
        val back = CameBack(t.sentence, score, if (r.last == 0L) 0 else (Streak.today(now, zone) - Streak.today(r.last, zone)).toInt().coerceAtLeast(0))
        sitting?.let { dao.session(it) }?.takeIf { it.endedAt == 0L }?.let { dao.update(it.copy(turns = it.turns + 1, speakingMs = maxOf(it.speakingMs, speakingMs), notesJson = json.encodeToString(cameBack, it.cameBack() + back))) }
    }

    /**
     * What is learned in a sitting of reviews belongs to it. One that nobody finished counts for as many sentences as were said, and
     * leaves no trace when there were none.
     */
    suspend fun beginReviews(p: Profile): Long {
        together { dao.openSittings().filter { it.kind == SessionKind.REVIEW && it.profileId == p.id }.forEach { endReviews(it) } }
        return dao.insert(SessionRow(profileId = p.id, kind = SessionKind.REVIEW, title = "Revisão", strictness = p.strictness, startedAt = clock()))
    }

    suspend fun finishReviews(p: Profile, sitting: Long, count: Int, speakingMs: Long): Int {
        // Once: the screen may be drawn again.
        together { dao.session(sitting)?.takeIf { it.endedAt == 0L && it.profileId == p.id }?.let { endReviews(it.copy(turns = count, speakingMs = speakingMs), clock()) } }
        return Xp.forReview(count)
    }

    /** Closed before the end: it counts for as many sentences as were said. */
    suspend fun leaveReviews(p: Profile, sitting: Long, speakingMs: Long) = together {
        dao.session(sitting)?.takeIf { it.endedAt == 0L && it.profileId == p.id }?.let { endReviews(it.copy(speakingMs = maxOf(it.speakingMs, speakingMs)), clock()) }
    }

    /** @param at when the last sentence was said; for a sitting that was cut off nobody knows, and it counts for the day on which it began */
    private suspend fun endReviews(row: SessionRow, at: Long = row.startedAt) {
        if (row.turns == 0) {
            dao.deleteSession(row.id)
            return
        }
        val xp = Xp.forReview(row.turns)
        dao.addToDay(row.profileId, Streak.today(at, zone), xp, row.speakingMs, 0, 0)
        dao.update(row.copy(endedAt = at, xp = xp))
        dao.profileNow(row.profileId)?.let { award(it) }
    }

    // -- progress --------------------------------------------------------------------------------

    /** The last seven days, today with them. @param before how many sentences there were in the seven days before them */
    class Week(
        val review: WeekReview, val sentences: Int, val before: Int, /** The sentence that came out best, and its mark. */ val best: Pair<String, Int>?,
        /** Sentences of the review that were still there. */
        val remembered: List<CameBack> = emptyList(),
        /** What comes back next. */
        val coming: Coming? = null,
        /** The lesson that would help most now, and something that was really said and shows why. */
        val lesson: Pair<Skill, String?>? = null,
    )

    /** The first moment of the day [ago] days before today, where the learner is. */
    private fun dayStart(ago: Long): Long = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate().minusDays(ago).atStartOfDay(zone).toInstant().toEpochMilli()

    suspend fun week(p: Profile): Week = withContext(Dispatchers.Default) {
        val now = clock()
        val evidence = dao.evidenceSince(p.id, dayStart(34)).map { Evidence(it.skillId, it.outcome, it.weight, it.setting, it.atMillis, it.said, it.better, it.sentence) }
        val turns = dao.turnsSince(p.id, dayStart(6))
        val best = turns.mapNotNull { t -> (t.speech() as? SpeechAssessment.Assessed)?.takeIf { it.words.size >= 6 && it.scores.overall >= 80 && t.grammar()?.isCorrect != false }?.let { t.text to it.scores.overall } }.maxByOrNull { it.second }
        val review = WeekReview.of(evidence, now, zone)
        val coming = Coming.of(dao.coming(p.id, now).map { Streak.today(it.due, zone) to (if (it.kind == ReviewKind.USE) it.text else inPortuguese(it.text) ?: it.said ?: it.text) })
        // What came back twice is told with its own button; otherwise the lesson that is suggested for today.
        val next = needs(p).firstOrNull()?.skill?.takeIf { review.again.isEmpty() }?.let { s -> s to dao.slips(p.id, s.id, 1).firstOrNull()?.let { e -> if (e.better != null && s.area == SkillArea.GRAMMAR) "“${e.said}” → “${e.better}”" else e.sentence?.let { "“${e.said}”, em “$it”" } ?: "“${e.said}”" } }
        Week(review, turns.size, dao.turnsSince(p.id, dayStart(13)).size - turns.size, best, CameBack.best(dao.reviewsSince(p.id, dayStart(6)).flatMap { it.cameBack() }), coming, next)
    }

    private fun inPortuguese(english: String): String? = knowledge.sentences.sentences.firstOrNull { it.english == english }?.portuguese

    /** The clearest thing that went wrong in one call, for a short practice right after it; null when nothing did, or nothing is sure. */
    suspend fun worthPractising(p: Profile, session: Long): Pair<Skill, String>? = withContext(Dispatchers.Default) {
        dao.evidenceOf(session).filter { it.profileId == p.id && it.outcome < 0.5 && it.weight >= 0.5 && it.said != null }.mapNotNull { e -> Skills[e.skillId]?.let { it to e } }
            .maxByOrNull { (s, e) -> e.weight * s.impact }?.let { (s, e) -> s to (if (e.better != null && s.area == SkillArea.GRAMMAR) "“${e.said}” → “${e.better}”" else e.sentence?.let { "“${e.said!!.lowercase()}” escapou em “$it”" } ?: "“${e.said!!.lowercase()}” escapou") }
    }

    suspend fun stats(p: Profile): PlayerStats {
        val days = dao.daysNow(p.id)
        val groups = dao.groupCalls(p.id)
        val people = (dao.peopleMet(p.id) + groups.flatMap { it.scenario()?.others.orEmpty() }).toSet()
        val practised = days.filter { it.xp > 0 }.map { it.epochDay }
        return PlayerStats(
            xp = days.sumOf { it.xp }, streak = Streak.current(practised, today()), bestStreak = Streak.best(practised), speakingSeconds = (days.sumOf { it.speakingMs } / 1000).toInt(), calls = days.sumOf { it.calls },
            lessons = days.sumOf { it.lessons }, accentsMet = people.map { People[it].accent }.toSet(), peopleMet = people,
            skillsMastered = model(p).all().count { it.mastered }, perfectSentences = dao.allTurns(p.id).count { t -> (t.speech() as? SpeechAssessment.Assessed)?.let { it.scores.overall >= 90 && it.words.size >= 4 } == true },
            advancedSentences = dao.advancedSentences(p.id), groups = groups.size,
        )
    }

    private suspend fun award(p: Profile): List<Badge> {
        val have = dao.badgeIds(p.id).toSet()
        val s = stats(p)
        val new = Badges.all.filter { it.id !in have && it.earned(s) }
        dao.insertBadges(new.map { BadgeRow(p.id, it.id, clock()) })
        return new
    }

    // -- scenes from the learner's words ---------------------------------------------------------

    suspend fun saveScene(p: Profile, s: Situation) = dao.upsert(SceneRow(s.id, p.id, json.encodeToString(Situation.serializer(), s), clock()))
    fun scene(r: SceneRow): Situation = json.decodeFromString(Situation.serializer(), r.situationJson)

    companion object {
        private const val KEEP_RECORDINGS = 30 * 86_400_000L

        /** After two months nobody asks "is that still right for you?" any more. */
        private const val AGREEMENTS_HOLD = 60 * 86_400_000L
        /** After this nobody on a call that was cut off is still waiting. */
        private const val A_DAY = 86_400_000L
        val json = Json { ignoreUnknownKeys = true }

        fun TurnRow.speech(): SpeechAssessment? = assessmentJson?.let { runCatching { json.decodeFromString(SpeechAssessment.serializer(), it) }.getOrNull() }
        fun TurnRow.grammar(): GrammarResult? = grammarJson?.let { runCatching { json.decodeFromString(GrammarResult.serializer(), it) }.getOrNull() }
        fun SessionRow.notes(): CallNotes = notesJson?.let { runCatching { json.decodeFromString(CallNotes.serializer(), it) }.getOrNull() } ?: CallNotes()
        fun SessionRow.scenario(): Scenario? = scenarioJson?.let { runCatching { json.decodeFromString(Scenario.serializer(), it) }.getOrNull() }
        private val cameBack = ListSerializer(CameBack.serializer())

        /** What was said in a sitting of reviews; empty for those of older versions. */
        fun SessionRow.cameBack(): List<CameBack> = notesJson?.takeIf { kind == SessionKind.REVIEW }?.let { runCatching { json.decodeFromString(cameBack, it) }.getOrNull() }.orEmpty()
        fun skill(id: String): Skill? = Skills[id]
        val profiles = ListSerializer(Profile.serializer())
    }
}

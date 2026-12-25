package app.lingo.speak.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import app.lingo.core.learning.Setting
import app.lingo.core.speech.AccentTarget
import app.lingo.core.speech.Strictness
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** One learner on this phone. Nothing here ever leaves the device. */
@Serializable
@Entity(tableName = "profile")
data class Profile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val isChild: Boolean,
    /** Index into the palette of profile pictures. */
    val picture: Int = 0,
    /** 1.0 (A1) .. 5.9 (C1), an estimate of the app. */
    val level: Double = 1.0,
    val levelSamples: Int = 0,
    val strictness: Strictness = Strictness.NORMAL,
    val accent: AccentTarget = AccentTarget.ANY,
    val minutesPerDay: Int = 10,
    /** Favourite [app.lingo.core.scenario.Domain] ids, comma separated. */
    val domains: String = "",
    val captions: Boolean = true,
    val selfCamera: Boolean = false,
    /** Playback speed of the other person, 0.7..1.0. */
    val voiceSpeed: Float = 1f,
    val createdAt: Long,
)

enum class SessionKind { CALL, LESSON, REVIEW }

@Serializable
@Entity(
    tableName = "session", indices = [Index("profileId", "startedAt")],
    foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
)
data class SessionRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val kind: SessionKind,
    val title: String,
    val personId: String? = null,
    val situationId: String? = null,
    val scenarioJson: String? = null,
    val moduleId: String? = null,
    val strictness: Strictness,
    val startedAt: Long,
    /** 0 while unfinished: the app can pick up a report after being closed. */
    val endedAt: Long = 0,
    val speakingMs: Long = 0,
    val turns: Int = 0,
    val overall: Int? = null,
    val pronunciation: Int? = null,
    val fluency: Int? = null,
    val melody: Int? = null,
    val grammar: Int? = null,
    val wordsPerMinute: Int? = null,
    val xp: Int = 0,
    /** Praise, better ways to say it and suggested modules, see [CallNotes]. */
    val notesJson: String? = null,
)

@Serializable
@Entity(
    tableName = "turn", indices = [Index("sessionId", "position")],
    foreignKeys = [ForeignKey(SessionRow::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
)
data class TurnRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val position: Int,
    val byLearner: Boolean,
    val text: String,
    /** File name inside files/recordings; null when deleted or never kept. */
    val audio: String? = null,
    val audioMs: Long = 0,
    val assessmentJson: String? = null,
    val grammarJson: String? = null,
    /** How sure the ears were of the words, 0..1; null for what was typed and for older calls. */
    val sure: Double? = null,
    /** What the ears had understood, when the learner put it right. */
    val heard: String? = null,
)

@Serializable
@Entity(
    tableName = "evidence", indices = [Index("profileId", "skillId", "atMillis"), Index("sessionId")],
    foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)],
)
data class EvidenceRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val sessionId: Long?,
    val skillId: String,
    val outcome: Double,
    val weight: Double,
    val setting: Setting,
    val atMillis: Long,
    val said: String?,
    val better: String?,
    /** The sentence it happened in, as it should be said; null when nobody knows whether it is right. */
    val sentence: String? = null,
)

@Serializable
@Entity(tableName = "skill", primaryKeys = ["profileId", "skillId"], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class SkillRow(val profileId: Long, val skillId: String, val good: Double, val bad: Double, val lastMillis: Long, val seen: Int, val slips: Int)

@Serializable
@Entity(tableName = "module", indices = [Index("profileId", "createdAt")], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class ModuleRow(
    @PrimaryKey val id: String,
    val profileId: Long,
    val skillId: String,
    val json: String,
    val createdAt: Long,
    val nextStep: Int = 0,
    val doneAt: Long = 0,
    val score: Int? = null,
)

/** USE is a word that has to be used in a new sentence each time; it never comes back alone. SENTENCE is one that a lesson promised to bring back, and FIX one that was said wrong. */
enum class ReviewKind { USE, SENTENCE, FIX }

/** Something worth saying again on the right day. */
@Serializable
@Entity(tableName = "review", indices = [Index("profileId", "due"), Index("profileId", "text", unique = true)], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class ReviewRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val kind: ReviewKind,
    /** What has to be said. */
    val text: String,
    /** What was said instead, for [ReviewKind.FIX]. */
    val said: String? = null,
    val note: String? = null,
    val skillId: String? = null,
    val stability: Double = 0.0,
    val difficulty: Double = 0.0,
    val last: Long = 0,
    val due: Long,
    val reviews: Int = 0,
    val lapses: Int = 0,
)

@Serializable
@Entity(tableName = "day", primaryKeys = ["profileId", "epochDay"], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class DayRow(val profileId: Long, val epochDay: Long, val xp: Int = 0, val speakingMs: Long = 0, val calls: Int = 0, val lessons: Int = 0)

/** What the people of the app remember about the learner. */
@Serializable
@Entity(tableName = "fact", indices = [Index("profileId", "atMillis")], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class FactRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val profileId: Long, /** Who heard it; several, joined by [AND], when it was said in a group. */ val personId: String, val text: String, val atMillis: Long) {
    val heardBy: List<String> get() = personId.split(AND)

    companion object {
        const val AND = "+"
    }
}

@Serializable
@Entity(tableName = "badge", primaryKeys = ["profileId", "badgeId"], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class BadgeRow(val profileId: Long, val badgeId: String, val atMillis: Long)

/** Sentences already practised, so new ones come first. */
@Serializable
@Entity(tableName = "seen", primaryKeys = ["profileId", "sentenceId"], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class SeenRow(val profileId: Long, val sentenceId: Int)

/** Scenes invented from the learner's own words. */
@Serializable
@Entity(tableName = "scene", indices = [Index("profileId", "createdAt")], foreignKeys = [ForeignKey(Profile::class, ["id"], ["profileId"], onDelete = ForeignKey.CASCADE)])
data class SceneRow(@PrimaryKey val id: String, val profileId: Long, val situationJson: String, val createdAt: Long)

data class SkillCount(val skillId: String, val n: Int)
data class Totals(val speakingMs: Long, val xp: Int, val calls: Int, val lessons: Int)

@Dao
interface LingoDao {
    @Query("SELECT * FROM profile ORDER BY createdAt") fun profiles(): Flow<List<Profile>>
    @Query("SELECT * FROM profile WHERE id = :id") fun profile(id: Long): Flow<Profile?>
    @Query("SELECT * FROM profile WHERE id = :id") suspend fun profileNow(id: Long): Profile?
    @Insert suspend fun insert(p: Profile): Long
    @Update suspend fun update(p: Profile)
    @Query("DELETE FROM profile WHERE id = :id") suspend fun deleteProfile(id: Long)

    @Insert suspend fun insert(s: SessionRow): Long
    @Update suspend fun update(s: SessionRow)
    @Query("SELECT * FROM session WHERE id = :id") suspend fun session(id: Long): SessionRow?
    @Query("SELECT * FROM session WHERE id = :id") fun watchSession(id: Long): Flow<SessionRow?>
    @Query("SELECT * FROM session WHERE id = :id") fun sessionFlow(id: Long): Flow<SessionRow?>
    @Query("DELETE FROM session WHERE id = :id") suspend fun deleteSession(id: Long): Int
    @Query("SELECT * FROM session WHERE profileId = :p AND kind = 'CALL' AND endedAt = 0 ORDER BY startedAt DESC") suspend fun unfinishedCalls(p: Long): List<SessionRow>
    @Query("SELECT * FROM session WHERE profileId = :p AND endedAt > 0 ORDER BY startedAt DESC LIMIT :n") fun sessions(p: Long, n: Int): Flow<List<SessionRow>>
    @Query("SELECT * FROM session WHERE profileId = :p AND kind = 'CALL' ORDER BY startedAt DESC LIMIT :n") suspend fun recentCalls(p: Long, n: Int): List<SessionRow>
    @Query("SELECT DISTINCT personId FROM session WHERE profileId = :p AND kind = 'CALL' AND endedAt > 0 AND personId IS NOT NULL") suspend fun peopleMet(p: Long): List<String>
    @Query("""SELECT * FROM session WHERE profileId = :p AND kind = 'CALL' AND endedAt > 0 AND (situationId LIKE 'group-%' OR scenarioJson LIKE '%"others":[%')""") suspend fun groupCalls(p: Long): List<SessionRow>
    @Query("SELECT COUNT(*) FROM session WHERE profileId = :p AND kind = 'LESSON' AND moduleId LIKE :skill || '-%' AND endedAt > 0") suspend fun lessonsDone(p: Long, skill: String): Int

    @Insert suspend fun insert(t: TurnRow): Long
    @Update suspend fun update(t: TurnRow)
    @Query("SELECT * FROM turn WHERE sessionId = :s ORDER BY position") suspend fun turns(s: Long): List<TurnRow>
    @Query("SELECT * FROM turn WHERE sessionId = :s ORDER BY position") fun turnsFlow(s: Long): Flow<List<TurnRow>>
    @Query("SELECT COUNT(*) FROM turn WHERE sessionId = :s AND position = :position") suspend fun turnsAt(s: Long, position: Int): Int
    @Query("SELECT * FROM session WHERE profileId = :p AND kind = 'LESSON' AND moduleId = :module AND startedAt = :startedAt AND endedAt > 0 LIMIT 1") suspend fun lessonRun(p: Long, module: String, startedAt: Long): SessionRow?

    /** Lessons and reviews that somebody is in the middle of, or was when the app was closed, see [LessonDraft]. */
    @Query("SELECT * FROM session WHERE kind != 'CALL' AND endedAt = 0") suspend fun openSittings(): List<SessionRow>
    @Query("SELECT audio FROM turn WHERE audio IS NOT NULL") suspend fun allRecordings(): List<String>
    @Query("SELECT t.audio FROM turn t JOIN session s ON t.sessionId = s.id WHERE s.profileId = :p AND s.endedAt > 0 AND t.audio IS NOT NULL") suspend fun recordingsOf(p: Long): List<String>
    @Query("UPDATE turn SET audio = NULL WHERE sessionId IN (SELECT id FROM session WHERE profileId = :p AND endedAt > 0)") suspend fun forgetAllRecordingsOf(p: Long)
    @Query("UPDATE turn SET audio = NULL WHERE sessionId IN (SELECT id FROM session WHERE startedAt < :before)") suspend fun forgetRecordings(before: Long)
    @Query("UPDATE turn SET audio = NULL WHERE sessionId = :s") suspend fun forgetRecordingsOf(s: Long)

    @Insert suspend fun insertEvidence(e: List<EvidenceRow>)
    @Query("SELECT * FROM evidence WHERE profileId = :p AND skillId = :skill AND outcome < 0.5 AND said IS NOT NULL ORDER BY atMillis DESC LIMIT :n") suspend fun slips(p: Long, skill: String, n: Int): List<EvidenceRow>
    @Query("SELECT DISTINCT s.situationId FROM evidence e JOIN session s ON e.sessionId = s.id WHERE e.profileId = :p AND e.skillId = :skill AND e.outcome < 0.5 AND s.situationId IS NOT NULL AND e.atMillis >= :since") suspend fun scenesOfSlips(p: Long, skill: String, since: Long): List<String>
    @Query("SELECT * FROM evidence WHERE sessionId = :s") suspend fun evidenceOf(s: Long): List<EvidenceRow>
    @Query("SELECT * FROM evidence WHERE profileId = :p AND atMillis >= :since") suspend fun evidenceSince(p: Long, since: Long): List<EvidenceRow>
    @Query("SELECT t.* FROM turn t JOIN session s ON t.sessionId = s.id WHERE s.profileId = :p AND s.startedAt >= :since AND t.byLearner = 1") suspend fun turnsSince(p: Long, since: Long): List<TurnRow>
    @Query("SELECT t.* FROM turn t JOIN session s ON t.sessionId = s.id WHERE s.profileId = :p AND s.endedAt > 0 AND t.byLearner = 1 AND t.assessmentJson IS NOT NULL ORDER BY s.startedAt DESC, t.position DESC LIMIT :n") suspend fun lastJudged(p: Long, n: Int): List<TurnRow>
    @Query("DELETE FROM evidence WHERE sessionId = :s") suspend fun deleteEvidenceOf(s: Long)
    @Query("DELETE FROM skill WHERE profileId = :p") suspend fun deleteSkills(p: Long)
    @Query("SELECT * FROM evidence WHERE profileId = :p AND skillId = :skill ORDER BY atMillis DESC LIMIT 60") fun evidence(p: Long, skill: String): Flow<List<EvidenceRow>>

    @Query("SELECT * FROM skill WHERE profileId = :p") suspend fun skills(p: Long): List<SkillRow>
    @Query("SELECT * FROM skill WHERE profileId = :p") fun skillsFlow(p: Long): Flow<List<SkillRow>>
    @Upsert suspend fun upsertSkills(s: List<SkillRow>)

    @Upsert suspend fun upsert(m: ModuleRow)
    @Query("SELECT * FROM module WHERE id = :id") suspend fun module(id: String): ModuleRow?
    @Query("SELECT * FROM module WHERE profileId = :p AND doneAt = 0 ORDER BY createdAt DESC") fun openModules(p: Long): Flow<List<ModuleRow>>
    @Query("SELECT * FROM module WHERE profileId = :p AND doneAt = 0") suspend fun openModulesNow(p: Long): List<ModuleRow>
    @Query("DELETE FROM module WHERE id = :id") suspend fun deleteModule(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertReviews(r: List<ReviewRow>)

    /** What was to come back later than [by] comes back then. */
    @Query("UPDATE review SET due = :by WHERE profileId = :p AND text = :text COLLATE NOCASE AND due > :by") suspend fun sooner(p: Long, text: String, by: Long)
    @Update suspend fun update(r: ReviewRow)
    @Query("SELECT * FROM review WHERE profileId = :p AND due <= :now ORDER BY due LIMIT :n") suspend fun due(p: Long, now: Long, n: Int): List<ReviewRow>
    @Query("SELECT COUNT(*) FROM review WHERE profileId = :p AND due <= :now") fun dueCount(p: Long, now: Long): Flow<Int>
    @Query("SELECT * FROM review WHERE profileId = :p AND due > :now ORDER BY due LIMIT 60") suspend fun coming(p: Long, now: Long): List<ReviewRow>
    @Query("SELECT * FROM session WHERE profileId = :p AND kind = 'REVIEW' AND startedAt >= :since AND notesJson IS NOT NULL") suspend fun reviewsSince(p: Long, since: Long): List<SessionRow>
    @Query("SELECT COUNT(*) FROM review WHERE profileId = :p") fun reviewCount(p: Long): Flow<Int>
    @Query("DELETE FROM review WHERE id = :id") suspend fun deleteReview(id: Long)

    @Query("SELECT * FROM day WHERE profileId = :p ORDER BY epochDay") fun days(p: Long): Flow<List<DayRow>>
    @Query("SELECT * FROM day WHERE profileId = :p ORDER BY epochDay") suspend fun daysNow(p: Long): List<DayRow>
    @Query("SELECT * FROM day WHERE profileId = :p AND epochDay = :d") suspend fun day(p: Long, d: Long): DayRow?
    @Upsert suspend fun upsert(d: DayRow)

    @Insert suspend fun insertFacts(f: List<FactRow>)
    @Query("SELECT * FROM fact WHERE profileId = :p ORDER BY atMillis DESC LIMIT :n") suspend fun facts(p: Long, n: Int): List<FactRow>
    @Query("SELECT * FROM fact WHERE profileId = :p ORDER BY atMillis DESC") fun factsFlow(p: Long): Flow<List<FactRow>>
    @Query("DELETE FROM fact WHERE id = :id") suspend fun deleteFact(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertBadges(b: List<BadgeRow>)
    @Query("SELECT * FROM badge WHERE profileId = :p ORDER BY atMillis DESC") fun badges(p: Long): Flow<List<BadgeRow>>
    @Query("SELECT badgeId FROM badge WHERE profileId = :p") suspend fun badgeIds(p: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertSeen(s: List<SeenRow>)
    @Query("SELECT sentenceId FROM seen WHERE profileId = :p") suspend fun seen(p: Long): List<Int>

    @Upsert suspend fun upsert(s: SceneRow)
    @Query("SELECT * FROM scene WHERE profileId = :p ORDER BY createdAt DESC") fun scenes(p: Long): Flow<List<SceneRow>>
    @Query("DELETE FROM scene WHERE id = :id") suspend fun deleteScene(id: String)

    @Query("SELECT COUNT(*) FROM turn t JOIN session s ON t.sessionId = s.id WHERE s.profileId = :p AND t.byLearner = 1 AND t.assessmentJson IS NOT NULL AND s.strictness = 'ADVANCED'") suspend fun advancedSentences(p: Long): Int

    // Backup reads and writes whole tables.
    @Query("SELECT * FROM session WHERE profileId = :p") suspend fun allSessions(p: Long): List<SessionRow>
    @Query("SELECT t.* FROM turn t JOIN session s ON t.sessionId = s.id WHERE s.profileId = :p") suspend fun allTurns(p: Long): List<TurnRow>
    @Query("SELECT * FROM evidence WHERE profileId = :p") suspend fun allEvidence(p: Long): List<EvidenceRow>
    @Query("SELECT * FROM module WHERE profileId = :p") suspend fun allModules(p: Long): List<ModuleRow>
    @Query("SELECT * FROM review WHERE profileId = :p") suspend fun allReviews(p: Long): List<ReviewRow>
    @Query("SELECT * FROM fact WHERE profileId = :p") suspend fun allFacts(p: Long): List<FactRow>
    @Query("SELECT * FROM badge WHERE profileId = :p") suspend fun allBadges(p: Long): List<BadgeRow>
    @Query("SELECT * FROM scene WHERE profileId = :p") suspend fun allScenes(p: Long): List<SceneRow>

    @Transaction
    suspend fun addToDay(p: Long, d: Long, xp: Int, speakingMs: Long, calls: Int, lessons: Int) {
        val old = day(p, d) ?: DayRow(p, d)
        upsert(old.copy(xp = old.xp + xp, speakingMs = old.speakingMs + speakingMs, calls = old.calls + calls, lessons = old.lessons + lessons))
    }
}

@Database(
    entities = [
        Profile::class, SessionRow::class, TurnRow::class, EvidenceRow::class, SkillRow::class, ModuleRow::class, ReviewRow::class, DayRow::class, FactRow::class,
        BadgeRow::class, SeenRow::class, SceneRow::class,
    ],
    version = 2, exportSchema = true,
    // Only new columns, empty at first: nothing that was there changes.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class LingoDb : RoomDatabase() {
    abstract fun dao(): LingoDao

    companion object {
        fun open(context: Context): LingoDb = Room.databaseBuilder(context, LingoDb::class.java, "lingo.db").build()
    }
}

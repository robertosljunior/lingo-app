package app.lingo.speak.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * One learner in one file, to change phones or just to sleep well. Recordings stay out: they are
 * large and they are a voice. The file goes wherever the owner chooses, nowhere else.
 */
class Backup(private val dao: LingoDao) {
    @Serializable
    private class Content(
        val format: Int, val profile: Profile, val sessions: List<SessionRow>, val turns: List<TurnRow>, val evidence: List<EvidenceRow>, val skills: List<SkillRow>, val modules: List<ModuleRow>,
        val reviews: List<ReviewRow>, val days: List<DayRow>, val facts: List<FactRow>, val badges: List<BadgeRow>, val seen: List<Int>, val scenes: List<SceneRow>,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun save(p: Profile): ByteArray {
        val c = Content(
            FORMAT, p, dao.allSessions(p.id).filter { it.endedAt > 0 }, dao.allTurns(p.id).map { it.copy(audio = null) }, dao.allEvidence(p.id), dao.skills(p.id), dao.allModules(p.id), dao.allReviews(p.id),
            dao.daysNow(p.id), dao.allFacts(p.id), dao.allBadges(p.id), dao.seen(p.id), dao.allScenes(p.id),
        )
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.encodeToString(Content.serializer(), c).encodeToByteArray()) }
        return out.toByteArray()
    }

    /** Always adds a new profile, so restoring never overwrites anybody. Returns its id. */
    suspend fun restore(bytes: ByteArray): Long {
        val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
        val c = json.decodeFromString(Content.serializer(), text)
        require(c.format <= FORMAT) { "made by a newer version" }
        val id = dao.insert(c.profile.copy(id = 0))
        // Lessons are named by skill and time; the same file may be restored twice on one phone.
        val lessons = c.modules.associate { it.id to if (dao.module(it.id) == null) it.id else "${it.id}-$id" }
        c.modules.forEach { dao.upsert(it.copy(id = lessons.getValue(it.id), profileId = id)) }
        val sessions = c.sessions.associate { s -> s.id to dao.insert(s.copy(id = 0, profileId = id, moduleId = s.moduleId?.let { lessons[it] ?: it })) }
        c.turns.forEach { t -> sessions[t.sessionId]?.let { dao.insert(t.copy(id = 0, sessionId = it)) } }
        dao.insertEvidence(c.evidence.map { it.copy(id = 0, profileId = id, sessionId = it.sessionId?.let(sessions::get)) })
        dao.upsertSkills(c.skills.map { it.copy(profileId = id) })
        dao.insertReviews(c.reviews.map { it.copy(id = 0, profileId = id) })
        c.days.forEach { dao.upsert(it.copy(profileId = id)) }
        dao.insertFacts(c.facts.map { it.copy(id = 0, profileId = id) })
        dao.insertBadges(c.badges.map { it.copy(profileId = id) })
        dao.insertSeen(c.seen.map { SeenRow(id, it) })
        c.scenes.forEach { dao.upsert(it.copy(id = "${it.id}-$id", profileId = id)) }
        return id
    }

    private companion object {
        const val FORMAT = 1
    }
}

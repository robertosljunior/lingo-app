package app.lingo.speak.data

import app.lingo.core.learning.LearningModule
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.Situation
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * One learner in one file, to change phones or just to sleep well. Recordings stay out: they are
 * large and they are a voice. The file goes wherever the owner chooses, nowhere else.
 *
 * @param together runs everything inside or nothing at all: half a profile is worse than none
 */
class Backup(private val dao: LingoDao, private val together: suspend (suspend () -> Unit) -> Unit) {
    @Serializable
    private class Content(
        val format: Int, val profile: Profile, val sessions: List<SessionRow>, val turns: List<TurnRow>, val evidence: List<EvidenceRow>, val skills: List<SkillRow>, val modules: List<ModuleRow>,
        val reviews: List<ReviewRow>, val days: List<DayRow>, val facts: List<FactRow>, val badges: List<BadgeRow>, val seen: List<Int>, val scenes: List<SceneRow>,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun save(p: Profile): ByteArray {
        lateinit var c: Content
        // One moment for all the tables: a call that ends meanwhile is in the copy completely, or not at all.
        together {
            val sessions = dao.allSessions(p.id).filter { it.endedAt > 0 }
            val kept = sessions.map { it.id }.toSet()
            c = Content(
                FORMAT, dao.profileNow(p.id) ?: p, sessions, dao.allTurns(p.id).filter { it.sessionId in kept }.map { it.copy(audio = null) }, dao.allEvidence(p.id), dao.skills(p.id), dao.allModules(p.id), dao.allReviews(p.id),
                dao.daysNow(p.id), dao.allFacts(p.id), dao.allBadges(p.id), dao.seen(p.id), dao.allScenes(p.id),
            )
        }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.encodeToString(Content.serializer(), c).encodeToByteArray()) }
        return out.toByteArray()
    }

    /** Always adds a new profile, so restoring never overwrites anybody. Returns its id. */
    suspend fun restore(bytes: ByteArray): Long {
        val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
        val c = json.decodeFromString(Content.serializer(), text)
        require(c.format <= FORMAT) { "made by a newer version" }
        var id = 0L
        together { id = write(c) }
        return id
    }

    /**
     * Lessons and scenes have names, and the same file may be restored twice on one phone, or next to the learner it
     * came from. So they get new names, also where they are written inside other things: in the lesson itself, in the
     * report that made it, in the calls of a scene.
     */
    private suspend fun write(c: Content): Long {
        val id = dao.insert(c.profile.copy(id = 0))
        val lessons = c.modules.associate { it.id to if (dao.module(it.id) == null) it.id else "${it.id}-$id" }
        val scenes = c.scenes.associate { it.id to "${it.id}-$id" }
        c.modules.forEach { m ->
            val name = lessons.getValue(m.id)
            dao.upsert(m.copy(id = name, profileId = id, json = m.json.rewrite(LearningModule.serializer()) { it.copy(id = name) }))
        }
        c.scenes.forEach { s ->
            val name = scenes.getValue(s.id)
            dao.upsert(s.copy(id = name, profileId = id, situationJson = s.situationJson.rewrite(Situation.serializer()) { it.copy(id = name) }))
        }
        val sessions = c.sessions.associate { s ->
            s.id to dao.insert(
                s.copy(
                    id = 0, profileId = id, moduleId = s.moduleId?.let { lessons[it] ?: it }, situationId = s.situationId?.let { scenes[it] ?: it },
                    scenarioJson = s.scenarioJson?.rewrite(Scenario.serializer()) { x -> scenes[x.situation.id]?.let { x.copy(situation = x.situation.copy(id = it)) } ?: x },
                    notesJson = s.notesJson?.rewrite(CallNotes.serializer()) { n -> n.copy(newModules = n.newModules.map { lessons[it] ?: it }) },
                ),
            )
        }
        c.turns.forEach { t -> sessions[t.sessionId]?.let { dao.insert(t.copy(id = 0, sessionId = it)) } }
        dao.insertEvidence(c.evidence.map { it.copy(id = 0, profileId = id, sessionId = it.sessionId?.let(sessions::get)) })
        dao.upsertSkills(c.skills.map { it.copy(profileId = id) })
        dao.insertReviews(c.reviews.map { it.copy(id = 0, profileId = id) })
        c.days.forEach { dao.upsert(it.copy(profileId = id)) }
        dao.insertFacts(c.facts.map { it.copy(id = 0, profileId = id) })
        dao.insertBadges(c.badges.map { it.copy(profileId = id) })
        dao.insertSeen(c.seen.map { SeenRow(id, it) })
        return id
    }

    /** What cannot be read stays as it was: the rest of the copy is still worth having. */
    private fun <T> String.rewrite(serializer: KSerializer<T>, change: (T) -> T): String =
        runCatching { json.encodeToString(serializer, change(json.decodeFromString(serializer, this))) }.getOrDefault(this)

    private companion object {
        const val FORMAT = 1
    }
}

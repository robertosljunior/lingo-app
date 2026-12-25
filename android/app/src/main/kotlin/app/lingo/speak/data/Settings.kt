package app.lingo.speak.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lingo.core.scenario.Noise
import app.lingo.core.speech.SideBySide
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** How much longer people wait for somebody who asked for time. */
private const val MORE_TIME = 1.6

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** AFTER trains the ear first: the words come when the other person has finished. */
enum class CaptionMode(val title: String) { LIVE("Na hora"), AFTER("Depois de ouvir"), OFF("Sem legenda") }

/** Choices of the phone itself, shared by every profile. */
class Settings(private val context: Context) {
    private val Context.store by preferencesDataStore("lingo")

    val currentProfile: Flow<Long> = read(PROFILE, 0L)
    val theme: Flow<ThemeChoice> = context.store.data.map { p -> ThemeChoice.entries.firstOrNull { it.name == p[THEME] } ?: ThemeChoice.SYSTEM }.distinctUntilChanged()
    /** Whether the recordings of a learner stay after they were judged. Before anybody was asked, the choice of older versions, made for everybody, holds. */
    fun keepRecordings(profile: Long): Flow<Boolean> = context.store.data.map { it[keepKey(profile)]?.let { v -> v == "on" } ?: it[KEEP_AUDIO] ?: true }.distinctUntilChanged()

    /** This learner has said whether recordings stay. */
    fun askedToKeep(profile: Long): Flow<Boolean> = context.store.data.map { it[keepKey(profile)] != null }.distinctUntilChanged()
    suspend fun setKeepRecordings(profile: Long, on: Boolean) = write(keepKey(profile), if (on) "on" else "off")
    private fun keepKey(profile: Long) = stringPreferencesKey("keep-$profile")

    /** Reviews made by the versions that corrected only half of a sentence were read again, once for each learner. */
    suspend fun oldFixesRead(profile: Long): Boolean = context.store.data.first()[stringPreferencesKey("fixes-$profile")] != null
    suspend fun setOldFixesRead(profile: Long) = write(stringPreferencesKey("fixes-$profile"), "read")
    /** Which news this learner has seen, as the number in [app.lingo.speak.ui.NEWS]. */
    fun news(profile: Long): Flow<Int> = read(stringPreferencesKey("news-$profile"), "0").map { it.toIntOrNull() ?: 0 }
    suspend fun setNews(profile: Long, number: Int) = write(stringPreferencesKey("news-$profile"), "$number")
    /** Large downloads wait for Wi-Fi unless the owner says otherwise. */
    val mobileData: Flow<Boolean> = read(MOBILE_DATA, false)
    /** Which conversation model is used: "full", "light" or "none". */
    val mind: Flow<String> = read(MIND, "")

    /** How loud places are for this learner; null lets the app follow their level. */
    fun noise(profile: Long): Flow<Noise?> = context.store.data.map { p -> Noise.entries.firstOrNull { it.name == p[noiseKey(profile)] } }.distinctUntilChanged()
    suspend fun setNoise(profile: Long, n: Noise) = write(noiseKey(profile), n.name)
    /** When a learner wants to read what is said on a call; null while they have not chosen. */
    fun captions(profile: Long): Flow<CaptionMode?> = context.store.data.map { p -> CaptionMode.entries.firstOrNull { it.name == p[stringPreferencesKey("captions-$profile")] } }.distinctUntilChanged()
    suspend fun setCaptions(profile: Long, m: CaptionMode) = write(stringPreferencesKey("captions-$profile"), m.name)

    /** The lesson that this learner left in the middle last, and when. */
    fun left(profile: Long): Flow<Pair<String, Long>?> = context.store.data.map { p -> p[stringPreferencesKey("left-$profile")]?.split(' ')?.takeIf { it.size == 2 }?.let { (id, at) -> at.toLongOrNull()?.let { id to it } } }.distinctUntilChanged()
    suspend fun setLeft(profile: Long, lesson: String, at: Long) = write(stringPreferencesKey("left-$profile"), "$lesson $at")

    /** Whether lessons also write what melts together: "did you" as "didja". */
    fun melted(profile: Long): Flow<Boolean> = context.store.data.map { it[meltedKey(profile)] != "off" }.distinctUntilChanged()
    suspend fun setMelted(profile: Long, on: Boolean) = write(meltedKey(profile), if (on) "on" else "off")
    private fun meltedKey(profile: Long) = stringPreferencesKey("melted-$profile")

    /** Whether this learner sees marks as numbers. Whoever looks after a child may prefer words. */
    fun numbers(profile: Long): Flow<Boolean> = context.store.data.map { it[stringPreferencesKey("numbers-$profile")] != "off" }.distinctUntilChanged()
    suspend fun setNumbers(profile: Long, on: Boolean) = write(stringPreferencesKey("numbers-$profile"), if (on) "on" else "off")

    /** Whether others stop talking when this learner starts to, which only works with headphones. */
    fun speakingUp(profile: Long): Flow<Boolean> = context.store.data.map { it[stringPreferencesKey("up-$profile")] == "on" }.distinctUntilChanged()
    suspend fun setSpeakingUp(profile: Long, on: Boolean) = write(stringPreferencesKey("up-$profile"), if (on) "on" else "off")

    /** Whether people speak with the voices that are still being tried, once they are on the phone. */
    val newVoices: Flow<Boolean> = context.store.data.map { it[booleanPreferencesKey("new-voices")] == true }.distinctUntilChanged()
    suspend fun setNewVoices(on: Boolean) = write(booleanPreferencesKey("new-voices"), on)

    /** Whether the experiment speaks to this learner. Off until they turn it on, and never taken over from another profile. */
    fun qwen(profile: Long): Flow<Boolean> = context.store.data.map { it[qwenKey(profile)] == "on" }.distinctUntilChanged()
    suspend fun setQwen(profile: Long, on: Boolean) = write(qwenKey(profile), if (on) "on" else "off")
    private fun qwenKey(profile: Long) = stringPreferencesKey("$QWEN$profile")

    /** Everybody who has turned it on. */
    val qwenFor: Flow<Set<Long>> = context.store.data.map { p -> p.asMap().entries.filter { (k, v) -> k.name.startsWith(QWEN) && v == "on" }.mapNotNull { it.key.name.removePrefix(QWEN).toLongOrNull() }.toSet() }.distinctUntilChanged()

    /** Its files are gone: nobody has it on any more, and it does not come back by itself together with them. */
    suspend fun forgetQwen() {
        context.store.edit { p -> p.asMap().keys.filter { it.name.startsWith(QWEN) }.forEach { p.remove(it) } }
    }

    /** Whether faces and pace follow how a line is meant. Nobody has checked yet that people see in it what was meant: it stays off until somebody turns it on. */
    fun expressive(profile: Long): Flow<Boolean> = context.store.data.map { it[stringPreferencesKey("expressive-$profile")] == "on" }.distinctUntilChanged()
    suspend fun setExpressive(profile: Long, on: Boolean) = write(stringPreferencesKey("expressive-$profile"), if (on) "on" else "off")

    /**
     * The talk among the others on a group call, each choice of its own and all of it off until somebody turns it on: whether they take
     * up ideas, come in and remember ([LIVELY]); whether short sounds like "mm-hmm" are heard ([SIGNS]) or are only nods; whether two may be
     * heard at once for a moment ([OVERLAP]); whether voices act where they can ([ACTING]); whether they come back to what was decided the
     * last time ([REMEMBER], never for a child); and whether a meeting may press for an answer
     * ([PRESSURE]), which is never taken over from another profile and never there for a child.
     */
    enum class Lively(val key: String) { LIVELY("lively"), SIGNS("signs"), OVERLAP("overlap"), ACTING("acting"), REMEMBER("remember"), PRESSURE("pressure") }
    fun lively(profile: Long): Flow<Set<Lively>> = context.store.data.map { p -> Lively.entries.filter { p[stringPreferencesKey("${it.key}-$profile")] == "on" }.toSet() }.distinctUntilChanged()
    suspend fun setLively(profile: Long, what: Lively, on: Boolean) = write(stringPreferencesKey("${what.key}-$profile"), if (on) "on" else "off")

    /** Whether the people on a call are shown as a picture that does not move: easier on the battery, and on some eyes. */
    val still: Flow<Boolean> = context.store.data.map { it[booleanPreferencesKey("still")] == true }.distinctUntilChanged()
    suspend fun setStill(on: Boolean) = write(booleanPreferencesKey("still"), on)

    /** Whether another judge of the sounds is asked beside the one that decides (P1-06). It changes nothing that anybody sees, and is off until somebody turns it on. */
    val secondJudge: Flow<Boolean> = context.store.data.map { it[booleanPreferencesKey("second-judge")] == true }.distinctUntilChanged()
    suspend fun setSecondJudge(on: Boolean) = write(booleanPreferencesKey("second-judge"), on)

    /** How often both agreed so far: numbers for each difficulty, and nothing that anybody said. */
    val sideBySide: Flow<SideBySide> = context.store.data.map { SideBySide.read(it[SIDE]) }.distinctUntilChanged()
    suspend fun compared(some: List<SideBySide.Both>) {
        if (some.isNotEmpty()) context.store.edit { it[SIDE] = (SideBySide.read(it[SIDE]) + some).write() }
    }

    /** How much longer than usual people wait for this learner before they answer. */
    fun patience(profile: Long): Flow<Double> = context.store.data.map { if (it[stringPreferencesKey("time-$profile")] == "more") MORE_TIME else 1.0 }.distinctUntilChanged()
    suspend fun setMoreTime(profile: Long, on: Boolean) = write(stringPreferencesKey("time-$profile"), if (on) "more" else "usual")
    private fun noiseKey(profile: Long) = stringPreferencesKey("noise-$profile")

    suspend fun setCurrentProfile(id: Long) = write(PROFILE, id)
    suspend fun setTheme(t: ThemeChoice) = write(THEME, t.name)
    suspend fun setMobileData(v: Boolean) = write(MOBILE_DATA, v)
    suspend fun setMind(v: String) = write(MIND, v)
    suspend fun currentProfileNow(): Long = currentProfile.first()

    /** From when on it is known whether a correction read the whole sentence. The versions before did not say, so theirs are no model for a lesson. */
    suspend fun wholeSince(now: Long): Long = context.store.edit { if (it[WHOLE_SINCE] == null) it[WHOLE_SINCE] = now }[WHOLE_SINCE] ?: now

    private fun <T> read(key: Preferences.Key<T>, default: T): Flow<T> = context.store.data.map { it[key] ?: default }.distinctUntilChanged()
    private suspend fun <T> write(key: Preferences.Key<T>, v: T) {
        context.store.edit { it[key] = v }
    }

    private companion object {
        const val QWEN = "qwen-"
        val PROFILE = longPreferencesKey("profile")
        val THEME = stringPreferencesKey("theme")
        val KEEP_AUDIO = booleanPreferencesKey("keepRecordings")
        val MOBILE_DATA = booleanPreferencesKey("mobileData")
        val MIND = stringPreferencesKey("mind")
        val SIDE = stringPreferencesKey("side-by-side")
        val WHOLE_SINCE = longPreferencesKey("wholeSince")
    }
}

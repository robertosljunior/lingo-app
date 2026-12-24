package app.lingo.speak.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lingo.core.scenario.Noise
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** Choices of the phone itself, shared by every profile. */
class Settings(private val context: Context) {
    private val Context.store by preferencesDataStore("lingo")

    val currentProfile: Flow<Long> = read(PROFILE, 0L)
    val theme: Flow<ThemeChoice> = context.store.data.map { p -> ThemeChoice.entries.firstOrNull { it.name == p[THEME] } ?: ThemeChoice.SYSTEM }.distinctUntilChanged()
    val keepRecordings: Flow<Boolean> = read(KEEP_AUDIO, true)
    /** Large downloads wait for Wi-Fi unless the owner says otherwise. */
    val mobileData: Flow<Boolean> = read(MOBILE_DATA, false)
    /** Which conversation model is used: "full", "light" or "none". */
    val mind: Flow<String> = read(MIND, "")

    /** How loud places are for this learner; null lets the app follow their level. */
    fun noise(profile: Long): Flow<Noise?> = context.store.data.map { p -> Noise.entries.firstOrNull { it.name == p[noiseKey(profile)] } }.distinctUntilChanged()
    suspend fun setNoise(profile: Long, n: Noise) = write(noiseKey(profile), n.name)
    /** Whether lessons also write what melts together: "did you" as "didja". */
    fun melted(profile: Long): Flow<Boolean> = context.store.data.map { it[meltedKey(profile)] != "off" }.distinctUntilChanged()
    suspend fun setMelted(profile: Long, on: Boolean) = write(meltedKey(profile), if (on) "on" else "off")
    private fun meltedKey(profile: Long) = stringPreferencesKey("melted-$profile")
    private fun noiseKey(profile: Long) = stringPreferencesKey("noise-$profile")

    suspend fun setCurrentProfile(id: Long) = write(PROFILE, id)
    suspend fun setTheme(t: ThemeChoice) = write(THEME, t.name)
    suspend fun setKeepRecordings(v: Boolean) = write(KEEP_AUDIO, v)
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
        val PROFILE = longPreferencesKey("profile")
        val THEME = stringPreferencesKey("theme")
        val KEEP_AUDIO = booleanPreferencesKey("keepRecordings")
        val MOBILE_DATA = booleanPreferencesKey("mobileData")
        val MIND = stringPreferencesKey("mind")
        val WHOLE_SINCE = longPreferencesKey("wholeSince")
    }
}

package app.lingo.speak

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.room.withTransaction
import app.lingo.speak.audio.Ambience
import app.lingo.speak.audio.Listener
import app.lingo.speak.audio.Quiet
import app.lingo.speak.audio.Sounds
import app.lingo.speak.data.Backup
import app.lingo.speak.data.LingoDao
import app.lingo.speak.data.LingoDb
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Settings
import app.lingo.speak.data.Study
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.models.ModelCatalog
import app.lingo.speak.models.ModelStore
import app.lingo.speak.speech.Engines
import app.lingo.speak.speech.Knowledge
import app.lingo.speak.speech.Saying
import app.lingo.speak.talk.Desk
import app.lingo.speak.talk.PhoneSenses
import app.lingo.speak.talk.Senses
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The app's parts, built once. Small enough to wire by hand. */
class Kit(val app: Application) {
    /** For work nobody waits for. A failure there is written down and never takes the app with it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> BlackBox.note("em segundo plano", e) })
    val settings = Settings(app)
    private val db = LingoDb.open(app)
    val dao: LingoDao = db.dao()
    val store = ModelStore(app, ModelCatalog.read(app))
    val knowledge = Knowledge(app, store::file)
    val engines = Engines(app, store, knowledge) { pack -> scope.launch { store.verify(pack) } }
    val recordings = File(app.filesDir, "recordings").apply { mkdirs() }
    private val together: suspend (suspend () -> Unit) -> Unit = { work -> db.withTransaction { work() } }
    val saying = Saying(app, knowledge)
    val study = Study(dao, settings, knowledge, recordings, together, saying)
    val backup = Backup(dao, together)
    val listener: Listener by lazy { Listener(app) }

    /** Ears and voices for lessons and reviews. Tests put others in their place. */
    var senses: Senses = PhoneSenses(this)
    val quiet = Quiet(app)
    val sounds = Sounds(app)
    val ambience = Ambience(app, sounds)

    /** Whether the voice of a learner stays on this phone. A no is a no for what is already there too. */
    suspend fun keepVoice(p: Profile, on: Boolean) {
        settings.setKeepRecordings(p.id, on)
        if (!on) study.forgetVoice(p)
    }

    /** The call that is going on, 0 when none. */
    val calling = MutableStateFlow(0L)

    /** Where calls get their marks after hanging up. */
    val desk = Desk(this)

    /** What the parts of the app say about themselves, for the technical record. */
    fun summary(): String = "Arquivos: ${store.summary()}\nLigações esperando notas: ${desk.open.value.size}; conversa livre: ${if (engines.hasMind) "disponível" else if (engines.mindResting) "em repouso" else "não"}, quedas ${engines.guard.falls}; em ligação: ${calling.value != 0L}"

    /** The call the language model is still reading again, 0 when none. */
    val reviewing = MutableStateFlow(0L)

    /** Whoever is studying now; null before the first profile exists. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val profile: Flow<Profile?> = settings.currentProfile.flatMapLatest { id -> if (id == 0L) flowOf(null) else dao.profile(id) }
}

class LingoApp : Application() {
    lateinit var kit: Kit
        private set

    override fun onCreate() {
        super.onCreate()
        BlackBox.open(this)
        kit = Kit(this)
        kit.engines.guard.review(BlackBox.lastEnd, BlackBox.failures.value, unseen = BlackBox.endedUnseen)
        // The app fell while a model was being opened: a damaged file does that every time, until somebody looks at it.
        BlackBox.lastFall()?.let(kit.engines::suspect)?.let { pack -> kit.scope.launch { kit.store.verify(pack) } }
        // The dictionaries are ready before anybody taps anything.
        kit.scope.launch {
            kit.knowledge.lexicon
            kit.knowledge.situations
            kit.knowledge.sentences
            kit.settings.wholeSince(System.currentTimeMillis())
            kit.study.tidy()
            if (kit.store.essentialsReady) {
                kit.store.tidy()
                kit.store.fetchExtras()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        BlackBox.note("o Android pediu memória de volta (nível $level), ${BlackBox.memory()}")
        // Only when the app is out of sight: during a call the models are in use.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) kit.scope.launch { kit.engines.rest() }
    }
}

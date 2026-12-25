package app.lingo.speak.ui

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lingo.core.floor.Mode
import app.lingo.core.people.Person
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.names
import app.lingo.core.scenario.tie
import app.lingo.core.talk.Beat
import app.lingo.core.talk.Caption
import app.lingo.core.talk.CaptionLines
import app.lingo.core.talk.Mood
import app.lingo.core.talk.Pose
import app.lingo.speak.Kit
import app.lingo.speak.audio.Hearing
import app.lingo.speak.avatar.AvatarRenderer
import app.lingo.speak.avatar.Cell
import app.lingo.speak.avatar.FaceView
import app.lingo.speak.avatar.Framing
import app.lingo.speak.avatar.Photo
import app.lingo.speak.avatar.Rig
import app.lingo.speak.data.CaptionMode
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.CallPhase
import app.lingo.speak.talk.CallSession
import app.lingo.speak.talk.CallView
import app.lingo.speak.talk.Manner
import app.lingo.speak.talk.Seat
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Portraits are decoded once and shared by every screen, at half their size: twenty whole ones would be fifty megabytes. */
private val portraits = HashMap<String, ImageBitmap?>()

@Composable
fun rememberPortrait(id: String): ImageBitmap? {
    val context = LocalContext.current
    return remember(id) { portraits.getOrPut(id) { Photo.load(context, id, small = true)?.asImageBitmap() } }
}

@Composable
fun PersonFace(p: Person, modifier: Modifier = Modifier) {
    val face = rememberPortrait(p.id)
    if (face != null) {
        Image(face, p.name, modifier, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
    } else {
        Box(modifier.semantics { contentDescription = p.name }, Alignment.Center) { Text(p.name.take(1), style = T.number, color = Color(0xE6FFFFFF)) }
    }
}

/** Until a person has a face, a calm shape that breathes, looks at you and opens when they speak. */
@Composable
private fun Presence(p: Person, pose: Pose, modifier: Modifier = Modifier) {
    val face = rememberPortrait(p.id)
    Box(modifier, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2 + pose.yaw * 14.dp.toPx(), size.height * 0.43f + pose.pitch * 12.dp.toPx() + pose.breath * 3.dp.toPx())
            val r = size.width * 0.3f
            for (i in 3 downTo 1) drawCircle(Color.White.copy(alpha = 0.05f + 0.05f * pose.mouth.open), r * (1 + 0.13f * i + 0.22f * pose.mouth.open), c)
            drawCircle(Color.White.copy(alpha = 0.14f), r, c)
            if (face == null) {
                val eye = r * 0.085f
                val lid = 1 - pose.blink
                for (side in listOf(-1, 1)) {
                    val e = Offset(c.x + side * r * 0.34f + pose.gazeX * r * 0.07f, c.y - r * 0.16f - pose.gazeY * r * 0.05f)
                    drawOval(Color.White, Offset(e.x - eye, e.y - eye * lid * 1.25f), Size(eye * 2, (eye * 2.5f * lid).coerceAtLeast(3f)))
                }
                val w = r * (0.46f + 0.14f * pose.mouth.shape + 0.12f * pose.smile)
                val h = r * 0.46f * pose.mouth.open
                val y = c.y + r * 0.34f
                if (h < r * 0.05f) drawArc(Color.White, 20f, 140f, false, Offset(c.x - w / 2, y - r * 0.12f), Size(w, r * (0.1f + 0.22f * pose.smile)), style = Stroke(r * 0.045f, cap = StrokeCap.Round)) else drawOval(Color.White, Offset(c.x - w / 2, y - h / 2), Size(w, h))
            }
        }
    }
}

class CallModel : ViewModel() {
    var session: CallSession? = null
        private set

    fun start(kit: Kit, p: Profile, json: String, before: Long): CallSession = session ?: CallSession(kit, p, Json { ignoreUnknownKeys = true }.decodeFromString(Scenario.serializer(), json), Noise.forLevel(p.level, p.isChild), viewModelScope, before).also {
        session = it
        it.start()
    }

    override fun onCleared() {
        session?.close()
    }
}

/** @param before the call that goes on after the line was cut; 0 for a new one */
@Composable
fun CallScreen(p: Profile, json: String, onReport: (Long) -> Unit, before: Long = 0, onLeave: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        asked = true
    }
    if (!allowed) {
        LaunchedEffect(Unit) { ask.launch(Manifest.permission.RECORD_AUDIO) }
        if (asked) MicNeeded(onLeave) { ask.launch(Manifest.permission.RECORD_AUDIO) }
        return
    }
    if (!LocalKit.current.store.essentialsReady) return PartMissing(onLeave)
    LiveCall(p, json, before, onReport, onLeave)
}

/** After an update there may be voices to fetch before anybody can speak. */
@Composable
private fun PartMissing(onLeave: () -> Unit) {
    Column(Modifier.fillMaxSize().background(L.c.bg).padding(28.dp), Arrangement.Center) {
        Text("Falta baixar uma parte", style = T.hero, color = L.c.ink)
        Text("O Lingo ganhou vozes novas. Volte ao começo e toque em “Baixar agora”.", style = T.body, color = L.c.soft, modifier = Modifier.padding(vertical = 14.dp))
        BigButton("Voltar", Modifier.fillMaxWidth(), onClick = onLeave)
    }
}

@Composable
fun MicNeeded(onLeave: () -> Unit, onAsk: () -> Unit) {
    Column(Modifier.fillMaxSize().background(L.c.bg).padding(28.dp), Arrangement.Center) {
        Text("Preciso te ouvir", style = T.hero, color = L.c.ink)
        Text("Sem o microfone não dá para conversar. O som fica só neste celular. Se o pedido não aparecer, libere em Configurações, Apps, Lingo, Permissões.", style = T.body, color = L.c.soft, modifier = Modifier.padding(vertical = 14.dp))
        BigButton("Liberar o microfone", Modifier.fillMaxWidth(), Icons.Mic, onClick = onAsk)
        QuietButton("Agora não", Modifier.fillMaxWidth().padding(top = 10.dp), onClick = onLeave)
    }
}

@Composable
private fun LiveCall(p: Profile, json: String, before: Long, onReport: (Long) -> Unit, onLeave: () -> Unit) {
    val kit = LocalKit.current
    val context = LocalContext.current
    val model: CallModel = viewModel()
    var began by rememberSaveable { mutableStateOf(false) }
    if (began && model.session == null) {
        // The system closed the app in the middle of this call: nobody wants it to ring again by itself.
        LaunchedEffect(Unit) { onLeave() }
        return
    }
    val session = remember { model.start(kit, p, json, before) }
    SideEffect { began = true }
    val v by session.state.collectAsStateWithLifecycle()
    val cast = session.scenario.cast
    val reads by remember(p.id) { kit.settings.captions(p.id) }.collectAsStateWithLifecycle(null)
    val mode = reads ?: if (p.captions) CaptionMode.LIVE else CaptionMode.OFF
    // The button on the call is for this call; the options say how the next ones begin.
    var switched by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val captions = switched ?: (mode != CaptionMode.OFF)
    // In the report it counts whether there was something to read, whatever the options say.
    LaunchedEffect(captions) { session.captions(captions) }
    var word by rememberSaveable { mutableStateOf<String?>(null) }

    /** The caption in which it was touched, and who had said it: that voice is the one to hear it from. */
    var wordIn by rememberSaveable { mutableStateOf<String?>(null) }
    var wordBy by rememberSaveable { mutableStateOf<String?>(null) }

    /** Half a sentence, kept while a word of the captions is looked up. */
    var typed by rememberSaveable { mutableStateOf("") }
    var goalsOpen by rememberSaveable { mutableStateOf(false) }
    var seconds by rememberSaveable { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf(false) }
    val usual by remember(p.id) { kit.settings.patience(p.id).map { it <= 1.0 } }.collectAsStateWithLifecycle(false)
    var camera by rememberSaveable { mutableStateOf(p.selfCamera && mayUseCamera(context)) }
    val scope = rememberCoroutineScope()
    fun showMe(on: Boolean) {
        camera = on
        scope.launch { kit.dao.profileNow(p.id)?.let { kit.dao.update(it.copy(selfCamera = on)) } }
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) showMe(true) }
    val chosenNoise by remember(p.id) { kit.settings.noise(p.id) }.collectAsStateWithLifecycle(null)
    val noise = chosenNoise ?: Noise.forLevel(p.level, p.isChild)
    LaunchedEffect(noise) { session.setNoise(noise) }

    val activity = LocalActivity.current
    val dark = L.c.dark
    DisposableEffect(Unit) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.isAppearanceLightStatusBars = false
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            bars?.isAppearanceLightStatusBars = !dark
        }
    }
    val live = v.phase != CallPhase.RINGING && v.phase != CallPhase.DONE && v.phase != CallPhase.WRAPPING_UP
    LaunchedEffect(live) { while (live) { delay(1000); seconds++ } }
    LaunchedEffect(v.phase) { if (v.phase == CallPhase.DONE) if (v.sessionId > 0) onReport(v.sessionId) else onLeave() }
    LaunchedEffect(v.turns) { if (v.turns == 1) goalsOpen = false }
    LaunchedEffect(v.phase == CallPhase.RINGING) { if (v.phase == CallPhase.RINGING) session.stage.mood(Mood.IDLE) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.pause() }
    BackHandler { if (word != null) { word = null; session.resume() } else if (v.turns == 0) { session.end(); onLeave() } else leaving = true }

    val speaking by session.stage.speaking.collectAsStateWithLifecycle()
    // Whoever listens to the screen finds only what lies on top of it.
    Box(Modifier.fillMaxSize()) {
        Box(if (word != null || tuning || leaving) Modifier.clearAndSetSemantics { } else Modifier) { CallPage(
            session.scenario, p, v, session.hearing, speaking, CallLook(seconds, noise, mode, captions, camera, goalsOpen, typed, usual),
            CallHands(
                tap = { if (v.phase == CallPhase.PAUSED) session.resume() else session.tap() }, pause = session::pause, resume = session::resume, help = session::askForHints, moreTime = session::moreTime,
                hangUp = { session.end(); if (v.turns == 0) onLeave() }, leave = onLeave, write = { on -> goalsOpen = false; session.write(on) }, type = { typed = it }, send = { session.send(typed); typed = "" },
                sound = { tuning = !tuning }, captions = { switched = !captions }, goals = { goalsOpen = it },
                camera = { if (camera) showMe(false) else if (mayUseCamera(context)) showMe(true) else askCamera.launch(Manifest.permission.CAMERA) },
                word = { w, c -> word = w; wordIn = c.text; wordBy = c.who; session.pause() }, plain = session::plain,
            ),
        ) { m -> Faces(session, m) } }
        word?.let { w ->
            val notes = remember(w) { kit.knowledge.situations.talk(session.scenario.situation.id)?.words ?: kit.knowledge.groups[session.scenario.situation.id]?.words.orEmpty() }
            val note = notes.firstOrNull { n -> n.word.split(' ').any { it.equals(w, true) } }?.let { "${it.word} = ${it.portuguese}" }
                ?: cast.flatMap { it.localWords }.firstOrNull { l -> l.word.split(' ').any { it.equals(w, true) } }?.let { "${it.word} = ${it.meaning}" }
            val sentence = remember(w, wordIn) { wordIn?.let { kit.saying.sentence(w, it) } }
            WordSheet(w, note, p, cast.firstOrNull { it.name == wordBy } ?: cast.first(), "Voltar à ligação", sentence) { word = null; session.resume() }
        }
        if (tuning) NoisePanel(noise, session.scenario.soundsLike.title, onPick = { n -> scope.launch { kit.settings.setNoise(p.id, n) } }, onClose = { tuning = false })
        if (leaving) Over("Encerrar a ligação?", { leaving = false }) {
            Text("Eu preparo o relatório do que você já falou.", style = T.body, color = L.c.soft, modifier = Modifier.padding(vertical = 8.dp))
            BigButton("Encerrar e ver", Modifier.fillMaxWidth()) { leaving = false; session.end() }
            QuietButton("Continuar falando", Modifier.fillMaxWidth().padding(top = 8.dp)) { leaving = false }
        }
    }
}

/** What the learner has chosen to see, and what lies open. */
internal class CallLook(
    val seconds: Int = 0, val noise: Noise = Noise.OFF, val mode: CaptionMode = CaptionMode.LIVE, val captions: Boolean = true, val camera: Boolean = false, val goalsOpen: Boolean = false,
    /** Half a sentence, for whoever writes. */
    val typed: String = "",
    /** Everybody still waits as long as for anybody else, so more time can be asked for. */
    val usual: Boolean = true,
)

/** What a finger can do on a call. */
internal class CallHands(
    /** "I'm done", "let me speak", or "here I am again". */
    val tap: () -> Unit = {}, val pause: () -> Unit = {}, val resume: () -> Unit = {}, val help: () -> Unit = {}, val moreTime: () -> Unit = {}, val hangUp: () -> Unit = {}, val leave: () -> Unit = {},
    val write: (Boolean) -> Unit = {}, val type: (String) -> Unit = {}, val send: () -> Unit = {}, val sound: () -> Unit = {}, val captions: () -> Unit = {}, val goals: (Boolean) -> Unit = {}, val camera: () -> Unit = {},
    /** A word was touched, in what somebody said. */
    val word: (String, Caption) -> Unit = { _, _ -> },
    /** The others stop answering each other, and follow the scene as it is written. */
    val plain: () -> Unit = {},
)

/**
 * Everything that is seen on a call, at any moment of it. The talk itself is somewhere else, and so are the faces: pictures and
 * tests bring their own. Faces, lines and buttons keep their places from the first word to the last.
 */
@Composable
internal fun CallPage(s: Scenario, p: Profile, v: CallView, hearing: StateFlow<Hearing>, speaking: Set<String>, look: CallLook, hands: CallHands, faces: @Composable (Modifier) -> Unit) {
    val context = LocalContext.current
    val cast = s.cast
    val group = s.isGroup
    val names = cast.names()
    val floor = remember(v.captions, s) { CaptionLines.of(v.captions, cast.map { it.name }) }
    val ringing = v.phase == CallPhase.RINGING
    val talking = !ringing && v.phase !in setOf(CallPhase.WRAPPING_UP, CallPhase.DONE, CallPhase.FAILED)
    // Whoever comes with a keyboard begins where the turn is taken and given back, and not among the words of the captions; from there
    // on it goes round, through everything.
    val bar = remember { FocusRequester() }
    var begun by remember { mutableStateOf(false) }
    val sky = if (group) listOf(Room, Room) else cast.first().skyNow()
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(sky)).focusProperties { onEnter = { if (!begun && talking && v.phase != CallPhase.WRITING) { begun = true; bar.requestFocus() } } }.focusGroup()) {
        val hinting = v.hints.isNotEmpty() && v.phase != CallPhase.WRITING
        // Next to a hint there have to be two lines of the question, however large the letters are, and whatever word was just explained.
        val captionHeight = if (!hinting) maxHeight * 0.2f else maxOf(maxHeight * 0.26f, with(LocalDensity.current) { T.speech.lineHeight.toDp() * 2 + T.small.lineHeight.toDp() + T.strong.lineHeight.toDp() * (if (v.note == null) 2 else 3) } + 52.dp)
        val stageHeight = with(LocalDensity.current) { tableHeight(maxHeight, cast.size, (T.speech.lineHeight * GROUP_LETTERS).toDp(), T.small.lineHeight.toDp(), T.label.lineHeight.toDp()) }
        // Large letters on a small phone: what is said needs every bit of room that signs and gaps can spare.
        val tight = tight() || maxHeight < 680.dp
        if (group) {
            // The faces begin below the letters above them, whatever their size.
            val top = with(LocalDensity.current) { maxOf(70.dp, 18.dp + T.title.lineHeight.toDp() + T.label.lineHeight.toDp()) }
            Table(cast, speaking, floor.main, v.phase, p, look.camera, Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = top).fillMaxWidth().height(stageHeight), faces)
        } else {
            // The mouth teaches as much as the words: the face keeps the top of the screen for itself and the captions stay below it.
            faces(Modifier.fillMaxWidth().height(maxHeight * FACE))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x99070B1E), 0.16f to Color(0x00070B1E), FACE - 0.12f to Color(0x00070B1E), FACE to Color(0xFF070B1E), 1f to Color(0xFF070B1E))))
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(names, style = T.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val place = if (group) s.soundsLike.title else cast.first().city
                    Text((if (ringing) (if (group) "Ligação em grupo" else "${cast.first().accent.dialCode} · $place") else "%d:%02d · %s".format(look.seconds / 60, look.seconds % 60, if (v.lively == Mode.PRESSURE) "simulação sob pressão" else if (group) v.manner?.title ?: place else place)), style = T.label, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // The faces of a group begin right below: there is no room for a third line.
                    if (!group) v.manner?.let { Text(it.title, style = T.small, color = Color(0xB3FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                val quiet = look.noise == Noise.OFF
                RoundButton(Icons.Sound, "Som do lugar", size = 48.dp, color = if (quiet) Color(0x33FFFFFF) else Color.White, tint = if (quiet) Color.White else Color(0xFF11162A), onClick = hands.sound)
                RoundButton(Icons.Captions, if (look.captions) "Esconder legendas" else "Mostrar legendas", size = 48.dp, color = if (look.captions) Color.White else Color(0x33FFFFFF), tint = if (look.captions) Color(0xFF11162A) else Color.White, onClick = hands.captions)
            }
            // The three goals, when open, lie over the faces for a moment: below them there is hardly room with large letters.
            if (group && !look.goalsOpen) Spacer(Modifier.height(stageHeight + 14.dp))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    // One line, so that the face stays free: what to do next. A tap shows the three. Where there is little room it makes
                    // way for a hint and the question that goes with it.
                    if (!ringing && !look.goalsOpen && !(hinting && (group || tight))) {
                        val next = v.goals.indexOf(false)
                        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(if (group) Color(0x26FFFFFF) else Color(0x59070B1E)).clickable(role = Role.Button) { hands.goals(true) }.padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                            v.goals.forEach { done -> Box(Modifier.size(13.dp).clip(CircleShape).background(if (done) Color(0xFF5ADBAA) else Color(0x4DFFFFFF))) }
                            Text(
                                if (next < 0) "Tudo feito!" else s.situation.goals.getOrElse(next) { "" }, style = T.small, color = Color.White, maxLines = if (group) 1 else 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 4.dp).semantics { contentDescription = "Objetivos: ${v.goals.count { it }} de ${v.goals.size}. " + if (next < 0) "Tudo feito." else "Agora: ${s.situation.goals.getOrElse(next) { "" }}" },
                            )
                        }
                    }
                }
                // The way out of a talk that is too much, in one touch and at any moment.
                if (talking && v.lively != null && !look.goalsOpen) Chip("Modo normal", Icons.Close, tight, hands.plain, "Voltar ao modo normal da conversa")
                if (look.camera && cast.size < 3) SelfView(Modifier.size(96.dp, 128.dp).clip(RoundedCornerShape(18.dp)))
            }
            // What is said takes the room that is left; the controls below never move or shrink.
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), if (group) Alignment.TopStart else Alignment.BottomStart) {
                androidx.compose.animation.AnimatedVisibility(!ringing && look.goalsOpen, Modifier.align(Alignment.TopStart), enter = fadeIn(), exit = fadeOut()) {
                    Column(Modifier.clip(RoundedCornerShape(20.dp)).background(if (group) Color(0xF2151B36) else Color(0xB3070B1E)).clickable { hands.goals(false) }.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        Text(s.situation.mission, style = T.strong, color = Color.White)
                        s.situation.goals.forEachIndexed { i, g -> Goal(g, v.goals.getOrElse(i) { false }) }
                    }
                }
                if (talking && !look.goalsOpen) Words(s, v, look, floor, speaking, tight, if (group) Modifier else Modifier.heightIn(max = captionHeight), hands)
            }
            when (v.phase) {
                CallPhase.RINGING -> Ringing(s, free = v.manner == Manner.FREE)
                CallPhase.WRAPPING_UP, CallPhase.DONE -> Text("Ouvindo de novo o que você disse…", style = T.title, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 80.dp))
                CallPhase.FAILED -> Column(Modifier.fillMaxWidth().padding(bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(v.problem.orEmpty(), style = T.body, color = Color.White, textAlign = TextAlign.Center)
                    QuietButton("Voltar", Modifier.padding(top = 14.dp), onClick = hands.leave)
                }
                CallPhase.WRITING -> WriteBar(look.typed, hands.type, onSend = hands.send, onSpeak = { hands.write(false) })
                else -> TalkBar(v.phase, hearing, if (group) floor.holder?.who else names, group, look.usual, v.patient, tight, Modifier.padding(top = if (tight) 8.dp else 16.dp).focusRequester(bar), hands)
            }
            if (ringing || talking && v.phase != CallPhase.WRITING) {
                Row(Modifier.fillMaxWidth().padding(top = if (tight) 10.dp else 16.dp, bottom = if (tight) 10.dp else 22.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    // While it rings there is nothing to help with and nothing to wait for; the red button is already where it stays.
                    @Composable
                    fun Small(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) =
                        if (ringing) Spacer(Modifier.size(56.dp)) else RoundButton(icon, label, size = 56.dp, color = if (on) Color.White else Color(0x33FFFFFF), tint = if (on) Color(0xFF11162A) else Color.White, onClick = onClick)
                    val paused = v.phase == CallPhase.PAUSED
                    Small(Icons.Bulb, "Uma ajuda", onClick = hands.help)
                    Small(if (paused) Icons.Play else Icons.Pause, if (paused) "Voltar a conversar" else "Pausar a ligação", paused, if (paused) hands.resume else hands.pause)
                    RoundButton(Icons.HangUp, "Desligar", size = 70.dp, color = Color(0xFFD93A2B), tint = Color.White, onClick = hands.hangUp)
                    if (hasFrontCamera(context)) {
                        RoundButton(Icons.Camera, if (look.camera) "Desligar minha câmera" else "Ligar minha câmera", size = 56.dp, color = if (look.camera) Color.White else Color(0x33FFFFFF), tint = if (look.camera) Color(0xFF11162A) else Color.White, onClick = hands.camera)
                    } else {
                        Small(Icons.Star, "Objetivos", look.goalsOpen) { hands.goals(!look.goalsOpen) }
                    }
                }
            }
        }
    }
}

/** What was said, by whom, and whatever helps to answer it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Words(s: Scenario, v: CallView, look: CallLook, floor: CaptionLines, speaking: Set<String>, tight: Boolean, modifier: Modifier, hands: CallHands) {
    val group = s.isGroup
    val hinting = v.hints.isNotEmpty() && v.phase != CallPhase.WRITING
    // With "after" the ear goes first: the words come when it is the learner's turn.
    val early = look.mode == CaptionMode.AFTER && v.phase == CallPhase.SPEAKING
    val scroll = rememberScrollState()
    var room by remember { mutableIntStateOf(0) }
    fun up() = scroll.value
    fun rest() = if (scroll.maxValue == Int.MAX_VALUE) 0 else scroll.maxValue - scroll.value
    // One person's words begin at the bottom, those of a group at the top.
    Column(modifier.fading({ if (group) up() else rest() }, { if (group) rest() else up() }).onSizeChanged { room = it.height }.verticalScroll(scroll, reverseScrolling = !group)) {
        if (look.captions && early) Text("Ouça primeiro. A legenda vem depois.", style = T.body, color = Color(0x99FFFFFF), modifier = Modifier.padding(top = 4.dp))
        if (look.captions && !early) {
            if (group) s.cast.forEachIndexed { i, q ->
                // Next to a hint only the question counts.
                if (!hinting || i == floor.main) PersonLine(q, voices[i], floor.lines[i], i == floor.main, q.id in speaking, if (hinting) null else room) { w, c -> hands.word(w, c) }
            } else v.captions.lastOrNull()?.let { c -> Text(remember(c.text) { touchable(c.text) { w -> hands.word(w, c) } }, style = T.speech, color = Color.White, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) }
            if (v.turns < 2 && v.phase == CallPhase.LISTENING && v.captions.isNotEmpty() && !hinting) Text("Toque numa palavra para ver o que significa.", style = T.small, color = Color(0x99FFFFFF), modifier = Modifier.padding(top = 4.dp))
        }
        v.notice?.let { Text(it, style = T.small, color = Color(0xFFFFD98A), modifier = Modifier.padding(top = 8.dp)) }
        v.note?.let { n -> Text("${n.word} = ${n.portuguese}", style = T.strong, color = Color(0xFFFFD98A), modifier = Modifier.padding(top = 8.dp)) }
        // What the app understood: all of it while somebody thinks about it, and in one line next to the question that came after it.
        if (v.heard.isNotEmpty() && v.phase != CallPhase.SPEAKING && !(group && hinting)) {
            val small = v.phase != CallPhase.THINKING
            Text("Você: ${v.heard}", style = if (small) T.small else T.body, color = Color(0xCCFFFFFF), maxLines = if (small) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = if (group) GUTTER else 0.dp, top = if (small) 6.dp else 10.dp))
        }
        if (hinting) {
            val here = remember { BringIntoViewRequester() }
            var size by remember { mutableStateOf(IntSize.Zero) }
            LaunchedEffect(v.hints, size, room) { if (size != IntSize.Zero) here.bringIntoView() }
            Column(Modifier.padding(top = 10.dp).onSizeChanged { size = it }.bringIntoViewRequester(here).clip(RoundedCornerShape(18.dp)).background(Color(0x40FFFFFF)).padding(horizontal = 14.dp, vertical = 9.dp)) {
                // Where every line counts, a beginning that ends in "…" explains itself; whoever listens to the screen is still told.
                val how = if (v.portuguese) "Ouvi português. Em inglês, pode começar assim:" else "Pode começar assim"
                if (!tight || v.portuguese) Text(how, style = T.small, color = Color(0xE6FFFFFF))
                FlowRow(Modifier.padding(top = 2.dp).semantics { if (tight) contentDescription = how }, Arrangement.spacedBy(16.dp), Arrangement.spacedBy(2.dp)) { v.hints.forEach { Text(it, style = T.strong, color = Color.White) } }
            }
        }
    }
}

/** How much of the place for the words fades out where they go on beyond its edge. */
private val EDGE = 14.dp

/** Lines at the edge of their place fade out, instead of being cut in half. @param above how much of the text is over the upper edge, @param below the same at the lower one */
private fun Modifier.fading(above: () -> Int, below: () -> Int): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = EDGE.toPx()
    if (above() > 0) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, edge), blendMode = BlendMode.DstIn)
    if (below() > 0) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - edge, size.height), blendMode = BlendMode.DstIn)
}

/** Room for the sign of whoever is heard now, on the left of their line. */
private val GUTTER = 24.dp

/**
 * The line of one person in a group. It is there before they have said anything and stays where it is; whoever has the floor is
 * bright, and an aside of somebody else changes nothing but the line of who said it.
 *
 * @param loud they are heard at this moment: a sign says so, and not only a colour
 * @param room how high the place for all the lines is: whenever it changes, the end of what is being told has to be in sight again. Null
 * when something else is to be seen
 */
@Composable
private fun PersonLine(p: Person, color: Color, said: Caption?, main: Boolean, loud: Boolean, room: Int?, onWord: (String, Caption) -> Unit) {
    val style = T.speech.copy(fontSize = T.speech.fontSize * GROUP_LETTERS, lineHeight = T.speech.lineHeight * GROUP_LETTERS)
    val line = with(LocalDensity.current) { style.lineHeight.toPx() }
    val edge = with(LocalDensity.current) { EDGE.toPx() }
    val here = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    // As much of it as there is room for, and in any case its end, clear of the edge: that is what has to be answered. An aside moves nothing.
    LaunchedEffect(main, room, said?.text, size) {
        if (!main || room == null || size == IntSize.Zero) return@LaunchedEffect
        here.bringIntoView()
        here.bringIntoView(Rect(0f, (size.height - line).coerceAtLeast(0f), 1f, size.height + edge))
    }
    // "Mm-hmm." after two lines would pull up everything below it: within a turn the line keeps its height.
    var least by remember { mutableIntStateOf(1) }
    LaunchedEffect(said == null) { if (said == null) least = 1 }
    val name = SpanStyle(color = if (said == null) color.copy(alpha = 0.6f) else color, fontWeight = FontWeight.Bold)
    val text = remember(said, name) {
        buildAnnotatedString {
            withStyle(name) { append(p.name) }
            if (said != null) {
                append("  ")
                append(touchable(said.text) { w -> onWord(w, said) })
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp).onSizeChanged { size = it }.bringIntoViewRequester(here)) {
        Box(Modifier.width(GUTTER).height(with(LocalDensity.current) { line.toDp() }), Alignment.CenterStart) { if (loud) Icon(Icons.Sound, null, Modifier.size(17.dp), color) }
        Text(
            text, style = style, color = if (main) Color.White else Color(0x99FFFFFF), minLines = least, maxLines = if (said?.aside == true && !main) least else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.lineCount > least) least = minOf(it.lineCount, 2) }, modifier = Modifier.weight(1f).semantics { if (loud) stateDescription = "falando agora" },
        )
    }
}

/** Share of the screen that belongs to the face of a call with one person. */
internal const val FACE = 0.6f

/** In a group the captions are a little smaller: several people have to fit. */
private const val GROUP_LETTERS = 0.88f

/** Everything on the screen of a group that is neither a face nor a letter: bars of the phone, buttons and the gaps between them. */
private val AROUND = 384.dp

/**
 * How high the faces of a group may be. The words come first, four lines of them for two people and five for three, whatever the size
 * of the letters: on the emulator the faces had taken so much that the sentence to be answered was cut in half.
 *
 * @param line height of a line of the captions; @param small and @param label of the texts around them
 */
internal fun tableHeight(screen: Dp, people: Int, line: Dp, small: Dp, label: Dp): Dp = (screen - AROUND - line * (people + 2) - small * 2 - label).coerceIn(screen * 0.24f, screen * if (people > 2) 0.47f else 0.43f)

/** The colour between the faces of a group, the same that [AvatarRenderer] paints. */
private val Room = Color(AvatarRenderer.BEHIND[0], AvatarRenderer.BEHIND[1], AvatarRenderer.BEHIND[2])
private val voices = listOf(Color(0xFF7FD6FF), Color(0xFFFFC46B), Color(0xFFFFA3C4))

/** Everybody's face, alive. Until the rigs are read, or if one is missing, a calm shape or the portrait waits. */
@Composable
private fun Faces(session: CallSession, modifier: Modifier) {
    val context = LocalContext.current
    val seats = session.stage.seats
    val kit = LocalKit.current
    // Whoever switched animations off in Android meant faces too.
    val asked = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val still by remember { kit.settings.still }.collectAsStateWithLifecycle(asked)
    if (still || asked) return StillFaces(seats.map { it.person }, modifier)
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val radius = with(LocalDensity.current) { 22.dp.toPx() }
    val rigs by produceState<List<Rig?>?>(null) {
        value = withContext(Dispatchers.IO) { seats.map { s -> runCatching { Rig.load(context, s.person.id) }.getOrNull() } }
    }
    var alive by remember { mutableStateOf(false) }
    var broken by remember { mutableStateOf(false) }
    if (broken) return StillFaces(seats.map { it.person }, modifier)
    if (seats.size == 1 && rigs?.first() == null && rememberPortrait(seats[0].person.id) == null) return Shape(seats[0], modifier)
    Box(modifier) {
        rigs?.takeIf { r -> r.any { it != null } }?.let { r ->
            AndroidView(
                factory = { c -> FaceView(c, r, { w, h -> share(r.size, w, h, gap, radius) }, { i, dt -> seats[i].let { it.actor.step(dt, it.mouth()) } }, { alive = it }, session.stage.clock.faces) { broken = true } },
                modifier = Modifier.fillMaxSize(), onRelease = { it.onPause() },
            )
        }
        // The photo stands in front until the face behind it has been drawn, at the same place and size.
        val veil by animateFloatAsState(if (alive) 0f else 1f, tween(if (alive) 220 else 0), label = "veil")
        if (veil > 0f) StillFaces(seats.map { it.person }, Modifier.fillMaxSize().graphicsLayer { alpha = veil })
    }
}

/** Whoever has no face at all is a calm shape that moves. */
@Composable
private fun Shape(seat: Seat, modifier: Modifier) {
    var pose by remember { mutableStateOf(Pose()) }
    LaunchedEffect(Unit) {
        val beat = Beat()
        var last = withFrameNanos { it }
        // Thirty times a second, like a video call; the rest of the phone is busy listening and thinking.
        while (true) withFrameNanos { t ->
            if (beat.due(t)) {
                pose = seat.actor.step(((t - last) / 1e9f).coerceIn(0f, 0.1f), seat.mouth())
                last = t
            }
        }
    }
    Presence(seat.person, pose, modifier)
}

/** A photo that covers its place exactly as the moving face does, see [Framing]. */
@Composable
private fun CallPhoto(p: Person, tile: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val small = rememberPortrait(p.id)
    val whole by produceState(small, p.id) { value = withContext(Dispatchers.IO) { Photo.load(context, p.id, small = false) }?.asImageBitmap() ?: small }
    val chin = remember(p.id) { runCatching { Rig.info(context, p.id).chinInImage }.getOrDefault(0.6f) }
    val face = whole ?: return PersonFace(p, modifier)
    Canvas(modifier.background(Room).semantics { contentDescription = p.name }) {
        // The small one is shown for a moment while the whole one is read: the same picture with half the points.
        val f = Framing.of(size.width, size.height, face.width.toFloat(), face.height.toFloat(), tile, chin)
        val to = IntSize((face.width * f.scale).roundToInt(), (face.height * f.scale).roundToInt())
        drawImage(face, dstOffset = IntOffset((-f.left * f.scale).roundToInt(), (-f.top * f.scale).roundToInt()), dstSize = to, filterQuality = FilterQuality.Medium)
        val point = face.width / 720f * f.scale
        if (f.short) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Room), to.height - 90 * point, to.height - 6 * point))
    }
}

/** The same places as [share], with pictures that do not move. */
@Composable
internal fun StillFaces(people: List<Person>, modifier: Modifier) {
    @Composable
    fun RowScope.Face(p: Person) = CallPhoto(p, true, Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(22.dp)))
    when (people.size) {
        1 -> CallPhoto(people[0], false, modifier)
        2 -> Row(modifier, Arrangement.spacedBy(8.dp)) { people.forEach { Face(it) } }
        else -> Column(modifier, Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { Face(people[0]); Face(people[1]) }
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { Face(people[2]); Spacer(Modifier.weight(1f)) }
        }
    }
}

/** One person has the whole screen, two sit side by side, three share a table with the learner. */
internal fun share(people: Int, w: Int, h: Int, gap: Int, radius: Float): List<Cell> {
    if (people == 1) return listOf(Cell(0, 0, w, h))
    val cw = (w - gap) / 2
    if (people == 2) return listOf(Cell(0, 0, cw, h, radius), Cell(cw + gap, 0, cw, h, radius))
    val ch = (h - gap) / 2
    return listOf(Cell(0, 0, cw, ch, radius), Cell(cw + gap, 0, cw, ch, radius), Cell(0, ch + gap, cw, ch, radius))
}

/** A group call: the faces, who is who, a light around whoever has the floor, and a sign next to the name of everybody who is heard. */
@Composable
private fun Table(people: List<Person>, speaking: Set<String>, floor: Int?, phase: CallPhase, me: Profile, camera: Boolean, modifier: Modifier, faces: @Composable (Modifier) -> Unit) {
    // Two rows of small faces and large letters: a name must not lie over a mouth.
    val small = people.size > 2 && tight()
    val edge = if (small) 5.dp else 10.dp
    Box(modifier) {
        faces(Modifier.fillMaxSize())
        @Composable
        fun Name(text: String, sign: ImageVector?, m: Modifier = Modifier) = Row(m.clip(RoundedCornerShape(10.dp)).background(Color(0x99070B1E)).padding(horizontal = if (small) 7.dp else 10.dp, vertical = if (small) 2.dp else 4.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            if (sign != null) Icon(sign, null, Modifier.size(15.dp), Color.White)
            Text(text, style = if (small) T.small else T.label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        @Composable
        fun Frame(i: Int, m: Modifier) {
            val on = people[i].id in speaking
            // "Mm-hmm." does not light up a face: the light stays with whoever is telling something.
            val light by animateFloatAsState(if (on && (floor == null || floor == i)) 1f else 0f, tween(160), label = "light")
            val faceless = rememberPortrait(people[i].id) == null
            Box(m.fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(if (faceless) Color(0xFF26305C) else Color.Transparent).border(3.dp, voices[i].copy(alpha = light), RoundedCornerShape(22.dp)).padding(edge), Alignment.BottomStart) {
                if (faceless) Text(people[i].name.take(1), style = T.number, color = Color.White, modifier = Modifier.align(Alignment.Center))
                Name(people[i].name, Icons.Sound.takeIf { on })
            }
        }
        if (people.size == 2) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp)) { people.indices.forEach { Frame(it, Modifier.weight(1f)) } }
        } else {
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { Frame(0, Modifier.weight(1f)); Frame(1, Modifier.weight(1f)) }
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                    Frame(2, Modifier.weight(1f))
                    val mine = phase == CallPhase.LISTENING || phase == CallPhase.WRITING
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Color(0xFF1A2140)).border(3.dp, if (mine) Color(0xFF5ADBAA) else Color.Transparent, RoundedCornerShape(22.dp)), Alignment.Center) {
                        if (camera) SelfView(Modifier.fillMaxSize()) else Picture(me.name, me.picture, 72.dp)
                        Name("Você", (if (phase == CallPhase.WRITING) Icons.Pencil else Icons.Mic).takeIf { mine }, Modifier.align(Alignment.BottomStart).padding(edge))
                    }
                }
            }
        }
    }
}

/** Real places are noisy. The learner decides how much of that they want today. */
@Composable
private fun NoisePanel(now: Noise, place: String, onPick: (Noise) -> Unit, onClose: () -> Unit) {
    Over("Som do lugar", onClose) {
        Text("Vocês estão $place. Quanto barulho você quer em volta? Quando é a sua vez de falar, ele some, a não ser que você use fones.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Noise.entries.forEach { n -> Choice(n.title, n == now) { onPick(n) } } }
        BigButton("Pronto", Modifier.fillMaxWidth().padding(top = 18.dp), onClick = onClose)
    }
}

/** A panel over the call. Touching beside it closes it; for whoever listens to the screen that is no button, as in [WordSheet]. */
@Composable
private fun Over(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val close by rememberUpdatedState(onClose)
    Box(Modifier.fillMaxSize().alone(), Alignment.Center) {
        Box(Modifier.matchParentSize().background(Color(0xB3070B1E)).pointerInput(Unit) { detectTapGestures { close() } })
        Panel(Modifier.padding(30.dp).semantics { paneTitle = title }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(title, style = T.title)
                content()
            }
        }
    }
}

@Composable
private fun Goal(text: String, done: Boolean) {
    Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(if (done) Color(0xFF5ADBAA) else Color(0x33FFFFFF)), Alignment.Center) { if (done) Icon(Icons.Check, "feito", Modifier.size(14.dp), Color(0xFF07321F)) }
        Text(text, style = T.body, color = Color.White, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun Ringing(s: Scenario, free: Boolean) {
    val t = rememberInfiniteTransition(label = "ring")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "ring")
    Column(Modifier.fillMaxWidth().padding(bottom = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Chamando…", style = T.title, color = Color.White.copy(alpha = a))
        Text(s.situation.title, style = T.heading, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
        Text(s.situation.mission, style = T.body, color = Color(0xE6FFFFFF), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        (s.cast.takeIf { s.isGroup }?.tie()?.plus(".") ?: s.hint().takeIf { free })?.let { Text(it, style = T.body, color = Color(0xCCFFFFFF), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)) }
        Text(s.situation.words.joinToString("  ·  "), style = T.label, color = Color(0xCCFFFFFF), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
    }
}

/**
 * Shows whose turn it is, by name, by a sign and by words. A tap says "I'm done" or "let me speak". It is always of the same height,
 * so that nothing above it moves when the turn passes.
 *
 * @param who has the floor; null while nobody does. @param tight the room is needed for the words: what can be asked for is a sign and no text
 */
@Composable
private fun TalkBar(phase: CallPhase, hearing: StateFlow<Hearing>, who: String?, several: Boolean, usual: Boolean, patient: Boolean, tight: Boolean, modifier: Modifier, hands: CallHands) {
    val listening = phase == CallPhase.LISTENING
    val h by hearing.collectAsStateWithLifecycle()
    val speaking = listening && h.speaking
    val l by animateFloatAsState(if (listening) h.level else 0f, tween(90), label = "level")
    // Nothing moves when nothing happens: the face is drawn elsewhere and the battery is not for free.
    val wave = if (phase == CallPhase.THINKING || speaking) rememberInfiniteTransition(label = "wait").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "wait") else null
    val (turn, touch) = when (phase) {
        CallPhase.LISTENING -> if (speaking) "Ouvindo você" to "Toque quando terminar" else "Sua vez. Pode falar." to null
        CallPhase.SPEAKING -> (if (who == null) "Estão falando" else "$who está falando") to if (several) "Toque para entrar" else "Toque para interromper"
        CallPhase.THINKING -> (if (several || who == null) "Já vão responder…" else "$who está pensando…") to null
        else -> "Pausado" to "Toque para voltar"
    }
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(if (listening) Color(0x3317B26A) else Color(0x26FFFFFF)).border(2.dp, if (listening) Color(0xFF5ADBAA) else Color.Transparent, shape).ringed(source, shape)
            .clickable(source, LocalIndication.current, role = Role.Button, onClick = hands.tap).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).scale(1f + l * 0.16f).clip(CircleShape).background(if (listening) Color(0xFF5ADBAA) else Color(0x33FFFFFF)), Alignment.Center) {
                Icon(when (phase) { CallPhase.LISTENING -> Icons.Mic; CallPhase.SPEAKING -> Icons.Sound; CallPhase.THINKING -> Icons.More; else -> Icons.Pause }, null, Modifier.size(24.dp), if (listening) Color(0xFF07321F) else Color.White)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                // One line whoever speaks: "Dorothy está pensando…" in large letters gives up a little of their size.
                Box(Modifier.height(with(LocalDensity.current) { T.strong.lineHeight.toDp() }), Alignment.CenterStart) {
                    Text(turn, style = T.strong, color = Color.White, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(12.sp, T.strong.fontSize))
                }
                Canvas(Modifier.fillMaxWidth().padding(top = 4.dp).height(if (several) 14.dp else 20.dp)) {
                    val n = 23
                    val step = size.width / n
                    val at = wave?.value ?: 0f
                    repeat(n) { i ->
                        val mid = 1 - kotlin.math.abs(i - n / 2) / (n / 2f)
                        val x = when (phase) {
                            CallPhase.LISTENING -> 0.1f + l * mid * (0.65f + 0.35f * kotlin.math.sin(i * 1.7f + at * 6.28f * 3))
                            CallPhase.THINKING -> 0.1f + 0.3f * (0.5f + 0.5f * kotlin.math.sin(at * 6.28f - i * 0.5f))
                            else -> 0.1f
                        }.coerceIn(0.2f, 1f)
                        val y = size.height * x / 2
                        drawLine(if (listening) Color(0xFF5ADBAA) else Color(0xB3FFFFFF), Offset(step * (i + 0.5f), size.height / 2 - y), Offset(step * (i + 0.5f), size.height / 2 + y), 3.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
        // What can be asked for keeps its place when it is not the learner's turn: with large letters it may be two lines.
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), Alignment.Center) {
            val mine = listening && !speaking
            Buttons(if (mine) Modifier else Modifier.alpha(0f).clearAndSetSemantics { }) {
                if (patient) Chip("Mais tempo", Icons.Check, tight, null, "Combinado: esperam mais por você") else if (usual) Chip("Mais tempo", Icons.Time, tight, hands.moreTime.takeIf { mine })
                Chip("Escrever", Icons.Pencil, tight, { hands.write(true) }.takeIf { mine })
            }
            if (touch != null) Text(touch, style = T.label, color = Color(0xE6FFFFFF), textAlign = TextAlign.Center)
        }
    }
}

/** Something small that can be asked for while it is the learner's turn; without [onClick] it only says that it was given. */
@Composable
private fun Chip(text: String, icon: ImageVector, signOnly: Boolean, onClick: (() -> Unit)?, aloud: String = text) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.clip(shape).background(Color(0x33FFFFFF)).ringed(source, shape).then(if (onClick != null) Modifier.clickable(source, LocalIndication.current, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = if (signOnly) 26.dp else 12.dp, vertical = 8.dp).semantics { if (signOnly || aloud != text) contentDescription = aloud },
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(if (signOnly) 24.dp else 16.dp), Color.White)
        if (!signOnly) Text(text, style = T.label, color = Color.White)
    }
}

/** For a bus, a waiting room or a sleeping house. */
@Composable
private fun WriteBar(text: String, onType: (String) -> Unit, onSend: () -> Unit, onSpeak: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        RoundButton(Icons.Mic, "Voltar a falar", size = 48.dp, color = Color(0x40FFFFFF), tint = Color.White, onClick = onSpeak)
        OutlinedTextField(
            text, { onType(it.take(240)) }, Modifier.weight(1f).focusRequester(focus), placeholder = { Text("Escreva em inglês", style = T.body, color = Color(0xB3FFFFFF)) }, textStyle = T.body.copy(color = Color.White), shape = RoundedCornerShape(24.dp), maxLines = 3,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = Color(0x66FFFFFF), cursorColor = Color.White, focusedContainerColor = Color(0x8C070B1E), unfocusedContainerColor = Color(0x8C070B1E)),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { onSend() }),
        )
        RoundButton(Icons.Send, "Enviar", size = 48.dp, color = if (text.isBlank()) Color(0x40FFFFFF) else Color.White, tint = if (text.isBlank()) Color.White else Color(0xFF11162A), onClick = onSend)
    }
}

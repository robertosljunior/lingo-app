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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lingo.core.people.Person
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.names
import app.lingo.core.scenario.tie
import app.lingo.core.talk.Beat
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
import app.lingo.speak.talk.Caption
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

    fun start(kit: Kit, p: Profile, json: String): CallSession = session ?: CallSession(kit, p, Json { ignoreUnknownKeys = true }.decodeFromString(Scenario.serializer(), json), Noise.forLevel(p.level, p.isChild), viewModelScope).also {
        session = it
        it.start()
    }

    override fun onCleared() {
        session?.close()
    }
}

@Composable
fun CallScreen(p: Profile, json: String, onReport: (Long) -> Unit, onLeave: () -> Unit) {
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
    LiveCall(p, json, onReport, onLeave)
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
private fun LiveCall(p: Profile, json: String, onReport: (Long) -> Unit, onLeave: () -> Unit) {
    val kit = LocalKit.current
    val context = LocalContext.current
    val model: CallModel = viewModel()
    var began by rememberSaveable { mutableStateOf(false) }
    if (began && model.session == null) {
        // The system closed the app in the middle of this call: nobody wants it to ring again by itself.
        LaunchedEffect(Unit) { onLeave() }
        return
    }
    val session = remember { model.start(kit, p, json) }
    SideEffect { began = true }
    val v by session.state.collectAsStateWithLifecycle()
    val cast = session.scenario.cast
    val group = session.scenario.isGroup
    val names = cast.names()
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
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.pause() }
    BackHandler { if (word != null) { word = null; session.resume() } else if (v.turns == 0) { session.end(); onLeave() } else leaving = true }

    val sky = if (group) listOf(Room, Room) else cast.first().skyNow()
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(sky))) {
        val captionHeight = maxHeight * 0.2f
        val stageHeight = with(LocalDensity.current) { tableHeight(maxHeight, cast.size, (T.speech.lineHeight * GROUP_LETTERS).toDp(), T.small.lineHeight.toDp(), T.label.lineHeight.toDp()) }
        if (group) {
            Table(session, p, camera, Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 70.dp).fillMaxWidth().height(stageHeight))
        } else {
            // The mouth teaches as much as the words: the face keeps the top of the screen for itself and the captions stay below it.
            Faces(session, Modifier.fillMaxWidth().height(maxHeight * FACE))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x99070B1E), 0.16f to Color(0x00070B1E), FACE - 0.12f to Color(0x00070B1E), FACE to Color(0xFF070B1E), 1f to Color(0xFF070B1E))))
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(names, style = T.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val place = if (group) session.scenario.soundsLike.title else cast.first().city
                    Text((if (v.phase == CallPhase.RINGING) (if (group) "Ligação em grupo" else "${cast.first().accent.dialCode} · $place") else "%d:%02d · %s".format(seconds / 60, seconds % 60, if (group) v.manner?.title ?: place else place)), style = T.label, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // The faces of a group begin right below: there is no room for a third line.
                    if (!group) v.manner?.let { Text(it.title, style = T.small, color = Color(0xB3FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                RoundButton(Icons.Sound, "Som do lugar", size = 48.dp, color = if (noise == Noise.OFF) Color(0x33FFFFFF) else Color.White, tint = if (noise == Noise.OFF) Color.White else Color(0xFF11162A)) { tuning = !tuning }
                RoundButton(Icons.Captions, if (captions) "Esconder legendas" else "Mostrar legendas", size = 48.dp, color = if (captions) Color.White else Color(0x33FFFFFF), tint = if (captions) Color(0xFF11162A) else Color.White) { switched = !captions }
            }
            // The three goals, when open, lie over the faces for a moment: below them there is hardly room with large letters.
            if (group && !goalsOpen) Spacer(Modifier.height(stageHeight + 14.dp))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    // One line, so that the face stays free: what to do next. A tap shows the three.
                    if (v.phase != CallPhase.RINGING && !goalsOpen) {
                        val next = v.goals.indexOf(false)
                        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(if (group) Color(0x26FFFFFF) else Color(0x59070B1E)).clickable(role = Role.Button) { goalsOpen = true }.padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                            v.goals.forEach { done -> Box(Modifier.size(13.dp).clip(CircleShape).background(if (done) Color(0xFF5ADBAA) else Color(0x4DFFFFFF))) }
                            Text(
                                if (next < 0) "Tudo feito!" else session.scenario.situation.goals.getOrElse(next) { "" }, style = T.small, color = Color.White, maxLines = if (group) 1 else 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 4.dp).semantics { contentDescription = "Objetivos: ${v.goals.count { it }} de ${v.goals.size}. " + if (next < 0) "Tudo feito." else "Agora: ${session.scenario.situation.goals.getOrElse(next) { "" }}" },
                            )
                        }
                    }
                }
                if (camera && cast.size < 3) SelfView(Modifier.size(96.dp, 128.dp).clip(RoundedCornerShape(18.dp)))
            }
            val talking = v.phase !in setOf(CallPhase.RINGING, CallPhase.WRAPPING_UP, CallPhase.DONE, CallPhase.FAILED)
            // What is said takes the room that is left; the controls below never move or shrink.
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), Alignment.BottomStart) {
                androidx.compose.animation.AnimatedVisibility(v.phase != CallPhase.RINGING && goalsOpen, Modifier.align(Alignment.TopStart), enter = fadeIn(), exit = fadeOut()) {
                    Column(Modifier.clip(RoundedCornerShape(20.dp)).background(if (group) Color(0xF2151B36) else Color(0xB3070B1E)).clickable { goalsOpen = false }.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        Text(session.scenario.situation.mission, style = T.strong, color = Color.White)
                        session.scenario.situation.goals.forEachIndexed { i, g -> Goal(g, v.goals.getOrElse(i) { false }) }
                    }
                }
                if (talking && !goalsOpen) Column(Modifier.heightIn(max = if (group) Dp.Unspecified else captionHeight).verticalScroll(rememberScrollState(), reverseScrolling = true)) {
                    val hinting = v.hints.isNotEmpty() && v.phase != CallPhase.WRITING
                    // With "after" the ear goes first: the words come when it is the learner's turn.
                    val early = mode == CaptionMode.AFTER && v.phase == CallPhase.SPEAKING
                    if (captions && early) Text("Ouça primeiro. A legenda vem depois.", style = T.body, color = Color(0x99FFFFFF), modifier = Modifier.padding(top = 4.dp))
                    if (captions && !early) {
                        v.captions.takeLast(if (hinting) 1 else 2).forEach { c -> Line(c, cast.takeIf { group }, Modifier.fillMaxWidth().padding(top = 4.dp)) { w -> word = w; wordIn = c.text; wordBy = c.who; session.pause() } }
                        if (v.turns < 2 && v.phase == CallPhase.LISTENING && v.captions.isNotEmpty() && !hinting) Text("Toque numa palavra para ver o que significa.", style = T.small, color = Color(0x99FFFFFF), modifier = Modifier.padding(top = 4.dp))
                    }
                    v.notice?.let { Text(it, style = T.small, color = Color(0xFFFFD98A), modifier = Modifier.padding(top = 8.dp)) }
                    v.note?.let { n -> Text("${n.word} = ${n.portuguese}", style = T.strong, color = Color(0xFFFFD98A), modifier = Modifier.padding(top = 8.dp)) }
                    if (v.heard.isNotEmpty() && v.phase != CallPhase.SPEAKING) Text("Você: ${v.heard}", style = T.body, color = Color(0xCCFFFFFF), modifier = Modifier.padding(top = 10.dp))
                    if (hinting) {
                        Column(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x40FFFFFF)).padding(horizontal = 14.dp, vertical = if (group) 9.dp else 14.dp)) {
                            Text(if (v.portuguese) "Ouvi português. Em inglês, pode começar assim:" else "Pode começar assim", style = T.small, color = Color(0xE6FFFFFF))
                            if (group) Text(v.hints.joinToString("   "), style = T.strong, color = Color.White, modifier = Modifier.padding(top = 2.dp)) else v.hints.forEach { Text(it, style = T.strong, color = Color.White, modifier = Modifier.padding(top = 4.dp)) }
                            if (!group) {
                                if (v.patient) Text("Combinado: esperam mais por você.", style = T.small, color = Color(0xE6FFFFFF), modifier = Modifier.padding(top = 8.dp))
                                else if (usual) Text("Preciso de mais tempo para pensar", style = T.label, color = Color(0xFFFFD98A), modifier = Modifier.padding(top = 4.dp).clickable(role = Role.Button) { session.moreTime() }.padding(vertical = 8.dp))
                            }
                        }
                    }
                }
            }
            when (v.phase) {
                CallPhase.RINGING -> Ringing(session, free = v.manner == Manner.FREE)
                CallPhase.WRAPPING_UP, CallPhase.DONE -> Text("Ouvindo de novo o que você disse…", style = T.title, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 80.dp))
                CallPhase.FAILED -> Column(Modifier.fillMaxWidth().padding(bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(v.problem.orEmpty(), style = T.body, color = Color.White, textAlign = TextAlign.Center)
                    QuietButton("Voltar", Modifier.padding(top = 14.dp), onClick = onLeave)
                }
                CallPhase.WRITING -> WriteBar(typed, { typed = it }, onSend = { session.send(typed); typed = "" }, onSpeak = { session.write(false) })
                else -> TalkBar(v.phase, session.hearing, names, group, onTap = { if (v.phase == CallPhase.PAUSED) session.resume() else session.tap() }, onWrite = { goalsOpen = false; session.write(true) })
            }
            if (v.phase != CallPhase.WRAPPING_UP && v.phase != CallPhase.DONE && v.phase != CallPhase.FAILED && v.phase != CallPhase.WRITING) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 22.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    RoundButton(Icons.Bulb, "Uma ajuda", size = 56.dp, color = Color(0x33FFFFFF), tint = Color.White) { session.askForHints() }
                    RoundButton(Icons.HangUp, "Desligar", size = 70.dp, color = Color(0xFFD93A2B), tint = Color.White) { if (v.turns == 0) { session.end(); onLeave() } else session.end() }
                    if (hasFrontCamera(context)) {
                        RoundButton(Icons.Camera, if (camera) "Desligar minha câmera" else "Ligar minha câmera", size = 56.dp, color = if (camera) Color.White else Color(0x33FFFFFF), tint = if (camera) Color(0xFF11162A) else Color.White) {
                            if (camera) showMe(false) else if (mayUseCamera(context)) showMe(true) else askCamera.launch(Manifest.permission.CAMERA)
                        }
                    } else {
                        RoundButton(Icons.Star, "Objetivos", size = 56.dp, color = Color(0x33FFFFFF), tint = Color.White) { goalsOpen = !goalsOpen }
                    }
                }
            }
        }
        word?.let { w ->
            val notes = remember(w) { kit.knowledge.situations.talk(session.scenario.situation.id)?.words ?: kit.knowledge.groups[session.scenario.situation.id]?.words.orEmpty() }
            val note = notes.firstOrNull { n -> n.word.split(' ').any { it.equals(w, true) } }?.let { "${it.word} = ${it.portuguese}" }
                ?: cast.flatMap { it.localWords }.firstOrNull { l -> l.word.split(' ').any { it.equals(w, true) } }?.let { "${it.word} = ${it.meaning}" }
            val sentence = remember(w, wordIn) { wordIn?.let { kit.saying.sentence(w, it) } }
            WordSheet(w, note, p, cast.firstOrNull { it.name == wordBy } ?: cast.first(), "Voltar à ligação", sentence) { word = null; session.resume() }
        }
        if (tuning) NoisePanel(noise, session.scenario.soundsLike.title, onPick = { n -> scope.launch { kit.settings.setNoise(p.id, n) } }, onClose = { tuning = false })
        if (leaving) {
            Box(Modifier.fillMaxSize().background(Color(0xB3070B1E)).clickable { leaving = false }, Alignment.Center) {
                Panel(Modifier.padding(30.dp)) {
                    Text("Encerrar a ligação?", style = T.title)
                    Text("Eu preparo o relatório do que você já falou.", style = T.body, color = L.c.soft, modifier = Modifier.padding(vertical = 8.dp))
                    BigButton("Encerrar e ver", Modifier.fillMaxWidth()) { leaving = false; session.end() }
                    QuietButton("Continuar falando", Modifier.fillMaxWidth().padding(top = 8.dp)) { leaving = false }
                }
            }
        }
    }
}

/** Share of the screen that belongs to the face of a call with one person. */
internal const val FACE = 0.6f

/** In a group the captions are a little smaller: several people have to fit. */
private const val GROUP_LETTERS = 0.88f

/** Everything on the screen of a group that is neither a face nor a letter: bars of the phone, buttons and the gaps between them. */
private val AROUND = 374.dp

/**
 * How high the faces of a group may be. The words come first, four lines of them whatever the size of the letters: on the emulator
 * the faces had taken so much that the sentence to be answered was cut in half.
 *
 * @param line height of a line of the captions; @param small and @param label of the texts around them
 */
internal fun tableHeight(screen: Dp, people: Int, line: Dp, small: Dp, label: Dp): Dp = (screen - AROUND - line * 4 - small * 2 - label).coerceIn(screen * 0.24f, screen * if (people > 2) 0.47f else 0.43f)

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
private fun StillFaces(people: List<Person>, modifier: Modifier) {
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

/** A group call: the faces, who is who, and a light around whoever is speaking. */
@Composable
private fun Table(session: CallSession, me: Profile, camera: Boolean, modifier: Modifier) {
    val people = session.scenario.cast
    val speaking by session.stage.speaking.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()
    Box(modifier) {
        Faces(session, Modifier.fillMaxSize())
        @Composable
        fun Frame(i: Int, m: Modifier) {
            val on = people[i].id in speaking
            val edge by animateFloatAsState(if (on) 1f else 0f, tween(160), label = "edge")
            val faceless = rememberPortrait(people[i].id) == null
            Box(m.fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(if (faceless) Color(0xFF26305C) else Color.Transparent).border(3.dp, voices[i].copy(alpha = edge), RoundedCornerShape(22.dp)).padding(10.dp), Alignment.BottomStart) {
                if (faceless) Text(people[i].name.take(1), style = T.number, color = Color.White, modifier = Modifier.align(Alignment.Center))
                Text(people[i].name, style = T.label, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x99070B1E)).padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
        if (people.size == 2) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp)) { people.indices.forEach { Frame(it, Modifier.weight(1f)) } }
        } else {
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { Frame(0, Modifier.weight(1f)); Frame(1, Modifier.weight(1f)) }
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                    Frame(2, Modifier.weight(1f))
                    val mine = state.phase == CallPhase.LISTENING || state.phase == CallPhase.WRITING
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Color(0xFF1A2140)).border(3.dp, if (mine) Color(0xFF5ADBAA) else Color.Transparent, RoundedCornerShape(22.dp)), Alignment.Center) {
                        if (camera) SelfView(Modifier.fillMaxSize()) else Picture(me.name, me.picture, 72.dp)
                        Text("Você", style = T.label, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x99070B1E)).padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }
    }
}

/** What is being said, with the name in front when there are several people. */
@Composable
private fun Line(c: Caption, people: List<Person>?, modifier: Modifier, onWord: (String) -> Unit) {
    val text = remember(c.text) { touchable(c.text, onWord) }
    if (people == null) return Text(text, style = T.speech, color = Color.White, modifier = modifier)
    val i = people.indexOfFirst { it.name == c.who }.coerceAtLeast(0)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = voices[i], fontWeight = FontWeight.Bold)) { append(c.who) }
            append("  ")
            append(text)
        },
        style = T.speech.copy(fontSize = T.speech.fontSize * GROUP_LETTERS, lineHeight = T.speech.lineHeight * GROUP_LETTERS), color = Color.White, modifier = modifier,
    )
}

/** Real places are noisy. The learner decides how much of that they want today. */
@Composable
private fun NoisePanel(now: Noise, place: String, onPick: (Noise) -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xB3070B1E)).clickable(onClick = onClose), Alignment.Center) {
        Panel(Modifier.padding(30.dp)) {
            Text("Som do lugar", style = T.title)
            Text("Vocês estão $place. Quanto barulho você quer em volta? Quando é a sua vez de falar, ele some, a não ser que você use fones.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Noise.entries.forEach { n -> Choice(n.title, n == now) { onPick(n) } } }
            BigButton("Pronto", Modifier.fillMaxWidth().padding(top = 18.dp), onClick = onClose)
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
private fun Ringing(s: CallSession, free: Boolean) {
    val t = rememberInfiniteTransition(label = "ring")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "ring")
    LaunchedEffect(Unit) { s.stage.mood(Mood.IDLE) }
    Column(Modifier.fillMaxWidth().padding(bottom = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Chamando…", style = T.title, color = Color.White.copy(alpha = a))
        Text(s.scenario.situation.title, style = T.heading, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
        Text(s.scenario.situation.mission, style = T.body, color = Color(0xE6FFFFFF), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        (s.scenario.cast.takeIf { s.scenario.isGroup }?.tie()?.plus(".") ?: s.scenario.hint().takeIf { free })?.let { Text(it, style = T.body, color = Color(0xCCFFFFFF), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp)) }
        Text(s.scenario.situation.words.joinToString("  ·  "), style = T.label, color = Color(0xCCFFFFFF), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
    }
}

/** Shows whose turn it is. A tap says "I'm done" or "let me speak". */
@Composable
private fun TalkBar(phase: CallPhase, hearing: StateFlow<Hearing>, name: String, several: Boolean, onTap: () -> Unit, onWrite: () -> Unit) {
    val listening = phase == CallPhase.LISTENING
    val h by hearing.collectAsStateWithLifecycle()
    val speaking = listening && h.speaking
    val l by animateFloatAsState(if (listening) h.level else 0f, tween(90), label = "level")
    // Nothing moves when nothing happens: the face is drawn elsewhere and the battery is not for free.
    val wave = if (phase == CallPhase.THINKING || speaking) rememberInfiniteTransition(label = "wait").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "wait") else null
    val text = when (phase) {
        CallPhase.LISTENING -> if (speaking) "Ouvindo. Toque quando terminar." else "Sua vez. Pode falar."
        CallPhase.SPEAKING -> if (several) "Conversa animada. Toque para entrar." else "$name está falando. Toque para interromper."
        CallPhase.THINKING -> if (several) "Já vão responder…" else "$name está pensando…"
        else -> "Pausado. Toque para voltar."
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(24.dp)).background(if (listening) Color(0x3317B26A) else Color(0x26FFFFFF)).clickable(role = Role.Button, onClick = onTap).padding(horizontal = 14.dp, vertical = if (several) 10.dp else 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.widthIn(max = 260.dp).fillMaxWidth().height(if (several) 22.dp else 38.dp)) {
            val n = 23
            val step = size.width / n
            val at = wave?.value ?: 0f
            repeat(n) { i ->
                val mid = 1 - kotlin.math.abs(i - n / 2) / (n / 2f)
                val v = when (phase) {
                    CallPhase.LISTENING -> 0.1f + l * mid * (0.65f + 0.35f * kotlin.math.sin(i * 1.7f + at * 6.28f * 3))
                    CallPhase.THINKING -> 0.1f + 0.3f * (0.5f + 0.5f * kotlin.math.sin(at * 6.28f - i * 0.5f))
                    else -> 0.1f
                }.coerceIn(0.08f, 1f)
                val h = size.height * v
                drawLine(if (listening) Color(0xFF5ADBAA) else Color(0xB3FFFFFF), Offset(step * (i + 0.5f), size.height / 2 - h / 2), Offset(step * (i + 0.5f), size.height / 2 + h / 2), step * 0.42f, StrokeCap.Round)
            }
        }
        Text(text, style = T.label, color = Color.White, modifier = Modifier.padding(top = 6.dp))
        if (listening && !speaking) Text("Prefiro escrever", style = T.small, color = Color(0xCCFFFFFF), modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onWrite).padding(horizontal = 12.dp, vertical = 6.dp))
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

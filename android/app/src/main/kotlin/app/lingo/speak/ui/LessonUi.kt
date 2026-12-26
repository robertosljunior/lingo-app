package app.lingo.speak.ui

import app.lingo.core.speech.LinksHeard
import androidx.compose.ui.text.AnnotatedString
import app.lingo.speak.Kit
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lingo.core.grammar.Verbs
import app.lingo.core.content.BankSentence
import app.lingo.core.learning.Attempt
import app.lingo.core.learning.Elsewhere
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.EvidenceMaker
import app.lingo.core.learning.KeyWord
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.LessonEnd
import app.lingo.core.learning.LessonFlow
import app.lingo.core.learning.OneHint
import app.lingo.core.learning.Setting
import app.lingo.core.learning.SoundIssue
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.learning.StepResult
import app.lingo.core.learning.Veil
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Place
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.EvenVolume
import app.lingo.core.speech.FocusPair
import app.lingo.core.speech.Force
import app.lingo.core.speech.SentencePlan
import app.lingo.core.speech.SpokenForm
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Stress
import app.lingo.core.speech.StressReading
import app.lingo.speak.data.LessonDraft
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewTask
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.speech.Knowledge
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.speech.Voices
import app.lingo.speak.talk.Booth
import app.lingo.speak.talk.Take
import app.lingo.speak.talk.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Runs [content] once the microphone may be used. */
@Composable
private fun WithMic(onLeave: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var ok by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        ok = it
        asked = true
    }
    if (ok) content() else {
        LaunchedEffect(Unit) { ask.launch(Manifest.permission.RECORD_AUDIO) }
        if (asked) MicNeeded(onLeave) { ask.launch(Manifest.permission.RECORD_AUDIO) } else Box(Modifier.fillMaxSize().background(L.c.bg))
    }
}

/** A lesson that changes while it runs (see core LessonFlow): mostly sentences, words only when needed. */
@Composable
fun LessonScreen(p: Profile, id: String, nav: NavHostController) {
    val kit = LocalKit.current
    val m by produceState<Pair<LearningModule, Int>?>(null, p.id, id) { value = kit.study.lessonAt(p, id) }
    m?.let { (lesson, from) -> WithMic({ nav.back() }) { Running(p, lesson, from, nav) } } ?: Box(Modifier.fillMaxSize().background(L.c.bg), Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun Running(p: Profile, m: LearningModule, from: Int, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember { Booth(kit, p) }
    val flow = remember { LessonFlow(m, kit.knowledge.connected, from = from) }
    val began = remember { kit.clock() }
    val teacher = remember { teacherOf(p) }
    val evidence = remember { ArrayList<Evidence>() }
    val scores = remember { ArrayList<Int>() }
    // What is on the screen. It changes in one go, and only when the answer before it is written down.
    var turn by remember { mutableStateOf(Turn(0, flow.current, null)) }
    var answered by remember { mutableIntStateOf(0) }
    var points by remember { mutableStateOf<Int?>(null) }
    var calling by remember { mutableStateOf(false) }
    suspend fun finish() = kit.study.finishLesson(p, m, evidence, scores, booth.spokenMs, flow.sentencesSaid, began, flow.owed)
    DisposableEffect(Unit) {
        onDispose {
            booth.close()
            kit.scope.launch { if (!kit.engines.busy) kit.engines.qwen.free() }
            // Left in the middle: what was done is kept, and the lesson goes on from here another day. It is asked for at once, so that
            // whoever opens the lesson again in this very moment waits for it. The last page is only an invitation: there it is done.
            if (turn.step != null && !calling && answered > 0) {
                val said = booth.spokenMs
                val over = turn.step?.kind == StepKind.MINI_CALL
                kit.scope.launch(start = CoroutineStart.UNDISPATCHED) { if (over) finish() else kit.study.leaveLesson(p, m, began, said) }
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { booth.hush() }
    LaunchedEffect(Unit) {
        kit.scope.launch { kit.engines.warmEars(); kit.engines.phones.warm() }
        kit.scope.launch { booth.wake(teacher) }
    }

    // A step leaves its evidence when the learner moves on, not at each recording: trying ten times is one occasion.
    fun advance(r: StepResult, found: List<Evidence>) {
        if (calling) return
        booth.hush()
        evidence += found
        r.score?.takeIf { r.key == null || r.key == KeyWord.Verdict.SAID }?.let { scores += it }
        val following = Turn(turn.number + 1, flow.next(r), flow.remark)
        answered++
        if (following.step == null) {
            turn = following
            // Whoever closes the screen at this moment has still finished the lesson.
            scope.launch { points = kit.scope.async { finish() }.await() }
            return
        }
        // Written down first, and only then does the next question come in: whoever loses the phone now loses nothing.
        val draft = LessonDraft(flow.next, evidence.toList(), scores.toList(), booth.spokenMs, flow.sentencesSaid.toSet(), flow.owed.toSet(), kit.clock())
        val kept = kit.scope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { kit.study.keepLesson(p, m, began, draft) }.onFailure { BlackBox.note("a aula em curso", it) } }
        scope.launch {
            kept.await()
            turn = following
        }
    }
    BackHandler { nav.back() }

    val still = LocalStill.current
    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            RoundButton(Icons.Close, "Sair da aula") { nav.back() }
            Meter(if (turn.step == null) 1f else flow.progress, Modifier.weight(1f))
        }
        // One step goes out on the left while the next comes in on the right, and the last page comes like any other.
        AnimatedContent(turn, Modifier.weight(1f), transitionSpec = { slide(on = true, still) }, contentKey = { it.number }, label = "step") { (_, now, remark) ->
            if (now == null) return@AnimatedContent LessonDone(m, scores, points, remember { LessonEnd(flow.owed.toList(), flow.unheard.size) }) { nav.back() }
            StepView(now, remark, m, p, teacher, booth, onNext = ::advance, onCall = {
                if (!calling) {
                    calling = true
                    scope.launch {
                        val call = kit.study.call(p).copy(focusSkillIds = listOf(m.skillId))
                        // Whoever goes back at this moment has still finished the lesson.
                        points = kit.scope.async { finish() }.await()
                        nav.navigate(ringing(call)) { popUpTo<Lesson> { inclusive = true } }
                    }
                }
            })
        }
    }
}

/** What is on the screen of a lesson: the step, null at the end, and why it comes now. */
private data class Turn(val number: Int, val step: Step?, val remark: String?)

/** How it went, and what comes back, sentence by sentence. The button stays below, also when the letters are large. */
@Composable
private fun LessonDone(m: LearningModule, scores: List<Int>, points: Int?, end: LessonEnd, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            ScoreRing(scores.takeIf { it.isNotEmpty() }?.average()?.toInt(), size = 168.dp)
            Text(m.title, style = T.title, color = L.c.ink, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
            Text(end.line, style = T.body, color = L.c.soft, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            if (end.back.isNotEmpty()) Panel(Modifier.padding(top = 12.dp), pad = 16.dp) { end.back.forEachIndexed { i, s -> Text("“$s”", style = T.strong, modifier = Modifier.padding(top = if (i == 0) 0.dp else 8.dp)) } }
            end.note?.let { Text(it, style = T.body, color = L.c.soft, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp)) }
        }
        BigButton(if (points == null) "Guardando…" else "Fechar  (+$points)", Modifier.fillMaxWidth().padding(vertical = 14.dp), enabled = points != null, onClick = onClose)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepView(s: Step, remark: String?, m: LearningModule, p: Profile, teacher: Person, booth: Booth, onNext: (StepResult, List<Evidence>) -> Unit, onCall: () -> Unit) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val ready = settled(s)
    var left by remember { mutableStateOf(false) }
    // "Seguir" and "Pular" are in the same place: the second half of a double tap may not skip a sentence nobody has seen.
    fun go(r: StepResult, found: List<Evidence>) {
        if (left || !ready()) return
        left = true
        onNext(r, found)
    }
    val state by booth.state.collectAsStateWithLifecycle()
    val hearing by booth.hearing.collectAsStateWithLifecycle()
    val problem by booth.problem.collectAsStateWithLifecycle()
    val takes = remember { mutableStateListOf<Take>() }
    // A try that nobody can judge changes nothing: the last one that could be stays on the screen, and stays the one that counts.
    val at = takes.indexOfLast { it.counts }.let { if (it < 0) takes.lastIndex else it }
    val take = takes.getOrNull(at)
    val unsure = takes.lastOrNull()?.takeIf { !it.counts }
    var silent by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var shown by remember { mutableStateOf(!s.earFirst) }
    val read = shown || takes.any { it.tells }
    // What has to be remembered stays hidden until a try says something about it: after noise it is still to be remembered.
    val hidden = s.kind == StepKind.RECALL || s.kind == StepKind.GAP || s.veil > 0
    val told = takes.firstOrNull { it.tells }
    var gaveUp by remember { mutableStateOf(false) }
    val open = !hidden || gaveUp || told != null
    val setting = if (s.kind == StepKind.WORDS || s.kind == StepKind.CHUNK) Setting.DRILL else if (s.kind == StepKind.ANSWER) Setting.CONVERSATION else Setting.READING

    // At normal speed the voice says what is written under the sentence, "didja see it?"; slowly it says every word.
    val melted by remember(p.id) { kit.settings.melted(p.id) }.collectAsStateWithLifecycle(true)
    fun say(text: String = s.text, slow: Boolean = s.slow, by: Person? = null) {
        if (left) return
        job?.cancel()
        booth.hush()
        // The teacher gives way to somebody whose voice reads this very sentence right; it has to be heard in any case.
        val who = by ?: kit.saying.example(teacher, text, p.isChild) ?: teacher
        val natural = melted && !slow && s.kind != StepKind.LISTEN_PICK && s.kind != StepKind.WORDS
        job = scope.launch { booth.say(who, text, slow, natural) }
    }
    fun mine(t: Take, from: Int = 0, to: Int = Int.MAX_VALUE) {
        if (left) return
        job?.cancel()
        booth.hush()
        job = scope.launch { booth.playMine(EvenVolume.of(t.pcm, MIC_RATE), from, to) }
    }
    // One thing at a time about the melody, and only in lessons about it.
    val rhythm: ((SentencePlan) -> String)? = remember(m.skillId) {
        when (m.skillId) {
            "mel.question", "mel.statement" -> { plan -> plan.groups.lastOrNull()?.tune?.hint.orEmpty() }
            "mel.expressive", "mel.slow", "mel.fast", "mel.pauses" -> { plan -> plan.hint }
            else -> null
        }
    }
    fun listen() {
        if (left) return
        if (booth.state.value == Booth.State.LISTENING) return booth.done() // what is, not what the screen still shows
        job?.cancel()
        booth.hush()
        silent = false
        job = scope.launch {
            val gap = s.options.firstOrNull()?.takeIf { s.kind == StepKind.GAP }
            // A round of words is written with commas that nobody says. In a sentence a comma is a pause, and no two words are joined across it.
            val t = booth.take(if (s.kind == StepKind.ANSWER) null else if (s.kind == StepKind.WORDS) s.text.replace(",", "") else s.text, s.answer.takeIf { gap != null }, gap?.let { SpokenText.words(it.substringBefore("____")).size })
            if (t != null) {
                takes += t
                if (t.counts) confirmed = false
            } else {
                silent = booth.problem.value == null
            }
        }
    }
    /** What all the tries at this step say together: the sounds of each one, and whether the form asked for was found. */
    fun evidence(): List<Evidence> {
        val now = kit.clock()
        val keys = takes.mapIndexed { i, t -> EvidenceMaker.fromKey(m.skillId, t.key, t.heard, s.text, setting, now, confirmed && i == at) }
        return EvidenceMaker.occasion(takes.map { booth.evidence(it, setting) }.filter { it.isNotEmpty() }) + EvidenceMaker.occasion(keys.filter { it.isNotEmpty() })
    }
    // Whoever understands well in silence trains the ear where people really talk.
    val place = remember { if (s.kind == StepKind.LISTEN_PICK && p.level >= 2.5) listOf(Place.CAFE, Place.STREET, Place.STATION, Place.RESTAURANT, Place.PARK, Place.AIRPORT, Place.SUPERMARKET).random() else null }
    val chosen by remember(p.id) { kit.settings.noise(p.id) }.collectAsStateWithLifecycle(null)
    val noise = chosen ?: Noise.forLevel(p.level, p.isChild)
    if (place != null && noise != Noise.OFF) DisposableEffect(noise, picked == null) {
        if (picked == null) kit.ambience.start(place, noise)
        onDispose { kit.ambience.stop() }
    }
    // What should be heard before being said is played by itself, as a teacher would.
    LaunchedEffect(Unit) { if (s.kind in setOf(StepKind.LISTEN_PICK, StepKind.CHUNK, StepKind.LINKED, StepKind.SHADOW, StepKind.WORDS)) say() }

    val listening = state == Booth.State.LISTENING || state == Booth.State.JUDGING
    // What became of a sentence stands where the sentence stood. Whoever says it again reads it again, with the one thing to mind below it.
    val judged = take?.takeIf { it.assessed != null && s.kind != StepKind.ANSWER }
    val hint = remember(judged) { judged?.let { hint(it, s, m.skillId, kit.knowledge) } }
    // The sound that was told about in an earlier try, and another sentence with it, for when it comes out (P1-08).
    var elsewhere by remember { mutableStateOf<Pair<SoundIssue, BankSentence>?>(null) }
    LaunchedEffect(hint) {
        val about = hint?.sound ?: return@LaunchedEffect
        // Looked for while the learner says it again: the next try does not stop that.
        scope.launch { elsewhere = kit.study.elsewhere(p, about)?.let { about to it } }
    }
    val page = rememberScrollState()
    LaunchedEffect(listening, takes.size) { page.scrollTo(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(page)) {
            if (remark != null && (judged == null || listening)) Text(remark, style = T.label, color = L.c.accent, modifier = Modifier.padding(top = 10.dp))
            if (judged == null || listening) Text(if (s.veil >= Veil.MOST) "Agora de cabeça" else if (s.veil > 0) "Com menos texto" else title(s.kind, m), style = T.title, color = L.c.ink, modifier = Modifier.padding(top = 10.dp, bottom = 14.dp))
            if (judged != null && !listening) {
                Result(judged, s.text, hint, teacher, p.isChild, Modifier.padding(top = 6.dp), onSay = { who, text, slow -> say(text, slow, who) }, onHearMe = { a, b -> mine(judged, a, b) }) {
                    if (judged.key != null) FormFound(judged, s, Modifier.padding(top = 10.dp)) { said -> takes[at] = judged.confirmed(said); confirmed = true }
                }
            } else when (s.kind) {
                StepKind.LEARN -> {
                    Text(m.skill.problem, style = T.body, color = L.c.soft)
                    Panel(Modifier.padding(vertical = 14.dp), color = L.c.accentSoft) { Text(s.hint ?: m.skill.howTo, style = T.strong) }
                    Sentence(kit, s, p.id, rhythm)
                    val word = s.words.firstOrNull()?.takeIf { m.skillId == "mel.stress" }
                    if (word == null) QuietButton("Ouvir", Modifier.padding(top = 12.dp), Icons.Sound) { say() }
                    // The word in the sentence it was met in: both can be heard, and the sentence comes first.
                    else StrongCard(remember(word, s.text) { kit.saying.reading(word, s.text) }, teacher, p.isChild, Modifier.padding(top = 18.dp), s.text) { who, text, slow -> say(text, slow, who) }
                    if (m.skillId == "mel.expressive") FocusCard(remember { FocusPair.all.random() }, Modifier.padding(top = 18.dp))
                    val chips = s.chips.ifEmpty { s.words }
                    if (chips.isNotEmpty() && word == null) FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { chips.forEach { w -> Choice(w, false, icon = Icons.Sound) { say(w) } } }
                    m.examples.firstOrNull()?.let { e -> Text(if (e.sentence == null) "Você disse: ${e.said}" else "Escapou em “${e.said}”, quando você disse: ${e.sentence}", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 18.dp)) }
                }
                StepKind.LISTEN_PICK -> {
                    if (place != null && noise != Noise.OFF) Text("Agora com barulho de verdade: ${place.title}.", style = T.body, color = L.c.soft, modifier = Modifier.padding(bottom = 12.dp))
                    QuietButton("Ouvir de novo", icon = Icons.Sound) { say() }
                    Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp)) {
                        s.options.forEach { o ->
                            val right = o == s.answer
                            val color = if (picked == null) L.c.surface else if (right) L.c.goodSoft else if (o == picked) L.c.missSoft else L.c.surface
                            Panel(onClick = { if (picked == null) picked = o else say(o) }, color = color) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(o, style = T.speech, modifier = Modifier.weight(1f))
                                    if (picked != null && (right || o == picked)) Icon(if (right) Icons.Check else Icons.Close, if (right) "certa" else "não foi esta", Modifier.size(24.dp), if (right) L.c.good else L.c.miss)
                                }
                            }
                        }
                    }
                    if (picked != null) Text(if (picked == s.answer) "Isso! Ouvido afiado." else "Toque nas duas e compare.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 12.dp))
                }
                StepKind.RECALL -> {
                    Text(s.translation.orEmpty(), style = T.speech, color = L.c.ink)
                    Text(if (open) s.text else s.hint.orEmpty(), style = if (open) T.speech else T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp))
                    if (!open) QuietButton("Mostrar a frase", Modifier.padding(top = 12.dp)) { gaveUp = true }
                }
                StepKind.GAP -> {
                    Text((if (open) s.text else s.options.first()) + (s.hint?.takeIf { !open }?.let { "  $it" } ?: ""), style = T.speech, color = L.c.ink)
                    s.translation?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
                }
                StepKind.FIX_SENTENCE -> {
                    Text(s.answer.orEmpty(), style = T.body, color = L.c.soft)
                    Text(s.text, style = T.speech, color = L.c.ink, modifier = Modifier.padding(top = 6.dp))
                    s.hint?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
                }
                StepKind.ANSWER -> {
                    Text(s.text, style = T.speech, color = L.c.ink)
                    Text("Responda com as suas palavras. Não existe resposta errada.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
                }
                StepKind.MINI_CALL -> {
                    Text(s.hint.orEmpty(), style = T.body, color = L.c.soft)
                    CallTeaser(teacher)
                }
                StepKind.SAY_SENTENCE if (!open) -> {
                    val left = remember(s) { Veil.of(s.text, s.veil) }
                    Text(left, style = T.speech, color = L.c.ink, modifier = Modifier.semantics { contentDescription = "Frase com palavras escondidas: " + left.replace(Regex("${Veil.GAP}+"), "…") })
                    s.translation?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
                    QuietButton("Mostrar a frase", Modifier.padding(top = 12.dp)) { gaveUp = true }
                }
                StepKind.SHADOW if (!read) -> {
                    Text("Ouça sem ler. O que ela disse?", style = T.speech, color = L.c.ink)
                    QuietButton("Mostrar a frase", Modifier.padding(top = 12.dp)) { shown = true }
                }
                else -> {
                    if (s.kind == StepKind.WORDS) Text(highlighted(s.words.joinToString("   "), emptyList(), kit.saying.stress), style = T.speech, color = L.c.ink) else Sentence(kit, s, p.id, rhythm)
                    s.translation?.takeIf { s.kind != StepKind.CHUNK }?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
                    s.hint?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
                }
            }
            if (s.kind !in setOf(StepKind.LEARN, StepKind.LISTEN_PICK, StepKind.MINI_CALL)) {
                if (listening && hint?.todo != null) Text(hint.todo!!, style = T.strong, color = L.c.ink, modifier = Modifier.padding(top = 12.dp))
                // The words can tell whether the form was right, also when the sounds cannot be judged.
                val form = take?.takeIf { it.key != null && it.assessed == null && !listening }
                if (form != null) {
                    FormFound(form, s, Modifier.padding(top = 14.dp)) { said -> takes[at] = form.confirmed(said); confirmed = true }
                    (form.speech as? SpeechAssessment.NotAssessed)?.let { Text(it.reason.message() + " Por isso não há nota para os sons.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 6.dp)) }
                }
                if (unsure != null && !listening) Unsure(unsure, stays = take?.counts == true, Modifier.padding(top = 14.dp))
                if (open) Buttons(Modifier.padding(top = 14.dp)) {
                    QuietButton(if (judged != null && !listening) "A frase" else "Ouvir", icon = Icons.Sound) { say(slow = false) }
                    QuietButton("Devagar") { say(slow = true) }
                }
                if (s.kind == StepKind.ANSWER && take?.counts == true) Outcome(take, teacher, p.isChild, Modifier.padding(top = 18.dp), onSay = { who, text, slow -> say(text, slow, who) }, onHearMe = { a, b -> mine(take, a, b) })
                // The first and the last try next to each other: hearing the difference teaches more than a number.
                val heard = takes.filter { it.assessed != null }
                if (heard.size >= 2 && s.kind != StepKind.ANSWER && !listening) Compare(heard.first(), heard.last(), kit.knowledge.connected, Modifier.padding(top = 18.dp)) { t -> mine(t) }
            }
            Spacer(Modifier.height(20.dp))
        }
        when (s.kind) {
            StepKind.LEARN -> BigButton("Entendi", Modifier.fillMaxWidth().padding(vertical = 14.dp)) { go(StepResult(), emptyList()) }
            StepKind.LISTEN_PICK -> BigButton("Continuar", Modifier.fillMaxWidth().padding(vertical = 14.dp), enabled = picked != null) {
                go(StepResult(), listOf(Evidence(m.skillId, if (picked == s.answer) 1.0 else 0.0, 0.4, Setting.LISTENING, kit.clock(), sentence = s.answer)))
            }
            StepKind.MINI_CALL -> Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
                BigButton("Ligar agora", Modifier.fillMaxWidth(), Icons.Call, onClick = onCall)
                QuietButton("Terminar por aqui", Modifier.fillMaxWidth()) { go(StepResult(skipped = true), emptyList()) }
            }
            else -> SayBar(state, hearing.level, takes.isNotEmpty(), silent, problem, onMic = ::listen, onNext = {
                val t = take
                if (t == null) go(StepResult(skipped = true), emptyList()) else go(StepResult(t.score, t.weak, t.grammar?.model, t.heard, key = t.key, apart = t.links(kit.knowledge.connected)?.apart.orEmpty().map { it.first to it.second }, elsewhere = elsewhere?.takeIf { (told, _) -> t.assessed?.let { Elsewhere.cameOut(told, it) } == true }?.second, read = hidden && (gaveUp || told != null && (told.score ?: 0) < LessonFlow.CLOSE), other = t.score == null && t.tells), evidence())
            })
        }
    }
}

@Composable
private fun CallTeaser(p: Person) {
    Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.verticalGradient(p.skyNow()))) { PersonFace(p, Modifier.fillMaxSize()) }
        Column(Modifier.padding(start = 16.dp)) {
            Text(p.name, style = T.heading, color = L.c.ink)
            Text("${p.city}, ${p.job}", style = T.body, color = L.c.soft)
        }
    }
}

private fun title(k: StepKind, m: LearningModule): String = when (k) {
    StepKind.LEARN -> m.title
    StepKind.LISTEN_PICK -> "Qual você ouviu?"
    StepKind.WORDS -> "Sinta o som"
    StepKind.CHUNK -> "Só este pedaço"
    StepKind.SAY_SENTENCE -> "Diga a frase"
    StepKind.LINKED -> "Agora emendando"
    StepKind.SHADOW -> "Imite a melodia"
    StepKind.FIX_SENTENCE -> "A sua frase, redonda"
    StepKind.GAP -> "Complete falando"
    StepKind.RECALL -> "Como se diz?"
    StepKind.ANSWER -> "Sua vez"
    StepKind.MINI_CALL -> "Use de verdade"
}

/** Whoever teaches says what is written under the sentence. */
private fun teacherOf(p: Profile): Person = People.cast.filter { (p.isChild || !it.child) && Voices.ability(it.id).melts }.random()

/**
 * A sentence as it is said: the strong syllable of each word stands out, arcs show which words stick together, and, if wanted, what melts is written below.
 *
 * @param rhythm for lessons about the melody of a sentence: what is weak in it steps back, one word stands out, and one thing to do is said about it
 */
@Composable
internal fun Sentence(kit: Kit, s: Step, profile: Long, rhythm: ((SentencePlan) -> String)? = null) {
    val melted by remember(profile) { kit.settings.melted(profile) }.collectAsStateWithLifecycle(true)
    val f = remember(s.text) { kit.knowledge.connected.of(s.text) }
    val plan = remember(s.text, rhythm != null) { if (rhythm != null) kit.saying.planner.of(s.text) else null }
    Text(highlighted(s.spoken ?: f.marked, s.words, kit.saying.stress, plan), style = T.speech, color = L.c.ink, modifier = Modifier.semantics { contentDescription = f.aloud(s.text) + plan?.aloud?.takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty() })
    val todo = plan?.let { rhythm!!(it) }.orEmpty()
    if (todo.isNotEmpty() && s.hint == null) Text(todo, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
    if (ConnectedSpeech.BREATH in (s.spoken ?: f.marked)) Text("A barra | é um bom lugar para respirar.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
    val sounds = f.voiced.takeIf { melted }
    if (sounds != null) Text("Na fala: $sounds", style = T.strong, color = L.c.soft, modifier = Modifier.padding(top = 10.dp))
}

/** For whoever listens to the screen: an arc and capitals say nothing to them, so the pairs that stick together are named. */
internal fun SpokenForm.aloud(text: String): String {
    val pairs = links.take(3).joinToString(", ") { "“${words[it.after]} ${words[it.after + 1]}”" }
    return if (pairs.isEmpty()) text else "$text Ligue as palavras: $pairs."
}

/** @param plan how the sentence is said, for lessons about its melody: what is weak steps back, and one word stands out */
@Composable
private fun highlighted(text: String, words: List<String>, stress: Stress, plan: SentencePlan? = null): AnnotatedString {
    val c = L.c
    // The microphone redraws the screen thirty times a second; the dictionary is asked once.
    return remember(text, words, plan, c) { marked(text, words, stress, c, plan) }
}

internal fun marked(text: String, words: List<String>, stress: Stress, c: Palette, plan: SentencePlan? = null) = buildAnnotatedString {
    val low = words.map { it.lowercase() }.toSet()
    val strong = SpanStyle(color = c.accent, fontWeight = FontWeight.Bold, fontSize = 1.12.em)
    // Each word as it is said here: "please reCORD it", but "I kept a REcord".
    val readings = stress.inSentence(text)
    var at = 0
    for ((i, m) in ConnectedSpeech.word.findAll(text).withIndex()) {
        val gap = text.substring(at, m.range.first)
        if (ConnectedSpeech.JOIN in gap) withStyle(SpanStyle(color = c.accent, fontWeight = FontWeight.Bold)) { append(gap) }
        else if (ConnectedSpeech.BREATH in gap) withStyle(SpanStyle(color = c.soft)) { append(gap) }
        else append(gap)
        val w = m.value
        val force = plan?.words?.getOrNull(i)?.force
        val trained = w.lowercase() in low || i == plan?.focus
        val syllable = (readings[i] as? StressReading.Known)?.stress?.letters
        when {
            force == Force.WEAK -> withStyle(SpanStyle(color = c.soft, fontSize = 0.9.em)) { append(w) }
            // GEnius: larger, bold, in colour and in capitals, so it does not depend on seeing the colour.
            syllable != null -> withStyle(SpanStyle(fontWeight = if (trained) FontWeight.Bold else null, textDecoration = if (trained) TextDecoration.Underline else null)) {
                append(w.substring(0, syllable.first))
                withStyle(strong) { append(w.substring(syllable).uppercase()) }
                append(w.substring(syllable.last + 1))
            }
            trained -> withStyle(SpanStyle(color = c.accent, fontWeight = FontWeight.Bold, textDecoration = if (plan != null) TextDecoration.Underline else null)) { append(w) }
            else -> append(w)
        }
        at = m.range.last + 1
    }
    append(text.substring(at))
}

/** The one thing to say about a try. Where a form was asked for, its absence is that thing, and a doubt about it comes first. */
private fun hint(t: Take, s: Step, skill: String, k: Knowledge): OneHint? =
    if (t.key == KeyWord.Verdict.MISSED || t.key == KeyWord.Verdict.UNSURE) null
    else OneHint.of(s.text, t.assessed!!, t.missing, t.links(k.connected), linking = s.kind == StepKind.LINKED || skill == "mel.link", about = skill, another = k.another::of)

/** The mark of a try, in a word and, for who wants it, in a number; and the learner's own voice next to it. */
@Composable
private fun Verdict(t: Take, a: SpeechAssessment.Assessed, onHearMe: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Good sounds do not make up for the wrong form: a big green number would say that they do.
        if (t.key == null || t.key == KeyWord.Verdict.SAID) {
            if (LocalNumbers.current) Text("${t.score}", style = T.number, color = scoreColor(t.score), modifier = Modifier.padding(end = 12.dp))
            Text(verdict(t.score!!), style = T.heading, color = if (LocalNumbers.current) L.c.ink else scoreColor(t.score), modifier = Modifier.weight(1f))
        } else {
            Text("Sons da frase: ${mark(a.scores.overall)}", style = T.strong, color = L.c.soft, modifier = Modifier.weight(1f))
        }
        RoundButton(Icons.Play, "Ouvir minha voz", size = 48.dp, onClick = onHearMe)
    }
}

/**
 * What became of a sentence, in the place where it stood: its words with their marks, and one thing to do about them. The piece that
 * matters can be heard by itself, from the voice and from the learner. Whatever else there is to know about a word is told when it is
 * touched, in the same place too.
 *
 * @param form for an exercise that asked for a form: whether it came out
 */
@Composable
private fun Result(t: Take, text: String, hint: OneHint?, voice: Person, child: Boolean, modifier: Modifier = Modifier, onSay: (Person?, String, Boolean) -> Unit, onHearMe: (Int, Int) -> Unit, form: @Composable () -> Unit = {}) {
    val a = t.assessed ?: return
    var open by remember(t) { mutableStateOf<Int?>(null) }
    val connected = LocalKit.current.knowledge.connected
    val links = remember(a) { LinksHeard.of(connected, a) }
    Column(modifier) {
        Verdict(t, a) { onHearMe(0, Int.MAX_VALUE) }
        SpokenLine(a.words, a.text, Modifier.padding(top = 6.dp), open ?: hint?.word, links.byWord) { open = if (open == it) null else it }
        form()
        val i = open
        if (i != null) WordAgain(a, i, text, voice, child, Modifier.padding(top = 10.dp), { who, x, slow -> onSay(who, x, slow) }) { onHearMe(a.words[i].startMs, a.words[i].endMs) }
        else if (hint != null) Hint(hint, a, Modifier.padding(top = 10.dp), onSay, onHearMe)
        else if (t.key == null || t.key == KeyWord.Verdict.SAID) Linked(links, Modifier.padding(top = 8.dp))
    }
}

/** One thing, and the few words it is about. It comes into sight by itself, however large the letters are. */
@Composable
private fun Hint(h: OneHint, a: SpeechAssessment.Assessed, modifier: Modifier = Modifier, onSay: (Person?, String, Boolean) -> Unit, onHearMe: (Int, Int) -> Unit) {
    val here = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(h, size) {
        if (size == IntSize.Zero) return@LaunchedEffect
        // The page goes to its beginning first, see [StepView].
        withFrameNanos { }
        here.bringIntoView()
    }
    Panel(modifier.onSizeChanged { size = it }.bringIntoViewRequester(here), pad = 16.dp) {
        Text(h.say, style = T.strong)
        h.todo?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 3.dp)) }
        h.piece?.let { piece ->
            Buttons(Modifier.padding(top = 12.dp)) {
                QuietButton("“$piece”", Modifier.semantics { contentDescription = "Ouvir só “$piece”" }, Icons.Sound) { onSay(null, piece, false) }
                h.words?.let { w -> QuietButton("Eu, aqui", Modifier.semantics { contentDescription = "Ouvir como eu disse “$piece”" }, Icons.Play) { onHearMe(a.words[w.first].startMs, a.words[w.last].endMs) } }
            }
        }
    }
}

/** Nobody can say anything about this try, so nothing has happened. @param stays there is an earlier one, and it still counts */
@Composable
private fun Unsure(t: Take, stays: Boolean, modifier: Modifier = Modifier) {
    val here = remember { BringIntoViewRequester() }
    LaunchedEffect(t) { withFrameNanos { }; here.bringIntoView() }
    Panel(modifier.bringIntoViewRequester(here), color = L.c.closeSoft, pad = 16.dp) {
        Text((t.speech as? SpeechAssessment.NotAssessed)?.reason?.message() ?: "Não ouvi nada. Tente de novo.", style = T.strong)
        if (t.heard.isNotBlank()) Text("Ouvi: ${t.heard}", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        Text(if (stays) "Esta não contou. A de antes continua valendo." else "Não conta como erro. Tente de novo quando quiser.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Whether the form the exercise asked for came out. When the app cannot tell, it asks instead of deciding. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormFound(t: Take, s: Step, modifier: Modifier = Modifier, onSaid: (Boolean) -> Unit) {
    val right = s.answer.orEmpty()
    when (t.key) {
        KeyWord.Verdict.SAID -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Check, null, Modifier.size(24.dp), L.c.good)
            Text("Forma certa: “$right”.", style = T.heading, color = L.c.ink, modifier = Modifier.padding(start = 8.dp))
        }
        KeyWord.Verdict.MISSED -> Column(modifier) {
            Text(t.instead?.let { "Ouvi “$it” no lugar de “$right”." } ?: "Faltou “$right”.", style = T.heading, color = L.c.miss)
            Text("O resto da frase não muda isso: tente de novo com “$right”.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
        }
        KeyWord.Verdict.UNSURE -> Panel(modifier, color = L.c.closeSoft) {
            Text("Fiquei na dúvida. O que você disse?", style = T.strong)
            FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                Choice(right, false) { onSaid(true) }
                Choice((t.instead ?: Verbs.base(right)).takeIf { !it.equals(right, true) } ?: "Outra coisa", false) { onSaid(false) }
            }
        }
        null -> Unit
    }
}

/** What became of the words that could touch. Said only when the sound could decide; one tip at a time. */
@Composable
internal fun Linked(links: LinksHeard, modifier: Modifier = Modifier) {
    if (links.decided == 0) return
    Column(modifier) {
        Text(if (links.apart.isEmpty()) (if (links.joined == 1) "Ligação feita: uma palavra entrou na outra." else "As ${links.joined} ligações saíram juntas.") else "Ligações: ${links.joined} de ${links.decided} juntas.", style = T.label, color = L.c.ink)
        links.apart.firstOrNull()?.let { l -> Text("“${l.first}” e “${l.second}” saíram separadas. ${l.link.hint}", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp)) }
    }
}

/** What changed between the first try and the last one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Compare(first: Take, last: Take, connected: ConnectedSpeech, modifier: Modifier = Modifier, onHear: (Take) -> Unit) {
    val (a, b) = remember(first, last) { first.links(connected) to last.links(connected) }
    Column(modifier) {
        val links = if (a != null && b != null && a.decided >= 2 && b.decided >= 2 && b.joined != a.joined) " Palavras juntas: ${a.joined} de ${a.decided} na primeira, ${b.joined} de ${b.decided} agora." else ""
        val (was, now) = first.score?.let { mark(it) } to last.score?.let { mark(it) }
        val marks = if (was != null && now != null && was != now) "Primeira vez $was, agora $now." else ""
        if ((marks + links).isNotBlank()) Text((marks + links).trim(), style = T.label, color = L.c.soft)
        Buttons(Modifier.padding(top = 8.dp)) {
            QuietButton("Minha primeira", icon = Icons.Play) { onHear(first) }
            QuietButton("Minha última", icon = Icons.Play) { onHear(last) }
        }
    }
}

/** What became of a free answer, below the question: the sentence itself carries the marks. @param voice whom the words are heard from, @param onSay says a text as somebody, slowly if wanted */
@Composable
private fun Outcome(t: Take, voice: Person, child: Boolean, modifier: Modifier = Modifier, onSay: (Person, String, Boolean) -> Unit, onHearMe: (Int, Int) -> Unit) {
    var open by remember(t) { mutableStateOf<Int?>(null) }
    val knowledge = LocalKit.current.knowledge
    val connected = knowledge.connected
    Panel(modifier) {
        val a = t.assessed
        // What was wrong with the words comes before how they sounded: one thing at a time.
        val wrong = t.grammar?.takeIf { !it.isCorrect }
        if (a == null) {
            Text((t.speech as? SpeechAssessment.NotAssessed)?.reason?.message() ?: "Não ouvi nada. Tente de novo.", style = T.strong)
            if (t.heard.isNotBlank()) Text("Ouvi: ${t.heard}", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        } else {
            Verdict(t, a) { onHearMe(0, Int.MAX_VALUE) }
            val links = remember(a) { LinksHeard.of(connected, a) }
            SpokenLine(a.words, a.text, Modifier.padding(top = 6.dp), open, links.byWord) { open = if (open == it) null else it }
            // The whole sentence is no example here: a free answer may be a wrong one.
            open?.let { i -> WordAgain(a, i, null, voice, child, Modifier.padding(top = 10.dp), onSay) { onHearMe(a.words[i].startMs, a.words[i].endMs) } }
            if (open == null && wrong == null) remember(t) { OneHint.of(a.text, a, emptyList(), links, another = knowledge.another::of) }?.let { h ->
                Text(h.say, style = T.strong, modifier = Modifier.padding(top = 10.dp))
                h.todo?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 3.dp)) }
            } ?: Linked(links, Modifier.padding(top = 8.dp))
        }
        wrong?.let { Correction(it, Modifier.padding(top = 14.dp)) }
    }
}

/** @param done something was said already; @param silent nobody spoke after the last tap, and that is no mistake */
@Composable
private fun SayBar(state: Booth.State, level: Float, done: Boolean, silent: Boolean, problem: String?, onMic: () -> Unit, onNext: () -> Unit) {
    val listening = state == Booth.State.LISTENING
    val s by animateFloatAsState(if (listening) 1f + level * 0.22f else 1f, tween(90), label = "mic")
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            when (state) {
                Booth.State.LISTENING -> "Ouvindo. Toque quando terminar."
                Booth.State.JUDGING -> "Escutando com atenção…"
                else -> problem ?: if (silent) "Não ouvi nada. Toque e fale quando quiser." else if (done) "Quer tentar de novo?" else "Toque e fale"
            },
            style = T.label, color = if (problem != null && state == Booth.State.IDLE) L.c.miss else L.c.soft, textAlign = TextAlign.Center,
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(82.dp).scale(s).clip(CircleShape).background(if (listening) L.c.good else L.c.accent).clickable(enabled = state != Booth.State.JUDGING, role = Role.Button, onClick = onMic), Alignment.Center) {
                if (state == Booth.State.JUDGING) CircularProgressIndicator(Modifier.size(30.dp), L.c.onAccent) else Icon(if (listening) Icons.Stop else Icons.Mic, if (listening) "Terminei" else "Falar", Modifier.size(36.dp), L.c.onAccent)
            }
            Box(Modifier.weight(1f).heightIn(min = 58.dp), Alignment.CenterEnd) { if (!listening && state != Booth.State.JUDGING) QuietButton(if (done) "Seguir" else "Pular", oneLine = true, onClick = onNext) }
        }
    }
}

/** Sentences coming back on the right day. A hard word always returns inside a new sentence. */
@Composable
fun ReviewScreen(p: Profile, nav: NavHostController) = WithMic({ nav.back() }) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember { Booth(kit, p) }
    val teacher = remember { teacherOf(p) }
    val tasks by produceState<List<ReviewTask>?>(null) { value = kit.study.reviews(p) }
    val sitting = remember { kit.scope.async(start = CoroutineStart.LAZY) { kit.study.beginReviews(p) } }
    var i by remember { mutableIntStateOf(0) }
    var counted by remember { mutableIntStateOf(0) }
    var points by remember { mutableStateOf<Int?>(null) }
    var writing by remember { mutableStateOf<Deferred<Unit>?>(null) }
    DisposableEffect(Unit) {
        kit.scope.launch { booth.wake(teacher) }
        onDispose {
            booth.close()
            kit.scope.launch { if (!kit.engines.busy) kit.engines.qwen.free() }
            // What was said counts, also when the rest waits for another time, and when it is still being written down.
            val last = writing
            val said = booth.spokenMs
            if (points == null && last != null) kit.scope.launch {
                runCatching { last.await() }
                if (sitting.isCompleted) kit.study.leaveReviews(p, sitting.await(), said)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { booth.hush() }

    val still = LocalStill.current
    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().navigationBarsPadding()) {
        val list = tasks
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            RoundButton(Icons.Close, "Sair") { nav.back() }
            Meter(if (list.isNullOrEmpty()) 1f else i / list.size.toFloat(), Modifier.weight(1f))
        }
        if (list != null) AnimatedContent(i, Modifier.weight(1f), transitionSpec = { slide(on = true, still) }, label = "review") { k ->
            if (k >= list.size) {
                LaunchedEffect(Unit) { points = if (counted == 0) 0 else kit.study.finishReviews(p, sitting.await(), counted, booth.spokenMs) }
                ReviewsDone(list.size, counted) { nav.back() }
            } else {
                ReviewStep(p, list[k], teacher, booth) { attempt, speech ->
                    // Written down first, and only then does the next sentence come in.
                    kit.scope.async { kit.study.reviewed(p, list[k], attempt, speech, if (attempt is Attempt.Scored) sitting.await() else null, booth.spokenMs) }.also { writing = it }.await()
                    if (attempt is Attempt.Scored) counted++
                    i++
                }
            }
        }
    }
}

@Composable
private fun ReviewsDone(all: Int, counted: Int, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            val left = all - counted
            Text(if (all == 0) "Nada para hoje" else if (left == 0) "Tudo em dia" else "Por hoje é isso", style = T.hero, color = L.c.ink, textAlign = TextAlign.Center)
            Text(if (left > 0) (if (left == 1) "Uma frase ficou sem avaliação e continua na fila, como estava." else "$left frases ficaram sem avaliação e continuam na fila, como estavam.") else "As frases voltam sozinhas quando você estiver quase esquecendo.", style = T.body, color = L.c.soft, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 12.dp))
        }
        BigButton("Fechar", Modifier.fillMaxWidth().padding(vertical = 14.dp), onClick = onClose)
    }
}

/** One sentence that came back. @param onDone waits until everything is written down */
@Composable
private fun ReviewStep(p: Profile, t: ReviewTask, teacher: Person, booth: Booth, onDone: suspend (Attempt, SpeechAssessment?) -> Unit) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    // As in a lesson: a try that nobody can judge changes nothing.
    var take by remember { mutableStateOf<Take?>(null) }
    var unsure by remember { mutableStateOf<Take?>(null) }
    var silent by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(false) }
    // Trying to remember is what makes it stay: the Portuguese first, the English when it was said, or given up.
    var shown by remember { mutableStateOf(false) }
    // The only try that tells about memory: the first one that says anything, before the sentence could be read.
    var first by remember { mutableStateOf<Take?>(null) }
    val fix = t.row.kind == ReviewKind.FIX
    val hidden = !shown && first == null && (fix || t.translation != null)
    val recall = hidden && !fix
    val ready = settled(t)
    val state by booth.state.collectAsStateWithLifecycle()
    val hearing by booth.hearing.collectAsStateWithLifecycle()
    val problem by booth.problem.collectAsStateWithLifecycle()
    val listening = state == Booth.State.LISTENING || state == Booth.State.JUDGING
    val judged = take?.takeIf { it.assessed != null }
    val hint = remember(judged) { judged?.let { hint(it, Step(StepKind.SAY_SENTENCE, t.sentence), "", kit.knowledge) } }
    val page = rememberScrollState()
    LaunchedEffect(listening, take, unsure) { page.scrollTo(0) }
    fun say(who: Person?, text: String, slow: Boolean) {
        if (!left) scope.launch { booth.say(who ?: kit.saying.example(teacher, text, p.isChild) ?: teacher, text, slow) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(page)) {
            if (judged == null || listening) Text(if (fix) "Você disse assim um dia" else if (recall) "Como se diz?" else "Diga a frase", style = T.title, color = L.c.ink, modifier = Modifier.padding(vertical = 12.dp))
            if (judged != null && !listening) {
                Result(judged, t.sentence, hint, teacher, p.isChild, Modifier.padding(top = 6.dp), onSay = ::say, onHearMe = { a, b -> scope.launch { booth.playMine(EvenVolume.of(judged.pcm, MIC_RATE), a, b) } })
            } else if (fix) {
                Text(t.row.said.orEmpty(), style = T.speech, color = L.c.soft)
                Text(if (hidden) "Como fica certo?" else t.sentence, style = if (hidden) T.body else T.speech, color = L.c.ink, modifier = Modifier.padding(top = 10.dp))
                t.row.note?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp)) }
            } else if (recall) {
                Text(t.translation!!, style = T.speech, color = L.c.ink)
                val start = if (t.row.kind == ReviewKind.USE) "Use “${t.row.text}”." else "Comece com “${t.sentence.substringBefore(' ')}…”."
                Text("$start A frase tem ${t.sentence.count { it == ' ' } + 1} palavras.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
            } else {
                Text(highlighted(t.sentence, listOf(t.row.text), kit.saying.stress), style = T.speech, color = L.c.ink)
                t.translation?.let { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
            }
            if (listening && hint?.todo != null) Text(hint.todo!!, style = T.strong, color = L.c.ink, modifier = Modifier.padding(top = 12.dp))
            if (!listening) unsure?.let { Unsure(it, stays = take != null, Modifier.padding(top = 14.dp)) }
            if (hidden) QuietButton("Mostrar a frase", Modifier.padding(top = 14.dp)) { shown = true }
            else QuietButton("Ouvir", Modifier.padding(top = 14.dp), Icons.Sound) { say(null, t.sentence, false) }
            Spacer(Modifier.height(20.dp))
        }
        SayBar(state, hearing.level, take != null || unsure != null, silent, problem, onMic = {
            if (state == Booth.State.LISTENING) booth.done() else if (!left) scope.launch {
                silent = false
                val x = booth.take(t.sentence)
                if (x == null) silent = booth.problem.value == null else {
                    if (x.counts) take = x
                    unsure = x.takeIf { !it.counts }
                    if (hidden && !shown && x.tells) first = x
                }
            }
        }, onNext = {
            val x = take ?: unsure
            if (!left && ready()) scope.launch {
                left = true
                booth.hush()
                // Read from the screen it was not remembered, however well it was said; and whoever knew it at once may go on practising.
                val mark = first?.score ?: x?.score?.let { m -> if (shown || first != null) minOf(m, 71) else m }
                // Silence, noise and skipping say nothing about remembering: the sentence stays in the queue as it was.
                runCatching { onDone(if (x == null) Attempt.Skipped else if (mark == null) Attempt.NotAssessed else Attempt.Scored(mark), x?.speech) }.onFailure { left = false; if (it is CancellationException) throw it }
            }
        })
    }
}

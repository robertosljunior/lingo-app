package app.lingo.speak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lingo.core.learning.Begun
import app.lingo.core.learning.DayGoal
import app.lingo.core.learning.NextUp
import app.lingo.core.learning.PlanItem
import app.lingo.core.learning.Streak
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.scenario.Domain
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.ScenarioFactory
import app.lingo.core.scenario.Situation
import app.lingo.core.scenario.names
import app.lingo.core.scenario.tie
import app.lingo.speak.data.Profile
import app.lingo.speak.data.SessionRow
import app.lingo.speak.data.Study.Companion.scenario
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.talk.Booth
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private val clock = DateTimeFormatter.ofPattern("HH:mm")

fun Person.now(): ZonedDateTime = ZonedDateTime.now(ZoneId.of(timeZone))
fun Person.skyNow(): List<Color> = now().let { sky(it.hour + it.minute / 60f) }

fun ringing(s: Scenario) = CallRoute(Json.encodeToString(Scenario.serializer(), s))
fun NavHostController.call(s: Scenario) = go(ringing(s))

@Composable
fun HomeScreen(p: Profile, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val read by remember(p.id) { kit.dao.days(p.id) }.collectAsStateWithLifecycle(null)
    val days = read.orEmpty()
    var turn by remember { mutableIntStateOf(0) }
    // What was promised for tomorrow is there when tomorrow comes, also if the app has been open all night.
    var now by remember { mutableLongStateOf(kit.clock()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { now = kit.clock() }
    val plan by produceState<List<PlanItem>>(emptyList(), p.id, p.level, days.size, turn) { value = kit.study.plan(p) }
    // Calls whose line was cut: the last of them may go on, and of the others there is a report.
    val cut by produceState<Pair<List<SessionRow>, List<Begun>>?>(null, p.id, now) { value = kit.study.interrupted(p, kit.desk.open.value + kit.calling.value).let { all -> all to listOfNotNull(all.firstOrNull()?.let { kit.study.begun(it) }) } }
    val interrupted = cut?.first.orEmpty()
    val waiting by remember(p.id, now, cut) { cut?.let { kit.study.nextUp(p, now, it.second) } ?: emptyFlow() }.collectAsStateWithLifecycle(null)
    val today = kit.study.today()
    val streak = Streak.current(days.filter { it.xp > 0 }.map { it.epochDay }, today)
    val spoken = days.firstOrNull { it.epochDay == today }?.speakingMs ?: 0

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val h = LocalTime.now().hour
                Text(if (h < 5) "Ainda de pé," else if (h < 12) "Bom dia," else if (h < 18) "Boa tarde," else "Boa noite,", style = T.body, color = L.c.soft)
                Text(p.name, style = T.hero, color = L.c.ink)
            }
            if (streak > 0) {
                Icon(Icons.Flame, null, Modifier.size(24.dp), L.c.close)
                Text("$streak", style = T.title, color = L.c.ink, modifier = Modifier.padding(start = 4.dp, end = 14.dp))
            }
            Picture(p.name, p.picture, 48.dp, Modifier.clip(CircleShape).clickable(role = Role.Button) { nav.go(Options) }.semantics { contentDescription = "Perfil e opções" })
        }
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Meter(spoken / DayGoal.speakingMs(p.minutesPerDay).toFloat(), Modifier.weight(1f))
            Text("${spoken / 60_000} de ${DayGoal.speakingMinutes(p.minutesPerDay)} min falando hoje", style = T.small, color = L.c.soft, modifier = Modifier.padding(start = 12.dp))
        }

        val fell by BlackBox.unseen.collectAsStateWithLifecycle()
        if (fell) {
            val last = BlackBox.failures.collectAsStateWithLifecycle().value.firstOrNull()
            Panel(Modifier.padding(top = 20.dp), color = L.c.closeSoft) {
                Text("O Lingo fechou sozinho", style = T.strong, color = L.c.ink)
                Text("${last?.kind?.plain.orEmpty()} Guardei um registro técnico que ajuda a consertar.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                Buttons {
                    QuietButton("Ver e enviar") { BlackBox.seen(); nav.go(Failures) }
                    QuietButton("Agora não") { BlackBox.seen() }
                }
            }
        }
        val packs by kit.store.state.collectAsStateWithLifecycle()
        val missing = remember(packs) { kit.store.catalog.packs.filter { it.required && !kit.store.ready(it.id) } }
        if (missing.isNotEmpty()) {
            Panel(Modifier.padding(top = 20.dp), color = L.c.accentSoft) {
                Text(if (missing.size == 1 && missing[0].id == "voices") "Tem gente nova para conversar" else "Falta baixar uma parte do Lingo", style = T.strong, color = L.c.ink)
                Text("Baixe uma vez, no Wi-Fi, e tudo continua funcionando sem internet.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                BigButton("Baixar agora", Modifier.fillMaxWidth(), Icons.Download) { nav.go(Models) }
            }
        }
        // Whoever talked here before an update may never find out what is new; whoever is new finds everything new.
        val news by remember(p.id) { kit.settings.news(p.id) }.collectAsStateWithLifecycle(null)
        // Everything comes at once: what is still being read may not push away what a finger is about to touch.
        val told = news ?: return@Column
        val all = waiting ?: return@Column
        if (plan.isEmpty() || read == null) return@Column
        val goesOn = all.filterIsInstance<NextUp.GoOn>().firstOrNull { it.what.kind == Begun.Kind.CALL }?.what?.id
        val lost = interrupted.filter { it.id.toString() != goesOn }
        lost.firstOrNull()?.let { s ->
            Panel(Modifier.padding(top = 20.dp), color = L.c.closeSoft) {
                Text(if (lost.size == 1) "A ligação com ${s.scenario()?.cast?.names() ?: "alguém"} ficou sem relatório" else "${lost.size} ligações ficaram sem relatório", style = T.strong, color = L.c.ink)
                Text("O que você falou está salvo.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                // Looking back is no exercise: the large button stays with what comes next.
                QuietButton(if (lost.size == 1) "Ver o relatório" else "Preparar os relatórios") {
                    lost.forEach { kit.desk.take(p, it.id) }
                    nav.go(Report(s.id, true))
                }
            }
        }
        // One thing in front, always for the same reason, see [NextUp]. The others wait below it, and are smaller.
        val front = all.first()
        val call = plan.filterIsInstance<PlanItem.Call>().firstOrNull()?.scenario
        when (front) {
            is NextUp.GoOn -> interrupted.firstOrNull { front.what.kind == Begun.Kind.CALL && it.id.toString() == front.what.id }?.let { s ->
                CutCard(front.what, s, Modifier.padding(top = 20.dp), onReport = { kit.desk.take(p, s.id); nav.go(Report(s.id, true)) }) { nav.go(CallRoute(s.scenarioJson!!, s.id)) }
            } ?: GoOnCard(front.what, Modifier.padding(top = 20.dp)) { nav.go(Lesson(front.what.id)) }
            is NextUp.Review -> ReviewCard(p, front.due, now, Modifier.padding(top = 20.dp)) { nav.go(Review) }
            NextUp.New -> if (call != null) CallCard(call, Modifier.padding(top = 20.dp), onCall = { nav.call(call) }, onOther = { turn++ })
        }
        if (told < NEWS && days.any { it.calls > 0 && it.epochDay < today }) News(p.isChild, told, Modifier.padding(top = 20.dp)) { scope.launch { kit.settings.setNews(p.id, NEWS) } }
        val later = all.drop(1)
        val open = (front as? NextUp.GoOn)?.what?.id
        val lessons = plan.filterIsInstance<PlanItem.Lesson>().filter { it.moduleId == null || it.moduleId != open }
        if (later.isNotEmpty() || lessons.isNotEmpty()) Section(if (front == NextUp.New) "Para você, hoje" else "Depois")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            later.forEach { x ->
                when (x) {
                    is NextUp.GoOn -> interrupted.firstOrNull { x.what.kind == Begun.Kind.CALL && it.id.toString() == x.what.id }?.let { s ->
                        Row1(Icons.Call, x.what.title, "A ligação caiu. " + goalsMissing(x.what), "continuar") { nav.go(CallRoute(s.scenarioJson!!, s.id)) }
                    } ?: Row1(Icons.School, x.what.title, NextUp.missing(x.what.left).replaceFirstChar(Char::uppercase) + ".", "continuar") { nav.go(Lesson(x.what.id)) }
                    is NextUp.Review -> Row1(Icons.Again, "Dizer de novo", if (x.due == 1) "Uma frase voltou na hora certa" else "${x.due} frases voltaram na hora certa", "${PlanItem.Review(x.due).minutes} min") { nav.go(Review) }
                    NextUp.New -> if (call != null) CallRow(call, onCall = { nav.call(call) }, onOther = { turn++ })
                }
            }
            // One that waits in the list above is not offered a second time.
            val begun = later.filterIsInstance<NextUp.GoOn>().map { it.what.id }
            lessons.filter { it.moduleId !in begun }.forEach { item ->
                Row1(Icons.School, item.skill.title, item.skill.problem, "${item.minutes} min") { scope.launch { nav.go(Lesson(item.moduleId ?: kit.study.lessonFor(p, item.skill, item.slips))) } }
            }
        }
        if (front == NextUp.New && lessons.isEmpty()) {
            Text("Depois da primeira conversa eu já sei o que te ensinar.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 18.dp))
        }
        Spacer(Modifier.height(28.dp))
    }
}

/** Something was left in the middle: how much of it is still to come, and the way back to it. */
@Composable
private fun GoOnCard(b: Begun, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Panel(modifier, color = L.c.accentSoft) {
        Text("Você parou no meio", style = T.label, color = if (L.c.dark) L.c.ink else L.c.accent)
        Text(b.title, style = T.title, modifier = Modifier.padding(top = 4.dp))
        Text(NextUp.missing(b.left).replaceFirstChar(Char::uppercase) + ".", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        Meter(b.share, Modifier.padding(top = 12.dp))
        BigButton("Continuar a aula", Modifier.fillMaxWidth().padding(top = 16.dp), Icons.Play, onClick = onClick)
    }
}

private fun goalsMissing(b: Begun): String = NextUp.missing(b.left, "objetivo", "objetivos", feminine = false).replaceFirstChar(Char::uppercase) + "."

/** The line was cut in the middle of a call: the same people are still there, and what was said is not lost. */
@Composable
private fun CutCard(b: Begun, s: SessionRow, modifier: Modifier = Modifier, onReport: () -> Unit, onClick: () -> Unit) {
    val scene = remember(s.id) { s.scenario() }
    Panel(modifier, color = L.c.accentSoft) {
        Text("A ligação caiu no meio", style = T.label, color = if (L.c.dark) L.c.ink else L.c.accent)
        Text(b.title, style = T.title, modifier = Modifier.padding(top = 4.dp))
        Text(listOfNotNull(scene?.cast?.names()?.let { "Com $it." }, goalsMissing(b)).joinToString(" "), style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        Meter(b.share, Modifier.padding(top = 12.dp))
        BigButton("Continuar a ligação", Modifier.fillMaxWidth().padding(top = 16.dp), Icons.Call, onClick = onClick)
        QuietButton("Ver o relatório", Modifier.fillMaxWidth().padding(top = 8.dp), onClick = onReport)
    }
}

/** What was promised to come back is here. The first of the sentences stands on the card, as it is asked: in Portuguese. */
@Composable
private fun ReviewCard(p: Profile, due: Int, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val kit = LocalKit.current
    val first by produceState<String?>(null, p.id, due, now) { value = kit.study.firstDue(p, now) }
    Panel(modifier, color = L.c.accentSoft) {
        Text("Voltou hoje, como combinado", style = T.label, color = if (L.c.dark) L.c.ink else L.c.accent)
        Text(if (due == 1) "Uma frase para dizer de novo" else "$due frases para dizer de novo", style = T.title, modifier = Modifier.padding(top = 4.dp))
        // Two lines from the beginning: the button below stays where it is when the sentence comes.
        Text(first.orEmpty(), style = T.body, color = L.c.soft, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        BigButton("Dizer de novo", Modifier.fillMaxWidth().padding(top = 16.dp), Icons.Again, onClick = onClick)
    }
}

/** Somebody wants to talk, and something else comes first today: the same call, in one line. */
@Composable
private fun CallRow(s: Scenario, onCall: () -> Unit, onOther: () -> Unit) {
    Panel(pad = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.size(if (s.isGroup) 76.dp else 60.dp, 60.dp).clip(RoundedCornerShape(18.dp)).background(Brush.verticalGradient(s.person.skyNow())), Arrangement.spacedBy(2.dp)) { s.cast.forEach { PersonFace(it, Modifier.weight(1f).fillMaxHeight()) } }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(if (s.isGroup) "${s.cast.names()} querem falar com você" else "${s.person.name} quer falar com você", style = T.small, color = L.c.soft)
                Text(s.situation.title, style = T.heading)
            }
        }
        Buttons(Modifier.padding(top = 10.dp)) {
            QuietButton("Atender", icon = Icons.Call, onClick = onCall)
            QuietButton("Outra ligação", icon = Icons.Again, onClick = onOther)
        }
    }
}

/** Goes up when a version brings something that nobody would find alone. */
const val NEWS = 3

/** Told once, only to whoever knew the app before, and only as much as they want: the call below is what they came for. */
@Composable
private fun News(child: Boolean, seen: Int, modifier: Modifier = Modifier, onSeen: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel(modifier) {
        Text("Novo no Lingo", style = T.strong, color = L.c.ink)
        if (open) newsSince(seen, child).forEach { Text(it, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
        Buttons(Modifier.padding(top = 12.dp)) {
            if (!open) QuietButton("Ver") { open = true }
            QuietButton(if (open) "Entendi" else "Agora não", onClick = onSeen)
        }
    }
}

/** What came after the news number [seen], the latest first: nobody is told the same twice. */
internal fun newsSince(seen: Int, child: Boolean): List<String> = buildList {
    if (seen < 3) {
        add("As pessoas dizem o seu nome como em casa.")
        add("Toque numa palavra para ver onde cai a sílaba forte, e ouvir na frase.")
        add("Os rostos olham e mexem a boca junto com a voz.")
        if (!child) add("Em Opções há vozes novas em teste: compare com as de hoje e escolha.")
    }
    if (seen < 2) {
        add("Quem fala inglês emenda as palavras: “not at all” sai quase como uma palavra só. Agora o Lingo ouve se você emendou, e mostra onde.")
        add("Quando não dá para ter certeza, ele não diz nada. E isso não muda a sua nota.")
    }
    if (seen < 1) {
        add("Na ligação, toque numa palavra da legenda para ver o que ela quer dizer.")
        add("Pergunte do seu jeito: as pessoas lembram do que você escolheu, e esperam quando você para para pensar.")
        add("Se escapar português, alguém ajuda você a dizer em inglês.")
        add("Em Progresso, veja como saem os seus dois sons de “i”, como em ship e sheep.")
        if (!child) add("Em Opções: notas em palavras no lugar de números, e interromper falando, para quem usa fone.")
    }
}

/** Somebody, somewhere, wants to talk: the heart of the app. */
@Composable
fun CallCard(s: Scenario, modifier: Modifier = Modifier, onCall: () -> Unit, onOther: (() -> Unit)? = null) {
    val p = s.person
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(Brush.verticalGradient(p.skyNow()))) {
        Row(Modifier.matchParentSize(), Arrangement.spacedBy(3.dp)) { s.cast.forEach { PersonFace(it, Modifier.weight(1f).fillMaxHeight()) } }
        // The light of the hour where they are falls on the picture.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(p.skyNow().map { it.copy(alpha = 0.26f) })))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color(0x8C070B1E), 0.2f to Color(0x00070B1E), 0.42f to Color(0x00070B1E), 0.66f to Color(0xC7070B1E), 1f to Color(0xF5070B1E))))
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(if (s.isGroup) "Ligação em grupo, ${s.soundsLike.title}" else "${p.accent.flag} ${p.city}, ${p.now().format(clock)}", style = T.label, color = Color.White)
            val kit = LocalKit.current
            // Not everybody who calls together is a family: then there is nothing to say about it, and no dot after nothing.
            val how = listOf(if (s.isGroup) s.cast.tie().orEmpty() else p.accent.dialCode, if (remember { kit.engines.hasMind }) "conversa livre" else "conversa guiada")
            Text(how.filter { it.isNotEmpty() }.joinToString("  ·  "), style = T.small, color = Color(0xCCFFFFFF))
            Spacer(Modifier.height(212.dp))
            Text(if (s.isGroup) "${s.cast.names()} querem falar com você" else "${p.name} quer falar com você", style = T.label, color = Color(0xE6FFFFFF))
            Text(s.situation.title, style = T.hero, color = Color.White, modifier = Modifier.padding(top = 2.dp))
            Text(s.situation.mission, style = T.body, color = Color(0xE6FFFFFF), modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(Color(0xFF17B26A)).clickable(role = Role.Button, onClick = onCall).padding(vertical = 17.dp),
                    Arrangement.Center, Alignment.CenterVertically,
                ) {
                    Icon(Icons.Call, null, Modifier.size(22.dp), Color(0xFF04210F))
                    Text("Atender", style = T.heading, color = Color(0xFF04210F), modifier = Modifier.padding(start = 10.dp))
                }
                if (onOther != null) RoundButton(Icons.Again, "Outra ligação", size = 56.dp, color = Color(0x33FFFFFF), tint = Color.White, onClick = onOther)
            }
        }
    }
}

@Composable
private fun Row1(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, side: String, onClick: () -> Unit) {
    Panel(onClick = onClick, pad = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(L.c.accentSoft), Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), L.c.accent) }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = T.heading)
                Text(text, style = T.body, color = L.c.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(side, style = T.small, color = L.c.soft)
        }
    }
}

/** Everything one can talk about, and anything else one can think of. */
@Composable
fun TalkScreen(p: Profile, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    var domain by rememberSaveable { mutableStateOf<Domain?>(null) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    var wish by rememberSaveable { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var invented by remember { mutableStateOf<Situation?>(null) }
    val scenes by remember(p.id) { kit.dao.scenes(p.id) }.collectAsStateWithLifecycle(emptyList())
    val states by kit.store.state.collectAsStateWithLifecycle()
    val hasMind = remember(states) { kit.engines.hasMind }
    val all by produceState<List<Situation>>(emptyList(), p.id, p.isChild, p.level) {
        val list = kit.study.situations(p)
        value = list.sortedBy { kotlin.math.abs(it.level - p.level) }
    }

    var together by rememberSaveable { mutableStateOf(false) }
    var company by rememberSaveable { mutableIntStateOf(1) }
    val groups by produceState<List<Scenario>>(emptyList(), p.id, p.isChild, p.level, person) {
        value = person?.let { id -> kit.study.groupScenes(p).filter { g -> g.casts.any { id in it } }.map { kit.study.groupCall(p, it, id) } } ?: kit.study.groupSuggestions(p, 6)
    }

    fun play(s: Situation) = scope.launch { nav.call(kit.study.call(p, s, person)) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().imePadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Each part has a name. Parts come in while the page is drawn already, and without a name one of them could be drawn twice in the place of another: "Crie a sua cena" was gone.
        item(key = "top") {
            Text("Conversar", style = T.hero, color = L.c.ink)
            Text("Quem você quer ouvir?", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                People.cast.filter { p.isChild || !it.child }.forEach { q ->
                    val on = person == q.id
                    Column(Modifier.widthIn(min = 92.dp).clip(RoundedCornerShape(20.dp)).background(if (on) L.c.accentSoft else L.c.bg).clickable(role = Role.RadioButton) { person = if (on) null else q.id }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(68.dp).clip(CircleShape).background(Brush.verticalGradient(q.skyNow()))) { PersonFace(q, Modifier.fillMaxSize()) }
                        Text(q.name, style = T.strong, color = L.c.ink, softWrap = false, modifier = Modifier.padding(top = 6.dp))
                        Text(q.now().format(clock), style = T.small, color = L.c.soft)
                    }
                }
            }
        }
        person?.let { id -> item(key = "who") { About(People[id], p) } }
        if (groups.isNotEmpty()) item(key = "groups") {
            Section("Em grupo")
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { groups.forEach { g -> GroupCard(g) { nav.call(g) } } }
        }
        item(key = "own") {
            Panel(Modifier.padding(top = 10.dp)) {
                Text("Crie a sua cena", style = T.heading)
                if (hasMind) {
                    Text("Escreva em português o que quer treinar. O Lingo inventa o lugar, os papéis e o começo da conversa.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                    OutlinedTextField(
                        wish, { wish = it.take(240) }, Modifier.fillMaxWidth(), placeholder = { Text(if (p.isChild) "conversar com um dragão que perdeu o fogo" else "pedir desconto numa oficina", style = T.body, color = L.c.soft) }, textStyle = T.body, shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), maxLines = 3,
                    )
                    Buttons(Modifier.padding(top = 12.dp)) { listOf("Uma pessoa", "Duas", "Três").forEachIndexed { i, n -> Choice(n, company == i + 1) { company = i + 1 } } }
                    problem?.let { Text(it, style = T.label, color = L.c.miss, modifier = Modifier.padding(top = 8.dp)) }
                    BigButton(if (writing) "Inventando…" else "Criar a cena", Modifier.fillMaxWidth().padding(top = 12.dp), Icons.Call, enabled = wish.length > 5 && !writing) {
                        problem = null
                        invented = null
                        if (!kit.engines.roomForMind()) {
                            problem = "Agora falta memória livre no celular para inventar uma cena. Feche outros apps e tente de novo."
                            return@BigButton
                        }
                        writing = true
                        scope.launch {
                            val l = Learner(p.name, p.isChild, p.level)
                            kit.engines.mind.current?.stopAsking()
                            val draft = runCatching { kit.engines.mind.use { Prompts.decode(it.ask("You write short role-play scenes as JSON.", Prompts.scene(wish, l), Prompts.SCENE_SCHEMA, maxTokens = 640), Prompts.SceneDraft.serializer()) } }.getOrNull()?.let { if (p.isChild) it.forChild() else it }?.takeIf { it.fits(p.isChild) }
                            writing = false
                            if (draft == null) {
                                problem = "Não consegui montar essa cena. Tente com outras palavras."
                            } else {
                                invented = Prompts.situation(draft, p.level, "custom-${System.currentTimeMillis()}", wish)
                            }
                        }
                    }
                    invented?.let { s ->
                        Invented(s, Modifier.padding(top = 12.dp), onDrop = { invented = null }) { mine ->
                            scope.launch {
                                kit.study.saveScene(p, mine)
                                wish = ""
                                invented = null
                                nav.call(kit.study.ownCall(p, mine, company, person))
                            }
                        }
                    }
                } else if (kit.engines.mindResting) {
                    Text("A conversa livre fechou o app algumas vezes neste celular e está em repouso. As ligações continuam, com roteiro.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                    QuietButton("Ver o que houve") { nav.go(Failures) }
                } else {
                    Text("Escreva em português o que quer treinar, e eu mostro as cenas mais parecidas. Com o pacote “Conversa livre” o Lingo improvisa qualquer situação.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                    OutlinedTextField(
                        wish, { wish = it.take(240) }, Modifier.fillMaxWidth(), placeholder = { Text(if (p.isChild) "construir um castelo com os amigos" else "reunião sobre uma entrega atrasada", style = T.body, color = L.c.soft) }, textStyle = T.body, shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), maxLines = 3,
                    )
                    val near by produceState<List<Situation>>(emptyList(), wish) { value = if (wish.length > 4) kit.study.near(p, wish) else emptyList() }
                    if (wish.length > 9 && near.isEmpty()) Text("Não achei uma cena parecida. Tente outras palavras, ou escolha uma da lista.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
                    Column(Modifier.padding(top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                        near.forEach { s ->
                            val g = kit.knowledge.groups[s.id]
                            SituationRow(s, several = g != null) { if (g == null) play(s) else scope.launch { nav.call(kit.study.groupCall(p, g, person)) } }
                        }
                    }
                    QuietButton("Ver o pacote", icon = Icons.Download) { nav.go(Models) }
                }
            }
        }
        if (scenes.isNotEmpty()) {
            item(key = "mine") { Section("As suas cenas") }
            items(scenes.take(6), key = { it.id }) { r -> val s = remember(r.id) { kit.study.scene(r) }; SituationRow(s) { play(s) } }
        }
        item(key = "all") {
            Section("Situações")
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Choice("Todas", domain == null && !together) { domain = null; together = false }
                Choice("Em grupo", together) { together = !together; domain = null }
                all.map { it.domain }.distinct().sortedBy { it.title }.forEach { d -> Choice(d.title, domain == d) { domain = if (domain == d) null else d; together = false } }
            }
        }
        if (together || domain != null) {
            items(kit.study.groupScenes(p).filter { together || it.situation.domain == domain }, key = { it.situation.id }) { g -> SituationRow(g.situation, several = true) { scope.launch { nav.call(kit.study.groupCall(p, g, person)) } } }
        }
        if (!together) items(all.filter { domain == null || it.domain == domain }, key = { it.id }) { s -> SituationRow(s) { play(s) } }
    }
}

/** What the language model made of the wish, before anybody rings: the learner sees it, may make it easier or harder, and may drop it. */
@Composable
internal fun Invented(s: Situation, modifier: Modifier = Modifier, onDrop: () -> Unit, onCall: (Situation) -> Unit) {
    var level by remember(s.id) { mutableIntStateOf(s.level) }
    val here = remember { BringIntoViewRequester() }
    // It takes a while and appears below the edge of most screens: whoever waited for it should not have to look for it.
    LaunchedEffect(s.id) {
        repeat(2) { withFrameNanos { } }
        here.bringIntoView()
    }
    Panel(modifier.bringIntoViewRequester(here), color = L.c.accentSoft) {
        Text(s.title, style = T.heading)
        Text(s.mission, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        Text("Você: ${s.learnerRole}", style = T.body, modifier = Modifier.padding(top = 10.dp))
        Text("Do outro lado: ${s.partnerRole}", style = T.body, modifier = Modifier.padding(top = 2.dp))
        Text("Onde: ${s.place}", style = T.body, modifier = Modifier.padding(top = 2.dp))
        s.goals.forEach { Text("• $it", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp)) }
        Text("Dificuldade", style = T.label, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
        // The easiest scene there is cannot be made easier.
        Buttons { listOf("Mais fácil" to s.level - 1, "Assim" to s.level, "Mais difícil" to s.level + 1).filter { it.second in 1..5 }.forEach { (n, l) -> Choice(n, level == l) { level = l } } }
        BigButton("Ligar agora", Modifier.fillMaxWidth().padding(top = 14.dp), Icons.Call) { onCall(s.copy(level = level)) }
        QuietButton("Descartar", Modifier.fillMaxWidth().padding(top = 8.dp), onClick = onDrop)
    }
}

/** Two or three people waiting for you together. */
@Composable
private fun GroupCard(s: Scenario, onClick: () -> Unit) {
    Column(Modifier.width(236.dp).clip(RoundedCornerShape(24.dp)).background(L.c.surface).clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(132.dp), Arrangement.spacedBy(2.dp)) { s.cast.forEach { q -> Box(Modifier.weight(1f).fillMaxHeight().background(Brush.verticalGradient(q.skyNow()))) { PersonFace(q, Modifier.fillMaxSize()) } } }
        Column(Modifier.padding(14.dp)) {
            Text(s.cast.names(), style = T.small, color = L.c.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.situation.title, style = T.heading, color = L.c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.situation.mission, style = T.body, color = L.c.soft, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Who this person is, who they know, and how they sound. */
@Composable
private fun About(q: Person, p: Profile) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember { Booth(kit, p) }
    DisposableEffect(Unit) { onDispose { booth.close() } }
    Panel(Modifier.padding(top = 4.dp)) {
        Text("${q.flag} ${q.fullName}, ${q.age} anos", style = T.heading)
        Text("${q.job.replaceFirstChar { it.uppercase() }}. Mora em ${q.city}. Sotaque ${q.accent.label.lowercase()}.", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
        Text(listOfNotNull(q.about, q.origin?.text).joinToString(" "), style = T.body, modifier = Modifier.padding(top = 10.dp))
        val ties = People.bonds.filter { it.a == q.id || it.b == q.id }
        if (ties.isNotEmpty()) Text(ties.joinToString(". ", postfix = ".") { it.text }, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
        q.voice?.let { Text("Voz: $it", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
        QuietButton("Ouvir a voz", Modifier.padding(top = 12.dp), Icons.Sound) { scope.launch { booth.say(q, q.greetings.random()) } }
    }
}

@Composable
private fun SituationRow(s: Situation, several: Boolean = false, onClick: () -> Unit) {
    Panel(onClick = onClick, pad = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title, style = T.heading)
                Text(s.mission, style = T.body, color = L.c.soft)
                if (several) Tag("Em grupo", L.c.accentSoft, L.c.ink, Icons.Person)
            }
            Column(horizontalAlignment = Alignment.End) {
                Tag(Prompts.cefr(s.level.toDouble()))
                Icon(Icons.Call, "ligar", Modifier.padding(top = 10.dp).size(22.dp), L.c.accent)
            }
        }
    }
}

/** The surprise of a call, told only when it helps to prepare. Only the language model plays it. */
fun Scenario.hint(): String? = ScenarioFactory.twist(twistId)?.hint

package app.lingo.speak.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lingo.core.floor.Agreement
import app.lingo.core.learning.Badges
import app.lingo.core.learning.DayGoal
import app.lingo.core.learning.EarAndMouth
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.LearnerModel
import app.lingo.core.learning.PlayerStats
import app.lingo.core.learning.Rank
import app.lingo.core.learning.Skill
import app.lingo.core.learning.SkillArea
import app.lingo.core.learning.SkillState
import app.lingo.core.learning.Skills
import app.lingo.core.learning.Streak
import app.lingo.core.people.People
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.names
import app.lingo.core.speech.AccentTarget
import app.lingo.core.speech.ShipAndSheep
import app.lingo.core.speech.Strictness
import app.lingo.speak.data.Backup
import app.lingo.speak.data.CaptionMode
import app.lingo.speak.data.Profile
import app.lingo.speak.data.SessionKind
import app.lingo.speak.data.Study
import app.lingo.speak.data.Study.Companion.scenario
import app.lingo.speak.data.ThemeChoice
import app.lingo.speak.models.PackState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PT = Locale.forLanguageTag("pt-BR")

@Composable
fun PracticeScreen(p: Profile, nav: NavHostController) {
    val kit = LocalKit.current
    val open by remember(p.id) { kit.dao.openModules(p.id) }.collectAsStateWithLifecycle(emptyList())
    var now by remember { mutableLongStateOf(kit.clock()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { now = kit.clock() }
    val due by remember(p.id, now) { kit.dao.dueCount(p.id, now) }.collectAsStateWithLifecycle(0)
    val rows by remember(p.id) { kit.dao.skillsFlow(p.id) }.collectAsStateWithLifecycle(emptyList())
    val seen = rows.associate { it.skillId to SkillState(it.skillId, it.good, it.bad, it.lastMillis, it.seen, it.slips) }
    var area by remember { mutableStateOf(SkillArea.SOUNDS) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text("Praticar", style = T.hero, color = L.c.ink, modifier = Modifier.padding(top = 14.dp))
        Text("Aulas curtas, feitas com frases de verdade e com os seus tropeços.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
        if (due > 0) {
            Panel(onClick = { nav.go(Review) }, color = L.c.closeSoft) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dizer de novo", style = T.heading)
                        Text(if (due == 1) "1 frase pronta para voltar" else "$due frases prontas para voltar", style = T.body, color = L.c.soft)
                    }
                    Icon(Icons.Again, "revisar", Modifier.size(26.dp), L.c.close)
                }
            }
        }
        if (open.isNotEmpty()) {
            Section("Feitas para você")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { open.take(6).forEach { r -> val m = remember(r.id) { kit.study.decode(r) }; ModuleCard(m, begun = r.nextStep > 0) { nav.go(Lesson(m.id)) } } }
        }
        Section("Tudo que dá para treinar")
        Buttons { SkillArea.entries.forEach { a -> Choice(a.title.substringBefore(" e "), a == area) { area = a } } }
        Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Skills.all.filter { it.area == area }.sortedBy { s -> seen[s.id]?.takeIf { it.slips > 0 }?.mastery ?: 2.0 }.forEach { s -> SkillRow(s, seen[s.id]) { nav.go(SkillRoute(s.id)) } }
        }
        Spacer(Modifier.height(28.dp))
    }
}

/** How sure the app is, said in words: it never pretends to know what it has not heard. */
private fun standing(s: SkillState?): Pair<String, Float> = when {
    s == null || s.seen < 3 -> "ainda não ouvi o bastante" to 0f
    s.mastered -> "dominado" to s.mastery.toFloat()
    s.mastery >= 0.7 -> "indo bem" to s.mastery.toFloat()
    s.mastery >= 0.5 -> "em construção" to s.mastery.toFloat()
    else -> "precisa de treino" to s.mastery.toFloat()
}

@Composable
private fun SkillRow(s: Skill, state: SkillState?, onClick: () -> Unit) {
    val (word, level) = standing(state)
    Panel(onClick = onClick, pad = 15.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title, style = T.strong)
                Text(word, style = T.small, color = L.c.soft)
            }
            if (level > 0) Meter(level, Modifier.size(76.dp, 8.dp), if (level >= 0.7f) L.c.good else if (level >= 0.5f) L.c.close else L.c.miss)
        }
    }
}

@Composable
fun SkillScreen(p: Profile, id: String, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val s = Skills[id] ?: return
    val evidence by remember(id) { kit.dao.evidence(p.id, id) }.collectAsStateWithLifecycle(emptyList())
    var making by remember { mutableStateOf(false) }
    val waiting by remember(p.id, id) { kit.dao.openModules(p.id).map { all -> all.firstOrNull { it.skillId == id && it.nextStep > 0 } } }.collectAsStateWithLifecycle(null)
    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(vertical = 12.dp)) { RoundButton(Icons.Back, "Voltar") { nav.back() } }
            Text(s.title, style = T.hero, color = L.c.ink)
            Text(s.problem, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
            Panel(Modifier.padding(top = 16.dp), color = L.c.accentSoft) { Text(s.howTo, style = T.strong) }
            if (s.examples.isNotEmpty()) Text(s.examples.joinToString("   "), style = T.speech, color = L.c.ink, modifier = Modifier.padding(top = 16.dp))
            val both = remember(evidence) { EarAndMouth.of(evidence.map { Evidence(it.skillId, it.outcome, it.weight, it.setting, it.atMillis) }) }
            val all = listOf("Conversando" to both.talking, "Lendo em voz alta" to both.reading, "De ouvido" to both.ear).filter { it.second != null }
            if (all.isNotEmpty()) {
                Section("Como está")
                Panel { all.forEachIndexed { i, (name, share) -> Box(Modifier.padding(top = if (i == 0) 0.dp else 14.dp)) { Dimension(name, (share!! * 100).toInt()) } } }
            }
            if (id == SHIP) produceState<ShipAndSheep?>(null, id) { value = kit.study.shipAndSheep(p) }.value?.let { TwoVowels(it, Modifier.padding(top = 16.dp)) }
            val mine = evidence.filter { it.outcome < 0.5 && it.said != null }.distinctBy { it.said }.take(8)
            if (mine.isNotEmpty()) {
                Section("Onde apareceu")
                Panel { mine.forEach { e -> Text(e.said!!, style = T.strong, modifier = Modifier.padding(top = 6.dp)); if (e.better != null && s.area == SkillArea.GRAMMAR) Text(e.better, style = T.body, color = L.c.good) } }
            }
        }
        BigButton(if (making) "Montando…" else if (waiting != null) "Continuar a aula" else "Começar uma aula", Modifier.fillMaxWidth().padding(vertical = 14.dp), Icons.Play, enabled = !making) {
            making = true
            scope.launch {
                val m = waiting?.id ?: kit.study.lessonFor(p, s)
                making = false
                nav.go(Lesson(m))
            }
        }
    }
}

private const val SHIP = "snd.ih_iy"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProgressScreen(p: Profile, nav: NavHostController) {
    val kit = LocalKit.current
    val days by remember(p.id) { kit.dao.days(p.id) }.collectAsStateWithLifecycle(emptyList())
    val sessions by remember(p.id) { kit.dao.sessions(p.id, 60) }.collectAsStateWithLifecycle(emptyList())
    val rows by remember(p.id) { kit.dao.skillsFlow(p.id) }.collectAsStateWithLifecycle(emptyList())
    val won by remember(p.id) { kit.dao.badges(p.id) }.collectAsStateWithLifecycle(emptyList())
    val stats by produceState<PlayerStats?>(null, days, sessions.size) { value = kit.study.stats(p) }
    val model = remember(rows) { LearnerModel(rows.map { SkillState(it.skillId, it.good, it.bad, it.lastMillis, it.seen, it.slips) }) }
    val today = kit.study.today()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text("Progresso", style = T.hero, color = L.c.ink, modifier = Modifier.padding(top = 14.dp, bottom = 14.dp))
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Prompts.cefr(p.level), style = T.number)
                    Text(if (p.levelSamples == 0) "nível que você escolheu" else "nível estimado pelo Lingo", style = T.small, color = L.c.soft)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp), horizontalAlignment = Alignment.End) {
                    val xp = stats?.xp ?: 0
                    Text(Rank.of(xp).title, style = T.heading, textAlign = TextAlign.End)
                    Text(Rank.next(xp)?.let { "${it.fromXp - xp} pontos para ${it.title}" } ?: "$xp pontos", style = T.small, color = L.c.soft, textAlign = TextAlign.End)
                }
            }
            Meter(((p.level - p.level.toInt()).toFloat()), Modifier.padding(top = 12.dp))
        }

        Section("Sua semana")
        Panel {
            val goal = DayGoal.speakingMs(p.minutesPerDay)
            val most = maxOf(days.takeLast(7).maxOfOrNull { it.speakingMs } ?: 0, goal)
            val met = DayGoal.reached(days.associate { it.epochDay to it.speakingMs }, p.minutesPerDay, today)
            Text("Sua meta: ${p.minutesPerDay} minutos por dia, com uns ${DayGoal.speakingMinutes(p.minutesPerDay)} da sua voz.", style = T.strong)
            Text(if (days.none { it.epochDay > today - 7 && it.speakingMs > 0 }) "Ela começa a contar quando você falar." else if (met == 0) "Nestes 7 dias ainda não deu. Se for muito, dá para mudar em Opções." else if (met == 1) "Alcançada em 1 dos últimos 7 dias." else "Alcançada em $met dos últimos 7 dias.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            Row(Modifier.fillMaxWidth().height(118.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
                Streak.week(today).forEach { d ->
                    val row = days.firstOrNull { it.epochDay == d.toEpochDay() }
                    val ms = row?.speakingMs ?: 0
                    Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Bottom, Alignment.CenterHorizontally) {
                        if (ms >= 30_000) Text("${(ms + 30_000) / 60_000}", style = T.small, color = L.c.soft)
                        Box(Modifier.size(26.dp, (78 * ms / most).toInt().coerceAtLeast(5).dp).clip(RoundedCornerShape(8.dp)).background(if (row != null && (row.xp > 0 || ms > 0)) L.c.accent else L.c.raised), Alignment.TopCenter) {
                            // A day on which the goal was reached is told by a sign, and not by its height alone.
                            if (ms >= goal) Icon(Icons.Check, "meta alcançada", Modifier.padding(top = 4.dp).size(18.dp), L.c.onAccent)
                        }
                        Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, PT).take(if (tight()) 1 else 3), style = T.small, color = if (d.toEpochDay() == today) L.c.ink else L.c.soft, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            stats?.let { Text("Minutos falando. Total: ${duration(it.speakingSeconds * 1000L)}, melhor sequência: ${it.bestStreak} ${if (it.bestStreak == 1) "dia" else "dias"}.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 10.dp)) }
        }
        // Making a lesson takes a moment: a second tap in it asks for the same one.
        var opening by remember { mutableStateOf<Job?>(null) }
        fun train(skill: Skill, slips: Int?) {
            if (opening?.isActive != true) opening = scope.launch { nav.go(Lesson(kit.study.lessonFor(p, skill, slips))) }
        }
        val week by produceState<Study.Week?>(null, sessions.size, rows) { value = kit.study.week(p) }
        week?.let { w -> WeekStory(w, today, Modifier.padding(top = 10.dp)) { skill, slips -> train(skill, slips) } }

        val vowels by produceState<ShipAndSheep?>(null, sessions.size) { value = kit.study.shipAndSheep(p) }
        vowels?.let { v -> TwoVowels(v, Modifier.padding(top = 10.dp)) { train(Skills[SHIP]!!, null) } }

        Section("O que já sei de você")
        Panel { SkillArea.entries.forEachIndexed { i, a -> Box(Modifier.padding(top = if (i == 0) 0.dp else 14.dp)) { Dimension(a.title, model.area(a)?.let { (it * 100).toInt() }) } } }

        val calls = sessions.filter { it.kind == SessionKind.CALL && it.overall != null }.take(12).reversed()
        if (calls.size >= 2) {
            Section("Suas últimas ligações")
            Panel {
                Row(Modifier.fillMaxWidth().height(96.dp), Arrangement.spacedBy(6.dp), Alignment.Bottom) {
                    calls.forEach { c -> Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Bottom, Alignment.CenterHorizontally) { if (LocalNumbers.current) Text("${c.overall}", style = T.small, color = L.c.soft); Box(Modifier.fillMaxWidth().height((c.overall!! * 0.66f).dp).clip(RoundedCornerShape(7.dp)).background(scoreColor(c.overall))) } }
                }
            }
        }

        Section("Conquistas")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val have = won.map { it.badgeId }.toSet()
            Badges.all.sortedBy { it.id !in have }.forEach { b -> Tag(if (b.id in have) b.title else b.hint, if (b.id in have) L.c.accentSoft else L.c.raised, if (b.id in have) L.c.ink else L.c.soft, if (b.id in have) Icons.Star else null) }
        }

        Section("Histórico")
        if (sessions.isEmpty()) Text("Suas ligações e aulas aparecem aqui.", style = T.body, color = L.c.soft)
        val f = DateTimeFormatter.ofPattern("d 'de' MMM, HH:mm", PT)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sessions.take(30).forEach { s ->
                val when_ = Instant.ofEpochMilli(s.endedAt).atZone(ZoneId.systemDefault()).format(f)
                Panel(onClick = if (s.kind == SessionKind.CALL) ({ nav.go(Report(s.id)) }) else null, pad = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (s.kind) { SessionKind.CALL -> Icons.Call; SessionKind.LESSON -> Icons.School; SessionKind.REVIEW -> Icons.Again }, null, Modifier.size(20.dp), L.c.soft)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(s.title, style = T.strong)
                            Text(listOfNotNull(s.scenario()?.cast?.names() ?: s.personId?.let { People[it].name }, when_).joinToString(", "), style = T.small, color = L.c.soft)
                        }
                        s.overall?.let { Text(mark(it), style = if (LocalNumbers.current) T.heading else T.label, color = scoreColor(it)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

/** What got better, what came back and what came out best: for whoever studies, and for the parent who asks how it is going. */
@Composable
private fun WeekStory(w: Study.Week, today: Long, modifier: Modifier = Modifier, onTrain: (Skill, Int?) -> Unit) {
    fun tenths(x: Double) = (x * 10).roundToInt()
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        w.review.better.forEach { b ->
            Panel(color = L.c.goodSoft) {
                Text("Melhorou: ${b.skill.title}", style = T.heading)
                Text("Antes saía bem em ${tenths(b.before)} de cada 10 vezes. Esta semana, em ${tenths(b.now)}.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
                // The same thing twice, in the learner's own words: how it was, and how it is.
                b.was?.takeIf { it != b.example }?.let { Text("Antes escapou em “$it”", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 6.dp)) }
                b.example?.let { Text("Agora saiu bem: “$it”", style = T.strong, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
        if (w.remembered.isNotEmpty()) Panel(color = L.c.goodSoft) {
            Text("Você ainda lembrava", style = T.heading)
            w.remembered.forEach { r ->
                Text("“${r.text}”", style = T.strong, modifier = Modifier.padding(top = 6.dp))
                Text(if (r.afterDays == 0) "Voltou na revisão e saiu de cabeça." else if (r.afterDays == 1) "De cabeça, um dia depois." else "De cabeça, ${r.afterDays} dias depois.", style = T.small, color = L.c.soft)
            }
        }
        w.review.again.forEach { a ->
            Panel {
                Text("Voltou: ${a.skill.title}", style = T.heading)
                Text("${a.slips} vezes, em ${a.days} dias diferentes.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
                val said = a.said
                if (a.better != null && said != null) Text("“$said” → “${a.better}”", style = T.body, modifier = Modifier.padding(top = 6.dp))
                else if (said != null) Text(if (a.sentence != null) "Em “${said.lowercase()}”, na frase “${a.sentence}”" else "Em “${said.lowercase()}”", style = T.body, modifier = Modifier.padding(top = 6.dp))
                QuietButton("Treinar agora", Modifier.padding(top = 12.dp), Icons.School) { onTrain(a.skill, a.slips) }
            }
        }
        w.best?.let { (text, m) ->
            Panel {
                Text("Sua melhor frase da semana", style = T.heading)
                Text("“$text”", style = T.speech, modifier = Modifier.padding(top = 6.dp))
                Text(if (LocalNumbers.current) "$m pontos" else verdict(m), style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
            }
        }
        val next = w.lesson
        val coming = w.coming
        if (next != null || coming != null) Panel {
            Text("O que vem agora", style = T.heading)
            coming?.let { c ->
                val day = if (c.epochDay <= today + 1) "Amanhã" else LocalDate.ofEpochDay(c.epochDay).let { d -> (if (c.epochDay <= today + 6) d.dayOfWeek.getDisplayName(TextStyle.FULL, PT) else d.format(DateTimeFormatter.ofPattern("d 'de' MMMM", PT))).let { if (c.epochDay <= today + 6) it.replaceFirstChar(Char::uppercase) else "Em $it" } }
                Text(if (c.count == 1) "$day volta uma frase: “${c.first}”" else "$day voltam ${c.count} frases. A primeira: “${c.first}”", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
            }
            next?.let { (skill, why) ->
                Text("Uma aula curta: ${skill.title}", style = T.strong, modifier = Modifier.padding(top = 10.dp))
                why?.let { Text("Porque escapou: $it", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp)) }
                QuietButton("Treinar agora", Modifier.padding(top = 12.dp), Icons.School) { onTrain(skill, null) }
            }
        }
        if (w.sentences > 0) Text(
            "${w.sentences} ${if (w.sentences == 1) "frase dita" else "frases ditas"} em ligações nos últimos 7 dias" + (if (w.before > 0) "; nos 7 antes, ${w.before}." else ".") +
                if (w.review.better.isEmpty() && w.review.again.isEmpty()) " Com um pouco mais de conversa eu conto aqui o que melhorou e o que voltou." else "",
            style = T.small, color = L.c.soft,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OptionsScreen(p: Profile, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val profiles by remember { kit.dao.profiles() }.collectAsStateWithLifecycle(emptyList())
    val states by kit.store.state.collectAsStateWithLifecycle()
    val theme by kit.settings.theme.collectAsStateWithLifecycle(ThemeChoice.SYSTEM)
    val keep by remember(p.id) { kit.settings.keepRecordings(p.id) }.collectAsStateWithLifecycle(true)
    val melted by remember(p.id) { kit.settings.melted(p.id) }.collectAsStateWithLifecycle(true)
    val remembered by remember(p.id) { kit.dao.factsFlow(p.id) }.collectAsStateWithLifecycle(emptyList())
    // What was decided in a scene is no fact about anybody: it has its place next to the group calls.
    val facts = remembered.filter { !Agreement.isOne(it.text) }
    var speed by remember(p.id) { mutableFloatStateOf(p.voiceSpeed) }
    val chosenNoise by remember(p.id) { kit.settings.noise(p.id) }.collectAsStateWithLifecycle(null)
    val noise = chosenNoise ?: Noise.forLevel(p.level, p.isChild)
    var deleting by remember { mutableStateOf(false) }
    fun save(q: Profile) = scope.launch { kit.dao.update(q) }

    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.padding(vertical = 12.dp)) { RoundButton(Icons.Back, "Voltar") { nav.back() } }
        Text("Quem está falando?", style = T.title, color = L.c.ink)
        Row(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
            profiles.forEach { q ->
                Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { scope.launch { kit.settings.setCurrentProfile(q.id) } }.background(if (q.id == p.id) L.c.accentSoft else L.c.bg).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Picture(q.name, q.picture, 60.dp)
                    Text(q.name, style = T.label, color = L.c.ink, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { nav.go(NewProfile()) }.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(60.dp).clip(CircleShape).background(L.c.raised), Alignment.Center) { Icon(Icons.Add, null, Modifier.size(28.dp), L.c.ink) }
                Text("Novo", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
            }
        }

        Section("Régua")
        Panel {
            Buttons {
                Choice("Normal", p.strictness == Strictness.NORMAL) { save(p.copy(strictness = Strictness.NORMAL)) }
                Choice("Avançada", p.strictness == Strictness.ADVANCED) { save(p.copy(strictness = Strictness.ADVANCED)) }
            }
            Text(if (p.strictness == Strictness.NORMAL) "Marca o que atrapalha a entender você." else "Marca também sotaque forte, ritmo e melodia. As notas ficam mais baixas.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp))
            val numbers by remember(p.id) { kit.settings.numbers(p.id) }.collectAsStateWithLifecycle(true)
            Toggle("Notas em números", "Sem os números, cada nota vira uma palavra, como “muito bom”." + if (p.isChild) " Com crianças, o número erra mais do que com adultos." else "", numbers) { v -> scope.launch { kit.settings.setNumbers(p.id, v) } }
            Text("Sotaque aceito", style = T.label, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AccentTarget.ANY to "Qualquer um", AccentTarget.AMERICAN to "Americano", AccentTarget.BRITISH to "Britânico").forEach { (a, t) -> Choice(t, p.accent == a) { save(p.copy(accent = a)) } }
            }
        }

        Section("Conversa")
        Panel {
            Text("Velocidade da outra pessoa", style = T.label)
            Slider(speed, { speed = it }, valueRange = 0.7f..1.1f, steps = 7, onValueChangeFinished = { save(p.copy(voiceSpeed = speed)) })
            Text(if (speed < 0.85f) "Bem devagar" else if (speed < 0.97f) "Um pouco devagar" else "Natural", style = T.small, color = L.c.soft)
            val reads by remember(p.id) { kit.settings.captions(p.id) }.collectAsStateWithLifecycle(null)
            Text("Legendas na ligação", style = T.label, modifier = Modifier.padding(top = 16.dp))
            Text("“Depois de ouvir” treina o ouvido: a frase só aparece quando a pessoa termina.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
            Buttons { CaptionMode.entries.forEach { m -> Choice(m.title, m == (reads ?: if (p.captions) CaptionMode.LIVE else CaptionMode.OFF)) { scope.launch { kit.settings.setCaptions(p.id, m) } } } }
            Text("Som do lugar", style = T.label, modifier = Modifier.padding(top = 16.dp))
            Text("Rua, escola, restaurante: o barulho em volta de quem fala com você.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
            Buttons { Noise.entries.forEach { n -> Choice(n.title, n == noise) { scope.launch { kit.settings.setNoise(p.id, n) } } } }
            val time by remember(p.id) { kit.settings.patience(p.id) }.collectAsStateWithLifecycle(1.0)
            Toggle("Mais tempo para pensar", "Nas ligações e nas aulas, esperam mais por você antes de achar que terminou.", time > 1.0) { v -> scope.launch { kit.settings.setMoreTime(p.id, v) } }
            val up by remember(p.id) { kit.settings.speakingUp(p.id) }.collectAsStateWithLifecycle(false)
            Toggle("Interromper falando (experimental)", "Só com fone de ouvido: comece a falar, e a pessoa para e escuta. Sem fone, toque na tela. Ainda não foi provado num celular de verdade.", up) { v -> scope.launch { kit.settings.setSpeakingUp(p.id, v) } }
            val still by remember { kit.settings.still }.collectAsStateWithLifecycle(false)
            Toggle("Rosto parado", "Nas ligações, a pessoa aparece numa foto que não se mexe. Gasta menos bateria.", still) { v -> scope.launch { kit.settings.setStill(v) } }
            val expressive by remember(p.id) { kit.settings.expressive(p.id) }.collectAsStateWithLifecycle(false)
            Toggle("Rosto acompanha a cena (teste)", "Quem fala com você sorri mais numa boa notícia, ergue a sobrancelha numa pergunta e fala mais claro quando explica. Depende só da cena, nunca de como você está. Ainda não foi conferido por pessoas.", expressive) { v -> scope.launch { kit.settings.setExpressive(p.id, v) } }
            Toggle("Fala do dia a dia", "“Did you” soa como “didja”: as vozes falam assim, e as aulas mostram embaixo da frase. Devagar, elas dizem cada palavra.", melted) { v -> scope.launch { kit.settings.setMelted(p.id, v) } }
            Toggle("Guardar as gravações de ${p.name}", "Para ouvir as falas nos relatórios. Ficam 30 dias, só neste celular. Desligar apaga as que já existem.", keep) { v -> kit.scope.launch { kit.keepVoice(p, v) } }
            Text("Minutos por dia", style = T.label, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            Buttons { listOf(5, 10, 20, 30).forEach { m -> Choice("$m", p.minutesPerDay == m) { save(p.copy(minutesPerDay = m)) } } }
        }

        LivelyOptions(p)
        NewVoices(p) { nav.go(Models) }
        QwenOption(p)

        if (facts.isNotEmpty()) {
            Section("O que lembram de você")
            var all by remember { mutableStateOf(false) }
            Panel { facts.take(if (all) facts.size else 12).forEach { x -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.text, style = T.body); Text(x.heardBy.mapNotNull { id -> People.cast.firstOrNull { it.id == id }?.name }.joinToString(", ") { it }, style = T.small, color = L.c.soft) }; RoundButton(Icons.Close, "Esquecer", size = 48.dp, color = L.c.surface, tint = L.c.soft) { scope.launch { kit.dao.deleteFact(x.id) } } } } }
            if (facts.size > 12 && !all) QuietButton("Ver todas (${facts.size})", Modifier.padding(top = 10.dp)) { all = true }
        }

        Section("Partes do Lingo")
        LaunchedEffect(Unit) { kit.store.refresh() }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { kit.store.catalog.packs.filter { !it.manual }.forEach { k -> PackRow(k, states[k.id] ?: PackState.Missing) { nav.go(Models) } } }

        Section("Cópia de segurança")
        var note by remember { mutableStateOf<String?>(null) }
        val context = LocalContext.current
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri ->
            if (uri != null) scope.launch {
                note = runCatching { withContext(Dispatchers.IO) { val b = kit.backup.save(p); context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(b) } } }.fold({ "Cópia de ${p.name} guardada." }, { "Não consegui guardar nesse lugar." })
            }
        }
        val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                note = runCatching { withContext(Dispatchers.IO) { kit.backup.restore(context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }) } }
                    .fold({ id -> kit.settings.setCurrentProfile(id); "Perfil restaurado." }, { "Esse arquivo não é uma cópia do Lingo." })
            }
        }
        Panel {
            Text("Guarda o progresso de ${p.name} num arquivo seu: notas, aulas e revisões. As gravações da voz ficam de fora.", style = T.body, color = L.c.soft)
            Buttons(Modifier.padding(top = 12.dp)) {
                QuietButton("Guardar") { save.launch("lingo-${p.name.lowercase().filter { it.isLetterOrDigit() }}.json.gz") }
                QuietButton("Restaurar") { open.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream")) }
            }
            note?.let { Text(it, style = T.label, modifier = Modifier.padding(top = 10.dp)) }
        }

        Section("Aparência")
        Buttons { listOf(ThemeChoice.SYSTEM to "Do celular", ThemeChoice.LIGHT to "Clara", ThemeChoice.DARK to "Escura").forEach { (t, n) -> Choice(n, theme == t) { scope.launch { kit.settings.setTheme(t) } } } }

        Section("Perfil")
        if (!deleting) {
            QuietButton("Apagar o perfil de ${p.name}", Modifier.fillMaxWidth()) { deleting = true }
        } else {
            Panel(color = L.c.missSoft) {
                Text("Apagar tudo de ${p.name}?", style = T.heading)
                Text("Conversas, notas, aulas e gravações somem deste celular e não voltam.", style = T.body, modifier = Modifier.padding(vertical = 8.dp))
                Buttons {
                    QuietButton("Manter") { deleting = false }
                    QuietButton("Apagar tudo") {
                        val other = profiles.firstOrNull { it.id != p.id }
                        nav.navigate(if (other == null) NewProfile(true) else Today) { popUpTo(0) }
                        // This screen goes away with the profile: what deletes it has to outlive the screen.
                        kit.scope.launch {
                            kit.settings.setCurrentProfile(other?.id ?: 0)
                            val files = kit.dao.allTurns(p.id).mapNotNull { it.audio }
                            kit.dao.deleteProfile(p.id)
                            files.forEach { java.io.File(kit.recordings, it).delete() }
                        }
                    }
                }
            }
        }
        QuietButton("Registro de falhas", Modifier.fillMaxWidth().padding(top = 10.dp)) { nav.go(Failures) }
        QuietButton("Fontes e licenças", Modifier.fillMaxWidth().padding(top = 10.dp)) { nav.go(About) }
        Text("Notas e níveis são estimativas do Lingo, não um certificado. As pessoas das ligações são fictícias.", style = T.small, color = L.c.soft, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 26.dp).fillMaxWidth())
    }
}

@Composable
internal fun Toggle(title: String, text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // The whole line is the switch: easier to hit, and read aloud as one thing.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).toggleable(on, enabled, Role.Switch, onValueChange = onChange).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = T.label, color = if (enabled) L.c.ink else L.c.soft)
            Text(text, style = T.small, color = L.c.soft)
        }
        Switch(on, null, enabled = enabled)
    }
}

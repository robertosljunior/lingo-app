package app.lingo.speak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.grammar.SpokenGrammar
import app.lingo.core.learning.Badges
import app.lingo.core.learning.EarTraining
import app.lingo.core.learning.Fairness
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Listening
import app.lingo.core.learning.Skill
import app.lingo.core.people.People
import app.lingo.core.people.Person
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.names
import app.lingo.core.speech.Breaths
import app.lingo.core.speech.EvenVolume
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.Heard
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.SpeechAssessment
import app.lingo.speak.audio.Wav
import app.lingo.speak.data.CaptionMode
import app.lingo.speak.data.Profile
import app.lingo.speak.data.SessionRow
import app.lingo.speak.data.Study
import app.lingo.speak.data.Study.Companion.grammar
import app.lingo.speak.data.Study.Companion.notes
import app.lingo.speak.data.Study.Companion.scenario
import app.lingo.speak.data.Study.Companion.speech
import app.lingo.speak.data.TurnRow
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.talk.Booth
import app.lingo.speak.talk.message
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

private class ReportData(val session: SessionRow, val turns: List<TurnRow>, val modules: List<LearningModule>)

/** What happened in a call, from the most useful to the most detailed. */
@Composable
fun ReportScreen(p: Profile, r: Report, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember { Booth(kit, p) }
    DisposableEffect(Unit) { onDispose { booth.close() } }
    val data by produceState<ReportData?>(null, r.session) {
        // The marks of each sentence, the lessons and what the language model finds come in one after the other.
        combine(kit.dao.watchSession(r.session).filterNotNull(), kit.dao.turnsFlow(r.session)) { s, turns -> s to turns }
            .collect { (s, turns) -> value = ReportData(s, turns, s.notes().newModules.mapNotNull { kit.study.module(it) }) }
    }
    val reviewing by kit.reviewing.collectAsState()
    val d = data ?: return
    val s = d.session
    val notes = remember(s) { s.notes() }
    val person = People[s.personId ?: "grace"]
    val scenario = remember(s) { s.scenario() }
    val everybody = scenario?.cast?.names() ?: person.name
    val group = scenario?.isGroup == true
    val mine = d.turns.filter { it.byLearner }
    // The marks are still coming.
    val waiting = s.endedAt == 0L

    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            RoundButton(if (r.fresh) Icons.Close else Icons.Back, "Fechar") { if (!nav.back()) nav.navigate(Today) }
            if (!waiting) Tag("+${s.xp} pontos", L.c.accentSoft, L.c.ink, Icons.Star)
        }
        val spoken = if (waiting) mine.sumOf { it.audioMs } else s.speakingMs
        val silent = spoken == 0L
        // Reports of older versions do not know how much was judged; what they show was decided then.
        val short = s.overall == null && !silent && !waiting
        Text(if (!r.fresh) s.title else if (short) "Conversa curtinha" else "Que conversa!", style = T.hero, color = L.c.ink)
        val much = if (silent) (if (mine.size == 1) "1 resposta escrita" else "${mine.size} respostas escritas") else (if (mine.size == 1) "1 fala sua" else "${mine.size} falas suas") + " em ${duration(spoken)}"
        Text("${if (r.fresh) s.title + " com " else "Com "}$everybody, $much", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        notes.ended?.let { why -> Panel(Modifier.padding(top = 16.dp), color = L.c.closeSoft) { Text(why, style = T.body, color = L.c.ink) } }
        if (notes.praise.isNotBlank()) {
            Panel(Modifier.padding(top = 16.dp), color = L.c.goodSoft) { Text(notes.praise, style = T.strong, color = L.c.ink) }
        } else if (reviewing == s.id) {
            Panel(Modifier.padding(top = 16.dp), color = L.c.goodSoft) { Text("Relendo a conversa para achar jeitos mais naturais de dizer o que você disse. Eles aparecem aqui embaixo.", style = T.body, color = L.c.ink) }
        }

        // One thing that really went well, in the learner's own words, before any number.
        val best = remember(d.turns) { if (waiting) null else mine.filter { t -> t.grammar()?.isCorrect != false }.mapNotNull { t -> (t.speech() as? SpeechAssessment.Assessed)?.takeIf { it.words.size >= 5 && it.scores.overall >= 80 }?.let { t to it.scores.overall } }.maxByOrNull { it.second } }
        best?.let { (t, m) ->
            Panel(Modifier.padding(top = 16.dp), color = L.c.goodSoft) {
                Text("A sua melhor frase", style = T.label, color = L.c.good)
                Text("“${t.text}”", style = T.strong, color = L.c.ink, modifier = Modifier.padding(top = 4.dp))
                Text(if (LocalNumbers.current) "$m pontos" else verdict(m), style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
            }
        }

        if (waiting) {
            Arriving(mine, Modifier.padding(top = 20.dp))
        } else if (short) {
            TooShort(notes.judgedWords, Modifier.padding(top = 20.dp))
        } else {
            val parts = @Composable {
                Dimension("Pronúncia", s.pronunciation)
                Dimension("Fluência", s.fluency)
                Dimension("Ritmo e melodia", s.melody)
                Dimension("Gramática", s.grammar)
            }
            if (tight()) {
                ScoreRing(s.overall, Modifier.padding(top = 20.dp).align(Alignment.CenterHorizontally))
                Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp)) { parts() }
            } else {
                Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing(s.overall)
                    Column(Modifier.weight(1f).padding(start = 20.dp), Arrangement.spacedBy(12.dp)) { parts() }
                }
            }
            if (silent) Text("Escrevendo não há sons para avaliar. Quando puder, responda em voz alta.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 12.dp))
            else if (notes.margin > 0 && LocalNumbers.current) Text("Uma ligação deste tamanho pode errar uns ${notes.margin} pontos para mais ou para menos. O que vale é a soma de várias.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 12.dp))
        }
        if (d.modules.isNotEmpty()) {
            Section("Para praticar agora")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { d.modules.take(2).forEach { m -> ModuleCard(m) { nav.go(Lesson(m.id)) } } }
        } else if (!waiting) {
            // One thing that was really said, and a few minutes with it in other sentences. Null until it was looked for.
            val worth by produceState<List<Pair<Skill, String>>?>(null, s.id, d.turns) { value = listOfNotNull(kit.study.worthPractising(p, s.id)) }
            var opening by remember { mutableStateOf<Job?>(null) }
            worth?.let { found ->
                Section("Para praticar agora")
                Panel {
                    val what = found.firstOrNull()
                    Text(what?.first?.title ?: if (short || silent) "Ainda sei pouco para indicar uma aula" else "Nada escapou nesta conversa", style = T.heading)
                    Text(what?.second ?: "Escolha um som ou uma forma, e eu monto uma aula curta, com frases.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
                    if (what != null) QuietButton("Treinar em frases novas", Modifier.padding(top = 12.dp), Icons.School) { if (opening?.isActive != true) opening = scope.launch { nav.go(Lesson(kit.study.lessonFor(p, what.first))) } }
                    else QuietButton("Escolher uma aula", Modifier.padding(top = 12.dp), Icons.School) { nav.tab(Practice) }
                }
            }
        }
        if (s.wordsPerMinute != null) Pace(mine)
        val connected = kit.knowledge.connected
        val links = remember(d.turns) { mine.mapNotNull { it.speech() as? SpeechAssessment.Assessed }.map { LinksHeard.of(connected, it) } }
        val decided = links.sumOf { it.decided }
        if (!waiting && decided >= 4) {
            val joined = links.sumOf { it.joined }
            Panel(Modifier.padding(top = 12.dp), pad = 16.dp) {
                Text("Palavras juntas: $joined de $decided", style = T.label)
                Meter(joined / decided.toFloat(), Modifier.padding(vertical = 8.dp), if (joined >= decided * 0.75) L.c.good else L.c.close, 8.dp)
                val open = links.flatMap { it.apart }.firstOrNull()
                Text(if (open == null) "Você fala em blocos, como quem nasceu lá." else "“${open.first}” e “${open.second}” saíram separadas. ${open.link.hint}", style = T.body, color = L.c.soft)
            }
        }

        val goals = scenario?.situation?.goals.orEmpty()
        if (goals.isNotEmpty()) {
            Section("Objetivos")
            Panel {
                goals.forEachIndexed { i, g ->
                    val done = notes.goals.getOrElse(i) { false }
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (done) Icons.Check else Icons.Next, if (done) "feito" else "para a próxima", Modifier.size(20.dp), if (done) L.c.good else L.c.soft)
                        Text(g, style = T.body, color = if (done) L.c.ink else L.c.soft, modifier = Modifier.padding(start = 10.dp))
                    }
                }
            }
        }

        if (!waiting) notes.listening?.let { heard ->
            val step by produceState<EarTraining.Step?>(null, s.id) { value = kit.study.earTraining(p, s.id) }
            EarPanel(heard, step) { x ->
                kit.scope.launch {
                    x.captions?.let { kit.settings.setCaptions(p.id, when (it) { Listening.Captions.LIVE -> CaptionMode.LIVE; Listening.Captions.AFTER -> CaptionMode.AFTER; Listening.Captions.OFF -> CaptionMode.OFF }) }
                    x.noise?.let { kit.settings.setNoise(p.id, it) }
                    x.speed?.let { v -> kit.dao.profileNow(p.id)?.let { kit.dao.update(it.copy(voiceSpeed = v)) } }
                }
            }
        }

        Section("O que você disse")
        Text("Toque numa palavra para ver e ouvir.", style = T.small, color = L.c.soft, modifier = Modifier.padding(bottom = 8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            mine.forEach { t ->
                val before = d.turns.lastOrNull { it.position < t.position && !it.byLearner }?.text
                // In a group the names are already in the text, one line each.
                TurnCard(t, if (group) before?.lines()?.takeLast(3)?.joinToString("\n") else before?.let { "${person.name}: $it" },
                    voice = person, child = p.isChild, onSay = { who, text, slow -> scope.launch { booth.say(who, text, slow) } },
                    onHearMe = { a, b -> t.audio?.let { f -> scope.launch { File(kit.recordings, f).takeIf { it.exists() }?.let { booth.playMine(EvenVolume.of(Wav.read(it).pcm, MIC_RATE), a, b) } } } },
                    onHearBetter = { x -> scope.launch { booth.say(person, x) } },
                    // Only what is finished can be counted anew, and only a recording can be heard again.
                    onPutRight = if (!waiting && t.audio != null) ({ text -> kit.desk.again(p, s.id, t.position, text) }) else null,
                )
            }
        }

        if (notes.better.isNotEmpty()) {
            Section("Do jeito de quem nasceu lá")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                notes.better.forEach { b ->
                    Panel {
                        Text(b.said, style = T.body, color = L.c.soft)
                        Text(b.natural, style = T.speech, modifier = Modifier.padding(top = 4.dp))
                        Text(b.why, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
                        QuietButton("Ouvir", Modifier.padding(top = 10.dp), Icons.Sound) { scope.launch { booth.say(person, b.natural) } }
                    }
                }
            }
        }
        val asked by remember(p.id) { kit.settings.askedToKeep(p.id) }.collectAsState(true)
        if (!asked && !waiting && mine.any { it.audio != null }) {
            Panel(Modifier.padding(top = 18.dp)) {
                Text("Guardar as suas gravações?", style = T.heading)
                Text("Com elas dá para ouvir as suas falas aqui e perceber o quanto mudou. Ficam 30 dias, só neste celular. Dá para trocar de ideia nas Opções.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                Buttons {
                    QuietButton("Guardar") { kit.scope.launch { kit.keepVoice(p, true) } }
                    QuietButton("Não guardar") { kit.scope.launch { kit.keepVoice(p, false) } }
                }
            }
        }
        val local = (scenario?.cast ?: listOf(person)).flatMap { it.localWords }.let { if (group) it.shuffled(Random(s.id)).take(4) else it }
        if (local.isNotEmpty()) {
            Section(if (group) "Expressões deles" else "Palavras de ${person.city}")
            val soft = L.c.soft
            Panel { local.forEach { w -> Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(w.word) }; withStyle(SpanStyle(color = soft)) { append("  ${w.meaning}") } }, style = T.body, modifier = Modifier.padding(vertical = 4.dp)) } }
        }
        if (notes.newBadges.isNotEmpty()) {
            Section("Conquista nova")
            notes.newBadges.mapNotNull { id -> Badges.all.firstOrNull { it.id == id } }.forEach { b -> Panel(Modifier.padding(bottom = 8.dp), color = L.c.accentSoft) { Text(b.title, style = T.heading); Text(b.hint, style = T.body, color = L.c.soft) } }
        }
        if (notes.levelAfter > 0 && Prompts.cefr(notes.levelAfter) != Prompts.cefr(notes.levelBefore)) {
            Panel(Modifier.padding(top = 14.dp), color = L.c.accentSoft) { Text("Sua estimativa mudou de ${Prompts.cefr(notes.levelBefore)} para ${Prompts.cefr(notes.levelAfter)}.", style = T.strong) }
        }
        if (scenario != null && !waiting && mine.isNotEmpty()) Onward(p, scenario, nav)
        if (r.fresh) BigButton("Continuar", Modifier.fillMaxWidth().padding(top = 26.dp)) { if (!nav.back()) nav.navigate(Today) }
        Spacer(Modifier.height(30.dp))
    }
}

/** Where the same scene can go from here: the other side of the counter, or once more with something nobody expects. */
@Composable
private fun Onward(p: Profile, s: Scenario, nav: NavHostController) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val other = remember(s) { kit.study.otherSide(p, s) }
    val surprise by produceState(false, s) { value = kit.study.again(p, s) != null }
    if (other == null && !surprise) return
    Section("A mesma cena, de outro jeito")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        other?.let { o ->
            Panel(onClick = { scope.launch { nav.call(kit.study.call(p, o, s.personId)) } }) {
                Text("Trocar os papéis: ${o.title}", style = T.heading)
                Text(o.mission, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (surprise) Panel(onClick = { scope.launch { kit.study.again(p, s)?.let(nav::call) } }) {
            Text("De novo, com uma surpresa", style = T.heading)
            Text("Mesma pessoa, mesmo lugar, e alguma coisa sai do combinado.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

fun duration(ms: Long): String = (ms / 1000).let { if (it < 60) "$it s" else "${it / 60} min ${it % 60} s" }

/** The talk is here at once; what the ears make of it comes sentence by sentence. */
@Composable
private fun Arriving(mine: List<TurnRow>, modifier: Modifier = Modifier) {
    val done = mine.count { it.judged }
    Panel(modifier, color = L.c.accentSoft) {
        Text("Ouvindo de novo o que você disse", style = T.heading)
        Meter(done / mine.size.coerceAtLeast(1).toFloat(), Modifier.padding(vertical = 10.dp))
        Text("$done de ${mine.size} ${if (mine.size == 1) "fala avaliada" else "falas avaliadas"}. As notas aparecem aqui sozinhas; enquanto isso, a conversa já está aí embaixo.", style = T.body, color = L.c.soft)
    }
}

private val TurnRow.judged: Boolean get() = grammarJson != null || assessmentJson != null

/** Marks from a handful of words change with luck more than with the learner, so there are none; there is how much is missing. */
@Composable
private fun TooShort(judged: Int, modifier: Modifier = Modifier) {
    Panel(modifier, color = L.c.accentSoft) {
        Text("Ainda sem nota", style = T.heading)
        Meter(judged / Fairness.WORDS.toFloat(), Modifier.padding(vertical = 10.dp))
        Text(
            "Deu para avaliar ${if (judged == 1) "1 palavra" else "$judged palavras"}. A partir de ${Fairness.WORDS} a nota passa a dizer mais sobre você do que sobre a sorte. O que já apareceu está aqui embaixo.",
            style = T.body, color = L.c.soft,
        )
    }
}

/** How the others were heard, and one small change for the next call: whoever studies decides. */
@Composable
private fun EarPanel(heard: Listening, step: EarTraining.Step?, onTake: (EarTraining.Step) -> Unit) {
    if (heard.lines < 4 && heard.again == 0) return
    var taken by rememberSaveable { mutableStateOf(false) }
    Section("Seu ouvido")
    Panel {
        Text(
            if (heard.again == 0) "Você acompanhou ${heard.lines} falas sem pedir para repetir."
            else "Você pediu para ouvir de novo ${heard.again} de ${heard.lines} falas." + if (heard.solved > 0) " Devagar e sem barulho, " + (if (heard.solved >= heard.again) "deu para entender." else "deu para entender ${heard.solved}.") else "",
            style = T.strong,
        )
        if (step != null) {
            Text(if (taken) "Combinado: a próxima ligação já vem assim. Dá para mudar em Opções." else step.text, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
            if (!taken) QuietButton(if (step.harder) "Quero tentar" else "Quero assim", Modifier.padding(top = 12.dp)) { taken = true; onTake(step) }
        }
    }
}

@Composable
fun Dimension(name: String, score: Int?) {
    Column {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Text(name, style = T.label, color = L.c.ink, modifier = Modifier.weight(1f))
            Text(score?.let { mark(it) } ?: "sem nota", style = T.label, color = scoreColor(score))
        }
        Meter((score ?: 0) / 100f, Modifier.padding(top = 4.dp), scoreColor(score), 7.dp)
    }
}

/** Speed and melody are described, not only marked. */
@Composable
private fun Pace(turns: List<TurnRow>) {
    val judged = turns.mapNotNull { it.speech() as? SpeechAssessment.Assessed }
    val pace = judged.groupingBy { it.fluency.pace }.eachCount().maxByOrNull { it.value }?.key
    val flat = judged.count { it.intonation?.expressive == false } > judged.size / 2 && judged.size >= 3
    Panel(Modifier.padding(top = 18.dp), pad = 16.dp) {
        val steps = listOf("bem devagar", "devagar", "natural", "rápido", "rápido demais")
        val at = pace?.ordinal ?: 2
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
            steps.indices.forEach { i -> Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(if (i == at) (if (i == 2) L.c.good else L.c.close) else L.c.raised)) }
        }
        Text("Seu ritmo: ${steps[at]}", style = T.label, modifier = Modifier.padding(top = 10.dp))
        Text(
            when (pace) {
                FluencyResult.Pace.VERY_SLOW, FluencyResult.Pace.SLOW -> "Junte as palavras em blocos, em vez de dizer uma por uma."
                FluencyResult.Pace.FAST, FluencyResult.Pace.VERY_FAST -> "Respire nas vírgulas e estique as palavras importantes."
                else -> "É assim que se fala no dia a dia."
            },
            style = T.body, color = L.c.soft,
        )
        // One tip at a time. Looking for a word is everybody's right: only when most pauses break an idea is it worth saying.
        val pauses = judged.map(Breaths::pauses)
        val broken = pauses.flatMap { it.broken }
        if (broken.size >= 3 && broken.size > pauses.sumOf { it.natural }) broken.maxBy { it.ms }.let { b ->
            Text("Quase todas as pausas foram no meio de uma ideia, como em “${b.first} … ${b.second}”. Se precisar pensar, pare entre uma ideia e outra.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
        } else if (flat) Text("Sua voz ficou reta em várias frases. Escolha uma palavra por frase para brilhar.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun ModuleCard(m: LearningModule, begun: Boolean = false, onClick: () -> Unit) {
    Panel(onClick = onClick, color = L.c.accentSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.title, style = T.heading)
                Text(if (begun) "Continua de onde você parou." else m.reason, style = T.body, color = L.c.soft)
            }
            Icon(Icons.Play, if (begun) "continuar" else "começar", Modifier.size(28.dp), L.c.accent)
        }
    }
}

@Composable
private fun TurnCard(t: TurnRow, before: String?, voice: Person, child: Boolean, onSay: (Person, String, Boolean) -> Unit, onHearMe: (Int, Int) -> Unit, onHearBetter: (String) -> Unit, onPutRight: ((String) -> Unit)? = null) {
    var writing by remember(t.id) { mutableStateOf<String?>(null) }
    // Another text has other words: the one that was open is gone with the old one.
    var open by remember(t.id, t.assessmentJson) { mutableStateOf<Int?>(null) }
    val speech = remember(t.assessmentJson) { t.speech() }
    val grammar = remember(t.grammarJson) { t.grammar() }
    Panel {
        if (before != null) Text(before, style = T.small, color = L.c.soft, modifier = Modifier.padding(bottom = 8.dp))
        when (speech) {
            is SpeechAssessment.Assessed -> {
                val connected = LocalKit.current.knowledge.connected
                SpokenLine(speech.words, speech.text, selected = open, links = remember(speech) { LinksHeard.of(connected, speech).byWord }) { open = if (open == it) null else it }
                open?.let { i ->
                    val w = speech.words[i]
                    // A voice repeats what the learner said only when it was right, and not when nobody could tell.
                    WordAgain(speech, i, speech.text.takeIf { grammar?.let { g -> g.isCorrect && g.complete } == true }, voice, child, Modifier.padding(top = 10.dp), onSay, if (t.audio != null) ({ onHearMe(w.startMs, w.endMs) }) else null)
                }
            }
            is SpeechAssessment.NotAssessed -> {
                Text(t.text, style = T.speech)
                Text(speech.reason.message(talk = true), style = T.small, color = L.c.soft)
            }
            null -> Text(t.text, style = T.speech)
        }
        // Its marks may be about words that nobody said: they stand there to be looked at, and are counted nowhere.
        if ((t.sure ?: 1.0) < Heard.CLEAR) Text("Não entendi bem esta fala, então ela não conta: nem na nota, nem nas revisões.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
        if (t.audio != null) QuietButton("Ouvir minha fala", Modifier.padding(top = 10.dp), Icons.Play) { onHearMe(0, Int.MAX_VALUE) }
        if (onPutRight != null) writing.let { w ->
            if (w == null) {
                Text("Não foi isso que eu disse", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { writing = t.text }.padding(vertical = 6.dp))
            } else {
                OutlinedTextField(w, { writing = it.take(300) }, Modifier.fillMaxWidth().padding(top = 10.dp), label = { Text("O que você disse, em inglês") }, textStyle = T.body, shape = RoundedCornerShape(16.dp))
                Buttons(Modifier.padding(top = 8.dp)) {
                    QuietButton("Avaliar de novo") {
                        if (w.isNotBlank() && !w.trim().equals(t.text, true)) onPutRight(w)
                        writing = null
                    }
                    QuietButton("Deixar assim") { writing = null }
                }
            }
        }
        if (t.heard != null) Text("O app tinha entendido: ${t.heard}", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
        if (grammar != null && !grammar.isCorrect) Correction(grammar, Modifier.padding(top = 14.dp)) { onHearBetter(grammar.corrected) }
    }
}

/** The right sentence with the changes marked, and the rule behind each one. */
@Composable
fun Correction(g: GrammarResult, modifier: Modifier = Modifier, onHear: (() -> Unit)? = null) {
    val c = L.c
    Column(modifier) {
        if (g.model == null) {
            // Only part of the sentence was read: what was found is shown, and nothing is offered as the right sentence.
            Text("Um ajuste nesta frase", style = T.small, color = c.soft)
            g.issues.take(2).forEach { i ->
                Text(
                    buildAnnotatedString {
                        if (i.said.isNotBlank()) append("“${i.said}” → ")
                        withStyle(SpanStyle(color = c.good, fontWeight = FontWeight.Bold)) { append(if (i.better.isBlank()) "sem isso" else "“${i.better}”") }
                    },
                    style = T.speech, color = c.ink, modifier = Modifier.padding(top = 4.dp),
                )
                Text(i.skill.howTo, style = T.body, color = c.soft)
            }
            Text("Pode haver mais alguma coisa para acertar nela.", style = T.small, color = c.soft, modifier = Modifier.padding(top = 8.dp))
            return@Column
        }
        Text("Melhor assim", style = T.small, color = c.soft)
        val said = remember(g) { SpokenGrammar.words(g.original).map { it.lowercase() }.toSet() }
        Text(
            buildAnnotatedString {
                val ranges = SpokenGrammar.wordRanges(g.corrected)
                var at = 0
                for (r in ranges) {
                    append(g.corrected.substring(at, r.first))
                    val w = g.corrected.substring(r)
                    if (w.lowercase() in said) append(w) else withStyle(SpanStyle(color = c.good, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)) { append(w) }
                    at = r.last + 1
                }
                append(g.corrected.substring(at))
            },
            style = T.speech, color = c.ink,
        )
        g.issues.distinctBy { it.skillId }.take(3).forEach { i ->
            Text(i.skill.title, style = T.strong, color = c.ink, modifier = Modifier.padding(top = 8.dp))
            Text(i.skill.howTo, style = T.body, color = c.soft)
        }
        if (onHear != null) QuietButton("Ouvir a frase certa", Modifier.padding(top = 10.dp), Icons.Sound, onClick = onHear)
    }
}

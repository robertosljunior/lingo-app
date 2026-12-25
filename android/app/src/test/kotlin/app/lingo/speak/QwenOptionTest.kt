package app.lingo.speak

import android.app.ActivityManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Fit
import app.lingo.core.voice.Line
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Reason
import app.lingo.core.voice.Said
import app.lingo.speak.models.PackState
import app.lingo.speak.speech.QwenMemo
import app.lingo.speak.speech.QwenStudio
import app.lingo.speak.speech.Qwens
import app.lingo.speak.ui.ModelsScreen
import app.lingo.speak.ui.OptionsScreen
import app.lingo.speak.ui.QwenDeeds
import app.lingo.speak.ui.QwenLook
import app.lingo.speak.ui.QwenPanel
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The experiment of the options: off until somebody asks, honest about this phone, and gone without a trace. */
@RunWith(RobolectricTestRunner::class)
class QwenOptionTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val done = ArrayList<String>()
    private var look by mutableStateOf(QwenLook(PackState.Missing))
    private val line = Line("grace", "It's good to see you.", owner = 1)

    private val deeds = object : QwenDeeds {
        override fun fetch() { done += "fetch" }
        override fun stop() { done += "stop" }
        override fun today() { done += "today" }
        override fun theOther() { done += "other" }
        override fun somebodyElse() { done += "else" }
        override fun measure() { done += "measure" }
        override fun turn(on: Boolean) { done += "turn $on" }
        override fun forgive() { done += "forgive" }
        override fun remove() { done += "remove" }
    }

    @Before
    fun aLargePhone() = memory(8L shl 30, 5L shl 30)

    private fun memory(total: Long, free: Long) = shadowOf(kit.app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = total; availMem = free })

    private fun panel() = ui.show { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { QwenPanel(look, deeds) } }
    private fun tap(text: String) = ui.onNode(hasText(text, substring = true)).performScrollTo().performClick().also { ui.waitForIdle() }
    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private val switch get() = ui.onNode(isToggleable())
    private fun measured(fit: Fit) = QwenMemo.State(false, QwenMemo.Measured(fit, 900, if (fit == Fit.CALLS) 0.8f else 2.3f))

    /** 812 MB are not something one starts by touching a button by mistake. */
    @Test
    fun nothingIsFetchedBeforeAYes() {
        look = QwenLook(PackState.Missing, left = "812 MB", room = "9 GB", needs = "1,1 GB", licence = "Apache-2.0", source = "Alibaba Qwen")
        panel()
        tap("Baixar para comparar (812 MB)")
        for (t in listOf("812 MB pelo Wi-Fi", "1,1 GB livres", "9 GB", "Apache-2.0", "Baixar não liga a voz")) assertTrue(t, seen(t))
        assertEquals(emptyList<String>(), done)
        tap("Agora não")
        assertEquals(emptyList<String>(), done)
        assertTrue("there is no switch without the files", ui.onAllNodes(isToggleable()).fetchSemanticsNodes().isEmpty())
        tap("Baixar para comparar")
        tap("Baixar agora")
        assertEquals(listOf("fetch"), done)
        look = QwenLook(PackState.Downloading(300, 1000))
        ui.waitForIdle()
        assertTrue(seen("Baixando: 30%"))
        tap("Parar")
        assertEquals(listOf("fetch", "stop"), done)
        look = QwenLook(PackState.Missing, left = "500 MB", begun = true)
        ui.waitForIdle()
        assertTrue(seen("Continuar a baixar (faltam 500 MB)"))
        look = QwenLook(PackState.Failed(PackState.Reason.NEEDS_WIFI, 1, 2))
        ui.waitForIdle()
        assertTrue(seen("Esperando o Wi-Fi"))
    }

    @Test
    fun aSmallPhoneIsToldSo() {
        look = QwenLook(PackState.Missing, small = true)
        panel()
        assertTrue(seen("não tem memória"))
        assertFalse(seen("Baixar"))
    }

    /** It cannot be turned on before this phone has shown that it can speak in time. */
    @Test
    fun theSwitchWaitsForTheProof() {
        look = QwenLook(PackState.Ready)
        panel()
        switch.performScrollTo().assertIsOff().assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), done)
        tap("Medir neste celular")
        look = QwenLook(PackState.Ready, line = 1)
        ui.waitForIdle()
        assertTrue(seen("frase 2 de 4"))
        look = QwenLook(PackState.Ready, known = measured(Fit.PREVIEW))
        ui.waitForIdle()
        assertTrue(seen("só para comparar") && seen("2,3 s"))
        switch.assertIsNotEnabled()
        look = QwenLook(PackState.Ready, known = measured(Fit.CALLS))
        ui.waitForIdle()
        switch.assertIsEnabled().performClick()
        assertEquals(listOf("measure", "turn true"), done)
        // On, and yet somebody else speaks: that is said, and it can always be turned off.
        look = QwenLook(PackState.Ready, on = true, known = measured(Fit.PREVIEW), because = Reason.TOO_SLOW.text)
        ui.waitForIdle()
        switch.assertIsOn().assertIsEnabled()
        assertTrue(seen("agora fala a voz de hoje. Neste celular ela é lenta demais"))
        switch.performClick()
        assertEquals("turn false", done.last())
    }

    @Test
    fun comparingAndRemoving() {
        look = QwenLook(PackState.Ready, note = "Falou o Qwen3-TTS.")
        panel()
        tap("A de hoje")
        tap("A do Qwen")
        tap("Outra pessoa")
        assertTrue(seen("Falou o Qwen3-TTS"))
        tap("Apagar do celular")
        assertTrue("everybody who has it is told of", seen("todos os perfis"))
        tap("Agora não")
        tap("Apagar do celular")
        tap("Apagar")
        look = QwenLook(PackState.Ready, known = QwenMemo.State(true, null))
        ui.waitForIdle()
        assertTrue(seen("o app fechou enquanto ela trabalhava"))
        switch.performScrollTo().assertIsNotEnabled()
        tap("Tentar de novo")
        assertEquals(listOf("today", "other", "else", "remove", "forgive"), done)
    }

    @Test
    fun largeLettersCutNoWord() {
        RuntimeEnvironment.setFontScale(1.7f)
        look = QwenLook(PackState.Ready, on = true, known = measured(Fit.CALLS), note = "Falou o Qwen3-TTS. Começou em 0,9 s e ficou pronta em 4,2 s.")
        panel()
        assertEquals(emptyList<String>(), ui.brokenWords())
        look = QwenLook(PackState.Missing, left = "812 MB", room = "9 GB", needs = "1,1 GB", licence = "Apache-2.0", source = "Alibaba Qwen")
        ui.waitForIdle()
        tap("Baixar para comparar")
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    /** The first start offers what is needed, and not an experiment; the options do. */
    @Test
    fun itIsFoundOnlyInTheOptions() {
        val pack = kit.store.catalog["qwen"]
        assertTrue(pack.manual && !pack.required && pack.files.none { it.extra })
        assertTrue(pack.files.all { "/resolve/6022d84331574fd74994d253b77702492743fb42/" in it.url })
        ui.show { ModelsScreen { } }
        ui.waitUntil(20_000) { seen("Ouvido") }
        assertFalse(seen("Qwen"))
    }

    @Test
    fun theOptionsHaveIt() {
        val ana = runBlocking { newProfile() }
        ui.show { OptionsScreen(ana, rememberNavController()) }
        ui.waitUntil(20_000) { seen("Voz Qwen (beta)") }
        assertTrue(seen("Baixar para comparar"))
        assertEquals("nothing came by itself", PackState.Missing, kit.store.state.value["qwen"])
        assertFalse(File(kit.app.filesDir, "models/qwen").exists())
    }

    /** One learner turns it on, the other does not; when its files go, nobody has it on. */
    @Test
    fun everybodyHasTheirOwnSwitch() = runBlocking {
        assertFalse(kit.settings.qwen(1).first())
        kit.settings.setQwen(1, true)
        assertTrue(kit.settings.qwen(1).first())
        assertFalse(kit.settings.qwen(2).first())
        assertEquals(setOf(1L), kit.settings.qwenFor.first())
        kit.settings.setQwen(2, true)
        kit.settings.setQwen(1, false)
        assertEquals(setOf(2L), kit.settings.qwenFor.first())
        kit.settings.forgetQwen()
        assertEquals(emptySet<Long>(), kit.settings.qwenFor.first())
        assertFalse(kit.settings.qwen(2).first())
    }

    private fun studio() = QwenStudio(kit.app, File(kit.app.filesDir, "nothing")) { }
    private fun said(first: Long, whole: Long, seconds: Float, ending: Ending = Ending.Whole) = Said(Engine.QWEN, Engine.QWEN, null, "", false, ending, first, whole, seconds)

    /** What this phone can do is measured by its worst line, kept over the end of the app, and counts only for these files. */
    @Test
    fun thePhoneIsJudgedByItself() {
        val s = studio()
        assertEquals(Reason.UNTESTED, s.obstacle(line))
        assertNull("too few to tell", s.judge(List(3) { said(800, 2000, 4f) }))
        assertNull("the first line only wakes it up", s.judge(listOf(said(4000, 9000, 4f))))
        assertEquals(Reason.UNTESTED, s.obstacle(line))
        assertEquals("the first line only wakes it up", Fit.CALLS, s.judge(listOf(said(4000, 9000, 4f)) + List(3) { said(800 + it * 100L, 3000, 4f) }))
        assertNull(s.obstacle(line))
        assertNull(s.obstacle(line.copy(purpose = Purpose.GROUP)))
        assertEquals("a word cannot wait", Reason.NOT_HERE, s.obstacle(line.copy(purpose = Purpose.WORD)))
        studio().memo.state.value.measured!!.let { assertEquals(Fit.CALLS, it.fit); assertEquals(1000L, it.firstMs); assertEquals(0.75f, it.ratio, 0.01f) }
        // Three lines with holes in a real call say more than a trial.
        s.late()
        assertEquals(Reason.TOO_SLOW, studio().obstacle(line))
        assertEquals(Fit.PREVIEW, s.judge(List(4) { said(800, 8000, 4f) }))
        assertNull("it may still be compared", s.obstacle(line.copy(purpose = Purpose.PREVIEW)))
        assertEquals(Fit.NOWHERE, s.judge(List(4) { said(800, 8000, 4f, if (it == 2) Ending.Failed("only silence", false) else Ending.Whole) }))
        assertEquals("one line that takes minutes is enough", Fit.NOWHERE, s.judge(listOf(said(46_000, 223_000, 2.3f))))
        s.judge(List(4) { said(800, 2000, 4f) })
        s.hopeless(90_000)
        assertEquals(Reason.TOO_SLOW, studio().obstacle(line))
        s.memo.clear()
        assertEquals(Reason.UNTESTED, studio().obstacle(line))
    }

    @Test
    fun aPhoneWithoutRoomKeepsTheUsualVoice() {
        val fast = List(4) { said(800, 2000, 4f) }
        studio().judge(fast)
        memory(8L shl 30, 1L shl 30)
        assertEquals(Reason.NO_ROOM, studio().obstacle(line))
        assertEquals(Reason.NO_ROOM, studio().obstacle(line.copy(purpose = Purpose.PREVIEW)))
        memory(4L shl 30, 3L shl 30)
        assertEquals(Reason.SMALL_PHONE, studio().obstacle(line.copy(purpose = Purpose.PREVIEW)))
        assertTrue(studio().small)
    }

    /** The app ended while it was working: it rests until somebody asks, and the language model has nothing to do with it. */
    @Test
    fun aFallPutsItToRestAndNothingElse() {
        val mind = kit.engines.guard.falls
        studio().run { judge(List(4) { said(800, 2000, 4f) }); memo.trying = true }
        studio().run { begin(innocent = true); assertNull("closed by a person", obstacle(line)) }
        studio().memo.trying = true
        val s = studio()
        s.begin(innocent = false)
        assertEquals(Reason.RESTING, s.obstacle(line))
        assertEquals(Reason.RESTING, s.obstacle(line.copy(purpose = Purpose.PREVIEW)))
        studio().begin(innocent = false)
        assertEquals("one fall is counted once", 1, s.memo.falls)
        assertEquals(mind, kit.engines.guard.falls)
        s.guard.forgive()
        assertNull(s.obstacle(line))
        assertFalse(s.awake)
    }

    /** Six people have a voice there, and the files of all six are in the app. Nobody changes where they come from. */
    @Test
    fun everyVoiceIsThere() {
        for ((id, gain) in Qwens.CAST) app.lingo.core.voice.QwenVoice.parse(kit.app.assets.open("qwen/$id.qvoice").use { it.readBytes() }, gain).let { v ->
            assertEquals(1024, v.speaker.size)
            assertTrue(v.speaker.all { it.isFinite() } && v.speaker.any { it != 0f })
            assertNotNull(Qwens.ability(id))
        }
        assertEquals(Qwens.CAST.keys.map { "$it.qvoice" }.sorted(), kit.app.assets.list("qwen")!!.toList().sorted())
        assertTrue(Qwens.CAST.keys.all { id -> app.lingo.core.people.People.all.first { it.id == id }.let { !it.child } })
        for (id in listOf("olivia", "tom", "aoife", "isla", "arjun", "lily")) assertNull(Qwens.ability(id))
    }
}

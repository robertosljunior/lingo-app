package app.lingo.speak.ui

import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.lingo.speak.Kit
import app.lingo.speak.data.Profile
import app.lingo.speak.diagnostics.BlackBox
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable

val LocalKit = staticCompositionLocalOf<Kit> { error("no kit") }

@Serializable data object Today
@Serializable data object TalkRoute
@Serializable data object Practice
@Serializable data object Progress
@Serializable data class NewProfile(val first: Boolean = false)
@Serializable data object Models
@Serializable data object Options
@Serializable data object About
@Serializable data object Failures
@Serializable data class CallRoute(/** A scenario, ready to be played. */ val scenarioJson: String, /** The call that goes on after the line was cut; 0 for a new one. */ val before: Long = 0)
@Serializable data class Report(val session: Long, val fresh: Boolean = false)
@Serializable data class Lesson(val module: String)
@Serializable data object Review
@Serializable data class SkillRoute(val id: String)

private class Tab(val route: Any, val label: String, val icon: ImageVector)

private val tabs = listOf(Tab(Today, "Hoje", Icons.Home), Tab(TalkRoute, "Conversar", Icons.Chat), Tab(Practice, "Praticar", Icons.School), Tab(Progress, "Progresso", Icons.Chart))

@Composable
fun Shell() = CompositionLocalProvider(LocalStill provides noAnimations()) { Pages() }

@Composable
private fun Pages() {
    val kit = LocalKit.current
    // null while reading, so the first screen never flashes.
    val start by produceState<Any?>(null) {
        val id = kit.settings.currentProfileNow()
        value = if (id == 0L || kit.dao.profileNow(id) == null) NewProfile(first = true) else Today
    }
    val first = start ?: return Box(Modifier.fillMaxSize().background(L.c.bg), Alignment.Center) { CircularProgressIndicator() }
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val here = entry?.destination
    LaunchedEffect(here) { here?.route?.let { BlackBox.note("tela: ${it.substringAfterLast('.').substringBefore('/').substringBefore('?')}") } }
    KeepAwake(nav)
    BackAtOnce(nav)
    val onTab = tabs.any { t -> here?.hasRoute(t.route::class) == true }
    val still = LocalStill.current
    // Whoever hangs up with two quick taps finds the tabs under the second one: it opens none of them.
    val ready = settled(onTab)
    Scaffold(
        containerColor = L.c.bg,
        bottomBar = {
            // It leaves and comes back together with the page it belongs to.
            AnimatedVisibility(onTab, enter = slide(on = false, still).targetContentEnter, exit = slide(on = true, still).initialContentExit) {
                NavigationBar(containerColor = L.c.surface, contentColor = L.c.soft) {
                    tabs.forEach { t ->
                        val on = here?.hasRoute(t.route::class) == true
                        NavigationBarItem(
                            selected = on, onClick = { if (ready()) nav.tab(t.route) }, icon = { Icon(t.icon, null) }, label = { Text(t.label, style = T.small) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = L.c.accent, selectedTextColor = L.c.ink, indicatorColor = L.c.accentSoft, unselectedIconColor = L.c.soft, unselectedTextColor = L.c.soft),
                        )
                    }
                }
            }
        },
    ) { pad ->
        // Only the pages of the tabs make room for it. One that fills the screen keeps its size also while the bar comes back in.
        val bar = rememberUpdatedState(pad.calculateBottomPadding())
        Screens(nav, first, Modifier.fillMaxSize(), tabs.map { it.route }) {
            composable<NewProfile> { e -> NewProfileScreen(first = e.toRoute<NewProfile>().first, onDone = { nav.navigate(if (kit.store.essentialsReady) Today else Models) { popUpTo(0) } }, onBack = nav::back) }
            composable<Models> { ModelsScreen(onDone = { nav.navigate(Today) { popUpTo(0) } }) }
            composable<Today> { AboveBar(bar.value) { HomeScreen(it, nav) } }
            composable<TalkRoute> { AboveBar(bar.value) { TalkScreen(it, nav) } }
            composable<Practice> { AboveBar(bar.value) { PracticeScreen(it, nav) } }
            composable<Progress> { AboveBar(bar.value) { ProgressScreen(it, nav) } }
            composable<Options> { WithProfile { OptionsScreen(it, nav) } }
            composable<About> { AboutScreen(nav::back) }
            composable<Failures> { FailuresScreen(nav::back) }
            composable<CallRoute> { e -> WithProfile { p -> CallScreen(p, e.toRoute<CallRoute>().scenarioJson, before = e.toRoute<CallRoute>().before, onReport = { id -> nav.navigate(Report(id, true)) { popUpTo<CallRoute> { inclusive = true } } }, onLeave = { nav.leaveCall() }) } }
            composable<Report> { e -> WithProfile { ReportScreen(it, e.toRoute<Report>(), nav) } }
            composable<Lesson> { e -> WithProfile { LessonScreen(it, e.toRoute<Lesson>().module, nav) } }
            composable<Review> { WithProfile { ReviewScreen(it, nav) } }
            composable<SkillRoute> { e -> WithProfile { SkillScreen(it, e.toRoute<SkillRoute>().id, nav) } }
        }
    }
}

/** What a finger opens. The second of two quick taps finds the next screen already on its way, and does nothing. */
fun NavHostController.go(route: Any) {
    if (settled) navigate(route)
}

/** What a finger closes: two quick taps do not take the screen below away too. */
fun NavHostController.back(): Boolean = !settled || popBackStack()

/** A call goes away at any moment, also while it is still coming in; and only once, however often somebody hangs up. */
private fun NavHostController.leaveCall() {
    if (currentBackStackEntry?.destination?.hasRoute<CallRoute>() == true) popBackStack()
}

/**
 * A screen that comes back before the one above it was ever drawn is not told that the change has ended. It would stay half awake, and
 * [go] would open nothing from it any more. The time that counts is the one that was seen: a phone that needs half a second to draw a
 * new screen has not moved it yet, and the second half of a double tap is still on its way.
 */
@Composable
fun KeepAwake(nav: NavHostController) = LaunchedEffect(nav) {
    nav.currentBackStackEntryFlow.collectLatest {
        var last = withFrameNanos { t -> t }
        var seen = 0L
        while (seen < LONGER_THAN_A_CHANGE) withFrameNanos { t ->
            seen += minOf(t - last, A_PICTURE)
            last = t
        }
        if (!nav.settled) nav.navigatorProvider.getNavigator(ComposeNavigator::class.java).onTransitionComplete(it)
    }
}

/**
 * Back in the very moment of a tap, before anything was drawn: the pages themselves only listen for it from the next picture on, and
 * the whole app would close. Where they listen, or where there is no way back, this does nothing.
 */
@Composable
private fun BackAtOnce(nav: NavHostController) {
    val phone = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return
    DisposableEffect(nav, phone) {
        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                nav.popBackStack()
            }
        }
        val follow = NavController.OnDestinationChangedListener { n, _, _ -> back.isEnabled = n.previousBackStackEntry != null }
        phone.addCallback(back)
        nav.addOnDestinationChangedListener(follow)
        onDispose {
            nav.removeOnDestinationChangedListener(follow)
            back.remove()
        }
    }
}

/** Twice the time that a screen takes to come in, in nanoseconds. */
private const val LONGER_THAN_A_CHANGE = 2L * SLIDE * 1_000_000

/** No picture of a movement counts for more than this, however late the next one comes. */
private const val A_PICTURE = 34_000_000L

private val NavHostController.settled: Boolean get() = currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false

/** False for the first moments of what has just appeared, so that the second half of a double tap does not land on it. */
@Composable
fun settled(what: Any?): () -> Boolean {
    val done = remember(what) { AtomicBoolean(false) }
    LaunchedEffect(what) {
        val from = withFrameNanos { it }
        while (withFrameNanos { it } - from < 400_000_000L) Unit
        done.set(true)
    }
    return done::get
}

fun NavHostController.tab(route: Any) = navigate(route) {
    popUpTo(graph.startDestinationId) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** A page of a tab. What the [bar] at the bottom has taken, the keyboard does not take again. */
@Composable
private fun AboveBar(bar: Dp, content: @Composable (Profile) -> Unit) {
    val below = PaddingValues(bottom = bar)
    Box(Modifier.fillMaxSize().padding(below).consumeWindowInsets(below)) { WithProfile(content) }
}

@Composable
private fun WithProfile(content: @Composable (Profile) -> Unit) {
    val kit = LocalKit.current
    val p by kit.profile.collectAsStateWithLifecycle(null)
    val numbers by remember(p?.id) { p?.let { kit.settings.numbers(it.id) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    // Nothing is drawn before both are known: a number that was turned off must not flash.
    val who = p
    val shown = numbers
    if (who == null || shown == null) Box(Modifier.fillMaxSize().background(L.c.bg)) else CompositionLocalProvider(LocalNumbers provides shown) {
        // Another learner is another screen: nothing that was read for the one before stays for a moment under the name of the next.
        key(who.id) { content(who) }
    }
}

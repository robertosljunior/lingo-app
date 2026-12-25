package app.lingo.speak.ui

import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost

/** How long one screen, or one step of a lesson, takes to make way for the next, in milliseconds: long enough to see where one goes, too short to wait for. */
internal const val SLIDE = 220

/** Whoever switched animations off in Android finds the next screen in its place at once. */
val LocalStill = staticCompositionLocalOf { false }

/** Read again whenever the app comes back: that is where somebody has just been when they switched it. */
@Composable
fun noAnimations(): Boolean {
    val context = LocalContext.current
    fun read() = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var still by remember { mutableStateOf(read()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { still = read() }
    return still
}

private val pace = tween<IntOffset>(SLIDE, easing = FastOutSlowInEasing)

/** What is new comes from the right when one goes on, and from the left on the way back. The old one leaves on the other side. */
internal fun slide(on: Boolean, still: Boolean): ContentTransform = comes(on, still) togetherWith leaves(on, still)
private fun comes(on: Boolean, still: Boolean): EnterTransition = if (still) EnterTransition.None else slideInHorizontally(pace) { if (on) it else -it }
private fun leaves(on: Boolean, still: Boolean): ExitTransition = if (still) ExitTransition.None else slideOutHorizontally(pace) { if (on) -it else it }

/** Where a screen stands in the row of tabs; null for one that has no place there. */
private fun NavBackStackEntry.place(tabs: List<Any>): Int? = tabs.indexOfFirst { destination.hasRoute(it::class) }.takeIf { it >= 0 }

/**
 * The screens of the app and the way from one to the other: forward to the left, back to the right, and between two tabs towards the
 * side on which the next one stands.
 */
@Composable
internal fun Screens(nav: NavHostController, first: Any, modifier: Modifier = Modifier, tabs: List<Any> = emptyList(), still: Boolean = LocalStill.current, content: NavGraphBuilder.() -> Unit) {
    fun on(from: NavBackStackEntry, to: NavBackStackEntry): Boolean = from.place(tabs)?.let { a -> to.place(tabs)?.let { b -> b > a } } ?: true
    NavHost(
        nav, first, modifier,
        enterTransition = { comes(on(initialState, targetState), still) }, exitTransition = { leaves(on(initialState, targetState), still) },
        popEnterTransition = { comes(initialState.place(tabs) != null && on(initialState, targetState) && targetState.place(tabs) != null, still) },
        popExitTransition = { leaves(initialState.place(tabs) != null && on(initialState, targetState) && targetState.place(tabs) != null, still) },
        builder = content,
    )
}

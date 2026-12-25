package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lingo.speak.ui.KeepAwake
import app.lingo.speak.ui.Review
import app.lingo.speak.ui.SLIDE
import app.lingo.speak.ui.Screens
import app.lingo.speak.ui.Today
import app.lingo.speak.ui.back
import app.lingo.speak.ui.go
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Nothing opens before the screen has settled, so that a double tap does one thing. Then it has to settle, whatever the fingers did. */
@RunWith(RobolectricTestRunner::class)
class QuickTapsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController

    @Before
    fun twoScreens() {
        ui.setContent {
            nav = rememberNavController()
            KeepAwake(nav)
            Screens(nav, Today) {
                composable<Today> { Text("today") }
                composable<Review> { Text("review") }
            }
        }
        ui.waitForIdle()
        ui.mainClock.autoAdvance = false
    }

    private fun opened() = nav.currentBackStackEntry?.destination?.hasRoute(Review::class) == true
    private fun fingers(what: () -> Unit) = ui.runOnUiThread(what)

    @Test
    fun whoeverLeavesAtAnyMomentCanOpenAgain() {
        val dead = mutableListOf<Long>()
        // At 0 both taps were waiting for a phone that was busy, and nothing was drawn between them. The change itself takes a fifth of a
        // second, and after half a second whatever was opened has to answer again.
        for (after in listOf(0L, 16, 32, SLIDE / 2L, SLIDE - 16L, SLIDE.toLong(), SLIDE + 16L, 3000)) {
            fingers { nav.go(Review) }
            if (after > 0) ui.mainClock.advanceTimeBy(after)
            fingers { nav.popBackStack() }
            ui.mainClock.advanceTimeBy(550)
            fingers { nav.go(Review) }
            if (opened()) ui.mainClock.advanceTimeBy(550) else dead += after
            fingers { if (opened()) nav.popBackStack() }
            ui.mainClock.advanceTimeBy(550)
        }
        assertEquals("milliseconds after which nothing opened any more", emptyList<Long>(), dead)
    }

    @Test
    fun twoQuickTapsDoOneThing() {
        fingers { nav.go(Review); nav.go(Review) }
        ui.mainClock.advanceTimeBy(100)
        fingers { nav.go(Review) }
        ui.mainClock.advanceTimeBy(2000)
        fingers { nav.back(); nav.back() }
        assertEquals("the screen below stays", true, nav.currentBackStackEntry?.destination?.hasRoute(Today::class))
    }
}

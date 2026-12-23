package app.lingo.speak

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lingo.speak.data.ThemeChoice
import app.lingo.speak.diagnostics.Lab
import app.lingo.speak.ui.LingoTheme
import app.lingo.speak.ui.LocalKit
import app.lingo.speak.ui.Shell

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val kit = (application as LingoApp).kit
        if (savedInstanceState == null) Lab.run(kit, intent?.getStringExtra("lab"))
        setContent {
            val theme by kit.settings.theme.collectAsStateWithLifecycle(ThemeChoice.SYSTEM)
            CompositionLocalProvider(LocalKit provides kit) { LingoTheme(theme) { Shell() } }
        }
    }
}

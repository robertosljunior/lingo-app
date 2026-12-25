package app.lingo.speak.talk

import android.content.Context
import app.lingo.core.floor.Act
import app.lingo.core.floor.Sound
import app.lingo.core.people.Person
import app.lingo.speak.audio.Sounds
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The short sounds of the people on a call, "mm-hmm" and the like: one file for each, made once in the laboratory in the voice of that
 * person (tools/lab/acted.py). Only what people have listened to and found right is in the list; who has none nods.
 */
class Murmurs(private val context: Context, private val sounds: Sounds) : Quietly {
    private val rows: List<Row> by lazy { read(runCatching { context.assets.open("murmurs/list.tsv").bufferedReader().readLines() }.getOrDefault(emptyList())) }
    private val all: Map<String, List<Sound>> by lazy { rows.map { it.sound }.groupBy { it.who } }
    private val words: Map<String, String> by lazy { rows.associate { it.sound.name to it.says } }
    private val kept = ConcurrentHashMap<String, Small>()

    fun of(people: List<Person>): List<Sound> = people.flatMap { all[it.id].orEmpty() }

    override suspend fun sound(name: String): Small? = kept[name] ?: withContext(Dispatchers.IO) {
        sounds.read("murmurs/$name.ogg")?.let { s -> Small(FloatArray(s.size) { s[it] / 32768f }, words[name].orEmpty()) }?.also { kept[name] = it }
    }

    internal class Row(val sound: Sound, /** Its words. */ val says: String)

    internal companion object {
        /**
         * Who, what it does, its file, how long it lasts, its words. What the rules of the talk have no use for, or cannot read, is as if it were not there:
         * a list that knows more than the app once ended every call of a group (P3-16).
         */
        fun read(lines: List<String>): List<Row> = lines.mapNotNull { l ->
            val f = l.split('\t')
            val act = Act.entries.firstOrNull { it.sign && it.name == f.getOrNull(1) } ?: return@mapNotNull null
            Row(Sound(f[0], act, f.getOrNull(2)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null, f.getOrNull(3)?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null), f.getOrElse(4) { "" })
        }
    }
}

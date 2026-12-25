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
    /** Who, what it does, its file, how long it lasts, its words. */
    private val rows: List<List<String>> by lazy { runCatching { context.assets.open("murmurs/list.tsv").bufferedReader().readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }.map { it.split('\t') } }
    private val all: Map<String, List<Sound>> by lazy { rows.map { (who, act, name, lasts) -> Sound(who, Act.valueOf(act), name, lasts.toInt()) }.groupBy { it.who } }
    private val words: Map<String, String> by lazy { rows.associate { it[2] to it.getOrElse(4) { "" } } }
    private val kept = ConcurrentHashMap<String, Small>()

    fun of(people: List<Person>): List<Sound> = people.flatMap { all[it.id].orEmpty() }

    override suspend fun sound(name: String): Small? = kept[name] ?: withContext(Dispatchers.IO) {
        sounds.read("murmurs/$name.ogg")?.let { s -> Small(FloatArray(s.size) { s[it] / 32768f }, words[name].orEmpty()) }?.also { kept[name] = it }
    }
}

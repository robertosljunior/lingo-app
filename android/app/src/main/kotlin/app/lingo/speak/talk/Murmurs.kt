package app.lingo.speak.talk

import android.content.Context
import app.lingo.core.floor.Act
import app.lingo.core.floor.Sound
import app.lingo.core.people.Person

/**
 * The short sounds of the people on a call, "mm-hmm" and the like: one file for each, made once in the laboratory in the voice of that
 * person (tools/lab/acted.py). Only what people have listened to and found right is in the list; who has none nods.
 */
class Murmurs(private val context: Context) {
    private val all: Map<String, List<Sound>> by lazy {
        runCatching { context.assets.open("murmurs/list.tsv").bufferedReader().readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }.map { it.split('\t') }
            .map { (who, act, name, lasts) -> Sound(who, Act.valueOf(act), name, lasts.toInt()) }.groupBy { it.who }
    }

    fun of(people: List<Person>): List<Sound> = people.flatMap { all[it.id].orEmpty() }
}

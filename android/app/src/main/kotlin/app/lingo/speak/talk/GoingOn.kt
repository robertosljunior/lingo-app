package app.lingo.speak.talk

import app.lingo.core.people.Person
import app.lingo.core.scenario.Turn
import app.lingo.core.talk.Cue
import app.lingo.core.talk.SentenceSplitter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * A call that goes on after the line was cut: by the battery, by the system, or by somebody who had to go. The scene is where it was,
 * whoever spoke last says what happened, and asks again what was asked last; or, when the learner had answered already, they are answered.
 *
 * @param before everything that was said, in its order
 */
internal class GoingOn(private val partner: Partner, private val before: List<Turn>, private val people: List<Person>, private val learner: String) : Partner by partner {
    override fun begin(): Flow<Cue> = flow {
        val waiting = partner.caughtUp(before)
        val (who, words) = last(before, people)
        emit(Cue(who, back.random().replace("{name}", learner)))
        if (partner.finished) emit(Cue(who, "It was so nice to talk to you. Bye, $learner!")) else if (waiting != null) emitAll(waiting) else words.forEach { emit(Cue(who, it)) }
    }

    companion object {
        private val back = listOf("Oh, {name}, there you are! We were cut off.", "Hello? {name}? Ah, you're back! The line went dead.", "There you are again, {name}! I think we lost the connection.")

        /** Who spoke last, and the end of what they said. In a group every line begins with a name. */
        fun last(before: List<Turn>, people: List<Person>): Pair<Person, List<String>> {
            val line = before.lastOrNull { !it.byLearner }?.text.orEmpty().lines().last()
            val who = people.firstOrNull { people.size > 1 && line.startsWith("${it.name}: ") }
            val text = if (who == null) line else line.removePrefix("${who.name}: ")
            return (who ?: people.first()) to SentenceSplitter().let { s -> s.add("$text ") + listOfNotNull(s.rest()) }.takeLast(2)
        }

        /** For a language model, which remembers nothing of the talk by itself: a dozen turns are enough to go on from. */
        fun soFar(before: List<Turn>, people: List<Person>, learner: String): String = if (before.isEmpty()) "" else buildString {
            append("\n\nYou were already talking when the line was cut. This was said:\n")
            for (t in before.takeLast(12)) appendLine(if (t.byLearner) "$learner: ${t.text}" else if (people.size > 1) t.text else "${people.first().name}: ${t.text}")
            append("Now the line is back. Go on from there. Do not greet again and do not begin again.")
        }
    }
}

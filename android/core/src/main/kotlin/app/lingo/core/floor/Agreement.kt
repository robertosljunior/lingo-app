package app.lingo.core.floor

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a learner decided in a scene, for the next time they meet the same people there. It is part of a story: it says nothing about
 * the learner, is never told to anybody as something true of them, and before it counts again somebody asks whether it still does.
 */
@Serializable
data class Agreement(val scene: String, val title: String, val ideas: List<Settled>) {
    @Serializable
    data class Settled(val id: String, val what: String, val by: String, val yes: Boolean, val details: Map<String, String> = emptyMap())

    fun written(): String = MARK + json.encodeToString(serializer(), this)

    /** For whoever wants to see or to forget it: "the small one, on Monday". */
    val told: String get() = ideas.joinToString("; ") { i -> i.details.values.joinToString(", ").ifEmpty { if (i.yes) i.what else "not to ${i.what}" } }

    companion object {
        private const val MARK = "@scene "
        private val json = Json { ignoreUnknownKeys = true }

        /** Only what the learner has said yes or no to, or has settled; what the others said to each other is forgotten. */
        fun of(scene: String, title: String, l: Ledger): Agreement? = l.all.filter { i -> i.stands != Idea.Stands.OPEN && i.decidedBy == LEARNER || i.details.values.any { it.by == LEARNER } }
            .map { i -> Settled(i.id, i.what, i.by, i.yes, i.details.filterValues { it.by == LEARNER }.mapValues { it.value.value }) }.takeIf { it.isNotEmpty() }?.let { Agreement(scene, title, it) }

        /** Null for whatever else is remembered about somebody. */
        fun read(text: String): Agreement? = if (!isOne(text)) null else runCatching { json.decodeFromString(serializer(), text.removePrefix(MARK)) }.getOrNull()
        fun isOne(text: String): Boolean = text.startsWith(MARK)
    }
}

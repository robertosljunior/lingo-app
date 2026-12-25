package app.lingo.core.floor

/** The one who learns, wherever a person of the call could stand. Nobody in the cast has this id. */
const val LEARNER = "learner"

/**
 * Something that was put on the table: who proposed it, whether it still says yes to the thing itself, and what became of it.
 * People build on it, doubt it or ask about it, and none of that makes sense once it was taken back.
 */
data class Idea(
    val id: String,
    /** As it follows "if we": "start with one store". */
    val what: String,
    val by: String,
    /** False once somebody said "let's not": the plan is off, and nobody may go on as if it held. */
    val yes: Boolean = true,
    val stands: Stands = Stands.OPEN,
    /** The turn in which it was last touched. */
    val turn: Int = 0,
    /** What has been settled about it: "store" is "the small one", "date" is "the fifth of March". */
    val details: Map<String, Detail> = emptyMap(),
    /** Who said yes or no to it last. */
    val decidedBy: String? = null,
) {
    enum class Stands { OPEN, AGREED, REFUSED, CLOSED }

    /** It is off, and whoever said so has said what they want instead: "No, the one with dinosaurs." Nobody asks for it once more. */
    val replaced: Boolean get() = !yes && details.values.any { it.turn == turn }

    /** The newest word counts, and it is known whose it was. */
    data class Detail(val value: String, val by: String, val turn: Int)
}

/** What a sentence does to an idea. An "mm-hmm" does nothing, so there is no claim for it. */
sealed interface Claim {
    val idea: String
}

data class Proposes(override val idea: String, val what: String, val yes: Boolean = true) : Claim

/** Says yes or no to somebody else's idea. */
data class Decides(override val idea: String, val yes: Boolean) : Claim

data class Settles(override val idea: String, val about: String, val value: String) : Claim

/** "Okay, next item." */
data class Closes(override val idea: String) : Claim

/**
 * What has been said on this call and still holds. Only what was heard counts: a line that was cut before its idea came out has
 * proposed nothing.
 */
class Ledger {
    private val ideas = LinkedHashMap<String, Idea>()
    val all: List<Idea> get() = ideas.values.toList()

    private class Coming(val turn: Int, val by: String, val claims: List<Claim>)

    private var coming: Coming? = null

    /** What people are talking about: the last idea that somebody touched, unless it is closed. */
    val current: Idea? get() = ideas.values.maxByOrNull { it.turn }?.takeIf { it.stands != Idea.Stands.CLOSED }

    operator fun get(id: String): Idea? = ideas[id]
    val open: List<Idea> get() = ideas.values.filter { it.stands == Idea.Stands.OPEN }
    val agreed: List<Idea> get() = ideas.values.filter { it.yes && it.stands == Idea.Stands.AGREED }

    /** Somebody begins to say this. */
    fun says(turn: Int, by: String, claims: List<Claim>) {
        coming = if (claims.isEmpty()) null else Coming(turn, by, claims)
    }

    /** And it was heard to its end. */
    fun heard(turn: Int) {
        val c = coming?.takeIf { it.turn == turn } ?: return
        coming = null
        c.claims.forEach { take(it, c.by, turn) }
    }

    /** It was cut: nobody knows what it would have been. */
    fun cut() {
        coming = null
    }

    /** From another call: it holds as soon as somebody has asked whether it still does. */
    fun recall(a: Agreement) = a.ideas.forEach { i ->
        ideas[i.id] = Idea(i.id, i.what, i.by, i.yes, if (i.yes) Idea.Stands.AGREED else Idea.Stands.REFUSED, 0, i.details.mapValues { Idea.Detail(it.value, LEARNER, 0) }, LEARNER)
    }

    /** It does not hold any more, and everything about it is open. */
    fun forget(id: String) {
        ideas.remove(id)
    }

    /** Another day, another store: this one thing about it is open again, and the rest still holds. */
    fun reopen(id: String, about: String) {
        ideas[id]?.let { ideas[id] = it.copy(details = it.details - about) }
    }

    fun take(c: Claim, by: String, turn: Int) {
        val old = ideas[c.idea]
        ideas[c.idea] = when (c) {
            // Proposed again after a no, it is open again; a change of mind by anybody turns it off.
            is Proposes -> Idea(c.idea, c.what, if (old != null && !c.yes) old.by else by, c.yes, if (c.yes) Idea.Stands.OPEN else Idea.Stands.REFUSED, turn, old?.details.orEmpty(), if (c.yes) null else by)
            is Decides -> (old ?: return).copy(yes = c.yes, stands = if (c.yes) Idea.Stands.AGREED else Idea.Stands.REFUSED, turn = turn, decidedBy = by)
            is Settles -> (old ?: return).let { o ->
                val now = o.details[c.about]
                // The learner has put it right: nobody brings the old date back.
                if (now != null && (now.turn > turn || now.by == LEARNER && by != LEARNER)) o else o.copy(details = o.details + (c.about to Idea.Detail(c.value, by, turn)), turn = turn)
            }
            is Closes -> (old ?: return).copy(stands = Idea.Stands.CLOSED, turn = turn)
        }
    }
}

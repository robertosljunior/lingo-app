package app.lingo.core.floor

import app.lingo.core.scenario.Repair

/**
 * One possible answer to a [Question], with the words it is given in. "yes" and "no" among them stand for every way to say that. A word with a full stop
 * counts only where it describes nothing else: "small." is in "the small, please" and not in "a small question".
 */
internal class Choice(words: List<String>, value: String) {
    /** "+the small one" says yes to the plan as well, "-another one" says no. A date alone says neither. */
    val yes = if (value.startsWith("+")) true else if (value.startsWith("-")) false else null

    /** "?somewhere else": they want another one, and have not said which. */
    val other = value.startsWith("?")
    val value = if (value.first() in "+-?") value.drop(1) else value
    val anyYes = "yes" in words
    val anyNo = "no" in words
    private val words = words.filter { it != "yes" && it != "no" }.sortedByDescending { it.length }
    private val pattern = this.words.takeIf { it.isNotEmpty() }?.let(::pattern)

    fun places(text: String): List<IntRange> = pattern?.findAll(text)?.map { it.range }?.toList().orEmpty()

    /** One of [these] is among its words, and was said. */
    fun isSaid(text: String, these: Set<String>): Boolean = words.filter { it in these }.let { it.isNotEmpty() && pattern(it).containsMatchIn(text) }

    private companion object {
        const val ALONE = "(?=[^\\w']*(?:$|(?:is|are|has|have|can|could|will|would|should|looks|sounds|seems|works|please|i|for|because|too|also|first|then|than|now|maybe|if|with|in|on|at|near|of|so|but|and|or|very|really|again)(?!\\w)))"
        const val DESCRIBES = "(?<!(?:i'm|we're|are|is|it's|that's|be|was|were|am|very|so|too|feel|they're|you're) )"

        fun pattern(words: List<String>) = Regex("(?<![\\w'])(?:${words.joinToString("|") { if (it.endsWith(".")) DESCRIBES + Regex.escape(it.dropLast(1)) + "(?!\\w)" + ALONE else Regex.escape(it) + "(?!\\w)(?!'(?!s(?!\\w))\\w)" }})", RegexOption.IGNORE_CASE)
    }
}

/**
 * What somebody who is still learning wants, read from everything they say. People say more than their answer: in "my wife works on Friday, so Saturday" Friday
 * is the reason, in "I like the lake, but I prefer the beach" the lake has lost, "on Friday, no, sorry, on Saturday" takes the first one back, and "is the lake
 * cold?" chooses nothing. What cannot be told is left open: to ask again costs little, and to go on with the opposite of what somebody has said costs their trust.
 */
internal class Reading(heard: String, choices: List<Choice>, /** What the plan is about, "party" or "pizza": "I don't want a party" is a no to all of it. */ private val plans: Set<String> = emptySet()) {
    /** A piece of a sentence with a thought of its own. */
    private class Piece(val raw: String, val from: Int, /** What joins it to the piece before: but, so, because, if, and, or. */ val link: String, /** Something they want to know, and no answer. */ val asks: Boolean, proposes: Boolean) {
        /** Without the little words that people begin with. */
        val text = raw.lowercase().replace(Regex("[^\\w' ]"), " ").replace(Regex(" +"), " ").trim().replace(filler, "").replace(Regex("(?: (?:guys|sorry|folks|my friends))+$"), "")

        /** "How about Saturday?" "Yes, but can we leave one day later?" */
        val proposes = proposes || proposal.containsMatchIn(text)

        /** It only says why the next one is so. */
        var reason = link == "because"
        val verbless: Boolean get() = text.split(' ').none { it in verbs || it.endsWith("n't") || it.endsWith("'ll") || it.endsWith("'d") && it != "o'd" }
        val sure: Boolean get() = !doubting.containsMatchIn(text)

        /** One more thing of a list, "or the mountains". */
        val goesOn: Boolean get() = (link == "or" || link == "and") && verbless
        val denied: Boolean get() = denial.containsMatchIn(text.replace(friendly, " ").replace(asksWhyNot, ""))
    }

    private class Mention(val piece: Int, val at: IntRange, val choice: Choice, val worth: Int)
    private class Signal(val piece: Int, val yes: Boolean, val kind: Kind)
    private enum class Kind { WORD, IDIOM, ABLE, LOOK, PLAN }

    /** "I don't want a party", "no pet for me". */
    private val noPlan = plans.takeIf { it.isNotEmpty() }?.joinToString("|") { Regex.escape(it) }?.let { Regex("\\b(?:don't|do not) want (?:to \\w+ )?(?:a |an |any |the |this |another )?(?:\\w+ )?(?:$it)s?(?: (?:now|today|tonight|this|any ?more|at all|for me|please|here)\\b.*)?$|(?:^|\\bthink |\\bprefer )no (?:$it)s?\\b(?! (?:with|without))") }

    private val told = Repair.last(heard.replace('’', '\''), keepsWaiting = true)
    private val calm = thinking.replace(told) { " ".repeat(it.value.length) }
    private val pieces = pieces(calm, choices).also { all -> all.zipWithNext { a, b -> if (a.reason && b.link == "so" && purpose.containsMatchIn(b.text) && choices.none { it.places(b.raw).isNotEmpty() }) a.reason = false.also { b.reason = true } } }
        // "Because on Friday and Saturday I have visitors."
        .also { all -> all.zipWithNext { a, b -> if (a.link == "because" && b.link == "and") b.reason = true } }
    private val mentions = ArrayList<Mention>().also { all -> pieces.forEachIndexed { i, p -> all += mentions(i, p, choices.filter { !it.anyYes && !it.anyNo }, all.lastOrNull()?.takeIf { it.piece == i - 1 && p.goesOn }?.worth) } }

    /** The answer that was named and is wanted; null when nobody can say which. */
    val named: Choice? = chosen()

    /** What was named and is not wanted. */
    val against: Set<Choice> = mentions.filter { it.worth < 0 }.map { it.choice }.toSet() - setOfNotNull(named)

    /** Nobody knows yet, and they say so. */
    val unsure: Boolean = pieces.any { !it.sure }

    private val signals = pieces.flatMapIndexed { i, p -> signals(i, p, choices.firstOrNull { it.anyYes }, choices.firstOrNull { it.anyNo }) }

    /** The yes or the no in whatever words, "why not?" and "I'm afraid not" among them; null when there was neither, or when only [looks] would tell. */
    val says: Boolean? = signals.filter { it.kind == Kind.WORD || it.kind == Kind.IDIOM || it.kind == Kind.ABLE }.ifEmpty { signals.filter { it.kind == Kind.PLAN } }.lastOrNull()?.let { s ->
        // "No, it's perfect." "No, that's fine."
        s.yes || s.kind == Kind.WORD && signals.any { it.piece == s.piece + 1 && it.yes && it.kind == Kind.LOOK && pieces[it.piece].link != "but" }
    }

    /** The yes or the no that came after everything that was named. */
    val lastWord: Boolean? = signals.lastOrNull { it.kind != Kind.LOOK && it.kind != Kind.PLAN }?.takeIf { s -> mentions.none { it.worth > 0 && it.piece >= s.piece } }?.yes

    /** How they find it, when they say neither yes nor no: "it's hard", "that would be perfect". */
    val looks: Boolean? = signals.lastOrNull { it.kind == Kind.LOOK }?.yes

    /** They speak for the plan itself, or against it, and not only for one thing about it: "good idea!", "let's not do it". */
    val plan: Boolean? = pieces.indices.lastOrNull { refuses(it) }?.let { false } ?: signals.lastOrNull { it.kind == Kind.IDIOM }?.yes ?: true.takeIf { pieces.count { it.text.isNotEmpty() } == 1 && says == true }

    /** They do so in so many words, and not with a yes alone. */
    val speaksUp: Boolean = signals.any { it.kind == Kind.IDIOM }

    /** They want nothing of the plan, whatever was asked about it. */
    val refuses: Boolean = pieces.indices.any { i -> refuses(i) && mentions.none { it.piece >= i && it.worth > 0 } }

    /** The words for what they want, or everything without what they only named: nobody cheers for the beach when "the mountains are cheaper than the beach". */
    val meant: String = pieces.indices.filter { i -> named == null || mentions.any { it.piece == i && it.choice === named && it.worth > 0 } }.joinToString(", ") { i ->
        mentions.filter { it.piece == i && it.choice !== named }.sortedByDescending { it.at.first }.fold(pieces[i].raw) { t, m -> t.removeRange(m.at.first - pieces[i].from, m.at.last + 1 - pieces[i].from) }
    }

    private fun refuses(i: Int): Boolean = pieces[i].let { p -> !p.asks && !p.reason && (refusal.containsMatchIn(p.text) || !p.denied && waits.containsMatchIn(p.text) || noPlan?.containsMatchIn(p.text) == true) && mentions.none { it.piece == i && it.worth > 0 } }

    private fun chosen(): Choice? {
        // "A hotel... but wait, I have a friend here!"
        val again = pieces.indexOfLast { it.text == "wait" && it.link != "" || it.text == "no wait" }.takeIf { w -> mentions.any { it.piece > w && it.worth > 0 } } ?: -1
        val open = mentions.filter { it.worth > 0 && it.piece > again }.ifEmpty {
            // "Everything in the corner store is simple, so I'd start there."
            val k = pieces.indexOfLast { it.link == "so" && wants.containsMatchIn(it.text) && there.containsMatchIn(it.text) }
            mentions.filter { it.worth == 0 && it.piece in k - 2 until k && !pieces[it.piece].asks }.let { all -> all.filter { it.piece == all.last().piece } }.map { Mention(it.piece, it.at, it.choice, CHOSEN) }
        }
        val best = open.filter { m -> m.worth == open.maxOf { it.worth } }
        // Among equals the last word counts; within one piece the first, "a hotel near the airport".
        val m = best.lastOrNull()?.let { l -> best.first { it.piece == l.piece } } ?: return null
        // "Friday or Saturday", "the beach and the mountains": both were named, and nobody has chosen.
        val list = pieces[m.piece].goesOn && open.any { it.piece == m.piece - 1 && it.choice !== m.choice }
        return m.choice.takeIf { !list }
    }

    /** @param before what became of the one that this piece only adds another one to */
    private fun mentions(i: Int, p: Piece, choices: List<Choice>, before: Int?): List<Mention> {
        val found = choices.flatMap { c -> c.places(p.raw).map { it to c } }.sortedByDescending { (r, _) -> r.last - r.first }
        val apart = ArrayList<Pair<IntRange, Choice>>()
        for (f in found) if (apart.none { (r, _) -> r.first <= f.first.last && f.first.first <= r.last }) apart += f
        // "Something about space" is about space.
        if (apart.size > 1) apart.removeAll { (r, _) -> p.raw.substring(r).equals("something", ignoreCase = true) }
        apart.sortBy { it.first.first }
        // "Not the lake, the beach" without its comma.
        val turned = p.denied && apart.size > 1 && Regex("^(?:it's |but |and )?not (?:\\w+ ){0,2}$").containsMatchIn(p.raw.substring(0, apart[0].first.first).lowercase())
        // "I don't like the beach or the mountains", "I had a cat and a dog": the second one goes with the first.
        val first = pieces.getOrNull(i - 1)?.takeIf { p.goesOn }
        val most = before?.takeIf { it <= 0 } ?: CHOSEN
        return apart.mapIndexed { k, (r, c) ->
            val own = if (turned && k > 0) CHOSEN else worth(p, r, k > 0)
            Mention(i, p.from + r.first..p.from + r.last, c, minOf(most, if (first == null || first.sure && !first.denied && !first.asks && !first.reason) own else if (first.sure && first.denied) minOf(own, -1) else 0))
        }
    }

    /** How much somebody wants what they name there: below zero when they do not want it, and nothing when they only speak of it. */
    private fun worth(p: Piece, at: IntRange, second: Boolean): Int {
        val before = p.raw.substring(0, at.first).lowercase()
        val t = p.text
        // "Nobody." may be an answer itself, and denies nothing then.
        // "At home, without waiters" is at home.
        val rest = p.raw.substring(at.last + 1).lowercase().replace(Regex("\\b(?:with no|without)\\b.*"), "")
        val denied = p.denied && (denial.containsMatchIn(before.replace(friendly, " ")) || denial.containsMatchIn(rest.replace(friendly, " "))) && !(p.proposes && asksWhyNot.containsMatchIn(t) && !denial.containsMatchIn(rest))
        return when {
            p.asks || p.reason -> 0
            // "I can't leave before Saturday."
            notBefore.containsMatchIn(before) && "wait" !in before -> CHOSEN
            lost.containsMatchIn(before) || second && "prefer" in t && Regex("\\bto (?:the |a |go |my )*$").containsMatchIn(before) -> 0
            !p.sure -> 0
            denied || !p.proposes && dislike.containsMatchIn(t) -> -1
            p.link == "if" || p.link == "although" -> 1
            p.proposes || wants.containsMatchIn(t) || orders.containsMatchIn(t) -> CHOSEN
            // "I lost my glasses on the beach last year", "my fridge is empty": that is a story, and no choice.
            past.containsMatchIn(t) || !p.verbless && (others.containsMatchIn(t) || Regex("\\b(?:my|your|his|her|their) $").containsMatchIn(before)) -> 0
            p.verbless -> CHOSEN
            likes.containsMatchIn(t) -> 3
            else -> 2
        }
    }

    private fun signals(i: Int, p: Piece, yes: Choice?, no: Choice?): List<Signal> {
        val t = p.text
        if (p.asks && !whyNot.matches(t) || p.reason || p.link == "if" || t.isEmpty() || !p.verbless && third.containsMatchIn(t)) return emptyList()
        val plain = t.replace(friendly, " ")
        val denied = p.denied
        fun has(c: Choice?) = c != null && c.places(p.raw).isNotEmpty()
        return listOfNotNull(
            when {
                !p.sure -> null
                friendlyYes.containsMatchIn(t) -> Signal(i, true, Kind.IDIOM)
                noWord.containsMatchIn(t) -> Signal(i, false, Kind.WORD)
                badIdea.containsMatchIn(t) -> Signal(i, denied, Kind.IDIOM)
                approves.containsMatchIn(t) -> Signal(i, !denied, Kind.IDIOM)
                // "I want to say yes, but…" "Yes, I can hear you."
                yesWord.containsMatchIn(t) -> Signal(i, !(denied && t.endsWith(" yes")), Kind.WORD).takeIf { !wishes.containsMatchIn(t) && pieces.getOrNull(i + 1)?.let { hears.containsMatchIn(it.text) } != true }
                unable.containsMatchIn(t) -> Signal(i, false, Kind.ABLE)
                able.containsMatchIn(t) -> Signal(i, !denied, Kind.ABLE)
                // Words that say no themselves, "not a good moment", are not turned around by it.
                has(no) -> Signal(i, denied && no!!.places(p.raw).none { denial.containsMatchIn(p.raw.substring(it).lowercase()) }, Kind.IDIOM)
                has(yes) -> if (denied || dislike.containsMatchIn(t)) Signal(i, false, Kind.IDIOM) else Signal(i, true, Kind.PLAN)
                else -> null
            },
            look(plain, denied)?.takeIf { p.sure && mentions.none { it.piece == i } }?.let { Signal(i, it, Kind.LOOK) },
        )
    }

    /** "It's hard" and "that's not realistic": what they think of it, and not of something else. */
    private fun look(t: String, denied: Boolean): Boolean? = when {
        !aboutIt.containsMatchIn(t) -> null
        Regex("\\btoo (?!\\w+ to miss)\\w").containsMatchIn(t) -> denied
        bad.containsMatchIn(t) -> denied
        good.containsMatchIn(t) -> !denied
        else -> null
    }

    private companion object {
        const val CHOSEN = 4
        const val NO = "not|never|nothing|nobody|none|neither|nor|without|cannot|no|\\w+n't"
        val denial = Regex("(?<![\\w'])(?:$NO)(?![\\w'])")

        /** They sound like a no, and are none. */
        val friendly = Regex("\\b(?:no problems?|not a problem|no doubt|no worries|why not|not only|not bad|don't worry|don't mind|can't wait|cannot wait|no matter|nothing else|no objections?)\\b")
        val friendlyYes = Regex("^(?:it )?can be$|\\b(?:no problems?|not a problem|no doubt|no worries|why not|no objections?|(?:don't|can't|cannot|never|(?:nobody|no one) (?:can|could)) say no|can't wait|cannot wait|for sure|count me in|go ahead|go for it|in favou?r|favou?rable)\\b|\\bi'm in$")
        val whyNot = Regex("why not")
        val asksWhyNot = Regex("^why (?:not|don't (?:we|you|i))\\b")
        val filler = Regex("^(?:(?:oh|well|hmm+|hm|mmm*|um+|uh+|ah|eh|er|look|listen|honestly|actually|sorry|hey|guys|please|i think(?: that)?|i consider(?: that)?|i guess|i believe|maybe|perhaps|probably|in my opinion|to be honest|and|but|so|then) )+")
        val doubting = Regex("\\b(?:in doubt|(?:hard|difficult) to (?:choose|decide|say)|(?:like|love) (?:everything|both|all)|you (?:choose|decide)|up to you|whatever|(?:doesn't|don't) (?:matter|care)|no preference|not sure|don't know|do not know|no idea|who knows|^(?:maybe|perhaps)$|(?:have|need) to (?:see|check|ask|talk|know)|(?:will|'ll) (?:know|tell|answer|let you know|ask|see)|waiting for|tell you (?:later|tomorrow)|can't decide|don't remember|depends?|didn't decide|haven't decided|have to think|need to think)\\b")
        val thinking = Regex("\\b(?:(?:please,? )?(?:wait|give me|i need|just|only)?,? ?(?:just |only )?(?:a|one) (?:moment|minute|second|sec)\\b(?!s)(?:,? please)?|let me (?:think|see)(?: about it)?|hold on|hang on|i'm (?:still )?thinking)\\b", RegexOption.IGNORE_CASE)

        val yesWord = Regex("^(?:yes|yeah|yep|yup|sure|okay|ok|alright|all right|absolutely|definitely|certainly|totally|of course|exactly|correct|right|agreed|deal|perfect|excellent|wonderful|great|good|fine|nice|cool)(?: (?:yes|yeah|sure|of course|please|thanks|thank you|it is|it does|i do|we do|we can|i can|for me|with me|by me|then|absolutely|definitely|exactly|right|too|also))*$|\\b(?:say|says|said|is|think|guess|hope|suppose|believe) yes$|^(?:i )?(?:think|hope|guess|believe|suppose) so$|^so$|^(?:it is|it does|i do|we do|we can|still is|it still is)$|\\banswer is (?:yes|positive)$|^nothing (?:has )?change[ds]?$|^no changes?$|\\b(?:didn't|haven't|don't|won't) changed?\\b|^(?:still )?the same$|\\b(?:still|continues?|is|it's) the same\\b(?! (?:thing|for|to))")
        val noWord = Regex("^(?:no|nope|nah)(?: (?:no|nope|thanks|thank you|way|sorry|please|really|can't|i can't))*$|\\bis (?:\\w+ )?(?:impossible|not possible)\\b|^(?:of course|absolutely|certainly|definitely|probably|maybe|perhaps|i'm afraid|i am afraid|better|unfortunately|sadly)? ?(?:not|no)$|^not (?:really|now|yet|today|tonight|at all|for me|this time|this year|possible|any ?more|exactly)\\b|\\b(?:say|says|said|is|think|guess|prefer|answer is|for me|for us|unfortunately|afraid) no(?: for now| this time| now| today| yet)?$|\\bdon't think so\\b|^never$|^neither\\b|\\bnone of\\b|\\bdisagree\\b|\\bforget it\\b|\\bno way\\b|^(?:it's |it is |that's |that is |this is |is )?(?:really |totally |absolutely )?(?:impossible|not possible)\\b|^(?:i|we) (?:can't|cannot|can not)$")

        /** They speak for the idea. The other way round, "that's not a good idea", they speak against it. */
        val approves = Regex("\\b(?:good|great|nice|excellent|perfect|fantastic|wonderful|amazing|lovely|best) (?:idea|plan)\\b|\\blet's do (?:it|that|this)\\b|\\blet's (?:go|try|try it|start|begin|go ahead)$|^(?:just )?(?:do it|go)$|\\b(?:you|we) should$|\\bagree\\b|\\b(?:sounds?|looks?|seems?) (?:very |really |so |like )*(?:good|great|nice|perfect|fine|okay|ok|fun)\\b|\\bworks? for (?:me|us)\\b|\\b(?:like|love) (?:it|that|this|(?:the|your|this|that) (?:idea|plan))\\b")
        val refusal = Regex("^never$|^(?:sorry )?can't(?: any ?more)?$|\\bi'm (?:\\w+ )?against\\b|\\blet's stop\\b|\\blet's not\\b|\\blet us not\\b|\\b(?:i'd|i would) rather (?:not|say no|stay(?: at)? home|stay here)\\b|\\bprefer (?:not to|(?:to )?stay(?:ing)?(?: at)? (?:home|here))\\b|\\bi want to stay(?: at)? home\\b|\\b(?:i|we) (?:don't|do not) want(?: to)?(?: (?:go|do|start|launch|try|have|change|invite|get|buy|make|build|play|watch|see|travel|say yes))?(?: (?:it|that|this|one|them|there|anything|any of (?:this|them))(?: (?:product|plan|idea|thing|trip|party))?)?(?: (?:now|today|tonight|any ?more|at all|this (?:year|month|week|weekend|time)|yet))*$|\\b(?:i|we) (?:\\w+ )?(?:can't|cannot|don't can|won't|will not|don't will)(?: can| be able to)? (?:go|travel|do it|do that|come|join|make it)(?: (?:with you|now|today|tonight|any ?more|at all|this (?:year|month|week|weekend|time)|yet))*$|\\b(?:we|you) (?:shouldn't|should not)\\b|\\bdon't think (?:we|you|i) should(?! wait)(?: \\w+)?$|\\bnot interested\\b|\\b(?:have to|need to|must|want to|let's|i) cancel\\b|\\bforget me\\b|\\bwithout me\\b|\\b(?:cancel|forget) (?:it|that|this|the)\\b|\\bnowhere\\b|\\bdisagree\\b|\\bdon't (?:like|want|love) (?:it|that|this|the idea|this idea|that idea)$")

        val badIdea = Regex("\\b(?:bad|terrible|awful|crazy|horrible) (?:idea|plan)\\b")
        val waits = Regex("\\b(?:bad|terrible|awful|crazy|horrible) (?:idea|plan)\\b|\\b(?:we (?:should|must|have to|need to)|you should|i'd|i would|let's|better(?: if)?(?: you| we| to)?) wait\\b|\\bno to (?:it|that|this|the)\\b")

        val notBefore = Regex("(?<![\\w'])(?:not|never|cannot|\\w+n't)(?![\\w']).*\\b(?:before|until|till|earlier than) (?:\\w+ ){0,2}$|^\\W*not (?:before|until) (?:\\w+ ){0,2}$")
        val lost = Regex("\\b(?:than|then|not only|not just|instead of|rather than|over|except|without|besides|after|near) (?:(?:the|a|an|my|next|this|that|on|in|at|one|to) )*$|\\b(?:any\\w+|every\\w+|all|nobody|nowhere) but (?:\\w+ ){0,2}$")
        val dislike = Regex("\\b(?:hate|boring|expensive|far|cold|dangerous|noisy|dirty|crowded|full|closed|busy|terrible|horrible|awful|bad|worse|worst|ugly|scary|scared|afraid|hard|difficult|impossible|tired of|problem with)\\b|\\btoo \\w|\\b(?:i|we|he|she|they|wife|husband|mother|father|boss|sister|brother) (?:\\w+ )?(?:have to |has to |must )?(?:work|works|study|studies)\\b(?! (?:well|for me|with me))|\\b(?:busy|exam|doctor|dentist|meeting|appointment)\\b")
        val wants = Regex("\\bi (?:said|meant|mean)\\b|\\b(?:let me|prefer|rather|better|best|favou?rite|please|vote|let's|let us|works for (?:me|us)|suits me)\\b|\\b(?:i|we)(?:'d|'ll| would| will| can| could| want| wanna| need| choose| pick| take| go with| go for| am going| should| must| have to| bring| invite| decide[ds]?)\\b|\\b(?:i'm|we're|i am|we are) (?:going|staying|taking|choosing|picking|bringing|inviting|voting|leaving)\\b|\\bmy (?:choice|answer|vote|opinion)\\b|\\bsay (?!no\\b)")

        /** "Take the small one", "go on Saturday". */
        val orders = Regex("^(?:just |only )?(?:take|go|choose|pick|start|try|put|make|build|bring|invite|call|get|buy|find|do|say|use|leave|open|watch|play|order|give|stay|sleep)\\b")
        val likes = Regex("\\b(?:like|love|enjoy|good|great|nice|fine|okay|ok|perfect|beautiful|lovely|cool|amazing|cheap|cheaper|easy|easier|close|closer|quiet|quieter|calm|fun|interesting|comfortable|free|possible|enough|safe|safer)\\b")
        val others = Regex("^(?:you(?! (?:can|could|should|must) (?:have|get|take|try|go|choose|pick|start|stay|sleep)\\b)|he|she|they|somebody|someone|people|my (?:wife|husband|mother|father|mom|mum|dad|sister|brother|friend|friends|boss|son|daughter|kids|children|family|cousin))\\b(?!'s)")
        val third = Regex("^(?:he|she|they|somebody|someone|people|my (?:wife|husband|mother|father|mom|mum|dad|sister|brother|friend|friends|boss|son|daughter|kids|children|family|cousin))\\b(?!'s)")
        val past = Regex("\\b(?:said (?:yes|no) to|thought|worked|studied|lost|forgot|bought|met|slept|played|travel+ed|left|got|told|called|started|happened|when i was|went|was|were|had|did|used to|(?<!the )last (?:year|month|week|time|night|summer|weekend)|yesterday|every|always|usually|often|ago|watched|saw|visited|stayed|ate|tried|took|live|lives|lived|birthday|holiday|vacation|i'm (?:at|in|from)|i am (?:at|in|from))\\b")

        val aboutIt = Regex("^(?:(?:i think|i guess|maybe|for (?:me|us)|yes|no) )*(?:it|it's|it'll|that|that's|this|is|isn't|not|very|too|so|really|quite|totally|completely|perfectly|a (?:bit|little)|everything|all|perfect|great|possible|realistic|hard|difficult|(?:the|this|that) (?:plan|idea|date|deadline|time|film|movie|place|lake))\\b")
        val good = Regex("\\b(?:good|great|fine|okay|ok|perfect|nice|excellent|possible|realistic|easy|enough|right|reasonable|beautiful|lovely|cool|amazing|fantastic|interesting|comfortable|cheap|fair)\\b")
        val bad = Regex("\\b(?:bad|hard|difficult|impossible|unrealistic|boring|expensive|far|cold|dangerous|risky|terrible|horrible|awful|wrong|crazy|early|late|soon|short|fast|tight|scary|complicated|tough|sad)\\b")

        val unable = Regex("\\b(?:can't|cannot|won't|couldn't|can not|don't can) (?:do|finish|make|manage|deliver)\\b|\\b(?:doesn't give|no|without|don't have) (?:enough )?time\\b")

        /** "I can do it", "we have enough time". */
        val able = Regex("\\b(?:can|will|could|i'll|we'll) (?:do|finish|make|manage|conclude|complete|deliver)(?: (?:it|that|this|everything|on time|in time))?\\b|\\b(?:enough time|time enough|have (?:the )?time)\\b|\\bi can$")

        /** "Yes, I can hear you" and "yes, I understand" say that they listen. */
        val hears = Regex("^i (?:can )?(?:understand|see|know|hear|heard|got it|get it|'m listening)\\b|^i'm (?:here|listening)\\b")
        val wishes = Regex("\\b(?:want|like|love|wish|difficult|hard) (?:\\w+ )*(?:to )?say yes$")

        /** "So everybody can choose": what it is good for, and no conclusion. */
        val purpose = Regex("^(?:i|we|they|you|he|she|it|everybody|everyone|people|nobody) (?:can|could|don't|doesn't|will|won't|have|has)\\b")
        val there = Regex("\\b(?:there|it|that one|this one)\\b")

        val question = Regex("^(?:which|what|when|where|who|whose|how|why|is|are|am|was|were|do|does|did|has|have|had|will|would|can|could|should|may|might|isn't|aren't|don't|doesn't|won't|can't)\\b")
        val unmarked = Regex("^(?:(?:which|when|where|who|whose|how|why|what)\\b(?! (?:i|we) (?:want|like|need|think|prefer)|(?:ever)? i\\b)|(?:do|does|did) (?:you|we|they|he|she|i)\\b|(?:is|are|can|could|will|would) (?:the|a|an|it|there|this|that|you|we|they|he|she|i|any|some|my)\\b|(?:has|have) (?:it|there|you|we|they|he|she|i)\\b)")
        val proposal = Regex("^(?:(?:can|could|may) (?:it )?be|(?:how|what) about|why not|why don't (?:we|you|i)|(?:can|could|may) (?:we|i)|shall we|what if we|would it be (?:good|okay|ok|possible|better)|is it (?:okay|ok|possible|fine) (?:if|for|on|in|at|to)|is .{2,24} (?:okay|ok|possible|fine|alright|good for (?:you|us|everybody|everyone)|too (?:late|early|soon|far) for (?:you|us))\\b|do you like|do you think (?:we|i) (?:can|could))\\b")

        val linking = mapOf("but" to "but", "because" to "because", "cause" to "because", "although" to "although", "though" to "although", "unless" to "if", "if" to "if", "when" to "if", "while" to "although", "therefore" to "so", "so" to "so", "and" to "and", "or" to "or", "then" to "and", "since" to "because", "however" to "but", "where" to "because", "which" to "because")
        val noConclusion = setOf("think", "hope", "believe", "guess", "suppose", "say", "said", "not", "or", "even", "do", "is", "are", "was", "be", "i'm", "it's", "that's", "very", "just", "ever", "if", "feel", "looks", "am", "why")
        val soMuch = setOf("much", "many", "far", "good", "bad", "nice", "expensive", "cold", "hot", "early", "late", "difficult", "hard", "boring", "small", "big", "long", "fast", "sorry", "tired", "beautiful", "happy", "do", "that", "cool", "great", "funny")

        /** What may follow a "no" that is an answer by itself: "no, the beach". In "no money" it is none. */
        val afterNo = setOf("sorry", "wait", "actually", "no", "the", "a", "an", "on", "in", "at", "my", "i", "i'd", "i'll", "i'm", "i've", "let's", "it", "it's", "that", "that's", "this", "we", "we're", "we'll", "we'd", "not", "maybe", "for", "you", "he", "she", "they", "just", "only", "please", "can", "to", "is", "next", "what", "how", "why", "yes", "okay", "thank", "thanks")
        /** "No Saturday" may be "no, Saturday"; "no hotel for me" is about the hotel. */
        val withoutArticle = setOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "may", "june", "july", "august", "september", "october", "november", "one", "two", "three", "everybody", "everyone", "home", "next")
        val subjects = setOf("i", "i'd", "i'll", "i'm", "i've", "we", "we'd", "we'll", "we're", "let's", "it's", "that's")
        val noNewSubject = setOf("that", "think", "know", "believe", "hope", "say", "guess", "sure", "where", "when", "what", "if", "because", "which", "than", "as", "who", "how", "why", "can", "could", "do", "did", "should", "will", "would", "before", "after", "until", "and", "or", "but", "so", "about")
        val verbs = setOf(
            "am", "is", "are", "was", "were", "be", "been", "i'm", "it's", "that's", "we're", "you're", "they're", "he's", "she's", "there's", "here's", "what's", "i've", "we've", "have", "has", "had", "do", "does", "did", "go", "goes", "went", "going", "come", "came", "see", "saw",
            "watch", "watched", "eat", "ate", "take", "took", "think", "know", "say", "said", "tell", "work", "works", "working", "like", "love", "hate", "want", "need", "prefer", "live", "lives", "stay", "sleep", "bring", "buy", "make", "build", "play", "give", "get", "leave", "travel",
            "sleeps", "eats", "says", "likes", "wants", "needs", "makes", "gets", "knows", "gives", "costs", "start", "begin", "finish", "find", "wait", "help", "call", "try", "look", "looks", "feel", "can", "could", "will", "would", "should", "must", "let's", "sounds", "seems", "rent", "invite", "choose", "pick", "forget", "remember", "understand", "agree", "launch", "study", "drive", "arrive",
        )

        class Token(val word: String, val at: IntRange)

        /** Sentences, and what they are made of. Whoever learns the language, or the ear that writes it down, may leave out every comma. */
        fun pieces(text: String, choices: List<Choice>): List<Piece> {
            val out = ArrayList<Piece>()
            for (s in Regex("[^.!?…\\n]+[.!?…]*").findAll(text)) {
                val whole = s.value.lowercase().replace(Regex("[^\\w' ]"), " ").replace(Regex(" +"), " ").trim().replace(filler, "").replace(Regex("^(?:yes|no|okay|ok) (?=(?:how|what|why|can|could|is|do|where|when|which)\\b)"), "")
                if (whole.isEmpty()) continue
                val proposes = proposal.containsMatchIn(whole)
                val asks = !proposes && if (s.value.trimEnd().endsWith('?')) question.containsMatchIn(whole) else s.value.trimEnd().last().isLetterOrDigit() && unmarked.containsMatchIn(whole)
                val tokens = Regex("[\\w']+|[,;:—–]|(?<= )-(?= )").findAll(s.value).map { Token(it.value.lowercase(), it.range.first + s.range.first..it.range.last + s.range.first) }.toList()
                val phrase = choices.flatMap { c -> c.places(s.value).filter { r -> Regex("\\band\\b", RegexOption.IGNORE_CASE).containsMatchIn(s.value.substring(r)) } }
                var from = -1
                var to = -1
                var link = ""
                var verb = false
                var count = 0
                val before = out.size
                fun close(next: String) {
                    if (from >= 0) out += Piece(text.substring(from, to + 1), from, link, asks, proposes)
                    if (next == "so" && out.size > before) out.last().reason = true
                    from = -1
                    verb = false
                    count = 0
                    link = next
                }
                fun named(k: Int) = tokens.getOrNull(k)?.let { t -> choices.any { c -> c.places(s.value).any { it.first + s.range.first == t.at.first } } } == true
                for ((k, t) in tokens.withIndex()) {
                    val last = tokens.getOrNull(k - 1)?.word
                    val next = tokens.getOrNull(k + 1)?.word?.takeIf { it[0].isLetterOrDigit() }
                    val inPhrase = phrase.any { t.at.first - s.range.first in it }
                    if (!t.word[0].isLetterOrDigit()) {
                        close("")
                        continue
                    }
                    if (!inPhrase && t.word in linking && next != null && isLink(t.word, last, next)) {
                        close(linking.getValue(t.word))
                        continue
                    }
                    // "Friday, no, Saturday" with no comma, and "no the beach".
                    val alone = t.word == "no" && (next in afterNo || next in withoutArticle && named(k + 1)) && last !in setOf("say", "is", "answer", "said", "have", "there's") || t.word in setOf("yes", "yeah", "yep", "yup") && count == 0 && next != null
                    val course = t.word == "course" && last == "of" && count == 1 && next != null && next != "not"
                    if (alone && count > 0) close("")
                    // "The castle, sorry, the tree house", "the tree house, not the castle", "I'm not sure, maybe the castle".
                    if (count > 0 && next != null && !inPhrase && (t.word == "sorry" && last !in setOf("i'm", "am", "so", "very") || t.word == "not" && !verb && last != "why" || t.word in setOf("maybe", "perhaps") && verb)) close("")
                    // A new thought begins where a new subject does: "I don't like the lake I prefer the beach".
                    if (verb && count >= 3 && t.word in subjects && last !in noNewSubject && !proposes && !asks || count > 0 && t.word == "let's" || verb && count > 1 && t.word in setOf("can", "could") && next == "we" && last != "think") close("")
                    if (from < 0) from = t.at.first
                    to = t.at.last
                    count++
                    verb = verb || t.word in verbs || t.word.endsWith("n't") || t.word.endsWith("'d") || t.word.endsWith("'ll")
                    if (alone || course) close("")
                }
                close("")
            }
            return out
        }

        private fun isLink(word: String, last: String?, next: String): Boolean = when (word) {
            "so" -> last !in noConclusion && next !in soMuch
            // "Better then the beach" is written for "than" as well.
            "then" -> last == null || !(last.endsWith("er") || last in setOf("more", "less"))
            "cause" -> last !in setOf("the", "a")
            "but" -> last == null || !Regex("any\\w+|every\\w+|all|nobody|nowhere").matches(last)
            "since" -> next in subjects || next in setOf("my", "the", "she", "he", "they")
            // "At the cafe where we go every Friday."
            "where", "which" -> last != null && last !in setOf("know", "tell", "idea", "sure", "is", "about", "decide", "on", "in", "at")
            "when" -> last !in setOf("tell", "know", "about", "me")
            else -> true
        }
    }
}

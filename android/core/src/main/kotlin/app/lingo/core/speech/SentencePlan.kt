package app.lingo.core.speech

/**
 * How much force a word gets in its sentence. That is another thing than its strong syllable, which stays where it is: in "I asked
 * for the BLUE one" and "I asked for the blue one" every word keeps its own shape, and another one stands out.
 */
enum class Force {
    /** The one word of a group that the others make room for. */
    FOCUS,

    /** Carries meaning: said whole. */
    STRONG,

    /** Holds the others together: short, often with nothing left of its vowel. */
    WEAK
}

/** Where the voice usually goes at the end of a group of words. A habit and not a rule: what somebody means may ask for another. */
enum class Tune(val hint: String) {
    FALL("A voz costuma descer no fim."), RISE("A voz costuma subir no fim."), GOES_ON("A voz fica no ar: ainda vem mais.")
}

/**
 * @param at where it is in the text, which stays as it was written
 * @param stress its strong syllable as it is said here
 * @param weak what is left of it when it is weak, /kən/ of "can"; null when it keeps its sounds, or nobody can say so for sure
 */
class PlannedWord(val text: String, val at: IntRange, val force: Force, val stress: StressReading, val weak: Pronunciation?)

/** Words that belong together and are said in one go: from the first to the last, which one stands out, and how the voice ends. */
class SentenceGroup(val words: IntRange, val focus: Int?, val tune: Tune)

/**
 * How a sentence is said by somebody who means it: which words belong together, which one stands out, which ones shrink, and
 * where one runs into the next. It is a proposal, tied to the written text and never put in its place, and says nothing about what
 * a voice or a learner really did.
 *
 * @param focus the word that stands out in the whole sentence; null when there is none, as in "to the"
 * @param chosen it was asked for, to correct somebody, and is not where the force falls by itself
 */
class SentencePlan(val text: String, val words: List<PlannedWord>, val groups: List<SentenceGroup>, val links: List<Link>, val focus: Int?, val chosen: Boolean) {

    /** "After lunch", "we can call Ana". */
    fun phrase(g: SentenceGroup): String = text.substring(words[g.words.first].at.first, words[g.words.last].at.last + 1)

    val weakWords: List<String> get() = words.filter { it.force == Force.WEAK }.map { it.text }

    /** One thing to do with this sentence, in Portuguese: a learner who gets three does none. */
    val hint: String
        get() {
            val f = focus?.let { words[it].text }
            return when {
                chosen && f != null -> "Só “$f” sobe. O resto da frase passa mais rápido."
                groups.size > 1 -> "Diga em ${StressTip.number(groups.size).let { if (it == "duas") "dois" else if (it == "uma") "um" else it }} blocos: ${groups.joinToString(" e ") { "“${phrase(it)}”" }}."
                f != null && weakWords.size >= 2 -> "Chegue logo em “$f”. ${weakWords.distinctBy { it.lowercase() }.take(3).joinToString(", ") { "“$it”" }} saem rápidas e fracas."
                f != null -> "A palavra mais forte é “$f”."
                else -> groups.lastOrNull()?.tune?.hint.orEmpty()
            }
        }

    /** For whoever listens to the screen. */
    val aloud: String get() = focus?.let { "A palavra mais forte é “${words[it].text}”." }.orEmpty()
}

/** Finds out how a sentence is said, from its text alone. */
class SentencePlanner(private val stress: Stress, private val speech: ConnectedSpeech) {

    /** @param focus the word that corrects somebody, "I asked for the BLUE one"; otherwise the force falls where it falls by itself */
    fun of(text: String, focus: Int? = null): SentencePlan {
        val at = ConnectedSpeech.word.findAll(text).toList()
        if (at.isEmpty()) return SentencePlan(text, emptyList(), emptyList(), emptyList(), null, false)
        val words = at.map { it.value }
        val low = words.map(ConnectedSpeech::plain)
        fun after(i: Int) = text.substring(at[i].range.last + 1, if (i + 1 < at.size) at[i + 1].range.first else text.length)
        val breaths = if (words.size >= LONG) Breaths.of(words) else emptySet()
        val cuts = low.indices.filter { i -> i == low.lastIndex || after(i).any { !it.isWhitespace() && it != '\'' && it != '’' && it != '"' && it != '”' && it != '“' && it != '-' } || i in breaths }
        val spans = cuts.mapIndexed { k, end -> (if (k == 0) 0 else cuts[k - 1] + 1)..end }
        val weak = low.indices.map { i -> i != focus && isWeak(low, i, spans.first { i in it }) }
        val found = spans.map { g -> if (focus != null && focus in g) focus else falls(low, g, weak) }
        // Somebody who is called, "Thanks, Grace.", and "please" come after the sentence has said what it had to say.
        fun added(k: Int) = k > 0 && k == spans.lastIndex && spans[k].count() <= 2 && spans[k].all { low[it] in called || words[it].first().isUpperCase() && low[it] != "i" }
        val main = focus ?: spans.indices.reversed().firstOrNull { k -> found[k] != null && !added(k) }?.let { found[it] }
        val readings = stress.inSentence(text)
        return SentencePlan(
            text,
            words.mapIndexed { i, w ->
                val force = if (i == main || i in found && focus == null) Force.FOCUS else if (weak[i]) Force.WEAK else Force.STRONG
                PlannedWord(w, at[i].range, force, readings[i], if (force == Force.WEAK) shrunk[low[i]] else null)
            },
            spans.mapIndexed { k, g -> SentenceGroup(g, found[k].takeIf { focus == null || it == focus }, tune(low, g, k == spans.lastIndex, after(g.last))) },
            speech.of(text).links, main, focus != null,
        )
    }

    /** The last word that carries something new: "I asked for the BLUE one", "What are you WAITing for?", "Pick it UP". */
    private fun falls(w: List<String>, g: IntRange, weak: List<Boolean>): Int? {
        val last = g.last
        // "Turn it off", and "sit down", where the verb stands right before it.
        if (w[last] in particles && last > g.first && (w[last - 1] in things || w[last - 1] in goers)) return last
        return g.reversed().firstOrNull { w[it] !in little && w[it] !in known && !(w[it] in ones && it > g.first) && !(w[it] in asking && it == g.first) }
            // "Yes, I CAN", "Where are you FROM?": there is nothing else for it to fall on.
            ?: g.reversed().firstOrNull { !weak[it] && w[it] !in known } ?: g.reversed().firstOrNull { !weak[it] }
    }

    private fun isWeak(w: List<String>, i: Int, g: IntRange): Boolean {
        val x = w[i]
        // "Which one?" asks, "the one which fell" does not.
        if (x !in little || x in asking && i == g.first) return false
        val end = i == g.last
        return when (x) {
            in things -> true
            in particles -> !(end && i > g.first && (w[i - 1] in things || w[i - 1] in goers))
            // "Yes, I can", "What are you waiting for?", "I want to": what belongs after them is not said, and their vowel comes back.
            in helpers, in towards -> !end
            // "I have a car", "do the dishes": there they are what is done, and not a help for it.
            in doers -> !end && (w.getOrNull(i + 1).let { n -> n != null && (n in persons || n == "not" || n == "been" || n == "got" || n.endsWith("ed") || n.endsWith("en") || n == "to" && x.startsWith("ha")) })
            else -> !end
        }
    }

    private fun tune(w: List<String>, g: IntRange, end: Boolean, mark: String): Tune = when {
        !end && '?' !in mark && '.' !in mark && '!' !in mark -> Tune.GOES_ON
        '?' !in mark -> Tune.FALL
        // "What do you want?" goes down like a statement, and so does the last of two to choose from.
        w[g.first] in asking || w.getOrNull(g.first + 1) in asking && w[g.first] in setOf("and", "so", "but", "well", "at", "for", "from", "to") -> Tune.FALL
        "or" in w.subList(g.first, g.last + 1) -> Tune.FALL
        else -> Tune.RISE
    }

    private companion object {
        const val LONG = 8
        fun set(s: String) = s.split(' ').toSet()

        /** They stand for somebody or something that everybody already knows. */
        val things = set("it him her them me us you he she we they i")
        val persons = things + set("anyone anybody everyone everybody someone")
        val helpers = set("can could will would shall should must am is are was were i'm you're he's she's it's we're they're i'll you'll he'll she'll we'll they'll i'd you'd he'd she'd we'd they'd i've you've we've they've there's that's")
        val doers = set("do does did have has had")
        val towards = set("to of for from at with than as")
        val particles = set("up down off out away back over in on around along")
        val goers = set("sit stand lie come go get wake grow calm slow hurry hold hang run turn log sign wait look watch move carry shut show settle cheer")
        val little = things + helpers + doers + towards + particles + set("a an the and but or if so my your his its our their some there by into onto about because that who which")

        /** Already on the table, or only the moment or a politeness: the force falls before them. */
        val known = set("please today tomorrow yesterday tonight now then here there again anyway too though right okay thanks thank")
        val ones = set("one ones thing things")
        val called = set("please thanks sir madam mum dad guys everyone everybody okay right then though anyway")
        val asking = set("what where when why who whose which how what's where's who's how's when's")

        /** What is left of them inside a sentence, as Americans say it. Only what every dictionary gives as their weak form. */
        val shrunk: Map<String, Pronunciation> = ("a=AH0;an=AH0 N;the=DH AH0;of=AH0 V;to=T AH0;for=F ER0;from=F R AH0 M;at=AH0 T;as=AH0 Z;than=DH AH0 N;and=AH0 N;but=B AH0 T;or=ER0;some=S AH0 M;can=K AH0 N;could=K AH0 D;would=W AH0 D;" +
            "should=SH AH0 D;must=M AH0 S T;do=D AH0;does=D AH0 Z;have=HH AH0 V;has=HH AH0 Z;had=HH AH0 D;was=W AH0 Z;were=W ER0;are=ER0;am=AH0 M;you=Y AH0;your=Y ER0;he=IY0;him=IH0 M;his=IH0 Z;her=ER0;them=DH AH0 M;us=AH0 S")
            .split(';').associate { it.substringBefore('=') to Lexicon.pronunciation(it.substringAfter('=')) }
    }
}

/**
 * The same words said twice, each time to put another mistake right: only then does one hear what the force of a sentence is for.
 *
 * @param focus the word that stands out, by its number, and [because] what had been misunderstood, in Portuguese
 */
class FocusPair(val text: String, val translation: String, val first: Side, val second: Side) {
    class Side(val focus: Int, val because: String)

    companion object {
        /** Written for the app. Fit for children too. */
        val all: List<FocusPair> = listOf(
            pair("I asked for the blue one.", "Eu pedi o azul.", "blue", "Trouxeram o verde.", "I", "Acharam que outra pessoa pediu."),
            pair("We need two tickets.", "Precisamos de dois ingressos.", "two", "Deram só um.", "tickets", "Entenderam dois lanches."),
            pair("My brother lives in London.", "Meu irmão mora em Londres.", "brother", "Pensaram que era o seu primo.", "London", "Pensaram que era Paris."),
            pair("You can leave your bag here.", "Você pode deixar a sua bolsa aqui.", "here", "A pessoa ia deixar lá fora.", "bag", "A pessoa ia deixar o casaco."),
            pair("She called me on Friday.", "Ela me ligou na sexta.", "Friday", "Entenderam quinta.", "She", "Entenderam que foi ele."),
            pair("This soup is cold.", "Esta sopa está fria.", "cold", "Perguntaram se está quente demais.", "This", "As outras é que estão quentes."),
            pair("I left my phone at home.", "Deixei meu celular em casa.", "phone", "Entenderam que foram as chaves.", "home", "Procuravam no escritório."),
            pair("Our dog loves the beach.", "Nosso cachorro adora a praia.", "dog", "Pensaram que era o gato.", "beach", "Pensaram que era o parque."),
            pair("He wants to pay now.", "Ele quer pagar agora.", "now", "Falaram em pagar depois.", "pay", "Falaram em só reservar."),
            pair("The train leaves at nine.", "O trem sai às nove.", "nine", "Entenderam às cinco.", "train", "Entenderam o ônibus."),
        )

        private fun pair(text: String, translation: String, a: String, why: String, b: String, because: String): FocusPair {
            val words = ConnectedSpeech.word.findAll(text).map { it.value }.toList()
            fun side(w: String, s: String) = Side(words.indexOf(w).also { require(it >= 0) { "$w is not in $text" } }, s)
            return FocusPair(text, translation, side(a, why), side(b, because))
        }
    }
}

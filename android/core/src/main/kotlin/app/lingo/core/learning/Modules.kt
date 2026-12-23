package app.lingo.core.learning

import app.lingo.core.content.BankSentence
import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import kotlinx.serialization.Serializable
import kotlin.random.Random

enum class StepKind {
    /** Read why it happens and how to fix it, with examples to hear. */
    LEARN,

    /** Hear one word, pick which of two it was. */
    LISTEN_PICK,
    SAY_WORD,

    /** Say two words that only differ in the target sound. */
    SAY_PAIR,
    SAY_SENTENCE,

    /** Copy the melody of a voice. */
    SHADOW,

    /** Say your own sentence again, now right. */
    FIX_SENTENCE,

    /** Say the whole sentence with the missing word. */
    GAP,

    /** Answer a question in your own words. */
    ANSWER,

    /** A short call about it with one of the characters. */
    MINI_CALL,
}

@Serializable
data class Step(
    val kind: StepKind,
    /** English the learner hears or says. */
    val text: String,
    val hint: String? = null,
    val translation: String? = null,
    val options: List<String> = emptyList(),
    /** Right option, missing word or original wrong sentence, depending on the kind. */
    val answer: String? = null,
    val focus: List<Phone> = emptyList(),
    val sentenceId: Int? = null,
)

@Serializable
data class OwnExample(val said: String, val better: String?)

/** A lesson built for one person from what that person did. */
@Serializable
data class LearningModule(
    val id: String, val skillId: String, val title: String, /** Why this lesson exists, in Portuguese. */ val reason: String,
    val examples: List<OwnExample>, val steps: List<Step>, val level: Int, val createdMillis: Long,
) {
    val skill: Skill get() = Skills[skillId]!!
}

class ModuleFactory(private val bank: SentenceBank, private val pairs: MinimalPairs, private val lexicon: Lexicon, private val random: Random = Random.Default) {

    class Request(
        val skill: Skill, val level: Double, val isChild: Boolean, val now: Long,
        /** Newest first: what this learner said that led here. */
        val examples: List<OwnExample> = emptyList(), val slips: Int = 0, val seenSentences: Set<Int> = emptySet(), val timesDone: Int = 0,
    )

    fun create(r: Request): LearningModule {
        val steps = when (r.skill.area) {
            SkillArea.SOUNDS -> soundSteps(r)
            SkillArea.GRAMMAR -> grammarSteps(r)
            SkillArea.MELODY -> melodySteps(r)
        }
        return LearningModule(
            id = "${r.skill.id}-${r.now}", skillId = r.skill.id, title = r.skill.title, reason = reason(r),
            examples = r.examples.take(3), steps = steps, level = r.level.toInt().coerceIn(1, 5), createdMillis = r.now,
        )
    }

    private fun reason(r: Request): String {
        val times = if (r.slips == 1) "uma vez" else "${r.slips} vezes"
        return when {
            r.slips <= 0 -> "Uma base que ajuda em qualquer conversa."
            r.skill.area == SkillArea.SOUNDS -> "Esse som escapou $times nas suas falas."
            r.skill.area == SkillArea.GRAMMAR -> "Isso apareceu $times quando você falou livremente."
            else -> "Isso apareceu $times no seu jeito de falar."
        }
    }

    private fun soundSteps(r: Request): List<Step> {
        val target = r.skill.phones
        val out = arrayListOf(Step(StepKind.LEARN, r.skill.examples.joinToString(", "), focus = target))
        val pool = r.skill.contrast?.let { pairs[it] }.orEmpty().filter { !r.isChild || it.first.length <= 7 }.take(26).shuffled(random)
        pool.take(4).forEach { p ->
            val said = if (random.nextBoolean()) p.first else p.second
            out += Step(StepKind.LISTEN_PICK, said, options = listOf(p.first, p.second), answer = said, focus = target)
        }
        val own = r.examples.map { it.said.lowercase() }.filter { ' ' !in it && it in lexicon }.distinct().take(3)
        val words = (own + r.skill.examples.shuffled(random) + commonWords(r)).distinct().filter { it in lexicon }.take(5)
        words.forEach { out += Step(StepKind.SAY_WORD, it, focus = target) }
        pool.drop(4).take(2).forEach { p -> out += Step(StepKind.SAY_PAIR, "${p.first}, ${p.second}", focus = target) }
        out += sentences(r, 4) { s ->
            when (r.skill.id) {
                "snd.extra_vowel" -> clusters.containsMatchIn(s.english.lowercase())
                "snd.ed" -> "past_ed" in s.tags
                "snd.final_cons" -> finals.findAll(s.english.lowercase()).count() >= 3
                "snd.ih_iy", "snd.oo" -> target.all(s::has)
                else -> s.hasTwice(target.first()) || target.size > 2 && target.count(s::has) >= 3
            }
        }.map { say(it, target) }
        out += miniCall(r)
        return out
    }

    private fun grammarSteps(r: Request): List<Step> {
        val out = arrayListOf(Step(StepKind.LEARN, r.skill.examples.joinToString(" ")))
        r.examples.filter { it.better != null && ' ' in it.said }.distinctBy { it.better }.take(3).forEach { e ->
            out += Step(StepKind.FIX_SENTENCE, e.better!!, answer = e.said, hint = r.skill.problem)
        }
        val tag = r.skill.tag
        val found = if (tag != null) sentences(r, 7) { tag in it.tags } else emptyList()
        val gaps = found.mapNotNull { s -> gap(r.skill.id, s) }.take(3)
        out += found.filter { s -> gaps.none { it.sentenceId == s.id } }.take(3).map { say(it, emptyList()) }
        out += gaps
        if (found.isEmpty()) r.skill.examples.forEach { out += Step(StepKind.SAY_SENTENCE, it) }
        questions(r.skill.id).shuffled(random).take(2).forEach { out += Step(StepKind.ANSWER, it, hint = r.skill.howTo) }
        out += miniCall(r)
        return out
    }

    private fun melodySteps(r: Request): List<Step> {
        val out = arrayListOf(Step(StepKind.LEARN, r.skill.howTo))
        if (r.skill.id == "mel.stress") {
            stressWords.shuffled(random).take(6).forEach { out += Step(StepKind.SAY_WORD, it, hint = "Deixe a sílaba forte bem clara.") }
        }
        out += sentences(r, 6) { s ->
            when (r.skill.id) {
                "mel.question" -> "question_be" in s.tags && !wh.containsMatchIn(s.english) || "request" in s.tags && s.english.endsWith("?")
                "mel.statement" -> s.english.endsWith(".") && s.words in 5..10
                "mel.slow", "mel.pauses" -> s.words >= 8
                "mel.expressive" -> s.english.endsWith("!") || "comparative" in s.tags || s.words in 6..11 && "negative" in s.tags
                "mel.stress" -> s.words in 4..9 && s.english.split(' ').any { it.length >= 8 }
                else -> s.words in 6..12
            }
        }.map { Step(StepKind.SHADOW, it.english, translation = it.portuguese, sentenceId = it.id) }
        openQuestions.shuffled(random).take(2).forEach { out += Step(StepKind.ANSWER, it, hint = r.skill.howTo) }
        out += miniCall(r)
        return out
    }

    private fun sentences(r: Request, n: Int, where: (BankSentence) -> Boolean) = bank.pick(n, r.level, r.isChild, r.seenSentences, random, where)

    private fun say(s: BankSentence, focus: List<Phone>) = Step(StepKind.SAY_SENTENCE, s.english, translation = s.portuguese, focus = focus, sentenceId = s.id)

    private fun miniCall(r: Request) = Step(StepKind.MINI_CALL, r.skill.english, hint = "Uma conversa curta para usar isso de verdade.")

    private fun commonWords(r: Request): List<String> {
        val p = r.skill.phones.firstOrNull() ?: return emptyList()
        return bank.sentences.asSequence().filter { it.level <= 2 && it.has(p) && (!r.isChild || it.kidSafe) }.shuffled(random).take(60)
            .flatMap { it.english.lowercase().split(Regex("[^a-z]+")) }.filter { it.length in 3..8 }.distinct()
            .filter { w -> lexicon.find(w)?.let { e -> e.zipf >= 4.6 && e.pronunciations.first().sounds.any { it.phone == p && (it.stress > 0 || !p.isVowel) } } == true }
            .take(6).toList()
    }

    /** Hides the word that carries the structure and offers its plain form as a hint. */
    private fun gap(skillId: String, s: BankSentence): Step? {
        val rx = gapPatterns[skillId] ?: return null
        val m = rx.find(s.english) ?: return null
        val g = m.groups[1] ?: return null
        val hidden = g.value
        val hint = when (skillId) {
            "grm.past", "grm.sva", "grm.perfect" -> "(${app.lingo.core.grammar.Verbs.base(hidden)})"
            else -> null
        }
        return Step(StepKind.GAP, s.english, hint = hint, translation = s.portuguese, options = listOf(s.english.replaceRange(g.range, "____")), answer = hidden, sentenceId = s.id)
    }

    companion object {
        private val clusters = Regex("\\bs(?:t|p|k|c[^eihy]|m|n|l)[a-z]+")
        private val finals = Regex("\\b[a-z]+(?:t|d|k|p|b|g|ck|ld|nd|st|ft|ct|pt)\\b")
        private val wh = Regex("^(what|where|when|why|how|who|which)", RegexOption.IGNORE_CASE)

        private val gapPatterns = mapOf(
            "grm.past" to Regex("\\b(went|saw|bought|ate|took|made|came|got|gave|found|told|said|thought|knew|left|met|ran|wrote|spoke|slept|felt|kept|brought|taught|drove)\\b"),
            "grm.sva" to Regex("\\b(?:[Hh]e|[Ss]he|[Ii]t) (?:always |never |often |usually |really )?(works|lives|likes|plays|wants|needs|looks|goes|has|does|makes|takes|knows|speaks|eats|reads|sleeps|comes|gets|gives|says|thinks|watches|teaches|loves|runs|walks|studies)\\b"),
            "grm.perfect" to Regex("\\b(?:have|has|haven't|hasn't|I've|you've|we've|they've|You've|We've|They've)(?: never| ever| already| just| always)? (been|done|gone|seen|had|made|taken|given|eaten|written|spoken|known|lived|worked|finished|started|visited|heard|lost|found|bought|met|read|told|forgotten)\\b"),
            "grm.prep" to Regex("\\b(?:depend\\w*|listen\\w*|wait\\w*|look\\w*|think\\w*|talk\\w*|belong\\w*|interested|good|afraid|arriv\\w*|worried) (on|to|for|at|of|about|in|after)\\b"),
            "grm.prep_time" to Regex("\\b(in|on|at|under|behind|between|near) (?:the|my|your|his|her|our|a|this|that)\\b"),
            "grm.modal" to Regex("\\b(can|could|should|must|might|may|can't|couldn't|shouldn't)\\b"),
            "grm.question" to Regex("^(Do|Does|Did)\\b|^\\w+ (do|does|did)\\b"),
            "grm.there_is" to Regex("\\b[Tt]here (is|are|was|were|isn't|aren't)\\b"),
            "grm.article" to Regex("\\b(a|an|the)\\b"),
            "grm.negative" to Regex("\\b(don't|doesn't|didn't|isn't|aren't|wasn't|weren't|won't|can't)\\b"),
            "grm.future" to Regex("\\b(will|won't|going)\\b"),
            "grm.compare" to Regex("\\b(better|worse|than|best|worst|more|most)\\b"),
        )

        private val stressWords = ("hotel computer important tomorrow vegetable comfortable restaurant interesting chocolate photograph photography develop " +
            "information university calendar character delicious expensive beautiful banana engineer Japanese determine economy hamburger adventure").split(' ')

        private val openQuestions = listOf(
            "What was the best part of your week?", "Can you describe your home to me?", "What did you do yesterday, from morning to night?", "Tell me about someone you admire.",
            "What would you do with a free day tomorrow?", "What is something you are good at?", "Tell me about a place you love.", "What makes you laugh?",
        )

        /** Questions that make a structure hard to avoid. */
        private val eliciting = mapOf(
            "grm.subject" to listOf("What's the weather like today?", "What do you think about learning languages?", "How far is your home from here?"),
            "grm.there_is" to listOf("What is there in your neighbourhood?", "Describe your kitchen. What is in it?", "What can people see in your city?"),
            "grm.be_have" to listOf("How old are you, and how old are the people in your family?", "How do you feel when you skip lunch?", "Are you ever cold at home?"),
            "grm.sva" to listOf("What does your best friend do every day?", "Tell me about your mother. What does she like?", "What does a good teacher do?"),
            "grm.question" to listOf("I'm a famous actor. Ask me three questions!", "You are new at school. What do you ask your classmates?", "Ask me about my last holiday."),
            "grm.negative" to listOf("What don't you like to eat?", "What didn't you do last week?", "What doesn't your best friend like?"),
            "grm.past" to listOf("What did you do last weekend?", "Tell me about your last trip.", "What did you eat yesterday?"),
            "grm.perfect" to listOf("What have you never done but want to try?", "How long have you lived in your home?", "Which countries have you visited?"),
            "grm.since_for" to listOf("How long have you been learning English?", "How long have you known your best friend?"),
            "grm.article" to listOf("What do you do, and what do your parents do?", "What is on your table right now?", "Describe a room in your home."),
            "grm.prep" to listOf("What kind of music do you listen to?", "What are you good at?", "What are you worried about these days?"),
            "grm.prep_time" to listOf("When is your birthday, and what time were you born?", "Where is your phone now, and where do you usually leave it?", "Describe your perfect Saturday with times."),
            "grm.order" to listOf("Describe your favourite piece of clothing.", "What do you like very much, and why?"),
            "grm.embedded" to listOf("You are lost. Politely ask me where the station is.", "What don't you know about the future?"),
            "grm.plural" to listOf("How many people live in your home? Who are they?", "What would you take to a desert island?"),
            "grm.countable" to listOf("What is the best advice you have ever received?", "What do you need to furnish an empty house?"),
            "grm.much_many" to listOf("How much time do you spend on your phone?", "How many friends do you talk to every day?"),
            "grm.verb_to" to listOf("What do you want to learn this year?", "What do you enjoy doing at weekends?", "What should people stop doing?"),
            "grm.modal" to listOf("What can you do very well?", "What should visitors see in Brazil?", "What must a good friend never do?"),
            "grm.want_you" to listOf("What do you want your family to do more often?", "What did your parents make you do as a child?"),
            "grm.say_tell" to listOf("What did your boss or teacher tell you this week?", "Explain a Brazilian game to me."),
            "grm.make_do" to listOf("What do you do at home every day?", "Tell me about a mistake you made."),
            "grm.compare" to listOf("Compare your city with another city.", "Which is better, dogs or cats? Why?", "Who is the funniest person you know?"),
            "grm.pronoun" to listOf("Tell me about your best friend and what you do together.", "Tell me about your family. What do they like?"),
            "grm.possessive" to listOf("Whose house do you like most in your family?", "What is your best friend's job?"),
            "grm.ing_now" to listOf("What are you doing right now, and what are the people near you doing?", "Look around. What is happening?"),
            "grm.future" to listOf("What are you going to do next weekend?", "What will you do when you retire?"),
            "grm.conditional" to listOf("What would you do if you won the lottery?", "If you could change one thing in the world, what would it be?"),
            "grm.adverb" to listOf("How do you drive? How do you cook?", "What do you do slowly, and what do you do fast?"),
            "grm.ed_ing" to listOf("When was the last time you were bored? What was boring?", "What is the most interesting thing you know?"),
            "grm.word_choice" to listOf("Have you ever missed a bus or a flight?", "How do people have fun in your city?"),
        )

        fun questions(skillId: String): List<String> = eliciting[skillId] ?: openQuestions
    }
}

/** Did the learner say what the exercise asked for? Judged on the transcript, separately from how it sounded. */
object SpokenAnswer {
    data class Check(val matched: Double, val missing: List<String>, val extra: List<String>, val hasKey: Boolean) {
        val ok: Boolean get() = hasKey && matched >= 0.75
    }

    fun compare(target: String, heard: String, key: String? = null): Check {
        val t = app.lingo.core.speech.SpokenText.words(target).flatMap(app.lingo.core.grammar.SpokenGrammar::canonical)
        val h = app.lingo.core.speech.SpokenText.words(heard).flatMap(app.lingo.core.grammar.SpokenGrammar::canonical)
        val n = t.size
        val m = h.size
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 1..n) for (j in 1..m) d[i][j] = if (t[i - 1] == h[j - 1]) d[i - 1][j - 1] + 1 else maxOf(d[i - 1][j], d[i][j - 1])
        val missing = ArrayList<String>()
        val extra = ArrayList<String>()
        var i = n
        var j = m
        while (i > 0 || j > 0) when {
            i > 0 && j > 0 && t[i - 1] == h[j - 1] -> { i--; j-- }
            j == 0 || i > 0 && d[i - 1][j] >= d[i][j - 1] -> missing += t[--i]
            else -> extra += h[--j]
        }
        val k = key?.let { app.lingo.core.speech.SpokenText.words(it).flatMap(app.lingo.core.grammar.SpokenGrammar::canonical) }.orEmpty()
        val hasKey = k.isEmpty() || k.all { it in h }
        return Check(if (n == 0) 0.0 else d[n][m] / maxOf(n, m).toDouble(), missing.reversed(), extra.reversed(), hasKey)
    }
}

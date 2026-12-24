package app.lingo.core.learning

import app.lingo.core.content.BankSentence
import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.LinkKind
import app.lingo.core.speech.Phone
import kotlinx.serialization.Serializable
import kotlin.random.Random

enum class StepKind {
    /** A short idea shown in a real sentence. */
    LEARN,

    /** Hear a sentence, pick which of two it was. */
    LISTEN_PICK,

    /** One or a few words, once, to feel the sound before (or after) using it. */
    WORDS,

    /** A piece of a sentence the way it is said in one breath. */
    CHUNK,
    SAY_SENTENCE,

    /** The sentence at natural speed, with the words stuck together. */
    LINKED,

    /** Copy the melody of a voice. */
    SHADOW,

    /** Say your own sentence again, now right. */
    FIX_SENTENCE,

    /** Say the whole sentence with the missing word. */
    GAP,

    /** Say in English what is written in Portuguese. */
    RECALL,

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
    /** Words to notice inside [text]. */
    val words: List<String> = emptyList(),
    /** [text] with the marks of connected speech, e.g. "pick‿it‿up". */
    val spoken: String? = null,
    /** Relaxed form heard every day, e.g. "I wanna go". */
    val everyday: String? = null,
    val slow: Boolean = false,
    val sentenceId: Int? = null,
)

@Serializable
data class OwnExample(val said: String, val better: String?)

/** A lesson built for one person from what that person did. */
@Serializable
data class LearningModule(
    val id: String, val skillId: String, val title: String, /** Why this lesson exists, in Portuguese. */ val reason: String,
    val examples: List<OwnExample>, val steps: List<Step>, val level: Int, val createdMillis: Long, /** Which way of teaching was used, so the next lesson takes another. */ val shape: String = "",
) {
    val skill: Skill get() = Skills[skillId]!!
}

/**
 * Writes lessons out of real sentences. People learn to speak by speaking, so a lesson is mostly
 * sentences and talk: words are isolated only for a moment, and they come from the sentences of the
 * same lesson. There is no fixed recipe: some lessons start with a question, some with the ear, some
 * with a mistake of the learner, and [LessonFlow] changes the plan while it runs.
 */
class ModuleFactory(private val bank: SentenceBank, private val pairs: MinimalPairs, private val lexicon: Lexicon, private val random: Random = Random.Default) {
    private val speech = ConnectedSpeech(lexicon)

    class Request(
        val skill: Skill, val level: Double, val isChild: Boolean, val now: Long,
        /** Newest first: what this learner said that led here. */
        val examples: List<OwnExample> = emptyList(), val slips: Int = 0, val seenSentences: Set<Int> = emptySet(), val previousShape: String? = null,
    )

    private enum class Beat { LEARN, PICK, WORDS, SENTENCE, LINKED, SHADOW, FIX, GAP, RECALL, ANSWER }

    private class Shape(val id: String, vararg val beats: Beat)

    fun create(r: Request): LearningModule {
        val shape = shapes.getValue(r.skill.area).filter { it.id != r.previousShape && (it.id != "conserto" || fixes(r).isNotEmpty()) }.random(random)
        return LearningModule(
            id = "${r.skill.id}-${r.now}", skillId = r.skill.id, title = r.skill.title, reason = reason(r), examples = r.examples.take(3), steps = steps(r, shape),
            level = r.level.toInt().coerceIn(1, 5), createdMillis = r.now, shape = shape.id,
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

    private fun fixes(r: Request) = r.examples.filter { it.better != null && ' ' in it.said }.distinctBy { it.better }

    private fun steps(r: Request, shape: Shape): List<Step> {
        val pool = ArrayDeque(bank.pick(12, r.level, r.isChild, r.seenSentences, random) { fits(r.skill, it) })
        val fixes = ArrayDeque(fixes(r).take(3))
        val pairPool = ArrayDeque(r.skill.contrast?.let { pairs[it] }.orEmpty().filter { !r.isChild || it.first.length <= 7 }.take(26).shuffled(random))
        val asked = ArrayDeque(questions(r.skill.id).shuffled(random))
        val out = ArrayList<Step>()
        var last: BankSentence? = null
        val target = r.skill.phones
        fun take(where: (BankSentence) -> Boolean = { true }): BankSentence? = pool.firstOrNull(where)?.also { pool.remove(it) }
        fun say(s: BankSentence, kind: StepKind = StepKind.SAY_SENTENCE) =
            Step(kind, s.english, translation = s.portuguese, focus = target, words = noticed(s, r.skill), sentenceId = s.id).also { last = s }

        fun sentence(): Step? = take()?.let { say(it) } ?: r.skill.examples.filter { ' ' in it }.randomOrNull(random)?.let { Step(StepKind.SAY_SENTENCE, it) }

        for (b in shape.beats) {
            val step: Step? = when (b) {
                Beat.LEARN -> {
                    val real = pool.firstOrNull()?.english ?: r.skill.examples.firstOrNull() ?: r.skill.howTo
                    Step(StepKind.LEARN, real, hint = r.skill.howTo, words = if (target.isEmpty()) emptyList() else r.skill.examples)
                }
                Beat.PICK -> pairPool.removeFirstOrNull()?.let { p ->
                    val frame = frames.random(random)
                    val options = listOf(p.first, p.second).map { frame.replace("*", it) }
                    options.random(random).let { Step(StepKind.LISTEN_PICK, it, options = options, answer = it, focus = target) }
                } ?: sentence()
                Beat.WORDS -> pool.take(3).flatMap { noticed(it, r.skill) }.distinct().take(3).takeIf { it.size >= 2 }?.let { Step(StepKind.WORDS, it.joinToString(", "), focus = target, words = it) }
                Beat.SENTENCE -> sentence()
                Beat.LINKED -> {
                    // Usually the sentence just practised, now the way it really sounds.
                    val again = last?.takeIf { random.nextFloat() < 0.6f && speech.of(it.english).links.size >= 2 }
                    (again ?: take { speech.of(it.english).links.size >= 2 })?.let { s ->
                        val f = speech.of(s.english)
                        say(s, StepKind.LINKED).copy(spoken = f.marked, everyday = f.everyday, hint = f.links.firstOrNull { it.kind == LinkKind.REDUCTION }?.hint ?: f.links.first().hint)
                    } ?: sentence()
                }
                Beat.SHADOW -> take()?.let { say(it, StepKind.SHADOW).copy(spoken = speech.of(it.english).marked) }
                Beat.FIX -> fixes.removeFirstOrNull()?.let { Step(StepKind.FIX_SENTENCE, it.better!!, answer = it.said, hint = r.skill.problem) } ?: sentence()
                Beat.GAP -> pool.firstNotNullOfOrNull { s -> gap(r.skill.id, s)?.let { s to it } }?.let { (s, g) -> pool.remove(s); g } ?: sentence()
                Beat.RECALL -> take { it.words <= if (r.level < 2.5) 6 else 10 }?.let { say(it, StepKind.RECALL).copy(hint = "Comece com “${it.english.substringBefore(' ')}…”") } ?: sentence()
                Beat.ANSWER -> asked.removeFirstOrNull()?.let { Step(StepKind.ANSWER, it, hint = r.skill.howTo) }
            }
            if (step != null) out += step
        }
        out += Step(StepKind.MINI_CALL, r.skill.english, hint = "Uma conversa curta para usar isso de verdade.")
        return out
    }

    /** Words of a sentence that carry what is being trained. */
    private fun noticed(s: BankSentence, skill: Skill): List<String> {
        val p = skill.phones.takeIf { it.isNotEmpty() } ?: return emptyList()
        return SentenceBank.WORD.findAll(s.english.lowercase()).map { it.value }.distinct().filter { w ->
            w.length >= 3 && w !in tooSmall && lexicon.find(w)?.pronunciations?.first()?.sounds?.any { it.phone in p.take(3) && (it.stress > 0 || !it.phone.isVowel) } == true
        }.take(3).toList()
    }

    /** Which real sentences train a skill. */
    private fun fits(skill: Skill, s: BankSentence): Boolean {
        val low = s.english.lowercase()
        return when (skill.area) {
            SkillArea.SOUNDS -> when (skill.id) {
                "snd.extra_vowel" -> clusters.containsMatchIn(low)
                "snd.ed" -> "past_ed" in s.tags
                "snd.final_cons" -> finals.findAll(low).count() >= 3
                "snd.ih_iy", "snd.oo" -> skill.phones.all(s::has)
                else -> s.hasTwice(skill.phones.first()) || skill.phones.size > 2 && skill.phones.count(s::has) >= 3
            }
            SkillArea.GRAMMAR -> skill.tag?.let { it in s.tags && gapPatterns[skill.id]?.containsMatchIn(s.english) != false } ?: structures[skill.id]?.containsMatchIn(s.english) ?: (s.words in 5..9)
            SkillArea.MELODY -> when (skill.id) {
                "mel.question" -> "question_be" in s.tags && !wh.containsMatchIn(s.english) || "request" in s.tags && s.english.endsWith("?")
                "mel.statement" -> s.english.endsWith(".") && s.words in 5..10
                "mel.slow", "mel.pauses" -> s.words >= 8
                "mel.expressive" -> s.english.endsWith("!") || "comparative" in s.tags || s.words in 6..11 && "negative" in s.tags
                "mel.stress" -> s.words in 4..9 && s.english.split(' ').any { it.length >= 8 }
                else -> s.words in 6..12
            }
        }
    }

    /** Hides the word that carries the structure and offers its plain form as a hint. */
    private fun gap(skillId: String, s: BankSentence): Step? {
        val m = gapPatterns[skillId]?.find(s.english) ?: return null
        val g = m.groups.drop(1).firstOrNull { it != null } ?: return null
        val hint = if (skillId in setOf("grm.past", "grm.sva", "grm.perfect")) "(${app.lingo.core.grammar.Verbs.base(g.value)})" else null
        return Step(StepKind.GAP, s.english, hint = hint, translation = s.portuguese, options = listOf(s.english.replaceRange(g.range, "____")), answer = g.value, sentenceId = s.id)
    }

    companion object {
        /** Ways into the same skill. A learner never gets the same one twice in a row. */
        private val shapes = mapOf(
            SkillArea.SOUNDS to listOf(
                Shape("frase", Beat.LEARN, Beat.SENTENCE, Beat.SENTENCE, Beat.LINKED, Beat.PICK, Beat.SENTENCE, Beat.ANSWER),
                Shape("ouvido", Beat.PICK, Beat.PICK, Beat.LEARN, Beat.SENTENCE, Beat.LINKED, Beat.SENTENCE, Beat.RECALL, Beat.ANSWER),
                Shape("palavras", Beat.LEARN, Beat.WORDS, Beat.SENTENCE, Beat.SENTENCE, Beat.LINKED, Beat.SENTENCE, Beat.ANSWER),
                Shape("conversa", Beat.ANSWER, Beat.LEARN, Beat.SENTENCE, Beat.LINKED, Beat.PICK, Beat.SENTENCE, Beat.ANSWER),
                Shape("imitar", Beat.SHADOW, Beat.LEARN, Beat.SHADOW, Beat.SENTENCE, Beat.LINKED, Beat.ANSWER),
            ),
            SkillArea.GRAMMAR to listOf(
                Shape("conserto", Beat.FIX, Beat.LEARN, Beat.SENTENCE, Beat.GAP, Beat.FIX, Beat.LINKED, Beat.ANSWER),
                Shape("descoberta", Beat.SENTENCE, Beat.SENTENCE, Beat.LEARN, Beat.GAP, Beat.RECALL, Beat.FIX, Beat.ANSWER),
                Shape("conversa", Beat.ANSWER, Beat.LEARN, Beat.GAP, Beat.SENTENCE, Beat.LINKED, Beat.ANSWER),
                Shape("traducao", Beat.LEARN, Beat.SENTENCE, Beat.RECALL, Beat.GAP, Beat.RECALL, Beat.ANSWER, Beat.ANSWER),
            ),
            SkillArea.MELODY to listOf(
                Shape("imitar", Beat.SHADOW, Beat.LEARN, Beat.SHADOW, Beat.LINKED, Beat.SHADOW, Beat.ANSWER),
                Shape("conversa", Beat.ANSWER, Beat.LEARN, Beat.SHADOW, Beat.LINKED, Beat.SHADOW, Beat.ANSWER),
                Shape("frase", Beat.LEARN, Beat.SENTENCE, Beat.LINKED, Beat.SHADOW, Beat.SENTENCE, Beat.ANSWER),
            ),
        )

        /** Things people really say about a single word, so even listening happens in a sentence. */
        private val frames = listOf("I said *.", "Did you say *?", "No, not that. I said *.", "Sorry, did you say *?", "You mean *, right?")
        private val tooSmall = setOf("the", "and", "you", "for", "that", "this", "with", "was", "are", "not", "but", "his", "her", "him", "she", "they", "them", "there", "their", "has", "had", "have")

        /** Structures without a tag in the sentence bank. */
        private val structures = mapOf(
            "grm.subject" to "^It('s| is| was| takes| looks| seems)\\b", "grm.be_have" to "\\b(am|is|are|was|were|I'm|you're|he's|she's|we're|they're) (hungry|thirsty|cold|hot|afraid|sleepy|right|wrong|lucky|\\w+ years old)\\b",
            "grm.order" to "\\b(very much|always|never|usually|often|sometimes|a lot)\\b", "grm.embedded" to "\\b(know|remember|tell me|wonder|understand|asked|sure) (where|what|when|who|how|why|if)\\b",
            "grm.plural" to "\\b(two|three|four|five|six|seven|ten|many|several|these|those|children|people|men|women|feet|teeth)\\b", "grm.countable" to "\\b(information|advice|homework|furniture|luggage|news|money|work|help)\\b",
            "grm.much_many" to "\\b(how much|how many|too much|too many|so many|so much|not many|much time|many people|a lot of)\\b",
            "grm.want_you" to "\\b(want|wants|wanted|asked|told|need|expect) (me|you|him|her|us|them) to\\b|\\b(make|makes|made|let|lets) (me|you|him|her|us|them) \\w+",
            "grm.say_tell" to "\\b(said|say|says|told|tell|tells|explain|explained)\\b", "grm.make_do" to "\\b(make|makes|made|making|do|does|did|doing|done) (a|an|the|my|your|his|her|some|it|that|this|any)\\b",
            "grm.pronoun" to "\\b(my|your|his|her|our|their) \\w+ (and|is|was|has)\\b|\\b(with|for|to|from) (me|him|her|us|them)\\b", "grm.possessive" to "\\b\\w+'s (?!a\\b|the\\b|not\\b|very\\b)\\w+",
            "grm.ing_now" to "\\b(am|is|are|I'm|you're|he's|she's|it's|we're|they're|isn't|aren't) (?!going to)\\w+ing\\b", "grm.adverb" to "\\b(?!only|family|early|really|reply|july|likely|lonely|friendly)\\w{3,}ly\\b|\\b(very|so|sleep|works?|speaks?) well\\b",
            "grm.ed_ing" to "\\b(bored|boring|interested|interesting|excited|exciting|tired|tiring|surprised|surprising|confused|confusing|disappointed|disappointing|amazed|amazing|worried|scared|relaxed|relaxing)\\b",
            "grm.word_choice" to "\\b(miss(ed)? the|take a|took a|taking a|have a|had a|having a|catch|caught|pay attention|keep in touch|make sure)\\b",
        ).mapValues { Regex(it.value, RegexOption.IGNORE_CASE) }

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

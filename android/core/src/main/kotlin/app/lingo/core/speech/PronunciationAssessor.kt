package app.lingo.core.speech

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Phone positions of a sentence as actually matched, kept for replay and melody comparison. */
class AlignedSentence(val sounds: List<Sound>, val wordOf: IntArray, val spans: List<FrameSpan>, val frameMs: Double)

/**
 * Outcome of an assessment together with the alignment behind it.
 *
 * @param signs what each sound was marked by, one row for each sound of the alignment, see [ScoringFeatures]: whoever judges the same speech in
 *   another way begins with the same numbers
 * @param slipped at which of these sounds a habit of Portuguese was found, see [Habits]
 * @param excused which of them were heard as another sound that is as right there, see [Meeting]
 */
class AssessedSpeech(val result: SpeechAssessment, val alignment: AlignedSentence?, val signs: Array<FloatArray>? = null, val slipped: BooleanArray? = null, val excused: BooleanArray? = null)

/**
 * Judges how a sentence was said. Pure Kotlin: the acoustic model runs elsewhere and hands over
 * its posteriors, so this class is fully covered by JVM tests.
 *
 * @param forgiven the silences that say nothing about how well the sounds were made. The laboratory tries others (tools/lab/marks.py)
 */
class PronunciationAssessor(
    private val lexicon: Lexicon, private val calibration: Calibration, private val habits: Habits, modelVersion: String, private val linking: Linking? = null, homographs: Homographs? = null,
    private val forgiven: Set<Breaths.Stop> = setOf(Breaths.Stop.IDEA, Breaths.Stop.SEARCH),
    private val misreadings: Misreadings? = null,
) {
    private val pronouncer = Pronouncer(lexicon, homographs)

    /** Written into every result, so that marks of different versions are never compared by accident. */
    val version = "$modelVersion+cal${calibration.version}+rules$RULES"

    private class Unit(val token: SpokenToken, val word: String, val variants: List<Variant>, val known: Boolean) {
        var pick = 0
        val sounds: List<Sound> get() = variants[pick].pronunciation.sounds

        /** What stands at place [k] in the other good ways of saying the word that differ from this one nowhere else: "been" with the vowel of "seen", "often" with its T. */
        fun others(k: Int): Set<Phone> = variants.map { it.pronunciation.sounds }.filter { v -> v.size == sounds.size && v[k].phone != sounds[k].phone && v.indices.all { it == k || v[it].phone == sounds[it].phone } }.map { it[k].phone }.toSet()
    }

    fun assess(
        text: String,
        pcm: FloatArray,
        post: PhonePosteriors,
        pitch: PitchTrack = PitchTracker.track(pcm),
        strictness: Strictness = Strictness.NORMAL,
        accent: AccentTarget = AccentTarget.ANY,
        isChild: Boolean = false,
        ear: SecondEar? = null,
        witness: Witness? = null,
    ): AssessedSpeech {
        AudioCheck.problem(pcm, pitch)?.let { return AssessedSpeech(SpeechAssessment.NotAssessed(it), null) }

        val flat = SpokenText.tokens(text).flatMap { t -> t.words.map { t to it } }
        val sentence = flat.map { it.second }
        val units = flat.mapIndexedNotNull { i, (token, w) ->
            val v = pronouncer.variants(sentence, i, accent)
            when {
                // "Um" and "hmm" are no English that could go wrong: they only keep their neighbours in place, like a word nobody knows.
                v.isNotEmpty() -> Unit(token, w, v, !Hesitation.isOne(w))
                else -> LetterToSound.guess(w)?.let { Unit(token, w, listOf(Variant(it, Variant.Origin.DICTIONARY)), false) }
            }
        }
        if (units.none { it.known }) return AssessedSpeech(SpeechAssessment.NotAssessed(NotAssessedReason.NO_KNOWN_WORDS), null)
        if (post.frames < units.sumOf { it.sounds.size }) return AssessedSpeech(SpeechAssessment.NotAssessed(NotAssessedReason.TOO_SHORT), null)

        chooseVariants(units, post)
        val sounds = units.flatMap { it.sounds }
        val seq = IntArray(sounds.size) { sounds[it].phone.ordinal }
        val wordOf = units.flatMapIndexed { i, u -> List(u.sounds.size) { i } }.toIntArray()
        val ratios = CtcScorer.score(post, seq)
        val spans = CtcScorer.align(post, seq)
        if (ratios == null || spans == null) return AssessedSpeech(SpeechAssessment.NotAssessed(NotAssessedReason.TOO_SHORT), null)
        // The sounds of a word that no dictionary has were guessed from its letters. They keep the neighbours in
        // their place, and that is all: they neither lower nor raise the marks of the sentence.
        val counted = BooleanArray(seq.size) { units[wordOf[it]].known }
        val path = Path(post, seq, spans, counted, ratios.canonicalLogLik)
        if (path.freeGapPerSound > calibration.differentTextGap) {
            return AssessedSpeech(SpeechAssessment.NotAssessed(NotAssessedReason.DIFFERENT_TEXT), null)
        }

        val both = calibration.phone.inputs > ScoringFeatures.PHONE_INPUTS
        val opinions = if (habits.needsEar || both) ear?.listen(SecondEar.windows(pcm, spans)) else null
        // Marks fitted with two ears mean nothing with one.
        if (both && opinions == null) return AssessedSpeech(SpeechAssessment.NotAssessed(NotAssessedReason.MODEL_MISSING), null)
        val rows = ScoringFeatures.phoneRows(ratios, spans, post, seq, wordOf, counted).let { if (both) ScoringFeatures.withEar(it, opinions!!, spans, seq, wordOf, counted) else it }
        val starts = IntArray(units.size).also { s -> for (w in 1 until units.size) s[w] = s[w - 1] + units[w - 1].sounds.size }
        // The teachers behind the calibration were lenient with slips that a Brazilian has to train.
        // Children get fewer marks, and only the ones both ears are sure of, whatever ruler was chosen.
        val careful = isChild
        fun touching(i: Int): Phone? = if (i > 0 && !spans[i - 1].isEmpty && !spans[i].isEmpty && (spans[i].start - spans[i - 1].end) * post.frameMs < 150) sounds[i - 1].phone else null
        // Where two sounds of English meet, the one is as right as the other. Over a pause nothing meets.
        fun then(i: Int): Phone? = if (i + 1 < seq.size && !spans[i].isEmpty && !spans[i + 1].isEmpty && (spans[i + 1].start - spans[i].end) * post.frameMs < PAUSE_MS) sounds[i + 1].phone else null
        val twins = seq.indices.map { i -> units[wordOf[i]].let { u -> (i - starts[wordOf[i]]).let { k -> Meeting.twins(u.word, u.sounds, k, then(i)) + u.others(k) } } }
        fun doubled(i: Int) = i + 1 < seq.size && wordOf[i + 1] != wordOf[i] && Meeting.doubled(sounds[i].phone, sounds[i + 1].phone) && !pausedAround(i, spans, post.frameMs)
        val other = seq.indices.map { i -> Phone.entries.filter { it.ordinal != seq[i] }.maxBy { ratios.sub(i, it.ordinal) } }
        // Either ear will do: the one that knows the text writes "have to" with a V, whatever was said.
        val asTwin = seq.indices.map { i -> twins[i].isNotEmpty() && (other[i] in twins[i] || opinions?.get(i)?.let { o -> Phone.entries.maxBy { o[it.ordinal] } } in twins[i]) }
        val slips = seq.indices.map { i ->
            val u = units[wordOf[i]]
            // What became its twin is not missing either.
            val fine = twins[i] + if (doubled(i) || asTwin[i]) setOf(null) else emptySet()
            (if (u.known) habits.at(i, i - starts[wordOf[i]], u.sounds, Habits.isLittle(u.word), touching(i), ratios, opinions?.get(i), witness, fine) else null)?.takeIf { it.certain || !careful }
        }
        val excused = BooleanArray(seq.size) { i ->
            slips[i] == null && (asTwin[i] || doubled(i) && ratios.deletion[i] >= ratios.sub(i, other[i].ordinal))
        }
        val phoneScores = rows.mapIndexed { i, x ->
            val mark = min(calibration.phone.run(x).coerceIn(0.0, 2.0), slips[i]?.let { if (it.certain) SURE_SLIP else MAYBE_SLIP } ?: 2.0)
            if (excused[i]) max(mark, FINE) else mark
        }
        val byWord = units.indices.map { w -> seq.indices.filter { wordOf[it] == w } }
        val read = asWritten(units, post, pcm, ratios.canonicalLogLik, ear, witness)
        val leaning = seq.indices.map { i -> val w = wordOf[i]; extraVowel(i, byWord[w], units[w], touching(i), units.getOrNull(w + 1), ratios, witness.takeIf { units[w].known })?.takeIf { attached(i, it, seq, ratios, post, pitch, witness) } }
        // "At eschool" has one vowel too many, and not two: it leans on the S.
        val added = leaning.mapIndexed { i, where -> where.takeUnless { it == SoundResult.ExtraVowel.AFTER && leaning.getOrNull(i + 1) == SoundResult.ExtraVowel.BEFORE && wordOf[i + 1] != wordOf[i] } }
        // "Eschool" has a good S and a good K, and still one syllable too many: the word pays for it, not the S. So does "walk" with its L.
        val spelled = read.mapNotNull { (w, r) -> r.first.takeIf { r.second?.certain == true }?.let { byWord[w][min(it, byWord[w].lastIndex)] } }.toSet()
        val weighed = phoneScores.mapIndexed { i, v -> if (added[i] == null && i !in spelled) v else min(v, EXTRA_VOWEL) }
        val judged = seq.indices.filter { counted[it] }
        val mean = judged.map { weighed[it] }.average()
        val wordScores = byWord.map { idx ->
            calibration.word.run(ScoringFeatures.word(idx.map { weighed[it] }, idx.map { ScoringFeatures.doubtOf(rows[it]) }, mean)).coerceIn(0.0, 10.0)
        }
        val timing = ScoringFeatures.timing(spans, seq, wordOf, post.frames, pitch)
        // Pauses have a track of their own. One between two ideas is good English and costs nothing; a word that did not come shows in how fluent it was,
        // and not in how well the sounds were made. Somebody who speaks word by word is another matter: that goes together with how they make the
        // sounds, and teachers hear it so.
        val silence = units.indices.map { silenceBefore(byWord[it], spans, post.frameMs) }
        val stops = Breaths.stops(text, units.map { it.token.start }, units.indices.filter { silence[it] >= PAUSE_MS })
        fun without(closed: Set<Int>): Pair<ScoringFeatures.Timing, FloatArray> {
            if (closed.isEmpty()) return timing to ScoringFeatures.sentence(judged.map { weighed[it] }, wordScores.filterIndexed { w, _ -> units[w].known }, path.perFrame(), timing)
            val (joined, quiet) = ScoringFeatures.closed(spans, wordOf, closed.map { w -> byWord[w].first { !spans[it].isEmpty } })
            val t = ScoringFeatures.timing(joined, seq, wordOf, post.frames, pitch, quiet.size)
            return t to ScoringFeatures.sentence(judged.map { weighed[it] }, wordScores.filterIndexed { w, _ -> units[w].known }, path.perFrame(quiet), t)
        }
        val (_, sounding) = without(stops.filterValues { it in forgiven }.keys)
        val (_, flowing) = without(stops.filterValues { it == Breaths.Stop.IDEA }.keys)

        val touches = linking?.touches(pcm, sounds.map { it.phone }, wordOf, spans)
        val limits = if (isChild) calibration.thresholds.child else calibration.thresholds.adult
        val words = units.mapIndexed { w, u -> wordResult(w, u, byWord[w], added, ratios, spans, phoneScores, wordScores[w], strictness, post.frameMs, limits, slips, touches?.get(w), opinions).copy(readAs = read[w]?.second?.takeIf { it.certain || !careful }, readWell = w in read && read[w]?.second == null && misreadings!!.hearsAll(u.word)) }
        val h = calibration.utterance
        fun marks(s: Strictness) = SentenceScores(
            overall = percent(calibration.spread.overall.at(h.overall.run(flowing)), s),
            pronunciation = percent(calibration.spread.pronunciation.at(h.accuracy.run(sounding)), s),
            fluency = percent(calibration.spread.fluency.at(h.fluency.run(flowing)), s),
            rhythmAndMelody = percent(calibration.spread.melody.at(h.prosody.run(flowing)), s),
        )
        val meant = units.count { !Hesitation.isOne(it.word) }
        val result = SpeechAssessment.Assessed(
            text = text,
            strictness = strictness,
            words = words,
            scores = marks(strictness),
            // Whoever thinks for two seconds between two words is not somebody who talks slowly.
            fluency = fluency(timing, without(stops.filterValues { it != Breaths.Stop.PIECES }.keys).first, meant, strictness),
            intonation = Intonation.describe(pitch, strictness),
            coverage = units.count { it.known } / meant.toDouble(),
            modelVersion = version,
            normal = if (strictness == Strictness.ADVANCED) marks(Strictness.NORMAL) else null,
        )
        return AssessedSpeech(result, AlignedSentence(sounds, wordOf, spans, post.frameMs), rows, BooleanArray(seq.size) { slips[it] != null }, excused)
    }

    /**
     * The words whose letters mislead, by their number: where among its sounds the word was read letter by letter, and how; nothing when it was read well.
     * The sentence is heard once more with each way of misreading a word in its place.
     */
    private fun asWritten(units: List<Unit>, post: PhonePosteriors, pcm: FloatArray, canonical: Double, ear: SecondEar?, witness: Witness?): Map<Int, Pair<Int, ReadAsWritten?>> {
        class Way(val w: Int, val how: Misread, val right: List<Phone>, val gain: Double, val span: FrameSpan)
        if (misreadings == null || ear == null) return emptyMap()
        val ways = units.withIndex().filter { it.value.known }.flatMap { (w, u) ->
            val some = misreadings.of(u.word)
            if (some.isEmpty()) return@flatMap emptyList()
            val right = lexicon.find(u.word)?.pronunciations?.first()?.sounds?.map { it.phone } ?: return@flatMap emptyList()
            val before = units.take(w).sumOf { it.sounds.size }
            some.mapNotNull { how ->
                val seq = units.flatMapIndexed { i, x -> if (i == w) how.of(right) else x.sounds.map { it.phone } }.map { it.ordinal }.toIntArray()
                val gain = (CtcScorer.logLikelihood(post, seq) ?: return@mapNotNull null) - canonical
                val span = CtcScorer.align(post, seq)?.get(before + how.at)?.takeIf { !it.isEmpty } ?: return@mapNotNull null
                Way(w, how, right, gain, span)
            }
        }
        if (ways.isEmpty()) return emptyMap()
        val heard = ear.listen(SecondEar.windows(pcm, ways.map { it.span }))
        return ways.withIndex().mapNotNull { (i, x) ->
            witness?.read(x.w, x.how, x.right, x.gain, heard[i])
            if (misreadings.measured(x.how)) x.w to (x.how.at to misreadings.judged(x.how, x.right, x.gain, heard[i])) else null
        }.groupBy({ it.first }, { it.second }).mapValues { (_, all) -> all.firstOrNull { it.second?.certain == true } ?: all.firstOrNull { it.second != null } ?: all.first() }
    }

    /** Keeps, for every word, the accepted pronunciation that fits the audio best. */
    private fun chooseVariants(units: List<Unit>, post: PhonePosteriors) {
        fun seq() = units.flatMap { it.sounds }.let { s -> IntArray(s.size) { s[it].phone.ordinal } }
        fun prior(u: Unit) = if (u.variants[u.pick].origin == Variant.Origin.DICTIONARY) 0.0 else VARIANT_COST
        var best = (CtcScorer.logLikelihood(post, seq()) ?: return)
        for (u in units) {
            if (u.variants.size < 2) continue
            var keep = 0
            var top = best
            for (k in 1 until u.variants.size) {
                u.pick = k
                val ll = (CtcScorer.logLikelihood(post, seq()) ?: continue) - prior(u)
                if (ll > top) {
                    top = ll
                    keep = k
                }
            }
            u.pick = keep
            best = top
        }
        // "I'd" is good, and "I ud" is a "would" without its W: whatever vowel was said there says which. And whoever said "we go" for "we will go" has left
        // the word out, and not made it short: of a short form at least the L is heard. In both cases it is judged by the whole word.
        for ((w, u) in units.withIndex()) {
            val ways = Pronouncer.withoutW(u.word, u.variants[u.pick].pronunciation)
            if (ways.isEmpty()) continue
            fun said(own: List<Sound>) = CtcScorer.logLikelihood(post, units.flatMapIndexed { i, x -> if (i == w) own else x.sounds }.let { s -> IntArray(s.size) { s[it].phone.ordinal } })
            if ((ways.map { it.sounds } + listOf(emptyList())).none { (said(it) ?: return@none false) > best + CLEAR }) continue
            u.pick = u.variants.indices.filter { Pronouncer.withoutW(u.word, u.variants[it].pronunciation).isEmpty() }.maxBy { said(u.variants[it].pronunciation.sounds) ?: Double.NEGATIVE_INFINITY }
            best = said(u.sounds) ?: best
        }
    }

    /**
     * How well the sentence explains the audio, leaving out the moments that belong to words nobody
     * knows how to say. Without such words these are the numbers the scorer was fitted with.
     */
    private class Path(post: PhonePosteriors, seq: IntArray, spans: List<FrameSpan>, counted: BooleanArray, canonical: Double) {
        /** How much better unconstrained listening explains the audio: large when another text was said. */
        val freeGapPerSound: Double
        private val frames: Int
        private val forced: Double
        private val blank = post.blank
        private val skip = BooleanArray(post.frames)

        init {
            val on = IntArray(post.frames) { -1 }
            spans.forEachIndexed { i, s ->
                if (s.isEmpty) return@forEachIndexed
                for (f in s.start..s.end) on[f] = i
                if (!counted[i]) for (f in s.start..s.end) skip[f] = true
            }
            // Between two sounds of the same unknown word there is nothing to judge either.
            for (i in 1 until spans.size) if (!counted[i] && !counted[i - 1] && !spans[i].isEmpty && !spans[i - 1].isEmpty) for (f in spans[i - 1].end..spans[i].start) skip[f] = true
            var free = 0.0
            var rest = canonical
            var n = 0
            for (f in 0 until post.frames) {
                if (skip[f]) {
                    rest -= if (on[f] < 0) post.blank[f].toDouble() else post[f, seq[on[f]]]
                    continue
                }
                n++
                var m = post.blank[f].toDouble()
                for (q in 0 until Phone.COUNT) m = max(m, post[f, q])
                free += m
            }
            freeGapPerSound = (free - rest) / counted.count { it }
            forced = rest
            frames = n
        }

        /** The same for each frame. @param quiet frames of pauses that are left out: silence is explained well by everything */
        fun perFrame(quiet: List<Int> = emptyList()): Double {
            val out = quiet.filter { !skip[it] }
            return (forced - out.sumOf { blank[it].toDouble() }) / max(frames - out.size, 1)
        }
    }

    private fun wordResult(
        w: Int, u: Unit, idx: List<Int>, added: List<SoundResult.ExtraVowel?>, r: CtcRatios, spans: List<FrameSpan>, scores: List<Double>, wordScore: Double,
        strictness: Strictness, frameMs: Double, limits: Calibration.Thresholds, slips: List<Slip?>, touch: Touch?, opinions: Array<FloatArray>?,
    ): WordResult {
        val sounds = idx.map { i ->
            val s = u.sounds[i - idx.first()]
            val score = scores[i]
            val (alt, ratio) = Phone.entries.filter { it != s.phone }.map { it to r.sub(i, it.ordinal) }.maxBy { it.second }
            val del = r.deletion[i]
            var verdict = when {
                score < limits.normal -> SoundVerdict.WRONG
                strictness == Strictness.ADVANCED && score < limits.advanced -> SoundVerdict.ACCENTED
                else -> SoundVerdict.GOOD
            }
            val onlyHere = verdict == SoundVerdict.ACCENTED
            var heard: Phone? = null
            val slip = slips[i]
            val certain = slip?.certain ?: (score < limits.certain)
            when {
                slip != null && slip.certain -> if (slip.habit.becomes == null) verdict = SoundVerdict.MISSING else {
                    verdict = SoundVerdict.WRONG
                    heard = slip.habit.becomes
                }
                slip != null -> if (verdict == SoundVerdict.GOOD) verdict = SoundVerdict.ACCENTED
                certain -> if (del > CLEAR && del >= ratio) verdict = SoundVerdict.MISSING else if (ratio > CLEAR) heard = alt
            }
            val span = spans[i]
            SoundResult(
                phone = s.phone, symbol = s.symbol, stress = s.stress, score = (score * 50).roundToInt().coerceIn(0, 100), verdict = verdict, certain = certain,
                heardAs = heard, extraVowel = added[i], vowel = added[i]?.let { vowelBeside(i, it, r) },
                startMs = (max(span.start, 0) * frameMs).toInt(), endMs = ((max(span.end, 0) + 1) * frameMs).toInt(),
                // Only the advanced ruler calls it an accent, and nothing else was heard there.
                normal = if (onlyHere && verdict == SoundVerdict.ACCENTED && slip == null) SoundVerdict.GOOD else null,
                lean = opinions?.let { ShipAndSheep.lean(u.word, u.sounds, i - idx.first(), it[i]) }?.let { (it * 100).roundToInt() / 100f },
            )
        }
        val first = idx.map { spans[it] }.firstOrNull { !it.isEmpty }
        val last = idx.map { spans[it] }.lastOrNull { !it.isEmpty }
        val pause = silenceBefore(idx, spans, frameMs)
        return WordResult(
            written = u.token.written, word = u.word, score = if (u.known) percent(wordScore, strictness) else null,
            sounds = if (u.known) sounds else emptyList(), ipa = u.variants[u.pick].pronunciation.ipa,
            startMs = ((first?.start ?: 0) * frameMs).toInt(), endMs = (((last?.end ?: 0) + 1) * frameMs).toInt(),
            pauseBeforeMs = if (pause >= PAUSE_MS) pause else 0, at = u.token.start, touch = touch, form = u.variants[u.pick].origin.takeIf { it != Variant.Origin.DICTIONARY },
        )
    }

    /** Milliseconds from the last sound of the word before to the first of this one; 0 for the first word and where a sound was not found. */
    private fun silenceBefore(idx: List<Int>, spans: List<FrameSpan>, frameMs: Double): Int {
        val first = idx.map { spans[it] }.firstOrNull { !it.isEmpty } ?: return 0
        val before = if (idx.first() > 0) spans[idx.first() - 1].end else -1
        return if (before < 0) 0 else ((first.start - before - 1) * frameMs).toInt()
    }

    /** Support vowels are only reported where Portuguese speakers add them: s+consonant starts and final consonants. */
    private fun extraVowel(i: Int, idx: List<Int>, u: Unit, before: Phone?, next: Unit?, r: CtcRatios, witness: Witness?): SoundResult.ExtraVowel? {
        fun added(at: Int, limit: Double) = Phone.INSERTABLE.indices.maxOf { r.ins(at, it) }.also { witness?.vowel(i, at == i, it) } > limit
        val s = u.sounds
        val k = i - idx.first()
        // "By spoiling": the end of "by" is the very vowel that would be looked for.
        if (k == 0 && s.size > 1 && s[0].phone == Phone.S && !s[1].phone.isVowel && added(i, habits.vowelBefore.sure) && before !in gliding) return SoundResult.ExtraVowel.BEFORE
        if (k == s.size - 1 && !s[k].phone.isVowel && next?.sounds?.first()?.phone?.isVowel != true && added(i + 1, habits.vowelAfter.sure)) return SoundResult.ExtraVowel.AFTER
        return null
    }

    /**
     * Whether the vowel that was added belongs to sound [i], as in "eschool", "bigui" and "plastic-uh … cup". Somebody who thinks puts one between two words as
     * well: the "uh" that comes a moment later, or that a consonant runs into and that is held until the next word comes, "kept-uhhh the". That is no
     * support vowel, and no mistake. Only "uh" and "eh" are said like that, and only after a word does their length tell the one from the other: before an S
     * it does not (tools/lab/thinking.py).
     */
    private fun attached(i: Int, where: SoundResult.ExtraVowel, seq: IntArray, ratios: CtcRatios, post: PhonePosteriors, pitch: PitchTrack, witness: Witness?): Boolean {
        val after = where == SoundResult.ExtraVowel.AFTER
        val at = if (after) i + 1 else i
        val vowel = vowelBeside(i, where, ratios)
        // The sentence once more, with the vowel in its place. Without it a long "uh" passes for the vowel of the word that follows, "the" or "can".
        val spans = CtcScorer.align(post, IntArray(seq.size + 1) { if (it < at) seq[it] else if (it == at) vowel.ordinal else seq[it - 1] }) ?: return true
        val own = spans[at]
        val mine = spans[if (after) i else i + 1]
        val from = spans.getOrNull(at - 1)?.let { it.end + 1 } ?: 0
        val until = spans.getOrNull(at + 1)?.start ?: post.frames
        val near = ((if (after) own.start - mine.end else mine.start - own.end) * post.frameMs).toInt()
        val held = held(own, from, until, pitch, post.frameMs)
        witness?.lasts(i, vowel, near, held, ((if (after) until - own.end else own.start - from) * post.frameMs).toInt())
        return near < PAUSE_MS && !(after && vowel in thinking && held >= THINKING_MS)
    }

    /** The likeliest of the vowels that Portuguese puts beside a consonant. */
    private fun vowelBeside(i: Int, where: SoundResult.ExtraVowel, r: CtcRatios): Phone = (if (where == SoundResult.ExtraVowel.AFTER) i + 1 else i).let { at -> Phone.INSERTABLE[Phone.INSERTABLE.indices.maxBy { r.ins(at, it) }] }

    /** Whether somebody stopped right before or right after sound [i]. One that nobody heard has its place between its neighbours. */
    private fun pausedAround(i: Int, spans: List<FrameSpan>, frameMs: Double): Boolean {
        val before = (i - 1 downTo 0).firstOrNull { !spans[it].isEmpty }?.let { spans[it].end }
        val after = (i + 1 until spans.size).firstOrNull { !spans[it].isEmpty }?.let { spans[it].start }
        val here = spans[i].takeIf { !it.isEmpty }
        fun long(from: Int?, to: Int?) = from != null && to != null && (to - from - 1) * frameMs >= PAUSE_MS
        return if (here == null) long(before, after) else long(before, here.start) || long(here.end, after)
    }

    /**
     * For how many milliseconds a sound that was heard at [own] goes on, between the frames [from] and [until]: as long as it is nearly as loud as there.
     * The network marks a sound for a moment, and not for as long as it lasts.
     */
    private fun held(own: FrameSpan, from: Int, until: Int, pitch: PitchTrack, frameMs: Double): Int {
        // Each loudness is that of 40 ms, and stands for their middle.
        fun hop(f: Int) = (f * frameMs / PitchTrack.HOP_MS).toInt() - 2
        val room = maxOf(0, hop(from))..minOf(pitch.size - 1, hop(until))
        val middle = (hop(own.start)..hop(own.end) + 2).filter { it in room }.maxByOrNull { pitch.db[it] } ?: return 0
        val least = pitch.db[middle] - FADES_DB
        val first = (middle downTo room.first).takeWhile { pitch.db[it] >= least }.last()
        val last = (middle..room.last).takeWhile { pitch.db[it] >= least }.last()
        return maxOf(0, ((last - first + 1) * PitchTrack.HOP_MS).toInt() - 40)
    }

    /** @param going the same speech without the pauses in which somebody had only stopped */
    private fun fluency(t: ScoringFeatures.Timing, going: ScoringFeatures.Timing, words: Int, strictness: Strictness): FluencyResult {
        val rate = t.vowels / t.spanS
        val steady = going.vowels / going.spanS
        val pace = when {
            steady < 2.2 -> FluencyResult.Pace.VERY_SLOW
            steady < (if (strictness == Strictness.ADVANCED) 3.4 else 3.0) -> FluencyResult.Pace.SLOW
            rate <= 5.6 -> FluencyResult.Pace.NATURAL
            rate <= 6.8 -> FluencyResult.Pace.FAST
            else -> FluencyResult.Pace.VERY_FAST
        }
        return FluencyResult(
            syllablesPerSecond = (rate * 10).roundToInt() / 10.0, wordsPerMinute = (words / t.spanS * 60).roundToInt(), pauses = t.pauses.size,
            longestPauseMs = ((t.pauses.maxOrNull() ?: 0.0) * 1000).roundToInt(), pauseShare = t.pauses.sum() / t.spanS, pace = pace,
        )
    }

    companion object {
        /** A competing sound must be this much likelier (nats) before we tell the learner what we heard. */
        private const val CLEAR = 0.7
        /** Ceilings of the 0..2 sound score when a typical slip was heard, or perhaps heard. */
        private const val SURE_SLIP = 0.4
        private const val MAYBE_SLIP = 1.15
        /** What a support vowel leaves of the sound it leans on, when the word is marked. */
        private const val EXTRA_VOWEL = 0.8
        internal const val HARDER = 1.5
        /** What "uh" and "eh" are made of. A long "big-ee" is nobody thinking. */
        private val thinking = setOf(Phone.AH, Phone.EH)

        /**
         * The vowel that Portuguese puts after a word is short. From here on it is somebody thinking: one "uh" in five was taken for such a vowel, and with
         * this limit it is one in fourteen (1,221 of them in the AMI meetings).
         */
        private const val THINKING_MS = 200

        /** A vowel is over when it is this much softer than it was. */
        private const val FADES_DB = 12f

        /** Sounds that end where a support vowel would begin. */
        private val gliding = setOf(Phone.IY, Phone.IH, Phone.EY, Phone.AY, Phone.OY, Phone.EH)
        private const val VARIANT_COST = 0.4

        /** What a sound gets, of the 2 that experts give, when it was heard as its twin, see [Meeting]. */
        private const val FINE = 1.6

        /** Goes up when the same speech gets other marks. 2: pauses have a track of their own (P1-05). 3: what gives way where words meet is no slip, see [Meeting]. */
        private const val RULES = 3

        /** From here on a silence between two words is a pause; what is shorter belongs to how they were joined. */
        private const val PAUSE_MS = 250

        /** Experts' 0..10 to percent; the advanced scale is deliberately harsher for the same evidence. */
        fun percent(score: Double, strictness: Strictness): Int {
            val s = min(10.0, max(0.0, score)) / 10
            return ((if (strictness == Strictness.ADVANCED) s.pow(HARDER) else s) * 100).roundToInt()
        }
    }
}

/** Refuses audio nobody could judge. */
object AudioCheck {
    fun problem(pcm: FloatArray, pitch: PitchTrack): NotAssessedReason? {
        if (pcm.size < 16000 * 35 / 100) return NotAssessedReason.TOO_SHORT
        val peak = pcm.maxOf { kotlin.math.abs(it) }
        if (peak < 0.004f) return NotAssessedReason.SILENT
        if (pitch.size < 5) return NotAssessedReason.TOO_SHORT
        val db = pitch.db.map { it.toDouble() }
        val loud = ScoringFeatures.percentile(db, 92.0)
        if (loud < -52) return NotAssessedReason.TOO_QUIET
        if (pcm.count { kotlin.math.abs(it) > 0.985f } > pcm.size * 0.02) return NotAssessedReason.CLIPPED
        if (pitch.voicedShare < 0.03) return NotAssessedReason.NOISY
        return null
    }
}

object Intonation {
    fun describe(pitch: PitchTrack, strictness: Strictness): IntonationResult? {
        val st = pitch.semitones()
        val voiced = st.filter { !it.isNaN() }.map { it.toDouble() }
        if (voiced.size < 25) return null
        val range = ScoringFeatures.percentile(voiced, 90.0) - ScoringFeatures.percentile(voiced, 10.0)
        val tail = voiced.takeLast(32)
        val last = tail.takeLast(8)
        val move = last.average() - tail.take(max(1, tail.size - 12)).average()
        // "I'd like a piece of CAKE": the strong word goes up, and its last consonant cuts the way down short. That is no question.
        val onTheWayDown = last.takeLast(4).average() < last.take(4).average() - 0.5
        val ending = when {
            move > 1.5 -> if (onTheWayDown) IntonationResult.Ending.LEVEL else IntonationResult.Ending.RISING
            move < -1.5 -> IntonationResult.Ending.FALLING
            else -> IntonationResult.Ending.LEVEL
        }
        return IntonationResult(
            rangeSemitones = (range * 10).roundToInt() / 10.0, finalSemitones = (move * 10).roundToInt() / 10.0, ending = ending,
            expressive = range >= if (strictness == Strictness.ADVANCED) 6.5 else 4.5,
        )
    }
}

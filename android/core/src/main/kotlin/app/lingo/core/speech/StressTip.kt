package app.lingo.core.speech

/** A piece of a written word as it is shown: a syllable, or all that stands before or after the strong one. */
class Piece(val text: String, val strong: Boolean)

/**
 * What a learner is told about the strong syllable of a word, in Portuguese: where it is, and one thing that English does there
 * and Portuguese does not. It is about how the word is said by those who grew up with it; it says nothing about how the learner
 * said it. Nothing is made up: for a word whose strong syllable is not certain there is no tip.
 */
class StressTip private constructor(val stress: WordStress, val pieces: List<Piece>, /** One plain sentence. */ val where: String, /** One more, never needed to understand the first. */ val unlike: String, /** For whoever listens to the screen: capitals and sizes say nothing there. */ val aloud: String) {
    val word: String get() = stress.word

    companion object {
        /**
         * @param simple without the names learned at school, for children who have not met them yet
         * @return null when the letters of the strong syllable are not certain: better no help than the wrong one
         */
        fun of(s: WordStress, simple: Boolean = false): StressTip? {
            val pieces = pieces(s) ?: return null
            val strong = "“${pieces.first { it.strong }.text}”"
            val n = s.syllables
            val place = when {
                s.fromEnd == 0 -> "A força cai no final, em $strong."
                s.strong == 0 && s.place != StressPlace.EARLIER -> "A força cai no começo, em $strong."
                s.fromEnd == 1 -> "A força cai na penúltima sílaba, $strong."
                s.fromEnd == 2 -> "A força cai na antepenúltima sílaba, $strong."
                else -> "A força cai em $strong, a ${ordinal(s.strong)} de ${number(n)} sílabas."
            }
            val name = if (simple || s.place == StressPlace.EARLIER) "" else " É uma ${s.place.title}."
            return StressTip(s, pieces, place + name, unlike(s), "${s.word}. A sílaba forte é a ${ordinal(s.strong)} de ${number(n)}: ${pieces.first { it.strong }.text.lowercase()}.")
        }

        private fun pieces(s: WordStress): List<Piece>? {
            val w = s.word
            s.cuts?.let { c -> return c.mapIndexed { i, r -> w.substring(r).let { Piece(if (i == s.strong) it.uppercase() else it.lowercase(), i == s.strong) } } }
            val r = s.letters ?: return null
            return listOf(Piece(w.substring(0, r.first).lowercase(), false), Piece(w.substring(r).uppercase(), true), Piece(w.substring(r.last + 1).lowercase(), false)).filter { it.text.isNotEmpty() }
        }

        /** The one difference that helps most with this very word. */
        private fun unlike(s: WordStress): String {
            Cognates.of(s.word)?.let { c ->
                return when {
                    c.before == s.strong -> "É o mesmo lugar do português: “${c.shown}”."
                    c.before > s.strong -> "Em português dizemos “${c.shown}”. Em inglês a força vem antes."
                    else -> "Em português dizemos “${c.shown}”. Em inglês a força vem depois."
                }
            }
            if (s.place == StressPlace.EARLIER) return "Em português a força fica nas três últimas sílabas. Em inglês ela pode vir antes."
            val faint = s.said.sounds.filter { it.phone.isVowel }.count { it.stress <= 0 && (it.phone == Phone.AH || it.phone == Phone.ER) }
            return when {
                faint == 0 -> "Em inglês nenhum acento escrito avisa onde ela está."
                s.syllables == 2 -> "A outra sílaba sai curta e apagada."
                faint == s.syllables - 1 -> "As outras sílabas saem curtas e apagadas."
                faint == 1 -> "Uma das outras sílabas sai curta, quase apagada."
                else -> "Algumas das outras sílabas saem curtas, quase apagadas."
            }
        }

        internal fun ordinal(i: Int) = listOf("primeira", "segunda", "terceira", "quarta", "quinta", "sexta", "sétima", "oitava").getOrElse(i) { "${i + 1}ª" }
        internal fun number(n: Int) = listOf("zero", "uma", "duas", "três", "quatro", "cinco", "seis", "sete", "oito").getOrElse(n) { "$n" }
    }
}

/**
 * A word whose force moves with its meaning: "I kept a REcord", "please reCORD it". Each way comes with what it means and with a
 * sentence in which it is that, because nobody can choose between two sounds without a meaning.
 */
class MovingTip private constructor(val word: String, val ways: List<Way>) {
    class Way(val tip: StressTip, val reading: Reading) {
        /** "gravar (verbo)" */
        val meaning: String get() = "${reading.meaning} (${reading.roles.joinToString(" ou ") { it.title }})"
    }

    val where: String get() = "A força muda com o sentido."

    companion object {
        fun of(s: StressReading.Several, simple: Boolean = false): MovingTip? =
            s.options.mapNotNull { (r, w) -> StressTip.of(w, simple)?.let { Way(it, r) } }.takeIf { it.size == s.options.size }?.let { MovingTip(s.word, it) }
    }
}

/**
 * Words that look alike in both languages, and where Portuguese puts the force: "aniMAL" is what a Brazilian reads in "animal".
 * Written with its syllables, the strong one in capitals.
 */
object Cognates {
    class Cognate(/** "aniMAL" */ val shown: String, /** Syllables before the strong one. */ val before: Int)

    private val list = """
        animal a-ni-MAL; cinema ci-NE-ma; hospital hos-pi-TAL; capital ca-pi-TAL; general ge-ne-RAL; natural na-tu-RAL; central cen-TRAL; local lo-CAL; total to-TAL; final fi-NAL; normal nor-MAL;
        special es-pe-ci-AL; social so-ci-AL; original o-ri-gi-NAL; personal pes-so-AL; national na-cio-NAL; terminal ter-mi-NAL; festival fes-ti-VAL; carnival car-na-VAL; material ma-te-ri-AL;
        actor a-TOR; doctor dou-TOR; motor mo-TOR; professor pro-fes-SOR; director di-re-TOR; calculator cal-cu-la-DO-ra; elevator e-le-va-DOR; computer com-pu-ta-DOR;
        family fa-MÍ-lia; history his-TÓ-ria; memory me-MÓ-ria; victory vi-TÓ-ria; category ca-te-go-RI-a; energy e-ner-GI-a; economy e-co-no-MI-a; photography fo-to-gra-FI-a; geography ge-o-gra-FI-a;
        biology bi-o-lo-GI-a; technology tec-no-lo-GI-a; pharmacy far-MÁ-cia; dictionary di-cio-NÁ-rio; necessary ne-ces-SÁ-rio; vocabulary vo-ca-bu-LÁ-rio; company com-pa-NHI-a;
        temperature tem-pe-ra-TU-ra; literature li-te-ra-TU-ra; adventure a-ven-TU-ra; culture cul-TU-ra; future fu-TU-ro; president pre-si-DEN-te; accident a-ci-DEN-te; different di-fe-REN-te;
        important im-por-TAN-te; intelligent in-te-li-GEN-te; excellent ex-ce-LEN-te; elephant e-le-FAN-te; restaurant res-tau-RAN-te; instrument ins-tru-MEN-to; document do-cu-MEN-to; moment mo-MEN-to;
        apartment a-par-ta-MEN-to; telephone te-le-FO-ne; microphone mi-cro-FO-ne; democracy de-mo-cra-CI-a; comedy co-MÉ-dia; tragedy tra-GÉ-dia; melody me-lo-DI-a; fantasy fan-ta-SI-a; academy a-ca-de-MI-a;
        university u-ni-ver-si-DA-de; opportunity o-por-tu-ni-DA-de; identity i-den-ti-DA-de; quality qua-li-DA-de; activity a-ti-vi-DA-de; electricity e-le-tri-ci-DA-de; popular po-pu-LAR; regular re-gu-LAR;
        similar si-mi-LAR; particular par-ti-cu-LAR; comfortable con-for-TÁ-vel; possible pos-SÍ-vel; impossible im-pos-SÍ-vel; terrible ter-RÍ-vel; horrible hor-RÍ-vel; television te-le-vi-SÃO; chocolate cho-co-LA-te;
        problem pro-BLE-ma; american a-me-ri-CA-no; canada ca-na-DÁ; europe eu-RO-pa; difficult di-FÍ-cil;
        hotel ho-TEL; banana ba-NA-na; music MÚ-si-ca; piano pi-A-no; radio RÁ-dio; video VÍ-de-o; camera CÂ-me-ra; taxi TÁ-xi; tomato to-MA-te; fantastic fan-TÁS-ti-co; romantic ro-MÂN-ti-co; brazil bra-SIL; africa Á-fri-ca
    """.split(';').map { it.trim().split(' ') }.associate { (english, portuguese) ->
        val cuts = portuguese.split('-')
        english to Cognate(cuts.joinToString(""), cuts.indexOfFirst { it == it.uppercase() })
    }

    val all: Set<String> get() = list.keys

    fun of(word: String): Cognate? = list[word.lowercase()]
}

/**
 * Words in which listeners heard Brazilians put the force somewhere else, from the studies in docs/android-next/pos-0.5/erros-de-brasileiros.md. Nearly
 * everybody says "calcuLAtor" and "refrigeRAtor", also after six years of lessons. A word that moves with its meaning is not here: "contract" has its own tip.
 */
object StressTraps {
    val heard: Set<String> = (
        "elevator calculator refrigerator organizer organizers supervisor architecture relatively fascinating communicative definitely difficulty sophisticated personally " +
            "fortunately unfortunately investigator naturally contributor contributors politics committee mature biographer autonomous paralysis kangaroo imperfect inclusive respectful " +
            "epilepsy implement microphone circumstances spiritual graduate sometimes effort efforts interview museum museums existence university interesting vegetable vegetables " +
            "terrific hamburger agriculture comfortable period thirteen fourteen police employee engineer chinese japanese portuguese native brazil doctor important interest " +
            "government percentage control success exam talent pineapple nevertheless"
        ).split(' ').toSet()
}

package app.lingo.core.learning

import app.lingo.core.speech.Phone
import app.lingo.core.speech.Phone.*
import app.lingo.core.speech.Sound

enum class SkillArea(val title: String) { SOUNDS("Sons"), MELODY("Ritmo e melodia"), GRAMMAR("Gramática") }

/** Where in a word a difficulty lives. "Song" trains the NG at the end; "mathematics" has an M and an N and trains neither. */
enum class Spot {
    ANYWHERE, STRESSED, LAST,

    /** Closing a syllable, as in "help" and "school". */
    CLOSING, BEFORE_VOWEL,

    /** Before "ee" and "i", where Portuguese turns T into TCH. */
    BEFORE_I, FIRST,

    /** S and a consonant at the start, or a stop at the end: where a support vowel slips in. */
    BARE,

    /** S before M, N or L at the start, where Portuguese lends it a voice. */
    HUMMING,
    ED,
}

/**
 * Something the learner can get better at. Texts are in Portuguese and written for the habits
 * Portuguese leaves in our English; [english] is how the language model is told about it.
 */
class Skill(
    val id: String,
    val area: SkillArea,
    val title: String,
    /** One line: what goes wrong. */
    val problem: String,
    /** What to do about it. */
    val howTo: String,
    val examples: List<String>,
    val level: Int,
    val english: String,
    /** Sounds this skill trains; the first one is the target. */
    val phones: List<Phone> = emptyList(),
    /** Minimal-pair contrast in assets/minimal_pairs.tsv. */
    val contrast: String? = null,
    /** Tag in the sentence bank (see tools/content/build_sentences.py). */
    val tag: String? = null,
    /**
     * How much it hurts understanding, 0.5..1.5: by what listeners made of Brazilians in the studies, and by how often it makes another word
     * (docs/android-next/pos-0.5/erros-de-brasileiros.md). An R that sounds like an H costs the word; a TH that sounds like a T hardly ever does.
     */
    val impact: Double = 1.0,
    val spot: Spot = Spot.ANYWHERE,
) {
    /** Everybody understands it anyway: worth training for whoever wants to, and no reason to stop anybody. */
    val isAccent: Boolean get() = area == SkillArea.SOUNDS && impact <= 0.7

    /** The sounds of a word that train this skill, by position; empty when the word is no use for it. */
    fun places(word: String, sounds: List<Sound>): List<Int> = sounds.indices.filter { i ->
        val s = sounds[i]
        val next = sounds.getOrNull(i + 1)?.phone
        s.phone in phones && when (spot) {
            Spot.ANYWHERE -> true
            Spot.STRESSED -> s.stress > 0
            Spot.LAST -> next == null
            Spot.CLOSING -> next?.isVowel != true
            Spot.BEFORE_VOWEL -> next?.isVowel == true
            Spot.BEFORE_I -> next == IY || next == IH
            Spot.FIRST -> i == 0
            Spot.BARE -> if (s.phone == S) i == 0 && next?.isVowel == false else next == null
            Spot.HUMMING -> i == 0 && (next == M || next == N || next == L)
            Spot.ED -> next == null && isPast(word)
        }
    }

    companion object {
        private val notPast = setOf("hundred", "sacred", "hatred", "naked", "wicked", "kindred", "crooked", "rugged", "infrared", "aged", "beloved")
        private val pastInEed = setOf("agreed", "disagreed", "freed", "guaranteed", "refereed")

        /** Whether the -ED at the end of a word is the one of the past: "speed", "indeed" and "hundred" only look like it. */
        fun isPast(word: String): Boolean = word.lowercase().let { w -> w.length > 4 && w.endsWith("ed") && w !in notPast && (!w.endsWith("eed") || w in pastInEed) }
    }
}

object Skills {
    private fun sound(
        id: String, title: String, problem: String, howTo: String, examples: String, phones: List<Phone>, contrast: String? = null, impact: Double = 1.0, level: Int = 1, spot: Spot = if (phones.all { it.isVowel }) Spot.STRESSED else Spot.ANYWHERE,
    ) = Skill("snd.$id", SkillArea.SOUNDS, title, problem, howTo, examples.split(' '), level, "words with the sound in \"${examples.substringBefore(' ')}\"", phones, contrast, null, impact, spot)

    private fun melody(id: String, title: String, problem: String, howTo: String, english: String, impact: Double = 1.0, level: Int = 2) =
        Skill("mel.$id", SkillArea.MELODY, title, problem, howTo, emptyList(), level, english, impact = impact)

    private fun grammar(id: String, title: String, problem: String, howTo: String, examples: List<String>, english: String, level: Int, tag: String? = null, impact: Double = 1.0) =
        Skill("grm.$id", SkillArea.GRAMMAR, title, problem, howTo, examples, level, english, tag = tag, impact = impact)

    val sounds = listOf(
        sound("th", "O TH de “think”", "Vira S, F ou T: “think” soa como “sink”.",
            "Encoste a ponta da língua nos dentes de cima, deixando aparecer um pouquinho, e sopre. Sem voz: é só ar.", "think three thanks bath month", listOf(TH), "TH_S", 0.7),
        sound("dh", "O TH de “this”", "Vira D ou Z: “they” soa como “day”.",
            "Mesma posição do TH de “think”, mas ligue a voz. Você deve sentir a língua vibrar.", "this they mother weather other", listOf(DH), "DH_D", 0.5),
        sound("ih_iy", "“Ship” ou “sheep”", "O português só tem um “i”, então os dois saem iguais.",
            "Em “sheep” sorria e segure o som. Em “ship” relaxe a boca: é curto, quase um “ê” preguiçoso.", "ship sheep live leave sit seat", listOf(IH, IY), "IH_IY", 1.3),
        sound("ae", "O A de “cat”", "Vira “é”: “bad” soa como “bed”.",
            "Abra bem a boca, como se fosse dizer “á”, e tente dizer “é” ao mesmo tempo.", "cat bad man happy apple", listOf(AE, EH), "AE_EH", 1.1),
        sound("uh", "O U de “cup”", "Vira “a” ou “ó” conforme a escrita.",
            "Boca quase fechada e relaxada, som curto lá do meio, como quem leva um soquinho na barriga: “ã” sem nariz.", "cup love money but brother", listOf(AH), "AH_AA", 1.0),
        sound("oo", "“Full” ou “fool”", "Os dois “u” saem iguais.",
            "Em “fool” faça bico e segure. Em “full” relaxe os lábios: é curto.", "book good full food school", listOf(UH, UW), "UH_UW", 0.8),
        sound("r", "O R de “red”", "Sai como o R de “rato”: “red” soa como “head”.",
            "A língua se enrola para trás sem tocar em nada e os lábios avançam um pouco. É parecido com o R caipira de “porta”.", "red right really around very", listOf(R), "R_HH", 1.5, spot = Spot.BEFORE_VOWEL),
        sound("h", "O H de “house”", "Some, ou vira um R forte demais.",
            "É só um sopro leve, como quem embaça um espelho.", "house happy help who behind", listOf(HH), "R_HH", 1.2),
        sound("final_l", "O L no fim da palavra", "Vira “u”: “school” soa como “scoou”.",
            "Termine com a ponta da língua encostada atrás dos dentes de cima e só solte depois.", "school people feel all help", listOf(L), "L_R", 0.8, spot = Spot.CLOSING),
        sound("nasal_end", "M, N e NG no fim", "O português fecha pelo nariz sem encostar nada: “some”, “son” e “song” ficam iguais.",
            "M: feche os lábios. N: língua atrás dos dentes. NG: fundo da língua no céu da boca, sem soltar um G.", "some son song him thing", listOf(M, N, NG), "M_N", 0.9, spot = Spot.LAST),
        sound("ti", "O T de “tea”", "Vira TCH: “tea” soa como “tchi”.",
            "Bata a ponta da língua atrás dos dentes e solte o ar de uma vez, sem chiar.", "tea ticket team city routine", listOf(T), "T_CH", 1.0, spot = Spot.BEFORE_I),
        sound("di", "O D de “dinner”", "Vira DJ: “dinner” soa como “djiner”.",
            "Mesma batida do T, com voz e sem chiado.", "dinner different deep video medium", listOf(D), "D_JH", 1.0, spot = Spot.BEFORE_I),
        sound("extra_vowel", "Sem “i” de apoio", "Entra um “i” que não existe: “eschool”, “bigui”, “facebooki”.",
            "Comece “school” direto no SSS. No fim, segure a consoante e pare: a boca fica na posição, sem vogal depois.", "school stop big job Facebook", listOf(S, G, K, B, T, D, P), null, 1.3, spot = Spot.BARE),
        sound("final_cons", "Consoantes do fim", "A última consoante some: “cold” soa como “cou”.",
            "Exagere o final por alguns dias. Em inglês, é ali que mora o sentido: “bee”, “beat”, “bead”, “beach”.", "cold want left asked first", listOf(T, D, K, P, V, B), "T_D", 1.4, spot = Spot.LAST),
        sound("er", "O ER de “work”", "Vira “ó” ou “é” + R: “work” soa como “uórk”.",
            "Um som só: língua recolhida, sem tocar em nada, e dentes quase fechados. A vogal já é o R.", "work girl first learn world", listOf(ER), "ER_AO", 1.1),
        sound("z", "O Z do fim", "Vira S: “eyes” soa como “ice”.",
            "Ligue a voz até o final e deixe a vogal antes dele mais comprida.", "eyes is was dogs because", listOf(Z), "S_Z", 0.5, spot = Spot.LAST),
        sound("snow", "O S de “snow”", "Ganha voz antes de M, N e L: “snow” soa como “znow”.",
            "Faça um S comprido, só ar, como um pneu furando: “sssss”. A voz só entra no som seguinte: “sss-now”.", "snow small slow smile sleep", listOf(S), null, 0.6, spot = Spot.HUMMING),
        sound("ed", "O final -ED", "Ganha uma sílaba: “worked” soa como “uórkedi”.",
            "Só tem sílaba extra depois de T e D (“wanted”). No resto é um T ou D grudado: “workt”, “playd”.", "worked played stopped wanted lived", listOf(T, D), null, 0.8, 2, Spot.ED),
        sound("sh_ch", "“Wash” ou “watch”", "SH e CH se misturam.",
            "SH é um chiado contínuo: “shhh”. CH começa com um T: “tch”.", "ship chip wash watch cheap", listOf(SH, CH), "SH_CH", 1.0),
        sound("w", "O W de “would”", "Some antes de “u”: “woman” soa como “úman”.",
            "Faça um bico bem fechado antes e abra depressa.", "would woman wood quick we", listOf(W), null, 0.7),
        sound("y", "O Y de “yes”", "Vira DJ: “yes” soa como “djés”.",
            "É um “i” rápido que desliza para a vogal, sem encostar a língua.", "yes you year yellow young", listOf(Y, JH), "Y_JH", 0.7, spot = Spot.FIRST),
        sound("glide", "Vogais que deslizam", "“Go” e “day” saem parados: “gô”, “dê”.",
            "Mexa a boca durante a vogal: “gôu”, “dêi”. O movimento faz parte do som.", "go day home late show", listOf(OW, EY, AY, AW, OY), "EH_EY", 1.0),
        sound("vf", "V, B, F e outros sons de lábio", "Sons parecidos se trocam quando a fala acelera.",
            "V e F: dentes no lábio de baixo. B e P: os dois lábios. V e B têm voz; F e P, só ar.", "very best life have people", listOf(V, B, F, P), "V_B", 0.8),
        sound("sk", "S, K e G", "O som sai fraco ou trocado.",
            "S é ar contínuo, sem voz. K e G são uma batida no fundo da boca; G tem voz.", "class back good cat six", listOf(S, K, G), "K_G", 0.8),
        sound("aa", "O O de “hot”", "Vira “ó” fechado.",
            "Abra bem a boca, queixo para baixo, quase um “á” com som de “ó”.", "hot job stop want coffee", listOf(AA), "AO_OW", 0.9),
        sound("eh", "O E de “bed”", "Sai fechado, como “ê”.",
            "É o nosso “é” de “pé”, curto.", "bed friend ten said better", listOf(EH), "AE_EH", 0.9),
    )

    /** Not one sound but what the letters say of many, see [app.lingo.core.speech.SpellingTraps]. It is heard only where the lab has measured it, see [app.lingo.core.speech.Misreadings]. */
    val letters = Skill(
        "snd.letters", SkillArea.SOUNDS, "O que a escrita esconde", "“Walk” sai com L, “author” com “au” e “basic” com Z.", "Primeiro ouça, depois olhe. Em inglês a letra engana: confie no ouvido.",
        "walk author basic country private".split(' '), 1, "words that are not said as they are written, such as walk, author, country and private", impact = 1.4,
    )

    val melodies = listOf(
        melody("stress", "Sílaba forte", "A força cai na sílaba errada: “hoTEL” vira “HOtel”.", "A sílaba forte é mais alta, mais longa e mais aguda. As outras quase somem.", "longer words", 1.5),
        melody("question", "Melodia da pergunta", "Perguntas de sim ou não saem retas.", "Suba a voz no fim de “Are you coming?”. Já em “Where are you going?” a voz desce.", "yes-or-no questions", 1.0, 1),
        melody("statement", "Final que desce", "A frase termina no ar, como se faltasse algo.", "Deixe a voz cair na última palavra importante. É o ponto final falado.", "clear statements", 0.7),
        melody("expressive", "Voz com vida", "A voz fica reta e soa desinteressada.", "Escolha uma palavra por frase para brilhar: mais alta e mais comprida. O resto, mais rápido.", "stories with emotion", 1.0),
        melody("slow", "Mais solto", "Muito devagar, palavra por palavra.", "Fale em blocos: “I'd like to / book a table / for two”. Cada bloco sai de uma vez.", "longer answers without stopping", 1.0),
        melody("link", "Ligar as palavras", "Cada palavra sai sozinha, como numa lista de compras.", "Deixe o fim de uma palavra entrar na outra: “pick it up” é uma palavra só, “pi-ki-tup”.", "saying words in one breath", 1.3, 1),
        melody("fast", "Mais calma", "Rápido demais: os sons se atropelam.", "Pare nas vírgulas e estique as palavras importantes.", "calm explanations", 0.8),
        melody("pauses", "Menos travadas", "Pausas longas no meio da frase.", "Pausa boa é entre ideias. Para ganhar tempo, use “well”, “let me think” ou “you know”.", "answers with several parts", 1.1),
    )

    val grammars = listOf(
        grammar("subject", "Frase precisa de sujeito", "“Is raining” sem o “it”.", "Em inglês o verbo nunca começa a frase sozinho. Sem ninguém fazendo a ação, use “it”.",
            listOf("It's raining.", "It's important."), "sentences that start with it, like the weather or opinions", 1),
        grammar("there_is", "“Tem” é THERE IS", "“Have a problem” no lugar de “there is a problem”.", "“Ter” de existir é “there is” (um) ou “there are” (vários). “Have” é só para posse.",
            listOf("There is a park near my house.", "There are two people outside."), "there is and there are", 1, "there_is", 1.1),
        grammar("be_have", "Idade, fome e frio com BE", "“I have 30 years” no lugar de “I am 30”.", "Idade, fome, sede, frio, medo e razão usam “to be”: I am hungry, I am right.",
            listOf("I'm thirty years old.", "I'm hungry."), "ages and feelings with the verb to be", 1),
        grammar("sva", "O verbo segue a pessoa", "“She work”, “they is”.", "No presente, he, she e it pedem S: she works. Com “does” o S sai: she doesn't work. E o to be muda sempre: I am, he is, they are.",
            listOf("She works here.", "They are funny."), "daily habits of other people (he, she)", 1, "third_person", 1.1),
        grammar("question", "Perguntas com DO e DID", "“You like it?”, “Where you live?”.", "Pergunta pede um ajudante antes da pessoa: do, does, did. O verbo principal volta ao normal.",
            listOf("Where do you live?", "Did you see it?"), "asking questions with do, does and did", 2, "question_do", 1.2),
        grammar("negative", "Negar com DON'T", "“I no have”, “I don't know nothing”.", "Negue com don't, doesn't ou didn't, e uma negação só por frase.",
            listOf("I don't have time.", "I don't know anything."), "negative sentences", 1, "negative", 1.1),
        grammar("past", "Passado", "“Yesterday I go”.", "O que já acabou vai para o passado: go → went, buy → bought, work → worked.",
            listOf("I went home early.", "We bought a car."), "things that happened yesterday or last week", 2, "past_simple", 1.2),
        grammar("perfect", "HAVE + particípio", "“I work here since 2010”.", "Começou antes e continua agora? Use have/has + particípio: I have worked here since 2010.",
            listOf("I've lived here for five years.", "Have you ever been to London?"), "experiences and things that started in the past and continue", 3, "present_perfect"),
        grammar("since_for", "SINCE ou FOR", "“Since three years”.", "FOR conta tempo (for three years). SINCE marca o começo (since 2020).",
            listOf("for three years", "since Monday"), "how long something has lasted", 3, "present_perfect", 0.8),
        grammar("article", "A, AN e THE", "Falta ou sobra artigo.", "Profissão e coisa contável no singular pedem a/an: I'm an engineer. Falando em geral, sem “the”: I love music.",
            listOf("She is a teacher.", "I love music."), "jobs and objects", 2, "article"),
        grammar("prep", "Preposições", "“Depend of”, “arrive in the airport”.", "Aprenda verbo e preposição juntos, como uma palavra só: depend on, listen to, wait for, good at.",
            listOf("It depends on you.", "I listen to music."), "verbs with prepositions such as depend on, wait for, listen to", 2, "prep_verb"),
        grammar("prep_time", "IN, ON e AT", "Confunde lugar e hora.", "Do maior para o menor: IN (mês, cidade), ON (dia, rua), AT (hora, ponto exato).",
            listOf("in March, on Monday, at nine", "at home, on the table, in the box"), "dates, times and places", 2, "prep_place"),
        grammar("order", "Ordem das palavras", "“I like very much this”, “a car red”.", "Adjetivo vem antes: a red car. E nada entre o verbo e o que ele pega: I like this very much.",
            listOf("I like it very much.", "a big house"), "descriptions of things and people", 2),
        grammar("embedded", "Pergunta dentro da frase", "“Do you know where is it?”.", "Dentro de outra frase, a ordem volta ao normal: Do you know where it is?",
            listOf("I don't know where it is."), "polite indirect questions", 3, "relative", 0.8),
        grammar("plural", "Plural", "“Two brother”, “childs”.", "Mais de um pede S, com exceções famosas: children, people, men, women, feet.",
            listOf("two brothers", "three children"), "numbers of people and things", 1),
        grammar("countable", "O que não se conta", "“Informations”, “an advice”.", "Information, advice, homework, furniture e luggage não têm plural nem “a”. Use some ou a piece of.",
            listOf("some information", "a piece of advice"), "advice, information and homework", 2, null, 0.9),
        grammar("much_many", "MUCH ou MANY", "“How much people”.", "MANY para o que se conta, MUCH para o que não se conta. Na dúvida, “a lot of” serve para os dois.",
            listOf("many people", "much time"), "quantities", 2, null, 0.8),
        grammar("verb_to", "TO ou -ING depois do verbo", "“I enjoy to cook”, “I want learn”.", "Want, need, decide + to. Enjoy, stop, finish, avoid + -ing.",
            listOf("I want to learn.", "I enjoy cooking."), "likes, plans and decisions", 2, "gerund_inf"),
        grammar("modal", "CAN, MUST, SHOULD", "“I must to go”, “he cans”.", "Depois deles o verbo vem puro: sem “to”, sem S.",
            listOf("I must go.", "She can swim."), "abilities, advice and obligations", 2, "modal"),
        grammar("want_you", "“Quero que você…”", "“I want that you help”.", "É want + pessoa + to: I want you to help me. E make/let sem “to”: he made me laugh.",
            listOf("I want you to help me."), "asking other people to do things", 3, null, 0.9),
        grammar("say_tell", "SAY, TELL e EXPLAIN", "“He said me”, “explain me”.", "Tell pede a pessoa: tell me. Say e explain não: say it to me, explain it to me.",
            listOf("She told me the truth.", "Can you explain it to me?"), "reporting what somebody said", 3, null, 0.8),
        grammar("make_do", "MAKE ou DO", "“Do a mistake”, “make homework”.", "MAKE cria algo: a mistake, a cake, a decision. DO executa: homework, exercise, a favour.",
            listOf("I made a mistake.", "I did my homework."), "tasks and mistakes", 2, null, 0.8),
        grammar("compare", "Comparar", "“More big”, “the most easy”.", "Palavra curta ganha -er/-est: bigger, easiest. Comprida usa more/most. Nunca os dois.",
            listOf("bigger than", "the easiest"), "comparing two things", 2, "comparative", 0.9),
        grammar("pronoun", "Pronomes", "“Me and him went”, “of him”.", "Quem faz: I, he, she, they. Quem recebe: me, him, her, them. Dono: my, his, her, their.",
            listOf("My friend and I went.", "I like his car."), "friends and family", 1, null, 0.9),
        grammar("possessive", "O dono vem antes", "“The car of my father”.", "Pessoa + 's + coisa: my father's car.",
            listOf("my father's car", "Ana's house"), "things that belong to people", 1, null, 0.7),
        grammar("ing_now", "Acontecendo agora", "“I studying”, “I am knowing”.", "Precisa de am/is/are + -ing. Verbos de estado (know, want, like) não usam -ing.",
            listOf("I'm studying now.", "I know the answer."), "what is happening right now", 1),
        grammar("future", "Futuro", "“I will to go”, “I going to”.", "Will + verbo puro, ou am/is/are going to + verbo.",
            listOf("I'll call you.", "I'm going to travel."), "plans for tomorrow and next year", 2, "future", 0.9),
        grammar("conditional", "Frases com IF", "“If I would have”.", "Hipótese: if + passado, would + verbo: If I had time, I would go. Real: if + presente, will.",
            listOf("If I had money, I would travel."), "imaginary situations with if", 4, "conditional", 0.8),
        grammar("adverb", "GOOD ou WELL", "“She speaks good”.", "Descreve a ação? Use advérbio: speaks well, drives carefully. Cuidado: hard continua hard.",
            listOf("She speaks well.", "He drives carefully."), "how people do things", 2, null, 0.7),
        grammar("ed_ing", "BORED ou BORING", "“I am boring”.", "-ED é o que você sente. -ING é o que causa: the film is boring, so I am bored.",
            listOf("I'm bored.", "The film is interesting."), "feelings and what causes them", 2, null, 0.8),
        grammar("word_choice", "Palavra certa", "Tradução ao pé da letra.", "Algumas combinações são fixas: miss the bus, have a party, take a photo, lend me.",
            listOf("I missed the bus.", "We had a party."), "everyday collocations", 2),
        grammar("other", "Jeito natural", "Dá para entender, mas um nativo diria de outra forma.", "Compare as duas frases e repita a natural em voz alta três vezes.",
            emptyList(), "natural everyday sentences", 2, null, 0.6),
    )

    val all: List<Skill> = sounds + letters + melodies + grammars
    private val byId = all.associateBy { it.id }

    operator fun get(id: String): Skill? = byId[id]

    /** Which skill trains a sound when nothing more specific is known. */
    val forPhone: Map<Phone, Skill> = Phone.entries.associateWith { p ->
        when (p) {
            TH -> "th"; DH -> "dh"; IH, IY -> "ih_iy"; AE -> "ae"; AH -> "uh"; UH, UW -> "oo"; R -> "r"; HH -> "h"; L -> "final_l"; M, N, NG -> "nasal_end"
            T -> "ti"; D -> "di"; ER -> "er"; Z -> "z"; SH, CH -> "sh_ch"; W -> "w"; Y, JH -> "y"; OW, EY, AY, AW, OY -> "glide"; V, B, F, P -> "vf"
            S, K, G -> "sk"; AA -> "aa"; EH -> "eh"
        }.let { byId.getValue("snd.$it") }
    }
}

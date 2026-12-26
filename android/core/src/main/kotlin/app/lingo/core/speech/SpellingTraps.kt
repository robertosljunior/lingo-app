package app.lingo.core.speech

/**
 * Letters that mislead whoever learned to read in Portuguese, where every letter says one thing. After the strong syllable nothing costs listeners more
 * words of Brazilians: 46 of 52 readings of "walked" and "talked" had their L, "author" began with the "au" of "autor" in 15 of 17, and "basic" had a Z in 15 of 16
 * (docs/android-next/pos-0.5/erros-de-brasileiros.md). The lessons tell what to look out for; whether it was heard is for [Misreadings].
 */
object SpellingTraps {
    /**
     * @param rule what a lesson says about it, @param tip the same about one word; both in Portuguese
     * @param measured of 100 times a Brazilian met it, how often it was read the Portuguese way; null when nobody counted
     * @param words from the sentences of the app, each checked against the dictionary by a test
     */
    class Trap(val id: String, val rule: String, private val tip: String, val measured: Int?, words: String) {
        val words: Set<String> = words.split(' ').toSet()

        /** @param word as it is written; "100" has no letters, and gets them from whoever asks */
        fun tip(word: String): String = tip.replace("*", "“$word”")
    }

    val all: List<Trap> = listOf(
        Trap(
            "l", "O L de “walk”, “talk”, “half” e “should” está só no papel. Fale como se ele não existisse.", "O L de * não se fala.", 88,
            "walk walked walking walks talk talked talking talks talkative half halfway halves calf salmon chalk folks sidewalk sidewalks behalf should would could couldn't shouldn't wouldn't",
        ),
        Trap("b", "O B de “climb”, “thumb” e “doubt” está só no papel. Em “climb” a boca fecha no M e para.", "O B de * não se fala.", 81, "climb climbed climbing doubt doubts doubted comb combed numb limbs debt subtle lamb crumbs thumbs plumber plumbing tomb"),
        Trap(
            "au", "AU em inglês quase nunca é “au”. Em “author”, “sauce” e “daughter” é um som só, parecido com “ó”.", "O AU de * é um som só, parecido com “ó”.", 43,
            "caught daughter daughters taught fault faults cause caused causes causing audience autumn laundry sauce faucet august automobile autograph author authors launch launching exhausted exhausting paused haunted cautious precautions auction saucepan applauded",
        ),
        Trap(
            "ou", "Em “country”, “cousin” e “touch” o OU não é “au” nem “ou”: é o som curto de “cup”.", "O OU de * soa como o U de “cup”.", 21,
            "country countries countryside young younger youngest trouble touch touched touching touches double doubles couple tough rough enough cousin cousins",
        ),
        Trap(
            "o", "O primeiro O de “money”, “month” e “love” não é “ó” nem “ô”: é o som curto de “cup”.", "O primeiro O de * soa como o U de “cup”.", null,
            "money monkey monkeys month months front mother mothers brother brothers other others love loved loves loving lovely come comes some done none nothing son sons monday honey oven cover covered covers covering dozen onions company companies london " +
                "stomach sponge shovel gloves wonder wondered wondering color colors comfortable government",
        ),
        Trap(
            "u", "O U de “public”, “study” e “lunch” não é “u”: é curto, com a boca quase parada.", "O U forte de * não é “u”: é o som curto de “cup”.", 34,
            "public study studying studied lunch much such must under hungry truck trucks suddenly number numbers trust results result funny uncle butter sunday lucky stuck luck jump jumped jumping club husband hundred hundreds production instructions discussion " +
                "culture discuss discussing punished published subway judge sunny dust rush hugged brush brushed supper suffer suffered interrupt frustrated frustrating struggled adjust punish trumpet pumpkins sunglasses sunset",
        ),
        Trap(
            "ate", "Em “private”, “climate” e “chocolate” o final -ATE é curtinho, sem força nenhuma. Nada de “êit”.", "O -ATE de * é curtinho, sem força nenhuma.", 97,
            "private climate chocolate immediate immediately fortunate fortunately unfortunate unfortunately accurate inaccurate delicate considerate affectionate appropriate inappropriate approximately separately pirate",
        ),
        Trap(
            "age", "Em “village”, “message” e “image” o final -AGE é curtinho, quase “idj”. Nada de “êidj”.", "O -AGE de * é curtinho, quase “idj”.", null,
            "village villages message messages language languages package packages garbage average damage advantage advantages cabbage image luggage baggage courage encourage passage manage manages marriage sausage cottage beverage orphanage disadvantage",
        ),
        Trap(
            "ous", "O final -OUS de “famous”, “nervous” e “dangerous” é curto e fraco. Não é “ôus”.", "O -OUS de * é curto e fraco, e não “ôus”.", 93,
            "dangerous delicious famous jealous nervous serious curious various obvious anxious hilarious ridiculous precious poisonous religious enormous suspicious generous gorgeous conscious superstitious mysterious adventurous furious unconscious contagious fabulous nutritious numerous " +
                "ambitious tremendous marvelous spacious vigorous",
        ),
        Trap(
            "s", "Em português o S entre vogais vira Z. Em “basic”, “case” e “disagree” ele continua S.", "O S de * é S mesmo, e não Z.", 61,
            "basic basics basis basement based baseball case house mouse blouse promise promised purpose purchase suitcase briefcase staircase chased disappointed disappointing disappoint disappeared disagree disagreed increase increased increasing decrease decreasing release released research " +
                "precise paradise crisis comparison philosophy dinosaur curiosity generosity greasy analysis disadvantage misunderstand loosened erased",
        ),
        Trap(
            "tion", "O final -TION sai de uma vez, quase “shân”: “station”, “vacation”, “attention”. Não há T nem “i”.", "O -TION de * sai de uma vez, quase “shân”.", 57,
            "station situation vacation vacations attention information competition solution population conversation explanation translation invitation condition instructions investigation pollution option options promotion reservation reservations imagination connection collection inspiration medication " +
                "observation infection exception position election nation operation direction directions prescription education association motion organization reputation invention generation description donations application consideration registration traditions immigration " +
                "contribution communication action production pronunciation congratulations construction selection potion calculation friction imitation",
        ),
        Trap(
            "ea", "O EA de “bread”, “head” e “weather” soa como “é”, e não como “i”.", "O EA de * soa como “é”.", 29,
            "bread breakfast head headed headache headphones ready already heavy heavier health healthy healthier weather sweater sweaty breath spread meant instead ahead leather threatened deaf measure measured pleasure treasure treasures pleasant unpleasant meadow feather feathers wealth wealthy dealt thread deadline",
        ),
        Trap("gu", "O U de “guitar”, “guess” e “build” está só no papel.", "O U de * não se fala.", 46, "guitar guitars guess guessed guest guests guard guards guardian guarding guide guiding guilty guarantee build building buildings builder built"),
        Trap("ui", "O UI de “juice”, “fruit” e “suit” é um som só: um “u” comprido.", "O UI de * é um som só: um “u” comprido.", 55, "juice juicy fruit fruits suit suits"),
        Trap("k", "O K antes de N está só no papel: “knife”, “knee” e “know” começam no N.", "* começa no N: o K do começo não se fala.", null, "know knows knew known knowing knife knives knee knees knock knocks knocked knocking knot knuckles knit knitted knitting"),
        Trap("w", "O W de “write”, “wrong” e “answer” está só no papel.", "O W de * não se fala.", null, "write writes writing wrote written writer writers wrong wrap wrapped wrapping wrinkles wrench answer answers answered answering sword"),
        Trap("t", "O T de “listen”, “castle” e “whistle” está só no papel.", "O T de * não se fala.", null, "listen listens listening listener castle whistle whistling fasten wrestler soften"),
        Trap("g", "O G de “sign”, “foreign” e “design” está só no papel.", "O G de * não se fala.", null, "sign signed foreign foreigner design designs designing resign assigned assignment assignments champagne"),
        Trap("h", "O H de “hour” e “honest” está só no papel.", "O H de * não se fala.", null, "hour hours honest honestly honesty honor honored ghost ghosts"),
        Trap("s mudo", "O S de “island” e “aisle” está só no papel.", "O S de * não se fala.", null, "island aisle"),
        Trap("p", "O P de “receipt” e “psychologist” está só no papel.", "O P de * não se fala.", null, "receipt psychologist psychiatrist psychic pneumonia"),
        Trap("ei", "O EI de “receive” e “ceiling” soa como um “i” comprido.", "O EI de * soa como um “i” comprido.", 30, "receive received receives ceiling seize deceived"),
    )

    private val byWord: Map<String, Trap> by lazy { all.asReversed().flatMap { t -> t.words.map { it to t } }.toMap() }

    operator fun get(id: String): Trap? = all.firstOrNull { it.id == id }

    /** What the letters of this word hide, null when nothing that is known to mislead. */
    fun of(word: String): Trap? = byWord[word.lowercase().replace('’', '\'')]
}

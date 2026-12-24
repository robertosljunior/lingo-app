package app.lingo.core.grammar

/** Just enough English verb morphology to tell a tense mistake from an agreement mistake. */
object Verbs {
    private val irregular = """
        be was been;become became become;begin began begun;break broke broken;bring brought brought;build built built;buy bought bought;catch caught caught;
        choose chose chosen;come came come;cost cost cost;cut cut cut;do did done;draw drew drawn;drink drank drunk;drive drove driven;eat ate eaten;fall fell fallen;
        feed fed fed;feel felt felt;fight fought fought;find found found;fly flew flown;forget forgot forgotten;get got gotten;give gave given;go went gone;grow grew grown;
        have had had;hear heard heard;hide hid hidden;hit hit hit;hold held held;hurt hurt hurt;keep kept kept;know knew known;lead led led;learn learned learned;
        leave left left;lend lent lent;let let let;lose lost lost;make made made;mean meant meant;meet met met;pay paid paid;put put put;read read read;ride rode ridden;
        ring rang rung;rise rose risen;run ran run;say said said;see saw seen;sell sold sold;send sent sent;set set set;shine shone shone;show showed shown;shut shut shut;
        sing sang sung;sit sat sat;sleep slept slept;speak spoke spoken;spend spent spent;stand stood stood;steal stole stolen;swim swam swum;take took taken;
        teach taught taught;tell told told;think thought thought;throw threw thrown;understand understood understood;wake woke woken;wear wore worn;win won won;write wrote written
    """.trimIndent().replace("\n", "").split(';').map { it.trim().split(' ') }

    private val common = ("work live like play study want need help love look start stop talk walk watch open close call try use ask answer cook clean travel visit wait " +
        "listen stay move change enjoy finish happen believe agree plan decide hope miss arrive depend belong seem laugh smile dance rain snow learn turn follow create " +
        "remember explain prefer suggest worry carry marry hurry copy cry add allow answer appear argue arrange attack avoid bake bark bathe behave blow boil book boss breathe brush burn celebrate chat check " +
        "cheer clap climb collect complain cough count cross damage date deliver deserve destroy die discuss dislike divide drop earn email end escape examine expect fail fill fish fix fold gain grab greet " +
        "guess hang happen hate hug improve include invite iron join joke jog jump kick kill kiss knock land last lie lift lock manage march measure mention mix need notice obey offer order own pack paint park pass " +
        "phone pick plant point practice practise pray prepare press print promise protect provide pull push rent repair repeat reply rest return review rush save score scream search serve share shop shout sign ski " +
        "smell smoke solve sound spell spill stare study surf surprise taste text thank tie touch train translate trust type visit warn wash waste weigh whisper wish wonder yell").split(' ').toSet()

    private val byForm: Map<String, String> = HashMap<String, String>().apply {
        for ((b, p, q) in irregular) {
            put(b, b); put(p, b); put(q, b)
        }
        put("were", "be"); put("am", "be"); put("is", "be"); put("are", "be"); put("being", "be"); put("has", "have"); put("having", "have"); put("does", "do"); put("doing", "do"); put("goes", "go")
        put("got", "get"); put("eated", "eat"); put("teached", "teach"); put("buyed", "buy"); put("goed", "go"); put("maked", "make"); put("taked", "take"); put("speaked", "speak"); put("thinked", "think")
    }
    private val pasts = irregular.map { it[1] }.toSet() + setOf("were")
    private val participles = irregular.map { it[2] }.toSet()

    fun base(w: String): String {
        val x = w.lowercase()
        byForm[x]?.let { return it }
        fun known(s: String) = s in byForm || s in common
        val c = listOf(
            x, x.removeSuffix("s"), x.removeSuffix("es"), if (x.endsWith("ies")) x.dropLast(3) + "y" else x, x.removeSuffix("ed"), x.removeSuffix("d"),
            if (x.endsWith("ied")) x.dropLast(3) + "y" else x, x.removeSuffix("ing"), x.removeSuffix("ing") + "e",
        )
        c.firstOrNull { known(it) }?.let { return byForm[it] ?: it }
        if (x.endsWith("ing") && x.length > 5 && x[x.length - 4] == x[x.length - 5]) return byForm[x.dropLast(4)] ?: x.dropLast(4)
        if (x.endsWith("ed") && x.length > 4 && x[x.length - 3] == x[x.length - 4]) return x.dropLast(3)
        return x
    }

    /** "go" becomes "going", "make" becomes "making", "run" becomes "running". */
    fun ing(w: String): String {
        val x = w.lowercase()
        val doubled = setOf("get", "run", "swim", "sit", "put", "cut", "stop", "win", "shop", "plan", "chat", "jog", "drop", "begin", "forget", "let", "hit", "shut", "set", "hug", "clap", "grab", "ski")
        return when {
            x == "be" || x == "see" || x.endsWith("ee") -> x + "ing"
            x.endsWith("ie") -> x.dropLast(2) + "ying"
            x == "ski" -> "skiing"
            x in doubled -> x + x.last() + "ing"
            x.endsWith("e") -> x.dropLast(1) + "ing"
            else -> x + "ing"
        }
    }

    /** "go" becomes "gone"; null for words that are not in the list of irregular verbs. */
    fun participle(w: String): String? = irregular.firstOrNull { it[0] == w.lowercase() }?.get(2)

    fun isKnown(w: String): Boolean = base(w).let { it in common || it in byForm }
    fun isPast(w: String): Boolean = w.lowercase().let { it in pasts || (it.endsWith("ed") && it.length > 3) }
    fun isParticiple(w: String): Boolean = w.lowercase().let { it in participles || (it.endsWith("ed") && it.length > 3) }
    fun irregularPlural(w: String): Boolean = w.lowercase() in setOf("childs", "childrens", "womans", "mans", "peoples", "persons", "foots", "tooths", "mouses", "child", "woman", "man")
}

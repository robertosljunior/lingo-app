package app.lingo.core.scenario

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ln
import kotlin.random.Random

/** Where a scene happens, as far as the ears are concerned. Each one has a recipe in assets/places/places.json. */
enum class Place(val id: String, val title: String) {
    HOME("home", "em casa"), KITCHEN("kitchen", "na cozinha"), STREET("street", "na rua"), MARKET("market", "na feira"), OFFICE("office", "no escritório"), MEETING("meeting", "na sala de reunião"),
    SCHOOL("school", "na escola"), LIBRARY("library", "na biblioteca"), AIRPORT("airport", "no aeroporto"), PLANE("plane", "no avião"), STATION("station", "na estação"), CAR("car", "no carro"),
    RESTAURANT("restaurant", "no restaurante"), CAFE("cafe", "no café"), SUPERMARKET("supermarket", "no supermercado"), STORE("store", "na loja"), PARK("park", "no parque"), GYM("gym", "na academia"),
    BEACH("beach", "na praia"), WILD("wild", "na natureza"), CLINIC("clinic", "na clínica"), LOBBY("lobby", "no saguão"), PARTY("party", "na festa"), STADIUM("stadium", "no jogo"),
    SHIP("ship", "no navio"), SPACE("space", "no espaço"), NIGHT("night", "à noite"), GAME("game", "no jogo online"), QUIET("quiet", "num lugar quieto");

    companion object {
        fun byId(id: String): Place? = entries.firstOrNull { it.id == id }

        private val rules = listOf(
            "spaceship|space station" to SPACE, "pirate|\\bship\\b|\\bboat\\b" to SHIP, "flight|\\bplane\\b|aeroplane|cabin crew" to PLANE, "airport|passport|luggage|boarding" to AIRPORT,
            "train|station|platform|subway|underground" to STATION, "\\bcar\\b(?! rental)|road trip|taxi|\\bbus\\b" to CAR, "supermarket|grocery" to SUPERMARKET, "market|\\bfair\\b(?<!science fair)" to MARKET,
            "street party|birthday|\\bparty\\b|barbecue" to PARTY, "gym|training" to GYM, "beach|\\bsea\\b" to BEACH, "library|bookshop|book club" to LIBRARY,
            "school|classroom|science fair|teacher" to SCHOOL, "dinosaur|trail|jeep|national park|forest|camp|mountain" to WILD, "park" to PARK, "coffee|cafe|bakery" to CAFE,
            "kitchen(?!, with water)" to KITCHEN, "restaurant|diner|snack bar" to RESTAURANT, "big tv|stadium|match" to STADIUM, "shop|store|returns desk|toy|clothes" to STORE,
            "doctor|pharmacy|dentist|clinic|hospital" to CLINIC, "meeting|interview" to MEETING, "hotel|museum|bank|post office|front desk|hairdresser|lost and found|rental" to LOBBY, "office|desk call|service desk|manager" to OFFICE,
            "game night|online" to GAME, "rooftop|by the fire|top of a tall|at night" to NIGHT, "studio|radio|podcast|\\btv\\b|emergency" to QUIET, "street|city|town|square" to STREET,
        ).map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }

        /** Finds the sound of a place from its description in English. */
        fun of(place: String, domain: Domain? = null): Place = rules.firstOrNull { it.first.containsMatchIn(place) }?.second ?: when (domain) {
            Domain.WORK, Domain.SERVICES, Domain.TECH -> OFFICE
            Domain.SCHOOL -> SCHOOL
            Domain.FOOD -> RESTAURANT
            Domain.SHOPPING -> STORE
            Domain.NATURE -> WILD
            Domain.SPORTS -> STADIUM
            else -> HOME
        }
    }
}

/** How a place sounds: layers that never stop and things that happen now and then. */
@Serializable
class Recipe(val place: String, val layers: List<Layer>, val events: List<Happening> = emptyList()) {
    /** A long recording; [db] is added to its own loudness. */
    @Serializable
    class Layer(val sound: String, val db: Float = 0f)

    /** One of the takes of [sound], every [every] seconds on average. */
    @Serializable
    class Happening(val sound: String, val every: Float, val db: Float = 0f)
}

/** All recipes, and how many takes there are of each sound. */
@Serializable
class SoundBook(val takes: Map<String, Int>, val recipes: List<Recipe>) {
    private val byPlace: Map<String, Recipe> by lazy { recipes.associateBy { it.place } }

    operator fun get(p: Place): Recipe? = byPlace[p.id]

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): SoundBook = json.decodeFromString(serializer(), text)
    }
}

/**
 * Decides when things happen around the person: never on the beat, never two at once, and never the
 * same take twice in a row.
 */
class Bustle(private val book: SoundBook, private val recipe: Recipe, private val random: Random = Random.Default) {
    class Moment(val sound: String, val take: Int, val db: Float, /** -1 left .. 1 right. */ val side: Float)

    private val next = FloatArray(recipe.events.size) { wait(recipe.events[it].every) * (0.25f + 0.75f * random.nextFloat()) }
    private val last = HashMap<String, Int>()
    private var time = 0f
    private var quietUntil = 0f

    /** Real life has no rhythm: the wait is random, but never absurdly short or long. */
    private fun wait(every: Float): Float = (every * -ln(1 - random.nextFloat() * 0.95f)).coerceIn(every * 0.35f, every * 2.2f)

    /** Advances [seconds] and tells what starts now, if anything. */
    fun step(seconds: Float): Moment? {
        time += seconds
        if (time < quietUntil) return null
        val i = next.indices.filter { next[it] <= time }.minByOrNull { next[it] } ?: return null
        val e = recipe.events[i]
        next[i] = time + wait(e.every)
        quietUntil = time + 0.8f
        val n = book.takes[e.sound] ?: return null
        var take = random.nextInt(n)
        if (n > 1 && take == last[e.sound]) take = (take + 1) % n
        last[e.sound] = take
        return Moment(e.sound, take, e.db + random.nextFloat() * 5 - 3, random.nextFloat() * 1.6f - 0.8f)
    }
}

/** How loud the place is behind the voices. Harder listening for whoever is ready for it. */
enum class Noise(val title: String, /** Decibels between the voice and the place; null is silence. */ val below: Float?) {
    OFF("Silêncio", null), SOFT("Suave", 21f), REAL("Real", 14f), HARD("Desafio", 6f);

    companion object {
        /** What suits somebody who never touched the setting: life gets noisier as English gets better. */
        fun forLevel(level: Double, child: Boolean): Noise = if (level < 2.0 || child && level < 2.6) SOFT else REAL
    }
}

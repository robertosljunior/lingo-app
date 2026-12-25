package app.lingo.core.voice

/**
 * How a line is meant: a short closed list. It comes from what happens in the scene, never from the learner's voice or face,
 * and never from words inside a text. What a voice cannot show it says plainly, and that is always right.
 */
enum class Intent(val title: String) {
    PLAIN("neutro"),
    WELCOME("acolhimento"), CURIOUS("curiosidade"), SURPRISED("surpresa contida"), SUPPORT("apoio"), PLEASED("satisfação leve"), GLAD("alegria"), SERIOUS("discordância respeitosa"), CLEAR("explicação clara"), TELLING("narrativa"),
}

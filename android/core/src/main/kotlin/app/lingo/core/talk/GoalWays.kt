package app.lingo.core.talk

/**
 * Sentences that would reach a goal nobody wrote examples for: "Order a coffee" is done by "I'd like a coffee". Only the goals whose
 * words are the words of the answer are turned around; for "Explain the problem" there is nothing to say without guessing.
 */
object GoalWays {
    fun of(goal: String): List<String> {
        val g = goal.trim().trimEnd('.', '!', '?')
        price.find(g)?.let { return listOf("How much is it?", "What does it cost?") }
        for ((form, ways) in forms) form.matchEntire(g)?.let { m -> return ways.map { it.replace("{x}", m.groupValues.last().trim()) } }
        return emptyList()
    }

    private val price = Regex("^(ask|find out|check)\\b.*\\b(price|prices|cost|costs|how much (it|they|this|that|everything) (is|are|costs?))$", RegexOption.IGNORE_CASE)
    private val forms = listOf(
        "(ask|find out|check) (?:if|whether) (?:you|they) (?:can|could|may) (.+)" to listOf("Can I {x}?"),
        "(ask|find out|check) (?:if|whether) (.+)" to listOf("Is it true that {x}?"),
        "(ask|find out|check) ((?:where|when|what time|how long|how many|how|what|which|who|why)\\b.+)" to listOf("{x}?"),
        "(order|ask for|request|buy|get|choose|pick|reserve|book) (.+)" to listOf("I'd like {x}, please.", "Can I have {x}?"),
        "(ask|find out|talk|learn) about (.+)" to listOf("Can you tell me about {x}?", "What about {x}?"),
        "(suggest|propose|offer|recommend) (.+)" to listOf("How about {x}?", "What about {x}?"),
        "(confirm|check) (.+)" to listOf("So, {x}, right?"),
    ).map { (form, ways) -> Regex("^$form$", RegexOption.IGNORE_CASE) to ways }
}

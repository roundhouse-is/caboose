package app.caboose.ui

/** The first question: three ways in front, the rest under Other ways, with the decided order kept. */
object FirstRunChoices {
    const val OPENROUTER = "no"
    const val ROUNDHOUSE = "roundhouse"
    const val HOME = "home"
    const val CHATGPT = "chatgpt"
    const val PLAN = "plan"
    const val EXAMPLE = "example"
    const val ADDRESS = "address"
    const val OTHER = "Other ways"

    data class Choice(val id: String, val title: String, val line: String, val tag: String = "")

    val main = listOf(
        Choice(OPENROUTER, "No, or I am not sure", "Use OpenRouter. You pay for what you use."),
        Choice(ROUNDHOUSE, "Yes, Roundhouse", "On your own computers.", tag = "Recommended"),
        Choice(HOME, "Yes, on my computer", "With Lemonade, Ollama or LM Studio."),
    )
    val other = listOf(
        Choice(CHATGPT, "Continue with ChatGPT", "Needs ChatGPT Plus or Pro, not the free plan."),
        Choice(PLAN, "I have an AI plan already", "Mammouth, OpenCode Go and others."),
        Choice(EXAMPLE, "See an example", "A short chat, without a server."),
        Choice(ADDRESS, "Type an address", "Any server that speaks the OpenAI format."),
    )
}

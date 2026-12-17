package app.caboose.data

import java.util.Locale

/**
 * The one language that Caboose writes in for the person, whatever language a mail or paper is in. The setting holds a language code,
 * empty for the phone's own. Its English name goes into the prompts, at their end, so a prompt stays the same bytes until the person
 * changes it. The texts are those of the iPhone app, see person-language.json.
 */
object PersonLanguage {
    private const val LINE = "Write every word for the person in {name}, also when the mails, papers or facts are in another language. " +
        "Copy names, case numbers, addresses and quoted words as they are written."
    private const val CHAT = "The user's language is {name}. Write in {name}, also when mails, papers, sources or tool results are in another language, " +
        "unless the user writes to you in another language or asks for one. Copy names, case numbers, addresses and quoted words as they are written."

    /** The English name of the person's language: the setting, else the phone's first language, else English. */
    fun name(setting: String, phone: Locale = Locale.getDefault()): String =
        of(setting.trim().ifEmpty { phone.language }).ifEmpty { "English" }

    /** The English name of one language code, or empty when there is none. */
    fun of(code: String): String = code.substringBefore('-').substringBefore('_').takeIf { it.isNotBlank() }
        ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }.orEmpty().takeIf { it.isNotBlank() && !it.equals(code, true) } ?: ""

    fun name(s: Settings) = name(s.language)

    /** For a request without a chat that makes text for the person. */
    fun line(name: String) = LINE.replace("{name}", name)

    /** For the frozen system prompt of a chat, which Live and scheduled runs use too. The person's own words still win, see context-engine.md. */
    fun chat(name: String) = CHAT.replace("{name}", name)

    /** The languages to choose from, as codes: those of the phone first, then the others that the phone offers, by name. */
    fun choices(phone: List<Locale>, offered: List<String>): List<String> {
        val own = phone.map { it.language }.filter { of(it).isNotEmpty() }.distinct()
        val rest = offered.map { it.substringBefore('-').substringBefore('_') }.distinct().filter { it !in own && of(it).isNotEmpty() }.sortedBy { of(it) }
        return own + rest
    }
}

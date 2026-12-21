package app.caboose.agent

import app.caboose.data.PersonLanguage
import java.util.Locale

/**
 * Where a search leans: [country] as ISO 3166 alpha-2 in capitals, empty when unknown, and [language] as an ISO 639-1 code. By default
 * the phone's region and the person's language, so a doctor near a postcode is looked for in the person's country. No position is read
 * for it. See docs/architecture/search.md.
 */
data class SearchWhere(val country: String = "", val language: String = "en") {
    /** The English name of the country, empty when there is none. */
    val countryName: String get() = if (country.isEmpty()) "" else Locale("", country).getDisplayCountry(Locale.ENGLISH).takeIf { it.isNotBlank() && it != country }.orEmpty()

    companion object {
        /** The phone's region and the person's language: [setting], else the phone's. */
        fun phone(setting: String = "", locale: Locale = Locale.getDefault()) =
            SearchWhere(code(locale.country), WebSearch.wikiLanguage(setting, locale.language))

        /** A two-letter country code in capitals, or empty. "UK" is the common name of GB. */
        fun code(c: String): String = c.trim().uppercase(Locale.ROOT).let { if (it == "UK") "GB" else it }.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }.orEmpty()

        /**
         * For the tail of the newest user message, never the system prompt: the person may travel or change it. Empty when the phone has
         * no region. A bare postcode is read in this country, since five digits are a postcode in many.
         */
        fun line(w: SearchWhere): String {
            val name = w.countryName.ifEmpty { return "" }
            val lang = PersonLanguage.of(w.language).ifEmpty { "English" }
            return "The person's phone is set to $name, $lang. A place named in the message comes first; a postcode without a country is in $name."
        }
    }
}

/** A place the phone's geocoder found: its town, empty when it gave none, and its country code. */
data class FoundPlace(val town: String, val country: String)

/**
 * The place a search is about, resolved on the phone in one step behind the search tool. [lookup] is the phone's geocoder: null when it
 * could not look, empty when it knows no such place.
 */
object SearchPlace {
    data class Resolved(val query: String, val where: SearchWhere)

    /**
     * [place] is what the model copied from the message, [country] a code it gave when the message names a country. A place found in
     * the asked country, else the phone's, wins over a namesake elsewhere. The town goes into the query when it is not there yet.
     */
    suspend fun resolve(query: String, place: String, country: String, phone: SearchWhere, lookup: suspend (String) -> List<FoundPlace>?): Resolved {
        val asked = SearchWhere.code(country).ifEmpty { phone.country }
        val base = phone.copy(country = asked)
        if (place.isBlank()) return Resolved(query, base)
        val found = lookup(place.trim()).orEmpty().map { it.copy(country = SearchWhere.code(it.country)) }
        val pick = found.firstOrNull { it.country == asked && asked.isNotEmpty() } ?: found.firstOrNull() ?: return Resolved(query, base)
        val town = pick.town.trim()
        val q = if (town.isEmpty() || query.contains(town, ignoreCase = true)) query else "$query $town"
        return Resolved(q, base.copy(country = pick.country.ifEmpty { asked }))
    }
}

/**
 * The country and language each search service takes, as its own docs spell them (read December 2026). A service whose list lacks the
 * value gets nothing rather than a value it refuses. Exa, Parallel and Kagi through MCP take none per search. See search-where.json.
 */
object SearchParams {
    /** api-dashboard.search.brave.com, web search: fixed lists. */
    private val BRAVE_COUNTRIES = "AR AU AT BE BR CA CL DK FI FR DE GR HK IN ID IT JP KR MY MX NL NZ NO CN PL PT PH RU SA ZA ES SE CH TW TR GB US".split(' ').toSet()
    private val BRAVE_LANGUAGES = "ar eu bn bg ca hr cs da nl en et fi fr gl de el gu he hi hu is it ja kn ko lv lt ms ml mr nb pl pa ro ru sr sk sl es sv ta te th tr uk vi".split(' ').toSet()

    /** docs.tavily.com, search: the English name in small letters, from a fixed list. */
    private val TAVILY_COUNTRIES = ("afghanistan,albania,algeria,andorra,angola,argentina,armenia,australia,austria,azerbaijan,bahamas,bahrain,bangladesh,barbados,belarus,belgium,belize,benin,bhutan,bolivia," +
        "bosnia and herzegovina,botswana,brazil,brunei,bulgaria,burkina faso,burundi,cambodia,cameroon,canada,cape verde,central african republic,chad,chile,china,colombia,comoros,congo,costa rica,croatia,cuba,cyprus," +
        "czech republic,denmark,djibouti,dominican republic,ecuador,egypt,el salvador,equatorial guinea,eritrea,estonia,ethiopia,fiji,finland,france,gabon,gambia,georgia,germany,ghana,greece,guatemala,guinea,haiti," +
        "honduras,hungary,iceland,india,indonesia,iran,iraq,ireland,israel,italy,jamaica,japan,jordan,kazakhstan,kenya,kuwait,kyrgyzstan,latvia,lebanon,lesotho,liberia,libya,liechtenstein,lithuania,luxembourg," +
        "madagascar,malawi,malaysia,maldives,mali,malta,mauritania,mauritius,mexico,moldova,monaco,mongolia,montenegro,morocco,mozambique,myanmar,namibia,nepal,netherlands,new zealand,nicaragua,niger,nigeria," +
        "north korea,north macedonia,norway,oman,pakistan,panama,papua new guinea,paraguay,peru,philippines,poland,portugal,qatar,romania,russia,rwanda,saudi arabia,senegal,serbia,singapore,slovakia,slovenia," +
        "somalia,south africa,south korea,south sudan,spain,sri lanka,sudan,sweden,switzerland,syria,taiwan,tajikistan,tanzania,thailand,togo,trinidad and tobago,tunisia,turkey,turkmenistan,uganda,ukraine," +
        "united arab emirates,united kingdom,united states,uruguay,uzbekistan,venezuela,vietnam,yemen,zambia,zimbabwe").split(',').toSet()

    /** duckduckgo.com/duckduckgo-help-pages/settings/params: region-language, the first of a country its usual one. */
    private val DUCK = ("ar-es au-en at-de be-fr be-nl br-pt bg-bg ca-en ca-fr cl-es cn-zh co-es hr-hr cz-cs dk-da ee-et fi-fi fr-fr de-de gr-el hk-tzh hu-hu in-en id-id id-en ie-en il-he it-it jp-jp kr-kr " +
        "lv-lv lt-lt my-ms my-en mx-es nl-nl nz-en no-no pe-es ph-en ph-tl pl-pl pt-pt ro-ro ru-ru sg-en sk-sk sl-sl za-en es-es se-sv ch-de ch-fr ch-it tw-tzh th-th tr-tr ua-uk uk-en us-en ve-es vn-vi").split(' ')

    /** docs.staan.ai, search: one market from a fixed list. */
    private val STAAN = "fr-fr de-de en-us en-gb en-fr en-ca en-au en-in en-ie en-nz en-sg en-za".split(' ')

    fun brave(w: SearchWhere): List<Pair<String, String>> = listOfNotNull(w.country.takeIf { it in BRAVE_COUNTRIES }?.let { "country" to it }, w.language.takeIf { it in BRAVE_LANGUAGES }?.let { "search_lang" to it })

    fun tavilyCountry(w: SearchWhere): String = w.countryName.lowercase(Locale.ROOT).takeIf { it in TAVILY_COUNTRIES }.orEmpty()

    /** DuckDuckGo writes the UK as uk, Slovenia as sl, and Chinese and Japanese and Korean by codes of its own. */
    fun duck(w: SearchWhere): String {
        val cc = when (w.country) { "GB" -> "uk"; "SI" -> "sl"; else -> w.country.lowercase(Locale.ROOT) }
        val all = DUCK.filter { it.substringBefore('-') == cc }
        val lang = when (w.language) { "zh" -> "tzh"; "ja" -> "jp"; "ko" -> "kr"; else -> w.language }
        return all.firstOrNull { it.substringAfter('-') == lang } ?: all.firstOrNull() ?: ""
    }

    /** The market of the country in the person's language, else its first, else by language alone. */
    fun staan(w: SearchWhere): String {
        val cc = w.country.lowercase(Locale.ROOT)
        return STAAN.firstOrNull { it == "${w.language}-$cc" } ?: STAAN.firstOrNull { cc.isNotEmpty() && it.endsWith("-$cc") } ?: when (w.language) { "de" -> "de-de"; "fr" -> "fr-fr"; else -> "en-gb" }
    }

    /** docs.mojeek.com/request-parameters: boosts, at the strengths the docs advise. */
    fun mojeek(w: SearchWhere): List<Pair<String, String>> = buildList {
        if (w.country.isNotEmpty()) { add("rb" to w.country); add("rbb" to "10") }
        if (w.language.isNotEmpty()) { add("lb" to w.language.uppercase(Locale.ROOT)); add("lbb" to "100") }
    }

    /** docs.searxng.org: a locale; which it knows is up to the instance. */
    fun searxng(w: SearchWhere): String = if (w.country.isEmpty()) w.language else "${w.language}-${w.country}"
}

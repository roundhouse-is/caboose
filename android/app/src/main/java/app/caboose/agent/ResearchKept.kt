package app.caboose.agent

import kotlinx.serialization.Serializable

/**
 * How far a research is, written after each page, each search and each line. Android ends a long job when the phone lies still, and a
 * server can go away. The next start goes on from here: no page is read twice, no search is made twice, and what is checked stays.
 */
@Serializable
data class ResearchKept(
    val plan: List<PlanLine>,
    val planFallback: Boolean = false,
    /** As the card shows them. One that has ended is not searched again. */
    val lines: List<ResearchLineState> = emptyList(),
    /** The time at work, without the time it waited. */
    val spentMs: Long = 0,
    val tokens: Int = 0,
    val pages: Int = 0,
    /** The pages that are done. One that was being read is read again. */
    val seen: List<String> = emptyList(),
    val sources: List<SourceRecord> = emptyList(),
    val claims: List<GroundedClaim> = emptyList(),
    val problems: Map<Int, String> = emptyMap(),
    val refused: String? = null,
    val opened: Int = 0,
    val extractOk: Int = 0,
    val extracted: Int = 0,
    val unfounded: Int = 0,
    val checked: Int = 0,
    val unsure: Int = 0,
    val readFailed: Boolean = false,
    val wiki: Boolean = false,
    val web: Boolean = false,
    val searchUrls: List<String> = emptyList(),
    /** What each search gave. */
    val hits: Map<String, List<KeptHit>> = emptyMap(),
    /** What the model said to the questions that are asked once for the whole research. */
    val said: Map<String, String> = emptyMap(),
)

@Serializable
data class KeptHit(val title: String, val url: String, val wikipediaOnly: Boolean = false) {
    constructor(h: Builtins.Hit) : this(h.title, h.url, h.wikipediaOnly)
    val hit get() = Builtins.Hit(title, url, "", wikipediaOnly)
}

/**
 * The server went away in the middle. It is a stop and no answer about the sources: the research waits and goes on. [refused]: it answers,
 * and does not take the key any more.
 */
class ServerGone(val refused: Boolean = false) : Exception("Cannot reach the server.")

package app.caboose.documents

import app.caboose.agent.Tiles
import app.caboose.data.Message

/**
 * Pictures of the chat in a document. The model writes `picture:2` for the second one. It is stored with the name of its file, because
 * the number is another one once a message is deleted.
 */
object DocPictures {
    /** In Markdown, in a tag and in a style. */
    private val place = Regex("(\\]\\(\\s*|(?:src|href)\\s*=\\s*[\"']?|url\\(\\s*[\"']?)picture:([^)\\s\"'>]+)", RegexOption.IGNORE_CASE)

    /** The files of all pictures in a chat, the oldest first. */
    fun of(history: List<Message>): List<String> = history.filter { it.kind == "image" }.flatMap { m -> listOfNotNull(m.mediaPath?.takeIf { it.startsWith("/") }) + Tiles.paths(m.tiles) }.map(::name)
    fun name(path: String) = path.substringAfterLast('/')

    fun settle(text: String, files: List<String>): String = if ("picture:" !in text) text else
        place.replace(text) { m -> m.groupValues[2].toIntOrNull()?.let { files.getOrNull(it - 1) }?.let { "${m.groupValues[1]}picture:$it" } ?: m.value }
    /** The files that [text] shows. */
    fun used(text: String): List<String> = if ("picture:" !in text) emptyList() else place.findAll(text).map { name(it.groupValues[2]) }.toList()

    /** For the newest message: the model cannot know how the pictures are called. */
    fun hint(files: List<String>): String = if (files.isEmpty()) "" else "A document can show a picture of this chat on a line of its own: " + (if (files.size == 1) "![what it shows](picture:1)." else "![what it shows](picture:1), up to picture:${files.size}.") + " In html: <img src=\"picture:1\">."
}

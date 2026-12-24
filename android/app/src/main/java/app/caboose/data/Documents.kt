package app.caboose.data

import androidx.room.*
import app.caboose.documents.DocKind
import app.caboose.documents.DocWeb
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** A text an assistant wrote to keep, see docs/design/documents.md. [kind] is one of [app.caboose.documents.DocKind]. Its words are in [DocVersion]. */
@Serializable
@Entity(tableName = "documents", indices = [Index("conversationId")])
data class Document(@PrimaryKey(autoGenerate = true) val id: Long = 0, val conversationId: String, val name: String, val about: String = "", val kind: String, val createdAt: Long, val updatedAt: Long)

/** One text of a document. [whole] is false when the model was cut off. [byUser] when the person put an earlier text back, which the model has not seen. */
@Serializable
@Entity(
    tableName = "document_versions",
    foreignKeys = [ForeignKey(entity = Document::class, parentColumns = ["id"], childColumns = ["documentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["documentId", "number"], unique = true)],
)
data class DocVersion(@PrimaryKey(autoGenerate = true) val id: Long = 0, val documentId: Long, val number: Int, val text: String, val whole: Boolean = true, val byUser: Boolean = false, val createdAt: Long)

/** A version without its text, for a list. */
data class VersionHead(val number: Int, val byUser: Boolean, val createdAt: Long)

/** A saved document in Library, with the [title] of its chat. */
data class DocItem(val id: Long, val chat: String, val name: String, val about: String, val createdAt: Long, val updatedAt: Long, val title: String, val kind: String = DocKind.MARKDOWN)
/** A document that holds the words looked for. [near] is the text around them, empty when they are only in its name. */
data class DocHit(val id: Long, val near: String)
/** The text of a document, for a search in past chats and by meaning. */
data class DocPast(val chat: String, val name: String, val text: String, val updatedAt: Long, val kind: String = DocKind.MARKDOWN, val id: Long = 0) {
    /** As a person reads it. */
    val words get() = if (kind == DocKind.WEB) DocWeb.words(text) else text
}

@Dao
interface DocumentDao {
    @Query("SELECT d.id AS id, d.conversationId AS chat, d.name AS name, d.about AS about, d.createdAt AS createdAt, d.updatedAt AS updatedAt, c.title AS title, d.kind AS kind FROM documents d JOIN conversations c ON c.id = d.conversationId ORDER BY d.updatedAt DESC, d.id DESC")
    fun items(): Flow<List<DocItem>>
    /** [q] as [likeEscape] gives it, [words] as they were typed. */
    @Query("""SELECT d.id AS id, CASE WHEN INSTR(LOWER(v.text), LOWER(:words)) = 0 THEN '' ELSE SUBSTR(v.text, MAX(1, INSTR(LOWER(v.text), LOWER(:words)) - 40), 120) END AS near
        FROM documents d JOIN document_versions v ON v.documentId = d.id AND v.number = (SELECT MAX(number) FROM document_versions WHERE documentId = d.id)
        WHERE d.name LIKE '%' || :q || '%' ESCAPE '\' OR d.about LIKE '%' || :q || '%' ESCAPE '\' OR v.text LIKE '%' || :q || '%' ESCAPE '\'""")
    suspend fun search(q: String, words: String): List<DocHit>
    /** [search] for a person: of a web page only the words count that it shows, and not its tags and styles. */
    suspend fun find(words: String, all: List<DocItem>): List<DocHit> = search(likeEscape(words), words).mapNotNull { h ->
        val d = all.firstOrNull { it.id == h.id }?.takeIf { it.kind == DocKind.WEB } ?: return@mapNotNull h
        val t = DocWeb.words(newest(d.id)?.text.orEmpty()); val at = t.indexOf(words, ignoreCase = true)
        if (at >= 0) h.copy(near = t.substring(maxOf(0, at - 40), minOf(t.length, at + 80))) else h.copy(near = "").takeIf { matchScore(d.name, words) + matchScore(d.about, words) > 0 }
    }
    @Query("""SELECT d.conversationId AS chat, d.name AS name, SUBSTR(v.text, 1, 60000) AS text, d.updatedAt AS updatedAt, d.kind AS kind, d.id AS id
        FROM documents d JOIN document_versions v ON v.documentId = d.id AND v.number = (SELECT MAX(number) FROM document_versions WHERE documentId = d.id)
        WHERE d.updatedAt >= :from AND d.updatedAt < :to ORDER BY d.id""")
    suspend fun past(from: Long, to: Long): List<DocPast>
    /** The documents that show the picture [file]. */
    @Query("SELECT DISTINCT d.name FROM documents d JOIN document_versions v ON v.documentId = d.id WHERE INSTR(v.text, 'picture:' || :file) > 0") suspend fun showing(file: String): List<String>
    @Query("SELECT * FROM documents WHERE conversationId = :chat ORDER BY id") fun flowOf(chat: String): Flow<List<Document>>
    @Query("SELECT * FROM documents WHERE conversationId = :chat ORDER BY id") suspend fun of(chat: String): List<Document>
    @Query("SELECT * FROM documents WHERE id = :id") suspend fun one(id: Long): Document?
    @Query("SELECT * FROM documents WHERE id = :id") fun flow(id: Long): Flow<Document?>
    @Query("SELECT COUNT(*) FROM documents WHERE conversationId = :chat") suspend fun count(chat: String): Int
    @Insert suspend fun insert(d: Document): Long
    @Update suspend fun update(d: Document)
    @Query("DELETE FROM documents WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM documents WHERE conversationId = :chat") suspend fun deleteOf(chat: String)

    @Query("SELECT * FROM document_versions WHERE documentId = :id ORDER BY number DESC LIMIT 1") suspend fun newest(id: Long): DocVersion?
    @Query("SELECT * FROM document_versions WHERE documentId = :id ORDER BY number DESC LIMIT 1") fun newestFlow(id: Long): Flow<DocVersion?>
    @Query("SELECT * FROM document_versions WHERE documentId = :id AND number = :number") suspend fun version(id: Long, number: Int): DocVersion?
    @Query("SELECT number, byUser, createdAt FROM document_versions WHERE documentId = :id ORDER BY number DESC") fun heads(id: Long): Flow<List<VersionHead>>
    @Query("SELECT * FROM document_versions WHERE documentId = :id ORDER BY number") suspend fun versions(id: Long): List<DocVersion>
    /** Texts that show a picture of the chat, see [app.caboose.documents.DocPictures]. */
    @Query("SELECT text FROM document_versions WHERE text LIKE '%picture:%'") suspend fun withPictures(): List<String>
    @Query("SELECT * FROM documents ORDER BY id") suspend fun allOnce(): List<Document>
    @Query("SELECT * FROM document_versions ORDER BY documentId, number") suspend fun allVersions(): List<DocVersion>
    /** The versions go with them. */
    @Query("DELETE FROM documents") suspend fun clear()
    @Insert suspend fun insert(v: DocVersion): Long
    @Update suspend fun update(v: DocVersion)
    /** Each is a whole text, and Android reads a row of at most 2 MB at once, so there is an end to them. */
    @Query("DELETE FROM document_versions WHERE documentId = :id AND number <= :upTo") suspend fun dropUpTo(id: Long, upTo: Int)
}

/** The 9 to 10 migration. Matches what Room generates for [Document] and [DocVersion]. No row of before is changed. */
internal val MIGRATION_9_10 = listOf(
    "CREATE TABLE IF NOT EXISTS `documents` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `conversationId` TEXT NOT NULL, `name` TEXT NOT NULL, `about` TEXT NOT NULL, `kind` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_documents_conversationId` ON `documents` (`conversationId`)",
    "CREATE TABLE IF NOT EXISTS `document_versions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `documentId` INTEGER NOT NULL, `number` INTEGER NOT NULL, `text` TEXT NOT NULL, `whole` INTEGER NOT NULL, `byUser` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`documentId`) REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_document_versions_documentId_number` ON `document_versions` (`documentId`, `number`)",
)

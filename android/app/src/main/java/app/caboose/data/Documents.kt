package app.caboose.data

import androidx.room.*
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

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE conversationId = :chat ORDER BY id") suspend fun of(chat: String): List<Document>
    @Query("SELECT id FROM documents WHERE conversationId = :chat") fun ids(chat: String): Flow<List<Long>>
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
    @Query("SELECT text FROM document_versions WHERE text LIKE '%(picture:%'") suspend fun withPictures(): List<String>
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

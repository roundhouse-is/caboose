package app.caboose.skills

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Room tables for skills. Schema version 4. Names follow docs/architecture/skills.md. */
@Entity(tableName = "skill", indices = [Index(value = ["name"], unique = true)])
@Serializable
data class SkillRow(
    @PrimaryKey val id: String,
    val name: String,
    val head: Int,
    val enabled: Boolean,
    val pinned: Boolean,
    /** LOCAL | IMPORT | MEM_COPY */
    val source: String,
    /** MINE | UNREVIEWED | REVIEWED */
    val trust: String,
    @ColumnInfo(name = "reviewed_hash") val reviewedHash: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "skill_version", primaryKeys = ["skill_id", "v"])
@Serializable
data class SkillVersionRow(
    @ColumnInfo(name = "skill_id") val skillId: String,
    val v: Int,
    val description: String,
    val body: String,
    @ColumnInfo(name = "allowed_tools") val allowedTools: String,
    val extra: String,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    /** CREATE | EDIT | IMPROVE | IMPORT | ROLLBACK */
    val origin: String,
    val rationale: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "skill_file", primaryKeys = ["skill_id", "v", "path"])
@Serializable
data class SkillFileRow(
    @ColumnInfo(name = "skill_id") val skillId: String,
    val v: Int,
    val path: String,
    /** REF | SCRIPT | ASSET */
    val kind: String,
    val text: String,
    val bytes: Int,
)

/** Local telemetry. Enums and numbers only, plus the optional note the user typed. Never exported, never backed up. */
@Entity(tableName = "skill_use", indices = [Index("skill_id")])
data class SkillUseRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "skill_id") val skillId: String,
    val v: Int,
    /** A hash of the conversation id, never the id. */
    val chat: String,
    val at: Long,
    /** CHAT | HELPER | TEST */
    val via: String,
    /** small | 16k | 32k | 128k | large */
    val tier: String,
    val tokens: Int,
    val files: Int = 0,
    val steps: Int = 0,
    /** OK | TOOL_ERROR | STOPPED | UNKNOWN */
    val outcome: String = "UNKNOWN",
    /** NONE | WEAK | EXPLICIT */
    val corrected: String = "NONE",
    /** -1, 0 or 1 */
    val thumb: Int = 0,
    val note: String? = null,
    @ColumnInfo(name = "edited_after") val editedAfter: Boolean = false,
)

@Entity(tableName = "skill_suggestion")
data class SkillSuggestionRow(
    @PrimaryKey @ColumnInfo(name = "skill_id") val skillId: String,
    @ColumnInfo(name = "base_v") val baseV: Int,
    /** JSON: name, description, body */
    val proposal: String,
    val rationale: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** Names and descriptions of Nowledge Mem skills, so building the index needs no call. Filled by [SkillMem]. */
@Entity(tableName = "skill_mem_cache")
data class SkillMemRow(
    @PrimaryKey val name: String,
    val description: String,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
)

@Dao
interface SkillDao {
    @Query("SELECT * FROM skill ORDER BY pinned DESC, name") fun skills(): Flow<List<SkillRow>>
    @Query("SELECT * FROM skill ORDER BY name") suspend fun skillsOnce(): List<SkillRow>
    @Query("SELECT * FROM skill WHERE name = :n") suspend fun byName(n: String): SkillRow?
    @Query("SELECT * FROM skill WHERE id = :id") suspend fun byId(id: String): SkillRow?
    @Query("SELECT * FROM skill WHERE id = :id") fun byIdFlow(id: String): Flow<SkillRow?>
    @Insert suspend fun insert(s: SkillRow)
    @Update suspend fun update(s: SkillRow)
    @Query("DELETE FROM skill WHERE id = :id") suspend fun delete(id: String)

    @Query("SELECT * FROM skill_version WHERE skill_id = :id AND v = :v") suspend fun version(id: String, v: Int): SkillVersionRow?
    @Query("SELECT * FROM skill_version WHERE skill_id = :id ORDER BY v DESC") suspend fun versions(id: String): List<SkillVersionRow>
    @Query("SELECT * FROM skill_version WHERE skill_id = :id ORDER BY v DESC") fun versionsFlow(id: String): Flow<List<SkillVersionRow>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertVersion(v: SkillVersionRow)
    @Query("DELETE FROM skill_version WHERE skill_id = :id AND v = :v") suspend fun deleteVersion(id: String, v: Int)
    @Query("DELETE FROM skill_version WHERE skill_id = :id") suspend fun deleteVersions(id: String)
    @Query("SELECT * FROM skill_version") suspend fun allVersions(): List<SkillVersionRow>

    @Query("SELECT * FROM skill_file WHERE skill_id = :id AND v = :v ORDER BY path") suspend fun files(id: String, v: Int): List<SkillFileRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertFiles(f: List<SkillFileRow>)
    @Query("DELETE FROM skill_file WHERE skill_id = :id AND v = :v") suspend fun deleteFiles(id: String, v: Int)
    @Query("DELETE FROM skill_file WHERE skill_id = :id") suspend fun deleteAllFiles(id: String)
    @Query("SELECT * FROM skill_file") suspend fun allFiles(): List<SkillFileRow>

    @Insert suspend fun insertUse(u: SkillUseRow): Long
    @Update suspend fun updateUse(u: SkillUseRow)
    @Query("SELECT * FROM skill_use WHERE id = :id") suspend fun use(id: Long): SkillUseRow?
    @Query("SELECT * FROM skill_use WHERE skill_id = :id ORDER BY at DESC, id DESC LIMIT :n") suspend fun uses(id: String, n: Int): List<SkillUseRow>
    @Query("SELECT * FROM skill_use WHERE skill_id = :id ORDER BY at DESC, id DESC LIMIT :n") fun usesFlow(id: String, n: Int): Flow<List<SkillUseRow>>
    @Query("SELECT * FROM skill_use WHERE skill_id = :id AND v = :v ORDER BY at DESC, id DESC LIMIT :n") suspend fun usesOfVersion(id: String, v: Int, n: Int): List<SkillUseRow>
    @Query("SELECT * FROM skill_use") suspend fun allUses(): List<SkillUseRow>
    @Query("SELECT COUNT(*) FROM skill_use WHERE skill_id = :id AND at >= :since AND via != 'TEST'") fun recentCount(id: String, since: Long): Flow<Int>
    @Query("DELETE FROM skill_use WHERE id = :id") suspend fun deleteUse(id: Long)
    @Query("DELETE FROM skill_use WHERE skill_id = :id") suspend fun deleteUses(id: String)
    @Query("DELETE FROM skill_use") suspend fun clearUses()

    @Upsert suspend fun upsertSuggestion(s: SkillSuggestionRow)
    @Query("SELECT * FROM skill_suggestion WHERE skill_id = :id") suspend fun suggestion(id: String): SkillSuggestionRow?
    @Query("SELECT * FROM skill_suggestion WHERE skill_id = :id") fun suggestionFlow(id: String): Flow<SkillSuggestionRow?>
    @Query("SELECT * FROM skill_suggestion") fun suggestions(): Flow<List<SkillSuggestionRow>>
    @Query("DELETE FROM skill_suggestion WHERE skill_id = :id") suspend fun deleteSuggestion(id: String)

    @Query("SELECT * FROM skill_mem_cache ORDER BY name") suspend fun memCache(): List<SkillMemRow>
    @Query("SELECT * FROM skill_mem_cache ORDER BY name") fun memCacheFlow(): Flow<List<SkillMemRow>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putMem(r: List<SkillMemRow>)
    @Query("DELETE FROM skill_mem_cache") suspend fun clearMem()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSkills(r: List<SkillRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putVersions(r: List<SkillVersionRow>)
    @Query("DELETE FROM skill") suspend fun clearSkills()
    @Query("DELETE FROM skill_version") suspend fun clearVersions()
    @Query("DELETE FROM skill_file") suspend fun clearFiles()
    @Query("DELETE FROM skill_suggestion") suspend fun clearSuggestions()
}

/** The 3 to 4 migration. Matches what Room generates for the entities above. */
val SKILL_MIGRATION_3_4 = listOf(
    "CREATE TABLE IF NOT EXISTS `skill` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `head` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `source` TEXT NOT NULL, `trust` TEXT NOT NULL, `reviewed_hash` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_skill_name` ON `skill` (`name`)",
    "CREATE TABLE IF NOT EXISTS `skill_version` (`skill_id` TEXT NOT NULL, `v` INTEGER NOT NULL, `description` TEXT NOT NULL, `body` TEXT NOT NULL, `allowed_tools` TEXT NOT NULL, `extra` TEXT NOT NULL, `content_hash` TEXT NOT NULL, `origin` TEXT NOT NULL, `rationale` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`skill_id`, `v`))",
    "CREATE TABLE IF NOT EXISTS `skill_file` (`skill_id` TEXT NOT NULL, `v` INTEGER NOT NULL, `path` TEXT NOT NULL, `kind` TEXT NOT NULL, `text` TEXT NOT NULL, `bytes` INTEGER NOT NULL, PRIMARY KEY(`skill_id`, `v`, `path`))",
    "CREATE TABLE IF NOT EXISTS `skill_use` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `skill_id` TEXT NOT NULL, `v` INTEGER NOT NULL, `chat` TEXT NOT NULL, `at` INTEGER NOT NULL, `via` TEXT NOT NULL, `tier` TEXT NOT NULL, `tokens` INTEGER NOT NULL, `files` INTEGER NOT NULL, `steps` INTEGER NOT NULL, `outcome` TEXT NOT NULL, `corrected` TEXT NOT NULL, `thumb` INTEGER NOT NULL, `note` TEXT, `edited_after` INTEGER NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_skill_use_skill_id` ON `skill_use` (`skill_id`)",
    "CREATE TABLE IF NOT EXISTS `skill_suggestion` (`skill_id` TEXT NOT NULL, `base_v` INTEGER NOT NULL, `proposal` TEXT NOT NULL, `rationale` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`skill_id`))",
    "CREATE TABLE IF NOT EXISTS `skill_mem_cache` (`name` TEXT NOT NULL, `description` TEXT NOT NULL, `fetched_at` INTEGER NOT NULL, PRIMARY KEY(`name`))",
)

package app.caboose.folders

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One page for one matter, such as a repair. The text of its mails is copied, so it can be read without a connection and after a mail is gone. */
@Serializable @Entity(tableName = "folders")
data class Folder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val state: String = OFFER,
    val createdAt: Long,
    /** When every mailbox was last looked at for it. One that could not be reached leaves it as it was. */
    val checkedAt: Long = 0,
    /** The sentences on top as the model wrote them from the entries. Empty when it has to be asked, [NONE] when it was and nothing it wrote holds. Then the app writes them, see [FolderState.own]. */
    val said: String = "",
    /** The newest [FolderMail.news] that the person has had on the page. 0 before the first look, when everything is new and nothing has to be pointed out. */
    @ColumnInfo(defaultValue = "0") val seenAt: Long = 0,
    /** What was said in reminders and the mail that is ready, see [FolderTold]. */
    @ColumnInfo(defaultValue = "''") val told: String = "",
    /** The [FiledPlace.id] that the person wants the papers in as well. Blank before they were asked, [NOT_FILED] for nowhere. */
    @ColumnInfo(defaultValue = "''") val filed: String = "",
    /** The name the person gave it. Blank when it goes by [name]. Later naming never writes it. */
    @ColumnInfo(defaultValue = "''") val given: String = "",
    /** What kind of folder it is: blank for an ordinary one, [HEALTH] for Your health. */
    @ColumnInfo(defaultValue = "''") val kind: String = "",
    /** The mailboxes turned on for this folder, with a comma between their ids. Empty means none, since a source is off until turned on. */
    @ColumnInfo(defaultValue = "''") val boxes: String = "",
    /** What the person set of a trip, and the stops of its line, as [TripData] text. Blank when nothing is set. */
    @ColumnInfo(defaultValue = "''") val trip: String = "",
    /** Its [Recipe] as text, checked when it was kept. Blank for the general folder, or a page in code. */
    @ColumnInfo(defaultValue = "''") val recipe: String = "",
) {
    /** The name that is shown, sent to a model, matched and searched: the person's when there is one, else the app's. */
    val shown: String get() = given.ifBlank { name }
    val isPeople get() = kind == PEOPLE
    /** Your health and Your people stay as they are: they are not tidied, joined, and take in nothing that is moved. */
    val apart get() = kind == HEALTH || kind == PEOPLE
    /** It asks only the mailboxes that were chosen for it, not all. */
    val asksSome: Boolean get() = kind == HEALTH || kind == BILLS
    fun boxIds(): Set<String> = boxes.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    companion object {
        /** On a card in a chat, and nobody has said yes yet. */
        const val OFFER = "offer"
        const val KEPT = "kept"
        /** Still there to read. Nothing is looked for and nothing is read. */
        const val CLOSED = "closed"
        /** Deleted on its page, where it can still be undone. */
        const val REMOVED = "removed"
        const val NONE = " "
        const val NOT_FILED = "no"
        const val HEALTH = "health"
        const val BILLS = "bills"
        /** Your people: written by hand, with no mail and no summary by a model. */
        const val PEOPLE = "people"
        /** A trip folder: its page is drawn from the frame of the trip. */
        const val TRIP = "trip"
    }
}

/** A copy of one mail, or a paper with its words. Both are read and checked the same way. [place] says whether it belongs: [IN], [WAITS] for the person with [why], or [OUT]. */
@Serializable @Entity(tableName = "folder_mails", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class FolderMail(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long = 0,
    val account: String, val box: String, val uid: Long,
    val messageId: String = "",
    /** The Message-IDs that it answers, with a space between them. */
    val refs: String = "",
    val sender: String, val senderName: String = "", val subject: String, val at: Long, val text: String,
    /** The hosts of its links, with a space between them. No link is ever followed. */
    val hosts: String = "",
    /** The person wrote it. */
    val own: Boolean = false,
    val newsletter: Boolean = false,
    /** The provider says that the sender is not who the mail names. */
    val failed: Boolean = false,
    /** What the model said: yes, no or unsure. Blank when it was not asked. */
    val fits: String = "",
    /** The case or order number it is about. It stands in the mail. */
    val number: String = "",
    val place: String = WAITS,
    val why: String = "",
    /** The person decided [place], so no rule changes it. */
    val byPerson: Boolean = false,
    /** When its entries were made, 0 for not yet. */
    val readAt: Long = 0,
    /** When it came in with a later look. 0 for those of the first search. */
    @ColumnInfo(defaultValue = "0") val foundAt: Long = 0,
    /** The reservations that it holds as data for programs, see [app.caboose.mail.MailData]. */
    @ColumnInfo(defaultValue = "''") val data: String = "",
    /** When its files were kept, 0 for not yet, see [FolderFiles]. For a paper, when its words were read. */
    @ColumnInfo(defaultValue = "0") val filesAt: Long = 0,
    /** Blank for a mail. Otherwise this is a paper and says how it came in: [ATTACHED], [CAMERA], [SHARED], [BILL] or [DOC]. [subject] is its name and [text] its words. */
    @ColumnInfo(defaultValue = "''") val paper: String = "",
    /** The mail that the paper came with, 0 when the person put it in. */
    @ColumnInfo(defaultValue = "0") val part: Long = 0,
    /** The [FolderFile] of the paper, 0 when there is none on the phone. */
    @ColumnInfo(defaultValue = "0") val file: Long = 0,
    /** A program sent it by itself (RFC 3834): an absence, but also a notice, a booking or a bill. */
    @ColumnInfo(defaultValue = "0") val auto: Boolean = false,
    /** For a paper read from a picture, who read it: see [app.caboose.scan.Reader]. Blank when it had its words already. */
    @ColumnInfo(defaultValue = "''") val reader: String = "",
    /** The shape of its HTML, as JSON of [app.caboose.mail.MailLook]. Blank for mails kept before it or with no HTML. */
    @ColumnInfo(defaultValue = "''") val look: String = "",
    /** The title that the reading gave a paper, blank when none. Never its raw file name. */
    @ColumnInfo(defaultValue = "''") val title: String = "",
    /** When the terms reader finished on this source, success or failure. 0 until it was asked. */
    @ColumnInfo(defaultValue = "0") val termsAt: Long = 0,
    /** Why the terms read failed: timeout, unreadable or server. Empty when it worked or was not asked. */
    @ColumnInfo(defaultValue = "''") val termsWhy: String = "",
    /** When the reading was asked once more for a booking at a day and time from the terms. 0 until then. */
    @ColumnInfo(defaultValue = "0") val hintAt: Long = 0,
    /** What a picture shows before its words are used. */
    @ColumnInfo(defaultValue = "''") val photoKind: String = "",
    @ColumnInfo(defaultValue = "''") val shows: String = "",
    @ColumnInfo(defaultValue = "0") val lookedAt: Long = 0,
    /** Who set [photoKind]: blank for an ordinary look, [app.caboose.scan.PictureLook.BY_OLD] for the background look at an old picture, [app.caboose.scan.PictureLook.BY_PERSON] for the person. */
    @ColumnInfo(defaultValue = "''") val photoBy: String = "",
    /** The payment codes on the pages of a paper of Your bills, see [FolderBill.keepCodes]. Blank when nobody looked yet. */
    @ColumnInfo(defaultValue = "''") val codes: String = "",
) {
    /** A program sent it as the answer to a mail. A notice or a bill that starts a conversation names none. */
    val answer get() = auto && refs.isNotBlank()
    /** When the page last got something new from it. An [OLD] one is no news. */
    val news get() = if (foundAt == OLD) 0 else when (place) { IN -> readAt; WAITS -> foundAt; else -> 0 }
    val isPaper get() = paper.isNotEmpty()
    /** The person put this paper in. Nobody else has it, so it is not fetched again. */
    val added get() = isPaper && part == 0L

    companion object { const val IN = "in"; const val WAITS = "waits"; const val OUT = "out"; const val ATTACHED = "mail"; const val CAMERA = "camera"; const val SHARED = "shared"; const val BILL = "bill"; /** A document or file of Library, kept as its words. */ const val DOC = "doc"
        /** [foundAt] of a mail of long ago that a later look brought into its folder, and of its papers. */
        const val OLD = -1L
        /** [why] of a mail while it is read, so a reading that ended with the app shows which mail took it down. */
        const val READING = "reading"
        /** [why] of a mail that could not be read, and nothing in the folder comes from it. */
        const val UNREADABLE = "unreadable" }
}

/**
 * One thing that is known, with the sentence it comes from. Everything on the page is drawn from these. [source] says what kind of thing
 * [sourceId] is: a [FolderMail], or for [SAID] the message in which the person said it. [at] is the time of that source, which alone decides
 * what is newer.
 */
@Serializable @Entity(tableName = "folder_entries", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class FolderEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long = 0,
    /** event, deadline, appointment, step, number, person, money or [Leg.KIND]. */
    val kind: String,
    val label: String = "",
    val words: String = "",
    /** A day or time as 2027-01-11 or 2027-01-11T10:30, for a booking in the clock of its place, an amount as 89.00 EUR, or the number or name itself. */
    val value: String = "",
    /** person or them: whose step it is. */
    val who: String = "",
    /** The last day of a step. */
    val due: String = "",
    val quote: String,
    val source: String = MAIL,
    val sourceId: Long = 0,
    val at: Long = 0,
    /** Blank, [COMPARE] when it does not agree with its sentence, [NEW] when a stranger could have asked for it, or [ASKS] when it speaks against a decision of the person. */
    val doubt: String = "",
    /** The person looked at a doubtful one and said that it is right. */
    val confirmed: Boolean = false,
    /** The entry that holds in place of this one. */
    val replacedBy: Long? = null,
    /** What the person said about it: blank, [MINE] when they wrote what it holds now, or [GONE] when they took it out. No reading changes that. */
    @ColumnInfo(defaultValue = "''") val fix: String = "",
    /** When the person decided. A mail read after that is one they did not know of. */
    @ColumnInfo(defaultValue = "0") val fixedAt: Long = 0,
    /** What the mail said before the person wrote something else: the value, or the words of a kind without one. */
    @ColumnInfo(defaultValue = "''") val was: String = "",
    /** The rest of a booking, as a [Leg]. Blank for every other kind. */
    @ColumnInfo(defaultValue = "''") val plan: String = "",
    /** True when the person does this step by writing back to the sender. */
    @ColumnInfo(defaultValue = "0") val reply: Boolean = false,
    /** The choices the mail offers for a reply, as JSON of [ReplyOption]. */
    @ColumnInfo(defaultValue = "''") val options: String = "",
    /** The place of an appointment or visit, as JSON of [TripPlace]. */
    @ColumnInfo(defaultValue = "''") val place: String = "",
    /** The entry of the person that this is about, in Your people. 0 for everything else, see [People]. */
    @ColumnInfo(defaultValue = "0") val about: Long = 0,
) {
    val mine get() = fix == MINE
    val gone get() = fix == GONE
    /** The person said it in a chat. Then [quote] is in their own words, and it is [mine] from the start. */
    val said get() = source == SAID
    val added get() = source == ADDED
    /** True when the page and the sentences may rest on it. */
    val sure get() = !gone && (doubt.isEmpty() || confirmed || mine)
    val current get() = sure && replacedBy == null

    companion object { const val MAIL = "mail"; /** The card of a letter. */ const val LETTER = "letter"; const val SAID = "said"; const val ADDED = "added"; /** The [label] of an event with which the person did what was asked of them. */ const val DONE = "done"; /** The [quote] of a [DONE] event whose own mail answered a step. */ const val ANSWERED = "Answered"; /** The [label] of an event that says that somebody is away. */ const val AWAY = "away"; const val COMPARE = "compare"; const val NEW = "new"; const val ASKS = "asks"; /** Read from a paper and waiting for the person's Keep. */ const val AWAITS = "awaits"; const val MINE = "mine"; const val GONE = "gone" }
}

/** One choice in a mail that asks the person to pick one, with the words of the mail it comes from. */
@Serializable
data class ReplyOption(val words: String, val quote: String)

/** Where a visit or appointment is: the name, address and town copied from the mail, and its position once found. */
@Serializable
data class TripPlace(val at: String = "", val address: String = "", val town: String = "", val lat: Double = 0.0, val lon: Double = 0.0,
    /** For the branch of a rental that no mail placed: its opening hours, the site it was found on, and the day it was looked for. */
    val hours: String = "", val site: String = "", val on: String = "") {
    val empty get() = at.isEmpty() && address.isEmpty() && town.isEmpty()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun of(text: String): TripPlace? = text.takeIf { it.isNotBlank() }?.let { raw -> runCatching { json.decodeFromString<TripPlace>(raw) }.getOrNull() }
        fun text(place: TripPlace?): String = place?.takeIf { !it.empty }?.let { json.encodeToString(it) }.orEmpty()
    }
}

/** What a folder receipt in a chat holds, so Undo and Add to calendar work after a restart. */
@Serializable
data class FolderReceipt(
    val folder: Long,
    val createdAt: Long,
    val action: String,
    val entries: List<Long> = emptyList(),
    val mails: List<Long> = emptyList(),
    val oldEntries: List<FolderEntry> = emptyList(),
    val oldMails: List<FolderMail> = emptyList(),
    val mailTitle: String = "",
    val mailMeta: String = "",
    val reading: Boolean = false,
    val undone: Boolean = false,
    val call: String = "",
    /** For keep_order: the order page was made new, so Undo takes the page away, not only its mails. */
    val newOrder: Boolean = false,
    /** For move: what the move changed on both sides, so Undo puts them back. */
    val move: FolderMoveReceipt? = null,
)

/** Extra fields on a paid money entry, kept inside [FolderEntry.plan]. */
@Serializable
data class ExpenseInfo(
    val day: String = "",
    val merchant: String = "",
    val paidWith: String = "",
    val otherAmount: String = "",
    val readings: Int = 0,
)

/** A file of a mail, such as a ticket, or of the paper [mailId] that the person put in. It is on the phone under its [id], see [FolderFiles]. */
@Serializable @Entity(tableName = "folder_files", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class FolderFile(@PrimaryKey(autoGenerate = true) val id: Long = 0, val folderId: Long, val mailId: Long, val name: String, /** [PDF], [PASS] or a picture, by its first bytes. */ val mime: String, val size: Long) {
    /** True when [m] is the paper that this file is. */
    fun isOf(m: FolderMail) = m.isPaper && (m.file == id || mailId == m.id)
    companion object { const val PDF = "application/pdf"; const val PASS = "application/vnd.apple.pkpass" }
}

/**
 * A copy that the app made in the person's drive, see [FolderFiler]. [source] is the mail or paper, or [DIR] or [PAGE]. There is no link to
 * the folder in the database, because a copy that is [gone] for the person still has to be deleted there when the folder is not here any more.
 */
@Entity(tableName = "folder_filed", indices = [Index("folderId")])
data class Filed(@PrimaryKey(autoGenerate = true) val id: Long = 0, val folderId: Long, val source: Long, /** The [FiledPlace.id]. */ val place: String, /** What the place calls it. */ val ref: String, val name: String,
    /** What is in it, to see when the overview has to be renewed. */ val mark: String = "", /** The person wants it deleted there. */ val gone: Boolean = false) {
    companion object { const val DIR = 0L; const val PAGE = -1L }
}

/** The folders of a backup. They hold the words of mails, so they are only in one that is locked. [files] are the papers that the person put in. Those of mails come from the mailbox again. */
@Serializable
class FolderCopy(val folders: List<Folder>, val mails: List<FolderMail>, val entries: List<FolderEntry>, val files: List<FolderFile> = emptyList(),
    /** The links between bills have the numbers of this copy. False in a backup of before that, see [FolderBill.mended]. */ val links: Boolean = false)

@Dao
interface FolderDao {
    /** Those on the shelf, the open ones first. Shopping order pages stay inside Your shopping. */
    @Query("SELECT * FROM folders WHERE state IN ('kept', 'closed') AND id NOT IN (SELECT folderId FROM shop_pages WHERE role = 'order') ORDER BY state = 'closed', createdAt DESC") fun shelf(): Flow<List<Folder>>
    @Query("SELECT * FROM folder_mails WHERE folderId IN (SELECT id FROM folders WHERE state IN ('kept', 'closed') AND id NOT IN (SELECT folderId FROM shop_pages WHERE role = 'order')) ORDER BY at DESC, id DESC") fun shelfMails(): Flow<List<FolderMail>>
    @Query("SELECT * FROM folder_entries WHERE folderId IN (SELECT id FROM folders WHERE state IN ('kept', 'closed') AND id NOT IN (SELECT folderId FROM shop_pages WHERE role = 'order')) ORDER BY at DESC, id DESC") fun shelfEntries(): Flow<List<FolderEntry>>
    @Query("SELECT EXISTS(SELECT 1 FROM folders WHERE state IN ('kept', 'closed'))") suspend fun any(): Boolean
    /** The open ones. */
    @Query("SELECT * FROM folders WHERE state = 'kept'") suspend fun keptOnce(): List<Folder>
    @Query("SELECT * FROM folders") suspend fun allOnce(): List<Folder>
    @Query("SELECT * FROM folder_mails") suspend fun allMails(): List<FolderMail>
    @Query("SELECT * FROM folder_entries") suspend fun allEntries(): List<FolderEntry>
    @Query("SELECT * FROM folders WHERE id = :id") fun flow(id: Long): Flow<Folder?>
    @Query("SELECT * FROM folders WHERE id = :id") suspend fun one(id: Long): Folder?
    @Query("SELECT * FROM folder_mails WHERE folderId = :id ORDER BY at DESC, id DESC") fun mails(id: Long): Flow<List<FolderMail>>
    @Query("SELECT * FROM folder_mails WHERE folderId = :id ORDER BY at DESC, id DESC") suspend fun mailsOnce(id: Long): List<FolderMail>
    @Query("SELECT * FROM folder_entries WHERE folderId = :id ORDER BY at DESC, id DESC") fun entries(id: Long): Flow<List<FolderEntry>>
    @Query("SELECT * FROM folder_entries WHERE folderId = :id ORDER BY at DESC, id DESC") suspend fun entriesOnce(id: Long): List<FolderEntry>
    /** The bills that ask the person to look at a sum, see [FolderWork.recheckBills]. */
    @Query("SELECT * FROM folder_entries WHERE plan LIKE '%\"check\":true%'") suspend fun asking(): List<FolderEntry>
    /** The open Your bills that hold what may be a bill made history of, see [FolderBill.turnedAway]. Of a paper that was read and is in the folder: the others are not looked at. */
    @Query("SELECT DISTINCT folderId FROM folder_entries WHERE kind = 'event' AND label = '' AND plan LIKE '{%' AND folderId IN (SELECT id FROM folders WHERE kind = 'bills' AND state = 'kept') AND sourceId IN (SELECT id FROM folder_mails WHERE place = 'in' AND readAt > 0 AND paper != '' AND part = 0)") suspend fun turnedAway(): List<Long>
    @Query("SELECT * FROM folder_mails WHERE id IN (:ids)") suspend fun mailsOf(ids: List<Long>): List<FolderMail>
    @Insert suspend fun insert(f: Folder): Long
    @Update suspend fun updateFolder(f: Folder)
    @Insert suspend fun insertMails(l: List<FolderMail>): List<Long>
    @Insert suspend fun insertMail(m: FolderMail): Long
    @Query("DELETE FROM folder_mails WHERE id IN (:ids)") suspend fun dropMails(ids: List<Long>)
    @Insert suspend fun insertEntries(l: List<FolderEntry>): List<Long>
    @Query("DELETE FROM folder_entries WHERE id IN (:ids)") suspend fun dropEntries(ids: List<Long>)
    /** The private notes of Your people, see [PrivateNotes]. */
    @Query("SELECT * FROM people_private WHERE folderId = :id") fun privateNotes(id: Long): Flow<List<PrivateNote>>
    @Query("SELECT * FROM people_private WHERE folderId = :id") suspend fun privateOnce(id: Long): List<PrivateNote>
    @Query("SELECT * FROM people_private") suspend fun allPrivate(): List<PrivateNote>
    @Insert suspend fun insertPrivate(l: List<PrivateNote>): List<Long>
    @Update suspend fun updatePrivate(l: List<PrivateNote>)
    @Query("DELETE FROM people_private WHERE id IN (:ids)") suspend fun dropPrivate(ids: List<Long>)
    @Update suspend fun updateMails(l: List<FolderMail>)
    @Update suspend fun updateEntries(l: List<FolderEntry>)
    @Query("UPDATE folders SET state = :state WHERE id = :id") suspend fun setState(id: Long, state: String)
    @Query("UPDATE folders SET given = :given WHERE id = :id") suspend fun setGiven(id: Long, given: String)
    @Query("UPDATE folders SET said = :said WHERE id = :id") suspend fun setSaid(id: Long, said: String)
    @Query("UPDATE folders SET name = :name WHERE id = :id") suspend fun setName(id: Long, name: String)
    @Query("UPDATE folders SET told = :told WHERE id = :id") suspend fun setTold(id: Long, told: String)
    @Query("UPDATE folders SET boxes = :boxes WHERE id = :id") suspend fun setBoxes(id: Long, boxes: String)
    @Query("UPDATE folders SET trip = :trip WHERE id = :id") suspend fun setTrip(id: Long, trip: String)
    @Query("UPDATE folders SET kind = :kind WHERE id = :id") suspend fun setKind(id: Long, kind: String)
    @Query("UPDATE folders SET checkedAt = :at WHERE id = :id") suspend fun setChecked(id: Long, at: Long)
    @Query("UPDATE folders SET seenAt = MAX(seenAt, :at) WHERE id = :id") suspend fun setSeen(id: Long, at: Long)
    /** Both or none: entries without the mark would be made a second time. */
    @Transaction suspend fun keepRead(entries: List<FolderEntry>, mails: List<FolderMail>) { insertEntries(entries); updateMails(mails) }
    /** The same as [keepRead], giving the ids of the inserted entries. */
    @Transaction suspend fun keepReadIds(entries: List<FolderEntry>, mails: List<FolderMail>): List<Long> { val ids = insertEntries(entries); updateMails(mails); return ids }
    @Query("UPDATE folder_entries SET confirmed = 1 WHERE id = :entry") suspend fun confirm(entry: Long)
    @Query("DELETE FROM folders WHERE id = :id") suspend fun drop(id: Long)
    @Query("DELETE FROM folders") suspend fun clear()
    @Transaction suspend fun copy(): FolderCopy {
        val l = allOnce().filter { it.state == Folder.KEPT || it.state == Folder.CLOSED }; val ids = l.map { it.id }.toSet()
        val mails = allMails().filter { it.folderId in ids }; val papers = mails.filter { it.added && it.place == FolderMail.IN }.map { it.file }.toSet()
        return FolderCopy(l, mails, allEntries().filter { it.folderId in ids }, allFiles().filter { it.id in papers }, links = true)
    }
    @Query("SELECT * FROM folder_files WHERE folderId = :id ORDER BY id") fun files(id: Long): Flow<List<FolderFile>>
    @Query("SELECT * FROM folder_files WHERE id = :id LIMIT 1") suspend fun file(id: Long): FolderFile?
    @Query("SELECT * FROM folder_files") suspend fun allFiles(): List<FolderFile>
    @Insert suspend fun insertFile(f: FolderFile): Long
    @Update suspend fun updateFiles(l: List<FolderFile>)
    @Query("DELETE FROM folder_files WHERE id IN (:ids)") suspend fun dropFiles(ids: List<Long>)
    @Query("UPDATE folder_mails SET filesAt = :at WHERE id = :mail") suspend fun setFiles(mail: Long, at: Long)
    @Query("UPDATE folder_mails SET file = :file WHERE id = :paper") suspend fun setPaper(paper: Long, file: Long)
    @Query("UPDATE folder_mails SET codes = :codes WHERE id = :paper") suspend fun setCodes(paper: Long, codes: String)
    /** The words of a paper. One without any has nothing to read, so it is done, and its codes go too. */
    @Query("UPDATE folder_mails SET text = :text, filesAt = :at, reader = :reader, codes = CASE WHEN :text = '' THEN '' ELSE codes END, readAt = CASE WHEN :text = '' THEN :at ELSE readAt END WHERE id = :paper") suspend fun setWords(paper: Long, text: String, at: Long, reader: String)
    /** The words and look of one paper row. One without words has nothing to read, so it is done. */
    @Query("UPDATE folder_mails SET text = :text, filesAt = :at, reader = :reader, readAt = CASE WHEN :text = '' THEN :at ELSE readAt END, photoKind = :kind, shows = :shows, lookedAt = :at, photoBy = CASE WHEN photoBy = 'old' THEN '' ELSE photoBy END WHERE id = :paper") suspend fun setLook(paper: Long, text: String, at: Long, reader: String, kind: String, shows: String)
    /** Marks an old paper picture as being looked at, before the request, so an app that ends there does not try it again. */
    @Query("UPDATE folder_mails SET lookedAt = :at WHERE id = :paper AND paper != '' AND photoKind = '' AND photoBy = '' AND filesAt > 0 AND text != '' AND lookedAt = 0") suspend fun markOldLook(paper: Long, at: Long): Int
    /** Takes back the mark when the look changed nothing (server away, slow, or unreadable). */
    @Query("UPDATE folder_mails SET lookedAt = 0 WHERE id = :paper AND lookedAt = :at AND photoKind = '' AND photoBy = ''") suspend fun clearOldLook(paper: Long, at: Long): Int
    /** Sets only the kind of an old picture after its look: its words and entries stay as they are. */
    @Query("UPDATE folder_mails SET photoKind = :kind, photoBy = :by WHERE id = :paper AND lookedAt = :at AND photoKind = '' AND photoBy = ''") suspend fun finishOldLook(paper: Long, kind: String, by: String, at: Long): Int
    /** Undo puts the old paper kind back and keeps the person's kind against later looks. */
    @Query("UPDATE folder_mails SET photoKind = '', photoBy = 'person' WHERE folderId = :folder AND photoBy = 'old' AND place = 'in'") suspend fun undoOldLook(folder: Long): Int
    /** Marks a row as being read. Negative marks count reads cut off before the app ended: three tries, then it stays without words. */
    @Query("UPDATE folder_mails SET filesAt = :at, lookedAt = CASE WHEN lookedAt < 0 THEN lookedAt - 1 ELSE -1 END WHERE id = :paper") suspend fun beginReading(paper: Long, at: Long)
    /** Takes back the mark of a reading that gave no words and did not finish. */
    @Query("UPDATE folder_mails SET filesAt = 0, lookedAt = 0 WHERE id = :paper AND filesAt = :at AND text = '' AND photoKind = ''") suspend fun takeBackReading(paper: Long, at: Long)
    /** The numbers stay, since a card in a chat names its folder by one. */
    @Transaction suspend fun replace(c: FolderCopy) {
        clear(); clearFiled(); c.folders.forEach { insert(it) }; val ids = c.folders.map { it.id }.toSet()
        val files = c.files.filter { it.folderId in ids }; val here = files.map { it.id }.toSet()
        // A paper of a mail finds its file again when the mail is fetched, and is not read twice.
        insertMails(c.mails.filter { it.folderId in ids }.map { if (!it.isPaper) it.copy(filesAt = 0) else if (it.file in here) it else it.copy(file = 0) })
        insertEntries(c.entries.filter { it.folderId in ids }); files.forEach { insertFile(it) }
    }
    @Query("SELECT * FROM folder_filed WHERE folderId = :id") fun filed(id: Long): Flow<List<Filed>>
    @Query("SELECT * FROM folder_filed") suspend fun allFiled(): List<Filed>
    @Upsert suspend fun putFiled(f: Filed)
    @Query("DELETE FROM folder_filed WHERE id IN (:ids)") suspend fun dropFiled(ids: List<Long>)
    @Query("UPDATE folder_filed SET gone = :gone WHERE id IN (:ids)") suspend fun setGone(ids: List<Long>, gone: Boolean)
    /** What has to be deleted there is still known after a restore. */
    @Query("DELETE FROM folder_filed WHERE gone = 0") suspend fun clearFiled()
    @Query("UPDATE folders SET filed = :place WHERE id = :id") suspend fun setPlace(id: Long, place: String)
    @Query("DELETE FROM folders WHERE id = :id AND state = 'removed'") suspend fun purge(id: Long)
    /** What was deleted before the app ended, and cards that nobody said yes to since [before]. */
    @Query("DELETE FROM folders WHERE state = 'removed' OR (state = 'offer' AND createdAt < :before)") suspend fun sweep(before: Long)
}

internal val MIGRATION_13_14 = listOf(
    "CREATE TABLE IF NOT EXISTS `folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `state` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, `said` TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `folder_mails` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `account` TEXT NOT NULL, `box` TEXT NOT NULL, `uid` INTEGER NOT NULL, `messageId` TEXT NOT NULL, `refs` TEXT NOT NULL, `sender` TEXT NOT NULL, `senderName` TEXT NOT NULL, `subject` TEXT NOT NULL, `at` INTEGER NOT NULL, `text` TEXT NOT NULL, `hosts` TEXT NOT NULL, `own` INTEGER NOT NULL, `newsletter` INTEGER NOT NULL, `failed` INTEGER NOT NULL, `fits` TEXT NOT NULL, `number` TEXT NOT NULL, `place` TEXT NOT NULL, `why` TEXT NOT NULL, `byPerson` INTEGER NOT NULL, `readAt` INTEGER NOT NULL, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_folder_mails_folderId` ON `folder_mails` (`folderId`)",
    "CREATE TABLE IF NOT EXISTS `folder_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `label` TEXT NOT NULL, `words` TEXT NOT NULL, `value` TEXT NOT NULL, `who` TEXT NOT NULL, `due` TEXT NOT NULL, `quote` TEXT NOT NULL, `source` TEXT NOT NULL, `sourceId` INTEGER NOT NULL, `at` INTEGER NOT NULL, `doubt` TEXT NOT NULL, `confirmed` INTEGER NOT NULL, `replacedBy` INTEGER, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_folder_entries_folderId` ON `folder_entries` (`folderId`)",
)

/** What was read before this version counts as seen, so that an older folder does not call all of it new. */
internal val MIGRATION_15_16 = listOf(
    "ALTER TABLE `folders` ADD COLUMN `seenAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_mails` ADD COLUMN `foundAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_entries` ADD COLUMN `fix` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `folder_entries` ADD COLUMN `fixedAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_entries` ADD COLUMN `was` TEXT NOT NULL DEFAULT ''",
    "UPDATE `folders` SET `seenAt` = COALESCE((SELECT MAX(`readAt`) FROM `folder_mails` WHERE `folderId` = `folders`.`id`), 0)",
)

internal val MIGRATION_16_17 = listOf("ALTER TABLE `folders` ADD COLUMN `told` TEXT NOT NULL DEFAULT ''")

/** Trips: what a mail holds as data, the rest of a booking, and the files that belong to it. */
internal val MIGRATION_17_18 = listOf(
    "ALTER TABLE `folder_mails` ADD COLUMN `data` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `folder_mails` ADD COLUMN `filesAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_entries` ADD COLUMN `plan` TEXT NOT NULL DEFAULT ''",
    "CREATE TABLE IF NOT EXISTS `folder_files` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `mailId` INTEGER NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, `size` INTEGER NOT NULL, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_folder_files_folderId` ON `folder_files` (`folderId`)",
)

/** Papers: how one came in, the mail it came with, and its file. */
internal val MIGRATION_18_19 = listOf(
    "ALTER TABLE `folder_mails` ADD COLUMN `paper` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `folder_mails` ADD COLUMN `part` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_mails` ADD COLUMN `file` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folders` ADD COLUMN `filed` TEXT NOT NULL DEFAULT ''",
    "CREATE TABLE IF NOT EXISTS `folder_filed` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `source` INTEGER NOT NULL, `place` TEXT NOT NULL, `ref` TEXT NOT NULL, `name` TEXT NOT NULL, `mark` TEXT NOT NULL, `gone` INTEGER NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_folder_filed_folderId` ON `folder_filed` (`folderId`)",
)

/** Answers that a program sent by itself. */
internal val MIGRATION_19_20 = listOf("ALTER TABLE `folder_mails` ADD COLUMN `auto` INTEGER NOT NULL DEFAULT 0")

/** The name a person gave a folder. */
internal val MIGRATION_20_21 = listOf("ALTER TABLE `folders` ADD COLUMN `given` TEXT NOT NULL DEFAULT ''")

/** The recipe of a folder, see [Recipes]. */
internal val MIGRATION_RECIPE = listOf("ALTER TABLE `folders` ADD COLUMN `recipe` TEXT NOT NULL DEFAULT ''")

/** The kind of folder: blank for an ordinary one, health for Your health. */
internal val MIGRATION_21_22 = listOf("ALTER TABLE `folders` ADD COLUMN `kind` TEXT NOT NULL DEFAULT ''")

/** Reply fields on a step read from a mail. */
internal val MIGRATION_23_24 = listOf(
    "ALTER TABLE `folder_entries` ADD COLUMN `reply` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_entries` ADD COLUMN `options` TEXT NOT NULL DEFAULT ''",
)

/** The place of an appointment or visit. */
internal val MIGRATION_25_26 = listOf("ALTER TABLE `folder_entries` ADD COLUMN `place` TEXT NOT NULL DEFAULT ''")

/** Papers: who read the words of a picture. */
internal val MIGRATION_PAPER_READER = listOf("ALTER TABLE `folder_mails` ADD COLUMN `reader` TEXT NOT NULL DEFAULT ''")

/** The mailboxes turned on for each folder. Empty means none. */
internal val MIGRATION_28_29 = listOf("ALTER TABLE `folders` ADD COLUMN `boxes` TEXT NOT NULL DEFAULT ''")
internal val MIGRATION_30_31 = listOf("ALTER TABLE `folders` ADD COLUMN `trip` TEXT NOT NULL DEFAULT ''")
/** The shape of a mail kept as blocks, see [app.caboose.mail.MailLook]. */
internal val MIGRATION_32_33 = listOf("ALTER TABLE `folder_mails` ADD COLUMN `look` TEXT NOT NULL DEFAULT ''")
/** The title that the reading gave a paper. */
internal val MIGRATION_33_34 = listOf("ALTER TABLE `folder_mails` ADD COLUMN `title` TEXT NOT NULL DEFAULT ''")
/** The terms reader's mark and failure reason on each source mail or paper. */
internal val MIGRATION_34_35 = listOf(
    "ALTER TABLE `folder_mails` ADD COLUMN `termsAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `folder_mails` ADD COLUMN `termsWhy` TEXT NOT NULL DEFAULT ''",
)

/** When a paper's bookings were read once more with a day and time from its terms as the hint. */
internal val MIGRATION_41_42 = listOf("ALTER TABLE `folder_mails` ADD COLUMN `hintAt` INTEGER NOT NULL DEFAULT 0")

/** What a picture shows before its words are used, and when its look ran. */
internal val MIGRATION_42_43 = listOf(
    "ALTER TABLE `folder_mails` ADD COLUMN `photoKind` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `folder_mails` ADD COLUMN `shows` TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE `folder_mails` ADD COLUMN `lookedAt` INTEGER NOT NULL DEFAULT 0",
)

/** Who set the kind of a picture, so a person's kind is never changed again by a look. */
internal val MIGRATION_43_44 = listOf("ALTER TABLE `folder_mails` ADD COLUMN `photoBy` TEXT NOT NULL DEFAULT ''")

/** Whom an entry of Your people is about. */
internal val MIGRATION_ENTRY_ABOUT = listOf("ALTER TABLE `folder_entries` ADD COLUMN `about` INTEGER NOT NULL DEFAULT 0")
/** The version of the store since which an entry says whom it is about. */
internal const val ENTRY_ABOUT_SINCE = 51
internal val ENTRY_ABOUT_MOVE = object : androidx.room.migration.Migration(ENTRY_ABOUT_SINCE - 1, ENTRY_ABOUT_SINCE) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_ENTRY_ABOUT.forEach { db.execSQL(it) } }
}

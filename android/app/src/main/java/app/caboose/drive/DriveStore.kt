package app.caboose.drive

import android.content.Context
import app.caboose.data.Held
import app.caboose.data.Late
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.held
import app.caboose.data.keep
import app.caboose.data.words
import app.caboose.mail.Kv
import app.caboose.mail.PrefsKv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The Drive sign-in: its own grant, apart from the one mail has. [client] is the OAuth client it was made with, and only that one can renew it. */
@Serializable
data class DriveAccount(val email: String, val client: String, val access: String, val refresh: String, val expiresAt: Long, val scope: String) {
    override fun toString() = "DriveAccount(redacted)"
}

/** A sign-in waiting for the browser to come back. */
@Serializable
data class DrivePending(val state: String, val verifier: String, val client: String, val at: Long) {
    override fun toString() = "DrivePending(redacted)"
}

/** An upload that was begun: where it goes and which file it is. Sealed, because whoever has [session] can write to it. [print] says which settings the file was made with. */
@Serializable
data class DriveUpload(val session: String = "", val name: String, val size: Long, val md5: String, val at: Long, val counts: String, val print: String) {
    override fun toString() = "DriveUpload(size=$size)"
}

/** What the screens may know. [ended]: why Google ended the sign-in, or blank. [notNow]: it did not end, it only does not open now, and [ended] says so. */
data class DriveView(val email: String, val ended: String = "", val notNow: Boolean = false)

/** What the head of Backup says about the sign-in that backups need, null when nothing is wrong with it. */
fun DriveView?.trouble(): String? = when { this == null -> "Sign in again"; notNow -> "Not working"; ended != "" -> "Sign in again"; else -> null }

/** Sealed with the Keystore key behind Vault in its own preferences file, so the backup rules can exclude it by name. A record that cannot be opened reads as not signed in, and stays: the view says why. */
class DriveStore(private val kv: Kv, private val box: SecretBox = VaultBox) {
    constructor(ctx: Context) : this(PrefsKv(ctx, FILE))
    private val json = Json { ignoreUnknownKeys = true }
    private val late = Late<DriveAccount> { key, a -> seal(key, a) }
    private val _view = MutableStateFlow(read())
    val view: StateFlow<DriveView?> = _view

    private fun read() = held().let { h -> h.value?.let { DriveView(it.email, kv.get(ENDED).orEmpty()) } ?: words(h)?.let { DriveView("", it, h.shut == Opened.NotNow) } }
    private inline fun <reified T> open(key: String): T? = box.held<T>(kv.get(key), json).value
    private inline fun <reified T> seal(key: String, v: T) = kv.put(key, box.keep(json.encodeToString(v)))

    fun held(): Held<DriveAccount> = late.get(ACCOUNT)?.let { Held(it) } ?: box.held(kv.get(ACCOUNT), json)
    fun account(): DriveAccount? = held().value
    /** Looks again at a sign-in that did not open. */
    @Synchronized fun reopen() { late.again(); if (_view.value?.email == "") _view.value = read() }
    @Synchronized fun put(a: DriveAccount) { late.put(ACCOUNT, a); kv.remove(ENDED); _view.value = read() }
    /** [put] for a token that Google renewed. */
    @Synchronized fun renew(a: DriveAccount) { late.renew(ACCOUNT, a); kv.remove(ENDED); _view.value = read() }
    /** Google ended the sign-in. The account stays by name, so the user knows which one to sign in with. */
    @Synchronized fun end(line: String) { account()?.let { late.renew(ACCOUNT, it.copy(access = "", refresh = "", expiresAt = 0)) }; kv.put(ENDED, line); _view.value = read() }
    /** Forgets the sign-in on this phone. [phone] stays, so the same phone knows its backups after a new sign-in. */
    @Synchronized fun remove() { late.drop(ACCOUNT); listOf(ACCOUNT, ENDED, PENDING, UPLOAD).forEach(kv::remove); _view.value = null }

    fun putPending(p: DrivePending) = seal(PENDING, p)
    /** The sign-in that [state] belongs to. It works once. */
    fun takePending(state: String): DrivePending? = open<DrivePending>(PENDING)?.takeIf { java.security.MessageDigest.isEqual(it.state.toByteArray(), state.toByteArray()) }?.also { kv.remove(PENDING) }

    fun upload(): DriveUpload? = open(UPLOAD)
    fun putUpload(u: DriveUpload?) = if (u == null) kv.remove(UPLOAD) else seal(UPLOAD, u)

    /** A random name for this phone, written on its backups, so that one phone never deletes those of another. */
    fun phone(): String = kv.get(PHONE) ?: java.util.UUID.randomUUID().toString().take(12).also { kv.put(PHONE, it) }

    companion object {
        fun words(h: Held<DriveAccount>): String? = h.shut.words("sign-in to Google Drive", "Sign in again. The backups in your Drive are still there.")
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "drive_auth"
        private const val ACCOUNT = "account"
        private const val ENDED = "ended"
        private const val PENDING = "pending"
        private const val UPLOAD = "upload"
        private const val PHONE = "phone"
        @Volatile private var inst: DriveStore? = null
        fun get(ctx: Context): DriveStore = inst ?: synchronized(this) { inst ?: DriveStore(ctx.applicationContext).also { inst = it } }
    }
}

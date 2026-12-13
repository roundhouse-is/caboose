package app.caboose.drive

import android.content.Context
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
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

/** What the screens may know. [ended]: why Google ended the sign-in, or blank. */
data class DriveView(val email: String, val ended: String = "")

/** Sealed with the Keystore key behind Vault in its own preferences file, so the backup rules can exclude it by name. A record that cannot be opened reads as not signed in. */
class DriveStore(private val kv: Kv, private val box: SecretBox = VaultBox) {
    constructor(ctx: Context) : this(PrefsKv(ctx, FILE))
    private val json = Json { ignoreUnknownKeys = true }
    private val _view = MutableStateFlow(read())
    val view: StateFlow<DriveView?> = _view

    private fun read() = account()?.let { DriveView(it.email, kv.get(ENDED).orEmpty()) }
    private inline fun <reified T> open(key: String): T? = kv.get(key)?.let { runCatching { json.decodeFromString<T>(box.open(it)) }.getOrNull() }
    private inline fun <reified T> seal(key: String, v: T) = kv.put(key, box.seal(json.encodeToString(v)))

    fun account(): DriveAccount? = open(ACCOUNT)
    @Synchronized fun put(a: DriveAccount) { seal(ACCOUNT, a); kv.remove(ENDED); _view.value = read() }
    /** Google ended the sign-in. The account stays by name, so the user knows which one to sign in with. */
    @Synchronized fun end(line: String) { account()?.let { seal(ACCOUNT, it.copy(access = "", refresh = "", expiresAt = 0)) }; kv.put(ENDED, line); _view.value = read() }
    /** Forgets the sign-in on this phone. [phone] stays, so the same phone knows its backups after a new sign-in. */
    @Synchronized fun remove() { listOf(ACCOUNT, ENDED, PENDING, UPLOAD).forEach(kv::remove); _view.value = null }

    fun putPending(p: DrivePending) = seal(PENDING, p)
    /** The sign-in that [state] belongs to. It works once. */
    fun takePending(state: String): DrivePending? = open<DrivePending>(PENDING)?.takeIf { java.security.MessageDigest.isEqual(it.state.toByteArray(), state.toByteArray()) }?.also { kv.remove(PENDING) }

    fun upload(): DriveUpload? = open(UPLOAD)
    fun putUpload(u: DriveUpload?) = if (u == null) kv.remove(UPLOAD) else seal(UPLOAD, u)

    /** A random name for this phone, written on its backups, so that one phone never deletes those of another. */
    fun phone(): String = kv.get(PHONE) ?: java.util.UUID.randomUUID().toString().take(12).also { kv.put(PHONE, it) }

    companion object {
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

package app.caboose.mail

import android.content.Context
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** `imap_password` signs in with an app password. `imap_oauth` signs in with Google or Microsoft over OAuth and logs in with XOAUTH2. */
enum class AccountKind { imap_password, imap_oauth }

/** One mailbox. toString never carries the address or the secret. */
@Serializable
data class MailAccount(
    val kind: AccountKind = AccountKind.imap_password,
    val address: String,
    val imapHost: String,
    val imapPort: Int = 993,
    val smtpHost: String,
    val smtpPort: Int = 465,
    /** true: STARTTLS on submission (587). false: implicit TLS (465). */
    val smtpStarttls: Boolean = false,
    val username: String = address,
    val secret: String = "",
    val provider: String = "Other",
    /** OAuth only: `secret` then holds the access token. All three are sealed with the rest of the record. */
    val oauth: String = "",
    val refresh: String = "",
    val expiresAt: Long = 0,
    val scope: String = "",
) {
    override fun toString() = "MailAccount(kind=$kind, provider=$provider, host=$imapHost, secret=${if (secret.isEmpty()) "none" else "***"})"
    val label get() = provider
}

data class Provider(val name: String, val imap: String, val smtp: String, val smtpPort: Int, val starttls: Boolean, val domains: Set<String>, val note: String = "")

object Providers {
    val table = listOf(
        Provider("Gmail", "imap.gmail.com", "smtp.gmail.com", 465, false, setOf("gmail.com", "googlemail.com")),
        Provider("iCloud", "imap.mail.me.com", "smtp.mail.me.com", 587, true, setOf("icloud.com", "me.com", "mac.com")),
        Provider("Fastmail", "imap.fastmail.com", "smtp.fastmail.com", 465, false, setOf("fastmail.com", "fastmail.fm")),
        Provider("Yahoo", "imap.mail.yahoo.com", "smtp.mail.yahoo.com", 465, false, setOf("yahoo.com", "ymail.com", "rocketmail.com")),
    )

    val outlook = Provider("Outlook", "outlook.office365.com", "smtp.office365.com", 587, true, emptySet())

    /** Outlook.com and Microsoft 365 take only OAuth for IMAP, so these addresses are offered Microsoft sign-in. */
    val microsoftDomains = setOf("outlook.com", "hotmail.com", "live.com", "msn.com", "outlook.de", "office365.com")

    fun match(address: String): Provider? = table.firstOrNull { address.substringAfterLast('@', "").lowercase() in it.domains }

    fun microsoft(address: String) = address.substringAfterLast('@', "").lowercase() in microsoftDomains

    fun valid(address: String) = MailBuilder.validAddress(address)

    fun account(address: String, secret: String, p: Provider) = MailAccount(
        address = address.trim(), imapHost = p.imap, smtpHost = p.smtp, smtpPort = p.smtpPort, smtpStarttls = p.starttls, secret = secret.filter { !it.isWhitespace() }.ifBlank { secret }, provider = p.name,
    )
}

/** What the lamp shows. A state with no working credentials contributes no tools. */
sealed interface MailState {
    data object Added : MailState
    data object Checking : MailState
    data object Connected : MailState
    data object NeedsSignIn : MailState
    data class Failed(val fault: Fault) : MailState
    data object Offline : MailState
    data object Slow : MailState
    data object Disabled : MailState

    /** The tool block keeps these tools while the account is merely offline or slow, so a flaky network never rewrites it. */
    val hasCredentials get() = when (this) { NeedsSignIn, Disabled -> false; is Failed -> fault != Fault.PasswordRefused && fault != Fault.AppPasswordsOff; else -> true }

    companion object {
        fun of(f: Fault): MailState = when (f) { Fault.Offline -> Offline; Fault.Slow -> Slow; Fault.SignInAgain -> NeedsSignIn; else -> Failed(f) }
        fun parse(s: String): MailState = when {
            s == "Connected" -> Connected; s == "Offline" -> Offline; s == "Slow" -> Slow; s == "NeedsSignIn" -> NeedsSignIn; s == "Disabled" -> Disabled; s == "Checking" -> Checking
            s.startsWith("Failed:") -> Failed(runCatching { Fault.valueOf(s.removePrefix("Failed:")) }.getOrDefault(Fault.Other))
            else -> Added
        }
        fun write(s: MailState): String = when (s) { is Failed -> "Failed:${s.fault}"; else -> s::class.simpleName.orEmpty() }
    }
}

/** A sign-in waiting for the browser to come back. [send] asks for the sending scope too. */
@Serializable
data class PendingSignIn(val state: String, val verifier: String, val provider: String, val address: String, val send: Boolean, val at: Long) {
    override fun toString() = "PendingSignIn(redacted)"
}

/** A tiny string store, so the account and the state can be tested without a phone. */
interface Kv {
    fun get(k: String): String?
    fun put(k: String, v: String)
    fun remove(k: String)
    fun clear()
    fun has(k: String): Boolean = get(k) != null
}

class PrefsKv(ctx: Context, file: String) : Kv {
    private val sp = ctx.getSharedPreferences(file, Context.MODE_PRIVATE)
    override fun get(k: String) = sp.getString(k, null)
    override fun put(k: String, v: String) { sp.edit().putString(k, v).apply() }
    override fun remove(k: String) { sp.edit().remove(k).apply() }
    override fun clear() { sp.edit().clear().apply() }
}

/**
 * The account, sealed with the Keystore key behind Vault in its own preferences file so the backup rules can exclude it by name.
 * A record that cannot be opened (key lost, restored on another phone) reads as signed out.
 */
class MailAuthStore(private val kv: Kv, private val box: SecretBox = VaultBox) {
    constructor(ctx: Context) : this(PrefsKv(ctx, FILE))
    private val json = Json { ignoreUnknownKeys = true }

    /** True when a record exists, even one this phone cannot open. */
    fun present() = kv.has(KEY)
    fun get(): MailAccount? = kv.get(KEY)?.let { runCatching { json.decodeFromString<MailAccount>(box.open(it)) }.getOrNull() }
    fun put(a: MailAccount) { kv.put(KEY, box.seal(json.encodeToString(a))) }
    fun remove() { kv.clear() }

    /** The sign-in in the browser right now. Sealed too: it holds the PKCE verifier. */
    fun putPending(p: PendingSignIn) { kv.put(PENDING, box.seal(json.encodeToString(p))) }
    fun takePending(state: String): PendingSignIn? {
        val p = kv.get(PENDING)?.let { runCatching { json.decodeFromString<PendingSignIn>(box.open(it)) }.getOrNull() } ?: return null
        if (!java.security.MessageDigest.isEqual(p.state.toByteArray(), state.toByteArray())) return null
        kv.remove(PENDING)
        return p
    }

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "mail_auth"
        private const val KEY = "account"
        private const val PENDING = "pending"
    }
}

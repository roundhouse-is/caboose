package app.caboose.mail

import android.content.Context
import app.caboose.data.Late
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.keep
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
    /** The name that signed in for reading, blank when it is [username]. */
    val imapUser: String = "",
    val secret: String = "",
    val provider: String = "Other",
    /** OAuth only: `secret` then holds the access token. All three are sealed with the rest of the record. */
    val oauth: String = "",
    val refresh: String = "",
    val expiresAt: Long = 0,
    val scope: String = "",
    /** The certificates that the person trusted, by host and port, see [HomeMail]. */
    val certs: Map<String, String> = emptyMap(),
) {
    override fun toString() = "MailAccount(kind=$kind, provider=$provider, host=$imapHost, secret=${if (secret.isEmpty()) "none" else "***"})"
    val label get() = provider
}

data class Provider(
    val name: String,
    val imap: String,
    val smtp: String,
    val smtpPort: Int,
    val starttls: Boolean,
    val domains: Set<String>,
    val note: String = "",
    val imapPort: Int = 993,
    val takes: Set<String> = emptySet(),
    val page: String = "",
    val how: String = "",
)

data class UnsupportedService(val name: String, val domains: Set<String>, val takes: Set<String>, val reason: String)

object Providers {
    // Apple Account app-specific password and iCloud servers: https://support.apple.com/en-us/102525
    // Kagi Mail IMAP (993 TLS) and SMTP (465 implicit TLS) on mail.kagimail.com with app password:
    // https://help.kagi.com/kagi/mail/
    val table = listOf(
        Provider("Gmail", "imap.gmail.com", "smtp.gmail.com", 465, false, setOf("gmail.com", "googlemail.com"), takes = setOf("google.com", "googlemail.com")),
        Provider(
            "iCloud", "imap.mail.me.com", "smtp.mail.me.com", 587, true, setOf("icloud.com", "me.com", "mac.com"),
            takes = setOf("icloud.com"),
            page = "https://account.apple.com",
            how = "Sign in, tap Sign-In and Security, then App-Specific Passwords. Make one with the name Caboose and copy it.",
        ),
        Provider(
            "Fastmail", "imap.fastmail.com", "smtp.fastmail.com", 465, false, setOf("fastmail.com", "fastmail.fm"),
            takes = setOf("messagingengine.com"),
            page = "https://app.fastmail.com/settings/security",
            how = "Open the app passwords under Privacy and Security. Make one for mail with the name Caboose and copy it.",
        ),
        Provider(
            "Yahoo", "imap.mail.yahoo.com", "smtp.mail.yahoo.com", 465, false, setOf("yahoo.com", "ymail.com", "rocketmail.com"),
            takes = setOf("yahoodns.net"),
            page = "https://login.yahoo.com/account/security",
            how = "Sign in and tap App password. Make one with the name Caboose and copy it.",
        ),
        Provider(
            "Kagi Mail", "mail.kagimail.com", "mail.kagimail.com", 465, false, setOf("kagimail.com"),
            takes = setOf("kagimail.com"),
            page = "https://kagimail.com",
            how = "Sign in, open Settings, then External Clients. Make an app-specific password with the name Caboose and copy it.",
        ),
    )

    val gmail = table.first()
    val icloud = table.single { it.name == "iCloud" }
    val kagi = table.single { it.name == "Kagi Mail" }
    val outlook = Provider("Outlook", "outlook.office365.com", "smtp.office365.com", 587, true, emptySet())

    /** Outlook.com and Microsoft 365 take only OAuth for IMAP, so these addresses are offered Microsoft sign-in. */
    val microsoftDomains = setOf("outlook.com", "hotmail.com", "live.com", "msn.com", "outlook.de", "office365.com")

    val unsupported = listOf(
        // Proton Mail exposes IMAP/SMTP only via Proton Bridge on desktop: https://proton.me/support/operating-systems-supported-bridge
        UnsupportedService("Proton", setOf("proton.me", "protonmail.com", "protonmail.ch", "pm.me"), setOf("protonmail.ch", "proton.me"), "Proton lets other apps in only through Proton Bridge on a computer."),
        // Tuta has no IMAP or bridge for third-party mail clients: https://tuta.com/blog/desktop-clients-tutanota
        UnsupportedService("Tuta", setOf("tuta.com", "tuta.io", "tutanota.com", "tutanota.de", "tutamail.com", "keemail.me"), setOf("tutanota.de", "tuta.com"), "Tuta lets no other app in."),
        // HEY has no IMAP/SMTP access for third-party clients: https://www.hey.com/faqs/
        UnsupportedService("HEY", setOf("hey.com"), setOf("hey.com"), "HEY lets no other app in."),
    )

    fun domain(address: String): String = address.trim().substringAfterLast('@', "").lowercase()

    fun match(address: String): Provider? = domain(address).let { d -> table.firstOrNull { d in it.domains } }

    fun matchUnsupported(address: String): UnsupportedService? = domain(address).let { d -> unsupported.firstOrNull { d in it.domains } }

    fun microsoft(address: String) = domain(address) in microsoftDomains

    fun valid(address: String) = MailBuilder.validAddress(address)

    /** The same for every way to write one mailbox: case, and at Gmail also dots, a `+` part and `googlemail.com`. Only for comparing. */
    fun key(address: String): String {
        val a = address.trim().lowercase()
        val domain = a.substringAfterLast('@', "")
        return if (domain != "gmail.com" && domain != "googlemail.com") a else a.substringBeforeLast('@').substringBefore('+').replace(".", "") + "@gmail.com"
    }

    /**
     * Finds the name that a server takes, and gives back what [check] found. At iCloud that can be the part before the @, and only for reading:
     * https://support.apple.com/en-us/102525
     */
    suspend fun <T> named(a: MailAccount, check: suspend (MailAccount) -> T): Pair<MailAccount, T> = try { a to check(a) } catch (refused: MailException) {
        if (refused.fault != Fault.PasswordRefused || a.imapHost != icloud.imap || '@' !in a.username) throw refused
        val short = a.copy(imapUser = a.username.substringBeforeLast('@'))
        try { short to check(short) } catch (_: MailException) { throw refused }
    }

    fun account(address: String, secret: String, p: Provider) = MailAccount(
        address = address.trim(), username = MailBuilder.wire(address.trim()), imapHost = p.imap, imapPort = p.imapPort, smtpHost = p.smtp, smtpPort = p.smtpPort, smtpStarttls = p.starttls, secret = secret.filter { !it.isWhitespace() }.ifBlank { secret }, provider = p.name,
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
    val hasCredentials get() = when (this) { NeedsSignIn, Disabled -> false; is Failed -> fault != Fault.PasswordRefused && fault != Fault.AppPasswordsOff && fault != Fault.NeedsAppPassword; else -> true }

    companion object {
        fun of(f: Fault): MailState = when (f) { Fault.Offline -> Offline; Fault.Slow -> Slow; Fault.SignInAgain, Fault.NotConnected -> NeedsSignIn; else -> Failed(f) }
        fun parse(s: String): MailState = when {
            s == "Connected" -> Connected; s == "Offline" -> Offline; s == "Slow" -> Slow; s == "NeedsSignIn" -> NeedsSignIn; s == "Disabled" -> Disabled; s == "Checking" -> Checking
            s.startsWith("Failed:") -> Failed(runCatching { Fault.valueOf(s.removePrefix("Failed:")) }.getOrDefault(Fault.Other))
            else -> Added
        }
        fun write(s: MailState): String = when (s) {
            is Failed -> "Failed:${s.fault.name}"
            Added -> "Added"; Checking -> "Checking"; Connected -> "Connected"; NeedsSignIn -> "NeedsSignIn"; Offline -> "Offline"; Slow -> "Slow"; Disabled -> "Disabled"
        }
    }
}

/** A sign-in waiting for the browser to come back. [send] asks for the sending scope too. [account] is the one signing in again, blank for a new one, which gets [clients]. */
@Serializable
data class PendingSignIn(val state: String, val verifier: String, val provider: String, val address: String, val send: Boolean, val at: Long, val account: String = "", val clients: MailClients = MailClients()) {
    override fun toString() = "PendingSignIn(redacted)"
}

/** A tiny string store, so the account and the state can be tested without a phone. */
interface Kv {
    fun get(k: String): String?
    fun put(k: String, v: String)
    fun remove(k: String)
    fun keys(): Set<String>
    fun has(k: String): Boolean = get(k) != null
}

class PrefsKv(ctx: Context, file: String) : Kv {
    private val sp = ctx.getSharedPreferences(file, Context.MODE_PRIVATE)
    override fun get(k: String) = sp.getString(k, null)
    override fun put(k: String, v: String) { sp.edit().putString(k, v).apply() }
    override fun remove(k: String) { sp.edit().remove(k).apply() }
    override fun keys(): Set<String> = sp.all.keys.toSet()
}

/**
 * One account, sealed with the Keystore key behind Vault in a preferences file of its own so the backup rules can exclude it by name.
 * A record that can never be opened again (key lost, restored on another phone) reads as signed out. One that cannot be opened just now does not.
 */
class MailAuthStore(private val kv: Kv, private val box: SecretBox = VaultBox, id: String = MailKeys.FIRST) {
    private val json = Json { ignoreUnknownKeys = true }
    private val key = MailKeys.auth(id)
    @Volatile private var known: Pair<String, MailAccount>? = null

    /** True when a record exists, even one this phone cannot open. */
    fun present() = kv.has(key)
    /** True when the last look at the record found that this phone can never open it. */
    @Volatile var gone = false; private set
    /** Null when there is no record, and when it does not open: [gone] tells whether for good. */
    fun get(): MailAccount? = late.get(key) ?: kv.get(key)?.let { sealed ->
        val read = box.read(sealed)
        val a = (read as? Opened.Text)?.let { runCatching { json.decodeFromString<MailAccount>(it.plain) }.getOrNull() }
        gone = a == null && read != Opened.NotNow
        if (a != null) known = sealed to a.bare() else if (gone) known = null
        a
    }
    /** The account without its secrets. Remembered, so that lists and tool offers do not ask the Keystore every time. */
    fun who(): MailAccount? {
        val sealed = kv.get(key) ?: return null
        return known?.takeIf { it.first == sealed }?.second ?: get()?.bare()
    }
    private val late = Late<MailAccount> { key, a -> kv.put(key, box.keep(json.encodeToString(a))) }
    @Synchronized fun put(a: MailAccount) = late.put(key, a)
    fun again() = late.again()
    /** [put] for a renewed token. False when the account was removed meanwhile: it must not come back. */
    @Synchronized fun replace(a: MailAccount): Boolean { if (!present()) return false; late.renew(key, a); return true }
    @Synchronized fun remove() { late.drop(key); kv.remove(key); known = null }

    private fun MailAccount.bare() = copy(secret = "", refresh = "")

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "mail_auth"
    }
}

package app.caboose.ui

import app.caboose.mail.AccountKind
import app.caboose.mail.Fault
import app.caboose.mail.Faults
import app.caboose.mail.MailCore
import app.caboose.mail.MailState
import app.caboose.mail.Provider
import app.caboose.mail.Providers
import app.caboose.mail.UnsupportedService
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the connect screen offers for an address. Nothing is offered that cannot work in this build. */
sealed interface AddressRoute {
    data object Invalid : AddressRoute
    data class Known(val provider: Provider) : AddressRoute
    /** Outlook.com and Microsoft 365 take only OAuth, so they are offered Microsoft sign-in. */
    data object Microsoft : AddressRoute
    /** Services that cannot be reached from a phone app (Proton, Tuta, HEY). */
    data class Unsupported(val service: UnsupportedService) : AddressRoute
    data object Other : AddressRoute
}

/** What one mail row shows: a lamp, a text tag, one line and the one action a fault allows, with [again] also a new try. Colour is never the only signal. */
data class MailRowView(val tone: LampTone, val tag: String, val line: String, val action: String? = null, val pulse: Boolean = false, val again: Boolean = false)

object MailLogic {
    /** What a send does, from the level of the send tool ([perm]) and auto mode. [askMailRecipients]: an address found only in mail still asks in auto mode. */
    fun sendLine(perm: String, auto: Boolean, askMailRecipients: Boolean): String = when {
        perm == "auto" -> "Sends without asking, as you chose under Approvals"
        auto && askMailRecipients -> "Auto mode is on: asks only for an address found in mail text"
        auto -> "Auto mode is on: sends without asking"
        else -> "Asks first, unless you allow it for good"
    }

    fun route(address: String): AddressRoute = when {
        !Providers.valid(address.trim()) -> AddressRoute.Invalid
        Providers.microsoft(address.trim()) -> AddressRoute.Microsoft
        else -> Providers.matchUnsupported(address.trim())?.let { AddressRoute.Unsupported(it) }
            ?: Providers.match(address.trim())?.let { AddressRoute.Known(it) }
            ?: AddressRoute.Other
    }

    /** How a mailbox is called in the list: "Mail" while there is one, its address once there are several. */
    fun name(address: String, several: Boolean) = if (several) address.ifBlank { "Mail account" } else "Mail"

    fun ago(now: Long, then: Long): String {
        if (then <= 0) return "not checked yet"
        val m = ((now - then) / 60_000).coerceAtLeast(0)
        return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 1440 -> "${m / 60} h ago"; else -> "${m / 1440} d ago" }
    }

    /** [online]: the phone has a network. A mailbox that did not answer then is said so, and "No connection" is only for a phone that has none. */
    fun rowView(state: MailState, provider: String, checkedAt: Long, now: Long, online: Boolean = Faults.online()): MailRowView = when (state) {
        MailState.Disabled -> MailRowView(LampTone.Grey, "OFF", "Switched off", "Switch on")
        MailState.Checking, MailState.Added -> MailRowView(LampTone.Amber, "CHECKING", "Checking the account", pulse = true)
        MailState.Connected -> MailRowView(LampTone.Green, "CONNECTED", "Checked ${ago(now, checkedAt)}")
        MailState.NeedsSignIn -> MailRowView(LampTone.Amber, "SIGN IN", "$provider needs you to sign in again", "Sign in")
        MailState.Offline -> if (online) MailRowView(LampTone.Amber, "WAITING", "$provider did not answer. Rules resume when it does.", again = true)
            else MailRowView(LampTone.Amber, "OFFLINE", "No connection. Rules resume when it returns.", again = true)
        MailState.Slow -> MailRowView(LampTone.Amber, "SLOW", "$provider asked Caboose to slow down.")
        is MailState.Failed -> when (state.fault) {
            Fault.PasswordRefused -> MailRowView(LampTone.Red, "FAULT", "$provider refused the app password. It may have been revoked.", "Replace password", again = true)
            Fault.AppPasswordsOff -> MailRowView(LampTone.Red, "FAULT", "This account does not let mail apps in with an app password. In an organisation, an administrator can allow it.", "Learn more", again = true)
            Fault.NeedsAppPassword -> MailRowView(LampTone.Red, "FAULT", "$provider wants an app password, not your normal one.", "Replace password", again = true)
            Fault.Cert -> MailRowView(LampTone.Red, "FAULT", "The server's certificate did not check out. Caboose will not connect.")
            Fault.RefusedOnce -> MailRowView(LampTone.Amber, "WAITING", "$provider did not let Caboose in just now. Caboose tries again soon.", again = true)
            else -> MailRowView(LampTone.Amber, "WAITING", "The mail server did not do what Caboose asked. Caboose tries again.", again = true)
        }
    }

    /** [rowView] of one mailbox, which also knows when this phone cannot open what it saved. */
    fun rowView(core: MailCore, now: Long): MailRowView {
        val p = core.store.value; val state = core.state() ?: MailState.NeedsSignIn; val who = core.auth.who(); val silent = core.silent()
        return when {
            // Some servers never say that a password is wrong, so nobody knows whether it is.
            silent != null && !core.lost() && p.shutSince == 0L -> {
                val (hint, act) = if (who?.kind == AccountKind.imap_oauth) "sign in again" to "Sign in" else "try a new password" to "Replace password"
                MailRowView(LampTone.Amber, "WAITING", "${who?.label ?: "The mail server"} has not answered since ${since(silent, now)}. Caboose tries again. If this lasts, $hint.", act, again = true)
            }
            core.lost() -> MailRowView(LampTone.Amber, "SIGN IN", "This phone can no longer open the saved password or sign-in. Add it again.", "Sign in")
            p.shutSince > 0 && state.hasCredentials && state != MailState.Checking -> MailRowView(LampTone.Amber, "WAITING", "This phone cannot open the saved password just now. Caboose tries again.", again = true)
            p.cert != null && state == MailState.Failed(Fault.Cert) -> MailRowView(LampTone.Amber, "NEEDS YOU", p.cert.row)
            else -> rowView(state, who?.label ?: "Mail", p.checkedAt, now)
        }
    }

    /** What the page of a mailbox says while its calendar server does not take the password. */
    fun calendarRefused(since: Long, now: Long) = "The calendar server has refused the app password since ${since(since, now)}. If this lasts, use one that is allowed for calendars too."

    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val dayClock = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)
    private fun since(then: Long, now: Long): String {
        val z = ZoneId.systemDefault(); val t = Instant.ofEpochMilli(then).atZone(z)
        return t.format(if (t.toLocalDate() == Instant.ofEpochMilli(now).atZone(z).toLocalDate()) clock else dayClock)
    }

    /** The password was the problem, so what to do about app passwords helps. */
    val refusals = setOf(Fault.PasswordRefused, Fault.AppPasswordsOff, Fault.NeedsAppPassword)

    const val GMAIL_STEP = "Google makes a password only for Caboose, an app password. You can delete it any time. When you change your Google password it ends, and you make a new one here."
    const val TWO_STEP_URL = "https://myaccount.google.com/signinoptions/two-step-verification"
    const val APP_PASSWORDS_URL = "https://myaccount.google.com/apppasswords"
    const val LEARN_MORE_URL = "https://support.google.com/accounts/answer/185833"
}

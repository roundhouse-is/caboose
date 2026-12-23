package app.caboose.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import app.caboose.mail.Fault
import app.caboose.mail.Faults
import app.caboose.mail.MailException
import app.caboose.mail.MailHub
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * What a sheet knows of the mail that it sends. It is kept with what was typed, so a mail that may have gone out is not offered again without
 * the warning. A sheet that goes while the mail is on its way, as the lock shut or Android ended the app, comes back with that warning too.
 */
internal class MailSent(over: Boolean = false, fault: String = "") {
    /** Nobody knows whether it went out, so it is not sent once more from here. */
    var over by mutableStateOf(over)
        private set
    var fault by mutableStateOf(fault)
    @Volatile private var sending = false

    fun send(ctx: Context, call: JsonObject): String {
        sending = true
        val told = try { MailHub.ops(ctx).send(call) } catch (e: Exception) { if (e !is CancellationException) sending = false; throw e }
        sending = false
        return told
    }
    fun failed(e: Exception, why: String) { over = (e as? MailException)?.fault == Fault.Unsure; fault = why }

    companion object {
        val Saver = listSaver<MailSent, Any>({ if (it.sending) listOf(true, Faults.unsure().message.orEmpty()) else listOf(it.over, it.fault) }, { MailSent(it[0] as Boolean, it[1] as String) })
    }
}

package app.caboose.messages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** Opens the contacts app to pick one entry. [picked] gets its name and number, [failed] a line to show. */
@Composable
internal fun contactPicker(failed: (String) -> Unit, picked: (String, String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launch = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        contact(ctx, uri)?.let { picked(it.first, it.second) } ?: failed("That contact could not be read.")
    }
    return { runCatching { launch.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE)) }.onFailure { failed("No contacts app found. Type the name below.") } }
}

/** Name and number of the picked entry. The picker grants access to that one entry, so no contacts permission is asked. */
private fun contact(ctx: Context, uri: Uri): Pair<String, String>? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { it to c.getString(1).orEmpty() } else null
    }
}.getOrNull()

/** The contacts app with a new entry for [number]. The user saves it there. */
internal fun saveContact(ctx: Context, number: String): Boolean =
    runCatching { ctx.startActivity(Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, number.trim())) }.isSuccess

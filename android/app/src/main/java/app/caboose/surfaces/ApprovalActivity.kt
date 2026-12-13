package app.caboose.surfaces

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.ui.C
import app.caboose.ui.CabooseTheme
import app.caboose.ui.T
import app.caboose.ui.TextAction

/** The whole request, for a tap on the notification rather than on one of its buttons. Leaving it answers nothing. */
class ApprovalActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(Approvals.EXTRA_ID, -1)
        setContent {
            val s by Prefs.get(this).flow.collectAsStateWithLifecycle()
            var waiting by remember { mutableStateOf(Approvals.book.waiting(id)) }
            fun answer(allow: Boolean) { if (Approvals.book.resolve(id, allow)) finish() else waiting = false }
            CabooseTheme(s.theme) {
                AlertDialog(onDismissRequest = { finish() }, containerColor = C.surface,
                    title = { Text(intent.getStringExtra(RUN).orEmpty(), style = T.bold, color = C.text) },
                    text = { Text(if (waiting) intent.getStringExtra(SUMMARY).orEmpty() else "This request has ended. The run went on without it.", style = T.body, color = C.text) },
                    confirmButton = { if (waiting) TextAction(intent.getStringExtra(OK) ?: Approvals.YES) { answer(true) } else TextAction("Close", C.text2) { finish() } },
                    dismissButton = { if (waiting) TextAction("Not now", C.text2) { answer(false) } })
            }
        }
    }

    companion object {
        private const val RUN = "run"
        private const val SUMMARY = "summary"
        private const val OK = "ok"

        fun pending(ctx: Context, id: Int, run: String, summary: String, yes: String): PendingIntent = PendingIntent.getActivity(ctx, id,
            Intent(ctx, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Approvals.EXTRA_ID, id).putExtra(RUN, run).putExtra(SUMMARY, summary).putExtra(OK, yes),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

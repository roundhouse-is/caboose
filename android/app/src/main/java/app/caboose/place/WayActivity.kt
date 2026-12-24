package app.caboose.place

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import app.caboose.folders.Ahead
import app.caboose.folders.LeaveDesk
import app.caboose.share.ShareFiles
import app.caboose.ui.followTo
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * **Directions** in the notice of a booking. The maps app opens, and Caboose follows the way as after **Directions** on the card. Android lets
 * that begin only from the screen, so this one is there for a moment, with nothing on it.
 */
class WayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Made anew, it has done its part.
        if (savedInstanceState != null) return finish()
        lifecycleScope.launch {
            lifecycle.withStarted {}
            // The maps app does not wait for a slow look.
            withTimeoutOrNull(FIND_MS) { LeaveDesk.card(this@WayActivity, intent.getLongExtra(FOLDER, 0), intent.getLongExtra(ENTRY, 0), intent.getStringExtra(KEY).orEmpty()) }?.let { runCatching { followTo(this@WayActivity, it) } }
            intent.data?.let { ShareFiles.start(this@WayActivity, Intent(Intent.ACTION_VIEW, it), false) }
            finish()
        }
    }

    companion object {
        private const val FOLDER = "folder"; private const val ENTRY = "entry"; private const val KEY = "key"
        private const val FIND_MS = 2_000L
        /** [map] is what the maps app gets, [o] the booking. */
        fun of(ctx: Context, map: Intent, o: Ahead.One): Intent = Intent(ctx, WayActivity::class.java).setAction(Intent.ACTION_VIEW).setData(map.data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(FOLDER, o.card.folderId).putExtra(ENTRY, o.card.entryId).putExtra(KEY, o.key)
    }
}

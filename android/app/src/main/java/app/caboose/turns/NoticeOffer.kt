package app.caboose.turns

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.suggestions.SuggestionContext
import app.caboose.suggestions.SuggestionKind
import app.caboose.suggestions.SuggestionRules
import app.caboose.suggestions.SuggestionSurface
import app.caboose.ui.SuggestionCard
import app.caboose.work.Notif

/** Offered once from the suggestion ledger when the person is back from leaving an answer, with the reason before the system question. */
@Composable
fun NoticeOffer() {
    val ctx = LocalContext.current
    val relevant by Away.offer.collectAsStateWithLifecycle()
    val s by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Away.offer.value = false }
    if (!relevant) return
    val now = System.currentTimeMillis()
    val context = SuggestionContext(
        suggestionsEnabled = s.suggestionsOn,
        relevant = true,
        alreadySetUp = Notif.canPost(ctx),
        canWork = Build.VERSION.SDK_INT >= 33,
        isNewestAnswer = true,
        hasCompletedFirstAnswer = true,
        temporary = false,
        surface = SuggestionSurface.Chat,
    )
    val decision = SuggestionRules.evaluate(s.suggestionLedger, SuggestionKind.Notices, context, now)
    LaunchedEffect(relevant, decision.shown) {
        if (!decision.shown) Away.offer.value = false
        else if (decision.countsAsNewOffer) Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.recordShown(SuggestionKind.Notices.id, now, "", "")) }
    }
    if (!decision.shown) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SuggestionCard(
            line = "You can leave while an answer is written. Shall Caboose tell you when it is ready?",
            button = "Tell me",
            onAccept = {
                Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.accept(SuggestionKind.Notices.id, System.currentTimeMillis(), "", "")) }
                Away.offer.value = false
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onDecline = {
                Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.decline(SuggestionKind.Notices.id, System.currentTimeMillis(), "", "")) }
                Away.offer.value = false
            },
        )
    }
}

package app.caboose.turns

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.ui.C
import app.caboose.ui.T
import app.caboose.ui.TextAction

/** Asked when the user is back from having left an answer, which is when they know what it is for. Once, whatever they do with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoticeOffer() {
    val show by Away.offer.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Away.offer.value = false }
    if (!show) return
    LaunchedEffect(Unit) { Away.offered() }
    Column(Modifier.fillMaxWidth().background(C.surface2).padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
        Text("You can leave while an answer is written. Shall Caboose tell you when it is ready?", style = T.small, color = C.text)
        FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TextAction("Tell me") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
            TextAction("No thanks", C.text2) { Away.offer.value = false }
        }
    }
}

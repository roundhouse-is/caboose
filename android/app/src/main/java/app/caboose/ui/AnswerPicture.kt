package app.caboose.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.caboose.agent.PageReading

/** A picture from a page that the phone kept, under the paragraph that uses it. */
@Composable
internal fun AnswerPicture(b: Block.Picture, fallback: @Composable () -> Unit) {
    val kept = remember(b.src) { PageReading.picture(b.src) }
    val image = remember(kept) { kept?.jpeg?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    if (kept == null || image == null) { fallback(); return }
    var open by remember { mutableStateOf(false) }
    val kind = kept.kind.replaceFirstChar { it.uppercase() }.ifBlank { "Picture" }
    val words = kept.say.ifBlank { kept.detail }.ifBlank { b.alt }
    val label = "$kind from ${kept.host}, described by your server: $words"
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label }.clickable { open = true }
        .background(C.surface, RoundedCornerShape(14.dp)).border(2.dp, C.line, RoundedCornerShape(14.dp))) {
        Box(Modifier.fillMaxWidth().padding(10.dp).border(2.dp, C.line, RoundedCornerShape(8.dp)).padding(2.dp)) {
            Image(image, contentDescription = null, modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
        }
        Text("$kind from ${kept.host} · described by your server", style = T.small, color = C.text2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp))
    }
    if (open) Dialog(onDismissRequest = { open = false }) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable { open = false }, contentAlignment = Alignment.Center) {
            Image(image, contentDescription = label, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

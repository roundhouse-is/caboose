package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.Memory
import java.text.SimpleDateFormat
import java.util.*

internal fun whenLabel(t: Long): String {
    val now = Calendar.getInstance(); val c = Calendar.getInstance().apply { timeInMillis = t }
    return when {
        now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) && now.get(Calendar.YEAR) == c.get(Calendar.YEAR) -> SimpleDateFormat("HH:mm", Locale.ENGLISH).format(Date(t))
        else -> SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date(t))
    }
}

/** A date for a file, never a clock time, with no break inside it so the year does not stand alone on a line. */
internal fun dateLabel(t: Long): String = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(t)).replace(' ', '\u00A0')

@Composable
fun Empty(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArchMark(48.dp)
        Display(title, 28, modifier = Modifier.padding(top = 6.dp), align = TextAlign.Center)
        Text(body, style = T.small, color = C.text2, textAlign = TextAlign.Center)
    }
}

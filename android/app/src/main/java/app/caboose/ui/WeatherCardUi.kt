package app.caboose.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.caboose.agent.ToolStep
import app.caboose.weather.Sky
import app.caboose.weather.WeatherCard
import app.caboose.weather.WeatherTool
import app.caboose.weather.WeatherWords
import java.time.Instant

/** The icon of a sky code. Decoration: the words say the same. */
private fun skyIcon(code: String?): ImageVector {
    val b = Sky.base(code)
    return when {
        "thunder" in b -> Ic.Thunder
        "snow" in b || "sleet" in b -> Ic.Snow
        "rain" in b -> Ic.Rain
        b == "fog" -> Ic.Fog
        b == "clearsky" || b == "fair" -> if (code.orEmpty().endsWith("_night")) Ic.Moon else Ic.Sun
        else -> Ic.Cloud
    }
}

/** The space between a word and its number. A narrow part breaks a line elsewhere. */
private val NUMBER = Regex("(\\p{L}) (?=\\d)")

/**
 * The weather card under an answer and in Live, drawn from the numbers of the step. Read as one sentence, then the row that opens and
 * the source, which opens the step details. In a [talk] of Live the source stands beside the time and opens nothing, and today, rain and wind
 * share a row, so the card is a third lower. See docs/design/weather.md.
 */
@Composable
fun WeatherCardView(card: WeatherCard, steps: List<ToolStep> = emptyList(), live: Boolean = false, talk: Boolean = false, modifier: Modifier = Modifier) {
    val hour24 = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
    val l = remember(card, hour24) { WeatherWords.card(card, Instant.now(), hour24) }
    val said = remember(card, hour24) { WeatherWords.spoken(card, Instant.now(), hour24) }
    val big = bigText()
    var open by rememberSaveable(card.at) { mutableStateOf(false) }
    var details by rememberSaveable(card.at) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("weather-card").clip(CardShape).background(C.surface).border(1.dp, C.edge, CardShape).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said }) {
            val time = if (talk) l.source else l.asOf
            if (big) { Stencil(l.head); Text(time, style = T.small, color = C.text2) }
            else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Stencil(l.head, modifier = Modifier.weight(1f)); Text(time, style = T.small, color = C.text2) }
            val focus = remember(card) { WeatherWords.focusDay(card) }
            val icon = @Composable { Icon(skyIcon(if (focus != null) focus.sky else card.now.sky), null, Modifier.size(if (big) 36.dp else 30.dp), tint = C.text) }
            val temp = @Composable { Text(l.temp, style = T.display(if (big) 48 else 40), color = C.text) }
            val words = @Composable {
                Column {
                    if (l.sky.isNotEmpty()) Text(l.sky, style = T.body.copy(fontWeight = FontWeight.SemiBold), color = C.text)
                    if (l.feels.isNotEmpty()) Text(l.feels, style = T.small, color = C.text2)
                }
            }
            if (big) Column(Modifier.padding(vertical = 8.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { icon(); temp() }; words() }
            else Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { icon(); temp(); words() }
            Rule()
            val rows = listOf(l.dayLabel to l.today, l.rainLabel to l.rain, "Wind" to l.wind)
            val labelWidth = when {
                l.dayLabel.length > 6 -> 104.dp
                l.dayLabel.length > 5 -> 84.dp
                else -> 72.dp
            }
            if (talk && !big) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rows.forEachIndexed { i, (label, value) -> Column(Modifier.weight(if (i == 0) 1.5f else 1f)) { Text(label, style = T.small, color = C.text2); Text(value.replace(NUMBER, "$1\u00A0"), style = T.bold, color = C.text) } }
                }
                Rule()
            } else rows.forEach { (label, value) -> WeatherRow(label, value, big, labelWidth) }
        }
        if (l.hours.isNotEmpty() || l.days.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically) {
                Text(l.more, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text, modifier = Modifier.weight(1f))
                Icon(if (open) Ic.Down else Ic.Chevron, null, Modifier.size(18.dp), tint = C.text2)
            }
            AnimatedVisibility(open) { Column(Modifier.padding(bottom = 6.dp)) { Hours(l, big); Days(l, big) } }
            if (!talk) Rule()
        }
        if (!talk) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClickLabel = if (details) "Hide the step" else "Show the step") { details = !details },
            verticalAlignment = Alignment.CenterVertically) {
            Text(l.credit, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
            Text(if (details) "hide" else "show", style = T.small, color = C.text3)
        }
        if (details && steps.isNotEmpty()) {
            StepsView(steps, startOpen = true, live = live)
            Text(WeatherWords.LINK, style = T.mono, color = C.text2, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun WeatherRow(label: String, value: String, big: Boolean, labelWidth: Dp) {
    if (big) Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = T.small, color = C.text2); Text(value, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
    } else Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.body, color = C.text2, modifier = Modifier.width(labelWidth)); Text(value, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
    }
    Rule()
}

@Composable
private fun ColumnScope.Hours(l: WeatherWords.Lines, big: Boolean) {
    if (l.hours.isEmpty()) return
    Stencil(l.hoursLabel, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
    if (big) l.hours.forEach { h ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(h.time, style = T.body, color = C.text2, modifier = Modifier.weight(1f)); Text(h.temp, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text, modifier = Modifier.weight(1f))
            Text(h.rain, style = T.body, color = C.text2, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        Rule()
    } else l.hours.chunked(6).forEachIndexed { rowIndex, chunk ->
        Row(Modifier.fillMaxWidth().padding(top = if (rowIndex > 0) 8.dp else 0.dp)) {
            chunk.forEach { h ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(h.time, style = T.small, color = C.text2); Text(h.temp, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text); Text(h.rain, style = T.small, color = C.text2)
                }
            }
            repeat(6 - chunk.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ColumnScope.Days(l: WeatherWords.Lines, big: Boolean) {
    if (l.days.isEmpty()) return
    Stencil("Coming days", modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    l.days.forEachIndexed { i, d ->
        if (big) Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(d.day, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
            if (d.sky.isNotEmpty()) Text(d.sky, style = T.body, color = C.text)
            Text(d.temps, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text); Text(d.more, style = T.small, color = C.text2)
        } else Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(d.day, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text, modifier = Modifier.width(66.dp))
            Column(Modifier.weight(1f)) { if (d.sky.isNotEmpty()) Text(d.sky, style = T.body, color = C.text); Text(d.more, style = T.small, color = C.text2) }
            Spacer(Modifier.width(8.dp)); Text(d.temps, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
        }
        // The foot draws its own line under the last day.
        if (i < l.days.lastIndex) Rule()
    }
}

/** The card of these steps, when the weather was asked and answered. */
fun weatherOf(steps: List<ToolStep>): WeatherCard? = WeatherTool.cardOf(steps)

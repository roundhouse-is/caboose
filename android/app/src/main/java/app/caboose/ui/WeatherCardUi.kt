package app.caboose.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.agent.ToolStep
import app.caboose.weather.Sky
import app.caboose.weather.Units
import app.caboose.weather.WeatherCard
import app.caboose.weather.WeatherTool
import app.caboose.weather.WeatherWords
import java.time.Instant
import java.time.ZoneId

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
private val PanelShape = RoundedCornerShape(10.dp)
private val METRIC_OPTIONS = listOf("Temperature", "Rain", "Wind")

private fun metricOf(label: String): WeatherWords.Metric = when (label) {
    "Rain" -> WeatherWords.Metric.RAIN
    "Wind" -> WeatherWords.Metric.WIND
    else -> WeatherWords.Metric.TEMP
}

private fun labelOf(metric: WeatherWords.Metric): String = when (metric) {
    WeatherWords.Metric.TEMP -> "Temperature"
    WeatherWords.Metric.RAIN -> "Rain"
    WeatherWords.Metric.WIND -> "Wind"
}

/**
 * The weather card under an answer and in Live, drawn from the numbers of the step. Read as one sentence, then the row that opens
 * Proposal A (metric switch, Next hours on Today cards, and 6 coming days with inline day timelines), and the source row that opens
 * step details. In a [talk] of Live the source stands beside the time and opens nothing, and today, rain and wind share a row.
 */
@Composable
fun WeatherCardView(card: WeatherCard, steps: List<ToolStep> = emptyList(), live: Boolean = false, talk: Boolean = false, modifier: Modifier = Modifier) {
    val hour24 = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val zone = remember(card.zone) { WeatherWords.zoneOf(card) }
    val l = remember(card, hour24) { WeatherWords.card(card, Instant.now(), hour24) }
    val said = remember(card, hour24) { WeatherWords.spoken(card, Instant.now(), hour24) }
    val focus = remember(card) { WeatherWords.focusDay(card) }
    val big = bigText()
    val still = reducedMotion()
    var open by rememberSaveable(card.at) { mutableStateOf(false) }
    var details by rememberSaveable(card.at) { mutableStateOf(false) }
    // Metric resets on fresh card open and stays active while mounted.
    var metric by remember(card.at) { mutableStateOf(WeatherWords.Metric.TEMP) }
    var openDay by rememberSaveable(card.at) { mutableStateOf(focus?.takeIf { it.steps.isNotEmpty() }?.date) }
    var showAllFor by remember(card.at) { mutableStateOf<String?>(null) }
    var pendingFocusDay by remember(card.at) { mutableStateOf<String?>(null) }
    val focusRequesters = remember(card.at, card.days) {
        val map = HashMap<String, FocusRequester>(card.days.size)
        for (d in card.days) {
            if (d.date !in map) map[d.date] = FocusRequester()
        }
        map
    }

    LaunchedEffect(pendingFocusDay) {
        val target = pendingFocusDay ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { focusRequesters[target]?.requestFocus() }
        pendingFocusDay = null
    }

    val hasExpandable = card.hours.isNotEmpty() || card.days.isNotEmpty() || card.today.steps.isNotEmpty() || card.focusHours.isNotEmpty()
    Column(modifier.fillMaxWidth().testTag("weather-card").clip(CardShape).background(C.surface).border(1.dp, C.edge, CardShape).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said }) {
            val time = if (talk) l.source else l.asOf
            if (big) {
                WeatherHeading(l.head)
                Text(time, style = T.small, color = C.text2)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WeatherHeading(l.head, modifier = Modifier.weight(1f))
                    Text(time, style = T.small, color = C.text2)
                }
            }
            val icon = @Composable { Icon(skyIcon(focus?.sky ?: card.now.sky), null, Modifier.size(if (big) 30.dp else 28.dp), tint = C.text) }
            val temp = @Composable { Text(l.temp, style = T.display(if (big) 48 else 40), color = C.text) }
            val words = @Composable {
                Column {
                    if (l.sky.isNotEmpty()) Text(l.sky, style = T.body.copy(fontWeight = FontWeight.SemiBold), color = C.text)
                    if (l.feels.isNotEmpty()) Text(l.feels, style = T.small, color = C.text2)
                }
            }
            if (big) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { icon(); temp() }
                    words()
                }
            } else {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { icon(); temp(); words() }
            }
            Rule()
            if (talk && !big) {
                LiveSummaryRow(card, focus, l)
                Rule()
            } else {
                val labelWidth = when {
                    l.dayLabel.length > 6 -> 104.dp
                    l.dayLabel.length > 5 -> 84.dp
                    else -> 72.dp
                }
                WeatherRow(l.dayLabel, l.today, big, labelWidth)
                WeatherRow(l.rainLabel, l.rain, big, labelWidth)
                WeatherRow("Wind", l.wind, big, labelWidth)
            }
        }
        if (hasExpandable) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button) { open = !open }
                    .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(l.more, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text, modifier = Modifier.weight(1f))
                Icon(Ic.Chevron, null, Modifier.size(18.dp).rotate(if (open) 90f else 0f), tint = C.text2)
            }
            AnimatedVisibility(
                visible = open,
                enter = if (still) EnterTransition.None else fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = if (still) ExitTransition.None else fadeOut(tween(140)) + shrinkVertically(tween(180)),
            ) {
                ExpandedWeather(
                    card = card,
                    focus = focus,
                    zone = zone,
                    hour24 = hour24,
                    big = big,
                    still = still,
                    metric = metric,
                    onMetric = { metric = it },
                    openDay = openDay,
                    onToggleDay = { date ->
                        if (openDay == date) {
                            openDay = null
                            if (showAllFor == date) showAllFor = null
                        } else {
                            openDay = date
                            showAllFor = null
                        }
                    },
                    showAllFor = showAllFor,
                    onShowAll = { showAllFor = it },
                    onCollapseDay = { date ->
                        openDay = null
                        showAllFor = null
                        pendingFocusDay = date
                    },
                    focusRequesters = focusRequesters,
                )
            }
            if (!talk) Rule()
        }
        if (!talk) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing()
                    .clickable(role = Role.Button, onClickLabel = if (details) "Hide the step" else "Show the step") { details = !details },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(l.credit, style = T.small, color = C.text2, modifier = Modifier.weight(1f))
                Text(if (details) "hide" else "show", style = T.small, color = C.text3)
            }
        }
        if (details && steps.isNotEmpty()) {
            StepsView(steps, startOpen = true, live = live)
            Text(WeatherWords.LINK, style = T.mono, color = C.text2, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun LiveSummaryRow(card: WeatherCard, focus: WeatherCard.Day?, l: WeatherWords.Lines) {
    val targetDay = focus ?: card.today
    val targetMm = WeatherWords.effectiveMm(targetDay)
    val bothRain = targetDay.chance != null && targetMm != null
    val rainLine1 = if (bothRain) "${targetDay.chance}% chance" else l.rain
    val rainLine2 = if (bothRain) card.units.rain(targetMm!!) else ""
    val todayLine1 = "High ${card.units.temp(targetDay.high)}°"
    val todayLine2 = "Low ${card.units.temp(targetDay.low)}°"
    val windParts = l.wind.split(", ", limit = 2)
    val windLine1 = windParts.first()
    val windLine2 = windParts.getOrNull(1).orEmpty()

    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LiveCell(l.dayLabel, todayLine1, todayLine2, Modifier.weight(1.25f))
        LiveCell(l.rainLabel, rainLine1, rainLine2, Modifier.weight(1.1f))
        LiveCell("Wind", windLine1, windLine2, Modifier.weight(1f))
    }
}

@Composable
private fun LiveCell(label: String, primary: String, secondary: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = T.small, color = C.text2)
        Text(primary.replace(NUMBER, "$1\u00A0"), style = T.bold, color = C.text)
        if (secondary.isNotEmpty()) Text(secondary.replace(NUMBER, "$1\u00A0"), style = T.small, color = C.text2)
    }
}

@Composable
private fun WeatherRow(label: String, value: String, big: Boolean, labelWidth: androidx.compose.ui.unit.Dp) {
    if (big) Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = T.small, color = C.text2)
        Text(value, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
    } else Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.body, color = C.text2, modifier = Modifier.width(labelWidth))
        Text(value, style = T.body.copy(fontWeight = FontWeight.Bold), color = C.text)
    }
    Rule()
}

@Composable
private fun ExpandedWeather(
    card: WeatherCard,
    focus: WeatherCard.Day?,
    zone: ZoneId,
    hour24: Boolean,
    big: Boolean,
    still: Boolean,
    metric: WeatherWords.Metric,
    onMetric: (WeatherWords.Metric) -> Unit,
    openDay: String?,
    onToggleDay: (String) -> Unit,
    showAllFor: String?,
    onShowAll: (String) -> Unit,
    onCollapseDay: (String) -> Unit,
    focusRequesters: Map<String, FocusRequester>,
) {
    val allLegacyDays = remember(card) { card.days.isNotEmpty() && card.days.all { it.steps.isEmpty() } }
    val anyLegacyHiddenAmount = remember(card) { card.days.any { it.chance != null && it.amountMm == null && it.steps.isEmpty() } }
    val rainDays = remember(card, focus) { if (focus == null) listOf(card.today) + card.days else card.days }
    val amountOnlyRegion = remember(rainDays) { rainDays.none { it.chance != null } && rainDays.any { WeatherWords.effectiveMm(it) != null } }

    val showHoursBlock = focus == null || (focus.steps.isEmpty() && card.focusHours.isNotEmpty())
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp)) {
        Segmented(
            options = METRIC_OPTIONS,
            selected = labelOf(metric),
            modifier = Modifier.padding(bottom = 10.dp),
            proportional = true,
        ) { picked -> onMetric(metricOf(picked)) }

        Crossfade(
            targetState = metric,
            animationSpec = tween(if (still) 0 else 220),
            label = "weather-metric",
        ) { activeMetric ->
            Column(Modifier.fillMaxWidth()) {
                if (activeMetric == WeatherWords.Metric.RAIN && amountOnlyRegion) {
                    Text("Chance not given here.", style = T.small, color = C.text3, modifier = Modifier.padding(bottom = 8.dp))
                }
                if (allLegacyDays) {
                    val note = if (anyLegacyHiddenAmount) {
                        "Step timelines were not saved in this older forecast. Amount was not stored alongside chance."
                    } else {
                        "Step timelines were not saved in this older forecast."
                    }
                    Text(note, style = T.small, color = C.text3, modifier = Modifier.padding(bottom = 8.dp))
                }
                if (showHoursBlock) {
                    NextHoursSection(card, focus, zone, hour24, activeMetric, big)
                }
                if (card.days.isNotEmpty()) {
                    ComingDaysSection(
                        card = card,
                        zone = zone,
                        hour24 = hour24,
                        metric = activeMetric,
                        big = big,
                        openDay = openDay,
                        onToggleDay = onToggleDay,
                        showAllFor = showAllFor,
                        onShowAll = onShowAll,
                        onCollapseDay = onCollapseDay,
                        focusRequesters = focusRequesters,
                        topGap = showHoursBlock && (card.today.steps.isNotEmpty() || card.hours.isNotEmpty() || card.focusHours.isNotEmpty()),
                    )
                }
            }
        }
    }
}

@Composable
private fun NextHoursSection(card: WeatherCard, focus: WeatherCard.Day?, zone: ZoneId, hour24: Boolean, metric: WeatherWords.Metric, big: Boolean) {
    val nextSteps = remember(card, focus) { if (focus == null) WeatherWords.nextTodaySteps(card) else emptyList() }
    if (nextSteps.isNotEmpty()) {
        val label = "Next hours · ${WeatherWords.cadenceLabel(nextSteps)}"
        WeatherHeading(label, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp).semantics { heading() })
        StepRows(nextSteps, zone, hour24, metric, card.units, big)
        return
    }
    val legacyHours = if (focus == null) card.hours else card.focusHours
    if (legacyHours.isEmpty()) return
    val headingText = if (focus == null) "Next hours" else "${WeatherWords.dayShortText(focus.date)} · Hourly"
    WeatherHeading(headingText, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp).semantics { heading() })
    if (metric == WeatherWords.Metric.WIND) {
        Text("Hourly wind was not saved in this older forecast.", style = T.small, color = C.text3, modifier = Modifier.padding(bottom = 4.dp))
        return
    }
    val tempMin = legacyHours.minOf { it.temp }
    val tempMax = legacyHours.maxOf { it.temp }
    val useChance = legacyHours.any { it.chance != null }
    val maxMm = legacyHours.maxOf { it.mm }
    val timeFmt = remember(hour24) {
        java.time.format.DateTimeFormatter.ofPattern(if (hour24) "HH:mm" else "h a", java.util.Locale.ENGLISH)
    }
    legacyHours.forEachIndexed { idx, h ->
        if (idx > 0) Rule()
        val time = timeFmt.format(Instant.ofEpochMilli(h.at).atZone(zone))
        val (barStart, barEnd) = when (metric) {
            WeatherWords.Metric.TEMP -> WeatherWords.barRange(h.temp, h.temp, tempMin, tempMax)
            WeatherWords.Metric.RAIN -> 0f to WeatherWords.rainFill(h.chance, if (h.chance != null) null else h.mm, useChance, maxMm, floorMm = 1.0)
            WeatherWords.Metric.WIND -> 0f to 0f
        }
        val primary = when (metric) {
            WeatherWords.Metric.TEMP -> "${card.units.temp(h.temp)}°"
            WeatherWords.Metric.RAIN -> h.chance?.let { "$it%" } ?: card.units.rain(h.mm)
            WeatherWords.Metric.WIND -> ""
        }
        val spoken = buildString {
            append(time)
            Sky.words(h.sky)?.let { append(", ").append(it) }
            when (metric) {
                WeatherWords.Metric.TEMP -> append(", ${card.units.temp(h.temp)} degrees.")
                WeatherWords.Metric.RAIN -> append(", ").append(
                    WeatherWords.rainStepSpoken(h.chance, if (h.chance != null) null else h.mm, card.units, WeatherWords.rainKind(h.sky).lowercase()),
                ).append(".")
                WeatherWords.Metric.WIND -> append(".")
            }
        }
        CompactStepRow(time, h.sky, barStart, barEnd, primary, "", "", big, isRange = false, spoken = spoken)
    }
}

@Composable
private fun ComingDaysSection(
    card: WeatherCard,
    zone: ZoneId,
    hour24: Boolean,
    metric: WeatherWords.Metric,
    big: Boolean,
    openDay: String?,
    onToggleDay: (String) -> Unit,
    showAllFor: String?,
    onShowAll: (String) -> Unit,
    onCollapseDay: (String) -> Unit,
    focusRequesters: Map<String, FocusRequester>,
    topGap: Boolean,
) {
    val u = card.units
    val ctx = LocalContext.current
    val fontScale = LocalConfiguration.current.fontScale.coerceAtLeast(1f)
    val tempMin = remember(card.days) { card.days.minOf { it.low } }
    val tempMax = remember(card.days) { card.days.maxOf { it.high } }
    val useRainChance = remember(card.days) { card.days.any { it.chance != null } }
    val maxRainMm = remember(card.days) { card.days.mapNotNull { WeatherWords.effectiveMm(it) }.maxOrNull() ?: 0.0 }
    val windScale = remember(card.days, u) { WeatherWords.windScale(card.days.map { it.wind }, u) }

    val hint = when (metric) {
        WeatherWords.Metric.TEMP -> "${u.temp(tempMin)}° to ${u.temp(tempMax)}° span"
        WeatherWords.Metric.RAIN -> if (useRainChance) "chance and total" else ""
        WeatherWords.Metric.WIND -> "peak wind"
    }

    val captionMod = Modifier.fillMaxWidth().padding(top = if (topGap) 12.dp else 2.dp, bottom = 4.dp)
    if (big) {
        Column(captionMod, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            WeatherHeading("Coming days", modifier = Modifier.semantics { heading() })
            if (hint.isNotEmpty()) {
                Text(hint, style = T.small, color = C.text3)
            }
        }
    } else {
        Row(
            captionMod,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WeatherHeading("Coming days", modifier = Modifier.semantics { heading() })
            if (hint.isNotEmpty()) {
                Text(hint, style = T.small, color = C.text3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
    }

    card.days.forEachIndexed { idx, d ->
        val hasSteps = d.steps.isNotEmpty()
        val isOpen = hasSteps && openDay == d.date
        val fr = focusRequesters.getValue(d.date)
        val (barStart, barEnd) = when (metric) {
            WeatherWords.Metric.TEMP -> WeatherWords.barRange(d.low, d.high, tempMin, tempMax)
            WeatherWords.Metric.RAIN -> 0f to WeatherWords.rainFill(d.chance, WeatherWords.effectiveMm(d), useRainChance, maxRainMm, floorMm = 5.0)
            WeatherWords.Metric.WIND -> 0f to WeatherWords.windFill(d.wind, windScale, u)
        }
        val dayName = WeatherWords.dayShortText(d.date)
        val effMm = WeatherWords.effectiveMm(d)
        val skyOrKind = when (metric) {
            WeatherWords.Metric.RAIN -> WeatherWords.rainKind(d.sky)
            else -> Sky.words(d.sky).orEmpty().replaceFirstChar { it.uppercaseChar() }
        }
        val primaryValue = when (metric) {
            WeatherWords.Metric.TEMP -> "${u.temp(d.high)}° / ${u.temp(d.low)}°"
            WeatherWords.Metric.RAIN -> when {
                d.chance != null -> "${d.chance}% chance"
                effMm != null -> u.rain(effMm)
                else -> "Not given"
            }
            WeatherWords.Metric.WIND -> "${u.wind(d.wind)} ${u.speed}"
        }
        val secondaryValue = when (metric) {
            WeatherWords.Metric.TEMP -> ""
            WeatherWords.Metric.RAIN -> if (d.chance != null && effMm != null) u.rain(effMm) else ""
            WeatherWords.Metric.WIND -> d.gust?.let { "gusts ${u.wind(it)}" }.orEmpty()
        }
        val bigDetail = when (metric) {
            WeatherWords.Metric.TEMP -> skyOrKind
            WeatherWords.Metric.RAIN -> when {
                d.chance != null && effMm != null -> "${WeatherWords.rainKind(d.sky)}: Chance ${d.chance}% · Amount ${u.rain(effMm)}"
                d.chance != null -> "${WeatherWords.rainKind(d.sky)}: ${d.chance}% chance"
                effMm != null -> "${WeatherWords.rainKind(d.sky)}: ${u.rain(effMm)}"
                else -> "${WeatherWords.rainKind(d.sky)}: Not given"
            }
            WeatherWords.Metric.WIND -> listOfNotNull(
                skyOrKind.takeIf { it.isNotEmpty() },
                d.gust?.let { "Gusts: ${u.wind(it)} ${u.speed}" },
            ).joinToString(" · ")
        }
        val spoken = WeatherWords.dayRowSpoken(d, metric, u, hasSteps)

        if (idx > 0 && !isOpen) Rule()
        val rowMod = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let { m ->
                if (isOpen) m.clip(PanelShape).background(C.surface2).border(1.dp, C.edge, PanelShape) else m
            }
            .let { m ->
                if (hasSteps) {
                    m.focusRing()
                        .focusRequester(fr)
                        .focusProperties { if (listens(ctx)) canFocus = true }
                        .clickable(role = Role.Button) { onToggleDay(d.date) }
                        .semantics(mergeDescendants = true) {
                            stateDescription = if (isOpen) "Expanded" else "Collapsed"
                            contentDescription = spoken
                        }
                } else {
                    m.clearAndSetSemantics {
                        contentDescription = spoken
                    }
                }
            }
            .padding(horizontal = if (isOpen) 10.dp else 0.dp, vertical = 7.dp)

        if (big) {
            Box(rowMod) {
                Column(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(skyIcon(d.sky), null, Modifier.size(24.dp), tint = C.text2)
                        Text(dayName, style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                        Text(
                            if (metric == WeatherWords.Metric.RAIN && d.chance != null) "${d.chance}%" else primaryValue,
                            style = T.bold,
                            color = C.text,
                        )
                        if (hasSteps) Icon(Ic.Chevron, null, Modifier.size(16.dp).rotate(if (isOpen) -90f else 0f), tint = C.text3)
                    }
                    if (bigDetail.isNotEmpty()) Text(bigDetail, style = T.small, color = C.text2)
                    MonoBar(barStart, barEnd, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            Box(rowMod) {
                Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(skyIcon(d.sky), null, Modifier.size(18.dp), tint = C.text2)
                    Text(dayName, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text, maxLines = 1, modifier = Modifier.width(52.dp * fontScale))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (skyOrKind.isNotEmpty()) Text(skyOrKind, style = T.small, color = C.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MonoBar(barStart, barEnd, modifier = Modifier.fillMaxWidth())
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(primaryValue, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text, maxLines = 1)
                        if (secondaryValue.isNotEmpty()) Text(secondaryValue, style = T.small, color = C.text2, maxLines = 1)
                    }
                    if (hasSteps) Icon(Ic.Chevron, null, Modifier.size(14.dp).rotate(if (isOpen) -90f else 0f), tint = C.text3)
                }
            }
        }

        if (isOpen) {
            Spacer(Modifier.height(4.dp))
            DayTimelinePanel(
                day = d,
                zone = zone,
                hour24 = hour24,
                metric = metric,
                units = u,
                big = big,
                showAll = showAllFor == d.date,
                onShowAll = { onShowAll(d.date) },
                onCollapse = { onCollapseDay(d.date) },
            )
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun DayTimelinePanel(
    day: WeatherCard.Day,
    zone: ZoneId,
    hour24: Boolean,
    metric: WeatherWords.Metric,
    units: Units,
    big: Boolean,
    showAll: Boolean,
    onShowAll: () -> Unit,
    onCollapse: () -> Unit,
) {
    val win = remember(day.steps, zone, showAll) { WeatherWords.dayWindow(day.steps, zone, showAll) }
    val divider = remember(day.steps, zone, hour24) { WeatherWords.sixHourDivider(day.steps, zone, hour24) }
    val header = remember(day) { WeatherWords.timelineHeader(day) }
    val headerSpoken = remember(day) { WeatherWords.timelineHeaderSpoken(day) }
    val meta = remember(win, zone, hour24) {
        when {
            win.truncated && win.hourly.isNotEmpty() -> "${WeatherWords.stepTime(win.hourly.first(), zone, hour24)} to ${WeatherWords.stepTime(win.hourly.last(), zone, hour24)}"
            win.hourly.isEmpty() && win.sixHour.isNotEmpty() -> "${win.sixHour.size} blocks"
            else -> ""
        }
    }
    val dayShort = remember(day.date) { WeatherWords.dayShortText(day.date) }
    val daySpoken = remember(day.date) { WeatherWords.daySpokenText(day.date) }

    Column(
        Modifier.fillMaxWidth()
            .clip(PanelShape)
            .background(C.surface2)
            .border(1.dp, C.edge, PanelShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (big) {
            Column(Modifier.padding(bottom = 4.dp)) {
                WeatherHeading(header, modifier = Modifier.semantics { heading(); contentDescription = headerSpoken })
                if (meta.isNotEmpty()) Text(meta, style = T.small, color = C.text3)
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WeatherHeading(header, modifier = Modifier.weight(1f).semantics { heading(); contentDescription = headerSpoken })
                if (meta.isNotEmpty()) Text(meta, style = T.small, color = C.text3, maxLines = 1)
            }
        }

        if (win.hourly.isNotEmpty()) {
            StepRows(win.hourly, zone, hour24, metric, units, big, scaleSource = day.steps.filter { it.span == 1 })
        }
        if (win.hourly.isNotEmpty() && win.sixHour.isNotEmpty() && divider != null) {
            Spacer(Modifier.height(4.dp))
            Rule(thick = true, color = C.edge)
            WeatherHeading(divider, color = C.text3, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
        }
        if (win.sixHour.isNotEmpty()) {
            StepRows(win.sixHour, zone, hour24, metric, units, big, scaleSource = day.steps.filter { it.span == 6 })
        }
        if (metric == WeatherWords.Metric.RAIN && win.sixHour.isNotEmpty()) {
            Text(
                "Each rain amount is the total for that 6-hour block. Temperature range for $dayShort: ${units.temp(day.low)}° to ${units.temp(day.high)}°.",
                style = T.small,
                color = C.text3,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (win.truncated || win.showCollapseFooter) {
            Spacer(Modifier.height(4.dp))
            Rule()
            if (big) {
                Column(Modifier.fillMaxWidth()) {
                    if (win.truncated) TimelineAction("Show all ${win.totalHourly} hours", "Show all ${win.totalHourly} hours", onShowAll)
                    TimelineAction("Collapse $dayShort", "Collapse $daySpoken", onCollapse)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    if (win.truncated) TimelineAction("Show all ${win.totalHourly} hours", "Show all ${win.totalHourly} hours", onShowAll)
                    else Spacer(Modifier.width(1.dp))
                    TimelineAction("Collapse $dayShort", "Collapse $daySpoken", onCollapse)
                }
            }
        }
    }
}

@Composable
private fun TimelineAction(label: String, spoken: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick)
            .let { m -> if (spoken != label) m.semantics(mergeDescendants = true) { contentDescription = spoken } else m }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            style = T.small.copy(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline),
            color = C.text,
            modifier = if (spoken != label) Modifier.clearAndSetSemantics { } else Modifier,
        )
    }
}

@Composable
private fun StepRows(
    steps: List<WeatherCard.Step>,
    zone: ZoneId,
    hour24: Boolean,
    metric: WeatherWords.Metric,
    units: Units,
    big: Boolean,
    scaleSource: List<WeatherCard.Step> = steps,
) {
    val all = if (scaleSource.isNotEmpty()) scaleSource else steps
    val tempMin = all.minOf { minOf(it.temp, it.low ?: it.temp) }
    val tempMax = all.maxOf { maxOf(it.temp, it.high ?: it.temp) }
    val useChance = all.any { it.chance != null }
    val maxHourlyMm = all.filter { it.span != 6 }.mapNotNull { it.mm }.maxOrNull() ?: 0.0
    val maxSixMm = all.filter { it.span == 6 }.mapNotNull { it.mm }.maxOrNull() ?: 0.0
    val windScale = WeatherWords.windScale(all.mapNotNull { it.wind }, units)

    steps.forEachIndexed { idx, s ->
        if (idx > 0) Rule()
        val time = WeatherWords.stepTime(s, zone, hour24)
        val isRange = s.span == 6
        val rainFloor = if (isRange) 3.0 else 1.0
        val stepMaxMm = if (isRange) maxSixMm else maxHourlyMm
        val (barStart, barEnd) = when (metric) {
            WeatherWords.Metric.TEMP -> {
                val lo = if (isRange && s.low != null) s.low else s.temp
                val hi = if (isRange && s.high != null) s.high else s.temp
                WeatherWords.barRange(lo, hi, tempMin, tempMax)
            }
            WeatherWords.Metric.RAIN -> 0f to WeatherWords.rainFill(s.chance, s.mm, useChance, stepMaxMm, floorMm = rainFloor)
            WeatherWords.Metric.WIND -> 0f to WeatherWords.windFill(s.wind, windScale, units)
        }
        val primary = when (metric) {
            WeatherWords.Metric.TEMP -> "${units.temp(s.temp)}°"
            WeatherWords.Metric.RAIN -> when {
                s.chance != null -> "${s.chance}%"
                s.mm != null -> units.rain(s.mm)
                else -> "Not given"
            }
            WeatherWords.Metric.WIND -> s.wind?.let { "${units.wind(it)} ${units.speed}" } ?: "Not given"
        }
        val secondary = when (metric) {
            WeatherWords.Metric.TEMP -> WeatherWords.stepTempRange(s, units).orEmpty()
            WeatherWords.Metric.RAIN -> if (s.chance != null && s.mm != null) units.rain(s.mm) else ""
            WeatherWords.Metric.WIND -> s.gust?.let { "gusts ${units.wind(it)}" }.orEmpty()
        }
        val bigDetail = when (metric) {
            WeatherWords.Metric.TEMP -> listOfNotNull(
                Sky.words(s.sky)?.replaceFirstChar { it.uppercaseChar() },
                WeatherWords.stepTempRange(s, units)?.let { "Range: $it" },
            ).joinToString(" · ")
            WeatherWords.Metric.RAIN -> when {
                s.chance != null && s.mm != null -> "Chance: ${s.chance}% · Amount: ${units.rain(s.mm)}"
                s.chance != null -> "Chance: ${s.chance}%"
                s.mm != null -> "Amount: ${units.rain(s.mm)}"
                else -> "Not given"
            }
            WeatherWords.Metric.WIND -> listOfNotNull(
                Sky.words(s.sky)?.replaceFirstChar { it.uppercaseChar() },
                s.gust?.let { "Gusts: ${units.wind(it)} ${units.speed}" },
            ).joinToString(" · ")
        }
        val spoken = WeatherWords.stepSpoken(s, zone, hour24, metric, units)
        CompactStepRow(time, s.sky, barStart, barEnd, primary, secondary, bigDetail, big, isRange, spoken)
    }
}

@Composable
private fun CompactStepRow(
    time: String,
    sky: String?,
    barStart: Float,
    barEnd: Float,
    primary: String,
    secondary: String,
    bigDetail: String,
    big: Boolean,
    isRange: Boolean,
    spoken: String,
) {
    if (big) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = spoken },
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(skyIcon(sky), null, Modifier.size(22.dp), tint = C.text2)
                Text(time, style = T.small.copy(fontWeight = FontWeight.SemiBold), color = C.text2, modifier = Modifier.weight(1f))
                Text(primary, style = T.bold, color = C.text)
            }
            if (bigDetail.isNotEmpty()) Text(bigDetail, style = T.small, color = C.text2)
            MonoBar(barStart, barEnd, modifier = Modifier.fillMaxWidth())
        }
    } else {
        val fontScale = LocalConfiguration.current.fontScale.coerceAtLeast(1f)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp).clearAndSetSemantics { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(time, style = T.small, color = C.text2, maxLines = 1, modifier = Modifier.width((if (isRange) 92.dp else 54.dp) * fontScale))
            Icon(skyIcon(sky), null, Modifier.size(18.dp), tint = C.text2)
            MonoBar(barStart, barEnd, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(primary, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text, maxLines = 1)
                if (secondary.isNotEmpty()) Text(secondary, style = T.small, color = C.text2, maxLines = 1)
            }
        }
    }
}

@Composable
private fun MonoBar(start: Float, end: Float, modifier: Modifier = Modifier) {
    val safeStart = start.coerceIn(0f, 1f)
    val safeEnd = end.coerceIn(safeStart, 1f)
    val fraction = (safeEnd - safeStart).coerceIn(0f, 1f)
    val pill = RoundedCornerShape(999.dp)
    BoxWithConstraints(modifier.height(5.dp).clip(pill).background(C.edge.copy(alpha = 0.28f))) {
        if (fraction > 0f) {
            Box(
                Modifier
                    .offset(x = maxWidth * safeStart)
                    .width(maxWidth * fraction)
                    .fillMaxHeight()
                    .clip(pill)
                    .background(C.text),
            )
        }
    }
}

/** Stencil label keeping a 12sp floor even at large text sizes. */
@Composable
private fun WeatherHeading(text: String, color: androidx.compose.ui.graphics.Color = C.text3, modifier: Modifier = Modifier) =
    Text(
        text.uppercase(),
        style = if (bigText()) T.label.copy(fontSize = 12.sp, letterSpacing = 0.4.sp) else T.label,
        color = color,
        modifier = modifier,
    )

/** The card of these steps, when the weather was asked and answered. */
fun weatherOf(steps: List<ToolStep>): WeatherCard? = WeatherTool.cardOf(steps)

package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import app.caboose.mail.MailText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** True when any insurer share, unstated share, refund, or full-sum reminder applies to [c]. */
internal fun hasInsurerInfo(c: BillCase): Boolean =
    c.info.insurerInvolved || c.info.shareStated || c.info.isRefundCase || c.insurerReminder != null

/**
 * 48 dp info pill opening the evidence sheet for insurer share / refund facts.
 * Matches the app's calm header pill pattern with accessible label.
 */
@Composable
internal fun WhoPaysPill(label: String = "Who pays", onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(PillShape)
            .focusRing(PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "Who pays this bill and source mail" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .padding(vertical = 4.dp)
                .heightIn(min = 36.dp)
                .clip(PillShape)
                .background(C.surface2)
                .border(2.dp, C.edge, PillShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Image(
                rememberVectorPainter(Ic.Info),
                null,
                colorFilter = ColorFilter.tint(C.text),
                modifier = Modifier.size(iconSize(16)),
            )
            Text(label, style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
        }
    }
}

/**
 * Horizontal stacked split bar showing owner share vs insurer rest (not owner debt).
 * Labels stack cleanly at the largest text size so amounts never cut or overflow sideways.
 */
@Composable
internal fun SplitBar(ownerCents: Long, totalCents: Long, ownerLabel: String, insurerLabel: String) {
    val fraction = if (totalCents <= 0L || ownerCents <= 0L) 0f
    else if (ownerCents >= totalCents) 1f
    else (ownerCents.toFloat() / totalCents.toFloat()).coerceIn(0.05f, 0.95f)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(C.surface2)
                .border(1.dp, C.edge, RoundedCornerShape(5.dp))
                .clearAndSetSemantics { },
        ) {
            if (fraction > 0f) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .background(C.text),
                )
            }
        }
        if (bigText()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(glue(ownerLabel), style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
                Text(glue(insurerLabel), style = T.small, color = C.text2)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(glue(ownerLabel), style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text)
                Spacer(Modifier.width(8.dp))
                Text(glue(insurerLabel), style = T.small, color = C.text2, textAlign = TextAlign.End)
            }
        }
    }
}

/**
 * Evidence sheet opened from [WhoPaysPill].
 * Shows whole bill, owner part, insurer rest (or Cash paid vs Waiting for refund cases),
 * verbatim quote with source mail + date (hidden while a medical paper is locked),
 * and lets the person answer or correct who pays for non-refund cases.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhoPaysSheet(
    c: BillCase,
    state: FolderState?,
    locked: Boolean,
    today: LocalDate,
    closed: Boolean,
    onOpenMail: ((Long) -> Unit)?,
    onAnswer: ((mode: String, amount: String) -> Unit)?,
    onClose: () -> Unit,
) {
    var editing by rememberSaveable(c.id) { mutableStateOf(false) }
    val info = c.info
    val zone = remember { ZoneId.systemDefault() }
    val isRefund = info.isRefundCase
    val sourceId = if (isRefund) info.refundSourceMail else info.shareSourceMail
    val srcMail = remember(state, sourceId) { state?.mails?.firstOrNull { it.id == sourceId && sourceId > 0L } }
    val rawQuote = if (isRefund) info.visibleRefundQuote(locked) else info.visibleShareQuote(locked)
    val wholeShown = BillTotals.shown(info.wholeBill, info.currency)
    val cur = info.currency.ifEmpty { "EUR" }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = wholeSheet(),
        containerColor = C.bg,
        contentColor = C.text,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Who pays this bill",
                style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp),
                color = C.text,
                modifier = Modifier.semantics { heading() },
            )
            Text("Only stated sums count. Nothing is guessed.", style = T.small, color = C.text2)

            Panel {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isRefund) {
                        val cashShown = BillTotals.shown(info.cashPaid.ifEmpty { info.amount }, info.cashPaidCurrency.ifEmpty { info.currency })
                        EvidenceRow("Cash paid (${c.name})", cashShown)
                        Rule()
                        val waitText = when {
                            info.refundState == FolderBill.REFUND_EXPECTED && info.refundExpected.isNotEmpty() ->
                                BillTotals.shown(info.refundExpected, info.refundCurrency.ifEmpty { info.currency })
                            info.refundState == FolderBill.REFUND_RECEIVED && info.refundExpected.isNotEmpty() ->
                                "${BillTotals.shown(info.refundExpected, info.refundCurrency.ifEmpty { info.currency })} (received)"
                            info.refundState == FolderBill.REFUND_RECEIVED -> "Received"
                            else -> "Refund expected · sum not stated yet"
                        }
                        EvidenceRow(
                            if (info.refundInsurer.isNotEmpty()) "Waiting (${info.refundInsurer})" else "Waiting",
                            waitText,
                        )
                        Rule()
                        EvidenceRow("Counted as net yet?", if (info.refundState == FolderBill.REFUND_RECEIVED) "Cash paid stays in spend totals" else "No - waits for money")
                    } else {
                        EvidenceRow("Whole bill (${c.name})", wholeShown)
                        Rule()
                        val partLabel = if (info.shareSource == FolderBill.SHARE_PERSON) "Your part (you answered)" else "Your part"
                        val partShown = when {
                            info.shareStated && info.ownerShare.isNotEmpty() -> BillTotals.shown(info.ownerShare, info.ownerShareCurrency.ifEmpty { info.currency })
                            else -> "Not stated yet"
                        }
                        EvidenceRow(partLabel, partShown)
                        Rule()
                        val restShown = when {
                            info.shareCurrencyMismatch -> "Different currency; nothing subtracted"
                            info.insurerRest.isNotEmpty() -> BillTotals.shown(info.insurerRest, cur)
                            info.unstatedShare -> "Not stated yet"
                            else -> "0.00 $cur"
                        }
                        EvidenceRow("Insurer rest (not your debt)", restShown)
                        if (info.insurerName.isNotEmpty()) {
                            Rule()
                            EvidenceRow("Insurer", info.insurerName)
                        }
                    }
                }
            }

            if (locked) {
                Panel(fill = C.surface2) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Ic.Lock, null, tint = C.text, modifier = Modifier.size(iconSize(20)))
                        Text("Private medical paper. Unlock to open the quoted sentence and source mail.", style = T.small, color = C.text)
                    }
                }
            } else {
                if (rawQuote.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Stencil("Exact sentence kept")
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(4.dp, 8.dp, 8.dp, 4.dp))
                                .background(C.amberBg),
                        ) {
                            Box(Modifier.width(3.dp).fillMaxHeight().background(C.amber))
                            Text(
                                "\"$rawQuote\"",
                                style = T.body,
                                color = C.text,
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
                if (srcMail != null) {
                    val sender = BillMail.cleanWho(srcMail.senderName).ifEmpty {
                        if (srcMail.isPaper) "Paper" else "Source mail"
                    }
                    val subj = MailText.header(srcMail.subject).ifBlank { "" }
                    val dayText = FolderBill.day(Instant.ofEpochMilli(srcMail.at).atZone(zone).toLocalDate(), today)
                    val meta = listOf(sender, subj.takeIf { it.isNotEmpty() }?.let { "\"$it\"" }.orEmpty(), dayText)
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    Text("From $meta", style = T.small, color = C.text2)
                } else if (info.shareSource == FolderBill.SHARE_PERSON && !isRefund) {
                    Text("You set who pays.", style = T.small, color = C.text2)
                }
            }

            if (!isRefund && info.insurerRest.isNotEmpty() && (BillTotals.cents(info.insurerRest) ?: 0L) > 0L) {
                Text(
                    "${glue(BillTotals.shown(info.insurerRest, cur))} is the insurer's turn. It never shows in your reminders, Your turn, or spend totals.",
                    style = T.small,
                    color = C.text2,
                )
            }

            if (!closed && !isRefund && onAnswer != null && editing) {
                Rule()
                SharePromptContent(c, showPayLocked = false) { mode, amt ->
                    editing = false
                    onAnswer(mode, amt)
                }
            }

            if (!locked && srcMail != null && onOpenMail != null) {
                OutlineButton("Open mail", Modifier.fillMaxWidth()) {
                    onClose()
                    onOpenMail(srcMail.id)
                }
            }
            if (!closed && !isRefund && onAnswer != null && !editing) {
                OutlineButton("Change answer", Modifier.fillMaxWidth()) { editing = true }
            }
            OutlineButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}

@Composable
private fun EvidenceRow(label: String, value: String) {
    if (bigText()) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = T.small, color = C.text2)
            Text(glue(value), style = T.bold, color = C.text)
        }
    } else {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Text(label, style = T.small, color = C.text2, modifier = Modifier.weight(1f).padding(end = 12.dp))
            Text(glue(value), style = T.bold, color = C.text, textAlign = TextAlign.End)
        }
    }
}

/**
 * Inline unstated-share gate card shown on BillPage when an insurer is involved and no sum is stated.
 * Holds Pay until the person answers All of it / Only a part (inline sum) / Nothing, the insurer pays.
 */
@Composable
internal fun SharePromptCard(c: BillCase, onSave: (mode: String, amount: String) -> Unit) {
    Panel(border = C.amber) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SharePromptContent(c, showPayLocked = true, onSave = onSave)
        }
    }
}

@Composable
private fun SharePromptContent(c: BillCase, showPayLocked: Boolean, onSave: (mode: String, amount: String) -> Unit) {
    val info = c.info
    val cur = info.currency.ifEmpty { "EUR" }
    val wholeShown = glue(BillTotals.shown(info.wholeBill, cur))
    val wholeCents = BillTotals.cents(info.wholeBill)
    val initialMode = when {
        info.shareSource == FolderBill.SHARE_PERSON && info.isAllByOwner -> FolderBill.SHARE_ALL
        info.shareSource == FolderBill.SHARE_PERSON && info.isInsurerPaysAll -> FolderBill.SHARE_NONE
        info.shareStated && info.isSplitShare -> FolderBill.SHARE_PART
        else -> ""
    }
    var mode by rememberSaveable(c.id) { mutableStateOf(initialMode) }
    var partText by rememberSaveable(c.id) { mutableStateOf(if (info.isSplitShare) info.ownerShare else "") }
    val partFocus = remember { FocusRequester() }
    LaunchedEffect(mode) { if (mode == FolderBill.SHARE_PART) runCatching { partFocus.requestFocus() } }

    val normalizedPart = if (mode == FolderBill.SHARE_PART) BillMail.normalizeAmount(partText) else null
    val partCents = normalizedPart?.let(BillTotals::cents)
    val partTooHigh = partCents != null && wholeCents != null && partCents > wholeCents
    val canSave = when (mode) {
        FolderBill.SHARE_ALL, FolderBill.SHARE_NONE -> true
        FolderBill.SHARE_PART -> partCents != null && partCents >= 0L && !partTooHigh
        else -> false
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Do you pay all of this bill?", style = headText(), color = C.text, modifier = Modifier.semantics { heading() })
        Text(
            if (showPayLocked) "No mail states your part. Caboose will not assume you owe $wholeShown."
            else "Update who pays this bill. Only your answer or a stated sum counts.",
            style = T.body,
            color = C.text2,
        )

        ShareChoiceRow(
            title = "All of it",
            detail = "You pay $wholeShown (or claim a refund later).",
            picked = mode == FolderBill.SHARE_ALL,
        ) { mode = FolderBill.SHARE_ALL }

        ShareChoiceRow(
            title = "Only a part",
            detail = "Enter your deductible, co-pay, or excess.",
            picked = mode == FolderBill.SHARE_PART,
        ) { mode = FolderBill.SHARE_PART }

        if (mode == FolderBill.SHARE_PART) {
            SumField(partText, { partText = it }, "Your part", partFocus) { style ->
                Text(cur, style = style)
            }
            if (partTooHigh) {
                Text("That is more than the whole bill ($wholeShown).", style = T.small, color = C.accentText)
            }
        }

        ShareChoiceRow(
            title = "Nothing, the insurer pays",
            detail = "0.00 $cur yours. No payment button or reminder.",
            picked = mode == FolderBill.SHARE_NONE,
        ) { mode = FolderBill.SHARE_NONE }

        Text(
            if (showPayLocked) "Your answer saves with Undo. Pay stays locked until you choose."
            else "Your answer saves with Undo.",
            style = T.small,
            color = C.text2,
        )
        PrimaryButton("Save answer", Modifier.fillMaxWidth(), enabled = canSave) {
            onSave(mode, if (mode == FolderBill.SHARE_PART) normalizedPart.orEmpty() else "")
        }
        if (showPayLocked) {
            OutlineButton("Pay", Modifier.fillMaxWidth(), enabled = false) {}
            Text("Not in spend totals until you answer.", style = T.small, color = C.text2)
        }
    }
}

@Composable
private fun ShareChoiceRow(title: String, detail: String, picked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(CardShape)
            .background(if (picked) C.surface2 else C.surface)
            .border(2.dp, if (picked) C.text else C.edge, CardShape)
            .focusRing(CardShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) { selected = picked }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 3.dp)
                .size(20.dp)
                .clip(CircleShape)
                .border(2.dp, if (picked) C.text else C.edge, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (picked) Box(Modifier.size(10.dp).clip(CircleShape).background(C.text))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold, color = C.text)
            Text(detail, style = T.small, color = C.text2)
        }
    }
}

/**
 * Separate state card for Paid full - Refund expected (or Refund received).
 * Cash paid stays separate from Waiting so spend totals never net refunds early.
 */
@Composable
internal fun RefundPanel(
    c: BillCase,
    locked: Boolean,
    closed: Boolean,
    today: LocalDate,
    onGotRefund: () -> Unit,
    onWriteInsurer: () -> Unit,
) {
    val info = c.info
    val received = info.refundState == FolderBill.REFUND_RECEIVED
    val cashAmt = info.cashPaid.ifEmpty { info.amount }
    val cashCur = info.cashPaidCurrency.ifEmpty { info.currency }
    val cashShown = BillTotals.shown(cashAmt, cashCur)
    val hasRefundSum = info.refundState in setOf(FolderBill.REFUND_EXPECTED, FolderBill.REFUND_RECEIVED) && info.refundExpected.isNotEmpty()
    val refundCur = info.refundCurrency.ifEmpty { cashCur }
    val refundShown = if (hasRefundSum) BillTotals.shown(info.refundExpected, refundCur) else ""
    val sameCur = hasRefundSum && cashCur.isNotEmpty() && refundCur.isNotEmpty() && cashCur.equals(refundCur, ignoreCase = true)
    val cashCents = BillTotals.cents(cashAmt)
    val refundCents = if (hasRefundSum) BillTotals.cents(info.refundExpected) else null
    val unclaimed = if (sameCur && cashCents != null && refundCents != null && cashCents >= refundCents) {
        BillTotals.text(BillTotals.Money(cashCur, cashCents - refundCents))
    } else ""

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (received) "Paid full - Refund received" else "Paid full - Refund expected (not a partial share)",
                    style = T.bold,
                    color = C.text,
                )
                val paidDayText = c.paid?.let { " · ${BillCases.short(it, today)}" }.orEmpty()
                EvidenceRow("Cash paid$paidDayText", cashShown)
                Rule()
                if (received) {
                    val recDay = info.refundReceivedDay.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { " · ${BillCases.short(it, today)}" }.orEmpty()
                    EvidenceRow("Refund received$recDay", if (hasRefundSum) refundShown else "Received")
                } else if (hasRefundSum) {
                    val from = info.refundInsurer.takeIf { it.isNotEmpty() }?.let { " from $it" }.orEmpty()
                    EvidenceRow("Waiting$from", refundShown)
                } else {
                    EvidenceRow("Waiting", "Refund expected · sum not stated yet")
                }
                if (info.refundCurrencyMismatch) {
                    Rule()
                    LampLine("Cash paid and expected refund use different currencies. Nothing was subtracted.", Lamp.amber)
                } else if (unclaimed.isNotEmpty() && !received) {
                    Rule()
                    EvidenceRow("Unclaimed / yours", unclaimed)
                }
                Rule()
                EvidenceRow("Counted as net yet?", if (received) "Cash paid stays in spend totals" else "No - waits for money")
            }
        }

        if (locked) {
            Panel(fill = C.surface2) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ic.Lock, null, tint = C.text, modifier = Modifier.size(iconSize(20)))
                    Text("Private medical paper. Unlock to open paper or quoted sentence.", style = T.small, color = C.text)
                }
            }
        }

        if (!closed && !received) {
            if (info.refundState == FolderBill.REFUND_UNSTATED) {
                Text("No refund amount is stated yet. Caboose never guesses a percent from your policy.", style = T.small, color = C.text2)
            }
            ButtonPair {
                OutlineButton("Write to insurer", onClick = onWriteInsurer)
                PrimaryButton("Got the refund", onClick = onGotRefund)
            }
            Text("Matching a refund mail or tapping Got the refund keeps Undo. Cash paid stays in spend totals.", style = T.small, color = C.text2)
        }
    }
}

/**
 * Calm card for a later full-sum reminder after the owner paid their share (or insurer pays 100%).
 * Never reopens owner debt or turns red. Flags unexpected fees without adding them to owner debt.
 */
@Composable
internal fun InsurerReminderPanel(
    c: BillCase,
    r: BillJoin.InsurerReminder,
    closed: Boolean,
    today: LocalDate,
    onWriteInsurer: () -> Unit,
    onCheckReminder: () -> Unit,
) {
    val ownerPaid = BillTotals.shown(r.shareInfo.ownerShare, r.shareInfo.ownerShareCurrency)
    val paidDay = c.paid?.let { " on ${BillCases.short(it, today)}" }.orEmpty()
    val insurerLabel = r.insurerName.ifEmpty { "the insurer" }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(border = if (r.feeCents > 0L) C.amber else C.edge) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Insurer's turn", style = T.small.copy(fontWeight = FontWeight.Bold), color = C.text2)
                Text("Sender asks for the rest: ${glue(r.restAsked)}.", style = headText(), color = C.text)
                Text(
                    if (r.shareInfo.isInsurerPaysAll) {
                        "The reminder lists ${glue(r.fullAsked)}. Your part is 0.00 ${r.currency}. Your debt stays closed."
                    } else {
                        "The reminder lists ${glue(r.fullAsked)}. You already paid your part ($ownerPaid$paidDay). Your debt stays closed. Caboose did not reopen it or add it to your totals."
                    },
                    style = T.body,
                    color = C.text,
                )
                if (r.feeCents > 0L) {
                    Rule()
                    LampLine("Fee not assigned yet - check reminder", Lamp.amber)
                    Text("Unexpected fee of ${glue(r.feeText)}. It was not added to what you owe.", style = T.small, color = C.text2)
                }
            }
        }
        if (!closed) {
            Text("Draft a short note to $insurerLabel with the reminder details. Nothing sends until you approve the mail sheet.", style = T.small, color = C.text2)
            ButtonPair {
                OutlineButton("Check reminder", onClick = onCheckReminder)
                PrimaryButton("Write to insurer", onClick = onWriteInsurer)
            }
            Text("Opens mail approval sheet. Never sends on its own.", style = T.small, color = C.text2)
        }
    }
}

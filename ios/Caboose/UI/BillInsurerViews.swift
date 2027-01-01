import SwiftUI

/// Accessible 44 pt "Who pays (i)" pill that opens the insurer evidence sheet.
struct WhoPaysPill: View {
    var label = "Who pays"
    var tint = Ink.text
    let action: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: "info.circle")
                    .font(.body.weight(.semibold))
                    .accessibilityHidden(true)
                Text(label)
                    .voice(.smallStrong, tint)
                    .fixedSize(horizontal: !type.isAccessibilitySize, vertical: true)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(minWidth: 44, minHeight: 44)
            .background(Ink.raised, in: .rect(cornerRadius: 22, style: .circular))
            .overlay {
                RoundedRectangle(cornerRadius: 22, style: .circular)
                    .strokeBorder(Ink.edge, lineWidth: 1.5)
            }
            .contentShape(.rect(cornerRadius: 22, style: .circular))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Who pays this bill and source mail")
        .accessibilityHint("Opens the sums, verbatim quote, and source mail")
    }
}

/// Visual split bar showing owner share vs insurer rest (or cash paid vs waiting refund).
struct InsurerSplitBar: View {
    let leadCents: Int
    let restCents: Int
    let leadLabel: String
    let restLabel: String
    var leadColor = Ink.text
    var restColor = Ink.line
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let total = max(leadCents + restCents, 1)
        let ratio = min(max(Double(max(leadCents, 0)) / Double(total), 0), 1)
        VStack(alignment: .leading, spacing: 6) {
            GeometryReader { g in
                HStack(spacing: 0) {
                    if ratio > 0 {
                        Rectangle().fill(leadColor).frame(width: max(g.size.width * ratio, 6))
                    }
                    Rectangle().fill(restColor)
                }
            }
            .frame(height: 8)
            .clipShape(.rect(cornerRadius: 4))
            .accessibilityHidden(true)

            let layout = type.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
                : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
            layout {
                Text(BillWords.glue(leadLabel))
                    .voice(.smallStrong)
                    .fixedSize(horizontal: false, vertical: true)
                if !type.isAccessibilitySize { Spacer(minLength: 0) }
                Text(BillWords.glue(restLabel))
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Evidence sheet opened from "Who pays (i)". Always states "Only stated sums count. Nothing is guessed."
/// Medical bills hide diagnosis, fee codes, and quoted treatment sentences while locked.
struct WhoPaysSheet: View {
    let name: String
    let insurer: Bill.Insurer
    let sourceMail: FolderMail?
    let today: Day
    let locked: Bool
    let canEdit: Bool
    var onOpenMail: (() -> Void)? = nil
    var onChangeAnswer: (() -> Void)? = nil
    @Environment(\.dismiss) private var dismiss

    private var sourceLine: String {
        guard let m = sourceMail else { return "" }
        let who = BillMail.cleanWho(m.name, fallback: insurer.insurerName)
        let subj = MailText.header(m.subject)
        let day = FolderBill.day(Day(m.at, .current), today)
        let parts: [String?] = [
            who.isEmpty ? nil : "From \(who)",
            subj.isBlank ? nil : "\"\(subj)\"",
            day,
        ]
        return parts.compactMap(\.self).joined(separator: " · ")
    }

    var body: some View {
        let quote = insurer.refundFlow ? insurer.refundQuote : insurer.shareQuote
        let whole = BillTotals.shown(insurer.wholeBill, insurer.ownerCurrency.isEmpty ? insurer.cashPaidCurrency : insurer.ownerCurrency)
        SheetPage(title: "Who pays this bill") {
            Text("Only stated sums count. Nothing is guessed.")
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            if insurer.refundFlow {
                refundDetails
            } else if insurer.shareCurrencyMismatch {
                mismatchDetails
            } else {
                shareDetails(whole: whole)
            }

            if locked {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Private medical paper. Unlock to open paper or quoted treatment sentence.")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    UnlockRow(title: "Unlock to see the quoted sentence")
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card()
            } else if !quote.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Stencil("Exact sentence kept")
                    Text("\"\(quote)\"")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    if !sourceLine.isEmpty {
                        Text(BillWords.days(sourceLine))
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card()
            }

            if !locked, insurer.shareAnsweredByUser {
                Text("You set who pays on this bill.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if insurer.isSplitShare {
                let rest = BillTotals.shown(insurer.insurerRest, insurer.ownerCurrency)
                Text("\(BillWords.glue(rest)) is the insurer's turn. It never shows in your reminders, Your turn, or spend totals.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            VStack(spacing: 8) {
                if !locked, let onOpenMail, sourceMail != nil {
                    Button("Open mail") {
                        dismiss()
                        onOpenMail()
                    }
                    .buttonStyle(OutlineButton())
                }
                if canEdit, !insurer.refundFlow, let onChangeAnswer {
                    Button("Change answer") {
                        dismiss()
                        onChangeAnswer()
                    }
                    .buttonStyle(MainButton())
                } else {
                    Button("Done") { dismiss() }
                        .buttonStyle(MainButton())
                }
            }
        }
    }

    @ViewBuilder private func shareDetails(whole: String) -> some View {
        let cur = insurer.ownerCurrency
        let owner = insurer.insurerPaysAll ? BillTotals.shown("0.00", cur) : (insurer.ownerShare.isEmpty ? "" : BillTotals.shown(insurer.ownerShare, cur))
        let rest = insurer.insurerRest.isEmpty ? "" : BillTotals.shown(insurer.insurerRest, cur)
        Panel {
            evidenceRow("Whole bill (\(name))", whole)
            if !owner.isEmpty {
                Rule()
                evidenceRow(insurer.shareAnsweredByUser ? "Your part (you set it)" : "Your part", owner)
            }
            if !rest.isEmpty {
                Rule()
                evidenceRow("Insurer rest (not your debt)", rest, muted: true)
            } else if insurer.unstatedShare {
                Rule()
                evidenceRow("Your part", "Not stated yet", muted: true)
            }
        }
    }

    private var refundDetails: some View {
        let cashCur = insurer.cashPaidCurrency.isEmpty ? insurer.ownerCurrency : insurer.cashPaidCurrency
        let cash = BillTotals.shown(insurer.cashPaid, cashCur)
        let waitCur = insurer.refundCurrency.isEmpty ? cashCur : insurer.refundCurrency
        let wait = insurer.refundState == FolderBill.refundExpected && !insurer.refundExpected.isEmpty
            ? BillTotals.shown(insurer.refundExpected, waitCur)
            : (insurer.isRefundReceived ? "Received" : "Sum not stated yet")
        return Panel {
            evidenceRow("Cash paid", cash)
            Rule()
            evidenceRow(insurer.isRefundReceived ? "Refund" : "Waiting (separate)", wait, muted: true)
        }
    }

    private var mismatchDetails: some View {
        let whole = BillTotals.shown(insurer.wholeBill, insurer.ownerCurrency)
        return VStack(alignment: .leading, spacing: 8) {
            LampLine(text: "The bill and the stated share use different currencies. Nothing was subtracted.", lamp: .amber)
            Panel {
                evidenceRow("Whole bill (\(name))", whole)
                if !insurer.ownerShare.isEmpty {
                    Rule()
                    evidenceRow("Stated share", BillTotals.shown(insurer.ownerShare, insurer.shareCurrency.isEmpty ? insurer.ownerCurrency : insurer.shareCurrency))
                }
            }
        }
    }

    private func evidenceRow(_ label: String, _ value: String, muted: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).voice(.small, Ink.soft)
            Text(BillWords.glue(value))
                .voice(muted ? .body : .strong, muted ? Ink.soft : Ink.text)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .inPanel()
        .accessibilityElement(children: .combine)
    }
}

/// Inline prompt for unstated share (or correcting who pays via Who pays -> Change answer).
/// Holds Pay until answered and excludes totals/reminders while unanswered.
struct UnstatedSharePrompt: View {
    let bill: BillCase
    let correcting: Bool
    let show: (String) -> Void
    let onSave: (FolderWork.ShareChoice) -> Void
    var onCancel: (() -> Void)? = nil

    private enum Pick: Hashable { case all, part, nothing }
    @Environment(\.dynamicTypeSize) private var type
    @State private var pick: Pick? = nil
    @State private var partText = ""
    @FocusState private var typing: Bool
    private static let fieldId = "share-part-field", actionsId = "share-actions"

    private var wholeShown: String { BillTotals.shown(bill.info.wholeBill, bill.info.currency) }
    private var totalCents: Int? { BillTotals.cents(bill.info.wholeBill) }
    private var partAmount: String? {
        guard let normalized = BillMail.typedAmount(partText),
              let cents = BillTotals.cents(normalized),
              cents > 0 else { return nil }
        if let totalCents, cents > totalCents { return nil }
        return normalized
    }
    private var tooLarge: Bool {
        guard let normalized = BillMail.typedAmount(partText),
              let cents = BillTotals.cents(normalized),
              let totalCents else { return false }
        return cents > totalCents
    }
    private var canSave: Bool {
        switch pick {
        case .all: !bill.info.wholeBill.isEmpty
        case .nothing: true
        case .part: partAmount != nil
        case nil: false
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Do you pay all of this bill?")
                    .voice(.title)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                Text(bill.info.shareCurrencyMismatch
                    ? "The bill and the insurer share use different currencies. Caboose will not subtract across currencies or assume you owe \(BillWords.glue(wholeShown))."
                    : "No mail states your part. Caboose will not assume you owe \(BillWords.glue(wholeShown)).")
                    .voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            VStack(spacing: 8) {
                optionRow(.all, title: "All of it", detail: "You pay \(BillWords.glue(wholeShown)) (or claim a refund later).") { EmptyView() }
                optionRow(.part, title: "Only a part", detail: "Enter your deductible, co-pay, or excess.") {
                    if pick == .part {
                        VStack(alignment: .leading, spacing: 6) {
                            SumField(sum: $partText, said: "Your part", typing: $typing) {
                                Text(bill.info.currency).voice(.title).fixedSize()
                            }
                            .id(Self.fieldId)
                            if tooLarge {
                                Text("That is more than the \(BillWords.glue(wholeShown)) whole bill.")
                                    .voice(.small, Ink.redText)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .padding(.top, 6)
                    }
                }
                optionRow(.nothing, title: "Nothing, the insurer pays", detail: "0.00\(bill.info.currency.isEmpty ? "" : " \(bill.info.currency)") yours. No payment button or reminder.") { EmptyView() }
            }

            ActionPair {
                if correcting, let onCancel {
                    Button("Cancel", action: onCancel).buttonStyle(OutlineButton())
                } else {
                    Button("Pay") {}
                        .buttonStyle(OutlineButton())
                        .disabled(true)
                        .accessibilityHint("Answer who pays first")
                }
            } main: {
                Button("Save answer", action: save)
                    .buttonStyle(MainButton())
                    .disabled(!canSave)
            }
            .id(Self.actionsId)
            .toolbar {
                if type.isAccessibilitySize && typing {
                    ToolbarItemGroup(placement: .keyboard) {
                        Spacer()
                        Button("Save answer", action: save)
                            .font(.title2.weight(.semibold))
                            .disabled(!canSave)
                    }
                }
            }

            if !correcting {
                Text("Not in spend totals until you answer.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .onAppear {
            guard correcting else { return }
            if bill.info.insurerPaysAll { pick = .nothing }
            else if bill.info.isSplitShare { pick = .part; partText = bill.info.ownerShare }
            else if bill.info.shareStated && !bill.info.unstatedShare { pick = .all }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
            if typing { withAnimation { show(Self.actionsId) } }
        }
    }

    private func optionRow<Extra: View>(_ option: Pick, title: String, detail: String, @ViewBuilder extra: () -> Extra) -> some View {
        let selected = pick == option
        return VStack(alignment: .leading, spacing: 4) {
            Button {
                pick = option
                typing = (option == .part)
            } label: {
                HStack(alignment: .top, spacing: 12) {
                    ZStack {
                        Circle().strokeBorder(selected ? Ink.text : Ink.edge, lineWidth: 2)
                        if selected { Circle().fill(Ink.text).padding(5) }
                    }
                    .frame(width: 22, height: 22)
                    .padding(.top, 2)
                    .accessibilityHidden(true)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(minHeight: 44, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
            extra()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(selected ? Ink.text : Ink.line)
    }

    private func save() {
        typing = false
        switch pick {
        case .all: onSave(.all)
        case .nothing: onSave(.nothing)
        case .part: if let partAmount { onSave(.part(partAmount)) }
        case nil: break
        }
    }
}

/// Separate blue-accent card for "Paid full - Refund expected" (and green when received).
/// Keeps Cash paid and Waiting strictly separate and hides medical treatment quotes while locked.
struct RefundStatusCard: View {
    let bill: BillCase
    let today: Day
    let locked: Bool
    let open: Bool
    let onGotRefund: () -> Void
    let onWriteInsurer: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let cashCur = bill.info.cashPaidShownCurrency
        let cashShown = BillTotals.shown(bill.info.cashPaidShown, cashCur)
        let waitCur = bill.info.refundCurrency.isEmpty ? cashCur : bill.info.refundCurrency
        let hasRefundSum = bill.info.refundState == FolderBill.refundExpected && !bill.info.refundExpected.isEmpty
        let waitShown = hasRefundSum ? BillTotals.shown(bill.info.refundExpected, waitCur) : ""
        let insurer = bill.info.refundInsurer.isEmpty ? bill.info.insurerName : bill.info.refundInsurer
        let waiting = bill.info.isRefundWaiting
        let paidDate = bill.paid.map { BillCases.short($0, today) }

        VStack(alignment: .leading, spacing: 12) {
            LampLine(text: waiting ? "Paid full - Refund expected" : "Paid full · Refund received", lamp: waiting ? .blue : .green)

            Text(paidDate.map { "Cash paid · \($0)" } ?? "Cash paid")
                .voice(.small, Ink.soft)

            if waiting, hasRefundSum, let cashCents = BillTotals.cents(bill.info.cashPaidShown), let waitCents = BillTotals.cents(bill.info.refundExpected), cashCur.caseInsensitiveCompare(waitCur) == .orderedSame, waitCents <= cashCents {
                InsurerSplitBar(
                    leadCents: waitCents,
                    restCents: max(cashCents - waitCents, 0),
                    leadLabel: "Waiting: \(waitShown)",
                    restLabel: "Yours: \(BillTotals.text(.init(currency: cashCur, cents: cashCents - waitCents)))",
                    leadColor: Ink.blue,
                    restColor: Ink.line
                )
            }

            Panel {
                refundRow("Cash paid", cashShown)
                Rule()
                if waiting {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Waiting (separate)").voice(.small, Ink.soft)
                        Text(hasRefundSum ? BillWords.glue(waitShown) : "Refund expected · sum not stated yet")
                            .voice(.strong, Ink.blueText)
                            .fixedSize(horizontal: false, vertical: true)
                        if !insurer.isEmpty {
                            Text("Expected back from \(insurer). Never subtracted from cash paid until received.")
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .inPanel()
                } else {
                    refundRow("Refund received", waitShown.isEmpty ? "Received" : waitShown)
                }
            }

            if locked {
                Text("Private medical paper. Unlock to open paper or quoted treatment sentence.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if open, waiting {
                ActionPair {
                    Button("Write to insurer", action: onWriteInsurer).buttonStyle(OutlineButton())
                } main: {
                    Button("Got the refund", action: onGotRefund).buttonStyle(MainButton())
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(waiting ? Ink.blue : Ink.green, fill: waiting ? Ink.blueFill : Ink.surface)
    }

    private func refundRow(_ label: String, _ value: String) -> some View {
        let layout = type.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
            : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
        return layout {
            Text(label).voice(.small, Ink.soft)
            if !type.isAccessibilitySize { Spacer(minLength: 0) }
            Text(BillWords.glue(value)).voice(.strong).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .inPanel()
        .accessibilityElement(children: .combine)
    }
}

/// Calm non-red card shown when a later full-sum reminder arrives after owner paid their share (or insurer pays all),
/// or when a reminder adds an unexpected fee without reopening owner debt.
struct InsurerRestReminderCard: View {
    let bill: BillCase
    let open: Bool
    var primaryWrite = true
    let onCheckReminder: () -> Void
    let onWriteInsurer: () -> Void

    var body: some View {
        let ownerShown = bill.info.insurerPaysAll ? "0.00\(bill.info.currency.isEmpty ? "" : " \(bill.info.currency)")" : bill.amount
        VStack(alignment: .leading, spacing: 10) {
            if !bill.senderAsksRest.isEmpty {
                Text("Sender asks for the rest: \(BillWords.glue(bill.senderAsksRest)).")
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                Text(bill.info.insurerPaysAll
                    ? "Your debt stays closed (0.00 yours). Caboose did not reopen it or add it to your totals."
                    : "You already paid your part (\(BillWords.glue(ownerShown))). Your debt stays closed. Caboose did not reopen it or add it to your totals.")
                    .voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !bill.reminderFeeFlag.isEmpty {
                LampLine(text: bill.reminderFeeFlag, lamp: .amber)
            }
            if open {
                ActionPair {
                    Button("Check reminder", action: onCheckReminder).buttonStyle(OutlineButton())
                } main: {
                    if primaryWrite {
                        Button("Write to insurer", action: onWriteInsurer).buttonStyle(MainButton())
                    } else {
                        Button("Write to insurer", action: onWriteInsurer).buttonStyle(OutlineButton())
                    }
                }
                Text("Opens mail approval sheet. Never sends on its own.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.line)
    }
}

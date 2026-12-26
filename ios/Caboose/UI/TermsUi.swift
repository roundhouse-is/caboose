import SwiftUI

/// A row to open the Source sheet for one fact.
struct TermSourceTarget: Identifiable { let id = UUID(); let row: TermsView.Row; let kind: String }
/// All terms of one agreement.
struct TermAllTarget: Identifiable { let id = UUID(); let agreement: AgreementTerms.Agreement }
/// Two sources that disagree about one fact.
struct TermCompareTarget: Identifiable { let id = UUID(); let conflict: AgreementTerms.TermConflict }

/// The compact terms summary of one agreement: title, identifier, deadline strip, key rows and the two footer actions.
struct TermsCardView: View {
    let card: TermsView.Card
    let onRow: (TermsView.Row) -> Void, onAll: () -> Void
    var onAsk: (() -> Void)?
    var onStands: (() -> Void)?
    var onSource: ((Int) -> Void)?
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 2) {
                        Stencil(card.title, Ink.soft).dynamicTypeSize(...DynamicTypeSize.accessibility1)
                        if !card.id.isEmpty { Text(card.id).font(Face.mono(15, 600)).foregroundStyle(Ink.soft) }
                    }
                } else {
                    HStack(alignment: .lastTextBaseline, spacing: 8) {
                        Stencil(card.title, Ink.soft).dynamicTypeSize(...DynamicTypeSize.accessibility1)
                        Spacer(minLength: 0)
                        if !card.id.isEmpty { Text(card.id).font(Face.mono(15, 600)).foregroundStyle(Ink.soft).fixedSize() }
                    }
                }
                if !card.trip.isEmpty { Text(card.trip).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            }
            if let m = card.agreement.mark {
                VStack(alignment: .leading, spacing: 2) {
                    Button { onSource?(m.mail.id) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Cancelled").voice(.strong, Ink.amberText)
                            Text(TicketCancel.why(m)).voice(.small, Ink.soft)
                        }
                        .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(m.mail.paper ? "Opens its paper" : "Opens its mail")
                    if let onStands { Button("Undo", action: onStands).buttonStyle(WordButton()).accessibilityLabel("Undo, \(card.trip.isEmpty ? card.title : card.trip) \(card.id) is not cancelled") }
                }
            }
            if card.ended {
                Button("All terms (\(card.count))") { onAll() }.buttonStyle(OutlineButton()).frame(maxWidth: .infinity, alignment: .leading)
            } else {
                if let d = card.deadline { DeadlineStripView(d: d) }
                if !card.rows.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(card.rows.enumerated()), id: \.offset) { i, row in
                            if i > 0 { Rule() }
                            FactRowView(row: row, onRow: { onRow(row) })
                        }
                    }
                }
                if !type.isAccessibilitySize, !card.rows.isEmpty { Text("Tap any line for its paper and quote.").voice(.small, Ink.soft) }
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        if let onAsk { Button("Ask about this") { onAsk() }.buttonStyle(OutlineButton()) }
                        Button("All terms (\(card.count))") { onAll() }.buttonStyle(OutlineButton())
                    }
                } else {
                    Pair {
                        Button("All terms (\(card.count))") { onAll() }.buttonStyle(OutlineButton())
                        if let onAsk { Button("Ask about this") { onAsk() }.buttonStyle(OutlineButton()) }
                    }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// The mails that cancel a ticket without saying which: the tickets are the answers. Each is asked once.
struct CancelAsks: View {
    let asks: [TicketCancel.Ask], open: (TicketCancel.Ask) -> Void, pick: (TicketCancel.Ask, TicketCancel.Ticket?) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("You decide", Ink.soft)
            VStack(alignment: .leading, spacing: 14) {
                ForEach(Array(asks.enumerated()), id: \.element.mail.id) { i, a in
                    if i > 0 { Rule() }
                    Button { open(a) } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(TicketCancel.from(a.mail)).voice(.small, Ink.soft)
                            Text(TicketCancel.which).voice(.strong)
                        }
                        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(a.mail.paper ? "Opens its paper" : "Opens its mail")
                    VStack(spacing: 8) {
                        ForEach(a.tickets, id: \.key) { t in
                            Button(t.label) { pick(a, t) }.buttonStyle(OutlineButton()).accessibilityLabel("It cancels: \(t.label)")
                        }
                        Button(TicketCancel.noneOfThese) { pick(a, nil) }.buttonStyle(OutlineButton()).accessibilityLabel("It cancels none of these")
                    }
                }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
}

/// The rentals that start where and when another one ends: the return of that car, or another one.
struct RentalAsks: View {
    let asks: [RentalEnd.Ask], mail: (FolderEntry) -> FolderMail?, open: (RentalEnd.Ask) -> Void, pick: (RentalEnd.Ask, String) -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("You decide", Ink.soft)
            VStack(alignment: .leading, spacing: 14) {
                ForEach(Array(asks.enumerated()), id: \.element.id) { i, a in
                    let m = mail(a.entry)
                    if i > 0 { Rule() }
                    Button { open(a) } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            if let m { Text((m.isPaper ? "" : "Mail from ") + SourceLabel.of(m, zone: .current)).voice(.small, Ink.soft) }
                            Text(RentalEnd.which).voice(.strong)
                            Text(a.line).voice(.body)
                        }
                        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(m?.isPaper == true ? "Opens its paper" : "Opens its mail")
                    if type.isAccessibilitySize { VStack(spacing: 8) { buttons(a) } } else { Pair { buttons(a) } }
                }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        }
    }
    @ViewBuilder private func buttons(_ a: RentalEnd.Ask) -> some View {
        Button(RentalEnd.isReturn) { pick(a, Leg.partEnd) }.buttonStyle(OutlineButton())
        Button(RentalEnd.otherCar) { pick(a, Leg.partOwn) }.buttonStyle(OutlineButton())
    }
}

private struct DeadlineStripView: View {
    let d: TermsView.Deadline
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let fill: Color = d.level == "urgent" ? Ink.amberFill : Ink.raised
        let edge: Color = d.level == "urgent" ? Ink.amber : Ink.line
        let ink: Color = d.level == "passed" ? Ink.soft : Ink.text
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
                if d.level == "urgent" { Lamp(color: Ink.amber) }
                Text(d.days).voice(type.isAccessibilitySize ? .strong : .smallStrong).fontWeight(.bold).foregroundStyle(ink)
            }
            Text(d.main).voice(.body).fontWeight(.bold).foregroundStyle(ink).fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 12).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
        .background(fill, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(edge, lineWidth: 2) }
        .accessibilityElement(children: .combine).accessibilityLabel("\(d.days), \(d.main)")
    }
}

private struct FactRowView: View {
    let row: TermsView.Row
    let onRow: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let c = row.conflict
        let label = c == nil ? row.label : "Compare: \(row.label)"
        let value = c.map { "\($0.first.fact.summary) vs \($0.second.fact.summary)" } ?? row.value
        let spoken = [label, value, !row.before.isEmpty ? "Before: \(row.before)" : "", c == nil ? "from \(row.line.source.name), \(row.line.source.date)" : "Compare"].filter { !$0.isEmpty }.joined(separator: ", ")
        Button(action: onRow) {
            HStack(alignment: .center, spacing: 8) {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) { if c != nil { Lamp(color: Ink.amber) }; Text(label).voice(.smallStrong, Ink.soft) }
                        Text(value).voice(.title).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
                        if !row.before.isEmpty { Text("Before: \(row.before)").voice(.small, Ink.soft) }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    HStack(alignment: .center, spacing: 10) {
                        HStack(spacing: 6) {
                            if c != nil { Lamp(color: Ink.amber) }
                            Text(label).voice(.smallStrong, Ink.soft).frame(maxWidth: 140, alignment: .leading)
                        }
                        VStack(alignment: .trailing, spacing: 2) {
                            Text(value).voice(.strong).multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true).layoutPriority(1)
                            if !row.before.isEmpty { Text("Before: \(row.before)").voice(.small, Ink.soft).multilineTextAlignment(.trailing).fixedSize(horizontal: false, vertical: true) }
                        }.frame(maxWidth: .infinity, alignment: .trailing)
                    }
                }
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.soft).accessibilityHidden(true)
            }
            .padding(.vertical, 8).frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore).accessibilityLabel(spoken).accessibilityAddTraits(.isButton)
    }
}

private struct AllTermsRowView: View {
    let row: TermsView.Row
    let onRow: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        Button(action: onRow) {
            HStack(alignment: .center, spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(row.label).voice(.smallStrong, Ink.soft)
                    Text(row.value).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if !row.before.isEmpty { Text("Before: \(row.before)").voice(.small, Ink.soft) }
                    Text("\(row.line.source.name), \(row.line.source.fullDate)").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }.frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.soft).accessibilityHidden(true)
            }
            .padding(.vertical, 10).frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(row.label), \(row.value), from \(row.line.source.name), \(row.line.source.date)").accessibilityAddTraits(.isButton)
    }
}

private struct QuoteBlockView: View {
    let quote: String, source: String
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        HStack(spacing: 0) {
            Rectangle().fill(Ink.amber).frame(width: 4)
            VStack(alignment: .leading, spacing: 4) {
                Text("\"\(quote)\"").voice(.body).fixedSize(horizontal: false, vertical: true)
                Text(source).voice(.smallStrong, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }.padding(.horizontal, 12).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.amberFill).clipShape(.rect(cornerRadius: 8))
        .accessibilityElement(children: .combine)
    }
}

private struct MetaLine: View {
    let k: String, v: String
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 1) {
                Text(k).voice(.small, Ink.soft).fontWeight(.semibold)
                Text(v).voice(.body).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
            }.frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack(alignment: .top, spacing: 12) {
                Text(k).voice(.small, Ink.soft).fontWeight(.semibold)
                Spacer(minLength: 0)
                Text(v).voice(.small).fontWeight(.bold).multilineTextAlignment(.trailing)
            }
        }
    }
}

/// The Source sheet: plain label, merged value, source paper and date, scope, verbatim quote and actions.
struct TermsSourceSheet: View {
    let target: TermSourceTarget
    let openLabel: String?
    let onOpen: (() -> Void)?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let row = target.row, line = row.line, f = line.fact
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(row.label).voice(.title).fontWeight(.bold).accessibilityAddTraits(.isHeader).fixedSize(horizontal: false, vertical: true)
                Text(row.value).voice(.title).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
                if !row.before.isEmpty { Text("Before: \(row.before)").voice(.body, Ink.soft) }
                VStack(spacing: 8) {
                    Rule()
                    MetaLine(k: "Source", v: line.source.name)
                    MetaLine(k: "Date", v: line.source.fullDate)
                    let scope = TermsView.scopeText(f, kind: target.kind)
                    if !scope.isEmpty { MetaLine(k: "Scope", v: scope) }
                    Rule()
                }
                Stencil("In the paper", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1)
                QuoteBlockView(quote: f.quote, source: "\(line.source.name), \(line.source.fullDate)")
                let note = f.detail["language_note"] ?? ""
                if !note.isEmpty { Text(note).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        if let onOpen { Button(openLabel ?? "Open the paper") { dismiss(); onOpen() }.buttonStyle(MainButton()) }
                        Button("Close") { dismiss() }.buttonStyle(OutlineButton())
                    }
                } else {
                    Pair {
                        Button("Close") { dismiss() }.buttonStyle(OutlineButton())
                        if let onOpen { Button(openLabel ?? "Open the paper") { dismiss(); onOpen() }.buttonStyle(MainButton()) }
                    }
                }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively).grounded()
        .presentationDragIndicator(.visible)
    }
}

private func isDeadline(_ topic: String) -> Bool {
    topic.hasPrefix("deadlines") || topic == "rights.cancel_free" || topic == "rights.withdrawal" || topic == "rights.return" || topic == "notice_cancel.cancel_by" || topic == "notice_cancel.notice"
}

/// All terms (N) for one agreement: needs checking, deadlines, key terms, more terms, sources checked and Ask about this.
struct TermsAllSheet: View {
    let target: TermAllTarget
    let today: Day
    let onRow: (TermsView.Row) -> Void, onCompare: (AgreementTerms.TermConflict) -> Void
    var onAsk: (() -> Void)?
    var onRetry: ((Int) -> Void)?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    private func deadlineLines(_ a: AgreementTerms.Agreement) -> [(AgreementTerms.TermLine, Day)] {
        a.effective.compactMap { line -> (AgreementTerms.TermLine, Day)? in
            guard isDeadline(line.fact.topic), let d = TermsView.dateOf(line.fact) else { return nil }
            return (line, d)
        }.sorted { x, y in
            let px = x.1 < today ? 1 : 0, py = y.1 < today ? 1 : 0
            if px != py { return px < py }
            if x.1 != y.1 { return x.1 < y.1 }
            return x.0.entry.at < y.0.entry.at
        }
    }

    var body: some View {
        let a = target.agreement, kind = a.kind
        let card = TermsView.card(a, kind: kind, today: today)
        let deadlines = deadlineLines(a)
        let keyRows = card.rows.filter { $0.conflict == nil }
        let used = Set(keyRows.map { $0.line.entry.id })
            .union(deadlines.map { $0.0.entry.id })
            .union(Set(a.conflicts.flatMap { [$0.first.entry.id, $0.second.entry.id] }))
        let moreRows = a.effective.filter { !used.contains($0.entry.id) }.map { TermsView.Row(label: $0.fact.plainLabel, value: TermsView.factValue($0.fact), line: $0) }
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    let sub = [a.parties, a.id].filter { !$0.isEmpty }.joined(separator: ", ")
                    if !type.isAccessibilitySize, !sub.isEmpty { Text(sub).voice(.small, Ink.soft) }
                    if !a.conflicts.isEmpty || !a.asks.isEmpty || !a.failedReads.isEmpty {
                        HStack(spacing: 8) { Lamp(color: Ink.amber); Stencil("Needs checking", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1) }.accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
                        ForEach(Array(a.conflicts.enumerated()), id: \.offset) { _, c in
                            Button { dismiss(); onCompare(c) } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack(spacing: 8) { Lamp(color: Ink.amber); Text("Compare: \(c.first.fact.plainLabel)").voice(.strong).fontWeight(.bold) }
                                    Text("\(c.first.fact.summary) vs \(c.second.fact.summary)").voice(.body).fixedSize(horizontal: false, vertical: true)
                                    Text("\(c.first.source.name), \(c.first.source.date) and \(c.second.source.name), \(c.second.source.date)").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                }
                                .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                                .background(Ink.amberFill, in: .rect(cornerRadius: 12)).overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.amber, lineWidth: 2) }
                                .contentShape(.rect)
                            }.buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityAddTraits(.isButton)
                        }
                        ForEach(Array(a.asks.enumerated()), id: \.offset) { _, line in
                            VStack(alignment: .leading, spacing: 3) {
                                Text("Asks: \(line.fact.plainLabel)").voice(.strong).fontWeight(.bold)
                                Text(line.fact.summary).voice(.body)
                                Text("\(line.source.name), \(line.source.date)").voice(.small, Ink.soft)
                            }.padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line, fill: Ink.raised)
                        }
                        ForEach(Array(a.failedReads.enumerated()), id: \.offset) { _, f in
                            VStack(alignment: .leading, spacing: 6) {
                                Text("Could not read \(f.name), \(f.date)").voice(.strong).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
                                Text(f.reason).voice(.small, Ink.soft)
                                if let onRetry { Button("Try reading it again") { onRetry(f.id) }.buttonStyle(OutlineButton()).accessibilityLabel("Try reading \(f.name) again") }
                            }.padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line, fill: Ink.raised)
                        }
                    }
                    if !deadlines.isEmpty {
                        Stencil("Deadlines", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1).accessibilityAddTraits(.isHeader)
                        VStack(spacing: 0) {
                            ForEach(Array(deadlines.enumerated()), id: \.offset) { i, x in
                                if i > 0 { Rule() }
                                let row = TermsView.Row(label: x.0.fact.plainLabel, value: "\(TermsView.shortWhen(x.0.fact, x.1)) (\(TermsView.daysText(x.1, today)))", line: x.0)
                                AllTermsRowView(row: row, onRow: { dismiss(); onRow(row) })
                            }
                        }.padding(.horizontal, 12).padding(.vertical, 4).card()
                    }
                    if !keyRows.isEmpty {
                        Stencil("Key terms", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1).accessibilityAddTraits(.isHeader)
                        VStack(spacing: 0) {
                            ForEach(Array(keyRows.enumerated()), id: \.offset) { i, row in
                                if i > 0 { Rule() }
                                AllTermsRowView(row: row, onRow: { dismiss(); onRow(row) })
                            }
                        }.padding(.horizontal, 12).padding(.vertical, 4).card()
                    }
                    if !moreRows.isEmpty {
                        Stencil("More terms", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1).accessibilityAddTraits(.isHeader)
                        VStack(spacing: 0) {
                            ForEach(Array(moreRows.enumerated()), id: \.offset) { i, row in
                                if i > 0 { Rule() }
                                AllTermsRowView(row: row, onRow: { dismiss(); onRow(row) })
                            }
                        }.padding(.horizontal, 12).padding(.vertical, 4).card()
                    }
                    if !a.sources.isEmpty {
                        Stencil("Sources checked (\(a.sources.count))", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1).accessibilityAddTraits(.isHeader)
                        VStack(alignment: .leading, spacing: 0) {
                            ForEach(Array(a.sources.enumerated()), id: \.offset) { i, s in
                                if i > 0 { Rule() }
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(s.name).voice(.strong).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
                                    Text(s.fullDate).voice(.small, Ink.soft)
                                }.padding(.vertical, 9).frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }.padding(.horizontal, 12).padding(.vertical, 4).card()
                    }
                    if !a.termsLink.isEmpty {
                        Text("More rules on \(SourceLabel.host(a.termsLink))").voice(.body)
                            .padding(12).frame(maxWidth: .infinity, alignment: .leading).card()
                    }
                    if let onAsk { Button("Ask about this") { dismiss(); onAsk() }.buttonStyle(MainButton()) }
                }
                .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively).grounded()
            .navigationTitle("All terms (\(card.count))").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Close", systemImage: "chevron.left") { dismiss() }.tint(Ink.text) } }
        }
        .presentationDragIndicator(.visible)
    }
}

/// Compare sheet: both quoted sources side by side, stacked at the largest text, with Keep both and Use buttons.
struct TermsCompareSheet: View {
    let target: TermCompareTarget
    let onUse: (AgreementTerms.TermLine) -> Void
    let onKeepBoth: () -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let c = target.conflict, label = c.first.fact.plainLabel, second = c.second
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) { Lamp(color: Ink.amber); Text("Compare: \(label)").voice(.title).fontWeight(.bold).accessibilityAddTraits(.isHeader) }
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 10) { QuoteCompareView(line: c.first); QuoteCompareView(line: c.second) }
                } else {
                    HStack(alignment: .top, spacing: 10) {
                        QuoteCompareView(line: c.first).frame(maxWidth: .infinity, alignment: .leading)
                        QuoteCompareView(line: c.second).frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                if type.isAccessibilitySize {
                    VStack(spacing: 8) {
                        Button("Use \(second.fact.summary)") { dismiss(); onUse(second) }.buttonStyle(MainButton())
                        Button("Keep both") { dismiss(); onKeepBoth() }.buttonStyle(OutlineButton())
                    }
                } else {
                    Pair {
                        Button("Keep both") { dismiss(); onKeepBoth() }.buttonStyle(OutlineButton())
                        Button("Use \(second.fact.summary)") { dismiss(); onUse(second) }.buttonStyle(MainButton())
                    }
                }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
        .presentationDragIndicator(.visible)
    }
}

private struct QuoteCompareView: View {
    let line: AgreementTerms.TermLine
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(line.fact.summary).voice(.strong).fontWeight(.bold).fixedSize(horizontal: false, vertical: true)
            Text("\(line.source.name), \(line.source.fullDate)").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 0) {
                Rectangle().fill(Ink.amber).frame(width: 4)
                Text("\"\(line.fact.quote)\"").voice(.body).fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 10).padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading)
            }.background(Ink.amberFill).clipShape(.rect(cornerRadius: 8))
        }
    }
}

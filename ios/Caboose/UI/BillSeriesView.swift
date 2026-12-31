import SwiftUI

/// Navigation route to a recurring bill series detail page.
nonisolated struct BillSeriesPlace: Hashable {
    let folder: UUID
    let key: String
}

/// Calm `Recurring` section drawn on `Your bills` home: one row per series with category hint,
/// auto-pay state, honest proof line, history count, and typical amount per cadence.
struct RecurringSeriesRows: View {
    let folder: UUID
    let series: [BillSeries.Series]
    let looking: Bool
    let openSeries: (BillSeries.Series) -> Void

    var body: some View {
        BillsHead("Recurring", looking ? "\(series.count) so far" : "\(series.count) series")
        Listed(all: series, most: max(BillsPage.rows, 4)) { s in
            RecurringRow(series: s) { openSeries(s) }
        }
    }
}

private struct RecurringRow: View {
    let series: BillSeries.Series
    let tap: () -> Void

    private var metaLine: String {
        let mode = series.autoPay ? "Auto-pay" : "Pay by hand"
        let mapped = BillCategories.label(for: series.latest.info.sub.kind)
        let cat = series.cadence == .yearly ? "Yearly" : mapped
        return [cat, mode].filter { !$0.isEmpty }.joined(separator: " · ")
    }

    private var proofLine: String {
        if let jump = series.jumpLine { return "\(jump) · \(series.historyLine)" }
        let state = series.latest.state
        return "\(state) · \(series.historyLine)"
    }

    private var lamp: BillCase.Lamp {
        if series.largeJumpPercent != nil { return .amber }
        if series.latest.open && !series.autoPay { return series.latest.lamp }
        return .off
    }

    var body: some View {
        let spoken = [series.name, metaLine, proofLine, series.amountLine].filter { !$0.isEmpty }.joined(separator: ". ") + "."
        MoneyRow(
            name: series.name,
            amount: series.amountLine,
            line: proofLine,
            lamp: lamp,
            third: metaLine,
            spoken: spoken,
            tap: tap
        )
    }
}

/// Detail page for one recurring bill series (`Nordtel GmbH`, `Kite Mobile`, `Vanta Telecom`, `Nameyard`).
struct BillSeriesPage: View {
    let place: BillSeriesPlace
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @ScaledMetric(relativeTo: .title) private var bigSize: CGFloat = 32
    @State private var addContract = false
    @State private var pickingCategory = false
    @State private var back: Back?

    private struct Back: Identifiable { let id = UUID(), said: String, undo: () -> Void }
    private var today: Day { Day(.now, .current) }
    private var desk: FolderDesk { app.folders }

    var body: some View {
        BillsHost(folder: place.folder) { f, view, _ in
            let grouped = BillSeries.group(
                view.cases,
                today: today,
                notRecurring: Set(f.told.notRecurringSeries),
                splitSteps: Set(f.told.splitSeriesBills),
                autoPayOverrides: f.told.autoPaySeries
            )
            let series = grouped.series.first { $0.key == place.key }
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if let series {
                        seriesHeader(f, series, hidden: view.hidden.contains(series.latest.id))
                        autoPayPanel(f, series)
                        noticePanel(series)
                        monthSection(f, series)
                        if !series.earlierCases.isEmpty {
                            earlierSection(f, series)
                        }
                        if f.state == .kept {
                            actions(f, series)
                        }
                    } else {
                        Text("This recurring series is no longer grouped.").voice(.body).fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .passing {
                if let back {
                    UndoBar(said: back.said, undo: { back.undo(); self.back = nil }, gone: { self.back = nil })
                }
            }
            .sheetUnderLock(isPresented: $addContract) {
                FolderAddSheet(folder: f, initialChoice: .photo) { msg, _ in
                    addContract = false
                    back = Back(said: msg) {}
                    desk.look(f.id, asked: true)
                }
            }
            .navigationTitle(series?.name ?? "Series")
            .toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
            .background {
                Color.clear.choices($pickingCategory, "Category") {
                    guard let series else { return [] }
                    return BillCategories.ShelfKey.selectable.map { shelf in
                        Choice(label: shelf.heading, spoken: "Set category to \(shelf.heading)") {
                            let old = desk.word(f) { $0.setMerchantCategory(f, merchantKey: series.merchantKey, category: shelf) }
                            back = Back(said: "\(series.name): \(shelf.heading)") {
                                desk.word(f) { $0.restoreTold(f, old) }
                            }
                        }
                    }
                }
            }
        }
        .groundedFlush()
        .toolbarTitleDisplayMode(.inline)
        .task(id: back?.id) {
            if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil {
                back = nil
            }
        }
    }

    private func seriesHeader(_ f: Folder, _ s: BillSeries.Series, hidden: Bool) -> some View {
        let cat = BillCategories.resolve(s.latest, overrides: f.told.merchantCategories)
        let catSource = BillCategories.sourceLabel(for: s.latest, source: cat.source, hidden: hidden)
        let catLabel = cat.shelf == .uncategorised ? cat.source : "Category \(catSource.prefix(1).lowercased() + catSource.dropFirst())"
        return VStack(alignment: .leading, spacing: 8) {
            Text(s.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            Rule(heavy: true)
            Text("\(cat.shelf.heading) · \(s.cadence.label)").voice(.small, Ink.soft)
            Text(BillWords.glue(s.bigAmount)).font(.system(size: min(bigSize, 48), weight: .heavy)).foregroundStyle(Ink.text).fixedSize(horizontal: false, vertical: true)
            Text(BillWords.glue(s.rangeLine(today: today))).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if f.state == .kept {
                HStack(spacing: 12) {
                    Button {
                        pickingCategory = true
                    } label: {
                        Text("\(catLabel) · Change")
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .buttonStyle(.plain)
                    .voice(.small, Ink.soft)
                    .frame(minHeight: 32, alignment: .leading)
                    if cat.shelf == .uncategorised && !s.latest.medical {
                        Button("Look up") {
                            Task {
                                let res = await desk.lookupMerchant(f, bill: s.latest, manual: true)
                                if let hit = res.hit {
                                    back = Back(said: "\(s.name): \(hit.shelf.heading) (\(hit.source))") {}
                                } else {
                                    back = Back(said: res.offline ? "Offline. Could not look up \(s.name)." : "Still uncategorised.") {}
                                }
                            }
                        }
                        .buttonStyle(.plain)
                        .voice(.small, Ink.text)
                        .underline()
                    }
                }
            } else {
                Text(catLabel).voice(.small, Ink.soft)
            }
            if let jump = s.jumpLine {
                LampLine(text: jump, lamp: .amber)
            }
        }
    }

    private func autoPayPanel(_ f: Folder, _ s: BillSeries.Series) -> some View {
        Panel {
            Toggle(isOn: Binding(
                get: { s.autoPay },
                set: { on in
                    let old = desk.word(f) { $0.setAutoPaySeries(f, key: s.merchantCurrencyKey, on: on) }
                    back = Back(said: "\(s.name): \(on ? "Auto-pay on" : "Pay by hand")") {
                        desk.word(f) { $0.restoreTold(f, old) }
                    }
                }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Auto-pay").voice(.strong)
                    Text(s.autoPaySource).voice(.small, Ink.soft)
                }
            }
            .disabled(f.state != .kept)
            .inPanel()
        }
    }

    private func noticePanel(_ s: BillSeries.Series) -> some View {
        let sub = BillSubs.sub(s.latest, today)
        let hasContract = sub.howToEnd != "Not in the papers yet"
        return Panel {
            GoRow(
                title: "Notice & contract",
                line: hasContract ? sub.howToEnd : "Not in the papers yet · Add contract"
            ) {
                if hasContract {
                    router.path.append(.bill(BillPlace(folder: place.folder, step: s.latest.id)))
                } else {
                    addContract = true
                }
            }
            .inPanel()
        }
    }

    private func monthSection(_ f: Folder, _ s: BillSeries.Series) -> some View {
        let title = s.monthCount == 1 ? "\(s.latestMonthLabel) · 1 invoice" : "\(s.latestMonthLabel) · \(s.monthCount) distinct invoices"
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Stencil(title).accessibilityAddTraits(.isHeader)
                Spacer(minLength: 8)
                if !s.monthTotalText.isEmpty {
                    Text(BillWords.glue(s.monthTotalText)).voice(.strong)
                }
            }
            Panel {
                ForEach(Array(s.monthCases.enumerated()), id: \.element.id) { idx, c in
                    if idx > 0 { Rule() }
                    seriesInvoiceRow(f, s, c)
                }
            }
        }
    }

    private func earlierSection(_ f: Folder, _ s: BillSeries.Series) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("Earlier · \(s.earlierCases.count) shown").accessibilityAddTraits(.isHeader)
            Panel {
                ForEach(Array(s.earlierCases.enumerated()), id: \.element.id) { idx, c in
                    if idx > 0 { Rule() }
                    seriesInvoiceRow(f, s, c)
                }
            }
        }
    }

    private func seriesInvoiceRow(_ f: Folder, _ s: BillSeries.Series, _ c: BillCase) -> some View {
        let day = BillSeries.anchor(c).map { BillCases.short($0, today) } ?? ""
        let tag = s.planTags[c.id] ?? ""
        let inv = c.info.number.isEmpty ? "" : "Inv \(c.info.number)"
        let head = [day, tag].filter { !$0.isEmpty }.joined(separator: " · ")
        let detail = [c.state, inv].filter { !$0.isEmpty }.joined(separator: " · ")
        let delta = s.deltas[c.id] ?? ""
        let sumText = delta.isEmpty ? BillsPage.sum(c) : "\(BillsPage.sum(c)) \(delta)"
        return VStack(alignment: .leading, spacing: 4) {
            MoneyRow(
                name: head.isEmpty ? c.name : head,
                amount: sumText,
                line: detail,
                lamp: c.open && !s.autoPay ? c.lamp : .off,
                spoken: [head, detail, BillsPage.sum(c), delta].filter { !$0.isEmpty }.joined(separator: ". ") + "."
            ) {
                router.path.append(.bill(BillPlace(folder: place.folder, step: c.id)))
            }
            if f.state == .kept {
                Button("Split from series") {
                    let old = desk.word(f) { $0.setSplitSeriesBill(f, step: c.id) }
                    back = Back(said: "\(c.name): split from series") {
                        desk.word(f) { $0.restoreTold(f, old) }
                    }
                }
                .voice(.small, Ink.soft)
                .buttonStyle(.plain)
                .frame(minHeight: 32, alignment: .leading)
            }
        }
        .inPanel()
    }

    private func actions(_ f: Folder, _ s: BillSeries.Series) -> some View {
        VStack(spacing: 8) {
            Button("Not recurring") {
                let old = desk.word(f) { $0.setNotRecurring(f, seriesKey: s.key) }
                desk.billOut = BillOut(folder: f.id, said: "\(s.name): marked not recurring", was: [], told: old)
                dismiss()
            }
            .buttonStyle(OutlineButton())
            Button("Add bill or contract") { addContract = true }
                .buttonStyle(OutlineButton())
        }
    }
}

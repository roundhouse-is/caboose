import SwiftData
import SwiftUI

extension RecipeParts {
    /// The parts of the kept recipe of `f`, or nil when it has none, it fails, or nothing of it can be drawn: then the general folder is drawn.
    @MainActor static func of(_ f: Folder, _ state: FolderState) -> [Part]? {
        guard let r = Recipes.of(f.recipe) else { return nil }
        let today = Day(.now, state.zone)
        return of(r, BillCases.of(state, zone: state.zone, today: today), today: today)
    }
}

/// One case of Your bills, as the page of the case is opened.
nonisolated struct BillPlace: Hashable { let folder: UUID, step: Int }

/// A folder drawn by its kept recipe, block by block, see docs/design/generated-folders.md. It has no summary and no Your turn on top unless its
/// recipe has them. The rows of the list stay those of the folder page, which brings its title, its papers and its mails.
struct FolderRecipe<Head: View, Papers: View, Mails: View>: View {
    let folder: Folder, parts: [RecipeParts.Part], open: Bool
    let head: () -> Head
    let ask: () -> Void, add: () -> Void, addBill: () -> Void
    let papers: (_ showAdd: Bool) -> Papers
    let mails: () -> Mails
    @Environment(Router.self) private var router
    /// The sections whose Show all was tapped, and whether the month is open.
    @State private var all = Set<String>()
    @State private var month = false

    init(folder: Folder, parts: [RecipeParts.Part], open: Bool, @ViewBuilder head: @escaping () -> Head, ask: @escaping () -> Void, add: @escaping () -> Void,
         addBill: @escaping () -> Void, @ViewBuilder papers: @escaping (_ showAdd: Bool) -> Papers, @ViewBuilder mails: @escaping () -> Mails) {
        self.folder = folder; self.parts = parts; self.open = open; self.head = head; self.ask = ask; self.add = add; self.addBill = addBill
        self.papers = papers; self.mails = mails
    }

    var body: some View {
        head()
        Group {
            if open {
                Pair {
                    Button("Ask about this", action: ask).buttonStyle(OutlineButton())
                    Button("Add", action: add).buttonStyle(OutlineButton())
                }
            } else {
                Button("Ask about this", action: ask).buttonStyle(OutlineButton())
            }
        }
        .padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        .sheet(isPresented: $month) {
            if let m = parts.compactMap({ if case .totals(let m) = $0 { m } else { nil } }).first {
                BillMonthSheet(month: m) { c in month = false; router.path.append(.bill(BillPlace(folder: folder.id, step: c.id))) }
            }
        }
        ForEach(Array(parts.enumerated()), id: \.offset) { _, p in part(p) }
    }

    @ViewBuilder private func part(_ p: RecipeParts.Part) -> some View {
        switch p {
        case .due(let cases):
            heading("To pay next")
            ForEach(cases) { row($0) }
        case .totals(let m):
            Button { month = true } label: {
                Text(BillTotals.line(m) ?? "").voice(.body).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    .padding(14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).card().contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Opens the month").padding(.top, 16).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        case .bills(let cases, let show, let section):
            let name = section.isEmpty ? "Bills" : BillSections.heading(section)
            heading(name)
            let shown = all.contains(section) ? cases : Array(cases.prefix(show))
            // Cases of one treatment stand under their visit line.
            if section == "medical" {
                ForEach(Array(BillVisit.groups(shown, Day(.now, .current)).enumerated()), id: \.offset) { _, g in
                    if let line = g.line {
                        Text(line).voice(.small, Ink.soft).bold().fixedSize(horizontal: false, vertical: true).padding(.top, 10).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
                    }
                    ForEach(g.cases) { row($0) }
                }
            } else { ForEach(shown) { row($0) } }
            if !all.contains(section), cases.count > show {
                Button("Show all (\(cases.count))") { all.insert(section) }.buttonStyle(OutlineButton()).accessibilityLabel("Show all \(cases.count) bills of \(name)")
                    .padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            }
        case .empty:
            VStack(alignment: .leading, spacing: 10) {
                Text("No bills yet").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                Text("Scan a bill or add a photo or PDF of one.").voice(.body).fixedSize(horizontal: false, vertical: true)
                if open { Button("Add a bill", action: addBill).buttonStyle(MainButton()) }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            .padding(.top, 16).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        case .papers: papers(!parts.contains(.empty))
        case .mails: mails()
        }
    }

    private func heading(_ name: String) -> some View {
        Stencil(name).padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
    }
    private func row(_ c: BillCase) -> some View {
        BillRow(c: c) { router.path.append(.bill(BillPlace(folder: folder.id, step: c.id))) }.padding(.trailing, 8).plainRow()
    }
}

/// One case of Your bills, read as one sentence. At the largest text the amount goes under the name, and the state under the amount.
struct BillRow: View {
    let c: BillCase, tap: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        Button(action: tap) {
            VStack(alignment: .leading, spacing: 4) {
                if type.isAccessibilitySize || c.amount.isEmpty {
                    Text(c.name).voice(.strong).lineLimit(3).minimumScaleFactor(0.6).fixedSize(horizontal: false, vertical: true)
                    if !c.amount.isEmpty { Text(c.amount).voice(.strong).fixedSize(horizontal: false, vertical: true) }
                    BillState(c: c)
                    if !c.payBy.isEmpty { PayBy(payBy: c.payBy, big: type.isAccessibilitySize) }
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Text(c.name).voice(.strong).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                        Text(c.amount).voice(.strong).fixedSize()
                    }
                    if !c.payBy.isEmpty { PayBy(payBy: c.payBy, big: type.isAccessibilitySize) }
                    BillState(c: c)
                }
            }
            .multilineTextAlignment(.leading).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore).accessibilityLabel(c.spoken).accessibilityAddTraits(.isButton)
    }
}

/// The state in words, with its lamp before them. A state without a lamp has no dot.
struct BillState: View {
    let c: BillCase
    /// How far above the baseline the middle of the lamp sits: half the height of a small letter, so it stays on the first line when the words wrap.
    @ScaledMetric(relativeTo: .body) private var lift: CGFloat = 6
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            if let color = Self.color(c.lamp) { Lamp(color: color, size: 10).alignmentGuide(.firstTextBaseline) { d in d[VerticalAlignment.center] + lift } }
            Text(c.state).voice(.body).fixedSize(horizontal: false, vertical: true)
        }
    }
    static func color(_ l: BillCase.Lamp) -> Color? {
        switch l {
        case .red: Ink.red
        case .amber: Ink.amber
        case .green: Ink.green
        case .off: nil
        }
    }
}

/// The page of one case: what is owed, to whom, from which paper, and Pay or Paid. Caboose's own page, so nothing here asks first.
struct BillCasePage: View {
    let place: BillPlace
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Query private var found: [Folder]
    /// Your health, for the visit of a medical bill.
    @Query(filter: #Predicate<Folder> { $0.kindName == "health" }) private var health: [Folder]
    @State private var ticket: FolderMail?
    @State private var back: Back?
    @State private var moving = false
    @Environment(\.dynamicTypeSize) private var type
    private struct Back: Identifiable { let id = UUID(), said: String, undo: (() -> Void)? }

    init(place: BillPlace) { self.place = place; let id = place.folder; _found = Query(filter: #Predicate { $0.id == id }) }
    private var desk: FolderDesk { app.folders }

    var body: some View {
        let f = found.first, state = f.map { FolderState($0.mails, $0.entries) } ?? FolderState([], []), today = Day(.now, state.zone)
        let c = BillCases.of(state, zone: state.zone, today: today).first { $0.id == place.step }
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let f, let c, let step = state.bills.first(where: { $0.0.id == c.id })?.0 {
                    page(f, c, step, state, today)
                } else {
                    Text("This bill is no longer in the folder.").voice(.body).fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .groundedFlush().navigationTitle(c?.name ?? "Bill").toolbarTitleDisplayMode(.inline)
        // The name stands as the title of the page, as on the folder page, and not twice.
        .toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .paperOpen($ticket) { m in router.path.append(.mail(FolderPlace(folder: place.folder, mail: m.id))) }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
    }

    @ViewBuilder private func page(_ f: Folder, _ c: BillCase, _ step: FolderEntry, _ state: FolderState, _ today: Day) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(c.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            Rule(heavy: true)
        }
        // The receipt of Paid stands in the page under the name, so it covers nothing and is seen with the state it changed.
        if let back { UndoBar(said: back.said, undo: back.undo.map { undo in { undo(); self.back = nil } }, inline: true) }
        VStack(alignment: .leading, spacing: 14) {
            if !c.amount.isEmpty { line("Amount now") { Text(c.amount).voice(.title).fixedSize(horizontal: false, vertical: true) } }
            line("Pay by") {
                Text(c.due.map { FolderBill.day($0, today).replacingOccurrences(of: " ", with: "\u{00A0}") } ?? "No pay-by day").voice(.body).fixedSize(horizontal: false, vertical: true)
                if c.info.counted { Text("Counted from the date of the bill").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            line("State") { BillState(c: c) }
            if let visit = BillVisit.line(c.info, today) { line("Visit") { Text(visit).voice(.body).fixedSize(horizontal: false, vertical: true) } }
            line("Section") {
                Text(BillSections.heading(c.section)).voice(.body).fixedSize(horizontal: false, vertical: true)
                if c.how == BillSections.unsure { Text("Section not sure. Move it if it is wrong.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        if f.state == .kept {
            Button(moving ? "Keep it here" : "Move to another section") { moving.toggle() }.buttonStyle(OutlineButton())
        }
        if f.state == .kept, moving {
            VStack(alignment: .leading, spacing: 10) {
                Stencil("Move to").padding(.top, 6).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 0) {
                    let others = BillSections.all.filter { $0.key != c.section }
                    ForEach(Array(others.enumerated()), id: \.element.key) { i, s in
                        if i > 0 { Rule() }
                        Button { move(f, c, s.key) } label: {
                            Text(s.heading).voice(.body).fixedSize(horizontal: false, vertical: true)
                                .padding(.horizontal, 14).padding(.vertical, 14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(.rect)
                        }
                        .buttonStyle(.plain).accessibilityLabel("Move the bill to \(s.heading)")
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading).card()
            }
        }
        // The visit is in Your health already: this links to it and holds no copy.
        if c.section == "medical", let h = health.first(where: { $0.state != .removed }),
           BillVisit.inHealth(c.info.treated, h.entries.filter { !$0.gone && $0.kind == .appointment }.map { (id: Int64($0.id), value: $0.value) }) != nil {
            Button("See the visit in Your health") { router.path.append(.folder(h.id)) }.buttonStyle(OutlineButton())
        }
        let account = c.info.account.filter { !$0.isWhitespace }, reference = c.info.reference
        if !account.isEmpty || !reference.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Stencil(c.open ? "Pay to" : "Paid to").padding(.top, 6).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 14) {
                    Text(c.paidTo.isEmpty ? c.name : c.paidTo).voice(.strong).lineLimit(3).minimumScaleFactor(0.6).fixedSize(horizontal: false, vertical: true)
                    if !account.isEmpty { copyable("Account", stride(from: 0, to: account.count, by: 4).map { i in String(Array(account)[i..<min(i + 4, account.count)]) }.joined(separator: " "), account) }
                    if !reference.isEmpty { copyable("Reference", reference, reference) }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
            }
        }
        if let paper = source(state, step) {
            // The rows of a medical case stay open; its paper opens only after the lock, as health papers do.
            let locked = c.section == "medical" && { _ = app.lock.revision; return app.lock.isShut }()
            VStack(alignment: .leading, spacing: 10) {
                Stencil("Steps").padding(.top, 6).accessibilityAddTraits(.isHeader)
                if locked {
                    Button { Task { _ = await app.lock.unlock() } } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Unlock to open the paper").voice(.strong).fixedSize(horizontal: false, vertical: true)
                            Text("Papers of a medical bill are kept as safe as Your health.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        }
                        .multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).card(Ink.edge).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityHint("Asks for your screen lock")
                } else {
                Button { ticket = paper } label: {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(paper.subject.isBlank ? "The bill" : paper.subject).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            Text(PaperWords.from(paper)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        }
                        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                        if !type.isAccessibilitySize { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
                    }
                    .padding(14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).card(Ink.edge).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Opens its paper")
                }
            }
        }
        if f.state == .kept {
            if c.open {
                // Pay first at every size, and the two stacked full width when they do not fit side by side.
                Pair { payButton(c, source(state, step)); paidButton(f, c) }
            } else {
                Button("Not paid after all") { notPaid(f, step, state) }.buttonStyle(OutlineButton())
            }
        }
    }

    private func source(_ state: FolderState, _ step: FolderEntry) -> FolderMail? { state.mails.first { $0.id == step.mail && $0.isPaper } }
    private func payButton(_ c: BillCase, _ paper: FolderMail?) -> some View {
        Button("Pay") { pay(paper) }.buttonStyle(MainButton()).accessibilityLabel("Pay \(c.name)")
    }
    private func paidButton(_ f: Folder, _ c: BillCase) -> some View {
        Button("Paid") { paid(f, c) }.buttonStyle(OutlineButton()).accessibilityLabel("Paid, mark it paid")
    }

    private func line(_ label: String, @ViewBuilder _ value: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).voice(.small, Ink.soft)
            value()
        }
        .frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
    }
    /// A value on its own line that wraps anywhere, with Copy under it.
    private func copyable(_ label: String, _ shown: String, _ copied: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            line(label) { Text(shown).voice(.mono).textSelection(.enabled).fixedSize(horizontal: false, vertical: true) }
            BillCopyButton(title: label, value: copied, outline: true)
        }
    }

    private func paid(_ f: Folder, _ c: BillCase) {
        guard let done = desk.word(f, { $0.done(f, step: c.id) }) else { return }
        back = Back(said: "Marked paid") { desk.word(f) { $0.untell(f, [done]) } }
    }
    private func move(_ f: Folder, _ c: BillCase, _ section: String) {
        moving = false
        guard let old = desk.word(f, { $0.moveBill(f, step: c.id, to: section) }) else { return }
        back = Back(said: "Moved to \(BillSections.heading(section))") { desk.word(f) { $0.undo(f, entries: [old]) } }
    }
    private func notPaid(_ f: Folder, _ step: FolderEntry, _ state: FolderState) {
        guard let done = BillCases.paidBy(step, state) else { return }
        desk.word(f) { $0.untell(f, [done.id]) }
    }
    /// The bill card of Pay a bill, unchanged, read again from the paper of the case, in a new chat.
    private func pay(_ paper: FolderMail?) {
        let chat = ChatModel(app)
        let file = paper?.file
        let data = file.flatMap { try? Data(contentsOf: FolderFiles.url(app.store, $0)) }
        router.open(chat)
        chat.payFrom(data, kind: file?.kind ?? "", words: paper?.text ?? "")
    }
}

/// "Pay by Mon 28 Dec" with the date whole. At the largest text the label stands above the date, so a long date never splits.
struct PayBy: View {
    let payBy: String, big: Bool
    var body: some View {
        let label = "Pay by "
        let date = payBy.hasPrefix(label) ? String(payBy.dropFirst(label.count)).replacingOccurrences(of: " ", with: "\u{00A0}") : payBy
        if !payBy.hasPrefix(label) { Text(payBy).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        else if big {
            VStack(alignment: .leading, spacing: 0) {
                Text("Pay by").voice(.small, Ink.soft)
                Text(date).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
        } else { Text(label + date).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
    }
}

/// The month of the line under To pay next: what is open, what was paid and what is not counted, each case a row that opens its page.
struct BillMonthSheet: View {
    let month: BillTotals.Month, open: (BillCase) -> Void
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        VStack(spacing: 0) {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text(month.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                Text(BillTotals.body(month) ?? "").voice(.body).fixedSize(horizontal: false, vertical: true)
                section("To pay", month.open.filter { c in !month.check.contains { $0.id == c.id } })
                section("Paid", month.paid.filter { c in !month.check.contains { $0.id == c.id } })
                section("Not counted: check the amount", month.check)
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        Button("Done") { dismiss() }.buttonStyle(OutlineButton()).padding(.horizontal, 20).padding(.vertical, 12)
        }
        .grounded()
    }
    @ViewBuilder private func section(_ title: String, _ cases: [BillCase]) -> some View {
        if !cases.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Stencil(title).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(cases.enumerated()), id: \.element.id) { i, c in
                        if i > 0 { Rule() }
                        BillRow(c: c) { open(c) }.padding(.horizontal, 14)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading).card()
            }
        }
    }
}

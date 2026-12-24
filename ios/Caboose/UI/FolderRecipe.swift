import SwiftData
import SwiftUI

extension RecipeParts {
    /// The parts of the kept recipe of `f`, or nil when it has none, it fails, or nothing of it can be drawn: then the general folder is drawn.
    @MainActor static func of(_ f: Folder, _ state: FolderState) -> [Part]? {
        guard let r = Recipes.of(f.recipe) else { return nil }
        let today = Day(.now, state.zone)
        // A folder that holds papers, mails or entries has found something, even when none of them gave a bill.
        let none = state.mails.isEmpty && state.timeline.isEmpty
        return of(r, BillCases.of(state, zone: state.zone, today: today), today: today, none: none)
    }
}

/// One case of Your bills, as the page of the case is opened.
nonisolated struct BillPlace: Hashable { let folder: UUID, step: Int }

/// A folder drawn by its kept recipe, block by block, see docs/design/generated-folders.md. It has no summary and no Your turn on top unless its
/// recipe has them. The rows of the list stay those of the folder page, which brings its title, its papers and its mails.
struct FolderRecipe<Head: View, Work: View, Papers: View, Mails: View>: View {
    let folder: Folder, parts: [RecipeParts.Part], open: Bool
    let head: () -> Head
    let add: () -> Void, addBill: () -> Void
    /// Work, the questions asked from the box at the foot of the page.
    let work: () -> Work
    let papers: (_ showAdd: Bool) -> Papers
    let mails: () -> Mails
    @Environment(Router.self) private var router
    /// The sections whose Show all was tapped, and whether the month is open.
    @State private var all = Set<String>()
    @State private var month = false

    init(folder: Folder, parts: [RecipeParts.Part], open: Bool, @ViewBuilder head: @escaping () -> Head, @ViewBuilder work: @escaping () -> Work, add: @escaping () -> Void,
         addBill: @escaping () -> Void, @ViewBuilder papers: @escaping (_ showAdd: Bool) -> Papers, @ViewBuilder mails: @escaping () -> Mails) {
        self.folder = folder; self.parts = parts; self.open = open; self.head = head; self.work = work; self.add = add; self.addBill = addBill
        self.papers = papers; self.mails = mails
    }

    var body: some View {
        head()
        if open { Button("Add", action: add).buttonStyle(OutlineButton()).padding(.top, 8).plainRow().listRowSeparator(.hidden) }
        work()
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
                Text(BillCasePage.keep(BillTotals.line(m) ?? "")).voice(.body).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    .padding(14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).card().contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Opens the month").padding(.top, 16).plainRow().listRowSeparator(.hidden)
        case .bills(let cases, let show, let section):
            let name = section.isEmpty ? "Bills" : BillSections.heading(section)
            heading(name)
            let shown = all.contains(section) ? cases : Array(cases.prefix(show))
            // Cases of one treatment stand under their visit line.
            if section == "medical" {
                ForEach(Array(BillVisit.groups(shown, Day(.now, .current)).enumerated()), id: \.offset) { _, g in
                    if let line = g.line {
                        Text(line).voice(.small, Ink.soft).bold().fixedSize(horizontal: false, vertical: true).padding(.top, 10).plainRow().listRowSeparator(.hidden)
                    }
                    ForEach(g.cases) { row($0) }
                }
            } else { ForEach(shown) { row($0) } }
            if !all.contains(section), cases.count > show {
                Button("Show all (\(cases.count))") { all.insert(section) }.buttonStyle(OutlineButton()).accessibilityLabel("Show all \(cases.count) bills of \(name)")
                    .padding(.top, 8).plainRow().listRowSeparator(.hidden)
            }
        case .subs(let subs, let show, let total):
            heading(BillSections.heading(BillSections.subscriptions))
            if !total.isEmpty {
                Text(BillCasePage.keep(total)).voice(.body).fixedSize(horizontal: false, vertical: true).padding(14)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).card().plainRow().listRowSeparator(.hidden)
            }
            let shown = all.contains("|subs|") ? subs : Array(subs.prefix(show))
            ForEach(Array(shown.enumerated()), id: \.element.id) { _, s in
                SubscriptionRow(s: s, open: open, tap: { router.path.append(.bill(BillPlace(folder: folder.id, step: s.id))) }, addContract: addBill)
                    .plainRow()
            }
            if shown.count < subs.count {
                Button("Show all (\(subs.count))") { all.insert("|subs|") }.buttonStyle(OutlineButton()).accessibilityLabel("Show all \(subs.count) subscriptions")
                    .padding(.top, 8).plainRow().listRowSeparator(.hidden)
            }
        case .empty:
            VStack(alignment: .leading, spacing: 10) {
                Text("No bills yet").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                Text("Scan a bill or add a photo or PDF of one.").voice(.body).fixedSize(horizontal: false, vertical: true)
                if open { Button("Add a bill", action: addBill).buttonStyle(MainButton()) }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            .padding(.top, 16).plainRow().listRowSeparator(.hidden)
        case .papers: papers(!parts.contains(.empty))
        case .mails: mails()
        }
    }

    private func heading(_ name: String) -> some View {
        Stencil(name).padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
    }
    private func row(_ c: BillCase) -> some View {
        BillRow(c: c) { router.path.append(.bill(BillPlace(folder: folder.id, step: c.id))) }.plainRow()
    }
}

/// A subscription row: name and what for, per month and per year, next charge and how to end it.
struct SubscriptionRow: View {
    let s: BillSubs.Sub, open: Bool, tap: () -> Void, addContract: () -> Void
    private var spoken: String {
        var parts = [s.displayName]
        if !s.money.isEmpty { parts.append(s.money) }
        if !s.next.isEmpty { parts.append("Next charge \(s.next)") }
        parts.append(s.end)
        return parts.joined(separator: ". ") + "."
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button(action: tap) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(s.displayName).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if !s.money.isEmpty { Text(s.money).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    if !s.next.isEmpty { Text("Next charge " + s.next.replacingOccurrences(of: " ", with: "\u{00A0}")).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    Text(s.end).voice(.body).fixedSize(horizontal: false, vertical: true)
                }
                .multilineTextAlignment(.leading).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(spoken).accessibilityAddTraits(.isButton)
            if s.end == "End date not known", open {
                Button("Add \(s.name) contract", action: addContract).buttonStyle(OutlineButton())
            }
        }
    }
}

/// One case of Your bills, read as one sentence. At the largest text the amount goes under the name, and the state under the amount.
struct BillRow: View {
    let c: BillCase, hint: Bool, tap: () -> Void
    init(c: BillCase, hint: Bool = true, tap: @escaping () -> Void) { self.c = c; self.hint = hint; self.tap = tap }
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let showPayBy = !c.payBy.isEmpty && c.state != "Due today" && !c.state.hasPrefix("Due ")
        Button(action: tap) {
            VStack(alignment: .leading, spacing: 4) {
                if type.isAccessibilitySize || c.amount.isEmpty {
                    Text(c.name).voice(.strong).lineLimit(3).minimumScaleFactor(0.6).fixedSize(horizontal: false, vertical: true)
                    if !c.amount.isEmpty { Text(BillCasePage.keep(c.amount)).voice(.strong).fixedSize(horizontal: false, vertical: true) }
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Text(c.name).voice(.strong).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                        Text(BillCasePage.keep(c.amount)).voice(.strong).fixedSize()
                    }
                }
                BillState(c: c)
                if showPayBy { PayBy(payBy: c.payBy) }
                if c.compare != nil && hint { Text("May be the same bill. Compare.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            .multilineTextAlignment(.leading).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore).accessibilityLabel(c.spoken + (c.compare != nil ? " May be the same bill. Compare." : "")).accessibilityAddTraits(.isButton)
    }
}

/// The state in words, with its lamp before them. A state without a lamp has no dot.
struct BillState: View {
    let c: BillCase
    @ScaledMetric(relativeTo: .body) private var dotSize: CGFloat = 10
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            if let color = Self.color(c.lamp) { Lamp(color: color, size: min(dotSize, 18)).firstLine(of: .body) }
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
    @State private var cancelSheet = false
    @State private var addContract = false
    @State private var writing = false
    @Environment(\.dynamicTypeSize) private var type
    private struct Back: Identifiable { let id = UUID(), said: String, undo: (() -> Void)? }

    init(place: BillPlace) { self.place = place; let id = place.folder; _found = Query(filter: #Predicate { $0.id == id }) }
    private var desk: FolderDesk { app.folders }

    var body: some View {
        let f = found.first, state = f.map { FolderState($0.mails, $0.entries) } ?? FolderState([], []), today = Day(.now, state.zone)
        let c = BillCases.of(state, zone: state.zone, today: today).first { $0.id == place.step }, medical = c?.section == "medical"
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
        .paperOpen($ticket, covered: medical) { read($0, medical) }
        .sheet(isPresented: $cancelSheet) { if let f = found.first { CancelSubSheet(folder: f, stepId: place.step) { msg in cancelSheet = false; back = Back(said: msg, undo: nil) } } }
        .sheet(isPresented: $addContract) { if let f = found.first { FolderAddSheet(folder: f, initialChoice: .photo) { msg, _ in addContract = false; back = Back(said: msg, undo: nil); desk.look(f.id, asked: true) } } }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
        .sheet(isPresented: $writing) {
            if let f = found.first,
               let c = BillCases.of(FolderState(f.mails, f.entries), zone: TimeZone.current, today: Day(.now, .current)).first(where: { $0.id == place.step }) {
                let state = FolderState(f.mails, f.entries)
                let today = Day(.now, state.zone)
                let step = state.bills.first { $0.0.id == c.id }?.0
                let srcMail = step.flatMap { s in state.mails.first { $0.id == s.mail && !$0.isPaper && !$0.own } }
                    ?? state.mails.last { m in !m.isPaper && !m.own && c.papers.contains { $0.mail == m.id } }
                let earlierPaid = c.open && c.papers.count > 1 ? c.papers.dropLast().lazy.compactMap { p in state.bills.first { $0.0.id == p.step }?.0 }.compactMap { BillCases.paidBy($0, state) }.first : nil
                let earlierProof = earlierPaid.flatMap(BillMail.paidOf)
                let earlierDay = earlierProof.flatMap { $0.day.isEmpty ? nil : Day($0.day) } ?? earlierPaid.map { Day($0.at, state.zone) }
                let draft = BillMail.paidDraft(c, proof: earlierProof, paid: earlierDay, replyTo: srcMail?.sender ?? "", today: today)
                BillPaidMailSheet(folder: f, caseName: c.name, initial: draft, boxId: srcMail?.box ?? 0) { msg in
                    writing = false
                    back = Back(said: msg, undo: nil)
                }
            }
        }
    }

    /// The mail page of a medical bill is under the lock, as its papers are.
    private func read(_ m: FolderMail, _ medical: Bool) { router.path.append(.mail(FolderPlace(folder: place.folder, mail: m.id, locked: medical))) }

    @ViewBuilder private func page(_ f: Folder, _ c: BillCase, _ step: FolderEntry, _ state: FolderState, _ today: Day) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(c.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            Rule(heavy: true)
        }
        // The receipt of Paid stands in the page under the name, so it covers nothing and is seen with the state it changed.
        if let back { UndoBar(said: back.said, undo: back.undo.map { undo in { undo(); self.back = nil } }, inline: true) }
        VStack(alignment: .leading, spacing: 14) {
            let futureDebit = c.info.paper == BillPaper.debit && c.paid.map { $0 > today } == true
            if !c.amount.isEmpty { line(c.open || futureDebit ? "Amount now" : "Amount paid") { Text(Self.keep(c.amount)).voice(.title).fixedSize(horizontal: false, vertical: true) } }
            if c.info.paper == BillPaper.debit {
                line("Taken on") {
                    Text(c.paid.map { FolderBill.day($0, today).replacingOccurrences(of: " ", with: "\u{00A0}") } ?? "No pay-by day").voice(.body).fixedSize(horizontal: false, vertical: true)
                    if c.info.counted { Text("Counted from the date of the bill").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
            } else if !c.settledByPaper && (c.open || c.due != nil) {
                line("Pay by") {
                    Text(c.due.map { FolderBill.day($0, today).replacingOccurrences(of: " ", with: "\u{00A0}") } ?? "No pay-by day").voice(.body).fixedSize(horizontal: false, vertical: true)
                    if c.info.counted { Text("Counted from the date of the bill").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
            }
            line("State") { BillState(c: c) }
            if !c.again.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Text(c.again).voice(.body).fixedSize(horizontal: false, vertical: true)
                    if f.state == .kept {
                        ButtonPairView {
                            Button("I paid, write to them") { writing = true }.buttonStyle(MainButton())
                            if let prior = earlierPaid(c, state) {
                                Button("Not paid after all") { notPaidEntry(f, prior) }.buttonStyle(OutlineButton())
                            }
                        }
                    }
                }
            }
            if !c.sums.isEmpty { line("Check the amount") { Text(Self.keep(c.sums)).voice(.strong).fixedSize(horizontal: false, vertical: true) } }
            if let visit = BillVisit.line(c.info, today) { line("Visit") { Text(visit).voice(.body).fixedSize(horizontal: false, vertical: true) } }
            line("Section") {
                Text(BillSections.heading(c.section)).voice(.body).fixedSize(horizontal: false, vertical: true)
                if c.how == BillSections.unsure { Text("Section not sure. Move it if it is wrong.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        if c.section == BillSections.subscriptions {
            let sub = BillSubs.sub(c, today)
            VStack(alignment: .leading, spacing: 10) {
                Stencil("Subscription").padding(.top, 6).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 14) {
                    if !sub.what.isEmpty { line("What for") { Text(sub.what.prefix(1).uppercased() + sub.what.dropFirst()).voice(.body).fixedSize(horizontal: false, vertical: true) } }
                    if !sub.money.isEmpty { line("Amount") { Text(sub.money).voice(.body).fixedSize(horizontal: false, vertical: true) } }
                    if !sub.next.isEmpty { line("Next charge") { Text(sub.next.replacingOccurrences(of: " ", with: "\u{00A0}")).voice(.body).fixedSize(horizontal: false, vertical: true) } }
                    line("How to end it") { Text(sub.howToEnd).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    if !sub.ends.isEmpty { line("Ends") { Text(sub.ends).voice(.body).fixedSize(horizontal: false, vertical: true) } }
                    if !sub.sub.term.value.isEmpty { clauseLine("Term", sub.sub) }
                    if !sub.sub.notice.value.isEmpty { clauseLine("Notice period", sub.sub, clause: sub.sub.notice) }
                    if !sub.sub.renewal.value.isEmpty { clauseLine("Renewal", sub.sub, clause: sub.sub.renewal) }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
            }
            if f.state == .kept {
                Button("Write to cancel") { if !sub.cancelUrl.isEmpty { openCancelPage(sub.cancelUrl) } else { cancelSheet = true } }
                    .buttonStyle(OutlineButton()).accessibilityLabel("Write to cancel \(c.name)")
                if sub.end == "End date not known" {
                    Button("Add \(sub.name) contract") { addContract = true }.buttonStyle(OutlineButton())
                }
            }
        }
        if f.state == .kept, let cmp = c.compare { compare(f, c, cmp, today) }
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
           BillVisit.inHealth(c.info.treated, FolderPapers.counted(h.mails, h.entries).filter { !$0.gone && $0.kind == .appointment }.map { (id: Int64($0.id), value: $0.value) }) != nil {
            Button("See the visit in Your health") { router.path.append(.folder(h.id)) }.buttonStyle(OutlineButton())
        }
        let account = c.settledByPaper ? "" : c.info.account.filter { !$0.isWhitespace }, reference = c.settledByPaper ? "" : c.info.reference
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
        let receiptMail: FolderMail? = {
            guard let proof = c.paidProof, proof.how == BillMail.howMail, proof.mail > 0, let m = state.mails.first(where: { $0.id == proof.mail }),
                  !c.papers.contains(where: { $0.mail == m.id }) else { return nil }
            return m
        }()
        if c.papers.count > 1 || receiptMail != nil {
            VStack(alignment: .leading, spacing: 10) {
                Stencil("Steps").padding(.top, 6).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(c.papers.enumerated()), id: \.element.step) { i, p in
                        if let m = state.mails.first(where: { $0.id == p.mail }) {
                            if i > 0 { Rule() }
                            let dateText = p.day.map { FolderBill.day($0, today) }
                            let amtText = [p.info.amount, p.info.currency].filter { !$0.isEmpty }.joined(separator: " ").nilIfEmpty
                            let detail = Self.keep(m.isPaper
                                ? [dateText, amtText].compactMap(\.self).joined(separator: ", ")
                                : [BillMail.stepMailSource(m), dateText, amtText].compactMap(\.self).joined(separator: ", "))
                            Button {
                                if m.isPaper { ticket = m } else { read(m, c.section == "medical") }
                            } label: {
                                HStack(spacing: 12) {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(p.label).voice(.strong).fixedSize(horizontal: false, vertical: true)
                                        Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                    }
                                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                                    if !type.isAccessibilitySize { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
                                }
                                .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(.rect)
                            }
                            .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityLabel(m.isPaper ? "Open the \(p.label) paper" : "Open the \(p.label) mail")
                        }
                    }
                    if let rm = receiptMail {
                        if !c.papers.isEmpty { Rule() }
                        let rDay = c.paid.map { FolderBill.day($0, today) }
                        let detail = Self.keep([BillMail.stepMailSource(rm), rDay].compactMap(\.self).joined(separator: ", "))
                        Button {
                            read(rm, c.section == "medical")
                        } label: {
                            HStack(spacing: 12) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("Payment confirmation").voice(.strong).fixedSize(horizontal: false, vertical: true)
                                    Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                }
                                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                                if !type.isAccessibilitySize { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
                            }
                            .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(.rect)
                        }
                        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityLabel("Open payment confirmation mail")
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading).card()
            }
        } else if let paper = state.mails.first(where: { $0.id == step.mail }) {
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
                Button {
                    if paper.isPaper { ticket = paper } else { read(paper, c.section == "medical") }
                } label: {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(paper.subject.isBlank ? "The bill" : paper.subject).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            Text(paper.isPaper ? PaperWords.from(paper) : BillMail.stepMailSource(paper)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        }
                        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                        if !type.isAccessibilitySize { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
                    }
                    .padding(14).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).card().contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(paper.isPaper ? "Opens its paper" : "Opens its mail")
                }
            }
        }
        if f.state == .kept {
            if c.open {
                // Pay first at every size, and the two stacked full width when they do not fit side by side.
                Pair { payButton(c, source(state, step)); paidButton(f, c) }
            } else if !c.settledByPaper {
                Button("Not paid after all") { notPaid(f, step, state) }.buttonStyle(OutlineButton())
            }
        }
    }

    /// Two papers side by side, and the question whether they are one bill. At the largest text they stand one above the other.
    @ViewBuilder private func compare(_ f: Folder, _ c: BillCase, _ cmp: Compare, _ today: Day) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Is this the same bill?").voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            if !cmp.why.isEmpty { Text(Self.keep(cmp.why)).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 12) { side("Earlier", cmp.there, today); side("This paper", cmp.here, today) }
            } else {
                HStack(alignment: .top, spacing: 12) { side("Earlier", cmp.there, today); side("This paper", cmp.here, today) }
            }
            ActionPair {
                Button("Not the same") { join(f, c, false) }.buttonStyle(OutlineButton()).accessibilityLabel("These papers are not the same bill")
            } main: {
                Button("Same bill") { join(f, c, true) }.buttonStyle(MainButton()).accessibilityLabel("These papers are the same bill")
            }
        }
    }
    private func side(_ title: String, _ p: CasePaper, _ today: Day) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).voice(.small, Ink.soft)
            Text(p.label + (p.day.map { ", " + FolderBill.day($0, today).replacingOccurrences(of: " ", with: "\u{00A0}") } ?? "")).voice(.strong).fixedSize(horizontal: false, vertical: true)
            let amount = [p.info.amount, p.info.currency].filter { !$0.isEmpty }.joined(separator: " ")
            if !amount.isEmpty { Text(Self.keep(amount)).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !p.info.number.isEmpty { Text("Number \(p.info.number)").voice(.body).fixedSize(horizontal: false, vertical: true) }
            ForEach(Array(p.info.lines.enumerated()), id: \.offset) { _, l in
                Text(Self.keep("\(l.label.prefix(1).uppercased() + l.label.dropFirst()) \(l.amount)")).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            if let d = Day(p.info.due) { Text("Pay by " + FolderBill.day(d, today).replacingOccurrences(of: " ", with: "\u{00A0}")).voice(.body).fixedSize(horizontal: false, vertical: true) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card().accessibilityElement(children: .combine)
    }
    /// A sum, an amount and its currency stay on one line each: no break before the plus or inside "1,257.50 EUR". At display time only.
    static func keep(_ s: String) -> String {
        s.replacingOccurrences(of: " + ", with: "\u{00A0}+ ").replacingOccurrences(of: #"(\d) (EUR|USD|GBP|CHF)"#, with: "$1\u{00A0}$2", options: .regularExpression)
    }
    private func join(_ f: Folder, _ c: BillCase, _ same: Bool) {
        guard let old = desk.word(f, { $0.joinBill(f, step: c.id, same: same) }) else { return }
        back = Back(said: same ? "Joined to the bill" : "Kept apart") { Task { await desk.act(f) { await $0.undo(f, entries: [old]) } } }
    }

    private func source(_ state: FolderState, _ step: FolderEntry) -> FolderMail? { state.mails.first { $0.id == step.mail && $0.isPaper } }
    private func payButton(_ c: BillCase, _ paper: FolderMail?) -> some View {
        Button("Pay") { pay(paper) }.buttonStyle(MainButton()).accessibilityLabel("Pay \(c.name)")
    }
    private func paidButton(_ f: Folder, _ c: BillCase) -> some View {
        Button("Paid") { paid(f, c) }.buttonStyle(OutlineButton()).accessibilityLabel("Paid, mark it paid")
    }

    private func clauseLine(_ label: String, _ d: BillSubs.Data, clause: BillSubs.Clause? = nil) -> some View {
        let c = clause ?? d.term
        return line(label) {
            Text(c.value).voice(.body).fixedSize(horizontal: false, vertical: true)
            if !c.quote.isEmpty { Text(c.quote).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        }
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
        back = Back(said: "Moved to \(BillSections.heading(section))") { Task { await desk.act(f) { await $0.undo(f, entries: [old]) } } }
    }
    private func earlierPaid(_ c: BillCase, _ state: FolderState) -> FolderEntry? {
        guard c.open, c.papers.count > 1 else { return nil }
        return c.papers.dropLast().lazy.compactMap { p in state.bills.first { $0.0.id == p.step }?.0 }.compactMap { BillCases.paidBy($0, state) }.first
    }
    private func notPaidEntry(_ f: Folder, _ done: FolderEntry) {
        Task {
            let old = await desk.act(f) { await $0.takeOut(f, done.id) }
            if !old.isEmpty { back = Back(said: "Marked unpaid") { Task { await desk.act(f) { await $0.undo(f, entries: old) } } } }
        }
    }
    private func notPaid(_ f: Folder, _ step: FolderEntry, _ state: FolderState) {
        guard let done = BillCases.paidBy(step, state) else { return }
        notPaidEntry(f, done)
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

/// "Pay by Mon 28 Dec" with non-breaking spaces so the label and date stay together on one line.
struct PayBy: View {
    let payBy: String
    var body: some View {
        let label = "Pay by "
        let date = payBy.hasPrefix(label) ? String(payBy.dropFirst(label.count)).replacingOccurrences(of: " ", with: "\u{00A0}") : payBy
        if !payBy.hasPrefix(label) { Text(payBy).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        else { Text("Pay\u{00A0}by\u{00A0}\(date)").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true) }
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
                section("To pay", month.open.filter { c in !month.check.contains { $0.id == c.id } && c.compare == nil })
                section("Paid", month.paid.filter { c in !month.check.contains { $0.id == c.id } && c.compare == nil })
                section(month.waiting.isEmpty ? "Not counted: check the amount" : "Not counted", month.check, waiting: month.waiting)
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        Button("Done") { dismiss() }.buttonStyle(OutlineButton()).padding(.horizontal, 20).padding(.vertical, 12)
        }
        .grounded()
    }
    @ViewBuilder private func section(_ title: String, _ cases: [BillCase], waiting: [BillCase] = []) -> some View {
        if !cases.isEmpty || !waiting.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Stencil(title).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array((cases.map { ($0, false) } + waiting.map { ($0, true) }).enumerated()), id: \.element.0.id) { i, x in
                        if i > 0 { Rule() }
                        BillRow(c: x.0, hint: !x.1) { open(x.0) }.padding(.horizontal, 14)
                        if x.1 { Text(BillTotals.waiting).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 14).padding(.bottom, 12) }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading).card()
            }
        }
    }
}

private extension String { var nilIfEmpty: String? { isEmpty ? nil : self } }

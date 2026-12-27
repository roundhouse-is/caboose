import Network
import SwiftData
import SwiftUI

/// What the page of a trip and the list itself know of the packing list.
@Observable final class PackLook { var held: PackDesk.Held?; fileprivate(set) var net = Packing.Net.fine; fileprivate var turn = 0 }

extension View {
    /// Works out the packing list of `folder` into `look`, again when something of it changes. Only while the list is `open` the forecast is asked for.
    func packs(_ folder: Folder?, _ look: PackLook, open: Bool = false) -> some View { modifier(PackLooks(folder: folder, look: look, open: open)) }
}
private struct PackLooks: ViewModifier {
    let folder: Folder?, look: PackLook, open: Bool
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @Query(sort: \Memory.created) private var memories: [Memory]
    @Query(filter: #Predicate<Folder> { $0.kindName == "health" }) private var health: [Folder]
    @State private var on = true
    private struct Key: Equatable { let id: UUID?, kind: String, state: String, name: String, turns: Int, trip: Data?, told: String?, health: [Int], things: [AboutThing], off: Bool, shut: Bool, net: Packing.Net, turn: Int, active: Bool }
    private struct Wants: Equatable { let towns: [PackSky.Town], open: [[String]], on: Bool, active: Bool }

    func body(content: Content) -> some View {
        let live = folder?.kindName == Folder.tripKind, active = phase != .background, v = look.held, shows = open || v.map { $0.at != .nowhere } ?? false
        content
            .task(id: live ? Key(id: folder?.id, kind: folder?.kindName ?? "", state: folder?.stateName ?? "", name: folder?.shown ?? "", turns: folder?.turns ?? 0, trip: folder?.tripData, told: folder?.toldText, health: health.map(\.turns),
                                 things: memories.map(\.thing).filter(AboutMe.packs), off: app.settings.aboutOff, shut: app.lock.shutNow, net: look.net, turn: look.turn, active: active) : nil) {
                guard let folder, live else { look.held = nil; return }
                let new = await PackDesk(app).view(folder, net: look.net)
                if !Task.isCancelled { look.held = new }
            }
            .task(id: shows && v?.closed == false ? Wants(towns: v?.towns ?? [], open: v?.open ?? [], on: on, active: active) : nil) {
                guard active, let v = look.held, shows, !v.closed, await PackDesk(app).find(v) else { return }
                look.turn += 1
            }
            .task(id: open && v?.closed == false ? Wants(towns: v?.near ?? [], open: [], on: on, active: active) : nil) {
                guard open, active, let v = look.held, !v.closed, !v.near.isEmpty else { return }
                look.net = .asking
                let net = await PackDesk(app).ask(v)
                look.net = Task.isCancelled ? .fine : net
                look.turn += 1
            }
            .task(id: open) { if open { for await p in NWPathMonitor() { on = p.status == .satisfied } } }
    }
}

/// The row on the page of a trip.
struct PackRow: View {
    let folder: UUID, held: PackDesk.Held
    @Environment(Router.self) private var router
    var body: some View {
        VStack(spacing: 0) { Rule(); GoRow(title: FolderAdd.pack.label, line: held.sheet.row) { router.path.append(.pack(folder)) }.padding(.vertical, 4).accessibilityIdentifier("packing"); Rule() }
    }
}

/// The packing list of a trip: a tap on a line packs it. See docs/design/packing-list.md.
struct PackPage: View {
    let id: UUID
    @Query private var found: [Folder]
    @Query(sort: \Memory.created) private var memories: [Memory]
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var phase
    @Environment(\.openURL) private var openURL
    @State private var look = PackLook()
    @State private var adding = false
    @State private var more = false
    @State private var line: Packing.Line?
    @State private var lines = false
    @State private var changing: PackOwn?
    @State private var outside = false
    @State private var thing: UUID?
    @State private var about: AboutUndo?
    @State private var back: Back?
    @State private var token = UUID()
    private struct Back: Identifiable { let id = UUID(), said: String, undo: () -> Void }
    init(id: UUID) { self.id = id; _found = Query(filter: #Predicate { $0.id == id }) }

    private var folder: Folder? { found.first }
    private var desk: PackDesk { PackDesk(app) }
    /// The names go at once when the lock shuts, also before the list is worked out again.
    private func shut(_ s: Packing.Sheet) -> Bool { s.locked || !app.lock.hides([0: ""], away: phase == .background).isEmpty }
    private func protects(_ s: Packing.Sheet) -> Bool { s.locked || s.group(.medicines) != nil || !s.runsOut.isEmpty }

    var body: some View {
        let v = look.held, s = v?.sheet, live = v?.closed == false
        List {
            VStack(alignment: .leading, spacing: 10) {
                Text(FolderAdd.pack.label).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader); Rule(heavy: true)
                if let v, !v.sub.isEmpty { Text(BillWords.days(v.sub)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            .plainRow().listRowSeparator(.hidden)
            if let v, let s {
                ForEach(Packing.Kind.allCases, id: \.self) { k in part(k, v, s, live) }
                if s.groups.isEmpty, s.early == nil, s.tickets == nil, !s.locked {
                    Text(live ? "Nothing is on the list yet. Add what you want to take." : "Nothing was on the list.").voice(.body).fixedSize(horizontal: false, vertical: true).padding(.top, 8).plainRow().listRowSeparator(.hidden)
                }
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).clipped().grounded()
        .passing {
            if let b = back { UndoBar(said: b.said, undo: { b.undo(); back = nil }, gone: gone) }
            AboutSaid(back: $about)
        }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { gone() } }
        .onChange(of: back?.id) { if let back { about = nil; AccessibilityNotification.Announcement(back.said).post() } }
        .packs(folder, look, open: true)
        .navigationTitle(FolderAdd.pack.label).toolbarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) }
            if live {
                ToolbarItem(placement: .topBarTrailing) { Button("Add") { adding = true }.tint(Ink.text).accessibilityLabel("Add to the packing list") }
                ToolbarItem(placement: .topBarTrailing) { Button("More for the packing list", systemImage: "ellipsis") { more = true }.tint(Ink.text) }
            }
        }
        .toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
        .background { Color.clear.choices($more, FolderAdd.pack.label) { menu } }
        .background { Color.clear.choices(Binding { lines && line.map(names) != true } set: { lines = $0 }, line?.title ?? "") { line.map(choices) ?? [] } }
        .sheetUnderLock(isPresented: $adding) { PackWrite(title: "What do you want to pack?", every: !app.settings.aboutOff, save: add) }
        .sheetUnderLock(item: $changing) { o in PackWrite(title: "What is right?", text: o.text, button: "Save") { t, _ in change("Changed") { $0.change(o.id, t) } } }
        .sheetUnderLock(isPresented: $outside) { out }
        .aboutThing($thing, $about)
        // The newest one is seen.
        .onChange(of: about) { if about != nil { back = nil } }
        // The page counts as one under the lock while it names medicines, so the five minutes begin when it closes.
        .onChange(of: s.map(protects) ?? false, initial: true) { _, on in if on { app.lock.screenShowed(token) } else { app.lock.screenLeft(token) } }
        .onChange(of: phase) { if phase == .active, s.map(protects) == true { app.lock.screenShowed(token) } }
        .onAppear { if s.map(protects) == true { app.lock.screenShowed(token) } }
        .onDisappear { app.lock.screenLeft(token) }
    }

    /// Under a shut lock no menu names a medicine.
    private func names(_ l: Packing.Line) -> Bool { l.key.hasPrefix(Packing.med) && app.lock.shutNow }

    @ViewBuilder private func part(_ k: Packing.Kind, _ v: PackDesk.Held, _ s: Packing.Sheet, _ live: Bool) -> some View {
        let g = s.group(k), med = k == .medicines, hidden = med && shut(s), locked = hidden && (s.locked || g != nil)
        let abroad = med && !hidden ? s.abroad : nil, tickets = k == .papers ? s.tickets : nil, early = k == .clothes ? s.early : nil, soon = med && !hidden && live ? s.runsOut : []
        let last: Packing.Kind = s.group(.things) != nil || s.group(.maybe) == nil ? .things : .maybe, outs = k == last && live ? s.out : [], shown = hidden ? [] : g?.lines ?? [], foot = g?.foot ?? ""
        if locked || abroad != nil || tickets != nil || early != nil || !soon.isEmpty || !outs.isEmpty || !shown.isEmpty || !foot.isEmpty {
            Section {
                ForEach(soon, id: \.entry) { runsOut($0, v) }
                ForEach(shown) { l in
                    PackLine(line: l, tick: live ? { desk.change(folder) { $0.tick(l) } } : nil, open: l.asks ? { if let h = v.health { _ = router.open(folder: h, at: FolderSpot.medicine + l.of) } } : nil) { line = l; lines = true }.plainRow()
                }
                if let i = tickets {
                    if let t = v.ticket { GoRow(title: i.title, line: i.note) { _ = router.open(folder: id, at: FolderSpot.ticket + t) }.plainRow() } else { info(i) }
                }
                if locked { gate }
                if let i = abroad { GoRow(title: i.title, line: i.note) { if let u = URL(string: s.abroadURL) { openURL(u) } }.accessibilityHint("Opens the official page").plainRow() }
                if let i = early { info(i) }
                if !outs.isEmpty { GoRow(title: "Not on this trip", line: outs.map(\.title).joined(separator: ", ")) { outside = true }.plainRow() }
                if !foot.isEmpty { Text(BillWords.days(foot)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.vertical, 6).plainRow().listRowSeparator(.hidden, edges: .bottom) }
            } header: { PlainSectionHeader(hidden ? k.rawValue : s.title(k)) }
        }
    }
    private func info(_ i: Packing.Info) -> some View {
        VStack(alignment: .leading, spacing: 2) { Text(i.title).voice(.strong); if !i.note.isEmpty { Text(BillWords.days(i.note)).voice(.small, Ink.soft) } }
            .fixedSize(horizontal: false, vertical: true).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).accessibilityElement(children: .combine).plainRow()
    }
    private var gate: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "lock.fill").foregroundStyle(Ink.text).padding(.top, 3).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text("Your health is locked").voice(.strong)
                Text("Unlock it to see what to pack").voice(.small, Ink.soft)
                Button(HealthWords.unlock) { Task { _ = await app.lock.unlock() } }.buttonStyle(OutlineButton()).padding(.top, 4).accessibilityLabel("Unlock Your health")
            }
            .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 6).plainRow()
    }
    /// A pack that does not last for the trip, with the step that is open.
    private func runsOut(_ r: Packing.RunsOut, _ v: PackDesk.Held) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(r.title).voice(.strong); Text(BillWords.days(r.text)).voice(.body)
            if r.collect { Button(HealthWords.collected) { did(r, v) }.buttonStyle(OutlineButton()).accessibilityLabel("\(HealthWords.collected): \(r.title)") } else {
                ActionPair { Button(HealthWords.iOrdered) { did(r, v) }.buttonStyle(OutlineButton(fill: true)).accessibilityLabel("\(HealthWords.iOrdered): \(r.title)") } main: {
                    Button(HealthWords.orderNow) { if let h = v.health { _ = router.open(folder: h, at: FolderSpot.order + "\(r.entry)") } }.buttonStyle(MainButton()).accessibilityLabel("\(HealthWords.orderNow): \(r.title)")
                }
            }
        }
        .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill).padding(.vertical, 6).plainRow().listRowSeparator(.hidden)
    }
    private func did(_ r: Packing.RunsOut, _ v: PackDesk.Held) {
        let work = app.folders.work, day = Day(desk.now, .current)
        guard let h = v.health.flatMap(app.store.folder) else { return }
        if r.collect {
            if let old = work.markCollected(h, entryId: r.entry, on: day) { back = Back(said: HealthWords.markedAsCollected) { Task { await work.undo(h, entries: [old]) } } }
        } else if let old = work.markOrdered(h, entryId: r.entry, on: day) { back = Back(said: HealthWords.markedAsOrdered) { work.restoreHealthOrdered(h, entry: old.old, healthOrdered: old.wasOrdered) } }
    }

    private func change(_ said: String, _ act: @escaping (PackData) -> PackData) {
        guard let folder else { return }
        let old = desk.change(folder, act)
        back = Back(said: said) { desk.change(folder) { $0.undo(old, act(old)) } }
    }
    /// Undo is over. A list that was taken off the trip leaves with it.
    private func gone() {
        back = nil
        if folder?.trip.pack.on == PackData.no, router.path.last == .pack(id) { router.path.removeLast() }
    }
    private var menu: [Choice] {
        (folder?.trip.pack.ticks.isEmpty == false ? [Choice(label: "Untick everything", detail: "For the way home", icon: "square") { change("Nothing is ticked now.") { var d = $0; d.ticks = [:]; d.words = [:]; return d } }] : [])
            + [Choice(label: "Take the list off this trip", detail: "Add brings it back, with its ticks", icon: "minus.circle") { change("The list is off this trip.") { var d = $0; d.on = PackData.no; return d } }]
    }
    private func choices(_ l: Packing.Line) -> [Choice] {
        var all: [Choice] = []
        if l.key.hasPrefix(Packing.own), let o = folder?.trip.pack.own.first(where: { "\($0.id)" == l.of }) {
            if !app.settings.aboutOff { all.append(Choice(label: "Pack this every time", detail: "Goes to Always pack in About me", icon: "arrow.clockwise") { every([o.text], own: o.id) }) }
            all.append(Choice(label: "Change", detail: "Other words", icon: "pencil") { changing = o })
        }
        if l.key.hasPrefix(Packing.me), let m = memories.first(where: { $0.id.uuidString == l.of }) { all.append(Choice(label: "Change in About me", detail: "For every trip", icon: "person") { thing = m.id }) }
        if let m = look.held?.mail(l) { all.append(Choice(label: "Open the mail", detail: "Where it says so", icon: "envelope") { router.path.append(.mail(FolderPlace(folder: id, mail: m))) }) }
        if l.key.hasPrefix(Packing.med), let h = look.held?.health { all.append(Choice(label: "Open in Your health", detail: "How many a day, and the pack", icon: "cross.case") { _ = router.open(folder: h, at: FolderSpot.medicine + l.of) }) }
        return all + [Choice(label: "Take it out", detail: "Only of this trip", icon: "minus.circle", spoken: "Take it out: \(l.title)") { change("Taken out of this trip.") { $0.takeOut(l.key) } }]
    }
    private func add(_ text: String, _ always: Bool) {
        if always { every(PackData.lines(text)) } else if let folder { desk.change(folder) { $0.add(text) } }
    }
    /// `things` go to Always pack. `own`: the thing of this trip that moves there, with its tick.
    private func every(_ things: [String], own: Int? = nil) {
        guard let folder else { return }
        let done = things.compactMap(app.about.pack), old = folder.trip.pack
        guard let first = done.first else { return }
        if let own { desk.change(folder) { $0.always(own, first.id.uuidString) } }
        back = Back(said: things.count == 1 ? "\(things[0]) is on every trip from now on." : "\(done.count) things are on every trip from now on.") {
            for d in done.reversed() { app.about.unpack(d) }
            if let own { desk.change(folder) { $0.undo(old, old.always(own, first.id.uuidString)) } }
        }
    }
    private var out: some View {
        SheetPage(title: "") {
            Text("Not on this trip").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            let l = look.held?.sheet.out ?? []
            VStack(spacing: 0) {
                ForEach(l) { x in
                    if x.key != l.first?.key { Rule() }
                    Button { if let folder { desk.change(folder) { $0.bringBack(x.key) } } } label: {
                        VStack(alignment: .leading, spacing: 2) { Text(x.title).voice(.strong); Text("Put it back on the list").voice(.small, Ink.soft) }
                            .fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading).padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityElement(children: .combine)
                }
            }
            .card(Ink.edge).onChange(of: l.isEmpty) { if l.isEmpty { outside = false } }
        }
    }
}
private extension PackDesk { func change(_ f: Folder?, _ act: (PackData) -> PackData) { if let f { _ = change(f, act) } } }

/// A line to tick. The whole row is the tick, so it can be done with one thumb.
private struct PackLine: View {
    let line: Packing.Line, tick: (() -> Void)?, open: (() -> Void)?, more: () -> Void
    @ScaledMetric(relativeTo: .body) private var box: CGFloat = 24
    private var mark: some View { Image(systemName: line.ticked ? "checkmark.square.fill" : "square").font(.system(size: min(box, 40))).foregroundStyle(Ink.text) }
    private var words: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(line.title).strikethrough(line.ticked).voice(.strong, line.ticked ? Ink.soft : Ink.text)
            if !line.note.isEmpty { Text(BillWords.days(line.note)).voice(.small, Ink.soft) }
        }
        .fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
    var body: some View {
        HStack(spacing: 4) {
            Button { tick?() } label: {
                HStack(spacing: 12) { mark; if open == nil { words } }.padding(.vertical, 6).padding(.trailing, open == nil ? 0 : 8).frame(minHeight: 48).contentShape(.rect.inset(by: open == nil ? 0 : -6))
            }
            .buttonStyle(.plain).disabled(tick == nil).accessibilityElement(children: .ignore).accessibilityLabel(open == nil ? line.spoken : line.title).accessibilityValue(line.ticked ? "Packed" : "Not packed").accessibilityAddTraits(.isToggle)
            // Where the words lead away, only the box is the tick.
            if let open { Button(action: open) { words.padding(.vertical, 6).frame(minHeight: 48).contentShape(.rect) }.buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Opens it in Your health") }
            if tick != nil { Button("More for \(line.title)", systemImage: "ellipsis", action: more).labelStyle(.iconOnly).font(.system(size: 18, weight: .bold)).foregroundStyle(Ink.soft).buttonStyle(.plain).target() }
        }
    }
}

/// Where things for a list are written, one on each line. `every`: with the switch for the next trips.
struct PackWrite: View {
    let title: String
    @State var text = ""
    var button = "Add", every = false
    let save: (String, Bool) -> Void
    @State private var always = false
    @FocusState private var typing: Bool
    @Environment(\.dismiss) private var dismiss
    init(title: String, text: String = "", button: String = "Add", every: Bool = false, save: @escaping (String, Bool) -> Void) { self.title = title; _text = State(initialValue: text); self.button = button; self.every = every; self.save = save }
    var body: some View {
        SheetPage(title: "") {
            Text(title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            TextField(title, text: $text, prompt: Text(""), axis: .vertical).voice(.body).lineLimit((button == "Add" ? 3 : 1)...8).focused($typing).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(typing ? Ink.text : Ink.edge)
            if button == "Add" { Text("One thing on each line.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if every {
                Toggle(isOn: $always) { VStack(alignment: .leading, spacing: 2) { Text("Pack every time").voice(.strong); Text("Also on your next trips").voice(.small, Ink.soft) }.fixedSize(horizontal: false, vertical: true) }.tint(Ink.green).frame(minHeight: 48)
            }
            ActionPair { Button("Cancel") { dismiss() }.buttonStyle(OutlineButton(fill: true)) } main: { Button(button) { dismiss(); save(text, always) }.buttonStyle(MainButton()).disabled(text.isBlank) }
        }
        .onAppear { typing = true }
    }
}

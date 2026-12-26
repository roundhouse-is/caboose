import SwiftUI

/// The page of a watch. That of a gift idea is the page of the idea.
struct WatchPlaceView: View {
    let id: UUID
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        if let gift = app.shop.giftOf(watch: id) {
            GiftPageView(id: gift.id, onTakenOut: { said, undo in app.shop.ended = .init(said: said, undo: undo) }, onClose: { dismiss() }).onAppear { app.shop.watchLooked(id) }
        } else { WatchPageView(id: id) }
    }
}

struct WatchPageView: View {
    let id: UUID
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @State private var back: Back?
    /// The name as it was opened: the bar keeps it while the page leaves after a stop.
    @State private var name = ""

    var body: some View {
        let _ = app.shop.revision
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let s = app.shop.watchState(id) {
                    VStack(alignment: .leading, spacing: 10) { Text(s.watch.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader); Rule(heavy: true) }
                    WatchBody(s: s, say: say, onBought: { page in
                        let order = app.shop.boughtWatch(page)
                        router.path = router.path.filter { $0 != .watch(id) } + [.folder(order.id)]
                    }, onStop: {
                        app.shop.ended = .init(said: "Stopped: \(WatchRules.short(s.watch.name))", undo: app.shop.stopWatch(id))
                        dismiss()
                    })
                }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively)
        .passing { if let back { UndoBar(said: back.said, undo: { back.undo(); self.back = nil }, gone: { self.back = nil }) } }
        .grounded()
        .navigationTitle("Watching").toolbarTitleDisplayMode(.inline)
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
        .onAppear {
            app.shop.watchLooked(id)
            guard app.shop.begun == id, let w = app.store.priceWatch(id) else { return }
            app.shop.begun = nil
            say("Watching \(WatchRules.short(w.name))") { app.shop.undoWatch(id); dismiss() }
        }
    }
    private struct Back { let id = UUID(), said: String, undo: () -> Void }
    private func say(_ said: String, _ undo: @escaping () -> Void) {
        back = Back(said: said, undo: undo)
        AccessibilityNotification.Announcement(said).post()
    }
}

/// What stands on the page of a watch, also on that of a gift idea, which has its own way to say that it is bought and gives no `onBought`.
struct WatchBody: View {
    let s: WatchState
    /// Shows what was done, with its Undo.
    let say: (String, @escaping () -> Void) -> Void
    var onBought: ((ShopWatch) -> Void)?
    let onStop: () -> Void
    var onIdeas: (() -> Void)?
    /// How far the look of the gift idea is, which fills the watch when it ends.
    var reading: ShopDesk.WatchLive?
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    @State private var adding = false
    @State private var pricing = false
    @State private var packing = false
    @State private var all = false
    @State private var words = ""
    @State private var opened = false
    @ScaledMetric(relativeTo: .largeTitle) private var big: CGFloat = 34
    @ScaledMetric(relativeTo: .title3) private var unit: CGFloat = 20

    private var w: PriceWatch { s.watch }
    private var one: Bool { w.kind == WatchRules.one }
    private var today: Day { Day(.now, .current) }
    private var live: ShopDesk.WatchLive? { app.shop.watchLive[w.id] ?? reading }
    private var large: Bool { type.isAccessibilitySize }

    var body: some View {
        let shows = s.shows(live: live != nil, searchOn: app.shop.canSearch)
        VStack(alignment: .leading, spacing: 14) {
            alerts
            if live != nil || shows == .looking {
                GiftLampLine(text: WatchRules.looking(live?.read ?? 0, live?.pages ?? 0), lamp: .amber)
                if shows == .looking { quiet("You can leave this page. The prices will be here.") }
            }
            switch shows {
            case .looking: EmptyView()
            case .items: items
            case .doubt:
                told("Do any of these fit?", "Caboose is not sure, so it watches none of them yet.")
                WatchDoubts(s: s, open: openShop, say: say)
                foot(w.nextDay > today.plus(days: 1).iso ? "Looks again \(Day(w.nextDay).map(ActionRules.dayText) ?? "")" : "Looks again tomorrow", "Look again") { app.shop.lookInShops(w.id) }
            case .none:
                told("No shop with a price yet", (w.read == 1 ? "Caboose read 1 shop page. " : w.read > 1 ? "Caboose read \(w.read) shop pages. " : "")
                    + "Your watch stays: it looks again \(w.empty <= 1 ? "tomorrow, then once a week" : "once a week"). Other words may help.")
                field
                Button("Look again") { app.shop.lookInShops(w.id, words: words) }.buttonStyle(MainButton()).disabled(words.isBlank)
            case .silent:
                told("The web search does not answer", "Nothing was looked up yet. Your watch stays, and Caboose tries again by itself.")
                Button("Try now") { app.shop.lookInShops(w.id) }.buttonStyle(MainButton())
            case .off:
                told("Web search is off", "Caboose needs it to find the shops. Your watch stays and starts as soon as web search is on.")
                Button("Turn on web search") { router.settingsFocus = .search; router.showSettings = true }.buttonStyle(MainButton())
            case .broad:
                told("Many things would fit", "Caboose did not look in shops yet. More exact words make prices that can be compared.")
                if let onIdeas { Button("Get gift ideas", action: onIdeas).buttonStyle(MainButton()) } else {
                    field
                    Button("Look in shops") { app.shop.lookInShops(w.id, words: words) }.buttonStyle(MainButton()).disabled(words.isBlank || words.trimmingCharacters(in: .whitespacesAndNewlines) == w.words)
                }
                Button("Watch anyway") { app.shop.lookInShops(w.id, anyway: true) }.buttonStyle(OutlineButton())
            case .link: linkFault
            }
            Button("Stop watching", action: onStop).buttonStyle(OutlineButton())
        }
        .onChange(of: "\(w.id)\(w.words)\(w.fault)", initial: true) { words = w.words }
        // What waited for the web search goes on as soon as it is on.
        .onChange(of: "\(w.fault)\(app.shop.canSearch)", initial: true) { if live == nil, shows == .looking { app.shop.resumeWatches() } }
        .onChange(of: live == nil) { _, ended in if ended { AccessibilityNotification.Announcement(s.on.isEmpty ? WatchFaults.row(s, searchOn: app.shop.canSearch) : s.chat).post() } }
        .sheetUnderLock(isPresented: $adding) { WatchAddSheet(id: w.id, open: openShop) }
        .sheetUnderLock(isPresented: $pricing) {
            GiftFieldSheet(title: "Tell me at a price", label: one ? "It costs this or less" : "An item costs this or less", hint: "35 €",
                note: "With delivery, where the shop states it. \(one ? "A price that is" : "An item that is") under it already is not news.", main: "Set the price",
                value: w.targetCents >= 0 ? WatchRules.money(w.targetCents, w.targetCurrency) : "", other: w.targetCents >= 0 ? ("Take the price out", { price(nil) }) : nil) {
                guard let sum = ShopMoney.sum($0, home: s.currency), sum.cents > 0 else { return "Write a price, like 35 €." }
                price(sum)
                return nil
            }
        }
        .sheetUnderLock(isPresented: $packing) {
            GiftFieldSheet(title: "Pieces in one pack", label: "Pieces in one pack", hint: "6", note: "Caboose tells you when a piece costs less than last time.", main: "Set it",
                value: s.best.map { $0.piecesKnown ? "\($0.pieces)" : "" } ?? "") {
                guard let n = Int($0.trimmingCharacters(in: .whitespacesAndNewlines)), n > 0, let p = s.best else { return "Write a number, like 6." }
                app.shop.setPieces(p, n)
                return nil
            }
        }
    }

    // MARK: What the taps do

    private func openShop(_ url: String) { if GiftPage.web(url), let u = URL(string: url) { openURL(u) } }
    private func price(_ sum: ShopMoney.Sum?) { say(sum.map { "Price set: \(WatchRules.money($0.cents, $0.currency))" } ?? "Your price is taken out", app.shop.setTarget(w.id, sum)) }
    private func takeOut(_ p: ShopWatch) { say("Taken out: \(WatchRules.short(name(p)))", app.shop.setPage(p, ShopWatch.out)) }
    /// Of one product all shops sell the same, so the shop names the row.
    private func name(_ p: ShopWatch) -> String { one ? ShopName.of(p.host) : p.title }

    // MARK: The parts

    private func quiet(_ line: String) -> some View { Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
    private func plain(_ line: String) -> some View { Text(line).voice(.body).fixedSize(horizontal: false, vertical: true) }
    private func warn(_ line: String) -> some View { Text(line).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
    @ViewBuilder private func told(_ title: String, _ line: String) -> some View {
        Text(title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
        plain(line)
    }
    private var field: some View { LabelledField(label: "Words for the search", placeholder: "glass teapot with a warmer", text: $words, lines: 4) }

    @ViewBuilder private func foot(_ line: String, _ word: String, _ act: @escaping () -> Void) -> some View {
        let words = quiet(line).frame(maxWidth: .infinity, alignment: .leading), act = Button(action: act) { Text(word).underline() }.buttonStyle(WordButton(color: Ink.text))
        if large { VStack(alignment: .leading, spacing: 4) { words; act } } else { HStack(spacing: 12) { words; act } }
    }

    /// A price alert mail that may be about the watch: the person says.
    @ViewBuilder private var alerts: some View {
        let ids = Set(s.on.map(\.id))
        ForEach(app.store.allShopAlerts.filter { $0.state == "asked" && ($0.watchId.map(ids.contains) ?? false) }) { alert in
            VStack(alignment: .leading, spacing: 8) {
                Text("Is this price alert from \(ShopName.ofSender(alert.sender)) about your watch?").voice(.strong).fixedSize(horizontal: false, vertical: true)
                quiet("\"\(alert.title)\"")
                ActionPair { Button("No") { Task { await app.shop.answerAlert(alert, yes: false) } }.buttonStyle(OutlineButton()) } main: { Button("Yes") { Task { await app.shop.answerAlert(alert, yes: true) } }.buttonStyle(MainButton()) }
            }
            .padding(12).frame(maxWidth: .infinity, alignment: .leading)
            .background(Ink.amberFill, in: .rect(cornerRadius: 12)).overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.amber, lineWidth: 2) }
        }
    }

    /// The cheapest as a card and the others as rows. What got cheaper today stands first.
    @ViewBuilder private var items: some View {
        let down = s.on.filter { s.drops[$0.id] != nil }, top = WatchRules.biggest(down) { .init(name: "", shop: "", price: s.latest($0)?.cents ?? 0, low: s.drops[$0.id]?.lowCents ?? -1) }
        let cheaper = [top].compactMap(\.self) + down.filter { $0.id != top?.id }, rest = s.on.filter { s.drops[$0.id] == nil }, again = s.record.values.contains { $0.count > 1 }
        if let first = cheaper.first ?? rest.first {
            VStack(alignment: .leading, spacing: 8) {
                if !cheaper.isEmpty { PartHead("Cheaper today", s.on.count == 1 ? "" : "\(cheaper.count) of \(WatchRules.many(w.kind, s.on.count))") }
                else if again { PartHead(WatchRules.head(w.kind, s.on.count), checked) }
                else { PartHead("Watching \(WatchRules.many(w.kind, s.on.count))", s.on.count > 1 ? "Cheapest first" : "") }
                card(first)
                if cheaper.count > 1 { rows(Array(cheaper.dropFirst())) }
            }
            chart(first)
            let others = cheaper.isEmpty ? Array(rest.dropFirst()) : rest, few = 5, shown = all || others.count <= few + 1 ? others : Array(others.prefix(cheaper.isEmpty ? few : 1))
            if !others.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    if !cheaper.isEmpty { PartHead(others.count == 1 ? "The other one" : "The other \(others.count)") } else if again { PartHead(WatchRules.rest(w.kind)) }
                    rows(shown, more: others.count - shown.count)
                }
            }
            if s.on.allSatisfy({ $0.fault == "robots" || Closed.isClosed($0.host) }) { quiet(WatchFaults.onlyOpen) }
        }
        pieces
        setting("Tell me when", w.targetCents < 0 ? "It gets clearly cheaper" : "\(one ? "It" : "An item") costs \(WatchRules.money(w.targetCents, w.targetCurrency)) or less",
            w.targetCents < 0 ? "At least \(WatchRules.percent) percent under its lowest price so far"
                : s.apart.isEmpty ? "With delivery, where the shop states it" : "The prices here are in \(s.apart.joined(separator: ", ")), so Caboose cannot compare them with this", w.targetCents < 0 ? "Set a price" : "Change") { pricing = true }
        foot(w.more ? "Looks for more once a week" : "Watches only what is here", "Add one") { adding = true }
        if !w.more { Button("Find other shops") { app.shop.findOtherShops(w.id) }.buttonStyle(OutlineButton()).disabled(live != nil) }
    }
    private var checked: String {
        guard let at = s.on.compactMap(\.checkedAt).max() else { return "" }
        return "Checked " + (Day(at, .current) == today ? ActionRules.timeText(Moment(at).minute) : ActionRules.dayText(Day(at, .current)))
    }

    private func delivery(_ p: ShopPrice) -> String { p.deliveryCents == 0 ? "Free delivery" : p.deliveryCents > 0 ? "Delivery \(WatchRules.money(p.deliveryCents, p.currency))" : "Delivery not stated" }
    private func day(_ at: Date) -> String { ActionRules.dayText(Day(at, .current)) }

    /// What is worth to know beside a price, with its lamp: a drop, a new find, a fault, or that nothing changed since the start.
    @ViewBuilder private func beside(_ p: ShopWatch, whole: Bool) -> some View {
        let last = s.latest(p), drop = s.drops[p.id], fault = WatchFaults.page(p), record = whole ? s.record[p.id] ?? [] : []
        if let drop {
            GiftLampLine(text: drop.verdict == ShopDeal.piece ? "Cheaper per \(p.unit.isBlank ? "piece" : p.unit) than last time"
                : last.map { drop.lowCents > $0.cents } == true ? "Its lowest until now was \(WatchRules.money(drop.lowCents, p.currency))" : "At your price", lamp: .green)
        }
        if !p.note.isEmpty { warn(p.note) }
        if last?.sold == true { warn("Sold out") }
        if let last, last.source == "mail" { quiet("From a price alert mail, \(day(last.at))") }
        if !fault.isEmpty { if p.fault == "server" { quiet(fault) } else { warn(fault) } }
        else if let found = p.foundAt, found > Date.now.addingTimeInterval(-7 * 86_400) { GiftLampLine(text: "New since \(day(found))", lamp: .amber) }
        if drop == nil, fault.isEmpty, let start = record.first, let last, Day(start.at, .current) != today, start.id != last.id, record.allSatisfy({ $0.cents == last.cents && $0.deliveryCents == last.deliveryCents }) {
            quiet("As when the watch began, \(day(start.at))")
        }
    }

    private func card(_ p: ShopWatch) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(name(p)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                    if !s.own(p).isEmpty { plain(s.own(p)) }
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 6)
                out(p)
            }
            if let last = s.latest(p) {
                // The sum is big and its currency small.
                let price = WatchState.money(last), sum = price.prefix { !$0.isWhitespace }, free = delivery(last)
                HStack(alignment: .firstTextBaseline, spacing: 0) { Text(sum).font(Face.text(big, 700)); Text(price.dropFirst(sum.count)).font(Face.text(unit, 700)) }
                    .foregroundStyle(Ink.text).accessibilityElement(children: .ignore).accessibilityLabel(price)
                plain(one ? free : "\(ShopName.of(p.host)), \(free.prefix(1).lowercased())\(free.dropFirst())")
                beside(p, whole: true)
                let v = ShopDesk.beside(p, s.record[p.id] ?? [], app.shop.orderPiece(w.orderId))
                if !v.piece.isEmpty { plain(v.piece) }
                if !v.flag.isEmpty { warn(v.flag) }
                if last.stated30Cents >= 0, !v.void { quiet("The shop's own lowest price of the last 30 days was \(WatchRules.money(last.stated30Cents, last.currency))") }
            } else { Text("No price yet").voice(.body, Ink.soft); beside(p, whole: true) }
            let open = Button("Open the shop") { openShop(p.url) }.buttonStyle(MainButton())
            if let onBought { ActionPair { Button("Bought it") { onBought(p) }.buttonStyle(OutlineButton()) } main: { open } } else { open }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.text, lineWidth: 3) }
        .accessibilityElement(children: .contain).accessibilityIdentifier("watch-cheapest")
    }
    private func out(_ p: ShopWatch) -> some View {
        Button { takeOut(p) } label: { Image(systemName: "xmark").font(.body.weight(.semibold)).foregroundStyle(Ink.soft).frame(width: 44, height: 44).contentShape(.rect) }
            .buttonStyle(.plain).accessibilityLabel("Take out \(name(p))")
    }

    private func rows(_ list: [ShopWatch], more: Int = 0) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(list) { p in
                if p.id != list[0].id { Rule() }
                HStack(spacing: 4) {
                    Button { openShop(p.url) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(name(p)).voice(.body).fixedSize(horizontal: false, vertical: true)
                            if !s.own(p).isEmpty { quiet(s.own(p)) }
                            Text(s.latest(p).map { one ? WatchState.money($0) : "\(WatchState.money($0)) at \(ShopName.of(p.host))" } ?? "No price yet").voice(.strong).fixedSize(horizontal: false, vertical: true)
                            if let last = s.latest(p), s.drops[p.id] == nil { quiet(delivery(last)) }
                            beside(p, whole: false)
                        }
                        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityHint("Opens the shop")
                    out(p)
                }
                .padding(.vertical, 10).padding(.leading, 14).padding(.trailing, 4)
            }
            if more > 0 {
                Rule()
                Button("Show \(more) more") { all = true }.buttonStyle(WordButton(color: Ink.text)).padding(.horizontal, 14).frame(minHeight: 48)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
    }

    @ViewBuilder private func chart(_ p: ShopWatch) -> some View {
        let rows = s.record[p.id] ?? [], shop = ShopName.of(p.host)
        if rows.count > 1, let last = rows.last, let first = rows.first {
            ChartView(chart: Card.Chart(head: Card.Head(title: "Price at \(shop)", alt: "Price at \(shop) since \(day(first.at)). Then \(WatchState.money(first)), now \(WatchState.money(last))."),
                kind: .line, x: rows.map { day($0.at) }, series: [Card.Series(name: shop, y: rows.map { Double($0.cents) / 100 })],
                unit: last.currency, reference: last.stated30Cents >= 0 ? Double(last.stated30Cents) / 100 : nil), source: "Caboose's daily checks")
        }
    }

    /// Something bought before is compared by the piece. When a page does not say how many are in a pack, the person can.
    @ViewBuilder private var pieces: some View {
        if w.orderId != nil, let p = s.best, !p.piecesKnown || p.pieces == 1 {
            setting("Pieces in one pack", p.piecesKnown ? "\(p.pieces)" : "The shop's page does not say", "To compare with what you paid last time", p.piecesKnown ? "Change" : "Set it") { packing = true }
        }
    }

    private func setting(_ head: String, _ title: String, _ line: String, _ word: String, _ act: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            PartHead(head)
            let words = VStack(alignment: .leading, spacing: 2) { Text(title).voice(.strong).fixedSize(horizontal: false, vertical: true); quiet(line) }.frame(maxWidth: .infinity, alignment: .leading)
            Group {
                if large { VStack(alignment: .leading, spacing: 8) { words; Button(word, action: act).buttonStyle(OutlineButton()) } }
                else { HStack(spacing: 12) { words; Button(word, action: act).buttonStyle(OutlineButton(inline: true)) } }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
        }
    }

    /// A link of the person whose page gives no price. They can open it once, and Caboose reads it again when they come back.
    @ViewBuilder private var linkFault: some View {
        told("No price from this page yet", WatchFaults.link(ShopCheck.PageFault(word: w.fault)))
        if w.fault == "gone" { Button("Find other shops") { app.shop.findOtherShops(w.id) }.buttonStyle(MainButton()) } else {
            quiet(WatchFaults.hint)
            Button("Open the page") { opened = true; Browser.shared.openForUser(w.link, plainName: true, errand: WatchFaults.errand) }.buttonStyle(MainButton())
                .onChange(of: Browser.shared.shown == nil) { _, back in if back, opened { opened = false; app.shop.lookInShops(w.id) } }
            Button("Find other shops") { app.shop.findOtherShops(w.id) }.buttonStyle(OutlineButton())
        }
    }
}

/// What Caboose was not sure about, each with one tap to watch it.
struct WatchDoubts: View {
    let s: WatchState
    let open: (String) -> Void
    var say: ((String, @escaping () -> Void) -> Void)?
    var full: () -> Void = {}
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(s.doubts) { p in
                if p.id != s.doubts[0].id { Rule() }
                let shop = ShopName.of(p.host)
                let words = Button { open(p.url) } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(p.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        Text(s.latest(p).map { "\(WatchState.money($0)) at \(shop)" } ?? shop).voice(.body).fixedSize(horizontal: false, vertical: true)
                        if !p.note.isEmpty { Text(p.note).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
                }.buttonStyle(.plain).accessibilityHint("Opens the shop")
                let act = Button("Watch") { if let undo = app.shop.keepPage(p) { say?("Watching \(WatchRules.short(p.title))", undo) } else { full() } }.accessibilityLabel("Watch \(p.title)")
                Group {
                    if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 8) { words; act.buttonStyle(OutlineButton()) } }
                    else { HStack(spacing: 12) { words; act.buttonStyle(OutlineButton(inline: true)) } }
                }
                .padding(14)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
    }
}

/// Adds one page to a watch: one of the doubtful finds, or by a name or a link.
private struct WatchAddSheet: View {
    let id: UUID
    let open: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var value = ""
    @State private var said = ""
    @State private var work: Task<Void, Never>?

    var body: some View {
        let _ = app.shop.revision
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let s = app.shop.watchState(id), !s.doubts.isEmpty {
                        PartHead("Found, not sure they fit")
                        WatchDoubts(s: s, open: open, full: { tell(WatchFaults.full) })
                        PartHead("Something else")
                    }
                    LabelledField(label: "Name or link", placeholder: "Teapot Vera", text: $value, capitalization: .never, autocorrect: false, lines: 4).onChange(of: value) { said = "" }
                    if work != nil { GiftLampLine(text: ShopLinks.isLink(value) ? "Reading the page" : "Looking in shops", lamp: .amber) }
                    if !said.isEmpty { Text(said).voice(.body).fixedSize(horizontal: false, vertical: true) }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively).grounded().navigationTitle("Add one").toolbarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair { Button("Cancel") { dismiss() }.buttonStyle(OutlineButton()) } main: {
                    Button("Add it") {
                        said = ""
                        work = Task { @MainActor in
                            let why = await app.shop.addOwnPage(id, value)
                            guard !Task.isCancelled else { return }
                            work = nil
                            if let why { tell(why) } else { dismiss() }
                        }
                    }.buttonStyle(MainButton()).disabled(value.isBlank || work != nil)
                }
                .padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
        }
        .onDisappear { work?.cancel() }
    }
    private func tell(_ why: String) { said = why; AccessibilityNotification.Announcement(why).post() }
}

/// The watch that an answer started. It shows how it stands now, also in an old chat.
struct WatchCardView: View {
    let card: FactCard
    let change: (FactCard) -> Void
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    var body: some View {
        let _ = app.shop.revision
        let s = app.shop.watch(of: card), runs = s?.watch.isOn == true && card.state != FactCard.out, live = s.flatMap { app.shop.watchLive[$0.watch.id] }, line = line(s, runs, live)
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Stencil(runs ? "Watching" : "Not watching", Ink.soft)
                Text(s?.watch.name ?? card.title).voice(.strong)
                if !line.isEmpty { if live != nil { GiftLampLine(text: line, lamp: .amber) } else { Text(line).voice(.body) } }
            }
            .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
            if runs, let s {
                // Undo takes all of it back, which only fits a watch that has just begun.
                let new = Day(s.watch.createdAt, .current) == Day(.now, .current)
                if new || live == nil {
                    CardButtons {
                        if new {
                            Button { undo(s.watch.id) } label: { Text("Undo").frame(maxWidth: .infinity) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("Undo, \(s.watch.name)")
                        }
                        if live == nil {
                            Button { router.path.append(.watch(s.watch.id)) } label: { Text("Open the watch").frame(maxWidth: .infinity) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("Open the watch, \(s.watch.name)")
                        }
                    }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .accessibilityElement(children: .contain).accessibilityIdentifier("card-watch")
    }
    private func undo(_ id: UUID) {
        app.shop.undoWatch(id)
        var c = card
        c.state = FactCard.out; c.changedAt = Date.now.ms
        change(c)
    }
    private func line(_ s: WatchState?, _ runs: Bool, _ live: ShopDesk.WatchLive?) -> String {
        if card.state == FactCard.out { return "" }
        guard let s else { return "This watch is not on this phone." }
        if !runs { return s.watch.state == "bought" ? "Bought" : "Stopped" }
        return switch s.shows(live: live != nil, searchOn: app.shop.canSearch) {
        case .items: s.chat
        case .looking: WatchRules.looking(live?.read ?? 0, live?.pages ?? 0)
        default: WatchFaults.row(s, searchOn: app.shop.canSearch)
        }
    }
}
extension ShopDesk {
    /// The watch of a card, by the moment it began: a backup gives it another id.
    func watch(of card: FactCard) -> WatchState? {
        (app.store.priceWatch(UUID(uuidString: card.ref)) ?? app.store.priceWatches.first { $0.createdAt.ms == card.at }).map { WatchState(app.store, $0) }
    }
}

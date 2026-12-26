import SwiftUI

/// A line with the lamp that says its state, as an idea's row and its page show it.
struct GiftLampLine: View {
    let text: String, lamp: GiftPage.Lamp
    var bold = false
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            if lamp != .none { Lamp(color: lamp == .green ? Ink.green : Ink.amber).firstLine(of: bold ? .strong : .small) }
            Text(text).voice(bold ? .strong : .small, bold ? Ink.text : Ink.soft).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

/// What Which one did you buy offers: the products of the page, and something else.
func giftBoughtChoices(_ list: [GiftProduct], _ pick: @escaping (GiftProduct?) -> Void) -> [Choice] {
    list.map { p in Choice(label: GiftPage.name(p), detail: p.cents >= 0 ? GiftPage.priceAt(p) : GiftPage.shop(p), key: p.url) { pick(p) } }
        + [Choice(label: "Something else", detail: "Another product or shop", key: "else") { pick(nil) }]
}

/// The own page of a gift idea, opened by a tap on its row in Your shopping.
struct GiftPageView: View {
    let id: UUID
    var onTakenOut: (String, @escaping () -> Void) -> Void = { _, _ in }
    let onClose: () -> Void

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    private struct Back { let id = UUID(), said: String, undo: () -> Void }
    @State private var back: Back?
    @State private var again = false
    @State private var linking = false
    @State private var buying = false
    @State private var menu = false
    @State private var product: GiftProduct?
    @State private var productMenu = false
    @State private var other = ""
    @State private var nameHidden = false
    @State private var nameHeight: CGFloat = 0
    @ScaledMetric(relativeTo: .largeTitle) private var big: CGFloat = 34
    @ScaledMetric(relativeTo: .title3) private var unit: CGFloat = 20

    private var large: Bool { type.isAccessibilitySize }

    var body: some View {
        let _ = app.shop.revision
        Group {
            if let g = app.store.shopGift(id) { page(g) } else { Color.clear.onAppear(perform: onClose) }
        }
        // Not bought makes an idea of it again, which may never have been looked up.
        .task(id: [app.shop.canSearch ? "on" : "off", app.store.shopGift(id)?.state ?? ""]) { app.shop.openGift(id) }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
    }

    private func page(_ g: ShopGift) -> some View {
        let today = Day(.now, .current), look = GiftLook.of(g.look), watched = app.shop.watched(g), searchOn = app.shop.canSearch
        let view = GiftPage.view(g, searchOn: searchOn), live = app.shop.giftLive[id]
        let words = look.words.isEmpty ? GiftPage.words(g.idea, GiftPage.names(g)) : look.words
        return VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    // The whole name under the bar, as the page of a folder has it: the bar would cut a long one.
                    VStack(alignment: .leading, spacing: 10) { Text(g.idea).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader); Rule(heavy: true) }
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { nameHeight = $0 }
                    head(g, view, watched, today)
                    Rule()
                    if view.kind == .done { if let p = look.bought { bought(p, today) } } else if let watched {
                        WatchBody(s: watched, say: say, onStop: { if let m = app.shop.stopWatchingGift(id) { say(m.said, m.undo) } }, onIdeas: { giftIdeas(g) }, reading: live.map { .init(read: $0.read, pages: $0.pages) })
                    } else {
                        let looking = live != nil || view.kind == .new
                        if looking { self.looking(live ?? .init(), more: view.kind == .products); if view.kind != .products, searchOn { watchThese } }
                        if view.kind == .products { products(view, look) { GiftPage.ownDay($0, searchOn ? look.at : 0, today) } }
                        if !looking { below(g, view, look, today, words, searchOn) }
                    }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            // The stack keeps what is scrolled away, so only the position tells when the name has left: 20 points of padding, then its height.
            .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { _, y in nameHidden = nameHeight > 0 && y >= 20 + nameHeight }
            .passing { if let back { UndoBar(said: back.said, undo: { back.undo(); self.back = nil }, gone: { self.back = nil }) } }
        }
        .grounded()
        .navigationTitle(g.idea).toolbarTitleDisplayMode(.inline)
        .toolbar {
            // Two items, not one text that empties: the bar keeps the old name for VoiceOver.
            if nameHidden { ToolbarItem(placement: .principal) { Text(g.idea).voice(.strong).lineLimit(1) } } else { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
            ToolbarItem(placement: .topBarTrailing) {
                Button("More for \(g.idea)", systemImage: "ellipsis") { menu = true }.labelStyle(.iconOnly).tint(Ink.text)
            }
        }
        .onChange(of: live == nil) { _, ended in if ended { AccessibilityNotification.Announcement(spoken(view, look, today)).post() } }
        .choices($menu, g.idea) {
            (g.state == ShopGift.given ? [] : [Choice(label: "Given", icon: "gift") { if let m = app.shop.givenGift(id) { say(m.said, m.undo) } }])
                + [Choice(label: "Take it out", icon: "trash", red: true) { if let m = app.shop.takeOutGift(id) { onTakenOut(m.said, m.undo) }; onClose() }]
        }
        .choices($buying, "Which one did you buy?") { giftBoughtChoices(choices(view, watched), mark) }
        .choices($productMenu, product.map(GiftPage.name) ?? "") {
            guard let p = product else { return [] }
            return [Choice(label: "Bought this one", icon: "bag") { mark(p) }]
        }
        .sheetUnderLock(isPresented: $again) {
            GiftFieldSheet(title: "Look again", label: "Words for the search", hint: "glass teapot with a warmer", note: "Only these words go to the web search.", main: "Look again", value: words) { app.shop.lookAgain(id, words: $0); return nil }
        }
        .sheetUnderLock(isPresented: $linking) {
            GiftFieldSheet(title: "Add a link", label: "Link of the shop page", hint: "https://shop.example/item", note: "Caboose reads the price on this page.", main: "Read the page", value: GiftPage.link(g), link: true) {
                guard ShopDesk.shopLink($0) != nil else { return "This is not a web link. It starts with https://." }
                app.shop.addGiftLink(id, $0)
                return nil
            }
        }
    }

    // MARK: What the taps do

    private func say(_ said: String, _ undo: @escaping () -> Void) {
        back = Back(said: said, undo: undo)
        AccessibilityNotification.Announcement(said).post()
    }
    private func watch() { if let m = app.shop.watchGift(id) { say(m.said, m.undo) } }
    /// One tap for the whole list, also while Caboose is still looking.
    private var watchThese: some View { Button("Watch these prices", action: watch).buttonStyle(OutlineButton()) }
    private func choices(_ v: GiftPage.Shown, _ w: WatchState?) -> [GiftProduct] { let l = w.map(ShopDesk.products) ?? []; return l.isEmpty ? v.choices : l }
    private func mark(_ p: GiftProduct?) { if let m = app.shop.boughtGift(id, p) { say(m.said, m.undo) } }
    private func openShop(_ p: GiftProduct) { if GiftPage.web(p.url), let u = URL(string: p.url) { openURL(u) } }
    /// What VoiceOver says when a look has ended.
    private func spoken(_ v: GiftPage.Shown, _ l: GiftLook, _ today: Day) -> String {
        switch v.kind {
        case .products: GiftPage.lookedUp(l, today)
        case .broad: "Many things would fit"
        case .nothing: "No shop with a price found"
        case .silent: "The web search does not answer"
        case .stopped: "The look was cut short"
        case .new, .off, .done: ""
        }
    }

    // MARK: The parts

    /// Who it is for and when, the estimate while no price is exact, and where the idea stands.
    @ViewBuilder private func head(_ g: ShopGift, _ view: GiftPage.Shown, _ watched: WatchState?, _ today: Day) -> some View {
        let whom = GiftPage.forWhom(g), about = GiftPage.estimate(g), done = view.kind == .done
        VStack(alignment: .leading, spacing: 6) {
            if !whom.isEmpty { Text(whom).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !about.isEmpty, !done, !([view.first].compactMap(\.self) + view.others).contains(where: { $0.cents >= 0 }) {
                Text("About \(about), an estimate").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            let state = GiftLampLine(text: GiftPage.stateLine(g, today), lamp: done ? .green : .none, bold: true).frame(maxWidth: .infinity, alignment: .leading)
            let act = Button(g.state == ShopGift.bought ? "Not bought" : g.state == ShopGift.given ? "Not given" : "Bought it") {
                if done { back = nil; app.shop.unmarkGift(id) } else if choices(view, watched).isEmpty { mark(nil) } else { buying = true }
            }
            if large { state; act.buttonStyle(OutlineButton()) } else { HStack(spacing: 8) { state; act.buttonStyle(OutlineButton(inline: true)) } }
        }
    }

    @ViewBuilder private func looking(_ live: ShopDesk.GiftLive, more: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Looking in shops").voice(.strong).accessibilityAddTraits(.isHeader)
            Capsule().fill(Ink.line).frame(height: 8).overlay(alignment: .leading) {
                GeometryReader { r in Capsule().fill(Ink.amber).frame(width: live.pages > 0 ? r.size.width * CGFloat(live.read) / CGFloat(live.pages) : 0) }
            }.accessibilityHidden(true)
            Text(live.pages > 0 ? "\(live.read) of \(live.pages) shop pages read" : "Searching the web").voice(.body).fixedSize(horizontal: false, vertical: true)
            if !live.words.isEmpty { Text("Searching for: \(live.words)").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
        if !more { Text("You can leave this page. The prices will be here.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
    }

    /// `day` is the own day of a price, where it is not the one that the page says.
    @ViewBuilder private func products(_ v: GiftPage.Shown, _ look: GiftLook, _ day: @escaping (GiftProduct) -> String) -> some View {
        if let p = v.first {
            VStack(alignment: .leading, spacing: 8) {
                switch v.firstIs {
                case .kept: PartHead("The page you kept")
                default: PartHead("In shops", v.others.isEmpty ? "" : "Cheapest first")
                }
                if ([p] + v.others).contains(where: { $0.cents >= 0 }) { watchThese }
                card(p, day(p), look)
            }
            if !v.others.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    if v.firstIs != .cheapest { PartHead("In other shops", "Cheapest first") }
                    rows(v.others, day)
                }
            }
        }
        if !v.doubts.isEmpty { VStack(alignment: .leading, spacing: 4) { PartHead("Not sure these fit"); rows(v.doubts, day) } }
    }
    @ViewBuilder private func dayLine(_ day: String) -> some View { if !day.isEmpty { Text(day).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) } }

    private func card(_ p: GiftProduct, _ day: String, _ look: GiftLook) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(GiftPage.name(p)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            if p.cents >= 0 {
                // The sum is big and its currency small.
                let price = GiftPage.price(p), sum = price.prefix { !$0.isWhitespace }
                HStack(alignment: .firstTextBaseline, spacing: 0) {
                    Text(sum).font(Face.text(big, 700))
                    Text(price.dropFirst(sum.count)).font(Face.text(unit, 700))
                }
                .foregroundStyle(Ink.text).accessibilityElement(children: .ignore).accessibilityLabel(price)
                Text(GiftPage.shopLine(p)).voice(.body).fixedSize(horizontal: false, vertical: true)
                dayLine(day)
            } else {
                Text(GiftPage.shop(p)).voice(.body).fixedSize(horizontal: false, vertical: true)
                Text(WatchFaults.link(ShopCheck.PageFault(word: look.keptFault))).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Button("Open the shop") { openShop(p) }.buttonStyle(MainButton())
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.text, lineWidth: 3) }
    }

    private func rows(_ list: [GiftProduct], _ day: @escaping (GiftProduct) -> String) -> some View {
        VStack(spacing: 0) {
            ForEach(list, id: \.url) { p in
                if p.url != list[0].url { Rule() }
                // In large text only the name makes room for the dots, so a shop's name keeps the whole line.
                ZStack(alignment: large ? .topTrailing : .trailing) {
                    Button { openShop(p) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(GiftPage.name(p)).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.trailing, large ? 52 : 0)
                            Text(p.cents >= 0 ? GiftPage.priceAt(p) : GiftPage.shop(p)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            if p.cents >= 0 { Text(GiftPage.delivery(p)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true); dayLine(day(p)) }
                        }
                        .multilineTextAlignment(.leading).padding(.vertical, 10).padding(.trailing, large ? 0 : 52).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityHint("Opens the shop")
                    Button { product = p; productMenu = true } label: {
                        Image(systemName: "ellipsis").font(.body.weight(.semibold)).foregroundStyle(Ink.text).frame(width: 44, height: 44).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityLabel("More for \(GiftPage.name(p))")
                }
            }
        }
    }

    /// What stands under the products, or where they would be.
    @ViewBuilder private func below(_ g: ShopGift, _ view: GiftPage.Shown, _ look: GiftLook, _ today: Day, _ words: String, _ searchOn: Bool) -> some View {
        switch view.kind {
        case .products: if searchOn { foot(GiftPage.lookedUp(look, today)) } else { searchOff(bare: false) }
        case .broad:
            told("Many things would fit", "Caboose did not look in shops yet. Pick a more exact idea first, then prices can be compared.") {
                Button("Get gift ideas") { giftIdeas(g) }.buttonStyle(MainButton())
                Button("Look in shops anyway") { if words.isEmpty { again = true } else { app.shop.lookAgain(id, words: words) } }.buttonStyle(OutlineButton())
            }
        case .nothing:
            told("No shop with a price found", (look.read == 1 ? "Caboose read 1 shop page. " : look.read > 1 ? "Caboose read \(look.read) shop pages. " : "") + "Other words may help.") {
                LabelledField(label: "Words for the search", placeholder: "glass teapot with a warmer", text: $other, lines: 4).onChange(of: look.tried, initial: true) { other = look.words }
                Button("Look again") { app.shop.lookAgain(id, words: other) }.buttonStyle(MainButton()).disabled(other.isBlank)
            }
        case .silent:
            told("The web search does not answer", "Nothing was looked up. Try again in a few minutes.") {
                Button("Try again") { app.shop.lookAgain(id, words: words) }.buttonStyle(MainButton())
            }
        case .stopped:
            told("The look was cut short", "Caboose was closed before it was done.") {
                Button("Try again") { app.shop.lookAgain(id, words: words) }.buttonStyle(MainButton())
            }
        case .off: searchOff(bare: true)
        case .new, .done: EmptyView()
        }
    }

    private func told<A: View>(_ title: String, _ line: String, @ViewBuilder _ acts: () -> A) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            Text(line).voice(.body).fixedSize(horizontal: false, vertical: true)
            acts()
        }
    }

    @ViewBuilder private func foot(_ line: String) -> some View {
        let words = Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
        let act = Button { again = true } label: { Text("Look again").underline() }.buttonStyle(WordButton(color: Ink.text))
        if large { VStack(alignment: .leading, spacing: 4) { words; act } } else { HStack(spacing: 12) { words; act } }
    }

    /// Without web search the page offers only what works without it. With products above, it says why there is no Look again.
    private func searchOff(bare: Bool) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(bare ? "Web search is off, so Caboose cannot look for prices." : "Web search is off, so Caboose cannot look in other shops.")
                .voice(bare ? .body : .small, bare ? Ink.text : Ink.soft).fixedSize(horizontal: false, vertical: true)
            if bare {
                Button("Add a link") { linking = true }.buttonStyle(MainButton())
                Text("With the link of a shop page, Caboose reads its price.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Button { router.settingsFocus = .search; router.showSettings = true } label: {
                HStack(spacing: 8) {
                    Text("Turn on web search").voice(.strong).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    chevron
                }
                .padding(14).frame(minHeight: 50).card(Ink.edge).contentShape(.rect)
            }
            .buttonStyle(.plain)
        }
    }
    private var chevron: some View { Image(systemName: "chevron.right").font(.body.weight(.semibold)).foregroundStyle(Ink.text).accessibilityHidden(true) }

    private func bought(_ p: GiftProduct, _ today: Day) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            PartHead("You bought")
            Button { openShop(p) } label: {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(GiftPage.name(p)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        Text(GiftPage.shop(p)).voice(.body).fixedSize(horizontal: false, vertical: true)
                        if p.cents >= 0 { Text("It was \(GiftPage.price(p))" + (p.at > 0 ? " \(GiftPage.time(p.at, today))" : "")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    chevron
                }
                .padding(14).card(Ink.edge).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Opens the shop")
        }
    }

    private func giftIdeas(_ g: ShopGift) {
        let c = ChatModel(app)
        c.startGiftIdeas(GiftTarget(occasion: g.occasion, title: g.title, day: g.day, eventKey: g.eventKey, person: g.person))
        onClose()
        router.open(c)
    }
}

/// A part's heading with a quiet word at its end; one under the other in large text.
struct PartHead: View {
    let title: String, end: String
    init(_ title: String, _ end: String = "") { self.title = title; self.end = end }
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let head = Stencil(title, Ink.soft).accessibilityAddTraits(.isHeader)
        if end.isEmpty { head } else if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 4) { head; Stencil(end, Ink.soft) } } else { HStack(spacing: 8) { head.frame(maxWidth: .infinity, alignment: .leading); Stencil(end, Ink.soft) } }
    }
}

/// One field to fill in on a sheet. `done` gives what is wrong with it, or nil when the sheet may go. `other` is one more way out.
struct GiftFieldSheet: View {
    let title: String, label: String, hint: String, note: String, main: String
    @State var value: String
    var link = false
    var other: (String, () -> Void)?
    let done: (String) -> String?
    @State private var fault: String?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    LabelledField(label: label, placeholder: hint, text: $value, keyboard: link ? .URL : .default, capitalization: link ? .never : .sentences, autocorrect: !link, lines: 4)
                    if let fault { Text(fault).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    Text(note).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if let other { Button(other.0) { other.1(); dismiss() }.buttonStyle(OutlineButton()) }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively).grounded().navigationTitle(title).toolbarTitleDisplayMode(.inline)
            .onChange(of: value) { fault = nil }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair {
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                } main: {
                    Button(main) {
                        fault = done(value)
                        if let fault { AccessibilityNotification.Announcement(fault).post() } else { dismiss() }
                    }.buttonStyle(MainButton()).disabled(value.isBlank)
                }
                .padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() }
            }
        }
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
    }
}

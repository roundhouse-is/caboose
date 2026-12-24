import SwiftUI

/// The one quiet offer under an answer to turn on birthday and Christmas reminders.
struct GiftOfferCard: View {
    let chat: ChatModel
    let answer: Entry
    @Environment(AppModel.self) private var app

    var body: some View {
        SuggestionCardView(line: "Caboose can remind you of birthdays and end-of-year gifts ahead of time, with gift ideas.", button: "Turn it on", onAccept: {
            chat.acceptSuggestion(.gifts, entryId: answer.id)
            if let id = chat.chat?.id { app.shop.giftOffers.dismiss(chatId: id) }
            app.shop.showGiftCalendars = true
        }, onDecline: {
            chat.declineSuggestion(.gifts, entryId: answer.id)
            if let id = chat.chat?.id { app.shop.giftOffers.dismiss(chatId: id) }
        })
    }
}

/// The sheet of calendars for birthdays, from the gift offer or Settings.
struct GiftCalendarSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var calendars: [GiftCalendarInfo]?
    @State private var picked: Set<String> = []
    @State private var denied = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Which calendars hold the birthdays?").voice(.title).fixedSize(horizontal: false, vertical: true)
                    Text("Contacts are never read.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if let calendars {
                        if calendars.isEmpty {
                            Text(denied ? "Caboose cannot read your calendars. Allow calendar access in Settings." : "No calendars on this iPhone.")
                                .voice(.body).fixedSize(horizontal: false, vertical: true)
                        } else {
                            VStack(alignment: .leading, spacing: 0) {
                                ForEach(Array(calendars.enumerated()), id: \.element.id) { idx, cal in
                                    if idx > 0 { Rule() }
                                    let on = picked.contains(cal.id)
                                    Button {
                                        if on { picked.remove(cal.id) } else { picked.insert(cal.id) }
                                    } label: {
                                        HStack(alignment: .top, spacing: 10) {
                                            Image(systemName: on ? "checkmark.square.fill" : "square")
                                                .foregroundStyle(Ink.text).accessibilityHidden(true)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(cal.name.isEmpty ? "Calendar" : cal.name).voice(.strong).foregroundStyle(Ink.text)
                                                if !cal.account.isEmpty && !cal.account.contains("@") {
                                                    Text(cal.account).voice(.small, Ink.soft)
                                                }
                                            }
                                            Spacer(minLength: 0)
                                        }
                                        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                                        .contentShape(.rect)
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityValue(on ? "On" : "Off")
                                    .accessibilityAddTraits(.isToggle)
                                }
                            }
                            .padding(14)
                            .card(Ink.edge)
                        }
                    } else {
                        HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true); Text("Reading your calendars").voice(.body, Ink.soft) }
                            .accessibilityElement(children: .combine)
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .grounded()
            .navigationTitle("Birthdays and the end of the year")
            .navigationBarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair {
                    Button("Cancel") {
                        app.shop.showGiftCalendars = false
                        dismiss()
                    }
                    .buttonStyle(OutlineButton())
                } main: {
                    Button("Done") { save() }
                        .buttonStyle(MainButton())
                }
                .padding(.horizontal, 20).padding(.vertical, 12)
                .background(Ink.ground)
                .overlay(alignment: .top) { Rule() }
            }
            .task { await load() }
        }
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
    }

    private func load() async {
        let list = await app.shop.loadGiftCalendars()
        calendars = list
        denied = list.isEmpty
        if app.settings.giftCalendars.isEmpty {
            picked = Set(list.filter(\.ticked).map(\.id))
        } else {
            let known = Set(list.map(\.id))
            picked = app.settings.giftCalendars.intersection(known)
        }
    }

    private func save() {
        app.settings.shopGifts = true
        app.settings.giftCalendars = picked
        app.shop.showGiftCalendars = false
        dismiss()
        Task {
            await app.shop.refreshGiftEvents()
            router.actions.bump()
            router.actions.sync(board: router.actionsBoard())
        }
    }
}

/// The Gift ideas card under an answer: model prices from a web search, labelled as such, and Keep.
struct ShopIdeasCardRow: View {
    let entry: Entry
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var openURL
    @State private var current: ShopIdeasNote

    init(entry: Entry, note: ShopIdeasNote) {
        self.entry = entry
        _current = State(initialValue: note)
    }

    private func save(_ next: ShopIdeasNote) {
        current = next
        entry.text = next.encode()
        try? entry.modelContext?.save()
    }

    private func keep(_ index: Int) {
        guard current.ideas.indices.contains(index) else { return }
        let idea = current.ideas[index]
        let res = app.shop.addGiftIdea(target: current.target(), forWhom: current.forWhom, idea: idea.idea, price: idea.price, link: idea.link)
        var next = current
        next.ideas[index].kept = true
        next.ideas[index].giftId = res.gift.id.uuidString
        save(next)
    }

    private func undo(_ index: Int) {
        guard current.ideas.indices.contains(index), let id = UUID(uuidString: current.ideas[index].giftId) else { return }
        _ = app.shop.takeOutGift(id)
        var next = current
        next.ideas[index].kept = false
        next.ideas[index].giftId = ""
        save(next)
    }

    private func link(_ raw: String) -> URL? {
        guard raw.hasPrefix("http://") || raw.hasPrefix("https://") else { return nil }
        return URL(string: raw)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Stencil(current.forWhom.isEmpty ? "Gift ideas" : "Gift ideas for \(current.forWhom)", Ink.soft)
                .accessibilityIdentifier("gift-ideas-heading")
            ForEach(Array(current.ideas.enumerated()), id: \.offset) { idx, idea in
                if idx > 0 { Rule() }
                VStack(alignment: .leading, spacing: 6) {
                    Text(idea.idea).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    let url = link(idea.link)
                    if !idea.price.isEmpty {
                        Text(url != nil ? "\(idea.price) from a web search" : "\(idea.price), a web search estimate with no link")
                            .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    if idea.kept {
                        HStack(spacing: 12) {
                            Text("Kept").voice(.smallStrong).fixedSize(horizontal: false, vertical: true)
                            Spacer(minLength: 8)
                            Button { undo(idx) } label: { Text("Undo").underline() }
                                .buttonStyle(WordButton(color: Ink.redText))
                                .frame(minHeight: 44)
                                .accessibilityLabel("Undo keeping \(idea.idea)")
                        }
                    } else if let url {
                        ActionPair {
                            Button("Open") { openURL(url) }.buttonStyle(OutlineButton())
                        } main: {
                            Button("Keep") { keep(idx) }.buttonStyle(MainButton())
                        }
                    } else {
                        Button("Keep") { keep(idx) }.buttonStyle(MainButton())
                    }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// The Gift lists part of Your shopping, after Watching.
struct GiftListsSection: View {
    let folderId: UUID
    let open: Bool
    let gifts: [ShopGift]
    var onOpen: (UUID) -> Void = { _ in }
    var onUndo: (String, @escaping () -> Void) -> Void = { _, _ in }

    @Environment(AppModel.self) private var app
    @State private var adding = false
    @State private var menuGift: ShopGift?
    @State private var menuOpen = false
    @State private var buying = false

    private var blocks: [GiftListRules.Block] {
        let _ = app.shop.revision
        return GiftListRules.blocks(gifts)
    }

    var body: some View {
        let list = blocks
        VStack(alignment: .leading, spacing: 8) {
            Stencil("Gift lists", Ink.soft).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                if list.isEmpty {
                    Text("No gift ideas yet.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 14).padding(.vertical, 12)
                }
                ForEach(Array(list.enumerated()), id: \.element.id) { idx, block in
                    if idx > 0 { Rule() }
                    VStack(alignment: .leading, spacing: 4) {
                        Text(block.heading).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        ForEach(block.rows) { gift in
                            giftRow(gift)
                        }
                    }
                    .padding(.horizontal, 14).padding(.vertical, 10)
                }
                if open {
                    if !list.isEmpty { Rule() }
                    Button("Add an idea") { adding = true }
                        .buttonStyle(OutlineButton())
                        .padding(.horizontal, 14).padding(.vertical, 8)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(Ink.edge)
        }
        .sheet(isPresented: $adding) {
            GiftAddSheet { said, undo in onUndo(said, undo) }
                .environment(app)
        }
        .choices($menuOpen, menuGift.map { "Gift idea: \($0.idea)" } ?? "Gift idea") {
            guard let gift = menuGift, open else { return [] }
            var all: [Choice] = []
            if gift.state == ShopGift.idea {
                all.append(Choice(label: "Bought it", icon: "bag", act: { if products(gift).isEmpty { mark(gift, nil) } else { buying = true } }))
            }
            if gift.state != ShopGift.given {
                all.append(Choice(label: "Given", icon: "gift", act: { if let m = app.shop.givenGift(gift.id) { onUndo(m.said, m.undo) } }))
            }
            return all + [Choice(label: "Take it out", icon: "trash", red: true, act: {
                if let m = app.shop.takeOutGift(gift.id) { onUndo(m.said, m.undo) }
            })]
        }
        // Beside the menu, whose sheet this one follows.
        .background {
            Color.clear.choices($buying, "Which one did you buy?") {
                guard let gift = menuGift, open else { return [] }
                return giftBoughtChoices(products(gift)) { mark(gift, $0) }
            }
        }
    }

    private func products(_ g: ShopGift) -> [GiftProduct] { GiftPage.view(g, app.shop.watched(g), searchOn: true).choices }
    private func mark(_ g: ShopGift, _ p: GiftProduct?) { if let m = app.shop.boughtGift(g.id, p) { onUndo(m.said, m.undo) } }

    private func giftRow(_ gift: ShopGift) -> some View {
        let line = GiftPage.row(gift, app.shop.watched(gift), Day(.now, .current))
        let words = VStack(alignment: .leading, spacing: 2) {
            Text(gift.idea).voice(.body).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
            if !line.line.isEmpty { GiftLampLine(text: line.line, lamp: line.lamp) }
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .padding(.vertical, 4)
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
        return HStack(alignment: .center, spacing: 8) {
            if open { Button { onOpen(gift.id) } label: { words }.buttonStyle(.plain) } else { words }
            if open {
                Button {
                    menuGift = gift
                    menuOpen = true
                } label: {
                    Image(systemName: "ellipsis").font(.body.weight(.semibold)).foregroundStyle(Ink.text)
                        .frame(width: 44, height: 44).contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("More for \(gift.idea)")
            }
        }
    }
}

/// A gift idea added by hand, for a named list or an existing occasion.
struct GiftAddSheet: View {
    var onAdded: (String, @escaping () -> Void) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var who = ""
    @State private var idea = ""
    @State private var price = ""
    @State private var link = ""

    private var ready: Bool {
        !who.trimmingCharacters(in: .whitespaces).isEmpty && !idea.trimmingCharacters(in: .whitespaces).isEmpty
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    LabelledField(label: "Who it is for", placeholder: "Mia", text: $who)
                    LabelledField(label: "Gift idea", placeholder: "Blue enamel moka pot", text: $idea)
                    LabelledField(label: "Price, if you know it", placeholder: "30 €", text: $price)
                    LabelledField(label: "Link, if there is one", placeholder: "https://shop.example/item", text: $link, keyboard: .URL, capitalization: .never, autocorrect: false)
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .grounded()
            .navigationTitle("Add an idea")
            .navigationBarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair {
                    Button("Cancel") { dismiss() }
                        .buttonStyle(OutlineButton())
                } main: {
                    Button("Add the idea") { add() }
                        .buttonStyle(MainButton())
                        .disabled(!ready)
                }
                .padding(.horizontal, 20).padding(.vertical, 12)
                .background(Ink.ground)
                .overlay(alignment: .top) { Rule() }
            }
        }
        .presentationDetents([.large])
    }

    private func add() {
        let res = app.shop.addGiftByHand(who: who, idea: idea, price: price, link: link)
        dismiss()
        onAdded("Idea added", res.undo)
    }
}

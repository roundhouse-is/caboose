import SwiftUI

/// The report about one answer, as a sheet over its chat.
struct ReportView: View {
    let entry: Entry, store: Store
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ReportPage(entry: entry, store: store)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
    }
}

/// The whole of a report: the words, what goes with them, and the button. Nothing leaves the app until the person sends it in the app that opens.
struct ReportPage: View {
    /// The answer that it is about, and where its picture is.
    var entry: Entry?, store: Store?
    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.verticalSizeClass) private var high
    @State private var wish: Bool
    @State private var words: String
    @State private var back: Set<String>
    @State private var onlyWords: Bool
    @State private var places: [ReportPlace]
    @State private var place: ReportPlace?
    @State private var changing = false
    @State private var shown = false
    @State private var sharing = false
    @State private var after = ""
    @State private var ownResidue = TemporaryResidueState()
    @State private var pendingPictureShare: PendingPictureShare?
    @FocusState private var typing: Bool
    private static let fieldId = "report-field"
    private struct PendingPictureShare: Identifiable {
        let id = UUID()
        let url: URL
        let mail: String
    }

    init(entry: Entry? = nil, store: Store? = nil) {
        self.entry = entry
        self.store = store
        let key = ReportDrafts.key(entryId: entry?.id)
        let saved = store?.temporary == true ? nil : ReportDrafts.shared.load(key)
        let places = LastPages.list
        _wish = State(initialValue: saved?.wish ?? false)
        _words = State(initialValue: saved?.words ?? "")
        _back = State(initialValue: saved.map { Set($0.back) } ?? [])
        _onlyWords = State(initialValue: saved?.onlyWords ?? false)
        _places = State(initialValue: places)
        _place = State(initialValue: saved?.placeId.flatMap(ReportPlace.init(id:)) ?? places.first)
    }

    private var targetKey: String { ReportDrafts.key(entryId: entry?.id) }
    private var drafts: ReportDrafts? { store?.temporary == true ? nil : .shared }
    private var hasDraft: Bool { !words.isEmpty || wish || onlyWords || !back.isEmpty }
    private func save() {
        after = ""
        drafts?.save(targetKey, ReportDraft(wish: wish, words: words, onlyWords: onlyWords, back: Array(back).sorted(), placeId: place?.id))
    }

    private func report(attached: Int = 0) -> Report {
        Report(wish: wish, words: words, onlyWords: onlyWords, back: back, app: Report.thisPhone, place: place, server: Report.server(app, wrote: entry?.model, asked: entry?.asked),
               answer: entry.map { .init(words: PastChats.plain($0.text), picture: $0.kind == .picture, attached: attached) })
    }

    var body: some View {
        let r = report(), fixed = high != .compact, compactFoot = fixed && typing && type.isAccessibilitySize
        // Beside the keyboard and with the largest text only the button stays, to leave room for the words.
        let whole = fixed && !typing && (!type.isAccessibilitySize || !after.isEmpty)
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    kinds
                    field(r).id(Self.fieldId)
                    if r.long { Text(Report.long).voice(.body) }
                    if !r.taken.isEmpty { key(r.taken) }
                    if onlyWords {
                        Text("Only your words are sent.").voice(.body, Ink.soft)
                        link("Send the rest too") { onlyWords = false; save() }
                    } else {
                        head("This goes with it").accessibilityAddTraits(.isHeader).padding(.top, 8)
                        VStack(alignment: .leading, spacing: 0) { ForEach(r.rows) { row in if row.id != r.rows[0].id { Rule() }; line(row) } }.padding(.horizontal, 14).card()
                        link("Send only my words") { onlyWords = true; save() }
                    }
                    if hasDraft {
                        link("Discard draft") {
                            typing = false
                            wish = false
                            words = ""
                            back = []
                            onlyWords = false
                            place = places.first
                            after = ""
                            drafts?.clear(targetKey)
                        }
                    }
                    if !whole { about }
                    if !fixed { buttons(r) }
                    else if compactFoot { shareButton() }
                }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect).onTapGesture { typing = false }
            }
            .scrollDismissesKeyboard(.interactively)
            // Keep the kind buttons from pushing the draft down to one line while typing at accessibility sizes.
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
                if high != .compact && typing && type.isAccessibilitySize {
                    withAnimation { proxy.scrollTo(Self.fieldId, anchor: .top) }
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if fixed {
                VStack(spacing: 0) {
                    Rule(heavy: true)
                    VStack(alignment: .leading, spacing: 0) {
                        if whole { about }
                        // Cap the pinned button while typing at accessibility sizes, matching SetupPage, so multi-line drafts stay visible.
                        if compactFoot { sendButton(r).dynamicTypeSize(...DynamicTypeSize.accessibility2) }
                        else { buttons(r) }
                    }
                    .padding(.horizontal, 16).padding(.top, compactFoot ? 4 : 8).padding(.bottom, compactFoot ? 4 : 12)
                }
                .background(Ink.ground)
            }
        }
        .grounded().navigationTitle(Report.title).toolbarTitleDisplayMode(.inline)
        // A pull that is meant for the keyboard would close the sheet, and the words with it.
        .interactiveDismissDisabled(!words.isEmpty)
        .sheetUnderLock(isPresented: $sharing, when: .closes) { SystemShare(items: [r.mail]) }
        .background { Color.clear.sheetUnderLock(item: $pendingPictureShare, when: .closes) { item in SystemShare(items: [item.url, item.mail]).ignoresSafeArea() } }
        .background { Color.clear.temporaryResidueAlert(ownResidue) }
    }

    private var kinds: some View {
        ButtonPairView {
            ForEach([false, true], id: \.self) { miss in
                Button { if wish != miss { wish = miss; save() } } label: {
                    Text(miss ? Report.miss : Report.wrong).voice(.smallStrong, wish == miss ? Ink.ground : Ink.text).multilineTextAlignment(.center)
                        .padding(.horizontal, 10).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 48)
                        .background(wish == miss ? Ink.text : .clear, in: .rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(wish == miss ? Ink.text : Ink.edge, lineWidth: 2) }
                        .contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityAddTraits(wish == miss ? .isSelected : [])
            }
        }
    }

    /// The words as they were typed while the person types, and as they go when not: then the places where a key stood are marked.
    @ViewBuilder private func field(_ r: Report) -> some View {
        let label = wish ? "What do you miss?" : entry != nil ? "What is wrong with the answer?" : "What is wrong?"
        let marked = !typing && r.text.contains(Report.gone)
        ZStack(alignment: .topLeading) {
            if words.isEmpty { Text("\(label) \(entry != nil && !wish ? "You can leave this empty." : "One sentence is enough.")").voice(.body, Ink.faint).allowsHitTesting(false).accessibilityHidden(true) }
            if marked { Text(shows(r.text)).voice(.body).frame(maxWidth: .infinity, alignment: .leading).accessibilityHidden(true) }
            // It stays under the marked words, so that a tap goes on writing where the finger is.
            TextField("", text: $words, axis: .vertical).voice(.body).focused($typing).opacity(marked ? 0.02 : 1).frame(maxHeight: marked ? 0 : nil, alignment: .top).clipped()
                .accessibilityLabel(label).accessibilityValue(r.text)
                .onChange(of: words) { _, next in
                    let clipped = next.count > Report.field ? String(next.prefix(Report.field)) : next
                    if clipped != next { words = clipped; return }
                    save()
                }
        }
        .padding(12).frame(maxWidth: .infinity, minHeight: 112, alignment: .topLeading).card(Ink.edge).contentShape(.rect).onTapGesture { typing = true }
    }
    private func shows(_ text: String) -> AttributedString {
        var all = AttributedString()
        for (i, part) in text.components(separatedBy: Report.gone).enumerated() {
            if i > 0 { var mark = AttributedString(Report.gone); mark.backgroundColor = Ink.amberFill; mark.foregroundColor = Ink.amberText; all += mark }
            all += AttributedString(part)
        }
        return all
    }

    private func key(_ taken: [String]) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(taken.count == 1 ? "A key is taken out" : "\(taken.count) keys are taken out").voice(.strong)
            Text("We never need a key or a password.").voice(.body, Ink.soft)
            Button(taken.count == 1 ? "It is not a key, put it back" : "They are not keys, put them back") { typing = false; back.formUnion(taken); save() }.buttonStyle(OutlineButton()).padding(.top, 6)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
        .onAppear { AccessibilityNotification.Announcement("A key is taken out").post() }
    }

    /// One line of what goes along. The page can be another one of the last, and what is long opens under its line.
    @ViewBuilder private func line(_ row: Report.Row) -> some View {
        let others = row.label == "Page" ? places.filter { $0 != place } : []
        let name = Text(row.label).voice(.small, Ink.soft), value = Text(row.value).voice(.body).frame(maxWidth: .infinity, alignment: .leading)
        let act = Group {
            if !others.isEmpty { link(changing ? "Close" : "Change", "\(changing ? "Close" : "Change"): Page") { changing.toggle() } }
            else if !row.all.isEmpty { link(shown ? "Close" : "Show", "\(shown ? "Close" : "Show"): \(row.label)") { shown.toggle() } }
        }
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 2) { name; value; act }.padding(.vertical, 10)
        } else {
            HStack(spacing: 12) { name.frame(width: 84, alignment: .leading); value; act }.padding(.vertical, 10).frame(minHeight: 52)
        }
        if shown, !row.all.isEmpty { Text(row.all).voice(.body).textSelection(.enabled).padding(.bottom, 14) }
        if changing {
            ForEach(others) { p in
                Rule()
                Button { place = p; changing = false; save() } label: { Text(p.rawValue).voice(.body).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect) }.buttonStyle(.plain)
            }
        }
    }

    private var about: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(after.isEmpty ? "Goes to the makers of Caboose. It is not public." : after).voice(after.isEmpty ? .small : .body, after.isEmpty ? Ink.soft : Ink.text)
            link("What happens with it") { open(SettingsView.privacy) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    @ViewBuilder private func sendButton(_ r: Report) -> some View {
        Button("Send by mail") { send(r) }.buttonStyle(MainButton()).disabled(!r.ready)
    }
    @ViewBuilder private func shareButton(top: CGFloat = 0) -> some View {
        // A mail of another app takes words only, and the picture is what the report is about.
        if let entry, entry.kind == .picture, let f = entry.file, let store, !wish, !onlyWords {
            let with = report(attached: 1)
            if store.temporary {
                Button("Share with the picture") {
                    ownResidue.request(.share, isTemporary: true) {
                        if let clean = try? SharedPicture(source: store.media.appending(path: f), temporary: store.media).copy() {
                            pendingPictureShare = PendingPictureShare(url: clean, mail: with.mail)
                        }
                    }
                }
                .buttonStyle(OutlineButton())
                .padding(.top, top)
            } else {
                ShareLink(item: SharedPicture(source: store.media.appending(path: f), temporary: nil), subject: Text(with.subject), message: Text(with.mail), preview: SharePreview(with.subject)) { Text("Share with the picture") }.buttonStyle(OutlineButton()).padding(.top, top)
            }
        }
    }
    private func buttons(_ r: Report) -> some View {
        VStack(spacing: 0) {
            sendButton(r)
            shareButton(top: 8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    private func send(_ r: Report) {
        typing = false
        let key = targetKey
        let drafts = self.drafts
        let share = {
            after = "There is no mail app on this iPhone. Send it to \(Report.to) with the app you pick."
            drafts?.clear(key)
            sharing = true
        }
        guard let u = r.url else { return share() }
        open(u) { ok in
            if ok {
                after = "It is in your mail app. It goes out when you send it there."
                drafts?.clear(key)
            } else { share() }
        }
    }
    private func link(_ words: String, _ spoken: String? = nil, _ act: @escaping () -> Void) -> some View {
        Button(action: act) { Text(words).underline().multilineTextAlignment(.leading) }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel(spoken ?? words)
    }
}

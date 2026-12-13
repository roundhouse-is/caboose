import PhotosUI
import SwiftUI

struct ChatScreen: View {
    @Bindable var chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var aloud = ReadAloud()
    @State private var live: LiveModel?
    @State private var picture: Entry?
    @State private var settings = false
    @State private var position = ScrollPosition(edge: .bottom)
    /// The thread follows the answer until the reader scrolls back.
    @State private var follows = true
    @FocusState private var typing: Bool
    @Environment(\.webAuthenticationSession) private var web
    @State private var signingIn = false

    var body: some View {
        Group { if chat.empty { start } else { thread } }
            .background(Ink.ground)
            .safeAreaInset(edge: .top, spacing: 0) { notices }
            .safeAreaInset(edge: .bottom, spacing: 0) { Composer(chat: chat, typing: $typing, toEnd: follows || chat.empty ? nil : { follows = true; withAnimation { position.scrollTo(edge: .bottom) } }) { live = LiveModel(chat) } }
            .navigationBarTitleDisplayMode(.inline).navigationTitle(chat.title)
            .toolbar {
                ToolbarItem(placement: .principal) { Text(chat.empty ? "" : chat.title).voice(.smallStrong).lineLimit(1).accessibilityAddTraits(.isHeader).accessibilityHidden(chat.empty) }
                if chat.empty {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button { router.setTemporary(!chat.temporary) } label: {
                            HStack(spacing: 6) { Image(systemName: chat.temporary ? "checkmark" : "eye.slash").imageScale(.small); Text("Temporary") }.font(Face.text(15, 700)).padding(.horizontal, 4)
                        }
                        .tint(chat.temporary ? Ink.amberText : Ink.text).accessibilityLabel("Temporary chat").accessibilityAddTraits(chat.temporary ? [.isToggle, .isSelected] : .isToggle)
                    }
                } else {
                    ToolbarItem(placement: .topBarTrailing) { Button("New chat", systemImage: "square.and.pencil") { router.new() }.tint(Ink.text) }
                }
            }
            .fullScreenCover(item: $live) { LiveView(live: $0) }
            .sheet(item: $picture) { PictureSheet(store: chat.store, entry: $0) }
            .sheet(isPresented: $settings) { SettingsView() }
            .onAppear { if chat.startsLive { chat.startsLive = false; live = LiveModel(chat) } }
            .onDisappear { aloud.stop() }
            .onChange(of: chat.finished) {
                if let hint = chat.hint { AccessibilityNotification.Announcement(hint).post() }
                else if let said = chat.entries.last(where: { $0.role == .assistant }) { AccessibilityNotification.Announcement("Caboose: \(said.text.prefix(600))").post() }
            }
    }

    // MARK: Over the thread

    @ViewBuilder private var notices: some View {
        VStack(spacing: 0) {
            if chat.temporary { notice(Ink.amber, "Temporary chat. Nothing is saved, and it is gone when you close the app or start another chat.") }
            if app.link == .refused { notice(Ink.red, "The server refused this key.", settings: true) }
            else if app.link == .down { notice(Ink.red, "Cannot reach the server.", retry: true) }
            else if let gone = app.chatModelGone { notice(Ink.amber, gone, settings: true) }
            else if app.showsTight { room }
            else if let c = app.connections.ended, app.caps.tools { ended(c) }
        }
    }
    private func notice(_ lamp: Color, _ text: String, settings: Bool = false, retry: Bool = false) -> some View {
        HStack(spacing: 10) {
            Lamp(color: lamp)
            Text(text).voice(.small).frame(maxWidth: .infinity, alignment: .leading)
            if settings { Button("Settings") { self.settings = true }.buttonStyle(WordButton()) }
            if retry { Button("Try again") { Task { await app.refresh() } }.buttonStyle(WordButton()) }
        }
        .padding(.horizontal, 16).padding(.vertical, settings || retry ? 2 : 10).background(Ink.raised)
    }

    private var room: some View {
        HStack(spacing: 10) {
            Lamp(color: Ink.amber)
            VStack(alignment: .leading, spacing: 0) {
                Text(HomeWords.tight).voice(.small).padding(.top, 10)
                Button("What to do") { app.closeTight(); settings = true }.buttonStyle(WordButton())
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Button("Close", systemImage: "xmark") { app.closeTight() }.labelStyle(.iconOnly).foregroundStyle(Ink.soft).target().accessibilityLabel("Close the line about long chats")
        }
        .padding(.leading, 16).padding(.trailing, 4).background(Ink.raised)
    }

    /// One server at a time, so that the chat is not covered with lines.
    private func ended(_ c: Connection) -> some View {
        let detail = app.connections.signIns.status(c.id).detail
        return HStack(spacing: 4) {
            Lamp(color: Ink.amber, pulse: signingIn).padding(.trailing, 6)
            VStack(alignment: .leading, spacing: 0) {
                Text("Sign-in expired for \(c.name).").voice(.small).padding(.top, 10)
                if !signingIn, !detail.isEmpty, detail != SignIns.ended { Text(detail).voice(.small, Ink.soft) }
                Button("Sign in again") {
                    signingIn = true
                    Task { _ = await app.connections.signIn(c, browser: web.signIn); signingIn = false }
                }
                .buttonStyle(WordButton()).disabled(signingIn)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Button("Close", systemImage: "xmark") { app.connections.signIns.dismiss(c.id) }.labelStyle(.iconOnly).foregroundStyle(Ink.soft).target().accessibilityLabel("Close the line about \(c.name)")
        }
        .padding(.leading, 16).padding(.trailing, 4).background(Ink.raised)
    }

    // MARK: Empty

    private var start: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                ArchMark(width: 54)
                Display("What are we working on?", 44)
                // With the keyboard up there is room for one or the other.
                if !typing { Wrap { ForEach(ideas, id: \.self) { idea in Chip(text: idea, on: false) { chat.submit(idea, mode: idea.hasPrefix("Draw") ? .image : .text) } } } }
            }
            .padding(.horizontal, 20).padding(.vertical, 24).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize).scrollDismissesKeyboard(.interactively).defaultScrollAnchor(.center, for: .alignment)
    }
    private var ideas: [String] {
        let tools = Tools.offered(app.caps, app.settings.level, temporary: chat.temporary).map(\.name)
        return [tools.contains("web_search") ? "What is happening in the news today?" : nil, app.caps.images ? "Draw a small red train at dusk" : nil,
                tools.contains("timer_set") ? "Set a 20 minute timer" : nil, "Explain how a roundhouse turntable works"].compactMap(\.self)
    }

    // MARK: Thread

    private var thread: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                ForEach(chat.entries) { e in EntryView(entry: e, chat: chat, aloud: aloud, newest: e.id == chat.entries.last { $0.kind != .memory }?.id) { picture = $0 } }
                if chat.busy { running.id("live") }
            }
            .padding(.horizontal, 16).padding(.vertical, 16)
        }
        .scrollPosition($position)
        .defaultScrollAnchor(.bottom, for: .initialOffset)
        .scrollDismissesKeyboard(.interactively)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.containerSize.height >= $0.contentSize.height + $0.contentInsets.bottom - 60 } action: { _, end in if end { follows = true } }
        .onScrollPhaseChange { _, now in if now == .interacting { follows = false } }
        .onScrollGeometryChange(for: CGFloat.self) { $0.contentSize.height - $0.containerSize.height } action: { _, _ in if follows { toEnd() } }
        .onChange(of: chat.busy) { if chat.busy { follows = true; toEnd() } }
        .onChange(of: chat.approval?.id) { if chat.approval != nil { follows = true; withAnimation { position.scrollTo(edge: .bottom) } } }
    }

    /// Without an animation, so it does not cut into the one of the keyboard.
    private func toEnd() {
        var t = Transaction()
        t.disablesAnimations = true
        withTransaction(t) { position.scrollTo(edge: .bottom) }
    }

    private var running: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let by = chat.asking, chat.entries.last?.another != by { AnotherAnswer(model: by) }
            if !chat.steps.isEmpty { TrackView(steps: chat.steps, live: true) }
            ForEach(chat.steps.filter { $0.decision != nil && $0.state != .running && $0.state != .waiting }) { ReceiptView(step: $0) }
            if !chat.streaming.isEmpty { MarkdownView(text: chat.streaming) }
            if let a = chat.approval { ApprovalCard(approval: a) { chat.resolve($0) } }
            if chat.drawing {
                working("Drawing")
                if chat.hadPhoto() { Text(Pictures.described).voice(.small, Ink.soft) }
            } else if chat.streaming.isEmpty && chat.steps.isEmpty { working(chat.waitsFor ?? "Working") }
        }
    }
    private func working(_ word: String) -> some View { HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(word).voice(.small, Ink.faint) }.frame(minHeight: 44) }
}

/// The text box with its one round button, and the chips that say how the next message is answered.
private struct Composer: View {
    @Bindable var chat: ChatModel
    var typing: FocusState<Bool>.Binding
    /// Set while the end of the chat is out of sight. The button stands beside the chips, so it never covers a word, a link or a table.
    let toEnd: (() -> Void)?
    let goLive: () -> Void
    @Environment(AppModel.self) private var app
    @State private var pick: PhotosPickerItem?
    @State private var note: String?
    @ScaledMetric(relativeTo: .body) private var line = 24
    @ScaledMetric(relativeTo: .body) private var scaled = 44
    /// The buttons grow with the text, up to where they would take the line from it.
    private var side: CGFloat { min(60, max(44, scaled)) }

    private var caps: Caps { app.caps }
    private var searches: Bool { Tools.offered(caps, app.settings.level, temporary: false).contains { $0.name == "web_search" } }
    private var writes: Bool { !chat.draft.isEmpty || chat.photo != nil }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if caps.tools || caps.images || toEnd != nil {
                HStack(spacing: 0) {
                    ScrollView(.horizontal) { chips.padding(.horizontal, 16) }.scrollIndicators(.hidden).scrollBounceBehavior(.basedOnSize, axes: .horizontal)
                    if let toEnd {
                        Button("Go to the end", systemImage: "arrow.down", action: toEnd).labelStyle(.iconOnly).font(.system(size: 17, weight: .semibold)).foregroundStyle(Ink.text)
                            .frame(width: 44, height: 44).glassEffect(.regular.interactive(), in: .circle).padding(.leading, 8).padding(.trailing, 14)
                    }
                }
            }
            if chat.mode == .image, chat.photo != nil { Text(Pictures.wordsOnly).voice(.small, Ink.soft).padding(.horizontal, 20) }
            if let note = note ?? chat.hint { Text(note).voice(.small, Ink.redText).padding(.horizontal, 20) }
            HStack(alignment: .bottom, spacing: 0) {
                if caps.vision, chat.mode != .image {
                    PhotosPicker(selection: $pick, matching: .images) { [side] in Self.glyph("plus", side * 0.36).frame(width: side, height: side).contentShape(.rect) }.tint(Ink.text).accessibilityLabel("Attach a photo")
                } else { Color.clear.frame(width: 12, height: 44) }
                VStack(alignment: .leading, spacing: 8) {
                    if let data = chat.photo, let image = UIImage(data: data) {
                        Image(uiImage: image).resizable().scaledToFill().frame(width: 64, height: 64).clipShape(.rect(cornerRadius: 10)).accessibilityLabel("Attached photo")
                            .overlay(alignment: .topTrailing) {
                                Button("Remove photo", systemImage: "xmark.circle.fill") { chat.photo = nil; pick = nil }.labelStyle(.iconOnly).symbolRenderingMode(.palette).foregroundStyle(Ink.ground, Ink.text).target().offset(x: 18, y: -18)
                            }
                            .padding(.top, 8)
                    }
                    TextField(hint, text: $chat.draft, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(1...6).focused(typing).frame(minHeight: line).padding(.vertical, 10)
                        .accessibilityLabel("Message")
                }
                .contentShape(.rect).onTapGesture { typing.wrappedValue = true }
                action.padding(.leading, 6)
            }
            .padding(6).background(Ink.surface, in: .rect(cornerRadius: 27, style: .circular)).overlay { RoundedRectangle(cornerRadius: 27, style: .circular).strokeBorder(typing.wrappedValue ? Ink.soft : Ink.line, lineWidth: 2) }
            .padding(.horizontal, 12).padding(.bottom, 8)
        }
        .padding(.top, 4).background(Ink.ground)
        .onChange(of: caps) { if !caps.images, chat.mode == .image { chat.mode = .text } }
        .onChange(of: pick) {
            guard let pick else { return }
            Task {
                let data = try? await pick.loadTransferable(type: Data.self)
                chat.photo = if let data { await Pictures.photo(data) } else { nil }
                note = chat.photo == nil ? "That photo could not be read." : nil
            }
        }
    }

    private var chips: some View {
        HStack(spacing: 8) {
            if caps.tools {
                Chip(text: app.settings.autoMode ? "Auto on" : "Auto mode", lamp: app.settings.autoMode ? Ink.amber : Ink.faint, on: false) { app.settings.autoMode.toggle() }
                    .accessibilityLabel("Auto mode").accessibilityValue(app.settings.autoMode ? "On. Nothing asks first." : "Off").accessibilityAddTraits(.isToggle)
            }
            if searches { Chip(text: "Search", icon: "magnifyingglass", on: chat.mode == .search) { chat.mode = chat.mode == .search ? .text : .search } }
            if caps.images { Chip(text: "Image", icon: "photo", on: chat.mode == .image) { chat.mode = chat.mode == .image ? .text : .image } }
        }
    }

    private var hint: String { switch chat.mode { case .text: "Message Caboose"; case .search: "Ask the web"; case .image: "Describe an image" } }

    @ViewBuilder private var action: some View {
        if chat.busy {
            round("Stop", "stop.fill", Circle()) { chat.stop() }
        } else if !writes, caps.live {
            Button { typing.wrappedValue = false; goLive() } label: {
                Self.glyph("waveform", side * 0.43).foregroundStyle(Ink.onRed).padding(.top, 5).frame(width: side * 0.8, height: side * 0.91).background(Ink.red, in: Arch()).padding(.trailing, 13).frame(height: side).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityLabel("Live").accessibilityHint("Talk with Caboose")
        } else {
            round("Send", "arrow.up", Circle()) { typing.wrappedValue = false; pick = nil; chat.send() }.disabled(!chat.canSend)
        }
    }
    /// Fitted into a share of its button, so that no text size makes it outgrow it.
    private nonisolated static func glyph(_ name: String, _ size: CGFloat) -> some View { Image(systemName: name).resizable().scaledToFit().fontWeight(.bold).frame(width: size, height: size) }
    private func round(_ label: String, _ icon: String, _ shape: some Shape, _ act: @escaping () -> Void) -> some View {
        Button(action: act) { Self.glyph(icon, side * 0.36).foregroundStyle(Ink.onRed).frame(width: side, height: side).background(chat.busy || chat.canSend ? Ink.red : Ink.line, in: shape) }
            .buttonStyle(.plain).accessibilityLabel(label)
    }
}

struct PictureSheet: View {
    let store: Store, entry: Entry
    @Environment(\.dismiss) private var dismiss
    @State private var zoom = 1.0
    @GestureState private var pinch = 1.0
    var body: some View {
        NavigationStack {
            GeometryReader { g in
            ScrollView([.horizontal, .vertical]) {
                if let f = entry.file { PictureView(store: store, file: f, label: entry.text, most: 2400).frame(width: max(0, g.size.width - 32) * zoom * pinch).padding(16) }
            }
            .scrollBounceBehavior(.basedOnSize, axes: [.horizontal, .vertical]).defaultScrollAnchor(.center)
            }
            .gesture(MagnifyGesture().updating($pinch) { v, s, _ in s = v.magnification }.onEnded { zoom = min(5, max(1, zoom * $0.magnification)) })
            .onTapGesture(count: 2) { withAnimation { zoom = zoom > 1 ? 1 : 2.5 } }
            .accessibilityZoomAction { zoom = $0.direction == .zoomIn ? min(5, zoom + 1) : max(1, zoom - 1) }
            .background(Ink.ground)
            .safeAreaInset(edge: .bottom) { if !entry.text.isEmpty, entry.role == .assistant { Text(entry.text).voice(.small, Ink.soft).lineLimit(4).padding(16).frame(maxWidth: .infinity, alignment: .leading).background(Ink.ground) } }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                if let f = entry.file { ToolbarItem(placement: .primaryAction) { ShareLink(item: store.media.appending(path: f)) } }
            }
        }
    }
}

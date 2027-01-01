import PhotosUI
import SwiftData
import SwiftUI

struct ChatScreen: View {
    @Bindable var chat: ChatModel
    /// Set when the chat is the sheet of a question on a folder page, see `ExchangeSheet`.
    var sheet: SheetWays? = nil
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var aloud = ReadAloud()
    @State private var picture: Entry?
    @State private var settings = false
    @State private var settingsFocus: ConnectionsFocus? = nil
    @State private var choosing = false
    @State private var readySheet = false
    @State private var privacySheet = false
    @State private var privacyRoute: TempPrivacyRoute? = nil
    @State private var showNoticeOffer = false
    @State private var chatMenu = false
    @State private var parts = PartPicker()
    @State private var position = ScrollPosition(edge: .bottom)
    /// The thread follows the answer until the reader scrolls back.
    @State private var follows = true
    @State private var place = ThreadPlace()
    /// The end is a short pull away. There the round arrow would only stand over the buttons of the last card.
    @State private var close = false
    /// Where the thread stands when its end is seen.
    @State private var end = 0.0
    @State private var bar: CGFloat = 0
    /// The least height of the thread while a line covers its top, see `Steady`.
    @State private var held: CGFloat?
    /// Neither a finger nor an animation moves it.
    @State private var rests = true
    /// The card stands with its end, and so its buttons, above the composer: a tall one shows them and not its top.
    @State private var approvalAnchor: UUID?
    #if DEBUG
    /// Held like the approval card until a finger moves the thread (`CABOOSE_SEED_SCROLL`).
    @State private var seedSpot = Debug.seedScroll
    #endif
    @FocusState private var typing: Bool
    @Environment(\.webAuthenticationSession) private var web
    @State private var signingIn = false
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var type
    @Query(sort: \Waiting.typed) private var waiting: [Waiting]
    @State private var screenToken = UUID()
    /// False while another page lies over this one.
    @State private var onScreen = false
    /// The chat was seen since it opened. It then stays behind the lock, unseen, because its rows hold the sheets and what is half typed in them.
    @State private var wasOpen = false

    private var healthFolder: Folder? {
        _ = app.lock.revision
        return app.lock.healthFolder(for: chat.chat?.id, about: chat.about, person: chat.secret, store: app.store, links: app.links)
    }

    private var lockedHealthFolder: Folder? {
        _ = app.lock.revision
        guard app.lock.isShut else { return nil }
        return healthFolder
    }

    /// While the lock is shut it stands for the page, never for the chat: the bar, the Back button after it and VoiceOver all say it.
    private var shownTitle: String { lockedHealthFolder.map { HealthWords.lockedPageTitle($0.shown) } ?? chat.title }
    /// A chat without a message has no title of its own, unless it is locked.
    private var untitled: Bool { lockedHealthFolder == nil && (chat.empty || chat.title.isEmpty) }

    var body: some View {
        ZStack {
            let locked = lockedHealthFolder
            if locked == nil || wasOpen {
                Group {
                    if !chat.empty { thread } else if let sheet { sheetStart(sheet) } else { start }
                }
                .opacity(locked == nil ? 1 : 0).allowsHitTesting(locked == nil).accessibilityHidden(locked != nil)
            }
            if let locked { lockedChatView(locked) }
        }
            .onChange(of: lockedHealthFolder == nil, initial: true) { _, open in if open { wasOpen = true } else { chatMenu = false } }
            .grounded(over: lockedHealthFolder == nil)
            .safeAreaInset(edge: .top, spacing: 0) { if lockedHealthFolder == nil { notices } }
            .safeAreaInset(edge: .bottom, spacing: 0) { if lockedHealthFolder == nil { foot } }
            .onChange(of: type.isAccessibilitySize && !chat.queue.isEmpty && computer?.asks != nil) { _, waits in if waits { typing = false } }
            .navigationBarTitleDisplayMode(.inline).navigationTitle(shownTitle)
            .toolbar {
              if let sheet {
                ToolbarItem(placement: .principal) { Text(untitled ? "New question" : shownTitle).voice(.smallStrong).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.center).accessibilityAddTraits(.isHeader) }
                ToolbarItem(placement: .topBarTrailing) { Button("Close", action: sheet.close).tint(Ink.text).accessibilityHint("Closes this question").accessibilityIdentifier("exchange-close") }
              } else {
                ToolbarItem(placement: .principal) { Text(untitled ? "" : shownTitle).voice(.smallStrong).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.center).accessibilityAddTraits(.isHeader).accessibilityHidden(untitled) }
                // A locked chat offers its unlock and the way back, nothing else.
                if lockedHealthFolder == nil, chat.empty {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button { router.setTemporary(!chat.temporary) } label: {
                            HStack(spacing: 6) { Image(systemName: chat.temporary ? "checkmark" : "eye.slash").imageScale(.small); Text("Temporary") }.font(Face.text(15, 700)).padding(.horizontal, 4)
                        }
                        .tint(chat.temporary ? Ink.amberText : Ink.text).accessibilityLabel("Temporary chat").accessibilityAddTraits(chat.temporary ? [.isToggle, .isSelected] : .isToggle)
                    }
                } else if lockedHealthFolder == nil {
                    ToolbarItem(placement: .topBarTrailing) { Button("New chat", systemImage: "square.and.pencil") { router.new() }.tint(Ink.text) }
                }
                if lockedHealthFolder == nil, !chatMenuChoices.isEmpty {
                    ToolbarItem(placement: .topBarTrailing) { Button("Chat menu", systemImage: "ellipsis.circle") { chatMenu = true }.tint(Ink.text) }
                }
              }
            }
            .choices($chatMenu, untitled ? "Chat" : shownTitle) { chatMenuChoices }
            .sheetUnderLock(item: $picture, covered: { app.asks($0, in: chat.store) }, paper: true, when: healthFolder == nil ? .closes : .hides, content: opened)
            .sheetUnderLock(item: $chat.reading) { _ in DocumentSheet(chat: chat, removal: chat.removal) }
            .sheet(isPresented: $settings, onDismiss: { settingsFocus = nil }) { SettingsView(focus: settingsFocus) }
            .sheet(isPresented: $readySheet) { ReadySheet { readySheet = false } }
            .sheetUnderLock(isPresented: $privacySheet, onDismiss: { privacyRoute = nil }, when: .closes) { TempPrivacySheet(chat: chat, initialRoute: privacyRoute) }
            .background { Color.clear.temporaryResidueAlert(chat.residue) }
            .sheet(isPresented: $choosing) {
                NavigationStack { ModelPicker(job: .chat).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { choosing = false }.tint(Ink.text) } } }
            }
            .onAppear {
                begin()
                onScreen = true
                if healthFolder != nil { app.lock.screenShowed(screenToken) }
            }
            .onChange(of: phase) { _, now in
                if now == .active, healthFolder != nil { app.lock.screenShowed(onScreen ? screenToken : nil) }
                if now == .active, app.noticeOffer {
                app.noticeOffer = false
                Task {
                    guard await Bell.needsAsk() else { return }
                    let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
                    let answerId = chat.entries.last(where: { $0.role == .assistant })?.id
                    let ctx = SuggestionContext(
                        suggestionsEnabled: app.settings.suggestionsOn, relevant: true, alreadySetUp: false, canWork: true,
                        isNewestAnswer: true, hasCompletedFirstAnswer: true, temporary: chat.temporary, surface: .chat,
                        answering: chat.busy, approvalWaiting: chat.approval != nil,
                        composerTextNotEmpty: !chat.draft.isEmpty, composerFocused: typing,
                        chatId: chat.chat?.id.uuidString ?? "", messageId: answerId?.uuidString ?? ""
                    )
                    let d = SuggestionRules.evaluate(ledger: app.settings.suggestionLedger, kind: .notices, context: ctx, nowMs: nowMs)
                    if d.shown { if d.countsAsNewOffer { chat.recordSuggestionShown(.notices, entryId: answerId) }; showNoticeOffer = true }
                }
            } }
            .onDisappear { aloud.stop(); onScreen = false; if healthFolder != nil { app.lock.screenLeft(screenToken) } }
            .onChange(of: settings) { if settings { chat.watchSettings() } }
            .onChange(of: choosing) { if choosing { chat.watchSettings(["models"]) } }
            .onChange(of: chat.busy) { if chat.busy { aloud.stop() } }
            // One thing plays at a time.
            .onChange(of: app.audio.player.playing) { if app.audio.player.playing { aloud.stop() } }
            .onChange(of: app.settings.readAnswers) { if !app.settings.readAnswers { aloud.stop() } }
            .modifier(WaitingRunner(chat: chat))
            .modifier(LooksUpSaved())
            .onChange(of: app.link, initial: true) { _, link in if link != .down { chat.clearRetry() } }
            .onChange(of: app.network, initial: true) { _, _ in chat.clearRetry() }
            .onChange(of: app.settings.of(.chat).id, initial: true) { _, _ in chat.clearRetry() }
            .onChange(of: phase) { _, now in if now == .active { chat.expireRetry() } }
            .onChange(of: chat.openForm, initial: true) { _, id in
                guard let id else { return }
                chat.openForm = nil
                router.path.append(.form(FormPlace(chat: chat, entryId: id)))
            }
            .onChange(of: chat.files.reading == nil) {
                guard chat.files.reading == nil, let said = chat.files.problem ?? chat.files.all.last.map({ "\($0.name), \($0.seen(app.caps.vision).text.status)" }) else { return }
                AccessibilityNotification.Announcement(said).post()
            }
            .onChange(of: chat.finished) {
                // Nothing of an answer that ends behind the lock is spoken, by the app or by the screen reader.
                guard lockedHealthFolder == nil else { return }
                // What was made to be heard plays already.
                if app.settings.readAnswers, app.caps.aloud, router.live == nil, phase == .active, !app.audio.player.playing, let e = chat.answer { aloud.toggle(e, chat); return }
                if let hint = chat.hint { AccessibilityNotification.Announcement(hint).post() }
                else if let said = chat.entries.last(where: { $0.role == .assistant }) { AccessibilityNotification.Announcement("Caboose: \(chat.displayText(for: said).prefix(600))").post() }
            }
            .environment(\.underLock, healthFolder != nil)
    }

    /// The end of the thread is out of sight, and there is a way to it.
    private var awayFromEnd: Bool { !follows && !close && !chat.empty && approvalAnchor == nil }
    /// The box has its row of switches on top, see `Composer.row`.
    @State private var row = false
    /// What lies over the end of the thread: the box with its lines, and over them what comes and goes.
    private var foot: some View {
        VStack(spacing: 0) {
            if let computer, let by = computer.asks, roomToAsk { ComputerAsks(computer: computer, by: by) }
            Composer(chat: chat, typing: $typing, atEnd: !awayFromEnd, toEnd: awayFromEnd ? { follow(); withAnimation { toEnd() } } : nil, row: $row, onConnections: { chat.watchSettings(); settingsFocus = .connections; settings = true }) { router.startLive(in: chat, origin: .chat) }
        }
        .boxGround(row: row)
        .overlay(alignment: .top) {
            VStack(alignment: .trailing, spacing: 8) {
                PrivateSaid(); AboutSaid(back: $chat.aboutBack)
            }
            // An overlay gets the height of the box, which cuts a line in large text.
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .trailing).alignmentGuide(.top) { $0[.bottom] }
        }
    }

    private func lockedChatView(_ f: Folder) -> some View {
        VStack(spacing: 16) {
            Image(systemName: "lock.fill")
                .font(.largeTitle)
                .foregroundStyle(Ink.soft)
                .accessibilityHidden(true)
            Text(f.shown == PrivateNotes.name ? PrivateNotes.lockedChat : HealthWords.lockedChatHint)
                .voice(.body)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            Button(HealthWords.unlock) {
                Task { _ = await app.lock.unlock(reason: f.shown == PrivateNotes.name ? PrivateNotes.reason : HealthWords.lockReason) }
            }
            .buttonStyle(MainButton())
            .frame(maxWidth: .infinity)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func opened(_ e: Entry) -> PictureSheet {
        let can = app.caps.images && !chat.busy && e.kind == .picture && PictureSource(e) != nil
        let fill: (() -> Void)? = e.role == .user && e.file != nil ? { [chat] in
            if let f = e.file, let data = chat.store.data(f) { chat.fillForm([data]) }
        } : nil
        return PictureSheet(store: chat.store, entry: e, removal: chat.removal, change: can ? { chat.change(e) } : nil, fillForm: fill, marks: healthFolder == nil, residue: chat.residue)
    }
    /// What holds until it is turned off, in the menu of the chat.
    private var chatMenuChoices: [Choice] {
        var all: [Choice] = []
        if app.caps.tools { all.append(Choice(label: "Auto mode", detail: "Runs every tool without asking", icon: "checkmark.circle", on: app.settings.autoMode) { app.settings.autoMode.toggle() }) }
        if app.caps.aloud { all.append(Choice(label: "Read answers aloud", detail: "Speaks each new answer", icon: "speaker.wave.2", on: app.settings.readAnswers) { app.settings.readAnswers.toggle() }) }
        return all
    }

    /// A new question on a folder page, before its first message.
    private func sheetStart(_ s: SheetWays) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let f = s.folded { f }
                Text("Ask about \(s.folder).").voice(.body, Ink.soft).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 20).padding(.vertical, 24)
        }
            .scrollDismissesKeyboard(.interactively)
    }

    /// What was asked for outside the app.
    private func begin() {
        if chat.startsLive { chat.startsLive = false; router.startLive(in: chat, origin: chat.liveOrigin) }
        if chat.startsTyping { chat.startsTyping = false; typing = true }
    }

    /// Another saved chat with messages that wait, and how many. They go out only while that one is open.
    private var elsewhere: (Chat, Int)? {
        let there = waiting.filter { $0.chat != nil && $0.chat != chat.chat && $0.chat != router.deleted }
        return there.first?.chat.map { ($0, there.count) }
    }

    // MARK: Over the thread

    @ViewBuilder private var notices: some View {
        VStack(spacing: 0) {
            // A question asked from a folder page goes on after Close, see docs/design/folder-work.md. Said once, under Close.
            if sheet != nil, chat.busy, chat.approval == nil {
                Text(Exchanges.keepsGoing).voice(.small, Ink.soft).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 6).background(Ink.ground)
            }
            if chat.temporary {
                TempPrivacyHeaderBar(statusLine: chat.tempStatusLine) {
                    privacyRoute = nil
                    privacySheet = true
                }
            }
            if showNoticeOffer, !chat.temporary {
                let answerId = chat.entries.last(where: { $0.role == .assistant })?.id
                SuggestionCardView(line: NoticeTiming.reason, button: "Tell me", onAccept: {
                    chat.acceptSuggestion(.notices, entryId: answerId)
                    showNoticeOffer = false; app.noticeOffer = false
                    Task { await Bell.ask() }
                }, onDecline: {
                    chat.declineSuggestion(.notices, entryId: answerId)
                    showNoticeOffer = false; app.noticeOffer = false
                })
                .padding(.horizontal, 16).padding(.vertical, 6).background(Ink.raised)
            }
            if app.settings.connectedLine, app.link == .ok, !chat.temporary, !chat.entries.contains(where: { $0.role == .assistant }) {
                // In large text the words need the whole line.
                let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 10))
                l {
                    HStack(alignment: .firstTextBaseline, spacing: 10) { Lamp(color: Ink.green).firstLine(of: .small); Text("Connected to \(app.serverLineName).").voice(.small).frame(maxWidth: .infinity, alignment: .leading) }
                    Button("What works") { readySheet = true }.buttonStyle(WordButton(color: Ink.text))
                }
                .padding(.horizontal, 16).padding(.vertical, 2).background(Ink.raised)
            }
            if let c = chat.chat, !chat.temporary, app.mem.active, app.mem.sync.offline(c) { notice(Ink.amber, "Mem did not answer when this chat began. It uses About me.") }
            if let computer { ComputerLines(computer: computer, chat: chat) }
            if app.link == .refused { notice(Ink.red, app.keyTrouble, settings: true) }
            else if app.link == .down { if computer?.asks == nil { away } }
            else if let gone = app.chatModelGone { let none = app.model(.chat).isEmpty; notice(Ink.amber, gone, settings: !none, choose: none) }
            else if let c = elsewhere { notice(Ink.amber, c.1 == 1 ? "1 message waits in another chat." : "\(c.1) messages wait in another chat.", open: c.0) }
            else if app.showsTight { room }
            else if let c = app.connections.ended, app.caps.tools { ended(c) }
            else if app.kagi.lost, app.settings.search == .kagi, KagiAuth.signInEnabled, app.caps.tools { kagiEnded }
            // Without it a line that scrolls away looks cut.
            if !chat.empty { Rule() }
        }
    }
    private var computer: ComputerChat? { ComputerChat(app) }
    /// In large text the keyboard leaves no room for the card, so it comes when there is a question to send, and the keyboard goes for it.
    private var roomToAsk: Bool { !typing || !type.isAccessibilitySize || !chat.queue.isEmpty }
    /// The card below says as much, and needs the room.
    @ViewBuilder private var away: some View {
        let r = chat.retry.shown(server: app.settings.of(.chat).id, link: app.link, now: chat.retryNow())
        let still = r.stillShowing(network: app.network), trying = r.stage == .trying
        if let by = app.spare?.uses {
            let words = still ? ChatRetry.stillWords : app.network ? Spare.helps(by.name) : ChatRetry.noInternet
            notice(Ink.amber, words, retry: !trying, trying: trying, reserve: ChatRetry.stillWords, onRetry: { chat.retryServer() })
        } else if spareAsk == nil {
            let words = still ? ChatRetry.stillWords : awayWords
            notice(app.list?.program == nil && computer == nil ? Ink.red : Ink.amber, words, retry: !trying, trying: trying, reserve: ChatRetry.stillWords, onRetry: { chat.retryServer() })
        }
    }
    private var awayWords: String { app.chatAway(app.settings.of(.chat)) }
    private var spareAsk: SpareCard? {
        guard !chat.queue.isEmpty, !chat.busy, case .ask(let who, let pays) = app.spare else { return nil }
        return SpareCard(who: who, pays: pays) { app.answer(who, $0) }
    }
    private func notice(_ lamp: Color, _ text: String, settings: Bool = false, choose: Bool = false, retry: Bool = false, trying: Bool = false, open: Chat? = nil, reserve: String? = nil, onRetry: (() -> Void)? = nil) -> some View {
        // In large text the words need the whole line.
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 10))
        return l {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Lamp(color: lamp).firstLine(of: .small)
                // The longest state holds the height, so the line does not jump as it changes.
                ZStack(alignment: .topLeading) {
                    if let reserve { Text(reserve).voice(.small).hidden().accessibilityHidden(true).frame(maxWidth: .infinity, alignment: .leading) }
                    Text(text).voice(.small).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(text)
            }
            if settings { Button("Settings") { self.settings = true }.buttonStyle(WordButton()) }
            if choose { Button("Choose") { choosing = true }.buttonStyle(WordButton()) }
            if let open { Button("Open") { router.open(open) }.buttonStyle(WordButton()) }
            if trying {
                HStack(spacing: 6) { ProgressView().controlSize(.small).tint(Ink.redText); Text("Trying...").voice(.smallStrong, Ink.redText) }
                    .frame(minHeight: 44).accessibilityElement(children: .combine).accessibilityLabel("Trying...")
            } else if retry {
                Button("Try again") { if let onRetry { onRetry() } else { Task { await app.refresh() } } }.buttonStyle(WordButton())
            }
        }
        .padding(.horizontal, 16).padding(.vertical, settings || choose || retry || trying || open != nil ? 2 : 10).background(Ink.raised)
    }

    private var room: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Lamp(color: Ink.amber).firstLine(of: .small)
            VStack(alignment: .leading, spacing: 0) {
                Text(HomeWords.tight).voice(.small).padding(.top, 10)
                Button("What to do") { app.closeTight(); settingsFocus = .server; settings = true }.buttonStyle(WordButton())
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Button("Close", systemImage: "xmark") { app.closeTight() }.labelStyle(.iconOnly).foregroundStyle(Ink.soft).target().accessibilityLabel("Close the line about long chats")
        }
        .padding(.leading, 16).padding(.trailing, 4).background(Ink.raised)
    }

    private var kagiEnded: some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Lamp(color: Ink.amber, pulse: signingIn).firstLine(of: .small).padding(.trailing, 6)
            VStack(alignment: .leading, spacing: 0) {
                Text("Kagi signed out. Sign in again.").voice(.small).padding(.top, 10)
                Button("Sign in again") {
                    signingIn = true
                    Task { await app.kagi.begin(browser: web.signIn); signingIn = false }
                }
                .buttonStyle(WordButton()).disabled(signingIn)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Button("Close", systemImage: "xmark") { app.kagi.dismissLost() }.labelStyle(.iconOnly).foregroundStyle(Ink.soft).target().accessibilityLabel("Close the line about Kagi")
        }
        .padding(.leading, 16).padding(.trailing, 4).background(Ink.raised)
    }

    /// One server at a time, so that the chat is not covered with lines.
    private func ended(_ c: Connection) -> some View {
        let detail = app.connections.signIns.status(c.id).detail
        return HStack(alignment: .firstTextBaseline, spacing: 4) {
            Lamp(color: Ink.amber, pulse: signingIn).firstLine(of: .small).padding(.trailing, 6)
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
                if !type.isAccessibilitySize { ArchMark(width: 54) }
                if chat.temporary {
                    Display(TempPrivacyCopy.emptyHeadline, type.isAccessibilitySize ? 32 : 40)
                    TempChatEmptyCard(
                        card: chat.networkPrivacyCard,
                        localOnly: chat.effectiveTempPrivacy.localOnly,
                        openSearchProvider: {
                            privacyRoute = .searchProvider
                            privacySheet = true
                        },
                        openPrivacy: {
                            privacyRoute = nil
                            privacySheet = true
                        }
                    )
                } else {
                    Display("What are we working on?", 44)
                }
                if !typing, !chat.temporary, app.settings.mem.active { MemCardView() }
                let board = router.actionsBoard()
                if !typing, !chat.temporary, board.count > 0 {
                    Button {
                        chat.watchSettings(["runs"]); router.path = [.timetable]
                    } label: {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Lamp(color: board.overdueCount > 0 ? Ink.red : Ink.amber).firstLine(of: .smallStrong)
                            Text(ActionRules.turnLine(count: board.count, overdue: board.overdueCount))
                                .voice(.smallStrong, Ink.text)
                        }
                    }
                    .buttonStyle(OutlineButton())
                }
                // With the keyboard up there is room for one or the other.
                if !typing { Wrap { ForEach(type.isAccessibilitySize ? Array(ideas.prefix(2)) : ideas, id: \.self) { idea in Chip(text: idea, on: false) { chat.submit(idea, mode: idea.hasPrefix("Draw") ? .image : .text) } } } }
            }
            .padding(.horizontal, 20).padding(.vertical, 24).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize).scrollDismissesKeyboard(.interactively).defaultScrollAnchor(.center, for: .alignment)
    }
    /// What a held chip sends, with the chip as the part, see docs/design/tap-to-copy.md.
    static let searchFor = "Search the web for this"
    /// Only a search that is there is offered on a held chip.
    private var searches: Bool {
        let cal = app.calendarOffer
        return Tools.offered(app.caps, app.settings.level, temporary: chat.temporary, calendar: cal.read, calendarWrite: cal.write, contacts: app.contactsOffer, privacy: chat.temporary ? chat.effectiveTempPrivacy : nil, localModelAvailable: app.onDeviceModelAvailable()).contains { $0.name == Need.search.tool }
    }
    private var ideas: [String] {
        let cal = app.calendarOffer
        let tools = Tools.offered(app.caps, app.settings.level, temporary: chat.temporary, calendar: cal.read, calendarWrite: cal.write, contacts: app.contactsOffer, privacy: chat.temporary ? chat.effectiveTempPrivacy : nil, localModelAvailable: app.onDeviceModelAvailable()).map(\.name)
        return Starters.list(Starters.State(
            listLoaded: app.list != nil || app.unlisted,
            fromBackup: app.settings.fromBackup,
            temporary: chat.temporary,
            webSearch: tools.contains("web_search"),
            reminders: tools.contains("reminder_add"),
            calendar: tools.contains(CalendarRead.name),
            images: app.caps.images
        ))
    }

    // MARK: Thread

    private var thread: some View {
        ScrollViewReader { reader in
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    // A lazy stack only guesses how high its rows are. At its end the thread could then stop below all of them and look empty, so
                    // the last rows are always laid out.
                    let older = chat.entries.dropLast(Self.ready)
                    if !older.isEmpty { LazyVStack(alignment: .leading, spacing: 20) { rows(older) } }
                    if !chat.entries.isEmpty { VStack(alignment: .leading, spacing: 20) { rows(chat.entries.suffix(Self.ready)) } }
                    // A lazy stack keeps a row that is gone until the next touch, and its lamp would go on blinking unseen.
                    if chat.busy { running.environment(\.partUse, nil) }
                    if let line = chat.scanning { working(line) }
                    ForEach(chat.queue) { WaitingRow(w: $0, chat: chat) }
                    if let spareAsk { spareAsk }
                    if sheet != nil, let at = chat.chat?.closed, !chat.busy, chat.queue.isEmpty { ClosedLine(at: at) }
                }
                // Leaves room for the floating way to the end only while it stands over the thread.
                .padding(.horizontal, 16).padding(.top, 16).padding(.bottom, awayFromEnd ? 56 : 16)
                .frame(minHeight: held, alignment: .top)
            }
            .scrollPosition($position)
            .environment(\.threadPlace, place)
            .onAppear { place.stay = { follows = false } }
            .picksParts("Ask about this", parts, search: searches ? { [chat] w in
                if chat.busy { chat.ask(about: w); chat.mode = .search; chat.draft = Self.searchFor } else { chat.submit(Self.searchFor, part: Quote.clip(w), mode: .search) }
            } : nil) { chat.ask(about: $0) }
            // The position knows no rows. It would hold on to one when those above it grow, and lose the margin and the end.
            .defaultScrollAnchor(.bottom, for: .initialOffset)
            .scrollDismissesKeyboard(.interactively)
            // A chat that a finger left near its end is followed again.
            .onScrollPhaseChange { _, now, seen in
                rests = now == .idle
                if !rests { chat.place = nil }
                #if DEBUG
                if now == .interacting { seedSpot = nil }
                #endif
                if now == .interacting { approvalAnchor = nil; follows = false } else if rests, chat.place == nil, approvalAnchor == nil, end - seen.geometry.contentOffset.y < 60 { follows = true }
            }
            // Also when only the place changes, because iOS moves the thread once more after the keyboard has gone.
            .onScrollGeometryChange(for: [CGFloat].self) { [Self.end($0), $0.contentOffset.y, $0.contentInsets.top, $0.contentInsets.bottom, $0.visibleRect.width, $0.visibleRect.height] } action: { old, now in
                let near = now[0] - now[1] < (type.isAccessibilitySize ? 260 : 150)
                if near != close { close = near }
                end = now[0]; bar = now[2]
                #if DEBUG
                if let s = seedSpot {
                    follows = false
                    Task { if seedSpot != nil { atOnce { toSeed(s, reader) } } }
                    return
                }
                #endif
                if chat.place == nil, approvalAnchor == nil, let y = Steady.keeps(old, now) {
                    held = now[2] > old[2] ? Steady.height(y, now) : nil
                    Task { atOnce { position.scrollTo(point: CGPoint(x: 0, y: y + bar)) } }
                    return
                }
                if held != nil, old[3] != now[3] || old[4] != now[4] { held = nil }
                // The thread goes to its first place by itself, also after a jump that came too soon, so it is sent to this one until it scrolls.
                if let a = approvalAnchor { follows = false; Task { if approvalAnchor == a { atOnce { pin(a, reader) } } } }
                else if let p = chat.place {
                    if p == chat.entries.last(where: { !$0.beside })?.id {
                        follows = true
                        Task { if chat.place == p { chat.place = nil; atOnce(toEnd) } }
                    } else {
                        follows = now[0] - now[1] < 60
                        Task { if chat.place == p { go(to: p, reader) } }
                    }
                }
                else if follows, rests || now[0] != old[0] { atOnce(toEnd) }
                // A card that got shorter can bring the end to where the reader is.
                else if rests, now[0] - now[1] < 60 { follows = true }
            }
            .onChange(of: chat.busy) { if chat.busy, chat.approval == nil { follow(); atOnce(toEnd) } }
            // A tap on the field is a touch of the thread too, so its place is held again from here.
            .onChange(of: chat.approval?.secret?.typing) {
                if let id = chat.approval?.id, chat.approval?.secret != nil { approvalAnchor = id; Task { if approvalAnchor == id { atOnce { pin(id, reader) } } } }
            }
            .onChange(of: chat.approval?.id, initial: true) {
                if let id = chat.approval?.id {
                    approvalAnchor = id
                    follows = false
                    chat.place = nil
                    Task { if approvalAnchor == id { atOnce { pin(id, reader) } } }
                } else {
                    approvalAnchor = nil
                    if chat.busy { follow(); atOnce(toEnd) }
                }
            }
        }
    }

    /// Lines that come over the thread after it was drawn, such as that the server does not answer, cover its top and move nothing, so that no
    /// button goes away under a finger. A pull shows what they cover. The numbers are the end and the place of the thread, the bars above and
    /// below it, and its width and height.
    enum Steady {
        /// The place to stay at, when a line came, changed or went. iOS tells it in two steps: first the height without the line, then the bar with it.
        static func keeps(_ old: [CGFloat], _ now: [CGFloat]) -> CGFloat? {
            guard old[5] > 0, now[2] != old[2], old[3] == now[3], old[4] == now[4] else { return nil }
            let line = now[2] - old[2], grew = now[5] - old[5]
            return abs(grew) < 1 || abs(grew - line) < 1 || abs(grew + line) < 1 ? max(old[1], -now[2]) : nil
        }
        /// How high a short thread has to be to stay there.
        static func height(_ y: CGFloat, _ now: [CGFloat]) -> CGFloat { max(0, now[5] - now[3] + y) }
    }
    /// Where the thread stops. The visible height holds the bars, which the size of the container leaves out on iOS 27.
    private static func end(_ g: ScrollGeometry) -> CGFloat { max(-g.contentInsets.top, g.contentSize.height + g.contentInsets.bottom - g.visibleRect.height) }
    private static let ready = 10
    private func rows(_ some: ArraySlice<Entry>) -> some View {
        // The others of one request stand in the row of the first.
        ForEach(some.filter { chat.takes($0).first === $0 }) { e in
            VStack(alignment: .leading, spacing: 20) {
                if e.id == chat.resumes { SummedUp() }
                if e.id == sheet?.newAt { NewLine() }
                EntryView(entry: e, chat: chat, aloud: aloud, newest: chat.takes(e).last?.id == chat.entries.last { !$0.beside }?.id, composerFocused: typing) { e in app.unlocked(app.asks(e, in: chat.store)) { picture = e } }
            }
        }
    }

    private func go(to place: UUID, _ reader: ScrollViewProxy) {
        let e = chat.entries.first { $0.id == place }
        let parts = e?.steps.contains { !($0.parts ?? []).isEmpty } == true
        reader.scrollTo(e.flatMap { chat.takes($0).first?.id } ?? place, anchor: [.bill, .folder, .letter, .form].contains(e?.kind) || parts ? .top : .center)
    }
    private func follow() { chat.place = nil; follows = true }
    #if DEBUG
    private func toSeed(_ s: (id: String, anchor: UnitPoint), _ reader: ScrollViewProxy) {
        if s.id == "top" { position.scrollTo(edge: .top) } else if s.id == "end" { toEnd() } else { reader.scrollTo(s.id, anchor: s.anchor) }
    }
    #endif
    /// To a place and not to the edge, which also moves the thread sideways when rows above have grown. iOS puts the place below the top bar.
    private func toEnd() { position.scrollTo(point: CGPoint(x: 0, y: end + bar)) }
    /// Without an animation, so it does not cut into the one of the keyboard.
    private func atOnce(_ move: () -> Void) {
        var t = Transaction()
        t.disablesAnimations = true
        withTransaction(t, move)
    }

    /// Holds the end of the card of approval `id` in view. With large text and the keyboard it does not fit, so then the field that is typed into.
    /// A card that takes a password opens at its top, so that the website it names is in sight. While the person types, the end of the card stays in
    /// view, so that the field and its button are above the message field; only at the sizes for accessibility, where the card does not fit, the field.
    private func pin(_ id: UUID, _ reader: ScrollViewProxy) {
        if let s = chat.approval?.secret {
            if !s.typing { reader.scrollTo(id, anchor: .top) }
            else if type.isAccessibilitySize { reader.scrollTo(ObjectIdentifier(s), anchor: .bottom) }
            else { reader.scrollTo(id, anchor: .bottom) }
        } else { reader.scrollTo(id, anchor: .bottom) }
    }

    private var running: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let by = chat.asking, chat.entries.last?.another != by || chat.entries.last?.place != chat.askingAt?.id { AnotherAnswer(model: chat.who(by, chat.askingAt)) }
            if !(chat.looked + chat.steps).isEmpty { TrackView(steps: chat.looked + chat.steps, live: true, folders: chat.temporary ? [] : app.store.folders, temporary: chat.temporary, privateBrowser: app.settings.privateBrowser) }
            let quiet = JobTold.quiet(chat.steps, live: true)
            let now = EventResults.of(chat.steps.enumerated().compactMap { i, s in EventResults.row(s, "now#\(i)", .now).map(EventResults.Item.act) }), told = Set(now.flatMap(\.rows).map(\.id))
            ForEach(now.filter { !$0.events.isEmpty }) { g in EventResultView(group: g, desk: chat.events, auto: chat.steps.contains { $0.decision == .auto && $0.tool.hasPrefix("calendar_") }, live: true).padding(.vertical, 4) }
            ForEach(chat.steps.enumerated().filter { !told.contains("now#\($0.offset)") }.map(\.element).filter { $0.receipted && $0.corrected == nil && !quiet.contains($0.id) && ![.running, .waiting, .unsure].contains($0.state) }) { s in ReceiptView(step: s, change: { await chat.takeBackChange($0) }) }
            if !chat.streaming.isEmpty {
                streamingText
            }
            if let w = WeatherTool.card(chat.steps) { WeatherCardView(card: w).padding(.vertical, 4) }
            ForEach(chat.cards, id: \.self) { CardView(kept: $0) }
            ForEach(chat.papers, id: \.key) { d in DocumentCard(name: d.name, line: d.line, busy: d.busy) { chat.reading = .init(doc: d.doc, key: d.key) } }
            if let task = chat.browserTask, task.everUsed { BrowserCard(task: task) }
            BrowserOthersLine(own: chat.browserTask)
            if let a = chat.approval, a.work == nil { ApprovalCard(approval: a) { chat.resolve($0) }.id(a.id) }
            if let drawing = chat.drawing {
                working(drawing)
                if let note = chat.drawNote { Text(note).voice(.small, Ink.soft) }
            } else if chat.streaming.isEmpty && chat.steps.isEmpty && chat.browserTask?.everUsed != true { working(chat.waitsFor ?? "Working") }
            // Stop stays where it is, and this asks once more.
            if chat.quiet {
                ViewThatFits { HStack(spacing: 12) { quietLine }; VStack(alignment: .leading, spacing: 4) { quietLine } }
            }
        }
    }
    @ViewBuilder private var streamingText: some View {
        let explainRef = ExplainChats.of(chat.chat?.id, app.links)
        let hasFirstExplain = HealthHub.firstExplainAssistantIndex(entries: chat.entries.map {
            (role: $0.role == .assistant ? "assistant" : "user", isText: $0.kind == .text, hasText: !$0.text.isEmpty)
        }) != nil
        if let explainRef, !hasFirstExplain {
            let targetFolder = explainRef.leads ? app.store.folder(explainRef.folder) : nil
            let meta = HealthHub.explainPaperMeta(ref: explainRef, mails: targetFolder?.mails ?? [], entries: targetFolder?.entries ?? [])
            ExplainReportCard(
                text: CalendarText.shown(chat.displayStreaming),
                ref: explainRef,
                paperMeta: meta,
                region: HealthRegion.current,
                streaming: true
            )
        } else {
            MarkdownView(text: CalendarText.shown(chat.displayStreaming), written: true, ended: chat.streaming == chat.atStep)
        }
    }
    @ViewBuilder private var quietLine: some View {
        Text(Silence.line).voice(.small, Ink.soft)
        Button("Try again") { chat.tryAgain() }.buttonStyle(WordButton())
    }
    private func working(_ word: String) -> some View { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true).firstLine(of: .small); Text(word).voice(.small, Ink.faint) }.frame(minHeight: 44) }
}

extension ChatModel.Mode {
    var name: String { switch self { case .text: "Text"; case .search: "Search the web"; case .image: "Make a picture"; case .research: "Research a question" } }
    var icon: String { switch self { case .text: "text.bubble"; case .search: "magnifyingglass"; case .image: "photo"; case .research: Tools.named(Research.name)?.icon ?? "" } }
}

/// The text box with its one round button, and over it what was turned on for the next messages.
private struct Composer: View {
    static let noTools = "This model can't use tools here, so mail, folders and the phone are off. Pick another model in Settings."
    @Bindable var chat: ChatModel
    var typing: FocusState<Bool>.Binding
    /// The end of the chat is in sight.
    let atEnd: Bool
    /// Goes there, nil while there is nothing below.
    let toEnd: (() -> Void)?
    /// There is a row of switches on the box, or the way to the end.
    @Binding var row: Bool
    var onConnections: (() -> Void)? = nil
    let goLive: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var picks: [PhotosPickerItem] = []
    @State private var note: String?
    @State private var adds = false
    @State private var picking = false
    @State private var opening = false
    @State private var shooting = false
    @State private var cameraOff = false
    @State private var scans = false
    @State private var scanning = false
    @State private var pickingPages = false
    @State private var openingPaper = false
    @State private var pages: [PhotosPickerItem] = []
    @State private var forms = false
    @State private var scanningForm = false
    @State private var pickingFormPages = false
    @State private var openingFormPdf = false
    @State private var formPages: [PhotosPickerItem] = []
    @State private var pendingRedaction: PendingRedaction?
    @State private var checkingRedaction = false
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .body) private var line = 24
    @ScaledMetric(relativeTo: .body) private var scaled = 44
    /// The buttons grow with the text, up to where they would take the line from it.
    private var side: CGFloat { min(60, max(44, scaled)) }

    private var caps: Caps { app.caps }
    private var thumb: CGFloat { type.isAccessibilitySize ? 80 : 64 }
    private func has(_ tool: String) -> Bool {
        let cal = app.calendarOffer
        return Tools.offered(caps, app.settings.level, temporary: chat.temporary, calendar: cal.read, calendarWrite: cal.write, contacts: app.contactsOffer, privacy: chat.temporary ? chat.effectiveTempPrivacy : nil, localModelAvailable: app.onDeviceModelAvailable()).contains { $0.name == tool }
    }
    /// What is made from the words in the box alone.
    private var alone: Bool { chat.mode == .image || chat.mode == .research }
    private var writes: Bool { !chat.draft.isEmpty || !chat.photos.isEmpty || !chat.files.isEmpty || chat.files.reading != nil }

    /// A button took the shared link, so it no longer waits in the box.
    private func taken(_ link: String) { chat.sharedLink = nil; if chat.draft.trimmingCharacters(in: .whitespacesAndNewlines) == link { chat.draft = "" } }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            // At the largest text the keyboard leaves room for the pictures and the words only. The names say what is made.
            if rowed {
                HStack(alignment: .center, spacing: 8) {
                    Wrap { if lit { chips } }.frame(maxWidth: .infinity, alignment: .leading)
                    // Floating over the page, it hid words and buttons.
                    if let toEnd {
                        Button("Go to the end", systemImage: "arrow.down", action: toEnd).labelStyle(.iconOnly).font(.system(size: 17, weight: .semibold)).foregroundStyle(Ink.text)
                            .frame(width: 44, height: 44).background(Ink.surface, in: .circle).overlay { Circle().strokeBorder(Ink.edge, lineWidth: 2) }
                    }
                }
                .padding(.horizontal, 14).padding(.top, 6)
            }
            if app.onPlan, !lit, atEnd { PlanLine().padding(.vertical, type.isAccessibilitySize ? 10 : 0).card().padding(.horizontal, 12) }
            if !chat.temporary, let link = chat.sharedLink {
                SharedLinkRow(
                    link: link,
                    canCheck: caps.tools,
                    onWatchPage: {
                        taken(link)
                        let parsed = WatchUiRules.parseAddInput(link)
                        let title = parsed?.title ?? WatchLinks.hostLabel(link)
                        let res = app.watching.createWatch(
                            title: title,
                            goal: "",
                            url: StandingWatchRules.cleanUrl(Web.whole(link)),
                            query: "",
                            includeExternalNews: false,
                            isEntity: false,
                            origin: .shareChip,
                            autoMode: false,
                            toolAlways: false,
                            temporaryChat: chat.temporary,
                            capsAllowsWeb: caps.tools,
                            modelsLoaded: app.list != nil,
                            existingFolderTracker: app.watching.existingTracker(for: title, url: link),
                            chatId: chat.chat?.id,
                            folderId: chat.about
                        )
                        if case .created(let id, _) = res {
                            app.watching.begun = id
                            Task { await app.watching.establishBaseline(id) }
                            router.path.append(.standingWatch(id))
                        } else if case .blocked(let plan) = res {
                            switch plan {
                            case .linkExistingTracker(_, let msg): chat.hint = msg
                            case .blockedByCapability(let msg): chat.hint = msg
                            case .capReached(let limit): chat.hint = "You already have \(limit) active watches. Pause or stop one first."
                            case .tempChatProse(let msg): chat.hint = msg
                            case .ready: break
                            }
                        }
                    },
                    onWatchPrice: { taken(link); app.shop.beginWatch(link, in: router) },
                    onCheckListing: {
                        taken(link)
                        chat.submit("Check this listing: \(link)")
                    }
                )
            }
            VStack(alignment: .leading, spacing: 0) {
                Group {
                    if chat.mode == .image { PictureStart(chat: chat, typing: typing.wrappedValue) }
                    // Only a fact counts: the model takes no tools, and twice it failed to write a call in words.
                    if !caps.tools { Text(Self.noTools).voice(.small, Ink.soft) }
                    if let note = note ?? chat.files.problem ?? chat.hint { Text(note).voice(.small, Ink.redText) }
                    if cameraOff { CameraOff() }
                }
                .padding(.horizontal, 12).padding(.top, 6)
                FolderStrip(chat: chat)
                if !alone { PartRow(part: $chat.part) }
                if isPaper {
                    Pair {
                        Button("Read it as a bill or letter") { typing.wrappedValue = false; note = nil; chat.readDraft() }.buttonStyle(OutlineButton())
                        Button(FormWords.readDraftButton) { typing.wrappedValue = false; note = nil; chat.fillFormDraft() }.buttonStyle(OutlineButton())
                    }
                    .padding(6)
                }
                FileDraftsRow(files: chat.files, showRedact: chat.isEphemeral)
                if chat.isEphemeral && chat.files.own.isEmpty && !chat.photos.isEmpty && !PictureRoles.shows(chat) {
                    Text(TempPrivacyCopy.attachmentRedactOffNote)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 12)
                        .padding(.bottom, 4)
                }
                HStack(alignment: .bottom, spacing: 0) {
                    if !additions.isEmpty {
                        plus
                    } else { Color.clear.frame(width: 12, height: 44) }
                    VStack(alignment: .leading, spacing: 8) {
                        if !chat.photos.isEmpty, !PictureRoles.shows(chat) { Wrap { ForEach(Array(chat.photos.enumerated()), id: \.offset) { at, data in
                            Image(uiImage: UIImage(data: data) ?? UIImage()).resizable().scaledToFill().frame(width: thumb, height: thumb).clipShape(.rect(cornerRadius: 10)).accessibilityLabel("Attached photo")
                                .overlay(alignment: .topTrailing) {
                                    Button("Remove photo", systemImage: "xmark.circle.fill") { chat.drop(photo: at) }.labelStyle(.iconOnly).symbolRenderingMode(.palette).foregroundStyle(Ink.ground, Ink.text).target().offset(x: 18, y: -18)
                                        // Larger, it would cover the photo.
                                        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                                }
                                .padding(.top, 8)
                        } } }
                        TextField(hint, text: $chat.draft, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(1...(type.isAccessibilitySize ? 3 : 6)).focused(typing).frame(minHeight: line).padding(.vertical, 10)
                            .accessibilityLabel("Message").onChange(of: chat.draft) { before, _ in chat.typed(before) }
                    }
                    .contentShape(.rect).onTapGesture { typing.wrappedValue = true }
                    action.padding(.leading, 6)
                }
            }
            .padding(type.isAccessibilitySize ? 12 : 6).box(typing: typing.wrappedValue).onTapGesture { typing.wrappedValue = true }
            .padding(.horizontal, 12).padding(.bottom, 8)
        }
        .padding(.top, type.isAccessibilitySize ? 12 : 8)
        .sheetUnderLock(isPresented: Binding(get: { chat.pickingMails }, set: { chat.pickingMails = $0 })) { ChatMailPick(chat: chat) }
        .sheetUnderLock(item: $pendingRedaction, when: .hides) { pending in
            RedactionReviewSheet(
                review: pending.review,
                onSend: { reviewed in
                    pendingRedaction = nil
                    chat.send(reviewed: reviewed)
                    Task { typing.wrappedValue = false }
                },
                onTurnOffForChat: {
                    chat.setTempRedactText(false)
                    chat.files.clearRedact()
                    pendingRedaction = nil
                    AccessibilityNotification.Announcement("Hide personal details turned off for this chat.").post()
                },
                onEditMessage: {
                    pendingRedaction = nil
                }
            )
        }
        .onChange(of: rowed, initial: true) { row = rowed }
        .onChange(of: chat.part) { if !chat.part.isEmpty { typing.wrappedValue = true } }
        .onChange(of: chat.tapped) { if chat.tapped != nil { typing.wrappedValue = true } }
        .onChange(of: caps) { if !caps.images, chat.mode == .image { chat.mode = .text }; if !has(Research.name), chat.mode == .research { chat.mode = .text } }
        .onChange(of: picks) {
            guard !picks.isEmpty else { return }
            let all = picks
            picks = []
            Task {
                var read: [Data] = []
                for p in all { if let data = try? await p.loadTransferable(type: Data.self), let small = await Pictures.photo(data) {
                    if !chat.temporary { chat.app.store.privates.copied(PrivatePapers.key(data), PrivatePapers.key(small)) }
                    read.append(small)
                } }
                chat.attach(photos: read)
                let bad = all.count - read.count
                note = bad == 0 ? nil : bad == 1 ? "That photo could not be read." : "\(bad) photos could not be read."
            }
        }
    }

    private var plus: some View {
        plusScans
            .background { Color.clear.modifier(PageCamera(open: $scanningForm, take: scannedForm, failed: noCamera, refused: $cameraOff)) }
            .background { Color.clear.choices($forms, FormWords.menuTitle, note: formNote) { formSources } }
            .background { Color.clear.photosPicker(isPresented: $pickingFormPages, selection: $formPages, maxSelectionCount: FormCard.maxPages, selectionBehavior: .ordered, matching: .images) }
            .background { Color.clear.fileImporter(isPresented: $openingFormPdf, allowedContentTypes: [.pdf], onCompletion: openedFormPdf) }
            .onChange(of: formPages) { pickedFormPages() }
    }
    private var plusScans: some View {
        plusAttach
            .background { Color.clear.modifier(PageCamera(open: $scanning, take: scanned, failed: noCamera, refused: $cameraOff)) }
            .background { Color.clear.choices($scans, "Scan a bill or letter", note: Self.scanNote) { papers } }
            .background { Color.clear.photosPicker(isPresented: $pickingPages, selection: $pages, maxSelectionCount: BillEye.most, selectionBehavior: .ordered, matching: .images) }
            .background { Color.clear.fileImporter(isPresented: $openingPaper, allowedContentTypes: [.pdf], onCompletion: openedPaper) }
            .onChange(of: pages) { pickedPages() }
    }
    private var plusAttach: some View {
        Button { adds = true } label: { Image.glyph("plus", side * 0.36).frame(width: side, height: side).contentShape(.rect) }.buttonStyle(.plain).foregroundStyle(Ink.text).accessibilityLabel("Add to your message")
            .choices($adds, "Your message") { additions }.photosPicker(isPresented: $picking, selection: $picks, maxSelectionCount: max(1, chat.room - chat.photos.count), matching: .images)
            .background { Color.clear.fileImporter(isPresented: $opening, allowedContentTypes: FileReader.types, allowsMultipleSelection: true, onCompletion: opened) }
            .background { Color.clear.modifier(PageCamera(open: $shooting, take: photographed, failed: noCamera, refused: $cameraOff)) }
    }
    private func opened(_ r: Result<[URL], any Error>) { if case .success(let all) = r { note = nil; chat.attach(all) } }
    private func photographed(_ pages: Int, _ photo: @escaping (Int) -> UIImage) { note = nil; chat.attach(pages: pages, photo) }
    private func scanned(_ pages: Int, _ photo: @escaping (Int) -> UIImage) { note = nil; chat.scan(pages: pages, photo) }
    private func scannedForm(_ pages: Int, _ photo: @escaping (Int) -> UIImage) { note = nil; chat.fillForm(pages: pages, photo) }
    private var formNote: String {
        chat.temporary ? "\(FormWords.tempChatBeforeRead)\n\n\(FormWords.cameraNote)" : FormWords.cameraNote
    }
    private var formSources: [Choice] {
        (PageCamera.there ? [Choice(label: FormWords.takePhoto, icon: "camera") { cameraOff = false; scanningForm = true }] : [])
            + [Choice(label: FormWords.pickPhotos, icon: "photo.on.rectangle") { pickingFormPages = true }, Choice(label: FormWords.pickPdf, icon: "doc") { openingFormPdf = true }]
    }
    private func openedFormPdf(_ r: Result<URL, any Error>) {
        guard case .success(let u) = r else { return }
        let open = u.startAccessingSecurityScopedResource()
        defer { if open { u.stopAccessingSecurityScopedResource() } }
        note = nil
        if let d = try? Data(contentsOf: u) { chat.fillForm(d) } else { note = "The file could not be opened." }
    }
    private func pickedFormPages() {
        guard !formPages.isEmpty else { return }
        let all = formPages
        formPages = []; note = nil
        Task {
            var read: [Data] = []
            for p in all { if let d = try? await p.loadTransferable(type: Data.self) { read.append(d) } }
            if read.count == all.count { chat.fillForm(read) } else { note = FormWords.photosUnreadable }
        }
    }
    /// What another app shared may be a paper. One tap shows its card, without a question in words.
    private var isPaper: Bool { chat.shared != nil && chat.mode == .text && chat.draft.isBlank && chat.files.reading == nil && chat.scanning == nil && !chat.busy && (!chat.files.isEmpty || chat.shared?.isEmpty == false) }
    private static let scanNote = "Caboose tells which one it is. The words are read on this phone. A bill that can be read completely stays here. For a letter, or when a bill leaves something open, your server gets the words, never the picture. Caboose pays nothing and answers nobody."
    /// Where a bill or a letter comes from.
    private var papers: [Choice] {
        (PageCamera.there ? [Choice(label: "Take a photo", icon: "camera") { cameraOff = false; scanning = true }] : [])
            + [Choice(label: "Pick photos of it", icon: "photo.on.rectangle") { pickingPages = true }, Choice(label: "Pick a PDF", icon: "doc") { openingPaper = true }]
    }
    private func openedPaper(_ r: Result<URL, any Error>) {
        guard case .success(let u) = r else { return }
        let open = u.startAccessingSecurityScopedResource()
        defer { if open { u.stopAccessingSecurityScopedResource() } }
        note = nil
        if let d = try? Data(contentsOf: u) { chat.scan(d) } else { note = "The file could not be opened." }
    }
    private func pickedPages() {
        guard !pages.isEmpty else { return }
        let all = pages
        pages = []; note = nil
        Task {
            var read: [Data] = []
            for p in all { if let d = try? await p.loadTransferable(type: Data.self) { read.append(d) } }
            if read.count == all.count { chat.scan(read) } else { note = "The photos could not be read. Try again." }
        }
    }
    private func noCamera() { note = "The camera did not work. Try again." }

    private var auto: Bool { caps.tools && app.settings.autoMode }
    private var aloud: Bool { caps.aloud && app.settings.readAnswers }
    private var lit: Bool { auto || aloud || chat.mode != .text }
    private var rowed: Bool { (lit || toEnd != nil) && !(typing.wrappedValue && type.isAccessibilitySize && PictureRoles.shows(chat)) }
    /// What to attach first, then what to do. The names and the order are those of Android.
    private var additions: [Choice] {
        var all: [Choice] = []
        func mode(_ m: ChatModel.Mode, _ detail: String) { all.append(Choice(label: m.name, detail: detail, icon: m.icon, on: chat.mode == m) { chat.mode = chat.mode == m ? .text : m }) }
        if chat.mode != .research, caps.vision || chat.mode == .image, chat.photos.count < chat.room { all.append(Choice(label: "Photo", icon: "photo.on.rectangle") { picking = true }) }
        if !alone, chat.files.own.count < FileMessage.most, PageCamera.there { all.append(Choice(label: "Camera", detail: "Photographs pages and reads them", icon: "camera") { cameraOff = false; shooting = true }) }
        if !alone, chat.files.own.count < FileMessage.most { all.append(Choice(label: "File", detail: "PDF, Word, Excel or text", icon: "doc") { opening = true }) }
        if !alone, app.mail.all.contains(where: \.read) { all.append(Choice(label: "Mail", detail: "One or several from your mailbox", icon: "envelope") { typing.wrappedValue = false; chat.pickingMails = true }) }
        if !chat.busy, chat.scanning == nil {
            all.append(Choice(label: "Scan a bill or letter", detail: "Shows what it wants and by when", icon: "qrcode.viewfinder") { scans = true })
            all.append(Choice(label: FormWords.menuTitle, detail: FormWords.menuDetail, icon: "doc.text.viewfinder") { forms = true })
        }
        if has(Need.search.tool) { mode(.search, "Looks on the web for this message") }
        if caps.images, chat.files.isEmpty { if let why = app.away(.images), chat.mode != .image { all.append(Choice(label: ChatModel.Mode.image.name, detail: why, icon: ChatModel.Mode.image.icon, dim: true)) } else { mode(.image, "Draws what you describe") } }
        if has(Research.name), chat.files.isEmpty, chat.photos.isEmpty { mode(.research, "Plans the research first") }
        all.append(Choice(label: "Connections", detail: "Search, memory, mail and services", icon: "powerplug", on: false) { onConnections?() })
        return all
    }

    /// What was turned on behind the plus stands here, and a tap turns it off.
    @ViewBuilder private var chips: some View {
        if auto {
            Chip(text: "Auto on", on: false, lit: .amber) { app.settings.autoMode = false }.accessibilityLabel("Auto mode").accessibilityValue("On. Nothing asks first.").accessibilityAddTraits(.isToggle)
        }
        if aloud {
            Chip(text: "Aloud on", on: false, lit: .green) { app.settings.readAnswers = false }.accessibilityLabel("Read answers aloud").accessibilityValue("On").accessibilityAddTraits(.isToggle)
        }
        if chat.mode != .text { Chip(text: chat.mode.name, icon: "xmark", on: true) { chat.mode = .text } }
    }

    /// The box says the same thing whatever will be done with the message.
    private var hint: String { "Message" }

    @ViewBuilder private var action: some View {
        if chat.busy {
            RoundButton(label: "Stop", icon: "stop.fill", side: side, on: true) { chat.stop() }
        } else if !writes, caps.live {
            Button { typing.wrappedValue = false; goLive() } label: {
                Image.glyph("waveform", side * 0.43).foregroundStyle(Ink.onRed).padding(.top, 5).frame(width: side * 0.8, height: side * 0.91).background(Ink.red, in: Arch()).padding(.trailing, 13).frame(height: side).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityLabel("Live").accessibilityHint("Talk with Caboose")
        } else {
            // The keyboard goes down after the update that puts the thread in place of the start. In the same update its animation took
            // views that were then dropped, and in about one launch of four the app never came to rest for UI tests.
            RoundButton(label: "Send", icon: "arrow.up", side: side, on: chat.canSend && !checkingRedaction) { handleSend() }
        }
    }

    private func handleSend() {
        guard chat.canSend, !checkingRedaction else { return }
        let needsReview = chat.isEphemeral
            && !alone
            && (chat.effectiveTempPrivacy.redactText || chat.files.all.contains(where: \.redact))
        guard needsReview else {
            chat.send()
            Task { typing.wrappedValue = false }
            return
        }
        checkingRedaction = true
        let draftAtStart = chat.draft.trimmingCharacters(in: .whitespacesAndNewlines)
        Task {
            let review = await chat.prepareRedactionReview()
            checkingRedaction = false
            guard draftAtStart == chat.draft.trimmingCharacters(in: .whitespacesAndNewlines) else { return }
            if review.hasFindings {
                typing.wrappedValue = false
                pendingRedaction = PendingRedaction(review: review)
            } else {
                chat.send()
                Task { typing.wrappedValue = false }
            }
        }
    }
}

/// What Make a picture starts from: the attached photo if there is one, else the picture that it would change.
private struct PictureStart: View {
    @Bindable var chat: ChatModel
    let typing: Bool
    @Environment(\.dynamicTypeSize) private var type
    /// What decides which model makes the change.
    private var by: String { "\(chat.changing?.entry.uuidString ?? "") \(chat.turned ?? -1) \(chat.photos.count) \(chat.app.model(.images)) \(chat.app.list(of: .images)?.models.count ?? 0)" }
    var body: some View {
        Group {
            if PictureRoles.shows(chat) {
                PictureRoles(chat: chat, typing: typing)
            } else if !chat.photos.isEmpty {
                Text(ImageChange.photoNote(chat.photos.count, edits: chat.taken.map { $0 > 0 }, sees: chat.app.caps.vision) ?? "").voice(.small, Ink.soft)
            } else if let s = chat.changing {
                HStack(spacing: 8) {
                    PictureView(store: chat.store, file: s.file, label: s.prompt, most: 160, fills: true).frame(width: 40, height: 40).clipShape(.rect(cornerRadius: 10))
                    Text("Change this image").voice(.small)
                    Button("Do not change this image", systemImage: "xmark") { chat.dropChange() }.labelStyle(.iconOnly).foregroundStyle(Ink.soft).target()
                }
                .padding(.leading, 4).card(Ink.line)
            }
            if !(typing && type.isAccessibilitySize && PictureRoles.shows(chat)) { HowMany(many: $chat.many) }
        }
        .task(id: by) { await chat.countTaken() }
    }
}

/// Several pictures for one change, each with a name that says what happens to it. A tap makes it the one that is changed, and the cross
/// takes it away. In large text they stand one under the other.
private struct PictureRoles: View {
    let chat: ChatModel, typing: Bool
    @Environment(\.dynamicTypeSize) private var type
    /// With one picture, and where nothing can be changed, all looks as it did.
    static func shows(_ chat: ChatModel) -> Bool { chat.mode == .image && !chat.photos.isEmpty && (chat.taken ?? 0) > 0 && chat.photos.count + (chat.changing == nil ? 0 : 1) > 1 }
    private var large: Bool { type.isAccessibilitySize }
    var body: some View {
        let made = chat.changing, most = chat.taken ?? 1, roles = Role.of(made: made != nil, photos: chat.photos.count, turned: chat.turned, most: most)
        VStack(alignment: .leading, spacing: 6) {
            Lines(large: large, most: typing ? 130 : 214, hint: Role.hint(roles.count, most)) {
                if let made { one(roles[0], "Image of this chat: \(made.prompt.prefix(120))", "Do not use this image", { chat.turned = nil }, { chat.dropChange() }) { PictureView(store: chat.store, file: made.file, label: "", most: 256, fills: true) } }
                ForEach(Array(chat.photos.enumerated()), id: \.offset) { at, data in
                    let n = chat.photos.count > 1 ? " \(at + 1)" : ""
                    if case let i = at + (made == nil ? 0 : 1), i < roles.count {
                        one(roles[i], "Your photo\(n)", "Remove photo\(n)", { chat.turned = at }, { chat.drop(photo: at) }) { Image(uiImage: UIImage(data: data) ?? UIImage()).resizable().scaledToFill() }
                    }
                }
            }
        }
    }
    /// A row that wraps, or a column, and the hint under it.
    private struct Lines<V: View>: View {
        /// `most` is the height of the column: two pictures with their names at the largest text, or one and a part of the next over the
        /// keyboard. What is more scrolls, so that the text box stays on the screen.
        let large: Bool, most: CGFloat, hint: String
        @State private var tall: CGFloat = 0
        @ViewBuilder let content: V
        private var words: some View { Text(hint).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        var body: some View {
            if large {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) { content; words }.frame(maxWidth: .infinity, alignment: .leading).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tall = $0 }
                }
                .scrollBounceBehavior(.basedOnSize).frame(height: min(max(tall, 1), most))
            } else { Wrap(gap: 12) { content }; words }
        }
    }
    @ViewBuilder private func one(_ role: Role, _ what: String, _ drop: String, _ turn: @escaping () -> Void, _ away: @escaping () -> Void, @ViewBuilder _ picture: () -> some View) -> some View {
        let on = role == .changed
        // "changed" stays in one piece at the largest text, also on a narrow phone.
        let side: CGFloat = type >= .accessibility4 ? 54 : large ? 64 : 84
        let shown = Color.clear.frame(width: side, height: side).overlay { picture() }.clipShape(.rect(cornerRadius: 12)).padding(on ? 3 : 0)
            .overlay { RoundedRectangle(cornerRadius: on ? 15 : 12).stroke(on ? Ink.text : Ink.line, lineWidth: on ? 3 : 2) }.padding(on ? 0 : 3)
        let name = Text(role.rawValue).voice(on ? .smallStrong : .small, on ? Ink.text : Ink.soft).fixedSize(horizontal: false, vertical: true)
        let words = Button(action: turn) {
            if large { HStack(spacing: 10) { shown; name.frame(maxWidth: .infinity, alignment: .leading) }.contentShape(.rect) } else { VStack(alignment: .leading, spacing: 6) { shown; name }.contentShape(.rect) }
        }
        .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(what).accessibilityValue(role.rawValue).accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton).accessibilityHint(on ? "" : "Makes this the one that is changed")
        if large {
            HStack(spacing: 0) { words; Button(drop, systemImage: "xmark", action: away).labelStyle(.iconOnly).foregroundStyle(Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1).target() }
        } else {
            words.padding(.top, 10).padding(.trailing, 14).overlay(alignment: .topTrailing) {
                Button(drop, systemImage: "xmark.circle.fill", action: away).labelStyle(.iconOnly).symbolRenderingMode(.palette).foregroundStyle(Ink.ground, Ink.text).font(.title2).target().offset(x: 4, y: -6)
            }
        }
    }
}

/// How many pictures of one request, from one to four.
private struct HowMany: View {
    @Binding var many: Int
    private var words: String { many == 1 ? "1 picture" : "\(many) pictures" }
    private func step(_ by: Int) { many = min(Pictures.most, max(1, many + by)) }
    var body: some View {
        HStack(spacing: 4) {
            button("Fewer pictures", "minus", -1, many > 1)
            Text(words).voice(.small).monospacedDigit()
            button("More pictures", "plus", 1, many < Pictures.most)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel("Pictures").accessibilityValue(words)
        .accessibilityAdjustableAction { step($0 == .increment ? 1 : -1) }
    }
    private func button(_ label: String, _ icon: String, _ by: Int, _ on: Bool) -> some View {
        Button(label, systemImage: icon) { step(by) }.labelStyle(.iconOnly).foregroundStyle(on ? Ink.text : Ink.edge).frame(minWidth: 48, minHeight: 48).contentShape(.rect).disabled(!on)
    }
}

/// The red button at the end of a text box.
struct RoundButton: View {
    let label: String, icon: String, side: CGFloat, on: Bool
    let act: () -> Void
    var body: some View {
        Button(action: act) { Image.glyph(icon, side * 0.36).foregroundStyle(on ? Ink.onRed : Ink.soft).frame(width: side, height: side).background(on ? Ink.button : Ink.line, in: .circle) }
            .buttonStyle(.plain).accessibilityLabel(label).disabled(!on)
    }
}
extension Image {
    /// Fitted into a share of its button, so that no text size makes it outgrow it.
    static func glyph(_ name: String, _ size: CGFloat) -> some View { Image(systemName: name).resizable().scaledToFit().fontWeight(.bold).frame(width: size, height: size) }
}

struct PictureSheet: View {
    let store: Store, entry: Entry, removal: Removal<Filed>
    /// The way to its chat, when it is not open under it. It is called before this closes.
    var toChat: ((Entry) -> Void)?
    /// Puts the picture into the message box, to say what shall be different.
    var change: (() -> Void)?
    /// Opens the same Fill a form page for a photo already in Library or chat.
    var fillForm: (() -> Void)?
    /// Hears which picture is in view.
    var onShow: ((Entry) -> Void)?
    /// The pictures to swipe through, in the order of the list, `entry` among them. Empty for the picture alone.
    var all: [Entry] = []
    /// Offers to make a photo private. Not in Your health, which is locked as a whole.
    var marks = true
    var residue: TemporaryResidueState? = nil
    @State private var privacy = Privacy()
    @State private var ownResidue = TemporaryResidueState()
    @State private var pendingShare: IdentifiableShareURL?
    @Environment(\.dismiss) private var dismiss
    @State private var zoom = 1.0
    @GestureState private var pinch = 1.0
    @State private var turns = false
    @State private var adding: Filed?
    /// The picture in view, which stays the same one when others leave the list.
    @State private var at: PersistentIdentifier?
    @State private var reading = false
    @State private var told = ""
    /// What was read of the pictures, by file, once it was asked for.
    @State private var read: [String: FileText] = [:]
    @Environment(AppModel.self) private var app
    private var shown: Entry { all.first { $0.persistentModelID == at } ?? entry }
    /// While the lock is shut a swipe goes past the pictures behind it. With one of those in view the list stays, for after the unlock. A swipe
    /// from an open picture meets no private one, which asks for the lock when it is tapped.
    private var list: [Entry] {
        let s = shown, chats = app.locked(s.chat), papers = app.asks(entry, in: store)
        let l = all.filter { $0 == s || (chats || !app.locked($0.chat)) && (papers || !app.asks($0, in: store)) }
        return l.count > 1 && l.contains(s) ? l : [s]
    }
    private func turn(_ file: String) {
        guard !turns else { return }
        turns = true
        let url = store.media.appending(path: file), papers = app.store.privates, was = papers.key(url), linked = !store.temporary
        Task { if await Pictures.turn(url, { next in if linked, let was { papers.copied(was, PrivatePapers.key(next)) } }) { AccessibilityNotification.Announcement("Turned to the right").post() }; turns = false }
    }
    /// The words that were read of a photo, who read them, and the way to read it or to read it again. A picture is read only when it is asked for.
    @ViewBuilder private func words(_ file: String) -> some View {
        let t = read[file] ?? app.words(ofPicture: file)
        if let t {
            if let line = t.by?.line { Text(line).voice(.small, Ink.soft) }
            ScrollView { Text(t.parts.joined(separator: "\n\n")).voice(.small).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading) }.frame(maxHeight: 110)
        }
        if reading { HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Reading").voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
        else { Button(t == nil ? "Read it" : "Read it again") { reading = true; told = ""; Task { told = await app.read(picture: file) ?? ""; read[file] = app.words(ofPicture: file); reading = false } }.buttonStyle(WordButton()) }
        if !told.isEmpty { Text(told).voice(.small).accessibilityAddTraits(.updatesFrequently) }
    }
    private func go(_ by: Int) {
        let l = list, n = (l.firstIndex(of: shown) ?? 0) + by
        guard l.indices.contains(n) else { return }
        withAnimation { at = l[n].persistentModelID }
        AccessibilityNotification.Announcement(spoken(n)).post()
    }
    private func spoken(_ i: Int) -> String { "\(Filed.picture(list[i]).name), \(PaperMarks.says(i, list.count))" }
    private func picture(_ e: Entry, _ width: CGFloat) -> some View {
        ScrollView([.horizontal, .vertical]) {
            if let f = e.file { PictureView(store: store, file: f, label: e.text, most: 2400).frame(width: max(0, width - 32) * (e == shown ? zoom * pinch : 1)).padding(16) }
        }
        .scrollBounceBehavior(.basedOnSize, axes: [.horizontal, .vertical]).defaultScrollAnchor(.center)
    }
    var body: some View {
        let e = shown, l = list
        NavigationStack {
            GeometryReader { g in
                if l.count > 1 {
                    // A swipe goes to the next picture. While one is zoomed in, it moves that picture instead.
                    ScrollView(.horizontal) {
                        LazyHStack(spacing: 0) { ForEach(l, id: \.persistentModelID) { p in picture(p, g.size.width).containerRelativeFrame(.horizontal).accessibilityHidden(p != e) } }.scrollTargetLayout()
                    }
                    .scrollTargetBehavior(.paging).scrollPosition(id: $at).scrollIndicators(.hidden).scrollDisabled(zoom > 1)
                    .onAppear { if at == nil { at = entry.persistentModelID } }
                    .onChange(of: at) { zoom = 1 }
                } else { picture(e, g.size.width) }
            }
            .gesture(MagnifyGesture().updating($pinch) { v, s, _ in s = v.magnification }.onEnded { zoom = min(5, max(1, zoom * $0.magnification)) })
            .onTapGesture(count: 2) { withAnimation { zoom = zoom > 1 ? 1 : 2.5 } }
            .accessibilityZoomAction { zoom = $0.direction == .zoomIn ? min(5, zoom + 1) : max(1, zoom - 1) }
            .grounded()
            .safeAreaInset(edge: .bottom) {
                if toChat != nil || !e.text.isEmpty && e.role == .assistant || e.role == .user && e.file != nil {
                    VStack(alignment: .leading, spacing: 4) {
                        if e.role == .user, let f = e.file { words(f) }
                        if !e.text.isEmpty { Text(e.text).voice(.small, Ink.soft).lineLimit(4) }
                        if marks, !store.temporary, e.role == .user, let f = e.file {
                            let c = privacy.choice(app, on: app.asks(e, in: store), close: { dismiss() }) { [app.store.privates.key(store.media.appending(path: f))].compactMap(\.self) }
                            Button(c.label, action: c.act).buttonStyle(WordButton()).accessibilityHint(c.detail ?? "")
                        }
                        if let change { Button("Change this image") { change(); dismiss() }.buttonStyle(WordButton()) }
                        if let fillForm { Button(FormWords.menuTitle) { fillForm(); dismiss() }.buttonStyle(WordButton()) }
                        if let toChat { Text(Filed.picture(e).from).voice(.small, Ink.faint).lineLimit(2); Button("Open chat") { toChat(e); dismiss() }.buttonStyle(WordButton()) }
                    }
                    .padding(.horizontal, 16).padding(.vertical, 12).frame(maxWidth: .infinity, alignment: .leading).background(Ink.ground)
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                if l.count > 1, let i = l.firstIndex(of: e) {
                    ToolbarItem(placement: .principal) {
                        Text(PaperMarks.says(i, l.count)).voice(.strong).accessibilityLabel(spoken(i))
                            .accessibilityAdjustableAction { d in switch d { case .increment: go(1); case .decrement: go(-1); @unknown default: break } }
                    }
                }
                if let f = e.file { ToolbarItem { Button("Turn", systemImage: "rotate.right") { turn(f) }.tint(Ink.text) } }
                if e.file != nil { ToolbarItem { Button("Add to a folder", systemImage: "folder.badge.plus") { adding = .picture(e) }.tint(Ink.text) } }
                ToolbarItem { Button("Delete", systemImage: "trash") { removal.start(.picture(e)); dismiss() }.tint(Ink.text) }
                if let f = e.file {
                    ToolbarItem(placement: .primaryAction) {
                        if store.temporary {
                            Button("Share", systemImage: "square.and.arrow.up") {
                                residue?.record(.share, isTemporary: true)
                                ownResidue.request(.share, isTemporary: true) {
                                    if let clean = try? SharedPicture(source: store.media.appending(path: f), temporary: store.media).copy() {
                                        pendingShare = IdentifiableShareURL(url: clean)
                                    }
                                }
                            }
                            .tint(Ink.text)
                        } else {
                            ShareLink(item: SharedPicture(source: store.media.appending(path: f), temporary: nil), preview: SharePreview("Picture")).tint(Ink.text)
                        }
                    }
                }
            }
            .addsToFolder($adding) { dismiss() }
            .onChange(of: e, initial: true) { onShow?(e) }
        }
        .sheetUnderLock(item: $pendingShare, when: .closes) { item in SystemShare(items: [item.url]).ignoresSafeArea() }
        .background { Color.clear.temporaryResidueAlert(ownResidue) }
        .asksForLock(privacy)
    }
}

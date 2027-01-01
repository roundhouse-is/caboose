import Foundation
import SwiftData
import Testing
import UserNotifications
@testable import Caboose

/// Wave 2 tests for standing watch agent tool, dedicated client cards, adaptive share chip,
/// notifications/MorningNotice dedup, Your turn filtering, and Watching UI rules (#547 + #548).
/// Uses invented data only and never touches the network.
@MainActor @Suite struct StandingWatchUiTests {
    private func makeApp() throws -> (AppModel, UserDefaults) {
        let store = try Store.temporary()
        let defaults = UserDefaults(suiteName: "standing-watch-ui-\(UUID().uuidString)")!
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        return (app, defaults)
    }

    private func makeRouter(_ app: AppModel) -> Router {
        Router(app)
    }

    // MARK: Tool registration, Temporary chat, LinkFields, Outside, ToolShort, StepWords

    @Test func watchToolIsRegisteredAndHiddenInTemporaryChats() {
        #expect(Tools.all.contains { $0.name == WatchTool.name })
        #expect(Tools.saved.contains(WatchTool.name))
        #expect(LinkFields.all[WatchTool.name]?["url"] == .given)
        #expect(Outside.reads(WatchTool.name) == nil)
        #expect(ToolShort.of(WatchTool.name) != nil)
        #expect(StepWords.known(WatchTool.name))
        #expect(StepWords.change(WatchTool.name, #"{"title":"Kestrel"}"#))
        #expect(StepWords.say(WatchTool.name, #"{"title":"Kestrel"}"#, done: true, acted: true) == "Drafted a watch for \"Kestrel\"")

        let caps = Caps(tools: true)
        let savedOffered = Tools.offered(caps, { $0.usual }, temporary: false)
        let tempOffered = Tools.offered(caps, { $0.usual }, temporary: true)
        #expect(savedOffered.contains { $0.name == WatchTool.name })
        #expect(!tempOffered.contains { $0.name == WatchTool.name })

        for tier in [Budget.Tier.minimal, .compact, .full] {
            let tempPrompt = Prompt.system(tier: tier, temporary: true, roundhouse: true, language: "English", instructions: "", memories: [])
            #expect(tempPrompt.contains(StandingWatchRules.tempChatProseRule))
            let normalPrompt = Prompt.system(tier: tier, temporary: false, roundhouse: true, language: "English", instructions: "", memories: [])
            #expect(!normalPrompt.contains(StandingWatchRules.tempChatProseRule))
        }
    }

    // MARK: ChatModel.watchAction consent, URL-only privacy, compound, overlap, health lock

    @Test func chatWatchDraftsByDefaultWithoutPolling() async throws {
        let (app, _) = try makeApp()
        let chat = ChatModel(app)
        chat.begin("Keep an eye on kestrel.example")
        let url = "https://kestrel.example/log/winter-build-log"
        let args = try #require(Arguments(#"{"title":"Kestrel Winter Build Log","goal":"Shipping delays","url":"\#(url)"}"#))
        let out = await chat.watchAction(args, found: { FoundLinks.Known([.init(url: url, from: .person)]) })
        #expect(out.contains("Zero background checks run until the user taps Start watching"))
        #expect(chat.readShopCards.count == 1)
        #expect(chat.readShopCards[0].0 == .watchDraft)
        let note = try #require(WatchDraftNote.decode(chat.readShopCards[0].1))
        #expect(note.state == "draft")
        #expect(!note.autoMode)
        #expect(!note.externalEnabled)
        #expect(note.query.isEmpty)
        let watch = try #require(app.watching.watch(try #require(note.uuid)))
        #expect(watch.state == .draft)
        #expect(app.watching.sources(of: watch.id).map(\.slot) == [.official])
    }

    @Test func chatWatchAutoModeStartsWithUndoReceipt() async throws {
        let (app, _) = try makeApp()
        app.settings.autoMode = true
        app.watching.searchHook = { _ in WatchSearchOutcome(hits: []) }
        let chat = ChatModel(app)
        chat.begin("Watch EU battery rules")
        var acted = false
        let args = try #require(Arguments(#"{"title":"EU battery rules","goal":"Vote date","query":"EU right-to-repair battery rules"}"#))
        let out = await chat.watchAction(args, found: { FoundLinks.Known([]) }) { acted = true }
        #expect(acted)
        #expect(out.contains("auto mode"))
        let note = try #require(WatchDraftNote.decode(chat.readShopCards[0].1))
        #expect(note.state == "watching")
        #expect(note.autoMode)
        let watch = try #require(app.watching.watch(try #require(note.uuid)))
        #expect(watch.state != .draft)
        #expect(watch.autoStarted)
    }

    @Test func chatWatchCompoundCreatesOneWatchTwoSlotsAndRefusesTempOrUnverifiedUrl() async throws {
        let (app, _) = try makeApp()
        let chat = ChatModel(app)
        chat.begin("Watch Kestrel and external news")
        let url = "https://kestrel.example/log/winter-build-log"
        let compoundArgs = try #require(Arguments(#"{"title":"Kestrel","goal":"Delays","url":"\#(url)","query":"Kestrel shipping delay","include_external_news":true}"#))
        _ = await chat.watchAction(compoundArgs, found: { FoundLinks.Known([.init(url: url, from: .person)]) })
        #expect(app.watching.watches.count == 1)
        let srcs = app.watching.sources(of: app.watching.watches[0].id).map(\.slot)
        #expect(srcs.contains(.official))
        #expect(srcs.contains(.external))

        // Unverified URL must not be drafted.
        let badUrlArgs = try #require(Arguments(#"{"title":"Unknown","url":"https://invented.example/post"}"#))
        let refused = await chat.watchAction(badUrlArgs, found: { FoundLinks.Known([]) })
        #expect(refused.contains("Nothing was drafted"))
        #expect(app.watching.watches.count == 1)

        // Temporary chat returns plain prose refusal and zero phantom card.
        let tempChat = ChatModel(app, store: try Store.temporary())
        let tempOut = await tempChat.watchAction(compoundArgs, found: { FoundLinks.Known([.init(url: url, from: .person)]) })
        #expect(tempOut == StandingWatchRules.tempChatRefusal)
        #expect(tempChat.readShopCards.isEmpty)
    }

    @Test func healthWatchInheritsLockAndDisablesExternalSearch() async throws {
        let (app, _) = try makeApp()
        let health = Folder(name: "Your health", at: .now)
        health.kindName = Folder.healthKind
        health.stateName = "kept"
        app.store.context.insert(health)
        try app.store.context.save()
        let url = "https://clinic.example/notices"
        let chat = ChatModel(app)
        chat.about = health.id
        chat.begin("Watch clinic notices")
        let args = try #require(Arguments(#"{"title":"Clinic notices","goal":"Hours","url":"\#(url)","query":"clinic hours","include_external_news":true}"#))
        _ = await chat.watchAction(args, found: { FoundLinks.Known([.init(url: url, from: .person)]) })
        let w = try #require(app.watching.watches.first)
        #expect(w.folderId == health.id)
        #expect(!w.externalEnabled)
        #expect(app.watching.sources(of: w.id).allSatisfy { $0.slot != .external })
    }

    // MARK: Adaptive share chip

    @Test func adaptiveShareChipShowsShopChipsOnlyForShopUrls() {
        #expect(WatchLinks.isShopOrListing("https://bytehaus.example/p/tern-nv2-2tb"))
        #expect(WatchLinks.isShopOrListing("https://marktplatz.example/a/2231907"))
        #expect(WatchLinks.isShopOrListing("https://shop.northline.example/item/42"))
        #expect(!WatchLinks.isShopOrListing("https://kestrel.example/log/winter-build-log"))
        #expect(!WatchLinks.isShopOrListing("https://mecha.so/blog/nocturnal-november-log"))
        #expect(!WatchLinks.isShopOrListing("https://bramwell.example/notes/policy"))
        #expect(!WatchLinks.isShopOrListing("https://news.example/article/eu-battery-rules"))
    }

    // MARK: Cards, prose fallback, assistant-visible tail, and non-chat thread seeding

    @Test func ungroundedWatchUpdateFallsBackToProseAndGroundedTailIsVisible() {
        let ungrounded = WatchUpdateNote(watchId: UUID().uuidString, eventId: UUID().uuidString, watchTitle: "Kestrel", title: "Maybe delayed")
        #expect(!ungrounded.isGrounded)
        #expect(ungrounded.shouldUseProseFallback)

        let grounded = WatchUpdateNote(
            watchId: UUID().uuidString,
            eventId: UUID().uuidString,
            watchTitle: "Kestrel Winter Log",
            goal: "Shipping delays",
            level: WatchEventLevel.action.rawValue,
            title: "Batch 2 delayed 3 weeks",
            quote: "Confirm your shipping address by 18 Jan to keep your Batch 2 slot.",
            actionQuote: "Confirm your shipping address by 18 Jan to keep your Batch 2 slot.",
            sourceKind: WatchEventSourceKind.official.rawValue,
            url: "https://kestrel.example/log/winter-build-log",
            host: "kestrel.example",
            dueDay: "2027-01-18",
            checkedAt: Date(timeIntervalSince1970: 1_799_000_000).ms
        )
        #expect(grounded.isGrounded)
        #expect(!grounded.shouldUseProseFallback)

        let entry = Entry(order: 0, role: .system, kind: .watchUpdate, text: grounded.encode())
        let tail = WatchUiRules.watchUpdateTail(entries: [entry])
        #expect(tail.contains("Confirm your shipping address by 18 Jan"))
        #expect(tail.contains("https://kestrel.example/log/winter-build-log"))
        #expect(tail.contains("Due 2027-01-18"))
        #expect(WatchDraftNote.fallbackText(from: "{broken").contains("unavailable"))
    }

    @Test func nonChatWatchCreatesAndLinksSeededThread() throws {
        let (app, _) = try makeApp()
        let router = makeRouter(app)
        let res = app.watching.createWatch(title: "Kestrel", goal: "Delays", url: "https://kestrel.example/log", origin: .shareChip)
        guard case .created(let wid, _) = res else { Issue.record("expected created"); return }
        let ev = WatchEvent(
            watchId: wid,
            level: .action,
            title: "Confirm address",
            quote: "Confirm by 18 Jan",
            actionQuote: "Confirm by 18 Jan",
            url: "https://kestrel.example/log",
            dueDay: "2027-01-18"
        )
        app.store.context.insert(ev)
        try app.store.context.save()

        let model1 = app.watching.openChatThread(for: wid, event: ev, router: router)
        let linkedId = try #require(app.watching.watch(wid)?.chatId)
        #expect(model1?.chat?.id == linkedId)
        #expect(model1?.entries.contains { $0.kind == .watchUpdate } == true)

        let model2 = app.watching.openChatThread(for: wid, event: ev, router: router)
        #expect(model2?.chat?.id == linkedId)
        #expect(model2?.entries.filter { $0.kind == .watchUpdate }.count == 1)
    }

    // MARK: Notifications, quiet hours, dedup, redaction, 64-notice ceiling

    @Test func watchBellDedupesActionAndDigestAndRedactsWhenLocked() async throws {
        let (app, defaults) = try makeApp()
        let kept = KeptNotices()
        Notices.center = kept
        defer { Notices.center = PhoneNotices() }

        let watch = StandingWatch(title: "Kestrel Winter Log", goal: "Delays", kind: .page, state: .needsYou)
        app.store.context.insert(watch)
        let actEv = WatchEvent(watchId: watch.id, level: .action, title: "Confirm address", morningKey: "watch:k1")
        let fyiEv = WatchEvent(watchId: watch.id, level: .fyi, title: "EU battery vote moved", morningKey: "watch:f1")
        app.store.context.insert(actEv)
        app.store.context.insert(fyiEv)
        try app.store.context.save()

        var morningCal = Calendar(identifier: .gregorian)
        morningCal.timeZone = .gmt
        let morning = try #require(morningCal.date(from: DateComponents(year: 2027, month: 1, day: 10, hour: 8, minute: 12)))
        let quietTime = try #require(morningCal.date(from: DateComponents(year: 2027, month: 1, day: 10, hour: 23, minute: 15)))

        let actionNotice = WatchNoticeEvent(watchId: watch.id, eventId: actEv.id, level: .action, title: actEv.title, morningKey: "watch:k1", policy: .essential, dueDay: "2027-01-18", lockedTitle: StandingWatchRules.lockedNoticeTitle, lockedBody: StandingWatchRules.lockedNoticeBody)
        let fyiNotice = WatchNoticeEvent(watchId: watch.id, eventId: fyiEv.id, level: .fyi, title: fyiEv.title, morningKey: "watch:f1", policy: .essential, dueDay: "", lockedTitle: StandingWatchRules.lockedNoticeTitle, lockedBody: StandingWatchRules.lockedNoticeBody)

        // Quiet hours hold everything.
        let held = await WatchBell.deliver([actionNotice, fyiNotice], desk: app.watching, defaults: defaults, now: quietTime, zone: .gmt)
        #expect(held.sentImmediate == 0)
        #expect(held.sentDigest == 0)

        // Daytime sends ACTION immediately and folds unsaid FYI into 1 digest without repeating ACTION.
        kept.allowed = NoticeSettings(status: .authorized, previews: .never)
        let sent = await WatchBell.deliver([actionNotice, fyiNotice], desk: app.watching, defaults: defaults, now: morning, zone: .gmt)
        #expect(sent.sentImmediate == 1)
        #expect(sent.sentDigest == 1)
        #expect(sent.markedKeys.contains("watch:k1"))
        #expect(sent.markedKeys.contains("watch:f1"))
        #expect(kept.posted.allSatisfy { $0.content.title == StandingWatchRules.lockedNoticeTitle && $0.content.body == StandingWatchRules.lockedNoticeBody })

        // Second FYI same day produces zero second digest.
        let fyiEv2 = WatchEvent(watchId: watch.id, level: .fyi, title: "Second FYI", morningKey: "watch:f2")
        app.store.context.insert(fyiEv2)
        try app.store.context.save()
        let fyiNotice2 = WatchNoticeEvent(watchId: watch.id, eventId: fyiEv2.id, level: .fyi, title: fyiEv2.title, morningKey: "watch:f2", policy: .essential, dueDay: "", lockedTitle: StandingWatchRules.lockedNoticeTitle, lockedBody: StandingWatchRules.lockedNoticeBody)
        let second = await WatchBell.deliver([fyiNotice2], desk: app.watching, defaults: defaults, now: morning.addingTimeInterval(600), zone: .gmt)
        #expect(second.sentDigest == 0)

        // Due reminder uses WatchBell prefix and counts toward PlannedNotices 64 ceiling.
        WatchBell.setDueReminder(.init(eventId: actEv.id.uuidString, watchId: watch.id.uuidString, day: "2027-01-17", title: "Confirm address"), defaults: defaults)
        let planned = WatchBell.plannedDueReminders(defaults: defaults, now: morning, zone: .gmt)
        #expect(planned.count == 1)
        #expect(WatchBell.isWatchNotice(planned[0].id))
        #expect(StandingWatchRules.availableNoticeSlots(alreadyScheduled: 63, requested: 3) == 1)
    }

    // MARK: Your turn filtering and Timetable Watching strip / All watches rules

    @Test func onlyActionBlockedFailedCheckInEnterYourTurnAndNotFyi() throws {
        let (app, _) = try makeApp()
        let today = Day("2027-01-10")!
        let wAction = StandingWatch(title: "Kestrel", kind: .page, state: .needsYou)
        let wFyi = StandingWatch(title: "EU battery rules", kind: .topic, state: .new, unreadCount: 1)
        let wBlocked = StandingWatch(title: "Cedar Club", kind: .page, state: .blocked)
        let wFailed = StandingWatch(title: "Old forum", kind: .page, state: .failed)
        let wSnoozed = StandingWatch(title: "Snoozed site", kind: .page, state: .snoozed, snoozedUntilDay: "2027-01-17")
        for w in [wAction, wFyi, wBlocked, wFailed, wSnoozed] { app.store.context.insert(w) }
        app.store.context.insert(WatchEvent(watchId: wAction.id, level: .action, title: "Confirm address", url: "https://kestrel.example/log", dueDay: "2027-01-18"))
        app.store.context.insert(WatchEvent(watchId: wFyi.id, level: .fyi, title: "Vote moved", url: "https://news.example/vote"))
        try app.store.context.save()

        let inputs = ActionsDesk.collect(
            store: app.store,
            remind: { _ in FolderRemind(FolderState([], []), FolderTold(), seen: nil, now: Moment(today, 9 * 60)) },
            looked: { _, _ in false },
            busy: { _ in false },
            timetable: nil,
            chats: [],
            laterStore: LaterStore(defaults: app.defaults),
            today: today,
            zone: .gmt
        )
        let kinds = inputs.map(\.kind)
        #expect(kinds.contains(.watchAction))
        #expect(kinds.contains(.watchBlocked))
        #expect(kinds.contains(.watchFailed))
        #expect(!inputs.contains { $0.fromName == "EU battery rules" })
        #expect(!inputs.contains { $0.fromName == "Snoozed site" })

        #expect(ActionRules.defaultButton(.watchAction) == "Open page")
        #expect(ActionRules.secondButton(.watchAction) == "Done")
        #expect(ActionRules.lockedText(.watchAction) == "An update from your watches")

        // Timetable strip excludes ACTION/BLOCKED/FAILED from newRows so nothing repeats from Your turn.
        let strip = WatchUiRules.stripSummary(app.watching.rowSummaries())
        #expect(strip.unreadNewCount == 1)
        #expect(strip.newRows.map(\.title) == ["EU battery rules"])
        #expect(strip.yourTurnCount == 3)
        #expect(strip.pausedOrPastCount == 1)
    }

    @Test func filterChipsGroupingCopyAndControlsFollowSpec() throws {
        #expect(!WatchUiRules.showsFilterChips(totalWatches: 5, types: [.page]))
        #expect(WatchUiRules.showsFilterChips(totalWatches: 6, types: [.page]))
        #expect(WatchUiRules.showsFilterChips(totalWatches: 2, types: [.page, .topic]))

        let parsedUrl = try #require(WatchUiRules.parseAddInput("https://kestrel.example/log/winter-build-log"))
        #expect(!parsedUrl.url.isEmpty && !parsedUrl.isEntity)
        let parsedFlight = try #require(WatchUiRules.parseAddInput("NV 412"))
        #expect(parsedFlight.isEntity && parsedFlight.url.isEmpty)
        let parsedGame = try #require(WatchUiRules.parseAddInput("Harbour Wolves vs Cedar City"))
        #expect(parsedGame.isEntity)
        let parsedUnicode = try #require(WatchUiRules.parseAddInput("Müller Café Straße 東京 🚂"))
        #expect(parsedUnicode.query == "Müller Café Straße 東京 🚂")

        let disclosure = WatchUiRules.searchDisclosure(officialHost: "kestrel.example", hasSearch: true)
        #expect(!disclosure.lowercased().contains("parallel"))
        for mode in WatchFollowUpMode.allCases {
            #expect(!WatchUiRules.followUpLabel(mode).contains("Slice"))
            #expect(!WatchUiRules.followUpDescription(mode).contains("Slice"))
        }
        for state in StandingWatchState.allCases {
            let desc = WatchUiRules.statusDescription(state: state)
            for code in ["304", "401", "403", "404", "410"] {
                #expect(!desc.contains(code))
            }
        }
        #expect(WatchUiRules.reminderButtonLabel(dueDay: "2027-01-18", today: Day("2027-01-10")!) == "Remind me 17 Jan")

        // continueSearchOnly undo + watchAgain clearing terminalReason
        let (app, _) = try makeApp()
        let res = app.watching.createWatch(title: "Kestrel", goal: "Delays", url: "https://kestrel.example/log", query: "Kestrel delay", includeExternalNews: true, origin: .shareChip)
        guard case .created(let wid, _) = res else { Issue.record("expected created"); return }
        let undo = app.watching.continueSearchOnly(wid)
        #expect(app.watching.sources(of: wid).allSatisfy { $0.slot == .external })
        undo()
        #expect(app.watching.sources(of: wid).contains { $0.slot == .official })

        let watch = try #require(app.watching.watch(wid))
        watch.kind = .entity
        watch.state = .ended
        watch.terminalReason = .landed
        watch.endedAt = .now
        try app.store.context.save()
        #expect(app.watching.watchAgain(wid))
        #expect(app.watching.watch(wid)?.terminalReason == nil)
        #expect(app.watching.watch(wid)?.state == .on)
    }

    @Test func backupCodecsHandleWatchCardKinds() throws {
        let draft = WatchDraftNote(watchId: UUID().uuidString, title: "Müller Café Straße 東京", url: "https://kestrel.example/log", state: "draft")
        let update = WatchUpdateNote(watchId: UUID().uuidString, eventId: UUID().uuidString, watchTitle: "Kestrel", title: "Delay", quote: "Delayed 2 weeks", url: "https://kestrel.example/log")
        #expect(WatchDraftNote.decode(draft.encode()) == draft)
        #expect(WatchUpdateNote.decode(update.encode()) == update)
    }

    @Test func watchToolParityWithKeptPartToolsToolShortRunToolsCapsAndToolGroups() {
        #expect(Kept.whole.contains(WatchTool.name))
        #expect(PartTools.closed.contains(WatchTool.name))
        #expect(ToolShort.of(WatchTool.name) == "Keep an eye on a page, blog, topic or event for changes. Drafts a card.")
        #expect(!RunTools.may(WatchTool.tool))
        #expect(Caps(research: true).offers(WatchTool.name))
        #expect(!Caps(research: false).offers(WatchTool.name))

        let watchGroups = ToolGroups.of(Tools.all).filter { _, list in list.contains { $0.name == WatchTool.name } }
        #expect(watchGroups.count == 1)
        #expect(watchGroups[0].0 == WatchTool.label)
        #expect(watchGroups[0].1.map(\.name) == [WatchTool.name])
    }

    @Test func watchBellSeedsLinkedChatCardEvenDuringQuietHoursAndDedupes() async throws {
        let (app, defaults) = try makeApp()
        let kept = KeptNotices()
        kept.allowed = NoticeSettings(status: .denied, previews: .never)
        Notices.center = kept
        defer { Notices.center = PhoneNotices() }

        let chat = Chat(title: "Kestrel", system: "System")
        app.store.context.insert(chat)
        let watch = StandingWatch(title: "Kestrel", goal: "Delays", kind: .page, state: .new, chatId: chat.id)
        app.store.context.insert(watch)
        let ev = WatchEvent(watchId: watch.id, level: .fyi, title: "Batch 2 update", quote: "Delayed by two weeks", url: "https://kestrel.example/log")
        app.store.context.insert(ev)
        try app.store.context.save()

        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = .gmt
        let quietTime = try #require(cal.date(from: DateComponents(year: 2027, month: 1, day: 10, hour: 23, minute: 15)))
        let morning = try #require(cal.date(from: DateComponents(year: 2027, month: 1, day: 11, hour: 8, minute: 0)))

        _ = await WatchBell.deliver([], desk: app.watching, defaults: defaults, now: quietTime, zone: .gmt)
        let seeded = chat.entries.filter { $0.kind == .watchUpdate }
        #expect(seeded.count == 1)
        #expect(WatchUpdateNote.decode(seeded[0].text)?.quote == "Delayed by two weeks")

        // Second delivery must not duplicate the chat card.
        _ = await WatchBell.deliver([], desk: app.watching, defaults: defaults, now: morning, zone: .gmt)
        #expect(chat.entries.filter { $0.kind == .watchUpdate }.count == 1)
    }

    @Test func watchBellFlushesQuietHoursEventsNextMorningAndDedupesMorningKey() async throws {
        let (app, defaults) = try makeApp()
        let kept = KeptNotices()
        kept.allowed = NoticeSettings(status: .authorized, previews: .never)
        Notices.center = kept
        defer { Notices.center = PhoneNotices() }

        let watch = StandingWatch(title: "Kestrel", kind: .page, state: .needsYou)
        app.store.context.insert(watch)
        let ev = WatchEvent(watchId: watch.id, level: .action, title: "Confirm address", url: "https://kestrel.example/log", dueDay: "2027-01-11", morningKey: "watch:k-flush")
        app.store.context.insert(ev)
        try app.store.context.save()

        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = .gmt
        let quietTime = try #require(cal.date(from: DateComponents(year: 2027, month: 1, day: 10, hour: 23, minute: 15)))
        let nextMorning = try #require(cal.date(from: DateComponents(year: 2027, month: 1, day: 11, hour: 8, minute: 0)))
        let today = Day(nextMorning, .gmt)

        let inputs = ActionsDesk.collect(
            store: app.store,
            remind: { _ in FolderRemind(FolderState([], []), FolderTold(), seen: nil, now: Moment(today, 8 * 60)) },
            looked: { _, _ in false },
            busy: { _ in false },
            timetable: nil,
            chats: [],
            laterStore: LaterStore(defaults: defaults),
            today: today,
            zone: .gmt
        )
        #expect(inputs.contains { $0.kind == .watchAction && $0.id == "watch:k-flush" })

        let held = await WatchBell.deliver([], desk: app.watching, defaults: defaults, now: quietTime, zone: .gmt)
        #expect(held.sentImmediate == 0)
        #expect(app.store.watchEvent(ev.id)?.notifiedAt == nil)

        app.watching.installNoticeHandler()
        _ = await app.watching.checkDue(background: false, now: nextMorning, zone: .gmt)
        #expect(app.store.watchEvent(ev.id)?.notifiedAt != nil)
        #expect(kept.posted.count == 1)
        #expect(WatchBell.saidKeys(today: today, defaults: defaults).contains("watch:k-flush"))
    }

    @Test func doneAndUndoRecalculateWatchStateAndRevision() throws {
        let (app, defaults) = try makeApp()
        let today = Day("2027-01-10")!
        let watch = StandingWatch(title: "Kestrel", kind: .page, state: .needsYou, unreadCount: 1)
        app.store.context.insert(watch)
        let ev = WatchEvent(watchId: watch.id, level: .action, title: "Confirm address", url: "https://kestrel.example/log", dueDay: "2027-01-10")
        app.store.context.insert(ev)
        try app.store.context.save()

        let actions = ActionsDesk(laterStore: LaterStore(defaults: defaults))
        let board = actions.board(store: app.store, folders: app.folders, timetable: nil, chats: [], today: today, zone: .gmt)
        let row = try #require(board.rows.first { $0.kind == .watchAction })

        let revBeforeDone = app.watching.revision
        let undo = try #require(actions.done(row, store: app.store, folders: app.folders, watching: app.watching, today: today))
        #expect(app.store.standingWatch(watch.id)?.state == .on)
        #expect(app.store.standingWatch(watch.id)?.unreadCount == 0)
        #expect(app.watching.revision > revBeforeDone)

        let revBeforeUndo = app.watching.revision
        undo()
        #expect(app.store.standingWatch(watch.id)?.state == .needsYou)
        #expect(app.store.standingWatch(watch.id)?.unreadCount == 1)
        #expect(app.store.watchEvent(ev.id)?.doneAt == nil)
        #expect(app.watching.revision > revBeforeUndo)

        // WatchDesk helper path used by WatchUpdateCardRow markDone/Undo.
        let prevDone = app.store.watchEvent(ev.id)?.doneAt
        let prevRead = app.store.watchEvent(ev.id)?.readAt
        app.watching.markDone(ev.id, now: .now, zone: .gmt)
        #expect(app.store.standingWatch(watch.id)?.state == .on)
        app.watching.setEventDone(ev.id, doneAt: prevDone, readAt: prevRead, now: .now, zone: .gmt)
        #expect(app.store.standingWatch(watch.id)?.state == .needsYou)
    }

    @Test func parseAddInputMatchesSharedVectors() throws {
        let https = try #require(WatchUiRules.parseAddInput("https://kestrel.example/log/winter-build-log?utm_source=chat"))
        #expect(https.url == "https://kestrel.example/log/winter-build-log" && https.query.isEmpty && !https.isEntity)

        let bare = try #require(WatchUiRules.parseAddInput("northline.example/releases"))
        #expect(bare.url == "https://northline.example/releases" && bare.query.isEmpty && !bare.isEntity)

        let topic = try #require(WatchUiRules.parseAddInput("EU right-to-repair battery rules"))
        #expect(topic.url.isEmpty && topic.query == "EU right-to-repair battery rules" && !topic.isEntity)

        let flight = try #require(WatchUiRules.parseAddInput("Flight NV 412"))
        #expect(flight.url.isEmpty && flight.query == "Flight NV 412" && flight.isEntity)

        let match = try #require(WatchUiRules.parseAddInput("Harbour Wolves vs Cedar City"))
        #expect(match.url.isEmpty && match.query == "Harbour Wolves vs Cedar City" && match.isEntity)

        let nonFlight = try #require(WatchUiRules.parseAddInput("in 2027"))
        #expect(!nonFlight.isEntity && nonFlight.url.isEmpty)

        let localHost = try #require(WatchUiRules.parseAddInput("localhost.local"))
        #expect(localHost.url.isEmpty && localHost.query == "localhost.local")
    }

    @Test func watchActionGroupsByDueDay() {
        let today = Day("2027-01-10")!
        func row(_ id: String, due: Day?) -> ActionInput {
            ActionInput(id: id, kind: .watchAction, title: id, fromKind: "Watch", fromName: "Kestrel", at: 0, dueDay: due, target: .standingWatch(watchId: UUID(), eventId: UUID(), url: "https://kestrel.example/log"))
        }
        let board = ActionRules.build([
            row("nil", due: nil),
            row("past", due: today.plus(days: -1)),
            row("today", due: today),
            row("tomorrow", due: today.plus(days: 1)),
            row("later", due: today.plus(days: 5)),
        ], today: today)
        let byId = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0.group) })
        #expect(byId["nil"] == .today)
        #expect(byId["past"] == .overdue)
        #expect(byId["today"] == .today)
        #expect(byId["tomorrow"] == .tomorrow)
        #expect(byId["later"] == .later)
    }

    @Test func replaceOfficialUrlRevivesEndedGoneWatchAndPollsNewUrl() async throws {
        actor UrlLog {
            var urls: [String] = []
            func record(_ url: String) { urls.append(url) }
        }

        let oldUrl = "https://old-kestrel.example/log"
        let oldFeed = "https://old-kestrel.example/feed.xml"
        let oldIndex = "https://old-kestrel.example/index"
        let newUrl = "https://new-kestrel.example/status/log"
        let html = "<html><head><title>New Kestrel Status</title></head><body><main><h1>Status</h1><p>This replacement status page publishes Batch 2 build milestones, component arrival windows, packing updates, and dispatch schedules directly for subscribers. All historical notes have been archived at the previous address and future milestones will appear here.</p></main></body></html>"
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = .gmt
        let now = try #require(cal.date(from: DateComponents(year: 2027, month: 1, day: 10, hour: 12, minute: 0)))

        let (app, defaults) = try makeApp()
        let log = UrlLog()
        app.watching.checker = WatchCheck(defaults: defaults) { req in
            let u = req.url?.absoluteString ?? ""
            await log.record(u)
            if u == newUrl {
                return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data(html.utf8), contentType: "text/html", etag: "\"n1\"")
            }
            return WatchCheck.FetchOutcome(status: .gone, httpCode: 404, finalUrl: u)
        }

        let watch = StandingWatch(
            title: "Kestrel Log",
            goal: "Shipping delays",
            kind: .page,
            state: .ended,
            terminalReason: .gone,
            snoozedUntilDay: "2027-01-20",
            consecutiveFailures: 3,
            firstFailureAt: now.addingTimeInterval(-7200),
            fault: "gone",
            endedAt: now.addingTimeInterval(-3600)
        )
        app.store.context.insert(watch)
        app.store.context.insert(WatchSource(
            watchId: watch.id,
            slot: .official,
            kind: .page,
            url: oldUrl,
            discoveredFeedUrl: oldFeed,
            discoveredIndexUrl: oldIndex,
            state: .ended,
            consecutiveFailures: 3,
            firstFailureAt: now.addingTimeInterval(-7200),
            goneSinceDay: "2027-01-08",
            fault: "gone"
        ))
        app.store.context.insert(WatchSource(
            watchId: watch.id,
            slot: .feed,
            kind: .feed,
            url: oldFeed,
            state: .ended,
            fault: "gone"
        ))
        try app.store.context.save()

        await app.watching.replaceOfficialUrl(watch.id, url: newUrl, now: now)

        let polled = await log.urls
        #expect(polled.contains(newUrl))
        #expect(!polled.contains(oldUrl))
        #expect(!polled.contains(oldFeed))

        let revived = try #require(app.store.standingWatch(watch.id))
        #expect(revived.state == .on)
        #expect(revived.terminalReason == nil)
        #expect(revived.endedAt == nil)
        #expect(revived.snoozedUntilDay.isEmpty)
        #expect(revived.consecutiveFailures == 0)
        #expect(revived.firstFailureAt == nil)
        #expect(revived.lastSucceededAt == now)

        let sources = app.store.watchSources(for: watch.id)
        #expect(!sources.contains { $0.slot == .feed })
        let official = try #require(sources.first { $0.slot == .official })
        #expect(official.url == newUrl)
        #expect(official.discoveredFeedUrl.isEmpty)
        #expect(official.discoveredIndexUrl.isEmpty)
        #expect(official.consecutiveFailures == 0)
        #expect(official.firstFailureAt == nil)
        #expect(official.state == .on)
        #expect(official.goneSinceDay.isEmpty)
        #expect(official.fault.isEmpty)
        #expect(official.lastSucceededAt == now)

        // Cap enforcement blocks reviving an ended watch once active count reaches the limit.
        let (cappedApp, cappedDefaults) = try makeApp()
        let cappedLog = UrlLog()
        cappedApp.watching.checker = WatchCheck(defaults: cappedDefaults) { req in
            let u = req.url?.absoluteString ?? ""
            await cappedLog.record(u)
            return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data(html.utf8), contentType: "text/html")
        }
        for i in 0..<StandingWatchRules.maxActiveWatches {
            cappedApp.store.context.insert(StandingWatch(title: "Active \(i)", kind: .page, state: .on))
        }
        let ended = StandingWatch(title: "Ended", goal: "Delays", kind: .page, state: .ended, terminalReason: .gone, endedAt: now.addingTimeInterval(-3600))
        cappedApp.store.context.insert(ended)
        cappedApp.store.context.insert(WatchSource(watchId: ended.id, slot: .official, kind: .page, url: oldUrl, state: .ended, fault: "gone"))
        try cappedApp.store.context.save()

        await cappedApp.watching.replaceOfficialUrl(ended.id, url: newUrl, now: now)
        #expect(cappedApp.store.standingWatch(ended.id)?.state == .ended)
        #expect(cappedApp.store.standingWatch(ended.id)?.terminalReason == .gone)
        #expect(cappedApp.store.watchSources(for: ended.id).first { $0.slot == .official }?.url == oldUrl)
        #expect((await cappedLog.urls).isEmpty)
    }

    // MARK: Slice 3 entity status cards (#553)

    @Test func entityStatusCardNoteBackwardsCompatAndTerminalPresentation() throws {
        let facts = [
            WatchStatusFact(label: "Status", value: "Landed"),
            WatchStatusFact(label: "Café", value: "Müller Straße 東京 🚂"),
            WatchStatusFact(label: "Terminal", value: "Terminal 1"),
        ]
        let note = WatchUpdateNote(
            watchId: UUID().uuidString,
            eventId: UUID().uuidString,
            watchTitle: "Flight NV 412",
            goal: "Arrival",
            level: WatchEventLevel.ended.rawValue,
            title: "Flight NV 412 landed",
            quote: "Flight NV 412 landed at 17:42.",
            sourceKind: WatchEventSourceKind.external.rawValue,
            url: "https://northline.example/status/nv412",
            host: "northline.example",
            checkedAt: Date(timeIntervalSince1970: 1_799_000_000).ms,
            entityFacts: facts,
            terminalState: WatchTerminalReason.landed.rawValue,
            watchKind: StandingWatchType.entity.rawValue
        )
        let decoded = try #require(WatchUpdateNote.decode(note.encode()))
        #expect(decoded == note)
        #expect(decoded.plainProse(zone: .gmt).contains("Terminal: Terminal 1"))
        #expect(decoded.assistantSummary(zone: .gmt).contains("ENDED · LANDED"))
        #expect(decoded.assistantSummary(zone: .gmt).contains("Facts: Status: Landed"))

        // Legacy WatchUpdateNote JSON without Slice 3 fields decodes cleanly with empty defaults.
        let legacyJson = #"{"watchId":"w1","eventId":"e1","watchTitle":"Kestrel","title":"Update","quote":"Delayed","url":"https://kestrel.example/log"}"#
        let legacy = try #require(WatchUpdateNote.decode(legacyJson))
        #expect(legacy.entityFacts.isEmpty)
        #expect(legacy.terminalState.isEmpty)
        #expect(legacy.watchKind.isEmpty)

        // Facts alone without quote or URL still fall back to prose.
        let ungroundedWithFacts = WatchUpdateNote(
            watchId: UUID().uuidString,
            eventId: UUID().uuidString,
            watchTitle: "Flight NV 412",
            title: "Landed",
            entityFacts: [WatchStatusFact(label: "Status", value: "Landed")]
        )
        #expect(!ungroundedWithFacts.isGrounded)
        #expect(ungroundedWithFacts.shouldUseProseFallback)

        // Ended entity lamp is neutral hollow, never green/amber/red.
        #expect(WatchUiRules.lampTone(for: .ended) == .hollow)
        #expect(WatchUiRules.endedHeaderWord(terminalState: "landed") == "ENDED · LANDED")
        #expect(WatchUiRules.endedHeaderWord(terminalState: "final") == "ENDED · FINAL")
        #expect(WatchUiRules.endedHeaderWord(terminalState: "cancelled") == "ENDED · CANCELLED")
        #expect(WatchUiRules.endedHeaderWord(terminalState: "gone") == "ENDED")
        #expect(WatchUiRules.endedHeaderWord(terminalState: "stopped") == "ENDED")
        #expect(WatchUiRules.endedHeaderWord(terminalState: "") == "ENDED")

        #expect(WatchUiRules.entitySourceLine(sourceKind: "external", host: "") == "Public search summary")
        #expect(WatchUiRules.entitySourceLine(sourceKind: "external", host: "northline.example") == "Public search summary · northline.example")
        #expect(WatchUiRules.entitySourceLine(sourceKind: "official", host: "kestrel.example") == "Official · kestrel.example")
        #expect(WatchUiRules.entitySourceLine(sourceKind: "mail", host: "") == "Mail")

        // latestEntityStatus refuses stale facts across ended, auto-ended, archived, and post-watchAgain states.
        let t0 = Date(milliseconds: 1_798_786_800_000)
        let t1 = t0.addingTimeInterval(3_600)
        let t2 = t0.addingTimeInterval(7_200)
        let staleFacts = [WatchStatusFact(label: "Status", value: "Scheduled")]
        let landedFacts = [WatchStatusFact(label: "Status", value: "Landed")]
        let delayedFacts = [WatchStatusFact(label: "Status", value: "Delayed")]
        #expect(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .ended,
            terminalReason: .landed,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.fyi, staleFacts, t0)]
        ) == nil)
        // Timeout auto-end (terminalReason == nil) never resurrects pre-end FYI facts.
        #expect(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .ended,
            terminalReason: nil,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.ended, [], t1), (.fyi, staleFacts, t0)]
        ) == nil)
        // Archived watch falls back only to newest .ended event facts.
        #expect(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .archived,
            terminalReason: .landed,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.ended, [], t1), (.fyi, staleFacts, t0)]
        ) == nil)
        let archivedEnded = try #require(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .archived,
            terminalReason: .landed,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.ended, landedFacts, t1), (.fyi, staleFacts, t0)]
        ))
        #expect(archivedEnded.facts == landedFacts)
        #expect(archivedEnded.checkedAt == t1)
        // Earlier lifecycle .ended facts do not leak into a later fact-free auto-end.
        #expect(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .ended,
            terminalReason: nil,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.ended, [], t2), (.fyi, staleFacts, t1), (.ended, landedFacts, t0)]
        ) == nil)
        // After watchAgain clears watchFacts, active watch ignores prior .ended and pre-end facts.
        #expect(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .on,
            terminalReason: nil,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.ended, landedFacts, t1), (.fyi, staleFacts, t0)]
        ) == nil)
        #expect(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .on,
            terminalReason: nil,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.fyi, landedFacts, t1), (.ended, landedFacts, t1)]
        ) == nil)
        let resumed = try #require(WatchUiRules.latestEntityStatus(
            kind: .entity,
            state: .on,
            terminalReason: nil,
            watchFacts: [],
            watchStatusCheckedAt: nil,
            events: [(.fyi, delayedFacts, t2), (.ended, landedFacts, t1)]
        ))
        #expect(resumed.facts == delayedFacts)
        #expect(resumed.checkedAt == t2)
        #expect(WatchUiRules.latestEntityStatus(
            kind: .page,
            state: .on,
            terminalReason: nil,
            watchFacts: staleFacts,
            watchStatusCheckedAt: t0,
            events: [(.fyi, staleFacts, t0)]
        ) == nil)

        // seedUpdateCardIfMissing populates entityFacts, terminalState, and watchKind on ended entity events.
        let (app, _) = try makeApp()
        let watch = StandingWatch(
            title: "Flight NV 412",
            goal: "Arrival",
            kind: .entity,
            state: .ended,
            terminalReason: .landed,
            statusFacts: facts,
            statusCheckedAt: t0
        )
        let ev = WatchEvent(
            watchId: watch.id,
            sourceKind: WatchEventSourceKind.external.rawValue,
            level: .ended,
            title: "Flight NV 412 landed",
            quote: "Flight NV 412 landed at 17:42.",
            url: "https://northline.example/status/nv412",
            checkedAt: t0,
            dedupeKey: "ended:\(watch.id.uuidString.lowercased()):landed",
            statusFacts: facts
        )
        let chat = Chat(title: "NV 412", system: "System")
        app.store.context.insert(watch)
        app.store.context.insert(ev)
        app.store.context.insert(chat)
        try app.store.context.save()

        app.watching.seedUpdateCardIfMissing(ev, watch: watch, into: chat)
        let cardEntry = try #require(chat.entries.first { $0.kind == .watchUpdate })
        let cardNote = try #require(WatchUpdateNote.decode(cardEntry.text))
        #expect(cardNote.entityFacts == facts)
        #expect(cardNote.terminalState == "landed")
        #expect(cardNote.watchKind == "entity")

        // Dynamically verify shared watch-ui.json entityStatusCard vectors once merged.
        if let block = try vectors("watch-ui")["entityStatusCard"] {
            for c in block["endedLampWords"]?.items ?? [] {
                #expect(WatchUiRules.endedHeaderWord(terminalState: c["terminalState"]?.text ?? "") == c["expect"]?.text)
            }
            for c in block["sourceLines"]?.items ?? [] {
                #expect(WatchUiRules.entitySourceLine(sourceKind: c["sourceKind"]?.text ?? "", host: c["host"]?.text ?? "") == c["expect"]?.text)
            }
        }
    }
}

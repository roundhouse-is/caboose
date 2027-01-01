import Foundation

/// Agent tool for standing watches ("Keep an eye on").
/// Defaults to Asks first (`WATCH · DRAFT`, 0 background checks until Start watching).
/// Honors ADR 0003 Auto mode and Always for this tool by starting immediately with an Undo receipt card.
/// Removed from Temporary chats via `Tools.saved`.
nonisolated enum WatchTool {
    static let name = "watch"
    static let label = "Keep an eye on"
    static let icon = "eye"

    static let description = "Keep an eye on a web page, blog, news topic, flight, or game. Call this when the user asks to watch, follow, monitor, or keep an eye on something over time. Never say Caboose cannot watch pages when web reading or search is available. The app draws a draft card and asks first by default (or starts with Undo in Auto mode). URL-only asks check only that page unless include_external_news is true. For flights and games, promise day or event-window checks only, never live gate or baggage-belt alerts. Never send emails, submit forms, or take external actions."

    static let schema: JSON = {
        let props = JSON.obj(
            ("title", .obj(("type", .string("string")), ("description", .string("Short name for what to watch")))),
            ("goal", .obj(("type", .string("string")), ("description", .string("What changes matter to the user")))),
            ("url", .obj(("type", .string("string")), ("description", .string("Official web page URL to watch, only when given by the user or a source in this chat")))),
            ("query", .obj(("type", .string("string")), ("description", .string("Public web search query for a topic, flight, game, or optional external news slot")))),
            ("include_external_news", .obj(("type", .string("boolean")), ("description", .string("True only when the user asked for external news or coverage alongside a URL")))),
            ("is_entity", .obj(("type", .string("boolean")), ("description", .string("True for a flight, game, match, or scheduled event with a natural end")))),
            ("event_at", .obj(("type", .string("string")), ("description", .string("Optional scheduled start time, local ISO like 2027-01-12T18:00")))),
            ("event_end_at", .obj(("type", .string("string")), ("description", .string("Optional scheduled end time, local ISO like 2027-01-12T20:00"))))
        )
        return .obj(("type", .string("object")), ("properties", props), ("required", .array([.string("title")])))
    }()

    static let tool = Tool(
        name: name,
        label: label,
        icon: icon,
        description: description,
        usual: .ask,
        parameters: [],
        plans: true,
        ask: { a in
            let title = a.text("title")
            return title.isEmpty ? "Start a standing watch" : "Keep an eye on \(title)"
        },
        schema: schema
    ) { a, c in
        try await c.watch(a, c)
    }
}

extension ChatModel {
    /// Runs one `watch` tool call using `StandingWatchRules.planStart` and emits a dedicated
    /// `.watchDraft` client card (never `ui_show`), or plain prose for temporary chats / overlap / blockers.
    func watchAction(
        _ a: Arguments,
        found: (@MainActor () async -> FoundLinks.Known)? = nil,
        _ acted: @MainActor () -> Void = {}
    ) async -> String {
        if temporary {
            return StandingWatchRules.tempChatRefusal
        }
        let title = a.text("title").trimmingCharacters(in: .whitespacesAndNewlines)
        let goal = a.text("goal").trimmingCharacters(in: .whitespacesAndNewlines)
        let rawUrl = a.text("url").trimmingCharacters(in: .whitespacesAndNewlines)
        let query = a.text("query").trimmingCharacters(in: .whitespacesAndNewlines)
        let includeExternal = a.yes("include_external_news")
        let isEntity = a.yes("is_entity")
        let eventAt = When.date(a.text("event_at"))
        let eventEndAt = When.date(a.text("event_end_at"))

        var verifiedUrl = ""
        if !rawUrl.isEmpty {
            let known = if let found { await found() } else { await foundLinks() }
            guard let matched = ShopLinks.given(rawUrl, known)?.url else {
                return "Nothing was drafted: no message, search, or page in this chat gave that web address. Ask the user for the link, or watch it as a topic query."
            }
            verifiedUrl = StandingWatchRules.cleanUrl(matched)
        }

        if verifiedUrl.isEmpty && query.isEmpty && title.isEmpty {
            return "Nothing was drafted: ask the user what page, topic, flight, or game to watch."
        }

        let existingTracker = app.watching.existingTracker(for: title, url: verifiedUrl)
        let autoMode = app.settings.autoMode
        let toolAlways = app.settings.level(WatchTool.tool) == .auto
        let capsAllowsWeb = app.caps.tools
        let modelsLoaded = app.list != nil

        let created = app.watching.createWatch(
            title: title,
            goal: goal,
            url: verifiedUrl,
            query: query,
            includeExternalNews: includeExternal,
            isEntity: isEntity,
            origin: .chat,
            autoMode: autoMode,
            toolAlways: toolAlways,
            temporaryChat: temporary,
            capsAllowsWeb: capsAllowsWeb,
            modelsLoaded: modelsLoaded,
            existingFolderTracker: existingTracker,
            chatId: chat?.id,
            folderId: about,
            eventAt: eventAt,
            eventEndAt: eventEndAt
        )

        switch created {
        case .blocked(let plan):
            switch plan {
            case .tempChatProse(let message):
                return message
            case .linkExistingTracker(_, let message):
                return message
            case .blockedByCapability(let blocker):
                return blocker
            case .capReached(let limit):
                return "You already have \(limit) active watches. Pause or stop one in Timetable before adding another."
            case .ready:
                return "Could not draft the watch right now."
            }

        case .created(let watchId, let consent):
            guard let watch = app.watching.watch(watchId) else {
                return "Could not draft the watch right now."
            }
            let startNow = consent != .draftAskFirst
            if startNow {
                await app.watching.establishBaseline(watchId)
                acted()
            }
            let srcs = app.watching.sources(of: watchId)
            let official = srcs.first { $0.slot == .official }
            let feed = srcs.first { $0.slot == .feed }
            let external = srcs.first { $0.slot == .external }
            let note = WatchDraftNote(
                watchId: watch.id.uuidString,
                title: watch.title,
                goal: watch.goal,
                kind: watch.kindName,
                url: official?.url ?? "",
                query: external?.query ?? "",
                discoveredFeedUrl: official?.discoveredFeedUrl ?? (feed?.kind == .feed ? feed?.url ?? "" : ""),
                discoveredIndexUrl: official?.discoveredIndexUrl ?? (feed?.kind == .index ? feed?.url ?? "" : ""),
                externalEnabled: watch.externalEnabled || (external != nil && official == nil),
                notifyMode: watch.notifyModeName,
                followUpMode: watch.followUpModeName,
                state: startNow ? "watching" : "draft",
                autoMode: startNow && (autoMode || toolAlways),
                at: Date.now.ms
            )
            readShopCards.append((.watchDraft, note.encode()))

            if startNow {
                let how = autoMode ? "auto mode" : "always allowed"
                return "Started watching \"\(watch.title)\" (\(how)). An Undo card is shown in this chat. "
                    + StandingWatchRules.cadenceDisclaimer
            }
            return "A watch draft card for \"\(watch.title)\" is shown in this chat. Zero background checks run until the user taps Start watching. "
                + StandingWatchRules.cadenceDisclaimer
        }
    }
}

extension WatchDesk {
    /// Checks overlap rule against existing mail-tracked orders, parcels, or bookings so Caboose
    /// links to them instead of scraping a duplicate page.
    func existingTracker(for title: String, url: String) -> String? {
        let lowTitle = title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let lowHost = WatchLinks.hostLabel(url)
        for (folder, page) in app.store.orderPages() where folder.state == .kept {
            let name = folder.shown.lowercased()
            if !lowTitle.isEmpty && (name == lowTitle || (lowTitle.count >= 6 && name.contains(lowTitle))) {
                return "Your shopping (\(folder.shown))"
            }
            if !lowHost.isEmpty {
                let shopLower = page.shop.lowercased()
                let senderDomain = Providers.domain(page.sender).lowercased()
                if (!senderDomain.isEmpty && (lowHost == senderDomain || lowHost.hasSuffix("." + senderDomain)))
                    || (!shopLower.isEmpty && (lowHost.contains(shopLower) || shopLower.contains(lowHost))) {
                    return "Your shopping (\(folder.shown))"
                }
            }
        }
        for p in app.parcels.all {
            let label = p.number.lowercased()
            if !lowTitle.isEmpty && !label.isEmpty && lowTitle.contains(label) {
                return "ParcelWatch (\(p.number))"
            }
        }
        return nil
    }

    func markNotified(_ eventIds: [UUID], at now: Date = .now) {
        var changed = false
        for id in eventIds {
            if let ev = app.store.watchEvent(id), ev.notifiedAt == nil {
                ev.notifiedAt = now
                changed = true
            }
        }
        if changed {
            try? app.store.context.save()
            bump()
        }
    }

    /// Updates editable fields on a draft or active watch (goal, official URL, external search toggle/query,
    /// notification policy, follow-up mode). Health-linked watches never enable external web search.
    func updateSettings(
        _ id: UUID,
        title: String? = nil,
        goal: String,
        url: String,
        externalEnabled: Bool,
        query: String,
        notifyMode: WatchNotifyMode,
        followUpMode: WatchFollowUpMode,
        now: Date = .now
    ) {
        guard let watch = app.store.standingWatch(id) else { return }
        let isHealth = watch.folderId.flatMap(app.store.folder)?.isHealth == true
        let cleanTitle = (title ?? watch.title).trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanUrl = url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "" : StandingWatchRules.cleanUrl(Web.whole(url))
        let allowExternal = !isHealth && (externalEnabled || cleanUrl.isEmpty)
        let cleanQuery = allowExternal
            ? String((query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? StandingWatchRules.buildSearchQuery(title: cleanTitle, goal: goal) : query.trimmingCharacters(in: .whitespacesAndNewlines)).prefix(StandingWatchRules.maxQueryChars))
            : ""

        if !cleanTitle.isEmpty { watch.title = cleanTitle }
        watch.goal = goal.trimmingCharacters(in: .whitespacesAndNewlines)
        watch.notifyMode = notifyMode
        let isPrivateUrl = !cleanUrl.isEmpty && !PageReading.isPublic(cleanUrl)
        watch.followUpMode = (isHealth || isPrivateUrl) ? .report : followUpMode
        watch.externalEnabled = allowExternal && !cleanUrl.isEmpty
        if watch.kind != .entity {
            if !cleanUrl.isEmpty && allowExternal { watch.kind = .compound }
            else if !cleanUrl.isEmpty { watch.kind = .page }
            else { watch.kind = .topic }
        }
        watch.changedAt = now

        let existing = app.store.watchSources(for: id)
        if !cleanUrl.isEmpty {
            if let official = existing.first(where: { $0.slot == .official }) {
                if StandingWatchRules.canonicalUrl(cleanUrl) != official.canonicalUrl {
                    official.url = cleanUrl
                    official.canonicalUrl = StandingWatchRules.canonicalUrl(cleanUrl)
                    official.host = URL(string: cleanUrl)?.host?.lowercased() ?? ""
                    official.etag = ""
                    official.modified = ""
                    official.contentHash = ""
                    official.sectionHashesData = Data()
                    official.localSnapshotData = Data()
                    official.state = .on
                    official.goneSinceDay = ""
                    official.fault = ""
                }
            } else {
                app.store.context.insert(WatchSource(watchId: id, slot: .official, kind: .page, url: cleanUrl))
            }
        } else {
            for s in existing where s.slot == .official || s.slot == .feed { app.store.context.delete(s) }
        }

        if allowExternal && !cleanQuery.isEmpty {
            if let ext = existing.first(where: { $0.slot == .external }) {
                ext.query = cleanQuery
                if ext.state == .ended { ext.state = .on }
            } else {
                app.store.context.insert(WatchSource(watchId: id, slot: .external, kind: .search, query: cleanQuery))
            }
        } else {
            for s in existing where s.slot == .external { app.store.context.delete(s) }
        }

        try? app.store.context.save()
        bump()
    }

    @discardableResult
    func continueSearchOnly(_ id: UUID, now: Date = .now) -> () -> Void {
        guard let watch = app.store.standingWatch(id) else { return {} }
        let prevKind = watch.kind
        let prevExternal = watch.externalEnabled
        let removed = app.store.watchSources(for: id).filter { $0.slot == .official || $0.slot == .feed }.map {
            (slot: $0.slot, kind: $0.kind, url: $0.url, query: $0.query, feed: $0.discoveredFeedUrl, index: $0.discoveredIndexUrl, state: $0.state, fault: $0.fault)
        }
        for s in app.store.watchSources(for: id) where s.slot == .official || s.slot == .feed {
            app.store.context.delete(s)
        }
        watch.kind = .topic
        watch.externalEnabled = false
        watch.changedAt = now
        try? app.store.context.save()
        bump()
        recheckSchedule(now: now)
        return { [weak self] in
            guard let self, let w = self.app.store.standingWatch(id) else { return }
            for item in removed {
                self.app.store.context.insert(WatchSource(watchId: id, slot: item.slot, kind: item.kind, url: item.url, query: item.query, discoveredFeedUrl: item.feed, discoveredIndexUrl: item.index, state: item.state, fault: item.fault))
            }
            w.kind = prevKind
            w.externalEnabled = prevExternal
            w.changedAt = .now
            try? self.app.store.context.save()
            self.bump()
            self.recheckSchedule()
        }
    }

    @discardableResult
    func watchAgain(_ id: UUID, now: Date = .now, zone: TimeZone = .current) -> Bool {
        guard let watch = app.store.standingWatch(id) else { return false }
        if !watch.state.countsTowardCap && !StandingWatchRules.canAddWatch(activeCount: activeCount) {
            return false
        }
        watch.terminalReason = nil
        watch.endedAt = nil
        watch.snoozedUntilDay = ""
        watch.statusFacts = []
        watch.statusCheckedAt = nil
        watch.state = .on
        watch.changedAt = now
        for s in app.store.watchSources(for: id) where s.state == .ended {
            s.state = .on
            s.goneSinceDay = ""
            s.fault = ""
        }
        try? app.store.context.save()
        bump()
        recheckSchedule(now: now, zone: zone)
        return true
    }

    func replaceOfficialUrl(_ id: UUID, url: String, now: Date = .now) async {
        guard !url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let watch = app.store.standingWatch(id) else { return }
        if !watch.state.countsTowardCap && !StandingWatchRules.canAddWatch(activeCount: activeCount) {
            return
        }
        let srcs = app.store.watchSources(for: id)
        let ext = srcs.first { $0.slot == .external }
        updateSettings(
            id,
            title: watch.title,
            goal: watch.goal,
            url: url,
            externalEnabled: watch.externalEnabled || ext != nil,
            query: ext?.query ?? "",
            notifyMode: watch.notifyMode,
            followUpMode: watch.followUpMode,
            now: now
        )
        watch.state = .reading
        watch.terminalReason = nil
        watch.endedAt = nil
        watch.snoozedUntilDay = ""
        watch.statusFacts = []
        watch.statusCheckedAt = nil
        watch.consecutiveFailures = 0
        watch.firstFailureAt = nil
        watch.fault = ""
        watch.changedAt = now
        let updatedSources = app.store.watchSources(for: id)
        if let official = updatedSources.first(where: { $0.slot == .official }) {
            official.discoveredFeedUrl = ""
            official.discoveredIndexUrl = ""
            official.consecutiveFailures = 0
            official.firstFailureAt = nil
            official.state = .on
            official.goneSinceDay = ""
            official.fault = ""
        }
        for s in updatedSources where s.slot == .feed {
            app.store.context.delete(s)
        }
        try? app.store.context.save()
        bump()
        recheckSchedule(now: now)
        await checkWatch(id, onOpen: true, now: now)
    }

    func checkNow(_ id: UUID, now: Date = .now, zone: TimeZone = .current) async {
        await checkWatch(id, onOpen: true, now: now, zone: zone)
    }

    func isPartialFailure(_ id: UUID) -> Bool {
        if let cached = lastPartialSourceFailure[id] { return cached }
        guard let watch = app.store.standingWatch(id) else { return false }
        let snapshots = app.store.watchSources(for: id).map {
            StandingWatchRules.SourceSnapshot(slot: $0.slot, state: $0.state, consecutiveFailures: $0.consecutiveFailures, firstFailureAt: $0.firstFailureAt)
        }
        return StandingWatchRules.aggregateState(
            watchType: watch.kind,
            current: watch.state,
            snoozedUntilDay: watch.snoozedUntilDay,
            today: Day(.now, .current),
            sources: snapshots,
            hasUnreadAction: false,
            hasUnreadFyi: false,
            terminalReason: watch.terminalReason,
            eventEndAt: watch.eventEndAt,
            now: .now
        ).partialSourceFailure
    }

    func undoStop(watchId: UUID, restore: () -> Void) {
        restore()
    }

    func removeDraft(_ id: UUID) {
        app.store.deleteStandingWatch(id)
        try? app.store.context.save()
        bump()
        recheckSchedule()
    }

    /// Creates or opens a dedicated chat thread anchored to `watch`, seeded with the watch goal and
    /// latest verified update (never raw HTML), and saves `watch.chatId`.
    @discardableResult
    func openChatThread(for watchId: UUID, event: WatchEvent? = nil, router: Router) -> ChatModel? {
        guard let watch = app.store.standingWatch(watchId) else { return nil }
        if let existingId = watch.chatId, let existingChat = app.store.chat(existingId.uuidString), existingChat != router.deleted {
            if let event, event.level != .baseline {
                seedUpdateCardIfMissing(event, watch: watch, into: existingChat)
            }
            router.open(existingChat)
            return router.now
        }

        let newChatModel = ChatModel(app)
        let title = String(watch.title.prefix(48))
        let seededSystem = newChatModel.system(watch.title)
        let newChat = Chat(title: title.isEmpty ? "Watch" : title, system: seededSystem)
        app.store.context.insert(newChat)
        if let fid = watch.folderId { FolderChats.mark(newChat.id, fid, app.links) }
        watch.chatId = newChat.id
        watch.changedAt = .now

        let chosen = event ?? app.store.watchEvents(for: watchId).first { $0.level != .baseline }
        if let chosen {
            seedUpdateCardIfMissing(chosen, watch: watch, into: newChat)
        } else {
            let srcs = app.store.watchSources(for: watchId)
            let official = srcs.first { $0.slot == .official }
            let external = srcs.first { $0.slot == .external }
            let draft = WatchDraftNote(
                watchId: watch.id.uuidString,
                title: watch.title,
                goal: watch.goal,
                kind: watch.kindName,
                url: official?.url ?? "",
                query: external?.query ?? "",
                externalEnabled: watch.externalEnabled,
                notifyMode: watch.notifyModeName,
                followUpMode: watch.followUpModeName,
                state: watch.state == .draft ? "draft" : "watching",
                at: Date.now.ms
            )
            let entry = Entry(order: 0, role: .system, kind: .watchDraft, text: draft.encode())
            app.store.context.insert(entry)
            entry.chat = newChat
        }

        try? app.store.context.save()
        bump()
        router.open(newChat)
        return router.now
    }

    func seedUpdateCardIfMissing(_ event: WatchEvent, watch: StandingWatch, into chat: Chat) {
        let alreadySeeded = chat.entries.contains { e in
            e.kind == .watchUpdate && WatchUpdateNote.decode(e.text)?.eventId == event.id.uuidString
        }
        guard !alreadySeeded else { return }
        let dedupSuffix = event.dedupeKey.split(separator: ":").last.map { String($0).lowercased() } ?? ""
        let terminalState: String
        if event.level == .ended {
            if let reason = WatchTerminalReason(rawValue: dedupSuffix), reason.isEntityEnded {
                terminalState = reason.rawValue
            } else if watch.kind == .entity, let reason = watch.terminalReason, reason.isEntityEnded {
                terminalState = reason.rawValue
            } else {
                terminalState = watch.terminalReason?.rawValue ?? ""
            }
        } else {
            terminalState = ""
        }
        let note = WatchUpdateNote(
            watchId: watch.id.uuidString,
            eventId: event.id.uuidString,
            watchTitle: watch.title,
            goal: watch.goal,
            level: event.levelName,
            title: event.title,
            summary: event.summary,
            quote: event.quote,
            actionQuote: event.actionQuote,
            sourceKind: event.sourceKind,
            url: event.url,
            host: event.host,
            pageDate: event.pageDate,
            dueDay: event.dueDay,
            checkedAt: event.checkedAt.ms,
            state: event.doneAt != nil ? "done" : "open",
            followUpNote: event.followUp?.costLine ?? "",
            followUpActionUrl: event.followUp?.actionUrl ?? "",
            followUpActionLabel: event.followUp?.actionLabel ?? "",
            followUpDueDay: event.followUp?.suggestedDueDay ?? "",
            draftTo: event.followUp?.draft?.to ?? "",
            draftSubject: event.followUp?.draft?.subject ?? "",
            draftBody: event.followUp?.draft?.body ?? "",
            entityFacts: event.statusFacts,
            terminalState: terminalState,
            watchKind: watch.kindName
        )
        let entry = Entry(order: (chat.ordered.last?.order ?? -1) + 1, role: .system, kind: .watchUpdate, text: note.encode())
        app.store.context.insert(entry)
        entry.chat = chat
        try? app.store.context.save()
    }

    /// Converts stored `StandingWatch` rows into pure `WatchUiRules.RowSummary` snapshots.
    func rowSummaries(now: Date = .now, zone: TimeZone = .current) -> [WatchUiRules.RowSummary] {
        app.store.allStandingWatches.map { w in
            let locked = healthLocked(w)
            let recent = app.store.watchEvents(for: w.id).first { $0.level != .baseline }
            let partial = isPartialFailure(w.id)
            let line: String
            if locked && app.lock.isShut {
                line = "Health watch. Unlock to view."
            } else if w.state == .new || w.state == .needsYou {
                line = recent?.title ?? WatchUiRules.statusDescription(state: w.state, snoozedUntilDay: w.snoozedUntilDay, terminalReason: w.terminalReason, partialFailure: partial)
            } else if w.state == .on {
                line = WatchUiRules.checkedLine(at: w.lastCheckedAt, now: now, zone: zone)
            } else {
                line = WatchUiRules.statusDescription(state: w.state, snoozedUntilDay: w.snoozedUntilDay, terminalReason: w.terminalReason, partialFailure: partial)
            }
            return WatchUiRules.RowSummary(
                id: w.id,
                title: locked && app.lock.isShut ? "Health watch" : w.title,
                goal: locked && app.lock.isShut ? "" : w.goal,
                kind: w.kind,
                state: w.state,
                unreadCount: w.unreadCount,
                lastCheckedAt: w.lastCheckedAt,
                snoozedUntilDay: w.snoozedUntilDay,
                terminalReason: w.terminalReason,
                primaryLine: line,
                healthLocked: locked,
                partialFailure: partial,
                createdAt: w.createdAt
            )
        }
    }

    func setDueReminder(watchId: UUID, eventId: UUID, day: Day, title: String) {
        WatchBell.setDueReminder(WatchBell.DueReminder(eventId: eventId.uuidString, watchId: watchId.uuidString, day: day.iso, title: title), defaults: app.defaults)
        bump()
    }

    func hasDueReminder(eventId: UUID) -> Bool {
        WatchBell.dueReminders(defaults: app.defaults).contains { $0.eventId == eventId.uuidString }
    }

    func removeDueReminder(eventId: UUID) {
        WatchBell.removeDueReminder(eventId: eventId.uuidString, defaults: app.defaults)
        bump()
    }

    /// Projects existing `PriceWatch` rows into unified `Watching` rows without duplicating engine or store.
    /// Excludes gift-idea own watches (which stay in `Your shopping`'s gift lists) and reports whether any exist.
    func priceRowSummaries(now: Date = .now, zone: TimeZone = .current) -> (rows: [WatchUiRules.RowSummary], hasGiftWatches: Bool) {
        let today = Day(now, zone)
        let shopping = app.store.shoppingFolder()
        let shoppingPaused = shopping?.1.paused == true
        let gifts = shopping.map { app.store.shopGifts(for: $0.0.id) } ?? []
        let ofGifts = Set(gifts.filter { $0.state == ShopGift.idea && GiftLook.of($0.look).own }.compactMap(\.watchId))
        let openDealWatchIds = Set(
            ShopDesk.told(app.store, app.store.openDeals.filter { $0.laterUntil.isEmpty || $0.laterUntil <= today.iso })
                .map(\.watch.id)
        )
        let askedAlertPageIds = Set(app.store.allShopAlerts.filter { $0.state == "asked" }.compactMap(\.watchId))
        let searchOn = app.shop.canSearch

        var out: [WatchUiRules.RowSummary] = []
        for w in app.store.priceWatches where !ofGifts.contains(w.id) {
            let s = WatchState(app.store, w, today: today)
            let live = app.shop.watchLive[w.id] != nil
            let shows = s.shows(live: live, searchOn: searchOn)
            let allRobotsOrClosed = !s.on.isEmpty && s.on.allSatisfy { $0.fault == "robots" || Closed.isClosed($0.host) }
            let hasAskedAlert = s.on.contains { askedAlertPageIds.contains($0.id) }
            let lastChecked = s.on.compactMap(\.checkedAt).max()
            var hasFault = false
            var line = ""

            switch shows {
            case .looking:
                line = "Checking shops..."
            case .items:
                if s.on.count == 1, !allRobotsOrClosed {
                    let pageFault = WatchFaults.page(s.on[0], zone: zone)
                    if !pageFault.isEmpty {
                        hasFault = true
                        line = pageFault
                    }
                }
                if line.isEmpty {
                    let bestOffer = s.best.flatMap { s.latest($0) }.flatMap { $0.sold ? nil : $0 }
                    let lowCents = s.on
                        .flatMap { s.record[$0.id] ?? [] }
                        .filter { !$0.sold && $0.currency == s.currency }
                        .map(\.cents)
                        .min()
                    if let bestOffer {
                        let nowText = WatchState.money(bestOffer)
                        if let lowCents, lowCents < bestOffer.cents {
                            line = "\(nowText) · Low: \(WatchRules.money(lowCents, s.currency))"
                        } else {
                            line = s.row.isEmpty ? nowText : s.row
                        }
                    } else {
                        line = s.row
                    }
                }
            case .doubt, .silent, .off, .broad, .link:
                hasFault = true
                line = WatchFaults.row(s, searchOn: searchOn)
            case .none:
                line = WatchFaults.row(s, searchOn: searchOn)
            }

            out.append(WatchUiRules.projectPriceWatch(
                WatchUiRules.PriceWatchProjection(
                    id: w.id,
                    name: w.name,
                    state: w.state,
                    shoppingPaused: shoppingPaused,
                    hasOpenDeal: openDealWatchIds.contains(w.id),
                    hasAskedAlert: hasAskedAlert,
                    hasFault: hasFault,
                    allRobotsOrClosed: allRobotsOrClosed,
                    summaryLine: line,
                    lastCheckedAt: lastChecked,
                    createdAt: w.createdAt
                ),
                now: now,
                zone: zone
            ))
        }
        return (out, !ofGifts.isEmpty)
    }

    /// Unified rows combining standing watches (non-draft) and projected `PriceWatch` rows.
    func unifiedRowSummaries(now: Date = .now, zone: TimeZone = .current) -> (rows: [WatchUiRules.RowSummary], hasPriceWatches: Bool, hasGiftWatches: Bool) {
        let standing = rowSummaries(now: now, zone: zone).filter { $0.state != .draft }
        let prices = priceRowSummaries(now: now, zone: zone)
        return (standing + prices.rows, !prices.rows.isEmpty, prices.hasGiftWatches)
    }

    /// Makes `WatchDesk` deliverable notices route through `WatchBell`.
    func installNoticeHandler() {
        onNoticeEvents = { [weak self] events in
            guard let self else { return }
            _ = await WatchBell.deliver(events, desk: self, defaults: self.app.defaults)
        }
        onFlushNotices = { [weak self] now, zone in
            guard let self else { return }
            _ = await WatchBell.deliver([], desk: self, defaults: self.app.defaults, now: now, zone: zone)
        }
        onCheckInNotices = { [weak self] now, zone in
            guard let self else { return }
            _ = await WatchBell.deliverCheckIn(desk: self, defaults: self.app.defaults, now: now, zone: zone)
        }
    }
}

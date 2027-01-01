import SwiftUI

/// Compact `Watching` summary strip inside Timetable (between `Your turn` and `Runs`).
/// Hidden when there are zero non-draft watches. Shows only unread `NEW` (FYI) updates so
/// `ACTION`, `BLOCKED`, and `FAILED` rows never duplicate `Your turn` directly above.
struct TimetableWatchingSection: View {
    let onUndo: (String, @escaping () -> Void) -> Void
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var adding = false

    var body: some View {
        let _ = app.watching.revision
        let _ = app.shop.revision
        let _ = app.lock.revision
        let unified = app.watching.unifiedRowSummaries()
        let strip = WatchUiRules.stripSummary(unified.rows)

        if strip.totalCount > 0 {
            VStack(alignment: .leading, spacing: 10) {
                let heading = strip.unreadNewCount > 0 ? "Watching · \(strip.unreadNewCount) new" : "Watching"
                Stencil(heading)
                    .padding(.top, 20)
                    .accessibilityAddTraits(.isHeader)

                ForEach(strip.newRows.prefix(2)) { row in
                    Button {
                        router.path.append(row.isPrice ? .watch(row.id) : .standingWatch(row.id))
                    } label: {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            WatchLamp(tone: .green).firstLine(of: .body)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(row.title)
                                    .voice(.strong)
                                    .fixedSize(horizontal: false, vertical: true)
                                Text("NEW · \(row.typeLabel) · \(row.primaryLine)")
                                    .voice(.small, Ink.soft)
                                    .lineLimit(type.isAccessibilitySize ? 3 : 2)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            Image(systemName: "chevron.right")
                                .font(.caption.bold())
                                .foregroundStyle(Ink.faint)
                                .accessibilityHidden(true)
                        }
                        .frame(minHeight: 44)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }

                if !strip.countLine.isEmpty {
                    Text(strip.countLine)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                ActionPair {
                    Button("Add a watch") { adding = true }
                        .buttonStyle(OutlineButton())
                } main: {
                    Button(strip.allButtonLabel) { router.path.append(.allWatches(.all)) }
                        .buttonStyle(OutlineButton())
                }
            }
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
            .sheetUnderLock(isPresented: $adding) {
                AddWatchSheet { id, title, undo in
                    onUndo("Watching \(title)", undo)
                    router.path.append(.standingWatch(id))
                }
            }
        }
    }
}

/// Pushed `All watches` hub screen with normal-case navigation title and Back button.
/// Filter chips appear only when >5 watches or >1 type exist.
struct AllWatchesView: View {
    let initialFilter: WatchUiRules.WatchFilter
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var filter: WatchUiRules.WatchFilter
    @State private var pastExpanded = false
    @State private var adding = false
    @State private var menuOpen = false
    @State private var undoItem: YourTurnUndo?

    init(initialFilter: WatchUiRules.WatchFilter = .all) {
        self.initialFilter = initialFilter
        _filter = State(initialValue: initialFilter)
    }

    var body: some View {
        let _ = app.watching.revision
        let _ = app.shop.revision
        let _ = app.lock.revision
        let unified = app.watching.unifiedRowSummaries()
        let allRows = unified.rows
        let types = Set(allRows.filter { !$0.isPrice }.map(\.kind))
        let hasPrices = unified.hasPriceWatches
        let showChips = WatchUiRules.showsFilterChips(totalWatches: allRows.count, types: types, hasPriceWatches: hasPrices)
        let grouped = WatchUiRules.groupRows(allRows, filter: showChips ? filter : .all)
        let shoppingId = app.store.shoppingFolder()?.0.id

        List {
            if allRows.isEmpty && !unified.hasGiftWatches {
                emptyState
            } else {
                if app.watching.allPaused {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        WatchLamp(tone: .hollow).firstLine(of: .body)
                        Text("All watches are paused.")
                            .voice(.small, Ink.soft)
                        Spacer(minLength: 8)
                        Button("Resume all") { setAllPaused(false) }
                            .buttonStyle(WordButton(color: Ink.redText))
                    }
                    .plainRow()
                    .listRowSeparator(.hidden)
                }

                if showChips {
                    Wrap(gap: 8) {
                        ForEach(WatchUiRules.WatchFilter.allCases) { f in
                            Chip(text: f.label, on: filter == f) { filter = f }
                        }
                    }
                    .padding(.vertical, 6)
                    .plainRow()
                    .listRowSeparator(.hidden)
                }

                if grouped.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(filter == .prices && unified.hasGiftWatches
                             ? "Gift idea watches stay in Your shopping."
                             : (filter == .prices ? "No price watches yet." : "No watches in this view."))
                            .voice(.body, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                        if filter == .prices, let shoppingId {
                            Button("Open Your shopping") { router.path.append(.folder(shoppingId)) }
                                .buttonStyle(OutlineButton())
                        }
                    }
                    .plainRow()
                    .listRowSeparator(.hidden)
                } else {
                    ForEach(grouped, id: \.group.id) { section in
                        if section.group == .pausedAndPast {
                            let expanded = pastExpanded || filter == .ended || filter == .prices
                            Button {
                                pastExpanded.toggle()
                            } label: {
                                HStack(spacing: 8) {
                                    Stencil("\(section.group.title) · \(section.rows.count)", Ink.soft)
                                    Spacer(minLength: 8)
                                    Image(systemName: expanded ? "chevron.up" : "chevron.down")
                                        .font(.caption.bold())
                                        .foregroundStyle(Ink.soft)
                                        .accessibilityHidden(true)
                                }
                                .frame(minHeight: 44)
                                .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                            .padding(.top, 12)
                            .accessibilityValue(expanded ? "Expanded" : "Collapsed")
                            .plainRow()
                            .listRowSeparator(.hidden)

                            if expanded {
                                ForEach(section.rows) { row in
                                    watchRow(row)
                                }
                            }
                        } else {
                            Stencil("\(section.group.title) · \(section.rows.count)", section.group == .needsYou ? Ink.amberText : Ink.soft)
                                .padding(.top, 12)
                                .accessibilityAddTraits(.isHeader)
                                .plainRow()
                                .listRowSeparator(.hidden)
                            ForEach(section.rows) { row in
                                watchRow(row)
                            }
                        }
                    }
                }

                if filter == .prices || unified.hasGiftWatches, let shoppingId, !grouped.isEmpty || (!showChips && unified.hasGiftWatches) {
                    VStack(alignment: .leading, spacing: 6) {
                        if unified.hasGiftWatches {
                            Text("Gift idea watches stay in Your shopping.")
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        Button("Open Your shopping") { router.path.append(.folder(shoppingId)) }
                            .buttonStyle(OutlineButton())
                    }
                    .padding(.top, 8)
                    .plainRow()
                    .listRowSeparator(.hidden)
                }

                Button("Add a watch") { adding = true }
                    .buttonStyle(MainButton())
                    .padding(.top, 12)
                    .plainRow()
                    .listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .grounded()
        .navigationTitle("All watches")
        .toolbarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("More", systemImage: "ellipsis.circle") { menuOpen = true }
                    .tint(Ink.text)
                    .accessibilityLabel("Watches menu")
            }
        }
        .choices($menuOpen, "Watches") {
            var items = [
                Choice(label: "Add a watch", icon: "plus") { adding = true },
                Choice(label: app.watching.allPaused ? "Resume all watches" : "Pause all watches", icon: app.watching.allPaused ? "play" : "pause") {
                    setAllPaused(!app.watching.allPaused)
                },
            ]
            if let shopId = app.store.shoppingFolder()?.0.id {
                items.append(Choice(label: "Your shopping", icon: "bag") { router.path.append(.folder(shopId)) })
            }
            return items
        }
        .sheetUnderLock(isPresented: $adding) {
            AddWatchSheet { id, title, undo in
                undoItem = YourTurnUndo(message: "Watching \(title)", undo: undo)
                router.path.append(.standingWatch(id))
            }
        }
        .passing {
            if let undoItem {
                UndoBar(said: undoItem.message, undo: { undoItem.undo(); self.undoItem = nil }, gone: { self.undoItem = nil })
            }
        }
        .task(id: undoItem?.id) {
            if undoItem != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil {
                undoItem = nil
            }
        }
        // What was done on the page of a price watch, which has left.
        .onChange(of: app.shop.ended?.at, initial: true) { consumeEndedWatch() }
        .onChange(of: router.path.last) { consumeEndedWatch() }
    }

    private func consumeEndedWatch() {
        guard case .allWatches = router.path.last, let did = app.shop.ended else { return }
        app.shop.ended = nil
        if did.fresh {
            undoItem = YourTurnUndo(message: did.said, undo: did.undo)
        }
    }

    private var emptyState: some View {
        VStack(alignment: .leading, spacing: 14) {
            ArchMark(width: 44)
            Text("Keep an eye on pages, topics, flights, or games.")
                .voice(.title)
                .fixedSize(horizontal: false, vertical: true)
            Text("Caboose stays quiet when nothing changes and shows a quote when something matters.")
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            Button("Add a watch") { adding = true }
                .buttonStyle(MainButton())
        }
        .padding(.vertical, 24)
        .plainRow()
        .listRowSeparator(.hidden)
    }

    private func setAllPaused(_ paused: Bool) {
        app.watching.allPaused = paused
        if let shopPage = app.store.shoppingFolder()?.1, shopPage.paused != paused {
            app.shop.togglePauseWatches()
        }
    }

    private func watchRow(_ row: WatchUiRules.RowSummary) -> some View {
        NavigationLink(value: row.isPrice ? Router.Page.watch(row.id) : Router.Page.standingWatch(row.id)) {
            VStack(alignment: .leading, spacing: 4) {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 8) {
                            WatchLamp(tone: WatchUiRules.lampTone(for: row.state))
                            Stencil(row.state.lampWord, Ink.soft)
                        }
                        Text(row.title)
                            .voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                        Text(row.typeLabel)
                            .voice(.small, Ink.soft)
                    }
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        WatchLamp(tone: WatchUiRules.lampTone(for: row.state)).firstLine(of: .label)
                        Stencil(row.state.lampWord, Ink.soft)
                        Spacer(minLength: 8)
                        Text(row.typeLabel)
                            .voice(.small, Ink.soft)
                    }
                    Text(row.title)
                        .voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Text(row.primaryLine)
                    .voice(.small, Ink.soft)
                    .lineLimit(type.isAccessibilitySize ? 4 : 2)
                    .fixedSize(horizontal: false, vertical: true)
                if row.healthLocked {
                    Text("Protected by Your health lock")
                        .voice(.small, Ink.faint)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .padding(.vertical, 4)
            .accessibilityElement(children: .combine)
        }
        .plainRow()
    }
}

/// Pushed watch detail screen showing status, goal, source slots, timeline, dueDay reminder,
/// and controls (`Check now`, `Pause`/`Resume`, `Snooze`, `Stop`, `Undo`, `Ask about this`).
struct WatchDetailView: View {
    let watchId: UUID
    var initialUndo: YourTurnUndo? = nil
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var checking = false
    @State private var customizing = false
    @State private var snoozeOpen = false
    @State private var replacingUrl = false
    @State private var replacementText = ""
    @State private var undoItem: YourTurnUndo?
    @State private var copiedDraftId: String?

    var body: some View {
        let _ = app.watching.revision
        let _ = app.lock.revision
        let watch = app.watching.watch(watchId)
        let healthCovered = watch.map { app.watching.healthLocked($0) } == true
        let locked = healthCovered && app.lock.isShut

        Group {
            if let watch {
                if locked {
                    lockedView
                } else {
                    detailScroll(watch)
                }
            } else {
                ScrollView {
                    Text("This watch is not on this phone.")
                        .voice(.body, Ink.soft)
                        .padding(20)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .grounded()
            }
        }
        .navigationTitle(locked ? "Health watch" : (watch?.title ?? "Watch"))
        .toolbarTitleDisplayMode(.inline)
        .onAppear {
            if let initialUndo, undoItem == nil { undoItem = initialUndo }
            if app.watching.begun == watchId, let w = app.watching.watch(watchId) {
                app.watching.begun = nil
                sayUndo("Watching \(w.title)") {
                    _ = app.watching.stop(watchId, reason: .stopped)
                    dismiss()
                }
            }
            if let watch, !locked, watch.state == .new {
                app.watching.markRead(watch.id)
            }
        }
        .passing {
            if let undoItem {
                UndoBar(said: undoItem.message, undo: { undoItem.undo(); self.undoItem = nil }, gone: { self.undoItem = nil })
            }
        }
        .task(id: undoItem?.id) {
            if undoItem != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil {
                undoItem = nil
            }
        }
        .sheetUnderLock(isPresented: $customizing, covered: healthCovered) {
            WatchCustomizeSheet(watchId: watchId)
        }
        .sheetUnderLock(isPresented: $replacingUrl, covered: healthCovered) {
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        LabelledField(label: "Replacement link", placeholder: "https://kestrel.example/log", text: $replacementText, keyboard: .URL, capitalization: .never, autocorrect: false, lines: 3, first: true)
                    }
                    .padding(20)
                }
                .grounded()
                .navigationTitle("Replace link")
                .toolbarTitleDisplayMode(.inline)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    ActionPair {
                        Button("Cancel") { replacingUrl = false }.buttonStyle(OutlineButton())
                    } main: {
                        Button("Save link") {
                            let next = replacementText
                            replacingUrl = false
                            Task { await app.watching.replaceOfficialUrl(watchId, url: next) }
                        }
                        .buttonStyle(MainButton())
                        .disabled(replacementText.isBlank)
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 12)
                    .background(Ink.ground)
                    .overlay(alignment: .top) { Rule() }
                }
            }
            .presentationDetents([.medium, .large])
        }
        .choices($snoozeOpen, "Snooze polling") {
            let today = Day(.now, .current)
            return [
                Choice(label: "1 day", detail: "Zero checks until \(ActionRules.dayText(today.plus(days: 1)))") {
                    app.watching.snooze(watchId, until: today.plus(days: 1))
                    sayUndo("Snoozed for 1 day") { _ = app.watching.resume(watchId) }
                },
                Choice(label: "1 week", detail: "Zero checks until \(ActionRules.dayText(today.plus(days: 7)))") {
                    app.watching.snooze(watchId, until: today.plus(days: 7))
                    sayUndo("Snoozed for 1 week") { _ = app.watching.resume(watchId) }
                },
            ]
        }
    }

    private var lockedView: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                WatchLamp(tone: .hollow)
                Text("Protected by Your health lock")
                    .voice(.title)
                Text("Unlock to view this watch, its goal, and its updates.")
                    .voice(.body, Ink.soft)
                Button(HealthWords.unlock) {
                    Task { _ = await app.lock.unlock() }
                }
                .buttonStyle(MainButton())
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
    }

    private func detailScroll(_ watch: StandingWatch) -> some View {
        let srcs = app.watching.sources(of: watch.id)
        let events = app.watching.events(of: watch.id)
        let partial = app.watching.isPartialFailure(watch.id)
        let healthInherited = app.watching.healthLocked(watch)
        let checkIn = app.watching.checkIn(for: watch.id)

        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if watch.kind == .entity {
                    entityStatusHero(watch, events: events, partial: partial, healthInherited: healthInherited)
                } else {
                    statusHeader(watch, partial: partial, healthInherited: healthInherited)
                }
                if let checkIn {
                    checkInCard(watch, checkIn: checkIn)
                }
                if !watch.goal.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        Stencil("Goal", Ink.soft)
                        Text(watch.goal).voice(.body).fixedSize(horizontal: false, vertical: true)
                    }
                }
                sourcesSection(watch, sources: srcs, partial: partial)
                controlsSection(watch, sources: srcs, hasCheckIn: checkIn != nil)
                timelineSection(watch, events: events)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
    }

    private func checkInCard(_ watch: StandingWatch, checkIn: WatchCheckInRules.CheckIn) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                WatchLamp(tone: .hollow).firstLine(of: .label)
                Stencil("CHECK IN", Ink.soft)
            }
            Text(checkIn.message)
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
            ActionPair {
                Button("Pause") {
                    app.watching.pause(watch.id)
                    sayUndo("Paused watching") { _ = app.watching.resume(watch.id) }
                }
                .buttonStyle(OutlineButton())
            } main: {
                Button("Keep watching") {
                    let undo = app.watching.keepWatching(watch.id)
                    sayUndo("Keeping the watch", undo)
                }
                .buttonStyle(MainButton())
            }
            Button("Stop watching") {
                let restore = app.watching.stop(watch.id, reason: .stopped)
                sayUndo("Stopped watching \(watch.title)", restore)
            }
            .buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }

    private func entityStatusHero(_ watch: StandingWatch, events: [WatchEvent], partial: Bool, healthInherited: Bool) -> some View {
        let nonBaseline = events.filter { $0.level != .baseline }
        let latest = nonBaseline.first
        let contentEvent = nonBaseline.first { !$0.title.lowercased().hasPrefix("ended: ") } ?? latest
        let snapshot = WatchUiRules.latestEntityStatus(
            kind: watch.kind,
            state: watch.state,
            terminalReason: watch.terminalReason,
            watchFacts: watch.statusFacts,
            watchStatusCheckedAt: watch.statusCheckedAt,
            events: nonBaseline.map { ($0.level, $0.statusFacts, $0.checkedAt) }
        )
        let statusWord = checking
            ? "CHECKING"
            : (watch.state == .ended ? WatchUiRules.endedHeaderWord(terminalState: watch.terminalReason?.rawValue ?? "") : watch.state.lampWord)
        let tone: WatchUiRules.LampTone = checking ? .amber : WatchUiRules.lampTone(for: watch.state)
        let checkedAt = snapshot?.checkedAt ?? latest?.checkedAt ?? watch.lastCheckedAt
        let sourceLine: String = {
            if let ev = latest {
                return WatchUiRules.entitySourceLine(sourceKind: ev.sourceKind, host: ev.host)
            }
            if app.watching.sources(of: watch.id).contains(where: { $0.kind == .search }) {
                return WatchUiRules.entitySourceLine(sourceKind: WatchEventSourceKind.external.rawValue, host: "")
            }
            return ""
        }()
        let quoteText = latest.map { !$0.actionQuote.isEmpty ? $0.actionQuote : $0.quote } ?? ""
        let summary = WatchUiRules.statusDescription(
            state: watch.state,
            snoozedUntilDay: watch.snoozedUntilDay,
            terminalReason: watch.terminalReason,
            partialFailure: partial
        )
        let privacyNote = healthInherited ? ["Inherits Your health lock. Health details are never sent to web search."] : []
        return EntityStatusCard(
            statusWord: statusWord,
            lampTone: tone,
            title: contentEvent?.title ?? watch.title,
            typeLabel: watch.kind.label,
            facts: snapshot?.facts ?? [],
            checkedLine: WatchUiRules.checkedLine(at: checkedAt),
            sourceLine: sourceLine,
            quote: quoteText,
            fallbackSummary: summary,
            noteLines: privacyNote,
            disclaimer: StandingWatchRules.cadenceDisclaimer,
            statusColor: watch.state == .needsYou && !checking ? Ink.amberText : Ink.soft,
            border: watch.state == .needsYou && !checking ? Ink.amber : (watch.state == .blocked || watch.state == .failed ? Ink.red : Ink.edge)
        )
    }

    private func statusHeader(_ watch: StandingWatch, partial: Bool, healthInherited: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                WatchLamp(tone: checking ? .amber : WatchUiRules.lampTone(for: watch.state), pulse: checking).firstLine(of: .label)
                Stencil(checking ? "CHECKING" : watch.state.lampWord, Ink.soft)
                Spacer(minLength: 8)
                Text(watch.kind.label).voice(.small, Ink.soft)
            }
            Text(WatchUiRules.statusDescription(state: watch.state, snoozedUntilDay: watch.snoozedUntilDay, terminalReason: watch.terminalReason, partialFailure: partial))
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
            Text(WatchUiRules.checkedLine(at: watch.lastCheckedAt))
                .voice(.small, Ink.soft)
            if watch.kind == .entity {
                Text(StandingWatchRules.cadenceDisclaimer)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if healthInherited {
                Text("Inherits Your health lock. Health details are never sent to web search.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }

    private func sourcesSection(_ watch: StandingWatch, sources: [WatchSource], partial: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("Sources", Ink.soft).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 10) {
                ForEach(Array(sources.enumerated()), id: \.element.id) { idx, src in
                    if idx > 0 { Rule() }
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Stencil(src.slot == .external ? "External" : (src.slot == .feed ? "Feed" : "Official"), Ink.soft)
                            Spacer(minLength: 8)
                            Text(WatchUiRules.sourceStateWords(src.state, kind: src.kind, fault: src.fault))
                                .voice(.small, src.state == .blocked || src.state == .failed ? Ink.redText : Ink.soft)
                        }
                        if !src.url.isEmpty {
                            Text(WrapWords.hostBreaks(src.url))
                                .voice(.monoSmall, Ink.text)
                                .fixedSize(horizontal: false, vertical: true)
                        } else if !src.query.isEmpty {
                            Text("\"\(src.query)\"")
                                .voice(.body)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if !src.discoveredFeedUrl.isEmpty {
                            Text("Feed discovered")
                                .voice(.small, Ink.soft)
                        }
                        if !src.discoveredIndexUrl.isEmpty {
                            Text("Blog index discovered")
                                .voice(.small, Ink.soft)
                        }
                    }
                }
                if partial {
                    Rule()
                    Text("Keep watching with external search only, replace the official link, or stop.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    ActionPair {
                        Button("Search only") {
                            let restore = app.watching.continueSearchOnly(watch.id)
                            sayUndo("Switched to search only", restore)
                        }
                        .buttonStyle(OutlineButton())
                    } main: {
                        Button("Replace link") {
                            replacementText = sources.first { $0.slot == .official }?.url ?? ""
                            replacingUrl = true
                        }
                        .buttonStyle(OutlineButton())
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(Ink.edge)
        }
    }

    private func controlsSection(_ watch: StandingWatch, sources: [WatchSource], hasCheckIn: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if watch.state == .draft {
                Button("Start watching") {
                    checking = true
                    Task {
                        _ = await app.watching.startWatching(watch.id)
                        checking = false
                    }
                }
                .buttonStyle(MainButton())
                .disabled(checking)
            } else if watch.state == .ended || watch.state == .archived {
                ActionPair {
                    Button("Ask about this") {
                        _ = app.watching.openChatThread(for: watch.id, router: router)
                    }
                    .buttonStyle(OutlineButton())
                } main: {
                    if watch.terminalReason == .gone {
                        Button("Replace link") {
                            replacementText = sources.first { $0.slot == .official }?.url ?? ""
                            replacingUrl = true
                        }
                        .buttonStyle(MainButton())
                    } else {
                        Button("Watch again") {
                            if app.watching.watchAgain(watch.id) {
                                Task { await app.watching.checkNow(watch.id) }
                            }
                        }
                        .buttonStyle(MainButton())
                    }
                }
            } else {
                let runCheck = {
                    checking = true
                    Task {
                        await app.watching.checkNow(watch.id)
                        checking = false
                    }
                }
                if hasCheckIn {
                    Button(checking ? "Checking..." : "Check now", action: runCheck)
                        .buttonStyle(OutlineButton())
                        .disabled(checking)
                } else {
                    Button(checking ? "Checking..." : "Check now", action: runCheck)
                        .buttonStyle(MainButton())
                        .disabled(checking)
                }

                ActionPair {
                    Button(watch.state == .paused || watch.state == .snoozed ? "Resume" : "Pause") {
                        if watch.state == .paused || watch.state == .snoozed {
                            if app.watching.resume(watch.id) {
                                sayUndo("Resumed watching") { app.watching.pause(watch.id) }
                            }
                        } else {
                            app.watching.pause(watch.id)
                            sayUndo("Paused watching") { _ = app.watching.resume(watch.id) }
                        }
                    }
                    .buttonStyle(OutlineButton())
                } main: {
                    Button("Snooze") { snoozeOpen = true }
                        .buttonStyle(OutlineButton())
                }

                ActionPair {
                    Button("Change settings") { customizing = true }
                        .buttonStyle(OutlineButton())
                } main: {
                    Button("Ask about this") {
                        _ = app.watching.openChatThread(for: watch.id, router: router)
                    }
                    .buttonStyle(OutlineButton())
                }

                Button("Stop watching") {
                    let restore = app.watching.stop(watch.id, reason: .stopped)
                    sayUndo("Stopped watching \(watch.title)", restore)
                }
                .buttonStyle(OutlineButton())
            }
        }
    }

    private func timelineSection(_ watch: StandingWatch, events: [WatchEvent]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Stencil("Timeline", Ink.soft).accessibilityAddTraits(.isHeader)
            if events.isEmpty {
                Text("No checks recorded yet.")
                    .voice(.body, Ink.soft)
            } else {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(events) { ev in
                        timelineRow(watch, ev)
                    }
                }
            }
        }
    }

    private func timelineRow(_ watch: StandingWatch, _ ev: WatchEvent) -> some View {
        let tone: WatchUiRules.LampTone = switch ev.level {
        case .action: .amber
        case .fyi: .green
        case .blocked, .failed: .red
        case .baseline, .ended: .hollow
        }
        return HStack(alignment: .top, spacing: 12) {
            VStack(spacing: 4) {
                WatchLamp(tone: tone, size: 10).padding(.top, 5)
                Rectangle().fill(Ink.line).frame(width: 2).frame(maxHeight: .infinity)
            }
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 6) {
                Text(ev.title)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                let shownQuote = !ev.actionQuote.isEmpty ? ev.actionQuote : ev.quote
                if !shownQuote.isEmpty {
                    Text("\"\(shownQuote)\"")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                }
                let cleanFacts = watch.kind == .entity ? StandingWatchRules.sanitizeStatusFacts(ev.statusFacts) : []
                if ev.level != .baseline && !cleanFacts.isEmpty {
                    Text(cleanFacts.map { "\($0.label): \($0.value)" }.joined(separator: " · "))
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                let meta = [WatchUiRules.sourceLabel(ev.sourceKind), ev.host, WatchUiRules.checkedLine(at: ev.checkedAt)]
                    .filter { !$0.isEmpty }
                    .joined(separator: " · ")
                Text(WrapWords.hostBreaks(meta))
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)

                if ev.level == .action && !ev.dueDay.isEmpty, let remindDay = WatchUiRules.suggestedRemindDay(dueDay: ev.dueDay), let remindLabel = WatchUiRules.reminderButtonLabel(dueDay: ev.dueDay) {
                    let has = app.watching.hasDueReminder(eventId: ev.id)
                    Button(has ? "Reminder set for \(remindDay.short)" : remindLabel) {
                        if has {
                            app.watching.removeDueReminder(eventId: ev.id)
                        } else {
                            app.watching.setDueReminder(watchId: watch.id, eventId: ev.id, day: remindDay, title: ev.title)
                            sayUndo("Reminder set for \(remindDay.short)") { app.watching.removeDueReminder(eventId: ev.id) }
                        }
                    }
                    .buttonStyle(OutlineButton(inline: true))
                    .frame(minHeight: 44)
                }

                if ev.level != .baseline {
                    if let fu = ev.followUp, fu.hasActionableStep || fu.status == .skipped {
                        followUpBlock(fu, watch: watch, event: ev)
                    }
                    let portalMatchesEvent = ev.followUp.map { !$0.actionUrl.isEmpty && StandingWatchRules.canonicalUrl($0.actionUrl) == StandingWatchRules.canonicalUrl(ev.url) } ?? false
                    Wrap(gap: 12) {
                        if !portalMatchesEvent, let url = WatchLinks.safeWebURL(ev.url) {
                            Button("Open page") { openURL(url) }
                                .buttonStyle(WordButton(color: Ink.redText))
                        }
                        if ev.level == .action && ev.doneAt == nil {
                            Button("Done") { app.watching.markDone(ev.id) }
                                .buttonStyle(WordButton(color: Ink.text))
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder
    private func followUpBlock(_ fu: WatchFollowUpResult, watch: StandingWatch, event: WatchEvent) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if !fu.costLine.isEmpty {
                Text(fu.costLine)
                    .voice(.smallStrong, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !fu.summary.isEmpty {
                Text(fu.summary)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let portalUrl = WatchLinks.safeWebURL(fu.actionUrl) {
                Button(fu.actionLabel.isEmpty ? "Open portal" : fu.actionLabel) { openURL(portalUrl) }
                    .buttonStyle(OutlineButton(inline: true))
                    .frame(minHeight: 44)
            }
            if let draft = fu.draft {
                VStack(alignment: .leading, spacing: 6) {
                    Stencil("UNSENT DRAFT", Ink.soft)
                    Text("Nothing was sent.")
                        .voice(.small, Ink.soft)
                    if !draft.to.isEmpty {
                        Text("To: \(draft.to)")
                            .voice(.small, Ink.text)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Text("Subject: \(draft.subject)")
                        .voice(.smallStrong, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(draft.body)
                        .voice(.small, Ink.soft)
                        .lineLimit(type.isAccessibilitySize ? 6 : 4)
                        .fixedSize(horizontal: false, vertical: true)
                    if let mailUrl = draft.mailtoURL {
                        ActionPair {
                            Button(copiedDraftId == event.id.uuidString ? "Copied" : "Copy draft") {
                                copyDraft(draft, eventId: event.id)
                            }
                            .buttonStyle(OutlineButton())
                        } main: {
                            Button("Open in Mail") { openURL(mailUrl) }
                                .buttonStyle(OutlineButton())
                        }
                    } else {
                        Button(copiedDraftId == event.id.uuidString ? "Copied" : "Copy draft") {
                            copyDraft(draft, eventId: event.id)
                        }
                        .buttonStyle(OutlineButton())
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.edge)
            }
        }
        .padding(.top, 2)
    }

    private func copyDraft(_ draft: PreparedMailDraft, eventId: UUID) {
        let full = (draft.to.isEmpty ? "" : "To: \(draft.to)\n") + "Subject: \(draft.subject)\n\n\(draft.body)"
        UIPasteboard.general.string = full
        AccessibilityNotification.Announcement("Draft copied").post()
        let token = eventId.uuidString
        copiedDraftId = token
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(2))
            if copiedDraftId == token { copiedDraftId = nil }
        }
    }

    private func sayUndo(_ message: String, _ undo: @escaping () -> Void) {
        undoItem = YourTurnUndo(message: message, undo: undo)
        AccessibilityNotification.Announcement(message).post()
    }
}

/// 1-field `Add a watch` sheet shipped in Slice 1.
/// Accepts a URL, news topic, flight, or game with zero schedule selectors or cron syntax.
struct AddWatchSheet: View {
    let onCreated: (UUID, String, @escaping () -> Void) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var input = ""
    @State private var problem = ""
    @State private var saving = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    LabelledField(
                        label: "What to watch",
                        placeholder: "https://kestrel.example/log or EU battery rules",
                        text: $input,
                        capitalization: .never,
                        autocorrect: false,
                        lines: 3,
                        first: true
                    )
                    Text("Paste a link, or type a topic, flight, or game. Caboose checks quietly and alerts only on real updates.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(StandingWatchRules.cadenceDisclaimer)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    if !problem.isEmpty {
                        Text(problem)
                            .voice(.small, Ink.redText)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .grounded()
            .navigationTitle("Add a watch")
            .toolbarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair {
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                } main: {
                    Button(saving ? "Starting..." : "Start watching", action: start)
                        .buttonStyle(MainButton())
                        .disabled(input.isBlank || saving)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(Ink.ground)
                .overlay(alignment: .top) { Rule() }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func start() {
        guard let parsed = WatchUiRules.parseAddInput(input) else { return }
        let tracker = app.watching.existingTracker(for: parsed.title, url: parsed.url)
        let res = app.watching.createWatch(
            title: parsed.title,
            goal: "",
            url: parsed.url,
            query: parsed.query,
            includeExternalNews: false,
            isEntity: parsed.isEntity,
            origin: .hubAdd,
            autoMode: false,
            toolAlways: false,
            temporaryChat: false,
            capsAllowsWeb: app.caps.tools,
            modelsLoaded: app.list != nil,
            existingFolderTracker: tracker
        )
        switch res {
        case .blocked(let plan):
            switch plan {
            case .capReached(let limit):
                problem = "You already have \(limit) active watches. Pause or stop one first."
            case .linkExistingTracker(_, let message):
                problem = message
            case .blockedByCapability(let blocker):
                problem = blocker
            case .tempChatProse(let message):
                problem = message
            case .ready:
                problem = "Could not start this watch."
            }
        case .created(let id, _):
            saving = true
            Task { @MainActor in
                await app.watching.establishBaseline(id)
                saving = false
                let undo: () -> Void = { _ = app.watching.stop(id, reason: .stopped) }
                dismiss()
                onCreated(id, parsed.title, undo)
            }
        }
    }
}

/// Customize / Change settings sheet editing Goal, Sources, External search toggle + query,
/// notice policy pill, and follow-up mode. Contains zero roadmap labels (`Slice 2`) in UI chrome.
struct WatchCustomizeSheet: View {
    let watchId: UUID
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var url = ""
    @State private var goal = ""
    @State private var externalEnabled = false
    @State private var query = ""
    @State private var notifyMode: WatchNotifyMode = .essential
    @State private var followUpMode: WatchFollowUpMode = .report
    @State private var loaded = false

    private var watch: StandingWatch? { app.watching.watch(watchId) }
    private var healthInherited: Bool { watch.map { app.watching.healthLocked($0) } == true }
    private var isHealthFolder: Bool { watch?.folderId.flatMap(app.store.folder)?.isHealth == true }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    LabelledField(label: "What to watch", placeholder: "Kestrel Winter Build Log", text: $title, lines: 2)
                    LabelledField(label: "Official link (optional)", placeholder: "https://kestrel.example/log/winter-build-log", text: $url, keyboard: .URL, capitalization: .never, autocorrect: false, lines: 3)
                    LabelledField(label: "Goal", placeholder: "Shipping delays, batch changes, or actions", text: $goal, lines: 3)

                    VStack(alignment: .leading, spacing: 8) {
                        Toggle(isOn: $externalEnabled) {
                            Text("External search")
                                .voice(.body)
                        }
                        .tint(Ink.green)
                        .disabled(healthInherited || url.isBlank)
                        if healthInherited {
                            Text("Disabled for watches linked to Your health.")
                                .voice(.small, Ink.soft)
                        }
                        if externalEnabled || url.isBlank {
                            LabelledField(
                                label: url.isBlank ? "Search query" : "External query",
                                placeholder: "Kestrel Winter shipping delay",
                                text: $query,
                                capitalization: .never,
                                autocorrect: false,
                                lines: 2
                            )
                        }
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        Stencil("Notices", Ink.soft)
                        Wrap(gap: 8) {
                            ForEach(WatchNotifyMode.allCases, id: \.rawValue) { mode in
                                Chip(text: WatchUiRules.notifyLabel(mode), on: notifyMode == mode) {
                                    notifyMode = mode
                                }
                            }
                        }
                        Text(WatchUiRules.notifyDescription(notifyMode))
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        let avail = WatchFollowUp.availability(
                            localOnly: app.watching.localOnly,
                            inheritsHealth: isHealthFolder,
                            officialUrl: url,
                            offline: app.watching.offline || !app.network || app.link == .down
                        )
                        let shownFollowUp: WatchFollowUpMode = avail.hideLookDeeper ? .report : followUpMode
                        Stencil("Follow-up", Ink.soft)
                        Wrap(gap: 8) {
                            ForEach(WatchFollowUpMode.allCases, id: \.rawValue) { mode in
                                if !(mode == .lookDeeper && avail.hideLookDeeper) {
                                    let disabled = mode == .lookDeeper && !avail.canLookDeeper
                                    Chip(text: WatchUiRules.followUpLabel(mode), on: shownFollowUp == mode) {
                                        followUpMode = mode
                                    }
                                    .disabled(disabled)
                                    .opacity(disabled ? 0.5 : 1)
                                }
                            }
                        }
                        Text(WatchUiRules.followUpDescription(shownFollowUp))
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                        if !avail.reason.isEmpty {
                            Text(avail.reason)
                                .voice(.small, avail.hideLookDeeper ? Ink.soft : Ink.amberText)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }

                    Text(WatchUiRules.searchDisclosure(
                        officialHost: WatchLinks.hostLabel(url),
                        hasSearch: !healthInherited && (externalEnabled || url.isBlank)
                    ))
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .grounded()
            .navigationTitle("Watch settings")
            .toolbarTitleDisplayMode(.inline)
            .onAppear { load() }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair {
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                } main: {
                    Button("Save") { save() }
                        .buttonStyle(MainButton())
                        .disabled(title.isBlank && url.isBlank && query.isBlank)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(Ink.ground)
                .overlay(alignment: .top) { Rule() }
            }
        }
        .presentationDetents([.large])
    }

    private func load() {
        guard !loaded, let w = watch else { return }
        loaded = true
        let srcs = app.watching.sources(of: w.id)
        title = w.title
        goal = w.goal
        url = srcs.first { $0.slot == .official }?.url ?? ""
        query = srcs.first { $0.slot == .external }?.query ?? ""
        externalEnabled = !healthInherited && (w.externalEnabled || (!url.isEmpty && srcs.contains { $0.slot == .external }))
        notifyMode = w.notifyMode
        followUpMode = w.followUpMode
    }

    private func save() {
        let avail = WatchFollowUp.availability(
            localOnly: app.watching.localOnly,
            inheritsHealth: isHealthFolder,
            officialUrl: url,
            offline: app.watching.offline || !app.network || app.link == .down
        )
        let savedFollowUp: WatchFollowUpMode = avail.hideLookDeeper ? .report : followUpMode
        app.watching.updateSettings(
            watchId,
            title: title,
            goal: goal,
            url: url,
            externalEnabled: externalEnabled,
            query: query,
            notifyMode: notifyMode,
            followUpMode: savedFollowUp
        )
        dismiss()
    }
}

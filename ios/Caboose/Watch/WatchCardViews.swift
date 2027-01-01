import SwiftUI

/// One lamp color per uppercase state word. Hollow/dim ring for non-urgent states.
struct WatchLamp: View {
    let tone: WatchUiRules.LampTone
    var size: CGFloat = 9
    var pulse = false
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        Group {
            switch tone {
            case .green:
                Lamp(color: Ink.green, pulse: pulse, size: size)
            case .amber:
                Lamp(color: Ink.amber, pulse: pulse, size: size)
            case .red:
                Lamp(color: Ink.red, pulse: pulse, size: size)
            case .hollow:
                Circle()
                    .strokeBorder(Ink.faint, lineWidth: 2)
                    .frame(width: size, height: size)
                    .accessibilityHidden(true)
            }
        }
    }
}

/// Adaptive row above the composer for a single shared or pasted web link.
/// `Watch this page` shows universally. `Watch its price` and `Check this listing` show only on shop/listing URLs.
/// Never shown inside Temporary chats.
struct SharedLinkRow: View {
    let link: String
    let canCheck: Bool
    let onWatchPage: () -> Void
    let onWatchPrice: () -> Void
    let onCheckListing: () -> Void

    private var isShop: Bool { WatchLinks.isShopOrListing(link) }
    private var host: String {
        let label = WatchLinks.hostLabel(link)
        return label.isEmpty ? link : label
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("Shared", Ink.soft)
            Text("A link from \(host)")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            if isShop {
                Button("Watch its price", action: onWatchPrice).buttonStyle(MainButton())
                if canCheck {
                    Button("Check this listing", action: onCheckListing).buttonStyle(OutlineButton())
                }
                Button("Watch this page", action: onWatchPage).buttonStyle(OutlineButton())
            } else {
                Button("Watch this page", action: onWatchPage).buttonStyle(MainButton())
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
        .padding(.horizontal, 12)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("shared-link-row")
    }
}

/// Dedicated client-drawn `WATCH · DRAFT` card (or Auto mode / Always `Undo` receipt card).
/// Never uses `ui_show`. Zero background checks run until Start watching (except Auto mode / Always).
struct WatchDraftCardRow: View {
    let entry: Entry
    let note: WatchDraftNote
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var current: WatchDraftNote
    @State private var starting = false
    @State private var customizing = false

    init(entry: Entry, note: WatchDraftNote) {
        self.entry = entry
        self.note = note
        _current = State(initialValue: note)
    }

    private var watch: StandingWatch? {
        current.uuid.flatMap { app.watching.watch($0) }
    }

    private var isWatching: Bool {
        if let w = watch {
            return w.state != .draft && w.state != .ended && w.state != .archived && current.state != "undone" && current.state != "cancelled"
        }
        return current.state == "watching"
    }

    private var isCancelled: Bool {
        current.state == "cancelled" || current.state == "undone"
    }

    private var officialHost: String {
        WatchLinks.hostLabel(current.url)
    }

    private var hasSearch: Bool {
        current.externalEnabled || !current.query.isEmpty
    }

    private func save(_ next: WatchDraftNote) {
        current = next
        entry.text = next.encode()
        try? entry.modelContext?.save()
    }

    private func startWatching() {
        guard let wid = current.uuid, !starting else { return }
        starting = true
        Task { @MainActor in
            let ok = await app.watching.startWatching(wid)
            starting = false
            if ok {
                var updated = current.with(state: "watching")
                updated.at = Date.now.ms
                save(updated)
            }
        }
    }

    private func decline() {
        if let wid = current.uuid {
            app.watching.removeDraft(wid)
        }
        var updated = current.with(state: "cancelled")
        updated.at = Date.now.ms
        save(updated)
    }

    private func undoStart() {
        if let wid = current.uuid {
            _ = app.watching.stop(wid, reason: .stopped)
        }
        var updated = current.with(state: "undone")
        updated.at = Date.now.ms
        save(updated)
    }

    private func syncFromStore() {
        guard let w = watch else { return }
        let srcs = app.watching.sources(of: w.id)
        let official = srcs.first { $0.slot == .official }
        let feed = srcs.first { $0.slot == .feed }
        let external = srcs.first { $0.slot == .external }
        var next = current
        next.title = w.title
        next.goal = w.goal
        next.kind = w.kindName
        next.url = official?.url ?? ""
        next.query = external?.query ?? ""
        next.discoveredFeedUrl = official?.discoveredFeedUrl ?? (feed?.kind == .feed ? feed?.url ?? "" : "")
        next.discoveredIndexUrl = official?.discoveredIndexUrl ?? (feed?.kind == .index ? feed?.url ?? "" : "")
        next.externalEnabled = w.externalEnabled || (external != nil && official == nil)
        next.notifyMode = w.notifyModeName
        next.followUpMode = w.followUpModeName
        if w.state != .draft && w.state != .ended && w.state != .archived && current.state == "draft" {
            next.state = "watching"
        }
        save(next)
    }

    var body: some View {
        let _ = app.watching.revision
        let _ = app.lock.revision
        VStack(alignment: .leading, spacing: 10) {
            header
            if isCancelled {
                Text(current.state == "undone" ? "Stopped watching \(current.title)." : "Not watching \(current.title).")
                    .voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            } else if isWatching {
                activeBody
            } else {
                draftBody
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("card-watch-draft")
        .sheetUnderLock(isPresented: $customizing, onDismiss: syncFromStore, covered: watch.map { app.watching.healthLocked($0) } == true) {
            if let wid = current.uuid {
                WatchCustomizeSheet(watchId: wid)
            }
        }
    }

    @ViewBuilder private var header: some View {
        let lampTone: WatchUiRules.LampTone = isWatching ? (starting ? .amber : .green) : .hollow
        let label = isCancelled ? "NOT WATCHING" : isWatching ? "WATCHING" : "WATCH · DRAFT"
        let head = HStack(alignment: .firstTextBaseline, spacing: 8) {
            WatchLamp(tone: lampTone, pulse: starting).firstLine(of: .label)
            Stencil(label, Ink.soft)
            if current.autoMode && isWatching && !isCancelled {
                Stencil("AUTO MODE", Ink.amberText)
            }
        }
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    WatchLamp(tone: lampTone, pulse: starting)
                    Stencil(label, Ink.soft)
                }
                if current.autoMode && isWatching && !isCancelled {
                    Stencil("AUTO MODE", Ink.amberText)
                }
            }
        } else {
            head
        }
    }

    @ViewBuilder private var draftBody: some View {
        Text(current.title)
            .voice(.title)
            .fixedSize(horizontal: false, vertical: true)
        if !current.goal.isEmpty {
            Text("Goal: \(current.goal)")
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
        }
        sourcesBlock
        Text(WatchUiRules.cadenceLine(
            kind: current.watchType,
            externalEnabled: current.externalEnabled,
            notify: current.notify,
            followUp: current.followUp
        ))
        .voice(.small, Ink.soft)
        .fixedSize(horizontal: false, vertical: true)
        Text(StandingWatchRules.cadenceDisclaimer)
            .voice(.small, Ink.soft)
            .fixedSize(horizontal: false, vertical: true)
        Text("Nothing is checked until you tap Start watching.")
            .voice(.small, Ink.soft)
            .fixedSize(horizontal: false, vertical: true)
        if current.uuid != nil {
            Button("Change settings") { customizing = true }
                .buttonStyle(OutlineButton())
                .frame(minHeight: 44)
        }
        ActionPair {
            Button("Not now", action: decline).buttonStyle(OutlineButton())
        } main: {
            Button(starting ? "Starting..." : "Start watching", action: startWatching)
                .buttonStyle(MainButton())
                .disabled(starting || current.uuid == nil)
        }
        Text(WatchUiRules.searchDisclosure(officialHost: officialHost, hasSearch: hasSearch))
            .voice(.small, Ink.faint)
            .fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private var activeBody: some View {
        Text(current.title)
            .voice(.strong)
            .fixedSize(horizontal: false, vertical: true)
        if !current.goal.isEmpty {
            Text("Goal: \(current.goal)")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
        }
        Text(current.autoMode
             ? "Started automatically because auto mode or always allowed is on. Baseline check runs quietly."
             : "Watching quietly. You will hear only when something matters.")
            .voice(.small, Ink.soft)
            .fixedSize(horizontal: false, vertical: true)
        ActionPair {
            Button("Undo", action: undoStart).buttonStyle(OutlineButton())
        } main: {
            Button("Open watch") {
                if let wid = current.uuid { router.path.append(.standingWatch(wid)) }
            }
            .buttonStyle(OutlineButton())
            .disabled(current.uuid == nil)
        }
    }

    @ViewBuilder private var sourcesBlock: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !current.url.isEmpty {
                VStack(alignment: .leading, spacing: 2) {
                    Stencil("Official", Ink.soft)
                    Text(WrapWords.hostBreaks(current.url))
                        .voice(.monoSmall, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                    if !current.discoveredFeedUrl.isEmpty && !current.discoveredIndexUrl.isEmpty {
                        Text("Feed and blog index discovered").voice(.small, Ink.soft)
                    } else if !current.discoveredFeedUrl.isEmpty {
                        Text("Feed discovered").voice(.small, Ink.soft)
                    } else if !current.discoveredIndexUrl.isEmpty {
                        Text("Blog index discovered").voice(.small, Ink.soft)
                    }
                }
            }
            if !current.query.isEmpty && (current.externalEnabled || current.url.isEmpty) {
                VStack(alignment: .leading, spacing: 2) {
                    Stencil(current.url.isEmpty ? "Search" : "External", Ink.soft)
                    Text("\"\(current.query)\"")
                        .voice(.small, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}

/// Compact structured status card for entity watches (flights, games, conferences).
/// Shows up to 3 short verified facts as tiles (stacking vertically at large text / AX5),
/// honest `Checked ...` timestamp, source/quote context, and calm summary prose when no facts exist.
/// Never draws a live gate/belt claim or adds a red CTA.
struct EntityStatusCard<Footer: View>: View {
    let statusWord: String
    let lampTone: WatchUiRules.LampTone
    let title: String
    var typeLabel: String = ""
    let facts: [WatchStatusFact]
    let checkedLine: String
    var sourceLine: String = ""
    var quote: String = ""
    var fallbackSummary: String = ""
    var noteLines: [String] = []
    var disclaimer: String = ""
    var statusColor: Color = Ink.soft
    var border: Color = Ink.edge
    var accessibilityId: String = "card-entity-status"
    var onTapHeader: (() -> Void)? = nil
    @ViewBuilder let footer: () -> Footer

    @Environment(\.dynamicTypeSize) private var type

    private var cleanFacts: [WatchStatusFact] {
        StandingWatchRules.sanitizeStatusFacts(facts)
    }

    private var stackFacts: Bool {
        type >= .xxLarge
            || type.isAccessibilitySize
            || cleanFacts.count == 1
            || cleanFacts.contains { $0.label.count > 14 || $0.value.count > 18 }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let onTapHeader {
                Button(action: onTapHeader) {
                    VStack(alignment: .leading, spacing: 6) {
                        headerRow(showDetails: true)
                        if !title.isEmpty {
                            Text(title)
                                .voice(.strong)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityHint("Opens watch details")
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    headerRow(showDetails: false)
                    if !title.isEmpty {
                        Text(title)
                            .voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isHeader)
            }

            if !cleanFacts.isEmpty {
                if stackFacts {
                    VStack(alignment: .leading, spacing: 8) {
                        ForEach(Array(cleanFacts.enumerated()), id: \.offset) { _, fact in
                            factTile(fact, equalHeight: false)
                        }
                    }
                } else {
                    HStack(alignment: .top, spacing: 8) {
                        ForEach(Array(cleanFacts.enumerated()), id: \.offset) { _, fact in
                            factTile(fact, equalHeight: true)
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
                if !fallbackSummary.isEmpty {
                    Text(fallbackSummary)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            } else if !fallbackSummary.isEmpty {
                Text(fallbackSummary)
                    .voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if !quote.isEmpty {
                Text("\"\(quote)\"")
                    .voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }

            let meta = [sourceLine, checkedLine].filter { !$0.isEmpty }.joined(separator: " · ")
            if !meta.isEmpty {
                Text(WrapWords.hostBreaks(meta))
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            ForEach(Array(noteLines.filter { !$0.isEmpty }.enumerated()), id: \.offset) { _, line in
                Text(line)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if !disclaimer.isEmpty {
                Text(disclaimer)
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
            }

            footer()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(border)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(accessibilityId)
    }

    @ViewBuilder private func headerRow(showDetails: Bool) -> some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    WatchLamp(tone: lampTone)
                    Stencil(statusWord, statusColor)
                }
                if showDetails {
                    HStack(spacing: 4) {
                        Text("Details").voice(.small, Ink.soft)
                        Image(systemName: "chevron.right")
                            .font(.caption.bold())
                            .foregroundStyle(Ink.faint)
                            .accessibilityHidden(true)
                    }
                } else if !typeLabel.isEmpty {
                    Text(typeLabel).voice(.small, Ink.soft)
                }
            }
        } else {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                WatchLamp(tone: lampTone).firstLine(of: .label)
                Stencil(statusWord, statusColor)
                Spacer(minLength: 8)
                if showDetails {
                    Text("Details").voice(.small, Ink.soft)
                    Image(systemName: "chevron.right")
                        .font(.caption.bold())
                        .foregroundStyle(Ink.faint)
                        .accessibilityHidden(true)
                } else if !typeLabel.isEmpty {
                    Text(typeLabel).voice(.small, Ink.soft)
                }
            }
        }
    }

    private func factTile(_ fact: WatchStatusFact, equalHeight: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Stencil(fact.label, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            Text(fact.value)
                .voice(.smallStrong, Ink.text)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, maxHeight: equalHeight ? .infinity : nil, alignment: .topLeading)
        .background(Ink.ground, in: .rect(cornerRadius: 9))
        .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(Ink.line, lineWidth: 1) }
        .accessibilityElement(children: .combine)
    }
}

extension EntityStatusCard where Footer == EmptyView {
    init(
        statusWord: String,
        lampTone: WatchUiRules.LampTone,
        title: String,
        typeLabel: String = "",
        facts: [WatchStatusFact],
        checkedLine: String,
        sourceLine: String = "",
        quote: String = "",
        fallbackSummary: String = "",
        noteLines: [String] = [],
        disclaimer: String = "",
        statusColor: Color = Ink.soft,
        border: Color = Ink.edge,
        accessibilityId: String = "card-entity-status",
        onTapHeader: (() -> Void)? = nil
    ) {
        self.init(
            statusWord: statusWord,
            lampTone: lampTone,
            title: title,
            typeLabel: typeLabel,
            facts: facts,
            checkedLine: checkedLine,
            sourceLine: sourceLine,
            quote: quote,
            fallbackSummary: fallbackSummary,
            noteLines: noteLines,
            disclaimer: disclaimer,
            statusColor: statusColor,
            border: border,
            accessibilityId: accessibilityId,
            onTapHeader: onTapHeader,
            footer: { EmptyView() }
        )
    }
}

/// Dedicated client-drawn `WATCH UPDATE` card.
/// Shows verified quote/URL, source attribution, checked time, header tap -> watch detail,
/// and max 2 side-by-side buttons (`Done` + `Open page`). Falls back to calm prose when ungrounded.
struct WatchUpdateCardRow: View {
    let entry: Entry
    let note: WatchUpdateNote
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @State private var current: WatchUpdateNote
    @State private var undoAction: (() -> Void)?

    init(entry: Entry, note: WatchUpdateNote) {
        self.entry = entry
        self.note = note
        _current = State(initialValue: note)
    }

    private var watch: StandingWatch? {
        current.watchUUID.flatMap { app.watching.watch($0) }
    }

    private var isDone: Bool {
        if let eid = current.eventUUID, let ev = app.store.watchEvent(eid), ev.doneAt != nil {
            return true
        }
        return current.state == "done"
    }

    private func save(_ next: WatchUpdateNote) {
        current = next
        entry.text = next.encode()
        try? entry.modelContext?.save()
    }

    private var lampTone: WatchUiRules.LampTone {
        switch current.eventLevel {
        case .action: .amber
        case .fyi: .green
        case .blocked, .failed: .red
        case .baseline, .ended: .hollow
        }
    }

    private var headerWord: String {
        switch current.eventLevel {
        case .action: isDone ? "DONE" : "UPDATED · ACTION NEEDED"
        case .fyi: "NEW · FYI"
        case .blocked: "BLOCKED"
        case .failed: "FAILED"
        case .ended: WatchUiRules.endedHeaderWord(terminalState: current.terminalState)
        case .baseline: "BASELINE"
        }
    }

    private func markDone() {
        let prev = current
        let model = app
        if let eid = current.eventUUID {
            let prevDone = model.store.watchEvent(eid)?.doneAt
            let prevRead = model.store.watchEvent(eid)?.readAt
            model.watching.markDone(eid)
            undoAction = { [weak model] in
                model?.watching.setEventDone(eid, doneAt: prevDone, readAt: prevRead)
                save(prev)
            }
        }
        save(current.with(state: "done"))
    }

    private func pauseWatch() {
        guard let wid = current.watchUUID else { return }
        let model = app
        let prevState = watch?.state ?? .on
        model.watching.pause(wid)
        let prev = current
        undoAction = { [weak model] in
            if prevState != .paused { _ = model?.watching.resume(wid) }
            save(prev)
        }
        save(current.with(state: "paused"))
    }

    private func openDetail() {
        guard let wid = current.watchUUID else { return }
        router.path.append(.standingWatch(wid))
    }

    private func openSourcePage() {
        let preferred = !current.followUpActionUrl.isEmpty ? current.followUpActionUrl : current.url
        guard let url = WatchLinks.safeWebURL(preferred) else {
            openDetail()
            return
        }
        openURL(url)
    }

    var body: some View {
        let _ = app.watching.revision
        if current.shouldUseProseFallback {
            Text(current.plainProse())
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else if !current.entityFacts.isEmpty || (current.watchKind == StandingWatchType.entity.rawValue && current.eventLevel == .ended) {
            let border = current.eventLevel == .action && !isDone ? Ink.amber : (current.eventLevel == .blocked || current.eventLevel == .failed ? Ink.red : Ink.edge)
            let statusColor = current.eventLevel == .action && !isDone ? Ink.amberText : Ink.soft
            let shownQuote = !current.actionQuote.isEmpty ? current.actionQuote : current.quote
            let host = !current.host.isEmpty ? current.host : WatchLinks.hostLabel(current.url)
            let checked = current.checkedAt > 0 ? WatchUiRules.checkedLine(at: Date(ms: current.checkedAt)) : ""
            let sourceLine = WatchUiRules.entitySourceLine(sourceKind: current.sourceKind, host: host)
            let followUpLine: String = {
                let parts = [
                    current.followUpNote.isEmpty ? nil : current.followUpNote,
                    current.draftSubject.isEmpty ? nil : "Unsent draft ready",
                ].compactMap(\.self)
                return parts.joined(separator: " · ")
            }()
            let endedNote = current.eventLevel == .ended
                ? WatchUiRules.statusDescription(state: .ended, terminalReason: WatchTerminalReason(rawValue: current.terminalState))
                : ""
            let fallbackText = current.entityFacts.isEmpty
                ? (endedNote.isEmpty ? current.summary : endedNote)
                : endedNote
            EntityStatusCard(
                statusWord: headerWord,
                lampTone: lampTone,
                title: current.watchTitle.isEmpty ? current.title : (current.title.isEmpty || current.title == current.watchTitle ? current.watchTitle : "\(current.watchTitle) · \(current.title)"),
                facts: current.entityFacts,
                checkedLine: checked,
                sourceLine: sourceLine,
                quote: shownQuote,
                fallbackSummary: fallbackText,
                noteLines: [current.externalNote, followUpLine],
                disclaimer: current.watchKind == StandingWatchType.entity.rawValue ? StandingWatchRules.cadenceDisclaimer : "",
                statusColor: statusColor,
                border: border,
                accessibilityId: "card-watch-update",
                onTapHeader: openDetail
            ) {
                if let undoAction {
                    HStack(spacing: 12) {
                        Text(current.state == "paused" ? "Paused." : "Marked done.")
                            .voice(.small, Ink.soft)
                        Spacer(minLength: 8)
                        Button("Undo") {
                            undoAction()
                            self.undoAction = nil
                        }
                        .buttonStyle(WordButton(color: Ink.text))
                    }
                } else {
                    cardButtons
                }
            }
        } else {
            let border = current.eventLevel == .action && !isDone ? Ink.amber : (current.eventLevel == .blocked || current.eventLevel == .failed ? Ink.red : Ink.edge)
            VStack(alignment: .leading, spacing: 10) {
                Button(action: openDetail) {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        WatchLamp(tone: lampTone).firstLine(of: .label)
                        Stencil(headerWord, current.eventLevel == .action && !isDone ? Ink.amberText : Ink.soft)
                        Spacer(minLength: 8)
                        Text("Details")
                            .voice(.small, Ink.soft)
                        Image(systemName: "chevron.right")
                            .font(.caption.bold())
                            .foregroundStyle(Ink.faint)
                            .accessibilityHidden(true)
                    }
                    .frame(minHeight: 44)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityHint("Opens watch details")

                Text(current.watchTitle.isEmpty ? current.title : "\(current.watchTitle) · \(current.title)")
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)

                let shownQuote = !current.actionQuote.isEmpty ? current.actionQuote : current.quote
                if !shownQuote.isEmpty {
                    Text("\"\(shownQuote)\"")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                }

                let host = !current.host.isEmpty ? current.host : WatchLinks.hostLabel(current.url)
                let checked = current.checkedAt > 0 ? WatchUiRules.checkedLine(at: Date(ms: current.checkedAt)) : ""
                let meta = [WatchUiRules.sourceLabel(current.sourceKind), host, checked].filter { !$0.isEmpty }.joined(separator: " · ")
                if !meta.isEmpty {
                    Text(WrapWords.hostBreaks(meta))
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if !current.externalNote.isEmpty {
                    Text(current.externalNote)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if !current.followUpNote.isEmpty || !current.draftSubject.isEmpty {
                    let parts = [
                        current.followUpNote.isEmpty ? nil : current.followUpNote,
                        current.draftSubject.isEmpty ? nil : "Unsent draft ready",
                    ].compactMap(\.self)
                    Text(parts.joined(separator: " · "))
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if let undoAction {
                    HStack(spacing: 12) {
                        Text(current.state == "paused" ? "Paused." : "Marked done.")
                            .voice(.small, Ink.soft)
                        Spacer(minLength: 8)
                        Button("Undo") {
                            undoAction()
                            self.undoAction = nil
                        }
                        .buttonStyle(WordButton(color: Ink.text))
                    }
                } else {
                    cardButtons
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(border)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("card-watch-update")
        }
    }

    @ViewBuilder private var cardButtons: some View {
        let hasPortal = WatchLinks.safeWebURL(current.followUpActionUrl) != nil
        let hasUrl = hasPortal || WatchLinks.safeWebURL(current.url) != nil
        let openLabel = hasPortal ? (current.followUpActionLabel.isEmpty ? "Open portal" : current.followUpActionLabel) : (hasUrl ? "Open page" : "Open watch")
        switch current.eventLevel {
        case .action:
            if !isDone {
                ActionPair {
                    Button("Done", action: markDone).buttonStyle(OutlineButton())
                } main: {
                    Button(openLabel, action: openSourcePage).buttonStyle(MainButton())
                }
            } else if hasUrl {
                Button(openLabel, action: openSourcePage).buttonStyle(OutlineButton())
            }
        case .fyi:
            ActionPair {
                Button("Pause", action: pauseWatch).buttonStyle(OutlineButton())
            } main: {
                Button(openLabel, action: openSourcePage).buttonStyle(OutlineButton())
            }
        case .blocked, .failed:
            ActionPair {
                Button("Pause", action: pauseWatch).buttonStyle(OutlineButton())
            } main: {
                Button(openLabel, action: openSourcePage).buttonStyle(MainButton())
            }
        case .ended, .baseline:
            Button("Open watch", action: openDetail).buttonStyle(OutlineButton())
        }
    }
}

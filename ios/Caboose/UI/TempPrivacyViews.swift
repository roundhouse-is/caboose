import SwiftUI

/// Pure UI helpers shared by temporary chat privacy views and unit tests (#478, #479, #480, #482, #483, #484).
nonisolated enum TempPrivacyUI {
    /// Short summary for the "Switches for this chat" row inside the Privacy sheet (avoids repeating "No save").
    static func switchesRowSummary(_ state: TempPrivacyState, localModelAvailable: Bool) -> String {
        let e = state.effective(localModelAvailable: localModelAvailable)
        if e.localOnly { return e.redactText ? "Local only · Redact on" : "Local only · Redact off" }
        var parts: [String] = []
        parts.append(e.webSearch ? "Web on" : "Web off")
        if e.pageReading { parts.append("Pages on") }
        parts.append(e.researchAndTools ? "Tools on" : "Tools off")
        if !e.redactText { parts.append("Redact off") }
        return parts.joined(separator: " · ")
    }

    /// Headline covering both outgoing message text and opted-in attachment findings.
    static func reviewHeadline(for review: RedactionReview) -> String {
        let n = review.totalCount
        if n == 0 { return "No details hidden" }
        return n == 1 ? "Hide 1 detail before send?" : "Hide \(n) details before send?"
    }

    /// Main button label for the pre-send redaction review sheet.
    static func reviewSendLabel(for review: RedactionReview) -> String {
        review.totalCount == 0 ? "Send as typed" : "Send with placeholders"
    }

    /// Counts how many distinct active vault placeholders appear in `text` (RAM only, never persisted).
    static func placeholderCount(in text: String, vault: RedactionVault) -> Int {
        guard !text.isEmpty, text.contains("[") else { return 0 }
        return vault.activePlaceholders.count { text.contains($0) }
    }

    /// Short caption under a sent user message bubble when placeholders replaced details.
    static func hiddenSentLine(count: Int) -> String {
        if count <= 1 { return "1 detail hidden before send" }
        return "\(count) details hidden before send"
    }

    /// Honest result text shown after "Reset memory" (#484).
    static func resetResultLine(_ result: MemoryResetResult) -> String {
        let factNoun = result.deletedFacts == 1 ? "saved fact" : "saved facts"
        let meaningNoun = result.clearedMeaningRows == 1 ? "search entry" : "search entries"
        return "Deleted \(result.deletedFacts) \(factNoun) and cleared \(result.clearedMeaningRows) \(meaningNoun). About me is now Nothing. Chats, Nowledge Mem, and temporary chats are untouched."
    }

    /// Group bullets shown in the three-group temporary chat Privacy sheet (#478, #481, #482).
    static let staysOnPhone: [String] = [
        "Messages, uploads, and backups.",
        "About me, Nowledge Mem, and past chats (off).",
        TempChatLimits.metadataNote,
        "Locked form fields masked first where feasible.",
        TempChatLimits.appSwitcherNote,
    ]

    static func canLeavePhone(card: NetworkPrivacyCard, localOnly: Bool) -> [String] {
        if localOnly {
            return [
                "Local only is on. Nothing leaves this iPhone for this turn.",
                "Remote AI server, web search, and page readers are off while Local only is on.",
            ]
        }
        let serverName = card.server.serverName.isEmpty ? card.server.host : card.server.serverName
        let serverLine = serverName.isEmpty
            ? "Your AI server sees what you send. \(card.server.retentionSummary)"
            : "AI server: \(serverName) sees what you send. \(card.server.retentionSummary)"
        let searchState = card.webSearchOn ? "on" : "off now"
        let searchLine = "Search (\(searchState)): \(card.search.label). \(card.search.retentionLine)"
        let readersLine = "\(card.readersSummary) Visited sites see URLs when opened."
        let ipLine = "IP address and app version: \(card.proxy.ipNote)"
        return [serverLine, searchLine, readersLine, ipLine]
    }

    static let stillLimited: [String] = [
        TempChatLimits.crashAnalyticsNote,
        "Copy or share sends text outside this chat.",
        "Earlier ordinary chats may still exist at your AI provider.",
    ]

    /// Mutates a single item decision inside a `RedactionReview` (message or opted-in attachment part).
    static func updateDecision(
        in review: inout RedactionReview,
        attachmentIndex: Int?,
        partIndex: Int?,
        itemId: UUID,
        decision: RedactionItem.Decision
    ) {
        if let attachmentIndex, let partIndex {
            guard review.attachments.indices.contains(attachmentIndex),
                  review.attachments[attachmentIndex].parts.indices.contains(partIndex) else { return }
            review.attachments[attachmentIndex].parts[partIndex].setDecision(itemId, decision)
        } else {
            review.message.setDecision(itemId, decision)
        }
    }

    /// Replaces custom edit text in `RedactionReview`; blank input removes the span.
    static func updateEdit(
        in review: inout RedactionReview,
        attachmentIndex: Int?,
        partIndex: Int?,
        itemId: UUID,
        replacement: String
    ) {
        if let attachmentIndex, let partIndex {
            guard review.attachments.indices.contains(attachmentIndex),
                  review.attachments[attachmentIndex].parts.indices.contains(partIndex) else { return }
            review.attachments[attachmentIndex].parts[partIndex].edit(itemId, to: replacement)
        } else {
            review.message.edit(itemId, to: replacement)
        }
    }

    /// Decision label displayed alongside each item in the redaction review card.
    static func decisionBadge(for item: RedactionItem) -> String {
        switch item.decision {
        case .redact: item.placeholder
        case .keep: "Keep real value"
        case .remove: "Removed"
        case .edit(let custom): custom
        }
    }
}

/// Destinations inside the temporary chat Privacy sheet (#478, #479, #483, #484).
enum TempPrivacyRoute: Hashable {
    case switches
    case searchProvider
    case networkProxy
    case memorySummary
}

/// One compact bar under the temporary chat header: live status line + labeled Privacy (i) button (#478, #479).
struct TempPrivacyHeaderBar: View {
    let statusLine: String
    let openPrivacy: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let layout = type.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
            : AnyLayout(HStackLayout(alignment: .center, spacing: 10))
        layout {
            Text(statusLine)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("temp-status-line")
            Button(action: openPrivacy) {
                HStack(spacing: 6) {
                    Image(systemName: "info.circle")
                        .imageScale(.medium)
                        .accessibilityHidden(true)
                    Text(TempPrivacyCopy.privacyButtonLabel)
                        .voice(.smallStrong, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(minWidth: 44, minHeight: 44)
                .background(Ink.surface, in: .rect(cornerRadius: 16, style: .circular))
                .overlay {
                    RoundedRectangle(cornerRadius: 16, style: .circular)
                        .strokeBorder(Ink.edge, lineWidth: 1.5)
                }
                .contentShape(.rect(cornerRadius: 16, style: .circular))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(TempPrivacyCopy.privacyButtonAccessibility)
            .accessibilityIdentifier("temp-privacy-button")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        .background(Ink.raised)
    }
}

/// Calm empty state for a temporary chat (#478, #481, #482, #483). No blocking warning dialog.
struct TempChatEmptyCard: View {
    let card: NetworkPrivacyCard
    let localOnly: Bool
    let openSearchProvider: () -> Void
    let openPrivacy: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(TempPrivacyCopy.emptyDetail)
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            VStack(alignment: .leading, spacing: 8) {
                Stencil("Server & search", Ink.soft)
                let serverName = card.server.serverName.isEmpty ? card.server.host : card.server.serverName
                if !serverName.isEmpty {
                    Text("AI server: \(serverName). \(card.server.retentionSummary)")
                        .voice(.small, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if localOnly {
                    Text("Local only is on. Nothing leaves this iPhone for this turn.")
                        .voice(.small, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                } else if card.webSearchOn {
                    Text("\(card.search.label). \(card.readersSummary)")
                        .voice(.small, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(card.proxy.ipNote)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Search provider details", action: openSearchProvider)
                        .buttonStyle(WordButton(color: Ink.redText))
                } else {
                    Text("Search is off. Tap Privacy to see what can leave this phone or change switches.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Open Privacy details", action: openPrivacy)
                        .buttonStyle(WordButton(color: Ink.redText))
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(Ink.line, fill: Ink.surface)

            Text("\(TempChatLimits.metadataNote) \(TempChatLimits.appSwitcherNote)")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Three-layer progressive disclosure sheet opened from the Privacy (i) button (#478-#484).
struct TempPrivacySheet: View {
    @Bindable var chat: ChatModel
    var initialRoute: TempPrivacyRoute? = nil
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var path: [TempPrivacyRoute] = []
    @State private var showHidden = false
    @State private var showLimits = false

    var body: some View {
        NavigationStack(path: $path) {
            overview
                .navigationTitle("Temporary chat privacy")
                .toolbarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Close", systemImage: "xmark") { dismiss() }
                            .tint(Ink.text)
                    }
                }
                .navigationDestination(for: TempPrivacyRoute.self) { route in
                    switch route {
                    case .switches:
                        TempSwitchesPage(chat: chat)
                    case .searchProvider:
                        TempSearchProviderPage(chat: chat)
                    case .networkProxy:
                        TempNetworkProxyPage(chat: chat)
                    case .memorySummary:
                        MemorySummaryPage()
                    }
                }
        }
        .presentationBackground(Ink.ground)
        .onAppear {
            if let initialRoute, path.isEmpty {
                path = [initialRoute]
            }
        }
    }

    private var overview: some View {
        let localReady = app.onDeviceModelAvailable()
        let effective = chat.effectiveTempPrivacy
        let card = chat.networkPrivacyCard
        let memory = app.memorySummary()

        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Read in 10 seconds. No hidden history on this phone.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)

                privacyGroup(
                    title: "Stays on this phone",
                    lamp: Ink.green,
                    items: TempPrivacyUI.staysOnPhone
                )
                privacyGroup(
                    title: "Can leave this phone",
                    lamp: Ink.amber,
                    items: TempPrivacyUI.canLeavePhone(card: card, localOnly: effective.localOnly)
                )
                privacyGroup(
                    title: "Still limited",
                    lamp: Ink.faint,
                    items: TempPrivacyUI.stillLimited
                )

                VStack(spacing: 0) {
                    routeRow(
                        title: "Switches for this chat",
                        line: TempPrivacyUI.switchesRowSummary(chat.tempPrivacy, localModelAvailable: localReady),
                        route: .switches
                    )
                    Rule()
                    routeRow(
                        title: "Search provider",
                        line: "\(card.search.label) · \(card.readersSummary)",
                        route: .searchProvider
                    )
                    Rule()
                    routeRow(
                        title: "Network & proxy",
                        line: card.proxy.configured ? card.proxy.label : "No proxy · IP visible",
                        route: .networkProxy
                    )
                    Rule()
                    routeRow(
                        title: "Memory summary and reset",
                        line: memory.aboutMeStatusLine,
                        route: .memorySummary
                    )
                }
                .card(Ink.edge, fill: Ink.surface)

                VStack(alignment: .leading, spacing: 10) {
                    DisclosureGroup("What is hidden?", isExpanded: $showHidden) {
                        WhatIsHiddenView()
                            .padding(.top, 8)
                    }
                    .voice(.strong, Ink.text)
                    .tint(Ink.text)

                    Rule()

                    DisclosureGroup("More platform limits", isExpanded: $showLimits) {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(TempChatLimits.snapshotLimitNote)
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                            Text(TempChatLimits.metadataLimitNote)
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(.top, 8)
                    }
                    .voice(.strong, Ink.text)
                    .tint(Ink.text)
                }
                .padding(14)
                .card(Ink.line, fill: Ink.surface)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollIndicators(.visible)
        .grounded()
    }

    private func privacyGroup(title: String, lamp: Color, items: [String]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Lamp(color: lamp, size: 9)
                Text(title)
                    .voice(.strong, Ink.text)
                    .accessibilityAddTraits(.isHeader)
            }
            ForEach(items, id: \.self) { line in
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text("·")
                        .voice(.smallStrong, Ink.soft)
                        .accessibilityHidden(true)
                    Text(line)
                        .voice(.small, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.line, fill: Ink.surface)
    }

    private func routeRow(title: String, line: String, route: TempPrivacyRoute) -> some View {
        NavigationLink(value: route) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .voice(.strong, Ink.text)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(line)
                        .voice(.small, Ink.soft)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right")
                    .font(.caption.bold())
                    .foregroundStyle(Ink.faint)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(minHeight: 50)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

/// Reusable toggle row that stacks cleanly at accessibility text sizes with >=44pt targets.
struct TempPrivacyToggleRow: View {
    let title: String
    let detail: String
    @Binding var isOn: Bool
    var disabled = false
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) {
                    labelText
                    Toggle("", isOn: $isOn)
                        .labelsHidden()
                        .tint(Ink.green)
                        .disabled(disabled)
                        .frame(minHeight: 44, alignment: .leading)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
            } else {
                Toggle(isOn: $isOn) {
                    labelText
                }
                .tint(Ink.green)
                .disabled(disabled)
                .frame(minHeight: 44)
            }
        }
        .padding(.vertical, 6)
    }

    private var labelText: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .voice(.body, disabled ? Ink.soft : Ink.text)
                .fixedSize(horizontal: false, vertical: true)
            if !detail.isEmpty {
                Text(detail)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Per-chat privacy switches page inside the Privacy sheet (#479, #483).
struct TempSwitchesPage: View {
    @Bindable var chat: ChatModel
    @Environment(AppModel.self) private var app
    @State private var privateModeNote: String?

    var body: some View {
        let localReady = app.onDeviceModelAvailable()
        let effective = chat.effectiveTempPrivacy
        let card = chat.networkPrivacyCard

        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Changes apply here only. Start safe; turn on only what you need.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)

                Text(chat.tempStatusLine)
                    .voice(.smallStrong, Ink.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Ink.raised, in: .rect(cornerRadius: 12))
                    .accessibilityLabel("Current status: \(chat.tempStatusLine)")

                VStack(spacing: 4) {
                    TempPrivacyToggleRow(
                        title: "Web search",
                        detail: effective.localOnly
                            ? "Off while Local only is on."
                            : "Starts on and remembers your last choice.",
                        isOn: Binding(
                            get: { effective.webSearch },
                            set: { chat.setTempWebSearch($0) }
                        ),
                        disabled: effective.localOnly
                    )
                    Rule()
                    TempPrivacyToggleRow(
                        title: "Page reading",
                        detail: effective.localOnly
                            ? "Off while Local only is on."
                            : "Reads pages directly. Free reader fallbacks stay off.",
                        isOn: Binding(
                            get: { effective.pageReading },
                            set: { chat.setTempPageReading($0) }
                        ),
                        disabled: effective.localOnly
                    )
                    if effective.pageReading && !effective.localOnly {
                        Rule()
                        TempPrivacyToggleRow(
                            title: "Free page readers",
                            detail: card.freeReadersNote,
                            isOn: Binding(
                                get: { chat.tempPrivacy.readerFallbacks },
                                set: { chat.setTempReaderFallbacks($0) }
                            )
                        )
                    }
                    Rule()
                    TempPrivacyToggleRow(
                        title: "Research and tools",
                        detail: effective.localOnly
                            ? "Off while Local only is on."
                            : "Off blocks browser, mail, and phone actions.",
                        isOn: Binding(
                            get: { effective.researchAndTools },
                            set: { chat.setTempResearchAndTools($0) }
                        ),
                        disabled: effective.localOnly
                    )
                    if localReady {
                        Rule()
                        TempPrivacyToggleRow(
                            title: "Local only",
                            detail: "Uses the on-device model. Nothing leaves this iPhone.",
                            isOn: Binding(
                                get: { chat.tempPrivacy.localOnly },
                                set: { chat.setTempLocalOnly($0) }
                            )
                        )
                    }
                    Rule()
                    TempPrivacyToggleRow(
                        title: "Hide personal details",
                        detail: "Review names, emails, and IDs before send.",
                        isOn: Binding(
                            get: { chat.tempPrivacy.redactText },
                            set: { chat.setTempRedactText($0) }
                        )
                    )
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .card(Ink.line, fill: Ink.surface)

                if !localReady {
                    Text(TempPrivacyCopy.localOnlyUnavailable)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if effective.webSearch && !effective.localOnly {
                    TempSearchProviderCard(card: card)
                }

                NavigationLink(value: TempPrivacyRoute.networkProxy) {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Network & proxy").voice(.strong, Ink.text)
                            Text(card.proxy.configured ? card.proxy.label : "No proxy · IP visible")
                                .voice(.small, Ink.soft)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: "chevron.right")
                            .font(.caption.bold())
                            .foregroundStyle(Ink.faint)
                            .accessibilityHidden(true)
                    }
                    .padding(14)
                    .frame(minHeight: 50)
                    .card(Ink.line, fill: Ink.surface)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)

                VStack(alignment: .leading, spacing: 10) {
                    Text("For ordinary chats too")
                        .voice(.strong, Ink.text)
                        .accessibilityAddTraits(.isHeader)
                    Text("Apply these same safe defaults to new ordinary chats. Existing chats stay unchanged.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Use Private mode") {
                        let result = chat.applyPrivateMode()
                        privateModeNote = result.note
                        AccessibilityNotification.Announcement(result.note).post()
                    }
                    .buttonStyle(OutlineButton())
                    if let privateModeNote {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Lamp(color: Ink.green, size: 9).firstLine(of: .small)
                            Text(privateModeNote)
                                .voice(.small, Ink.text)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.line, fill: Ink.surface)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
        .navigationTitle("This chat")
        .toolbarTitleDisplayMode(.inline)
    }
}

/// Compact provider retention and network identity card driven by `NetworkPrivacyCard` (#483).
struct TempSearchProviderCard: View {
    let card: NetworkPrivacyCard
    @State private var openSearchSettings = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Lamp(color: card.search.recommended ? Ink.green : Ink.amber, size: 9)
                Text("Search provider")
                    .voice(.strong, Ink.text)
                    .accessibilityAddTraits(.isHeader)
            }
            Text("\(card.search.label). \(card.search.retentionLine)")
                .voice(.small, Ink.text)
                .fixedSize(horizontal: false, vertical: true)

            if !card.search.recommended {
                Text("\(card.recommendedSearch.label) · Recommended. \(card.recommendedSearch.retentionLine)")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Rule()

            Text(card.readersSummary)
                .voice(.smallStrong, Ink.text)
                .fixedSize(horizontal: false, vertical: true)
            Text(card.freeReadersNote)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            Rule()

            Text(card.proxy.ipNote)
                .voice(.smallStrong, Ink.text)
                .fixedSize(horizontal: false, vertical: true)
            Text(card.proxy.ephemeralHeadersNote)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            Button(card.search.recommended ? "Manage web search" : "Set up \(card.recommendedSearch.label)") {
                openSearchSettings = true
            }
            .buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.line, fill: Ink.surface)
        .sheet(isPresented: $openSearchSettings) {
            NavigationStack {
                SearchView()
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Done") { openSearchSettings = false }
                                .tint(Ink.text)
                        }
                    }
            }
            .presentationBackground(Ink.ground)
        }
    }
}

/// Full search provider facts page behind the Privacy sheet (#483).
struct TempSearchProviderPage: View {
    @Bindable var chat: ChatModel

    var body: some View {
        let card = chat.networkPrivacyCard
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                TempSearchProviderCard(card: card)

                VStack(alignment: .leading, spacing: 10) {
                    Text("Provider comparison")
                        .voice(.strong, Ink.text)
                        .accessibilityAddTraits(.isHeader)
                    ForEach(Array(SearchPrivacyFact.recommendedChoices.enumerated()), id: \.element.kind) { idx, fact in
                        if idx > 0 { Rule() }
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 8) {
                                Text(fact.label).voice(.smallStrong, Ink.text)
                                if fact.recommended {
                                    Text("Recommended")
                                        .voice(.label, Ink.green)
                                }
                            }
                            Text(fact.retentionLine)
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.line, fill: Ink.surface)

                NavigationLink(value: TempPrivacyRoute.networkProxy) {
                    HStack {
                        Text("Network & proxy")
                            .voice(.strong, Ink.text)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: "chevron.right")
                            .font(.caption.bold())
                            .foregroundStyle(Ink.faint)
                            .accessibilityHidden(true)
                    }
                    .padding(14)
                    .frame(minHeight: 50)
                    .card(Ink.line, fill: Ink.surface)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
        .navigationTitle("Search provider")
        .toolbarTitleDisplayMode(.inline)
    }
}

/// Network identity, headers, and optional proxy/relay note (#483).
struct TempNetworkProxyPage: View {
    @Bindable var chat: ChatModel

    var body: some View {
        let card = chat.networkPrivacyCard
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Your network address")
                        .voice(.strong, Ink.text)
                        .accessibilityAddTraits(.isHeader)
                    Text(card.proxy.ipNote)
                        .voice(.body, Ink.text)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(card.proxy.ephemeralHeadersNote)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Text("Requests also send the app version and language. A nearby search can send a region code.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.line, fill: Ink.surface)

                VStack(alignment: .leading, spacing: 8) {
                    Text("Optional proxy or relay")
                        .voice(.strong, Ink.text)
                        .accessibilityAddTraits(.isHeader)
                    Text("Current proxy: \(card.proxy.label).")
                        .voice(.smallStrong, Ink.text)
                    Text("Caboose ships no relay server. To hide your IP address from your AI server or search provider, use a VPN or proxy that you control on this iPhone.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.line, fill: Ink.surface)

                Text(TempChatLimits.snapshotLimitNote)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
        .navigationTitle("Network & proxy")
        .toolbarTitleDisplayMode(.inline)
    }
}

/// Two-column "Hidden first" vs "Still leaves" explainer behind (i) on redaction review and Privacy sheet (#480).
struct WhatIsHiddenView: View {
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            let layout = type.isAccessibilitySize
                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12))
                : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
            layout {
                column("Hidden first", items: RedactionDetector.hiddenFirst, color: Ink.green)
                column("Still leaves", items: RedactionDetector.stillLeaves, color: Ink.amber)
            }
            Text(RedactionDetector.explainerCaveat)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            Text(TempPrivacyCopy.attachmentRedactOffNote)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func column(_ title: String, items: [String], color: Color) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 6) {
                Lamp(color: color, size: 8)
                Text(title)
                    .voice(.smallStrong, Ink.text)
                    .accessibilityAddTraits(.isHeader)
            }
            ForEach(items, id: \.self) { line in
                Text(line)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Identifiable wrapper so `Composer` can present a calm redaction review sheet.
struct PendingRedaction: Identifiable {
    let id = UUID()
    var review: RedactionReview
}

/// Calm pre-send redaction review sheet (#480). Mapping stays in RAM only and is never persisted.
struct RedactionReviewSheet: View {
    @State var review: RedactionReview
    let onSend: (RedactionReview) -> Void
    let onTurnOffForChat: () -> Void
    let onEditMessage: () -> Void

    @State private var showInfo = false
    @State private var showPreview = false
    @State private var editing: EditTarget?
    @State private var editDraft = ""
    @Environment(\.dynamicTypeSize) private var type

    private struct EditTarget: Identifiable, Equatable {
        let attachmentIndex: Int?
        let partIndex: Int?
        let itemId: UUID
        var id: String { "\(attachmentIndex ?? -1)-\(partIndex ?? -1)-\(itemId.uuidString)" }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Text(TempPrivacyUI.reviewHeadline(for: review))
                                .voice(.title, Ink.text)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .accessibilityAddTraits(.isHeader)
                            Button {
                                showInfo.toggle()
                            } label: {
                                Image(systemName: "info.circle")
                                    .font(.title3)
                                    .foregroundStyle(Ink.text)
                                    .target()
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("What is hidden?")
                        }
                        Text("We send placeholders. We put real values back on this phone.")
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if showInfo {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("What is hidden?")
                                .voice(.strong, Ink.text)
                                .accessibilityAddTraits(.isHeader)
                            WhatIsHiddenView()
                        }
                        .padding(14)
                        .card(Ink.line, fill: Ink.surface)
                    }

                    if !review.message.items.isEmpty {
                        itemSection(
                            title: "Your message",
                            items: review.message.items,
                            attachmentIndex: nil,
                            partIndex: nil
                        )
                    }

                    ForEach(Array(review.attachments.enumerated()), id: \.element.id) { aIdx, att in
                        ForEach(Array(att.parts.enumerated()), id: \.offset) { pIdx, part in
                            if !part.items.isEmpty {
                                let partTitle = att.parts.count > 1 ? "\(att.name) · part \(pIdx + 1)" : att.name
                                itemSection(
                                    title: partTitle,
                                    items: part.items,
                                    attachmentIndex: aIdx,
                                    partIndex: pIdx
                                )
                            }
                        }
                    }

                    DisclosureGroup("Preview before send", isExpanded: $showPreview) {
                        VStack(alignment: .leading, spacing: 10) {
                            let previewText = review.message.rendered().text
                            if !previewText.isEmpty {
                                Text(previewText)
                                    .voice(.monoSmall, Ink.text)
                                    .textSelection(.enabled)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                            ForEach(review.attachments) { att in
                                ForEach(Array(att.parts.enumerated()), id: \.offset) { pIdx, part in
                                    if !part.items.isEmpty {
                                        let label = att.parts.count > 1 ? "\(att.name) · part \(pIdx + 1)" : att.name
                                        Stencil(label, Ink.soft)
                                        Text(part.rendered().text)
                                            .voice(.monoSmall, Ink.soft)
                                            .fixedSize(horizontal: false, vertical: true)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                }
                            }
                        }
                        .padding(.top, 8)
                    }
                    .voice(.strong, Ink.text)
                    .tint(Ink.text)
                    .padding(14)
                    .card(Ink.line, fill: Ink.surface)

                    VStack(alignment: .leading, spacing: 6) {
                        Button("Turn off for this chat") {
                            onTurnOffForChat()
                        }
                        .buttonStyle(WordButton(color: Ink.redText))
                        Text("Sends text as typed. Mapping stays in memory only. Never saved.")
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)
            .grounded()
            .navigationTitle("Review details")
            .toolbarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                ActionPair {
                    Button("Edit message") { onEditMessage() }
                        .buttonStyle(OutlineButton())
                } main: {
                    Button(TempPrivacyUI.reviewSendLabel(for: review)) { onSend(review) }
                        .buttonStyle(MainButton())
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(Ink.ground)
                .overlay(alignment: .top) { Rule() }
            }
        }
        .presentationBackground(Ink.ground)
    }

    private func itemSection(
        title: String,
        items: [RedactionItem],
        attachmentIndex: Int?,
        partIndex: Int?
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Stencil(title, Ink.soft)
            ForEach(items) { item in
                let target = EditTarget(attachmentIndex: attachmentIndex, partIndex: partIndex, itemId: item.id)
                let isEditing = editing == target
                VStack(alignment: .leading, spacing: 8) {
                    let head = type.isAccessibilitySize
                        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
                        : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
                    head {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.original)
                                .voice(.body, Ink.text)
                                .fixedSize(horizontal: false, vertical: true)
                            Text(item.kind.label)
                                .voice(.small, Ink.soft)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Text(TempPrivacyUI.decisionBadge(for: item))
                            .voice(.monoSmall, badgeColor(item.decision))
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if isEditing {
                        VStack(alignment: .leading, spacing: 8) {
                            TextField("Replacement", text: $editDraft, prompt: Text("[NAME_1]").foregroundStyle(Ink.faint))
                                .voice(.mono)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .padding(10)
                                .card(Ink.edge, fill: Ink.ground)
                                .accessibilityLabel("Replacement for \(item.original)")
                            ActionPair {
                                Button("Cancel") { editing = nil }
                                    .buttonStyle(OutlineButton(inline: true))
                            } main: {
                                Button("Save") {
                                    TempPrivacyUI.updateEdit(
                                        in: &review,
                                        attachmentIndex: attachmentIndex,
                                        partIndex: partIndex,
                                        itemId: item.id,
                                        replacement: editDraft
                                    )
                                    editing = nil
                                }
                                .buttonStyle(OutlineButton(inline: true))
                            }
                        }
                    } else {
                        Wrap(gap: 8) {
                            Button("Edit") {
                                editDraft = item.replacement.isEmpty ? item.placeholder : item.replacement
                                editing = target
                            }
                            .buttonStyle(WordButton(color: Ink.text))
                            .accessibilityLabel("Edit replacement for \(item.original)")

                            if item.decision == .keep || item.decision == .remove {
                                Button("Hide") {
                                    TempPrivacyUI.updateDecision(
                                        in: &review,
                                        attachmentIndex: attachmentIndex,
                                        partIndex: partIndex,
                                        itemId: item.id,
                                        decision: .redact
                                    )
                                }
                                .buttonStyle(WordButton(color: Ink.text))
                                .accessibilityLabel("Hide \(item.original)")
                            } else {
                                Button("Keep") {
                                    TempPrivacyUI.updateDecision(
                                        in: &review,
                                        attachmentIndex: attachmentIndex,
                                        partIndex: partIndex,
                                        itemId: item.id,
                                        decision: .keep
                                    )
                                }
                                .buttonStyle(WordButton(color: Ink.text))
                                .accessibilityLabel("Keep \(item.original)")
                            }

                            if item.decision != .remove {
                                Button("Remove") {
                                    TempPrivacyUI.updateDecision(
                                        in: &review,
                                        attachmentIndex: attachmentIndex,
                                        partIndex: partIndex,
                                        itemId: item.id,
                                        decision: .remove
                                    )
                                }
                                .buttonStyle(WordButton(color: Ink.redText))
                                .accessibilityLabel("Remove \(item.original)")
                            }
                        }
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.line, fill: Ink.surface)
            }
        }
    }

    private func badgeColor(_ decision: RedactionItem.Decision) -> Color {
        switch decision {
        case .redact: Ink.green
        case .keep: Ink.amberText
        case .remove: Ink.redText
        case .edit: Ink.text
        }
    }
}

/// One-page Memory summary with unified Reset memory action and collapsed individual switches (#484).
struct MemorySummaryPage: View {
    @Environment(AppModel.self) private var app
    @State private var confirmReset = false
    @State private var lastResult: MemoryResetResult?
    @State private var showSwitches = false

    var body: some View {
        let summary = app.memorySummary()
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(MemorySummary.tempChatIgnoresNote)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)

                if let lastResult {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 8) {
                            Lamp(color: Ink.green, size: 9)
                            Text("Memory reset")
                                .voice(.strong, Ink.text)
                                .accessibilityAddTraits(.isHeader)
                        }
                        Text(TempPrivacyUI.resetResultLine(lastResult))
                            .voice(.small, Ink.text)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .card(Ink.green, fill: Ink.greenFill)
                }

                VStack(spacing: 0) {
                    summaryRow("About me", summary.aboutMeStatusLine)
                    Rule()
                    summaryRow(
                        "Nowledge Mem",
                        summary.nowledgeMemOn
                            ? (summary.nowledgeMemSyncOn ? "On · sync on" : "On · sync off")
                            : "Off"
                    )
                    Rule()
                    summaryRow("Past-chat search", summary.pastChatSearchOn ? "On" : "Off")
                }
                .card(Ink.edge, fill: Ink.surface)

                VStack(alignment: .leading, spacing: 10) {
                    Text("Reset memory")
                        .voice(.strong, Ink.text)
                        .accessibilityAddTraits(.isHeader)
                    Text(summary.resetDescription)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Reset memory") { confirmReset = true }
                        .buttonStyle(OutlineButton())
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card(Ink.line, fill: Ink.surface)

                Text(MemorySummary.providerLimitNote)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)

                DisclosureGroup("Individual switches", isExpanded: $showSwitches) {
                    VStack(spacing: 4) {
                        TempPrivacyToggleRow(
                            title: "About me",
                            detail: "Uses and saves facts from ordinary chats.",
                            isOn: Binding(
                                get: { !app.settings.aboutOff },
                                set: { app.settings.aboutOff = !$0 }
                            )
                        )
                        if !app.settings.aboutOff {
                            Rule()
                            TempPrivacyToggleRow(
                                title: "Count trips and bills",
                                detail: "Counts repeating facts locally on this iPhone.",
                                isOn: Binding(
                                    get: { app.settings.aboutCount },
                                    set: { on in Task { await app.countInsights(on: on) } }
                                )
                            )
                        }
                        if !app.settings.mem.url.isEmpty {
                            Rule()
                            TempPrivacyToggleRow(
                                title: "Nowledge Mem",
                                detail: "Reads and saves memory in your Mem server.",
                                isOn: Binding(
                                    get: { app.settings.mem.on },
                                    set: { app.mem.turn($0) }
                                )
                            )
                        }
                        if app.settings.mem.active {
                            Rule()
                            TempPrivacyToggleRow(
                                title: "Nowledge Mem sync",
                                detail: "Syncs ordinary chats to your Mem server.",
                                isOn: Binding(
                                    get: { app.settings.mem.sync },
                                    set: { app.mem.sync.turn($0) }
                                )
                            )
                        }
                        Rule()
                        TempPrivacyToggleRow(
                            title: "Past-chat search",
                            detail: "Lets ordinary chats search earlier chats.",
                            isOn: Binding(
                                get: { Tools.named(PastChats.name).map { app.settings.level($0) != .off } ?? false },
                                set: { on in
                                    let usual = Tools.named(PastChats.name)?.usual ?? .auto
                                    app.settings.levels[PastChats.name] = on ? usual : .off
                                }
                            )
                        )
                    }
                    .padding(.top, 8)
                }
                .voice(.strong, Ink.text)
                .tint(Ink.text)
                .padding(14)
                .card(Ink.line, fill: Ink.surface)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .grounded()
        .navigationTitle("Memory summary")
        .toolbarTitleDisplayMode(.inline)
        .choices(
            $confirmReset,
            "Reset memory?",
            note: "\(summary.resetDescription)\n\n\(MemorySummary.providerLimitNote)"
        ) {
            [Choice(label: "Reset memory", red: true) {
                let result = app.resetMemory()
                lastResult = result
                AccessibilityNotification.Announcement(TempPrivacyUI.resetResultLine(result)).post()
            }]
        }
    }

    private func summaryRow(_ title: String, _ value: String) -> some View {
        TrailingValueRow {
            Text(title).voice(.strong, Ink.text)
        } value: {
            Text(value).voice(.small, Ink.soft)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(minHeight: 48)
    }
}

/// Confirmation sheet presented before text, images, audio, or files leave a temporary chat (#482).
struct TemporaryResidueSheet: View {
    let warning: TemporaryResidueWarning
    let onCancel: () -> Void
    let onConfirm: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(warning.title)
                .voice(.title, Ink.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            Text(warning.body)
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            ActionPair {
                Button(warning.cancelLabel, action: onCancel)
                    .buttonStyle(OutlineButton())
            } main: {
                Button(warning.confirmLabel, action: onConfirm)
                    .buttonStyle(MainButton())
            }
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .grounded()
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
        .presentationBackground(Ink.ground)
    }
}

/// URL wrapper for presenting `SystemShare` via `.sheet(item:)`.
struct IdentifiableShareURL: Identifiable {
    let id = UUID()
    let url: URL
}

/// Text wrapper for presenting `SystemShare` via `.sheet(item:)`.
struct IdentifiableShareText: Identifiable {
    let id = UUID()
    let text: String
}

/// Defers confirm and cancel until the warning sheet finishes dismissing so chained modals are not dropped.
nonisolated struct TemporaryResiduePresentation: Equatable, Sendable {
    enum DismissOutcome: Equatable, Sendable { case none, confirm, cancel }

    var presenting = false
    var confirmed = false
    var activeWarning: TemporaryResidueWarning?

    mutating func sync(pending: TemporaryResidueWarning?) {
        if let pending {
            activeWarning = pending
            confirmed = false
            presenting = true
        } else {
            confirmed = false
            presenting = false
        }
    }

    mutating func requestConfirm() {
        confirmed = true
        presenting = false
    }

    mutating func requestCancel() {
        confirmed = false
        presenting = false
    }

    mutating func finishDismiss(currentPending: TemporaryResidueWarning?) -> DismissOutcome {
        guard !presenting else { return .none }
        let shouldConfirm = confirmed
        let dismissed = activeWarning
        confirmed = false
        activeWarning = nil
        if shouldConfirm { return .confirm }
        if let dismissed, currentPending == dismissed { return .cancel }
        return .none
    }
}

private struct TemporaryResidueAlertModifier: ViewModifier {
    let residue: TemporaryResidueState
    @State private var presentation = TemporaryResiduePresentation()

    func body(content: Content) -> some View {
        content
            .onChange(of: residue.pendingWarning, initial: true) { _, next in
                presentation.sync(pending: next)
            }
            .sheetUnderLock(isPresented: $presentation.presenting, onDismiss: handleDismiss, when: .closes) {
                if let warning = presentation.activeWarning ?? residue.pendingWarning {
                    TemporaryResidueSheet(
                        warning: warning,
                        onCancel: { presentation.requestCancel() },
                        onConfirm: { presentation.requestConfirm() }
                    )
                }
            }
    }

    private func handleDismiss() {
        switch presentation.finishDismiss(currentPending: residue.pendingWarning) {
        case .confirm: residue.confirm()
        case .cancel: residue.cancel()
        case .none: break
        }
    }
}

extension View {
    func temporaryResidueAlert(_ residue: TemporaryResidueState) -> some View {
        modifier(TemporaryResidueAlertModifier(residue: residue))
    }
}

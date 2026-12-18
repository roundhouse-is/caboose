import SwiftUI

/// Status lamp for a Connections row: solid dot for states with a known link,
/// subtle pulsing amber ring/dot while checking, and a hollow edge-ring for Set up / Not asked.
struct ConnLamp: View {
    let state: ConnState
    let checking: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pulse = false

    var body: some View {
        Group {
            if checking {
                Circle()
                    .fill(Ink.amber)
                    .frame(width: 9, height: 9)
                    .opacity(reduceMotion ? 1.0 : (pulse ? 0.38 : 1.0))
                    .onAppear {
                        guard !reduceMotion else { return }
                        withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) {
                            pulse = true
                        }
                    }
            } else if state == .setUp {
                Circle()
                    .strokeBorder(Ink.edge, lineWidth: 2)
                    .frame(width: 9, height: 9)
            } else {
                Circle()
                    .fill(dotColor)
                    .frame(width: 9, height: 9)
            }
        }
        .accessibilityHidden(true)
    }

    private var dotColor: Color {
        switch state {
        case .on: Ink.green
        case .off: Ink.faint
        case .needsYou: Ink.amber
        case .notWorking: Ink.red
        case .setUp: Ink.faint
        }
    }
}

/// Section header for Connections showing only `Needs you` count.
struct ConnectionsHeaderView: View {
    let needsYou: Int
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 2) {
                    Stencil("Connections", Ink.soft)
                    if needsYou == 1 {
                        Stencil("1 needs you", Ink.amberText)
                    } else if needsYou > 1 {
                        Stencil("\(needsYou) need you", Ink.amberText)
                    }
                }
            } else {
                HStack(spacing: 4) {
                    Stencil("Connections", Ink.soft)
                    if needsYou == 1 {
                        Stencil("· 1 needs you", Ink.amberText)
                    } else if needsYou > 1 {
                        Stencil("· \(needsYou) need you", Ink.amberText)
                    }
                }
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(ConnRules.heading(needsYou: needsYou))
    }
}

/// Unified row inside Connections: lamp, name, status line,
/// and either a state word or a trailing/stacked action pill.
struct ConnectionRowView: View {
    let row: ConnRow
    @Environment(\.dynamicTypeSize) private var typeSize

    private var stackTrailing: Bool {
        typeSize.isAccessibilitySize || (row.action?.count ?? 0) > 12
    }

    var body: some View {
        Group {
            if stackTrailing {
                VStack(alignment: .leading, spacing: 8) {
                    mainBody
                    trailingBadge
                        .padding(.leading, 21)
                }
            } else {
                HStack(alignment: .center, spacing: 12) {
                    mainBody
                    Spacer(minLength: 8)
                    trailingBadge
                }
            }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
        .onChange(of: row.state) { _, newState in
            AccessibilityNotification.Announcement("\(row.name): \(newState.tag)").post()
        }
    }

    private var mainBody: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            ConnLamp(state: row.state, checking: row.checking).firstLine(of: row.monoName ? .mono : .body)
            VStack(alignment: .leading, spacing: 2) {
                Text(WrapWords.email(row.name))
                    .voice(row.monoName ? .mono : .body, Ink.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityLabel(row.name)
                if !row.line.isEmpty {
                    Text(row.line)
                        .voice(.small, Ink.faint)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }

    @ViewBuilder
    private var trailingBadge: some View {
        if let action = row.action {
            Text(action)
                .voice(.smallStrong, actionColor)
                .padding(.horizontal, 11)
                .padding(.vertical, 5)
                .background(Capsule().fill(Ink.surface))
                .overlay(Capsule().strokeBorder(Ink.edge, lineWidth: 1))
                .fixedSize(horizontal: true, vertical: true)
        } else {
            Text(row.tag)
                .voice(.smallStrong, tagColor)
                .fixedSize(horizontal: true, vertical: true)
        }
    }

    private var tagColor: Color {
        switch row.state {
        case .on: Ink.green
        case .off, .setUp: Ink.faint
        case .needsYou: Ink.amberText
        case .notWorking: Ink.redText
        }
    }

    private var actionColor: Color {
        switch row.state {
        case .needsYou: Ink.amberText
        default: Ink.text
        }
    }
}

/// One quiet suggestion: No thanks first, then the one action that sets it up.
struct SuggestionCardView: View {
    let line: String
    let button: String
    var decline = "No thanks"
    let onAccept: () -> Void
    let onDecline: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Pair {
                Button(decline) { onDecline() }.buttonStyle(OutlineButton())
                Button(button) { onAccept() }.buttonStyle(MainButton())
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Ink.edge, lineWidth: 1))
        .padding(.top, 4)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Suggestion. \(line). Actions: \(decline), \(button).")
    }
}

/// Quiet suggestion card rendered under the newest assistant answer when a missing ability would have helped.
struct ConnOfferCard: View {
    let offer: ChatOffer
    let onAccept: () -> Void
    let onDecline: () -> Void

    var body: some View {
        SuggestionCardView(line: offer.line, button: offer.button, decline: offer.declineButton, onAccept: onAccept, onDecline: onDecline)
    }
}

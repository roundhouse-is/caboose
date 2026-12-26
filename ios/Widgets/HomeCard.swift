import AppIntents
import SwiftUI
import WidgetKit

/// The widget: three buttons that open the app. It knows nothing of the chats or the server, so it has nothing to hide and never grows old.
struct HomeCard: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "home", provider: Still()) { entry in HomeButtons(entry: entry) }
            .configurationDisplayName("Caboose").description("New chat, Live and the last chat.")
            .supportedFamilies([.systemSmall, .systemMedium]).contentMarginsDisabled()
    }
}

/// One picture that stays.
nonisolated private struct Still: TimelineProvider {
    struct Entry: TimelineEntry {
        let date: Date
        let turn: TurnBadge.State
        var next = ""
    }
    func placeholder(in context: Context) -> Entry { Entry(date: .now, turn: .zero) }
    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) { completion(Entry(date: .now, turn: TurnBadge.load(), next: TurnBadge.words(TurnBadge.next(), .now))) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let all = TurnBadge.next(), turn = TurnBadge.load(), now = Date.now
        // It goes on by itself, as each booking comes up and is past.
        let times = [now] + Set(all.flatMap { [$0.from, $0.until] }.filter { $0 > now }).sorted()
        completion(Timeline(entries: times.map { Entry(date: $0, turn: turn, next: TurnBadge.words(all, $0)) }, policy: .never))
    }
}

private struct HomeButtons: View {
    let entry: Still.Entry
    @Environment(\.widgetFamily) private var family
    private var small: Bool { family == .systemSmall }
    private var turnLine: String { TurnBadge.line(count: entry.turn.count, overdue: entry.turn.overdue) }
    var body: some View {
        VStack(spacing: 8) {
            if !entry.next.isEmpty {
                Button(intent: OpenYourTurn()) {
                    Text(entry.next).voice(.strong).lineLimit(1).minimumScaleFactor(0.8).frame(maxWidth: .infinity, alignment: small ? .center : .leading).padding(.horizontal, small ? 8 : 16)
                }
                .accessibilityLabel(entry.next.hasPrefix("Tomorrow") ? entry.next : "Today, \(entry.next)")
            }
            if !turnLine.isEmpty {
                Button(intent: OpenYourTurn()) {
                    Text(turnLine)
                        .voice(.smallStrong, entry.turn.overdue > 0 ? Ink.redText : Ink.amberText)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: small ? .center : .leading)
                        .padding(.horizontal, small ? 8 : 16)
                        .padding(.vertical, 6)
                        .background(Ink.surface, in: .rect(cornerRadius: 12))
                        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(entry.turn.overdue > 0 ? Ink.red : Ink.amber, lineWidth: 1.5) }
                }
                .accessibilityLabel(turnLine)
            }
            Button(intent: NewChat()) { Face(words: small ? "New chat" : "Ask Caboose", icon: "square.and.pencil", leads: !small) }.accessibilityLabel("New chat")
            HStack(spacing: 8) {
                Button(intent: StartLive()) { Face(words: small ? nil : "Live", icon: "waveform", red: true) }.accessibilityLabel("Live")
                Button(intent: OpenLastChat()) { Face(words: small ? nil : "Last chat", icon: "clock.arrow.circlepath") }.accessibilityLabel("Last chat")
            }
        }
        .buttonStyle(.plain).padding(12)
        // Larger than this no word would fit, and a sign alone says less than a word that is large enough.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .containerBackground(Ink.ground, for: .widget)
    }

    /// A button that fills its part. The words go before the sign does not fit beside them.
    private struct Face: View {
        let words: String?, icon: String
        var red = false, leads = false
        @Environment(\.widgetRenderingMode) private var mode
        /// A tinted home screen paints everything in one colour, so there a filled button would hide its words.
        private var full: Bool { mode == .fullColor }
        private var ink: Color { red && full ? Ink.onRed : Ink.text }
        var body: some View {
            content.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: leads ? .leading : .center).padding(.horizontal, leads ? 18 : 4)
                .background { ground }.contentShape(.rect(cornerRadius: 18))
        }
        @ViewBuilder private var content: some View {
            if let words {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { sign; label(words) }
                    label(words)
                    sign
                }
            } else { sign }
        }
        private func label(_ words: String) -> some View { Text(words).voice(.strong, ink).lineLimit(1).fixedSize() }
        private var sign: some View { Image(systemName: icon).font(.system(size: 22, weight: .semibold)).foregroundStyle(ink) }
        @ViewBuilder private var ground: some View {
            let shape = RoundedRectangle(cornerRadius: 18)
            if full { shape.fill(red ? Ink.button : Ink.surface).overlay { shape.strokeBorder(red ? .clear : Ink.edge, lineWidth: 2) } } else { shape.fill(Ink.text.opacity(0.15)) }
        }
    }
}

// MARK: Control Center, the Lock Screen and the Action button

struct NewChatControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "new") { ControlWidgetButton(action: NewChat()) { Label("New chat", systemImage: "square.and.pencil") } }
            .displayName("New chat").description("Opens a new chat in Caboose.")
    }
}
struct LiveControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "live") { ControlWidgetButton(action: StartLive()) { Label("Caboose Live", systemImage: "waveform") } }
            .displayName("Live").description("Opens Live, where you talk and Caboose answers aloud.")
    }
}
struct LastChatControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "last") { ControlWidgetButton(action: OpenLastChat()) { Label("Last chat", systemImage: "clock.arrow.circlepath") } }
            .displayName("Last chat").description("Opens the chat you used last in Caboose.")
    }
}

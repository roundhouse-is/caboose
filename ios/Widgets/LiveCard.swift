import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

@main struct Widgets: WidgetBundle {
    var body: some Widget { LiveCard(); HomeCard(); NewChatControl(); LiveControl(); LastChatControl() }
}

/// Live on the Lock Screen and in the Dynamic Island: a lamp, ON AIR or MUTED, the time and End. It says nothing of the talk.
struct LiveCard: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: LiveTalk.self) { c in
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Caboose Live").voice(.strong)
                    HStack(spacing: 8) { LiveWord(context: c); if !c.isStale { LiveTime(since: c.attributes.started).multilineTextAlignment(.leading) } }
                }
                Spacer(minLength: 0)
                EndButton()
            }
            .padding(16).environment(\.colorScheme, .dark).activityBackgroundTint(Ink.coal).activitySystemActionForegroundColor(Ink.text)
        } dynamicIsland: { c in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) { Text("Caboose Live").voice(.smallStrong).padding(.leading, 4) }
                DynamicIslandExpandedRegion(.trailing) { if !c.isStale { LiveTime(since: c.attributes.started).multilineTextAlignment(.trailing).padding(.trailing, 4) } }
                DynamicIslandExpandedRegion(.bottom) { HStack { LiveWord(context: c); Spacer(minLength: 0); EndButton() } }
            } compactLeading: {
                LiveLamp(context: c)
            } compactTrailing: {
                LiveTime(since: c.attributes.started).multilineTextAlignment(.trailing).frame(maxWidth: 48)
            } minimal: {
                LiveLamp(context: c)
            }
            .keylineTint(Ink.red)
        }
    }
}

private struct LiveLamp: View {
    let context: ActivityViewContext<LiveTalk>
    var body: some View {
        Circle().fill(context.isStale ? Ink.faint : context.state.muted ? Ink.amber : Ink.red).frame(width: 10, height: 10)
            .accessibilityLabel(LiveWord.text(context))
    }
}
private struct LiveWord: View {
    let context: ActivityViewContext<LiveTalk>
    /// What has gone without news for minutes may have been ended by iOS, so it does not go on saying ON AIR.
    static func text(_ c: ActivityViewContext<LiveTalk>) -> String { c.isStale ? "Open Caboose" : c.state.muted ? "Muted" : "On air" }
    var body: some View {
        HStack(spacing: 8) {
            LiveLamp(context: context).accessibilityHidden(true)
            Text(Self.text(context).uppercased()).voice(.smallStrong, context.state.muted && !context.isStale ? Ink.amberText : Ink.text).accessibilityLabel(Self.text(context))
        }
    }
}
private struct LiveTime: View {
    let since: Date
    var body: some View { Text(timerInterval: since...since.addingTimeInterval(86_400), countsDown: false).monospacedDigit().voice(.smallStrong, Ink.soft).lineLimit(1) }
}
private struct EndButton: View {
    var body: some View {
        Button(intent: EndLive()) { Text("End").voice(.strong, Ink.onRed).padding(.horizontal, 22).frame(minHeight: 48).background(Ink.button, in: .capsule) }
            .buttonStyle(.plain).accessibilityLabel("End Live")
    }
}

import SwiftUI

/// One line on Chats that says that the app was updated, until its news is opened or the line is closed. Not `on` it is only empty room, so
/// what is under it does not move under a finger.
struct NewsLine: View {
    let on: Bool
    let open: () -> Void, close: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .subheadline) private var small = Voice.small.size
    @ScaledMetric(relativeTo: .body) private var strong = Voice.strong.size
    @ScaledMetric(relativeTo: .body) private var cross = 17

    var body: some View {
        Group { if on { row } else { row.hidden().accessibilityHidden(true) } }
            .plainRow().listRowSeparator(on ? .automatic : .hidden)
    }

    private var row: some View {
        HStack(alignment: type.isAccessibilitySize ? .top : .center, spacing: 8) {
            Button(action: open) {
                Text("\(Text(WhatsNew.updated).font(Voice.small.font(small)).foregroundStyle(Ink.soft)) \(Text(WhatsNew.title.replacing(" ", with: "\u{00A0}")).font(Voice.strong.font(strong)).foregroundStyle(Ink.text).underline())")
                    .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }
            .accessibilityLabel("\(WhatsNew.updated) \(WhatsNew.title)")
            Button("Close: Caboose was updated", systemImage: "xmark", action: close)
                .labelStyle(.iconOnly).font(.system(size: min(cross, 30), weight: .semibold)).foregroundStyle(Ink.soft).target()
        }
        .buttonStyle(.plain)
    }
}

/// Settings, More, What's new: what changed on this iPhone, newest first. Opening it ends the line on Chats.
struct WhatsNewPage: View {
    var news = WhatsNew.here
    @Environment(AppModel.self) private var app
    /// As it was when the page was opened, so the rule stays for as long as somebody reads. The next time it is gone.
    @State private var was: String?
    @ScaledMetric(relativeTo: .title2) private var big = 24
    @ScaledMetric(relativeTo: .body) private var dot = 6

    var body: some View {
        let had = WhatsNew.had(news, had: was ?? app.ran.before)
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(news.enumerated()), id: \.element.id) { i, r in
                    if had?.above == r.version {
                        Rectangle().fill(Ink.text).frame(height: 3).padding(.top, 20).accessibilityHidden(true)
                        Text(had?.words ?? "").voice(.smallStrong).padding(.top, 8)
                    } else if i > 0 {
                        Rule().padding(.top, 20)
                    }
                    Text(r.version).font(Face.text(big, 700)).foregroundStyle(Ink.text).padding(.top, 16).accessibilityAddTraits(.isHeader)
                    Text(r.date).voice(.small, Ink.soft).padding(.top, 2)
                    if r.new.isEmpty, r.fixed.isEmpty { Text(WhatsNew.small).voice(.body).padding(.top, 12) }
                    part("New", r.new)
                    part("Fixed", r.fixed)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16).padding(.bottom, 24)
        }
        .settingsPage(WhatsNew.title)
        .onAppear {
            if was == nil { was = app.ran.before }
            app.settings.newsSeen = WhatsNew.seen(app.settings.newsSeen, app: WhatsNew.version)
            app.keep(.init(last: app.ran.last, before: ""))
        }
    }

    @ViewBuilder private func part(_ title: String, _ lines: [String]) -> some View {
        if !lines.isEmpty {
            Text(title).voice(.strong).padding(.top, 14).accessibilityAddTraits(.isHeader)
            ForEach(lines, id: \.self) { l in
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Circle().fill(Ink.edge).frame(width: dot, height: dot).firstLine(of: .body).accessibilityHidden(true)
                    Text(l).voice(.body)
                }
                .padding(.top, 8)
            }
        }
    }
}

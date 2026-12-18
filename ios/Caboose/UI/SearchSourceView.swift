import SwiftUI

/// The source line under an answer, and what it opens: titles, sites and dates.
struct SearchSourceLine: View {
    let steps: [Step]
    @Environment(AppModel.self) private var app
    @State private var open = false
    @State private var askKey = false

    private var searches: [Step] { steps.filter { $0.tool == "web_search" || $0.tool == "web.search" } }
    private var readNote: String { steps.compactMap(\.readNote).first { !$0.isEmpty } ?? "" }
    private var sources: [SearchSource] { searches.flatMap { $0.sources ?? [] } }
    private var note: String { searches.compactMap { $0.searchNote }.first { !$0.isEmpty } ?? "" }
    private var problem: SearchProblem? { searches.compactMap { $0.searchProblem }.first }

    var body: some View {
        let src = sources, line = SearchLine.text(src, note: note), spoken = SearchLine.spoken(src, note: note)
        if let p = problem, src.isEmpty {
            SearchToneCard(tone: p.action == "Paste key" || p.action == "Open Brave" ? "red" : "amber", title: p.title, words: p.words, children: AnyView(
                HStack(spacing: 12) {
                    if p.action == "Try again now" || p.action == "Try again" { Button(p.action) { app.clearSearchRests() }.buttonStyle(WordButton()) }
                    else if p.action == "Paste key" { Button("Paste key") { askKey = true }.buttonStyle(WordButton()) }
                }
            ))
            .sheet(isPresented: $askKey) { NavigationStack { SearchView() } }
        } else if searches.isEmpty, !readNote.isEmpty {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Image(systemName: "globe").font(.subheadline).foregroundStyle(Ink.soft).firstLine(of: .smallStrong).accessibilityHidden(true)
                Text(readNote).voice(.smallStrong, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }.frame(minHeight: 48)
        } else if !src.isEmpty || !note.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Button { open.toggle() } label: {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Image(systemName: "globe").font(.subheadline).foregroundStyle(Ink.soft).firstLine(of: .smallStrong).accessibilityHidden(true)
                        Text(line).voice(.smallStrong, Ink.soft).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).rotationEffect(.degrees(open ? 90 : 0)).firstLine(of: .smallStrong).accessibilityHidden(true)
                    }.frame(minHeight: 48).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityLabel(spoken).accessibilityHint("Opens the sources")
                if open {
                    VStack(alignment: .leading, spacing: 6) {
                        ForEach(Array(src.enumerated()), id: \.offset) { _, s in
                            VStack(alignment: .leading, spacing: 1) {
                                Text(s.title.isEmpty ? host(s.url) : s.title).voice(.smallStrong, Ink.redText).fixedSize(horizontal: false, vertical: true)
                                Text("\(host(s.url)) · \(day(s.date))").voice(.small, Ink.faint)
                            }
                        }
                        if src.contains(where: { $0.service == SearchKind.brave.label }) { Text("Powered by Brave").voice(.small, Ink.faint) }
                    }.padding(.bottom, 6)
                }
            }
        }
    }
    private func host(_ url: String) -> String {
        Address.host(url).replacingOccurrences(of: "www.", with: "")
    }
    private func day(_ iso: String) -> String {
        if iso.isEmpty { return "no date" }
        let p = DateFormatter(); p.locale = Locale(identifier: "en_US_POSIX"); p.dateFormat = "yyyy-MM-dd"
        guard let d = p.date(from: iso) else { return iso }
        return When.dayYear(d)
    }
}

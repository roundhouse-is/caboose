import SwiftUI

/// The one source line under an answer: what was searched and the pages read for it. It opens the pages read first, then the
/// results that were not read, with titles, sites and dates. A search that was turned away keeps its card above.
struct SearchSourceLine: View {
    let steps: [Step]
    var temporary = false
    var privateBrowser = false
    @Environment(AppModel.self) private var app
    @State private var open = false
    @State private var askKey = false

    private var searches: [Step] { steps.filter { $0.tool == "web_search" || $0.tool == "web.search" } }
    private var readNote: String { steps.compactMap(\.readNote).first { !$0.isEmpty } ?? "" }
    private var found: [SearchSource] { searches.flatMap { $0.sources ?? [] } }
    private var problem: SearchProblem? { searches.compactMap { $0.searchProblem }.first }
    private var leftOut: [String] { searches.flatMap { $0.leftOut ?? [] }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } } }

    var body: some View {
        let found = found, reads = ReadPageCard.sources(steps)
        let turnedAway = problem != nil && found.isEmpty
        let note = turnedAway ? "" : SearchLine.noteOf(searches)
        let hasLine = !found.isEmpty || !note.isEmpty || !reads.isEmpty || !leftOut.isEmpty
        if turnedAway || hasLine || (searches.isEmpty && !readNote.isEmpty) {
            VStack(alignment: .leading, spacing: 8) {
                if let p = problem, turnedAway {
                    SearchToneCard(tone: p.action == "Paste key" || p.action == "Open Brave" ? "red" : "amber", title: p.title, words: p.words, children: AnyView(
                        HStack(spacing: 12) {
                            if p.action == "Try again now" || p.action == "Try again" { Button(p.action) { app.clearSearchRests() }.buttonStyle(WordButton()) }
                            else if p.action == "Paste key" { Button("Paste key") { askKey = true }.buttonStyle(WordButton()) }
                        }
                    ))
                    .sheet(isPresented: $askKey) { NavigationStack { SearchView() } }
                }
                if hasLine {
                    sourceLine(found: found, note: note, reads: reads)
                } else if searches.isEmpty, !readNote.isEmpty {
                    // A read through another reader with nothing to open still says who read it.
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Image(systemName: "globe").font(.subheadline).foregroundStyle(Ink.soft).firstLine(of: .smallStrong).accessibilityHidden(true)
                        Text(readNote).voice(.smallStrong, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                    }.frame(minHeight: 48)
                }
            }
        }
    }

    private func sourceLine(found: [SearchSource], note: String, reads: [ReadPageCard]) -> some View {
        let hosts = reads.map(\.host)
        let out = leftOut
        // A search that did not work beside one that found something is said at the end of the line, in a few words. The card is for no result at all.
        let failed = found.isEmpty ? 0 : SearchLine.failed(searches)
        let line = SearchLine.text(found, note: note, reads: hosts, readNote: readNote, leftOut: out.count, failed: failed)
        let spoken = SearchLine.spoken(found, note: note, reads: hosts, readNote: readNote, leftOut: out.count, failed: failed)
        let readAddresses = Set(reads.map { same($0.url) })
        let alsoFound = found.filter { !readAddresses.contains(same($0.url)) }
        return VStack(alignment: .leading, spacing: 0) {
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
                Rectangle().fill(Ink.text).frame(height: 2).padding(.top, 6).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    if !reads.isEmpty {
                        Stencil("READ FOR THIS ANSWER", Ink.faint).fixedSize(horizontal: false, vertical: true).padding(.top, 8)
                        ForEach(Array(reads.enumerated()), id: \.offset) { _, r in
                            let host = bare(r.host)
                            SourceRow(url: r.url, title: r.title.isEmpty ? host : r.title, line: host + (r.privateTask ? " · private" : ""), privateTask: r.privateTask || temporary || privateBrowser)
                            Rule()
                        }
                        if !alsoFound.isEmpty { Stencil("ALSO FOUND", Ink.faint).fixedSize(horizontal: false, vertical: true).padding(.top, 8) }
                    }
                    ForEach(Array(alsoFound.enumerated()), id: \.offset) { _, s in
                        SourceRow(url: s.url, title: s.title.isEmpty ? host(s.url) : s.title, line: "\(host(s.url)) · \(day(s.date))", privateTask: temporary || privateBrowser)
                        Rule()
                    }
                    if !out.isEmpty {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(NotForMe.leftOut).voice(.smallStrong, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            Text(out.joined(separator: ", ")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        }.padding(.top, 8)
                    }
                    if found.contains(where: { $0.service == SearchKind.brave.label }) { Text("Powered by Brave").voice(.small, Ink.faint) }
                }.padding(.bottom, 6)
            }
        }
    }
    /// Search results and pages kept apart by address, whatever the case or a closing slash.
    private func same(_ url: String) -> String {
        var s = String(url.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first ?? "").lowercased()
        while s.hasSuffix("/") { s.removeLast() }
        return s
    }
    private func bare(_ host: String) -> String { host.hasPrefix("www.") ? String(host.dropFirst(4)) : host }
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

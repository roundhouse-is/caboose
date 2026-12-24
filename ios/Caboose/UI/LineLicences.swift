import SwiftUI

/// Whose work the line to a computer is made of, from `line/LICENCES.txt`, which is made from its lock file. The Android app reads it by the same rules.
nonisolated enum LineLicences {
    static let section = "Connecting to a computer"
    static let title = "Packages and licences"
    static func words(used: Bool) -> String {
        "This part is built on Tendril, Apache 2.0, and on more open source packages." + (used ? "" : " This version does not use it yet.")
    }

    /// One licence text and the packages that come with it, each with its version and address.
    struct Part: Equatable, Sendable { var licence: String, packages: [String], text: [String] }
    struct All: Equatable, Sendable {
        var about: [String], parts: [Part]
        /// One after the other, each with a number of its own: a lazy list leaves out rows that share one.
        var rows: [Row] {
            let all = about.map { (Row.Kind.about, $0) } + parts.flatMap { part in
                [(.licence, part.licence)] + part.packages.map { (.package, $0) } + part.text.map { (.text, $0) }
            }
            return all.enumerated().map { Row(id: $0.offset, kind: $0.element.0, text: $0.element.1) }
        }
    }
    struct Row: Identifiable, Equatable, Sendable {
        enum Kind: Sendable { case about, licence, package, text }
        let id: Int, kind: Kind, text: String
    }

    static func read(_ text: String) -> All {
        let pieces = text.components(separatedBy: "\n==========\n").map(paragraphs)
        return All(about: (pieces.first ?? []).map(flows), parts: pieces.dropFirst().filter { $0.count > 2 }.map { p in
            Part(licence: flows(p[0]), packages: p[1].split(separator: "\n").map(String.init), text: p.dropFirst(2).map(flows))
        })
    }

    static func here() -> All? {
        Bundle.main.url(forResource: "LICENCES", withExtension: "txt").flatMap { try? String(contentsOf: $0, encoding: .utf8) }.map(read)
    }

    private static func paragraphs(_ text: String) -> [String] {
        var all: [String] = [], lines: [Substring] = []
        let given: [Substring] = text.split(separator: "\n", omittingEmptySubsequences: false) + [""]
        for line in given {
            if !line.allSatisfy(\.isWhitespace) { lines.append(line) } else if !lines.isEmpty { all.append(lines.joined(separator: "\n")); lines = [] }
        }
        return all
    }
    /// The lines of a licence are cut for a wide page.
    private static func flows(_ text: String) -> String { text.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
}

struct LineLicencesPage: View {
    @State private var rows: [LineLicences.Row] = []

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(rows) { row in
                    switch row.kind {
                    case .about: Text(row.text).voice(.body).padding(.top, 12)
                    case .licence:
                        VStack(alignment: .leading, spacing: 16) {
                            Rule()
                            Text(row.text).voice(.strong).accessibilityAddTraits(.isHeader)
                        }
                        .padding(.top, 20)
                    case .package: Text(row.text).voice(.small).padding(.top, 6)
                    case .text: Text(row.text).voice(.small, Ink.soft).padding(.top, 12)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16).padding(.bottom, 24)
        }
        .settingsPage(LineLicences.title)
        .task { rows = await Task.detached { LineLicences.here()?.rows ?? [] }.value }
    }
}

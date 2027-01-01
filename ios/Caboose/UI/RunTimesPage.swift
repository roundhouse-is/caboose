import StoreKit
import SwiftUI

/// How scheduled work began in the last 30 days, against its planned time. For testers only: About shows it in debug and TestFlight builds.
struct RunTimesPage: View {
    var log: RunLog = .shared
    var body: some View {
        let lines = log.summary()
        List {
            Section {
                if lines.isEmpty { Text("Nothing planned has come due yet.").voice(.body) }
            } header: { head("Last 30 days") } footer: { foot("On time is within 15 minutes of the planned time. Kept on this iPhone only, and never sent.") }
            .listRowBackground(Ink.surface)
            ForEach(lines, id: \.kind) { l in
                Section {
                    valueRow("On time", "\(l.onTime)")
                    valueRow("Late", "\(l.late)")
                    valueRow("Only when opened", "\(l.opened)")
                    valueRow("Missed", "\(l.missed)")
                    if let typical = l.medianLate, let worst = l.worstLate { valueRow("How late", "Typically \(Self.span(typical))", under: "At most \(Self.span(worst))") }
                    if l.cut > 0 { valueRow("Cut short by iOS", "\(l.cut)") }
                    if l.failed > 0 { valueRow("Failed", "\(l.failed)") }
                } header: { head(Self.title(l.kind)) }
                .listRowBackground(Ink.surface)
            }
        }
        .listStyle(.plain)
        .settingsPage("Background runs")
    }

    static func title(_ k: RunTimes.Kind) -> String {
        switch k {
        case .timetable: "Timetable runs"
        case .mail: "Looks for new mail"
        case .watch: "Price watches"
        case .watching: "Standing watches"
        }
    }
    /// `40 min`, `1 h 35 min`, `2 d 3 h`.
    static func span(_ minutes: Int) -> String {
        let d = minutes / 1_440, h = minutes % 1_440 / 60, m = minutes % 60
        if d > 0 { return h > 0 ? "\(d) d \(h) h" : "\(d) d" }
        if h > 0 { return m > 0 ? "\(h) h \(m) min" : "\(h) h" }
        return "\(m) min"
    }

    /// A debug build, or one from TestFlight. A build from the App Store does not show the page.
    static func tester() async -> Bool {
        if debug { return true }
        guard case .verified(let t)? = try? await AppTransaction.shared else { return false }
        return t.environment == .sandbox
    }
    #if DEBUG
    private static let debug = true
    #else
    private static let debug = false
    #endif
}

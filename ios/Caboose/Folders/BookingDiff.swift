import Foundation

/// The note under a booking that the mail's own details changed. `Bookings.join` takes the time of the booking details over the time that the
/// words of the mail give; this says so, in the same words on both phones, and says nothing when the two agree. Shared cases are in
/// `mail-view.json`.
nonisolated enum BookingDiff {
    /// The clock time in `quote` that is not the time of `value` (as 2026-12-27T10:00), or nil when the words give none or agree.
    static func said(value: String, quote: String) -> String? {
        guard let t = value.firstIndex(of: "T") else { return nil }
        let used = String(value[value.index(after: t)...].prefix(5))
        guard used.count == 5 else { return nil }
        let given = quote.matches(of: /\b(\d{1,2}):(\d{2})\b/).map { String(format: "%02d:%@", Int($0.1) ?? 0, String($0.2)) }
        return given.isEmpty || given.contains(used) ? nil : given.first
    }

    static func line(value: String, quote: String, noun: String = "trip") -> String? {
        guard let said = said(value: value, quote: quote), let t = value.firstIndex(of: "T") else { return nil }
        return "The text of the mail says \(said). The \(noun) uses \(value[value.index(after: t)...].prefix(5)), from the booking details sent with the mail."
    }

    /// The notes for the mail `m`, one for each booking of it whose details changed a time.
    static func notes(_ m: FolderMail, _ entries: [FolderEntry]) -> [String] {
        entries.filter { $0.mail == m.id && Leg.of($0)?.data == true }.compactMap { line(value: $0.value, quote: $0.quote) }
    }
}

import SwiftUI

/// The notes of `BookingDiff`, each beside an amber lamp. The lamp is only a mark; the words say it.
struct BookingNotes: View {
    let notes: [String]
    var body: some View {
        ForEach(notes, id: \.self) { line in
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).accessibilityHidden(true)
                Text(line).voice(.small).fixedSize(horizontal: false, vertical: true)
            }
            .accessibilityElement(children: .combine)
        }
    }
}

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

    static func line(value: String, quote: String) -> String? {
        guard let said = said(value: value, quote: quote), let t = value.firstIndex(of: "T") else { return nil }
        return "The text of the mail says \(said). The booking details sent with it say \(value[value.index(after: t)...].prefix(5)), which Caboose uses."
    }

}

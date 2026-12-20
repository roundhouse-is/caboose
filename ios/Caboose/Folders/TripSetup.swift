import Foundation

/// The setup of a trip: how many steps a new one has, and what the card on top of its page asks after the first look. Pure, so both phones
/// give the same from the cases in `trips.json`. See "Setup" in `docs/design/trip-folder.md`.
nonisolated enum TripSetup {
    /// What the card asks: When? with a day range and Not sure yet, or the one return after Not sure yet, the days a booking or the calendar gave.
    enum Card: Equatable, Sendable { case when, known(String) }

    /// The steps of a new trip: the line and where to look, and Where to? only when the line names no `place`.
    static func steps(_ place: String?) -> Int { place?.isBlank ?? true ? 3 : 2 }

    /// The button that ends the steps: it searches the mail that was picked, or only makes the folder when no mailbox was.
    static func go(mail: Bool) -> String { mail ? "Find my bookings" : "Make the folder" }
    /// The calendar switch: what turning it on does, and the line under it.
    static let calendar = "Read your calendar for the trip's days"
    static let calendarNote = "Caboose reads only events inside the trip's days, on this phone."
    /// The card after Not sure yet says only that: the days and their source are on the trip card under it.
    static let known = "The days are now known, shown below."

    /// The card for `frame` once the folder had its first look, or nil when every part is known or was let be.
    static func card(_ data: TripData, _ frame: TripFrame?, looked: Bool) -> Card? {
        guard looked, !data.not else { return nil }
        guard let frame, frame.first != nil, !frame.month else { return data.unsure ? nil : .when }
        if data.unsure, !data.returned, frame.days != TripFrame.set { return .known(known) }
        return nil
    }
}

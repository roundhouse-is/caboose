import Foundation

/// Bookings as a call of the calendar tool. It checks them, shows them and writes them after one yes, like for a chat.
nonisolated enum TripEvents {
    static func call(_ stops: [Stop]) -> JSON {
        .obj(("events", .array(stops.filter { !$0.leg.cancelled && $0.entry.sure }.enumerated().sorted { ($0.element.start, $0.offset) < ($1.element.start, $1.offset) }.map { event($0.element) })))
    }
    static func arguments(_ stops: [Stop]) -> Arguments? { Arguments(call(stops).encoded) }

    /// A time on the clocks of `zone`, with the offset that it has there, as the calendar tool reads it.
    private static func stamp(_ at: Date, _ zone: TimeZone) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "yyyy-MM-dd'T'HH:mmXXXXX"
        return f.string(from: at)
    }

    private static func event(_ s: Stop) -> JSON {
        let l = s.leg, title = l.title(s.entry.words), zone = Zones.of(l.from.zone), time = s.time.map(FolderTrip.shown)
        // A stay is every day of it. So is what starts at a time whose zone is not known: a time in the calendar would be a guess.
        let whole = l.type == Leg.stay || l.type == Leg.car || time == nil || zone == nil
        var f: [JSON.Field] = [.init("title", .string(whole && time != nil && l.type != Leg.stay && l.type != Leg.car ? "\(title), \(time!) local time" : title))]
        if whole {
            f.append(.init("start", .string(s.day.iso)))
            if let d = s.endDay, d > s.day { f.append(.init("end", .string(d.iso))) }
        } else if let zone, let t = s.time {
            let begin = Moment(s.day, t).date(zone)
            f.append(.init("start", .string(stamp(begin, zone))))
            if let d = s.endDay, let e = s.endTime, let z = Zones.of(l.last.zone) {
                let end = Moment(d, e).date(z)
                if end > begin { f.append(.init("end", .string(stamp(end, zone)))) }
            }
        }
        let location = [l.from.shown == l.name ? "" : l.from.shown, l.from.address].filter { !$0.isEmpty }.joined(separator: ", ")
        if !location.isEmpty { f.append(.init("location", .string(location))) }
        let end = s.endTime.map(FolderTrip.shown)
        let seats = l.people.filter { !$0.seat.isEmpty }.map { "\($0.name) \($0.seat)".trimmingCharacters(in: .whitespaces) }.joined(separator: ", ")
        let notes = [
            !l.moves && whole && l.part != Leg.partEnd ? time.map { "From \($0)" } ?? "" : "",
            l.closes.isEmpty ? "" : "Gate closes \(l.closes)",
            end.map { l.moves ? "Arrives \($0), \(Zones.shown(l.to.zone))" : whole ? "Until \($0)" : "" } ?? "",
            l.booking.isEmpty ? "" : "Booking \(l.booking)", seats.isEmpty ? "" : "Seats: \(seats)",
        ].filter { !$0.isEmpty }.joined(separator: ". ")
        if !notes.isEmpty { f.append(.init("notes", .string(notes))) }
        return .object(f)
    }
}

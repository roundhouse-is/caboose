import Foundation

/// What stays of a booking when the person writes another day or time for it.
nonisolated enum PlanTime {
    /// `l`, which began at `was`, from `now` on. `paper`: the mail or paper that it was read from. A time that was missing takes nothing away.
    /// With another time or day, boarding, the gate and the landing belong to the old one, unless the paper has them for this day. Without a time
    /// what the paper says of boarding stands again.
    static func of(_ l: Leg, was: String, now: String, paper: FolderMail?, zone: TimeZone) -> Leg {
        guard was != now, let day = FolderCheck.date(now), l.type != Leg.stay else { return l }
        var out = l
        // The return of a car does not hang on the hour of the pick-up.
        if before(l.end, l.last.zone, now, l.from.zone) { out.end = "" }
        guard l.moves else { out.boards = ""; out.closes = ""; return out }
        let same = FolderCheck.date(was) == day
        if same, FolderCheck.time(was) == nil, FolderCheck.time(now) != nil { return l }
        let text = paper?.text ?? ""
        guard FolderDates.find(text).contains(where: { $0.names(day) && !$0.unsure }) || paper.map({ BoardingCode.on($0, l.number, day, zone) }) == true else {
            out.end = ""; out.boards = ""; out.closes = ""
            return out
        }
        out.boards = (FolderTrip.clock(l.boards).flatMap { PlanCheck.boards(text, $0) ? $0 : nil } ?? PlanCheck.boarding(text)).map(FolderTrip.shown) ?? ""
        out.closes = FolderTrip.clock(l.closes).flatMap { FolderCheck.clock(text, ($0 / 60, $0 % 60)) ? FolderTrip.shown($0) : nil } ?? ""
        if !same || FolderCheck.time(l.end).map({ !PlanCheck.arrives(text, $0.hour * 60 + $0.minute) }) == true { out.end = "" }
        return out
    }

    /// True when `end` is before `start`, each by the clock of its place.
    private static func before(_ end: String, _ there: String, _ start: String, _ here: String) -> Bool {
        guard let a = FolderCheck.date(end), let b = FolderCheck.date(start) else { return false }
        guard let x = FolderCheck.time(end), let y = FolderCheck.time(start) else { return a < b }
        let p = Zones.of(there), q = Zones.of(here), known = p != nil && q != nil
        return Moment(a, x.hour * 60 + x.minute).date(known ? p! : .gmt) < Moment(b, y.hour * 60 + y.minute).date(known ? q! : .gmt)
    }
}

import Foundation

/// What the booking data of a mail says, read by code alone. It wins over what a model read in the same mail, see `join`.
nonisolated enum Bookings {
    /// `compare` when its time fits neither the place nor the words of the mail.
    struct Booked { let start: String, leg: Leg, doubt: FolderEntry.Doubt? }

    private static let types = ["Flight": Leg.flight, "Train": Leg.train, "Bus": Leg.bus, "Boat": Leg.boat, "Lodging": Leg.stay, "RentalCar": Leg.car, "FoodEstablishment": Leg.table, "Event": Leg.event, "Taxi": Leg.other]
    /// Not booked yet, so it is no plan.
    private static let open: Set = ["ReservationPending", "ReservationHold"]

    /// The bookings in `data`, see `MailData`. `text` is the mail as a person reads it.
    static func of(_ data: String, _ text: String) -> [Booked] {
        guard !data.isBlank, let list = JSON.parse(data)?.items else { return [] }
        let all = list.compactMap { $0.fields == nil ? nil : one($0, text) }
        // One booking for each traveller is still one flight.
        var groups: [[Booked]] = [], keys: [[String]] = []
        for b in all {
            let k = [b.start, b.leg.type, Leg.plain(b.leg.number), Leg.plain(b.leg.booking), b.leg.from.shown, b.leg.name]
            if let i = keys.firstIndex(of: k) { groups[i].append(b) } else { keys.append(k); groups.append([b]) }
        }
        return groups.map { l in
            var leg = l[0].leg
            leg.people = l.flatMap(\.leg.people).reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
            leg.cancelled = l.allSatisfy(\.leg.cancelled)
            return Booked(start: l[0].start, leg: leg, doubt: l.first { $0.doubt != nil }?.doubt)
        }
    }

    private static func first(_ v: JSON?) -> JSON? { v?.items?.first ?? v }
    private static func o(_ j: JSON?, _ k: String...) -> JSON? { k.lazy.compactMap { first(j?[$0]).flatMap { $0.fields == nil ? nil : $0 } }.first }
    /// The text of a field, or the name of the thing that stands there. What talks to an assistant is no name of anything.
    private static func s(_ j: JSON?, _ k: String...) -> String {
        for n in k {
            let v = first(j?[n])
            let raw = v?.fields != nil ? s(v, "name") : v?.word
            if let t = raw.map({ Leg.clean($0) }), !t.isEmpty, !MailText.suspicious(t) { return t }
        }
        return ""
    }

    private static func one(_ r: JSON, _ text: String) -> Booked? {
        var t = MailData.type(r)
        if t.hasSuffix("Reservation") { t.removeLast("Reservation".count) }
        guard let type = types[t] else { return nil }
        let status = MailData.name(r["reservationStatus"] ?? r["status"])
        if open.contains(status) { return nil }
        let what = o(r, "reservationFor") ?? .object([])
        let maker = o(what, "airline", "provider", "busCompany", "rentalCompany") ?? o(r, "provider", "broker")
        let ticket = o(r, "reservedTicket"), seatNumber = s(o(ticket, "ticketedSeat") ?? o(r, "ticketedSeat"), "seatNumber"), seat = seatNumber.isEmpty ? s(r, "airplaneSeat") : seatNumber
        let under = s(r, "underName"), name = under.isEmpty ? s(ticket, "underName") : under
        var leg = Leg(type: type, booking: s(r, "reservationNumber", "reservationId", "confirmationNumber"), people: name.isEmpty && seat.isEmpty ? [] : [Rider(name: name, seat: seat)], cancelled: status.hasSuffix("Cancelled"), data: true)
        let (from, to): (String, String) = switch type {
        case Leg.flight, Leg.train, Leg.bus, Leg.boat: (s(what, "departureTime"), s(what, "arrivalTime"))
        case Leg.stay: (s(r, "checkinTime", "checkinDate"), s(r, "checkoutTime", "checkoutDate"))
        case Leg.car: (s(r, "pickupTime"), s(r, "dropoffTime"))
        case Leg.table: (s(r, "startTime"), s(r, "endTime"))
        default: (or(s(what, "startDate", "startTime"), s(r, "pickupTime", "startTime")), or(s(what, "endDate", "endTime"), s(r, "endTime")))
        }
        switch type {
        case Leg.flight:
            let line = s(maker, "iataCode"), n = s(what, "flightNumber")
            leg.number = line.isEmpty || n.lowercased().hasPrefix(line.lowercased()) ? n : "\(line) \(n)".trimmingCharacters(in: .whitespaces)
            leg.name = s(maker, "name")
            leg.from = spot(o(what, "departureAirport"), s(what, "departureTerminal"), s(what, "departureGate"))
            leg.to = spot(o(what, "arrivalAirport"), s(what, "arrivalTerminal"), s(what, "arrivalGate"))
        case Leg.train, Leg.bus, Leg.boat:
            leg.number = s(what, "trainNumber", "busNumber", "trainName", "busName", "name"); leg.name = s(maker, "name")
            leg.from = spot(o(what, "departureStation", "departureBusStop", "departureBoatTerminal"), "", s(what, "departurePlatform"))
            leg.to = spot(o(what, "arrivalStation", "arrivalBusStop", "arrivalBoatTerminal"), "", s(what, "arrivalPlatform"))
        case Leg.car: leg.name = s(maker, "name"); leg.from = spot(o(r, "pickupLocation")); leg.to = spot(o(r, "dropoffLocation"))
        case Leg.stay, Leg.table: leg.name = s(what, "name"); leg.from = spot(what)
        default: leg.name = or(s(what, "name"), s(maker, "name")); leg.from = spot(o(what, "location") ?? o(r, "pickupLocation"))
        }
        guard let begin = time(from, leg.from.zone, text) else { return nil }
        let end = time(to, leg.last.zone, text), shut = time(s(what, "boardingTime"), leg.from.zone, text)
        leg.from.zone = begin.zone; leg.end = end?.value ?? ""
        if let end, leg.to.known || leg.moves { leg.to.zone = end.zone }
        if let shut, FolderCheck.date(shut.value) == FolderCheck.date(begin.value), let t = shut.value.split(separator: "T").dropFirst().first { leg.boards = String(t) }
        return Booked(start: begin.value, leg: leg, doubt: begin.sure && end?.sure != false ? nil : .compare)
    }
    private static func or(_ a: String, _ b: String) -> String { a.isEmpty ? b : a }

    private static func spot(_ o: JSON?, _ terminal: String = "", _ gate: String = "") -> TripSpot {
        guard let o else { return TripSpot(terminal: terminal, gate: gate) }
        let code = s(o, "iataCode").uppercased(), a = first(o["address"]), land = a?.fields == nil ? "" : s(a, "addressCountry")
        var address = s(o, "address")
        if a?.fields != nil {
            let town = [s(a, "postalCode"), s(a, "addressLocality")].filter { !$0.isEmpty }.joined(separator: " ")
            address = [s(a, "streetAddress"), town, s(a, "addressRegion"), land].filter { !$0.isEmpty }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }.joined(separator: ", ")
        }
        let named = Zones.spot(s(o, "name")), letters = code.isEmpty ? named.code : code
        return TripSpot(name: or(named.name, letters), code: letters, terminal: terminal, gate: gate, address: address, phone: s(o, "telephone"), zone: or(Zones.airport(letters), Zones.country(land)))
    }

    private struct Time { let value: String, zone: String; var sure = true }
    private static let stamp = Finder(#"^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:[.,]\d+)?)?(Z|[+-]\d{2}:?\d{2})?$"#)

    /// `s` in the clock of its place. Some senders write that clock and put Z or another offset behind it, so when the two do not agree, the one
    /// that stands in the mail for people is right.
    private static func time(_ s: String, _ zone: String, _ text: String) -> Time? {
        if s.isEmpty { return nil }
        let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if !s.contains("T"), !trimmed.contains(" ") { return FolderCheck.date(s).map { Time(value: $0.iso, zone: zone) } }
        let t = trimmed.replacing(" ", with: "T")
        guard let m = stamp.groups(t).first, let day = Day(m[1] ?? ""), let h = Int(m[2] ?? ""), let min = Int(m[3] ?? ""), h < 24, min < 60 else {
            return FolderCheck.date(s).map { Time(value: $0.iso, zone: zone) }
        }
        let written = Moment(day, h * 60 + min)
        guard let off = m[5] else { return Time(value: written.iso, zone: zone, sure: Zones.real(written, zone)) }
        let given = off == "Z" ? "Z" : off.contains(":") ? off : String(off.prefix(3)) + ":" + off.suffix(2), utc = Zones.of(given)?.secondsFromGMT() == 0
        let at = written.date(Zones.of(given) ?? .gmt), clock = (h, min)
        guard let z = Zones.of(zone) else { return utc ? Time(value: written.iso, zone: "", sure: FolderCheck.clock(text, clock)) : Time(value: written.iso, zone: given) }
        let there = Moment(at, z)
        if there == written { return Time(value: written.iso, zone: zone) }
        let a = FolderCheck.clock(text, clock), b = FolderCheck.clock(text, (there.minute / 60, there.minute % 60))
        return Time(value: (a && !b ? written : there).iso, zone: zone, sure: a != b)
    }

    /// `read`, what a model read in the mail `m`, with what the booking data of that mail says in its place.
    static func join(_ m: FolderMail, _ read: [FolderEntry]) -> [FolderEntry] {
        let booked = of(m.data ?? "", m.text)
        if booked.isEmpty || m.own { return read }
        var left = read, out: [FolderEntry] = []
        for b in booked {
            var e = FolderEntry(kind: .plan, words: b.leg.title(), value: b.start, quote: "", mail: m.id, at: m.at)
            e.doubt = b.doubt; e.plan = b.leg.text
            let twins = left.filter { $0.kind == .plan }
            guard let twin = twins.max(by: { Leg.rank($0, e) < Leg.rank($1, e) }), Leg.rank(twin, e) > 0, let l = Leg.of(twin) else { out.append(e); continue }
            if let i = left.firstIndex(of: twin) { left.remove(at: i) }
            // A field that the data leaves open comes from the words of the mail, when those were found to agree with it.
            let full = twin.doubt == nil ? l.with(b.leg, sameStart: sameStart(twin.value, b.start)) : b.leg
            e.words = full.title(twin.words)
            e.value = b.start.count == 10 && twin.doubt == nil && twin.value.hasPrefix(b.start) ? twin.value : b.start
            // A quote that failed its check is not copied onto an entry that the data made sure.
            e.quote = twin.doubt == nil ? twin.quote : ""; e.plan = full.text
            out.append(e)
        }
        // The same time once more, as a plain appointment, says nothing new.
        return out + left.filter { e in !(e.kind == .appointment && out.contains { sameStart($0.value, e.value) }) }
    }

    static func sameStart(_ a: String, _ b: String) -> Bool { a == b || a.prefix(10) == b.prefix(10) && (a.count == 10 || b.count == 10) }
}

import Foundation

/// Supported barcode formats for travel tickets and boarding passes.
nonisolated enum TravelCodeFormat {
    static let qr = "QR"
    static let aztec = "AZTEC"
    static let pdf417 = "PDF417"
    static let code128 = "CODE128"
}

/// A barcode detected on a page or read from a `.pkpass` file.
nonisolated struct DetectedCode: Codable, Equatable, Sendable {
    let page: Int
    let format: String
    let value: String
    let cropPath: String
    let blurry: Bool
    var isPass: Bool = false
    var pkpassBoarding: Bool = false
    var alt: String = ""
    var raw: Data = Data()
}

/// A flight, train, bus or boat that a ticket covers.
nonisolated struct TicketRide: Equatable, Sendable {
    /// The booking on the page, see `Stop.entry`.
    let entry: Int
    let title: String, whenLine: String, placeLine: String
    /// "13:14", the time of `whenLine`.
    let clock: String
    /// "13:14 train to Nordhafen", for a screen reader.
    let said: String
    /// The seats, when the rides of the ticket have different ones.
    let seats: String
    let day: Day
    /// When the ticket is no longer needed for it, see `FolderTrip.ticketOver`.
    let over: Date
    /// The page does not agree with the paper of the ticket: a doubtful reading, or a later mail with another time or train.
    let doubtful: Bool
    /// What differs, see `BookingCompare`.
    var note: BookingCompare.Note? = nil
}

/// One pass card shown on the trip page and in the full-screen code view.
nonisolated struct BoardingPassItem: Identifiable, Equatable, Sendable {
    /// The paper and the place of the code in it. It stays while the list around it changes.
    let id: String
    let paperId: Int
    let fileName: String
    let page: Int
    let kindLabel: String
    let title: String
    let whenLine: String
    let placeLine: String
    let who: String
    let seat: String
    let format: String
    let value: String
    let cropPath: String
    let blurry: Bool
    let isPass: Bool
    let alt: String
    let raw: Data
    let day: Day?
    let endDay: Day?
    /// "Way out, today", "Way back, Sun 14 Feb", or only the day.
    var name = ""
    /// Every ride that the ticket covers, in time order. Empty when it is not clear which one the code is for.
    var rides: [TicketRide] = []
    /// The bookings that the code may be for, also the doubtful ones.
    var entries: Set<Int> = []
    /// The sentence for each ride of the paper that the ticket does not cover.
    var uncovered: [String] = []
    /// "Mara Beispiel, 2 people, coach 23, seats 51 and 53", as far as the booking has it.
    var party = ""
    /// What the terms of this ticket ask the person to have with them.
    var bring: [String] = []
    var order = ""
    /// When it is over, or nil when no ride is known.
    var over: Date?
    /// The day that `name` says.
    var nameDay: Day?
    /// It is not clear which ride and which person the code is for, see `TicketMatch`.
    var unsure = false
    /// Of `entries` of an `unsure` one, those that do not agree with the paper by now.
    var changed: [Int: BookingCompare.Note] = [:]
    /// The paper has a web link as a code too, which is no ticket of its own.
    var link = false
    /// True when the bookings on the page and the paper of the ticket do not agree.
    var doubtful: Bool { unsure || rides.contains(where: \.doubtful) }
    /// When `r` leaves, without the day that `name` says already. Empty when nothing is left to say.
    func time(_ r: TicketRide) -> String { r.day == nameDay ? r.clock : r.whenLine }
}

/// The ordered set of passes for a trip and whether the card should show today.
nonisolated struct BoardingPassDeck: Equatable, Sendable {
    let visible: Bool
    let initialIndex: Int
    let passes: [BoardingPassItem]

    static let hidden = BoardingPassDeck(visible: false, initialIndex: 0, passes: [])
    static let redrawnNote = "Redrawn from the code because the original was blurry."
    static let linkNote = "This paper also has a web link code."
}

/// Filters out known payment QR payloads so bills are never treated as travel tickets.
nonisolated enum TravelCodeFilter {
    static func isPaymentCode(_ value: String) -> Bool {
        let trimmed = value.drop { $0 == "\u{FEFF}" || $0.isWhitespace }
        if trimmed.hasPrefix("BCD\n") || trimmed.hasPrefix("BCD\r\n") { return true }
        if trimmed.hasPrefix("SPC\n") || trimmed.hasPrefix("SPC\r\n") { return true }
        return trimmed.lowercased().hasPrefix("upi://")
    }

    /// True for the address of a web page, which a ticket often prints beside its own code.
    static func isLink(_ value: String) -> Bool {
        let v = value.drop { $0 == "\u{FEFF}" || $0.isWhitespace }.lowercased()
        return v.hasPrefix("https://") || v.hasPrefix("http://")
    }

    /// `codes` without the web links, as long as another code is there: some tickets are links.
    static func withoutLinks(_ codes: [DetectedCode]) -> [DetectedCode] {
        let own = codes.filter { $0.isPass || !isLink($0.value) }
        return own.isEmpty ? codes : own
    }
}

/// Pure sharpness and contrast check deciding whether a crop is too blurry and should be redrawn from raw bytes.
nonisolated enum TravelCodeSharpness {
    static func isBlurry(grey: [UInt8], width: Int, height: Int, format: String) -> Bool {
        guard width > 0, height > 0, grey.count >= width * height else { return true }
        if format == TravelCodeFormat.pdf417 {
            if width < 160 || height < 40 { return true }
        } else {
            if min(width, height) < 90 { return true }
        }
        let img: [UInt8]
        let w: Int
        let h: Int
        if max(width, height) > 360 {
            let scale = 240.0 / Double(max(width, height))
            w = max(16, Int((Double(width) * scale).rounded()))
            h = max(16, Int((Double(height) * scale).rounded()))
            var down = [UInt8](repeating: 0, count: w * h)
            for y in 0..<h {
                let sy0 = y * height / h
                let sy1 = max(sy0 + 1, (y + 1) * height / h)
                for x in 0..<w {
                    let sx0 = x * width / w
                    let sx1 = max(sx0 + 1, (x + 1) * width / w)
                    var sum = 0
                    var count = 0
                    for sy in sy0..<min(sy1, height) {
                        let row = sy * width
                        for sx in sx0..<min(sx1, width) {
                            sum += Int(grey[row + sx])
                            count += 1
                        }
                    }
                    down[y * w + x] = UInt8(count > 0 ? sum / count : 0)
                }
            }
            img = down
        } else {
            img = grey
            w = width
            h = height
        }
        let x0 = w / 10
        let x1 = w - x0
        let y0 = h / 10
        let y1 = h - y0
        guard x1 - x0 >= 4, y1 - y0 >= 4 else { return true }

        var hist = [Int](repeating: 0, count: 256)
        var total = 0
        for y in y0..<y1 {
            let row = y * w
            for x in x0..<x1 {
                hist[Int(img[row + x])] += 1
                total += 1
            }
        }
        let p5Target = max(1, total * 5 / 100)
        let p95Target = max(1, total * 95 / 100)
        var acc = 0
        var p5 = 0
        var p95 = 255
        var got5 = false
        for i in 0..<256 {
            acc += hist[i]
            if !got5 && acc >= p5Target { p5 = i; got5 = true }
            if acc >= p95Target { p95 = i; break }
        }
        if p95 - p5 < 60 { return true }

        var sumSq = 0.0
        var samples = 0
        for y in (y0 + 1)..<(y1 - 1) {
            let row = y * w
            for x in (x0 + 1)..<(x1 - 1) {
                let c = Int(img[row + x])
                let lap = 4 * c - Int(img[row + x - 1]) - Int(img[row + x + 1]) - Int(img[row - w + x]) - Int(img[row + w + x])
                sumSq += Double(lap * lap)
                samples += 1
            }
        }
        guard samples > 0 else { return true }
        return (sumSq / Double(samples)) < 250.0
    }
}

/// Builds the trip page boarding pass deck strictly from detected codes and model-read `Leg` facts.
nonisolated enum BoardingPasses {
    private static let nonMovingLegTypes: Set<String> = [Leg.stay, Leg.car, Leg.table, Leg.other]

    static func of(
        trip: FolderTrip?,
        frame: TripFrame?,
        state: FolderState,
        codesByPaper: [Int: [DetectedCode]],
        today: Day,
        terms: AgreementTerms.Result? = nil,
        now: Date? = nil,
        same: (String, String) -> Bool? = { _, _ in nil }
    ) -> BoardingPassDeck {
        let now = now ?? Moment(today, 0).date(.current)
        var linked: [(item: BoardingPassItem, begins: Date, riderIndex: Int, paperId: Int, page: Int)] = []
        var unlinked: [(item: BoardingPassItem, at: Date, paperId: Int, page: Int)] = []

        for paper in state.papers where paper.place == .inside {
            let rawCodes = codesByPaper[paper.id] ?? []
            let all = dedupe(rawCodes.filter { $0.value.isEmpty || !TravelCodeFilter.isPaymentCode($0.value) })
            let filtered = TravelCodeFilter.withoutLinks(all), link = filtered.count < all.count
            guard !filtered.isEmpty else { continue }

            let directEntries = state.given.filter { !$0.said && !$0.posted && !$0.gone && $0.mail == paper.id }
            let matchedStops = matchStops(paper: paper, trip: trip, state: state)
            let printed = TicketMatch.printed(paper, state)
            let stands = trip.map { t in Dictionary(printed.rides.map { ($0.entry.id, place($0, t, state)) }) { a, _ in a } } ?? [:]

            if stands.values.contains(where: { $0.stop?.leg.cancelled == false }), let trip {
                for var row in expandLinked(paper: paper, codes: filtered, printed: printed, stands: stands, trip: trip, state: state, codesByPaper: codesByPaper, terms: terms, today: today, now: now, same: same) {
                    row.item.link = link
                    linked.append(row)
                }
            } else if !matchedStops.isEmpty || hasNonTravelEntry(directEntries) {
                // Linked only to a stay, car, table, cancelled leg, bill or invoice: exclude.
                continue
            } else {
                for (i, code) in filtered.enumerated() {
                    let kind = code.pkpassBoarding ? "Boarding pass" : "Ticket"
                    var item = BoardingPassItem(
                        id: "\(paper.id):\(code.page):\(i)",
                        paperId: paper.id,
                        fileName: paper.file?.name ?? "",
                        page: code.page,
                        kindLabel: kind,
                        title: "",
                        whenLine: "",
                        placeLine: "",
                        who: "",
                        seat: "",
                        format: code.format,
                        value: code.value,
                        cropPath: code.cropPath,
                        blurry: code.blurry,
                        isPass: code.isPass,
                        alt: code.alt,
                        raw: code.raw,
                        day: nil,
                        endDay: nil
                    )
                    item.link = link
                    unlinked.append((item, paper.at, paper.id, code.page))
                }
            }
        }

        let sortedLinked = linked.sorted { a, b in
            if a.begins != b.begins { return a.begins < b.begins }
            if a.item.doubtful != b.item.doubtful { return b.item.doubtful }
            if a.riderIndex != b.riderIndex { return a.riderIndex < b.riderIndex }
            let aw = a.item.who.lowercased(), bw = b.item.who.lowercased()
            if aw != bw { return aw < bw }
            if a.paperId != b.paperId { return a.paperId < b.paperId }
            return a.page < b.page
        }.map(\.item)

        let sortedUnlinked = unlinked.sorted { a, b in
            if a.at != b.at { return a.at < b.at }
            if a.paperId != b.paperId { return a.paperId < b.paperId }
            return a.page < b.page
        }.map(\.item)

        let passes = sortedLinked + sortedUnlinked
        guard !passes.isEmpty else { return .hidden }

        let (start, end) = window(frame: frame, trip: trip, linked: sortedLinked)
        guard let start, let end else { return .hidden }
        // A train that arrives late at night still needs its ticket after midnight.
        let visible = today >= start.plus(days: -1) && (today <= end || sortedLinked.contains { $0.over.map { $0 > now } == true })
        guard visible else { return BoardingPassDeck(visible: false, initialIndex: 0, passes: passes) }
        return BoardingPassDeck(visible: true, initialIndex: first(passes, now), passes: passes)
    }

    /// The first of `passes` that is not over at `now`, by time and not by day.
    static func first(_ passes: [BoardingPassItem], _ now: Date) -> Int { passes.firstIndex { $0.over.map { $0 > now } ?? true } ?? 0 }

    private static func dedupe(_ codes: [DetectedCode]) -> [DetectedCode] {
        var seen = Set<String>()
        var out: [DetectedCode] = []
        for c in codes {
            if c.value.isEmpty {
                out.append(c)
            } else if seen.insert("\(c.format)|\(c.value)").inserted {
                out.append(c)
            }
        }
        return out
    }

    private static func matchStops(paper: FolderMail, trip: FolderTrip?, state: FolderState) -> [Stop] {
        guard let trip else { return [] }
        let direct = trip.stops.filter { stop in
            state.chain(stop.entry).contains { !$0.said && !$0.posted && $0.mail == paper.id }
        }
        if !direct.isEmpty { return direct }
        guard let parent = paper.part else { return [] }
        return trip.stops.filter { stop in
            state.chain(stop.entry).contains { !$0.said && !$0.posted && ($0.mail == parent || state.mail($0)?.part == parent) }
        }
    }

    private static func hasNonTravelEntry(_ entries: [FolderEntry]) -> Bool {
        for e in entries {
            if e.kind == .bill || e.kind == .invoice || FolderBill.of(e) != nil { return true }
            if e.kind == .plan, let leg = Leg.of(e), nonMovingLegTypes.contains(leg.type) || leg.cancelled {
                return true
            }
        }
        return false
    }

    /// Where a ride that the paper prints stands by now: its `stop` on the page, or `gone` when the person took it out. With neither nobody can say.
    private struct Placed { let stop: Stop?; var gone = false }

    private static func place(_ ride: TicketMatch.Ride, _ trip: FolderTrip, _ state: FolderState) -> Placed {
        if let s = trip.stops.first(where: { s in state.chain(s.entry).contains { $0.id == ride.entry.id } }) { return Placed(stop: s) }
        let written = Dictionary(state.writtenBookings.map { ($0.id, $0) }) { a, _ in a }
        guard var e = written[ride.entry.id] else { return Placed(stop: nil) }
        var seen = Set<Int>()
        while !e.gone, seen.insert(e.id).inserted, let n = e.replaced.flatMap({ written[$0] }) { e = n }
        return Placed(stop: trip.stops.first { $0.entry.id == e.id }, gone: e.gone)
    }

    /// Who travels on `ride`: those whom the paper itself names, each with the newest seat. When it names nobody and another ticket stands for
    /// the same ride, nobody, since the names of the booking may be those of the other ticket.
    private static func riders(_ ride: TicketMatch.Ride, _ stop: Stop, _ paper: FolderMail, _ trip: FolderTrip, _ state: FolderState, _ codes: [Int: [DetectedCode]]) -> [Rider] {
        let chain = state.chain(stop.entry)
        if ride.own, !ride.leg.people.isEmpty {
            return ride.leg.people.map { p in
                if p.name.isBlank { return p }
                let seats = chain.compactMap { e -> String? in
                    let l = (Leg.of(e)?.people ?? []).filter { Leg.plain($0.name) == Leg.plain(p.name) }
                    return l.count == 1 && !l[0].seat.isEmpty ? l[0].seat : nil
                }
                return Rider(name: p.name, seat: seats.last ?? p.seat)
            }
        }
        let told = chain.filter { !$0.said && !$0.posted && !$0.added }
        let other = state.papers.contains { p in
            p.id != paper.id && p.place == .inside
                && (told.contains { $0.mail == p.id } || codes[p.id] != nil && matchStops(paper: p, trip: trip, state: state).contains { $0.entry.id == stop.entry.id })
        }
        return other ? [] : stop.leg.people
    }

    /// The later mail, that is no ticket itself, which has a seat for `ride` and does not say clearly for whom of `people`.
    private static func seatOpen(_ ride: TicketMatch.Ride, _ stop: Stop, _ people: [Rider], _ state: FolderState) -> FolderEntry? {
        let tickets = Set(state.papers.map(\.id)), known = people.map(\.seat), nameless = people.contains { $0.name.isBlank }
        return state.chain(stop.entry).first { e in
            e.at > ride.entry.at && !e.said && !e.posted && !e.added && !tickets.contains(e.mail)
                && (Leg.of(e)?.people ?? []).contains { !$0.seat.isBlank && !known.contains($0.seat) && ($0.name.isBlank || nameless) }
        }
    }

    /// True when the page now has another time or another train than the paper of the ticket.
    private static func moved(_ ride: TicketMatch.Ride, _ stop: Stop) -> Bool {
        let said = ride.entry
        // The person said what holds.
        if said.id == stop.entry.id || stop.entry.confirmed || stop.entry.mine { return false }
        if FolderCheck.date(said.value) != stop.day { return true }
        if let time = FolderCheck.time(said.value).map({ $0.hour * 60 + $0.minute }), let now = stop.time, time != now { return true }
        return !ride.leg.number.isEmpty && !stop.leg.number.isEmpty && Leg.plain(ride.leg.number) != Leg.plain(stop.leg.number)
    }

    /// What of `ride` differs from what the page has by now for `stop`, or nil.
    private static func differs(_ ride: TicketMatch.Ride, _ stop: Stop, _ people: [Rider], _ state: FolderState) -> BookingCompare.Note? {
        if stop.doubtful || moved(ride, stop), let n = BookingCompare.ticket(ride, stop, state) { return n }
        return seatOpen(ride, stop, people, state).map { e in BookingCompare.seat(people, Leg.of(e)?.people ?? [], state.mail(e).map { BookingCompare.source($0, state.zone) } ?? "A later mail") }
    }

    private static func seated(_ people: [Rider]) -> [Rider] {
        var seen = Set<String>()
        return people.filter { !$0.seat.isBlank && seen.insert($0.seat).inserted }
    }

    /// "Mara Beispiel, 2 people, coach 23, seats 51 and 53". `seats` is empty when the rides have different ones.
    private static func party(_ names: [String], _ count: Int, _ seats: [Rider]) -> String {
        let more = count > 1 && names.count < count
        var parts = [names.joined(separator: ", "), more ? "\(count) people" : ""].filter { !$0.isEmpty }
        if !seats.isEmpty {
            let w = TripNumbers.seatWords(seats)
            parts.append(parts.isEmpty ? w : w.prefix(1).lowercased() + w.dropFirst())
        }
        return parts.joined(separator: ", ")
    }

    /// The codes of `paper`, matched by `TicketMatch`, and only then with what is known of their rides by now: `stands`.
    private static func expandLinked(
        paper: FolderMail, codes: [DetectedCode], printed: TicketMatch.Printed, stands: [Int: Placed], trip: FolderTrip, state: FolderState, codesByPaper: [Int: [DetectedCode]],
        terms: AgreementTerms.Result?, today: Day, now: Date, same: (String, String) -> Bool?
    ) -> [(item: BoardingPassItem, begins: Date, riderIndex: Int, paperId: Int, page: Int)] {
        typealias Now = (ride: TicketMatch.Ride, stop: Stop)
        func byNow(_ l: [TicketMatch.Ride]) -> [Now] {
            l.compactMap { r in stands[r.entry.id]?.stop.flatMap { $0.leg.cancelled ? nil : (r, $0) } }
                .sorted { (trip.begins($0.stop), $0.stop.entry.id) < (trip.begins($1.stop), $1.stop.entry.id) }
        }
        let paid = printed.paid, live = byNow(paid), rides = live.map(\.stop)
        // The paper says that it does not cover them, also when another ticket or the word of the person covers the train by now.
        let open = byNow(printed.rides.filter { !$0.covered }).map(\.stop)
        if rides.isEmpty, !paid.isEmpty || open.isEmpty { return [] }
        let changed = Dictionary(live.compactMap { r, s in differs(r, s, r.leg.people, state).map { (s.entry.id, $0) } }) { _, b in b }
        let certain = live.filter { !$0.stop.doubtful }, sure = certain.isEmpty ? live : certain
        let agreement = agreement(paper, sure.map(\.stop), trip, state, terms)
        if agreement?.cancelled == true { return [] }
        let orders = sure.isEmpty ? open.map(\.leg.booking) : sure.map { $0.ride.leg.booking.isBlank ? $0.stop.leg.booking : $0.ride.leg.booking }
        let order = unique(orders.filter { !$0.isBlank }).joined(separator: ", ")
        let bring = BringLines.shown((agreement.map { $0.effective + $0.conflicts.flatMap { [$0.first, $0.second] } } ?? []).filter { $0.fact.topic == "bring" }.sorted { $0.entry.at > $1.entry.at }
            .map(\.fact.summary), same: same)
        let way = agreement.map { a in lines(a).contains { $0.entry.mail == paper.id } ? a.way : "" } ?? ""
        let covers = paid.isEmpty ? printed.rides : paid, start = covers.min { $0.entry.value < $1.entry.value }?.entry.id
        return codes.enumerated().compactMap { i, code in
            // Nobody knows where one of its rides went: then it names none.
            let share = TicketMatch.share(i, of: codes.count, printed).flatMap { s in s.rides.allSatisfy { r in stands[r.entry.id].map { $0.stop != nil || $0.gone } ?? false } ? s : nil }
            let mine = byNow(share?.rides ?? [])
            // Its rides are cancelled or taken out, so nobody needs it.
            if mine.isEmpty, share != nil { return nil }
            let all = mine.map { r, s in
                let l = riders(r, s, paper, trip, state, codesByPaper)
                guard let one = share?.rider else { return l }
                return l.indices.contains(one) ? [l[one]] : []
            }
            let seats = all.map(seated), oneSeating = Set(seats.map { $0.map(\.seat) }).count <= 1
            var known = Set<String>()
            let names = all.flatMap(\.self).map { $0.name.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && known.insert(Leg.plain($0)).inserted }
            let list = mine.enumerated().map { n, one in
                let (r, s) = one, seats = seats[n], l = s.leg, to = l.to.name.isEmpty ? l.to.code : l.to.name, clock = s.time.map(FolderTrip.shown) ?? "", note = differs(r, s, all[n], state)
                return TicketRide(
                    entry: s.entry.id, title: l.title(s.entry.words), whenLine: TripFrame.short(s.day) + (clock.isEmpty ? "" : ", \(clock)"), placeLine: place(l), clock: clock,
                    said: [s.time.map(FolderTrip.shown), l.type, to.isEmpty ? nil : "to \(to)"].compactMap(\.self).joined(separator: " "),
                    seats: oneSeating || seats.isEmpty ? "" : TripNumbers.seatWords(seats), day: s.day, over: trip.ticketOver(s),
                    doubtful: note != nil, note: note)
            }
            let about = mine.isEmpty ? (rides.isEmpty ? open : rides) : mine.map(\.stop)
            // The name counts for the ride that comes next. Where it is not clear which one that is, it has only a day that they all have.
            let next = list.firstIndex { $0.over > now } ?? list.indices.last, days = Set(about.map(\.day))
            let day = next.map { list[$0].day } ?? (days.count == 1 ? days.first : nil)
            // The way is the one that the ticket begins with. On a ticket for both ways it is not that of the ride back, also on one day.
            let named = next.map { mine[$0].ride.entry.id } ?? (covers.count == 1 ? covers[0].entry.id : nil)
            let name = [named != nil && named == start ? way : "", day.map { $0 == today ? "today" : TripFrame.short($0) } ?? ""].filter { !$0.isEmpty }.joined(separator: ", ")
            let only = all.first.flatMap { $0.count == 1 ? $0[0] : nil }
            var item = BoardingPassItem(
                id: "\(paper.id):\(code.page):\(i)", paperId: paper.id, fileName: paper.file?.name ?? "", page: code.page,
                kindLabel: about.contains { $0.leg.type == Leg.flight } || code.pkpassBoarding ? "Boarding pass" : "Ticket",
                title: list.first?.title ?? "", whenLine: list.first?.whenLine ?? "", placeLine: list.first?.placeLine ?? "",
                who: names.joined(separator: ", "), seat: only?.seat ?? "",
                format: code.format, value: code.value, cropPath: code.cropPath, blurry: code.blurry, isPass: code.isPass, alt: code.alt, raw: code.raw,
                day: about.map(\.day).min(), endDay: about.map { $0.endDay ?? $0.day }.max()
            )
            item.name = name.prefix(1).uppercased() + name.dropFirst()
            item.nameDay = day
            item.rides = list
            item.entries = Set((rides.isEmpty ? [] : about).map(\.entry.id))
            item.unsure = mine.isEmpty && !paid.isEmpty
            item.changed = mine.isEmpty ? changed : [:]
            item.uncovered = open.map(\.coverLine).filter { !$0.isEmpty }
            item.party = party(names, max(all.map(\.count).max() ?? 0, names.count), oneSeating ? seats.first ?? [] : [])
            item.bring = bring; item.order = order
            item.over = about.map(trip.ticketOver).max()
            return (item, about.map(trip.begins).min() ?? .distantPast, share?.rider ?? (mine.isEmpty ? i : 0), paper.id, code.page)
        }
    }

    private static func unique(_ l: [String]) -> [String] { var seen = Set<String>(); return l.filter { seen.insert($0).inserted } }
    private static func lines(_ a: AgreementTerms.Agreement) -> [AgreementTerms.TermLine] { a.effective + a.history + a.conflicts.flatMap { [$0.first, $0.second] } }

    /// The terms of the ticket on `paper`: those that it prints itself, else the only ones of its booking, unless they stand on another ticket.
    private static func agreement(_ paper: FolderMail, _ rides: [Stop], _ trip: FolderTrip, _ state: FolderState, _ terms: AgreementTerms.Result?) -> AgreementTerms.Agreement? {
        let all = (terms?.agreements ?? []).filter { Leg.ways.contains($0.kind) }
        let own = all.filter { lines($0).contains { $0.entry.mail == paper.id } }
        if !own.isEmpty { return own.count == 1 ? own[0] : nil }
        let papers = Set(state.papers.map(\.id))
        let fits = all.filter { a in !rides.isEmpty && rides.allSatisfy { BookingTerms.matches(a, $0, trip) } && !lines(a).contains { papers.contains($0.entry.mail) } }
        return fits.count == 1 ? fits[0] : nil
    }

    private static func place(_ leg: Leg) -> String {
        let spot = leg.from
        let main = leg.type == Leg.flight
            ? (spot.code.isEmpty ? spot.name : spot.code)
            : (spot.name.isEmpty ? spot.code : spot.name)
        let parts: [String] = [
            main,
            spot.terminal.isEmpty ? "" : "terminal \(spot.terminal)",
            spot.gate.isEmpty ? "" : (leg.type == Leg.flight ? "gate \(spot.gate)" : "platform \(spot.gate)"),
        ].filter { !$0.isEmpty }
        return parts.joined(separator: ", ")
    }

    private static func window(frame: TripFrame?, trip: FolderTrip?, linked: [BoardingPassItem]) -> (Day?, Day?) {
        var starts: [Day] = []
        var ends: [Day] = []
        if let frame, !frame.month, let f = frame.first {
            starts.append(f)
            ends.append(frame.last ?? f)
        }
        for item in linked {
            if let d = item.day {
                starts.append(d)
                ends.append(item.endDay ?? d)
            }
        }
        if starts.isEmpty, let trip {
            let active = trip.stops.filter { !$0.leg.cancelled }
            if let minD = active.map(\.day).min(), let maxD = active.map({ $0.endDay ?? $0.day }).max() {
                starts.append(minD)
                ends.append(maxD)
            }
        }
        return (starts.min(), ends.max())
    }
}

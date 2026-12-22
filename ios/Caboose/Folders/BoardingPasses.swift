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

/// One pass card shown on the trip page and in the full-screen code view.
nonisolated struct BoardingPassItem: Identifiable, Equatable, Sendable {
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
}

/// The ordered set of passes for a trip and whether the card should show today.
nonisolated struct BoardingPassDeck: Equatable, Sendable {
    let visible: Bool
    let initialIndex: Int
    let passes: [BoardingPassItem]

    static let hidden = BoardingPassDeck(visible: false, initialIndex: 0, passes: [])
    static let redrawnNote = "Redrawn from the code because the original was blurry."
}

/// Filters out known payment QR payloads so bills are never treated as travel tickets.
nonisolated enum TravelCodeFilter {
    static func isPaymentCode(_ value: String) -> Bool {
        let trimmed = value.drop { $0 == "\u{FEFF}" || $0.isWhitespace }
        if trimmed.hasPrefix("BCD\n") || trimmed.hasPrefix("BCD\r\n") { return true }
        if trimmed.hasPrefix("SPC\n") || trimmed.hasPrefix("SPC\r\n") { return true }
        return trimmed.lowercased().hasPrefix("upi://")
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
        today: Day
    ) -> BoardingPassDeck {
        var linked: [(item: BoardingPassItem, begins: Date, riderIndex: Int, paperId: Int, page: Int)] = []
        var unlinked: [(item: BoardingPassItem, at: Date, paperId: Int, page: Int)] = []

        for paper in state.papers where paper.place == .inside {
            let rawCodes = codesByPaper[paper.id] ?? []
            let filtered = dedupe(rawCodes.filter { $0.value.isEmpty || !TravelCodeFilter.isPaymentCode($0.value) })
            guard !filtered.isEmpty else { continue }

            let directEntries = state.given.filter { !$0.said && !$0.posted && !$0.gone && $0.mail == paper.id }
            let matchedStops = matchStops(paper: paper, trip: trip, state: state)
            let activeMoving = matchedStops.filter { !$0.leg.cancelled && $0.leg.moves }
                .sorted { (a, b) in
                    if let t = trip { return (t.begins(a), a.entry.id) < (t.begins(b), b.entry.id) }
                    return a.entry.id < b.entry.id
                }

            if !activeMoving.isEmpty {
                let items = expandLinked(paper: paper, codes: filtered, stops: activeMoving, trip: trip)
                linked.append(contentsOf: items)
            } else if !matchedStops.isEmpty || hasNonTravelEntry(directEntries) {
                // Linked only to a stay, car, table, cancelled leg, bill or invoice: exclude.
                continue
            } else {
                for (i, code) in filtered.enumerated() {
                    let kind = code.pkpassBoarding ? "Boarding pass" : "Ticket"
                    let item = BoardingPassItem(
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
                    unlinked.append((item, paper.at, paper.id, code.page))
                }
            }
        }

        let sortedLinked = linked.sorted { a, b in
            if a.begins != b.begins { return a.begins < b.begins }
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
        let visible = today >= start.plus(days: -1) && today <= end
        guard visible else { return BoardingPassDeck(visible: false, initialIndex: 0, passes: passes) }

        let initial = passes.firstIndex { item in
            let last = item.endDay ?? item.day
            return last.map { $0 >= today } ?? false
        } ?? 0
        return BoardingPassDeck(visible: true, initialIndex: initial, passes: passes)
    }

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

    private static func expandLinked(
        paper: FolderMail,
        codes: [DetectedCode],
        stops: [Stop],
        trip: FolderTrip?
    ) -> [(item: BoardingPassItem, begins: Date, riderIndex: Int, paperId: Int, page: Int)] {
        var out: [(BoardingPassItem, Date, Int, Int, Int)] = []
        if stops.count == 1 {
            let stop = stops[0]
            let riders = stop.leg.people
            let begins = trip?.begins(stop) ?? .distantPast
            for (i, code) in codes.enumerated() {
                let who: String
                let seat: String
                let rIndex: Int
                if codes.count > 1 && codes.count == riders.count {
                    who = riders[i].name
                    seat = riders[i].seat
                    rIndex = i
                } else if riders.count == 1 {
                    who = riders[0].name
                    seat = riders[0].seat
                    rIndex = 0
                } else if codes.count == 1 && !riders.isEmpty {
                    who = riders.map(\.name).joined(separator: ", ")
                    seat = ""
                    rIndex = 0
                } else {
                    who = ""
                    seat = ""
                    rIndex = i
                }
                out.append((makeItem(paper: paper, code: code, stop: stop, who: who, seat: seat, codeIndex: i), begins, rIndex, paper.id, code.page))
            }
        } else {
            for (i, code) in codes.enumerated() {
                let stop = codes.count == stops.count ? stops[i] : stops[0]
                let begins = trip?.begins(stop) ?? .distantPast
                let who = stop.leg.people.count == 1 ? stop.leg.people[0].name : stop.leg.people.map(\.name).joined(separator: ", ")
                let seat = stop.leg.people.count == 1 ? stop.leg.people[0].seat : ""
                out.append((makeItem(paper: paper, code: code, stop: stop, who: who, seat: seat, codeIndex: i), begins, 0, paper.id, code.page))
            }
        }
        return out
    }

    private static func makeItem(
        paper: FolderMail,
        code: DetectedCode,
        stop: Stop,
        who: String,
        seat: String,
        codeIndex: Int
    ) -> BoardingPassItem {
        let leg = stop.leg
        let kind = (leg.type == Leg.flight || code.pkpassBoarding) ? "Boarding pass" : "Ticket"
        let title = leg.title(stop.entry.words)
        let whenLine = TripFrame.short(stop.day) + (stop.time.map { ", \(FolderTrip.shown($0))" } ?? "")
        let placeLine = place(leg)
        return BoardingPassItem(
            id: "\(paper.id):\(code.page):\(codeIndex)",
            paperId: paper.id,
            fileName: paper.file?.name ?? "",
            page: code.page,
            kindLabel: kind,
            title: title,
            whenLine: whenLine,
            placeLine: placeLine,
            who: who,
            seat: seat,
            format: code.format,
            value: code.value,
            cropPath: code.cropPath,
            blurry: code.blurry,
            isPass: code.isPass,
            alt: code.alt,
            raw: code.raw,
            day: stop.day,
            endDay: stop.endDay
        )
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

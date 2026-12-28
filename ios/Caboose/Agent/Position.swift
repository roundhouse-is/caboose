import CoreLocation
import MapKit

/// Where the iPhone is, and the address lookup of iOS. A test puts its own here.
struct Position {
    struct Got { let at: Fix; var precise = true, late = false }
    /// Whether iOS has said yes before, so that no question comes up.
    var allowed: () -> Bool = { [.authorizedWhenInUse, .authorizedAlways].contains(CLLocationManager().authorizationStatus) }
    /// Whether iOS would ask the person now.
    var undecided: () -> Bool = { CLLocationManager().authorizationStatus == .notDetermined }
    /// Puts the question of iOS on the screen and does not wait for the answer.
    var ask: () -> Void = { asker.requestWhenInUseAuthorization() }
    private static let asker = CLLocationManager()
    /// In Live nobody may be looking at the phone: iOS asks, and the answer goes on without the position.
    func ready(voice: Bool) throws {
        guard voice, undecided(), shown() else { return }
        ask(); throw WhereTool.asked
    }
    var now: () async throws -> Got = { try await Looking().run() }
    /// Nil when iOS could not look the address up.
    var place: (Spot) async -> Place? = { s in await first(within: .seconds(5)) { await Lookup.place(s) } ?? nil }
    /// What has this name. Empty when nothing has, nil when iOS could not look.
    var find: (String) async -> [Target]? = { words in await first(within: .seconds(5)) { await Lookup.find(words) } ?? nil }
    /// Where an address is that the geocoder knows, or nil when it does not.
    var coords: (String) async -> Located? = { address in await first(within: .seconds(5)) { await Lookup.coords(address) } ?? nil }
    /// The country a town is in, as Apple Maps names it. Nil when it cannot tell.
    var country: (String) async -> String? = { town in await first(within: .seconds(5)) { await Lookup.country(town) } ?? nil }
    /// Places Apple Maps finds for `q`, with the name it gives each, such as a business, and its address.
    var listings: (String) async -> [RentalBranch.Listing] = { q in await first(within: .seconds(5)) { await Lookup.listings(q) } ?? [] }
    /// Whether the geocoder finds `word` as a town, region or country by that name. False when it cannot tell.
    var isPlace: (String) async -> Bool = { word in await first(within: .seconds(5)) { await Lookup.isPlace(word) } ?? false }
    /// A rough position, which is enough for the weather: one iOS has from the last half hour, else the first within 3 km.
    var rough: () async throws -> Got = { try await Looking(rough: true).run() }
    /// Towns of this name, the first the likeliest, with their time zones. Empty when none has it, nil when iOS could not look.
    var town: (String) async -> [Weather.Town]? = { words in await first(within: .seconds(5)) { await Lookup.towns(words) } ?? nil }
    /// Places of this name or postcode with their country codes, for a search about one. Nil when iOS could not look.
    var places: (String) async -> [FoundPlace]? = { words in await first(within: .seconds(5)) { await Lookup.places(words) } ?? nil }
    /// The newest position iOS still has, of whatever age, without a question and without measuring.
    var last: () -> Fix? = { Looking.last() }
    /// Whether Caboose is on the screen. The privacy page says that it reads no position while it is not, and Live goes on with the screen off.
    var shown: () -> Bool = { UIApplication.shared.applicationState != .background }
    /// The town and the country of a spot, for `TownNow`.
    var townHere: (Spot) async -> TownNow.Town? = { s in await first(within: .seconds(5)) { await Lookup.townHere(s) } ?? nil }
    /// The town at a spot, for the head of the weather card.
    var townAt: (Spot) async -> Weather.Town? = { s in await first(within: .seconds(5)) { await Lookup.town(at: s) } ?? nil }
}

/// The tool. Its text is fixed: a position is only ever a result.
enum WhereTool {
    nonisolated static let name = "location_read"
    static let missing = ToolFault("Location not read. iOS does not let Caboose see it. Allow it in the Settings app under Caboose, Location.", settings: true)
    static let asked = ToolFault("Not done yet. A question that the user has to answer is now on the screen of the phone. Say so aloud in one sentence, and that they can ask again after it. For something about a place, also say that they can name the town instead. Answer the rest without it, and do not call this again now.")
    static let switchedOff = ToolFault("Location not read. Location Services are off on this iPhone. The user can turn them on in the Settings app under Privacy & Security and ask again.")
    static let notShown = ToolFault("Location not read. iOS gives it only while Caboose is on the screen. Open Caboose and ask again.")
    static let none = ToolFault("No position after \(Int(Looking.limit)) seconds, and the phone has no earlier one. This is common indoors. Ask the user to go near a window or outside and try again, or to say where they are.")
    nonisolated static let named = "Position not read: the message names the place that it is about. Answer for that place, and do not ask where the user is."

    /// The place that was asked for, by its name and address and never with where the user is. Nil for bare coordinates, which name nothing.
    static func card(_ words: String, _ there: Target, now: Date = .now) -> FactCard? {
        guard there.name != PlaceText.point, !there.name.isBlank else { return nil }
        func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
        let asked = PlaceText.flat(words, 80)
        var c = FactCard(FactCard.place, at: now)
        c.title = plain(there.name).contains(plain(asked)) ? String(there.name.prefix { $0 != "," }).trimmingCharacters(in: .whitespaces) : asked
        c.sub = there.name.lowercased().hasPrefix(c.title.lowercased()) ? String(there.name.dropFirst(c.title.count).drop { $0 == "," || $0 == " " }) : there.name
        return c
    }

    /// `elsewhere` says whether the message is about a place that it names.
    static func read(_ to: String, from: String, _ p: Position, voice: Bool = false, elsewhere: () async -> Bool, draw: (FactCard) -> Void = { _ in }) async throws -> String {
        func there(_ near: Spot) async throws -> Target {
            let t = try await target(to, near: near, p)
            if let c = card(to, t) { draw(c) }
            return t
        }
        if !from.isEmpty {
            guard !to.isEmpty else { throw ToolFault("Give to as well: the place to measure to.") }
            let a = try await target(from, near: nil, p)
            return PlaceText.way(from: a.name == PlaceText.point ? "there" : a.name, a.spot, try await there(a.spot))
        }
        // Models read the position for "the weather tomorrow in Vienna" as well, and then iOS asks the person for it.
        if !p.allowed(), await elsewhere() { return named }
        try p.ready(voice: voice)
        let got = try await p.now(), here = PlaceText.here(got.at, await p.place(got.at.spot), precise: got.precise, late: got.late)
        if to.isEmpty { return here }
        // The position is already there, so a place that is not found must not lose it.
        do { return PlaceText.way(from: nil, got.at.spot, try await there(got.at.spot), within: got.at.within) + "\n" + here } catch let e as ToolFault { return "No distance. \(e.errorDescription ?? "")\n\(here)" }
    }
    static func target(_ words: String, near: Spot?, _ p: Position) async throws -> Target {
        if let s = PlaceText.spot(words) { return Target(spot: s, name: PlaceText.point) }
        guard let all = await p.find(words) else { throw ToolFault("This phone could not look up \"\(PlaceText.flat(words, 80))\". It may be offline. Call this again with the coordinates of the place, like 47.3769, 8.5417.") }
        guard let t = PlaceText.pick(all, near: near) else { throw ToolFault("The address lookup of this phone does not know \"\(PlaceText.flat(words, 80))\". It knows addresses and towns better than shops. Find the address first, or call this again with coordinates.") }
        return t
    }

    /// For the decision model, before iOS asks the person. Only a clear no counts.
    static let needed = Question(name: "here", words: "Does the answer to the message depend on where the person is at this moment? It does when they ask about here or near them, or how far something is from them, or agree to have their position read, or ask about weather, shops or departures without naming a place. It does not when the message names the town, area or address that it is about.")
    static func elsewhere(_ said: Scored) -> Bool { (said.chance(needed.name) ?? 1) < 0.2 }
    /// iOS would ask now, so the chat model may say it where no decision model did: `word` puts the question to it.
    static func elsewhere(_ said: Scored, allowed: Bool, word: () async -> Bool?) async -> Bool {
        if case .of = said { return elsewhere(said) }
        return allowed ? false : await word() == false
    }
    /// Shorter where somebody listens to the silence.
    static func wordSeconds(spoken: Bool) -> Double { spoken ? 1.5 : 4 }
    static func data(_ message: String, before: String?) -> String {
        ((before.map { ["what the assistant said before: \($0.suffix(500))"] } ?? []) + ["message: \(message.prefix(1_500))"]).joined(separator: "\n")
    }
    static func state(_ message: String, before: String?) -> JSON {
        .object((before.map { [.init("what the assistant said before", .string(String($0.suffix(500))))] } ?? []) + [.init("message", .string(String(message.prefix(1_500))))])
    }
}

/// Looks for one position, sharp enough for a street where iOS gives the precise one.
private final class Looking: NSObject, CLLocationManagerDelegate {
    static let limit = 20.0
    private var best: CLLocation?, since: Date?, asked: CheckedContinuation<Void, Never>?
    private let manager = CLLocationManager()
    private let rough: Bool
    /// How old and how far off a rough position may be.
    static let roughAge = 1_800.0, roughWithin = 3_000.0

    static func last() -> Fix? { CLLocationManager().location.map(fix) }
    init(rough: Bool = false) { self.rough = rough; super.init(); manager.delegate = self }

    func run() async throws -> Position.Got {
        guard UIApplication.shared.applicationState != .background else { throw WhereTool.notShown }
        if rough, manager.authorizationStatus != .notDetermined, let l = manager.location, -l.timestamp.timeIntervalSinceNow < Self.roughAge, l.horizontalAccuracy >= 0, l.horizontalAccuracy <= Self.roughWithin {
            return .init(at: Self.fix(l), precise: manager.accuracyAuthorization == .fullAccuracy)
        }
        // iOS asks its question for as long as this is held.
        let session = CLServiceSession(authorization: .whenInUse)
        defer { session.invalidate() }
        let work = Task { try await listen() }
        // Nothing comes while nothing changes, so the end is set from here. The person may take their time with the question of iOS.
        let end = Task {
            await answered()
            let from = since ?? .now
            since = from
            try await Task.sleep(for: .seconds(Self.limit - Date.now.timeIntervalSince(from)))
            work.cancel()
        }
        defer { end.cancel() }
        do { try await withTaskCancellationHandler { try await work.value } onCancel: { work.cancel() } } catch is CancellationError {}
        try Task.checkCancellation()
        let precise = manager.accuracyAuthorization == .fullAccuracy
        if let best { return .init(at: Self.fix(best), precise: precise) }
        guard let last = manager.location else { throw WhereTool.none }
        return .init(at: Self.fix(last), precise: precise, late: true)
    }
    /// Until the person has answered the question of iOS, or at once when there is none.
    private func answered() async {
        await withTaskCancellationHandler {
            await withCheckedContinuation { c in if manager.authorizationStatus == .notDetermined, !Task.isCancelled { asked = c } else { c.resume() } }
        } onCancel: { Task { @MainActor in self.decided() } }
    }
    private func decided() { asked?.resume(); asked = nil }
    nonisolated func locationManagerDidChangeAuthorization(_: CLLocationManager) {
        MainActor.assumeIsolated { if manager.authorizationStatus != .notDetermined { decided() } }
    }
    private func listen() async throws {
        for try await u in CLLocationUpdate.liveUpdates() {
            if u.authorizationDeniedGlobally { throw WhereTool.switchedOff }
            if u.authorizationDenied || u.authorizationRestricted { throw WhereTool.missing }
            if u.insufficientlyInUse { throw WhereTool.notShown }
            let precise = manager.accuracyAuthorization == .fullAccuracy
            // iOS may first hand out what it still had. It renews an approximate one only now and then.
            guard let l = u.location, !precise || rough || -l.timestamp.timeIntervalSinceNow < 15 else { continue }
            if rough, -l.timestamp.timeIntervalSinceNow < Self.roughAge, l.horizontalAccuracy >= 0, l.horizontalAccuracy <= Self.roughWithin { best = l; return }
            if since == nil { since = .now }
            if best.map({ l.horizontalAccuracy <= $0.horizontalAccuracy || -$0.timestamp.timeIntervalSinceNow > 5 }) ?? true { best = l }
            if PlaceText.enough(l.horizontalAccuracy, waited: Date.now.timeIntervalSince(since ?? .now), precise: precise) { return }
        }
    }
    private static func fix(_ l: CLLocation) -> Fix {
        Fix(spot: Spot(lat: l.coordinate.latitude, lon: l.coordinate.longitude), within: l.horizontalAccuracy >= 0 ? l.horizontalAccuracy : PlaceText.rough, age: -l.timestamp.timeIntervalSinceNow, speed: l.speed, course: l.course)
    }
}

private enum Lookup {
    static func place(_ s: Spot) async -> Place? {
        guard let item = try? await MKReverseGeocodingRequest(location: CLLocation(latitude: s.lat, longitude: s.lon))?.mapItems.first else { return nil }
        let p = Place(line: line(item), area: PlaceText.flat(item.addressRepresentations?.cityWithContext(.full) ?? ""))
        return p.line.isEmpty && p.area.isEmpty ? nil : p
    }
    static func find(_ words: String) async -> [Target]? {
        func targets(_ all: [MKMapItem]) -> [Target] {
            all.map { i in Target(spot: Spot(lat: i.location.coordinate.latitude, lon: i.location.coordinate.longitude), name: [line(i), PlaceText.flat(i.name ?? ""), PlaceText.flat(words)].first { !$0.isEmpty } ?? "") }
        }
        do {
            if let all = try await MKGeocodingRequest(addressString: words)?.mapItems, !all.isEmpty { return targets(all) }
        } catch let e as MKError where e.code == .placemarkNotFound {} catch { return nil }
        // The geocoder knows addresses and towns. A station or a shop is found by the search of Apple Maps, which gets the same words.
        let r = MKLocalSearch.Request()
        r.naturalLanguageQuery = words
        do { return targets(try await MKLocalSearch(request: r).start().mapItems) } catch let e as MKError where e.code == .placemarkNotFound { return [] } catch { return nil }
    }
    static func coords(_ address: String) async -> Located? {
        guard let all = try? await MKGeocodingRequest(addressString: address)?.mapItems, let first = all.first else { return nil }
        return Located(spot: Spot(lat: first.location.coordinate.latitude, lon: first.location.coordinate.longitude), zone: first.timeZone?.identifier ?? "")
    }
    static func country(_ town: String) async -> String? {
        guard let i = try? await MKGeocodingRequest(addressString: town)?.mapItems.first, let c = i.addressRepresentations?.regionName, !c.isBlank else { return nil }
        return c
    }
    static func listings(_ q: String) async -> [RentalBranch.Listing] {
        let r = MKLocalSearch.Request()
        r.naturalLanguageQuery = q
        guard let all = try? await MKLocalSearch(request: r).start().mapItems else { return [] }
        return all.prefix(5).compactMap { i in
            guard let name = i.name, !name.isBlank else { return nil }
            return RentalBranch.Listing(name: name, address: line(i), lat: i.location.coordinate.latitude, lon: i.location.coordinate.longitude)
        }
    }
    static func isPlace(_ word: String) async -> Bool {
        guard let all = try? await MKGeocodingRequest(addressString: word)?.mapItems else { return false }
        return all.contains { i in [i.addressRepresentations?.cityName, i.addressRepresentations?.regionName, i.name].contains { $0?.caseInsensitiveCompare(word) == .orderedSame } }
    }
    /// The geocoder of Apple Maps, which also gives the time zone of a place.
    static func towns(_ words: String) async -> [Weather.Town]? {
        do {
            return (try await MKGeocodingRequest(addressString: words)?.mapItems ?? []).map { town($0, words) }
        } catch let e as MKError where e.code == .placemarkNotFound { return [] } catch { return nil }
    }
    static func places(_ words: String) async -> [FoundPlace]? {
        do {
            return (try await MKGeocodingRequest(addressString: words)?.mapItems ?? []).map {
                FoundPlace(town: PlaceText.flat($0.addressRepresentations?.cityName ?? ""), country: $0.addressRepresentations?.region?.identifier ?? "")
            }
        } catch let e as MKError where e.code == .placemarkNotFound { return [] } catch { return nil }
    }
    static func townHere(_ s: Spot) async -> TownNow.Town? {
        guard let a = try? await MKReverseGeocodingRequest(location: CLLocation(latitude: s.lat, longitude: s.lon))?.mapItems.first?.addressRepresentations, let c = a.cityName, !c.isBlank else { return nil }
        return TownNow.Town(name: PlaceText.flat(c), country: PlaceText.flat(a.regionName ?? ""))
    }
    static func town(at s: Spot) async -> Weather.Town? {
        guard let item = try? await MKReverseGeocodingRequest(location: CLLocation(latitude: s.lat, longitude: s.lon))?.mapItems.first else { return nil }
        let t = town(item, "")
        return t.name.isEmpty ? nil : t
    }
    /// "Ostrelde" and "Nordmark" from "Ostrelde, Nordmark", which says the region or the country as fits the place.
    private static func town(_ i: MKMapItem, _ words: String) -> Weather.Town {
        let parts = (i.addressRepresentations?.cityWithContext(.automatic) ?? "").split(separator: ",", maxSplits: 1).map { PlaceText.flat($0.trimmingCharacters(in: .whitespaces)) }
        let name = [parts.first ?? "", i.addressRepresentations?.cityName ?? "", i.name ?? "", words].map { PlaceText.flat($0) }.first { !$0.isEmpty } ?? ""
        return Weather.Town(spot: Spot(lat: i.location.coordinate.latitude, lon: i.location.coordinate.longitude), name: name, region: parts.count > 1 ? parts[1] : "", zone: i.timeZone)
    }
    private static func line(_ i: MKMapItem) -> String { PlaceText.flat(i.addressRepresentations?.fullAddress(includingRegion: true, singleLine: true) ?? i.address?.fullAddress ?? "") }
}

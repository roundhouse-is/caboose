import Foundation
import MapKit
import Network

/// Where the places of a trip are and what the weather will be, kept in files of the caches and so in no backup. The forecast of a place is asked
/// for only by `ask`, which the open packing list calls: the terms of MET Norway allow no request in the background.
nonisolated enum PackSky {
    /// Where a place is, or that the lookup of iOS did not know it at `at`. `code` and `land`: its country.
    struct Where: Codable, Equatable, Sendable { var at: Int, lat: Double? = nil, lon: Double? = nil, code = "", land = "", zone = "" }
    /// What MET said for a place `at` that time, good `until`.
    struct Kept: Codable, Sendable { var at: Int, until: Int, days: [String: Packing.Air] }
    /// `same`: which two lines of what to bring mean the same, by `BringLines.key`.
    struct Known: Codable, Sendable { var places: [String: Where] = [:], same: [String: Bool] = [:] }
    /// A town of the trip and the address of the stay there, which finds the right one of two towns with one name.
    struct Town: Hashable, Sendable { let name: String, address: String }
    struct Found: Sendable { let spot: Spot; var zone = "", code = "" }

    /// What asks the phone and the service. A test or a debug build puts its own here.
    struct Asks: Sendable {
        /// Empty when nothing has this name, nil when iOS could not look.
        var lookup: @Sendable (String) async -> [Found]? = { words in await first(within: .seconds(5)) { await PackSky.lookup(words) } ?? nil }
        var land: @Sendable (String) -> String = { Locale(identifier: "en_GB").localizedString(forRegionCode: $0) ?? "" }
        var online: @Sendable () async -> Bool = { for await p in NWPathMonitor() { return p.status == .satisfied }; return false }
        var sky: @Sendable (Spot, String) async throws -> Met.Answer = { s, base in try await Met.shared.answer(lat: s.lat, lon: s.lon, base: base) }
        var folder = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appending(path: "packing")
    }
    @MainActor static var asks = Asks()

    private static let again = 3_600_000, most = 80
    private static func lookup(_ words: String) async -> [Found]? {
        do {
            return (try await MKGeocodingRequest(addressString: words)?.mapItems ?? []).map { i in
                Found(spot: Spot(lat: i.location.coordinate.latitude, lon: i.location.coordinate.longitude), zone: i.timeZone?.identifier ?? "", code: i.addressRepresentations?.region?.identifier ?? "")
            }
        } catch let e as MKError where e.code == .placemarkNotFound { return [] } catch { return nil }
    }

    private static func read<T: Decodable>(_ u: URL) -> T? { (try? Data(contentsOf: u)).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
    private static func write(_ u: URL, _ x: some Encodable) {
        try? FileManager.default.createDirectory(at: u.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? JSONEncoder().encode(x).write(to: u, options: .atomic)
    }
    private static func known(_ a: Asks) -> URL { a.folder.appending(path: "places.json") }
    private static func sky(_ a: Asks, _ s: Spot) -> URL { a.folder.appending(path: Weather.query(lat: s.lat, lon: s.lon) + ".json") }
    private static func spot(_ w: Where) -> Spot? { w.lat.flatMap { lat in w.lon.map { Spot(lat: lat, lon: $0) } } }

    static func kept(_ a: Asks) -> Known { read(known(a)) ?? Known() }
    static func place(_ k: Known, _ t: Town) -> Where? { k.places[t.address].flatMap { $0.lat == nil ? nil : $0 } ?? k.places[t.name] }
    static func of(_ a: Asks, _ w: Where) -> Kept? { spot(w).flatMap { read(sky(a, $0)) } }

    /// The files are written on the main actor, one change after the other.
    @MainActor static func same(_ a: Asks, _ answers: [String: Bool]) {
        var k = kept(a)
        k.same.merge(answers) { $1 }
        while k.same.count > most, let gone = k.same.keys.first(where: { answers[$0] == nil }) { k.same[gone] = nil }
        write(known(a), k)
    }
    /// Looks up the `towns` that are not known yet. True when something new is known.
    @MainActor static func places(_ a: Asks, _ towns: [Town], _ now: Date) async -> Bool {
        let k = kept(a), ms = now.milliseconds
        var got: [String: Where] = [:]
        func at(_ words: String) -> Where? { got[words] ?? k.places[words] }
        for t in towns {
            for words in [t.address, t.name] where !words.isBlank {
                if !(at(words).map { $0.lat != nil || (0...again).contains(ms - $0.at) } ?? false) {
                    guard let l = await a.lookup(words) else { continue }
                    got[words] = l.first.map { Where(at: ms, lat: $0.spot.lat, lon: $0.spot.lon, code: $0.code, land: $0.code.isEmpty ? "" : a.land($0.code), zone: $0.zone) } ?? Where(at: ms)
                }
                if at(words)?.lat != nil { break }
            }
        }
        if got.isEmpty { return false }
        var new = kept(a)
        new.places.merge(got) { $1 }
        while new.places.count > most, let old = new.places.min(by: { $0.value.at < $1.value.at })?.key { new.places[old] = nil }
        write(known(a), new)
        return true
    }

    /// Asks MET for each of `places` whose forecast is too old, once for each point. Gives how it went.
    @MainActor static func ask(_ a: Asks, _ places: [Where], base: String, _ now: Date) async -> Packing.Net {
        var net = Packing.Net.fine, done = Set<URL>()
        for w in places {
            guard let s = spot(w), done.insert(sky(a, s)).inserted else { continue }
            let old = of(a, w)
            if let old, now.milliseconds < old.until { continue }
            if !(await a.online()) { net = .offline; continue }
            do {
                let answer = try await a.sky(s, base), zone = TimeZone(identifier: w.zone) ?? Weather.zone(s.lon, now: now)
                let new = try WeatherCard.whole(answer.body, now: now, zone: zone).reduce(into: [String: Packing.Air]()) { l, d in
                    l[d.key.iso] = .init(high: d.value.high, low: d.value.low, chance: d.value.rain.chance, mm: d.value.rain.mm, snow: d.value.sky.map { $0.contains("snow") } ?? false)
                }
                write(sky(a, s), Kept(at: answer.at.milliseconds, until: answer.until.milliseconds, days: merged(old?.days ?? [:], new, Day(now, zone))))
            } catch {
                if Task.isCancelled { return net }
                net = await a.online() ? .failed : .offline
            }
        }
        return net
    }

    /// What is known of the days after an answer: a day that is over keeps what was said of it, so that the count of a trip that has begun stays,
    /// and of today the hours that are over count too.
    static func merged(_ old: [String: Packing.Air], _ new: [String: Packing.Air], _ today: Day) -> [String: Packing.Air] {
        let t = today.iso
        var all = new
        for (d, x) in old.filter({ $0.key < t }).sorted(by: { $0.key < $1.key }).suffix(30) { all[d] = x }
        guard let a = old[t] else { return all }
        all[t] = new[t].map { b in .init(high: max(a.high, b.high), low: min(a.low, b.low), chance: [a.chance, b.chance].compactMap(\.self).max(), mm: max(a.mm, b.mm), snow: a.snow || b.snow) } ?? a
        return all
    }
}

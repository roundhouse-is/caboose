import Foundation

/// The weather in one step: the place by the phone's own geocoder, or the rough position read here, then MET Norway. The model gets
/// words and the step keeps the numbers for the card. Its text is fixed, so the tool block keeps its bytes.
enum WeatherTool {
    nonisolated static let name = "weather"
    nonisolated static let noPosition = "A scheduled run has no position. Call weather again with place: the town or area."
    nonisolated static let named = "Position not read: the message names the place. Call weather again with place: that town or area."
    /// Asked of the background model when the app calls the weather by itself, so that a named town is never taken for the position.
    nonisolated static let placeAsk = "These are a user's messages, oldest first. The last one asks about the weather. If it names the town, area or country it is about, reply with that place only, as written, with its country when the messages give it. If it is about where the user is, or names no place, reply with: here"
    /// The place in that reply, empty for here.
    nonisolated static func placeSaid(_ s: String?) -> String {
        let t = (s ?? "").trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: "\"'.`"))).split(separator: "\n").first.map(String.init) ?? ""
        return t.lowercased() == "here" || t.count > 80 ? "" : t
    }

    static let tool = Tool(name: name, label: "Weather", icon: "cloud.sun",
        description: "The weather forecast from MET Norway: now, the next hours and the coming days, for a place or, without one, where the user is. The person sees the numbers on a card, so answer in one or two sentences.",
        usual: .auto, parameters: [("place", "The town or area as the person said it, with the country when it helps. Leave out for where the user is", false)],
        ask: { a in a.text("place").isEmpty ? "The weather where you are" : "The weather for \(a.text("place"))" }) { a, c in try await run(a.text("place").trimmingCharacters(in: .whitespacesAndNewlines), c) }

    nonisolated static let failed = "No weather source answered: MET Norway did not, and no web search was at hand. Say that the forecast cannot be had now."

    /// What one call asks of a source. `spot` is nil when the phone could not find the place: only a source that goes by its name can answer.
    struct Ask { let words: String, spot: Spot?, place: String, region: String, near: Bool, zone: TimeZone, units: WeatherCard.Units, now: Date }
    /// What a source gives: the words for the model, and the numbers for a card where they could be read reliably.
    struct Found { let text: String, card: WeatherCard? }
    struct NoAnswer: Error {}

    /// One source of the weather. The tool asks them in order and the first answer is the result, so the model makes one call and gets one
    /// result. A source that cannot answer throws, and the next one is asked.
    struct Source {
        let name: String
        let get: (Ask) async throws -> Found

        /// MET Norway, the first source: numbers, so a card.
        static func met(_ m: Met, base: String) -> Source {
            Source(name: "MET Norway") { a in
                guard let s = a.spot else { throw NoAnswer() }
                let card = try WeatherCard.make(try await m.forecast(lat: s.lat, lon: s.lon, base: base), place: a.place, region: a.region, near: a.near, zone: a.zone, now: a.now, units: a.units)
                return Found(text: card.text, card: card)
            }
        }
        /// The chat's own web search and one page read, done by the tool itself. A forecast page is drawn for browsers, so its numbers cannot
        /// be read reliably: the result is text with its source, and no card.
        static func web(search: @escaping (String) async throws -> String, read: @escaping (String) async throws -> String) -> Source {
            Source(name: "the web") { a in
                let name = a.place.isEmpty ? a.words : a.place
                guard !name.isEmpty else { throw NoAnswer() }
                let place = name + (a.region.isEmpty ? "" : ", \(a.region)")
                let hits = try await search("weather forecast \(place)")
                guard let r = hits.range(of: #"https?://[^\s<>"')\]]+"#, options: .regularExpression) else { throw NoAnswer() }
                let url = String(hits[r]), raw = (try? await read(url)) ?? ""
                let page = raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("Error:") ? "" : raw
                return Found(text: "Weather for \(place) from a web search, because MET Norway did not answer. No card is shown, so give the main numbers in the answer and name the site.\n\n"
                    + "Search results:\n" + String(hits.prefix(2_000)) + (page.isBlank ? "" : "\n\nThe first page, \(url):\n" + String(page.prefix(4_000))), card: nil)
            }
        }
    }

    static func run(_ place: String, _ c: ToolContext) async throws -> String {
        if let own = c.weatherSources { return try await answer(place, c, own) }
        var sources = [Source.met(c.met, base: c.weatherBase.isEmpty ? Met.base : c.weatherBase)]
        // Only offer what the chat has: the web needs a search that it may use.
        if c.webSearch { sources.append(.web(search: { try await c.search($0) }, read: { try await c.weatherPage($0) })) }
        return try await answer(place, c, sources)
    }

    static func answer(_ place: String, _ c: ToolContext, _ sources: [Source]) async throws -> String {
        let units = c.weatherUnits(), now = c.weatherNow()
        let ask: Ask
        if !place.isEmpty {
            c.progress("Weather for \(PlaceText.flat(place, 60))")
            if let t = await c.position.town(place)?.first {
                ask = Ask(words: place, spot: t.spot, place: t.name, region: t.region, near: false, zone: t.zone ?? Weather.zone(t.spot.lon, now: now), units: units, now: now)
            } else {
                ask = Ask(words: place, spot: nil, place: PlaceText.flat(place, 60), region: "", near: false, zone: .current, units: units, now: now)
            }
        } else {
            if c.scheduled { throw ToolFault(noPosition) }
            // As for location_read: a message that names its place needs no question from iOS.
            // A message that names its town is about that town, also when the position may be read.
            if await c.elsewhere() { throw ToolFault(named) }
            try c.position.ready(voice: c.voice)
            let got = try await c.position.rough()
            let found = await c.position.townAt(got.at.spot)
            // The person is there, so the phone's own clock is the place's.
            ask = Ask(words: "", spot: got.at.spot, place: found?.name ?? "", region: found?.region ?? "", near: true, zone: .current, units: units, now: now)
        }
        for s in sources {
            c.progress("Asking \(s.name)")
            guard let found = try? await s.get(ask) else { continue }
            if let card = found.card { c.onWeather(card) }
            return found.text
        }
        throw ToolFault(ask.spot == nil && !place.isEmpty ? "The address lookup of this phone does not know \"\(PlaceText.flat(place, 80))\", and no other source answered. Ask the user for the town and its country." : failed)
    }

    /// The card of a turn: the newest weather that came through.
    nonisolated static func card(_ steps: [Step]) -> WeatherCard? { steps.last { $0.tool == name && $0.state == .done && $0.weather != nil }?.weather }
    /// The weather was the only step, so the card names the source and the step line is left out.
    nonisolated static func alone(_ steps: [Step]) -> Bool { steps.count == 1 && card(steps) != nil }
    /// What the step says it did.
    nonisolated static func title(_ s: Step) -> String? {
        guard s.tool == name else { return nil }
        if let w = s.weather { return w.place.isEmpty ? "Weather where you are" : "Weather for \(w.place)" }
        let place = Arguments(s.arguments)?.text("place") ?? ""
        return place.isEmpty ? "Weather where you are" : "Weather for \(PlaceText.flat(place, 60))"
    }
}

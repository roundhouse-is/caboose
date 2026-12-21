import Foundation

/// The weather in one step: the place by the phone's own geocoder, or the rough position read here, then MET Norway. The model gets
/// words and the step keeps the numbers for the card. Its text is fixed, so the tool block keeps its bytes.
enum WeatherTool {
    nonisolated static let name = "weather"
    nonisolated static let unanswered = "MET Norway did not answer. Look the weather up on the web instead."
    nonisolated static let noPosition = "A scheduled run has no position. Call weather again with place: the town or area."
    nonisolated static let named = "Weather not read: the message names the place that it is about. Call weather again with that place."

    static let tool = Tool(name: name, label: "Weather", icon: "cloud.sun",
        description: "The weather forecast from MET Norway: now, the next hours and the coming days, for a place or, without one, where the user is. The person sees the numbers on a card, so answer in one or two sentences.",
        usual: .auto, parameters: [("place", "The town or area as the person said it, with the country when it helps. Leave out for where the user is", false)],
        ask: { a in a.text("place").isEmpty ? "The weather where you are" : "The weather for \(a.text("place"))" }) { a, c in try await run(a.text("place").trimmingCharacters(in: .whitespacesAndNewlines), c) }

    static func run(_ place: String, _ c: ToolContext) async throws -> String {
        let units = c.weatherUnits(), now = c.weatherNow()
        var town: Weather.Town, near = false
        if !place.isEmpty {
            c.progress("Weather for \(PlaceText.flat(place, 60))")
            guard let all = await c.position.town(place) else { throw ToolFault("This phone could not look up \"\(PlaceText.flat(place, 80))\". It may be offline. Look the weather up on the web instead.") }
            guard let first = all.first else { throw ToolFault("The address lookup of this phone does not know \"\(PlaceText.flat(place, 80))\". Try the town with its country.") }
            town = first
        } else {
            if c.scheduled { throw ToolFault(noPosition) }
            // As for location_read: a message that names its place needs no question from iOS.
            if !c.position.allowed(), await c.elsewhere() { return named }
            let got = try await c.position.rough()
            near = true
            let found = await c.position.townAt(got.at.spot)
            // The person is there, so the phone's own clock is the place's.
            town = Weather.Town(spot: got.at.spot, name: found?.name ?? "", region: found?.region ?? "", zone: .current)
            if !town.name.isEmpty { c.progress("Weather for \(town.name)") }
        }
        let card: WeatherCard
        do {
            let data = try await c.met.forecast(lat: town.spot.lat, lon: town.spot.lon, base: c.weatherBase.isEmpty ? Met.base : c.weatherBase)
            card = try WeatherCard.make(data, place: town.name, region: town.region, near: near, zone: town.zone ?? Weather.zone(town.spot.lon, now: now), now: now, units: units)
        } catch { throw ToolFault(unanswered) }
        c.onWeather(card)
        return card.text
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

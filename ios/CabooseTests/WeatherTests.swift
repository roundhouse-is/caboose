import Foundation
import Testing
@testable import Caboose

private final class Here {}

/// The weather tool and its card, with the cases of `weather.json`, which the Android app runs too.
struct WeatherTests {
    private func fixture(_ file: String) throws -> Data {
        let name = (file as NSString).lastPathComponent.replacingOccurrences(of: ".json", with: "")
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json"))
        return try Data(contentsOf: at)
    }
    private func date(_ iso: String) throws -> Date { try #require(ISO8601DateFormatter().date(from: iso)) }
    private func card(_ c: JSON) throws -> WeatherCard {
        try WeatherCard.make(try fixture(c["file"]?.text ?? ""), place: c["place"]?.text ?? "", region: c["region"]?.text ?? "", near: c["near"]?.flag ?? false,
                             zone: try #require(TimeZone(identifier: c["zone"]?.text ?? "")), now: try date(c["now"]?.text ?? ""), units: try #require(WeatherCard.Units(rawValue: c["units"]?.text ?? "")))
    }

    @Test func theSkyIsInWordsFromOneTable() throws {
        for s in try #require(vectors("weather")["symbols"]?.items) {
            #expect(Weather.sky(s["code"]?.text ?? "") == s["words"]?.text, "\(s.encoded)")
        }
    }
    @Test func theRainOfADayStandsInItsHours() throws {
        for c in try #require(vectors("weather")["wet"]?.items) {
            let data = "{\"properties\":{\"timeseries\":\(try #require(c["data"]).encoded)}}", day = try #require(Day(c["day"]?.text ?? "")), zone = try #require(TimeZone(identifier: c["zone"]?.text ?? ""))
            #expect(WeatherCard.wet(Data(data.utf8), day, zone) == Set((c["hours"]?.items ?? []).compactMap(\.count)), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func aPositionLeavesWithTwoDecimals() throws {
        for r in try #require(vectors("weather")["rounding"]?.items) {
            #expect(Weather.query(lat: r["lat"]?.double ?? 0, lon: r["lon"]?.double ?? 0) == r["query"]?.text, "\(r.encoded)")
        }
    }
    @Test func degreesAreRoundedHalfUp() throws {
        for n in try #require(vectors("weather")["numbers"]?.items) {
            let c = n["c"]?.double ?? 0
            #expect(Weather.degrees(c, .metric) == n["metric"]?.count && Weather.degrees(c, .uk) == n["metric"]?.count && Weather.degrees(c, .us) == n["us"]?.count, "\(n.encoded)")
        }
    }
    @Test func theTemperatureSettingWinsOverTheRegion() {
        #expect(Weather.units(system: .metric, fahrenheit: true) == .us && Weather.units(system: .us, fahrenheit: false) == .uk)
        #expect(Weather.units(system: .metric, fahrenheit: false) == .metric && Weather.units(system: .uk, fahrenheit: false) == .uk && Weather.units(system: .us, fahrenheit: true) == .us)
    }
    @Test func aTwelveHourPhoneSeesAMAndPM() throws {
        let c = try #require(vectors("weather")["cases"]?.items?.first), w = try card(c), s = w.shown(seen: w.at, twelve: true)
        #expect(s.asOf == "As of 10:02 AM" && s.source == "MET Norway, 10:02 AM" && s.hours.first?.time == "11 AM")
        #expect(WeatherTool.placeSaid("here") == "" && WeatherTool.placeSaid(" Ostrelde, Nordmark.\n") == "Ostrelde, Nordmark")
    }
    @Test func aForecastBecomesTheSameWordsCardAndSentenceAsOnAndroid() throws {
        for c in try #require(vectors("weather")["cases"]?.items) {
            let w = try card(c), seen = try date(c["seen"]?.text ?? c["now"]?.text ?? "")
            #expect(w.text == c["text"]?.text, "\(c["name"]?.text ?? "")")
            let want = try #require(c["card"]), got = w.shown(seen: seen)
            #expect(got.head == want["head"]?.text && got.asOf == want["asOf"]?.text && got.temp == want["temp"]?.text && got.sky == want["sky"]?.text && got.feels == want["feels"]?.text, "\(c["name"]?.text ?? "")")
            #expect(got.today == want["today"]?.text && got.rainLabel == want["rainLabel"]?.text && got.rain == want["rain"]?.text && got.wind == want["wind"]?.text, "\(c["name"]?.text ?? "")")
            #expect(got.hoursLabel == want["hoursLabel"]?.text && got.more == want["more"]?.text && got.credit == want["credit"]?.text, "\(c["name"]?.text ?? "")")
            #expect(got.hours.map { [$0.time, $0.temp, $0.rain] } == (want["hours"]?.items ?? []).map { h in ["time", "temp", "rain"].map { h[$0]?.text ?? "" } })
            #expect(got.days.map { [$0.day, $0.sky, $0.temps, $0.more] } == (want["days"]?.items ?? []).map { d in ["day", "sky", "temps", "more"].map { d[$0]?.text ?? "" } })
            #expect(w.spoken(seen: seen) == c["spoken"]?.text, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func theCardIsKeptWithItsStep() throws {
        let c = try #require(vectors("weather")["cases"]?.items?.first), w = try card(c)
        var s = Step(id: "w", tool: WeatherTool.name, arguments: #"{"place":"Ostrelde"}"#, state: .done, result: w.text)
        s.weather = w
        let back = try JSONDecoder().decode(Step.self, from: try JSONEncoder().encode(Kept.saved(s)))
        #expect(back.weather == w && back.result == w.text)
    }

    // MARK: MET Norway

    private func met(_ s: StandIn, modified: String = "Mon, 21 Dec 2026 09:00:00 GMT", expires: String = "Mon, 21 Dec 2026 09:30:00 GMT") throws {
        let body = try fixture("weather/met-ostrelde.json")
        s.on("/weatherapi/locationforecast/2.0/complete") { r in
            if r.headers["if-modified-since"] == modified { return StandIn.Reply(code: 304, type: "application/json", headers: ["Expires": "Mon, 21 Dec 2026 10:00:00 GMT"], pieces: []) }
            return StandIn.Reply(code: 200, type: "application/json", headers: ["Expires": expires, "Last-Modified": modified], pieces: [body])
        }
    }
    private func asked(_ s: StandIn) -> [StandIn.Request] { s.requests.filter { $0.path.hasPrefix("/weatherapi/") } }

    @Test func metIsAskedOnceUntilItsAnswerExpiresThenOnlyIfChanged() async throws {
        let s = try StandIn(); try met(s)
        var now = try date("2026-12-21T09:02:00Z")
        let m = Met(now: { now })
        let first = try await m.forecast(lat: 60.11371, lon: 11.4688, base: s.url)
        let r = try #require(asked(s).first)
        #expect(r.path == "/weatherapi/locationforecast/2.0/complete?lat=60.11&lon=11.47")
        #expect(r.headers["user-agent"]?.hasPrefix("Caboose/") == true && r.headers["user-agent"]?.hasSuffix("(iPhone app; https://caboose.roundhouse.is/)") == true)
        #expect(r.headers["if-modified-since"] == nil)
        // The same rounded place, before Expires: no request.
        _ = try await m.forecast(lat: 60.1149, lon: 11.4701, base: s.url)
        #expect(asked(s).count == 1)
        now = try date("2026-12-21T09:31:00Z")
        let again = try await m.forecast(lat: 60.11, lon: 11.47, base: s.url)
        #expect(asked(s).count == 2 && asked(s)[1].headers["if-modified-since"] == "Mon, 21 Dec 2026 09:00:00 GMT" && again == first, "a 304 keeps what was there")
        // The 304 gave a new Expires.
        now = try date("2026-12-21T09:45:00Z")
        _ = try await m.forecast(lat: 60.11, lon: 11.47, base: s.url)
        #expect(asked(s).count == 2)
        // Another place is asked on its own.
        _ = try await m.forecast(lat: 59.91, lon: 10.75, base: s.url)
        #expect(asked(s).count == 3 && asked(s)[2].path.hasSuffix("lat=59.91&lon=10.75"))
    }
    @Test func aRefusalIsAFault() async throws {
        let s = try StandIn()
        s.on("/weatherapi/locationforecast/2.0/complete") { _ in .json(429, "{}") }
        await #expect(throws: (any Error).self) { try await Met(now: { .now }).forecast(lat: 1, lon: 2, base: s.url) }
    }

    // MARK: The tool

    private func context(_ s: StandIn, now: Date, scheduled: Bool = false, found: [Weather.Town]? = nil, web: Bool = false) -> (ToolContext, () -> WeatherCard?) {
        var got: WeatherCard?
        var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { q in "1. Ostrelde forecast https://weather.example/ostrelde (\(q))" })
        c.webSearch = web; c.weatherPage = { "Light rain until 14:00 at \($0)." }
        c.weatherBase = s.url; c.weatherNow = { now }; c.scheduled = scheduled; c.met = Met(now: { now })
        c.position.town = { _ in found ?? [Weather.Town(spot: Spot(lat: 60.11, lon: 11.47), name: "Ostrelde", region: "Nordmark", zone: TimeZone(identifier: "Europe/Oslo"))] }
        c.weatherUnits = { .metric }
        c.onWeather = { got = $0 }
        return (c, { got })
    }
    @MainActor @Test func theToolGivesTheModelWordsAndTheStepItsCard() async throws {
        let s = try StandIn(); try met(s)
        let v = try #require(vectors("weather")["cases"]?.items?.first)
        let (c, got) = context(s, now: try date("2026-12-21T09:02:00Z"))
        let said = try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Ostrelde"}"#)), c)
        #expect(said == v["text"]?.text)
        #expect(got()?.place == "Ostrelde" && got()?.days.count == 6)
    }
    @MainActor @Test func whenMetFailsTheWebAnswersWithoutACard() async throws {
        let s = try StandIn()
        s.on("/weatherapi/locationforecast/2.0/complete") { _ in .json(500, "{}") }
        let (c, got) = context(s, now: try date("2026-12-21T09:02:00Z"), web: true)
        let said = try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Ostrelde"}"#)), c)
        #expect(said == "Weather for Ostrelde, Nordmark from a web search, because MET Norway did not answer. No card is shown, so give the main numbers in the answer and name the site.\n\nSearch results:\n1. Ostrelde forecast https://weather.example/ostrelde (weather forecast Ostrelde, Nordmark)\n\nThe first page, https://weather.example/ostrelde:\nLight rain until 14:00 at https://weather.example/ostrelde.")
        #expect(got() == nil && asked(s).count == 1)
    }
    @MainActor @Test func aFailedPageReadIsNotTakenAsPageText() async throws {
        let s = try StandIn()
        s.on("/weatherapi/locationforecast/2.0/complete") { _ in .json(500, "{}") }
        var (c, _) = context(s, now: try date("2026-12-21T09:02:00Z"), web: true)
        c.weatherPage = { url in "Error: Could not read the page at \(url): It needs a sign-in. Search results are not this page and must not be presented as it." }
        let said = try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Ostrelde"}"#)), c)
        #expect(!said.contains("The first page") && !said.contains("Could not read the page at"))
    }

    @MainActor @Test func withNoSourceTheStepSaysSo() async throws {
        let s = try StandIn()
        s.on("/weatherapi/locationforecast/2.0/complete") { _ in .json(500, "{}") }
        let (c, got) = context(s, now: try date("2026-12-21T09:02:00Z"))
        await #expect { try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Ostrelde"}"#)), c) } throws: { ($0 as? ToolFault)?.errorDescription == WeatherTool.failed }
        #expect(got() == nil)
    }
    @MainActor @Test func anUnknownPlaceIsSearchedByItsWords() async throws {
        let s = try StandIn()
        let (c, _) = context(s, now: .now, found: [], web: true)
        let said = try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Vellmoor Gap"}"#)), c)
        #expect(said.hasPrefix("Weather for Vellmoor Gap from a web search") && asked(s).isEmpty)
    }
    @MainActor @Test func aScheduledRunNamesItsPlace() async throws {
        let s = try StandIn()
        let (c, _) = context(s, now: .now, scheduled: true)
        await #expect { try await WeatherTool.tool.run(try #require(Arguments("{}")), c) } throws: { ($0 as? ToolFault)?.errorDescription == WeatherTool.noPosition }
        #expect(asked(s).isEmpty)
    }
    @MainActor @Test func aMessageThatNamesItsTownIsNotTakenForThePosition() async throws {
        let s = try StandIn()
        var (c, _) = context(s, now: .now)
        c.position.allowed = { true }; c.elsewhere = { true }
        c.position.rough = { Issue.record("the position was read"); throw ToolFault("no") }
        await #expect { try await WeatherTool.tool.run(try #require(Arguments("{}")), c) } throws: { ($0 as? ToolFault)?.errorDescription == WeatherTool.named }
    }
    @MainActor @Test func anUnknownPlaceSaysSo() async throws {
        let s = try StandIn()
        let (c, _) = context(s, now: .now, found: [])
        await #expect { try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Nowhere at all"}"#)), c) } throws: { ($0 as? ToolFault)?.errorDescription == #"The address lookup of this phone does not know "Nowhere at all", and no other source answered. Ask the user for the town and its country."# }
        #expect(asked(s).isEmpty)
    }
    @Test func theToolFollowsContactsAndIsKeptAsTheOthers() {
        // Newer tools come after it, so its place is checked against the one before it, not the end.
        let names = Tools.all.map(\.name)
        #expect(names.firstIndex(of: WeatherTool.name) == names.firstIndex(of: ContactsRead.name).map { $0 + 1 })
        #expect(Kept.whole.contains(WeatherTool.name) && RunTools.may(WeatherTool.tool))
        #expect(WeatherTool.tool.description == "The weather forecast from MET Norway: now, the next hours and the coming days, for a place or, without one, where the user is. The person sees the numbers on a card, so answer in one or two sentences.")
    }
    @Test func aYesToTheWeatherCallsTheWeatherAndNotASearch() {
        let said = Scored.of(.obj(("weather", .obj(("noul", .of(0.9)))), ("search", .obj(("noul", .of(0.9))))))
        #expect(Need.of("What is the weather today?", Need.allCases, said) == .weather)
        #expect(!Need.search.question.words.contains("weather?"))
        #expect(Need.weather.question.words == "Does the person ask about the weather: a forecast, the temperature, rain, snow or wind, now or on coming days? What a photo or a picture shows does not count.")
    }
    @Test func theCardIsOneSentenceAndOnlyTheWeatherHidesTheStepLine() throws {
        let c = try #require(vectors("weather")["cases"]?.items?.first), w = try card(c)
        var s = Step(id: "w", tool: WeatherTool.name, arguments: "{}", state: .done)
        s.weather = w
        #expect(WeatherTool.alone([s]))
        #expect(!WeatherTool.alone([s, Step(id: "x", tool: "web_search", arguments: "{}", state: .done)]))
        #expect(WeatherTool.card([s, Step(id: "x", tool: "web_search", arguments: "{}", state: .done)]) == w)
        #expect(WeatherTool.card([Step(id: "y", tool: WeatherTool.name, arguments: "{}", state: .failed)]) == nil)
    }
}

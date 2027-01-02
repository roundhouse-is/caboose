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
    private func card(_ c: JSON, focus: String? = nil) throws -> WeatherCard {
        try WeatherCard.make(try fixture(c["file"]?.text ?? ""), place: c["place"]?.text ?? "", region: c["region"]?.text ?? "", near: c["near"]?.flag ?? false,
                             zone: try #require(TimeZone(identifier: c["zone"]?.text ?? "")), now: try date(c["now"]?.text ?? ""), units: try #require(WeatherCard.Units(rawValue: c["units"]?.text ?? "")), focus: focus)
    }
    private func expectCard(_ w: WeatherCard, _ c: JSON) throws {
        let seen = try date(c["seen"]?.text ?? c["now"]?.text ?? ""), twelve = c["twelve"]?.flag ?? false, name = c["name"]?.text ?? ""
        if let text = c["text"]?.text { #expect(w.text == text, "\(name)") }
        let want = try #require(c["card"]), got = w.shown(seen: seen, twelve: twelve)
        #expect(got.dayLabel == (want["dayLabel"]?.text ?? "Today"), "\(name)")
        #expect(got.head == want["head"]?.text && got.asOf == want["asOf"]?.text && got.temp == want["temp"]?.text && got.sky == want["sky"]?.text && got.feels == want["feels"]?.text, "\(name)")
        #expect(got.today == want["today"]?.text && got.rainLabel == want["rainLabel"]?.text && got.rain == want["rain"]?.text && got.wind == want["wind"]?.text, "\(name)")
        #expect(got.hoursLabel == want["hoursLabel"]?.text && got.more == want["more"]?.text && got.credit == want["credit"]?.text, "\(name)")
        #expect(got.hours.map { [$0.time, $0.temp, $0.rain] } == (want["hours"]?.items ?? []).map { h in ["time", "temp", "rain"].map { h[$0]?.text ?? "" } }, "\(name)")
        #expect(got.days.map { [$0.day, $0.sky, $0.temps, $0.more] } == (want["days"]?.items ?? []).map { d in ["day", "sky", "temps", "more"].map { d[$0]?.text ?? "" } }, "\(name)")
        #expect(w.spoken(seen: seen, twelve: twelve) == c["spoken"]?.text, "\(name)")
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
            try expectCard(try card(c), c)
        }
    }
    @Test func aFocusedForecastMatchesAndroid() throws {
        let cases = try #require(vectors("weather")["focusCases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            try expectCard(try card(c, focus: c["focus"]?.text), c)
        }
    }
    @Test func aDayArgumentMatchesAndroid() throws {
        let cases = try #require(vectors("weather")["dayArgs"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let got = Weather.focusDay(c["said"]?.text, now: try date(c["now"]?.text ?? ""), zone: try #require(TimeZone(identifier: c["zone"]?.text ?? "")))
            #expect(got == c["day"]?.text, "\(c["said"]?.text ?? c.encoded)")
        }
    }
    @Test func theDayArgumentResolvesInThePlacesZone() throws {
        let oslo = try #require(TimeZone(identifier: "Europe/Oslo")), chicago = try #require(TimeZone(identifier: "America/Chicago"))
        let mon = try date("2026-12-21T09:02:00Z")
        for raw: String? in [nil, "", "   ", "today", " Today ", "mon", "MONDAY", "2026-12-21", "2026-12-20", "2026-12-28", "2026-02-30", "2026-13-01", "2026-12-2", "2026-12-22T10:00", "next friday", "tues", "fri.", "bogus"] {
            #expect(Weather.focusDay(raw, now: mon, zone: oslo) == nil, "\(raw ?? "nil")")
        }
        #expect(Weather.focusDay("tomorrow", now: mon, zone: oslo) == "2026-12-22")
        #expect(Weather.focusDay(" Tomorrow\n", now: mon, zone: oslo) == "2026-12-22")
        #expect(Weather.focusDay("tue", now: mon, zone: oslo) == "2026-12-22")
        #expect(Weather.focusDay("Tuesday", now: mon, zone: oslo) == "2026-12-22")
        #expect(Weather.focusDay("wed", now: mon, zone: oslo) == "2026-12-23")
        #expect(Weather.focusDay("Wednesday", now: mon, zone: oslo) == "2026-12-23")
        #expect(Weather.focusDay("thu", now: mon, zone: oslo) == "2026-12-24")
        #expect(Weather.focusDay("Thursday", now: mon, zone: oslo) == "2026-12-24")
        #expect(Weather.focusDay("fri", now: mon, zone: oslo) == "2026-12-25")
        #expect(Weather.focusDay("Friday", now: mon, zone: oslo) == "2026-12-25")
        #expect(Weather.focusDay("sat", now: mon, zone: oslo) == "2026-12-26")
        #expect(Weather.focusDay("Saturday", now: mon, zone: oslo) == "2026-12-26")
        #expect(Weather.focusDay("sun", now: mon, zone: oslo) == "2026-12-27")
        #expect(Weather.focusDay("Sunday", now: mon, zone: oslo) == "2026-12-27")
        #expect(Weather.focusDay("2026-12-22", now: mon, zone: oslo) == "2026-12-22")
        #expect(Weather.focusDay("2026-12-27", now: mon, zone: oslo) == "2026-12-27")
        let edge = try date("2026-12-22T05:30:00Z")
        #expect(Weather.focusDay("tomorrow", now: edge, zone: chicago) == "2026-12-22")
        #expect(Weather.focusDay("mon", now: edge, zone: chicago) == nil)
        #expect(Weather.focusDay("2026-12-22", now: edge, zone: chicago) == "2026-12-22")
        #expect(Weather.focusDay("2026-12-28", now: edge, zone: chicago) == nil)
        #expect(Weather.focusDay("tomorrow", now: edge, zone: oslo) == "2026-12-23")
        #expect(Weather.focusDay("tue", now: edge, zone: oslo) == nil)
        #expect(Weather.focusDay("mon", now: edge, zone: oslo) == "2026-12-28")
        #expect(Weather.focusDay("2026-12-22", now: edge, zone: oslo) == nil)
        #expect(Weather.focusDay("2026-12-28", now: edge, zone: oslo) == "2026-12-28")
    }
    @Test func aFocusCardShowsThatDayAndKeepsTheTextUnchanged() throws {
        let cases = try #require(vectors("weather")["cases"]?.items)
        let ostrelde = try card(cases[0])
        for bad in ["2026-12-21", "2026-12-20", "2026-12-28", "invalid"] {
            let w = try card(cases[0], focus: bad)
            #expect(w == ostrelde && w.focus == nil && w.focusHours == nil && w.shown(seen: w.at).dayLabel == "Today", "\(bad)")
        }
        var manualToday = ostrelde
        manualToday.focus = "2026-12-21"
        #expect(manualToday.focusDay == nil && manualToday.shown(seen: manualToday.at).dayLabel == "Today")

        let tomorrow = try card(cases[0], focus: "2026-12-22")
        #expect(ostrelde.lines(seen: ostrelde.at)[2] == "Today: High 6°, Low 1°")
        #expect(tomorrow.lines(seen: tomorrow.at)[2] == "Tomorrow: High 6°, Low -1°")
        #expect(tomorrow.text == ostrelde.text && tomorrow.focus == "2026-12-22" && tomorrow.focusHours?.count == 24)
        let ts = tomorrow.shown(seen: tomorrow.at)
        #expect(ts.dayLabel == "Tomorrow" && ts.temp == "6°" && ts.sky == "Cloudy" && ts.feels == "Low -1°")
        #expect(ts.today == "High 6° · Low -1°" && ts.rainLabel == "Rain" && ts.rain == "20% chance" && ts.wind == "14 km/h")
        #expect(ts.hoursLabel == "Tomorrow · rain chance" && ts.hours.count == 24 && ts.more == "Hours and 6 days")
        #expect(ts.hours.first == .init(time: "00:00", temp: "1°", rain: "3%") && ts.hours.last == .init(time: "23:00", temp: "0°", rain: "3%"))
        #expect(tomorrow.shown(seen: tomorrow.at, twelve: true).hours.first?.time == "12 AM")
        #expect(tomorrow.spoken(seen: tomorrow.at) == "Weather for Ostrelde, as of 10:02. Tomorrow, cloudy, high 6, low -1, 20 percent chance of rain. Wind 14 kilometres per hour.")

        var noSky = tomorrow
        noSky.days[0].sky = nil
        #expect(noSky.shown(seen: noSky.at).sky == "" && noSky.shown(seen: noSky.at).rainLabel == "Rain")
        #expect(noSky.spoken(seen: noSky.at) == "Weather for Ostrelde, as of 10:02. Tomorrow, high 6, low -1, 20 percent chance of rain. Wind 14 kilometres per hour.")

        let friday = try card(cases[0], focus: "2026-12-25")
        #expect(friday.lines(seen: friday.at)[2] == "Fri 25: High 1°, Low -4°")
        let fs = friday.shown(seen: friday.at)
        #expect(friday.text == ostrelde.text && friday.focusHours == [] && fs.hours.isEmpty)
        #expect(fs.dayLabel == "Fri 25" && fs.hoursLabel == "Fri 25 · rain" && fs.rainLabel == "Snow" && fs.wind == "8 km/h" && fs.more == "Hours and 6 days")
        #expect(friday.spoken(seen: friday.at) == "Weather for Ostrelde, as of 10:02. Fri 25, snow showers, high 1, low -4, 0 percent chance of snow. Wind 8 kilometres per hour.")

        let lakemont = try card(cases[1], focus: "2026-12-22")
        let ls = lakemont.shown(seen: lakemont.at)
        #expect(lakemont.focusHours?.count == 24 && ls.hoursLabel == "Tomorrow · rain" && ls.rain == "0.09 in" && ls.wind == "9 mph")
        #expect(ls.hours.first == .init(time: "00:00", temp: "53°", rain: "0.05 in"))
        #expect(lakemont.spoken(seen: lakemont.at) == "Weather for Lakemont, as of 23:30. Tomorrow, cloudy, high 63, low 47, 0.09 inches of rain. Wind 9 miles per hour.")

        let snow = try card(cases[2], focus: "2026-12-22"), seenNext = try date(cases[2]["seen"]?.text ?? "")
        #expect(snow.focusHours?.count == 22)
        #expect(snow.spoken(seen: seenNext) == "Weather where you are, as of Monday 21 December, 06:40. Tomorrow, heavy snow, high 1, low -2, 10 percent chance of snow. Wind 13 miles per hour.")
    }
    @Test func anOldStoredCardWithoutFocusDecodes() throws {
        let c = try #require(vectors("weather")["cases"]?.items?.first), w = try card(c)
        let raw = try JSONEncoder().encode(w)
        var obj = try #require(try JSONSerialization.jsonObject(with: raw) as? [String: Any])
        obj.removeValue(forKey: "focus")
        obj.removeValue(forKey: "focusHours")
        let back = try JSONDecoder().decode(WeatherCard.self, from: try JSONSerialization.data(withJSONObject: obj))
        #expect(back == w && back.focus == nil && back.focusHours == nil && back.shown(seen: back.at).dayLabel == "Today")
    }
    @Test func theCardIsKeptWithItsStep() throws {
        let c = try #require(vectors("weather")["cases"]?.items?.first), w = try card(c)
        var s = Step(id: "w", tool: WeatherTool.name, arguments: #"{"place":"Ostrelde"}"#, state: .done, result: w.text)
        s.weather = w
        let back = try JSONDecoder().decode(Step.self, from: try JSONEncoder().encode(Kept.saved(s)))
        #expect(back.weather == w && back.result == w.text)

        let focused = try card(c, focus: "2026-12-22")
        var fs = Step(id: "wf", tool: WeatherTool.name, arguments: #"{"place":"Ostrelde","day":"tomorrow"}"#, state: .done, result: focused.text)
        fs.weather = focused
        let fback = try JSONDecoder().decode(Step.self, from: try JSONEncoder().encode(Kept.saved(fs)))
        #expect(fback.weather == focused && fback.weather?.focus == "2026-12-22" && fback.weather?.focusHours?.count == 24)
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
    @MainActor @Test func theToolPassesDayThroughAfterResolvingTheZone() async throws {
        let s = try StandIn(); try met(s)
        let chicago = try #require(TimeZone(identifier: "America/Chicago"))
        let (c, got) = context(s, now: try date("2026-12-22T05:30:00Z"), found: [Weather.Town(spot: Spot(lat: 41.88, lon: -87.63), name: "Lakemont", region: "Illinois", zone: chicago)])
        var askedDay: String?, askedZone: String?
        let capture = WeatherTool.Source(name: "capture") { a in
            askedDay = a.day; askedZone = a.zone.identifier
            return WeatherTool.Found(text: "ok", card: nil)
        }
        _ = try await WeatherTool.answer("Lakemont", c, [capture], day: "tomorrow")
        #expect(askedZone == "America/Chicago" && askedDay == "2026-12-22")
        _ = try await WeatherTool.answer("Lakemont", c, [capture], day: "today")
        #expect(askedDay == nil)
        _ = try await WeatherTool.answer("Lakemont", c, [capture], day: "friday")
        #expect(askedDay == "2026-12-25")
        #expect(got() == nil)

        let v = try #require(vectors("weather")["cases"]?.items?.first)
        let (c2, got2) = context(s, now: try date("2026-12-21T09:02:00Z"))
        let said = try await WeatherTool.tool.run(try #require(Arguments(#"{"place":"Ostrelde","day":"friday"}"#)), c2)
        #expect(said == v["text"]?.text && got2()?.focus == "2026-12-25" && got2()?.focusHours == [])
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
        #expect(WeatherTool.tool.parameters.map(\.0) == ["place", "day"] && WeatherTool.tool.parameters[1].2 == false)
        #expect(WeatherTool.tool.parameters[1].1 == "The day the person asked about: today, tomorrow, a weekday such as Friday, or a date as YYYY-MM-DD. Leave out for today")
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

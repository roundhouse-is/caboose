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
        #expect(ostrelde.lines(seen: ostrelde.at)[3] == "Rain: 70% chance · 1.2 mm")
        #expect(tomorrow.lines(seen: tomorrow.at)[2] == "Tomorrow: High 6°, Low -1°")
        #expect(tomorrow.text == ostrelde.text && tomorrow.focus == "2026-12-22" && tomorrow.focusHours?.count == 24)
        let ts = tomorrow.shown(seen: tomorrow.at)
        #expect(ts.dayLabel == "Tomorrow" && ts.temp == "6°" && ts.sky == "Cloudy" && ts.feels == "Low -1°")
        #expect(ts.today == "High 6° · Low -1°" && ts.rainLabel == "Rain" && ts.rain == "20% chance · 0 mm" && ts.wind == "14 km/h")
        #expect(ts.hoursLabel == "Tomorrow · rain chance" && ts.hours.count == 24 && ts.more == "Hours and 6 days")
        #expect(ts.hours.first == .init(time: "00:00", temp: "1°", rain: "3%") && ts.hours.last == .init(time: "23:00", temp: "0°", rain: "3%"))
        #expect(tomorrow.shown(seen: tomorrow.at, twelve: true).hours.first?.time == "12 AM")
        #expect(tomorrow.spoken(seen: tomorrow.at) == "Weather for Ostrelde, as of 10:02. Tomorrow, cloudy, high 6, low -1, 20 percent chance, 0 millimetres of rain. Wind 14 kilometres per hour.")

        var noSky = tomorrow
        noSky.days[0].sky = nil
        #expect(noSky.shown(seen: noSky.at).sky == "" && noSky.shown(seen: noSky.at).rainLabel == "Rain")
        #expect(noSky.spoken(seen: noSky.at) == "Weather for Ostrelde, as of 10:02. Tomorrow, high 6, low -1, 20 percent chance, 0 millimetres of rain. Wind 14 kilometres per hour.")

        let friday = try card(cases[0], focus: "2026-12-25")
        #expect(friday.lines(seen: friday.at)[2] == "Fri 25: High 1°, Low -4°")
        let fs = friday.shown(seen: friday.at)
        #expect(friday.text == ostrelde.text && friday.focusHours == [] && fs.hours.isEmpty)
        #expect(fs.dayLabel == "Fri 25" && fs.hoursLabel == "Fri 25 · rain" && fs.rainLabel == "Snow" && fs.wind == "8 km/h" && fs.more == "Hours and 6 days")
        #expect(fs.rain == "0% chance · 4 mm")
        #expect(friday.spoken(seen: friday.at) == "Weather for Ostrelde, as of 10:02. Fri 25, snow showers, high 1, low -4, 0 percent chance, 4 millimetres of snow. Wind 8 kilometres per hour.")

        let lakemont = try card(cases[1], focus: "2026-12-22")
        let ls = lakemont.shown(seen: lakemont.at)
        #expect(lakemont.focusHours?.count == 24 && ls.hoursLabel == "Tomorrow · rain" && ls.rain == "0.09 in" && ls.wind == "9 mph")
        #expect(ls.hours.first == .init(time: "00:00", temp: "53°", rain: "0.05 in"))
        #expect(lakemont.spoken(seen: lakemont.at) == "Weather for Lakemont, as of 23:30. Tomorrow, cloudy, high 63, low 47, 0.09 inches of rain. Wind 9 miles per hour.")

        let snow = try card(cases[2], focus: "2026-12-22"), seenNext = try date(cases[2]["seen"]?.text ?? "")
        #expect(snow.focusHours?.count == 22)
        #expect(snow.spoken(seen: seenNext) == "Weather where you are, as of Monday 21 December, 06:40. Tomorrow, heavy snow, high 1, low -2, 10 percent chance, 0 millimetres of snow. Wind 13 miles per hour.")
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
    @Test func anOldV1CardWithoutStepsOrAmountDecodesAndGuardsZero() throws {
        let c = try #require(vectors("weather")["cases"]?.items?.first), w = try card(c)
        let raw = try JSONEncoder().encode(w)
        var obj = try #require(try JSONSerialization.jsonObject(with: raw) as? [String: Any])
        obj.removeValue(forKey: "focus")
        obj.removeValue(forKey: "focusHours")
        obj.removeValue(forKey: "todaySteps")
        if var rain = obj["rain"] as? [String: Any] {
            rain.removeValue(forKey: "amountMm")
            obj["rain"] = rain
        }
        if let days = obj["days"] as? [[String: Any]] {
            obj["days"] = days.map { d -> [String: Any] in
                var copy = d
                copy.removeValue(forKey: "gust")
                copy.removeValue(forKey: "steps")
                if var r = copy["rain"] as? [String: Any] {
                    r.removeValue(forKey: "amountMm")
                    copy["rain"] = r
                }
                return copy
            }
        }
        let back = try JSONDecoder().decode(WeatherCard.self, from: try JSONSerialization.data(withJSONObject: obj))
        #expect(back.todaySteps == nil && !back.hasAnySavedSteps && back.hasLegacyChanceOnly)
        #expect(back.rain.amountMm == nil && back.days.allSatisfy { $0.gust == nil && $0.steps == nil && $0.rain.amountMm == nil })
        let shown = back.shown(seen: back.at)
        #expect(shown.rain == "70% chance" && shown.rainPrimary == "70% chance" && shown.rainSecondary == nil)
        #expect(shown.more == "Hours and 6 days")
        #expect(back.spoken(seen: back.at) == "Weather for Ostrelde, as of 10:02. 4 degrees, light rain, feels like 1. Today high 6, low 1, 70 percent chance of rain. Wind 14 kilometres per hour, gusts 25.")

        let minStepJSON = Data(#"{"at":0,"temp":3.5}"#.utf8)
        let decodedStep = try JSONDecoder().decode(WeatherCard.Step.self, from: minStepJSON)
        #expect(decodedStep.span == nil && WeatherCard.stepSpan(decodedStep) == 1 && decodedStep.temp == 3.5)
    }
    @Test func stepsParseCadenceAndSkipTailAndNext12Hours() throws {
        let cases = try #require(vectors("weather")["cases"]?.items)
        let ostrelde = try card(cases[0])
        #expect(ostrelde.todaySteps?.count == 14)
        #expect(ostrelde.rain.chance == 70 && abs((ostrelde.rain.amountMm ?? -1) - 1.2) < 0.001 && ostrelde.rain.mm == 0)
        #expect(ostrelde.days[0].steps?.count == 24 && ostrelde.days[0].rain.amountMm == 0.0 && ostrelde.days[0].gust == 7.0)
        #expect(ostrelde.days[1].steps?.count == 5)
        #expect(ostrelde.days[1].steps?.map(WeatherCard.stepSpan) == [1, 6, 6, 6, 6])
        #expect(ostrelde.days[2].steps?.count == 4 && ostrelde.days[2].rain.amountMm == 4.0)
        #expect(ostrelde.shown(seen: ostrelde.at).more == "Hours and 6 days")

        let lakemont = try card(cases[1])
        #expect(lakemont.rain.chance == nil && lakemont.rain.amountMm == 1.8 && lakemont.isAmountOnlyRegion)
        #expect(lakemont.days[0].gust == nil && lakemont.days[1].steps?.count == 16)
        #expect(lakemont.days[1].steps?.filter { WeatherCard.stepSpan($0) == 1 }.count == 15)
        #expect(lakemont.days[1].steps?.filter { WeatherCard.stepSpan($0) == 6 }.count == 1)

        let snow = try card(cases[2])
        #expect(snow.days[0].steps?.count == 22)

        // Synthetic: n1 beats n6, n6-only gets min/max, next_12_hours-only and instant-only are skipped, missing rain is nil.
        let synthetic = Data(#"""
        {"properties":{"timeseries":[
          {"time":"2026-12-21T09:00:00Z","data":{"instant":{"details":{"air_temperature":2,"wind_speed":3}},"next_1_hours":{"summary":{"symbol_code":"cloudy"},"details":{}},"next_6_hours":{"summary":{"symbol_code":"rain"},"details":{"precipitation_amount":5,"air_temperature_max":8,"air_temperature_min":1}}}},
          {"time":"2026-12-21T10:00:00Z","data":{"instant":{"details":{"air_temperature":3,"wind_speed":4}},"next_6_hours":{"summary":{"symbol_code":"lightrain"},"details":{"precipitation_amount":1.5,"air_temperature_max":6,"air_temperature_min":2}}}},
          {"time":"2026-12-21T16:00:00Z","data":{"instant":{"details":{"air_temperature":4,"wind_speed":2}},"next_12_hours":{"summary":{"symbol_code":"fair"},"details":{}}}},
          {"time":"2026-12-21T18:00:00Z","data":{"instant":{"details":{"air_temperature":1,"wind_speed":1}}}}
        ]}}
        """#.utf8)
        let syn = try WeatherCard.make(synthetic, place: "Northport", region: "", near: false, zone: .gmt, now: try date("2026-12-21T09:00:00Z"), units: .metric)
        #expect(syn.todaySteps?.count == 2)
        #expect(syn.todaySteps?[0].span == 1 && syn.todaySteps?[0].mm == nil && syn.todaySteps?[0].chance == nil && syn.todaySteps?[0].high == nil)
        #expect(syn.todaySteps?[1].span == 6 && syn.todaySteps?[1].mm == 1.5 && syn.todaySteps?[1].high == 6 && syn.todaySteps?[1].low == 2)
        // Missing-both day with steps shows Not given.
        var missing = syn
        missing.rain = .init(chance: nil, mm: 0, amountMm: nil)
        #expect(missing.shown(seen: missing.at).rain == "Not given")
        #expect(missing.spoken(seen: missing.at).contains("rain not given"))
    }
    @Test func timelineHeadersRangesSlicesAndBarsMatchSpec() throws {
        let cases = try #require(vectors("weather")["cases"]?.items)
        let ostrelde = try card(cases[0])
        let tue = ostrelde.days[0], wed = ostrelde.days[1], thu = ostrelde.days[2]
        #expect(ostrelde.timelineHeader(tue) == "Tue 22 · Hourly")
        #expect(ostrelde.timelineHeader(wed) == "Wed 23 · Hourly, then every 6 hours")
        #expect(ostrelde.timelineHeader(thu) == "Thu 24 · Every 6 hours")
        let wedSlice = ostrelde.sliceSteps(wed.steps ?? [], showAllHourly: false)
        #expect(wedSlice.isMixed && !wedSlice.hasHourlyToggle && !wedSlice.showCollapseFooter)
        if let firstSix = wedSlice.firstSixHour {
            #expect(ostrelde.dividerLabel(firstSix, twelve: false) == "Every 6 hours from 01:00")
        } else {
            Issue.record("missing first 6h step on Wed 23")
        }

        let tueSlice = ostrelde.sliceSteps(tue.steps ?? [], showAllHourly: false)
        #expect(tueSlice.hourly.count == 8 && tueSlice.totalHourly == 24 && tueSlice.hasHourlyToggle && tueSlice.showCollapseFooter)
        #expect(ostrelde.stepClock(tueSlice.hourly[0], twelve: false) == "06:00" && ostrelde.stepClock(tueSlice.hourly[7], twelve: false) == "13:00")
        let tueAll = ostrelde.sliceSteps(tue.steps ?? [], showAllHourly: true)
        #expect(tueAll.hourly.count == 24 && tueAll.isShowingAllHourly && tueAll.showCollapseFooter)
        #expect(ostrelde.nextTodaySteps.map { ostrelde.stepClock($0, twelve: false) } == ["11:00", "12:00", "13:00", "14:00", "15:00", "16:00"])

        let lakemont = try card(cases[1])
        #expect(lakemont.nextTodaySteps.map { lakemont.stepClock($0, twelve: false) } == ["00:00", "01:00", "02:00", "03:00", "04:00", "05:00"])
        let lWed = lakemont.days[1], lThu = lakemont.days[2]
        let lWedSlice = lakemont.sliceSteps(lWed.steps ?? [], showAllHourly: false)
        #expect(lWedSlice.hourly.count == 8 && lWedSlice.sixHour.count == 1 && lWedSlice.totalHourly == 15 && lWedSlice.hasHourlyToggle && lWedSlice.showCollapseFooter)
        #expect(lakemont.dividerLabel(lWedSlice.firstSixHour!, twelve: false) == "Every 6 hours from 18:00")
        #expect(lakemont.dividerLabel(lWedSlice.firstSixHour!, twelve: true) == "Every 6 hours from 6 PM")
        let lThuSteps = lThu.steps ?? []
        #expect(lThuSteps.map { lakemont.stepClock($0, twelve: false) } == ["00:00-06:00", "06:00-12:00", "12:00-18:00", "18:00-00:00"])
        #expect(lThuSteps.map { lakemont.stepClock($0, twelve: true) } == ["12 AM-6 AM", "6 AM-12 PM", "12 PM-6 PM", "6 PM-12 AM"])
        #expect(lThuSteps.allSatisfy { !lakemont.stepClock($0, twelve: false).contains("24:00") })

        // Short morning run (00:00..09:00): fewer than 8 left from 06:00, so falls back to first 8.
        let midnight = try date("2026-12-21T23:00:00Z")
        let morning = (0..<10).map { h in
            WeatherCard.Step(at: midnight.addingTimeInterval(Double(h) * 3_600), span: 1, temp: Double(h))
        }
        let mSlice = ostrelde.sliceSteps(morning, showAllHourly: false)
        #expect(mSlice.hourly.count == 8 && mSlice.totalHourly == 10 && mSlice.hasHourlyToggle && ostrelde.stepClock(mSlice.hourly[0], twelve: false) == "00:00")

        // 8 or fewer hourly steps: show all, no toggle, no collapse footer.
        let shortEight = Array(morning.prefix(8))
        let sSlice = ostrelde.sliceSteps(shortEight, showAllHourly: false)
        #expect(sSlice.hourly.count == 8 && !sSlice.hasHourlyToggle && !sSlice.showCollapseFooter)

        // Rain summary & spoken matrix.
        #expect(WeatherCard.rainSummary(chance: 70, mm: 2.4, units: .metric) == "70% chance · 2.4 mm")
        #expect(WeatherCard.rainSummary(chance: nil, mm: 3.6, units: .us) == "0.14 in")
        #expect(WeatherCard.rainSummary(chance: 40, mm: nil, units: .metric) == "40% chance")
        #expect(WeatherCard.rainSummary(chance: 0, mm: 0.0, units: .metric) == "0% chance · 0 mm")
        #expect(WeatherCard.rainSummary(chance: nil, mm: 0.0, units: .us) == "0 in")
        #expect(WeatherCard.rainSummary(chance: nil, mm: nil, units: .metric) == "Not given")
        #expect(WeatherCard.rainSpoken(chance: 70, mm: 2.4, units: .metric, kind: "Rain") == "70 percent chance, 2.4 millimetres of rain")
        #expect(WeatherCard.rainSpoken(chance: nil, mm: 3.6, units: .us, kind: "Rain") == "0.14 inches of rain")
        #expect(WeatherCard.rainSpoken(chance: 40, mm: nil, units: .metric, kind: "Rain") == "40 percent chance of rain")
        #expect(WeatherCard.rainSpoken(chance: nil, mm: nil, units: .metric, kind: "Rain") == "rain not given")

        // Legacy guard.
        #expect(WeatherCard.effectiveAmount(.init(chance: 70, mm: 0, amountMm: nil), hasSteps: false) == nil)
        #expect(WeatherCard.effectiveAmount(.init(chance: 70, mm: 0, amountMm: 0.0), hasSteps: true) == 0.0)
        #expect(WeatherCard.effectiveAmount(.init(chance: nil, mm: 0, amountMm: nil), hasSteps: false) == 0.0)
        #expect(WeatherCard.effectiveAmount(.init(chance: nil, mm: 0, amountMm: nil), hasSteps: true) == nil)

        // Bar scaling floors & dry/calm cases.
        #expect(WeatherCard.rainBar(chance: 0, mm: 0, anyChance: true, maxAmount: 0, floorMm: 5).isEmpty)
        #expect(WeatherCard.rainBar(chance: nil, mm: 2.5, anyChance: false, maxAmount: 2.5, floorMm: 5).width == 0.5)
        #expect(WeatherCard.rainBar(chance: nil, mm: 0.5, anyChance: false, maxAmount: 0.5, floorMm: 1).width == 0.5)
        #expect(WeatherCard.rainBar(chance: nil, mm: 1.5, anyChance: false, maxAmount: 1.5, floorMm: 3).width == 0.5)
        #expect(abs(WeatherCard.windBar(speed: 10 / 3.6, maxSpeed: 10 / 3.6, units: .metric).width - 0.5) < 0.001)
        #expect(abs(WeatherCard.windBar(speed: 6 * 1609.344 / 3600, maxSpeed: 6 * 1609.344 / 3600, units: .us).width - 0.5) < 0.001)
        #expect(WeatherCard.tempBar(low: 2, high: 2, minBound: 2, maxBound: 2) == .init(start: 0, width: 1))
        let sixDistinct = WeatherCard.Step(at: ostrelde.at, span: 6, temp: 1, high: 2, low: -1)
        let sixSame = WeatherCard.Step(at: ostrelde.at, span: 6, temp: 2, high: 2.1, low: 1.9)
        #expect(ostrelde.tempRange(sixDistinct) == "-1° to 2°" && ostrelde.tempRange(sixSame) == nil)
        #expect(ostrelde.stepSpoken(sixDistinct, metric: .temperature, twelve: false).contains("range -1 to 2"))
    }
    @Test func rainStatesMatchSharedVectors() throws {
        let states = try #require(vectors("weather")["rainStates"]?.items)
        #expect(!states.isEmpty)
        for s in states {
            let name = s["name"]?.text ?? ""
            let r = WeatherCard.Rain(chance: s["chance"]?.count, mm: s["mm"]?.double ?? 0, amountMm: s["amountMm"]?.double)
            let units = try #require(WeatherCard.Units(rawValue: s["units"]?.text ?? ""), "\(name)")
            let hasSteps = !(s["legacyNoSteps"]?.flag ?? false)
            let amt = WeatherCard.effectiveAmount(r, hasSteps: hasSteps)
            let kind = Weather.kind(s["sky"]?.text)
            #expect(WeatherCard.rainSummary(chance: r.chance, mm: amt, units: units) == s["summary"]?.text, "\(name)")
            let pair = WeatherCard.rainPair(chance: r.chance, mm: amt, units: units, compact: true)
            let compact = [pair.primary, pair.secondary].compactMap { $0 }.joined(separator: " · ")
            #expect(compact == s["compact"]?.text, "\(name)")
            #expect(WeatherCard.rainSpoken(chance: r.chance, mm: amt, units: units, kind: kind) == s["spoken"]?.text, "\(name)")
        }
    }
    @Test func timelineCasesMatchSharedVectors() throws {
        let cases = try #require(vectors("weather")["timelineCases"]?.items)
        #expect(!cases.isEmpty)
        for tc in cases {
            let name = tc["name"]?.text ?? ""
            let rawData: Data
            if let inline = tc["data"] {
                rawData = Data("{\"properties\":{\"timeseries\":\(inline.encoded)}}".utf8)
            } else {
                rawData = try fixture(tc["file"]?.text ?? "")
            }
            let zone = try #require(TimeZone(identifier: tc["zone"]?.text ?? ""), "\(name)")
            let now = try date(tc["now"]?.text ?? "")
            let units = try #require(WeatherCard.Units(rawValue: tc["units"]?.text ?? ""), "\(name)")
            let w = try WeatherCard.make(rawData, place: tc["place"]?.text ?? "", region: tc["region"]?.text ?? "",
                                         near: tc["near"]?.flag ?? false, zone: zone, now: now, units: units)
            let dayIso = tc["day"]?.text ?? ""
            let isToday = Day(now, zone).iso == dayIso
            let target = isToday
                ? WeatherCard.Day(date: dayIso, sky: w.sky, high: w.high, low: w.low, rain: w.rain, wind: w.wind, gust: w.gust, steps: w.todaySteps)
                : try #require(w.days.first { $0.date == dayIso }, "\(name): missing day \(dayIso)")
            let steps = target.steps ?? []
            let slice = w.sliceSteps(steps, showAllHourly: false)
            let cadence = slice.isMixed ? "mixed" : (!slice.sixHour.isEmpty ? "six_hourly" : "hourly")
            #expect(cadence == tc["cadence"]?.text, "\(name)")
            #expect(w.timelineHeader(target) == tc["header"]?.text, "\(name)")
            #expect(w.timelineSpokenHeader(target) == tc["headerSpoken"]?.text, "\(name)")
            #expect(steps.count == tc["stepCount"]?.count, "\(name)")
            #expect(steps.filter { WeatherCard.stepSpan($0) == 1 }.count == tc["hourlyCount"]?.count, "\(name)")
            #expect(steps.filter { WeatherCard.stepSpan($0) == 6 }.count == tc["sixHourCount"]?.count, "\(name)")
            #expect(slice.visibleSteps.count == tc["windowCount"]?.count, "\(name)")
            #expect(slice.hourly.first.map { w.stepClock($0, twelve: false) } == tc["windowFirst24"]?.text, "\(name)")
            #expect(slice.hourly.last.map { w.stepClock($0, twelve: false) } == tc["windowLast24"]?.text, "\(name)")
            #expect(slice.hasHourlyToggle == (tc["truncated"]?.flag ?? false), "\(name)")
            #expect((slice.hasHourlyToggle ? "Show all \(slice.totalHourly) hours" : nil) == tc["showAllLabel"]?.text, "\(name)")
            #expect(slice.showCollapseFooter == (tc["showCollapseFooter"]?.flag ?? false), "\(name)")
            #expect((slice.isMixed ? slice.firstSixHour.map { w.dividerLabel($0, twelve: false) } : nil) == tc["divider24"]?.text, "\(name)")
            #expect((slice.isMixed ? slice.firstSixHour.map { w.dividerLabel($0, twelve: true) } : nil) == tc["divider12"]?.text, "\(name)")
            #expect(slice.sixHour.first.map { w.stepClock($0, twelve: false) } == tc["first6hRange24"]?.text, "\(name)")
            #expect(slice.sixHour.first.map { w.stepClock($0, twelve: true) } == tc["first6hRange12"]?.text, "\(name)")
            #expect(slice.sixHour.last.map { w.stepClock($0, twelve: false) } == tc["last6hRange24"]?.text, "\(name)")
            #expect(slice.sixHour.last.map { w.stepClock($0, twelve: true) } == tc["last6hRange12"]?.text, "\(name)")
            if let hi = tc["first6hHigh"]?.double { #expect(abs((slice.sixHour.first?.high ?? .nan) - hi) < 0.001, "\(name)") }
            if let lo = tc["first6hLow"]?.double { #expect(abs((slice.sixHour.first?.low ?? .nan) - lo) < 0.001, "\(name)") }
            if tc["chance"] != nil { #expect(target.rain.chance == tc["chance"]?.count, "\(name)") }
            if tc["amountMm"] != nil {
                if let wantMm = tc["amountMm"]?.double { #expect(abs((target.rain.amountMm ?? .nan) - wantMm) < 0.001, "\(name)") }
                else { #expect(target.rain.amountMm == nil, "\(name)") }
            }
            if tc["gust"] != nil {
                if let wantGust = tc["gust"]?.double { #expect(abs((target.gust ?? .nan) - wantGust) < 0.001, "\(name)") }
                else { #expect(target.gust == nil, "\(name)") }
            }
            if let todaySummary = tc["todayRainSummary"]?.text {
                #expect(WeatherCard.rainSummary(chance: w.rain.chance, mm: WeatherCard.effectiveAmount(w.rain, hasSteps: w.todaySteps != nil), units: units) == todaySummary, "\(name)")
            }
            if tc["todayChance"] != nil { #expect(w.rain.chance == tc["todayChance"]?.count, "\(name)") }
            if tc["todayAmountMm"] != nil {
                if let wantMm = tc["todayAmountMm"]?.double { #expect(abs((w.rain.amountMm ?? .nan) - wantMm) < 0.001, "\(name)") }
                else { #expect(w.rain.amountMm == nil, "\(name)") }
            }
            if let daySummary = tc["dayRainSummary"]?.text {
                #expect(WeatherCard.rainSummary(chance: target.rain.chance, mm: WeatherCard.effectiveAmount(target.rain, hasSteps: target.steps != nil), units: units) == daySummary, "\(name)")
            }
        }
    }
    @Test func legacyCardsVectorDecodesIOSCardJson() throws {
        let cases = try #require(vectors("weather")["legacyCards"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let iosJson = try #require(c["iosCardJson"], "\(name): missing iosCardJson")
            let back = try JSONDecoder().decode(WeatherCard.self, from: Data(iosJson.encoded.utf8))
            let seen = try date(c["seen"]?.text ?? "")
            let want = try #require(c["expected"])
            let shown = back.shown(seen: seen, twelve: false)
            #expect(back.hasAnySavedSteps == (want["hasSteps"]?.flag ?? false), "\(name)")
            #expect(shown.rain == want["rain"]?.text, "\(name)")
            #expect(shown.more == want["more"]?.text, "\(name)")
            #expect(back.spoken(seen: seen, twelve: false) == want["spoken"]?.text, "\(name)")
            if let dayMore = want["dayMore"]?.text {
                #expect(shown.days.first?.more == dayMore, "\(name)")
            }
        }
    }
    @Test func spokenHelpersCoverAllMetrics() throws {
        let cases = try #require(vectors("weather")["cases"]?.items)
        let w = try card(cases[0])
        let tue = w.days[0], wed = w.days[1], fri = w.days[3]
        #expect(w.timelineSpokenHeader(tue) == "Tuesday 22 December, hourly")
        #expect(w.timelineSpokenHeader(wed) == "Wednesday 23 December, hourly, then every 6 hours")
        #expect(w.timelineSpokenHeader(fri) == "Friday 25 December, every 6 hours")
        #expect(w.daySpoken(tue, metric: .temperature) == "Tuesday 22 December, cloudy, high 6, low -1, hourly steps.")
        #expect(w.daySpoken(fri, metric: .rain) == "Friday 25 December, 0 percent chance, 4 millimetres of snow, every 6 hours.")
        #expect(w.daySpoken(tue, metric: .wind) == "Tuesday 22 December, wind 14 kilometres per hour, gusts 25, hourly steps.")
        var legacyNoSteps = tue; legacyNoSteps.steps = nil; legacyNoSteps.gust = nil; legacyNoSteps.rain = .init(chance: 20, mm: 0, amountMm: nil)
        #expect(w.daySpoken(legacyNoSteps, metric: .temperature) == "Tuesday 22 December, cloudy, high 6, low -1.")
        #expect(w.daySpoken(legacyNoSteps, metric: .rain) == "Tuesday 22 December, 20 percent chance of rain.")
        #expect(w.daySpoken(legacyNoSteps, metric: .wind) == "Tuesday 22 December, wind 14 kilometres per hour.")

        let midnight = try date("2026-12-21T23:00:00Z")
        let sTemp = WeatherCard.Step(at: midnight.addingTimeInterval(9 * 3_600), span: 1, temp: 3, sky: "lightrain", chance: 20, mm: 0.1, wind: 3.6, gust: 6.1)
        let sSix = WeatherCard.Step(at: midnight.addingTimeInterval(6 * 3_600), span: 6, temp: 2, high: 3, low: 0, sky: "lightrain", chance: 40, mm: 0.5, wind: 3.6)
        let sSixSame = WeatherCard.Step(at: midnight.addingTimeInterval(6 * 3_600), span: 6, temp: 2, high: 2.1, low: 1.9, sky: "cloudy", chance: nil, mm: nil, wind: nil)
        let sSnowMissing = WeatherCard.Step(at: midnight.addingTimeInterval(12 * 3_600), span: 1, temp: -1, sky: "snow", chance: nil, mm: nil, wind: nil)
        let sChanceOnly = WeatherCard.Step(at: midnight.addingTimeInterval(10 * 3_600), span: 1, temp: 4, sky: "rain", chance: 40, mm: nil, wind: nil)
        let sAmtOnly = WeatherCard.Step(at: midnight.addingTimeInterval(11 * 3_600), span: 1, temp: 4, sky: "rain", chance: nil, mm: 1.2, wind: nil)
        #expect(w.stepSpoken(sTemp, metric: .temperature, twelve: false) == "09:00, light rain, 3 degrees.")
        #expect(w.stepSpoken(sSix, metric: .temperature, twelve: false) == "06:00 to 12:00, light rain, 2 degrees, range 0 to 3.")
        #expect(w.stepSpoken(sSixSame, metric: .temperature, twelve: false) == "06:00 to 12:00, cloudy, 2 degrees.")
        #expect(w.stepSpoken(sTemp, metric: .rain, twelve: false) == "09:00, light rain, 20 percent chance, 0.1 millimetres.")
        #expect(w.stepSpoken(sChanceOnly, metric: .rain, twelve: false) == "10:00, rain, 40 percent chance.")
        #expect(w.stepSpoken(sAmtOnly, metric: .rain, twelve: false) == "11:00, rain, 1.2 millimetres.")
        #expect(w.stepSpoken(sSixSame, metric: .rain, twelve: false) == "06:00 to 12:00, cloudy, rain not given.")
        #expect(w.stepSpoken(sSnowMissing, metric: .rain, twelve: false) == "12:00, snow, snow not given.")
        #expect(w.stepSpoken(sTemp, metric: .wind, twelve: false) == "09:00, light rain, wind 13 kilometres per hour, gusts 22.")
        #expect(w.stepSpoken(sSix, metric: .wind, twelve: false) == "06:00 to 12:00, light rain, wind 13 kilometres per hour.")
        #expect(w.stepSpoken(sSnowMissing, metric: .wind, twelve: false) == "12:00, snow, wind not given.")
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

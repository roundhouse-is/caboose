import Foundation
import Testing
@testable import Caboose

/// The town in the tail of a message: only what iOS already has, only the town, and only for whoever allowed it.
@Suite struct TownNowTests {
    private final class Phone {
        var allowed = true, shown = true, at: Fix? = Fix(spot: Spot(lat: 62.47, lon: 6.15), within: 40, age: 720), looked = 0, gate: AsyncStream<Void>?
        var position: Position {
            var p = Position()
            p.allowed = { self.allowed }; p.shown = { self.shown }; p.last = { self.at }
            p.townHere = { s in
                self.looked += 1
                if let g = self.gate { for await _ in g { break } }
                return TownNow.Town(name: s.lat < 63 ? "Selvhaven" : "Kornmark", country: "Norway")
            }
            return p
        }
    }
    /// The lookup of a test answers at once, so the wait is only the bound of a fault.
    private func town(_ wait: Duration = .seconds(20)) -> TownNow { let t = TownNow(); t.wait = wait; return t }

    @Test func theTownAndTheCountryAndNothingFiner() async {
        #expect(await town().line(Phone().position) == "The phone is in or near Selvhaven, Norway (12 minutes ago).")
        #expect(TownNow.words(.init(name: "Monaco", country: "Monaco"), age: 0) == "The phone is in or near Monaco (just now).")
        #expect(TownNow.words(.init(name: "Selvhaven"), age: 0) == "The phone is in or near Selvhaven (just now).")
    }
    @Test func aMoveOfAFewKilometresAsksForTheTownAgain() async {
        let phone = Phone(), t = town()
        _ = await t.line(phone.position)
        phone.at = Fix(spot: Spot(lat: 62.48, lon: 6.15), within: 40, age: 0)
        #expect(await t.line(phone.position).contains("Selvhaven")); #expect(phone.looked == 1, "one kilometre is the same town")
        phone.at = Fix(spot: Spot(lat: 63.43, lon: 10.39), within: 40, age: 0)
        #expect(await t.line(phone.position).contains("Kornmark")); #expect(phone.looked == 2)
    }
    @Test func anOldOrVaguePositionOrNoYesSaysNothing() async {
        let phone = Phone(), spot = Spot(lat: 62.47, lon: 6.15)
        for f in [nil, Fix(spot: spot, within: 40, age: 3_660), Fix(spot: spot, within: 25_000, age: 0)] { phone.at = f; #expect(await town().line(phone.position).isEmpty) }
        phone.at = Fix(spot: spot, within: 40, age: 0); phone.allowed = false
        #expect(await town().line(phone.position).isEmpty); #expect(phone.looked == 0)
    }
    @Test func offTheScreenNothingIsRead() async {
        let phone = Phone(); phone.shown = false
        #expect(await town().line(phone.position).isEmpty, "Live goes on with the screen off"); #expect(phone.looked == 0)
    }
    @Test func aSlowLookupHoldsNoMessageAndIsThereForTheNext() async {
        let phone = Phone(), t = town(.milliseconds(1)), (gate, open) = AsyncStream.makeStream(of: Void.self)
        phone.gate = gate
        #expect(await t.line(phone.position).isEmpty); #expect(await t.line(phone.position).isEmpty); #expect(phone.looked == 1, "one lookup for both")
        open.finish(); t.wait = .seconds(20)
        #expect(await t.line(phone.position).contains("Selvhaven")); #expect(phone.looked == 1)
    }
    @Test func theAppAsksOnlyForWhomMayBeTold() async throws {
        let store = try Store.temporary(); defer { store.discard() }
        let app = AppModel(store: store, defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false)), phone = Phone()
        app.position = phone.position; app.townNow.wait = .seconds(20)
        #expect(await app.townLine(chat: UUID(), about: nil).contains("Selvhaven"))
        for level in [Permission.ask, .off] { app.settings.levels[WhereTool.name] = level; #expect(await app.townLine(chat: UUID(), about: nil).isEmpty) }
        app.settings.levels[WhereTool.name] = nil
        let knee = Folder(name: "Knee", at: .now); knee.kindName = Folder.healthKind; knee.state = .kept; store.context.insert(knee)
        #expect(await app.townLine(chat: UUID(), about: knee.id).isEmpty, "a chat on a health folder does not say it")
    }
    /// Models made "loves living in Selvhaven" of "I love it here".
    @Test func theTownIsNotKeptAsAFactAboutThePerson() {
        let end = "[Background. The phone is in or near Selvhaven, Norway (12 minutes ago).]"
        func user(_ text: String) -> JSON { Prompt.message(.user, text) }
        func slip(_ fact: String, _ messages: [JSON], tool: String = "memory_save", field: String = "text") -> String? { TownNow.slip(tool, JSON.obj((field, .string(fact))).encoded, messages) }
        #expect(slip("Loves living in Selvhaven.", [user("I love it here\n\n\(end)")]) == "Selvhaven is only where the phone is now, and the user did not name it. Save the fact without it.")
        #expect(slip("Lives in Norway", [user("I love it here \(end)")]) != nil); #expect(slip("Lives in Selvhaven", [user("hi \(end)")], tool: MemTools.save, field: "content") != nil)
        #expect(slip("Is a nurse", [user("I am a nurse \(end)")]) == nil, "nothing of it is in the fact")
        #expect(slip("Lives in Selvhaven", [user("I live in selvhaven \(end)"), user("Keep that \(end)")]) == nil, "the person said it")
        #expect(slip("Lives in Selvhaven", [user("hi")]) == nil, "no line, no town")
        #expect(slip("Selvhaven", [user("hi \(end)")], tool: "reminder_add") == nil, "another tool")
        func asked(_ tool: String) -> [JSON] { [user("Remember where I parked \(end)"), Prompt.calls("", [ToolCall(id: "c1", name: tool, arguments: "{}")]), Prompt.result("c1", "4 Pier Road, Selvhaven")] }
        #expect(slip("Parked at 4 Pier Road, Selvhaven", asked("location_read")) == nil, "the position was read for it"); #expect(slip("Lives in Selvhaven", asked("weather")) != nil)
    }
    @Test func itStandsInTheTailOfTheMessage() throws {
        let at = try Date("2026-12-26T13:37:00Z", strategy: .iso8601), zone = TimeZone(identifier: "Europe/Vienna")!, here = "The phone is in or near Selvhaven, Norway (just now)."
        #expect(Prompt.tail("hi", system: "", memories: [], now: at, zone: zone, here: here).contains("Fri 1 Jan 2027. \(here) Write "))
        #expect(Realtime.tail(now: at, zone: zone, here: here).hasSuffix("Fri 1 Jan 2027. \(here)]"))
        #expect(!Prompt.tail("hi", system: "", memories: [], now: at, zone: zone).contains("The phone is in"))
    }
}

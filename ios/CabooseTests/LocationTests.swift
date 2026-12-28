import Foundation
import Testing
@testable import Caboose

/// The cases of PlaceTextTest on Android, with the same places and words, and one turn that asks where the user is.
@MainActor @Suite struct LocationTests {
    private let zurich = Spot(lat: 47.3769, lon: 8.5417), bern = Spot(lat: 46.9480, lon: 7.4474)
    private let home = Place(line: "Bahnhofstrasse 12, 8001 Zurich, Switzerland", area: "Zurich, Switzerland")
    private func here(_ f: Fix, _ p: Place?, precise: Bool = true, late: Bool = false) -> String {
        PlaceText.here(f, p, precise: precise, late: late, now: Date(timeIntervalSince1970: 1_797_080_700), zone: TimeZone(identifier: "Europe/Zurich")!)
    }
    private func fix(_ within: Double, age: Double = 3, speed: Double = -1, course: Double = -1) -> Fix { Fix(spot: zurich, within: within, age: age, speed: speed, course: course) }

    @Test func distanceIsTheGreatCircle() {
        func d(_ a: Double, _ b: Double, _ c: Double, _ e: Double) -> Double { PlaceText.distance(Spot(lat: a, lon: b), Spot(lat: c, lon: e)) }
        #expect(abs(PlaceText.distance(zurich, bern) - 95_500) < 500 && PlaceText.distance(zurich, zurich) < 0.001)
        #expect(abs(d(51.5074, -0.1278, 40.7128, -74.0060) - 5_570_000) < 5_000)
        #expect(abs(d(0, 179, 0, -179) - 222_390) < 100 && abs(d(0, 0, 0, 180) - 20_015_000) < 1_000, "over the date line, not around the world")
    }
    @Test func directionIsInWords() {
        #expect(PlaceText.compass(PlaceText.bearing(zurich, bern)) == "south-west" && PlaceText.compass(PlaceText.bearing(Spot(lat: 0, lon: 179), Spot(lat: 0, lon: -179))) == "east")
        #expect([359.0, 315, 23, 0].map(PlaceText.compass) == ["north", "north-west", "north-east", "north"])
    }
    @Test func lengthsAndAgesAreNotFinerThanTheyAreWorth() {
        #expect([4.0, 12, 238, 994, 996, 3_240, 95_480, 99_960, 5_570_200].map(PlaceText.length) == ["less than 10 m", "10 m", "240 m", "990 m", "1.0 km", "3.2 km", "95.5 km", "100 km", "5570 km"])
        #expect([-0.005, 9, 42, 61, 840, 3_700, 259_200].map(PlaceText.age) == ["just now", "just now", "42 seconds ago", "1 minute ago", "14 minutes ago", "1 hour ago", "3 days ago"])
    }
    @Test func coordinatesAreReadAndNamesAreNot() {
        #expect(["47.3769, 8.5417", "(47.3769,8.5417)", "geo:47.3769,8.5417"].allSatisfy { PlaceText.spot($0) == zurich } && PlaceText.spot("-33.9 18.4") == Spot(lat: -33.9, lon: 18.4))
        #expect(["Bern", "8001 Zurich", "Hauptstrasse 5", "95, 8", "47.1, 200", "", "1, 2, 3"].allSatisfy { PlaceText.spot($0) == nil })
    }
    @Test func aSharpPositionEndsTheSearchAtOnceAndARoughOneLater() {
        func enough(_ m: Double, _ s: Double) -> Bool { PlaceText.enough(m, waited: s, precise: true) }
        #expect(enough(12, 0.5) && !enough(40, 0.5) && enough(40, 8) && !enough(150, 8) && enough(150, 13) && !enough(1_500, 19))
        #expect(PlaceText.enough(2_000, waited: 0.1, precise: false), "iOS blurs the approximate one, so waiting brings nothing")
    }
    @Test func aPositionSaysWhereHowExactAndHowOld() {
        #expect(here(fix(4), home).split(separator: "\n") == ["Here: Bahnhofstrasse 12, 8001 Zurich, Switzerland", "Area: Zurich, Switzerland", "Position: 47.37690, 8.54170, right to about 10 m, just now.",
            "Link to share in a message: https://maps.apple.com/place?coordinate=47.37690,8.54170", "Time: Sat 12 Dec 2026, 14:05. In a web search or a page address use the town or area, not the coordinates."])
        #expect(here(fix(80), home).hasPrefix("Near: ") && here(fix(12, speed: 13.9, course: 90), home).contains("Moving at about 50 km/h towards the east.") && !here(fix(12, speed: 0.4), home).contains("Moving"))
        #expect(here(fix(12), nil).contains("No address") && here(fix(12), nil).contains("47.37690, 8.54170"))
    }
    @Test func anApproximatePositionNamesNoStreet() {
        let t = here(fix(2_000), home, precise: false), r = here(fix(1_500), home)
        #expect(!t.contains("Bahnhofstrasse") && !t.contains("maps.apple") && !t.contains("47.3769") && t.contains("Area: Zurich") && t.contains("Position: 47.38, 8.54, right to about 2.0 km") && t.contains("only the approximate location"))
        #expect(!r.contains("Bahnhofstrasse") && !r.contains("only the approximate"), "the same for a precise permission and a position that is not")
    }
    @Test func anOldPositionIsCalledOld() {
        let t = here(fix(12, age: 840, speed: 13.9), home, late: true)
        #expect(t.hasPrefix("No new position came in time") && t.contains("from 14 minutes ago") && !t.contains("Moving"))
    }
    @Test func theWayToAPlace() {
        let t = PlaceText.way(from: nil, zurich, Target(spot: bern, name: "Bern, Switzerland"), within: 12)
        #expect(t.hasPrefix("To Bern, Switzerland (46.94800, 7.44740): 95.") && t.contains("km in a straight line from here, to the south-west. By road it is longer."))
        #expect(PlaceText.way(from: nil, zurich, Target(spot: Spot(lat: 47.3775, lon: 8.5417), name: "Home"), within: 2_000).contains("the user is there or close by"))
    }
    @Test func theNearestOfTheSameNameIsMeantWhenItIsCloseBy() {
        let far = Target(spot: bern, name: "Hauptstrasse 5, Bern"), close = Target(spot: Spot(lat: 47.38, lon: 8.55), name: "Hauptstrasse 5, Zurich")
        #expect(PlaceText.pick([far, close], near: zurich) == close && PlaceText.pick([far, close], near: nil) == far && PlaceText.pick([far], near: zurich) == far && PlaceText.pick([], near: zurich) == nil)
    }

    // MARK: The tool

    private func at(_ got: Position.Got? = nil, allowed: Bool = true) -> Position {
        var p = Position()
        p.allowed = { allowed }
        p.now = { [zurich] in got ?? .init(at: Fix(spot: zurich, within: 8, age: 1)) }
        p.place = { [home] _ in home }
        p.find = { [bern] in $0 == "Bern" ? [Target(spot: bern, name: "Bern, Switzerland")] : $0 == "offline" ? nil : [] }
        return p
    }
    private func read(_ to: String = "", from: String = "", with p: Position? = nil, elsewhere: Bool = false) async throws -> String { try await WhereTool.read(to, from: from, p ?? at()) { elsewhere } }

    @Test func aPlaceThatIsNotFoundDoesNotLoseThePosition() async throws {
        let bern = try await read("Bern"), nowhere = try await read("Nowhere"), offline = try await read("offline")
        #expect(bern.hasPrefix("To Bern, Switzerland") && bern.contains("Here: Bahnhofstrasse"))
        #expect(nowhere.hasPrefix("No distance. The address lookup of this phone does not know \"Nowhere\"") && offline.contains("Here: Bahnhofstrasse"))
        #expect(try await read("Bern", from: "47.3769, 8.5417").contains("straight line from there,"))
        await #expect(throws: ToolFault.self) { try await read(from: "Bern") }
    }
    @Test func aMessageThatNamesItsPlaceBringsUpNoQuestion() async throws {
        var p = at(allowed: false), asked = 0
        p.now = { asked += 1; throw WhereTool.missing }
        let other = try await read(with: p, elsewhere: true)
        #expect(other.hasPrefix("Position not read") && asked == 0)
        await #expect(throws: ToolFault.self) { try await read(with: p) }
        #expect(try await read(elsewhere: true).hasPrefix("Here: "), "once iOS said yes, nothing is in the way")
        #expect(WhereTool.elsewhere(.of(.obj(("here", .obj(("noul", .number("0.1"))))))) && !WhereTool.elsewhere(.missing) && !WhereTool.elsewhere(.of(.obj(("here", .obj(("noul", .number("0.5"))))))))
    }
    /// Red while no decision model meant that iOS asks.
    @Test func theChatModelMaySayThatAMessageNamesItsTown() async throws {
        var asked = 0
        func says(_ word: Bool?, _ said: Scored = .missing, allowed: Bool = false) async -> Bool { await WhereTool.elsewhere(said, allowed: allowed) { asked += 1; return word } }
        #expect(await says(false)); #expect(await !says(true)); #expect(await !says(nil)); #expect(asked == 3)
        #expect(await !says(false, allowed: true)); #expect(await !says(false, .of(.obj(("here", .obj(("noul", .number("0.9")))))))); #expect(asked == 3)
        let s = try StandIn(.call(WhereTool.name, "{}"), .words("no"), .words("It rains in Porto.")), (a, c) = try saved(s)
        a.position = at(allowed: false); a.position.now = { Issue.record("iOS asked"); throw WhereTool.missing }
        c.submit("Will it rain in Porto?"); await c.wait()
        #expect(s.chats[1].body.contains("message: Will it rain in Porto?") && s.chats[2].body.contains("Position not read"))
    }
    /// Red while the answer in Live waited for the tap on the question of iOS.
    @Test func liveDoesNotWaitForTheQuestion() async throws {
        let s = try StandIn(.call(WhereTool.name, "{}"), .words("yes"), .words("There is a question on the phone.")), (a, c) = try saved(s)
        var asked = 0
        a.position = at(allowed: false); a.position.undecided = { true }; a.position.shown = { true }; a.position.ask = { asked += 1 }
        a.position.now = { Issue.record("Live waited"); throw WhereTool.missing }
        c.submit("Where am I?", spoken: true); await c.wait()
        #expect(asked == 1 && s.chats.last?.body.contains("Say so aloud in one sentence") == true)
        var p = at(allowed: false); p.undecided = { true }; p.shown = { true }; p.ask = { asked += 1 }
        try p.ready(voice: false); p.undecided = { false }; try p.ready(voice: true); #expect(asked == 1)
    }
    /// The model reads it once, and neither the chat nor the next turn has it.
    @Test func whereTheUserIsDoesNotStay() async throws {
        let s = try StandIn(.call(WhereTool.name, "{}"), .words("You are in Zurich."), .words("Yes.")), (a, c) = try saved(s)
        a.position = at()
        c.submit("Where am I?"); await c.wait()
        #expect(s.chats[1].body.contains("Bahnhofstrasse 12"))
        #expect(c.entries.last?.steps.first?.result == "Position read. Not kept." && c.entries.first?.kept?.rounds.first?.calls.first?.result == "[Not kept after the answer. Call the tool again if it is needed.]")
        c.submit("Sure?"); await c.wait()
        #expect(s.chats.last?.body.contains("Bahnhofstrasse") == false && s.chats.last?.body.contains("Not kept after the answer") == true)
        #expect(Kept.step(WhereTool.name, "Location not read.", .failed) == "Location not read." && Kept.step(WhereTool.name, WhereTool.named, .done) == WhereTool.named)
    }
}

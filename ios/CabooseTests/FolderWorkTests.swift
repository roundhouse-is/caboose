import Foundation
import Testing
@testable import Caboose

/// The shared cases of `folder-work.json`, which the Android app runs too.
struct FolderWorkTests {
    let doc: JSON, zone: TimeZone, now: Date
    init() throws {
        doc = try vectors("folder-work")
        let name = try #require(doc["zone"]?.text), when = try #require(doc["now"]?.text)
        zone = try #require(TimeZone(identifier: name))
        now = Self.at(when, zone)
    }
    static func at(_ s: String, _ zone: TimeZone) -> Date {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "yyyy-MM-dd'T'HH:mm"
        return f.date(from: s)!
    }
    func at(_ s: String) -> Date { Self.at(s, zone) }
    func s(_ j: JSON, _ k: String) -> String? { j[k]?.text }
    func list(_ j: JSON, _ k: String) -> [String] { (j[k]?.items ?? []).compactMap(\.text) }
    func rows(_ c: JSON) -> [Exchanges.Row] {
        (c["rows"]?.items ?? []).map { r in
            Exchanges.Row(id: s(r, "id") ?? "", title: s(r, "title") ?? "", line: s(r, "line") ?? "", state: Exchanges.State(rawValue: s(r, "state")!)!, at: at(s(r, "at")!))
        }
    }

    @Test func workPartFollowsTheSharedCases() throws {
        for c in try #require(doc["part"]?.items) {
            let id = s(c, "id") ?? ""
            for (size, big) in [("normal", false), ("big", true)] {
                let e = try #require(c[size]), p = Exchanges.part(rows(c), now: now, big: big)
                #expect(p.shown == e["shown"]?.flag, "\(id) \(size): shown")
                #expect(p.needs.map(\.id) == list(e, "needs"), "\(id) \(size): needs")
                #expect(p.working.map(\.id) == list(e, "working"), "\(id) \(size): working")
                #expect(p.recent.map(\.id) == list(e, "recent"), "\(id) \(size): recent")
                #expect(p.summary == e["summary"]?.text, "\(id) \(size): summary")
            }
        }
    }

    @Test func showAllGroupsAndSearches() throws {
        for c in try #require(doc["all"]?.items) {
            let r = rows(c)
            let want = (c["groups"]?.items ?? []).map { "\(s($0, "title")!): \(list($0, "rows"))" }
            #expect(Exchanges.groups(r, now: now).map { "\($0.title): \($0.rows.map(\.id))" } == want)
            for q in c["search"]?.items ?? [] {
                #expect(Exchanges.search(r, s(q, "q")!).map(\.id) == list(q, "rows"), "search \(s(q, "q")!)")
            }
        }
    }

    @Test func thirtyMinutesOfQuietStartsANewExchange() throws {
        for c in try #require(doc["startsNew"]?.items) {
            #expect(Exchanges.startsNew(opened: at(s(c, "opened")!), said: s(c, "said").map(at), now: at(s(c, "at")!)) == c["expect"]?.flag, "\(s(c, "id")!)")
        }
    }

    @Test func wordsOfTimes() throws {
        for c in try #require(doc["stamp"]?.items) { #expect(Exchanges.stamp(at(s(c, "at")!), now: now, zone: zone) == s(c, "expect")) }
        for c in try #require(doc["started"]?.items) { #expect(Exchanges.started(at(s(c, "at")!), now: now, zone: zone) == s(c, "expect")) }
        for c in try #require(doc["closed"]?.items) { #expect(Exchanges.closed(at(s(c, "at")!), now: now, zone: zone) == s(c, "expect")) }
    }

    @Test func theLineOfARow() throws {
        for c in try #require(doc["line"]?.items) { #expect(Exchanges.line(s(c, "answer")!, noted: c["noted"]?.flag == true) == s(c, "expect"), "\(s(c, "answer")!)") }
    }

    @Test func theWorkLineAndTheNotesInTheCard() throws {
        for c in try #require(doc["workLine"]?.items) {
            let working = (c["rows"]?.items ?? []).map { Exchanges.Row(id: "", title: s($0, "title")!, line: "", state: .working, at: at(s($0, "at")!)) }
            #expect(Exchanges.workLine(working, now: now, zone: zone) == s(c, "expect"))
        }
        for c in try #require(doc["extras"]?.items) { #expect(Exchanges.extras(list(c, "lines"), room: c["room"]?.count ?? 0) == list(c, "expect")) }
    }

    @Test func theNewLineStandsAboveTheFirstUnseenAnswer() throws {
        for c in try #require(doc["newLine"]?.items) {
            #expect(Exchanges.newAt(list(c, "roles").map { $0 == "assistant" }, seen: c["seen"]?.count ?? 0) == c["expect"]?.count, "\(c)")
        }
    }
}

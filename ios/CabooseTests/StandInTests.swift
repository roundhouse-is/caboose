import Foundation
import Network
import Testing
@testable import Caboose

/// The stand-in server of the tests itself: whose answer it is, and that no test gets the address of another one.
struct StandInTests {
    @Test func anAnswerSaysWhichStandInGaveIt() async throws {
        let one = try StandIn(), two = try StandIn()
        one.on("/own") { _ in .json(200, "{}") }
        func mark(_ url: String) async throws -> String? { (try await URLSession.shared.data(from: URL(string: url)!).1 as? HTTPURLResponse)?.value(forHTTPHeaderField: StandIn.mark) }
        #expect(try await mark(one.url + "/own") == one.id)
        #expect(try await mark(two.url + "/not-there") == two.id)
        #expect(one.id != two.id && one.paths == ["/own"] && two.paths == ["/not-there"])
    }

    @Test func aPortIsGivenOutOnce() throws {
        let ports = NWListener.Ports()
        #expect(ports.first(50_001) && ports.first(50_002))
        #expect(!ports.first(50_001))
    }
    /// Each server of the tests puts the port it opened on the list, so no later one takes it.
    @Test func everyStandInPutsItsPortsOnTheList() throws {
        let ports = NWListener.Ports()
        let models = try StandIn(ports: ports), mail = try MailStandIn(password: "p", mails: [], ports: ports), days = try CalDavStandIn(user: "u", password: "p", ics: "", ports: ports)
        for p in [try #require(URL(string: models.url)?.port), mail.imapPort, mail.smtpPort, days.port] { #expect(!ports.first(UInt16(p))) }
    }
    /// A port that somebody had is let go, and another one is opened.
    @Test func aPortThatSomebodyHadIsNotGivenOutAgain() throws {
        let ports = FirstWasHad()
        let l = try NWListener.opened({ .loopback() }, on: DispatchQueue(label: "again"), ports: ports) { $0.cancel() }
        defer { l.cancel() }
        #expect(ports.asked.count == 2 && ports.asked.last == l.port?.rawValue)
    }
    private nonisolated final class FirstWasHad: NWListener.Ports, @unchecked Sendable {
        var asked: [UInt16] = []
        override func first(_ port: UInt16) -> Bool { asked.append(port); return asked.count > 1 }
    }
}

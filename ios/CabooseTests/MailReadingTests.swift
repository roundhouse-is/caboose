import Foundation
import Testing
@testable import Caboose

/// The mailbox names, causes and status lines in mail-reading.json, shared with the Android app.
@MainActor struct MailReadingTests {
    private func doc() throws -> JSON { try vectors("mail-reading") }
    private func s(_ m: JSON, _ k: String) -> String { m[k]?.text ?? "" }
    private func n(_ m: JSON, _ k: String) -> Int { m[k]?.count ?? 0 }

    @Test func namesFollowTheSharedCases() throws {
        for c in try doc()["names"]?.items ?? [] {
            let all = (c["all"]?.items ?? []).map { MailName.Box(address: s($0, "address"), provider: s($0, "provider")) }
            let box = MailName.Box(address: s(c, "address"), provider: s(c, "provider"))
            #expect(MailName.of(box, all) == s(c, "expect"), "\(s(c, "address")) \(s(c, "provider"))")
        }
    }

    @Test func linesFollowTheSharedCases() throws {
        for c in try doc()["lines"]?.items ?? [] {
            let state = try #require(ReadState(rawValue: s(c, "state")))
            let cause = s(c, "cause").isEmpty ? nil : ReadCause(rawValue: s(c, "cause"))
            let got = ReadLine.of(state, cause: cause, name: s(c, "name").isEmpty ? "Gmail" : s(c, "name"), time: s(c, "time"),
                                  count: n(c, "count"), of: n(c, "of"), others: s(c, "others"), more: n(c, "more"), iphone: true)
            let want = try #require(c["expect"])
            #expect(got.line == s(want, "line"))
            let expectedSecond = s(want, "secondIos").isEmpty ? s(want, "second") : s(want, "secondIos")
            #expect(got.second == expectedSecond)
            #expect(got.button == s(want, "button"))
            #expect(got.lamp == s(want, "lamp"))
        }
    }
}

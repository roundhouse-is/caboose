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

    @Test func folderMailFollowsTheSharedCases() throws {
        for c in try doc()["folderMail"]?.items ?? [] {
            let name = s(c, "name")
            let want = try #require(c["expect"])
            let hasMail = c["hasMail"]?.flag ?? false
            let mailLoaded = c["mailLoaded"]?.flag ?? true
            let bar = ReadLine.folderBar(
                hasMail: hasMail,
                mailLoaded: mailLoaded,
                readsMail: c["readsMail"]?.flag ?? false,
                hasBoxIds: c["hasBoxIds"]?.flag ?? false,
                checkedAt: c["checkedAt"]?.count ?? 0,
                isClosed: c["isClosed"]?.flag ?? false,
                isShopping: c["isShopping"]?.flag ?? false,
                isHealth: c["isHealth"]?.flag ?? false,
                isTrip: c["isTrip"]?.flag ?? false,
                hasBill: c["hasBill"]?.flag ?? false,
                hasThreads: c["hasThreads"]?.flag ?? false,
                hasWaiting: c["hasWaiting"]?.flag ?? false
            )
            let showFault = ReadLine.showFault(
                mailLoaded: mailLoaded,
                hasMail: hasMail,
                busyMail: c["busyMail"]?.flag ?? false,
                busyFault: s(c, "busyFault")
            )
            #expect(bar.rawValue == s(want, "bar"), "\(name) bar")
            #expect(showFault == (want["showFault"]?.flag ?? false), "\(name) showFault")
            #expect(ReadLine.lookRuns(hasMail: hasMail) == (want["lookRuns"]?.flag ?? false), "\(name) lookRuns")
        }
    }

    @Test func folderStandsFollowTheSharedCases() throws {
        let iso = ISO8601DateFormatter()
        let utc = TimeZone(identifier: "UTC")!
        for c in try doc()["folderStands"]?.items ?? [] {
            let name = s(c, "name")
            let want = try #require(c["expect"])
            let now = try #require(iso.date(from: s(c, "now")))
            let paperCount = n(c, "papers")
            let mails = (0..<paperCount).map { i in
                FolderPapers.added(.shared, "Ticket \(i + 1).pdf", nil, now: now, text: "Ticket").with(id: i + 1)
            }
            let entries = (c["entries"]?.items ?? []).enumerated().compactMap { i, raw -> FolderEntry? in
                guard let kind = FolderEntry.Kind(rawValue: s(raw, "kind")) else { return nil }
                var e = FolderEntry(id: i + 1, kind: kind, label: s(raw, "label"), words: s(raw, "words"), value: s(raw, "value"), quote: s(raw, "words"), mail: 1, at: now)
                if kind == .plan {
                    e.plan = Leg(type: s(raw, "type"), number: s(raw, "number"), from: TripSpot(name: s(raw, "from"), zone: s(raw, "zone")), to: TripSpot(name: s(raw, "to"), zone: s(raw, "zone")), end: s(raw, "end")).text
                }
                return e
            }
            let state = FolderState(mails, entries, zone: utc)
            let hasMail = c["hasMail"]?.flag ?? false
            #expect(state.own(now, hasMail: hasMail) == s(want, "own"), "\(name) own")
            #expect(ManyWords.facts([], papers: paperCount, now: now, hasMail: hasMail) == s(want, "facts"), "\(name) facts")
        }
    }
}

private extension FolderMail {
    func with(id: Int) -> FolderMail { var m = self; m.id = id; return m }
}

import Foundation
import Testing
@testable import Caboose

private final class Here {}

/// What the phone may say about PDFs before a new one is made. The Android app reads the same cases.
@MainActor struct LookAheadTests {
    private func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func words(_ j: JSON?) -> [String] { j?.items?.compactMap(\.text) ?? [] }
    private func file(_ path: String) -> ComputerPick { .init(folder: "f-1", path: path) }
    private let join = ComputerJob.joinPdfs(.init(name: "All")), word = ["lookInto"]

    private func said(_ b: BeforeStart) -> String {
        switch b {
        case .willLose(let what): what.map(\.rawValue).joined(separator: " ")
        case .nothingIsLost: "nothingIsLost"
        case .inTheWay(let why): "inTheWay \(why.rawValue)"
        case .notKnown: "notKnown"
        }
    }

    /// What the desktop project says each file counts as, in our words.
    private func meant(_ j: JSON) -> String {
        switch j["type"]?.text {
        case "willLose": let all = words(j["content"]?["leftBehind"]); return all.isEmpty ? "nothingIsLost" : all.joined(separator: " ")
        case "inTheWay": return "inTheWay \(j["content"]?["why"]?.text ?? "")"
        case "notLookedAt": return "notKnown"
        default: return "?"
        }
    }

    @Test func whatNobodyKnowsIsNeverSaidToBeWithoutLoss() async throws {
        let cases = try #require(vector("look").items)
        #expect(cases.count == 7)
        for c in cases {
            let from = try (c["from"]?.items ?? []).map { try JSONDecoder().decode(ComputerPick.self, from: Data($0.encoded.utf8)) }
            var asked: [ComputerCall] = [], answer: ComputerCallResult?
            if let a = c["answer"], a != .null { answer = try #require(ContractReading.read(ComputerCallResult.self, a.encoded)) }
            let each = try await LookAhead { asked.append($0); return answer }.into(.init(job: join, from: from), can: words(c["can"]))
            #expect(each?.map(said) == c["each"]?.items?.map(meant), "\(c.encoded)")
            #expect(asked == (words(c["can"]).contains("lookInto") ? [.lookInto(.init(job: join, from: from))] : []), "\(c.encoded)")
        }
    }

    @Test func aLookThatIsNotUnderstoodIsNotKnown() async throws {
        let cases = try #require(vector("works")["looks"]?.items)
        #expect(cases.count == 10)
        for c in cases {
            let job: ComputerJob = switch c["job"]?.text {
            case "joinPdfs": join
            case "splitPdf": .splitPdf(.init(pages: ["1"]))
            case "smallerPhotos": .smallerPhotos(.init(side: 1600))
            case "turnPhotos": .turnPhotos(.init(degrees: 90))
            case "photosTo": .photosTo(.init(format: "jpeg"))
            case "unzip": .unzip
            default: try #require(c["job"]?.text == "zip" ? .zip(.init(name: "All")) : nil)
            }
            let says = words(c["says"]), files = c["files"]?.encoded ?? ""
            var asks = false
            let ahead = LookAhead { _ in asks = true; return ContractReading.read(ComputerCallResult.self, #"{"type":"looked","content":{"files":\#(files)}}"#) }
            let each = try await ahead.into(.init(job: job, from: says.indices.map { file("\($0).pdf") }), can: word)
            #expect(each?.map(said) == says, "\(c.encoded)")
            #expect(.bool(asks) == c["asks"], "\(c.encoded)")
        }
    }

    @Test func aLineThatBreaksIsNotKnownAndAPageThatClosesEndsTheLook() async throws {
        let job = ComputerWhatJobInner(job: join, from: [file("One.pdf"), file("Two.pdf")])
        let broken = try await LookAhead { _ in throw URLError(.networkConnectionLost) }.into(job, can: word)
        #expect(broken == [.notKnown, .notKnown])
        await #expect(throws: CancellationError.self) { _ = try await LookAhead { _ in throw CancellationError() }.into(job, can: word) }
    }

    /// The answer to the first look comes late, and for other files.
    @Test func onlyTheNewestLookCounts() async throws {
        func looked(_ what: [String]) -> ComputerCallResult { .looked(.init(files: [.willLose(.init(leftBehind: what))])) }
        let (begun, begins) = AsyncStream<Void>.makeStream()
        var begin = begun.makeAsyncIterator(), open: [CheckedContinuation<ComputerCallResult?, Never>] = []
        let ahead = LookAhead { _ in await withCheckedContinuation { open.append($0); begins.yield() } }
        let one = ComputerWhatJobInner(job: join, from: [file("One.pdf")]), two = ComputerWhatJobInner(job: join, from: [file("Two.pdf")])
        let first = Task { try await ahead.into(one, can: word) }
        await begin.next(isolation: #isolation)
        let second = Task { try await ahead.into(two, can: word) }
        await begin.next(isolation: #isolation)
        open[0].resume(returning: looked([]))
        #expect(try await first.value == nil)
        open[1].resume(returning: looked(["signatures"]))
        #expect(try await second.value == [.willLose([.signatures])])
    }
}

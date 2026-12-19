import Foundation
import Testing
@testable import Caboose

/// Reading a paper with the server's models, and the poor-read rule. The same cases as `PaperServerTest` on Android, with invented data.
struct PaperServerTests {
    private func row(_ id: String, _ input: String, name: String? = nil) -> String {
        #"{"id":"\#(id)","name":"\#(name ?? id)","architecture":{"input_modalities":\#(input),"output_modalities":["text"]}}"#
    }
    private func list(_ rows: String...) throws -> ModelList { try #require(ModelList.parse(Data(#"{"data":[\#(rows.joined(separator: ","))]}"#.utf8), url: "http://home.example")) }
    private let on = ModelServer(id: "first", url: "http://home.example")
    private let seeing = #"["text","image"]"#

    @Test func anOcrModelThatTakesImagesComesFirst() throws {
        #expect(PaperServer.model(try list(row("chat-a", seeing), row("ocr", seeing)), chat: "chat-a", server: on) == "ocr")
    }
    @Test func theWordOcrAloneIsNotEnough() throws {
        // The list says it takes no image, so it cannot read one.
        #expect(PaperServer.model(try list(row("chat-a", #"["text"]"#), row("ocr", #"["text"]"#)), chat: "chat-a", server: on) == nil)
        // A name that only contains the letters is no job.
        #expect(PaperServer.model(try list(row("chat-a", seeing), row("rocroy", seeing)), chat: "chat-a", server: on) == "chat-a")
    }
    @Test func aLabelNamesTheJob() throws {
        #expect(PaperServer.model(try list(row("chat-a", seeing), row("m2", seeing, name: "Page OCR")), chat: "chat-a", server: on) == "m2")
    }
    @Test func theChatModelReadsWhenItSees() throws {
        #expect(PaperServer.model(try list(row("chat-a", seeing)), chat: "chat-a", server: on) == "chat-a")
        #expect(PaperServer.model(try list(row("chat-a", #"["text"]"#)), chat: "chat-a", server: on) == nil)
    }
    @Test func nobodyIsAskedWithoutAServer() throws {
        let l = try list(row("chat-a", seeing))
        #expect(PaperServer.model(l, chat: "chat-a", server: .none) == nil)
        #expect(PaperServer.model(nil, chat: "chat-a", server: on) == nil)
    }

    /// A server that counts what it is asked and answers with `said`.
    private final class Fake: ChatBackend, @unchecked Sendable {
        let said: String?, lock = NSLock()
        var asked: [ChatRequest] = []
        init(_ said: String?) { self.said = said }
        func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
            lock.withLock { asked.append(request) }
            let said = said
            return AsyncThrowingStream { c in
                if let said { c.yield(.text(said)); c.finish() } else { c.finish(throwing: ServerError.unreachable) }
            }
        }
    }

    @Test func theServerReadsOnceAndThePictureGoesToTheOcrModel() async throws {
        let s = Fake("Summe 5,90 EUR\nDanke")
        let got = await PaperServer.read(Data([1, 2, 3]), model: "ocr", via: s)
        #expect(got == "Summe 5,90 EUR\nDanke")
        #expect(s.asked.count == 1 && s.asked[0].model == "ocr")
        #expect(s.asked[0].body.contains(PaperServer.ask))
    }
    @Test func aFailedReadGivesNilSoThePhoneReads() async {
        #expect(await PaperServer.read(Data([1]), model: "ocr", via: Fake(nil)) == nil)
        #expect(await PaperServer.read(Data([1]), model: "ocr", via: Fake("  ")) == nil)
    }

    // MARK: Reading a paper again

    @Test func readingAgainMarksTheEntriesWhoseSentenceIsGoneAndDropsNone() {
        func e(_ id: Int, _ quote: String, mail: Int = 7, fix: FolderEntry.Fix? = nil) -> FolderEntry {
            var e = FolderEntry(kind: .deadline, quote: quote, mail: mail, at: Date(timeIntervalSince1970: 5)); e.id = id; e.fix = fix; return e
        }
        let text = "Zahlung bis 12.01.2027 faellig"
        let out = FolderWork.recheck([e(1, "Zahlung bis 12.01.2027 faellig"), e(2, "Zahlung bis 21.01.2027"), e(3, "Zahlung bis 21.01.2027", mail: 8), e(4, "Zahlung bis 21.01.2027", fix: .mine)], 7, text)
        #expect(out == [2])
    }
}

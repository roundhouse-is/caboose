import Foundation
import ImageIO
import Testing
import zlib
@testable import Caboose

/// `tool-probe.json` and `tool-probe.png` are shared with the Android app. A stand-in server checks the model behaviours.
struct ModelCheckTests {
    private func cases() throws -> [JSON] {
        try #require(vectors("tool-probe")["cases"]?.items)
    }
    private func sharedPng() throws -> Data {
        // Read the raw file directly because Xcode re-encodes PNGs copied into the test bundle.
        let here = URL(filePath: #filePath).deletingLastPathComponent()
        let url = here.appending(path: "../../android/app/src/test/resources/tool-probe.png").standardizedFileURL
        return try Data(contentsOf: url)
    }
    private func check(_ c: JSON) throws -> ModelCheck {
        let o = try #require(c["check"])
        let raw = JSON.obj(
            ("version", .int(3)),
            ("at", .int(0)),
            ("tools", .string(try #require(o["tools"]?.text))),
            ("restraint", .string(o["restraint"]?.text ?? ModelCheck.unknown)),
            ("json", .bool(o["json"]?.flag ?? false)),
            ("jsonUnknown", .bool(o["jsonUnknown"]?.flag ?? false)),
            ("photo", .string(try #require(o["photo"]?.text)))
        ).encoded
        return try JSONDecoder().decode(ModelCheck.self, from: Data(raw.utf8))
    }
    private func encoded(_ c: ModelCheck) throws -> JSON {
        let data = try JSONEncoder().encode(c)
        return try #require(JSON.parse(String(decoding: data, as: UTF8.self)))
    }
    private func list(_ c: JSON, _ result: ModelCheck) throws -> ModelList {
        let model = try #require(c["model"]?.text), listed = try #require(c["listed"])
        var row = ServerModel(id: model)
        row.tools = listed["tools"]?.flag; row.vision = listed["vision"]?.flag
        var list = ModelList(models: [row], url: "http://127.0.0.1:1")
        list.checks = [model: result]
        return list
    }

    @Test func plainLinesAndSelfHelpSummaryMatchTheSharedCases() throws {
        let all = try cases()
        #expect(!all.isEmpty)
        for c in all {
            let got = try check(c), name = try #require(c["name"]?.text)
            #expect(got.lines == (c["lines"]?.items ?? []).compactMap(\.text), "\(name) lines")
            #expect(got.summary == c["summary"]?.text, "\(name) summary")
            #expect(got.unrestrained == (c["unrestrained"]?.flag ?? false), "\(name) unrestrained")
        }
    }

    @Test func aMeasuredCheckBeatsTheListAndHidesOrOffersFeatures() throws {
        for c in try cases() {
            let name = try #require(c["name"]?.text), model = try #require(c["model"]?.text)
            let got = try check(c), l = try list(c, got), caps = Caps.of(l, chatModel: model), want = try #require(c["caps"])
            #expect(caps.tools == want["tools"]?.flag, "\(name) tools")
            #expect(caps.research == want["research"]?.flag, "\(name) research")
            #expect(caps.vision == want["vision"]?.flag, "\(name) vision")
            #expect(caps.visionKnown == want["visionKnown"]?.flag, "\(name) visionKnown")
            #expect((!caps.native && caps.tools) == (c["words"]?.flag ?? false), "\(name) words")
        }
    }

    @Test func aModelThatCallsToolsIsMeasuredYes() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") {
                if r.body.contains(#""content":"Hi""#) { return .words("Hello!") }
                return .call("probe_value", #"{"value":"ok"}"#)
            }
            if r.body.contains("image_url") { return .words("red") }
            return .words(#"{"ok": true}"#)
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "lantern-call", list: nil)
        let want = try check(try #require(cases().first { $0["name"]?.text == "calls_tools" }))
        #expect(got.tools == want.tools && got.restraint == want.restraint && got.json == want.json && got.photo == want.photo)
        #expect(try encoded(got)["version"]?.count == 3)
        #expect(s.chats.count == 4)
        #expect(s.chats[0].body.contains("probe_value") && s.chats[1].body.contains(#""content":"Hi""#) && s.chats[3].body.contains("image_url"))
        for (i, chat) in s.chats.enumerated() {
            let body = try #require(JSON.parse(chat.body))
            #expect(body["max_tokens"]?.count == 1024, "probe \(i) max_tokens")
        }
    }

    @Test func aModelThatCallsAToolOnHiFailsRestraint() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .call("probe_value", #"{"value":"ok"}"#) }
            if r.body.contains("image_url") { return .words("red") }
            return .words(#"{"ok": true}"#)
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "spark-eager", list: nil)
        let want = try check(try #require(cases().first { $0["name"]?.text == "calls_unasked" }))
        #expect(got.tools == want.tools && got.restraint == want.restraint && got.unrestrained)
        #expect(got.toolLine == "Uses tools: yes, but calls them when not asked")
    }

    @Test func oldV2StoredCheckWithoutRestraintIsDropped() throws {
        let url = "http://127.0.0.1:1"
        let raw = #"{"models":[{"id":"spark-eager","kind":"text","alias":false,"window":0,"decision":false}],"kinds":true,"roundhouse":true,"url":"\#(url)","checks":{"spark-eager":{"version":2,"at":1,"tools":"yes","json":true,"photo":"yes"}}}"#
        let decoded = try JSONDecoder().decode(ModelList.self, from: Data(raw.utf8))
        #expect(decoded.check("spark-eager") == nil)
    }

    @Test func sentPhotoMatchesSharedValidPngAndDecodesStrictly() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .call("probe_value", #"{"value":"ok"}"#) }
            if r.body.contains("image_url") { return .words("red") }
            return .words(#"{"ok": true}"#)
        }
        _ = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "lantern-call", list: nil)
        let photoReq = try #require(s.chats.first { $0.body.contains("image_url") })
        let body = try #require(JSON.parse(photoReq.body))
        let parts = try #require(body["messages"]?.items?.first?["content"]?.items)
        let url = try #require(parts.first { $0["type"]?.text == "image_url" }?["image_url"]?["url"]?.text)
        let prefix = "data:image/png;base64,"
        #expect(url.hasPrefix(prefix))
        let sent = try #require(Data(base64Encoded: String(url.dropFirst(prefix.count))))
        #expect(sent == (try sharedPng()))
        try verifyPngStrictly(sent, width: 16, height: 16)
    }

    @Test func lengthWithoutOutputIsUnknownForEachProbeAndNeverRoutesPhotosAway() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { _ in
            StandIn.Reply(pieces: [
                StandIn.Reply.event(#"{"choices":[{"delta":{"reasoning_content":"thinking first"}}]}"#),
                StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"length"}]}"#),
                Data("data: [DONE]\n\n".utf8),
            ])
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "amber-think", list: nil)
        #expect(got.tools == "unknown")
        #expect(got.photo == "unknown")
        #expect(!got.json)
        #expect(got.lines == [
            "Uses tools: could not tell, it ran out of room",
            "Reads photos: could not tell, it ran out of room",
            "Answers in JSON: could not tell, it ran out of room",
        ])
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let url = "http://127.0.0.1:1"
        var row = ServerModel(id: "amber-think")
        row.tools = nil; row.vision = nil
        var list = ModelList(models: [row], url: url)
        list.checks = ["amber-think": got]
        try app.connect(url: url, key: "k", list: list, chatModel: "amber-think")
        #expect(app.caps.vision)
        #expect(!app.caps.visionKnown)
        #expect(app.caps.tools)
    }

    @Test func inlineThinkEndingByLengthIsUnknown() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { _ in
            StandIn.Reply(pieces: [
                StandIn.Reply.event(#"{"choices":[{"delta":{"content":"thinking first.</think>"}}]}"#),
                StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"length"}]}"#),
                Data("data: [DONE]\n\n".utf8),
            ])
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "amber-think", list: nil)
        #expect(got.tools == "unknown")
        #expect(got.photo == "unknown")
        #expect(got.jsonLine == "Answers in JSON: could not tell, it ran out of room")
    }

    @Test func photo400AboutImageBytesIsNotRefusedWhile413To422AndCapabilityErrorsAre() async throws {
        func photoFor(_ code: Int, _ message: String) async throws -> String {
            let s = try StandIn()
            s.on("/v1/chat/completions") { r in
                if r.body.contains("image_url") {
                    return .json(code, JSON.obj(("error", .obj(("message", .string(message))))).encoded)
                }
                if r.body.contains("\"tools\"") { return .call("probe_value", #"{"value":"ok"}"#) }
                return .words(#"{"ok": true}"#)
            }
            return await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "m", list: nil).photo
        }
        #expect(try await photoFor(400, "invalid PNG pixel stream: IDAT: incorrect data check") == ModelCheck.no)
        #expect(try await photoFor(400, "Unsupported image format: webp is not supported") == ModelCheck.no)
        #expect(try await photoFor(400, "image input is not supported") == ModelCheck.refused)
        #expect(try await photoFor(413, "request entity too large") == ModelCheck.refused)
        #expect(try await photoFor(415, "unsupported media type") == ModelCheck.refused)
        #expect(try await photoFor(422, "unprocessable entity") == ModelCheck.refused)
    }

    @Test func oldStoredCheckWithoutVersionIsDroppedAndDoesNotRoutePhotosAway() async throws {
        let url = "http://127.0.0.1:1"
        let raw = #"{"models":[{"id":"amber-think","kind":"text","alias":false,"window":0,"decision":false}],"kinds":true,"roundhouse":true,"url":"\#(url)","checks":{"amber-think":{"at":1,"tools":"refused","json":false,"photo":"refused"}}}"#
        let decoded = try JSONDecoder().decode(ModelList.self, from: Data(raw.utf8))
        #expect(decoded.check("amber-think") == nil)
        let suite = UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        let stored = try JSONEncoder().encode([url: decoded])
        defaults.set(stored, forKey: "lists")
        let app = AppModel(store: try .temporary(), defaults: defaults)
        var settings = app.settings
        settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Stand-in")]
        settings.jobs["chat"] = JobPick(server: ModelServer.first, model: "amber-think")
        let next = ServerStates(defaults, [url])
        #expect(next[url].list?.checks?.isEmpty != false)
        #expect(next[url].list?.check("amber-think") == nil)
        let caps = Caps.of(decoded, chatModel: "amber-think")
        #expect(caps.vision && caps.tools)
        next.set(url, list: decoded)
        let refreshed = ModelList(models: decoded.models, url: url)
        next.set(url, list: refreshed)
        #expect(next[url].list?.checks?.isEmpty != false)
        _ = settings
    }

    @Test func aModelThatWritesTheCallAsTextIsMeasuredText() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") {
                if r.body.contains(#""content":"Hi""#) { return .words("Hello!") }
                return .words(#"probe_value(value="ok")"#)
            }
            if r.body.contains("image_url") { return .words("red") }
            return .words(#"{"ok": true}"#)
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "harbor-text", list: nil)
        let want = try check(try #require(cases().first { $0["name"]?.text == "writes_call_as_text" }))
        #expect(got.tools == want.tools && got.restraint == want.restraint && got.json == want.json && got.photo == want.photo)
    }

    @Test func aModelThatRefusesIsMeasuredNoAndHidesTools() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .json(400, #"{"error":{"message":"tools are not supported"}}"#) }
            if r.body.contains("image_url") { return .json(400, #"{"error":{"message":"image input is not supported"}}"#) }
            return .words("I can answer only in words.")
        }
        var row = ServerModel(id: "copper-refuse")
        row.tools = true; row.vision = true
        let list = ModelList(models: [row], url: s.url)
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "copper-refuse", list: list)
        let want = try check(try #require(cases().first { $0["name"]?.text == "refuses" }))
        #expect(got.tools == want.tools && got.json == want.json && got.photo == want.photo)
        let caps = Caps.of(list.merging(got, for: "copper-refuse"), chatModel: "copper-refuse")
        #expect(!caps.tools && !caps.research && !caps.vision)
    }

    @Test func aListThatSaysNoPhotoSkipsThePhotoRequest() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") {
                if r.body.contains(#""content":"Hi""#) { return .words("Hello!") }
                return .call("probe_value", #"{"value":"ok"}"#)
            }
            return .words(#"{"ok": true}"#)
        }
        var row = ServerModel(id: "delta-unknown")
        row.vision = false
        let list = ModelList(models: [row], url: s.url)
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "delta-unknown", list: list)
        let want = try check(try #require(cases().first { $0["name"]?.text == "server_says_no_photo" }))
        #expect(got.tools == want.tools && got.restraint == want.restraint && got.json == want.json && got.photo == want.photo)
        #expect(s.chats.count == 3 && !s.chats.contains { $0.body.contains("image_url") })
    }

    @Test func storingACheckLetsCapsUseItOverTheList() async throws {
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let url = "http://127.0.0.1:1"
        var row = ServerModel(id: "lantern-call")
        row.tools = true; row.vision = true
        let list = ModelList(models: [row], url: url)
        try app.connect(url: url, key: "k", list: list, chatModel: "lantern-call")
        #expect(app.caps.tools && app.caps.research && app.caps.vision)
        let no = try JSONDecoder().decode(ModelCheck.self, from: Data(#"{"version":3,"tools":"refused","json":false,"photo":"refused"}"#.utf8))
        app.recordCheck("lantern-call", no, on: app.settings.of(.chat))
        #expect(app.states[url].list?.check("lantern-call") == no)
        #expect(!app.caps.tools && !app.caps.research && !app.caps.vision)
        let yes = try JSONDecoder().decode(ModelCheck.self, from: Data(#"{"version":3,"tools":"yes","restraint":"yes","json":true,"photo":"yes"}"#.utf8))
        app.recordCheck("lantern-call", yes, on: app.settings.of(.chat))
        #expect(app.caps.tools && app.caps.research && app.caps.vision && app.caps.visionKnown)
        let next = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try next.connect(url: url, key: "k", list: try #require(app.states[url].list), chatModel: "lantern-call")
        #expect(next.caps.tools && next.caps.vision)
    }

    private func verifyPngStrictly(_ data: Data, width wantW: Int, height wantH: Int) throws {
        let bytes = [UInt8](data)
        let sig: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        #expect(bytes.count > 8 && Array(bytes[0..<8]) == sig)
        var pos = 8
        var idat: [UInt8] = []
        var sawEnd = false
        while pos < bytes.count {
            #expect(pos + 12 <= bytes.count)
            let len = Int(bytes[pos]) << 24 | Int(bytes[pos + 1]) << 16 | Int(bytes[pos + 2]) << 8 | Int(bytes[pos + 3])
            #expect(len >= 0 && pos + 12 + len <= bytes.count)
            let typeAndData = Array(bytes[(pos + 4)..<(pos + 8 + len)])
            let type = String(bytes: bytes[(pos + 4)..<(pos + 8)], encoding: .ascii)
            let stored = UInt32(bytes[pos + 8 + len]) << 24 | UInt32(bytes[pos + 9 + len]) << 16 | UInt32(bytes[pos + 10 + len]) << 8 | UInt32(bytes[pos + 11 + len])
            let calc = typeAndData.withUnsafeBufferPointer { buf in
                UInt32(truncatingIfNeeded: zlib.crc32(zlib.crc32(0, nil, 0), buf.baseAddress, uInt(buf.count)))
            }
            #expect(calc == stored, "CRC32 for \(type ?? "?")")
            if type == "IDAT" { idat += bytes[(pos + 8)..<(pos + 8 + len)] }
            if type == "IEND" { sawEnd = true; pos += 12 + len; break }
            pos += 12 + len
        }
        #expect(sawEnd && pos == bytes.count)
        let wantOut = wantH * (1 + wantW * 3)
        var out = [UInt8](repeating: 0, count: wantOut + 1)
        var destLen = uLongf(out.count)
        let zrc = uncompress(&out, &destLen, idat, uLong(idat.count))
        #expect(zrc == Z_OK && Int(destLen) == wantOut)
        let src = try #require(CGImageSourceCreateWithData(data as CFData, nil))
        let img = try #require(CGImageSourceCreateImageAtIndex(src, 0, nil))
        #expect(img.width == wantW && img.height == wantH)
    }
}

private extension ModelList {
    func merging(_ check: ModelCheck, for model: String) -> ModelList {
        var l = self
        l.checks = (l.checks ?? [:]).merging([model: check]) { $1 }
        return l
    }
}

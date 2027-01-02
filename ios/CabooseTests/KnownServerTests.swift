import Foundation
import Testing
@testable import Caboose

private final class Here {}
/// A file under `servers/`, the recorded answers that both apps are held to.
nonisolated func served(_ name: String) throws -> String { try String(contentsOf: servers().appending(path: name), encoding: .utf8) }
nonisolated func servers() throws -> URL { try #require(Bundle(for: Here.self).url(forResource: "servers", withExtension: nil)) }

/// One folder per server: what it sends, and in `expect.json` what Caboose must conclude. A new quirk is one new folder.
struct KnownServerTests {
    private func list(_ name: String) throws -> ModelList { try #require(ModelList.parse(Data(served("\(name)/models.json").utf8), url: "http://x")) }

    @Test func everyListIsReadAsItsServerMeansIt() throws {
        let folders = try FileManager.default.contentsOfDirectory(atPath: servers().path).sorted()
        #expect(folders.count >= 15)
        for d in folders {
            let want = try #require(JSON.parse(served("\(d)/expect.json"))), got = try list(d)
            #expect(got.kinds == (want["state"]?.text == "Full") && !got.roundhouse, "\(d)")
            let rows = (want["models"]?.items ?? []).map { o in
                ServerModel(id: o["id"]?.text ?? "", kind: o["kind"]?.text ?? "", window: o["ctx"]?.count ?? -1, tools: o["tools"]?.flag, vision: o["photos"]?.flag, strict: o["strict"]?.flag, loaded: o["loaded"]?.flag)
            }
            #expect(rows.count == got.models.count, "\(d)")
            for (w, g) in zip(rows, got.models) {
                var g = g
                g.decision = false; g.voices = nil; g.seed = nil; g.named = nil; g.wires = nil; g.price = nil; g.audio = nil; g.realtimeProbed = nil; g.ttsProbed = nil; g.llamaCpp = nil; g.ocr = nil
                #expect(g == w, "\(d)")
            }
        }
    }
    @Test func onlyAJobWhosePathIsThereIsOffered() throws {
        let l = try list("openrouter")
        #expect(l.models(for: .chat).map(\.id) == ["google/gemini-nano-banana-3", "openai/gpt-6.3-astra", "ricursiveai/ripple-65b-preview"])
        #expect(l.models(for: .images).map(\.id) == ["recraft/recraft-v2"], "its own path for pictures counts")
        #expect(l.models(for: .hear).count == 1 && l.models(for: .speak).count == 1)
        #expect(try list("lemonade").models(for: .chat).map(\.id) == ["K2-Horizon-0.9B-GGUF", "Qwen3-0.6B-GGUF", "Qwen3.5-4B-GGUF"])
        #expect(try list("mistral").models(for: .chat).map(\.id) == ["example-chat", "open-mistral-7b"])
    }
    /// The case is shared with Android.
    @Test func aModelThatOnlyChangesPicturesDoesNotDraw() throws {
        let c = try #require(JSON.parse(served("openrouter/pictures.json"))), rows = try #require(c["list"]), pictures = try #require(c["pictures"])
        let l = try #require(ModelList.parse(Data(rows.encoded.utf8), url: "http://x"))
        #expect(l.models(for: .images).map(\.id).first == "krea/k3-edit", "the list alone does not say it")
        #expect(l.drawing(pictures.encoded).models(for: .images).map(\.id) == c["draw"]?.items?.compactMap(\.text))
        #expect(l.drawing("<html>") == l)
    }
    /// The case is shared with Android: Roundhouse lists the same few parameters for every model in a cloud, without tools.
    @Test func aRoundhouseCloudRowThatStatesNoToolsLeavesThemUnknown() throws {
        let row = #"{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":1000000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"#
        func one(_ r: String) throws -> Bool? { try #require(ModelList.parse(Data(#"{"data":[\#(r)]}"#.utf8), url: "http://x")?.models.first).tools }
        #expect(try one(row) == nil)
        #expect(try one(row.replacingOccurrences(of: #""vision":true"#, with: #""tools":false,"vision":true"#)) == false, "what the gateway states wins")
    }
    /// The list of Mammouth gives names and prices only, and its first name draws.
    @Test func aNameDecidesOnlyWhereTheListSaysNothing() throws {
        let l = try list("mammouth"), chat = l.models(for: .chat).map(\.id)
        #expect(chat.count == 111 && !chat.contains { $0.hasPrefix("gpt-image") || $0.contains("embedding") } && l.models(for: .images).isEmpty)
        func kind(_ row: String) -> String? { ModelList.parse(Data(#"{"data":[\#(row)]}"#.utf8))?.models.first?.kind }
        #expect(kind(#"{"id":"gpt-image-9","type":"chat"}"#) == "text")
        let want = [
            "gpt-image-9": "image_generation", "nomic-embed-text:latest": "embedding", "openai/whisper-1": "audio", "parakeet-tdt-0.6b-v3": "audio", "gpt-4o-mini-tts": "speech", "gpt-4o-transcribe": "audio", "qwen3-reranker-8b": "rerank",
            "gemini-3-pro-image-preview": "text", "gemini-nano-banana-2.1": "text", "embedded-coder": "text", "ttsm-7b": "text", "nasr-7b": "text",
        ]
        for (id, k) in want { #expect(kind(#"{"id":"\#(id)"}"#) == k, "\(id)") }
    }
    /// The modes of Mammouth's list, in the shape LiteLLM sends. The cases are shared with Android.
    @Test func mammouthModesSetKindWiresAndContext() throws {
        let o = try vectors("models"), got = try #require(ModelList.parse(Data(o.encoded.utf8), url: "http://x"))
        let rows = Dictionary(uniqueKeysWithValues: got.models.map { ($0.id, $0) })
        let want: [String: (String, [String]?, Int)] = [
            "inv-mammouth-chat": ("text", nil, 1_047_576),
            "inv-mammouth-completion": ("text", nil, 131_072),
            "inv-mammouth-responses": ("text", [Wire.responses], 272_000),
            "inv-mammouth-image": ("image_generation", nil, 65_536),
            "gemini-3-pro-image-preview": ("image_generation", nil, 32_768),
            "inv-mammouth-embedding": ("embedding", nil, 8_192),
            "inv-mammouth-transcribe": ("audio", nil, 32_768),
            "inv-mammouth-speech": ("speech", nil, 4_096),
            "inv-mammouth-rerank": ("rerank", nil, 8_192),
            "inv-mammouth-moderation": ("safety", nil, 8_192),
            "inv-mammouth-nomode": ("text", nil, 32_768),
            "gpt-image-9": ("text", nil, 32_768),
            "inv-mammouth-context-first": ("text", nil, 4_096),
        ]
        for (id, w) in want {
            let r = try #require(rows[id]), name = Comment(rawValue: id)
            #expect(r.kind == w.0, name)
            #expect(r.wires == w.1, name)
            #expect(r.window == w.2, name)
        }
        let responses = try #require(rows["inv-mammouth-responses"])
        #expect(Wire.spoken(responses.wires) && Wire.onlyResponses(responses.wires))
    }
    /// Written before a model said whether it is loaded.
    @Test func aListThatAnOlderVersionSavedStillLoads() throws {
        let old = #"{"models":[{"id":"auto","kind":"text","alias":true,"window":60000,"vision":true,"decision":false}],"kinds":true,"roundhouse":true,"url":"http://x"}"#
        let l = try JSONDecoder().decode(ModelList.self, from: Data(old.utf8))
        #expect(l.models.first?.window == 60_000 && l.models.first?.loaded == nil)
    }
}

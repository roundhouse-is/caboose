import Foundation
import Testing
@testable import Caboose

@MainActor struct ToolsListTests {
    @Test func hidesImageClipAndReadOutWithoutBackingModels() {
        let list = ModelList(models: [ServerModel(id: "auto", tools: true)], url: "http://127.0.0.1:1")
        let caps = Caps.of(list, chatModel: "auto")
        let names = Tools.listed(caps).map(\.name)
        #expect(!names.contains("image_generate"))
        #expect(!names.contains(Clip.name))
        #expect(!names.contains(ReadOut.name))
    }

    @Test func hidesClipAndKeepsReadOutWhenPhoneSpeaks() {
        let list = ModelList(models: [ServerModel(id: "auto", tools: true)], url: "http://127.0.0.1:1")
        var caps = Caps.of(list, chatModel: "auto")
        caps.phone = true
        let names = Tools.listed(caps).map(\.name)
        #expect(!names.contains("image_generate"))
        #expect(!names.contains(Clip.name))
        #expect(names.contains(ReadOut.name))
    }

    @Test func hidesNothingBeforeModelListLoads() {
        let caps = Caps.of(nil, chatModel: "auto")
        let names = Tools.listed(caps).map(\.name)
        #expect(names.contains("image_generate"))
        #expect(names.contains(Clip.name))
        #expect(names.contains(ReadOut.name))
    }

    @Test func showsAllWhenImageAndSpeechModelsExist() {
        let list = ModelList(
            models: [
                ServerModel(id: "auto", tools: true),
                ServerModel(id: "img", kind: Job.images.kind),
                ServerModel(id: "tts", kind: Job.speak.kind),
            ],
            url: "http://127.0.0.1:1"
        )
        let caps = Caps.of(list, chatModel: "auto")
        let names = Tools.listed(caps).map(\.name)
        #expect(names.contains("image_generate"))
        #expect(names.contains(Clip.name))
        #expect(names.contains(ReadOut.name))
    }
}

import Foundation

/// Who reads an answer aloud, or listens. The server does it when it can, and the iPhone does what the server cannot.
nonisolated enum Who {
    case server, phone, system

    /// Who begins, and then who reads the rest when that one fails. Empty when nobody can speak.
    static func order(server: Bool, phone: Bool, phoneFirst: Bool) -> [Who] {
        let all = (server ? [Who.server] : []) + (phone ? [.phone] : [])
        return phoneFirst ? all.reversed() : all
    }
    static let steppedIn = "Your server could not speak. This iPhone does for now."
}

extension AppModel {
    /// Who begins now. A server that does not answer is not waited for while the iPhone can speak.
    var speakers: [Who] { Who.order(server: caps.speak, phone: phone.ready, phoneFirst: settings.phoneSpeaks || link(of: .speak) == .down) }

    /// The voice for one answer. `language` says which one a text is in. `steppedIn` hears that the server failed and the iPhone reads the rest.
    func voiceMaker(_ language: @escaping (String) -> String?, steppedIn: @escaping () -> Void) -> SpeechMaker<Sound> {
        let name = voice, order = speakers
        func ask(_ w: Who) -> @MainActor (String) async throws -> Sound {
            switch w {
            case .server: { try await self.speak($0, voice: name) }
            case .phone: { try await self.phone.speak($0, language: language($0), chosen: self.settings.phoneVoices) }
            case .system: { _ in throw ToolFault("The system recognizer does not speak.") }
            }
        }
        guard let first = order.first else { return SpeechMaker(voice: "") { _ in throw ToolFault("Neither your server nor this iPhone has a voice.") } }
        return SpeechMaker(voice: name, spare: order.dropFirst().first.map(ask), fell: { e in
            guard first == .server else { return }
            if let e = e as? ServerError, e.kind != .refused { Task { await self.refresh(self.settings.of(.speak), quiet: true) } }
            steppedIn()
        }, ask: ask(first))
    }
}

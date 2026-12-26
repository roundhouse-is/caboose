import Foundation

/// Who read a paper: what the paper page says in one line. The raw values are those of Android, for a backup. `poor` is the phone failing to
/// read a picture well.
nonisolated enum PaperReader: String, Codable, Sendable {
    case server, phone, poor
    var line: String? { switch self { case .server: "Read by your server"; case .phone: "Read on this phone"; case .poor: nil } }
}

/// Reads a picture with the server's models, when it has one that can. The picture goes nowhere else, and never when no server is set up. The
/// phone reader is the fallback, so a failure here is not an error. The same rules as `PaperServer` on Android.
nonisolated enum PaperServer {
    /// Fixed text, so that nothing of the turn or the person stands in it. Main's text request, for what the person named and PDF pages.
    static let ask = "Return the text in reading order, one line per printed line, table rows kept on one line, nothing added."
    static let wait = 90.0
    static let roleChat = "chat", roleReader = "reader"
    struct Looker: Equatable, Sendable {
        let id: String, role: String
        let reader: Bool
        init(id: String, role: String, reader: Bool? = nil) {
            self.id = id; self.role = role; self.reader = reader ?? (role == PaperServer.roleReader)
        }
    }

    /// The model that reads a picture, from what the model list states: the first whose job is reading text from pictures, else the model that
    /// chats, if the list says it reads images. Nil when there is none, or no server is set up.
    static func model(_ list: ModelList?, chat: String, server: ModelServer) -> String? {
        guard !server.url.isEmpty, !server.needsKey, let list else { return nil }
        if let m = list.models.first(where: { $0.ocr == true && $0.kind == Job.chat.kind }) { return m.id }
        return list.models.first { $0.id == chat }?.vision == true ? chat : nil
    }

    /// The model that looks at a picture: the chat model when the list says it reads images, else the model that only reads text.
    static func looker(_ list: ModelList?, chat: String, server: ModelServer) -> Looker? {
        guard !server.url.isEmpty, !server.needsKey, let list else { return nil }
        let chatSees: Bool = {
            if let check = list.check(chat), check.photoKnown { return check.vision }
            return list.models.first { $0.id == chat }?.vision == true
        }()
        if !chat.isEmpty, chatSees { return Looker(id: chat, role: roleChat, reader: list.models.first { $0.id == chat }?.ocr == true) }
        if let m = list.models.first(where: { $0.ocr == true && $0.kind == Job.chat.kind }) { return Looker(id: m.id, role: roleReader) }
        return nil
    }

    /// The words of `jpeg` by main's text request, or nil when nothing could read it: no answer in time, or an empty one.
    static func read(_ jpeg: Data, model: String, via backend: any ChatBackend, session: String = "paper-read") async -> String? {
        let msgs = [Prompt.message(.system, ask), Prompt.userPhotos("The picture.", [jpeg.base64EncodedString()])]
        let work = Task<String?, Error> {
            var said = ""
            for try await e in backend.chat(ChatRequest(model: model, messages: msgs, session: session, maxOut: 6_000, intent: "background", aside: true)) { said.collect(e) }
            return said.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        guard let text = try? await patiently(wait, work), !text.isEmpty else { return nil }
        return MailText.clean(text).trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank
    }

    /// The look of `jpeg`: a stated kind, plain text from a model that only reads, a refused picture, or could not look.
    static func look(_ jpeg: Data, looker: Looker, via backend: any ChatBackend, session: String = "paper-read") async -> PhotoLook.Outcome {
        let msgs = [Prompt.message(.system, PhotoLook.ask), Prompt.userPhotos("The picture.", [jpeg.base64EncodedString()])]
        let work = Task<String?, Error> {
            var said = ""
            for try await e in backend.chat(ChatRequest(model: looker.id, messages: msgs, session: session, maxOut: 6_000, intent: "background", aside: true)) { said.collect(e) }
            return said.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        do {
            guard let text = try await patiently(wait, work), !text.isEmpty else { return .couldNotLook }
            return PhotoLook.parse(MailText.clean(text), reader: looker.reader)
        } catch let e as ServerError where e.kind == .refused && [400, 413, 415, 422].contains(e.code) {
            return .refused(e.code)
        } catch {
            return .couldNotLook
        }
    }
}

private nonisolated extension String { var nilIfBlank: String? { isEmpty ? nil : self } }

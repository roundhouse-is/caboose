import Foundation

/// Pictures of the chat in a document. The model writes `picture:2` for the second one. It is stored with the name of its file, because the
/// number is another one once a message is deleted. The rules are those of the Android app.
nonisolated enum DocPictures {
    static let scheme = "picture:"
    /// In Markdown, in a tag and in a style.
    private static let place = Pattern(#"(\]\(\s*|(?:src|href)\s*=\s*["']?|url\(\s*["']?)picture:([^)\s"'>]+)"#, .caseInsensitive)
    /// A name cannot lead out of the folder.
    static func name(_ path: String) -> String { path.split(separator: "/").last.map(String.init) ?? "" }

    /// The files of all pictures in a chat, the oldest first.
    @MainActor static func of(_ chat: Chat) -> [String] { chat.ordered.compactMap(\.file) }

    static func settle(_ text: String, _ files: [String]) -> String {
        guard text.contains(scheme) else { return text }
        return place.each(text).reversed().reduce(text) { t, m in
            guard let n = Int(m.groups[2]), files.indices.contains(n - 1) else { return t }
            return (t as NSString).replacingCharacters(in: m.range, with: m.groups[1] + scheme + files[n - 1])
        }
    }
    /// The files that `text` shows.
    static func used(_ text: String) -> [String] { text.contains(scheme) ? place.each(text).map { name($0.groups[2]) } : [] }

    /// For the newest message: the model cannot know how the pictures are called.
    static func hint(_ count: Int) -> String {
        count == 0 ? "" : "A document can show a picture of this chat on a line of its own: " + (count == 1 ? "![what it shows](picture:1)." : "![what it shows](picture:1), up to picture:\(count).") + " In html: <img src=\"picture:1\">."
    }

    /// A picture as it is shown and leaves the app. It is drawn anew, because the file of a photo can tell where and with what it was taken.
    static func read(_ name: String, in media: URL) -> PagePicture? { (try? Data(contentsOf: media.appending(path: name))).flatMap { drawn($0, 1600) } }
    static func drawn(_ data: Data, _ most: CGFloat) -> PagePicture? {
        guard let i = Pictures.small(data, most), let c = i.cgImage else { return nil }
        let clear = ![.none, .noneSkipFirst, .noneSkipLast].contains(c.alphaInfo)
        return (clear ? i.pngData() : i.jpegData(compressionQuality: 0.85)).map { PagePicture(mime: clear ? "image/png" : "image/jpeg", bytes: $0) }
    }
    /// A web page with the pictures of the chat that it names. One that was deleted leaves a gap.
    @concurrent static func page(_ html: String, _ title: String, in media: URL) async -> PageSource {
        let gap = PagePicture(mime: "image/svg+xml", bytes: Data(base64Encoded: PageSource.nothing.split(separator: ",").last.map(String.init) ?? "") ?? Data())
        return PageSource(html: html, title: title, pictures: Dictionary(uniqueKeysWithValues: Set(used(html)).map { ($0, read($0, in: media) ?? gap) }))
    }
}

/// One picture from the web, when the person asks for it. Its site gets no cookies and is not asked again.
nonisolated enum WebPicture {
    static let most = 10_000_000
    private static let none = ToolFault("There is no picture at this address.")
    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieStorage = nil; c.urlCache = nil; c.timeoutIntervalForResource = 30
        c.httpAdditionalHeaders = ["User-Agent": "Mozilla/5.0", "Accept": "image/*"]
        return URLSession(configuration: c)
    }()

    @concurrent static func fetch(_ address: String, most: Int = most) async throws -> Data {
        guard let url = URL(string: address), ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil else { throw none }
        var data = Data()
        do {
            let (bytes, resp) = try await session.bytes(from: url)
            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { throw none }
            for try await b in bytes { data.append(b); if data.count > most { throw ToolFault("This picture is too large.") } }
        } catch let e as ToolFault { throw e } catch {
            try Task.checkCancellation()
            throw ToolFault("This address cannot be reached.")
        }
        return data
    }
    /// Drawn anew, without whatever else was in the file from the web.
    @concurrent static func load(_ address: String) async throws -> PagePicture {
        guard let p = DocPictures.drawn(try await fetch(address), 2048) else { throw none }
        return p
    }
    /// `text` with the loaded file in the place of `address`.
    static func put(_ text: String, _ address: String, _ name: String) -> String {
        Pattern(#"(!\[[^\]]*\]\(\s*)<?"# + NSRegularExpression.escapedPattern(for: address) + #">?(?=[\s)])"#).replacing(text, with: "$1\(DocPictures.scheme)\(name)")
    }
}

extension Store {
    /// Loads a picture from the web and puts it into the newest version. Returns what went wrong.
    func load(_ address: String, into d: Document) async -> String? {
        do {
            let p = try await WebPicture.load(address)
            // The document may have been deleted or changed meanwhile.
            guard let chat = d.chat, let v = d.newest else { return nil }
            let name = try keep(p.bytes, as: p.mime == "image/png" ? "png" : "jpg", for: chat)
            v.text = WebPicture.put(v.text, address, name)
            try context.save()
            return nil
        } catch is CancellationError { return nil } catch let e as ToolFault { return e.errorDescription } catch { return "It could not be saved." }
    }
    /// Pictures from the web are in no message. They go when no document of their chat shows them.
    func removeLoaded(_ chat: UUID, still used: [Document]) {
        let keep = Set(used.flatMap(\.versions).flatMap { DocPictures.used($0.text) }), all = (try? FileManager.default.contentsOfDirectory(atPath: media.path)) ?? []
        removeMedia(all.filter { $0.hasPrefix(chat.uuidString) && !keep.contains($0) })
    }
}

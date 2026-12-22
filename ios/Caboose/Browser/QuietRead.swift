import Foundation

/// The first look at a page. `browser_open` reads it without the browser or its sign-ins when it can, and the browser comes only to sign in,
/// click or type, or when reading is not enough. A page that was only read gets a read card in chat.
enum QuietRead {
    nonisolated static let READ = "Read only: "
    nonisolated static let NOT_YET = "Nothing was clicked or typed: the page was not open in the browser. It is open now. Use a number from this list.\n"

    private static let THEN = "the page was read without opening it and without the user's sign-ins. Answer from the text. Only to sign in, click or type there, or when the text says too little, call browser_read: it opens the page in the browser, asks the user about the site where needed, and numbers what can be used."

    private struct Later {
        var reply: UUID
        var asked: String
        var url: String
        var privateTask: Bool
    }
    private static var later: [String: Later] = [:]

    /// A new reply in `chat` starts afresh; the address of an earlier quiet read is not opened by its tools.
    static func forget(_ chat: String) { later.removeValue(forKey: chat) }

    /// Null when only the browser can show this page or answer the request.
    static func open(_ raw: String, _ c: ToolContext, privateTask: Bool = false) async throws -> String? {
        let target = try BrowserUrl.check(raw)
        let url = target.absoluteString
        let priv = privateTask || c.privateByDefault
        let key = c.chat.uuidString
        func fallback() -> String? {
            later.removeValue(forKey: key)
            return nil
        }
        guard c.mayQuietRead, !c.browserInUse(), !again(key, c.reply, url) else { return fallback() }
        let host = target.host?.lowercased() ?? ""
        if !priv, await c.knowsCookies(host) { return fallback() }
        let page: Web.Page
        do {
            page = try await c.quietPage(url)
        } catch let e as PageAnswered where [401, 403, 429, 503].contains(e.status) {
            return fallback()
        } catch is PageUnread {
            return fallback()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            c.onReadPage(.failed(url, detail: error.told(""), privateTask: priv))
            throw error
        }
        if page.signIn || (page.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !page.cut) { return fallback() }
        let final = page.url.isEmpty ? url : page.url
        later[key] = Later(reply: c.reply, asked: url, url: final, privateTask: priv)
        c.onReadPage(.done(page, readBy: PageReading.sourceLine(page.readBy), privateTask: priv))
        return READ + THEN + "\n" + PageText.wrap(final, page.title, page.text, [])
    }

    /// A second call for the same address in one reply wants more than the text it has.
    private static func again(_ key: String, _ reply: UUID, _ url: String) -> Bool {
        guard let l = later[key] else { return false }
        return l.reply == reply && (l.asked == url || l.url == url)
    }

    /// Opens the page this reply has only read so far, with the site question of the browser. Null when there is none.
    static func turnTo(_ c: ToolContext) async throws -> String? {
        guard let l = later.removeValue(forKey: c.chat.uuidString) else { return nil }
        guard let t = c.browser() else { return nil }
        return try await t.open(l.url, private: l.privateTask || c.privateByDefault)
    }
}

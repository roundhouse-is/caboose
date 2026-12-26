import Foundation

/// A whole span of a mailbox, read gently: every pass is one sign-in and one connection, in small steps with a pause between them. What a step
/// gave is the caller's to keep, so a pass that breaks off loses one step. A step that answers false ends the pass. The same as `MailSpan` of
/// the Android app.
enum MailSpan {
    /// Between two steps, in milliseconds. A year of mail is a few minutes of small requests and never a flood.
    static let pauseMs = 200
    nonisolated static let heads = "HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID IN-REPLY-TO REFERENCES LIST-ID LIST-UNSUBSCRIBE AUTHENTICATION-RESULTS RESENT-FROM CONTENT-TYPE)"

    static func steps(_ uids: [Int], _ plan: ReadPlan.Batcher, most: Int, pause: () async throws -> Void, fetch: ([Int]) async throws -> [Mail], step: ([Int], [Mail], Int) async throws -> Bool) async throws {
        var pending = uids, plan = plan
        while !pending.isEmpty {
            try Task.checkCancellation()
            let batch = Array(plan.next(pending).prefix(most)), got = try await fetch(batch)
            plan.onGood()
            pending.removeFirst(batch.count)
            guard try await step(batch, got, pending.count) else { return }
            if !pending.isEmpty { try await pause() }
        }
    }
}

/// One connection of a mailbox that stays open while many mails are asked for, see `MailBackend.session`.
nonisolated final class OpenMailbox: MailBackend, @unchecked Sendable {
    private let client: ImapClient, server: MailServer
    /// The name of all mail and its UIDVALIDITY, once it was opened.
    private var all: String?, at = "", validity = 0
    init(_ client: ImapClient, _ server: MailServer) { self.client = client; self.server = server }

    private func enter(_ whole: Bool) async throws {
        if whole, all == nil { all = try await client.special("\\All", or: "INBOX") }
        let name = whole ? all ?? "INBOX" : "INBOX"
        if name != at { validity = try await client.examine(name); at = name }
    }
    @concurrent func uids(_ criteria: String) async throws -> (validity: Int, uids: [Int]) {
        try await enter(true)
        return (validity, try await client.search(criteria).sorted(by: >))
    }
    @concurrent func heads(_ uids: [Int]) async throws -> [Mail] {
        try await enter(true)
        return try await client.fetch(uids, part: MailSpan.heads).map(Mail.init)
    }
    @concurrent func found(_ criteria: String, dates: Bool) async throws -> MailsFound {
        try await enter(true)
        let uids = try await client.search(criteria).sorted(by: >), came = dates ? try await client.arrivals(uids) : [:]
        return MailsFound(mails: uids.map { ($0, came[$0]) }, inboxOnly: at == "INBOX")
    }
    @concurrent func rows(_ uids: [Int]) async throws -> [Mail] {
        try await enter(true)
        return try await client.rows(uids).map { f, files in var m = Mail(f); m.parsed.attachments = files; return m }
    }
    @concurrent func starts(_ uids: [Int]) async throws -> [Mail] {
        try await enter(true)
        return try await client.fetch(uids, most: 30_000).map(Mail.init)
    }
    @concurrent func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail] {
        try await enter(all)
        return try await MailServer.list(client, criteria, limit)
    }
    @concurrent func get(all: Bool, _ uid: Int) async throws -> Mail? {
        try await enter(all)
        return try await MailServer.get(client, uid)
    }
    @concurrent func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? {
        guard !a.part.isEmpty else { return nil }
        try await enter(all)
        return try await MailServer.file(client, uid, a)
    }
    func saveDraft(_ raw: Data) async throws { try await server.saveDraft(raw) }
    func send(_ to: [String], _ raw: Data) async throws { try await server.send(to, raw) }
}

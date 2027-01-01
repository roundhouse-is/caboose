import UIKit

/// The files whose words go with the next message. It moves along with the draft, also while one is being read.
@Observable final class FileDrafts {
    struct Draft: Identifiable {
        let id = UUID(); let name: String; var text: FileText; var pictures: [Data] = []
        /// The payment codes on its pages, because the file itself is not kept.
        var codes: [String] = []
        /// The file while it waits beside the text box, where one tap can make it a card. It is in no message.
        var pdf: Data?
        /// The Message-ID of a picked mail: two mailboxes can have the same one.
        var from = ""
        /// Owner decision 4: per-attachment Redact toggle, default OFF.
        var redact = false
        /// As it goes to a chat model that `sees` or not. Another one can be chosen until it is sent.
        func seen(_ sees: Bool) -> Draft { var d = self; if !sees { d.text.shown = []; d.pictures = [] }; return d }
    }
    @ObservationIgnored var onChange: (() -> Void)?
    private(set) var all: [Draft] = [] { didSet { onChange?() } }
    /// What is being read now, with the page when that is known.
    private(set) var reading: String?
    /// Why the last one is not there.
    private(set) var problem: String?
    @ObservationIgnored private var work: Task<Void, Never>?
    var isEmpty: Bool { all.isEmpty }
    /// Those that the person attached by themselves. A mail and all that came with it do not count for `FileMessage.most`.
    var own: [Draft] { all.filter { $0.text.mail == nil } }

    /// Reads files one after the other. `mine` are copies, each in a folder of its own, that go when they were read, `taken` the names that the chat has.
    /// `sees` is whether the chat model reads pictures.
    func add(_ urls: [URL], mine: Bool = false, sees: Bool, eye: (@Sendable (Data) async -> String?)? = nil, taken: [String] = []) {
        guard !urls.isEmpty else { return }
        let before = work
        problem = nil
        reading = "Reading \(FileMessage.name(urls[0].lastPathComponent))"
        work = Task { await before?.value; await read(urls, mine: mine, sees: sees, eye: eye, taken: taken) }
    }
    /// Photographed pages as one file. `photo` gives a page when its turn comes, because all of them at once can fill the memory. It counts
    /// as being read from the first moment, so a message does not go out without it.
    func add(pages: Int, sees: Bool, eye: (@Sendable (Data) async -> String?)? = nil, taken: [String] = [], _ photo: @escaping (Int) -> UIImage) {
        let before = work, name = pages == 1 ? "Page.pdf" : "Pages.pdf"
        problem = nil; reading = "Reading \(name)"
        work = Task {
            await before?.value
            reading = "Reading \(name)"
            var small: [Data] = []
            for i in 0..<pages where !Task.isCancelled { if let d = await PhotoPages.small(photo(i)) { small.append(d) } }
            let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/\(name)")
            guard !Task.isCancelled, small.count == pages, let pdf = await PhotoPages.pdf(small), (try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)) != nil,
                  (try? pdf.write(to: file, options: .completeFileProtectionUnlessOpen)) != nil else {
                if !Task.isCancelled { problem = "The photos could not be read. Try again." }
                reading = nil
                return
            }
            await read([file], mine: true, sees: sees, eye: eye, taken: taken)
        }
    }
    private func read(_ urls: [URL], mine: Bool, sees: Bool, eye: (@Sendable (Data) async -> String?)?, taken: [String]) async {
        for url in urls {
            let open = !mine && url.startAccessingSecurityScopedResource()
            defer { if open { url.stopAccessingSecurityScopedResource() }; if mine { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) } }
            let name = FileMessage.name(url.lastPathComponent)
            guard !Task.isCancelled else { continue }
            guard own.count < FileMessage.most else { problem = "One message takes \(FileMessage.most) files. \(name) was left out."; continue }
            reading = "Reading \(name)"
            do {
                let got = try await FileReader.read(url, as: name, sees: sees, eye: eye) { page, of in await MainActor.run { self.reading = "Reading \(name), page \(page) of \(of)" } }
                let pdf = FileReader.kind(url) == .pdf ? (try? Data(contentsOf: url)).map { PdfMetadata.strip($0, keepTitle: false) } : nil, codes = if let pdf { await BillEye.codes(of: pdf, most: BillEye.mostInChat) } else { [String]() }
                try Task.checkCancellation()
                all.append(Draft(name: FileMessage.unused(name, all.map(\.name) + taken), text: got.text, pictures: got.pictures, codes: codes, pdf: pdf))
            } catch is CancellationError {} catch { problem = (error as? ToolFault)?.errorDescription ?? "\(name) could not be read." }
        }
        reading = nil
    }
    /// Adds the picked `mails` with the files that came with them. What cannot go along is named in the mail itself. `skip` are the files that the
    /// person left out. `pictures` is how many more go with the message.
    func add(mails: [(box: Int, mail: Mail)], skip: MailPickView.Skip, sees: Bool, pictures: Int, eye: (@Sendable (Data) async -> String?)? = nil, taken: [String] = [], file: @escaping (Int, Mail, Parsed.Attachment) async throws -> Data?) {
        let mails = MailPick.once(mails, had: froms), before = work
        guard !mails.isEmpty else { return }
        problem = nil; reading = "Reading \(MailPick.mails(mails.count))"
        work = Task {
            await before?.value
            defer { reading = nil }
            var room = pictures - all.filter { $0.text.mail == .mail }.reduce(0) { $0 + $1.pictures.count }, short: [String] = []
            for m in mails {
                var got: [Draft] = [], names: [String] = [], shown: [Data] = [], left: [(String, String)] = []
                for a in MailPick.files(m.mail.parsed.attachments) {
                    guard !Task.isCancelled else { return }
                    let name = MailFile.named(a)
                    if skip.contains(MailPickView.key(m.box, m.mail.uid, a)) { left.append((name, ChatMail.leftOut)); continue }
                    if let no = MailFile.refusal(name, a.size) { left.append((name, no)); short.append(no); continue }
                    reading = "Reading \(name)"
                    do {
                        let picture = MailFile.isPicture(name)
                        if picture, !sees { throw ToolFault("\(name): This model cannot look at pictures.") }
                        if picture, room <= 0 { throw ToolFault("\(name): No more pictures fit into this message.") }
                        guard let d = try await file(m.box, m.mail, a), !d.isEmpty else { throw ToolFault("\(name) could not be loaded.") }
                        if picture {
                            guard let small = await Pictures.photo(d) else { throw ToolFault("\(name) could not be opened.") }
                            shown.append(small); room -= 1; names.append(name); continue
                        }
                        let r = try await MailFile.load(d, as: name, sees: sees && room > 0, eye: eye) { page, of in await MainActor.run { self.reading = "Reading \(name), page \(page) of \(of)" } }
                        var one = Draft(name: FileMessage.unused(name, (all + got).map(\.name) + taken), text: r.text, pictures: Array(r.pictures.prefix(max(room, 0))), codes: r.codes, pdf: r.pdf)
                        one.text.mail = .with; one.text.shown = Array(one.text.shown.prefix(one.pictures.count)); room -= one.pictures.count
                        got.append(one); names.append(one.name)
                    } catch is CancellationError { return } catch { let why = (error as? ToolFault)?.errorDescription ?? "\(name) could not be loaded."; left.append((name, why)); short.append(why) }
                }
                guard !Task.isCancelled else { return }
                all.append(Draft(name: FileMessage.unused(FileMessage.name(ChatMail.subject(m.mail)), all.map(\.name) + got.map(\.name) + taken), text: ChatMail.text(m.mail, id: m.mail.ref(m.box), files: names, left: left, .current), pictures: shown))
                all[all.count - 1].from = m.mail.id
                all += got
            }
            if !short.isEmpty { problem = "Not with your message: " + short.prefix(2).joined(separator: " ") + (short.count > 2 ? " And \(short.count - 2) more." : "") }
        }
    }
    /// The Message-IDs of the mails that wait.
    var froms: Set<String> { Set(all.map(\.from).filter { !$0.isBlank }) }
    /// The mail `d` with all that came with it.
    func together(_ d: Draft) -> [Draft] { guard let i = all.firstIndex(where: { $0.id == d.id }) else { return [] }; return [all[i]] + all[(i + 1)...].prefix { $0.text.mail == .with } }
    func remove(mail d: Draft) { let gone = Set(together(d).map(\.id)); all.removeAll { gone.contains($0.id) } }
    /// A long text as a card. False when there is no place for it.
    func paste(_ text: String, taken: [String] = []) -> Bool {
        guard own.count < FileMessage.most else { return false }
        all.append(Draft(name: FileMessage.unused(Paste.title(text), all.map(\.name) + taken), text: Paste.file(text)))
        return true
    }
    /// The card after its text was changed. One without a word goes.
    func change(_ d: Draft, to text: String) {
        guard let i = all.firstIndex(where: { $0.id == d.id }), Paste.text(d.text) != text else { return }
        if text.isBlank { all.remove(at: i) } else { all[i].text = Paste.file(text) }
    }
    /// Takes back files that turned out to be a bill with a card of its own.
    func leave(_ names: Set<String>) {
        work?.cancel(); reading = nil
        all.removeAll { names.contains($0.name) }
    }
    func stop() { work?.cancel() }
    func remove(_ d: Draft) { all.removeAll { $0.id == d.id } }
    /// Sets the per-attachment Redact toggle (owner decision 4: default OFF).
    func setRedact(_ id: UUID, _ on: Bool) {
        guard let i = all.firstIndex(where: { $0.id == id }) else { return }
        all[i].redact = on
    }
    /// Clears the per-attachment Redact toggle on all waiting drafts.
    func clearRedact() {
        for i in all.indices where all[i].redact { all[i].redact = false }
    }
    /// Replaces the waiting files with a restored draft.
    func replace(_ drafts: [Draft]) { all = drafts; problem = nil }
    /// The files for a message that goes out. Nothing stays.
    func take() -> [Draft] { defer { all = []; problem = nil }; return all }
}

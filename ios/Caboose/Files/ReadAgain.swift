import Foundation

extension PaperWords {
    /// What the person is told when a new read got nothing better.
    static let keptWords = "It could not be read again, so the words stay as they were."
    static let fileGone = "The file is not on this iPhone, so it cannot be read again."
}

/// Reading a kept file or picture again, with the best reader of now: the server's model first, else the phone, and a read that is poor or
/// empty changes nothing. The same rules as a paper of a folder, see `FolderFiles.words`.
extension AppModel {
    /// The PDF of an attached file, read again. The pages that were read from a picture get the new words when they are not poor; the others
    /// keep theirs, and so does what went out with the message. Gives what the person is told, or nil when the new words are in.
    func readAgain(_ f: Attached) async -> String? {
        let url = store.media.appending(path: f.original)
        guard !f.original.isEmpty, FileManager.default.fileExists(atPath: url.path) else { return PaperWords.fileGone }
        guard let old = f.text, let got = try? await FileReader.read(url, as: f.name, sees: nil, eye: pageEye(), step: { _, _ in }),
              let new = old.refilled(by: got.text, reader: got.text.by ?? .phone) else { return PaperWords.keptWords }
        if !old.parts.allSatisfy(\.isBlank) { store.privates.reread(url, f.words, new.data) }
        f.words = new.data; f.status = new.status; store.privates.know(f)
        try? store.context.save()
        return nil
    }

    /// What was read of the picture `file`, with who read it. Nil before it was read.
    func words(ofPicture file: String) -> FileText? { store.data(Store.words(of: file)).flatMap { FileText($0) } }

    /// Reads the picture `file` of a chat, or again. Gives what the person is told, or nil when the words are in.
    func read(picture file: String) async -> String? {
        let url = store.media.appending(path: file)
        guard FileManager.default.fileExists(atPath: url.path) else { return PaperWords.fileGone }
        let said = await FolderFiles.words(url, PaperFile(name: file, kind: "image/jpeg", size: 0), eye: pageEye())
        guard !said.text.isEmpty, let by = said.by, by != .poor else { return PaperWords.keptWords }
        var t = FileText(lines: said.text); t.by = by
        do { try t.data.write(to: store.media.appending(path: Store.words(of: file)), options: .atomic) } catch { return PaperWords.keptWords }
        return nil
    }
}

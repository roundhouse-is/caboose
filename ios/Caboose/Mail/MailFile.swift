import Foundation
import UniformTypeIdentifiers

/// The words of one attachment of a mail. The reader for attached files does the work, on the phone, and the file is gone once it is read.
nonisolated enum MailFile {
    static let most = 25 << 20

    private static let programs: Set = ["exe", "msi", "com", "scr", "pif", "bat", "cmd", "ps1", "psm1", "vbs", "vbe", "js", "jse", "mjs", "wsf", "hta", "jar", "sh", "bash", "zsh", "command", "app", "apk", "aab", "ipa", "deb", "rpm", "dll", "lnk", "reg", "scpt", "pkg"]
    private static let archives: Set = ["zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "dmg", "img", "cab"]

    /// Why it is not even loaded, by its name and its size.
    static func refusal(_ name: String, _ size: Int) -> String? {
        let end = (name as NSString).pathExtension.lowercased(), type = UTType(filenameExtension: end)
        func fits(_ t: UTType) -> Bool { type?.conforms(to: t) == true }
        if programs.contains(end) || fits(.executable) || fits(.script) || fits(.application) { return "\(name) is a program. Caboose opens no programs from mail." }
        if archives.contains(end) || fits(.archive) || fits(.diskImage) { return "\(name) is an archive. Caboose opens no archives from mail. The sender can attach the files one by one." }
        if size > most { return "\(name) has \(size / (1 << 20)) MB. Caboose opens attachments of up to 25 MB." }
        return picture(type) || FileReader.kind(URL(filePath: "/\(name)")) != nil ? nil : FileReader.refusal(name).replacing(" and attach that", with: "")
    }
    private static func picture(_ t: UTType?) -> Bool { t?.conforms(to: .image) == true && t != .svg }
    /// The name with an ending, which tells how it is read. Some mails only say what kind it is.
    static func named(_ a: Parsed.Attachment) -> String {
        let name = FileMessage.name(a.name)
        guard (name as NSString).pathExtension.isEmpty, let end = UTType(mimeType: a.type)?.preferredFilenameExtension else { return name }
        return "\(name).\(end)"
    }

    static func isPicture(_ name: String) -> Bool { picture(UTType(filenameExtension: (name as NSString).pathExtension)) }
    /// A name says what a file claims to be. Plain text has no zeros, unless it is marked as the kind that does.
    private static func honest(_ d: Data, _ name: String) throws {
        if [.text, .web].contains(FileReader.kind(URL(filePath: "/\(name)"))), d.starts(with: Data("#!".utf8)) || d.prefix(512).contains(0) && !d.starts(with: [0xFF, 0xFE]) && !d.starts(with: [0xFE, 0xFF]) {
            throw ToolFault("\(name) is not the text that its name says. Caboose did not open it.")
        }
    }
    @concurrent static func read(_ d: Data, as name: String) async throws -> FileText {
        if let no = refusal(name, d.count) { throw ToolFault(no) }
        let shown = picture(UTType(filenameExtension: (name as NSString).pathExtension))
        if !shown { try honest(d, name) }
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appending(path: shown ? "photo.pdf" : "file.\((name as NSString).pathExtension)")
        var bytes: Data? = d
        if shown { bytes = if let photo = await PhotoPages.small(d) { await PhotoPages.pdf([photo]) } else { nil } }
        guard let bytes else { throw ToolFault("\(name) could not be opened.") }
        try bytes.write(to: file, options: .completeFileProtectionUnlessOpen)
        return try await FileReader.read(file, as: name, sees: nil) { _, _ in }.text
    }
}

nonisolated extension MailFile {
    /// One file of a mail for a message: its words, the pages that go as pictures, the payment codes on them, and a PDF itself.
    @concurrent static func load(_ d: Data, as name: String, sees: Bool, eye: (@Sendable (Data) async -> String?)?, step: @escaping @Sendable (Int, Int) async -> Void) async throws -> (text: FileText, pictures: [Data], codes: [String], pdf: Data?) {
        try honest(d, name)
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appending(path: "file.\((name as NSString).pathExtension)")
        try d.write(to: file, options: .completeFileProtectionUnlessOpen)
        let got = try await FileReader.read(file, as: name, sees: sees, eye: eye, step: step), pdf = FileReader.kind(file) == .pdf ? PdfMetadata.strip(d, keepTitle: false) : nil
        return (got.text, got.pictures, pdf == nil ? [] : await BillEye.codes(of: d, most: BillEye.mostInChat), pdf)
    }
}

/// The attachments that were opened last, so that their other pages are not loaded again, and the card of a letter can look at the paper
/// itself. They are only in memory.
final class OpenedFile {
    private static let most = 4
    private var all: [(id: MailId, part: String, text: FileText, name: String, data: Data)] = []
    func callAsFunction(_ id: MailId, _ part: String) -> FileText? { all.first { $0.id == id && $0.part == part }?.text }
    func keep(_ id: MailId, _ part: String, _ text: FileText, _ name: String, _ data: Data) { all = all.suffix(Self.most - 1) + [(id, part, text, name, data)] }
    func forget() { all = [] }
    /// The newest of this name, as it came.
    func paper(_ name: String) -> (text: FileText, data: Data)? { all.last { $0.name.lowercased() == name.lowercased() }.map { ($0.text, $0.data) } }
}

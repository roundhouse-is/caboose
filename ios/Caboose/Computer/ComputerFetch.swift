import CryptoKit
import Foundation
import ImageIO
import Network
import PDFKit

/// What holds for a file that comes from a computer. The Android app has the same rules, held by `computer/files.json`.
nonisolated enum ComputerFileRules {
    /// On mobile data a file with more than this is asked about first.
    static let large: Int64 = 20 << 20
    /// What stays free on the phone beside the file.
    static let spare: Int64 = 20 << 20
    /// The most of a text that is shown.
    static let shown = 200_000
    /// In bytes. Most systems end at 255, and a number may come behind the name.
    private static let longest = 200

    enum Kind: String, Sendable {
        case picture = "Picture", pdf = "Pdf", text = "Text"
        /// Nothing in the app shows it.
        case other = "Other"
    }

    /// The name of a file on this phone: the last part of what the computer said, as it is but for what leads elsewhere, cannot be seen or turns it
    /// around. A dot at its beginning stays.
    static func name(_ given: String) -> String {
        // Cleaned first, because a sign that nobody sees can stand between the others. And sign by sign, not letter by letter: Swift takes a "/" and
        // a mark after it for one letter, which is no "/".
        let last = ComputerText.clean(given, given.unicodeScalars.count + 1).unicodeScalars.split { $0 == "/" || $0 == "\\" }.last { !$0.allSatisfy { $0 == " " } }
        let clean = String.UnicodeScalarView((last ?? .init()).drop(while: isNothing))
        // Of dots alone a name is a folder, or looks like one.
        if clean.allSatisfy({ $0 == "." || isNothing($0) }) { return "File" }
        if String(clean).utf8.count <= longest { return String(clean) }
        let end = ending(clean)
        var out = String.UnicodeScalarView(), room = longest - String(end).utf8.count - "\u{2026}".utf8.count
        for u in clean[..<end.startIndex] { room -= UTF8.width(u); if room < 0 { break }; out.append(u) }
        while out.last == " " { out.removeLast() }
        return String(out) + "\u{2026}" + String(end)
    }
    /// A mark belongs to the letter before it, and at the beginning of a name that is the "/" of its path.
    private static func isNothing(_ u: Unicode.Scalar) -> Bool {
        switch u.properties.generalCategory {
        case .nonspacingMark, .enclosingMark, .spacingMark: true
        default: u == " " || u == "\u{200C}" || u == "\u{200D}"
        }
    }
    /// With its dot, or empty.
    private static func ending(_ name: String.UnicodeScalarView) -> Substring.UnicodeScalarView {
        guard let i = name.lastIndex(of: "."), i > name.startIndex, (2...11).contains(name[i...].count) else { return name[name.endIndex...] }
        return name[i...]
    }

    /// Where `name` lies in `folder`. It throws when that is anywhere else, so nothing is written or deleted there, whatever the name holds.
    static func place(_ name: String, in folder: URL) throws -> URL {
        let to = folder.appending(component: name, directoryHint: .notDirectory), slash = UInt8(ascii: "/")
        var home = Array(folder.path(percentEncoded: false).utf8)
        while home.last == slash { home.removeLast() }
        home.append(slash)
        let path = Array(to.path(percentEncoded: false).utf8), rest = path.dropFirst(home.count)
        guard path.starts(with: home), !rest.isEmpty, !rest.contains(slash), !rest.elementsEqual(".".utf8), !rest.elementsEqual("..".utf8) else { throw CocoaError(.fileWriteInvalidFileName) }
        return to
    }

    /// By what is in it, because the ending is only a part of the name. `head` is the beginning of the file.
    static func kind(_ head: Data) -> Kind {
        let b = [UInt8](head)
        func at(_ i: Int, _ s: [UInt8]) -> Bool { b.count >= i + s.count && Array(b[i..<i + s.count]) == s }
        func at(_ i: Int, _ s: String) -> Bool { at(i, Array(s.utf8)) }
        if at(0, "%PDF-") { return .pdf }
        if at(0, [0xFF, 0xD8, 0xFF]) || at(0, [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) || at(0, "GIF8") || at(0, "RIFF") && at(8, "WEBP") { return .picture }
        if at(4, "ftyp"), ["heic", "heix", "mif1", "msf1", "avif"].contains(where: { at(8, $0) }) { return .picture }
        if at(0, "{\\rtf") { return .other }
        if at(0, [0xFF, 0xFE]) || at(0, [0xFE, 0xFF]) { return .text }
        return b.contains { $0 <= 8 || (14...31).contains($0) && $0 != 27 || $0 == 127 } ? .other : .text
    }

    /// The words of a text of which `bytes` are the beginning. When it was `cut`, half a letter at the end goes.
    static func text(_ bytes: Data, cut: Bool) -> String {
        guard cut else { return FileReader.decode(bytes) }
        if bytes.starts(with: [0xFF, 0xFE]) || bytes.starts(with: [0xFE, 0xFF]) { return FileReader.decode(bytes.prefix(bytes.count / 2 * 2)) }
        var whole = bytes[...], off = 0
        while off < 3, let last = whole.last, last & 0xC0 == 0x80 { whole.removeLast(); off += 1 }
        if let last = whole.last, last & 0xC0 == 0xC0 { whole.removeLast() }
        return FileReader.decode(Data(whole))
    }

    /// The name under which the reader of attached files takes it, which goes by the ending. Nil when it cannot read it.
    static func asked(_ name: String, _ kind: Kind) -> String? {
        let reads = FileReader.kind(URL(filePath: "/\(name)"))
        return switch (kind, reads) {
        case (.picture, _), (.pdf, .pdf?), (.text, .text?), (.text, .web?): name
        case (.pdf, _): name + ".pdf"
        case (.text, _): name + ".txt"
        case (.other, .word?), (.other, .open?), (.other, .sheet?), (.other, .rich?): name
        case (.other, _): nil
        }
    }
}

/// One file on its way, in a folder of its own in the cache, away from the main actor. What throws here is the disk of this phone, and never the line.
actor ComputerPart {
    private let dir: URL
    private var part: URL { dir.appending(path: "part") }
    /// The folder of the whole file.
    private var whole: URL { dir.appending(path: "file") }
    private var out: FileHandle?

    init(_ dir: URL) { self.dir = dir }
    private nonisolated static var home: URL { URL.cachesDirectory.appending(path: "computer") }
    nonisolated static func new() -> ComputerPart { ComputerPart(home.appending(path: UUID().uuidString)) }
    /// What an app that was ended in the middle left behind.
    nonisolated static func clear() { try? FileManager.default.removeItem(at: home) }

    var size: Int64 { ((try? FileManager.default.attributesOfItem(atPath: part.path(percentEncoded: false)))?[.size] as? Int64) ?? 0 }

    func open() throws {
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let path = part.path(percentEncoded: false)
        if !FileManager.default.fileExists(atPath: path), !FileManager.default.createFile(atPath: path, contents: nil, attributes: [.protectionKey: FileProtectionType.completeUnlessOpen]) { throw CocoaError(.fileWriteUnknown) }
        out = try FileHandle(forWritingTo: part)
        try out?.seekToEnd()
    }
    func add(_ piece: Data) throws { try out?.write(contentsOf: piece) }
    func close() { try? out?.close(); out = nil }
    func drop() { close(); try? FileManager.default.removeItem(at: part) }
    func clear() { close(); try? FileManager.default.removeItem(at: dir) }

    func sum() throws -> String {
        let h = try FileHandle(forReadingFrom: part)
        defer { try? h.close() }
        var sha = SHA256()
        while let piece = try h.read(upToCount: 1 << 20), !piece.isEmpty { sha.update(data: piece) }
        return sha.finalize().map { String(format: "%02x", $0) }.joined()
    }

    /// The whole file under its name, and what shows it.
    func done(_ name: String) throws -> (URL, ComputerFileRules.Kind) {
        let to = try ComputerFileRules.place(name, in: whole)
        try FileManager.default.createDirectory(at: whole, withIntermediateDirectories: true)
        try FileManager.default.moveItem(at: part, to: to)
        let kind = ComputerFileRules.kind(try Self.head(to, 4096))
        return (to, Self.opens(to, kind) ? kind : .other)
    }

    /// A copy of the whole file, which the system takes into Files. It goes with the page when it is not taken.
    func copyForFiles(_ name: String) throws -> URL {
        let folder = dir.appending(path: "files"), from = try ComputerFileRules.place(name, in: whole), to = try ComputerFileRules.place(name, in: folder)
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try FileManager.default.copyItem(at: from, to: to)
        return to
    }

    nonisolated static func head(_ file: URL, _ most: Int) throws -> Data {
        let h = try FileHandle(forReadingFrom: file)
        defer { try? h.close() }
        return try h.read(upToCount: most) ?? Data()
    }
    /// Whether the app can really open it, so that a broken one is not shown as an empty page.
    private nonisolated static func opens(_ file: URL, _ kind: ComputerFileRules.Kind) -> Bool {
        switch kind {
        case .picture:
            guard let s = CGImageSourceCreateWithURL(file as CFURL, nil), let p = CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any] else { return false }
            return (p[kCGImagePropertyPixelWidth] as? Int ?? 0) > 0
        case .pdf: return PDFDocument(url: file).map { $0.isLocked || $0.pageCount > 0 } ?? false
        case .text, .other: return true
        }
    }
}

/// One file of a computer on its way to this phone, for as long as its page is open. Nothing is shown before all of it is here and fits the sum that
/// the computer named. A part stays while the page is open, and goes on only when the file there is still the same.
@Observable final class ComputerFetch {
    enum Step: Equatable {
        case asking
        /// It is large, this phone is on mobile data, and the person has not said yes.
        case mobile(Int64)
        case going(Int64, of: Int64)
        case here(URL, ComputerFileRules.Kind, bytes: Int64)
        case not(Why)
    }
    enum Why: Equatable {
        /// The computer said so, or did not say anything.
        case there(ComputerDesk.Said)
        case brokeOff(Int64, of: Int64)
        case noSpaceHere(Int64)
        case damaged
        /// This phone could not write it down, and not for want of space.
        case notWritten
        var again: Bool { if case .there(let said) = self { said.again } else { true } }
    }

    let name: String
    private(set) var step = Step.asking
    private let item: ComputerItem, ask: () async -> ComputerDesk.Said, bytes: (ComputerId, Int64, @escaping @MainActor (Data) async throws -> Void) async -> ComputerDesk.Said
    /// What the computer says of a pause, asked when the bytes end too early.
    private let paused: () async -> ComputerDesk.Said?
    private let have: (ComputerId) async -> Void, part: ComputerPart, free: () -> Int64, mobile: () async -> Bool
    @ObservationIgnored private var run: Task<Void, Never>?
    @ObservationIgnored private var agreed = false
    @ObservationIgnored private var left = false
    /// The app came to the front while it runs.
    @ObservationIgnored private var returned = false
    @ObservationIgnored private var parcel: ComputerParcel?
    /// The file that the part belongs to.
    @ObservationIgnored private var sum = ""
    /// The size of that file, and until the computer named it the one in the list.
    @ObservationIgnored private var total: Int64
    /// Whether `ask` asks the person for face, finger or code. It does so only after a tap or a pause, because that alone puts the page to the front again.
    private let confirms: Bool
    /// Whether the computer may still be asked for the file, see `confirms`.
    @ObservationIgnored private var mayAsk = true
    private var goesOn: Bool { !confirms || parcel != nil }

    init(_ item: ComputerItem, ask: @escaping () async -> ComputerDesk.Said, bytes: @escaping (ComputerId, Int64, @escaping @MainActor (Data) async throws -> Void) async -> ComputerDesk.Said,
         have: @escaping (ComputerId) async -> Void, part: ComputerPart, free: @escaping () -> Int64, mobile: @escaping () async -> Bool, paused: @escaping () async -> ComputerDesk.Said? = { nil }, confirms: Bool = false) {
        self.confirms = confirms; self.item = item; self.ask = ask; self.bytes = bytes; self.have = have; self.part = part; self.free = free; self.mobile = mobile; self.paused = paused
        name = ComputerFileRules.name(item.name); total = item.bytes
    }
    convenience init(_ desk: ComputerDesk, _ folder: ComputerId, _ item: ComputerItem) { self.init(desk, item) { await desk.open(folder, item.path) } }
    /// One that was found anywhere with `words`. Each time that the computer is asked for it, it is signed for anew.
    convenience init(_ desk: ComputerDesk, computer: ComputerId, words: String, list: ComputerId, _ file: ComputerFoundFile, key: any PickKey, from: String) {
        let pick = ComputerDesk.Pick(desk, words: words, list: list, file, key: { await key.open(computer) }, sign: { await key.sign($0, computer, ComputerPageWords.confirm(file, from)) })
        self.init(desk, ComputerItem(name: file.name, path: file.name, files: nil, bytes: file.bytes, changed: file.changed), confirms: true) { await pick.take() }
    }
    private convenience init(_ desk: ComputerDesk, _ item: ComputerItem, confirms: Bool = false, ask: @escaping () async -> ComputerDesk.Said) {
        self.init(item, ask: ask, bytes: { await desk.bytes($0, from: $1, take: $2) }, have: { await desk.have($0) }, part: .new(),
                  free: { ComputerBuild.free ?? Self.room }, mobile: { if let set = ComputerBuild.mobile { set } else { await Self.costs() } }, paused: { await desk.paused() }, confirms: confirms)
    }
    private static var room: Int64 { (try? URL.cachesDirectory.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage ?? .max }
    /// Mobile data, a hotspot and anything else that costs.
    private static func costs() async -> Bool { for await p in NWPathMonitor() { return p.isExpensive }; return false }

    /// Begins, or goes on from where it is. A second tap while it runs does nothing. `mobileToo`: the person said yes to mobile data.
    func go(mobileToo: Bool = false) async { await go(mobileToo: mobileToo, tapped: true) }
    private func go(mobileToo: Bool, tapped: Bool) async {
        if run != nil || left { return }
        if case .here = step { return }
        if mobileToo { agreed = true }
        returned = false
        let mine = Task {
            var asks = tapped || !confirms
            repeat {
                if returned { returned = false }
                mayAsk = asks; asks = !confirms
                do { step = try await fetch() } catch { step = .not(free() < ComputerFileRules.spare ? .noSpaceHere(parcel?.bytes ?? item.bytes) : .notWritten) }
                await part.close()
            } while returned && lost && goesOn && !Task.isCancelled
            if case .here = step, let parcel { await have(parcel.parcel) }
        }
        run = mine
        await withTaskCancellationHandler { await mine.value } onCancel: { mine.cancel() }
        run = nil
    }
    /// It ended with the connection, perhaps before the first byte, while the computer was still reading the file.
    private var lost: Bool { switch step { case .not(.brokeOff), .not(.there(.notReached)): true; default: false } }

    /// The app is in front again, a new line began, or a pause is over. What ended with the connection in the meantime goes on by itself. The phone
    /// can hear of the break only after this. The end of a pause comes once, so it may ask for the person, see `confirms`.
    func back(pauseOver: Bool = false) async {
        if run != nil { returned = true } else if pauses ? goesOn || pauseOver : goesOn && lost { await go(mobileToo: false, tapped: pauses && pauseOver) }
    }
    private var pauses: Bool { if case .not(.there(let said)) = step { said.isPause } else { false } }

    /// See `ComputerPart`.
    func copyForFiles() async throws -> URL { try await part.copyForFiles(name) }

    /// The page is left. Nothing of it stays.
    func close() async {
        left = true
        run?.cancel()
        await run?.value
        await part.clear()
    }

    /// It throws when the disk of this phone does not take it.
    private func fetch() async throws -> Step {
        var anew = true
        while true {
            if parcel == nil {
                let has = await part.size
                step = has == 0 ? .asking : .going(min(has, total), of: total)
                // The computer reads all of a file before it answers, so the size in the list spares a person that wait.
                if free() - ComputerFileRules.spare < max(item.bytes, 0) - has { return .not(.noSpaceHere(item.bytes)) }
                mayAsk = !confirms
                let said = await ask()
                guard case .ready(let new) = said else { return await not(said, total) }
                guard new.bytes >= 0 else { return .not(.there(.failed)) }
                if new.sha256 != sum { await part.drop(); sum = new.sha256 }
                parcel = new; total = new.bytes
            }
            guard let p = parcel else { return .not(.there(.failed)) }
            var here = await part.size
            // First, because nobody is asked about a file that has no room here.
            if free() - ComputerFileRules.spare < p.bytes - here { return .not(.noSpaceHere(p.bytes)) }
            if p.bytes - here > ComputerFileRules.large, !agreed, await mobile() { return .mobile(p.bytes - here) }
            step = .going(here, of: p.bytes)
            try await part.open()
            if here < p.bytes {
                var fault: (any Error)?, tooMuch = false
                let said = await bytes(p.parcel, here) { [part] piece in
                    // More than it said is not the file that it named, and nothing of the rest is waited for.
                    if Int64(piece.count) > p.bytes - here { tooMuch = true; throw CocoaError(.fileReadTooLarge) }
                    do { try await part.add(piece) } catch { fault = error; throw error }
                    here += Int64(piece.count)
                    self.step = .going(here, of: p.bytes)
                }
                if tooMuch { return await damaged() }
                if let fault { throw fault }
                if said == .notThere, anew { anew = false; parcel = nil; if mayAsk { continue }; return await not(.notReached, p.bytes) }
                if said != .done { return await not(said, p.bytes) }
                if here < p.bytes { return await not(.notReached, p.bytes) }
            }
            await part.close()
            if await part.size == p.bytes, try await part.sum() == p.sha256.lowercased() {
                let (file, kind) = try await part.done(name)
                return .here(file, kind, bytes: p.bytes)
            }
            return await damaged()
        }
    }
    private func damaged() async -> Step {
        await part.drop()
        parcel = nil; sum = ""
        return .not(.damaged)
    }

    private func not(_ said: ComputerDesk.Said, _ total: Int64) async -> Step {
        let here = await part.size, cut = said == .notReached && here > 0
        // The computer keeps the parcel over a pause, so what is here stays, as after a lost line. The sum at the end proves that both parts belong together.
        if let pause = said.isPause ? said : cut ? await paused() : nil { return .not(.there(pause)) }
        return .not(cut ? .brokeOff(here, of: total) : .there(said))
    }
}

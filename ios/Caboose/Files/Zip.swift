import Compression
import Foundation

/// The parts of a zipped office file. Nothing is unpacked to the disk. What comes out is counted over all parts, so a small file that
/// unpacks to gigabytes is refused, and so is a part that declares an entity, which office files never do. One that points to a file or
/// an address is never followed.
nonisolated final class Zip {
    static let broken = "This file is damaged and cannot be read."
    private struct Part { let method: Int, packed: Int, at: Int }
    private let data: Data
    private var parts: [String: Part] = [:]
    /// Bytes that may still come out. They are held in memory, one part at a time.
    private var left: Int
    /// Parts that are only a link to a file, which no file that Caboose reads has.
    private(set) var links: [String] = []

    convenience init(_ url: URL) throws {
        guard let d = try? Data(contentsOf: url, options: .alwaysMapped) else { throw ToolFault(Self.broken) }
        try self.init(d, most: 100 << 20)
    }
    init(_ d: Data, most: Int) throws {
        data = d; left = most
        // The list of parts stands at the end, before a comment of up to 64 kB.
        let last = d.count - 22
        guard last >= 0, let end = stride(from: last, through: max(0, last - 65_535), by: -1).first(where: { long($0) == 0x0605_4b50 }) else { throw ToolFault(Self.broken) }
        var at = long(end + 16)
        for _ in 0..<min(short(end + 10), 20_000) {
            guard at + 46 <= d.count, long(at) == 0x0201_4b50 else { throw ToolFault(Self.broken) }
            let name = short(at + 28), next = at + 46 + name + short(at + 30) + short(at + 32)
            guard next <= d.count else { throw ToolFault(Self.broken) }
            let called = String(decoding: d[d.startIndex + at + 46..<d.startIndex + at + 46 + name], as: UTF8.self)
            parts[called] = Part(method: short(at + 10), packed: long(at + 20), at: long(at + 42))
            if short(at + 4) >> 8 == 3, long(at + 38) >> 16 & 0xF000 == 0xA000 { links.append(called) }
            at = next
        }
    }
    var names: [String] { Array(parts.keys) }

    private func byte(_ i: Int) -> Int { Int(data[data.startIndex + i]) }
    private func short(_ i: Int) -> Int { byte(i) | byte(i + 1) << 8 }
    private func long(_ i: Int) -> Int { short(i) | short(i + 2) << 16 }

    /// Nil when there is no such part.
    func part(_ name: String) throws -> Data? {
        guard let p = parts[name] else { return nil }
        guard p.at + 30 <= data.count, long(p.at) == 0x0403_4b50 else { throw ToolFault(Self.broken) }
        let from = p.at + 30 + short(p.at + 26) + short(p.at + 28)
        guard from + p.packed <= data.count else { throw ToolFault(Self.broken) }
        let packed = data[data.startIndex + from..<data.startIndex + from + p.packed]
        switch p.method {
        case 0: try spend(packed.count); return packed
        case 8:
            var out = Data(), rest = packed
            do {
                let f = try InputFilter(.decompress, using: .zlib) { (n: Int) -> Data? in defer { rest = rest.dropFirst(n) }; return rest.isEmpty ? nil : rest.prefix(n) }
                while let more = try f.readData(ofLength: 1 << 16), !more.isEmpty { try spend(more.count); out += more }
            } catch let e as ToolFault { throw e } catch { throw ToolFault(Self.broken) }
            return out
        default: throw ToolFault(Self.broken)
        }
    }
    private func spend(_ n: Int) throws { left -= n; if left < 0 { throw ToolFault("This file unpacks to more than Caboose can read.") } }

    /// Reads a part with `reader`. False when there is none.
    @discardableResult func read(_ name: String, _ reader: PartReader) throws -> Bool {
        guard let d = try part(name) else { return false }
        try reader.run(d)
        return true
    }
}

/// Follows the elements of one part. Names come without their prefix.
nonisolated class PartReader: NSObject, XMLParserDelegate {
    private var parser: XMLParser?
    private var stopped: Stop?
    private enum Stop { case full, broken, cancelled }
    private var seen = 0

    func start(_ name: String, _ space: String, _ a: Fields) {}
    func end(_ name: String, _ space: String) {}
    func say(_ words: String) {}

    struct Fields {
        let all: [String: String]
        /// The attribute with this name, whatever its prefix is.
        func callAsFunction(_ name: String) -> String { all[name] ?? all.first { $0.key.hasSuffix(":\(name)") }?.value ?? "" }
        var isEmpty: Bool { all.isEmpty }
    }

    fileprivate func run(_ d: Data) throws {
        let p = XMLParser(data: d)
        parser = p; p.delegate = self; p.shouldProcessNamespaces = true
        defer { parser = nil }
        let whole = p.parse()
        switch stopped {
        case .full: return
        case .cancelled: throw CancellationError()
        case .broken: throw ToolFault(Zip.broken)
        case nil: if !whole { throw ToolFault(Zip.broken) }
        }
    }
    /// The file has given all that is kept.
    func full() { stop(.full) }
    private func stop(_ why: Stop) { if stopped == nil { stopped = why; parser?.abortParsing() } }

    func parser(_ p: XMLParser, didStartElement n: String, namespaceURI u: String?, qualifiedName q: String?, attributes a: [String: String] = [:]) {
        guard stopped == nil else { return }
        seen += 1
        if seen % 1_000 == 0, Task.isCancelled { return stop(.cancelled) }
        start(n, u ?? "", Fields(all: a))
    }
    func parser(_ p: XMLParser, didEndElement n: String, namespaceURI u: String?, qualifiedName q: String?) { if stopped == nil { end(n, u ?? "") } }
    func parser(_ p: XMLParser, foundCharacters s: String) { if stopped == nil { say(s) } }
    func parser(_ p: XMLParser, foundInternalEntityDeclarationWithName n: String, value: String?) { stop(.broken) }
}

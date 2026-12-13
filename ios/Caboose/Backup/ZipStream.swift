import Foundation
import zlib

/// A zip as it is written from front to back, in the form that the Android app writes: each part is packed, and its sizes come after it.
nonisolated final class ZipWriter {
    private struct Part { let name: Data, crc: UInt32, packed: Int, size: Int, at: Int }
    private let out: (Data) throws -> Void
    private var parts: [Part] = [], at = 0
    init(_ out: @escaping (Data) throws -> Void) { self.out = out }

    private func put(_ d: Data) throws {
        at += d.count
        // Past this the numbers of the plain form end.
        guard at < Int(UInt32.max), parts.count < Int(UInt16.max) else { throw ToolFault("This backup is too large for one file. Make it without pictures and files.") }
        try out(d)
    }
    private static func bytes(_ all: (value: Int, size: Int)...) -> Data { Data(all.flatMap { v in (0..<v.size).map { UInt8(truncatingIfNeeded: v.value >> (8 * $0)) } }) }
    /// The part that both headers share: version, flags for sizes that follow and a name in UTF-8, packed, no time.
    private static let kind = bytes((20, 2), (0x0808, 2), (8, 2), (0, 2), (0x21, 2))

    func add(_ name: String, _ d: Data) throws { var once: Data? = d; try add(name) { defer { once = nil }; return once } }
    /// `more` gives the next piece, and nil or nothing at the end.
    func add(_ name: String, _ more: () throws -> Data?) throws {
        let n = Data(name.utf8), from = at
        try put(Self.bytes((0x0403_4b50, 4)) + Self.kind + Self.bytes((0, 4), (0, 4), (0, 4), (n.count, 2), (0, 2)) + n)
        let begin = at
        let flow = try Flow(packs: true)
        var crc = UInt32(0), size = 0, ended = false
        while !ended {
            let d = try more() ?? Data()
            ended = d.isEmpty
            size += d.count; crc = Flow.crc(crc, d)
            try flow.run(d, last: ended) { try put($0); return true }
        }
        let p = Part(name: n, crc: crc, packed: at - begin, size: size, at: from)
        try put(Self.bytes((0x0807_4b50, 4), (Int(p.crc), 4), (p.packed, 4), (p.size, 4)))
        parts.append(p)
    }
    /// The list of parts, which stands at the end of every zip.
    func finish() throws {
        let from = at
        for p in parts { try put(Self.bytes((0x0201_4b50, 4), (20, 2)) + Self.kind + Self.bytes((Int(p.crc), 4), (p.packed, 4), (p.size, 4), (p.name.count, 2), (0, 8), (0, 4), (p.at, 4)) + p.name) }
        try put(Self.bytes((0x0605_4b50, 4), (0, 4), (parts.count, 2), (parts.count, 2), (at - from, 4), (from, 4), (0, 2)))
    }
}

/// Reads a zip from front to back, one part after the other, without its list at the end. So a locked one is never on the disk unlocked.
nonisolated final class ZipReader {
    private let more: () throws -> Data?
    private var held = Data(), flow: Flow?, left = 0, described = false, crc = UInt32(0), expected = 0, open = false
    init(_ more: @escaping () throws -> Data?) { self.more = more }
    private static var broken: ToolFault { BackupFile.notOurs }

    private func fill() throws -> Bool {
        guard let d = try more(), !d.isEmpty else { return false }
        held = held.isEmpty ? d : held + d
        return true
    }
    private func take(_ n: Int) throws -> Data {
        while held.count < n { guard try fill() else { throw Self.broken } }
        defer { held = Data(held.dropFirst(n)) }
        return held.prefix(n)
    }
    private static func number(_ d: Data, _ at: Int, _ size: Int) -> Int { (0..<size).reduce(0) { $0 | Int(d[d.startIndex + at + $1]) << (8 * $1) } }

    /// The name of the next part, or nil when there is none. What was left of the one before is passed over.
    func next() throws -> String? {
        while open { _ = try read() }
        while held.count < 4 { if try !fill() { break } }
        guard held.count >= 4, Self.number(held, 0, 4) == 0x0403_4b50 else { return nil }
        let h = try take(30), flags = Self.number(h, 6, 2), method = Self.number(h, 8, 2)
        let name = String(decoding: try take(Self.number(h, 26, 2)), as: UTF8.self)
        _ = try take(Self.number(h, 28, 2))
        described = flags & 8 != 0; left = Self.number(h, 18, 4); expected = Self.number(h, 14, 4); crc = 0
        // The end of a part that is not packed is known only from its size.
        guard flags & 1 == 0, method == 8 || (method == 0 && !described) else { throw Self.broken }
        flow = method == 8 ? try Flow(packs: false) : nil
        open = true
        return name
    }
    /// The next piece of the part, or nil at its end.
    func read() throws -> Data? {
        guard open else { return nil }
        var out = Data()
        if let flow {
            while out.isEmpty, open {
                if held.isEmpty, try !fill() { throw Self.broken }
                // A part can unpack to far more than it was, so one call gives a piece of it at most.
                let (used, ended) = try flow.run(held) { out += $0; return out.count < 1 << 20 }
                held = Data(held.dropFirst(used)); open = !ended
            }
        } else {
            if left > 0, held.isEmpty, try !fill() { throw Self.broken }
            out = held.prefix(left); held = Data(held.dropFirst(left)); left -= out.count
            open = left > 0
        }
        crc = Flow.crc(crc, out)
        if !open {
            if described {
                // Its mark may be left out.
                let d = try take(4), n = Self.number(d, 0, 4)
                expected = n == 0x0807_4b50 ? Self.number(try take(12), 0, 4) : n
                if n != 0x0807_4b50 { _ = try take(8) }
            }
            guard expected == Int(crc) else { throw Self.broken }
        }
        return out.isEmpty && !open ? nil : out
    }
    /// All of the part.
    func data() throws -> Data {
        var out = Data()
        while let d = try read() { out += d }
        return out
    }
}

/// One part on its way through zlib, which keeps the address of its own state.
private nonisolated final class Flow {
    private let s = UnsafeMutablePointer<z_stream>.allocate(capacity: 1), packs: Bool
    private var buffer = [UInt8](repeating: 0, count: 1 << 16)

    init(packs: Bool) throws {
        self.packs = packs
        s.initialize(to: z_stream())
        let size = Int32(MemoryLayout<z_stream>.size)
        let r = packs ? deflateInit2_(s, Z_DEFAULT_COMPRESSION, Z_DEFLATED, -MAX_WBITS, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, size) : inflateInit2_(s, -MAX_WBITS, ZLIB_VERSION, size)
        guard r == Z_OK else { throw ToolFault("This iPhone has too little memory for the backup.") }
    }
    deinit { _ = packs ? deflateEnd(s) : inflateEnd(s); s.deallocate() }

    /// Returns how many bytes of `d` were used, and whether the part ends there. `out` says whether to go on.
    @discardableResult func run(_ d: Data, last: Bool = false, out: (Data) throws -> Bool) throws -> (used: Int, ended: Bool) {
        try d.withUnsafeBytes { b in
            s.pointee.next_in = UnsafeMutablePointer(mutating: b.bindMemory(to: UInt8.self).baseAddress); s.pointee.avail_in = uInt(b.count)
            while true {
                let (code, n) = buffer.withUnsafeMutableBufferPointer { o in
                    s.pointee.next_out = o.baseAddress; s.pointee.avail_out = uInt(o.count)
                    return (packs ? deflate(s, last ? Z_FINISH : Z_NO_FLUSH) : inflate(s, Z_NO_FLUSH), o.count - Int(s.pointee.avail_out))
                }
                guard [Z_OK, Z_STREAM_END, Z_BUF_ERROR].contains(code) else { throw BackupFile.notOurs }
                let on = n == 0 ? true : try out(Data(buffer[..<n]))
                if code == Z_STREAM_END || n < buffer.count || !on { return (b.count - Int(s.pointee.avail_in), code == Z_STREAM_END) }
            }
        }
    }
    /// zlib takes no bytes at all for the order to begin again.
    static func crc(_ was: UInt32, _ d: Data) -> UInt32 { d.isEmpty ? was : d.withUnsafeBytes { UInt32(crc32(uLong(was), $0.bindMemory(to: UInt8.self).baseAddress, uInt(d.count))) } }
}

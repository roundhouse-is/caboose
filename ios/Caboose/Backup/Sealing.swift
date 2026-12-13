import CommonCrypto
import Foundation

/// AES-GCM over a stream, byte for byte what the one-piece form makes. CryptoKit wants the whole text in memory, and a backup with pictures
/// does not fit there. So counter mode comes from iOS and only the check value (GHASH) is worked out here, as on Android. IVs are 12 bytes.
nonisolated final class Cipher {
    private var ref: CCCryptorRef?
    /// `count` is the number of the first block.
    init(_ key: Data, _ iv: Data, _ count: UInt8) throws {
        let start = iv + [0, 0, 0, count]
        let s = key.withUnsafeBytes { k in start.withUnsafeBytes { v in
            CCCryptorCreateWithMode(CCOperation(kCCEncrypt), CCMode(kCCModeCTR), CCAlgorithm(kCCAlgorithmAES), CCPadding(ccNoPadding), v.baseAddress, k.baseAddress, key.count, nil, 0, 0, CCModeOptions(kCCModeOptionCTR_BE), &ref)
        } }
        guard s == kCCSuccess else { throw Self.fault }
    }
    deinit { CCCryptorRelease(ref) }
    static let fault = ToolFault("This iPhone could not lock or open the backup.")

    func callAsFunction(_ d: Data) throws -> Data {
        var out = Data(count: d.count), n = 0
        let s = out.withUnsafeMutableBytes { o in d.withUnsafeBytes { CCCryptorUpdate(ref, $0.baseAddress, d.count, o.baseAddress, d.count, &n) } }
        guard s == kCCSuccess, n == d.count else { throw Self.fault }
        return out
    }
    static func block(_ key: Data, _ iv: Data, _ count: UInt8) throws -> Data { try Cipher(key, iv, count)(Data(count: 16)) }

    static func random(_ n: Int) throws -> Data {
        var d = Data(count: n)
        guard d.withUnsafeMutableBytes({ CCRandomGenerateBytes($0.baseAddress, n) }) == kCCSuccess else { throw fault }
        return d
    }
    /// The key that a passphrase stands for.
    static func key(_ pass: String, _ salt: Data) throws -> Data {
        let p = Array(pass.utf8).map(CChar.init(bitPattern:))
        var out = Data(count: 32)
        let s = out.withUnsafeMutableBytes { o in salt.withUnsafeBytes { s in
            CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), p, p.count, s.bindMemory(to: UInt8.self).baseAddress, salt.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), 210_000, o.bindMemory(to: UInt8.self).baseAddress, 32)
        } }
        guard s == kCCSuccess else { throw fault }
        return out
    }
}

nonisolated final class Sealer {
    private let cipher: Cipher, mask: Data
    private var hash: Ghash
    init(key: Data, iv: Data, bound: Data) throws {
        cipher = try Cipher(key, iv, 2); mask = try Cipher.block(key, iv, 1)
        hash = Ghash(try Cipher.block(key, Data(count: 12), 0), bound: bound)
    }
    func seal(_ d: Data) throws -> Data { let c = try cipher(d); hash.add(c); return c }
    /// The check value that goes after the last of the sealed bytes.
    func tag() -> Data { Data(Swift.zip(hash.end(), mask).map { $0 ^ $1 }) }
}

/// Nothing is opened before `genuine` has said yes to all of it.
nonisolated final class Opener {
    static let tag = 16
    private let cipher: Cipher, mask: Data
    private var hash: Ghash
    init(key: Data, iv: Data, bound: Data) throws {
        cipher = try Cipher(key, iv, 2); mask = try Cipher.block(key, iv, 1)
        hash = Ghash(try Cipher.block(key, Data(count: 12), 0), bound: bound)
    }
    func take(_ d: Data) { hash.add(d) }
    func genuine(_ tag: Data) throws -> Bool { tag.count == Self.tag && Swift.zip(Swift.zip(hash.end(), mask), tag).reduce(0) { $0 | ($1.0.0 ^ $1.0.1 ^ $1.1) } == 0 }
    func open(_ d: Data) throws -> Data { try cipher(d) }
}

/// GHASH of NIST SP 800-38D with 4-bit tables, as in the Android app.
nonisolated struct Ghash {
    private var hi = [UInt64](repeating: 0, count: 16), lo = [UInt64](repeating: 0, count: 16)
    private var yh: UInt64 = 0, yl: UInt64 = 0
    /// The bytes that do not fill a block yet.
    private var part: [UInt8] = []
    private let bound: Int
    private var text = 0
    private static let reduce: [UInt64] = [0x0000, 0x1c20, 0x3840, 0x2460, 0x7080, 0x6ca0, 0x48c0, 0x54e0, 0xe100, 0xfd20, 0xd940, 0xc560, 0x9180, 0x8da0, 0xa9c0, 0xb5e0]

    init(_ h: Data, bound: Data) {
        self.bound = bound.count
        var (vh, vl) = h.withUnsafeBytes { (Self.word($0, 0), Self.word($0, 8)) }
        hi[8] = vh; lo[8] = vl
        for i in [4, 2, 1] {
            let t: UInt64 = vl & 1 == 1 ? 0xe1 << 56 : 0
            vl = vh << 63 | vl >> 1; vh = vh >> 1 ^ t
            hi[i] = vh; lo[i] = vl
        }
        for i in [2, 4, 8] { for j in 1..<i { hi[i + j] = hi[i] ^ hi[j]; lo[i + j] = lo[i] ^ lo[j] } }
        mix(bound); pad()
    }
    mutating func add(_ d: Data) { text += d.count; mix(d) }
    mutating func end() -> Data {
        pad()
        mix(UInt64(bound) * 8, UInt64(text) * 8)
        return withUnsafeBytes(of: (yh.bigEndian, yl.bigEndian)) { Data($0) }
    }

    private static func word(_ b: UnsafeRawBufferPointer, _ at: Int) -> UInt64 { UInt64(bigEndian: b.loadUnaligned(fromByteOffset: at, as: UInt64.self)) }
    private mutating func pad() { if !part.isEmpty { mix(Data(count: 16 - part.count)) } }
    private mutating func mix(_ d: Data) {
        var at = 0
        if !part.isEmpty {
            at = min(16 - part.count, d.count)
            part += d.prefix(at)
            guard part.count == 16 else { return }
            let whole = part
            part = []
            whole.withUnsafeBytes { mix(Self.word($0, 0), Self.word($0, 8)) }
        }
        d.withUnsafeBytes { b in
            while b.count - at >= 16 { mix(Self.word(b, at), Self.word(b, at + 8)); at += 16 }
            part += b[at...]
        }
    }
    private mutating func mix(_ h: UInt64, _ l: UInt64) {
        let xh = yh ^ h, xl = yl ^ l
        var zh: UInt64 = 0, zl: UInt64 = 0
        for n in 0..<32 {
            let nib = Int((n < 16 ? xl >> UInt64(4 * n) : xh >> UInt64(4 * (n - 16))) & 15)
            if n > 0 {
                let rem = Int(zl & 15)
                zl = zh << 60 | zl >> 4
                zh = zh >> 4 ^ Self.reduce[rem] << 48
            }
            zh ^= hi[nib]; zl ^= lo[nib]
        }
        yh = zh; yl = zl
    }
}

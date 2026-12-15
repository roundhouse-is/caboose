import Foundation
import Security

/// Who signed in, as the signed answer of a sign-in says it. Nothing in it is believed before `check` went through.
nonisolated struct IdToken: Equatable, CustomStringConvertible {
    let subject: String, email: String
    var description: String { "IdToken(redacted)" }

    /// Phones run a little late or early.
    private static let late = 5, early = 300

    /// Reads `token` if it was signed with one of `keys`, the key list of `issuer`, for `client`, for the attempt with `nonce`, and is still
    /// good at `now`. An address for keys inside the token is never followed, and no other kind of signature is taken.
    static func check(_ token: String, keys: String, issuer: String, client: String, nonce: String, now: Date) throws -> IdToken {
        func no(_ why: String) -> OAuthFault { OAuthFault("The answer of the sign-in could not be checked: \(why) Nothing was saved.") }
        let part = token.split(separator: ".", omittingEmptySubsequences: false).map(String.init)
        guard part.count == 3, let head = json(part[0]), let c = json(part[1]) else { throw no("it is not complete.") }
        guard head["alg"]?.text == "RS256", let kid = head["kid"]?.text, !kid.isBlank else { throw no("it is signed in another way.") }
        let known = (JSON.parse(keys)?["keys"]?.items ?? []).filter { $0["kid"]?.text == kid }
        guard known.count == 1, let k = known.first else { throw no("its key is not known.") }
        guard k["kty"]?.text == "RSA", [nil, "RS256"].contains(k["alg"]?.text), [nil, "sig"].contains(k["use"]?.text) else { throw no("its key is of another kind.") }
        guard let n = k["n"]?.text.flatMap(bytes), let e = k["e"]?.text.flatMap(bytes), let key = rsa(n, e) else { throw no("its key is not complete.") }
        guard let signature = bytes(part[2]), SecKeyVerifySignature(key, .rsaSignatureMessagePKCS1v15SHA256, Data("\(part[0]).\(part[1])".utf8) as CFData, signature as CFData, nil) else { throw no("the signature is wrong.") }

        guard c["iss"]?.text == issuer else { throw no("it is from somebody else.") }
        let to = c["aud"]?.items?.compactMap(\.text) ?? [c["aud"]?.text].compactMap(\.self)
        guard to.contains(client), to.count == 1 || c["azp"]?.text == client else { throw no("it is for another app.") }
        guard let until = c["exp"]?.count else { throw no("it has no end.") }
        guard let from = c["iat"]?.count else { throw no("it has no date.") }
        let at = Int(now.timeIntervalSince1970)
        guard at <= until + late, from <= at + early else { throw no("its time is not now. Check the date and time of this iPhone.") }
        guard !nonce.isEmpty, c["nonce"]?.text == nonce else { throw no("it belongs to another sign-in.") }
        guard let who = c["sub"]?.text, !who.isBlank else { throw no("it names nobody.") }
        return IdToken(subject: who, email: c["email"]?.text ?? "")
    }

    private static func json(_ s: String) -> JSON? { bytes(s).flatMap { JSON.parse(String(decoding: $0, as: UTF8.self)) }.flatMap { $0.fields == nil ? nil : $0 } }
    private static func bytes(_ s: String) -> Data? {
        let plain = s.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        let d = Data(base64Encoded: plain + String(repeating: "=", count: (4 - plain.count % 4) % 4))
        return d?.isEmpty == false ? d : nil
    }
    /// The two numbers of a key, as the system reads them: a sequence of two integers in DER.
    private static func rsa(_ n: Data, _ e: Data) -> SecKey? {
        func field(_ tag: UInt8, _ body: Data) -> Data {
            var size: [UInt8] = [], left = body.count
            while left > 0 { size.insert(UInt8(left & 0xFF), at: 0); left >>= 8 }
            return Data([tag] + (body.count < 128 ? [UInt8(body.count)] : [0x80 | UInt8(size.count)] + size)) + body
        }
        // A first bit that is set would make the number a negative one.
        func number(_ d: Data) -> Data { let bare = Data(d.drop { $0 == 0 }); return field(0x02, (bare.first ?? 0x80) & 0x80 == 0 ? bare : Data([0]) + bare) }
        return SecKeyCreateWithData(field(0x30, number(n) + number(e)) as CFData, [kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeyClass: kSecAttrKeyClassPublic] as CFDictionary, nil)
    }
}

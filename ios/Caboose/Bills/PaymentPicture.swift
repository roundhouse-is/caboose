import CoreImage.CIFilterBuiltins
import UIKit

/// The picture that goes to the bank app: the code on top and the same details in clear print below, so that an app that looks for a code and
/// one that reads words both find what they need. It is read again before it goes anywhere.
nonisolated enum PaymentPicture {
    /// The contents of the code for what the card shows. The code of the bill stays as it was, as long as the card says the same.
    static func code(_ b: Bill) -> String? {
        guard b.account.value != nil, b.differs.isEmpty else { return nil }
        if let p = kept(b), let t = BillCode.again(p) { return t }
        return BillCode.make(payee: b.payee.value, account: b.account.value, amount: b.amount.value, currency: b.currency, reference: b.reference.value)
    }

    /// The code of the bill, as long as the card says the same.
    static func kept(_ b: Bill) -> Payment? {
        b.code.flatMap { p in
            let same = p.misread != true && p.payee == b.payee.value && p.account == b.account.value && p.currency == b.currency
                && (p.kind == .upi ? (p.amount == nil || p.amount == b.amount.value) && (p.reference == nil || p.reference == b.reference.value) : p.amount == b.amount.value && p.reference == b.reference.value)
            return same ? p : nil
        }
    }
    /// The public link, for a bill that has one or an account that it is made for.
    static func link(_ b: Bill) -> URL? {
        guard b.differs.isEmpty, b.currency == "EUR" else { return nil }
        if let p = kept(b), p.kind == .payme { return URL(string: p.text) }
        return BillCode.payme(payee: b.payee.value, account: b.account.value, amount: b.amount.value, reference: b.reference.value, due: b.due.value)
    }

    /// Black on white, one dot for each part of the code, with the quiet edge that a reader needs.
    static func square(_ text: String, side: CGFloat) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8); f.correctionLevel = "M"
        guard let o = f.outputImage, let dots = CIContext().createCGImage(o, from: o.extent) else { return nil }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1; format.opaque = true
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format).image { c in
            UIColor.white.setFill(); c.fill(CGRect(x: 0, y: 0, width: side, height: side))
            // Whole pixels for each dot, so that none is wider than the next.
            let dot = floor(side / CGFloat(dots.width + 6)), wide = dot * CGFloat(dots.width), at = floor((side - wide) / 2), place = CGRect(x: at, y: at, width: wide, height: wide)
            c.cgContext.interpolationQuality = .none
            UIImage(cgImage: dots).draw(in: place)
            if text.hasPrefix("SPC") { cross(in: place, c) }
        }
    }
    /// The sign that the Swiss standard wants in the middle. The code stays readable under it.
    private static func cross(in r: CGRect, _ c: UIGraphicsImageRendererContext) {
        let s = r.width * 7 / 46, box = CGRect(x: r.midX - s / 2, y: r.midY - s / 2, width: s, height: s)
        UIColor.white.setFill(); c.fill(box.insetBy(dx: -s * 0.06, dy: -s * 0.06))
        UIColor.black.setFill(); c.fill(box)
        UIColor.white.setFill()
        c.fill(box.insetBy(dx: s * 0.41, dy: s * 0.2)); c.fill(box.insetBy(dx: s * 0.2, dy: s * 0.41))
    }

    /// The whole picture, or nil when its code does not say the same as the card.
    @concurrent static func draw(_ b: Bill) async -> Data? {
        guard let text = code(b), let code = square(text, side: 840) else { return nil }
        let accountName = b.scheme == "upi" ? "UPI ID" : "IBAN"
        let referenceName = b.scheme == "nz" ? "Reference" : "Reference"
        let rows = [("Payee", b.payee.value), (accountName, b.account.value.map(spaced)), ("Amount", b.money), (referenceName, b.reference.value), ("Due", b.due.value)].compactMap { n, v in v.map { (n, $0) } }
        let wide: CGFloat = 1_080, edge: CGFloat = 90, small: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 30), .foregroundColor: UIColor.darkGray], large: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 42, weight: .semibold), .foregroundColor: UIColor.black]
        func high(_ s: String) -> CGFloat { ceil((s as NSString).boundingRect(with: CGSize(width: wide - 2 * edge, height: 2_000), options: .usesLineFragmentOrigin, attributes: large, context: nil).height) }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1; format.opaque = true
        let size = CGSize(width: wide, height: 940 + rows.reduce(0) { $0 + high($1.1) + 66 } + edge)
        let picture = UIGraphicsImageRenderer(size: size, format: format).image { c in
            UIColor.white.setFill(); c.fill(CGRect(origin: .zero, size: size))
            code.draw(at: CGPoint(x: (wide - 840) / 2, y: 60))
            var y: CGFloat = 940
            for (name, value) in rows {
                (name as NSString).draw(at: CGPoint(x: edge, y: y), withAttributes: small)
                (value as NSString).draw(with: CGRect(x: edge, y: y + 38, width: wide - 2 * edge, height: high(value)), options: .usesLineFragmentOrigin, attributes: large, context: nil)
                y += high(value) + 66
            }
        }
        guard let data = picture.pngData(), await holds(data, b, text) else { return nil }
        return data
    }
    /// Reads the drawn picture the way another app will, and compares it with the card.
    static func holds(_ picture: Data, _ b: Bill, _ text: String) async -> Bool {
        guard let image = UIImage(data: picture)?.cgImage else { return false }
        let found = await BillEye.codes(in: image).compactMap(BillCode.read)
        guard found.count == 1, let p = found.first, let wanted = BillCode.read(text) else { return false }
        return p.same(wanted) && p.payee == wanted.payee && p.payee == b.payee.value && p.account == b.account.value && p.amount == b.amount.value && BillCheck.bare(p.reference ?? "") == BillCheck.bare(b.reference.value ?? "")
    }

    /// In groups of four, as it is printed.
    static func spaced(_ account: String) -> String {
        if account.contains("-") || account.contains("@") || account.hasPrefix("BPAY ") { return account }
        return stride(from: 0, to: account.count, by: 4).map { String(account.dropFirst($0).prefix(4)) }.joined(separator: " ")
    }
}

nonisolated extension Bill {
    /// The amount as a person reads it.
    var money: String? { Bill.money(amount.value, currency) }
    static func money(_ amount: String?, _ currency: String) -> String? {
        amount.flatMap { Decimal(string: $0, locale: Locale(identifier: "en_US_POSIX")) }.map { currency.isEmpty ? $0.formatted(.number.precision(.fractionLength(2))) : $0.formatted(.currency(code: currency)) }
    }
}

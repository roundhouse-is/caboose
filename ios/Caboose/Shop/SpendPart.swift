import SwiftUI
import UIKit

/// The page of one food delivery or ride: when, from where, what, paid, the receipt mail, and one action, Share for an expense claim.
/// It never gets steps, a return day, Track, a New banner or the order number on the page.
struct SpendPart: View {
    let folder: Folder
    let page: ShopPage
    var onOpenMail: (Int) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var sharing: URL?
    @State private var fault = ""

    var body: some View {
        let _ = app.shop.revision
        let s = SpendSummary.build(folder: folder, page: page)
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text(s.when).voice(.title).fixedSize(horizontal: false, vertical: true)
                Text(s.from).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            .accessibilityElement(children: .combine)
            details(s)
            // The receipt itself goes out, so a private one asks first.
            Button("Share for an expense claim") { app.unlocked(s.paper?.file.map { app.store.privates.asks(FolderFiles.url(app.store, $0)) } == true) { share(s) } }
                .buttonStyle(OutlineButton())
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
        }
        .sheetUnderLock(item: Binding(get: { sharing.map(Shared.init) }, set: { if $0 == nil { sharing = nil } }), covered: { app.store.privates.asks($0.url) }, paper: true, when: .closes) { shared in
            SystemShare(items: [shared.url]).ignoresSafeArea()
        }
    }

    private struct Shared: Identifiable { let url: URL; var id: String { url.path } }

    private func details(_ s: SpendSummary) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if s.kind == Spend.ride, !s.routeFrom.isEmpty || !s.routeTo.isEmpty {
                if !s.routeFrom.isEmpty { detail("From", [s.routeFrom]) }
                if !s.routeTo.isEmpty {
                    if !s.routeFrom.isEmpty { Rule() }
                    detail("To", [s.routeTo])
                }
            } else if !s.items.isEmpty {
                detail("What", s.items.map { i in
                    let name = i.qty > 1 ? "\(i.qty) \(i.name)" : i.name
                    let amount = ShopMoney.display(i.amount)
                    return amount.isEmpty ? name : "\(name), \(amount)"
                })
            }
            if !s.paid.isEmpty {
                Rule()
                detail("Paid", [s.paid] + (s.method.isEmpty ? [] : [s.method]))
            }
            if s.receiptMailId > 0 {
                Rule()
                VStack(alignment: .leading, spacing: 2) {
                    detail("Receipt", [s.receipt])
                    Button("Open the mail") { onOpenMail(s.receiptMailId) }
                        .buttonStyle(WordButton(color: Ink.text))
                        .frame(minHeight: 44)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 6)
                }
            }
        }
        .card(Ink.edge)
    }

    @ViewBuilder private func detail(_ label: String, _ lines: [String]) -> some View {
        let value = VStack(alignment: .leading, spacing: 2) {
            ForEach(Array(lines.enumerated()), id: \.offset) { i, l in
                Text(l).voice(i == 0 && label == "Paid" ? .strong : .body).fixedSize(horizontal: false, vertical: true)
            }
        }
        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Text(label).voice(.small, Ink.soft)
                    value
                }
            } else {
                HStack(alignment: .top, spacing: 12) {
                    Text(label).voice(.small, Ink.soft).frame(width: 88, alignment: .leading)
                    value.frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    /// The receipt PDF from the mail when there is one, else a one-page receipt made from the entries.
    private func share(_ s: SpendSummary) {
        fault = ""
        let name = "Receipt \(s.day.iso).pdf"
        let data = s.paper.flatMap { $0.file }.flatMap { app.store.data($0.name) } ?? SpendReceipt.pdf(s)
        guard let url = BillFile.write(data, name) else { fault = "The receipt could not be made."; return }
        sharing = url
    }
}

/// A one-page receipt made from what the mails said, for an expense claim.
enum SpendReceipt {
    static func lines(_ s: SpendSummary) -> [String] {
        var out = [s.title, s.when, s.from]
        if s.kind == Spend.ride {
            if !s.routeFrom.isEmpty { out.append("From: \(s.routeFrom)") }
            if !s.routeTo.isEmpty { out.append("To: \(s.routeTo)") }
        }
        for i in s.items {
            let name = i.qty > 1 ? "\(i.qty) \(i.name)" : i.name
            out.append(i.amount.isEmpty ? name : "\(name): \(i.amount)")
        }
        if !s.paid.isEmpty { out.append("Paid: \(s.paid)" + (s.method.isEmpty ? "" : ", \(s.method)")) }
        if !s.orderNumber.isEmpty { out.append("Order number: \(s.orderNumber)") }
        if !s.receipt.isEmpty { out.append("From \(s.receipt)") }
        return out.map { $0.replacingOccurrences(of: ShopMoney.nbsp, with: " ") }
    }

    static func pdf(_ s: SpendSummary) -> Data {
        let page = CGRect(x: 0, y: 0, width: 595, height: 842)
        return UIGraphicsPDFRenderer(bounds: page).pdfData { c in
            c.beginPage()
            var y: CGFloat = 56
            let head: [NSAttributedString.Key: Any] = [.font: UIFont.boldSystemFont(ofSize: 20)]
            let body: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 13)]
            ("Receipt" as NSString).draw(at: CGPoint(x: 56, y: y), withAttributes: head)
            y += 40
            for line in lines(s) {
                let box = CGRect(x: 56, y: y, width: page.width - 112, height: 200)
                let r = (line as NSString).boundingRect(with: box.size, options: .usesLineFragmentOrigin, attributes: body, context: nil)
                (line as NSString).draw(in: box, withAttributes: body)
                y += ceil(r.height) + 8
            }
        }
    }
}

import SwiftUI

/// A kept mail as a person reads it: the card of what it adds, then the mail in its shape (its stored look, or the tidy text of a mail kept
/// before looks were saved), the small print folded, and the whole mail one tap away in `whole`. No link is ever followed.
struct MailLookView<Whole: View>: View {
    let mail: FolderMail, entries: [FolderEntry], quote: String
    /// The words the tidy fallback reads, for a mail that has no look. The whole mail is `mail.text`.
    var own: String?
    /// The history the reply carries, folded behind **Show quoted text** in a conversation.
    var quoted: String = ""
    @ViewBuilder var whole: (String) -> Whole
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var openURL
    @State private var mark = ""
    @State private var fold: Bool?
    @State private var all = false

    private var card: MailCard.Card { MailCard.of(entries) }
    private var storedLook: MailLook.Look { mail.look.map(MailLook.decode) ?? MailLook.Look() }
    private var active: String { mark.isEmpty ? quote : mark }
    private func inFold(_ q: String, _ l: MailLook.Look) -> Bool { !q.isEmpty && l.smallPrint.contains { FolderCheck.find($0, q) != nil } }
    private var big: Bool { type.isAccessibilitySize }

    var body: some View {
        let stored = storedLook
        let usingOwn = stored.blocks.isEmpty && stored.smallPrint.isEmpty
        let look = usingOwn ? MailTidy.look(MailTidy.of(own ?? mail.text)) : stored
        let card = card, open = fold ?? inFold(quote, look)
        ScrollViewReader { reader in
            VStack(alignment: .leading, spacing: 12) {
                if !card.isEmpty { cardPanel(card) { q in
                    guard !q.isEmpty else { return }
                    all = false; if inFold(q, look) { fold = true }
                    mark = q
                } }
                if all {
                    Stencil("The whole mail", Ink.soft).accessibilityAddTraits(.isHeader)
                    whole(active)
                } else {
                    Stencil("The mail", Ink.soft).accessibilityAddTraits(.isHeader)
                    VStack(alignment: .leading, spacing: 10) {
                        if look.blocks.isEmpty && look.smallPrint.isEmpty { Text("This mail has no text.").voice(.body) }
                        ForEach(Array(look.blocks.enumerated()), id: \.offset) { _, b in marked(Self.text(b)) { block(b) } }
                        if !look.smallPrint.isEmpty {
                            let n = look.smallPrint.count
                            Button(open ? "Hide small print" : "Small print and links, \(n) \(n == 1 ? "line" : "lines")") { fold = !open }
                                .buttonStyle(WordButton(color: Ink.text))
                                .accessibilityLabel(open ? "Hide small print" : "Small print and links, \(n) lines, closed")
                            if open { VStack(alignment: .leading, spacing: 6) { ForEach(Array(look.smallPrint.enumerated()), id: \.offset) { _, l in marked(l) { Text(l).voice(.small, Ink.soft).frame(maxWidth: .infinity, alignment: .leading) } } } }
                        }
                        if usingOwn && !quoted.isEmpty { QuotedHistory(quoted: quoted, quote: active, own: own ?? mail.text) }
                    }
                    .textSelection(.enabled)
                }
                Button(all ? "Hide the whole mail" : "Show the whole mail") { all.toggle() }.buttonStyle(OutlineButton())
            }
            .onChange(of: mark) { if !mark.isEmpty { withAnimation { reader.scrollTo(mark, anchor: .center) } } }
        }
    }

    /// The block that holds the marked sentence stands on an amber ground, and its id is the sentence, so the card can scroll to it.
    @ViewBuilder private func marked<C: View>(_ text: String, @ViewBuilder _ content: () -> C) -> some View {
        let hit = !active.isEmpty && FolderCheck.find(text, active) != nil
        content().padding(hit ? 6 : 0).background(hit ? Ink.amberFill : Color.clear, in: .rect(cornerRadius: 6)).id(hit ? active : text)
    }

    private static func text(_ b: MailLook.Block) -> String {
        switch b {
        case .heading(let s), .para(let s): return s
        case .row(let l, let v): return l + ": " + v
        case .table(let h, let r): return (h + r.flatMap { $0 }).joined(separator: "\n")
        case .list(let i): return i.joined(separator: "\n")
        }
    }

    @ViewBuilder private func block(_ b: MailLook.Block) -> some View {
        switch b {
        case .heading(let s): Text(s).voice(.strong).frame(maxWidth: .infinity, alignment: .leading).accessibilityAddTraits(.isHeader)
        case .para(let s): Text(s).voice(.body).frame(maxWidth: .infinity, alignment: .leading)
        case .row(let l, let v): labelValue(l, v)
        case .list(let items):
            VStack(alignment: .leading, spacing: 4) { ForEach(Array(items.enumerated()), id: \.offset) { _, i in HStack(alignment: .firstTextBaseline, spacing: 8) { Text("\u{2022}").voice(.body); Text(i).voice(.body).frame(maxWidth: .infinity, alignment: .leading) } } }
        case .table(let headers, let rows):
            VStack(alignment: .leading, spacing: 8) {
                if !big {
                    HStack(alignment: .firstTextBaseline, spacing: 8) { ForEach(Array(headers.enumerated()), id: \.offset) { _, h in Text(h).voice(.smallStrong, Ink.soft).frame(maxWidth: .infinity, alignment: .leading) } }
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, r in HStack(alignment: .firstTextBaseline, spacing: 8) { ForEach(Array(r.enumerated()), id: \.offset) { _, v in Text(v).voice(.body).frame(maxWidth: .infinity, alignment: .leading) } } }
                } else {
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, r in
                        VStack(alignment: .leading, spacing: 4) { ForEach(Array(r.enumerated()), id: \.offset) { i, v in labelValue(i < headers.count ? headers[i] : "", v) } }.accessibilityElement(children: .combine)
                    }
                }
            }
        }
    }

    /// Label in the soft ink, value in the main ink: side by side, and at the largest text the label above the value, both in full.
    @ViewBuilder private func labelValue(_ label: String, _ value: String) -> some View {
        Group {
            if big {
                VStack(alignment: .leading, spacing: 2) { if !label.isEmpty { Text(label).voice(.small, Ink.soft) }; Text(value).voice(.body) }
            } else {
                LabelBeside { Text(label).voice(.small, Ink.soft); Text(value).voice(.body) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
    }

    private func cardPanel(_ card: MailCard.Card, onRow: @escaping (String) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil("What this mail adds", Ink.soft).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(card.rows) { r in
                    Button { onRow(r.quote) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            labelValue(r.label, r.value)
                            if r.compare { Text("Compare").voice(.small, Ink.amberText) }
                            if !r.note.isEmpty {
                                HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber).accessibilityHidden(true); Text(r.note).voice(.small).fixedSize(horizontal: false, vertical: true) }
                            }
                        }
                        .padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel([r.label, r.value, r.note].filter { !$0.isEmpty }.joined(separator: ", ") + (r.quote.isEmpty ? "" : ", opens its place in the mail"))
                    .accessibilityAddTraits(.isButton)
                }
            }
            .padding(.horizontal, 14).padding(.vertical, 6).frame(maxWidth: .infinity, alignment: .leading).card()
            buttons(card)
        }
    }

    @ViewBuilder private func buttons(_ card: MailCard.Card) -> some View {
        let copy: (String, () -> Void)? = card.copy.isEmpty || card.copyLabel.isEmpty ? nil : (card.copyLabel, { UIPasteboard.general.string = card.copy })
        let second: (String, () -> Void)? = !card.map.isEmpty ? ("Map", { if let u = URL(string: "https://maps.apple.com/?q=" + (card.map.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")) { openURL(u) } })
            : !card.call.isEmpty ? ("Call", { if let u = URL(string: "tel:" + card.call.filter { $0.isNumber || $0 == "+" }) { openURL(u) } }) : nil
        let all = [copy, second].compactMap { $0 }
        if !all.isEmpty {
            // Side by side only when the labels are short; otherwise one above the other, full width, as on Android.
            if big || all.contains(where: { $0.0.count > 12 }) { VStack(spacing: 8) { each(all, one: false) } } else { HStack(spacing: 8) { each(all, one: true) } }
        }
    }

    private func each(_ all: [(String, () -> Void)], one: Bool) -> some View {
        ForEach(Array(all.enumerated()), id: \.offset) { _, b in Button(b.0, action: b.1).buttonStyle(OutlineButton()).lineLimit(one ? 1 : nil) }
    }
}

/// A label and its value side by side, the label on a little over a third of the width as on Android, so a date and its time stay on one line.
private nonisolated struct LabelBeside: Layout {
    private let gap: CGFloat = 12, share: CGFloat = 0.36
    private func sizes(_ w: CGFloat, _ subviews: Subviews) -> (CGSize, CGSize) {
        let lw = w * share
        return (subviews[0].sizeThatFits(.init(width: lw, height: nil)), subviews[1].sizeThatFits(.init(width: w - lw - gap, height: nil)))
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let w = proposal.width ?? 320, (l, v) = sizes(w, subviews)
        return CGSize(width: w, height: max(l.height, v.height))
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let lw = bounds.width * share, (l, v) = sizes(bounds.width, subviews)
        subviews[0].place(at: bounds.origin, anchor: .topLeading, proposal: .init(width: lw, height: l.height))
        subviews[1].place(at: CGPoint(x: bounds.minX + lw + gap, y: bounds.minY), anchor: .topLeading, proposal: .init(width: bounds.width - lw - gap, height: v.height))
    }
}

import SwiftUI

/// A held number: its words, what it is, and the rows of the folder for it under the rows of its chip.
struct NumberHeld: Identifiable {
    let id = UUID()
    let words: String, kind: String
    var rows: [Choice] = []
}
private struct NumberHoldKey: EnvironmentKey { static let defaultValue: ((NumberHeld) -> Void)? = nil }
extension EnvironmentValues {
    /// Opens the sheet of a held number. Nil where nothing can.
    var numberHold: ((NumberHeld) -> Void)? { get { self[NumberHoldKey.self] } set { self[NumberHoldKey.self] = newValue } }
}

extension NumberLine {
    /// "Booking, Rental car, Kestrel Cars": what a held number is, over its text in the sheet and to VoiceOver.
    func kind(_ g: NumberGroup) -> String { g.stop == nil ? label : "\(label), \(g.title)" }
}

/// The tap to copy chip of an answer, as one value in a row: green for a moment once copied, outlined while its sheet is open.
struct NumberChip: View {
    let words: String, chips: ChipState
    @ScaledMetric(relativeTo: .body) private var size = 16
    var body: some View {
        let (fill, edge) = chips.held == words ? (Ink.redFill, Ink.red) : chips.copied == words ? (Ink.greenFill, Ink.green) : (Ink.raised, Ink.edge)
        Text(words).font(Face.mono(size, 700)).foregroundStyle(Ink.text).fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 6).padding(.vertical, 1)
            .background(fill, in: .rect(cornerRadius: 6)).overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(edge, lineWidth: 1) }
    }
}

/// What the rows of Numbers do beyond copying and calling: the folder's rows for a held number, the menu of a group's booking, and the rows
/// of the folder that open and check a doubtful one.
struct NumberActs {
    let rows: (NumberLine) -> [Choice], heading: (Stop) -> Void, folder: FolderActs, state: FolderState
}

/// The numbers of a folder as rows of its list: on a trip a group per booking, the ones needed now first and the rest behind More, then what
/// is over behind one row, then what joins no booking; elsewhere one group with no heading. A tap copies a chip or calls a phone; a hold opens the sheet of the chip with
/// the folder's rows.
struct NumbersRows: View {
    let groups: [NumberGroup], over: [NumberGroup], loose: NumberGroup?, chips: ChipState, acts: NumberActs
    @State private var open: Set<String> = []
    @State private var overOpen = false
    var body: some View {
        ForEach(groups) { g in group(g, first: g.id == groups.first?.id) }
        if !over.isEmpty {
            FoldRow(lead: overOpen ? "Fewer" : over.count == 1 ? "1 booking that is over" : "\(over.count) bookings that are over", rest: "", open: overOpen) { overOpen.toggle() }
                .overlay(alignment: .top) { Rectangle().fill(Ink.line).frame(height: 2) }.plainRow().listRowSeparator(.hidden)
            if overOpen { ForEach(over) { g in group(g, first: false) } }
        }
        // Last of all: beside a booking it would read as the numbers of that one.
        if let loose { group(loose, first: groups.isEmpty && over.isEmpty) }
    }
    @ViewBuilder private func group(_ g: NumberGroup, first: Bool) -> some View {
        let shown = open.contains(g.id)
        if !g.title.isEmpty {
            FolderLine(menu: g.stop == nil ? nil : "More for \(g.title)", more: { if let s = g.stop { acts.heading(s) } }) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(g.title).voice(.strong).accessibilityAddTraits(.isHeader)
                    if !g.line.isEmpty { Text(g.line).voice(.small, Ink.soft) }
                }
            }
            .overlay(alignment: .top) { if !first { Rectangle().fill(Ink.line).frame(height: 2) } }
            .plainRow().listRowSeparator(.hidden)
        }
        ForEach(shown ? g.shown + g.rest : g.shown) { r in NumberRowView(line: r, group: g, chips: chips, acts: acts).plainRow() }
        if !g.rest.isEmpty {
            let lead = shown ? "Fewer" : String(g.more.prefix { $0 != " " }) + " more"
            FoldRow(lead: lead, rest: shown ? "" : String(g.more.drop { $0 != " " }.dropFirst().drop { $0 != " " }.dropFirst()), open: shown) {
                if shown { open.remove(g.id) } else { open.insert(g.id) }
            }.plainRow()
        }
    }
}

/// A row that opens or folds what is under it. `lead` in bold, `rest` after it.
private struct FoldRow: View {
    let lead: String, rest: String, open: Bool, act: () -> Void
    @ScaledMetric(relativeTo: .body) private var size = 17
    var body: some View {
        Button(action: act) {
            HStack(spacing: 8) {
                // The app's faces take their weight from the font, not from fontWeight.
                Text("\(Text(lead).font(Face.text(size, 700)))\(Text(rest.isEmpty ? "" : " \(rest)"))").voice(.body).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: open ? "chevron.up" : "chevron.down").font(.body.bold()).foregroundStyle(Ink.text).accessibilityHidden(true)
            }
            .frame(minHeight: 44).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityValue(open ? "Shown" : "Folded")
    }
}

/// One number: its kind, then its value as a chip, a phone with Call, words to look for, or a doubtful value with what is wrong with it.
private struct NumberRowView: View {
    let line: NumberLine, group: NumberGroup, chips: ChipState, acts: NumberActs
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var browse
    @Environment(\.numberHold) private var hold
    var body: some View {
        Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Text(line.label).voice(.small, Ink.soft)
                    value
                    if line.look == .call { call.buttonStyle(OutlineButton()) }
                }
            } else {
                HStack(alignment: .center, spacing: 10) {
                    Text(line.label).voice(.small, Ink.soft).frame(width: 100, alignment: .leading)
                    value.frame(maxWidth: .infinity, alignment: .leading)
                    if line.look == .call { call.buttonStyle(OutlineButton(inline: true)) }
                }
            }
        }
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
        .onTapGesture(perform: tap)
        .onLongPressGesture(perform: held)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(said)
        .accessibilityAddTraits(line.look == .see ? [] : .isButton)
        .accessibilityAction(named: Chips.copy(line.value)) { chips.copy(line.value) }
        .accessibilityAction(named: Chips.more(line.value), held)
    }
    private var said: String {
        line.kind(group) + ", " + line.value + (line.names.isEmpty ? "" : ", \(line.names)") + (line.look == .copy ? ", copies" : line.look == .call ? ", calls" : "")
    }
    @ViewBuilder private var value: some View {
        VStack(alignment: .leading, spacing: 2) {
            if line.look == .copy { NumberChip(words: line.value, chips: chips) } else { Text(line.value).voice(.strong) }
            if !line.names.isEmpty { Text(line.names).voice(.small, Ink.soft) }
            if line.look == .check { FolderDoubt(state: acts.state, entry: line.entry, acts: acts.folder) }
        }
    }
    private var call: some View { Button("Call") { dial() }.accessibilityLabel("Call \(line.value)") }
    private func tap() {
        switch line.look {
        case .copy: chips.copy(line.value)
        case .call: dial()
        case .check: acts.folder.read(line.entry)
        case .see: break
        }
    }
    private func held() {
        chips.held = line.value
        hold?(NumberHeld(words: line.value, kind: line.kind(group), rows: acts.rows(line)))
    }
    /// iOS asks before it calls. Where nothing can call, the number is copied.
    private func dial() {
        let n = line.value.filter { $0.isASCII && $0.isNumber || $0 == "+" }
        guard let u = URL(string: "tel:\(n)") else { return chips.copy(line.value) }
        browse(u) { if !$0 { chips.copy(line.value) } }
    }
}

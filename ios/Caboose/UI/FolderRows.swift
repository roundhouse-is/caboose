import SwiftUI

/// What the rest of a row is about.
enum FolderItem {
    case mail(FolderMail), entry(FolderEntry), conversation(Conversation)
    var title: String {
        switch self {
        case .mail(let m): FolderWords.subject(m)
        case .conversation(let t): t.subject
        case .entry(let e): e.kind == .number || e.kind == .person ? "\(FolderWords.label(e)) \(e.value)" : e.words
        }
    }
}

/// What the rows of entries can do. Nothing is changed in a folder that is not `open`.
struct FolderActs {
    let open: Bool, read: (FolderEntry) -> Void, more: (FolderItem) -> Void, sure: (FolderEntry) -> Void
}

/// A row with the rest of what can be done with it behind one button at its end. `menu` is what VoiceOver calls that.
struct FolderLine<Content: View>: View {
    let menu: String?, more: () -> Void
    @ViewBuilder let content: Content
    var body: some View {
        HStack(alignment: .top, spacing: 4) {
            content.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4)
            // Inset to the margin of the page, so that it never touches the edge of the screen.
            if let menu { Button(menu, systemImage: "ellipsis", action: more).labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.soft).target().padding(.trailing, 8) }
        }
    }
}

/// A number or a name. A tap copies it, calls it, or opens where a doubtful one comes from.
struct FolderNumberRow: View {
    let state: FolderState, entry: FolderEntry, acts: FolderActs
    @Environment(\.openURL) private var browse
    @State private var copied = false
    /// How long the row says that it was copied.
    private static let told = Duration.seconds(2)
    private var calls: Bool { entry.sure && entry.label == "phone" }
    var body: some View {
        FolderLine(menu: acts.open || !entry.said ? "More for \(FolderWords.label(entry)) \(entry.value)" : nil, more: { acts.more(.entry(entry)) }) {
            VStack(alignment: .leading, spacing: 0) {
                Button(action: tap) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(FolderWords.label(entry)).voice(.small, Ink.soft)
                        Text(entry.value).voice(.strong)
                        if entry.sure, copied { Text("Copied").voice(.small, Ink.soft) }
                    }
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(entry.sure ? "" : FolderWords.opens(entry))
                FolderDoubt(state: state, entry: entry, acts: acts)
            }
        }
        .task(id: copied) { if copied, (try? await Task.sleep(for: Self.told)) != nil { copied = false } }
    }
    private func tap() { if !entry.sure { acts.read(entry) } else if calls { call() } else { copy() } }
    private func copy() {
        UIPasteboard.general.string = entry.value
        copied = true
        AccessibilityNotification.Announcement("Copied").post()
    }
    /// iOS asks before it calls. Where nothing can call, the number is copied.
    private func call() {
        let number = entry.value.filter { $0.isASCII && $0.isNumber || $0 == "+" }
        guard let u = URL(string: "tel:\(number)") else { return copy() }
        browse(u) { if !$0 { copy() } }
    }
}

/// One thing of the timeline. With `before` it also says what it took the place of.
struct FolderTimeRow: View {
    let state: FolderState, entry: FolderEntry, acts: FolderActs
    var before = false
    var body: some View {
        FolderLine(menu: acts.open || !entry.said ? "More for \(entry.words.isBlank ? FolderWords.label(entry) : entry.words)" : nil, more: { acts.more(.entry(entry)) }) {
            VStack(alignment: .leading, spacing: 0) {
                // What the person said has nothing to open.
                if entry.said { words.accessibilityElement(children: .combine) } else {
                    Button { acts.read(entry) } label: { words }.buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(FolderWords.opens(entry))
                }
                FolderDoubt(state: state, entry: entry, acts: acts)
            }
        }
    }
    private var words: some View {
        let changed = state.changed(entry), now = FolderWords.now(changed, entry), ink = changed == nil ? Ink.text : Ink.soft
        return VStack(alignment: .leading, spacing: 3) {
            Text(FolderWords.came(entry, paper: state.mail(entry)?.isPaper == true)).voice(.small, Ink.soft)
            Text(entry.words.isBlank ? FolderWords.label(entry) : entry.words).voice(.strong, ink)
            value(over: FolderWords.over(changed, entry), ink)
            if let now { Text("Now: \(now)").voice(.small, Ink.soft) }
            if before, let was = FolderWords.struck(state.before(entry), entry) {
                Text(was).strikethrough().voice(.small, Ink.soft).accessibilityLabel("Before: \(was)")
            }
        }
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
    }
    @ViewBuilder private func value(over: Bool, _ ink: Color) -> some View {
        let v = FolderWords.value(entry)
        if !v.isEmpty { Text(v).strikethrough(over).voice(.body, ink).accessibilityLabel(over ? "No longer: \(v)" : v) }
    }
}

/// What the person said about an entry, or what is wrong with a doubtful one, what to do about it, and the word that it is right.
struct FolderDoubt: View {
    let state: FolderState, entry: FolderEntry, acts: FolderActs
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            if entry.said { Text(FolderWords.said(entry)).voice(.small, Ink.soft) }
            if entry.mine, !entry.said || !(entry.was ?? "").isEmpty { Text("You wrote this").voice(.small, Ink.soft) }
            // A number warned about on top has its warning and its This is right there only.
            // A paper read across its columns is spoken of once above, not on each of its rows.
            if !entry.sure, !state.unchecked(entry), !RowKinds.warned(state.numbers).contains(where: { $0.id == entry.id }) {
                Text(entry.doubt == .new ? "New. Check it" : "Compare").voice(.smallStrong, Ink.amberText)
                Text(advice).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                // A day that stands nowhere in the source is a guess, so it is put right, not confirmed.
                if acts.open, !state.dayless(entry) {
                    Button("This is right") { acts.sure(entry) }.buttonStyle(OutlineButton()).padding(.top, 6)
                        .accessibilityLabel("This is right: \(entry.words) \(FolderState.shown(entry))")
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    private var advice: String {
        if entry.doubt != .new { return FolderWords.compare(state.from(entry), dayless: state.dayless(entry)) }
        let payCheck = entry.kind == .number || entry.kind == .money || entry.label == "pay" || (entry.kind == .step && Amounts.money(entry.quote))
        if !payCheck { return "This came from a \(state.from(entry)) and is not confirmed. Check it before acting." }
        let paper = entry.posted ? "letter" : "mail"
        guard let old = state.known(entry) else { return RowKinds.check }
        return "Anybody can ask for this in a \(paper). Call them on the number from \(FolderWords.day(old.at)): \(old.value)"
    }
}

/// A mail or a letter says something else than the person did. Theirs stands until they answer.
struct FolderAskRow: View {
    let state: FolderState, same: [String: Bool], entry: FolderEntry, acts: FolderActs, mine: () -> Void
    var body: some View {
        let said = state.against(entry, same)
        VStack(alignment: .leading, spacing: 12) {
            Button { acts.read(entry) } label: { words(said) }.buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint(FolderWords.opens(entry))
            Pair {
                Button(said == nil ? "Leave it out" : "Keep mine", action: mine).buttonStyle(OutlineButton()).accessibilityLabel((said == nil ? "Leave it out: " : "Keep mine: ") + FolderWords.line(said ?? entry))
                Button(said == nil ? "Take it" : "Take theirs") { acts.sure(entry) }.buttonStyle(OutlineButton()).accessibilityLabel((said == nil ? "Take it: " : "Take theirs: ") + FolderWords.line(entry))
            }
        }
        .padding(.trailing, 8).padding(.bottom, 8)
    }
    private func words(_ said: FolderEntry?) -> some View {
        let from = state.mail(entry).map { "\(FolderWords.from($0)), \(FolderWords.day($0.at))" } ?? (entry.posted ? "A letter, \(FolderWords.day(entry.at))" : "A mail")
        return VStack(alignment: .leading, spacing: 3) {
            Text(said == nil ? "You took this out" : said?.said == true ? "You said" : "You wrote").voice(.small, Ink.soft)
            Text(FolderWords.line(said ?? entry)).voice(.strong)
            Text(said == nil ? "\(from), says it again" : from).voice(.small, Ink.soft).padding(.top, 8)
            if said != nil { Text(FolderWords.line(entry)).voice(.strong) }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
    }
}

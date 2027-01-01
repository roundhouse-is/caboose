import SwiftData
import SwiftUI

extension Step {
    /// The tool in words. A server's tool also says where it is.
    var label: String { Tools.named(tool)?.label ?? title ?? ToolWords.plain(tool.range(of: "__").map { String(tool[$0.upperBound...]) } ?? tool) }
    /// What it did, where that is known, else the tool.
    var heading: String { PastChats.title(self) ?? DocRead.title(self) ?? MailTools.title(self) ?? SkillTool.title(self) ?? WeatherTool.title(self) ?? SetUpLinkTool.title(self) ?? FolderTool.title(self) ?? label }
    /// What the call was for, in a sentence. A script stays in sight, as it is what ran. When nobody knows whether a change was made, the step
    /// claims neither and shows what was asked for.
    func about(_ names: [String: String]) -> String {
        if acted == nil, state == .done, StepWords.change(tool, arguments), let a = Arguments(arguments) { return IdWords.plain(Tools.named(tool)?.ask(a) ?? ToolWords.values(a.json), names, values: true) }
        return [StepWords.say(tool, arguments, done: state == .done, names: names, acted: tool == "memory_save" ? !AboutMe.unkept(tool, result) : acted == true), tool == CodeRun.name ? Arguments(arguments)?.text("code") ?? "" : ""].filter { !$0.isEmpty }.joined(separator: "\n")
    }
    var color: Color { switch state { case .running, .waiting, .unsure: Ink.amber; case .done: Ink.green; case .failed: Ink.red; case .skipped: Ink.faint } }
    var word: String {
        switch state {
        case .running: "running"
        case .waiting: "needs your OK"
        case .failed: "failed"
        case .skipped: "skipped"
        case .unsure: "not sure"
        case .done: seconds >= 0.1 ? String(format: "%.1f s", seconds) : "done"
        }
    }
}

extension IdWords {
    /// The names for the ids that `text` or the words and values of `steps` hold. Empty while none is there, so most answers look nothing up.
    static func names(_ text: String, _ steps: [Step], _ folders: [Folder]) -> [String: String] {
        guard any(text) || steps.contains(where: { any($0.said ?? "") || any($0.arguments) }) else { return [:] }
        var out = subjects(steps.map(\.result))
        for f in folders {
            out["f\(f.code)"] = f.shown
            for m in f.mails where !m.subject.isEmpty { out[MailId(box: m.box, all: true, uid: m.uid).text] = m.subject }
        }
        return out
    }
}

/// The steps of a turn as a track: one line when closed, a stop for each call when open.
struct TrackView: View {
    let steps: [Step]
    var live = false
    @State var open = false
    /// Makes a folder for the matter of a mail that a step read.
    var track: ((Step) -> Void)?
    /// The open folders, and what puts the mail of a step into one of them. Without an open folder the button is not there.
    var folders: [Folder] = []
    var add: ((Step, Folder) -> Void)?
    var temporary = false
    var privateBrowser = false
    /// The steps whose list is not under the answer, and what draws it.
    var behind: [Step] = []
    var list: ((Step) -> AnyView)?
    @State private var lists: Set<String> = []
    @Environment(\.threadPlace) private var place
    @State private var adding: Step?
    @State private var picks = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let jobs = steps.filter { !($0.parts ?? []).isEmpty }
        let rest = steps.filter { ($0.parts ?? []).isEmpty }
        VStack(alignment: .leading, spacing: 12) {
            if !rest.isEmpty || jobs.isEmpty { track(rest.isEmpty ? steps : rest) }
            ForEach(jobs) { s in
                if live && PartWords.above(s) {
                    HStack(spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text("Working on \(PartWords.title(s)), see the card above").voice(.small, Ink.faint) }
                } else {
                    PartsView(step: s, live: live && s.state == .running)
                }
            }
        }
        .choices($picks, "Add to a folder") { picking }
    }
    /// A plan of a day takes half a minute, and says what it does meanwhile.
    private func doing(_ line: String) -> some View { Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.leading, 16) }
    @ViewBuilder private func track(_ shown: [Step]) -> some View {
        // In large text a word beside the name would break the name in the middle of its words.
        let line = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 6))
        VStack(alignment: .leading, spacing: 4) {
            Button { if !live { place?.stay() }; withAnimation(.snappy(duration: 0.22)) { open.toggle() } } label: {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Lamp(color: lamp(shown), pulse: live && shown.contains { $0.state == .running || $0.state == .waiting }).firstLine(of: .small)
                    Text(summary(shown)).voice(.small, Ink.soft).multilineTextAlignment(.leading)
                    Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).rotationEffect(.degrees(open ? 90 : 0)).firstLine(of: .small).accessibilityHidden(true)
                }
                .target()
            }
            .buttonStyle(.plain).accessibilityValue(open ? "Expanded" : "Collapsed")
            if !open, live { ForEach(shown.filter { $0.state == .running && ($0.tool == FolderTool.tool.name && !$0.result.isEmpty || $0.result == ActCheck.checking) }) { doing($0.result) } }
            if open {
                VStack(alignment: .leading, spacing: 12) {
                    let quiet = JobTold.quiet(shown, live: live)
                    ForEach(shown) { s in
                        let failedRead = ReadPageCard.failedCard(s)
                        VStack(alignment: .leading, spacing: 2) {
                            line {
                                Text(s.corrected == nil ? s.heading : ActCheck.titled(s.tool)).voice(.smallStrong)
                                if s.corrected == nil { Text(failedRead != nil ? "failed" : quiet.contains(s.id) ? "tried" : s.word).voice(.small, Ink.faint) }
                            }
                            // What the model wrote before this call: the model at work, quiet and under the step it led to.
                            if let said = s.said, !said.isEmpty { Text(IdWords.plain(said, IdWords.names("", shown, folders))).voice(.small, Ink.soft).lineLimit(4) }
                            if let why = s.corrected { Text(why).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) } else if let failedRead {
                                Text(failedRead.host).voice(.mono, Ink.soft).lineLimit(type.isAccessibilitySize ? 2 : 1)
                                Text(failedRead.reason.isEmpty ? "Could not read this page." : failedRead.reason).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                ReadStepActions(card: failedRead, temporary: temporary, privateBrowser: privateBrowser)
                            } else {
                                if case let a = s.about(IdWords.names("", shown, folders)), !a.isEmpty { Text(a).voice(.small, Ink.faint).lineLimit(s.tool == CodeRun.name ? 20 : type.isAccessibilitySize ? nil : 3) }
                                let ways = PastChats.ways(s)
                                // What such a search found is words for the model. The chats are what a person can use.
                                if ways.isEmpty, case let (warns, shown) = StepText.warned(StepText.shown(s.tool, s.result)) {
                                    // A mail asked the assistant to act. Its lamp is the warning, and the words say what became of it.
                                    if warns { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber); Text(StepText.warns).voice(.small, Ink.text) } }
                                    if !shown.isEmpty { Text(shown).voice(.small, Ink.soft).lineLimit(type.isAccessibilitySize ? nil : 4) }
                                }
                                ChatLinks(ways: ways)
                                if let list, behind.contains(s) {
                                    let on = lists.contains(s.id)
                                    Button(on ? "Hide them" : "Show them") { place?.stay(); if on { lists.remove(s.id) } else { lists.insert(s.id) } }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("\(on ? "Hide" : "Show") what was looked up")
                                    if on { list(s) }
                                }
                                if let track, MailTools.mail(of: s) != nil { Button("Keep track of this") { track(s) }.buttonStyle(WordButton(color: Ink.text)).accessibilityHint("Makes a folder for the matter of this mail") }
                                if add != nil, !folders.isEmpty, MailTools.mail(of: s) != nil { Button("Add to a folder") { adding = s; picks = true }.buttonStyle(WordButton(color: Ink.text)).accessibilityHint("Puts this mail into a folder you have") }
                            }
                        }
                        .accessibilityElement(children: !behind.contains(s) && failedRead == nil && PastChats.ways(s).isEmpty && (track == nil && (add == nil || folders.isEmpty) || MailTools.mail(of: s) == nil) ? .combine : .contain)
                        .overlay(alignment: .topLeading) { Lamp(color: failedRead != nil ? Ink.red : s.corrected != nil ? Ink.amber : quiet.contains(s.id) ? Ink.faint : s.color, pulse: s.state == .running, size: 11).offset(x: -25.5, y: 4) }
                    }
                }
                .padding(.leading, 28)
                .background(alignment: .leading) { HStack(spacing: 3) { ForEach(0..<2, id: \.self) { _ in Rectangle().fill(Ink.line).frame(width: 2) } }.padding(.leading, 4).padding(.vertical, 4) }
            }
        }
    }
    private var picking: [Choice] {
        guard let s = adding, let add else { return [] }
        return FolderPick.add(folders).map { f in Choice(label: f.shown, icon: "tray.full") { add(s, f) } }
    }
    enum StepsLamp { case amber, faint, red, green }
    static func stepsLamp(_ list: [Step], live: Bool = false) -> StepsLamp {
        if list.contains(where: { [.running, .waiting, .unsure].contains($0.state) }) { return .amber }
        let quiet = JobTold.quiet(list, live: live)
        if list.allSatisfy({ $0.state == .skipped || quiet.contains($0.id) }) { return .faint }
        let active = list.filter { $0.state != .skipped && !quiet.contains($0.id) }
        let failed = active.count { $0.state == .failed || $0.readPage?.failed == true }
        if failed > 0 && failed >= active.count { return .red }
        if failed > 0 { return .amber }
        return .green
    }
    private func lamp(_ list: [Step]) -> Color {
        switch Self.stepsLamp(list, live: live) {
        case .amber: Ink.amber
        case .faint: Ink.faint
        case .red: Ink.red
        case .green: Ink.green
        }
    }
    private func summary(_ list: [Step]) -> String {
        if live, let now = list.last, now.state == .running { return FolderTool.title(now) ?? now.label }
        if live, list.last?.corrected != nil { return ActCheck.correcting }
        let corrected = list.count { $0.corrected != nil }
        let quiet = JobTold.quiet(list, live: live)
        let failed = list.count { $0.state == .failed && !quiet.contains($0.id) || $0.readPage?.failed == true }
        return list.count == 1 ? (corrected > 0 ? ActCheck.titled(list[0].tool) : list[0].heading) : "\(list.count) steps" + (failed > 0 ? ", \(failed) failed" : "") + (corrected > 0 ? ", \(corrected) corrected" : "")
    }
}

/// The way to the saved chats that a search found. Quiet, because it stands under an answer and is not a part of it.
struct ChatLinks: View {
    let ways: [PastChats.Way]
    @State private var gone = false
    @Environment(Router.self) private var router
    var body: some View {
        if !ways.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(ways) { w in
                    Button { gone = !router.open(ref: w.id) } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "bubble.left").foregroundStyle(Ink.faint).accessibilityHidden(true)
                            Text(w.title).underline().multilineTextAlignment(.leading)
                        }
                        .voice(.small, Ink.soft).target()
                    }
                    .buttonStyle(.plain).accessibilityHint("Opens the chat")
                }
            }
            .choices($gone, "That chat is not on this iPhone any more.")
        }
    }
}

/// The question before a tool does something. It is drawn by the app and nothing the model sends can change how it looks.
struct ApprovalCard: View {
    let approval: Approval
    var focusOnAppear = true
    /// In Live: the card gets a height, its words scroll in it when they have to, and its buttons are always whole.
    var fits = false
    let answer: (Approval.Answer) -> Void
    @AccessibilityFocusState private var focus: Bool
    @Environment(\.dynamicTypeSize) private var type
    @State private var expanded = false
    @ScaledMetric(relativeTo: .body) private var strongSize: CGFloat = 17
    @ScaledMetric(relativeTo: .subheadline) private var smallSize: CGFloat = 15
    /// A day has to be picked first.
    private var open: Bool { approval.open }
    private var low: Bool { fits && type.isAccessibilitySize }
    /// All but the buttons scrolls. Where a password goes is read whole before it is typed.
    private var rolls: Bool { low && approval.secret == nil }
    private var lasting: Bool { !open && !approval.once && approval.shown?.steps.isEmpty != true }
    /// What it is. A `title` takes the place of the plain words, and is not read out when `more` is.
    private func bar(_ title: String?, more: Bool = false) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) { if !low { Lamp(color: Ink.amber, pulse: true).firstLine(of: .label) }; if let plan = approval.shown { Text(rolls ? plan.brief : plan.title).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityLabel("Permission request. \(rolls ? plan.brief : plan.title) \(plan.steps.isEmpty ? plan.facts : "")").accessibilityFocused($focus) } else if let title { Group { if approval.secret == nil { Text(title).voice(.strong) } else { SiteWords(title, .strong) } }.fixedSize(horizontal: false, vertical: true).accessibilityHidden(more) } else { Stencil("Needs your OK", Ink.text) }; Spacer(minLength: 0) }
            .padding(.horizontal, 14).padding(.vertical, type.isAccessibilitySize ? 6 : 10).background(Ink.amberFill)
    }
    private var always: some View { Button(approval.alwaysLabel) { answer(.always) }.buttonStyle(WordButton(color: Ink.text)) }
    var body: some View {
        let lines = approval.words.split(separator: "\n", maxSplits: 1).map(String.init)
        // Large text leaves the words little room: then all but the buttons scrolls, and the bar says what the yes is for.
        let title = low && approval.shown == nil && MailTools.folded(approval.step.tool, approval.words) == nil ? lines.first : nil
        // The keyboard leaves room for the website and not for the sentence around it.
        let site = title == nil || approval.secret?.typing != true ? "" : approval.secret?.website ?? ""
        VStack(alignment: .leading, spacing: 0) {
            if !rolls { bar(site.isEmpty ? title : site, more: lines.count > 1) }
            Scrolled(on: fits) { VStack(alignment: .leading, spacing: 0) {
            if rolls { bar(title, more: lines.count > 1) }
            if let plan = approval.shown {
                EventPlanView(plan: plan, always: open || approval.once ? nil : approval.alwaysLabel) { answer(.always) }.id(ObjectIdentifier(plan))
            } else {
                let many = MailTools.folded(approval.step.tool, approval.words)
                // Text that is large folds as a whole, so one tap shows the addresses too.
                let to = many.map { "To \($0.to.count) addresses" + (type.isAccessibilitySize && expanded ? ":\n" + $0.to.joined(separator: "\n") : "") } ?? ""
                let head = many.map { $0.top.split(separator: "\n", maxSplits: 1).map(String.init) } ?? lines
                let first = head.first ?? approval.step.label, body = (Array(head.dropFirst()) + (to.isEmpty ? [] : [to]) + (many.map { type.isAccessibilitySize ? [$0.rest] : [] } ?? [])).joined(separator: "\n")
                let full = body.isEmpty ? first : first + "\n" + body
                // Where a password goes is read whole before it is typed, and in Live a yes can be spoken without a look at what is folded.
                let fold = type.isAccessibilitySize && full.count > 30 && approval.secret == nil && !fits
                VStack(alignment: .leading, spacing: type.isAccessibilitySize ? 2 : 6) {
                    let site = approval.secret != nil && title == nil
                    if site { SiteWords(first, .strong).fixedSize(horizontal: false, vertical: true).accessibilityLabel("Permission request. \(first)").accessibilityFocused($focus) }
                    let told = (Text(title == nil && !site ? first : "").font(Face.text(strongSize, 700)) + Text(body.isEmpty ? "" : (title == nil && !site ? "\n" : "") + body).font(Face.text(smallSize)).foregroundColor(Ink.soft))
                        .multilineTextAlignment(.leading)
                        .lineLimit(fold && !expanded ? 3 : nil).fixedSize(horizontal: false, vertical: true)
                    if site { told } else {
                        told.accessibilityElement(children: .ignore).accessibilityLabel("Permission request. \(many == nil ? approval.words : full)").accessibilityFocused($focus)
                    }
                    if fold {
                        Button(expanded ? "Show less" : "Show more") { expanded.toggle() }.buttonStyle(WordButton(color: Ink.text))
                    } else if let many {
                        if expanded { Text(many.to.joined(separator: "\n")).font(Face.text(smallSize)).foregroundStyle(Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.leading, 12) }
                        Button(expanded ? "Show fewer" : "Show all addresses") { expanded.toggle() }.buttonStyle(WordButton(color: Ink.text))
                        Text(many.rest.trimmingCharacters(in: .whitespacesAndNewlines)).font(Face.text(smallSize)).foregroundStyle(Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, type.isAccessibilitySize ? 6 : 14)
                // Under the buttons it would take the room of the question.
                if low, lasting { always.padding(.horizontal, 14) }
            }
            } }
            if let secret = approval.secret { SecretEntry(secret: secret, names: !fits) { answer(.once) }.padding(.horizontal, 14).padding(.bottom, 12) }
            VStack(spacing: type.isAccessibilitySize ? 0 : 2) {
                ActionPair {
                    Button("Not now") { answer(.no) }.buttonStyle(OutlineButton())
                } main: {
                    Button(approval.shown.flatMap { $0.steps.isEmpty ? $0.yes : nil } ?? approval.yes) { answer(.once) }.buttonStyle(MainButton()).disabled(open)
                }
                if lasting, !low || approval.shown != nil { always } else { Color.clear.frame(height: 8) }
            }
            .padding([.horizontal, .bottom], type.isAccessibilitySize ? 10 : 14).padding(.bottom, -8)
        }
        .clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.amber, lineWidth: 2) }
        .sensoryFeedback(.warning, trigger: approval.id, condition: { _, _ in true })
        .onAppear { if focusOnAppear { focus = true } }
    }
}

/// `content` in a scroll view that is no higher than it, or as it is. Where it does not fit, an arrow under it says so and goes on by a page.
private struct Scrolled<Content: View>: View {
    let on: Bool
    @ViewBuilder let content: Content
    @State private var position = ScrollPosition(edge: .top)
    /// How much is hidden in all, how far it is scrolled, and the height that is seen.
    @State private var hidden: CGFloat = 0
    @State private var at: CGFloat = 0
    @State private var page: CGFloat = 0
    private var end: Bool { at >= hidden - 1 }
    var body: some View {
        if on {
            Snug {
                ScrollView { content }.scrollPosition($position).scrollBounceBehavior(.basedOnSize).fades()
                    .onScrollGeometryChange(for: [CGFloat].self) { g in
                        [g.contentSize.height - g.containerSize.height, g.contentOffset.y, g.containerSize.height]
                    } action: { _, now in hidden = now[0]; at = now[1]; page = now[2] }
                ZStack {
                    if hidden > 1 {
                        Button { withAnimation { position.scrollTo(y: end ? 0 : min(hidden, at + page * 0.75)) } } label: {
                            Image(systemName: end ? "chevron.up" : "chevron.down").font(.system(size: 20, weight: .bold)).foregroundStyle(Ink.amberText)
                                .frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle().inset(by: -8))
                        }
                        .buttonStyle(.plain).accessibilityLabel(end ? "Back to the top" : "More below")
                    }
                }
            }
        } else { content }
    }
}

/// A step that was cut in the middle, and nobody can tell whether it was done. Only the person can look, so only they can have it done again.
struct UnsureStep: View {
    let step: Step, names: [String: String]
    /// Nil while something else runs, or when a secret of the call was not kept.
    let again: (() -> Void)?
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 4) {
                Text(step.label).voice(.strong)
                if case let what = step.about(names), !what.isEmpty { Text(MailCard.breaksIn(what)).voice(.small, Ink.soft) }
                Text(CutStep.line).voice(.body)
            }
            .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
            if let again { Button(CutStep.again, action: again).buttonStyle(WordButton(color: Ink.text)) }
        }
        .padding(.horizontal, 14).padding(.top, 10).padding(.bottom, again == nil ? 10 : 2)
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.amber, lineWidth: 2) }
    }
}

/// What a decided approval leaves behind.
struct ReceiptView: View {
    let step: Step
    /// Takes back what the step added. Nil while the answer still runs.
    var undo: ((Step) async -> Bool)?
    /// Takes back an `app_change` through its receipt.
    var change: ((Step) async -> Bool)?
    var folder: Folder? = nil
    var addToFolder: ((Step, Folder) -> Void)? = nil
    var takeBacks = TakeBacks.shared
    var body: some View { if step.tool == NearTool.name, step.state == .done { NearReceipt(step: step) } else { PlainReceipt(step: step, undo: undo, change: change, folder: folder, addToFolder: addToFolder, takeBacks: takeBacks) } }
    /// Undo only once the calendar said that the events are there: one that did not answer may hold the delete as well.
    static func offers(_ answer: TakeBacks.Answer?) -> Bool { answer == .there }
    /// What went into a calendar of an account brings its way back along, and the calendar of iOS knows nothing of it.
    static func offers(_ s: Step, _ answer: TakeBacks.Answer?) -> Bool { s.adds?.isEmpty == false || offers(answer) }
    static let stalled = "The calendar did not answer in time, so Undo is not offered. Delete it in the Calendar app."
    /// What a screen reader says of a receipt: without Undo, why.
    static func spoken(_ words: String, _ answer: TakeBacks.Answer?) -> String { answer == .stalled ? "\(words). \(stalled)" : words }
}

private struct PlainReceipt: View {
    let step: Step
    let undo: ((Step) async -> Bool)?
    let change: ((Step) async -> Bool)?
    let folder: Folder?
    let addToFolder: ((Step, Folder) -> Void)?
    let takeBacks: TakeBacks
    @State private var set = false
    @State private var stuck = false
    @State private var undoing = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        // In large text the words need the whole line.
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 10))
        let bad = step.state == .failed || step.tool == SelfHelp.changeName && step.result.hasPrefix("Still not working")
        let edge = step.state == .done && !bad ? Ink.green : bad ? Ink.red : Ink.line
        l {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Lamp(color: step.state == .done && !bad ? Ink.green : bad ? Ink.red : Ink.faint).firstLine(of: .small)
                Text(words).voice(.small).frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityLabel(stuck ? words : ReceiptView.spoken(words, answer))
            }
            .padding(.vertical, 10)
            if step.settings == true { OpenSettings().buttonStyle(WordButton()) }
            if set, let id = step.alarm { Button("Cancel") { Phone.cancel(id); set = Phone.stillSet(id) }.buttonStyle(WordButton()).accessibilityLabel("Cancel \(step.label.lowercased())") }
            if [SelfHelp.changeName, NotForMeTool.name].contains(step.tool), step.undo != nil, let change { Button(undoing ? "Undoing" : "Undo") { takeBackChange(change) }.buttonStyle(WordButton()).disabled(undoing).accessibilityLabel(undoing ? "Undoing" : "Undo, take back this change") }
            else if changed, step.events?.isEmpty != false, undo != nil { Button(undoing ? "Undoing" : "Undo", action: takeBack).buttonStyle(WordButton()).disabled(undoing).accessibilityLabel(undoing ? "Undoing" : "Undo, put the calendar back as it was") }
            else if ReceiptView.offers(step, answer), undo != nil { Button(undoing ? "Undoing" : "Undo", action: takeBack).buttonStyle(WordButton()).disabled(undoing).accessibilityLabel(undoing ? "Undoing" : "Undo, take out of the calendar") }
            if step.events?.isEmpty == false, step.undo == nil, let folder, let addToFolder {
                Button("Also add to \(folder.shown)") { addToFolder(step, folder) }.buttonStyle(WordButton(color: Ink.redText))
            }
        }
        .padding(.horizontal, 14).padding(.bottom, type.isAccessibilitySize ? 10 : 0).frame(minHeight: 44).card(edge, fill: step.state == .done && !bad ? Ink.green.opacity(0.12) : .clear)
        .accessibilityElement(children: step.events == nil && !changed ? .combine : .contain)
        .onAppear(perform: look)
        // An event that the Undo of another step put back has a new name.
        .onChange(of: step.events) { look() }
    }
    /// It changed events that were there, and can put them back.
    private var changed: Bool { [EventPlan.name, CalendarChange.name].contains(step.tool) && step.undo != nil }
    private var answer: TakeBacks.Answer? { step.events.flatMap { takeBacks.answers[$0] } }
    private func look() {
        set = step.alarm.map(Phone.stillSet) ?? false
        if let ids = step.events, !ids.isEmpty, step.adds?.isEmpty != false { takeBacks.ask(ids) }
    }
    private func takeBack() {
        guard !undoing else { return }
        undoing = true
        Task { @MainActor in
            defer { undoing = false }
            if await undo?(step) == true { takeBacks.taken(step.events ?? []) } else { stuck = true }
        }
    }
    private func takeBackChange(_ act: @escaping (Step) async -> Bool) {
        guard !undoing else { return }
        undoing = true
        Task { @MainActor in
            defer { undoing = false }
            stuck = await !act(step)
            AccessibilityNotification.Announcement(stuck ? FactCards.since : "Taken back").post()
        }
    }
    private var words: String {
        if step.state == .skipped { return "Skipped. \(step.label)" }
        // The Undo stays: once a later change is taken back, this one can go too.
        if stuck, [SelfHelp.changeName, NotForMeTool.name].contains(step.tool) { return FactCards.since }
        if step.tool == SelfHelp.changeName { return SelfHelp.receipt(step.result) }
        if step.tool == NotForMeTool.name, step.state == .done { return NotForMeTool.receipt(step.result) }
        // Why a script failed is for the model. The steps above the answer have it.
        if step.state == .failed && step.settings == true { return step.result }
        if step.state == .failed { return "\(step.label): failed." + (step.tool == CodeRun.name ? "" : " \(step.result)") }
        let how = switch step.decision { case .always, nil: "always allowed"; case .auto: "auto mode"; default: "once" }
        if changed {
            if stuck { return "Not all of it was taken back, because it was changed since. Look in the Calendar app." }
            return CalendarChange.receipt(step.result) + ", \(how)"
        }
        if step.tool == CalendarChange.name, step.events?.isEmpty == true { return EventPlan.isBack(step.result) ? step.result : EventPlan.before }
        if [EventPlan.name, CalendarChange.name].contains(step.tool), step.events == nil { return step.tool == EventPlan.name ? EventPlan.already : "Nothing to change in the calendar" }
        if let events = step.events {
            if stuck { return "Not taken back. Delete it in the Calendar app." }
            if events.isEmpty { return EventPlan.isBack(step.result) ? step.result : EventPlan.out }
            return (events.count == 1 ? "Event" : "\(events.count) events") + " added to your calendar, \(how)"
        }
        let receipt = Tools.named(step.tool)?.receipt ?? ""
        let what = step.alarm != nil ? (step.result.hasSuffix(".") ? String(step.result.dropLast()) : step.result) : receipt.isEmpty ? "\(step.label): done" : receipt
        return "\(what), \(how)"
    }
}

/// One item of the thread.
struct EntryView: View {
    let entry: Entry, chat: ChatModel, aloud: ReadAloud
    let newest: Bool
    var composerFocused: Bool = false
    let show: (Entry) -> Void
    @State private var power: PowerSheet?
    @State private var another: Job?
    @State private var reports = false
    @State private var decides = false
    @State private var wrote = false
    @State private var picks = false
    @State private var asks = false
    @State private var openSearch = false
    @State private var openAddMail = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if let by = chat.heads(entry) { VStack(alignment: .leading, spacing: 12) { AnotherAnswer(model: by); item } } else { item }
    }
    @ViewBuilder private var item: some View {
        switch entry.kind {
        case .memory:
            RememberedNote(text: entry.text) { chat.undoMemory(entry) }
        case .memoryOffer:
            if let o = MemoryOffer(entry.text), o.state == MemoryOffer.open { MemoryOfferCard(offer: o) { chat.answerOffer(entry, keep: $0) } }
        case .fault:
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.red).firstLine(of: .label); Stencil(entry.service?.title ?? (entry.without != nil ? "The picture was not changed" : entry.cut ? "Cut off" : "Did not run"), Ink.redText) }
                Text(entry.text).voice(.small)
                if newest, !chat.busy {
                    Wrap(gap: 18) {
                        let at = entry.place.flatMap(chat.app.settings.server(_:)) ?? chat.app.settings.of(.chat), plan = at.service == .chatGpt
                        if entry.service == .usage { ManageUsage() }
                        if plan, entry.service == .signedOut || entry.service == .planOff { Button(ChatGptView.go) { power = .again(at) }.buttonStyle(WordButton()) }
                        if entry.service == .signedOut, !plan, let s = at.service { Button(s == .openRouter ? "Sign in again" : "Paste a new key") { power = .again(at) }.buttonStyle(WordButton()) }
                        if entry.cut, entry.another == nil { Button("Go on") { chat.submit(ChatModel.goOn) }.buttonStyle(WordButton()) }
                        // Asked anew, a step that may have been done would be done again.
                        let anew = !chat.onlyGoOn(entry)
                        if anew, let w = entry.without { Button("Change it without \(w)") { chat.regenerate(alone: true) }.buttonStyle(WordButton()) }
                        if anew { Button("Try again") { chat.regenerate() }.buttonStyle(WordButton()) }
                        if anew, entry.without == nil, let o = offer { Button("Ask another model") { ask(o) }.buttonStyle(WordButton()).sheet(isPresented: $picks) { AskAnotherSheet(chat: chat) } }
                        if let why = entry.service, why != .busy, why != .message { Button("Use another server") { another = entry.place == nil || entry.another != nil ? .chat : .images }.buttonStyle(WordButton()) }
                    }
                    .padding(.bottom, -12)
                    .sheet(item: $power) { $0 }.sheet(item: $another) { AnotherServer(job: $0) }
                }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.red, fill: .clear)
        case .picture:
            VStack(alignment: .leading, spacing: 6) {
                let set = chat.takes(entry)
                if set.count > 1 { grid(set) } else { picture("Picture") { PictureView(store: chat.store, file: $0, label: ServicePicture.isService(entry.made) ? "Picture from a service" : entry.text) } }
                if !entry.text.isEmpty { Text(entry.text).voice(.small, Ink.faint).lineLimit(2) }
                madeLine
                if !entry.foot.isEmpty { Text(entry.foot).voice(.small, Ink.faint) }
                HStack(spacing: 0) {
                    if newest, !chat.busy, !ServicePicture.isService(entry.made) { icon("Draw again", "arrow.clockwise") { chat.regenerate() } }
                    more
                }
                .padding(.leading, -10)
            }
        case .card: CardView(kept: entry.text, picks: entry.picks, pick: chat.busy ? nil : { chat.pick(entry, $0) })
        case .document: if let c = DocCard.of(entry) { DocumentEntry(card: c, chat: chat, newest: entry.id == chat.entries.last { $0.kind != .fault }?.id) }
        case .research: if let r = entry.research { ResearchCard(entry: entry, run: r, desk: chat.app.research) }
        case .bill: if let b = entry.bill { BillCard(entry: entry, bill: b, chat: chat) }
        case .form: if let f = entry.form { FormCardView(entry: entry, form: f, chat: chat) }
        case .letter: if let n = entry.letter { LetterCard(entry: entry, note: n, chat: chat) }
        case .folder:
            if let n = FolderTool.tidyCount(entry.text) { TidyChatCard(count: n) }
            else if let c = FolderSlip(entry.text)?.people { PeopleChatCard(entry: entry, card: c, chat: chat) }
            else if let s = FolderSlip(entry.text), let p = s.plan { DayPlanCard(card: p, live: !chat.busy && chat.app.folders.folder(s.folder)?.state == .kept) { chat.tap(p, $0, entry) } }
            else { FolderCard(FolderSlip(entry.text), here: chat.exchange != nil) { chat.undoNote(entry) } }
        case .audio: if let n = entry.audio { AudioCard(entry: entry, note: n, chat: chat) }
        case .selfHelp: StateCardView(state: SelfHelp.readState(entry.text), chat: chat)
        case .messageDraft: if let n = MessageDraftNote.of(entry.text) { MessageDraftCard(entry: entry, note: n) }
        case .shopDraft: if let n = ShopDraftNote.decode(entry.text) { ShopDraftCardRow(entry: entry, note: n) }
        case .shopListing: if let n = ShopListingNote.decode(entry.text) { ShopListingCardRow(entry: entry, note: n) }
        case .doctors: DoctorChatCardRow(entry: entry, chat: chat)
        case .computerJob: if let n = JobNote.of(entry.text) { JobCardRow(entry: entry, note: n) }
        case .computerSignIn: if let n = SignInNote.of(entry.text) { SignInCardRow(note: n) { chat.lookAgain(entry) }.disabled(chat.busy) }
        case .shopIdeas: if let n = ShopIdeasNote.decode(entry.text) { ShopIdeasCardRow(entry: entry, note: n) }
        case .watchDraft:
            if let n = WatchDraftNote.decode(entry.text) {
                WatchDraftCardRow(entry: entry, note: n)
            } else {
                Text(WatchDraftNote.fallbackText(from: entry.text)).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
        case .watchUpdate:
            if let n = WatchUpdateNote.decode(entry.text) {
                WatchUpdateCardRow(entry: entry, note: n)
            } else {
                Text(entry.text).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
        case .photo: question
        case .text: entry.role == .user ? AnyView(question) : AnyView(answer)
        }
    }

    /// Where a changed picture came from, what the server could not do with a photo, and the way out when the words may not have been a change.
    @ViewBuilder private var madeLine: some View {
        let made = entry.made, label = ImageChange.label(made), note = ImageChange.note(made), origin = chat.origin(entry)
        if let note { Text(note).voice(.small, Ink.soft) }
        if label != nil || note != nil {
            Wrap(gap: 18) {
                if let label {
                    if let origin { Button(label) { show(origin) }.buttonStyle(WordButton(color: Ink.text)).accessibilityHint("Opens the picture that it was made from") } else if note == nil { Text(label).voice(.small, Ink.soft).frame(minHeight: 44) }
                }
                if note != nil { Button("Use another server") { another = .images }.buttonStyle(WordButton()) }
                if made?.unsure == true, chat.app.caps.images, !chat.busy { Button("New picture") { chat.newPicture(entry) }.buttonStyle(WordButton()) }
            }
            .sheet(item: $another) { AnotherServer(job: $0) }
        }
    }

    /// Several pictures of one request, two to a row. What is done with one of them is done where it is open.
    private func grid(_ set: [Entry]) -> some View {
        VStack(spacing: 8) {
            ForEach(Array(stride(from: 0, to: set.count, by: 2)), id: \.self) { i in
                HStack(spacing: 8) {
                    tile(set[i], i, set.count)
                    if i + 1 < set.count { tile(set[i + 1], i + 1, set.count) } else { Color.clear.aspectRatio(1, contentMode: .fit) }
                }
            }
        }
    }
    private func tile(_ e: Entry, _ at: Int, _ n: Int) -> some View {
        Color.clear.aspectRatio(1, contentMode: .fit).overlay {
            if let f = e.file, !chat.removal.things.contains(.picture(e)) {
                Button { show(e) } label: { PictureView(store: chat.store, file: f, label: "Picture \(at + 1) of \(n). \(e.text)", most: 800, fills: true).clipShape(.rect(cornerRadius: 14)).contentShape(.rect) }
                    .buttonStyle(.plain).accessibilityHint("Opens the picture")
            } else { gone(e).padding(8).frame(maxWidth: .infinity, maxHeight: .infinity).card(fill: .clear) }
        }
        .clipShape(.rect(cornerRadius: 14))
    }
    @ViewBuilder private func gone(_ e: Entry) -> some View {
        VStack(spacing: 0) {
            Text("Picture deleted").voice(.small, Ink.soft).multilineTextAlignment(.center)
            if chat.removal.things.contains(.picture(e)) { Button("Undo") { chat.removal.undo() }.buttonStyle(WordButton()) }
        }
    }

    /// The picture of this message, or the line that says it was deleted.
    @ViewBuilder private func picture(_ name: String, _ view: (String) -> some View) -> some View {
        let removed = chat.removal.things.contains(.picture(entry))
        if entry.gone || removed {
            DeletedLine(what: name, undo: removed ? { chat.removal.undo() } : nil)
        } else if let f = entry.file { Button { show(entry) } label: { view(f) }.buttonStyle(.plain).accessibilityHint(chat.app.hides(chat.app.asks(entry, in: chat.store)) ? PrivacyWords.lockedHint : "Opens the picture") }
    }

    private var question: some View {
        VStack(alignment: .trailing, spacing: 6) {
            picture("Photo") { PictureView(store: chat.store, file: $0, label: "Attached photo", most: 800).frame(maxWidth: type.isAccessibilitySize && chat.app.asks(entry, in: chat.store) ? 250 : 220) }
            FileChips(files: entry.files, chat: chat)
            if !entry.text.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    if !entry.part.isEmpty { PartQuote(part: entry.part, lines: 3, color: Ink.ground) }
                    Text(LiveLook.shown(entry.text)).voice(.body, Ink.ground)
                }
                .padding(.horizontal, type.isAccessibilitySize ? 10 : 16).padding(.vertical, type.isAccessibilitySize ? 9 : 11)
                    .background(Ink.text, in: .rect(topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 3, topTrailingRadius: 18))
                    .onLongPressGesture { asks = true }
                    .accessibilityAction(named: "Copy") {
                        chat.residue.request(.copy, isTemporary: chat.temporary) { UIPasteboard.general.string = LiveLook.shown(entry.text) }
                    }
                    .choices($asks, "Your message") {
                        [Choice(label: "Copy", icon: "doc.on.doc") {
                            chat.residue.request(.copy, isTemporary: chat.temporary) { UIPasteboard.general.string = LiveLook.shown(entry.text) }
                        }]
                    }
            }
            if chat.temporary {
                let hiddenCount = TempPrivacyUI.placeholderCount(in: entry.text, vault: chat.redactionVault)
                if hiddenCount > 0 {
                    Text(TempPrivacyUI.hiddenSentLine(count: hiddenCount))
                        .voice(.small, Ink.faint)
                }
            }
        }
        .padding(.leading, type.isAccessibilitySize ? 0 : 48).frame(maxWidth: .infinity, alignment: .trailing)
    }

    /// What was taken back stands below the words, which were written before and still say that it is there.
    @ViewBuilder private func receipts(gone: Bool, _ told: Set<String> = []) -> some View {
        let f = chat.temporary ? nil : chat.activeOpenFolder
        // A reminder whose card is drawn has its state there.
        let drawn = Set(CardsAside.placed(entry.steps, entry.text).compactMap { Int($0.id) }.map { entry.steps[$0] }.filter { $0.card?.kind == FactCard.reminder }.map(\.id))
        let quiet = JobTold.quiet(entry.steps, live: false)
        if !gone {
            let names = IdWords.names("", entry.steps, chat.app.store.folders)
            ForEach(entry.steps.filter { $0.state == .unsure }) { s in UnsureStep(step: s, names: names, again: chat.busy || !CutStep.whole(s) ? nil : { chat.doAgain(s, entry) }).padding(.vertical, 4) }
        }
        // One Undo, one note.
        let steps = entry.steps, back = gone ? steps.filter { EventPlan.isBack($0.result) } : [], note = back.first { $0.result == EventPlan.out } ?? back.last
        ForEach(steps.enumerated().filter { i, s in s.receipted && s.state != .unsure && s.corrected == nil && !told.contains("\(entry.id)#\(i)") && !quiet.contains(s.id) && !drawn.contains(s.id) && (s.events?.isEmpty == true) == gone
            && (note == nil || s == note || !back.contains(s) || back.contains { $0.result.hasPrefix(EventPlan.out + ",") }) }.map(\.element)) { s in
            ReceiptView(step: s, undo: { await chat.takeBack($0, entry) }, change: { await chat.takeBackChange($0, entry) }, folder: f, addToFolder: { chat.addCalendarReceiptToFolder($0, to: $1) }).padding(.bottom, 4)
        }
    }
    /// The events that the answer wrote, as they stand now.
    private func result(_ g: EventGroup) -> some View {
        let steps = EventResults.places(chat.entries).filter { p in !p.tap && g.rows.contains { $0.id == p.id } }, mine = Set(g.step.map(\.id))
        let f = chat.temporary || g.events.contains(where: \.gone) || !g.rows.flatMap(\.made).allSatisfy({ $0.how == .added }) ? nil : chat.activeOpenFolder
        return EventResultView(group: g, desk: chat.events, auto: steps.contains { mine.contains($0.id) && $0.step.decision == .auto }, written: EventResults.last(EventResults.rows(chat.entries)),
                               folder: f.map { "Also add to \($0.shown)" } ?? "", onFolder: { if let f { for p in steps { chat.addCalendarReceiptToFolder(p.step, to: f) } } })
            .padding(.vertical, 4)
    }
    private var explainRef: ExplainRef? {
        ExplainChats.of(chat.chat?.id, chat.app.links)
    }
    private var isFirstExplainAnswer: Bool {
        guard explainRef != nil, entry.role == .assistant, entry.kind == .text, !entry.text.isEmpty else { return false }
        let idx = HealthHub.firstExplainAssistantIndex(entries: chat.entries.map {
            (role: $0.role == .assistant ? "assistant" : "user", isText: $0.kind == .text, hasText: !$0.text.isEmpty)
        })
        guard let idx else { return false }
        return chat.entries[idx].id == entry.id
    }
    @ViewBuilder private func answerText(_ explain: ExplainRef?) -> some View {
        let restoredText = chat.displayText(for: entry)
        if let explain {
            let targetFolder = explain.leads ? chat.app.store.folder(explain.folder) : nil
            let meta = HealthHub.explainPaperMeta(ref: explain, mails: targetFolder?.mails ?? [], entries: targetFolder?.entries ?? [])
            let savedAlready = targetFolder?.told.savedExplains["\(explain.mail)"] != nil
            ExplainReportCard(
                text: CalendarText.shown(restoredText),
                ref: explain,
                paperMeta: meta,
                region: HealthRegion.current,
                alreadySaved: savedAlready,
                onSaveToPaper: targetFolder.map { f in { summary in
                    _ = chat.app.folders.work.saveExplainSummary(f, mailId: explain.mail, summary: summary)
                } }
            )
            .id(entry.id)
        } else if !restoredText.isEmpty {
            let shown = IdWords.plain(restoredText, IdWords.names(restoredText, entry.steps, chat.app.store.folders))
            WithAnswerPlaces(answer: shown, steps: entry.steps) { MarkdownView(text: CalendarText.shown(shown), charts: true) }
        }
    }
    private var answer: some View {
        let explain = isFirstExplainAnswer ? explainRef : nil
        return VStack(alignment: .leading, spacing: 8) {
            let results = EventResults.may(entry) ? chat.results : [], behind = CardsAside.behind(entry.steps)
            if !entry.steps.isEmpty, !WeatherTool.alone(entry.steps) { TrackView(steps: entry.steps, track: chat.tracks ? { chat.keepTrack(of: $0) } : nil, folders: chat.temporary ? [] : chat.app.store.folders, add: { chat.add($0, to: $1) }, temporary: chat.temporary, privateBrowser: chat.app.settings.privateBrowser, behind: behind.sorted().map { entry.steps[$0] }) { s in AnyView(AnswerCards(steps: [s], said: "", chat: chat) { _, _ in }) } }
            ForEach(results.filter { $0.home == entry.id.uuidString && !$0.events.isEmpty }) { result($0) }
            receipts(gone: false, Set(results.flatMap(\.rows).map(\.id)))
            answerText(explain)
            AnswerCards(steps: entry.steps, said: entry.text, chat: chat) { chat.change(card: $1, at: $0, of: entry) }
            ForEach(SetUpLinkTool.offers(entry.steps)) { s in if let o = s.setUp { SetUpCardView(step: s, offer: o, chat: chat, entry: entry).padding(.vertical, 4) } }
            SearchSourceLine(steps: entry.steps, temporary: chat.temporary, privateBrowser: chat.app.settings.privateBrowser)
            ReadCards(steps: entry.steps, temporary: chat.temporary, privateBrowser: chat.app.settings.privateBrowser, hasAnswer: !entry.text.isBlank, finished: true)
            receipts(gone: true)
            ChatLinks(ways: PastChats.unlinked(entry.text, entry.steps))
            if entry.id == chat.entries.last?.id, chat.app.mail.all.contains(where: \.read), ChatMail.nothingFound(entry.steps) {
                Panel { GoRow(title: "Look for it yourself", line: "Your newest mails, with a search") { chat.pickingMails = true }.inPanel() }
            }
            ForEach(entry.steps) { s in if let d = SkillTool.draft(s) { SkillDraft(text: d.text, why: d.why, app: chat.app) } }
            if chat.unsearched(entry) { Text(SearchCheck.note).voice(.small, Ink.soft) }
            if !chat.temporary { FromAboutMe(end: chat.entries.prefix { $0.id != entry.id }.last { $0.role == .user }?.tail ?? "", chat: chat) }
            if !entry.foot.isEmpty, !entry.text.isEmpty || entry.cost != nil { Text(entry.foot).voice(.small, Ink.faint) }
            if chat.temporary, chat.redactionVault.hasPlaceholder(entry.text) {
                Text("Restored on this phone · Mapping cleared on close")
                    .voice(.small, Ink.faint)
            }
            if !entry.text.isEmpty {
                HStack(spacing: 0) {
                    CopyButton(
                        text: {
                            let restored = chat.displayText(for: entry)
                            return CardsAside.with(PastChats.plain(restored), CardsAside.lines(entry.steps, restored, locked: chat.app.lock.isShut))
                        },
                        guardCopy: { perform in
                            chat.residue.request(.copy, isTemporary: chat.temporary, perform: perform)
                        }
                    )
                    if chat.app.caps.aloud { icon(aloud.reading == entry.id ? "Stop reading" : "Read aloud", aloud.reading == entry.id ? "stop.fill" : "speaker.wave.2") { aloud.toggle(entry, chat) }.disabled(mute) }
                    if newest, !chat.busy { icon("Regenerate", "arrow.clockwise") { chat.regenerate() } }
                    if !chat.temporary { PinButton(entry: entry, chat: chat) }
                    more
                }
                .padding(.leading, -10)
                SavedNote(entry: entry, chat: chat)
                if aloud.steppedIn == entry.id { Text(Who.steppedIn).voice(.small, Ink.soft) }
                if newest, let f = aloud.fault { Text(f).voice(.small, Ink.redText) }
                if newest, let next = chat.next { Text(next).voice(.small, Ink.faint) }
                if newest { FolderOfferLine(chat: chat, answer: entry) }
                if newest { connOffers }
            }
        }
    }

    /// Not one of several pictures, where it would not be clear which is meant.
    private var alone: Bool { chat.takes(entry).count == 1 }
    /// What is seldom needed.
    private var more: some View {
        icon("More", "ellipsis") { asks = true }.choices($asks, "This answer") {
            var all: [Choice] = []
            if let o = offer {
                let to = chat.second(o).ask
                all.append(Choice(label: "Ask another model", detail: to.map { chat.who($0.model, chat.app.settings.server($0.server)) }, icon: "person.2") { ask(o) })
                if to != nil, chat.choices(o).count > 1 { all.append(Choice(label: "Pick another model", icon: "list.bullet") { picks = true }) }
            }
            if chat.app.caps.images, !chat.busy, alone, entry.kind == .picture, PictureSource(entry) != nil, !chat.removal.things.contains(.picture(entry)) { all.append(Choice(label: "Change this image", icon: "wand.and.stars") { chat.change(entry) }) }
            if entry.kind == .text, !entry.text.isBlank, !chat.busy, chat.app.caps.aloud, !mute { all.append(Choice(label: "Keep as audio", detail: "Reads it into a player in the chat", icon: "waveform") { chat.keepAudio(entry) }) }
            if entry.kind == .text, !entry.text.isBlank, !chat.busy { all.append(Choice(label: "Make it a document", icon: "doc.text") { chat.keep(entry) }) }
            if newest, entry.kind == .text, !entry.text.isBlank, chat.tracks { all.append(Choice(label: ChatModel.track, detail: ChatModel.trackNote, icon: "tray.full") { chat.keepTrack() }) }
            if newest, entry.kind == .text, entry.another == nil, !entry.text.isBlank, !chat.busy, chat.app.skilled(chat.temporary) { all.append(Choice(label: "Save this as a skill", icon: "list.bullet.clipboard") { chat.submit("Save this as a skill.") }) }
            if entry.kind == .text, !entry.text.isBlank, !chat.temporary, chat.app.mem.active { all.append(Choice(label: "Save as decision", detail: "In your Nowledge Mem", icon: "checkmark.seal") { decides = true }) }
            if entry.about != nil { all.append(Choice(label: "Who wrote this", icon: "person.text.rectangle") { wrote = true }) }
            all.append(Choice(label: Report.label, icon: "flag") { reports = true })
            if alone, entry.file != nil, !chat.removal.things.contains(.picture(entry)) { all.append(Choice(label: "Delete picture", icon: "trash", red: true) { chat.removal.start(.picture(entry)) }) }
            return all
        }
        .background { Color.clear.choices($wrote, "Who wrote this", note: entry.about) }
        .sheetUnderLock(isPresented: $reports) { ReportView(entry: entry, store: chat.store) }
        .background { Color.clear.sheetUnderLock(isPresented: $decides) { DecisionView(answer: entry.text) } }
        .background { Color.clear.sheet(isPresented: $picks) { AskAnotherSheet(chat: chat) } }
        .background { Color.clear.sheet(isPresented: $openSearch) { NavigationStack { SearchView() } } }
        .background { Color.clear.sheet(isPresented: $openAddMail) { AddMailView() } }
    }

    @ViewBuilder
    private var connOffers: some View {
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        let chatId = chat.chat?.id.uuidString ?? ""
        let researchRunning = chat.entries.contains { e in
            guard e.kind == .research, let r = e.research else { return false }
            return [.prep, .clarify, .plan, .queued, .working, .writing].contains(r.status)
        }
        let searchOffer = ConnOffers.eligible(
            kind: .search,
            ledger: chat.app.settings.suggestionLedger,
            context: SuggestionContext(
                suggestionsEnabled: chat.app.settings.suggestionsOn,
                relevant: ConnOffers.searchTriggered(entry.steps),
                alreadySetUp: chat.app.settings.search != .builtIn,
                canWork: chat.app.caps.tools,
                isNewestAnswer: newest,
                hasCompletedFirstAnswer: true,
                temporary: chat.temporary,
                surface: .chat,
                answering: chat.busy || !chat.queue.isEmpty,
                approvalWaiting: chat.approval != nil,
                researchRunning: researchRunning,
                runGoing: false,
                composerTextNotEmpty: !chat.draft.isEmpty,
                composerFocused: composerFocused,
                chatId: chatId,
                messageId: entry.id.uuidString,
                alreadyHasCardOnAnswer: false
            ),
            nowMs: nowMs
        )
        let mailOffer = ConnOffers.eligible(
            kind: .mail,
            ledger: chat.app.settings.suggestionLedger,
            context: SuggestionContext(
                suggestionsEnabled: chat.app.settings.suggestionsOn,
                relevant: chat.mailOfferEntries.contains(entry.id),
                alreadySetUp: !chat.app.mail.all.isEmpty,
                canWork: chat.app.caps.tools,
                isNewestAnswer: newest,
                hasCompletedFirstAnswer: true,
                temporary: chat.temporary,
                surface: .chat,
                answering: chat.busy || !chat.queue.isEmpty,
                approvalWaiting: chat.approval != nil,
                researchRunning: researchRunning,
                runGoing: false,
                composerTextNotEmpty: !chat.draft.isEmpty,
                composerFocused: composerFocused,
                chatId: chatId,
                messageId: entry.id.uuidString,
                alreadyHasCardOnAnswer: searchOffer != nil
            ),
            nowMs: nowMs
        )
        let activeOffer = searchOffer ?? mailOffer
        let habitModel = entry.another?.isEmpty == false ? entry.another! : nil
        let habitServer = entry.place.flatMap(chat.app.settings.server(_:)) ?? chat.app.settings.of(.chat)
        let secondContext = SuggestionContext(
            suggestionsEnabled: chat.app.settings.suggestionsOn,
            relevant: habitModel != nil,
            alreadySetUp: !chat.app.settings.pick(.second).model.isEmpty,
            canWork: chat.app.caps.tools,
            isNewestAnswer: newest,
            hasCompletedFirstAnswer: true,
            temporary: chat.temporary,
            surface: .chat,
            answering: chat.busy || !chat.queue.isEmpty,
            approvalWaiting: chat.approval != nil,
            researchRunning: researchRunning,
            runGoing: false,
            composerTextNotEmpty: !chat.draft.isEmpty,
            composerFocused: composerFocused,
            chatId: chatId,
            messageId: entry.id.uuidString,
            alreadyHasCardOnAnswer: activeOffer != nil
        )
        let secondShown = activeOffer == nil && habitModel != nil &&
            SuggestionRules.evaluate(ledger: chat.app.settings.suggestionLedger, kind: .second, context: secondContext, nowMs: nowMs).shown
        Color.clear
            .frame(height: 0)
            .task(id: "\(entry.id.uuidString)-\(activeOffer?.kind.rawValue ?? "none")-\(secondShown)") {
                if let activeOffer { chat.recordSuggestionShown(activeOffer.kind, entryId: entry.id) }
                else if secondShown { chat.recordSuggestionShown(.second, entryId: entry.id) }
            }
        if let activeOffer {
            ConnOfferCard(
                offer: activeOffer,
                onAccept: {
                    chat.acceptSuggestion(activeOffer.kind, entryId: entry.id)
                    if activeOffer.kind == .search { openSearch = true } else { openAddMail = true }
                },
                onDecline: { chat.declineSuggestion(activeOffer.kind, entryId: entry.id) }
            )
        } else if secondShown, let habitModel {
            SuggestionCardView(line: "Always ask \(ChatModel.named(habitModel, habitServer)) for a second opinion?", button: "Always ask", onAccept: {
                chat.acceptSuggestion(.second, entryId: entry.id)
                chat.app.choose(.second, habitModel, on: habitServer)
            }, onDecline: { chat.declineSuggestion(.second, entryId: entry.id) })
        } else if let fact = ConnOffers.searchFactLine(entry.steps, offerShown: false) {
            Text(fact).voice(.small, Ink.faint)
        }
    }
    /// Nobody can read aloud now: the server with the voice is away, and the iPhone has none.
    private var mute: Bool { let a = chat.app; return !a.phone.ready && aloud.reading != entry.id && a.away(.speak) != nil }
    private var offer: ChatModel.Offer? { newest ? chat.offer.flatMap { chat.offered($0) ? $0 : nil } : nil }
    private func ask(_ o: ChatModel.Offer) { if let to = chat.second(o).ask { chat.ask(another: to.model, on: to.server) } else { picks = true } }
    private func icon(_ label: String, _ name: String, _ act: @escaping () -> Void) -> some View {
        Button(label, systemImage: name, action: act).labelStyle(.iconOnly).foregroundStyle(Ink.soft).target()
    }
}

private struct CopyButton: View {
    /// How long the button says that it was copied.
    private static let told = Duration.seconds(1.5)
    let text: () -> String
    var guardCopy: ((@escaping () -> Void) -> Void)? = nil
    @State private var done = false
    var body: some View {
        Button(done ? "Copied" : "Copy", systemImage: done ? "checkmark" : "doc.on.doc") {
            let run = {
                UIPasteboard.general.string = text()
                done = true
                Task { try? await Task.sleep(for: Self.told); done = false }
            }
            if let guardCopy { guardCopy(run) } else { run() }
        }
        .labelStyle(.iconOnly).foregroundStyle(done ? Ink.green : Ink.soft).target().sensoryFeedback(.success, trigger: done) { $1 }
    }
}

extension EnvironmentValues { @Entry var savedAnswers = SavedAnswers() }

/// Lets a row that opens under a finger keep the thread where it is. Without it a thread at its end goes on to the new end, away from what was opened.
@MainActor final class ThreadPlace { var stay: () -> Void = {} }
extension EnvironmentValues { @Entry var threadPlace: ThreadPlace? = nil }

/// Looks into the memories once for the whole thread, and again only when they change.
struct LooksUpSaved: ViewModifier {
    @Query private var memories: [Memory]
    func body(content: Content) -> some View { content.environment(\.savedAnswers, SavedAnswers(memories)) }
}

private struct PinButton: View {
    let entry: Entry, chat: ChatModel
    @Environment(\.savedAnswers) private var saved
    var body: some View {
        let done = saved[entry] != nil
        Button(done ? "Take out of About me" : "Keep in About me", systemImage: done ? "bookmark.fill" : "bookmark") { chat.toggleMemory(entry) }
            .labelStyle(.iconOnly).foregroundStyle(done ? Ink.green : Ink.soft).target()
    }
}

/// Says under an answer that it was just saved, or that its words were there before. Its words stand above, so they are not said again.
private struct SavedNote: View {
    let entry: Entry, chat: ChatModel
    @Environment(\.savedAnswers) private var saved
    var body: some View {
        if let n = chat.memoryNote, n.answer == entry.id, saved.ids.contains(n.memory) {
            if n.new { RememberedNote { chat.toggleMemory(entry, undoes: true) } } else { RememberedNote(title: "Already in About me") }
        }
    }
}

/// What About me kept, said in a chat.
struct RememberedNote: View {
    var title = "Kept in About me", text = ""
    var undo: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        // In large text the words need the whole line.
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 8))
        l {
            VStack(alignment: .leading, spacing: 4) { Stencil(title); if !text.isEmpty { Text(text).voice(.small) } }.frame(maxWidth: .infinity, alignment: .leading)
            if let undo { Button("Undo", action: undo).buttonStyle(WordButton()) }
        }
        .frame(minHeight: 44).padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 8).background(Ink.surface).overlay(alignment: .leading) { Rectangle().fill(Ink.red).frame(width: 4) }
        .clipShape(.rect(bottomTrailingRadius: 14, topTrailingRadius: 14))
    }
}

/// A fact from a photo, a file, a mail or a page. It is kept only when the person says so.
struct MemoryOfferCard: View {
    let offer: MemoryOffer
    let answer: (Bool) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 4) {
                Stencil(MemoryOffer.ask)
                Text(offer.text).voice(.body).fixedSize(horizontal: false, vertical: true)
                Text(MemoryOffer.line(offer.from)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            .accessibilityElement(children: .combine).accessibilityIdentifier("card-memory")
            ActionPair { Button(MemoryOffer.not) { answer(false) }.buttonStyle(OutlineButton()).accessibilityLabel("\(MemoryOffer.not), \(offer.text)") } main: {
                Button(MemoryOffer.yes) { answer(true) }.buttonStyle(OutlineButton()).accessibilityLabel("\(MemoryOffer.yes), \(offer.text)")
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// Where the summary of a long chat ends. What stands above it is still there to read, and the model has it in short.
struct SummedUp: View {
    var body: some View {
        HStack(spacing: 10) {
            Rule()
            Text("Earlier messages summarized").voice(.small, Ink.soft).multilineTextAlignment(.center).layoutPriority(1)
            Rule()
        }
        .accessibilityElement(children: .combine)
    }
}

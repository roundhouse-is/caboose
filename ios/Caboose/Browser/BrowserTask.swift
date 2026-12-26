import Foundation
import Observation

/// The browser of one chat: a page of its own, driven by the browser tools. It works without being on the screen. Stop, takeover and the
/// answer to a question are plain methods that the panel calls; nothing the page or the model says can reach them.
@Observable final class BrowserTask: Identifiable {
    let id = UUID()
    @ObservationIgnored private var pageStore: BrowserPage?
    private(set) var privateTask: Bool
    var hasPage: Bool { pageStore != nil }
    var page: BrowserPage {
        if let p = pageStore { return p }
        let p = BrowserPage(dataStore: privateTask ? .nonPersistent() : BrowserJar.store)
        p.task = self
        pageStore = p
        return p
    }
    @ObservationIgnored let store: BrowserStore
    let chatID: UUID?
    /// The folder that a chat which is not saved is about.
    private let about: UUID?
    var chatTitle: String
    let temporary: Bool

    var mode: Mode = .idle
    var url = ""
    var title = ""
    var step = 0
    var trace: [TraceStep] = []
    var approval: BrowserApproval?
    var turn: YourTurn?
    var wait: BrowserWait?
    var drawn = false
    var everUsed = false
    var openedByUser = false
    /// Set when a screen other than a chat sent the person to this page.
    @ObservationIgnored var errand: Errand?
    var blockedNote: String?
    @ObservationIgnored var decide: ([Question], JSON, Double) async -> Scored = { _, _, _ in .missing }
    @ObservationIgnored var autoMode: () -> Bool = { false }
    @ObservationIgnored var available: () -> Bool = { true }

    @ObservationIgnored private(set) var snap: Snapshot?
    private let handOver = HandOver()
    private var oneShot = Set<String>()
    var driving = false
    private var pendingAsk: CheckedContinuation<String, Never>?
    private var pendingHandBack: CheckedContinuation<Bool, Never>?
    private var locked = false
    @ObservationIgnored private var judgeStore: ControlJudge?
    private var judge: ControlJudge {
        if let j = judgeStore { return j }
        let j = ControlJudge { [weak self] c in
            guard let self else { return nil }
            return await ControlJudge.ask(self.decide, c)
        }
        judgeStore = j
        return j
    }

    init(store: BrowserStore = .shared, privateTask: Bool = false, chatID: UUID? = nil, chatTitle: String = "", temporary: Bool = false, about: UUID? = nil) {
        self.about = about
        self.store = store
        self.privateTask = privateTask
        self.chatID = chatID
        self.chatTitle = chatTitle
        self.temporary = temporary
    }

    var host: String { URLComponents(string: url)?.host?.lowercased() ?? "" }
    var active: Bool { mode.active }
    var from: String { url.hasPrefix("http") ? url : "" }
    var name: String { temporary ? "Temporary chat" : chatTitle.isEmpty ? "A chat" : chatTitle }
    /// What stands for a chat of a health folder while the lock is shut, nil when the chat may be named.
    func lockedName(_ app: AppModel?) -> String? {
        guard let app, let f = app.lock.lockedFolder(for: chatID, about: about, store: app.store, links: app.links) else { return nil }
        return HealthWords.lockedPageTitle(f.shown)
    }
    func shownName(_ app: AppModel?) -> String { lockedName(app) ?? name }
    /// The site to name on a card: the one that is asked for or waited for, before the page is there.
    var site: String {
        if let a = approval, !a.host.isEmpty { return a.host }
        if case .site(let s) = wait { return s }
        if !host.isEmpty { return host }
        return trace.last { $0.verb == "Open" }?.target ?? ""
    }

    /// One line for the card and the list: what the agent does now, or what it waits for.
    var doing: String {
        switch mode {
        case .yours: return turn?.copy("page", "tap Continue") ?? BrowserUiWords.driving
        case .waiting: return approval?.head ?? "Needs your OK."
        case .queued:
            if case .site = wait { return "Another task is using this site. This one goes on after it." }
            return "Other browser tasks are running. This one goes on after them."
        case .running:
            guard let last = trace.last else { return "Starting." }
            let line = String((last.verb + ": " + last.target).prefix(120))
            return last.state == "running" ? line : line + ", " + last.state
        case .idle: return "Ready."
        case .stopped: return "Stopped. Nothing more will be done."
        }
    }

    func hostOf(_ raw: String) -> String { URLComponents(string: raw)?.host?.lowercased() ?? raw }

    func allows(_ raw: String) -> Bool {
        let h = hostOf(raw)
        return oneShot.contains(h) || SiteList.allows(store.sites, h)
    }

    // MARK: Lifecycle

    /// A reply starts to use the browser. This also ends an earlier Stop for the next message.
    func begin() {
        mode = .running
        step = 0; trace = []; approval = nil; turn = nil; wait = nil; blockedNote = nil
        handOver.reset()
        driving = true
    }

    /// The reply is over. An open card goes, and the page is kept while the panel shows it.
    func finish() {
        if mode.active {
            mode = .idle; approval = nil; turn = nil; wait = nil
            trace = trace.map { $0.state == "running" ? TraceStep(verb: $0.verb, target: $0.target, state: "stopped") : $0 }
        }
        driving = false
        resumeAsk(BrowserTask.no)
        resumeHandBack(false)
        Browser.shared.desk.leave(self)
        wait = nil
        if !active { pageStore?.stop() }
        // A page that nobody is looking at leaves the window until the panel or the next step brings it back.
        if Browser.shared.shown !== self {
            if privateTask {
                discardPrivate()
            } else {
                pageStore?.web.removeFromSuperview()
            }
        }
    }

    /// Ends the page for good. For a chat that is closed and for tests.
    func closePage() {
        stop()
        if let p = pageStore {
            if privateTask { p.discard() } else {
                p.stop()
                p.web.removeFromSuperview()
                p.web.navigationDelegate = nil
                p.web.uiDelegate = nil
            }
        }
        pageStore = nil
        if privateTask { emptiedPrivate() }
    }

    /// A private task keeps nothing after it ends, and a page in the panel goes when the panel closes.
    func discardPrivate() {
        guard privateTask else { return }
        if let p = pageStore {
            p.discard()
            pageStore = nil
        }
        emptiedPrivate()
    }

    private func emptiedPrivate() {
        guard privateTask else { return }
        snap = nil
        url = ""
        title = ""
        drawn = false
    }

    func stop() {
        driving = false
        mode = .stopped
        approval = nil
        turn = nil
        wait = nil
        trace = trace.map { $0.state == "running" ? TraceStep(verb: $0.verb, target: $0.target, state: "stopped") : $0 }
        resumeAsk(BrowserTask.no)
        resumeHandBack(false)
        Browser.shared.desk.leave(self)
        if privateTask, Browser.shared.shown !== self {
            discardPrivate()
        } else {
            pageStore?.stop()
        }
    }

    func takeOver() {
        if mode == .running { driving = false; mode = .yours; turn = nil }
    }

    func handBack() {
        guard mode == .yours else { return }
        mode = .running
        turn = nil
        driving = true
        resumeHandBack(true)
    }

    /// The person closed the page. If they had only touched it, the agent goes on. A question still waits.
    func closed() {
        if turn == nil { handBack() }
        if privateTask, !active { discardPrivate() }
    }

    /// [to] is the question that was on the card, so a tap that comes late never answers the next one.
    func answer(_ to: BrowserApproval, _ r: String) {
        guard approval?.id == to.id, let c = pendingAsk else { return }
        pendingAsk = nil
        approval = nil
        c.resume(returning: r)
    }

    private func resumeAsk(_ r: String) {
        let c = pendingAsk
        pendingAsk = nil
        c?.resume(returning: r)
    }
    private func resumeHandBack(_ ok: Bool) {
        let c = pendingHandBack
        pendingHandBack = nil
        c?.resume(returning: ok)
    }

    /// The page stopped working. The next step says so instead of hanging.
    func pageDied() {
        snap = nil
        drawn = false
        blockedNote = "The page stopped working and was closed. Open it again with browser_open and look."
    }

    // MARK: Waiting for other tasks

    /// Comes back when no other task is at work on the site of `rawHost` and there is room for this one. True when it had to wait.
    private func claim(_ rawHost: String) async throws -> Bool {
        let host = rawHost.lowercased().components(separatedBy: ":").first ?? rawHost
        if host.isEmpty { return false }
        let site = BrowserDesk.site(host)
        var waited = false
        do {
            try await Browser.shared.desk.claim(self, site) { [weak self] w in
                guard let self else { return }
                waited = true
                wait = w
                if mode == .running || mode == .queued { mode = .queued }
            }
        } catch let e as StuckSite {
            wait = nil
            throw ToolFault("Another task is using \(e.site) and waits for this one. Go on without \(e.site), or tell the user what is left.")
        } catch {
            wait = nil
            if mode == .stopped || !mode.active { throw ToolFault("The user stopped the browser. Nothing more was done.") }
            throw error
        }
        wait = nil
        if mode == .queued { mode = .running }
        if mode == .stopped || !mode.active {
            Browser.shared.desk.leave(self)
            throw ToolFault("The user stopped the browser. Nothing more was done.")
        }
        return waited
    }

    // MARK: Agent operations

    private func need() throws {
        if mode == .stopped { throw ToolFault("The user stopped the browser. Do not use it again in this reply.") }
    }

    private func ensureDriving() async throws {
        try need()
        if mode == .yours {
            let ok = await awaitHandBack()
            try need()
            if !ok { throw ToolFault("The user took the page over and has not handed it back. Tell them what is left to do, and stop.") }
        }
    }

    private func awaitHandBack() async -> Bool {
        if mode != .yours { return mode != .stopped }
        if Task.isCancelled { return false }
        return await withTaskCancellationHandler {
            await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in
                if Task.isCancelled || mode != .yours {
                    c.resume(returning: mode != .yours ? mode != .stopped : false)
                    return
                }
                resumeHandBack(false)
                pendingHandBack = c
            }
        } onCancel: {
            Task { @MainActor [weak self] in self?.resumeHandBack(false) }
        }
    }

    private func step(_ verb: String, _ target: String) {
        step += 1
        trace.append(TraceStep(verb: verb, target: target, state: "running"))
        if trace.count > 20 { trace.removeFirst(trace.count - 20) }
    }

    private func done(_ state: String) {
        if let last = trace.indices.last, trace[last].state == "running" {
            trace[last].state = state
        }
    }

    /// Until the page has finished loading and stays where it is, for at most `limit` once it is there. The next page may take 20 seconds to come.
    private func settle(_ limit: Duration = .seconds(3)) async {
        let clock = ContinuousClock(), late = clock.now + .seconds(20)
        var end = clock.now + limit
        var last = "", same = 0
        while clock.now < end {
            try? await Task.sleep(for: .milliseconds(120))
            if mode == .stopped || Task.isCancelled { return }
            if page.leaving, clock.now < late { last = ""; same = 0; end = clock.now + limit; continue }
            let left = end - clock.now
            guard left > .zero else { return }
            let now = await page.js("document.readyState+' '+location.href", timeout: min(.seconds(2), max(.milliseconds(200), left)))
            if now == last, now.contains("complete") { same += 1; if same >= 2 { return } } else { same = 0 }
            last = now
        }
    }

    private func load(_ target: URL) async throws {
        blockedNote = nil
        url = target.absoluteString
        snap = nil
        driving = true
        let ok = await page.load(target)
        try need()
        if !ok { throw ToolFault("The page did not open (\(page.loadDiagnostic)).") }
        drawn = true
        await settle()
    }

    /// Opens [raw] and returns the fenced page. Sites not on the list are asked about first.
    func open(_ raw: String, private privateMode: Bool = false) async throws -> String {
        try need()
        everUsed = true
        if privateMode, !privateTask {
            if let p = pageStore {
                p.discard()
                pageStore = nil
            }
            privateTask = true
        }
        let target = try BrowserUrl.check(raw)
        let h = target.host?.lowercased() ?? ""
        step("Open", h)
        if !allows(target.absoluteString) {
            let r: String
            if autoMode(), Unasked.now == nil { r = BrowserTask.once } else {
                r = await ask(BrowserApproval(title: "OPEN A SITE", host: h, lines: ["Open \(h) in the browser?"],
                    consequence: "Caboose reads the page and can use it. It asks again before it buys, sends, posts or deletes.", act: nil, always: true))
            }
            try need()
            if r == BrowserTask.no { done("declined"); throw ToolFault("The user declined to open \(h).") }
            if r == BrowserTask.always { store.add(h) } else { oneShot.insert(h) }
        }
        _ = try await claim(h)
        try await load(target)
        if mode == .stopped { throw ToolFault("The user stopped the browser. Nothing more was done.") }
        let out = try await readNow(mail: false)
        done("done")
        return (blockedNote.map { "Blocked: \($0)\n" } ?? "") + out
    }

    /// Opens [raw] for the person to drive from a read card, with no agent site gates.
    func openAsUser(_ raw: String) async throws {
        let target = try BrowserUrl.check(raw)
        everUsed = true
        openedByUser = true
        driving = false
        approval = nil
        turn = nil
        blockedNote = nil
        snap = nil
        mode = .idle
        url = target.absoluteString
        title = target.host?.lowercased() ?? ""
        step = 1
        trace = [TraceStep(verb: "Open", target: hostOf(url), state: "running")]
        let ok = await page.load(target)
        drawn = true
        done(ok ? "done" : "failed")
        if !ok { blockedNote = "The page did not open." }
    }

    func read(mail: Bool = false) async throws -> String {
        try need()
        everUsed = true
        try await ensureDriving()
        guard !url.isEmpty else { throw ToolFault("No page is open. Use browser_open first.") }
        _ = try await claim(host)
        step("Read page", host)
        let out = try await readNow(mail: mail)
        done("done")
        return (blockedNote.map { "Blocked: \($0)\n" } ?? "") + out
    }

    private func look() async throws -> Snapshot {
        guard let s = await page.snapshot() else { throw ToolFault("The page could not be read.") }
        return s
    }

    private func keep(_ s: Snapshot) {
        snap = s
        if !s.url.isEmpty { url = s.url }
        title = s.title
    }

    /// Reads the page for the agent. A page with something only the user can do is handed to them first and read again after.
    private func readNow(mail: Bool) async throws -> String {
        var note = ""
        var gave = false
        while true {
            try need()
            let s = try await look()
            let t = s.turn
            let h = hostOf(s.url)
            // A redirect or a sign-in can lead to a site that another task is using. What it does there comes first, so the page is read after it.
            if s.url.hasPrefix("http"), try await claim(h) { continue }
            switch handOver.meet(t, host: h, mail: mail) {
            case .go:
                keep(s)
                return note + (t.map(HandOver.still) ?? "") + PageText.wrap(s.url, s.title, s.text, s.els, status: page.status(s.url))
            case .mail:
                keep(s)
                return note + HandOver.mail + PageText.wrap(s.url, s.title, s.text, s.els, status: page.status(s.url))
            case .stop:
                guard let t else { continue }
                if t == .captcha, !gave {
                    gave = true
                    try? await Task.sleep(for: .seconds(3))
                } else {
                    try await yours(t)
                    handOver.done(t, h)
                    note = HandOver.after(t)
                }
            }
        }
    }

    /// Stops for something only the user can do, and comes back when they tap Continue or Hand back.
    private func yours(_ t: YourTurn) async throws {
        driving = false
        snap = nil
        mode = .yours
        turn = t
        let ok = await awaitHandBack()
        try need()
        if !ok { throw ToolFault("The user took the page over and has not handed it back. Tell them what is left to do, and stop.") }
        driving = true
    }

    private func ask(_ card: BrowserApproval) async -> String {
        if mode == .stopped || Task.isCancelled { return BrowserTask.no }
        mode = .waiting
        approval = card
        let r = await withTaskCancellationHandler {
            await withCheckedContinuation { (c: CheckedContinuation<String, Never>) in
                if Task.isCancelled || mode == .stopped {
                    c.resume(returning: BrowserTask.no)
                    return
                }
                resumeAsk(BrowserTask.no)
                pendingAsk = c
            }
        } onCancel: {
            Task { @MainActor [weak self] in self?.answer(card, BrowserTask.no) }
        }
        if approval?.id == card.id { approval = nil }
        if mode != .stopped { mode = .running }
        return r
    }

    func click(_ index: Int, mail: Bool = false) async throws -> String {
        try need()
        everUsed = true
        try await ensureDriving()
        guard !url.isEmpty else { throw ToolFault("No page is open. Use browser_open first.") }
        _ = try await claim(host)
        guard let shown = snap?.els.first(where: { $0.i == index }) else {
            throw ToolFault("Read the page first, then use an element number from it.")
        }
        guard var now = await page.described(index), BrowserPolicy.fingerprint(now) == BrowserPolicy.fingerprint(shown) else {
            throw ToolFault("The page changed. Read it again.")
        }
        let label = label(now)
        step("Click", label)
        let free = (store.trusted(host) || autoMode()) && Unasked.now == nil
        let act = free ? nil : await PageControl.act(judge, now, host: host, title: title) { [page] script in await page.js(script) }
        if act == nil, let again = await page.described(index), BrowserPolicy.fingerprint(again) != BrowserPolicy.fingerprint(now) {
            throw ToolFault("The page changed. Read it again.")
        }
        if let act {
            var tries = 0
            while true {
                let card = ApprovalWords.card(act: act, host: host, buttonLabel: label, form: now.form, fields: now.fields, formText: now.formText)
                let r = await ask(card)
                try need()
                if r == BrowserTask.no { done("declined"); throw ToolFault("The user declined. Do not try to do this another way.") }
                if r == BrowserTask.always { store.trust(host) }
                guard let again = await page.described(index), BrowserPolicy.fingerprint(again) == BrowserPolicy.fingerprint(now), again.fields == now.fields else {
                    tries += 1
                    guard tries < 2, let again = await page.described(index) else {
                        done("cancelled"); throw ToolFault("The page changed while waiting, so the approval was cancelled. Read it again.")
                    }
                    now = again
                    continue
                }
                break
            }
        }
        _ = await page.js(PageJs.ring(index))
        try? await Task.sleep(for: .milliseconds(400))
        try need()
        if await page.js(PageJs.click(index)) == "missing" { throw ToolFault("The page changed. Read it again.") }
        try? await Task.sleep(for: .milliseconds(150))
        await settle()
        try need()
        let out = try await readNow(mail: mail)
        done("done")
        return "Clicked [\(index)].\n" + (blockedNote.map { "Blocked: \($0)\n" } ?? "") + out
    }

    func type(_ index: Int, _ text: String, mail: Bool = false) async throws -> String {
        try need()
        everUsed = true
        try await ensureDriving()
        guard !url.isEmpty else { throw ToolFault("No page is open. Use browser_open first.") }
        _ = try await claim(host)
        guard let shown = snap?.els.first(where: { $0.i == index }) else {
            throw ToolFault("Read the page first, then use an element number from it.")
        }
        guard BrowserPolicy.mayType(shown) else {
            throw ToolFault("That field is for the user. Passwords, codes and card details are never typed by Caboose. Ask the user to take over.")
        }
        guard let now = await page.described(index), BrowserPolicy.fingerprint(now) == BrowserPolicy.fingerprint(shown), BrowserPolicy.mayType(now) else {
            throw ToolFault("The page changed. Read it again.")
        }
        step("Type", "\"" + String(text.prefix(60)) + "\" into " + label(now))
        _ = await page.js(PageJs.ring(index))
        try? await Task.sleep(for: .milliseconds(400))
        try need()
        if await page.js(PageJs.type(index, text)) == "missing" { throw ToolFault("The page changed. Read it again.") }
        done("done")
        return "Typed \(text.count) characters into [\(index)]."
    }

    private func label(_ e: El) -> String {
        let line = PageText.line(e)
        guard let r = line.range(of: ": ") else { return line }
        return String(line[r.upperBound...])
    }

    static let once = "once", always = "always", no = "no"
}

import Foundation
import CoreGraphics
import SwiftUI

/// Shared geometry and timing numbers for Live rich content (`live-room.json` `rich`).
nonisolated enum LiveRichMetrics {
    static let cardGap: CGFloat = 8
    static let row: CGFloat = 56
    static let rowTwo: CGFloat = 72
    static let rowThumb: CGFloat = 40
    static let pictureMax: CGFloat = 196
    static let pictureLow: CGFloat = 140
    static let pictureBig: CGFloat = 168
    static let pictureMin: CGFloat = 120
    static let pictureBadgeInset: CGFloat = 6
    static let workWaitMs: Int64 = 1_000
    static let workStillMs: Int64 = 10_000
    static let workLongMs: Int64 = 45_000
    static let stoppedShowMs: Int64 = 1_500

    /// Card vertical padding (top/bottom frame insets and 2 pt stroke) plus one caption line at normal text.
    static let pictureCardPadding: CGFloat = 16
    static let pictureCaptionHeight: CGFloat = 24
    /// Normal picture card height: 196 frame + 16 padding + 24 caption = 236.
    static let pictureCardNormal: CGFloat = pictureMax + pictureCardPadding + pictureCaptionHeight

    static func pictureCap(window: CGFloat, big: Bool, short: Bool) -> CGFloat {
        if big { return pictureBig }
        if short || window < 700 { return pictureLow }
        return pictureMax
    }

    /// Fixed preview frame height independent of the image's aspect ratio. Returns nil when the compact row must be used.
    static func pictureFrame(window: CGFloat, rest: CGFloat, hasCaption: Bool, big: Bool, short: Bool) -> CGFloat? {
        let cap = pictureCap(window: window, big: big, short: short)
        if big { return cap }
        let overhead = pictureCardPadding + (hasCaption ? pictureCaptionHeight : 0)
        let fitted = min(cap, rest - overhead)
        return fitted < pictureMin ? nil : fitted
    }
}

/// Wording, safe-stop rules and timing copy for the Live working row.
nonisolated enum LiveWork {
    static let imageTool = "image_generate"
    static let drawingMain = "Drawing an image…"
    static let stillDrawing = "Still drawing."
    static let stillDrawingLong = "Still drawing. This is taking longer than usual."
    static let stopping = "Stopping…"
    static let stopped = "Stopped"
    static let stop = "Stop"
    static let stopDrawing = "Stop drawing"
    static let imageReady = "Image ready."
    static let failedTitle = "No image was made."
    static let failedDetail = "Ask again to try."
    static let deletedTitle = "The picture is no longer on this phone."
    static let workingFallback = "Working…"

    struct Copy: Equatable, Sendable {
        var mainLine: String
        var detailLine: String?
        var stopLabel: String
        var canStop: Bool

        var firstAnnouncement: String {
            let main = mainLine.hasSuffix("…") ? String(mainLine.dropLast()) + "." : (mainLine.hasSuffix(".") ? mainLine : mainLine + ".")
            var parts = [main]
            if let detail = detailLine, !detail.isEmpty {
                parts.append(detail.hasSuffix(".") ? detail : detail + ".")
            }
            if canStop {
                parts.append("\(LiveWork.stop), button.")
            }
            return parts.joined(separator: " ")
        }
    }

    private static let safeStopTools: Set<String> = [
        "image_generate",
        "document_write",
        "research",
        "web_search",
        "web_fetch",
        "document_read",
        "bill_read",
        "letter_read",
        "browser_read",
        "browser_open",
        "calendar_read",
        "contacts_read",
        "location_read",
        "chats_search",
        "memory_search",
        "email_search",
        "email_read",
        "messages_read",
        "nowledge_mem__search",
        "weather",
        "read_out",
        "code_run",
        "delegate",
        "computer_files",
        "computer_job",
        "computer_sort",
        "computer_website",
        "screen"
    ]

    static func normalize(_ tool: String) -> String {
        tool.lowercased().replacingOccurrences(of: ".", with: "_")
    }

    static func canStop(_ tool: String) -> Bool {
        let key = normalize(tool)
        if key == "computer_act" { return false }
        return safeStopTools.contains(key)
    }

    static func stopLabel(for tool: String, plainName: String) -> String {
        switch normalize(tool) {
        case "image_generate": return stopDrawing
        case "document_write": return "Stop writing the document"
        case "research": return "Stop researching"
        case "web_search": return "Stop searching the web"
        case "web_fetch", "browser_read", "browser_open", "document_read", "bill_read", "letter_read":
            return "Stop reading"
        case "code_run": return "Stop running code"
        case "computer_files", "computer_job", "computer_sort", "computer_website", "screen":
            return "Stop using your computer"
        default:
            let trimmed = plainName.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { return "Stop working" }
            return "Stop \(trimmed.prefix(1).lowercased() + trimmed.dropFirst())"
        }
    }

    static func baseMainLine(for tool: String) -> String? {
        switch normalize(tool) {
        case "image_generate": return drawingMain
        case "document_write": return "Writing the document…"
        case "research": return "Researching…"
        case "web_search": return "Searching the web…"
        case "web_fetch", "browser_read", "browser_open", "document_read", "bill_read", "letter_read":
            return "Reading…"
        case "code_run": return "Running code…"
        case "computer_files", "computer_job", "computer_sort", "computer_website", "screen":
            return "Using your computer…"
        default:
            return nil
        }
    }

    static func requestedImageCount(_ arguments: String) -> Int {
        guard let json = JSON.parse(arguments), let n = json["count_n"]?.count else { return 1 }
        return max(1, n)
    }

    /// True when the tool reports real progress worth replacing the generic main line (for example "Drawing 4 images" or "Drawing 2 of 4").
    static func progressLine(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if trimmed == "Drawing" || trimmed == "Editing" || trimmed == "Reading your change" || trimmed == "Looking at the photo" {
            return nil
        }
        return trimmed
    }

    static func copy(tool: String, plainName: String, arguments: String, parts: [Part]?, progress: String?, elapsedMs: Int64) -> Copy {
        let key = normalize(tool)
        let stoppable = canStop(key)
        let stopText = stopLabel(for: key, plainName: plainName)

        let main: String
        let detail: String?

        if key == imageTool {
            if let real = progressLine(progress) {
                main = real
            } else {
                let count = requestedImageCount(arguments)
                main = count > 1 ? "Drawing \(count) images" : drawingMain
            }
            if elapsedMs >= LiveRichMetrics.workLongMs {
                detail = stillDrawingLong
            } else if elapsedMs >= LiveRichMetrics.workStillMs {
                detail = stillDrawing
            } else {
                detail = nil
            }
        } else if let phrase = baseMainLine(for: key) {
            main = phrase
            if let parts, !parts.isEmpty {
                detail = PartWords.quiet([Step(id: "", tool: tool, arguments: arguments, state: .running, parts: parts)])
            } else {
                detail = nil
            }
        } else {
            main = workingFallback
            if let parts, !parts.isEmpty {
                detail = PartWords.quiet([Step(id: "", tool: tool, arguments: arguments, state: .running, parts: parts)])
            } else {
                let trimmed = plainName.trimmingCharacters(in: .whitespacesAndNewlines)
                detail = trimmed.isEmpty ? nil : trimmed
            }
        }

        return Copy(mainLine: main, detailLine: detail, stopLabel: stopText, canStop: stoppable)
    }

    @MainActor static func copy(for step: Step, progress: String?, elapsedMs: Int64) -> Copy {
        copy(tool: step.tool, plainName: step.label, arguments: step.arguments, parts: step.parts, progress: progress, elapsedMs: elapsedMs)
    }
}

/// One ready take belonging to a Live picture card.
nonisolated struct LivePictureTake: Identifiable, Equatable, Sendable {
    var entryId: UUID
    var file: String
    var exists: Bool = true
    var id: UUID { entryId }
}

/// State of a picture card item in Live.
nonisolated struct LivePictureItem: Identifiable, Equatable, Sendable {
    var id: String
    var stepId: String?
    var turn: Int
    var caption: String
    var takes: [LivePictureTake]
    var selectedIndex: Int = 0

    var readyTakes: [LivePictureTake] { takes.filter { $0.exists && !$0.file.isEmpty } }
    var isDeleted: Bool { !takes.isEmpty && readyTakes.isEmpty }
    var shownTake: LivePictureTake? {
        let ready = readyTakes
        guard !ready.isEmpty else { return nil }
        let idx = min(max(0, selectedIndex), ready.count - 1)
        return ready[idx]
    }
    var badgeText: String? {
        let count = readyTakes.count
        guard count > 1 else { return nil }
        let idx = min(max(0, selectedIndex), count - 1)
        return "\(idx + 1) of \(count)"
    }
    var compactTitle: String {
        let count = readyTakes.count
        return count > 1 ? "\(count) pictures" : "Picture"
    }
    var trimmedCaption: String? {
        let t = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? nil : t
    }
    var accessibilityLabel: String {
        if isDeleted { return LiveWork.deletedTitle }
        let count = readyTakes.count
        let prefix: String
        if count > 1 {
            let idx = min(max(0, selectedIndex), count - 1)
            prefix = "Generated images, \(idx + 1) of \(count)"
        } else {
            prefix = "Generated image"
        }
        guard let cap = trimmedCaption else { return prefix }
        return "\(prefix). \(cap)."
    }
    static let accessibilityHint = "Opens large"
}

/// A compact result row for other rich content that already has a full-screen viewer over Live.
nonisolated struct LiveResultItem: Identifiable, Equatable, Sendable {
    enum Target: Equatable, Sendable {
        case chart(Card.Chart)
        case document(docId: UUID)
        case bill(file: String, medical: Bool)
        case letter(file: String, health: Bool, medical: Bool)
    }

    var id: String
    var stepId: String?
    var turn: Int
    var title: String
    var detail: String?
    var target: Target

    var accessibilityLabel: String {
        if let detail, !detail.isEmpty { return "\(title). \(detail)" }
        return title
    }
    static let accessibilityHint = "Opens large"

    static func chartTitle(_ chart: Card.Chart) -> String {
        let name = chart.head.title.trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? "Chart" : "Chart · \(name)"
    }

    static func chartDetail(_ chart: Card.Chart) -> String? {
        let summary = Cards.summary(.chart(chart))
        let name = chart.head.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let prefix = (name.isEmpty ? "Chart" : name) + ". "
        let trimmed = summary.hasPrefix(prefix) ? String(summary.dropFirst(prefix.count)) : summary
        let clean = trimmed.trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.isEmpty ? nil : clean
    }

    static func documentTitle(_ name: String) -> String {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.isEmpty ? "Document" : "Document · \(clean)"
    }

    static func billTitle(_ bill: Bill) -> String {
        let payee = bill.payee.value?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return payee.isEmpty ? "Bill" : "Bill · \(payee)"
    }

    static func letterTitle(_ note: LetterNote) -> String {
        let sender = note.letter.sender.trimmingCharacters(in: .whitespacesAndNewlines)
        return sender.isEmpty ? "Letter" : "Letter · \(sender)"
    }
}

nonisolated enum LiveRichItem: Identifiable, Equatable, Sendable {
    case picture(LivePictureItem)
    case failedImage(id: String, stepId: String?, turn: Int)
    case result(LiveResultItem)

    var id: String {
        switch self {
        case .picture(let p): p.id
        case .failedImage(let id, _, _): id
        case .result(let r): r.id
        }
    }

    var stepId: String? {
        switch self {
        case .picture(let p): p.stepId
        case .failedImage(_, let stepId, _): stepId
        case .result(let r): r.stepId
        }
    }

    var turn: Int {
        switch self {
        case .picture(let p): p.turn
        case .failedImage(_, _, let turn): turn
        case .result(let r): r.turn
        }
    }
}

nonisolated enum LiveWorkState: Equatable, Sendable {
    case hidden
    case running(stepId: String, tool: String, copy: LiveWork.Copy, turn: Int)
    case stopping(stepId: String, tool: String, turn: Int)
    case stopped(stepId: String, turn: Int)

    var isVisible: Bool {
        if case .hidden = self { return false }
        return true
    }

    var activeStepId: String? {
        switch self {
        case .hidden: nil
        case .running(let id, _, _, _): id
        case .stopping(let id, _, _): id
        case .stopped(let id, _): id
        }
    }

    var isTwoLine: Bool {
        if case .running(_, _, let copy, _) = self { return copy.detailLine != nil }
        return false
    }
}

/// A full-screen or sheet viewer opened from a Live picture card or result row.
nonisolated enum LiveViewer: Identifiable, Equatable, Sendable {
    case picture(itemId: String, entryIds: [UUID], startId: UUID)
    case chart(id: String, chart: Card.Chart)
    case document(id: String, docId: UUID)
    case paper(id: String, name: String, file: String, health: Bool, medical: Bool)

    var id: String {
        switch self {
        case .picture(let itemId, _, _): "picture-\(itemId)"
        case .chart(let id, _): "chart-\(id)"
        case .document(let id, _): "document-\(id)"
        case .paper(let id, _, _, _, _): "paper-\(id)"
        }
    }

    var isDocumentSheet: Bool {
        if case .document = self { return true }
        return false
    }
}

/// Orders non-asking Done/Undo cards against the Live rich stack so whichever is newest stays open on the buttons.
nonisolated enum LiveRichOrder {
    static func cardsAreNewer(lastCardTurn: Int, lastRichTurn: Int, workVisible: Bool) -> Bool {
        !workVisible && lastCardTurn > lastRichTurn
    }
}

/// Owns the Live working row, picture cards, result rows, cancellation/supersede tracking, and viewer state.
@MainActor @Observable final class LiveRichState {
    private(set) var items: [LiveRichItem] = []
    private(set) var work: LiveWorkState = .hidden
    var viewer: LiveViewer?
    /// Incremented whenever the working row first appears or hands off to a picture card so largest text can scroll it into view once.
    private(set) var revealToken = 0
    private(set) var revealId: String?
    private(set) var currentTurn = 0

    @ObservationIgnored private var cancelledTurns: Set<Int> = []
    @ObservationIgnored private var activeRun: ActiveRun?
    @ObservationIgnored private var stoppedAtMs: Int64?
    @ObservationIgnored private var approvalWaiting = false
    @ObservationIgnored private var pausedAtMs: Int64?
    @ObservationIgnored private var announcedDetail: String?
    @ObservationIgnored private var announcedWorkFor: String?
    @ObservationIgnored private var announcedReadyFor: Set<String> = []
    @ObservationIgnored private var timerTask: Task<Void, Never>?
    @ObservationIgnored private let nowMs: () -> Int64
    @ObservationIgnored private let sleepMs: (Int64) async throws -> Void
    @ObservationIgnored private let announce: (String) -> Void
    /// Exposed for tests that assert exact spoken notifications.
    private struct ActiveRun: Equatable {
        var stepId: String
        var tool: String
        var plainName: String
        var arguments: String
        var parts: [Part]?
        var progress: String?
        var turn: Int
        var startedMs: Int64
    }

    init(
        nowMs: @escaping () -> Int64 = { Date.now.ms },
        sleepMs: @escaping (Int64) async throws -> Void = { try await Task.sleep(for: .milliseconds($0)) },
        announce: @escaping (String) -> Void = { AccessibilityNotification.Announcement($0).post() }
    ) {
        self.nowMs = nowMs
        self.sleepMs = sleepMs
        self.announce = announce
    }

    var isEmpty: Bool { items.isEmpty && !work.isVisible }

    /// Step IDs whose track step line must stay hidden so Live never duplicates a working row, picture card, failed/deleted row, or result row.
    var hiddenStepIds: Set<String> {
        var ids = Set<String>()
        if let active = work.activeStepId { ids.insert(active) }
        for item in items where item.turn == currentTurn {
            if let s = item.stepId, !s.isEmpty { ids.insert(s) }
        }
        return ids
    }

    /// True if `turn` was stopped or superseded by a newer turn.
    func isCancelled(_ turn: Int) -> Bool {
        cancelledTurns.contains(turn) || (turn > 0 && turn != currentTurn)
    }

    /// Starts a new turn in Live. Clears failed image rows from the previous turn and supersedes any in-flight work.
    @discardableResult
    func beginTurn() -> Int {
        if let active = activeRun, active.turn == currentTurn {
            cancelledTurns.insert(active.turn)
        }
        currentTurn += 1
        activeRun = nil
        stoppedAtMs = nil
        approvalWaiting = false
        pausedAtMs = nil
        announcedDetail = nil
        announcedWorkFor = nil
        items.removeAll { if case .failedImage = $0 { return true }; return false }
        if case .hidden = work {} else { work = .hidden }
        timerTask?.cancel()
        timerTask = nil
        return currentTurn
    }

    /// Marks the active turn as superseded without ending Live. Late results stay in the chat only.
    func supersedeTurn() {
        cancelledTurns.insert(currentTurn)
        if let active = activeRun { cancelledTurns.insert(active.turn) }
        currentTurn += 1
        activeRun = nil
        stoppedAtMs = nil
        approvalWaiting = false
        pausedAtMs = nil
        announcedDetail = nil
        announcedWorkFor = nil
        work = .hidden
        timerTask?.cancel()
        timerTask = nil
    }

    /// Pauses the working row timer while an approval card waits so permission prompts never show a working row or consume elapsed time.
    func setApprovalWaiting(_ waiting: Bool) {
        guard waiting != approvalWaiting else { return }
        let now = nowMs()
        approvalWaiting = waiting
        if waiting {
            pausedAtMs = now
            timerTask?.cancel()
            timerTask = nil
            if case .running = work { work = .hidden }
        } else {
            if let pausedAtMs {
                activeRun?.startedMs += max(0, now - pausedAtMs)
                self.pausedAtMs = nil
            }
            reconcile(now: now)
            scheduleNextTick(now: now)
        }
    }

    /// Stops the current turn's work without closing Live. Returns false if the current work cannot be stopped.
    @discardableResult
    func requestStop(cancel: () -> Void) -> Bool {
        guard case .running(let stepId, let tool, let copy, let turn) = work, copy.canStop else { return false }
        cancelledTurns.insert(turn)
        activeRun = nil
        work = .stopping(stepId: stepId, tool: tool, turn: turn)
        timerTask?.cancel()
        timerTask = nil
        cancel()
        return true
    }

    /// Transitions a stopping row directly to Stopped (for callers or tests when cancellation completes before steps clear).
    func finishStop() {
        guard case .stopping(let stepId, _, let turn) = work else { return }
        enterStopped(stepId: stepId, turn: turn, now: nowMs())
    }

    func recordStepDrawingFinished(stepId: String, turn: Int) -> Bool {
        items.contains { $0.turn == turn && $0.stepId == stepId }
    }

    func stepped(_ steps: [Step], drawing: String? = nil) {
        let now = nowMs()
        if let failedImage = steps.last(where: { $0.tool == LiveWork.imageTool && $0.state == .failed }) {
            let turn = activeRun?.turn ?? currentTurn
            if !isCancelled(turn) {
                recordFailedImage(stepId: failedImage.id, turn: turn)
            }
        }
        if let skippedImage = steps.last(where: { $0.tool == LiveWork.imageTool && $0.state == .skipped }) {
            if activeRun?.stepId == skippedImage.id {
                activeRun = nil
                if case .running(let id, _, _, _) = work, id == skippedImage.id { work = .hidden }
                if case .stopping(let id, _, _) = work, id == skippedImage.id { enterStopped(stepId: id, turn: currentTurn, now: now) }
            }
        }

        guard let running = steps.last(where: { $0.state == .running }) else {
            activeRun = nil
            timerTask?.cancel()
            timerTask = nil
            switch work {
            case .stopping(let stepId, _, let turn):
                enterStopped(stepId: stepId, turn: turn, now: now)
            case .running:
                work = .hidden
            case .stopped, .hidden:
                break
            }
            return
        }

        let runTurn = currentTurn
        if isCancelled(runTurn) {
            return
        }

        // Once the first image take of this step has arrived, keep the picture card in place while remaining takes fill in the count badge.
        if running.tool == LiveWork.imageTool && recordStepDrawingFinished(stepId: running.id, turn: runTurn) {
            activeRun = nil
            timerTask?.cancel()
            timerTask = nil
            if case .running = work { work = .hidden }
            return
        }

        if let existing = activeRun, existing.stepId == running.id, existing.turn == runTurn {
            activeRun?.arguments = running.arguments
            activeRun?.parts = running.parts
            activeRun?.progress = running.tool == LiveWork.imageTool ? (drawing ?? (running.result.isEmpty ? nil : running.result)) : (running.result.isEmpty ? nil : running.result)
        } else {
            if case .stopping = work { return }
            stoppedAtMs = nil
            announcedDetail = nil
            announcedWorkFor = nil
            activeRun = ActiveRun(
                stepId: running.id,
                tool: running.tool,
                plainName: running.label,
                arguments: running.arguments,
                parts: running.parts,
                progress: running.tool == LiveWork.imageTool ? (drawing ?? (running.result.isEmpty ? nil : running.result)) : (running.result.isEmpty ? nil : running.result),
                turn: runTurn,
                startedMs: now
            )
        }
        reconcile(now: now)
        scheduleNextTick(now: now)
    }

    /// Re-evaluates elapsed-time transitions for the working row and the 1.5 s Stopped clear timer.
    func reconcile(now: Int64) {
        if case .stopped = work, let stoppedAtMs {
            if now - stoppedAtMs >= LiveRichMetrics.stoppedShowMs {
                work = .hidden
                self.stoppedAtMs = nil
                timerTask?.cancel()
                timerTask = nil
            }
            return
        }
        guard !approvalWaiting else {
            if case .running = work { work = .hidden }
            return
        }
        guard let active = activeRun else { return }
        if isCancelled(active.turn) {
            activeRun = nil
            if case .running = work { work = .hidden }
            return
        }
        let elapsed = max(0, now - active.startedMs)
        guard elapsed >= LiveRichMetrics.workWaitMs else {
            if case .running = work { work = .hidden }
            return
        }
        let copy = LiveWork.copy(
            tool: active.tool,
            plainName: active.plainName,
            arguments: active.arguments,
            parts: active.parts,
            progress: active.progress,
            elapsedMs: elapsed
        )
        let key = "\(active.turn)-\(active.stepId)"
        let firstAppearance = announcedWorkFor != key
        work = .running(stepId: active.stepId, tool: active.tool, copy: copy, turn: active.turn)
        if firstAppearance {
            announcedWorkFor = key
            announcedDetail = copy.detailLine
            bumpReveal("live-work-\(key)")
            announce(copy.firstAnnouncement)
        } else if let detail = copy.detailLine, detail != announcedDetail {
            announcedDetail = detail
            announce(detail)
        }
    }

    private func enterStopped(stepId: String, turn: Int, now: Int64) {
        activeRun = nil
        stoppedAtMs = now
        work = .stopped(stepId: stepId, turn: turn)
        announce(LiveWork.stopped)
        scheduleNextTick(now: now)
    }

    private func scheduleNextTick(now: Int64) {
        timerTask?.cancel()
        let wait: Int64?
        if case .stopped = work, let stoppedAtMs {
            wait = max(0, LiveRichMetrics.stoppedShowMs - (now - stoppedAtMs))
        } else if let active = activeRun {
            guard !approvalWaiting else { return }
            let elapsed = max(0, now - active.startedMs)
            if elapsed < LiveRichMetrics.workWaitMs {
                wait = LiveRichMetrics.workWaitMs - elapsed
            } else if active.tool == LiveWork.imageTool && elapsed < LiveRichMetrics.workStillMs {
                wait = LiveRichMetrics.workStillMs - elapsed
            } else if active.tool == LiveWork.imageTool && elapsed < LiveRichMetrics.workLongMs {
                wait = LiveRichMetrics.workLongMs - elapsed
            } else {
                wait = nil
            }
        } else {
            wait = nil
        }
        guard let wait else { return }
        timerTask = Task { [weak self] in
            do {
                try await self?.sleepMs(max(1, wait))
            } catch {
                return
            }
            guard !Task.isCancelled, let self else { return }
            let nextNow = self.nowMs()
            self.reconcile(now: nextNow)
            self.scheduleNextTick(now: nextNow)
        }
    }

    private func bumpReveal(_ id: String) {
        revealId = id
        revealToken += 1
    }

    /// Records a generated image as soon as it exists, independently of the model's next sentence.
    /// Empty files or results from cancelled/superseded turns are ignored in Live (they stay in the chat).
    func pictureAdded(entryId: UUID, file: String?, caption: String, stepId: String?, turn: Int, isEmpty: Bool = false) {
        guard !isCancelled(turn), !isEmpty, let file, !file.isEmpty else { return }
        items.removeAll { if case .failedImage(_, _, let t) = $0 { return t == turn }; return false }
        let take = LivePictureTake(entryId: entryId, file: file, exists: true)
        let itemId = "\(turn)-\(stepId ?? LiveWork.imageTool)"
        let cleanCaption = caption.trimmingCharacters(in: .whitespacesAndNewlines)

        // Clear the working row in place so the picture card takes its slot without a "done" flash.
        if activeRun?.tool == LiveWork.imageTool || work.activeStepId == stepId {
            activeRun = nil
            timerTask?.cancel()
            timerTask = nil
            work = .hidden
        }

        if let idx = items.firstIndex(where: { $0.id == itemId }), case .picture(var existing) = items[idx] {
            if !existing.takes.contains(where: { $0.entryId == entryId }) {
                existing.takes.append(take)
            }
            if existing.caption.isEmpty, !cleanCaption.isEmpty {
                existing.caption = cleanCaption
            }
            items[idx] = .picture(existing)
            if case .picture(let openId, _, let startId) = viewer, openId == itemId {
                viewer = .picture(itemId: itemId, entryIds: existing.readyTakes.map(\.entryId), startId: startId)
            }
            return
        }

        let item = LivePictureItem(id: itemId, stepId: stepId, turn: turn, caption: cleanCaption, takes: [take], selectedIndex: 0)
        items.append(.picture(item))
        bumpReveal("live-rich-\(itemId)")
        if announcedReadyFor.insert(itemId).inserted {
            announce(LiveWork.imageReady)
        }
    }

    func recordFailedImage(stepId: String?, turn: Int) {
        guard !isCancelled(turn) else { return }
        let itemId = "failed-\(turn)-\(stepId ?? LiveWork.imageTool)"
        if activeRun?.tool == LiveWork.imageTool || (stepId != nil && work.activeStepId == stepId) {
            activeRun = nil
            timerTask?.cancel()
            timerTask = nil
            work = .hidden
        }
        guard !items.contains(where: { $0.id == itemId }) else { return }
        items.removeAll { if case .failedImage = $0 { return true }; return false }
        items.append(.failedImage(id: itemId, stepId: stepId, turn: turn))
    }

    func markPictureDeleted(entryId: UUID) {
        for idx in items.indices {
            guard case .picture(var p) = items[idx], let tIdx = p.takes.firstIndex(where: { $0.entryId == entryId }) else { continue }
            p.takes[tIdx].exists = false
            let ready = p.readyTakes
            if p.selectedIndex >= ready.count { p.selectedIndex = max(0, ready.count - 1) }
            items[idx] = .picture(p)
        }
    }

    func refreshFiles(exists: (String) -> Bool, removed: Set<UUID>) {
        for idx in items.indices {
            guard case .picture(var p) = items[idx] else { continue }
            var changed = false
            for tIdx in p.takes.indices {
                let take = p.takes[tIdx]
                let nowExists = !removed.contains(take.entryId) && exists(take.file)
                if take.exists != nowExists {
                    p.takes[tIdx].exists = nowExists
                    changed = true
                }
            }
            if changed {
                let ready = p.readyTakes
                if p.selectedIndex >= ready.count { p.selectedIndex = max(0, ready.count - 1) }
                items[idx] = .picture(p)
            }
        }
    }

    func chartReady(_ chart: Card.Chart, key: String, stepId: String?, turn: Int) {
        guard !isCancelled(turn) else { return }
        let item = LiveResultItem(
            id: "chart-\(turn)-\(key)",
            stepId: stepId,
            turn: turn,
            title: LiveResultItem.chartTitle(chart),
            detail: LiveResultItem.chartDetail(chart),
            target: .chart(chart)
        )
        upsertResult(item)
    }

    func documentReady(docId: UUID, name: String, line: String, stepId: String?, turn: Int) {
        guard !isCancelled(turn) else { return }
        let cleanLine = line.trimmingCharacters(in: .whitespacesAndNewlines)
        let item = LiveResultItem(
            id: "doc-\(turn)-\(docId.uuidString)",
            stepId: stepId,
            turn: turn,
            title: LiveResultItem.documentTitle(name),
            detail: cleanLine.isEmpty ? nil : cleanLine,
            target: .document(docId: docId)
        )
        upsertResult(item)
    }

    func billReady(_ bill: Bill, stepId: String?, turn: Int) {
        guard !isCancelled(turn), let original = bill.original, !original.isEmpty else { return }
        let detail = [bill.money, bill.due.value.flatMap { BillWords.day($0) }].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        let item = LiveResultItem(
            id: "bill-\(turn)-\(original)",
            stepId: stepId,
            turn: turn,
            title: LiveResultItem.billTitle(bill),
            detail: detail.isEmpty ? nil : detail,
            target: .bill(file: original, medical: bill.medical ?? true)
        )
        upsertResult(item)
    }

    func letterReady(_ note: LetterNote, stepId: String?, turn: Int, inHealth: (UUID) -> Bool) {
        guard !isCancelled(turn), let file = note.files.first, !file.isEmpty else { return }
        let title = LiveResultItem.letterTitle(note)
        let detail = LetterSay.title(note.letter, Day(.now, .current))
        let health = note.kept && (note.home.map(inHealth) ?? false)
        let item = LiveResultItem(
            id: "letter-\(turn)-\(file)",
            stepId: stepId,
            turn: turn,
            title: title,
            detail: detail.isEmpty ? nil : detail,
            target: .letter(file: file, health: health, medical: note.medical ?? false)
        )
        upsertResult(item)
    }

    private func upsertResult(_ item: LiveResultItem) {
        if let stepId = item.stepId, work.activeStepId == stepId {
            activeRun = nil
            timerTask?.cancel()
            timerTask = nil
            work = .hidden
        }
        if let idx = items.firstIndex(where: { $0.id == item.id }) {
            items[idx] = .result(item)
        } else {
            items.append(.result(item))
        }
    }

    func open(_ item: LiveRichItem) {
        switch item {
        case .failedImage:
            break
        case .picture(let p):
            let ready = p.readyTakes
            guard let start = p.shownTake else { return }
            viewer = .picture(itemId: p.id, entryIds: ready.map(\.entryId), startId: start.entryId)
        case .result(let r):
            switch r.target {
            case .chart(let chart):
                viewer = .chart(id: r.id, chart: chart)
            case .document(let docId):
                viewer = .document(id: r.id, docId: docId)
            case .bill(let file, let medical):
                viewer = .paper(id: r.id, name: "Bill", file: file, health: false, medical: medical)
            case .letter(let file, let health, let medical):
                viewer = .paper(id: r.id, name: "Letter", file: file, health: health, medical: medical)
            }
        }
    }

    func closeViewer() {
        viewer = nil
    }

    /// Closes any open viewer when an ask card arrives so the question is seen immediately.
    func onAskArrived() {
        viewer = nil
    }

    /// Clears all Live rich content when Live ends.
    func clear() {
        timerTask?.cancel()
        timerTask = nil
        activeRun = nil
        stoppedAtMs = nil
        approvalWaiting = false
        pausedAtMs = nil
        announcedDetail = nil
        announcedWorkFor = nil
        announcedReadyFor = []
        cancelledTurns = []
        items = []
        work = .hidden
        viewer = nil
        revealId = nil
    }
}

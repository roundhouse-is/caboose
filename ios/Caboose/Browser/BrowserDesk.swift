import Foundation

/// Why a task has to wait before it may go on.
enum BrowserWait: Equatable {
    /// As many tasks have a page as the phone has room for.
    case room
    /// Another task is at work on this site.
    case site(String)
}

/// Two tasks wait for a site of each other, so neither would ever go on.
struct StuckSite: Error { let site: String }

/// Who may work now. A task gets one of `room` places with its first site and keeps both, and every further site, until it ends: what it
/// has put in a cart or typed into a form is then the same when it comes back. The others wait in the order they came.
@MainActor final class BrowserDesk {
    private final class Waiting {
        let who: ObjectIdentifier
        let site: String
        let told: (BrowserWait) -> Void
        var continuation: CheckedContinuation<Void, Error>?
        var done = false

        init(who: ObjectIdentifier, site: String, told: @escaping (BrowserWait) -> Void) {
            self.who = who
            self.site = site
            self.told = told
        }
    }
    private let room: () -> Int
    private var held: [ObjectIdentifier: Set<String>] = [:]
    private var line: [Waiting] = []

    init(room: @escaping () -> Int) { self.room = room }

    /// Takes `site` for a task that is at work already, or says no at once.
    func take(_ who: AnyObject, _ site: String) -> Bool {
        let id = ObjectIdentifier(who)
        guard held[id] != nil, why(id, site) == nil else { return false }
        held[id, default: []].insert(site)
        return true
    }

    /// Comes back when `who` may work on `site`. `told` hears what it waits for, also when that changes.
    func claim(_ who: AnyObject, _ site: String, told: @escaping (BrowserWait) -> Void) async throws {
        let id = ObjectIdentifier(who)
        if why(id, site) == nil {
            held[id, default: []].insert(site)
            return
        }
        if loops(id, site) { throw StuckSite(site: site) }
        let w = Waiting(who: id, site: site, told: told)
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
                if Task.isCancelled {
                    w.done = true
                    c.resume(throwing: CancellationError())
                    return
                }
                w.continuation = c
                line.append(w)
                told(why(id, site)!)
            }
        } onCancel: {
            Task { @MainActor [weak self] in self?.cancel(w, id) }
        }
    }

    /// `who` is done with all it had, and those who waited for that go on.
    func leave(_ who: AnyObject) {
        let id = ObjectIdentifier(who)
        let mine = line.filter { $0.who == id }
        line.removeAll { $0.who == id }
        for w in mine { finish(w, throwing: DeskLeft()) }
        guard held.removeValue(forKey: id) != nil else { return }
        for w in line {
            if let y = why(w.who, w.site) {
                w.told(y)
                continue
            }
            held[w.who, default: []].insert(w.site)
            line.removeAll { $0 === w }
            finish(w)
        }
    }

    private func cancel(_ w: Waiting, _ id: ObjectIdentifier) {
        line.removeAll { $0 === w }
        finish(w, throwing: CancellationError())
    }

    private func finish(_ w: Waiting, throwing error: Error? = nil) {
        guard !w.done else { return }
        w.done = true
        let c = w.continuation
        w.continuation = nil
        if let error { c?.resume(throwing: error) } else { c?.resume() }
    }

    private func owner(_ site: String, not id: ObjectIdentifier) -> ObjectIdentifier? {
        held.first { $0.key != id && $0.value.contains(site) }?.key
    }

    private func why(_ id: ObjectIdentifier, _ site: String) -> BrowserWait? {
        if owner(site, not: id) != nil { return .site(site) }
        if held[id] == nil && held.count >= room() { return .room }
        return nil
    }

    /// Only a task with a place has sites, so a wait for a place is never part of a circle.
    private func loops(_ id: ObjectIdentifier, _ site: String) -> Bool {
        var at = owner(site, not: id)
        var been = Set<ObjectIdentifier>()
        while let current = at, been.insert(current).inserted {
            if current == id { return true }
            guard let next = line.first(where: { $0.who == current }) else { return false }
            at = owner(next.site, not: current)
        }
        return false
    }

    /// Hosts that share sign-ins and a cart are one site: `www.shop.example` and `pay.shop.example`. An address made of numbers stands for itself.
    static func site(_ host: String) -> String {
        let h = host.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        guard !h.isEmpty, !h.contains(":"), h.contains("."), !h.allSatisfy({ $0.isNumber || $0 == "." }) else { return h }
        let parts = h.split(separator: ".").map(String.init)
        guard parts.count > 2 else { return h }
        let two = parts.suffix(2).joined(separator: ".")
        let suffix = ["co.uk", "org.uk", "ac.uk", "gov.uk", "co.jp", "com.au", "net.au", "org.au", "co.nz", "com.br", "co.in", "com.mx", "co.za", "com.sg", "com.tr", "com.cn", "com.hk", "co.kr", "ne.jp", "or.jp"]
        let take = suffix.contains(two) ? 3 : 2
        return parts.suffix(take).joined(separator: ".")
    }
}

/// The claim was left because the task stopped or its reply ended.
struct DeskLeft: Error {}

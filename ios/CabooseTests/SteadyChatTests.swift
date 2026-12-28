import SwiftData
import SwiftUI
import Testing
import UIKit
@testable import Caboose

/// A line that comes over a chat, such as that the server does not answer, moves no button of it. All data is invented.
@MainActor @Suite(.serialized) struct SteadyChatTests {
    private static func thread(_ v: UIView?) -> UIScrollView? {
        guard let v else { return nil }
        if let s = v as? UIScrollView, !(s is UITextView), s.bounds.height > 200 { return s }
        return v.subviews.lazy.compactMap { thread($0) }.first
    }
    /// A short chat and one that is longer than the screen. Both have ten rows at most: the height of those before them is a guess, which changes later.
    /// Red while the thread began below the line.
    @Test(arguments: [(2, 1), (8, 12)]) func aLineThatComesLateMovesNothing(rows: Int, lines: Int) async throws {
        let s = try StandIn(.words("Hello.")), (a, first) = try saved(s)
        first.submit("Hi"); await first.wait()
        let chat = try #require(first.chat)
        for i in 0..<rows { let e = Entry(order: 10 + i, role: i % 2 == 0 ? .user : .assistant, text: String(repeating: "Row \(i) of the timetable. ", count: lines)); e.chat = chat; a.store.context.insert(e) }
        let c = ChatModel(a, chat: chat)
        a.states.set(a.settings.of(.chat).url, link: .ok)
        func scene() -> UIWindowScene? { UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive } }
        try await sees { scene() != nil }
        let w = UIWindow(windowScene: try #require(scene()))
        w.rootViewController = UIHostingController(rootView: NavigationStack { ChatScreen(chat: c) }.environment(a).environment(Router(a)).modelContainer(a.store.container)); w.makeKeyAndVisible()
        defer { w.isHidden = true; w.rootViewController = nil }
        try await sees { (Self.thread(w)?.contentSize.height ?? 0) > 0 }
        let t = try #require(Self.thread(w))
        try await rest(t)
        let at = t.contentOffset.y, bar = t.adjustedContentInset.top
        a.states.set(a.settings.of(.chat).url, link: .down)
        try await sees { t.adjustedContentInset.top > bar + 10 }
        try await sees { abs(t.contentOffset.y - at) < 1 }
        try await rest(t); #expect(abs(t.contentOffset.y - at) < 1)
        a.states.set(a.settings.of(.chat).url, link: .ok)
        try await sees { t.adjustedContentInset.top < bar + 1 }
        try await rest(t); #expect(abs(t.contentOffset.y - at) < 1)
    }
    /// UIKit tells nobody of its places, so this looks once for each frame.
    private func sees(sourceLocation: SourceLocation = #_sourceLocation, _ there: () -> Bool) async throws {
        let end = ContinuousClock.now + failureBound
        while !there() { guard ContinuousClock.now < end else { Issue.record("It did not come.", sourceLocation: sourceLocation); throw CancellationError() }; await frame() }
    }
    private func frame() async {
        final class Next: NSObject { var go: CheckedContinuation<Void, Never>?; @objc func tick(_ l: CADisplayLink) { l.invalidate(); go?.resume(); go = nil } }
        let n = Next(); await withCheckedContinuation { n.go = $0; CADisplayLink(target: n, selector: #selector(Next.tick)).add(to: .main, forMode: .common) }
    }
    /// Until its place is the same in ten frames.
    private func rest(_ t: UIScrollView) async throws {
        var last = t.contentOffset.y, same = 0
        try await sees { let now = t.contentOffset.y; same = abs(now - last) < 0.5 ? same + 1 : 0; last = now; return same >= 10 }
    }
}

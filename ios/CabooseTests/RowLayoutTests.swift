import SwiftUI
import Testing
import UIKit
@testable import Caboose

/// Geometry checks for TrailingValueRow across normal and accessibility text sizes.
@MainActor struct RowLayoutTests {
    private struct RowFrames: Equatable {
        var name: CGRect = .zero
        var value: CGRect = .zero
    }

    private struct NameFrameKey: PreferenceKey {
        nonisolated static let defaultValue = CGRect.zero
        static func reduce(value: inout CGRect, nextValue: () -> CGRect) { value = nextValue() }
    }

    private struct ValueFrameKey: PreferenceKey {
        nonisolated static let defaultValue = CGRect.zero
        static func reduce(value: inout CGRect, nextValue: () -> CGRect) { value = nextValue() }
    }

    private func measure(
        name: String,
        value: String,
        width: CGFloat,
        category: DynamicTypeSize
    ) async throws -> RowFrames {
        var captured = RowFrames()
        let view = TrailingValueRow {
            Text(name)
                .voice(.body)
                .background(GeometryReader { g in Color.clear.preference(key: NameFrameKey.self, value: g.frame(in: .named("row"))) })
        } value: {
            Text(value)
                .voice(.small, Ink.soft)
                .background(GeometryReader { g in Color.clear.preference(key: ValueFrameKey.self, value: g.frame(in: .named("row"))) })
        }
        .frame(width: width)
        .coordinateSpace(name: "row")
        .environment(\.dynamicTypeSize, category)
        .onPreferenceChange(NameFrameKey.self) { captured.name = $0 }
        .onPreferenceChange(ValueFrameKey.self) { captured.value = $0 }

        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 600))
        if let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene {
            window.windowScene = scene
        }
        let host = UIHostingController(rootView: view)
        host.view.frame = window.bounds
        window.rootViewController = host
        window.isHidden = false
        defer { window.isHidden = true }
        let deadline = ContinuousClock.now + failureBound
        while captured.name == .zero || captured.value == .zero {
            host.view.layoutIfNeeded()
            if ContinuousClock.now >= deadline { break }
            await Task.yield()
        }
        #expect(captured.name != .zero && captured.value != .zero)
        return captured
    }

    @Test func longNameWrapsAndValueStaysRightAtDefaultSize() async throws {
        let short = try await measure(name: "Read a bill", value: "Acts without asking", width: 320, category: .large)
        let long = try await measure(name: "Cards, documents and parts", value: "Acts without asking", width: 320, category: .large)
        #expect(short.value.minX > short.name.maxX)
        #expect(abs(short.value.maxX - 320) < 1.5)
        #expect(long.value.minX > long.name.maxX)
        #expect(abs(long.value.maxX - 320) < 1.5)
        #expect(long.name.height > short.name.height)
    }

    @Test func valueStacksAlignedRightAtLargestSize() async throws {
        let short = try await measure(name: "Read a bill", value: "Asks first", width: 320, category: .accessibility5)
        let long = try await measure(name: "Search past chats", value: "Acts without asking", width: 320, category: .accessibility5)
        #expect(short.value.minY >= short.name.maxY - 1)
        #expect(abs(short.value.maxX - 320) < 1.5)
        #expect(long.value.minY >= long.name.maxY - 1)
        #expect(abs(long.value.maxX - 320) < 1.5)
    }
}

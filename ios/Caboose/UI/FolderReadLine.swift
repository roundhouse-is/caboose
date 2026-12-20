import SwiftUI

/// What drives the one status line at the top of a folder, before it becomes words.
nonisolated struct ReadStatus: Equatable, Sendable {
    var state: ReadState
    var cause: ReadCause?
    var name = "Gmail"
    var time = ""
    var count = 0
    var of = 0
    var others = ""
    var more = 0
}

/// The status of each folder that has one. Reading, retrying and the page all write it here.
@MainActor @Observable final class FolderReadStatus {
    static let shared = FolderReadStatus()
    private(set) var byFolder: [UUID: ReadStatus] = [:]

    func set(_ id: UUID, _ status: ReadStatus) { byFolder[id] = status }
    func update(_ id: UUID, _ change: (inout ReadStatus) -> Void) {
        guard var s = byFolder[id] else { return }
        change(&s)
        byFolder[id] = s
    }
    func clear(_ id: UUID) { byFolder[id] = nil }
    func clear() { byFolder = [:] }
    func one(_ id: UUID) -> ReadStatus? { byFolder[id] }
}

/// The one status line under the title of a folder: at most two short lines and one button.
struct FolderReadLine: View {
    let folder: UUID
    var openWhere: (() -> Void)? = nil
    var act: (String) -> Void = { _ in }
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .body) private var lampSize: CGFloat = 9

    var body: some View {
        if let s = FolderReadStatus.shared.byFolder[folder] {
            let words = ReadLine.of(s.state, cause: s.cause, name: s.name, time: s.time, count: s.count, of: s.of, others: s.others, more: s.more, iphone: true)
            let dot = min(lampSize, 16)
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    if words.lamp == "amber" { Lamp(color: Ink.amber, pulse: s.state == .reading, size: dot).firstLine(of: .strong) }
                    else if words.lamp == "green" { Lamp(color: Ink.green, size: dot).firstLine(of: .strong) }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(words.line).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        if !words.second.isEmpty { Text(words.second).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement(children: .combine)
                if s.state == .reading {
                    let fraction = s.of > 0 ? min(max(Double(s.count) / Double(s.of), 0), 1) : 0
                    GeometryReader { g in
                        ZStack(alignment: .leading) {
                            Rectangle().fill(Ink.line)
                            Rectangle().fill(Ink.amber).frame(width: g.size.width * fraction)
                        }
                    }
                    .frame(height: 4).clipShape(.rect(cornerRadius: 2))
                    .accessibilityElement(children: .ignore).accessibilityLabel("\(s.count) of about \(s.of) read")
                }
                if !words.button.isEmpty {
                    Button(words.button) { act(words.button) }
                        .buttonStyle(OutlineButton(inline: !type.isAccessibilitySize, wrap: true))
                        .frame(maxWidth: type.isAccessibilitySize ? .infinity : nil, alignment: .leading)
                }
            }
            .padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.line)
            .contentShape(.rect)
            .onTapGesture { openWhere?() }
        }
    }
}

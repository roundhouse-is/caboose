import SwiftUI

/// The list of browser tasks at work: what needs the person first, then what works, then what waits its turn.
struct BrowserTasksSheet: View {
    var open: (BrowserTask) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let tasks = Browser.shared.sortedActive
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if tasks.isEmpty {
                        Text("No browser tasks are running.").voice(.small, Ink.soft).padding(.top, 8)
                    }
                    ForEach(tasks) { task in
                        BrowserTaskRow(task: task) { open(task); dismiss() }
                    }
                }
                .padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollBounceBehavior(.basedOnSize)
            .background(Ink.ground)
            .navigationTitle("Browser tasks")
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
                if tasks.count > 1 {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Stop all") { Browser.shared.stopAll() }.tint(Ink.redText)
                    }
                }
            }
            .onChange(of: tasks.isEmpty) { _, empty in if empty { dismiss() } }
        }
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

/// One task in the list: its chat, its state, what it asks or does, and Open and Stop for that task alone.
struct BrowserTaskRow: View {
    let task: BrowserTask
    let onOpen: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    @Environment(AppModel.self) private var app: AppModel?

    var body: some View {
        // While the lock covers its chat the row says neither what the task does nor what it asks, and the unlock is on it.
        let locked = task.lockedName(app) != nil, name = task.shownName(app)
        let color: Color = task.mode == .queued ? Ink.line : task.approval != nil || task.mode.needsYou || task.mode == .running ? Ink.amber : Ink.line
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 10) {
                Lamp(color: task.mode == .queued ? Ink.faint : Ink.amber, pulse: task.mode == .running)
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Stencil(task.mode.tag, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
            }
            if !locked, !task.site.isEmpty, task.approval == nil {
                Text(task.site).voice(.mono, Ink.soft).lineLimit(2)
            }
            if !locked, task.privateTask, task.approval == nil {
                Text(PrivateWords.card).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if locked {
                Pair {
                    if task.mode.active { Button("Stop") { task.stop() }.buttonStyle(OutlineButton()).accessibilityLabel("Stop \(name)") }
                    Button(HealthWords.unlock) { Task { _ = await app?.lock.unlock() } }.buttonStyle(MainButton())
                }
            } else if let a = task.approval {
                BrowserApprovalWords(a: a)
                Pair {
                    Button("Not now") { task.answer(a, BrowserTask.no) }.buttonStyle(OutlineButton())
                        .accessibilityLabel("Not now for \(name)")
                    Button("Allow once") { task.answer(a, BrowserTask.once) }.buttonStyle(MainButton())
                        .accessibilityLabel("Allow once for \(name)")
                }
                if a.always {
                    Button { task.answer(a, BrowserTask.always) } label: {
                        Text("Always for this site").voice(.smallStrong, Ink.text).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                    }.buttonStyle(WordButton(color: Ink.text))
                        .accessibilityLabel("Always for this site for \(name)")
                }
            } else {
                Text(task.doing).voice(task.mode.needsYou ? .strong : .small).fixedSize(horizontal: false, vertical: true)
            }
            if !locked { Pair {
                if task.drawn || task.mode == .yours {
                    Button("Open") { onOpen() }.buttonStyle(OutlineButton())
                        .accessibilityLabel("Open \(name)")
                }
                if task.mode.active {
                    BrowserStopPill(height: 50, label: "Stop \(name)") { task.stop() }
                }
            } }
        }
        .padding(12).card(color, fill: Ink.surface)
        .accessibilityElement(children: .contain)
    }
}

/// The lines of an approval card, drawn from the real call only.
struct BrowserApprovalWords: View {
    let a: BrowserApproval
    var body: some View {
        let showHost = a.act != nil && !a.host.isEmpty && !a.lines.contains { $0.contains(a.host) }
        let spoken = ([a.title] + (showHost ? [a.host] : []) + a.lines + [a.consequence]).joined(separator: ". ")
        VStack(alignment: .leading, spacing: 4) {
            Stencil(a.title, Ink.text).fixedSize(horizontal: false, vertical: true)
            if showHost { Text(a.host).voice(.mono, Ink.soft) }
            ForEach(Array(a.lines.enumerated()), id: \.offset) { idx, line in
                Text(line).voice(idx == 0 ? .strong : .body).fixedSize(horizontal: false, vertical: true)
            }
            Text(a.consequence).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
    }
}

struct BrowserStopPill: View {
    var height: CGFloat = 44
    var label: String = "Stop Caboose"
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text("Stop").voice(.strong, Ink.onRed).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: height)
                .background(Ink.button, in: .capsule)
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }
}

/// One line under the card of this chat, counting the browser tasks of other chats. It opens the list.
struct BrowserOthersLine: View {
    let own: BrowserTask?
    @State private var listed = false
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let others = Browser.shared.others(excluding: own)
        if !others.isEmpty {
            let you = others.contains { $0.mode.needsYou }
            let words = Browser.othersLine(others, more: own?.mode.active == true)
            Button { listed = true } label: {
                let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 10))
                layout {
                    HStack(spacing: 10) {
                        Lamp(color: you ? Ink.amber : Ink.soft, pulse: !you)
                        Text(words).voice(.small, Ink.text).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    Text("Show").voice(.smallStrong, Ink.text)
                }
                .padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 48)
                .card(you ? Ink.amber : Ink.line, fill: you ? Ink.amberFill : Ink.surface)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(words)
            .accessibilityHint("Show browser tasks")
            .sheet(isPresented: $listed) { BrowserTasksSheet { Browser.shared.show($0) } }
        }
    }
}

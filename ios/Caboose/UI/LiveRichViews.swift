import SwiftUI
import UIKit

/// The Live card-area stack for rich content: older compact rows above, newest picture card or result row open at the bottom,
/// and the working row anchored on the buttons while work is running.
struct LiveRichStack: View {
    let rich: LiveRichState
    let store: Store
    let windowHeight: CGFloat
    let restBudget: CGFloat
    let big: Bool
    let short: Bool
    /// True when a newer Done/Undo card stands open below this stack.
    var foldAll = false
    let stopWork: () -> Void
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var lastActiveId = "empty"

    private var activeId: String {
        if rich.work.isVisible { return "work" }
        return rich.items.last?.id ?? "empty"
    }

    private var isHandoff: Bool {
        lastActiveId == "work" && activeId != "empty" && activeId != "work"
    }

    var body: some View {
        let count = rich.items.count
        VStack(alignment: .leading, spacing: LiveRichMetrics.cardGap) {
            ForEach(Array(rich.items.enumerated()), id: \.element.id) { index, item in
                let isNewest = !foldAll && !rich.work.isVisible && index == count - 1
                rowView(item, isNewest: isNewest)
                    .id("live-rich-\(item.id)")
                    .transition(isHandoff && !still ? .opacity : .identity)
            }
            if rich.work.isVisible {
                LiveWorkingRowView(
                    state: rich.work,
                    big: big,
                    stop: stopWork
                )
                .id(workRowId)
                .transition(isHandoff && !still ? .opacity : .identity)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(isHandoff && !still ? .easeInOut(duration: 0.12) : nil, value: activeId)
        .onChange(of: activeId, initial: true) { _, now in
            lastActiveId = now
        }
    }

    private var workRowId: String {
        if let stepId = rich.work.activeStepId {
            return "live-work-\(rich.currentTurn)-\(stepId)"
        }
        return "live-work"
    }

    @ViewBuilder
    private func rowView(_ item: LiveRichItem, isNewest: Bool) -> some View {
        switch item {
        case .picture(let pic):
            LivePictureCardView(
                item: pic,
                store: store,
                windowHeight: windowHeight,
                restBudget: restBudget,
                big: big,
                short: short,
                openCard: isNewest,
                onTap: { rich.open(item) },
                onMissing: { rich.markPictureDeleted(entryId: $0) }
            )
        case .failedImage:
            LiveFailedImageRowView()
        case .result(let res):
            LiveResultRowView(
                item: res,
                open: isNewest,
                onTap: { rich.open(item) }
            )
        }
    }
}

/// Compact working row anchored in the card area during long work (#460).
struct LiveWorkingRowView: View {
    let state: LiveWorkState
    let big: Bool
    let stop: () -> Void

    var body: some View {
        switch state {
        case .hidden:
            EmptyView()
        case .running(_, _, let copy, _):
            let minH = copy.detailLine == nil ? LiveRichMetrics.row : LiveRichMetrics.rowTwo
            rowChrome(minHeight: minH) {
                contentLayout {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Lamp(color: Ink.amber, pulse: true).firstLine(of: .strong)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(copy.mainLine)
                                .voice(.strong)
                                .fixedSize(horizontal: false, vertical: true)
                            if let detail = copy.detailLine {
                                Text(detail)
                                    .voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("live-working-row")
                    if copy.canStop {
                        stopButton(label: copy.stopLabel, enabled: true)
                    }
                }
            }
        case .stopping(_, _, _):
            rowChrome(minHeight: LiveRichMetrics.row) {
                contentLayout {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Lamp(color: Ink.amber, pulse: true).firstLine(of: .strong)
                        Text(LiveWork.stopping)
                            .voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("live-working-row")
                    stopButton(label: LiveWork.stopping, enabled: false)
                }
            }
        case .stopped:
            rowChrome(minHeight: LiveRichMetrics.row) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Circle()
                        .strokeBorder(Ink.faint, lineWidth: 2)
                        .frame(width: 9, height: 9)
                        .firstLine(of: .strong)
                        .accessibilityHidden(true)
                    Text(LiveWork.stopped)
                        .voice(.strong, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("live-working-row")
            }
        }
    }

    @ViewBuilder
    private func contentLayout<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        if big {
            VStack(alignment: .leading, spacing: 4) { content() }
        } else {
            HStack(alignment: .center, spacing: 8) { content() }
        }
    }

    private func stopButton(label: String, enabled: Bool) -> some View {
        Button(action: stop) {
            Text(LiveWork.stop)
                .voice(.smallStrong, enabled ? Ink.text : Ink.faint)
                .padding(.horizontal, 12)
                .frame(minWidth: 48, minHeight: 48)
                .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(enabled ? Ink.edge : Ink.line, lineWidth: 1.5) }
                .contentShape(.rect(cornerRadius: 10))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityLabel(label)
        .accessibilityIdentifier("live-working-stop")
    }

    private func rowChrome<Content: View>(minHeight: CGFloat, @ViewBuilder _ content: () -> Content) -> some View {
        content()
            .padding(.horizontal, 14)
            .padding(.vertical, 6)
            .frame(maxWidth: .infinity, minHeight: minHeight, alignment: .leading)
            .background(Ink.surface, in: .rect(cornerRadius: 14))
            .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2) }
    }
}

/// Generated image card or compact row fallback (#459).
struct LivePictureCardView: View {
    let item: LivePictureItem
    let store: Store
    let windowHeight: CGFloat
    let restBudget: CGFloat
    let big: Bool
    let short: Bool
    let openCard: Bool
    let onTap: () -> Void
    let onMissing: (UUID) -> Void

    var body: some View {
        if item.isDeleted {
            deletedRow
        } else if let take = item.shownTake {
            let hasCaption = item.trimmedCaption != nil
            if openCard, let frameH = LiveRichMetrics.pictureFrame(
                window: windowHeight,
                rest: restBudget,
                hasCaption: hasCaption,
                big: big,
                short: short
            ) {
                openPicture(take: take, frameHeight: frameH)
            } else {
                compactRow(take: take)
            }
        }
    }

    private func openPicture(take: LivePictureTake, frameHeight: CGFloat) -> some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack(alignment: .topTrailing) {
                    LivePictureImage(
                        store: store,
                        file: take.file,
                        most: 1200,
                        fills: false,
                        onMissing: { onMissing(take.entryId) }
                    )
                    .frame(maxWidth: .infinity)
                    .frame(height: frameHeight)
                    .background(Ink.coal)
                    .clipped()

                    if let badge = item.badgeText {
                        Stencil(badge, Ink.text)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Ink.coal.opacity(0.85), in: .capsule)
                            .padding(LiveRichMetrics.pictureBadgeInset)
                    }
                }
                if let caption = item.trimmedCaption {
                    Text(caption)
                        .voice(.small, Ink.soft)
                        .lineLimit(big ? 2 : 1)
                        .truncationMode(.tail)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                }
            }
            .padding(2)
            .background(Ink.surface, in: .rect(cornerRadius: 14))
            .clipShape(.rect(cornerRadius: 14))
            .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(item.accessibilityLabel)
        .accessibilityHint(LivePictureItem.accessibilityHint)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("live-picture-card")
    }

    private func compactRow(take: LivePictureTake) -> some View {
        Button(action: onTap) {
            HStack(spacing: 12) {
                LivePictureImage(
                    store: store,
                    file: take.file,
                    most: 160,
                    fills: true,
                    onMissing: { onMissing(take.entryId) }
                )
                .frame(width: LiveRichMetrics.rowThumb, height: LiveRichMetrics.rowThumb)
                .background(Ink.coal)
                .clipShape(.rect(cornerRadius: 8))

                VStack(alignment: .leading, spacing: 2) {
                    Text(item.compactTitle)
                        .voice(.strong)
                        .lineLimit(1)
                    if let caption = item.trimmedCaption {
                        Text(caption)
                            .voice(.small, Ink.soft)
                            .lineLimit(big ? 2 : 1)
                            .truncationMode(.tail)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Image(systemName: "chevron.right")
                    .font(.caption.bold())
                    .foregroundStyle(Ink.faint)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: LiveRichMetrics.row, alignment: .leading)
            .background(Ink.surface, in: .rect(cornerRadius: 14))
            .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(item.accessibilityLabel)
        .accessibilityHint(LivePictureItem.accessibilityHint)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("live-picture-row")
    }

    private var deletedRow: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Lamp(color: Ink.faint).firstLine(of: .strong)
            Text(LiveWork.deletedTitle)
                .voice(.strong)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: LiveRichMetrics.row, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2) }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("live-picture-deleted")
    }
}

/// Failed image generation row in the card area.
struct LiveFailedImageRowView: View {
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Lamp(color: Ink.red).firstLine(of: .strong)
            VStack(alignment: .leading, spacing: 2) {
                Text(LiveWork.failedTitle)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                Text(LiveWork.failedDetail)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: LiveRichMetrics.rowTwo, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(LiveWork.failedTitle) \(LiveWork.failedDetail)")
        .accessibilityIdentifier("live-picture-failed")
    }
}

/// Compact result row for charts, documents, bills and letters that already open in a large view over Live.
struct LiveResultRowView: View {
    let item: LiveResultItem
    let open: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(alignment: .center, spacing: 10) {
                Lamp(color: Ink.green)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.title)
                        .voice(.strong)
                        .lineLimit(open ? 2 : 1)
                    if open, let detail = item.detail, !detail.isEmpty {
                        Text(detail)
                            .voice(.small, Ink.soft)
                            .lineLimit(1)
                            .truncationMode(.tail)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Image(systemName: "chevron.right")
                    .font(.caption.bold())
                    .foregroundStyle(Ink.faint)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: LiveRichMetrics.row, alignment: .leading)
            .background(Ink.surface, in: .rect(cornerRadius: 14))
            .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.line, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(open ? item.accessibilityLabel : item.title)
        .accessibilityHint(LiveResultItem.accessibilityHint)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("live-result-row")
    }
}

/// Loads a generated picture on a background thread and respects the app lock for private files.
private struct LivePictureImage: View {
    let store: Store
    let file: String
    let most: CGFloat
    let fills: Bool
    let onMissing: () -> Void

    @State private var image: UIImage?
    @Environment(AppModel.self) private var app: AppModel?

    private struct Key: Equatable { let file: String; let turns: Int }
    private var key: Key { Key(file: file, turns: Pictures.turned.times[file] ?? 0) }
    private var url: URL { store.media.appending(path: file) }

    var body: some View {
        Covered(covered: app?.store.privates.asks(url) == true) {
            Group {
                if let image {
                    if fills {
                        Image(uiImage: image).resizable().scaledToFill()
                    } else {
                        Image(uiImage: image).resizable().scaledToFit()
                    }
                } else {
                    Ink.coal
                }
            }
            .task(id: key) {
                let loaded = await Pictures.load(url, most: most)
                guard !Task.isCancelled else { return }
                if let loaded {
                    image = loaded
                } else {
                    onMissing()
                }
            }
        } shut: {
            LockTile(name: PrivacyWords.photo)
        }
    }
}

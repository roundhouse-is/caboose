import SwiftUI

/// Compact form summary card shown in the chat thread. Tapping opens the full field-by-field review page.
struct FormCardView: View {
    let entry: Entry
    let form: FormCard
    let chat: ChatModel
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let counts = form.counts
        let needsAttention = counts.check > 0
            || form.serverState == .offline
            || form.serverState == .noModel
            || form.serverState == .truncated
            || form.missingTranslationCount > 0
            || !form.missingPages.isEmpty
            || form.splitPrompt != nil
        let edge = needsAttention ? Ink.amber : Ink.edge

        VStack(alignment: .leading, spacing: 0) {
            CardHead(
                kind: "Form",
                word: statusWord(counts),
                color: needsAttention ? Ink.amber : Ink.green
            )
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(needsAttention ? Ink.amberFill : .clear)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Form. \(statusWord(counts))")
            .accessibilityAddTraits(.isHeader)

            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(form.title).voice(.title).fixedSize(horizontal: false, vertical: true)
                    Text(FormWords.sourceLine(kind: form.sourceKind, pages: form.pageCount))
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                FormCountsBar(counts: counts)

                if form.temporary {
                    Text(FormWords.tempChatBeforeRead).voice(.small, Ink.soft)
                }

                if form.serverState == .offline {
                    Text(FormWords.serverAway(language: form.language)).voice(.small, Ink.soft)
                } else if form.serverState == .noModel {
                    Text(FormWords.noModelTitle).voice(.small, Ink.soft)
                } else if form.serverState == .truncated {
                    Text(FormWords.truncatedTitle).voice(.small, Ink.soft)
                } else if form.translationStatus == .cancelled {
                    Text(FormWords.translationStopped(kept: form.translatedCount, total: form.translatableFields.count)).voice(.small, Ink.soft)
                } else if form.headerTranslationSource == .onDevice {
                    Text(FormWords.sourceOnDevice).voice(.small, Ink.soft)
                } else if form.headerTranslationSource == .mixed {
                    Text(FormWords.sourceMixed).voice(.small, Ink.soft)
                } else if let missing = form.missingPages.first {
                    Text(FormWords.missingPageBanner(missing: missing, total: form.pageCount)).voice(.small, Ink.soft)
                }

                Button(FormWords.openForm) {
                    router.path.append(.form(FormPlace(chat: chat, entryId: entry.id)))
                }
                .buttonStyle(MainButton())
            }
            .padding([.horizontal, .bottom], 14)
            .padding(.top, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface)
        .clipShape(.rect(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(edge, lineWidth: 2) }
        .accessibilityElement(children: .contain)
    }

    private func statusWord(_ counts: FormCounts) -> String {
        if form.serverState == .offline { return "Server away" }
        if form.serverState == .noModel { return "No model" }
        if form.serverState == .truncated { return "Cut short" }
        if form.translationStatus == .translating { return "Translating" }
        if form.translationStatus == .cancelled { return "Stopped" }
        if form.splitPrompt != nil { return "Two forms" }
        let missing = form.missingTranslationCount
        if missing > 0 { return "\(missing) to translate" }
        if counts.check > 0 { return "\(counts.check) to check" }
        return counts.ready > 0 ? "\(counts.ready) ready" : FormWords.stateUnknown
    }
}

/// Counts shown in words plus a proportional bar (decorative only; never colour alone).
struct FormCountsBar: View {
    let counts: FormCounts
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Wrap(gap: 10) {
                countChip(color: Ink.green, label: FormWords.countReady(counts.ready))
                countChip(color: Ink.amber, label: FormWords.countCheck(counts.check))
                countChip(color: Ink.edge, label: FormWords.countByHand(counts.byHand))
            }
            GeometryReader { geo in
                let total = max(1, CGFloat(counts.total))
                let w = geo.size.width
                HStack(spacing: 2) {
                    if counts.ready > 0 {
                        RoundedRectangle(cornerRadius: 3).fill(Ink.green)
                            .frame(width: max(4, (w - 4) * CGFloat(counts.ready) / total))
                    }
                    if counts.check > 0 {
                        RoundedRectangle(cornerRadius: 3).fill(Ink.amber)
                            .frame(width: max(4, (w - 4) * CGFloat(counts.check) / total))
                    }
                    if counts.byHand > 0 {
                        RoundedRectangle(cornerRadius: 3).fill(Ink.edge)
                            .frame(maxWidth: .infinity)
                    }
                }
            }
            .frame(height: 8)
            .accessibilityHidden(true)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(counts.spokenLine)
    }

    private func countChip(color: Color, label: String) -> some View {
        HStack(spacing: 6) {
            Lamp(color: color, size: 8)
            Text(label).voice(.smallStrong)
        }
    }
}

/// Renders a form field crop from `store.media`, masked for locked fields and never redrawn for blur.
struct FormCropView: View {
    let store: Store
    let field: FormAnswerField
    var height: CGFloat = 68

    @State private var image: UIImage?

    private var accessibilityText: String {
        if field.state == .locked { return FormWords.lockedHeader }
        if field.state == .signByHand { return "Signature box crop" }
        let label = field.originalLabel.isEmpty ? field.label : field.originalLabel
        if field.blurry || field.state == .needsLook {
            return "Photo crop of \(label), too blurry to read"
        }
        return "Photo crop of \(label)"
    }

    var body: some View {
        ZStack {
            if field.state == .locked {
                RoundedRectangle(cornerRadius: 8)
                    .fill(Ink.raised)
                    .overlay {
                        VStack(spacing: 4) {
                            Image(systemName: "lock.fill")
                                .foregroundStyle(Ink.soft)
                                .accessibilityHidden(true)
                            RoundedRectangle(cornerRadius: 3)
                                .fill(Ink.edge)
                                .frame(width: 72, height: 10)
                        }
                    }
            } else if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: .infinity, maxHeight: height)
                    .background(Ink.raised)
                    .clipShape(.rect(cornerRadius: 8))
            } else {
                RoundedRectangle(cornerRadius: 8)
                    .fill(Ink.raised)
                    .overlay {
                        Text(field.state == .signByHand ? "Sign here" : field.originalLabel)
                            .voice(.small, Ink.soft)
                            .lineLimit(2)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 8)
                    }
            }
        }
        .frame(maxWidth: .infinity)
        .frame(minHeight: min(height, 56), maxHeight: height)
        .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(Ink.line, lineWidth: 1) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(.isImage)
        .task(id: field.crop) {
            guard field.state != .locked, let file = field.crop else { image = nil; return }
            image = await Pictures.load(store.media.appending(path: file), most: 900)
        }
    }
}

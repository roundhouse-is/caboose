import SwiftUI

/// Larger detail sheet for one field: crop, translation, Show original toggle, answer, proof, and actions.
struct FormDetailSheet: View {
    let store: Store
    let form: FormCard
    let field: FormAnswerField
    let position: Int
    let total: Int
    let canOpenProof: Bool
    let onToggleOriginal: () -> Void
    let onCopy: (Bool) -> Void
    let onEdit: () -> Void
    let onNotSure: () -> Void
    let onTypeIt: () -> Void
    let onRetake: () -> Void
    let onMarkDone: () -> Void
    let onChoosePerson: () -> Void
    let onOpenProof: () -> Void
    var onRetry: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @AccessibilityFocusState private var titleFocused: Bool
    @State private var copiedNow = false
    @State private var copyTick = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(form.shownTitleForDetail(field))
                        .voice(.title)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($titleFocused)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(FormWords.fieldPosition(index: position, total: total, page: field.page, pageCount: form.pageCount))
                        .voice(.small, Ink.soft)

                    FormCropView(store: store, field: field, height: type.isAccessibilitySize ? 140 : 120)

                    if type.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: 8) {
                            FormStateBadge(field: field, showSourceTag: form.hasMixedTranslationSources)
                            if !field.printedLanguage.isEmpty {
                                Text(FormWords.languageName(field.printedLanguage))
                                    .voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            if field.hasTranslation {
                                Button {
                                    onToggleOriginal()
                                } label: {
                                    Text(form.showOriginal ? FormWords.actionShowTranslation : FormWords.actionShowOriginal)
                                        .multilineTextAlignment(.leading)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                                .buttonStyle(WordButton(color: Ink.text))
                            }
                        }
                    } else {
                        HStack(spacing: 8) {
                            FormStateBadge(field: field, showSourceTag: form.hasMixedTranslationSources)
                            if !field.printedLanguage.isEmpty {
                                Text(FormWords.languageName(field.printedLanguage))
                                    .voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            Spacer(minLength: 8)
                            if field.hasTranslation {
                                Button(form.showOriginal ? FormWords.actionShowTranslation : FormWords.actionShowOriginal) {
                                    onToggleOriginal()
                                }
                                .buttonStyle(WordButton(color: Ink.text))
                            }
                        }
                    }

                    VStack(alignment: .leading, spacing: 4) {
                        Text(field.shownLabel(showOriginal: form.showOriginal))
                            .voice(.title)
                            .fixedSize(horizontal: false, vertical: true)
                        if !form.showOriginal, field.hasTranslation {
                            Text(field.originalLabel)
                                .voice(.body, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }

                    if let note = field.validationNote, !note.isEmpty {
                        Text(note).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                    }

                    if !field.options.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            ForEach(field.options, id: \.self) { opt in
                                Text("• \(opt.display(showOriginal: form.showOriginal))")
                                    .voice(.small, Ink.soft)
                            }
                        }
                    }

                    answerSection
                    proofSection
                    actionsSection
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .grounded()
            .navigationTitle(field.shownLabel(showOriginal: form.showOriginal))
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(FormWords.actionClose, systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
            }
        }
        .onAppear {
            Task { @MainActor in titleFocused = true }
        }
        .task(id: copyTick) {
            guard copyTick > 0 else { return }
            if (try? await Task.sleep(for: .seconds(2))) != nil, !Task.isCancelled { copiedNow = false }
        }
    }

    @ViewBuilder private var answerSection: some View {
        switch field.state {
        case .locked:
            Text(FormWords.lockedExplanation(kind: field.lockedKind ?? .idNumber))
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
        case .signByHand:
            Text(FormWords.signatureExplanation)
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
        case .alreadyWritten:
            VStack(alignment: .leading, spacing: 4) {
                Text(field.writtenDisplay ?? "").voice(.title).fixedSize(horizontal: false, vertical: true)
                Text(FormWords.alreadyWrittenNote).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
        case .needsLook:
            Text(FormWords.blurryLine).voice(.body).fixedSize(horizontal: false, vertical: true)
        case .notInPhoto:
            Text(field.missingPageNote ?? FormWords.stateNotInPhoto).voice(.body).fixedSize(horizontal: false, vertical: true)
        case .unknown where field.chooserQuestion != nil && !field.peopleChoices.isEmpty:
            Text(field.chooserQuestion ?? FormWords.whichChild).voice(.strong)
        case .unknown:
            Text(FormWords.noSavedAnswer).voice(.body).fixedSize(horizontal: false, vertical: true)
        case .ready, .check:
            VStack(alignment: .leading, spacing: 4) {
                Text("Write this").voice(.small, Ink.soft)
                Text(field.answer ?? "").voice(.title).fixedSize(horizontal: false, vertical: true)
                if field.state == .check {
                    Text(FormWords.checkBeforeWriting).voice(.small, Ink.amberText)
                }
            }
        }
    }

    @ViewBuilder private var proofSection: some View {
        if let source = field.source {
            VStack(alignment: .leading, spacing: 4) {
                Button {
                    onOpenProof()
                    dismiss()
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(source.displayLine).voice(.smallStrong, Ink.soft)
                        if let detail = source.proofDetail, !detail.isEmpty {
                            Text(detail).voice(.small, Ink.soft)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .disabled(!canOpenProof)

                if source.kind == .people {
                    Text(FormWords.changeDoesNotEditPeople).voice(.small, Ink.soft)
                } else if source.kind == .aboutMe {
                    Text(FormWords.changeDoesNotEditAbout).voice(.small, Ink.soft)
                }
            }
            .padding(12)
            .card(Ink.line)
        }
    }

    @ViewBuilder private var actionsSection: some View {
        VStack(spacing: 8) {
            switch field.state {
            case .locked, .signByHand:
                EmptyView()
            case .ready:
                Button(copiedNow ? FormWords.copied : FormWords.actionCopy) {
                    onCopy(false); copiedNow = true; copyTick += 1
                }
                .buttonStyle(MainButton())
                Button(FormWords.actionEdit) { onEdit(); dismiss() }.buttonStyle(OutlineButton())
                Button(FormWords.actionNotSure) { onNotSure(); dismiss() }.buttonStyle(WordButton(color: Ink.soft))
            case .check:
                Button(copiedNow ? FormWords.copied : FormWords.actionConfirmAndCopy) {
                    onCopy(true); copiedNow = true; copyTick += 1
                }
                .buttonStyle(MainButton())
                Button(FormWords.actionEdit) { onEdit(); dismiss() }.buttonStyle(OutlineButton())
                Button(FormWords.actionNotSure) { onNotSure(); dismiss() }.buttonStyle(WordButton(color: Ink.soft))
            case .unknown where field.chooserQuestion != nil && !field.peopleChoices.isEmpty:
                Button(field.chooserQuestion ?? FormWords.whichChild) { onChoosePerson(); dismiss() }.buttonStyle(MainButton())
                Button(FormWords.actionTypeIt) { onTypeIt(); dismiss() }.buttonStyle(OutlineButton())
            case .unknown:
                Button(FormWords.actionTypeIt) { onTypeIt(); dismiss() }.buttonStyle(MainButton())
            case .needsLook:
                Button(FormWords.actionRetake) { onRetake(); dismiss() }.buttonStyle(MainButton())
                Button(FormWords.actionTypeIt) { onTypeIt(); dismiss() }.buttonStyle(OutlineButton())
            case .alreadyWritten:
                if !field.done {
                    Button(FormWords.actionMarkDone) { onMarkDone(); dismiss() }.buttonStyle(MainButton())
                }
                Button(FormWords.actionEdit) { onEdit(); dismiss() }.buttonStyle(OutlineButton())
            case .notInPhoto:
                EmptyView()
            }
            if field.validationFlag != .none, field.isTranslatable, let onRetry {
                Button(FormWords.actionRetry) { onRetry(); dismiss() }.buttonStyle(OutlineButton())
            }
        }
    }
}

private extension FormCard {
    func shownTitleForDetail(_ field: FormAnswerField) -> String {
        field.shownLabel(showOriginal: showOriginal)
    }
}

/// Edit sheet for a saved or suggested answer. Never edits About me silently: Remember is explicit.
struct FormEditSheet: View {
    let form: FormCard
    let field: FormAnswerField
    let position: Int
    let total: Int
    let temporary: Bool
    let onSave: (String, Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @AccessibilityFocusState private var titleFocused: Bool
    @State private var text: String
    @State private var remember: Bool

    init(form: FormCard, field: FormAnswerField, position: Int, total: Int, temporary: Bool, onSave: @escaping (String, Bool) -> Void) {
        self.form = form
        self.field = field
        self.position = position
        self.total = total
        self.temporary = temporary
        self.onSave = onSave
        _text = State(initialValue: field.answer ?? field.writtenValue ?? "")
        _remember = State(initialValue: false)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Edit answer")
                        .voice(.title)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($titleFocused)
                    Text("Field \(position) of \(total)").voice(.small, Ink.soft)

                    FormStateBadge(field: field)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(field.shownLabel(showOriginal: form.showOriginal)).voice(.strong)
                        if !form.showOriginal, field.hasTranslation {
                            Text(field.originalLabel).voice(.small, Ink.soft)
                        }
                    }

                    LabelledField(
                        label: "Your answer",
                        placeholder: field.shownLabel(showOriginal: form.showOriginal),
                        text: $text,
                        lines: 3,
                        first: true
                    )

                    if let previous = field.answer, !previous.isEmpty {
                        let sourceLine = field.source?.displayLine ?? ""
                        Text(sourceLine.isEmpty ? "Saved before: \(previous)." : "Saved before: \(previous). \(sourceLine).")
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if temporary {
                        Text(FormWords.temporaryNoRemember).voice(.small, Ink.soft)
                    } else {
                        Toggle(isOn: $remember) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(FormWords.rememberNextTime).voice(.strong)
                                Text(FormWords.rememberUpdates(field.shownLabel(showOriginal: false)))
                                    .voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .tint(Ink.button)
                        .frame(minHeight: 44)
                    }

                    ActionPair {
                        Button(FormWords.actionCancel) { dismiss() }.buttonStyle(OutlineButton())
                    } main: {
                        Button(FormWords.actionSaveAndCopy) {
                            let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !value.isEmpty else { return }
                            onSave(value, !temporary && remember)
                            dismiss()
                        }
                        .buttonStyle(MainButton())
                        .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .grounded()
            .navigationTitle("Edit answer")
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(FormWords.actionClose, systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
            }
        }
        .onAppear { Task { @MainActor in titleFocused = true } }
    }
}

/// Teach sheet for typing an answer into an Unknown field with explicit Keep / Not now offer.
struct FormTeachSheet: View {
    let form: FormCard
    let field: FormAnswerField
    let position: Int
    let total: Int
    let temporary: Bool
    let onFinish: (String, Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @AccessibilityFocusState private var titleFocused: Bool
    @State private var text = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(field.shownLabel(showOriginal: form.showOriginal))
                        .voice(.title)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($titleFocused)
                    Text("Field \(position) of \(total)").voice(.small, Ink.soft)

                    FormStateBadge(field: field)

                    if !form.showOriginal, field.hasTranslation {
                        Text(field.originalLabel).voice(.small, Ink.soft)
                    }

                    LabelledField(
                        label: "Your answer",
                        placeholder: field.shownLabel(showOriginal: form.showOriginal),
                        text: $text,
                        lines: 3,
                        first: true
                    )

                    Text(FormWords.typedBefore).voice(.small, Ink.soft)

                    VStack(alignment: .leading, spacing: 6) {
                        Text(FormWords.rememberTitle + "?").voice(.strong)
                        if temporary {
                            Text(FormWords.temporaryNoRemember).voice(.small, Ink.soft)
                        } else {
                            let sample = text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "this answer" : text.trimmingCharacters(in: .whitespacesAndNewlines)
                            Text(FormWords.rememberNew(sample, label: field.shownLabel(showOriginal: false)))
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .padding(12)
                    .card(Ink.line)

                    ActionPair {
                        Button(FormWords.actionNotNow) {
                            let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
                            if !value.isEmpty { onFinish(value, false) }
                            dismiss()
                        }
                        .buttonStyle(OutlineButton())
                    } main: {
                        Button(FormWords.actionKeep) {
                            let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !value.isEmpty else { return }
                            onFinish(value, !temporary)
                            dismiss()
                        }
                        .buttonStyle(MainButton())
                        .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || temporary)
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollDismissesKeyboard(.interactively)
            .grounded()
            .navigationTitle(field.shownLabel(showOriginal: form.showOriginal))
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(FormWords.actionClose, systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
            }
        }
        .onAppear { Task { @MainActor in titleFocused = true } }
    }
}

/// Plain chooser when two or more people match a field (`Which child?`). Never picks by rank or recency.
struct FormPeopleChooserSheet: View {
    let question: String
    let choices: [PersonChoice]
    let onPick: (PersonChoice) -> Void

    @Environment(\.dismiss) private var dismiss
    @AccessibilityFocusState private var titleFocused: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(question)
                        .voice(.title)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($titleFocused)
                    Text("Choose which person this form is for. Caboose does not pick one automatically.")
                        .voice(.small, Ink.soft)
                    VStack(spacing: 0) {
                        ForEach(Array(choices.enumerated()), id: \.element.id) { idx, person in
                            if idx > 0 { Rule() }
                            Button {
                                onPick(person)
                                dismiss()
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(person.name).voice(.strong)
                                    let sub = [person.relation, person.detail.isEmpty ? nil : person.detail].compactMap(\.self).joined(separator: " · ")
                                    if !sub.isEmpty { Text(sub).voice(.small, Ink.soft) }
                                }
                                .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .card(Ink.edge)
                }
                .padding(20)
            }
            .grounded()
            .navigationTitle(question)
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(FormWords.actionClose, systemImage: "xmark") { dismiss() }.tint(Ink.text)
                }
            }
        }
        .onAppear { Task { @MainActor in titleFocused = true } }
    }
}

/// Lamp + state word + optional Handwritten, validation, waiting, or mixed-source pills.
/// Colour never carries state alone.
struct FormStateBadge: View {
    let field: FormAnswerField
    var showSourceTag: Bool = false

    private var lampColor: Color {
        switch field.state {
        case .ready: Ink.green
        case .check, .needsLook, .alreadyWritten: Ink.amber
        case .unknown, .locked, .signByHand, .notInPhoto: Ink.edge
        }
    }

    var body: some View {
        Wrap(gap: 8) {
            HStack(spacing: 6) {
                Lamp(color: lampColor, size: 9)
                Text(field.state.word)
                    .voice(.smallStrong)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let flagWord = field.validationFlag.word {
                Text(flagWord)
                    .voice(.label, Ink.amberText)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Ink.amberFill, in: RoundedRectangle(cornerRadius: 6))
                    .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.amber, lineWidth: 1) }
            }
            if field.translationWaiting {
                Text(FormWords.waitingTag(language: field.printedLanguage))
                    .voice(.label, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.line, lineWidth: 1) }
            }
            if showSourceTag, field.translationSource == .onDevice {
                Text(FormWords.sourceOnDeviceCard)
                    .voice(.label, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.line, lineWidth: 1) }
            } else if showSourceTag, field.translationSource == .server {
                Text(FormWords.sourceServer)
                    .voice(.label, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.line, lineWidth: 1) }
            }
            if field.handwrittenLabel {
                Text(FormWords.handwrittenTag)
                    .voice(.label, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.line, lineWidth: 1) }
            }
        }
    }
}

import PhotosUI
import SwiftUI
#if canImport(Translation)
@preconcurrency import Translation
#endif
import UniformTypeIdentifiers

/// Route payload for pushing the field-by-field form review page inside a chat's navigation stack.
struct FormPlace: Hashable {
    let chat: ChatModel
    let entryId: UUID
}

/// Full field-by-field review page for a paper or PDF form (#461).
/// Uses a split photo+cards layout in landscape / windows >= 600 pt when text size allows,
/// and folds each crop into its card on narrow screens or at largest text.
struct FormReviewPage: View {
    @Bindable var chat: ChatModel
    let entryId: UUID

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @AccessibilityFocusState private var focusedField: UUID?

    @State private var selectedFieldId: UUID?
    @State private var activeSheet: ActiveSheet?
    @State private var pendingSheet: ActiveSheet?
    @State private var pendingRetake: UUID?
    @State private var pendingAboutThing: UUID?
    @State private var pendingPeopleRoute: PeoplePlace?
    @State private var pendingFormRoute: FormPlace?
    @State private var openAboutThing: UUID?
    @State private var replacingPageNumber: Int?
    @State private var showAddChoices = false
    @State private var showCamera = false
    @State private var cameraOff = false
    @State private var showPhotos = false
    @State private var photoPicks: [PhotosPickerItem] = []
    @State private var showPdf = false
    @State private var retakeFieldId: UUID?
    @State private var showRetakeCamera = false
    @State private var showModelPicker = false
    @State private var exportPdf: ExportedPdf?
    @State private var showExporter = false
    @State private var savedBanner: String?
    @State private var shareUrl: ShareItem?
    @State private var copiedFieldId: UUID?
    @State private var copyTick = 0
    @State private var packDownloadPair: FormPackDownloadModifier.Pair?

    private enum ActiveSheet: Identifiable {
        case detail(UUID), edit(UUID), teach(UUID), chooser(UUID)
        var id: String {
            switch self {
            case .detail(let id): "detail-\(id)"
            case .edit(let id): "edit-\(id)"
            case .teach(let id): "teach-\(id)"
            case .chooser(let id): "chooser-\(id)"
            }
        }
    }

    private nonisolated struct ExportedPdf: FileDocument {
        static let readableContentTypes: [UTType] = [.pdf]
        let data: Data
        let fileName: String
        let url: URL
        init(data: Data, fileName: String, url: URL) {
            self.data = data; self.fileName = fileName; self.url = url
        }
        init(configuration: ReadConfiguration) throws { throw CocoaError(.fileReadUnsupportedScheme) }
        func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: data) }
    }

    private struct ShareItem: Identifiable { let id = UUID(), url: URL }

    private var entry: Entry? { chat.entries.first { $0.id == entryId } }
    private var form: FormCard? { entry?.form }

    var body: some View {
        Group {
            if let entry, let form {
                presented(entry: entry, form: form)
            } else {
                Text("This form is no longer in the chat.")
                    .voice(.body, Ink.soft)
                    .padding(24)
            }
        }
        .grounded()
    }

    private func presented(entry: Entry, form: FormCard) -> some View {
        photoAttached(entry: entry, form: form)
            .onDisappear {
                FormPdf.clearExports()
                if form.temporary, let dir = chat.store.exportDir("forms-export") { try? FileManager.default.removeItem(at: dir) }
                savedBanner = nil
                exportPdf = nil
            }
            .task(id: copyTick) {
                guard copyTick > 0 else { return }
                if (try? await Task.sleep(for: .seconds(2))) != nil, !Task.isCancelled { copiedFieldId = nil }
            }
            .task(id: app.settings.language) {
                chat.syncFormLanguage(entry)
            }
            .modifier(FormPackDownloadModifier(pair: $packDownloadPair) {
                chat.onFormPackPrepared(entry)
            })
            .navigationTitle(form.title)
            .toolbarTitleDisplayMode(.inline)
            .toolbar {
                if form.fields.contains(where: \.hasTranslation) {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(form.showOriginal ? FormWords.actionShowTranslation : FormWords.actionShowOriginal) {
                            chat.toggleFormOriginal(entry)
                        }
                        .tint(Ink.text)
                    }
                }
            }
    }

    private func photoAttached(entry: Entry, form: FormCard) -> some View {
        cameraAttached(entry: entry, form: form)
            .background {
                Color.clear.photosPicker(
                    isPresented: $showPhotos,
                    selection: $photoPicks,
                    maxSelectionCount: replacingPageNumber != nil ? 1 : max(1, FormCard.maxPages - form.pages.count),
                    selectionBehavior: .ordered,
                    matching: .images
                )
            }
            .onChange(of: photoPicks) { _, picks in
                guard !picks.isEmpty else { return }
                let target = replacingPageNumber
                replacingPageNumber = nil
                photoPicks = []
                Task {
                    var loaded: [Data] = []
                    for p in picks {
                        if let d = try? await p.loadTransferable(type: Data.self) { loaded.append(d) }
                    }
                    if !loaded.isEmpty { chat.addFormPaperPage(entry, photos: loaded, replacingPage: target) }
                }
            }
            .background {
                Color.clear.fileImporter(isPresented: $showPdf, allowedContentTypes: [.pdf]) { res in
                    let target = replacingPageNumber
                    replacingPageNumber = nil
                    guard case .success(let u) = res else { return }
                    let open = u.startAccessingSecurityScopedResource()
                    defer { if open { u.stopAccessingSecurityScopedResource() } }
                    if let d = try? Data(contentsOf: u) { chat.addFormPaperPage(entry, pdf: d, replacingPage: target) }
                }
            }
    }

    private func cameraAttached(entry: Entry, form: FormCard) -> some View {
        exportAttached(entry: entry, form: form)
            .background {
                Color.clear.modifier(PageCamera(open: $showCamera, take: { count, make in
                    let target = replacingPageNumber
                    replacingPageNumber = nil
                    chat.addFormPaperPage(entry, pages: count, replacingPage: target, make)
                }, failed: {}, refused: $cameraOff))
            }
            .background {
                Color.clear.modifier(PageCamera(open: $showRetakeCamera, take: { count, make in
                    guard count > 0, let fid = retakeFieldId, let data = make(0).jpegData(compressionQuality: 0.9) else { return }
                    chat.retakeFormAnswerField(entry, fieldId: fid, image: data)
                }, failed: {}, refused: $cameraOff))
            }
    }

    private func exportAttached(entry: Entry, form: FormCard) -> some View {
        modelAttached(entry: entry, form: form)
            .background {
                Color.clear.fileExporter(
                    isPresented: $showExporter,
                    document: exportPdf,
                    contentType: .pdf,
                    defaultFilename: exportPdf?.fileName
                ) { result in
                    switch result {
                    case .success:
                        savedBanner = FormWords.saved
                        AccessibilityNotification.Announcement(FormWords.saved).post()
                    case .failure:
                        savedBanner = FormWords.saveFailed
                        AccessibilityNotification.Announcement(FormWords.saveFailed).post()
                    }
                }
            }
            .background {
                Color.clear.choices($showAddChoices, FormWords.actionAddPage, note: FormWords.maxPagesNote) {
                    (PageCamera.there ? [Choice(label: FormWords.takePhoto, icon: "camera") { cameraOff = false; showCamera = true }] : [])
                        + [
                            Choice(label: FormWords.pickPhotos, icon: "photo.on.rectangle") { showPhotos = true },
                            Choice(label: FormWords.pickPdf, icon: "doc") { showPdf = true },
                        ]
                }
            }
    }

    private func modelAttached(entry: Entry, form: FormCard) -> some View {
        sheetAttached(entry: entry, form: form)
            .background {
                Color.clear.sheetUnderLock(isPresented: $showModelPicker, onDismiss: {
                    let chatServer = app.settings.of(.chat)
                    let resolved = ModelRoles.resolve(
                        .extract,
                        in: app.list,
                        chatModel: app.model(.chat),
                        server: chatServer,
                        userMappings: app.settings.roleMappings(for: chatServer)
                    )
                    if form.serverState == .noModel, app.ready, !resolved.model.isEmpty {
                        chat.retryForm(entry)
                    }
                }) {
                    NavigationStack {
                        ModelPicker(job: .chat)
                            .toolbar {
                                ToolbarItem(placement: .cancellationAction) {
                                    Button(FormWords.actionClose, systemImage: "xmark") { showModelPicker = false }.tint(Ink.text)
                                }
                            }
                    }
                }
            }
            .background {
                Color.clear.sheetUnderLock(item: $shareUrl, when: .closes) { item in
                    SystemShare(items: [item.url]).ignoresSafeArea()
                }
            }
            .background {
                Color.clear.aboutThing($openAboutThing, $chat.aboutBack)
            }
    }

    private func sheetAttached(entry: Entry, form: FormCard) -> some View {
        corePage(entry: entry, form: form)
            .sheetUnderLock(item: $activeSheet, onDismiss: {
                if let next = pendingSheet {
                    pendingSheet = nil
                    activeSheet = next
                } else if let fid = pendingRetake {
                    pendingRetake = nil
                    retakeFieldId = fid
                    showRetakeCamera = true
                } else if let id = pendingAboutThing {
                    pendingAboutThing = nil
                    openAboutThing = id
                } else if let route = pendingPeopleRoute {
                    pendingPeopleRoute = nil
                    router.path.append(.people(route))
                } else if let formRoute = pendingFormRoute {
                    pendingFormRoute = nil
                    router.path.append(.form(formRoute))
                } else if let sel = selectedFieldId {
                    focusedField = sel
                }
            }) { sheet in
                sheetContent(sheet, entry: entry, form: form)
            }
    }

    private func corePage(entry: Entry, form: FormCard) -> some View {
        GeometryReader { geo in
            let isSplit = geo.size.width >= 600 && !type.isAccessibilitySize
            if isSplit {
                HStack(spacing: 0) {
                    FormSplitPhotoPane(
                        store: chat.store,
                        form: form,
                        selectedFieldId: selectedFieldId ?? form.fields.first?.id
                    )
                    .frame(width: max(260, geo.size.width * 0.44))
                    .background(Ink.surface)
                    Rectangle().fill(Ink.line).frame(width: 1)
                    fieldsScroll(entry: entry, form: form, compactSplit: true)
                        .frame(maxWidth: .infinity)
                }
            } else {
                fieldsScroll(entry: entry, form: form, compactSplit: false)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            bottomBar(entry: entry, form: form)
        }
        .overlay(alignment: .top) {
            AboutSaid(back: $chat.aboutBack)
        }
    }

    private func fieldsScroll(entry: Entry, form: FormCard, compactSplit: Bool) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    headerSection(form)

                    if let split = form.splitPrompt {
                        FormSplitBanner(prompt: split, onSplit: {
                            chat.splitForm(entry)
                        }, onKeepOne: {
                            chat.keepBatchAsOne(entry)
                        })
                    }

                    statusBanners(entry: entry, form: form)

                    ForEach(form.missingPages, id: \.self) { missing in
                        FormMissingPageBanner(missingPage: missing, totalPages: form.pageCount) {
                            replacingPageNumber = nil
                            showAddChoices = true
                        }
                    }

                    ForEach(form.failedPages) { failed in
                        FormFailedPageBanner(page: failed.number) {
                            chat.retryFormPaperPage(entry, page: failed.number) {
                                replacingPageNumber = failed.number
                                showAddChoices = true
                            }
                        }
                    }

                    if form.serverState == .phoneOnly {
                        HStack(spacing: 8) {
                            Text(FormWords.phoneReadHeader(form.fields.count))
                                .voice(.smallStrong, Ink.soft)
                            Spacer(minLength: 8)
                            Button(FormWords.actionTryAgain) { chat.retryForm(entry) }
                                .buttonStyle(WordButton(color: Ink.soft))
                        }
                    } else if form.serverState == .offline || form.serverState == .noModel {
                        Text(FormWords.phoneReadHeader(form.fields.count))
                            .voice(.smallStrong, Ink.soft)
                    }

                    let handsCount = form.counts.locked + form.counts.signatures
                    if handsCount > 0, let firstHands = form.fields.first(where: { $0.state == .locked || $0.state == .signByHand }) {
                        Button {
                            withAnimation { proxy.scrollTo(firstHands.id, anchor: .top) }
                            selectedFieldId = firstHands.id
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(FormWords.twoInHandsLine(handsCount, names: form.handsOnlySummary)).voice(.strong)
                                if !form.handsOnlySummary.isEmpty {
                                    Text(form.handsOnlySummary).voice(.small, Ink.soft)
                                }
                            }
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                            .padding(14)
                            .card(Ink.line)
                        }
                        .buttonStyle(.plain)
                    }

                    let total = form.fields.count
                    ForEach(Array(form.fields.enumerated()), id: \.element.id) { idx, field in
                        FormAnswerFieldCardView(
                            store: chat.store,
                            form: form,
                            field: field,
                            index: idx + 1,
                            total: total,
                            showCropInline: !compactSplit || type.isAccessibilitySize,
                            isFocused: selectedFieldId == field.id,
                            isCopied: copiedFieldId == field.id,
                            onTapCard: {
                                selectedFieldId = field.id
                                activeSheet = .detail(field.id)
                            },
                            onCopy: { confirm in
                                selectedFieldId = field.id
                                if chat.copyFormAnswerField(entry, fieldId: field.id, confirm: confirm) != nil {
                                    copiedFieldId = field.id
                                    copyTick += 1
                                }
                            },
                            onEdit: {
                                selectedFieldId = field.id
                                activeSheet = .edit(field.id)
                            },
                            onNotSure: {
                                selectedFieldId = field.id
                                chat.dismissFormAnswerField(entry, fieldId: field.id)
                            },
                            onTypeIt: {
                                selectedFieldId = field.id
                                activeSheet = .teach(field.id)
                            },
                            onRetake: {
                                selectedFieldId = field.id
                                retakeFieldId = field.id
                                showRetakeCamera = true
                            },
                            onMarkDone: {
                                selectedFieldId = field.id
                                chat.markFormAnswerFieldDone(entry, fieldId: field.id)
                            },
                            onChoosePerson: {
                                selectedFieldId = field.id
                                activeSheet = .chooser(field.id)
                            },
                            onAddPage: {
                                replacingPageNumber = nil
                                showAddChoices = true
                            },
                            onRetry: {
                                selectedFieldId = field.id
                                chat.retryFormField(entry, fieldId: field.id)
                            }
                        )
                        .id(field.id)
                        .accessibilityFocused($focusedField, equals: field.id)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
            }
        }
    }

    @ViewBuilder private func statusBanners(entry: Entry, form: FormCard) -> some View {
        let isTranslating = form.translationStatus == .translating || chat.formTranslatingEntryId == entry.id
        if isTranslating {
            let fallbackTotal = max(1, form.translatableFields.count)
            let progress = (chat.formTranslatingEntryId == entry.id ? chat.formProgress : nil)
                ?? FormTranslateProgress(
                    completedBatches: 0,
                    totalBatches: max(1, (fallbackTotal + FormTranslate.maxBatchSize - 1) / FormTranslate.maxBatchSize),
                    doneLabels: form.translatedCount,
                    totalLabels: fallbackTotal,
                    isRetry: false
                )
            FormTranslationProgressBanner(progress: progress) {
                chat.cancelFormTranslation(entry)
            }
        } else if form.translationStatus == .cancelled {
            FormTranslationStoppedBanner(
                kept: form.translatedCount,
                total: form.translatableFields.count,
                onTranslateAgain: { chat.translateAgain(entry) }
            )
        } else if form.serverState == .truncated {
            FormTruncatedBanner(
                kept: form.translatedCount,
                total: form.translatableFields.count,
                onTranslateAgain: { chat.translateAgain(entry) }
            )
        } else if form.serverState == .offline {
            FormServerBanner(
                form: form,
                isNoModel: false,
                onTryAgain: { chat.retryForm(entry) },
                onUsePhoneRead: { chat.useFormPhoneRead(entry) },
                onChooseModel: { showModelPicker = true }
            )
        } else if form.serverState == .noModel {
            FormServerBanner(
                form: form,
                isNoModel: true,
                onTryAgain: { chat.retryForm(entry) },
                onUsePhoneRead: { chat.useFormPhoneRead(entry) },
                onChooseModel: { showModelPicker = true }
            )
        } else if form.serverState == .ok, form.missingTranslationCount > 0 {
            FormMissingLabelsBanner(count: form.missingTranslationCount) {
                chat.translateAgain(entry)
            }
        }

        if app.settings.onDeviceFormTranslation, let packLang = form.packPromptLanguage, !packLang.isEmpty {
            FormPackPromptBanner(
                language: packLang,
                onGetPack: {
                    if let src = FormOnDeviceLanguage.code(for: packLang),
                       let dst = FormOnDeviceLanguage.code(for: form.setLanguage),
                       src != dst {
                        packDownloadPair = FormPackDownloadModifier.Pair(sourceCode: src, targetCode: dst)
                    }
                },
                onNotNow: {
                    chat.declineFormPack(entry, language: packLang)
                }
            )
        }
    }

    private func headerSection(_ form: FormCard) -> some View {
        let totalTranslatable = form.translatableFields.count
        let doneTranslatable = form.translatedCount
        return VStack(alignment: .leading, spacing: 8) {
            // Headings stop growing before body does at largest text sizes.
            VStack(alignment: .leading, spacing: 4) {
                Text(form.title.uppercased())
                    .voice(.display(30))
                    .dynamicTypeSize(...DynamicTypeSize.accessibility2)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityLabel(form.title)
                    .accessibilityAddTraits(.isHeader)
                Text(FormWords.sourceLine(kind: form.sourceKind, pages: form.pageCount))
                    .voice(.small, Ink.soft)
                Text(headerSubtitle(form, done: doneTranslatable, total: totalTranslatable))
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if form.temporary {
                Text(FormWords.tempChatBeforeRead).voice(.small, Ink.amberText)
            }
            if (form.serverState == .offline || form.serverState == .noModel || form.serverState == .phoneOnly) && form.fields.contains(where: { !$0.hasTranslation }) {
                Text(FormWords.translationWaiting).voice(.small, Ink.soft)
            }
            FormCountsBar(counts: form.counts)
            Rule(heavy: true)
        }
    }

    private func headerSubtitle(_ form: FormCard, done: Int, total: Int) -> String {
        if form.serverState == .truncated, total > 0 {
            return FormWords.savedLabelsHeader(done, total: total)
        }
        switch form.headerTranslationSource {
        case .onDevice:
            return FormWords.onDeviceNote
        case .mixed:
            return "\(FormWords.sourceMixed)."
        case .server:
            if form.missingTranslationCount > 0, total > 0 {
                return "\(FormWords.sourceServer) · \(FormWords.headerTranslatedProgress(done, total: total))"
            }
            return form.subtitle.isEmpty ? "\(FormWords.sourceServer)." : "\(form.subtitle). \(FormWords.sourceServer)."
        case .none:
            return FormWords.printedOrderSummary(subtitle: form.subtitle, total: form.fields.count)
        }
    }

    private func bottomBar(entry: Entry, form: FormCard) -> some View {
        let readyCount = form.counts.ready
        let canSave = form.copiedOrConfirmedAny && !form.pdfFields.isEmpty
        return VStack(alignment: .leading, spacing: 8) {
            if let savedBanner {
                HStack(spacing: 8) {
                    Lamp(color: savedBanner == FormWords.saved ? Ink.green : Ink.red)
                    Text(savedBanner).voice(.small, Ink.soft)
                    Spacer(minLength: 8)
                    if savedBanner == FormWords.saved, let url = exportPdf?.url {
                        Button(FormWords.actionShare) { shareUrl = ShareItem(url: url) }
                            .buttonStyle(WordButton(color: Ink.text))
                    }
                }
            } else if !canSave {
                Text(FormWords.copyFirstHint).voice(.small, Ink.soft)
            }

            ActionPair {
                Button(FormWords.actionSaveFilledCopy) {
                    Task {
                        if let made = await chat.makeFilledCopyPdf(entry) {
                            exportPdf = ExportedPdf(data: made.data, fileName: made.fileName, url: made.url)
                            showExporter = true
                        }
                    }
                }
                .buttonStyle(OutlineButton())
                .disabled(!canSave)
            } main: {
                Button(FormWords.actionCopyReadyCount(readyCount)) {
                    _ = chat.copyAllReady(entry)
                }
                .buttonStyle(MainButton())
                .disabled(readyCount == 0)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(Ink.ground.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) { Rule() }
    }

    @ViewBuilder private func sheetContent(_ sheet: ActiveSheet, entry: Entry, form: FormCard) -> some View {
        switch sheet {
        case .detail(let fid):
            if let idx = form.fields.firstIndex(where: { $0.id == fid }) {
                let field = form.fields[idx]
                let proofTarget: (() -> Void)? = {
                    guard let source = field.source else { return nil }
                    switch source.kind {
                    case .people:
                        if let pid = source.personId, let route = chat.peopleRoute(for: pid) {
                            return { pendingPeopleRoute = route }
                        }
                    case .aboutMe:
                        if let mid = source.memoryId, app.memories.all.contains(where: { $0.id == mid }) {
                            return { pendingAboutThing = mid }
                        }
                    case .earlierForm:
                        if let formId = source.entryId, let target = chat.earlierFormTarget(for: formId) {
                            return { pendingFormRoute = FormPlace(chat: router.model(target.chat), entryId: target.entryId) }
                        }
                    case .typed, .handwritten:
                        break
                    }
                    return nil
                }()
                FormDetailSheet(
                    store: chat.store,
                    form: form,
                    field: field,
                    position: idx + 1,
                    total: form.fields.count,
                    canOpenProof: proofTarget != nil,
                    onToggleOriginal: { chat.toggleFormOriginal(entry) },
                    onCopy: { confirm in _ = chat.copyFormAnswerField(entry, fieldId: fid, confirm: confirm) },
                    onEdit: { pendingSheet = .edit(fid) },
                    onNotSure: { chat.dismissFormAnswerField(entry, fieldId: fid) },
                    onTypeIt: { pendingSheet = .teach(fid) },
                    onRetake: { pendingRetake = fid },
                    onMarkDone: { chat.markFormAnswerFieldDone(entry, fieldId: fid) },
                    onChoosePerson: { pendingSheet = .chooser(fid) },
                    onOpenProof: { proofTarget?() },
                    onRetry: { chat.retryFormField(entry, fieldId: fid) }
                )
            }
        case .edit(let fid):
            if let idx = form.fields.firstIndex(where: { $0.id == fid }) {
                FormEditSheet(
                    form: form,
                    field: form.fields[idx],
                    position: idx + 1,
                    total: form.fields.count,
                    temporary: form.temporary,
                    onSave: { value, remember in
                        chat.saveFormEdit(entry, fieldId: fid, answer: value, remember: remember, copyAfter: true)
                    }
                )
            }
        case .teach(let fid):
            if let idx = form.fields.firstIndex(where: { $0.id == fid }) {
                FormTeachSheet(
                    form: form,
                    field: form.fields[idx],
                    position: idx + 1,
                    total: form.fields.count,
                    temporary: form.temporary,
                    onFinish: { value, keep in
                        chat.teachFormAnswer(entry, fieldId: fid, answer: value, keep: keep)
                    }
                )
            }
        case .chooser(let fid):
            if let field = form.fields.first(where: { $0.id == fid }) {
                FormPeopleChooserSheet(
                    question: field.chooserQuestion ?? FormWords.whichChild,
                    choices: field.peopleChoices,
                    onPick: { choice in
                        chat.pickFormPerson(entry, fieldId: fid, choice: choice)
                    }
                )
            }
        }
    }
}

/// One field card in printed order: crop, state lamp+word, label/original, answer, source/date, max 3 actions.
struct FormAnswerFieldCardView: View {
    let store: Store
    let form: FormCard
    let field: FormAnswerField
    let index: Int
    let total: Int
    let showCropInline: Bool
    let isFocused: Bool
    let isCopied: Bool

    let onTapCard: () -> Void
    let onCopy: (Bool) -> Void
    let onEdit: () -> Void
    let onNotSure: () -> Void
    let onTypeIt: () -> Void
    let onRetake: () -> Void
    let onMarkDone: () -> Void
    let onChoosePerson: () -> Void
    let onAddPage: () -> Void
    var onRetry: () -> Void = {}

    @Environment(\.dynamicTypeSize) private var type

    private var borderColor: Color {
        if isFocused { return Ink.amber }
        if field.state == .check || field.state == .needsLook || field.validationFlag != .none { return Ink.amber }
        return Ink.line
    }
    private var borderWidth: CGFloat { isFocused ? 3 : 2 }
    private var showRetryAction: Bool {
        field.validationFlag != .none
            && field.isTranslatable
            && (form.serverState == .ok || form.serverState == .truncated || form.headerTranslationSource == .onDevice)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            // Summary stop for VoiceOver; actions below stay separate buttons.
            Button(action: onTapCard) {
                VStack(alignment: .leading, spacing: 10) {
                    if showCropInline {
                        FormCropView(store: store, field: field, height: type.isAccessibilitySize ? 92 : 68)
                    }

                    FormStateBadge(field: field, showSourceTag: form.hasMixedTranslationSources)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(field.shownLabel(showOriginal: form.showOriginal))
                            .voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                        if !form.showOriginal, field.hasTranslation {
                            Text(field.originalLabel)
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        } else if field.translationWaiting {
                            Text(FormWords.waitingTag(language: field.printedLanguage))
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        } else if form.serverState == .offline || form.serverState == .noModel || form.serverState == .phoneOnly {
                            let langName = FormWords.languageName(field.printedLanguage)
                            let tag = FormRules.normalized(field.printedLanguage) == FormRules.normalized(form.setLanguage)
                                ? "\(langName) · \(FormWords.setLanguageTag)"
                                : "\(langName.isEmpty ? "Original" : langName) · \(FormWords.notTranslatedTag)"
                            Text(tag).voice(.small, Ink.soft)
                        }
                        if let note = field.validationNote, !note.isEmpty {
                            Text(note)
                                .voice(.small, Ink.amberText)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }

                    answerBody
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(field.spokenSummary(index: index, total: total, showOriginal: form.showOriginal, showSourceTag: form.hasMixedTranslationSources))
            .accessibilityHint("Opens field details")

            actionsRow
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(borderColor, lineWidth: borderWidth) }
        .accessibilityElement(children: .contain)
    }

    @ViewBuilder private var answerBody: some View {
        switch field.state {
        case .locked:
            VStack(alignment: .leading, spacing: 2) {
                if form.translationStatus == .translating {
                    Text(FormWords.notSentToTranslate).voice(.small, Ink.soft)
                }
                Text(FormWords.lockedExplanation(kind: field.lockedKind ?? .idNumber))
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        case .signByHand:
            VStack(alignment: .leading, spacing: 2) {
                if form.translationStatus == .translating {
                    Text(FormWords.notSentToTranslate).voice(.small, Ink.soft)
                }
                Text(FormWords.signatureExplanation)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        case .alreadyWritten:
            VStack(alignment: .leading, spacing: 2) {
                Text(field.writtenDisplay ?? "").voice(.body).fixedSize(horizontal: false, vertical: true)
                Text(field.done ? "Checked" : FormWords.alreadyWrittenNote)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
        case .needsLook:
            Text(FormWords.blurryLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        case .notInPhoto:
            Text(field.missingPageNote ?? FormWords.stateNotInPhoto)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
        case .unknown where field.chooserQuestion != nil && !field.peopleChoices.isEmpty:
            Text(field.chooserQuestion ?? FormWords.whichChild).voice(.body)
        case .unknown:
            Text(FormWords.noSavedAnswer).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        case .ready, .check:
            VStack(alignment: .leading, spacing: 2) {
                Text(field.answer ?? "").voice(.body).fixedSize(horizontal: false, vertical: true)
                if field.state == .check {
                    Text(FormWords.checkBeforeWriting).voice(.small, Ink.amberText)
                }
                if let source = field.source {
                    Text(source.displayLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }

    /// At most 3 actions per card; stacked full width with main first at largest text.
    /// When a field is flagged, `Retry` sits inside this same row without adding extra rows.
    @ViewBuilder private var actionsRow: some View {
        switch field.state {
        case .locked, .signByHand:
            EmptyView()
        case .ready:
            cardActions(
                mainTitle: isCopied ? FormWords.copied : FormWords.actionCopy,
                mainAction: { onCopy(false) },
                secondTitle: FormWords.actionEdit,
                secondAction: onEdit,
                quietTitle: showRetryAction ? FormWords.actionRetry : FormWords.actionNotSure,
                quietAction: showRetryAction ? onRetry : onNotSure
            )
        case .check:
            cardActions(
                mainTitle: isCopied ? FormWords.copied : FormWords.actionConfirmAndCopy,
                mainAction: { onCopy(true) },
                secondTitle: FormWords.actionEdit,
                secondAction: onEdit,
                quietTitle: showRetryAction ? FormWords.actionRetry : FormWords.actionNotSure,
                quietAction: showRetryAction ? onRetry : onNotSure
            )
        case .unknown where field.chooserQuestion != nil && !field.peopleChoices.isEmpty:
            cardActions(
                mainTitle: field.chooserQuestion ?? FormWords.whichChild,
                mainAction: onChoosePerson,
                secondTitle: FormWords.actionTypeIt,
                secondAction: onTypeIt,
                quietTitle: showRetryAction ? FormWords.actionRetry : nil,
                quietAction: showRetryAction ? onRetry : nil
            )
        case .unknown:
            if showRetryAction {
                calmTwoActions(
                    firstTitle: FormWords.actionTypeIt,
                    firstAction: onTypeIt,
                    secondTitle: FormWords.actionRetry,
                    secondAction: onRetry
                )
            } else {
                Button(FormWords.actionTypeIt, action: onTypeIt).buttonStyle(OutlineButton())
            }
        case .needsLook:
            cardActions(
                mainTitle: FormWords.actionRetake,
                mainAction: onRetake,
                secondTitle: FormWords.actionTypeIt,
                secondAction: onTypeIt,
                quietTitle: showRetryAction ? FormWords.actionRetry : nil,
                quietAction: showRetryAction ? onRetry : nil
            )
        case .alreadyWritten:
            if field.done {
                if showRetryAction {
                    calmTwoActions(
                        firstTitle: FormWords.actionEdit,
                        firstAction: onEdit,
                        secondTitle: FormWords.actionRetry,
                        secondAction: onRetry
                    )
                } else {
                    Button(FormWords.actionEdit, action: onEdit).buttonStyle(OutlineButton())
                }
            } else {
                cardActions(
                    mainTitle: FormWords.actionMarkDone,
                    mainAction: onMarkDone,
                    secondTitle: FormWords.actionEdit,
                    secondAction: onEdit,
                    quietTitle: showRetryAction ? FormWords.actionRetry : nil,
                    quietAction: showRetryAction ? onRetry : nil
                )
            }
        case .notInPhoto:
            if !form.missingPages.isEmpty {
                Button(FormWords.actionAddPage, action: onAddPage).buttonStyle(OutlineButton())
            }
        }
    }

    @ViewBuilder private func calmTwoActions(
        firstTitle: String,
        firstAction: @escaping () -> Void,
        secondTitle: String,
        secondAction: @escaping () -> Void
    ) -> some View {
        if type.isAccessibilitySize {
            VStack(spacing: 8) {
                Button(firstTitle, action: firstAction).buttonStyle(OutlineButton())
                Button(secondTitle, action: secondAction)
                    .buttonStyle(OutlineButton())
            }
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    Button(firstTitle, action: firstAction).buttonStyle(OutlineButton())
                    Button(secondTitle, action: secondAction).buttonStyle(WordButton(color: Ink.text))
                        .frame(minHeight: 44)
                }
                VStack(spacing: 8) {
                    Button(firstTitle, action: firstAction).buttonStyle(OutlineButton())
                    Button(secondTitle, action: secondAction).buttonStyle(OutlineButton())
                }
            }
        }
    }

    @ViewBuilder private func cardActions(
        mainTitle: String,
        mainAction: @escaping () -> Void,
        secondTitle: String,
        secondAction: @escaping () -> Void,
        quietTitle: String?,
        quietAction: (() -> Void)?
    ) -> some View {
        if type.isAccessibilitySize {
            VStack(spacing: 8) {
                Button(mainTitle, action: mainAction).buttonStyle(MainButton())
                Button(secondTitle, action: secondAction).buttonStyle(OutlineButton())
                if let quietTitle, let quietAction {
                    Button(quietTitle, action: quietAction)
                        .buttonStyle(WordButton(color: Ink.soft))
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
            }
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    Button(mainTitle, action: mainAction).buttonStyle(MainButton())
                    Button(secondTitle, action: secondAction).buttonStyle(OutlineButton())
                    if let quietTitle, let quietAction {
                        Button(quietTitle, action: quietAction).buttonStyle(WordButton(color: Ink.soft))
                    }
                }
                VStack(spacing: 8) {
                    Button(mainTitle, action: mainAction).buttonStyle(MainButton())
                    Button(secondTitle, action: secondAction).buttonStyle(OutlineButton())
                    if let quietTitle, let quietAction {
                        Button(quietTitle, action: quietAction)
                            .buttonStyle(WordButton(color: Ink.soft))
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                }
            }
        }
    }
}

/// Left pane for landscape / window >= 600 pt showing the active page with 3 px amber field outline.
private struct FormSplitPhotoPane: View {
    let store: Store
    let form: FormCard
    let selectedFieldId: UUID?
    @State private var image: UIImage?

    private var activeField: FormAnswerField? { form.fields.first { $0.id == selectedFieldId } ?? form.fields.first }
    private var activePage: FormPaperPage? {
        let num = activeField?.page ?? form.pages.first?.number ?? 1
        return form.pages.first { $0.number == num }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let activePage {
                Text("Page \(activePage.number) of \(form.pageCount)").voice(.smallStrong, Ink.soft)
            }
            GeometryReader { geo in
                ZStack {
                    if let image {
                        let fit = fitRect(image: image.size, in: geo.size)
                        Image(uiImage: image)
                            .resizable()
                            .scaledToFit()
                            .frame(width: fit.width, height: fit.height)
                            .position(x: fit.midX, y: fit.midY)
                            .accessibilityLabel("Form page \(activePage?.number ?? 1)")
                        if let field = activeField, field.state != .locked, let box = field.cropBox {
                            let r = CGRect(
                                x: fit.minX + box.x * fit.width,
                                y: fit.minY + box.y * fit.height,
                                width: max(16, box.width * fit.width),
                                height: max(14, box.height * fit.height)
                            )
                            RoundedRectangle(cornerRadius: 4)
                                .strokeBorder(Ink.amber, lineWidth: 3)
                                .frame(width: r.width, height: r.height)
                                .position(x: r.midX, y: r.midY)
                                .accessibilityHidden(true)
                        }
                    } else {
                        RoundedRectangle(cornerRadius: 12)
                            .fill(Ink.raised)
                            .overlay { Text("Form preview").voice(.small, Ink.soft) }
                    }
                }
            }
        }
        .padding(14)
        .task(id: activePage?.file) {
            guard let file = activePage?.file else { image = nil; return }
            image = await Pictures.load(store.media.appending(path: file), most: 1600)
        }
    }

    private func fitRect(image: CGSize, in container: CGSize) -> CGRect {
        guard image.width > 0, image.height > 0 else { return CGRect(origin: .zero, size: container) }
        let scale = min(container.width / image.width, container.height / image.height)
        let w = image.width * scale
        let h = image.height * scale
        return CGRect(x: (container.width - w) / 2, y: (container.height - h) / 2, width: w, height: h)
    }
}

private struct FormMissingPageBanner: View {
    let missingPage: Int
    let totalPages: Int
    let onAddPage: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                VStack(alignment: .leading, spacing: 2) {
                    Text(FormWords.missingPageBanner(missing: missingPage, total: totalPages)).voice(.strong)
                    Text(FormWords.missingPageSub).voice(.small, Ink.soft)
                }
            }
            Button(FormWords.actionAddPage, action: onAddPage).buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber, fill: Ink.amberFill)
    }
}

private struct FormFailedPageBanner: View {
    let page: Int
    let onRetry: () -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                Text(FormWords.failedPageLine(page)).voice(.body)
            }
            Button(FormWords.actionReadThatPageAgain, action: onRetry).buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber, fill: Ink.amberFill)
    }
}

private struct FormServerBanner: View {
    let form: FormCard
    let isNoModel: Bool
    let onTryAgain: () -> Void
    let onUsePhoneRead: () -> Void
    let onChooseModel: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                VStack(alignment: .leading, spacing: 4) {
                    Text(isNoModel ? FormWords.noModelTitle : FormWords.serverAway(language: form.language))
                        .voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    if isNoModel {
                        Text(FormWords.noModelBody(language: form.language))
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            if isNoModel {
                Button(FormWords.actionChooseModel, action: onChooseModel).buttonStyle(MainButton())
            } else {
                ActionPair {
                    Button(FormWords.actionUsePhoneRead, action: onUsePhoneRead).buttonStyle(OutlineButton())
                } main: {
                    Button(FormWords.actionTryAgain, action: onTryAgain).buttonStyle(MainButton())
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber, fill: Ink.amberFill)
    }
}

private struct FormSplitBanner: View {
    let prompt: FormSplitPrompt
    let onSplit: () -> Void
    let onKeepOne: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                Text(FormWords.splitQuestion).voice(.strong)
            }
            Text("\(prompt.firstTitle) / \(prompt.secondTitle)").voice(.small, Ink.soft)
            ActionPair {
                Button(FormWords.splitKeepOne, action: onKeepOne).buttonStyle(OutlineButton())
            } main: {
                Button(FormWords.splitConfirm, action: onSplit).buttonStyle(MainButton())
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber, fill: Ink.amberFill)
    }
}

private struct FormTranslationProgressBanner: View {
    let progress: FormTranslateProgress
    let onCancel: () -> Void
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let heading = progress.isRetry
            ? FormWords.updatingTranslations
            : FormWords.translatingBatch(completed: progress.completedBatches, total: progress.totalBatches)
        let detail = progress.isRetry
            ? FormWords.checkingMissingLabels(progress.totalLabels)
            : FormWords.translatingReady(done: progress.doneLabels, total: progress.totalLabels)
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber, pulse: true).firstLine(of: .strong)
                VStack(alignment: .leading, spacing: 2) {
                    Text(heading).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(detail).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
            Button(FormWords.actionCancel, action: onCancel)
                .buttonStyle(OutlineButton())
                .frame(maxWidth: type.isAccessibilitySize ? .infinity : nil, alignment: .leading)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.line)
        .accessibilityElement(children: .contain)
    }
}

private struct FormTranslationStoppedBanner: View {
    let kept: Int
    let total: Int
    let onTranslateAgain: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                Text(FormWords.translationStopped(kept: kept, total: total))
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button(FormWords.actionTranslateAgain, action: onTranslateAgain).buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber, fill: Ink.amberFill)
    }
}

private struct FormTruncatedBanner: View {
    let kept: Int
    let total: Int
    let onTranslateAgain: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                VStack(alignment: .leading, spacing: 4) {
                    Text(FormWords.truncatedTitle)
                        .voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(FormWords.truncatedBody(kept: kept, total: total))
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Button(FormWords.actionTranslateAgain, action: onTranslateAgain).buttonStyle(MainButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.amber, fill: Ink.amberFill)
    }
}

private struct FormMissingLabelsBanner: View {
    let count: Int
    let onTranslateAgain: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Lamp(color: Ink.amber).firstLine(of: .strong)
                VStack(alignment: .leading, spacing: 2) {
                    Text(FormWords.missingLabelsTitle(count))
                        .voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(FormWords.missingLabelsBody)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Button(FormWords.actionTranslateAgain, action: onTranslateAgain).buttonStyle(OutlineButton())
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.line)
    }
}

private struct FormPackPromptBanner: View {
    let language: String
    let onGetPack: () -> Void
    let onNotNow: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 4) {
                Text(FormWords.packPromptTitle)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                Text(FormWords.packPromptBody(language: language))
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            ActionPair {
                Button(FormWords.actionNotNow, action: onNotNow).buttonStyle(OutlineButton())
            } main: {
                Button(FormWords.actionGetPack(language: language), action: onGetPack).buttonStyle(MainButton())
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.line)
    }
}

#if canImport(Translation)
@MainActor
private final class FormPackCallbacks: Sendable {
    var onFinish: ((Bool) -> Void)?
    func finish(_ prepared: Bool) { onFinish?(prepared) }
}
#endif

private struct FormPackDownloadModifier: ViewModifier {
    struct Pair: Equatable, Sendable {
        let sourceCode: String
        let targetCode: String
    }

    @Binding var pair: Pair?
    let onPrepared: @MainActor () -> Void
    #if canImport(Translation)
    @State private var config: TranslationSession.Configuration?
    @State private var configPair: Pair?
    @State private var callbacks = FormPackCallbacks()
    #endif

    func body(content: Content) -> some View {
        #if canImport(Translation)
        let box = callbacks
        content
            .onChange(of: pair, initial: true) { _, next in
                box.onFinish = { prepared in
                    pair = nil
                    if prepared { onPrepared() }
                }
                guard let next else {
                    configPair = nil
                    config = nil
                    return
                }
                if configPair != next {
                    configPair = next
                    config = TranslationSession.Configuration(
                        source: Locale.Language(identifier: next.sourceCode),
                        target: Locale.Language(identifier: next.targetCode)
                    )
                } else {
                    config?.invalidate()
                }
            }
            .onDisappear {
                box.onFinish = nil
            }
            .translationTask(config) { session in
                do {
                    try await session.prepareTranslation()
                    await box.finish(true)
                } catch {
                    await box.finish(false)
                }
            }
        #else
        content
        #endif
    }
}

import Foundation
import OSLog
import SwiftData
import SwiftUI
import UIKit

extension Entry {
    var form: FormCard? {
        get { kind == .form ? FormCard(text) : nil }
        set { if let newValue { text = newValue.text } }
    }
}

/// Persists, reads, matches, edits, exports and splits paper/PDF form cards inside a chat.
/// All model calls go through the person's own configured server via `ModelRoles`.
/// Answers are matched strictly on the phone from About me, People and earlier forms.
extension ChatModel {
    private static let formReadSeconds = 90.0
    private static let formLog = Logger(subsystem: "is.roundhouse.caboose", category: "forms")

    /// Adds a form card to this chat and scrolls to its top.
    @discardableResult
    func put(_ card: FormCard) -> Entry {
        begin(FormCard.chatTitle())
        let e = Entry(order: 0, role: .system, kind: .form, text: card.text)
        add(e)
        place = e.id
        return e
    }

    func changeForm(_ e: Entry, _ mutate: (inout FormCard) -> Void) {
        guard e.modelContext != nil, !e.isDeleted, var f = e.form else { return }
        mutate(&f)
        f.updated = .now
        for i in f.fields.indices { f.fields[i].sanitizeSensitive() }
        e.form = f
        try? store.context.save()
    }

    /// Starts Fill a form from document camera pages (capped at 8).
    func fillForm(pages: Int, _ photo: @escaping (Int) -> UIImage) {
        reads("Reading the form") { [self] in
            var all: [Data] = []
            for i in 0..<min(pages, FormCard.maxPages) {
                if let d = photo(i).jpegData(compressionQuality: 0.9) { all.append(d) }
                await Task.yield()
            }
            try await readAndOpenForm(photos: all, pdf: nil)
        }
    }

    /// Starts Fill a form from photo library selections (capped at 8).
    func fillForm(_ photos: [Data]) {
        reads("Reading the form") { [self] in
            try await readAndOpenForm(photos: Array(photos.prefix(FormCard.maxPages)), pdf: nil)
        }
    }

    /// Starts Fill a form from a PDF file (read page by page, never filled, capped at 8 pages).
    func fillForm(_ pdf: Data) {
        reads("Reading the form") { [self] in
            try await readAndOpenForm(photos: [], pdf: pdf)
        }
    }

    /// Opens the same Fill a form page for photos or PDFs already shared in the chat draft.
    func fillFormDraft() {
        guard scanning == nil, !busy else { return }
        let draftPhotos = shared ?? photos
        let draftFiles = files.take()
        shared = nil
        photos = []
        turned = nil
        let pdfData = draftFiles.compactMap(\.pdf).first
        reads("Reading the form") { [self] in
            try await readAndOpenForm(photos: Array(draftPhotos.prefix(FormCard.maxPages)), pdf: pdfData)
        }
    }

    /// Adds pages to an existing form card (up to 8 pages total), keeping printed order.
    func addFormPaperPage(_ e: Entry, photos: [Data], replacingPage: Int? = nil) {
        guard let existing = e.form, replacingPage != nil || existing.pages.count < FormCard.maxPages else {
            hint = FormWords.maxPagesNote
            return
        }
        let room = replacingPage != nil ? 1 : FormCard.maxPages - existing.pages.count
        let batch = Array(photos.prefix(room))
        let startPage = replacingPage ?? nextPageNumber(for: existing)
        reads("Reading the new page") { [self] in
            let reads = await FormEye.readPhotos(batch, startPage: startPage)
            await mergeAddedPages(reads, into: e, onlyPages: Set(reads.map(\.page.number)))
        }
    }

    func addFormPaperPage(_ e: Entry, pages: Int, replacingPage: Int? = nil, _ photo: @escaping (Int) -> UIImage) {
        var all: [Data] = []
        for i in 0..<min(pages, FormCard.maxPages) {
            if let d = photo(i).jpegData(compressionQuality: 0.9) { all.append(d) }
        }
        addFormPaperPage(e, photos: all, replacingPage: replacingPage)
    }

    func addFormPaperPage(_ e: Entry, pdf: Data, replacingPage: Int? = nil) {
        guard let existing = e.form, replacingPage != nil || existing.pages.count < FormCard.maxPages else {
            hint = FormWords.maxPagesNote
            return
        }
        let startPage = replacingPage ?? nextPageNumber(for: existing)
        reads("Reading the new page") { [self] in
            let room = replacingPage != nil ? 1 : FormCard.maxPages - existing.pages.count
            let reads = Array((await FormEye.readPdf(pdf, startPage: startPage)).prefix(room))
            await mergeAddedPages(reads, into: e, onlyPages: Set(reads.map(\.page.number)))
        }
    }

    /// Replaces one blurry/cut-off field's crop with a newly photographed snippet without losing other fields.
    func retakeFormAnswerField(_ e: Entry, fieldId: UUID, image: Data) {
        guard let card = e.form, let idx = card.fields.firstIndex(where: { $0.id == fieldId }) else { return }
        let isLocked = card.fields[idx].state == .locked
        let oldCrop = card.fields[idx].crop
        reads("Reading the field again") { [self] in
            let kept = storeImage(image, masked: isLocked)
            let ocr = await FormEye.readPhotos([image], startPage: card.fields[idx].page)
            let rawLines = ocr.first?.page.lines ?? []
            let lines = isLocked ? rawLines.map { _ in "[locked]" } : rawLines
            let poor = ocr.first?.page.poor ?? false
            changeForm(e) { f in
                guard let i = f.fields.firstIndex(where: { $0.id == fieldId }) else { return }
                if let kept { f.fields[i].crop = kept }
                f.fields[i].blurry = poor
                if !poor, f.fields[i].state == .needsLook {
                    f.fields[i].state = .unknown
                }
                if !lines.isEmpty, let pageIdx = f.pages.firstIndex(where: { $0.number == f.fields[i].page }) {
                    for l in lines where !f.pages[pageIdx].lines.contains(l) {
                        f.pages[pageIdx].lines.append(l)
                    }
                }
                f = FormMatch.apply(to: f, context: matchContext(excluding: f.id))
            }
            if let oldCrop, oldCrop != kept { store.removeMedia([oldCrop]) }
        }
    }

    /// Retries missing/failed translation labels without re-extracting or resending images.
    /// If structure extraction has not finished yet, extracts first then translates in batches.
    func retryForm(_ e: Entry) {
        guard let card = e.form else { return }
        let currentHash = FormRules.sourceHash(pages: card.pages, sourceKind: card.sourceKind)
        if card.extractionDone && card.sourceHash == currentHash {
            translateAgain(e)
            return
        }
        reads("Asking your server about the form") { [self] in
            let (extracted, _) = await extractStructureOnce(card, pageImages: storedPageImages(for: card), onlyPages: nil)
            let withCrops = await generateMissingCrops(extracted)
            let matched = FormMatch.apply(to: withCrops, context: matchContext(excluding: withCrops.id))
            changeForm(e) { $0 = matched }
            if matched.serverState == .ok || shouldAttemptOnDevice(matched) {
                startFormTranslation(e, onlyIds: nil, isRetry: false)
            }
        }
    }

    /// Retries only missing/flagged field IDs (text-only, zero images, zero re-extraction when cached).
    func translateAgain(_ e: Entry, onlyIds: Set<String>? = nil) {
        guard let card = e.form else { return }
        let currentHash = FormRules.sourceHash(pages: card.pages, sourceKind: card.sourceKind)
        if !card.extractionDone || card.sourceHash != currentHash {
            retryForm(e)
            return
        }
        let targetIds = onlyIds ?? Set(FormTranslate.missingFieldIds(in: card, targetLanguage: card.setLanguage))
        if targetIds.isEmpty { return }
        startFormTranslation(e, onlyIds: targetIds, isRetry: true)
    }

    /// Retries one flagged or untranslated field by stable ID (text-only, zero images).
    func retryFormField(_ e: Entry, fieldId: UUID) {
        guard let card = e.form, let field = card.fields.first(where: { $0.id == fieldId }), field.isTranslatable else { return }
        translateAgain(e, onlyIds: [field.stableId])
    }

    /// Stops an in-flight batch translation while keeping every already-finished batch intact.
    func cancelFormTranslation(_ e: Entry) {
        formTranslateTask?.cancel()
        formTranslateTask = nil
        formTranslatingEntryId = nil
        formProgress = nil
        changeForm(e) { f in
            for i in f.fields.indices { f.fields[i].translationWaiting = false }
            if f.translationStatus == .translating || f.translationStatus == .extracting {
                f.translationStatus = .cancelled
            }
        }
        if let card = e.form {
            AccessibilityNotification.Announcement(FormWords.translationStopped(kept: card.translatedCount, total: card.translatableFields.count)).post()
        }
    }

    /// Switches to the current app language without re-extracting the form layout.
    func syncFormLanguage(_ e: Entry) {
        guard let card = e.form else { return }
        let desired = PersonLanguage.name(app.settings.language)
        guard FormRules.languageKey(desired) != FormRules.languageKey(card.setLanguage) else { return }
        var updated = card
        let cacheComplete = updated.applyCachedTranslations(for: desired)
        if cacheComplete {
            updated.translationStatus = .complete
            changeForm(e) { $0 = updated }
            return
        }
        changeForm(e) { $0 = updated }
        if updated.extractionDone {
            let missing = FormTranslate.missingFieldIds(in: updated, targetLanguage: desired)
            if !missing.isEmpty {
                startFormTranslation(e, onlyIds: Set(missing), isRetry: false)
            }
        }
    }

    /// Remembers a `Not now` choice for a language pack so the prompt is shown only once per language.
    func declineFormPack(_ e: Entry, language: String) {
        let key = FormRules.languageKey(language)
        if !key.isEmpty {
            app.settings.declinedFormPacks.insert(key)
        }
        changeForm(e) { $0.packPromptLanguage = nil }
    }

    /// Called after Apple Translation finishes downloading a language pack requested by the user.
    func onFormPackPrepared(_ e: Entry) {
        changeForm(e) { $0.packPromptLanguage = nil }
        translateAgain(e)
    }

    /// Retries a single failed page, leaving all other pages ready and untouched.
    /// Falls back to `onNeedsReplace` when no raw bytes are stored or the bytes remain unreadable.
    func retryFormPaperPage(_ e: Entry, page number: Int, onNeedsReplace: (() -> Void)? = nil) {
        guard let card = e.form, let p = card.pages.first(where: { $0.number == number }),
              let file = p.file, let data = store.data(file) else {
            onNeedsReplace?()
            return
        }
        reads("Reading page \(number) again") { [self] in
            let results = await FormEye.readPhotos([data], startPage: number)
            guard let read = results.first else { return }
            if read.page.failed {
                onNeedsReplace?()
                return
            }
            var next = card
            var pageImages: [Int: CGImage] = [:]
            var newFile = file
            if let img = read.image {
                pageImages[number] = img
                let protected = app.lock.covers(chatId: chat?.id, about: about, person: secret, store: store, links: app.links)
                if let jpeg = FormEye.jpegData(img), let saved = try? store.keep(jpeg, as: "jpg", complete: protected) {
                    newFile = saved
                }
            }
            if let idx = next.pages.firstIndex(where: { $0.number == number }) {
                var page = read.page
                page.file = newFile
                next.pages[idx] = page
            }
            next.expectedPages = max(next.expectedPages, FormRead.parseExpectedPages(from: next.pages))
            if let retried = next.pages.first(where: { $0.number == number }) {
                let phoneAdded = FormRead.readPhoneFields(pages: [retried], setLanguage: next.setLanguage)
                for pf in phoneAdded where !next.fields.contains(where: { $0.stableId == pf.stableId }) {
                    next.fields.append(pf)
                }
                next.fields.removeAll { $0.state == .notInPhoto && $0.page == number }
            }
            next.sourceHash = FormRules.sourceHash(pages: next.pages, sourceKind: next.sourceKind)
            let (extracted, _) = await extractStructureOnce(next, pageImages: pageImages, onlyPages: [number])
            next = await generateMissingCrops(extracted, using: pageImages)
            next = FormMatch.apply(to: next, context: matchContext(excluding: next.id))
            changeForm(e) { $0 = next }
            if newFile != file { store.removeMedia([file]) }
            let newIds = Set(next.fields.filter { $0.page == number && $0.isTranslatable }.map(\.stableId))
            if !newIds.isEmpty, next.serverState == .ok || shouldAttemptOnDevice(next) {
                startFormTranslation(e, onlyIds: newIds, isRetry: false)
            }
        }
    }

    func useFormPhoneRead(_ e: Entry) {
        changeForm(e) { $0.serverState = .phoneOnly }
    }

    /// Splits a two-form batch into two separate form cards in this chat.
    func splitForm(_ e: Entry) {
        guard let card = e.form, let split = FormRead.splitBatch(card) else { return }
        let ctx = matchContext(excluding: card.id)
        let first = FormMatch.apply(to: split.first, context: ctx)
        let second = FormMatch.apply(to: split.second, context: ctx)
        changeForm(e) { $0 = first }
        _ = put(second)
    }

    func keepBatchAsOne(_ e: Entry) {
        changeForm(e) { $0.splitPrompt = nil }
    }

    func toggleFormOriginal(_ e: Entry) {
        changeForm(e) { $0.showOriginal.toggle() }
    }

    /// Copies a single non-locked, non-signature field's plain text to clipboard and announces it.
    func copyFormAnswerField(_ e: Entry, fieldId: UUID, confirm: Bool = false) -> String? {
        guard let card = e.form, let field = card.fields.first(where: { $0.id == fieldId }) else { return nil }
        guard field.state != .locked, field.state != .signByHand, field.lockedKind == nil else { return nil }
        guard let value = field.answer ?? field.writtenValue, !value.isEmpty else { return nil }
        UIPasteboard.general.string = value
        changeForm(e) { f in
            guard let i = f.fields.firstIndex(where: { $0.id == fieldId }) else { return }
            f.fields[i].copied = true
            if confirm {
                f.fields[i].confirmed = true
                if f.fields[i].state == .check { f.fields[i].state = .ready }
            }
            f.copiedOrConfirmedAny = true
        }
        AccessibilityNotification.Announcement("\(FormWords.copied), \(value)").post()
        return value
    }

    /// Copies all ready answers in printed order with their labels. Does not mark the paper done.
    func copyAllReady(_ e: Entry) -> Int {
        guard let card = e.form else { return 0 }
        let text = card.copyAllReadyText
        guard !text.isEmpty else { return 0 }
        let count = card.counts.ready
        UIPasteboard.general.string = text
        changeForm(e) { $0.copiedOrConfirmedAny = true }
        AccessibilityNotification.Announcement("\(FormWords.copied), \(count) ready").post()
        return count
    }

    /// Saves an edited answer on this form. When `remember` is true (and not in a temporary chat),
    /// writes or updates About me with today's date, proof, and Undo.
    func saveFormEdit(_ e: Entry, fieldId: UUID, answer: String, remember: Bool, copyAfter: Bool = false) {
        let trimmed = answer.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let card = e.form, let field = card.fields.first(where: { $0.id == fieldId }) else { return }
        guard field.state != .locked, field.state != .signByHand, field.lockedKind == nil else { return }

        var savedMemoryId: UUID?
        var addedDate: String?
        var savedLabel: String?
        if remember, !temporary {
            let result = persistToAboutMe(field: field, value: trimmed, entryId: e.id)
            savedMemoryId = result.id
            addedDate = result.date
            savedLabel = result.label
        }

        changeForm(e) { f in
            guard let i = f.fields.firstIndex(where: { $0.id == fieldId }) else { return }
            f.fields[i].answer = trimmed
            f.fields[i].state = .ready
            f.fields[i].confirmed = true
            f.copiedOrConfirmedAny = true
            f.fields[i].dismissed = false
            f.fields[i].blurry = false
            f.fields[i].pendingTeach = false
            if let savedMemoryId, let addedDate, let savedLabel {
                f.fields[i].remembered = true
                f.fields[i].source = AnswerSource(
                    kind: .aboutMe,
                    label: savedLabel,
                    date: addedDate,
                    memoryId: savedMemoryId,
                    proofDetail: "Saved from \(f.title), \(addedDate)."
                )
            } else {
                f.fields[i].remembered = false
                f.fields[i].source = AnswerSource(
                    kind: .typed,
                    label: f.fields[i].shownLabel(showOriginal: false),
                    memoryId: f.fields[i].source?.memoryId
                )
            }
            if copyAfter {
                f.fields[i].copied = true
            }
        }
        if copyAfter {
            UIPasteboard.general.string = trimmed
            AccessibilityNotification.Announcement("\(FormWords.copied), \(trimmed)").post()
        }
    }

    /// Saves a newly typed answer on an `Unknown` field and optionally remembers it in About me.
    func teachFormAnswer(_ e: Entry, fieldId: UUID, answer: String, keep: Bool) {
        saveFormEdit(e, fieldId: fieldId, answer: answer, remember: keep, copyAfter: false)
    }

    /// Clears a suggestion for this form only, saves nothing, and never offers it again here.
    func dismissFormAnswerField(_ e: Entry, fieldId: UUID) {
        changeForm(e) { f in
            guard let i = f.fields.firstIndex(where: { $0.id == fieldId }) else { return }
            guard f.fields[i].state != .locked, f.fields[i].state != .signByHand else { return }
            f.fields[i].answer = nil
            f.fields[i].source = nil
            f.fields[i].dismissed = true
            f.fields[i].confirmed = false
            f.fields[i].copied = false
            f.fields[i].state = .unknown
        }
    }

    /// Marks an `Already written` field checked/done without overwriting its handwritten value.
    func markFormAnswerFieldDone(_ e: Entry, fieldId: UUID) {
        changeForm(e) { f in
            guard let i = f.fields.firstIndex(where: { $0.id == fieldId }) else { return }
            f.fields[i].done = true
            f.copiedOrConfirmedAny = true
        }
    }

    /// Resolves a `Which child?` chooser pick and updates sibling child fields on this form.
    func pickFormPerson(_ e: Entry, fieldId: UUID, choice: PersonChoice) {
        let today = Day(.now, .current)
        changeForm(e) { f in
            f = FormMatch.choosePerson(choice, for: fieldId, in: f, today: today)
        }
    }

    /// Builds the filled-copy PDF on the phone (omitting locked fields and signature box).
    func makeFilledCopyPdf(_ e: Entry) async -> (url: URL, data: Data, fileName: String)? {
        guard let card = e.form else { return nil }
        let fileName = card.filledCopyFileName(now: .now)
        let cropMap: [String: Data] = card.pdfFields.reduce(into: [:]) { acc, field in
            if let name = field.crop, let data = store.data(name) { acc[name] = data }
        }
        let pdfData = FormPdf.render(card, now: .now) { cropMap[$0] }
        let tempDir: URL
        if card.temporary {
            guard let dir = store.exportDir("forms-export") else { return nil }
            tempDir = dir
        } else {
            tempDir = FormPdf.exportDir
        }
        try? FileManager.default.removeItem(at: tempDir)
        try? FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        let fullName = "\(fileName).pdf"
        let outUrl = tempDir.appending(path: fullName)
        guard (try? pdfData.write(to: outUrl, options: [.atomic, .completeFileProtection])) != nil else { return nil }
        changeForm(e) { $0.savedCopyName = fullName }
        return (outUrl, pdfData, fullName)
    }

    /// Resolves a People folder and top-level person ID for proof navigation.
    func peopleRoute(for personId: Int) -> PeoplePlace? {
        guard let folder = app.store.everyFolder.first(where: { $0.isPeople && $0.state == .kept }) else { return nil }
        let book = People.Book(folder.entries, today: Day(.now, .current))
        let topId = book.of(personId)?.id ?? personId
        return PeoplePlace(folder: folder.id, what: .person(topId))
    }

    /// Resolves an earlier form's owning chat and entry id for proof navigation.
    func earlierFormTarget(for formId: UUID) -> (chat: Chat, entryId: UUID)? {
        let kindRaw = Entry.Kind.form.rawValue
        let pastEntries = (try? app.store.context.fetch(FetchDescriptor<Entry>(
            predicate: #Predicate { $0.kindName == kindRaw },
            sortBy: [SortDescriptor(\.created, order: .reverse)]
        ))) ?? []
        guard let match = pastEntries.first(where: { $0.form?.id == formId && $0.form?.temporary == false }),
              let targetChat = match.chat else { return nil }
        return (targetChat, match.id)
    }

    /// Determines server state without misclassifying an unreachable server as having no model.
    nonisolated static func resolveServerState(ready: Bool, linkDown: Bool, model: String) -> FormCard.ServerState {
        if !ready { return .noModel }
        if linkDown { return .offline }
        if model.isEmpty { return .noModel }
        return .ok
    }

    // MARK: Internal pipeline

    private func readAndOpenForm(photos: [Data], pdf: Data?) async throws {
        let setLang = PersonLanguage.name(app.settings.language)
        let reads: [FormEye.PageRead]
        let sourceKind: FormCard.SourceKind
        if let pdf {
            sourceKind = .pdf
            reads = await FormEye.readPdf(pdf, startPage: 1)
        } else {
            sourceKind = .photo
            reads = await FormEye.readPhotos(photos, startPage: 1)
        }
        try Task.checkCancellation()
        guard !reads.isEmpty else {
            hint = pdf != nil ? FormWords.pdfUnreadable : FormWords.photosUnreadable
            return
        }

        var pages: [FormPaperPage] = []
        var imagesByPage: [Int: CGImage] = [:]
        let protected = app.lock.covers(chatId: chat?.id, about: about, person: secret, store: store, links: app.links)
        for read in reads {
            var p = read.page
            if let img = read.image {
                imagesByPage[p.number] = img
                if let jpeg = FormEye.jpegData(img) {
                    p.file = try? store.keep(jpeg, as: "jpg", complete: protected)
                }
            } else if let raw = read.rawData {
                p.file = Pictures.stripMetadata(raw, maxEdge: FormEye.fine, forceJpeg: true).flatMap { try? store.keep($0, as: "jpg", complete: protected) }
            }
            pages.append(p)
        }

        let server = app.settings.of(.chat)
        let roleMappings = app.settings.roleMappings(for: server)
        let needsVision = pages.contains { !$0.failed && !$0.hasEmbeddedText && ($0.lines.isEmpty || $0.poor) }
        let extractRes = ModelRoles.resolve(.extract, in: app.list, chatModel: app.model(.chat), server: server, userMappings: roleMappings, needsVision: needsVision)
        let serverState = Self.resolveServerState(ready: app.ready, linkDown: app.link == .down, model: extractRes.model)

        var card = FormRead.buildPhoneCard(
            pages: pages,
            sourceKind: sourceKind,
            setLanguage: setLang,
            serverState: serverState,
            temporary: temporary
        )
        card.sourceHash = FormRules.sourceHash(pages: card.pages, sourceKind: card.sourceKind)

        if serverState == .ok {
            let (extracted, _) = await extractStructureOnce(card, pageImages: imagesByPage, onlyPages: nil)
            card = extracted
        }

        card = await generateMissingCrops(card, using: imagesByPage)
        card = FormMatch.apply(to: card, context: matchContext(excluding: card.id))
        let entry = put(card)
        place = entry.id
        openForm = entry.id
        if card.serverState == .ok || shouldAttemptOnDevice(card) {
            startFormTranslation(entry, onlyIds: nil, isRetry: false)
        }
    }

    private func mergeAddedPages(_ reads: [FormEye.PageRead], into e: Entry, onlyPages: Set<Int>) async {
        guard var card = e.form else { return }
        let replacedNumbers = Set(reads.map(\.page.number))
        let oldFiles = card.pages.filter { replacedNumbers.contains($0.number) }.compactMap(\.file)
        let protected = app.lock.covers(chatId: chat?.id, about: about, person: secret, store: store, links: app.links)
        var pageImages: [Int: CGImage] = [:]
        for read in reads {
            var p = read.page
            if let img = read.image {
                pageImages[p.number] = img
                if let jpeg = FormEye.jpegData(img) {
                    p.file = try? store.keep(jpeg, as: "jpg", complete: protected)
                }
            } else if let raw = read.rawData {
                p.file = Pictures.stripMetadata(raw, maxEdge: FormEye.fine, forceJpeg: true).flatMap { try? store.keep($0, as: "jpg", complete: protected) }
            }
            card.pages.removeAll { $0.number == p.number }
            card.pages.append(p)
        }
        card.pages.sort { $0.number < $1.number }
        card.expectedPages = max(card.expectedPages, FormRead.parseExpectedPages(from: card.pages))
        card.sourceHash = FormRules.sourceHash(pages: card.pages, sourceKind: card.sourceKind)
        let phoneAdded = FormRead.readPhoneFields(pages: card.pages.filter { onlyPages.contains($0.number) }, setLanguage: card.setLanguage)
        for pf in phoneAdded where !card.fields.contains(where: { $0.stableId == pf.stableId }) {
            card.fields.append(pf)
        }
        card.fields.removeAll { $0.state == .notInPhoto && onlyPages.contains($0.page) }
        let (extracted, _) = await extractStructureOnce(card, pageImages: pageImages, onlyPages: onlyPages)
        card = await generateMissingCrops(extracted, using: pageImages)
        card = FormMatch.apply(to: card, context: matchContext(excluding: card.id))
        changeForm(e) { $0 = card }
        let keptFiles = Set(card.pages.compactMap(\.file))
        let dropped = oldFiles.filter { !keptFiles.contains($0) }
        if !dropped.isEmpty { store.removeMedia(dropped) }
        let newIds = Set(card.fields.filter { onlyPages.contains($0.page) && $0.isTranslatable }.map(\.stableId))
        if !newIds.isEmpty, card.serverState == .ok || shouldAttemptOnDevice(card) {
            startFormTranslation(e, onlyIds: newIds, isRetry: false)
        }
    }

    private func shouldAttemptOnDevice(_ card: FormCard) -> Bool {
        guard app.settings.onDeviceFormTranslation else { return false }
        let src = FormOnDeviceLanguage.code(for: card.language)
        let dst = FormOnDeviceLanguage.code(for: card.setLanguage)
        return src != nil && dst != nil && src != dst
    }

    private func extractStructureOnce(_ card: FormCard, pageImages: [Int: CGImage], onlyPages: Set<Int>?) async -> (card: FormCard, trace: FormTrace) {
        var trace = FormTrace(sourceHash: FormRules.sourceHash(pages: card.pages, sourceKind: card.sourceKind))
        if onlyPages == nil && card.extractionDone && card.sourceHash == trace.sourceHash {
            return (card, trace)
        }

        let server = app.settings.of(.chat)
        let roleMappings = app.settings.roleMappings(for: server)
        let targetPages = card.pages.filter { p in !p.failed && (onlyPages?.contains(p.number) ?? true) }
        guard !targetPages.isEmpty else { return (card, trace) }

        // Skip images completely on clean embedded-text digital PDFs; only scanned/poor pages need vision.
        let visionPages = targetPages.filter { !$0.hasEmbeddedText && ($0.lines.isEmpty || $0.poor) }
        let extractRes = ModelRoles.resolve(
            .extract,
            in: app.list,
            chatModel: app.model(.chat),
            server: server,
            userMappings: roleMappings,
            needsVision: !visionPages.isEmpty
        )
        let resolved = Self.resolveServerState(ready: app.ready, linkDown: app.link == .down, model: extractRes.model)
        guard resolved == .ok else {
            var copy = card
            copy.serverState = resolved
            return (copy, trace)
        }

        var enriched = card
        if !visionPages.isEmpty, let eye = app.pageEye() {
            for p in visionPages {
                guard let idx = enriched.pages.firstIndex(where: { $0.number == p.number }),
                      let img = pageImages[p.number],
                      let jpeg = FormEye.cappedJpeg(img, maxEdge: FormEye.maxSendEdge, lines: enriched.pages[idx].lineBoxes) else { continue }
                if let seen = await eye(jpeg), !seen.isEmpty {
                    let lines = seen.components(separatedBy: .newlines).map(BillRead.tidy).filter { !$0.isEmpty }
                    if !lines.isEmpty {
                        enriched.pages[idx].lines = lines
                        enriched.pages[idx].poor = false
                    }
                }
            }
        }

        let refreshedTargets = enriched.pages.filter { p in !p.failed && (onlyPages?.contains(p.number) ?? true) }
        let imageBase64s: [String] = extractRes.acceptsImages ? refreshedTargets.compactMap { page in
            guard !page.hasEmbeddedText, page.lines.isEmpty || page.poor,
                  let img = pageImages[page.number],
                  let jpeg = FormEye.cappedJpeg(img, maxEdge: FormEye.maxSendEdge, lines: page.lineBoxes) else { return nil }
            return jpeg.base64EncodedString()
        } : []

        let system = FormRead.extractSystemPrompt()
        let payload = FormRead.extractWordsPayload(pages: refreshedTargets.map { FormEye.maskLockedText(in: $0) })
        let userMsg: JSON = imageBase64s.isEmpty ? Prompt.message(.user, payload) : Prompt.userPhotos(payload, imageBase64s)
        let messages = [Prompt.message(.system, system), userMsg]
        let maxOut = FormRead.extractMaxOut(hasImages: !imageBase64s.isEmpty, window: app.window(of: extractRes.model))
        trace.extractReqBytes = system.utf8.count + payload.utf8.count + imageBase64s.reduce(0) { $0 + $1.utf8.count }

        let start = ContinuousClock.now
        let reply = await app.server.askReply(
            extractRes.model,
            messages: messages,
            session: "form-extract",
            seconds: Self.formReadSeconds,
            maxOut: maxOut,
            intent: "batch"
        )
        let elapsed = ContinuousClock.now - start
        trace.extractMs = Int(elapsed.components.seconds * 1_000 + elapsed.components.attoseconds / 1_000_000_000_000_000)
        trace.extractOutTokens = reply.usage?.completion ?? 0

        let parsed = reply.failure == nil ? FormRead.parseServerResponse(reply.text) : nil
        let state = FormRead.classifyExtractionFailure(reply: reply, parsed: parsed)
        if state != .ok {
            trace.truncated = (state == .truncated)
            logFormTrace(trace)
            enriched.serverState = state
            if state == .truncated { enriched.translationStatus = .truncated }
            else if state == .offline { enriched.translationStatus = .offline }
            return (enriched, trace)
        }
        guard let parsed else {
            trace.truncated = true
            logFormTrace(trace)
            enriched.serverState = .truncated
            enriched.translationStatus = .truncated
            return (enriched, trace)
        }
        logFormTrace(trace)
        return (FormRead.mergeServerResult(parsed, into: enriched, onlyPages: onlyPages), trace)
    }

    /// Launches non-blocking translation (on-device when pack is installed and enabled, else bounded text-only batches).
    private func startFormTranslation(_ e: Entry, onlyIds: Set<String>?, isRetry: Bool) {
        guard let initial = e.form else { return }
        formTranslateTask?.cancel()
        formTranslatingEntryId = e.id
        formTranslateTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.formTranslatingEntryId == e.id {
                    self.formTranslatingEntryId = nil
                    self.formProgress = nil
                    self.formTranslateTask = nil
                }
            }
            await self.runFormTranslation(e, initial: initial, onlyIds: onlyIds, isRetry: isRetry)
        }
    }

    private func runFormTranslation(_ e: Entry, initial: FormCard, onlyIds: Set<String>?, isRetry: Bool) async {
        var card = initial
        let targetLang = card.setLanguage
        let dstKey = FormRules.languageKey(targetLang)
        let langKey = dstKey
        let eligible = FormTranslate.eligibleFields(in: card, onlyIds: onlyIds)

        guard !eligible.isEmpty else {
            card.translationStatus = card.missingTranslationCount == 0 ? .complete : .partial
            card.refreshTranslationSource()
            changeForm(e) { $0 = card }
            return
        }

        let sourceLang = FormTranslate.promptSourceLanguage(for: card, eligible: eligible)
        let srcKey = FormRules.languageKey(sourceLang)

        // Check whether an on-device language pack is installed or downloadable.
        if app.settings.onDeviceFormTranslation, !srcKey.isEmpty, srcKey != dstKey {
            let status = await formTranslator.availability(from: sourceLang, to: targetLang)
            if Task.isCancelled { return }
            switch status {
            case .installed:
                card.packPromptLanguage = nil
                let isServerStepUp = FormTranslate.shouldStepUpToServer(
                    card: card,
                    onlyIds: onlyIds,
                    isRetry: isRetry,
                    online: app.ready && app.link != .down
                )
                if !isServerStepUp {
                    let onDeviceEligible = eligible.filter { field in
                        let fKey = FormRules.languageKey(FormTranslate.effectiveSourceLanguage(for: field, cardLanguage: sourceLang))
                        return fKey.isEmpty || fKey == srcKey
                    }
                    let eligibleIds = Set(onDeviceEligible.map(\.id))
                    let items = onDeviceEligible.map { f in
                        FormOnDeviceItem(
                            id: f.stableId,
                            label: f.originalLabel,
                            options: f.options.map(\.original),
                            writtenValue: f.state == .alreadyWritten ? f.writtenValue : nil
                        )
                    }
                    if !items.isEmpty, let results = try? await formTranslator.translate(items, from: sourceLang, to: targetLang) {
                        var cache = card.translations[langKey] ?? [:]
                        let byId = Dictionary(results.map { ($0.id, $0) }, uniquingKeysWith: { _, latest in latest })
                        var translatedAny = false
                        for i in card.fields.indices where eligibleIds.contains(card.fields[i].id) {
                            let sid = card.fields[i].stableId
                            if let res = byId[sid] {
                                let parsed = FormTranslate.ParsedItem(
                                    id: res.id,
                                    label: res.label,
                                    options: res.options,
                                    writtenTranslation: res.writtenTranslation ?? ""
                                )
                                let prevAttempts = cache[sid]?.attempts ?? 0
                                let fieldSrc = FormTranslate.effectiveSourceLanguage(for: card.fields[i], cardLanguage: sourceLang)
                                var saved = FormTranslate.applyItem(
                                    parsed,
                                    to: &card.fields[i],
                                    sourceLanguage: fieldSrc,
                                    targetLanguage: targetLang,
                                    translationSource: .onDevice
                                )
                                saved.attempts = prevAttempts + 1
                                cache[sid] = saved
                                if saved.validationFlag == .none || !res.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                    translatedAny = true
                                }
                            } else {
                                card.fields[i].validationFlag = .notTranslated
                                card.fields[i].validationNote = nil
                                card.fields[i].translationWaiting = false
                            }
                        }
                        card.translations[langKey] = cache
                        card.refreshTranslationSource()
                        if translatedAny && (card.serverState == .offline || card.serverState == .noModel) {
                            card.serverState = .ok
                        }
                        let remaining = FormTranslate.missingFieldIds(in: card, targetLanguage: targetLang)
                        card.translationStatus = remaining.isEmpty ? .complete : .partial
                        applyTranslationUpdate(from: card, onto: e)
                        return
                    }
                }
            case .downloadable:
                if !app.settings.declinedFormPacks.contains(srcKey) {
                    card.packPromptLanguage = FormOnDeviceLanguage.displayName(for: sourceLang)
                }
            case .unsupported:
                card.packPromptLanguage = nil
            }
        }

        // Server text-only batched translation path (never sends PDF bytes, images, answers, locked, or signature fields).
        let chatServer = app.settings.of(.chat)
        let roleMappings = app.settings.roleMappings(for: chatServer)
        let translateRes = ModelRoles.resolve(.translate, in: app.list, chatModel: app.model(.chat), server: chatServer, userMappings: roleMappings)
        let resolvedState = Self.resolveServerState(ready: app.ready, linkDown: app.link == .down, model: translateRes.model)
        guard resolvedState == .ok else {
            card.serverState = resolvedState
            card.translationStatus = resolvedState == .noModel ? .noModel : .offline
            applyTranslationUpdate(from: card, onto: e)
            return
        }

        let parallelism = app.settings.formParallelism(server: chatServer, model: translateRes.model, program: app.list?.program)
        let client = app.server
        let model = translateRes.model
        let timeout = Self.formReadSeconds
        let entryID = e.id

        let (finalCard, trace) = await FormTranslateRunner.run(
            card: card,
            onlyIds: onlyIds,
            isRetry: isRetry,
            maxConcurrency: parallelism,
            translateCall: { system, payload, maxOut in
                await client.askReply(
                    model,
                    messages: [Prompt.message(.system, system), Prompt.message(.user, payload)],
                    session: "form-translate",
                    seconds: timeout,
                    maxOut: maxOut,
                    intent: "batch"
                )
            },
            onBatch: { [weak self] updated, progress in
                await MainActor.run {
                    guard let self else { return }
                    self.formProgress = progress
                    if let live = try? self.app.store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.id == entryID })).first {
                        self.applyTranslationUpdate(from: updated, onto: live)
                    }
                    if progress.completedBatches > 0 {
                        AccessibilityNotification.Announcement(
                            FormWords.translatingBatch(completed: progress.completedBatches, total: progress.totalBatches)
                        ).post()
                    }
                }
            }
        )

        var recorded = trace
        if isRetry {
            let retried = FormTranslate.eligibleFields(in: card, onlyIds: onlyIds)
            recorded.retryReqBytes = FormTranslate.batchPayload(fields: retried, allFields: card.fields).utf8.count
        }
        logFormTrace(recorded)

        applyTranslationUpdate(from: finalCard, onto: e)
    }

    /// Merges translation results onto the live stored form card so user edits, copies,
    /// confirmations, or dismissals on already-finished cards are never overwritten.
    private func applyTranslationUpdate(from incoming: FormCard, onto e: Entry) {
        let context = matchContext(excluding: incoming.id)
        changeForm(e) { live in
            let byStableId = Dictionary(incoming.fields.map { ($0.stableId, $0) }, uniquingKeysWith: { _, latest in latest })
            for i in live.fields.indices {
                guard live.fields[i].isTranslatable, let src = byStableId[live.fields[i].stableId] else { continue }
                live.fields[i].label = src.label
                live.fields[i].options = src.options
                live.fields[i].translationSource = src.translationSource
                live.fields[i].validationFlag = src.validationFlag
                live.fields[i].validationNote = src.validationNote
                live.fields[i].translationWaiting = src.translationWaiting
                if live.fields[i].state == .alreadyWritten, let wt = src.writtenTranslation {
                    live.fields[i].writtenTranslation = wt
                }
            }
            live.translations = incoming.translations
            live.glossaries = incoming.glossaries
            live.translationStatus = incoming.translationStatus
            live.serverState = incoming.serverState
            live.packPromptLanguage = incoming.packPromptLanguage
            live.setLanguage = incoming.setLanguage
            live.refreshTranslationSource()
            live = FormMatch.apply(to: live, context: context)
        }
    }

    private func logFormTrace(_ trace: FormTrace) {
        #if DEBUG
        Self.formLog.debug("\(trace.summaryLine, privacy: .public)")
        #endif
    }

    private func generateMissingCrops(_ card: FormCard, using images: [Int: CGImage] = [:]) async -> FormCard {
        var next = card
        var pool = images
        for page in next.pages where pool[page.number] == nil {
            if let f = page.file, let d = store.data(f), let img = Pictures.small(d, FormEye.fine)?.cgImage {
                pool[page.number] = img
            }
        }
        let protected = app.lock.covers(chatId: chat?.id, about: about, person: secret, store: store, links: app.links)
        for i in next.fields.indices {
            guard next.fields[i].crop == nil,
                  let box = next.fields[i].cropBox,
                  let img = pool[next.fields[i].page] else { continue }
            let isMasked = next.fields[i].state == .locked
            if let jpeg = await FormEye.crop(from: img, box: box, masked: isMasked) {
                next.fields[i].crop = try? store.keep(jpeg, as: "jpg", complete: protected)
            }
        }
        return next
    }

    private func storedPageImages(for card: FormCard) -> [Int: CGImage] {
        var out: [Int: CGImage] = [:]
        for page in card.pages {
            if let f = page.file, let d = store.data(f), let img = Pictures.small(d, FormEye.fine)?.cgImage {
                out[page.number] = img
            }
        }
        return out
    }

    private func storeImage(_ data: Data, masked: Bool) -> String? {
        let protected = app.lock.covers(chatId: chat?.id, about: about, person: secret, store: store, links: app.links)
        let bytes: Data?
        if masked, let cg = Pictures.small(data, FormEye.fine)?.cgImage {
            bytes = FormEye.maskImage(cg)
        } else {
            bytes = Pictures.stripMetadata(data, maxEdge: FormEye.fine, forceJpeg: true)
        }
        return bytes.flatMap { try? store.keep($0, as: "jpg", complete: protected) }
    }

    private func nextPageNumber(for card: FormCard) -> Int {
        if let firstMissing = card.missingPages.first { return firstMissing }
        return (card.pages.map(\.number).max() ?? 0) + 1
    }

    private func matchContext(excluding currentId: UUID) -> FormMatch.Context {
        let aboutThings = app.memories.all.map(\.thing)
        let people: [People.Person]
        if let folder = app.store.everyFolder.first(where: { $0.isPeople && $0.state == .kept }) {
            people = People.Book(folder.entries, today: Day(.now, .current)).people
        } else {
            people = []
        }
        let kindRaw = Entry.Kind.form.rawValue
        let pastEntries = (try? app.store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kindRaw }, sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? []
        let earlier = pastEntries.compactMap(\.form).filter { $0.id != currentId && !$0.temporary }
        return FormMatch.Context(aboutMe: aboutThings, people: people, earlierForms: earlier, today: Day(.now, .current))
    }

    private func persistToAboutMe(field: FormAnswerField, value: String, entryId: UUID) -> (id: UUID, date: String, label: String) {
        let label = field.shownLabel(showOriginal: false)
        let dateStr = FormMatch.formatDate(.now)
        let desk = app.about

        if let existingId = field.source?.memoryId,
           let existing = app.memories.all.first(where: { $0.id == existingId }) {
            let keptLabel = Self.existingAboutLabel(existing.text, fallback: field.source?.label, or: label)
            let memoryText = FormMatch.memoryText(label: keptLabel, answer: value)
            let old = desk.old([existingId])
            desk.change(existingId, memoryText, topic: existing.topic.isEmpty ? "other" : existing.topic)
            // Keep form origin so `Memory.thing.saved` stays true and the updated date proof remains visible.
            existing.chat = chat?.id
            existing.origin = entryId
            try? store.context.save()
            aboutBack = AboutUndo(said: "Updated \(keptLabel) in About me.") { desk.back(old) }
            return (existingId, dateStr, keptLabel)
        }

        let memoryText = FormMatch.memoryText(label: label, answer: value)
        let m = Memory(text: memoryText, learned: false, from: entryId)
        m.topic = field.kind == .address ? "home" : "other"
        m.chat = chat?.id
        m.created = .now
        store.context.insert(m)
        try? store.context.save()
        let createdId = m.id
        aboutBack = AboutUndo(said: "Saved \"\(value)\" in About me.") { desk.delete([createdId]) }
        return (createdId, dateStr, label)
    }

    private static func existingAboutLabel(_ text: String, fallback: String?, or fieldLabel: String) -> String {
        if let colon = text.firstIndex(of: ":") {
            let prefix = text[..<colon].trimmingCharacters(in: .whitespacesAndNewlines)
            if !prefix.isEmpty { return prefix }
        }
        if let fallback, !fallback.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return fallback.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return fieldLabel
    }
}

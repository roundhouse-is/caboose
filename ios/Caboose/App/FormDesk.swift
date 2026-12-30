import Foundation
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
/// All model calls go through the person's own configured server (reusing `app.pageEye()`,
/// `app.server.ask`, `app.model(.chat)` and `app.list?.helper`). Answers are matched strictly
/// on the phone from About me, People and earlier forms.
extension ChatModel {
    private static let formReadSeconds = 90.0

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
            let lines = ocr.first?.page.lines ?? []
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

    /// Retries server extraction on the whole form without duplicating fields or dropping typed answers.
    func retryForm(_ e: Entry) {
        guard let card = e.form else { return }
        reads("Asking your server about the form") { [self] in
            let updated = await enrichWithServer(card, pageImages: storedPageImages(for: card), onlyPages: nil)
            let withCrops = await generateMissingCrops(updated)
            let matched = FormMatch.apply(to: withCrops, context: matchContext(excluding: withCrops.id))
            changeForm(e) { $0 = matched }
        }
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
                for pf in phoneAdded where !next.fields.contains(where: { $0.page == pf.page && FormRules.normalized($0.originalLabel) == FormRules.normalized(pf.originalLabel) }) {
                    next.fields.append(pf)
                }
                next.fields.removeAll { $0.state == .notInPhoto && $0.page == number }
            }
            next = await enrichWithServer(next, pageImages: pageImages, onlyPages: [number])
            next = await generateMissingCrops(next, using: pageImages)
            next = FormMatch.apply(to: next, context: matchContext(excluding: next.id))
            changeForm(e) { $0 = next }
            if newFile != file { store.removeMedia([file]) }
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
        let tempDir = FormPdf.exportDir
        FormPdf.clearExports()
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
                p.file = try? store.keep(raw, as: "jpg", complete: protected)
            }
            pages.append(p)
        }

        let model = app.list?.helper ?? app.model(.chat)
        let serverState = Self.resolveServerState(ready: app.ready, linkDown: app.link == .down, model: model)

        var card = FormRead.buildPhoneCard(
            pages: pages,
            sourceKind: sourceKind,
            setLanguage: setLang,
            serverState: serverState,
            temporary: temporary
        )

        if serverState == .ok {
            card = await enrichWithServer(card, pageImages: imagesByPage, onlyPages: nil)
        }

        card = await generateMissingCrops(card, using: imagesByPage)
        card = FormMatch.apply(to: card, context: matchContext(excluding: card.id))
        let entry = put(card)
        place = entry.id
        openForm = entry.id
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
                p.file = try? store.keep(raw, as: "jpg", complete: protected)
            }
            card.pages.removeAll { $0.number == p.number }
            card.pages.append(p)
        }
        card.pages.sort { $0.number < $1.number }
        card.expectedPages = max(card.expectedPages, FormRead.parseExpectedPages(from: card.pages))
        let phoneAdded = FormRead.readPhoneFields(pages: card.pages.filter { onlyPages.contains($0.number) }, setLanguage: card.setLanguage)
        for pf in phoneAdded where !card.fields.contains(where: { $0.page == pf.page && FormRules.normalized($0.originalLabel) == FormRules.normalized(pf.originalLabel) }) {
            card.fields.append(pf)
        }
        card.fields.removeAll { $0.state == .notInPhoto && onlyPages.contains($0.page) }
        card = await enrichWithServer(card, pageImages: pageImages, onlyPages: onlyPages)
        card = await generateMissingCrops(card, using: pageImages)
        card = FormMatch.apply(to: card, context: matchContext(excluding: card.id))
        changeForm(e) { $0 = card }
        let keptFiles = Set(card.pages.compactMap(\.file))
        let dropped = oldFiles.filter { !keptFiles.contains($0) }
        if !dropped.isEmpty { store.removeMedia(dropped) }
    }

    private func enrichWithServer(_ card: FormCard, pageImages: [Int: CGImage], onlyPages: Set<Int>?) async -> FormCard {
        let model = app.list?.helper ?? app.model(.chat)
        let resolved = Self.resolveServerState(ready: app.ready, linkDown: app.link == .down, model: model)
        guard resolved == .ok else {
            var copy = card
            copy.serverState = resolved
            return copy
        }

        // If a seeing model exists and a page had poor OCR, let it read that page once as a bill is read.
        var enriched = card
        if let eye = app.pageEye() {
            for i in enriched.pages.indices where !enriched.pages[i].failed {
                let pNum = enriched.pages[i].number
                if let onlyPages, !onlyPages.contains(pNum) { continue }
                guard enriched.pages[i].lines.isEmpty || enriched.pages[i].poor,
                      let img = pageImages[pNum], let jpeg = FormEye.jpegData(img) else { continue }
                if let seen = await eye(jpeg), !seen.isEmpty {
                    let lines = seen.components(separatedBy: .newlines).map(BillRead.tidy).filter { !$0.isEmpty }
                    if !lines.isEmpty {
                        enriched.pages[i].lines = lines
                        enriched.pages[i].poor = false
                    }
                }
            }
        }

        let targetPages = enriched.pages.filter { p in !p.failed && (onlyPages?.contains(p.number) ?? true) }
        guard !targetPages.isEmpty else { return enriched }

        let system = FormRead.systemPrompt(setLanguage: enriched.setLanguage)
        let payload = FormRead.wordsPayload(pages: targetPages)
        guard let raw = await app.server.ask(model, system, payload, session: "form", seconds: Self.formReadSeconds),
              let parsed = FormRead.parseServerResponse(raw) else {
            enriched.serverState = .offline
            return enriched
        }
        return FormRead.mergeServerResult(parsed, into: enriched, onlyPages: onlyPages)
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
            bytes = data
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

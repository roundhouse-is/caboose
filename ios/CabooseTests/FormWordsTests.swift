import Foundation
import PDFKit
import SwiftData
import Testing
@testable import Caboose

/// Tests for forbidden action words, Copy all ready, filled-copy PDF omission and filename,
/// JSON round-trip persistence, and media deletion with the chat (#461).
struct FormWordsTests {
    @Test func noFormActionOffersForbiddenWords() {
        for action in FormWords.allActions {
            #expect(FormRules.forbiddenHit(in: action) == nil, "forbidden action word found in: \(action)")
        }
        // Prove the gate itself detects real violations.
        #expect(FormRules.forbiddenHit(in: "Submit form") == "submit")
        #expect(FormRules.forbiddenHit(in: "Send to school") == "send")
        #expect(FormRules.forbiddenHit(in: "Upload PDF") == "upload")
        #expect(FormRules.forbiddenHit(in: "File form") == "file")
        #expect(FormRules.forbiddenHit(in: "Auto-fill PDF") == "auto-fill")
        #expect(FormRules.forbiddenHit(in: "Autofill now") == "autofill")
        #expect(FormRules.forbiddenHit(in: "Sign document") == "sign")
    }

    @Test func languageNamesReadAsWordsNotCodes() {
        #expect(FormWords.languageName("de") == "German")
        #expect(FormWords.languageName("German") == "German")
        #expect(FormWords.waitingTag(language: "de") == "German · waiting")
        #expect(FormWords.actionGetPack(language: "de") == "Get German pack")
        #expect(FormWords.packPromptBody(language: "de").contains("the German pack"))
    }

    @Test func requiredExactLabelsArePresent() {
        #expect(FormWords.menuTitle == "Fill a form")
        #expect(FormWords.stateReady == "Ready")
        #expect(FormWords.stateCheck == "Check")
        #expect(FormWords.stateUnknown == "Unknown")
        #expect(FormWords.stateNeedsLook == "Needs a look")
        #expect(FormWords.stateAlreadyWritten == "Already written")
        #expect(FormWords.stateLocked == "Locked")
        #expect(FormWords.stateSignByHand == "Sign by hand")
        #expect(FormWords.actionCopy == "Copy")
        #expect(FormWords.actionConfirmAndCopy == "Confirm and copy")
        #expect(FormWords.actionEdit == "Edit")
        #expect(FormWords.actionNotSure == "Not sure")
        #expect(FormWords.actionTypeIt == "Type it")
        #expect(FormWords.actionRetake == "Retake")
        #expect(FormWords.actionAddPage == "Add page")
        #expect(FormWords.rememberTitle == "Remember this answer")
        #expect(FormWords.actionKeep == "Keep")
        #expect(FormWords.actionNotNow == "Not now")
        #expect(FormWords.actionMarkDone == "Mark done")
        #expect(FormWords.actionSaveFilledCopy == "Save filled copy")
        #expect(FormWords.actionCopyAllReady == "Copy all ready")
        #expect(FormWords.actionShowOriginal == "Show original")
        #expect(FormWords.actionReadAgain == "Read again")
        #expect(FormWords.actionTryAgain == "Try again")
        #expect(FormWords.actionTranslateAgain == "Translate again")
        #expect(FormWords.actionRetry == "Retry")
        #expect(FormWords.actionChooseModel == "Choose a model")
        #expect(FormWords.truncatedTitle == "The server cut its reply short.")
        #expect(FormWords.noModelTitle == "No model is set up.")
        #expect(FormWords.notTranslatedPill == "Not translated")
        #expect(FormWords.checkTranslationPill == "Check translation")
        #expect(FormWords.sourceOnDevice == "Translated on this iPhone")
        #expect(FormWords.onDeviceSettingTitle == "Translate forms on this phone")
        #expect(FormWords.whichChild == "Which child?")
        #expect(FormWords.copied == "Copied")
    }

    @Test func copyAllReadyJoinsReadyAnswersInPrintedOrder() {
        let card = FormCard(
            title: "Music school enrolment",
            fields: [
                FormAnswerField(page: 2, number: 6, label: "Previous experience", originalLabel: "Bisherige Erfahrung", state: .check, answer: "2 years"),
                FormAnswerField(page: 1, number: 2, label: "Date of birth", originalLabel: "Geburtsdatum", state: .ready, answer: "12 May 2019"),
                FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, answer: "Mila Hartwig"),
                FormAnswerField(page: 2, number: 8, label: "ID document number", originalLabel: "Ausweisnummer", state: .locked),
            ]
        )
        #expect(card.copyAllReadyText == "Child's name: Mila Hartwig\nDate of birth: 12 May 2019")
    }

    @Test func savedPdfOmitsLockedFieldsAndSignatureAndUsesPlainFilename() throws {
        let dec30 = try #require(BillCheck.date("2026-12-30"))
        let card = FormCard(
            title: "Music school enrolment",
            subtitle: "Musikschule Auenfeld",
            expectedPages: 2,
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, answer: "Mila Hartwig", source: AnswerSource(kind: .people, label: "Mila", relation: "your daughter")),
                FormAnswerField(page: 1, number: 3, label: "Address", originalLabel: "Anschrift", state: .ready, answer: "Kastanienring 14, 21073 Auenfeld", source: AnswerSource(kind: .aboutMe, label: "Home address")),
                FormAnswerField(page: 2, number: 8, label: "ID document number", originalLabel: "Ausweisnummer", kind: .locked, lockedKind: .idNumber, state: .locked),
                FormAnswerField(page: 2, number: 9, label: "Signature", originalLabel: "Unterschrift", kind: .signature, state: .signByHand),
            ]
        )
        #expect(card.filledCopyFileName(now: dec30) == "Music school enrolment, 30 Dec 2026")
        let data = FormPdf.render(card, now: dec30) { _ in nil }
        let doc = try #require(PDFDocument(data: data))
        #expect(doc.pageCount == 1)
        let text = doc.string ?? ""
        #expect(text.contains("Mila Hartwig"))
        #expect(text.contains("Kastanienring 14, 21073 Auenfeld"))
        #expect(text.contains("From People: Mila, your daughter"))
        #expect(!text.contains("Ausweisnummer"))
        #expect(!text.contains("ID document number"))
        #expect(!text.contains("Unterschrift"))
        #expect(!text.contains("Signature"))
    }

    @Test func jsonRoundTripAndChatDeleteRemovesStoredMedia() throws {
        let store = try Store.temporary()
        defer { store.discard() }
        let pageFile = try store.keep(Data("page".utf8), as: "jpg")
        let cropFile = try store.keep(Data("crop".utf8), as: "jpg")

        let card = FormCard(
            title: "Music school enrolment",
            expectedPages: 1,
            pages: [FormPaperPage(number: 1, file: pageFile, lines: ["Name des Kindes"])],
            fields: [FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, crop: cropFile, answer: "Mila Hartwig")]
        )
        let decoded = try #require(FormCard(card.text))
        #expect(decoded.title == card.title)
        #expect(decoded.fields == card.fields)
        #expect(decoded.files == [pageFile, cropFile])

        let chat = Chat(title: FormCard.chatTitle(), system: "")
        let entry = Entry(order: 0, role: .system, kind: .form, text: card.text)
        store.context.insert(chat)
        store.context.insert(entry)
        entry.chat = chat
        try store.context.save()

        #expect(FileManager.default.fileExists(atPath: store.media.appending(path: pageFile).path))
        #expect(FileManager.default.fileExists(atPath: store.media.appending(path: cropFile).path))

        store.delete(chat)
        #expect(!FileManager.default.fileExists(atPath: store.media.appending(path: pageFile).path))
        #expect(!FileManager.default.fileExists(atPath: store.media.appending(path: cropFile).path))
    }

    @Test func savedPdfWithMoreThanFourteenFieldsFitsWithoutDroppingRows() throws {
        let dec30 = try #require(BillCheck.date("2026-12-30"))
        let fields = (1...20).map { i in
            FormAnswerField(
                page: i <= 10 ? 1 : 2,
                number: i,
                label: "Field \(i)",
                originalLabel: "Feld \(i)",
                state: .ready,
                answer: "Answer-\(i)",
                source: AnswerSource(kind: .aboutMe, label: "Home")
            )
        }
        let card = FormCard(title: "Long enrolment", expectedPages: 2, fields: fields)
        let data = FormPdf.render(card, now: dec30) { _ in nil }
        let doc = try #require(PDFDocument(data: data))
        #expect(doc.pageCount == 1)
        let text = doc.string ?? ""
        for i in 1...20 {
            #expect(text.contains("Answer-\(i)"), "missing Answer-\(i) in rendered PDF")
        }
    }

    @Test func savedPdfDropsAllDocumentMetadata() throws {
        let dec30 = try #require(BillCheck.date("2026-12-30"))
        let card = FormCard(
            title: "Music school enrolment",
            expectedPages: 1,
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, answer: "Mila Hartwig"),
                FormAnswerField(page: 1, number: 2, label: "ID document number", originalLabel: "Ausweisnummer", kind: .locked, lockedKind: .idNumber, state: .locked, answer: "SECRET-ID-9988"),
            ]
        )
        let data = FormPdf.render(card, now: dec30) { _ in nil }
        let doc = try #require(PDFDocument(data: data))
        #expect(doc.pageCount == 1)
        let attrs = doc.documentAttributes ?? [:]
        for key in [
            PDFDocumentAttribute.titleAttribute,
            PDFDocumentAttribute.authorAttribute,
            PDFDocumentAttribute.subjectAttribute,
            PDFDocumentAttribute.keywordsAttribute,
            PDFDocumentAttribute.creatorAttribute,
            PDFDocumentAttribute.producerAttribute,
            PDFDocumentAttribute.creationDateAttribute,
            PDFDocumentAttribute.modificationDateAttribute,
        ] {
            #expect(attrs[key] == nil, "unexpected PDF attribute \(key.rawValue)")
        }
        let raw = String(decoding: data, as: UTF8.self)
        #expect(!raw.contains("Quartz PDFContext") && !raw.contains("/CreationDate") && !raw.contains("/ModDate") && !raw.contains("SECRET-ID-9988"))
    }
}

@MainActor struct FormDeskTests {
    private func makeFixture() throws -> (AppModel, ChatModel, Store, String) {
        let suite = "form-desk-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        let store = try tempStore()
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        let chat = ChatModel(app)
        return (app, chat, store, suite)
    }

    @Test func editWithoutRememberLeavesAboutMeUnchangedAndRememberKeepsLabelDateAndUndo() throws {
        let (app, chat, _, suite) = try makeFixture()
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }

        let oldDate = try #require(BillCheck.date("2026-11-04"))
        let memory = Memory(text: "Home address: Kastanienring 14, 21073 Auenfeld", learned: false)
        memory.topic = "home"
        memory.created = oldDate
        app.store.context.insert(memory)
        try app.store.context.save()

        let field = FormAnswerField(
            page: 1,
            number: 3,
            label: "Address",
            originalLabel: "Anschrift",
            kind: .address,
            state: .ready,
            answer: "Kastanienring 14, 21073 Auenfeld",
            source: AnswerSource(kind: .aboutMe, label: "Home address", memoryId: memory.id)
        )
        let entry = chat.put(FormCard(title: "Music school enrolment", fields: [field]))

        chat.saveFormEdit(entry, fieldId: field.id, answer: "Birkenweg 9, 21073 Auenfeld", remember: false, copyAfter: false)
        #expect(memory.text == "Home address: Kastanienring 14, 21073 Auenfeld")
        #expect(entry.form?.fields[0].answer == "Birkenweg 9, 21073 Auenfeld")
        #expect(entry.form?.fields[0].source?.kind == .typed)
        #expect(entry.form?.copiedOrConfirmedAny == true)

        chat.saveFormEdit(entry, fieldId: field.id, answer: "Lindenallee 3, 21073 Auenfeld", remember: true, copyAfter: false)
        #expect(memory.text == "Home address: Lindenallee 3, 21073 Auenfeld")
        #expect(memory.thing.saved)
        #expect(entry.form?.fields[0].source?.label == "Home address")
        #expect(entry.form?.fields[0].source?.date == FormMatch.formatDate(.now))

        let undo = try #require(chat.aboutBack?.undo)
        undo()
        #expect(memory.text == "Home address: Kastanienring 14, 21073 Auenfeld")
    }

    @Test func teachFormAnswerEnablesSaveFilledCopy() throws {
        let (_, chat, _, suite) = try makeFixture()
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }

        let field = FormAnswerField(page: 2, number: 6, label: "Preferred instrument", originalLabel: "Wunschinstrument", kind: .text, state: .unknown)
        let entry = chat.put(FormCard(title: "Music school enrolment", fields: [field]))

        chat.teachFormAnswer(entry, fieldId: field.id, answer: "Violin", keep: false)
        let saved = try #require(entry.form)
        #expect(saved.copiedOrConfirmedAny)
        #expect(saved.pdfFields.count == 1)
        #expect(saved.fields[0].answer == "Violin")
    }

    @Test func confirmAndCopyTurnsEarlierFormCheckIntoReady() throws {
        let (_, chat, _, suite) = try makeFixture()
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }

        let field = FormAnswerField(
            page: 2,
            number: 7,
            label: "Previous experience",
            originalLabel: "Bisherige Erfahrung",
            kind: .experience,
            state: .check,
            answer: "2 years",
            source: AnswerSource(kind: .earlierForm, label: "Workshop signup", date: "4 Nov 2026")
        )
        let entry = chat.put(FormCard(title: "Music school enrolment", fields: [field]))

        let copied = chat.copyFormAnswerField(entry, fieldId: field.id, confirm: true)
        #expect(copied == "2 years")
        let updated = try #require(entry.form)
        #expect(updated.fields[0].state == .ready)
        #expect(updated.fields[0].confirmed)
        #expect(updated.fields[0].copied)
        #expect(updated.copiedOrConfirmedAny)
    }

    @Test func notSureClearsSuggestionWithoutSaving() throws {
        let (app, chat, _, suite) = try makeFixture()
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }

        let field = FormAnswerField(
            page: 2,
            number: 7,
            label: "Previous experience",
            originalLabel: "Bisherige Erfahrung",
            kind: .experience,
            state: .check,
            answer: "2 years",
            source: AnswerSource(kind: .earlierForm, label: "Workshop signup", date: "4 Nov 2026")
        )
        let entry = chat.put(FormCard(title: "Music school enrolment", fields: [field]))

        chat.dismissFormAnswerField(entry, fieldId: field.id)
        let updated = try #require(entry.form)
        #expect(updated.fields[0].state == .unknown)
        #expect(updated.fields[0].answer == nil)
        #expect(updated.fields[0].source == nil)
        #expect(updated.fields[0].dismissed)
        #expect(app.memories.all.isEmpty)
    }
}

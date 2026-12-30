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
        #expect(FormWords.actionChooseModel == "Choose a model")
        #expect(FormWords.whichChild == "Which child?")
        #expect(FormWords.copied == "Copied")
    }

    @Test func copyAllReadyJoinsReadyAnswersInPrintedOrder() {
        let card = FormCard(
            title: "Music school enrolment",
            fields: [
                FormField(page: 2, number: 6, label: "Previous experience", originalLabel: "Bisherige Erfahrung", state: .check, answer: "2 years"),
                FormField(page: 1, number: 2, label: "Date of birth", originalLabel: "Geburtsdatum", state: .ready, answer: "12 May 2019"),
                FormField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, answer: "Mila Hartwig"),
                FormField(page: 2, number: 8, label: "ID document number", originalLabel: "Ausweisnummer", state: .locked),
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
                FormField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, answer: "Mila Hartwig", source: AnswerSource(kind: .people, label: "Mila", relation: "your daughter")),
                FormField(page: 1, number: 3, label: "Address", originalLabel: "Anschrift", state: .ready, answer: "Kastanienring 14, 21073 Auenfeld", source: AnswerSource(kind: .aboutMe, label: "Home address")),
                FormField(page: 2, number: 8, label: "ID document number", originalLabel: "Ausweisnummer", kind: .locked, lockedKind: .idNumber, state: .locked),
                FormField(page: 2, number: 9, label: "Signature", originalLabel: "Unterschrift", kind: .signature, state: .signByHand),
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
            pages: [FormPage(number: 1, file: pageFile, lines: ["Name des Kindes"])],
            fields: [FormField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, crop: cropFile, answer: "Mila Hartwig")]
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
}

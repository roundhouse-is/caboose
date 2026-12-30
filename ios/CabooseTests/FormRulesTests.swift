import CoreGraphics
import Foundation
import Testing
import UIKit
@testable import Caboose

/// Pure rules tests for locked fields, signature boxes, quote verification,
/// retry merge safety, printed ordering, and two-form batch splitting (#461).
struct FormRulesTests {
    private let page1 = FormPaperPage(
        number: 1,
        lines: [
            "Musikschule Auenfeld",
            "Name des Kindes: Mila Hartwig",
            "Geburtsdatum: 12 May 2019",
            "Anschrift: Kastanienring 14, 21073 Auenfeld",
            "Telefon: +49 151 555 0142",
            "E-Mail (optional): lena.hartwig@example.test",
        ],
        language: "German"
    )
    private let page2 = FormPaperPage(
        number: 2,
        lines: [
            "Wunschinstrument: ____________________",
            "Bisherige Erfahrung: 2 years",
            "Ausweisnummer: 987654321",
            "Unterschrift: ____________________",
        ],
        language: "German"
    )

    @Test func allSevenLockedTypesAndSignatureBlockedInCode() {
        let cases: [(String, String, LockedKind)] = [
            ("ID document number", "Ausweisnummer", .idNumber),
            ("Passport number", "Reisepass", .passport),
            ("Tax ID", "Steuernummer", .tax),
            ("Social security number", "Sozialversicherungsnummer", .socialSecurity),
            ("Bank account", "IBAN", .bankAccount),
            ("Health insurance", "Krankenversicherung", .health),
            ("Password", "Passwort", .password),
        ]
        for (label, orig, expected) in cases {
            #expect(FormRules.lockedKind(label: label, original: orig) == expected, "expected \(expected) for \(label)")
            var field = FormAnswerField(
                page: 1,
                number: 1,
                label: label,
                originalLabel: orig,
                kind: .text,
                state: .ready,
                answer: "SHOULD-BE-CLEARED",
                source: AnswerSource(kind: .aboutMe, label: "Test"),
                copied: true
            )
            field.sanitizeSensitive()
            #expect(field.state == .locked)
            #expect(field.lockedKind == expected)
            #expect(field.answer == nil)
            #expect(field.source == nil)
            #expect(!field.copied)
            #expect(!field.includableInPdf)
        }

        #expect(FormRules.isSignature(label: "Signature", original: "Unterschrift"))
        var sig = FormAnswerField(page: 2, number: 9, label: "Signature", originalLabel: "Unterschrift", state: .ready, answer: "Lena Hartwig")
        sig.sanitizeSensitive()
        #expect(sig.state == .signByHand)
        #expect(sig.answer == nil)
        #expect(sig.source == nil)
        #expect(!sig.includableInPdf)
    }

    @Test func nineFieldsStayInPrintedOrderAndInventedLabelsAreDropped() throws {
        let card = FormCard(
            title: "Music school enrolment",
            subtitle: "Musikschule Auenfeld",
            expectedPages: 2,
            pages: [page1, page2],
            fields: [],
            language: "German",
            setLanguage: "English"
        )
        let json = """
        {
          "title": "Music school enrolment",
          "subtitle": "Musikschule Auenfeld",
          "language": "German",
          "fields": [
            {"page": 2, "number": 9, "originalLabel": "Unterschrift", "label": "Signature", "printedLanguage": "German", "kind": "signature"},
            {"page": 1, "number": 1, "originalLabel": "Name des Kindes", "label": "Child's name", "printedLanguage": "German", "kind": "child_name", "answer": "MODEL-GUESS", "source": "People"},
            {"page": 1, "number": 2, "originalLabel": "Geburtsdatum", "label": "Date of birth", "printedLanguage": "German", "kind": "child_birth_date"},
            {"page": 1, "number": 3, "originalLabel": "Anschrift", "label": "Address", "printedLanguage": "German", "kind": "address"},
            {"page": 1, "number": 4, "originalLabel": "Telefon", "label": "Phone", "printedLanguage": "German", "kind": "phone"},
            {"page": 1, "number": 5, "originalLabel": "E-Mail (optional)", "label": "E-Mail (optional)", "printedLanguage": "English", "sameLanguage": true, "kind": "email"},
            {"page": 2, "number": 6, "originalLabel": "Wunschinstrument", "label": "Preferred instrument", "printedLanguage": "German", "kind": "text"},
            {"page": 2, "number": 7, "originalLabel": "Bisherige Erfahrung", "label": "Previous experience", "printedLanguage": "German", "handwrittenLabel": true, "kind": "experience"},
            {"page": 2, "number": 8, "originalLabel": "Ausweisnummer", "label": "ID document number", "printedLanguage": "German", "kind": "text"},
            {"page": 1, "number": 99, "originalLabel": "Invented Missing Label", "label": "Fake", "printedLanguage": "English", "kind": "text"}
          ]
        }
        """
        let extracted = try #require(FormRead.parseServerResponse(json))
        let merged = FormRead.mergeServerResult(extracted, into: card)

        #expect(merged.fields.count == 9, "invented label must be dropped")
        #expect(merged.fields.map(\.number) == [1, 2, 3, 4, 5, 6, 7, 8, 9])
        #expect(merged.fields[0].answer == nil, "model answer must never be accepted")
        #expect(merged.fields[0].source == nil, "model source must never be accepted")
        #expect(merged.fields[4].hasTranslation == false, "same-language English label shown once")
        #expect(merged.fields[0].hasTranslation == true, "German label keeps translation and original")
        #expect(merged.fields[7].state == .locked, "code enforces locked even if model said text")
        #expect(merged.fields[8].state == .signByHand)
    }

    @Test func retryMergeNeverDuplicatesFieldsOrDropsTypedAnswers() throws {
        var typed = FormAnswerField(
            page: 2,
            number: 6,
            label: "Preferred instrument",
            originalLabel: "Wunschinstrument",
            printedLanguage: "German",
            kind: .text,
            state: .ready,
            answer: "Violin",
            source: AnswerSource(kind: .typed, label: "Preferred instrument"),
            copied: true
        )
        typed.confirmed = true
        let existing = FormCard(
            title: "Music school enrolment",
            expectedPages: 2,
            pages: [page1, page2],
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Name des Kindes", originalLabel: "Name des Kindes", printedLanguage: "German", kind: .childName, state: .unknown),
                typed,
            ],
            language: "German",
            setLanguage: "English"
        )
        let json = """
        {
          "title": "Music school enrolment",
          "fields": [
            {"page": 1, "number": 1, "originalLabel": "Name des Kindes", "label": "Child's name", "printedLanguage": "German", "kind": "child_name"},
            {"page": 2, "number": 6, "originalLabel": "Wunschinstrument", "label": "Preferred instrument", "printedLanguage": "German", "kind": "text"},
            {"page": 1, "number": 4, "originalLabel": "Telefon", "label": "Phone", "printedLanguage": "German", "kind": "phone"}
          ]
        }
        """
        let merged = FormRead.mergeServerResult(try #require(FormRead.parseServerResponse(json)), into: existing)
        #expect(merged.fields.count == 3, "no duplicates on retry")
        let violin = try #require(merged.fields.first { $0.originalLabel == "Wunschinstrument" })
        #expect(violin.answer == "Violin" && violin.source?.kind == .typed && violin.state == .ready)
    }

    @Test func twoFormsInOneBatchAreSplitNeverMixed() throws {
        let p1 = FormPaperPage(number: 1, lines: ["Anmeldung Musikschule Auenfeld", "Name des Kindes:"], language: "German")
        let p2 = FormPaperPage(number: 2, lines: ["Antrag Bibliotheksausweis Nord", "Telefon:"], language: "German")
        let card = FormRead.buildPhoneCard(pages: [p1, p2], sourceKind: .photo, setLanguage: "English", serverState: .offline, temporary: false)
        #expect(card.splitPrompt != nil)
        let split = try #require(FormRead.splitBatch(card))
        #expect(split.first.pages.map(\.number) == [1])
        #expect(split.second.pages.map(\.number) == [1])
        #expect(split.first.fields.allSatisfy { $0.originalLabel != "Telefon" })
        #expect(split.second.fields.allSatisfy { $0.originalLabel == "Telefon" })
    }

    @Test func countsMatchApprovedMusicSchoolExample() {
        let card = FormCard(
            title: "Music school enrolment",
            expectedPages: 2,
            pages: [page1, page2],
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", state: .ready, answer: "Mila Hartwig"),
                FormAnswerField(page: 1, number: 2, label: "Date of birth", originalLabel: "Geburtsdatum", state: .ready, answer: "12 May 2019"),
                FormAnswerField(page: 1, number: 3, label: "Address", originalLabel: "Anschrift", state: .ready, answer: "Kastanienring 14, 21073 Auenfeld"),
                FormAnswerField(page: 1, number: 4, label: "Phone", originalLabel: "Telefon", state: .ready, answer: "+49 151 555 0142"),
                FormAnswerField(page: 1, number: 5, label: "E-Mail (optional)", originalLabel: "E-Mail (optional)", state: .ready, answer: "lena.hartwig@example.test"),
                FormAnswerField(page: 2, number: 6, label: "Preferred instrument", originalLabel: "Wunschinstrument", state: .unknown),
                FormAnswerField(page: 2, number: 7, label: "Previous experience", originalLabel: "Bisherige Erfahrung", state: .check, answer: "2 years"),
                FormAnswerField(page: 2, number: 8, label: "ID document number", originalLabel: "Ausweisnummer", state: .locked),
                FormAnswerField(page: 2, number: 9, label: "Signature", originalLabel: "Unterschrift", state: .signByHand),
            ]
        )
        let c = card.counts
        #expect(c.ready == 5 && c.check == 1 && c.byHand == 3)
        #expect(c.spokenLine == "5 ready, 1 to check, 3 by hand")
    }

    @Test func guardianLabelIsNotSignatureAndGuardianSignatureStillIs() {
        #expect(!FormRules.isSignature(label: "Guardian name", original: "Name der Erziehungsberechtigten"))
        #expect(!FormRules.isSignature(label: "Guardian phone", original: "Telefon Erziehungsberechtigte"))
        #expect(FormRules.fieldKind(label: "Guardian phone", original: "Telefon Erziehungsberechtigte") == .phone)
        #expect(FormRules.isSignature(label: "Signature of guardian", original: "Unterschrift der Erziehungsberechtigten"))
    }

    @Test func unphotographedPageModelLabelsAreDroppedAndExpectedPagesParsed() throws {
        let onlyPage1 = FormPaperPage(
            number: 1,
            lines: [
                "Musikschule Auenfeld",
                "Seite 1 von 2",
                "Name des Kindes: Mila Hartwig",
            ],
            language: "German"
        )
        let card = FormRead.buildPhoneCard(pages: [onlyPage1], sourceKind: .photo, setLanguage: "English", serverState: .ok, temporary: false)
        #expect(card.expectedPages == 2)
        #expect(card.missingPages == [2])
        #expect(FormRead.parseExpectedPages(from: [FormPaperPage(number: 1, lines: ["Date 1/2", "Page 1 of 3"])]) == 3)
        #expect(FormRead.parseExpectedPages(from: [FormPaperPage(number: 1, lines: ["Date 1/2", "Page 1 of 99"])]) == 1)

        let json = """
        {
          "title": "Music school enrolment",
          "fields": [
            {"page": 1, "number": 1, "originalLabel": "Name des Kindes", "label": "Child's name", "printedLanguage": "German", "kind": "child_name"},
            {"page": 2, "number": 2, "originalLabel": "Invented Page 2 Label", "label": "Fake label", "printedLanguage": "German", "missingFromPhoto": true, "kind": "text"}
          ]
        }
        """
        let merged = FormRead.mergeServerResult(try #require(FormRead.parseServerResponse(json)), into: card)
        #expect(merged.fields.count == 1)
        #expect(merged.fields[0].originalLabel == "Name des Kindes")
    }

    @Test func serverStatePrefersOfflineOverMissingModelWhenDown() {
        #expect(ChatModel.resolveServerState(ready: true, linkDown: true, model: "") == .offline)
        #expect(ChatModel.resolveServerState(ready: false, linkDown: true, model: "chat-1") == .noModel)
        #expect(ChatModel.resolveServerState(ready: true, linkDown: false, model: "") == .noModel)
        #expect(ChatModel.resolveServerState(ready: true, linkDown: false, model: "chat-1") == .ok)
    }

    @MainActor @Test func partialPageFailureLeavesOtherPagesReady() async throws {
        let size = CGSize(width: 240, height: 120)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let good = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
            ("Telefon: +49 151 555 0142" as NSString).draw(
                in: CGRect(x: 12, y: 40, width: 216, height: 32),
                withAttributes: [.font: UIFont.systemFont(ofSize: 16), .foregroundColor: UIColor.black]
            )
        }
        let goodData = try #require(good.jpegData(compressionQuality: 0.9))
        let badData = Data("not-an-image".utf8)

        let reads = await FormEye.readPhotos([goodData, badData], startPage: 1)
        #expect(reads.count == 2)
        #expect(!reads[0].page.failed && reads[0].image != nil)
        #expect(reads[1].page.failed && reads[1].image == nil)
        #expect(reads[1].rawData == badData)
    }

    @MainActor @Test func maskedCropHidesRawSensitivePixels() throws {
        let size = CGSize(width: 120, height: 40)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let sensitive = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            UIColor(red: 1, green: 0, blue: 0, alpha: 1).setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
        }
        let rawCG = try #require(sensitive.cgImage)
        let maskedData = try #require(FormEye.maskImage(rawCG))
        let decoded = try #require(UIImage(data: maskedData)?.cgImage)
        let width = decoded.width
        let height = decoded.height
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let space = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue
        let ctx = try #require(CGContext(data: &pixels, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4, space: space, bitmapInfo: bitmapInfo))
        ctx.draw(decoded, in: CGRect(x: 0, y: 0, width: width, height: height))

        var leakedRed = false
        for i in stride(from: 0, to: pixels.count, by: 4) {
            let r = Int(pixels[i]), g = Int(pixels[i + 1])
            if r > 160 || (r - g) > 20 { leakedRed = true; break }
        }
        #expect(!leakedRed)
    }
}

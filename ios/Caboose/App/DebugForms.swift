#if DEBUG
import Foundation
import SwiftData
import SwiftUI
import UIKit

extension Debug {
    static var formSeed: String? { env["CABOOSE_SEED_FORM"] }

    /// Invented Music school enrolment fixture (all names, addresses, phones, emails and dates invented)
    /// used for `FormShotsUITests` across every approved screen and state.
    @MainActor
    static func seedForm(_ app: AppModel, router: Router) {
        guard let mode = formSeed else { return }
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil {
            app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
            app.settings.out = false
        }
        app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) {
            app.settings.look = l
        }

        let ctx = app.store.context
        let chat = Chat(title: FormCard.chatTitle(), system: "")
        ctx.insert(chat)

        let page1Name = saveSeedPage(store: app.store, title: "Musikschule Auenfeld", lines: [
            "Name des Kindes: Mila Hartwig",
            "Geburtsdatum: 12 May 2019",
            "Anschrift: Kastanienring 14, 21073 Auenfeld",
            "Telefon: +49 151 555 0142",
            "E-Mail (optional): lena.hartwig@example.test",
        ])
        let page2Name = saveSeedPage(store: app.store, title: "Musikschule Auenfeld (2)", lines: [
            "Wunschinstrument: ____________________",
            "Bisherige Erfahrung: 2 years",
            "Ausweisnummer: [masked]",
            "Unterschrift: ____________________",
        ])

        var card = inventedMusicSchoolForm(page1: page1Name, page2: page2Name)

        switch mode {
        case "menu":
            let model = router.model(chat)
            router.path = [.chat(model)]
            return
        case "server-away":
            card.serverState = .offline
            card.fields = [
                FormAnswerField(page: 1, number: 1, label: "Name des Kindes", originalLabel: "Name des Kindes", printedLanguage: "German", kind: .childName, state: .unknown),
                FormAnswerField(page: 1, number: 2, label: "Telefon", originalLabel: "Telefon", printedLanguage: "German", kind: .phone, state: .unknown),
                FormAnswerField(page: 1, number: 3, label: "E-Mail (optional)", originalLabel: "E-Mail (optional)", printedLanguage: "English", kind: .email, state: .unknown),
            ]
        case "no-model":
            card.serverState = .noModel
            card.fields = [
                FormAnswerField(page: 1, number: 1, label: "Name des Kindes", originalLabel: "Name des Kindes", printedLanguage: "German", kind: .childName, state: .unknown),
                FormAnswerField(page: 1, number: 2, label: "Telefon", originalLabel: "Telefon", printedLanguage: "German", kind: .phone, state: .unknown),
            ]
        case "blurry-missing":
            card.expectedPages = 2
            card.pages = [FormPaperPage(number: 1, file: page1Name, lines: ["Bisherige Erfahrung:"], language: "German")]
            card.fields = [
                FormAnswerField(page: 1, number: 1, label: "Previous experience", originalLabel: "Bisherige Erfahrung", printedLanguage: "German", handwrittenLabel: true, kind: .experience, state: .needsLook, blurry: true),
                FormAnswerField(page: 2, number: 2, label: "Notes", originalLabel: "Bemerkungen", printedLanguage: "German", kind: .notes, state: .notInPhoto, missingFromPhoto: true, missingPageNote: FormWords.fieldOnMissingPage(2)),
            ]
        case "already-written":
            card.fields = [
                FormAnswerField(page: 2, number: 6, label: "Preferred instrument", originalLabel: "Wunschinstrument", printedLanguage: "German", handwrittenLabel: true, handwrittenValue: true, writtenValue: "Gitarre", writtenTranslation: "Guitar", kind: .text, state: .alreadyWritten),
            ]
        case "two-children":
            card.fields = [
                FormAnswerField(
                    page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", printedLanguage: "German",
                    kind: .childName, state: .unknown, chooserQuestion: FormWords.whichChild,
                    peopleChoices: [
                        PersonChoice(personId: 1, name: "Mila Hartwig", relation: "your daughter", detail: "Born 12 May 2019", birthValue: "2019-05-12"),
                        PersonChoice(personId: 2, name: "Jonas Hartwig", relation: "your son", detail: "Born 3 Sep 2016", birthValue: "2016-09-03"),
                    ]
                ),
            ]
        case "locked":
            card.fields = card.fields.filter { $0.state == .locked || $0.state == .signByHand }
        case "temporary":
            card.temporary = true
        case "translating":
            card = inventedResidenceRegistrationForm(pageFile: page1Name, mode: .translating)
        case "missing-labels":
            card = inventedResidenceRegistrationForm(pageFile: page1Name, mode: .missingLabels)
        case "truncated":
            card = inventedResidenceRegistrationForm(pageFile: page1Name, mode: .truncated)
        case "offline-pack":
            card = inventedResidenceRegistrationForm(pageFile: page1Name, mode: .offlinePack)
        default:
            break
        }

        let entry = Entry(order: 0, role: .system, kind: .form, text: card.text)
        ctx.insert(entry)
        entry.chat = chat
        try? ctx.save()

        let model = router.model(chat)
        router.path = [.chat(model), .form(FormPlace(chat: model, entryId: entry.id))]
    }

    private enum TranslationSeedMode {
        case translating, missingLabels, truncated, offlinePack
    }

    private static func inventedResidenceRegistrationForm(pageFile: String?, mode: TranslationSeedMode) -> FormCard {
        let baseFields: [FormAnswerField] = [
            FormAnswerField(
                page: 1, number: 1, label: "New address", originalLabel: "Neue Wohnung",
                printedLanguage: "German", kind: .address, state: .ready,
                answer: "Birkenweg 22, 21073 Auenfeld",
                source: AnswerSource(kind: .aboutMe, label: "Home address"),
                fieldKey: "p1-c1-f03", column: 1, section: "Address",
                translationSource: mode == .offlinePack ? .onDevice : .server
            ),
            FormAnswerField(
                page: 1, number: 2, label: mode == .translating ? "Einzugsdatum" : "Move-in date",
                originalLabel: "Einzugsdatum",
                printedLanguage: "German", kind: .text, state: .unknown,
                fieldKey: "p1-c1-f04", column: 1, section: "Address",
                translationSource: mode == .translating ? .none : (mode == .offlinePack ? .onDevice : .server),
                translationWaiting: mode == .translating
            ),
            FormAnswerField(
                page: 1, number: 3,
                label: mode == .missingLabels ? "Amtl. Vermerke" : "Official notes",
                originalLabel: "Amtl. Vermerke",
                printedLanguage: "German", kind: .notes, state: .unknown,
                fieldKey: "p1-c2-f02", column: 2, section: "Office use",
                translationSource: mode == .missingLabels ? .none : (mode == .offlinePack ? .onDevice : .server),
                validationFlag: mode == .missingLabels ? .notTranslated : .none
            ),
            FormAnswerField(
                page: 1, number: 4, label: "E-Mail (optional)", originalLabel: "E-Mail (optional)",
                printedLanguage: "English", kind: .email, state: .ready,
                answer: "jonas@example.test",
                source: AnswerSource(kind: .aboutMe, label: "Email"),
                fieldKey: "p1-c2-f05", column: 2, section: "Contact",
                translationSource: mode == .offlinePack ? .onDevice : .server
            ),
            FormAnswerField(
                page: 1, number: 5, label: "Marital status", originalLabel: "Familienstand",
                printedLanguage: "German",
                options: [
                    FormOption(original: "ledig", translated: "Single"),
                    FormOption(original: "verheiratet", translated: "Married"),
                    FormOption(original: "geschieden", translated: mode == .missingLabels ? "" : "Divorced"),
                ],
                kind: .choice, state: .unknown,
                fieldKey: "p1-c1-f09", column: 1, section: "Personal",
                translationSource: mode == .offlinePack ? .onDevice : .server,
                validationFlag: mode == .missingLabels ? .checkTranslation : .none,
                validationNote: mode == .missingLabels ? "2 of 3 options matched" : nil
            ),
            FormAnswerField(
                page: 1, number: 6, label: "ID number", originalLabel: "Ausweisnummer",
                printedLanguage: "German", kind: .locked, lockedKind: .idNumber, state: .locked,
                fieldKey: "p1-c1-f12", column: 1
            ),
            FormAnswerField(
                page: 1, number: 7, label: "Signature", originalLabel: "Unterschrift",
                printedLanguage: "German", kind: .signature, state: .signByHand,
                fieldKey: "p1-c2-f15", column: 2
            ),
        ]

        let status: FormTranslationStatus
        let serverState: FormCard.ServerState
        let source: FormTranslationSource
        var packPrompt: String? = nil
        switch mode {
        case .translating:
            status = .translating; serverState = .ok; source = .server
        case .missingLabels:
            status = .partial; serverState = .ok; source = .server
        case .truncated:
            status = .truncated; serverState = .truncated; source = .server
        case .offlinePack:
            status = .complete; serverState = .ok; source = .onDevice; packPrompt = "German"
        }

        return FormCard(
            title: "Residence registration",
            subtitle: "B\u{00fc}rgeramt Auenfeld",
            sourceKind: .pdf,
            expectedPages: 1,
            pages: [FormPaperPage(number: 1, file: pageFile, lines: baseFields.map(\.originalLabel), language: "German", hasEmbeddedText: true)],
            fields: baseFields,
            language: "German",
            setLanguage: "English",
            serverState: serverState,
            extractionDone: true,
            sourceHash: "seed-hash-55",
            translationStatus: status,
            translationSource: source,
            packPromptLanguage: packPrompt
        )
    }

    private static func inventedMusicSchoolForm(page1: String?, page2: String?) -> FormCard {
        let fields: [FormAnswerField] = [
            FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", printedLanguage: "German", kind: .childName, state: .ready, cropBox: FormRect(x: 0.06, y: 0.14, width: 0.88, height: 0.10), answer: "Mila Hartwig", source: AnswerSource(kind: .people, label: "Mila", relation: "your daughter", personId: 1, proofDetail: "Born 12 May 2019. Tap to open her page.")),
            FormAnswerField(page: 1, number: 2, label: "Date of birth", originalLabel: "Geburtsdatum", printedLanguage: "German", kind: .childBirthDate, state: .ready, cropBox: FormRect(x: 0.06, y: 0.28, width: 0.88, height: 0.10), answer: "12 May 2019", source: AnswerSource(kind: .people, label: "Mila", relation: "your daughter", personId: 1, proofDetail: "Born 12 May 2019. Tap to open her page.")),
            FormAnswerField(page: 1, number: 3, label: "Address", originalLabel: "Anschrift", printedLanguage: "German", kind: .address, state: .ready, cropBox: FormRect(x: 0.06, y: 0.42, width: 0.88, height: 0.10), answer: "Kastanienring 14, 21073 Auenfeld", source: AnswerSource(kind: .aboutMe, label: "Home address")),
            FormAnswerField(page: 1, number: 4, label: "Phone", originalLabel: "Telefon", printedLanguage: "German", kind: .phone, state: .ready, cropBox: FormRect(x: 0.06, y: 0.56, width: 0.88, height: 0.10), answer: "+49 151 555 0142", source: AnswerSource(kind: .aboutMe, label: "Phone")),
            FormAnswerField(page: 1, number: 5, label: "E-Mail (optional)", originalLabel: "E-Mail (optional)", printedLanguage: "English", kind: .email, state: .ready, cropBox: FormRect(x: 0.06, y: 0.70, width: 0.88, height: 0.10), answer: "lena.hartwig@example.test", source: AnswerSource(kind: .aboutMe, label: "Email")),
            FormAnswerField(page: 2, number: 6, label: "Preferred instrument", originalLabel: "Wunschinstrument", printedLanguage: "German", kind: .text, state: .unknown, cropBox: FormRect(x: 0.06, y: 0.14, width: 0.88, height: 0.10)),
            FormAnswerField(page: 2, number: 7, label: "Previous experience", originalLabel: "Bisherige Erfahrung", printedLanguage: "German", handwrittenLabel: true, kind: .experience, state: .check, cropBox: FormRect(x: 0.06, y: 0.28, width: 0.88, height: 0.10), answer: "2 years", source: AnswerSource(kind: .earlierForm, label: "Music workshop", date: "4 Nov 2026")),
            FormAnswerField(page: 2, number: 8, label: "ID document number", originalLabel: "Ausweisnummer", printedLanguage: "German", kind: .locked, lockedKind: .idNumber, state: .locked, cropBox: FormRect(x: 0.06, y: 0.42, width: 0.88, height: 0.10)),
            FormAnswerField(page: 2, number: 9, label: "Signature", originalLabel: "Unterschrift", printedLanguage: "German", kind: .signature, state: .signByHand, cropBox: FormRect(x: 0.06, y: 0.56, width: 0.88, height: 0.12)),
        ]
        return FormCard(
            title: "Music school enrolment",
            subtitle: "Musikschule Auenfeld",
            sourceKind: .photo,
            expectedPages: 2,
            pages: [
                FormPaperPage(number: 1, file: page1, lines: fields.filter { $0.page == 1 }.map(\.originalLabel), language: "German"),
                FormPaperPage(number: 2, file: page2, lines: fields.filter { $0.page == 2 }.map(\.originalLabel), language: "German"),
            ],
            fields: fields,
            language: "German",
            setLanguage: "English"
        )
    }

    private static func saveSeedPage(store: Store, title: String, lines: [String]) -> String? {
        let size = CGSize(width: 600, height: 840)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
            let head: [NSAttributedString.Key: Any] = [.font: UIFont.boldSystemFont(ofSize: 22), .foregroundColor: UIColor.black]
            let body: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 16), .foregroundColor: UIColor.darkGray]
            (title as NSString).draw(in: CGRect(x: 36, y: 40, width: 528, height: 32), withAttributes: head)
            var y: CGFloat = 120
            for line in lines {
                let box = CGRect(x: 36, y: y, width: 528, height: 64)
                UIColor(white: 0.96, alpha: 1).setFill()
                UIBezierPath(roundedRect: box, cornerRadius: 6).fill()
                UIColor(white: 0.75, alpha: 1).setStroke()
                UIBezierPath(roundedRect: box, cornerRadius: 6).stroke()
                (line as NSString).draw(in: box.insetBy(dx: 12, dy: 20), withAttributes: body)
                y += 116
            }
        }
        guard let data = image.jpegData(compressionQuality: 0.85) else { return nil }
        return try? store.keep(data, as: "jpg")
    }
}
#endif

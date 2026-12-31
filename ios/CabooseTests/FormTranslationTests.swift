import CoreGraphics
import Foundation
import Synchronization
import Testing
import UIKit
@testable import Caboose

/// Unit tests covering all five approved form translation slices (#468-#472) using inline
/// invented fixtures (`Bürgeramt Auenfeld`, 55-field two-column `Wohnungsanmeldung`), fake
/// `ChatBackend`, and fake `FormOnDeviceTranslating`. Zero live network or language packs.
struct FormTranslationTests {
    // MARK: - Inline invented 55-field German form fixture

    private static let sharedWords = "M\u{00fc}ller Caf\u{00e9} Stra\u{00df}e \u{6771}\u{4eac} \u{1f4c4}"

    private static func make55FieldCard(extractionDone: Bool = true, sourceLang: String = "German") -> FormCard {
        var fields: [FormAnswerField] = []
        let fixedLabels: [(Int, String, FieldKind, [FormOption])] = [
            (1, "Tagesstempel", .text, []),
            (2, "Amtl. Vermerke", .notes, []),
            (1, "Neue Wohnung", .address, []),
            (2, "Bisherige Wohnung", .address, []),
            (1, "Name", .fullName, []),
            (2, "Name", .personName, []),
            (1, "E-Mail (optional)", .email, []),
            (2, "IBAN", .locked, []),
            (1, "Amtliche Vermerke", .notes, []),
            (2, "Familienstand", .choice, [
                FormOption(original: "ledig"),
                FormOption(original: "verheiratet"),
                FormOption(original: "geschieden"),
            ]),
            (1, "Unterschrift", .signature, []),
        ]
        for i in 1...55 {
            if i <= fixedLabels.count {
                let (col, label, kind, opts) = fixedLabels[i - 1]
                let key = FormRules.makeFieldId(page: 1, column: col, index: i)
                var f = FormAnswerField(
                    page: 1,
                    number: i,
                    label: label,
                    originalLabel: label,
                    printedLanguage: sourceLang,
                    options: opts,
                    kind: kind,
                    state: kind == .locked ? .locked : (kind == .signature ? .signByHand : .unknown),
                    fieldKey: key,
                    column: col,
                    section: col == 1 ? "Neue Wohnung" : "Office use"
                )
                f.sanitizeSensitive()
                fields.append(f)
            } else {
                let col = i.isMultiple(of: 2) ? 2 : 1
                let key = FormRules.makeFieldId(page: 1, column: col, index: i)
                let label = "Feld \(i)"
                fields.append(FormAnswerField(
                    page: 1,
                    number: i,
                    label: label,
                    originalLabel: label,
                    printedLanguage: sourceLang,
                    kind: .text,
                    state: .unknown,
                    fieldKey: key,
                    column: col,
                    section: i <= 28 ? "Personal" : "Address"
                ))
            }
        }
        let page = FormPaperPage(
            number: 1,
            lines: fields.map(\.originalLabel),
            language: sourceLang,
            hasEmbeddedText: true
        )
        return FormCard(
            title: "Wohnungsanmeldung",
            subtitle: "B\u{00fc}rgeramt Auenfeld",
            sourceKind: .pdf,
            expectedPages: 1,
            pages: [page],
            fields: fields,
            language: sourceLang,
            setLanguage: "English",
            extractionDone: extractionDone,
            sourceHash: FormRules.sourceHash(pages: [page], sourceKind: .pdf)
        )
    }

    // MARK: - Slice 1 (#468): Output budget, truncation classification, model roles, image cap

    @Test func outputBudgetExceedsLegacyCapAndFits55Fields() {
        #expect(FormRead.extractMaxOut(hasImages: false, window: 0) >= 4_096)
        #expect(FormRead.extractMaxOut(hasImages: true, window: 0) >= 8_192)
        #expect(Budget.roomy(FormRead.extractMaxOut(hasImages: false, window: 128_000), window: 128_000) >= 8_192)
        #expect(Budget.roomy(FormRead.extractMaxOut(hasImages: true, window: 128_000), window: 128_000) >= 8_192)
        #expect(FormRead.extractMaxOut(hasImages: true, window: 8_192) <= 4_096)
        #expect(FormRead.translateMaxOut(batchCount: 18) >= 1_536)
    }

    @Test func antiOverthinkingLinePresentInFormPrompts() {
        #expect(FormRead.extractSystemPrompt().contains(FormTranslate.antiOverthinkingLine))
        #expect(FormRead.systemPrompt(setLanguage: "English").contains(FormTranslate.antiOverthinkingLine))
        let trPrompt = FormTranslate.systemPrompt(
            sourceLanguage: "German",
            targetLanguage: "English",
            formTitle: "Wohnungsanmeldung",
            glossary: ["Amtl. Vermerke": "Official notes"]
        )
        #expect(trPrompt.contains(FormTranslate.antiOverthinkingLine))
        #expect(trPrompt.contains("\"Amtl. Vermerke\" -> \"Official notes\""))
    }

    @Test func truncationAndBrokenJsonClassifiedSeparatelyFromOffline() async {
        let cutBackend = FakeChatBackend(handler: { _ in
            [.text("{\"fields\":[{\"originalLabel\":\"Name\""), .done(finish: "length", model: "qwen-test")]
        })
        let cutReply = await cutBackend.askReply("qwen-test", messages: [Prompt.message(.user, "hi")], session: "form-extract", seconds: 5, maxOut: 4_096)
        #expect(cutReply.isTruncated)
        #expect(FormRead.classifyExtractionFailure(reply: cutReply, parsed: nil) == .truncated)

        let unspokenBackend = FakeChatBackend(error: ServerError.unspoken)
        let unspokenReply = await unspokenBackend.askReply("qwen-test", messages: [Prompt.message(.user, "hi")], session: "form-extract", seconds: 5, maxOut: 4_096)
        #expect(unspokenReply.isTruncated)
        #expect(FormRead.classifyExtractionFailure(reply: unspokenReply, parsed: nil) == .truncated)

        let brokenStop = AskReply(text: "{\"fields\":[", finish: "stop", failure: nil)
        #expect(FormRead.classifyExtractionFailure(reply: brokenStop, parsed: nil) == .truncated)

        let offlineBackend = FakeChatBackend(error: ServerError.unreachable)
        let offlineReply = await offlineBackend.askReply("qwen-test", messages: [Prompt.message(.user, "hi")], session: "form-extract", seconds: 5, maxOut: 4_096)
        #expect(offlineReply.failure == .offline)
        #expect(FormRead.classifyExtractionFailure(reply: offlineReply, parsed: nil) == .offline)
    }

    @Test func modelRolesResolvePerProviderWithoutForcingExtractOntoHelper() {
        let server = ModelServer(id: "s1", url: "https://rh.example.test", name: "Roundhouse")
        let list = ModelList(
            models: [
                ServerModel(id: "chat-main", kind: "text", alias: false, window: 128_000, vision: true, price: Price(input: 1.0, output: 2.0)),
                ServerModel(id: "fast", kind: "text", alias: true, window: 64_000, vision: false, price: Price(input: 0.2, output: 0.4)),
                ServerModel(id: "custom-reader", kind: "text", alias: true, window: 64_000, vision: true, ocr: true),
                ServerModel(id: "my-translator", kind: "text", alias: true, window: 64_000, vision: false),
            ],
            kinds: true,
            roundhouse: true,
            url: server.url
        )

        // Extraction never silently drops to helper alias when no user mapping overrides it.
        let extractText = ModelRoles.resolve(.extract, in: list, chatModel: "chat-main", server: server)
        #expect(extractText.model == "chat-main")
        #expect(extractText.source == .chatFallback)

        // Vision extraction picks OCR-capable role when needed.
        let extractVision = ModelRoles.resolve(.extract, in: list, chatModel: "chat-main", server: server, needsVision: true)
        #expect(extractVision.model == "custom-reader")
        #expect(extractVision.acceptsImages)

        // Translation on Roundhouse uses declared provider helper default when unmapped.
        let translateAuto = ModelRoles.resolve(.translate, in: list, chatModel: "chat-main", server: server)
        #expect(translateAuto.model == "fast")
        #expect(translateAuto.source == .providerDefault)

        // Explicit user mapping overrides provider default for custom aliases.
        let translateMapped = ModelRoles.resolve(
            .translate,
            in: list,
            chatModel: "chat-main",
            server: server,
            userMappings: [ModelRole.translate.rawValue: "my-translator"]
        )
        #expect(translateMapped.model == "my-translator")
        #expect(translateMapped.source == .userMapping)

        // Non-Roundhouse server with no matching helper or lower-cost hint falls back to chat model.
        let genericServer = ModelServer(id: "s2", url: "https://generic.example.test", name: "Generic")
        let genericList = ModelList(
            models: [ServerModel(id: "solo", kind: "text", alias: false, window: 64_000)],
            kinds: true,
            roundhouse: false,
            url: genericServer.url
        )
        let fallback = ModelRoles.resolve(.translate, in: genericList, chatModel: "solo", server: genericServer)
        #expect(fallback.model == "solo")
        #expect(fallback.source == .chatFallback)
    }

    @MainActor @Test func cappedJpegDownscalesOversizedImagesWithoutUpscaling() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let big = UIGraphicsImageRenderer(size: CGSize(width: 2_400, height: 1_800), format: format).image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 2_400, height: 1_800))
        }
        let bigData = try #require(FormEye.cappedJpeg(try #require(big.cgImage), maxEdge: FormEye.maxSendEdge))
        let decodedBig = try #require(UIImage(data: bigData)?.cgImage)
        #expect(max(decodedBig.width, decodedBig.height) <= 1_600)

        let small = UIGraphicsImageRenderer(size: CGSize(width: 800, height: 600), format: format).image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 800, height: 600))
        }
        let smallData = try #require(FormEye.cappedJpeg(try #require(small.cgImage), maxEdge: FormEye.maxSendEdge))
        let decodedSmall = try #require(UIImage(data: smallData)?.cgImage)
        #expect(decodedSmall.width == 800 && decodedSmall.height == 600)
    }

    // MARK: - Slice 2 (#469): Column-aware clustering and stable IDs

    @Test func columnClusteringKeepsTwoColumnHeadersSeparateAndBandsSplit() {
        let boxes: [FormLineBox] = [
            FormLineBox(text: "B\u{00fc}rgeramt Auenfeld - Wohnungsanmeldung", box: FormRect(x: 0.06, y: 0.04, width: 0.88, height: 0.04)),
            FormLineBox(text: "Tagesstempel", box: FormRect(x: 0.06, y: 0.14, width: 0.36, height: 0.03)),
            FormLineBox(text: "Amtl. Vermerke", box: FormRect(x: 0.54, y: 0.142, width: 0.36, height: 0.03)),
            FormLineBox(text: "Neue Wohnung", box: FormRect(x: 0.06, y: 0.22, width: 0.36, height: 0.03)),
            FormLineBox(text: "Bisherige Wohnung", box: FormRect(x: 0.54, y: 0.221, width: 0.36, height: 0.03)),
            FormLineBox(text: "Name", box: FormRect(x: 0.06, y: 0.30, width: 0.32, height: 0.03)),
            FormLineBox(text: "Name", box: FormRect(x: 0.54, y: 0.302, width: 0.32, height: 0.03)),
            FormLineBox(text: "Wohnungsgeberbest\u{00e4}tigung", box: FormRect(x: 0.06, y: 0.44, width: 0.88, height: 0.04)),
            FormLineBox(text: "Einzugsdatum", box: FormRect(x: 0.06, y: 0.54, width: 0.36, height: 0.03)),
            FormLineBox(text: "Unterschrift", box: FormRect(x: 0.54, y: 0.542, width: 0.36, height: 0.03)),
        ]
        let clustered = FormEye.clusterColumnsWithIndex(boxes)
        #expect(clustered.map(\.box.text) == [
            "B\u{00fc}rgeramt Auenfeld - Wohnungsanmeldung",
            "Tagesstempel",
            "Neue Wohnung",
            "Name",
            "Amtl. Vermerke",
            "Bisherige Wohnung",
            "Name",
            "Wohnungsgeberbest\u{00e4}tigung",
            "Einzugsdatum",
            "Unterschrift",
        ])
        #expect(clustered[0].column == 0)
        #expect(clustered[1].column == 1 && clustered[2].column == 1 && clustered[3].column == 1)
        #expect(clustered[4].column == 2 && clustered[5].column == 2 && clustered[6].column == 2)
        #expect(clustered[7].column == 0)
        #expect(clustered[8].column == 1 && clustered[9].column == 2)
    }

    @Test func duplicatePrintedNameLabelsSurviveMergeWithDistinctIdsAndCrops() throws {
        let boxes = FormEye.clusterColumns([
            FormLineBox(text: "Name", box: FormRect(x: 0.06, y: 0.20, width: 0.32, height: 0.04)),
            FormLineBox(text: "Name", box: FormRect(x: 0.54, y: 0.20, width: 0.32, height: 0.04)),
        ])
        let page = FormPaperPage(number: 1, lines: boxes.map(\.text), lineBoxes: boxes, language: "German", hasEmbeddedText: true)
        let card = FormCard(title: "Wohnungsanmeldung", pages: [page], language: "German", setLanguage: "English")
        let json = """
        {
          "title": "Wohnungsanmeldung",
          "language": "German",
          "fields": [
            {"id": "p1-c1-f01", "page": 1, "column": 1, "number": 1, "section": "Applicant", "originalLabel": "Name", "printedLanguage": "German", "kind": "full_name"},
            {"id": "p1-c2-f02", "page": 1, "column": 2, "number": 2, "section": "Landlord", "originalLabel": "Name", "printedLanguage": "German", "kind": "person_name"}
          ]
        }
        """
        let extracted = try #require(FormRead.parseServerResponse(json))
        let merged = FormRead.mergeServerResult(extracted, into: card)
        #expect(merged.fields.count == 2)
        #expect(merged.fields[0].fieldKey == "p1-c1-f01")
        #expect(merged.fields[1].fieldKey == "p1-c2-f02")
        #expect(merged.fields[0].cropBox?.x != merged.fields[1].cropBox?.x)
        #expect(merged.extractionDone)
        #expect(!merged.sourceHash.isEmpty)

        // Re-merging preserves both distinct duplicate fields without collapsing them.
        let remerged = FormRead.mergeServerResult(extracted, into: merged)
        #expect(remerged.fields.count == 2)
        #expect(remerged.fields.map(\.stableId) == ["p1-c1-f01", "p1-c2-f02"])
    }

    @Test func legacyStoredFormJsonDecodesCleanlyWithDefaults() throws {
        let oldJson = """
        {
          "id": "11111111-1111-1111-1111-111111111111",
          "title": "Legacy form",
          "sourceKind": "photo",
          "expectedPages": 1,
          "pages": [{"number": 1, "lines": ["Telefon: 123"]}],
          "fields": [{"id": "22222222-2222-2222-2222-222222222222", "page": 1, "number": 1, "label": "Phone", "originalLabel": "Telefon"}],
          "language": "German",
          "setLanguage": "English",
          "serverState": "ok"
        }
        """
        let decoded = try #require(FormCard(oldJson))
        #expect(decoded.title == "Legacy form")
        #expect(!decoded.extractionDone)
        #expect(decoded.translations.isEmpty)
        #expect(decoded.fields[0].fieldKey == nil)
        #expect(decoded.fields[0].stableId == "1|telefon")
        #expect(decoded.fields[0].validationFlag == .none)
        #expect(!decoded.pages[0].hasEmbeddedText)
    }

    // MARK: - Slice 3 (#470): Text-only payload, masking, glossary, cache

    @Test func translationPayloadExcludesLockedSignaturesAnswersAndImages() throws {
        var card = Self.make55FieldCard()
        card.fields[0].answer = "SECRET-ANSWER-SHOULD-NOT-LEAVE"
        let missingOnly = Set(["p1-c2-f02", "p1-c1-f09"])
        let subset = FormTranslate.eligibleFields(in: card, onlyIds: missingOnly)
        let payload = FormTranslate.batchPayload(fields: subset, allFields: card.fields)
        #expect(payload.utf8.count < 5_000)
        #expect(payload.contains("p1-c2-f02"))
        #expect(payload.contains("p1-c1-f09"))
        #expect(!payload.contains("p1-c1-f01"))
        #expect(!payload.contains("IBAN"))
        #expect(!payload.contains("Unterschrift"))
        #expect(!payload.contains("SECRET-ANSWER-SHOULD-NOT-LEAVE"))
        #expect(!payload.contains("data:image"))
        #expect(!payload.contains("base64"))

        // Shared non-ASCII words survive exact JSON encoding and decoding.
        var unicodeCard = card
        unicodeCard.fields[0].originalLabel = Self.sharedWords
        let uniPayload = FormTranslate.batchPayload(fields: [unicodeCard.fields[0]], allFields: unicodeCard.fields)
        let parsed = try #require(JSON.parse(uniPayload))
        #expect(parsed["fields"]?.items?.first?["label"]?.text == Self.sharedWords)
    }

    @Test func glossaryGroupsAbbreviationPairsAndStaysBounded() {
        let card = Self.make55FieldCard()
        let glossary = FormTranslate.buildGlossary(title: card.title, fields: card.fields, targetLanguage: "English")
        #expect(glossary.count <= FormTranslate.maxGlossaryTerms)
        #expect(glossary["Amtl. Vermerke"] != nil)
        #expect(glossary["Amtliche Vermerke"] != nil)
        #expect(glossary["E-Mail (optional)"] == "E-Mail (optional)")
        #expect(glossary["IBAN"] == nil, "locked fields must never enter glossary")
        #expect(glossary["Unterschrift"] == nil, "signature fields must never enter glossary")
    }

    @Test func languageSwitchUsesCacheWithoutReExtraction() {
        var card = Self.make55FieldCard()
        let enKey = FormRules.languageKey("English")
        let frKey = FormRules.languageKey("French")
        card.translations[enKey] = [
            "p1-c1-f01": FormFieldTranslation(label: "Date stamp", source: .server),
            "p1-c2-f02": FormFieldTranslation(label: "Official notes", source: .server),
        ]
        card.translations[frKey] = [
            "p1-c1-f01": FormFieldTranslation(label: "Tampon de date", source: .server),
            "p1-c2-f02": FormFieldTranslation(label: "Notes officielles", source: .server),
        ]

        _ = card.applyCachedTranslations(for: "French")
        #expect(card.fields[0].label == "Tampon de date")
        #expect(card.fields[1].label == "Notes officielles")
        #expect(card.fields[0].shownLabel(showOriginal: true) == "Tagesstempel")

        _ = card.applyCachedTranslations(for: "English")
        #expect(card.fields[0].label == "Date stamp")
        #expect(card.fields[1].label == "Official notes")
    }

    // MARK: - Slice 4 (#471): Parallel batches, progress, cancel, validation

    @Test func batchChunkingAndConcurrencySettingsMatchSpec() {
        let card = Self.make55FieldCard()
        let eligible = FormTranslate.eligibleFields(in: card)
        #expect(eligible.count == 53, "55 fields minus IBAN (locked) and Unterschrift (signature)")
        let batches = FormTranslate.makeBatches(eligible)
        #expect(batches.count == 3)
        #expect(batches.allSatisfy { (15...20).contains($0.count) })

        #expect(FormTranslate.resolvedConcurrency(setting: nil, isLocalProgram: false) == 3)
        #expect(FormTranslate.resolvedConcurrency(setting: nil, isLocalProgram: true) == 1)
        #expect(FormTranslate.resolvedConcurrency(setting: 0, isLocalProgram: false) == 3)
        #expect(FormTranslate.resolvedConcurrency(setting: 9, isLocalProgram: false) == 5)
        #expect(FormTranslate.resolvedConcurrency(setting: -2, isLocalProgram: false) == 1)

        var settings = Settings()
        let sv = ModelServer(id: "s1", url: "https://rh.example.test", name: "RH")
        #expect(settings.formParallelism(server: sv, model: "m1", program: nil) == 3)
        #expect(settings.formParallelism(server: sv, model: "m1", program: .ollama) == 1)
        settings.formConcurrency["s1"] = 4
        #expect(settings.formParallelism(server: sv, model: "m1", program: .ollama) == 4)
        settings.formModelConcurrency["s1|m1"] = 2
        #expect(settings.formParallelism(server: sv, model: "m1", program: nil) == 2)
    }

    @Test func validationFlagsLeftoversAndOptionMismatchesWhilePassingAllowlist() {
        let allowlisted = ["E-Mail (optional)", "E-Mail", "IBAN", "Name"]
        for token in allowlisted {
            let res = FormTranslate.validate(
                original: token,
                translated: token,
                originalOptions: [],
                translatedOptions: [],
                sourceLanguage: "German",
                targetLanguage: "English",
                languageDetector: { _ in nil }
            )
            #expect(res.flag == .none, "\(token) should pass allowlist")
        }

        let emptyRes = FormTranslate.validate(
            original: "Amtl. Vermerke",
            translated: "   ",
            originalOptions: [],
            translatedOptions: [],
            sourceLanguage: "German",
            targetLanguage: "English",
            languageDetector: { _ in nil }
        )
        #expect(emptyRes.flag == .notTranslated)

        let sameRes = FormTranslate.validate(
            original: "Amtl. Vermerke",
            translated: "Amtl. Vermerke",
            originalOptions: [],
            translatedOptions: [],
            sourceLanguage: "German",
            targetLanguage: "English",
            languageDetector: { _ in nil }
        )
        #expect(sameRes.flag == .notTranslated)

        let optionMismatch = FormTranslate.validate(
            original: "Familienstand",
            translated: "Marital status",
            originalOptions: ["ledig", "verheiratet", "geschieden"],
            translatedOptions: ["Single", "Married"],
            sourceLanguage: "German",
            targetLanguage: "English",
            languageDetector: { _ in nil }
        )
        #expect(optionMismatch.flag == .checkTranslation)
        #expect(optionMismatch.note == "2 of 3 options matched")

        let langMismatch = FormTranslate.validate(
            original: "Bisherige Wohnanschrift",
            translated: "Fr\u{00fc}here Wohnanschrift",
            originalOptions: [],
            translatedOptions: [],
            sourceLanguage: "German",
            targetLanguage: "English",
            languageDetector: { _ in "German" }
        )
        #expect(langMismatch.flag == .checkTranslation)
        #expect(langMismatch.note == "Still looks like German")
    }

    @Test func parallelRunnerEmitsProgressivelyAndKeepsPartialOnTruncation() async {
        let card = Self.make55FieldCard()
        let callIndex = AtomicBox(0)
        let seenBatches = AtomicBox<[Int]>([])

        let (resultCard, trace) = await FormTranslateRunner.run(
            card: card,
            maxConcurrency: 3,
            translateCall: { _, payload, _ in
                let idx = callIndex.update { current in
                    let prev = current
                    current += 1
                    return prev
                }
                if idx == 1 {
                    return AskReply(text: "{\"translations\":[", finish: "length", failure: .truncated)
                }
                let parsed = JSON.parse(payload)
                let items = (parsed?["fields"]?.items ?? []).map { field -> JSON in
                    let id = field["id"]?.text ?? ""
                    let orig = field["label"]?.text ?? ""
                    let opts = (field["options"]?.items ?? []).map { JSON.string("EN " + ($0.text ?? "")) }
                    return .obj(
                        ("id", .string(id)),
                        ("label", .string(FormTranslate.isAllowedSameAsSource(orig) ? orig : "EN \(orig)")),
                        ("options", .array(opts)),
                        ("writtenTranslation", .string(""))
                    )
                }
                let body = JSON.obj(
                    ("translations", .array(items)),
                    ("glossary", .obj(("Amtl. Vermerke", .string("Official notes"))))
                ).encoded
                return AskReply(text: body, finish: "stop")
            },
            languageDetector: { _ in nil },
            onBatch: { _, progress in
                seenBatches.update { $0.append(progress.completedBatches) }
            }
        )

        #expect(trace.truncated)
        #expect(resultCard.serverState == .truncated)
        #expect(resultCard.translationStatus == .truncated)
        #expect(seenBatches.read { $0.contains(1) && $0.contains(2) && $0.contains(3) })
        #expect(resultCard.translatedCount > 30)
        #expect(resultCard.missingTranslationCount > 0)
        #expect(resultCard.glossaries["en"]?["Amtl. Vermerke"] == "Official notes")
    }

    @Test func parallelRunnerCancelKeepsFinishedBatches() async {
        let card = Self.make55FieldCard()
        let taskHolder = AtomicBox<Task<(card: FormCard, trace: FormTrace), Never>?>(nil)
        let batchCalls = AtomicBox(0)

        let task = Task {
            await FormTranslateRunner.run(
                card: card,
                maxConcurrency: 1,
                translateCall: { _, payload, _ in
                    batchCalls.update { $0 += 1 }
                    let parsed = JSON.parse(payload)
                    let items = (parsed?["fields"]?.items ?? []).map { field -> JSON in
                        let id = field["id"]?.text ?? ""
                        let orig = field["label"]?.text ?? ""
                        return .obj(("id", .string(id)), ("label", .string("Label \(id) \(orig)")), ("options", .array([])), ("writtenTranslation", .string("")))
                    }
                    return AskReply(text: JSON.obj(("translations", .array(items))).encoded, finish: "stop")
                },
                languageDetector: { _ in nil },
                onBatch: { _, progress in
                    if progress.completedBatches == 1 {
                        taskHolder.read { $0?.cancel() }
                    }
                }
            )
        }
        taskHolder.update { $0 = task }
        let (cancelledCard, _) = await task.value
        #expect(cancelledCard.translationStatus == .cancelled)
        #expect(cancelledCard.serverState == .ok)
        #expect(cancelledCard.translatedCount >= 17)
        #expect(batchCalls.read { $0 } < 3)
    }

    // MARK: - Slice 5 (#472): On-device Apple Translation protocol and mixed sources

    @Test func onDeviceLanguageMappingCoversNamesAndCodes() {
        #expect(FormOnDeviceLanguage.code(for: "German") == "de")
        #expect(FormOnDeviceLanguage.code(for: "English") == "en")
        #expect(FormOnDeviceLanguage.code(for: "French") == "fr")
        #expect(FormOnDeviceLanguage.code(for: "de-DE") == "de")
        #expect(FormOnDeviceLanguage.displayName(for: "de") == "German")
    }

    @MainActor @Test func offlineOnDevicePackTranslates55FieldsWithZeroServerCalls() async throws {
        let suite = "form-ondevice-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }

        let store = try tempStore()
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        let chat = ChatModel(app)
        let fake = FakeFormTranslator(status: .installed)
        chat.formTranslator = fake

        let entry = chat.put(Self.make55FieldCard())
        chat.translateAgain(entry)
        try await waitFor { entry.form?.translationStatus == .complete }

        let updated = try #require(entry.form)
        #expect(updated.headerTranslationSource == .onDevice)
        #expect(fake.translateCalls.withLock { $0 } == 1)
        #expect(fake.lastSentIds.withLock { !$0.contains("p1-c2-f08") && !$0.contains("p1-c1-f11") })
        #expect(updated.fields.first { $0.stableId == "p1-c1-f01" }?.label == "Translated p1-c1-f01")
    }

    @MainActor @Test func downloadablePackPromptsOnceAndRespectsNotNow() throws {
        let suite = "form-pack-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }

        let store = try tempStore()
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        let chat = ChatModel(app)
        var card = Self.make55FieldCard()
        card.packPromptLanguage = "German"
        let entry = chat.put(card)

        chat.declineFormPack(entry, language: "German")
        #expect(entry.form?.packPromptLanguage == nil)
        #expect(app.settings.declinedFormPacks.contains("de"))
    }

    @Test func mixedSourcesDetectedOnlyWhenServerAndOnDeviceCoexist() {
        var card = Self.make55FieldCard()
        card.fields[0].translationSource = .server
        card.fields[1].translationSource = .server
        #expect(!card.hasMixedTranslationSources)
        #expect(card.headerTranslationSource == .server)

        card.fields[1].translationSource = .onDevice
        #expect(card.hasMixedTranslationSources)
        #expect(card.headerTranslationSource == .mixed)
    }

    private func waitFor(timeout: Duration = .seconds(3), _ condition: @MainActor () -> Bool) async throws {
        let deadline = ContinuousClock.now + timeout
        while !condition() {
            if ContinuousClock.now >= deadline {
                Issue.record("Timed out waiting for condition")
                return
            }
            try await Task.sleep(for: .milliseconds(10))
        }
    }
}

private nonisolated final class FakeChatBackend: ChatBackend, @unchecked Sendable {
    private let handler: (@Sendable (ChatRequest) -> [ChatEvent])?
    private let error: Error?

    init(handler: @escaping @Sendable (ChatRequest) -> [ChatEvent]) {
        self.handler = handler
        self.error = nil
    }

    init(error: Error) {
        self.handler = nil
        self.error = error
    }

    func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        let handler = self.handler
        let error = self.error
        return AsyncThrowingStream { out in
            if let error {
                out.finish(throwing: error)
                return
            }
            for event in handler?(request) ?? [] {
                out.yield(event)
            }
            out.finish()
        }
    }
}

private nonisolated final class AtomicBox<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var value: T

    init(_ value: T) { self.value = value }

    @discardableResult
    func update<R>(_ body: (inout T) -> R) -> R {
        lock.withLock { body(&value) }
    }

    func read<R>(_ body: (T) -> R) -> R {
        lock.withLock { body(value) }
    }
}

private nonisolated final class FakeFormTranslator: FormOnDeviceTranslating, Sendable {
    let status: FormPackStatus
    let translateCalls = Mutex(0)
    let lastSentIds = Mutex<Set<String>>([])

    init(status: FormPackStatus) {
        self.status = status
    }

    func availability(from source: String, to target: String) async -> FormPackStatus {
        status
    }

    func translate(_ items: [FormOnDeviceItem], from source: String, to target: String) async throws -> [FormOnDeviceResult] {
        translateCalls.withLock { $0 += 1 }
        lastSentIds.withLock { $0 = Set(items.map(\.id)) }
        return items.map { item in
            let label = FormTranslate.isAllowedSameAsSource(item.label) ? item.label : "Translated \(item.id)"
            let opts = item.options.enumerated().map { "Option \($0.offset + 1)" }
            return FormOnDeviceResult(id: item.id, label: label, options: opts, writtenTranslation: item.writtenValue.map { _ in "Translated value" })
        }
    }
}

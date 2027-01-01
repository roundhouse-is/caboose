import Foundation
import Testing
@testable import Caboose

private nonisolated struct Boom: Error, Sendable {}

/// Tests for #480 (redaction engine, placeholder reuse, review decisions, RAM-only vault,
/// per-attachment opt-in toggle, search query redaction, and follow-up isolation).
struct RedactionTests {
    @Test func detectsEveryPIIClassAndRestoresLocally() {
        let input = [
            "Write a short note for Nora Lind (nora.lind@example.test)",
            "at Lindenweg 14, 10115 Auenfeld.",
            "Phone: +49 30 555 0194.",
            "IBAN DE12 0000 0000 0000 1234 56.",
            "Valid IBAN DE89 3704 0044 0532 0130 00.",
            "Card 4111 1111 1111 1111.",
            "Account number: 88234109.",
            "Tax ID: 12 345 678 901.",
            "SSN 123-45-6789.",
        ].joined(separator: " ")

        let vault = RedactionVault()
        let draft = vault.draft(for: input)
        let kinds = Set(draft.items.map(\.kind))
        #expect(kinds.contains(.name))
        #expect(kinds.contains(.email))
        #expect(kinds.contains(.address))
        #expect(kinds.contains(.phone))
        #expect(kinds.contains(.iban))
        #expect(kinds.contains(.card))
        #expect(kinds.contains(.account))
        #expect(kinds.contains(.taxId))
        #expect(kinds.contains(.ssn))

        let sent = vault.commit(draft)
        for secret in ["Nora Lind", "nora.lind@example.test", "Lindenweg 14, 10115 Auenfeld", "+49 30 555 0194", "DE12 0000 0000 0000 1234 56", "DE89 3704 0044 0532 0130 00", "4111 1111 1111 1111", "88234109", "12 345 678 901", "123-45-6789"] {
            #expect(!sent.contains(secret), "leaked \(secret)")
        }
        #expect(sent.contains("[NAME_1]"))
        #expect(sent.contains("[EMAIL_1]"))
        #expect(sent.contains("[IBAN_1]"))
        #expect(sent.contains("[IBAN_2]"))
        #expect(sent.contains("[TAX_1]"))
        #expect(sent.contains("[SSN_1]"))

        let restored = vault.restore(sent)
        #expect(restored == input)
        #expect(!vault.description.contains("Nora"))
        #expect(!vault.debugDescription.contains("nora.lind@example.test"))
    }

    @Test func avoidsFalsePositivesAndPreservesExistingPlaceholdersAndUnicode() {
        let safe = "Order 12345 on 2026-12-31 for Example costs 12.50 EUR. See https://example.test/items/1234567890. Ask [NAME_1] to Confirm."
        let vault = RedactionVault()
        let draft = vault.draft(for: safe)
        #expect(draft.items.isEmpty)
        #expect(vault.commit(draft) == safe)

        let unicode = "Müller, Café, Straße, 東京 🚂: email nora.lind@example.test and phone +49 30 555 0194"
        let out = vault.redact(unicode, enabled: true)
        #expect(out.contains("Müller, Café, Straße, 東京 🚂"))
        #expect(!out.contains("nora.lind@example.test"))
        #expect(!out.contains("+49 30 555 0194"))
        #expect(vault.restore(out) == unicode)
    }

    @Test func resolvesOverlapsAndSupportsEditKeepRemove() throws {
        let text = "Contact Nora Lind at nora.lind@example.test or +49 30 555 0194."
        let vault = RedactionVault()
        var draft = vault.draft(for: text, modelCandidates: [
            RedactionCandidate(kind: .name, start: 21, end: 43, value: "nora.lind@example.test", source: .model),
        ])
        let emailItem = try #require(draft.items.first { $0.original == "nora.lind@example.test" })
        #expect(emailItem.kind == .email, "deterministic email outranks overlapping model name")

        let nameItem = try #require(draft.items.first { $0.kind == .name })
        let phoneItem = try #require(draft.items.first { $0.kind == .phone })
        draft.edit(nameItem.id, to: "[CLIENT_1]")
        draft.keep(emailItem.id)
        draft.remove(phoneItem.id)

        let sent = vault.commit(draft)
        #expect(sent.contains("[CLIENT_1]"))
        #expect(!sent.contains("Nora Lind"))
        #expect(sent.contains("nora.lind@example.test"))
        #expect(!sent.contains("+49 30 555 0194"))
        #expect(vault.restore("Hello [CLIENT_1]") == "Hello Nora Lind")
    }

    @Test func matchesSharedVectorExtensionsAndCustomEdits() {
        let vault = RedactionVault()
        let cases: [(String, String)] = [
            ("Mail müller+note@café-example.test today.", "Mail [EMAIL_1] today."),
            ("Phone: (555) 010-2030 please.", "Phone: [PHONE_1] please."),
            ("Use card 4000 1234 5678 9010 for the test.", "Use card [CARD_1] for the test."),
            ("Check account 1234567890 and routing 021000021.", "Check account [ACCOUNT_1] and routing [ACCOUNT_2]."),
            ("Steuer-ID 12 345 678 901 and VAT DE123456789.", "Steuer-ID [TAX_1] and VAT [TAX_2]."),
            ("SSN 123-45-6789 and 12 345678 A 123.", "SSN [SSN_1] and [SSN_2]."),
            ("Meet at 742 Oak Lane, 94107 Riverton.", "Meet at [ADDRESS_1]."),
            ("Ship to Müllerstraße 12, 10115 Ostrelde.", "Ship to [ADDRESS_1]."),
            ("Hi Nora Lind, ask Dr. Müller about the draft.", "Hi [NAME_1], ask Dr. [NAME_2] about the draft."),
        ]
        for (input, want) in cases {
            let localVault = RedactionVault()
            let got = localVault.redact(input, enabled: true)
            #expect(got == want, "input: \(input) -> got: \(got)")
            #expect(localVault.restore(got) == input)
        }

        let editText = "For Nora Lind, mail nora.lind@example.test or call +49 30 555 0194."
        var editDraft = vault.draft(for: editText)
        let nameItem = editDraft.items.first { $0.kind == .name }!
        let emailItem = editDraft.items.first { $0.kind == .email }!
        let phoneItem = editDraft.items.first { $0.kind == .phone }!
        editDraft.edit(nameItem.id, to: "[CLIENT]")
        editDraft.keep(emailItem.id)
        editDraft.remove(phoneItem.id)
        #expect(vault.commit(editDraft) == "For [CLIENT], mail nora.lind@example.test or call .")
        #expect(vault.restore("Hello [CLIENT]") == "Hello Nora Lind")

        let plainVault = RedactionVault()
        var plainDraft = plainVault.draft(for: "For Nora Lind.")
        plainDraft.edit(plainDraft.items[0].id, to: "the client")
        #expect(plainVault.commit(plainDraft) == "For the client.")
        #expect(plainVault.count == 0)
        #expect(plainVault.restore("Ask the client later.") == "Ask the client later.")
    }

    @Test func restoresInSinglePassWithoutDoubleExpansion() {
        let vault = RedactionVault()
        let first = RedactionDraft(
            sourceText: "[EMAIL_1]",
            items: [RedactionItem(kind: .name, original: "[EMAIL_1]", placeholder: "[NAME_1]", start: 0, end: 9)]
        )
        let second = RedactionDraft(
            sourceText: "nora.lind@example.test",
            items: [RedactionItem(kind: .email, original: "nora.lind@example.test", placeholder: "[EMAIL_1]", start: 0, end: 22)]
        )
        _ = vault.commit(first)
        _ = vault.commit(second)
        #expect(vault.restore("Hello [NAME_1].") == "Hello [EMAIL_1].")
    }

    @Test func reusesPlaceholdersAndHandlesLongestKeyRestoreAndClear() {
        let vault = RedactionVault()
        let first = vault.redact("Hi Nora Lind, ask Nora Lind.", enabled: true)
        #expect(first == "Hi [NAME_1], ask [NAME_1].")

        let others = [
            "Anna Berg", "Benoit Laurent", "Clara Holm", "David Klein",
            "Elena Novak", "Felix Braun", "Greta Lind", "Henrik Sato", "Iris Meyer",
        ]
        for name in others {
            _ = vault.redact("Dr. \(name)", enabled: true)
        }
        let ten = vault.restore("[NAME_1] and [NAME_10]")
        #expect(ten == "Nora Lind and Iris Meyer")

        vault.clear()
        #expect(vault.count == 0)
        #expect(vault.restore("[NAME_1]") == "[NAME_1]")
    }

    @Test func pipelineFallsBackWhenModelFailsAndHonorsAttachmentToggle() async throws {
        let vault = RedactionVault()
        let fileOff = FileText(lines: "From Nora Lind, nora.lind@example.test")
        let fileOn = FileText(lines: "From Lukas Weber, lukas.weber@example.test")
        let offId = UUID(), onId = UUID()

        let review = await RedactionPipeline.prepare(
            text: "Email nora.lind@example.test",
            attachments: [
                (id: offId, name: "off.txt", text: fileOff, redact: false),
                (id: onId, name: "on.txt", text: fileOn, redact: true),
            ],
            vault: vault,
            redactText: true,
            useSystemNameTagger: false,
            modelDetect: { _ in throw Boom() }
        )
        #expect(review.message.items.contains { $0.kind == .email })
        #expect(review.attachments.count == 1)
        #expect(review.attachments[0].id == onId)

        let applied = RedactionPipeline.apply(review.attachments[0], to: fileOn, vault: vault)
        #expect(!applied.parts[0].contains("lukas.weber@example.test"))
        #expect(fileOff.parts[0].contains("nora.lind@example.test"))

        let offReview = await RedactionPipeline.prepare(text: "Email nora.lind@example.test", vault: vault, redactText: false)
        #expect(offReview.message.items.isEmpty)
    }

    @Test func attachmentDraftRedactDefaultsToOff() {
        let drafts = FileDrafts()
        #expect(drafts.paste("nora.lind@example.test"))
        #expect(drafts.all[0].redact == false)
        drafts.setRedact(drafts.all[0].id, true)
        #expect(drafts.all[0].redact == true)
    }
}

@MainActor struct TempChatRedactionFlowTests {
    @Test func tempChatRedactsOutgoingTextRestoresLocallyAndProtectsFollowUps() async throws {
        let s = try StandIn(
            .words("Hello [NAME_1], I noted [EMAIL_1]."),
            .words("Confirmed for [NAME_1]."),
            .words("Raw Nora Lind echoed.")
        )
        let (app, _) = try saved(s)
        var capturedQueries: [String] = []
        app.search = { q in capturedQueries.append(q); return "No results." }
        let chat = ChatModel(app, store: try Store.temporary())
        #expect(chat.tempPrivacy.redactText == true)

        chat.submit("Write a note for Nora Lind (nora.lind@example.test)")
        await chat.wait()

        let firstBody = s.chats[0].body
        #expect(!firstBody.contains("Nora Lind"))
        #expect(!firstBody.contains("nora.lind@example.test"))
        #expect(firstBody.contains("[NAME_1]"))
        #expect(firstBody.contains("[EMAIL_1]"))
        let firstJson = try #require(JSON.parse(firstBody))
        let systemContent = try #require(firstJson["messages"]?.items?.first?["content"]?.text)
        let userContent = try #require(firstJson["messages"]?.items?.last?["content"]?.text)
        #expect(!systemContent.contains("[Temporary chat:"))
        #expect(userContent.contains("keep every placeholder unchanged"))

        let userEntry = try #require(chat.entries.first { $0.role == .user })
        let replyEntry = try #require(chat.entries.first { $0.role == .assistant })
        #expect(chat.displayText(for: userEntry).contains("[NAME_1]"))
        #expect(!chat.displayText(for: userEntry).contains("Nora Lind"))
        #expect(replyEntry.text.contains("[NAME_1]"))
        #expect(chat.displayText(for: replyEntry) == "Hello Nora Lind, I noted nora.lind@example.test.")

        chat.submit("Keep it formal.")
        await chat.wait()
        let secondBody = s.chats[1].body
        #expect(!secondBody.contains("Nora Lind"))
        #expect(!secondBody.contains("nora.lind@example.test"))

        let searchQuery = chat.redactionVault.redactSearchQuery("Nora Lind DE12 0000 0000 0000 1234 56", enabled: chat.effectiveTempPrivacy.redactText)
        #expect(!searchQuery.contains("Nora Lind"))
        #expect(searchQuery.contains("[NAME_1]"))
        #expect(searchQuery.contains("[IBAN_1]"))

        chat.setTempRedactText(false)
        chat.submit("Send Nora Lind as typed.")
        await chat.wait()
        #expect(s.chats[2].body.contains("Nora Lind"))

        chat.close()
        #expect(chat.redactionVault.count == 0)
        #expect(capturedQueries.isEmpty)
    }

    @Test func tempChatDoesNotSilentlyRedactAttachmentUnlessToggleOn() async throws {
        let s = try StandIn(.words("Got it."), .words("Got redacted."))
        let (app, _) = try saved(s)
        let chat = ChatModel(app, store: try Store.temporary())
        defer { chat.close() }

        let fileOff = FileDrafts.Draft(name: "note.txt", text: FileText(lines: "nora.lind@example.test"), redact: false)
        chat.submit("Read this", files: [fileOff])
        await chat.wait()
        #expect(s.chats[0].body.contains("nora.lind@example.test"))

        let fileOn = FileDrafts.Draft(name: "secret.txt", text: FileText(lines: "lukas.weber@example.test"), redact: true)
        chat.submit("Read this too", files: [fileOn])
        await chat.wait()
        #expect(!s.chats[1].body.contains("lukas.weber@example.test"))
        #expect(s.chats[1].body.contains("[EMAIL_1]"))
    }

    @Test func tempChatRedactsOptedInAttachmentEvenWhenTextRedactionOff() async throws {
        let s = try StandIn(.words("Got it."))
        let (app, _) = try saved(s)
        let chat = ChatModel(app, store: try Store.temporary())
        defer { chat.close() }

        chat.setTempRedactText(false)
        let fileOn = FileDrafts.Draft(name: "secret.txt", text: FileText(lines: "lukas.weber@example.test"), redact: true)
        chat.submit("Note for Nora Lind", files: [fileOn])
        await chat.wait()
        #expect(s.chats[0].body.contains("Nora Lind"))
        #expect(!s.chats[0].body.contains("lukas.weber@example.test"))
        #expect(s.chats[0].body.contains("[EMAIL_1]"))
    }
}

import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Unit tests for Wave-2 temporary chat privacy UI helpers, copy rules,
/// attachment Redact toggle state, local display restore, and residue warnings
/// (#478, #479, #480, #482, #483, #484).
@MainActor struct TempPrivacyDisplayTests {
    private func makeApp(url: String = "http://127.0.0.1:9") throws -> AppModel {
        let defaults = UserDefaults(suiteName: "temp-privacy-ui-\(UUID().uuidString)")!
        let app = AppModel(store: try tempStore(), defaults: defaults, secrets: Secrets(saved: false))
        try app.connect(url: url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: url), chatModel: "auto")
        return app
    }

    @Test func switchesRowSummaryOmitsNoSaveAndReflectsEffectiveState() {
        let defaults = TempPrivacyState.defaults(webSearch: true)
        #expect(TempPrivacyUI.switchesRowSummary(defaults, localModelAvailable: false) == "Web on · Tools off")

        let webOff = TempPrivacyState(webSearch: false, pageReading: false, researchAndTools: false, localOnly: false, redactText: true)
        #expect(TempPrivacyUI.switchesRowSummary(webOff, localModelAvailable: false) == "Web off · Tools off")

        let expanded = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true, localOnly: false, redactText: false)
        #expect(TempPrivacyUI.switchesRowSummary(expanded, localModelAvailable: false) == "Web on · Pages on · Tools on · Redact off")

        let localOn = TempPrivacyState(webSearch: true, pageReading: true, researchAndTools: true, localOnly: true, redactText: true)
        #expect(TempPrivacyUI.switchesRowSummary(localOn, localModelAvailable: true) == "Local only · Redact on")
        #expect(TempPrivacyUI.switchesRowSummary(localOn, localModelAvailable: false) == "Web on · Pages on · Tools on")
    }

    @Test func reviewHeadlineSendLabelAndDecisionBadgesCoverAllStates() throws {
        let vault = RedactionVault()
        let empty = RedactionReview(message: RedactionDraft(sourceText: "Hello", items: []), attachments: [])
        #expect(TempPrivacyUI.reviewHeadline(for: empty) == "No details hidden")
        #expect(TempPrivacyUI.reviewSendLabel(for: empty) == "Send as typed")

        let draft = vault.draft(for: "Contact Nora Lind at nora.lind@example.test or +49 30 555 0194.")
        var review = RedactionReview(message: draft, attachments: [])
        #expect(TempPrivacyUI.reviewHeadline(for: review) == "Hide 3 details before send?")
        #expect(TempPrivacyUI.reviewSendLabel(for: review) == "Send with placeholders")

        let first = try #require(review.message.items.first)
        #expect(TempPrivacyUI.decisionBadge(for: first) == first.placeholder)

        TempPrivacyUI.updateDecision(in: &review, attachmentIndex: nil, partIndex: nil, itemId: first.id, decision: .keep)
        #expect(TempPrivacyUI.reviewHeadline(for: review) == "Hide 2 details before send?")
        #expect(TempPrivacyUI.decisionBadge(for: review.message.items[0]) == "Keep real value")

        TempPrivacyUI.updateEdit(in: &review, attachmentIndex: nil, partIndex: nil, itemId: first.id, replacement: "[CLIENT_1]")
        #expect(TempPrivacyUI.decisionBadge(for: review.message.items[0]) == "[CLIENT_1]")

        TempPrivacyUI.updateEdit(in: &review, attachmentIndex: nil, partIndex: nil, itemId: first.id, replacement: "   ")
        #expect(TempPrivacyUI.decisionBadge(for: review.message.items[0]) == "Removed")

        let second = review.message.items[1]
        TempPrivacyUI.updateDecision(in: &review, attachmentIndex: nil, partIndex: nil, itemId: second.id, decision: .keep)
        let third = review.message.items[2]
        TempPrivacyUI.updateDecision(in: &review, attachmentIndex: nil, partIndex: nil, itemId: third.id, decision: .keep)
        TempPrivacyUI.updateDecision(in: &review, attachmentIndex: nil, partIndex: nil, itemId: first.id, decision: .keep)
        #expect(TempPrivacyUI.reviewHeadline(for: review) == "No details hidden")
        #expect(TempPrivacyUI.reviewSendLabel(for: review) == "Send as typed")
    }

    @Test func attachmentReviewUpdatesAndHeadlineIncludeOptedInFiles() throws {
        let vault = RedactionVault()
        let fileDraft = vault.draft(for: "IBAN DE89 3704 0044 0532 0130 00")
        let item = try #require(fileDraft.items.first)
        var review = RedactionReview(
            message: RedactionDraft(sourceText: "Check this file.", items: []),
            attachments: [AttachmentRedaction(id: UUID(), name: "note.txt", parts: [fileDraft])]
        )
        #expect(TempPrivacyUI.reviewHeadline(for: review) == "Hide 1 detail before send?")
        #expect(TempPrivacyUI.reviewSendLabel(for: review) == "Send with placeholders")

        TempPrivacyUI.updateDecision(in: &review, attachmentIndex: 0, partIndex: 0, itemId: item.id, decision: .keep)
        #expect(TempPrivacyUI.reviewHeadline(for: review) == "No details hidden")

        TempPrivacyUI.updateDecision(in: &review, attachmentIndex: 0, partIndex: 0, itemId: item.id, decision: .redact)
        #expect(TempPrivacyUI.reviewHeadline(for: review) == "Hide 1 detail before send?")
    }

    @Test func fileDraftsRedactToggleDefaultsOffAndUpdatesOnlyTargetDraft() {
        let drafts = FileDrafts()
        #expect(drafts.paste("Müller Café Straße 東京 1", taken: []) == true)
        #expect(drafts.paste("Second draft note", taken: []) == true)
        #expect(drafts.all.count == 2)
        #expect(drafts.all.allSatisfy { !$0.redact })

        let firstId = drafts.all[0].id
        drafts.setRedact(firstId, true)
        #expect(drafts.all[0].redact == true)
        #expect(drafts.all[1].redact == false)

        drafts.setRedact(firstId, false)
        #expect(drafts.all.allSatisfy { !$0.redact })

        drafts.setRedact(firstId, true)
        drafts.setRedact(drafts.all[1].id, true)
        drafts.clearRedact()
        #expect(drafts.all.allSatisfy { !$0.redact })
    }

    @Test func displayTextAndStreamingRestoreAssistantRepliesOnly() throws {
        let app = try makeApp()
        let chat = ChatModel(app, store: try Store.temporary())
        defer { chat.close() }

        let draft = chat.redactionVault.draft(for: "Contact Nora Lind at nora.lind@example.test")
        let sent = chat.redactionVault.commit(draft)
        #expect(sent.contains("[NAME_1]"))
        #expect(sent.contains("[EMAIL_1]"))
        #expect(TempPrivacyUI.placeholderCount(in: sent, vault: chat.redactionVault) == 2)
        #expect(TempPrivacyUI.hiddenSentLine(count: 1) == "1 detail hidden before send")
        #expect(TempPrivacyUI.hiddenSentLine(count: 2) == "2 details hidden before send")

        let userEntry = Entry(order: 0, role: .user, kind: .text, text: sent)
        let assistantEntry = Entry(order: 1, role: .assistant, kind: .text, text: "Sent to [NAME_1] ([EMAIL_1]).")
        #expect(chat.displayText(for: userEntry) == sent)
        #expect(chat.displayText(for: assistantEntry) == "Sent to Nora Lind (nora.lind@example.test).")

        chat.seedParts([], "Drafting reply for [NAME_1]")
        #expect(chat.displayStreaming == "Drafting reply for Nora Lind")
        #expect(TempPrivacyUI.placeholderCount(in: "Unmapped [OTHER_9]", vault: chat.redactionVault) == 0)
    }

    @Test func resetResultLineAndPrivacyGroupsAreHonestAndFreeOfForbiddenClaims() {
        let summary = MemorySummary.build(
            aboutOff: true,
            aboutCount: false,
            liveFacts: 0,
            totalFacts: 0,
            nowledgeMemOn: false,
            nowledgeMemSyncOn: false,
            pastChatSearchOn: false
        )
        let single = MemoryResetResult(
            deletedFacts: 1,
            clearedMeaningRows: 1,
            aboutMeNowOff: true,
            chatsUntouched: true,
            nowledgeMemUntouched: true,
            temporaryChatsUntouched: true,
            providerLimitNote: MemorySummary.providerLimitNote,
            summary: summary
        )
        #expect(TempPrivacyUI.resetResultLine(single).contains("1 saved fact and cleared 1 search entry"))

        let many = MemoryResetResult(
            deletedFacts: 14,
            clearedMeaningRows: 3,
            aboutMeNowOff: true,
            chatsUntouched: true,
            nowledgeMemUntouched: true,
            temporaryChatsUntouched: true,
            providerLimitNote: MemorySummary.providerLimitNote,
            summary: summary
        )
        #expect(TempPrivacyUI.resetResultLine(many).contains("14 saved facts and cleared 3 search entries"))

        let remoteCard = NetworkPrivacyCard.build(
            webSearchOn: true,
            searchKind: .searxng,
            server: ModelServer(url: "https://gateway.example", name: "home-gateway"),
            roundhouse: true,
            readerFallbacksOn: false,
            ephemeralHeadersEnabled: true
        )
        let remoteLines = TempPrivacyUI.canLeavePhone(card: remoteCard, localOnly: false)
        #expect(remoteLines.contains { $0.contains("home-gateway") })
        #expect(remoteLines.contains { $0.contains("visible without a proxy") })
        #expect(remoteLines.contains { $0.contains("Free page readers: Off.") })

        let readersOnCard = NetworkPrivacyCard.build(
            webSearchOn: true,
            searchKind: .searxng,
            server: ModelServer(url: "https://gateway.example", name: "home-gateway"),
            roundhouse: true,
            readerFallbacksOn: true,
            ephemeralHeadersEnabled: true
        )
        #expect(TempPrivacyUI.canLeavePhone(card: readersOnCard, localOnly: false).contains { $0.contains("Free page readers: On.") })

        let localLines = TempPrivacyUI.canLeavePhone(card: remoteCard, localOnly: true)
        #expect(localLines.contains { $0.contains("Local only is on") })

        #expect(TempPrivacyUI.staysOnPhone.contains { $0.contains("Screenshots still work") })
        #expect(TempPrivacyUI.stillLimited.contains(TempChatLimits.crashAnalyticsNote))
        #expect(TempChatCoverPolicy.blocksScreenshots == false)

        let allLines = TempPrivacyUI.staysOnPhone
            + remoteLines
            + localLines
            + TempPrivacyUI.stillLimited
            + [
                TempPrivacyCopy.privacyButtonLabel,
                TempPrivacyCopy.privacyButtonAccessibility,
                TempPrivacyCopy.emptyHeadline,
                TempPrivacyCopy.emptyDetail,
                TempPrivacyCopy.privateModeNote,
                TempPrivacyCopy.attachmentRedactOffNote,
                TempPrivacyUI.resetResultLine(many),
            ]
        for line in allLines {
            #expect(!line.isEmpty)
            #expect(!line.contains("\u{2013}") && !line.contains("\u{2014}"))
            let low = line.lowercased()
            #expect(!low.contains("anonymous") && !low.contains("untraceable") && !low.contains("zero logs everywhere"))
        }
    }

    @Test func residuePresentationDefersConfirmAndCancelUntilDismissAndAvoidsSharedPendingCollision() {
        let shared = TemporaryResidueState()
        let own = TemporaryResidueState()
        var presentation = TemporaryResiduePresentation()
        var ran = 0

        shared.record(.share, isTemporary: true)
        own.request(.share, isTemporary: true) { ran += 1 }
        #expect(shared.pendingWarning == nil)
        #expect(shared.warningCount == 1)
        #expect(shared.lastWarningAction == .share)

        presentation.sync(pending: own.pendingWarning)
        #expect(presentation.presenting)
        #expect(presentation.activeWarning == .make(for: .share))

        // Confirm waits until dismissal finishes before invoking the chained export action.
        presentation.requestConfirm()
        #expect(!presentation.presenting)
        #expect(ran == 0)
        #expect(own.pendingWarning != nil)
        #expect(presentation.finishDismiss(currentPending: own.pendingWarning) == .confirm)
        own.confirm()
        #expect(ran == 1)
        #expect(own.pendingWarning == nil)

        // Cancel also waits until dismissal finishes.
        own.request(.print, isTemporary: true) { ran += 1 }
        presentation.sync(pending: own.pendingWarning)
        presentation.requestCancel()
        #expect(own.pendingWarning != nil)
        #expect(presentation.finishDismiss(currentPending: own.pendingWarning) == .cancel)
        own.cancel()
        #expect(ran == 1)
        #expect(own.pendingWarning == nil)

        // Interactive swipe or lock dismissal without tapping Confirm cancels the pending action.
        own.request(.saveFile, isTemporary: true) { ran += 1 }
        presentation.sync(pending: own.pendingWarning)
        presentation.presenting = false
        #expect(presentation.finishDismiss(currentPending: own.pendingWarning) == .cancel)
        own.cancel()
        #expect(ran == 1)

        // External cancel followed immediately by a new warning does not cancel the new warning.
        own.request(.copy, isTemporary: true) { ran += 1 }
        presentation.sync(pending: own.pendingWarning)
        presentation.sync(pending: nil)
        own.cancel()
        own.request(.savePhoto, isTemporary: true) { ran += 1 }
        #expect(presentation.finishDismiss(currentPending: own.pendingWarning) == .none)
        #expect(own.pendingWarning == .make(for: .savePhoto))

        // If a new warning already re-opened the sheet, stale dismissal does nothing.
        presentation.sync(pending: own.pendingWarning)
        #expect(presentation.presenting)
        #expect(presentation.finishDismiss(currentPending: own.pendingWarning) == .none)
    }
}

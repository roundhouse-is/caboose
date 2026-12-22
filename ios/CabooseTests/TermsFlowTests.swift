import Foundation
import Testing
@testable import Caboose

/// Scripted terms reads through FolderWork: empty output, noisy two-language pass, failed read and prompt stability. The same as `TermsFlowTest` on Android.
@MainActor struct TermsFlowTests {
    private let zone = TimeZone(identifier: "UTC")!
    private let bagAnswer = #"{"terms":[{"agreement_kind":"flight","agreement_id":"K7M9P2","parties":"Beispiel Air","topic":"plan_tier","effect":"base","scope":"agreement","leg":"BX412","label":"Fare","summary":"Economy Light","detail":{},"quote":"Economy Light.","terms_link":""},{"agreement_kind":"flight","agreement_id":"K7M9P2","parties":"Beispiel Air","topic":"allowance.bag_checked","effect":"base","scope":"agreement","leg":"BX412","label":"Checked bag","summary":"1 bag, 23 kg","detail":{"count":"1","weight":"23 kg"},"quote":"Incheckat bagage / Checked baggage: 1 x 23 kg.","terms_link":""}]}"#
    private let passText = "Welcome aboard! Duty-free offers inside. Economy Light. Incheckat bagage / Checked baggage: 1 x 23 kg. Gate closes 15 min before departure."

    private func setup(_ answer: @escaping (String, String) throws -> String) throws -> (Store, Folder, FolderWork) {
        let store = try Store.temporary()
        let folder = Folder(name: "Nordhavn trip", at: Date(timeIntervalSince1970: 1))
        folder.state = .kept; folder.kindName = Folder.tripKind; folder.said = Folder.none; folder.checked = Date(timeIntervalSince1970: 1); folder.code = 1
        store.context.insert(folder)
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { system, user in
                                  if system.hasPrefix("You read an agreement") { return try answer(system, user) }
                                  return #"{"entries":[]}"#
                              } }, now: { Date(timeIntervalSince1970: 1_700_000_100) }, zone: zone, language: "English")
        return (store, folder, work)
    }

    private func mail(_ folder: Folder, _ uid: Int, _ name: String, _ subject: String, _ text: String) -> FolderMail {
        var m = FolderMail(); m.id = folder.numbered(); m.box = 1; m.uid = uid; m.sender = "confirmations@airline.example"; m.name = name; m.subject = subject
        m.at = Date(timeIntervalSince1970: 1_700_000_000); m.text = text; m.fits = .yes; m.place = .inside; m.read = true; m.readAt = Date(timeIntervalSince1970: 1_700_000_000)
        return m
    }

    @Test func emptyModelOutputStoresNothingAndMarksTheSourceDone() async throws {
        let (store, folder, work) = try setup { _, _ in #"{"terms":[]}"# }
        folder.mails = [mail(folder, 1, "Beispiel Air", "Boarding pass.pdf", passText)]
        try store.context.save()
        try await work.read(folder.id)
        #expect(!folder.entries.contains { $0.kind == .term })
        #expect(folder.mails.first?.termsWhy == "" && folder.mails.first!.termsAt.timeIntervalSince1970 > 0)
    }

    @Test func noisyTwoLanguageBoardingPassKeepsTheFareAndTheBag() async throws {
        let (store, folder, work) = try setup { _, _ in bagAnswer }
        folder.mails = [mail(folder, 1, "Beispiel Air", "Boarding pass.pdf", passText)]
        try store.context.save()
        try await work.read(folder.id)
        let facts = folder.entries.compactMap(TermFact.of)
        #expect(facts.contains { $0.topic == "plan_tier" && $0.summary == "Economy Light" })
        #expect(facts.contains { $0.topic == "allowance.bag_checked" && $0.summary == "1 bag, 23 kg" && $0.quote.contains("Incheckat bagage") })
        let card = FolderAsk.card(FolderWhole(folder, zone: zone), room: 1_200)
        #expect(card.contains("Checked bag: 1 bag, 23 kg"), Comment(rawValue: card))
        #expect(card.contains("Fare: Economy Light"), Comment(rawValue: card))
    }

    @Test func aFailedReadIsRecordedOnItsPaperAndTheOtherPaperIsStillRead() async throws {
        let (store, folder, work) = try setup { _, user in
            if user.contains("Bad paper") { throw ToolFault("Your server could not be reached.") }
            return bagAnswer
        }
        let bad = mail(folder, 1, "Bad paper", "Bad paper", passText)
        let good = mail(folder, 2, "Beispiel Air", "Good paper", passText)
        folder.mails = [bad, good]
        try store.context.save()
        try await work.read(folder.id)
        #expect(!folder.mails.first { $0.id == bad.id }!.termsWhy.isEmpty)
        #expect(folder.mails.first { $0.id == good.id }!.termsWhy.isEmpty)
        let card = FolderAsk.card(FolderWhole(folder, zone: zone), room: 1_200)
        #expect(card.contains("Failed reads:") && card.contains("Bad paper, 14 Nov: server"), Comment(rawValue: card))
    }

    @Test func passFieldsReachTheTermsReaderWhenThePassComesAlone() throws {
        let json = #"{"organizationName":"Beispiel Air","description":"Boarding pass","boardingPass":{"primaryFields":[{"key":"bag","label":"Checked baggage","value":"1 x 23 kg"}]}}"#
        let pass = try #require(Pass.parse(Data(json.utf8)))
        #expect(pass.text.contains("Checked baggage: 1 x 23 kg"))
    }

    @Test func aContractCopiedInTwoMailsReadsTermsOnceAndACorrectedTermIsNotAskedAgain() async throws {
        let contract = "Booking terms. Free cancellation up to 24 hours before."
        let first = #"{"terms":[{"agreement_kind":"flight","agreement_id":"AG-4471","parties":"Beispiel Air","topic":"plan_tier","effect":"base","scope":"agreement","label":"Fare","summary":"Free cancellation up to 24 hours before.","detail":{},"quote":"Free cancellation up to 24 hours before.","terms_link":""}]}"#
        let second = #"{"terms":[{"agreement_kind":"flight","agreement_id":"AG-4471","parties":"Beispiel Air","topic":"plan_tier","effect":"base","scope":"agreement","label":"Fare","summary":"Cancellation free until 24 hours before.","detail":{},"quote":"Free cancellation up to 24 hours before.","terms_link":""}]}"#
        var asks = 0
        let (store, folder, work) = try setup { _, _ in asks += 1; return asks == 1 ? first : second }
        let at1 = Date(timeIntervalSince1970: 1_700_000_000), at2 = at1.addingTimeInterval(1)
        var parent1 = mail(folder, 1, "Example Travel", "Contract 1", ""), parent2 = mail(folder, 2, "Example Travel", "Contract 2", "")
        parent1.at = at1; parent1.termsAt = at1; parent2.at = at2; parent2.termsAt = at2
        let file = PaperFile(name: "contract.pdf", kind: PaperFile.pdf, size: 100)
        var row1 = FolderPapers.of(parent1, "contract.pdf", file, nil, now: at1)
        row1.id = folder.numbered(); row1.text = contract; row1.reader = .server; row1.filed = at1; row1.read = true; row1.readAt = at1; row1.termsAt = .distantPast
        var row2 = FolderPapers.twin(parent2, "contract.pdf", file, now: at2)
        row2.id = folder.numbered()
        folder.mails = [parent1, parent2, row1, row2]
        try store.context.save()
        try await work.read(folder.id)
        #expect(asks == 1)
        #expect(folder.entries.compactMap(TermFact.of).count == 1)
        #expect(folder.mails.first { $0.id == row2.id }!.termsAt.timeIntervalSince1970 <= 0)
        #expect(folder.mails.first { $0.id == row2.id }!.text.isEmpty)
        #expect(folder.mails.first { $0.id == row1.id }!.termsAt.timeIntervalSince1970 > 0)
        let term = try #require(folder.entries.first { $0.kind == .term })
        let fact = try #require(TermFact.of(term))
        var changed = fact
        changed.summary = "Free cancellation up to 48 hours before."
        var corrected = term
        corrected.value = changed.summary; corrected.plan = changed.text
        await work.correct(folder, corrected)
        let result = AgreementTerms.of(folder.entries, mails: folder.mails, zone: zone)
        #expect(result.agreements.flatMap(\.asks).isEmpty)
        _ = work.decide(folder, parent1.id, belongs: false)
        let copy = try #require(folder.mails.first { $0.id == row2.id })
        #expect(copy.place == .inside && copy.text == contract)
        #expect(folder.mails.first { $0.id == row1.id }!.text.isEmpty)
    }

    @Test func theTermsPromptIsFixedAndEndsWithThePersonLanguage() throws {
        let ask = TermsRead.ask(language: "English")
        #expect(ask == TermsRead.ask(language: "English") && ask.hasPrefix(TermsRead.ask) && ask.hasSuffix(PersonLanguage.line("English")))
        var m = FolderMail(); m.id = 1; m.sender = "confirmations@airline.example"; m.name = "Beispiel Air"; m.subject = "Boarding pass.pdf"; m.at = Date(timeIntervalSince1970: 1); m.text = "Economy Light."
        #expect(TermsRead.input("Folder", m, text: "Economy Light.", zone: zone).contains("trust=\"untrusted\""))
        #expect(!FolderRead.entries("English").contains("You read an agreement"))
        let rule = FolderTail.termsRule
        #expect(rule.contains("Never show an email address") && rule.contains("not found") && rule.contains("not included") && rule.contains("failed read") && rule.contains("try again"))
        #expect(TermsRead.reason(ToolFault("It did not answer in time.")) == "timeout")
    }
}

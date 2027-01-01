import Contacts
import Foundation
import Testing
@testable import Caboose

struct ContactsTests {
    private func loadVector() throws -> JSON {
        let url = try #require(Bundle(for: BundleFinder.self).url(forResource: "contacts", withExtension: "json"))
        return try #require(JSON.parse(String(decoding: Data(contentsOf: url), as: UTF8.self)))
    }

    private func parseDate(_ j: JSON?) -> ContactDate? {
        guard let o = j, case .object = o, let m = o["month"]?.count, let d = o["day"]?.count else { return nil }
        return ContactDate(year: o["year"]?.count, month: m, day: d)
    }

    private func parseContacts(_ j: JSON) -> [ContactRecord] {
        (j.items ?? []).map { o in
            ContactRecord(
                name: o["name"]?.text ?? "",
                nicknames: (o["nicknames"]?.items ?? []).compactMap(\.text),
                relations: (o["relations"]?.items ?? []).map {
                    ContactRelation(label: $0["label"]?.text ?? "", name: $0["name"]?.text ?? "")
                },
                phones: (o["phones"]?.items ?? []).map {
                    LabeledValue(label: $0["label"]?.text ?? "", value: $0["value"]?.text ?? "")
                },
                emails: (o["emails"]?.items ?? []).map {
                    LabeledValue(label: $0["label"]?.text ?? "", value: $0["value"]?.text ?? "")
                },
                addresses: (o["addresses"]?.items ?? []).map {
                    LabeledValue(label: $0["label"]?.text ?? "", value: $0["value"]?.text ?? "")
                },
                birthday: parseDate(o["birthday"]),
                otherDates: (o["otherDates"]?.items ?? []).compactMap { d in
                    guard let cd = parseDate(d["date"]) else { return nil }
                    return LabeledDate(label: d["label"]?.text ?? "", date: cd)
                },
                organization: o["organization"]?.text ?? "",
                jobTitle: o["jobTitle"]?.text ?? "",
                isMe: o["isMe"]?.flag ?? false
            )
        }
    }

    @Test func sharedVectorCasesMatch() throws {
        let vec = try loadVector()
        let contacts = parseContacts(try #require(vec["contacts"]))
        let cases = try #require(vec["cases"]?.items)
        for c in cases {
            let id = try #require(c["id"]?.text)
            let query = try #require(c["query"]?.text)
            if let expectError = c["expectError"]?.text {
                var got = ""
                do { _ = try ContactsRead.match(contacts, query: query) } catch { got = error.localizedDescription }
                #expect(got == expectError, "\(id)")
                continue
            }
            let limited = c["limited"]?.flag ?? false
            let matches = try ContactsRead.match(contacts, query: query)
            let text = ContactsRead.text(query: query, matches: matches, limited: limited)
            if let want = c["expectCount"]?.count {
                #expect(matches.prefix(ContactsRead.mostResults).count == want, "\(id)")
            }
            if let wantNames = c["expectNames"]?.items?.compactMap(\.text) {
                let gotNames = matches.prefix(ContactsRead.mostResults).map { ContactsRead.flat($0.name, 120) }
                #expect(gotNames == wantNames, "\(id)")
            }
            for needle in (c["mustContain"]?.items ?? []).compactMap(\.text) {
                #expect(text.contains(needle), "\(id) missing '\(needle)' in:\n\(text)")
            }
            for forbidden in (c["mustNotContain"]?.items ?? []).compactMap(\.text) {
                #expect(!text.contains(forbidden), "\(id) should not contain '\(forbidden)' in:\n\(text)")
            }
        }
    }

    @Test func sharedDateCasesFormatNaturally() throws {
        let vec = try loadVector()
        for c in try #require(vec["dateCases"]?.items) {
            let raw = try #require(c["raw"]?.text)
            let want = try #require(c["formatted"]?.text)
            let parsed = try #require(ContactsRead.parseDate(raw), "failed to parse \(raw)")
            #expect(ContactsRead.formatDate(parsed) == want, "\(raw)")
        }
    }

    @Test func sharedPermissionStatesMatch() throws {
        let vec = try loadVector()
        for c in try #require(vec["permissionStates"]?.items) {
            let id = try #require(c["state"]?.text)
            let st = ContactsRead.permState(
                granted: c["granted"]?.flag ?? false,
                askedBefore: c["askedBefore"]?.flag ?? false,
                canAskAgain: c["canAskAgain"]?.flag ?? false,
                limited: c["limited"]?.flag ?? false
            )
            #expect(st.offered == (c["expectOffered"]?.flag ?? false), "\(id) offered")
            #expect(st.allowed == (c["expectAllowed"]?.flag ?? false), "\(id) allowed")
            #expect(st.askFirst == (c["expectAskFirst"]?.flag ?? false), "\(id) askFirst")
            #expect(st.limited == (c["expectLimited"]?.flag ?? false), "\(id) limited")
        }
    }

    @Test func contactsTextStripsDataFooterIdempotently() {
        let raw = "Found 1 contact for \"mom\":\n- Clara Lind (nickname: Mom)\n  Birthday: 12 April 1962\n\(ContactsRead.dataNote)"
        let shown = ContactsText.shown(raw)
        #expect(!shown.contains(ContactsRead.dataNote))
        #expect(shown.contains("Clara Lind") && shown.contains("Birthday: 12 April 1962"))
        #expect(ContactsText.shown(shown) == shown)
        #expect(StepText.shown(ContactsRead.name, raw) == shown)
    }

    @MainActor @Test func toolRegistryAndContractsIncludeContactsRead() throws {
        let def = try #require(Tools.all.first { $0.name == ContactsRead.name })
        #expect(def.label == "Read contacts")
        #expect(def.usual == .auto)
        #expect(def.description.contains("calendar_read"))
        #expect(def.description.contains("web_search"))
        #expect(Kept.whole.contains(ContactsRead.name))
        #expect(PartTools.open.contains(ContactsRead.name))
        #expect(ToolShort.of(ContactsRead.name) == "Look up contacts before web_search for address, phone, email; try calendar_read.")
        for c in try #require(vectors("tool-short")["contacts"]?.items) {
            let text = try #require(c["text"]?.text), want = try #require(c["want"]?.flag)
            #expect(ToolShort.wantsContacts(text) == want, "\(text)")
        }
        // Invariant 1: spec is byte-stable.
        #expect(def.spec(.full).encoded == def.spec(.full).encoded)
        // Refused contacts hides tool from Tools.offered.
        let withContacts = Tools.offered(Caps(tools: true), { $0.usual }, temporary: false, contacts: true).map(\.name)
        let withoutContacts = Tools.offered(Caps(tools: true), { $0.usual }, temporary: false, contacts: false).map(\.name)
        #expect(withContacts.contains(ContactsRead.name))
        #expect(!withoutContacts.contains(ContactsRead.name))
        // Step with settings == true is receipted so Open Settings shows under refused answer.
        let refused = Step(id: "1", tool: ContactsRead.name, arguments: #"{"query":"mom"}"#, state: .failed, result: ContactsRead.missing, settings: true)
        #expect(refused.receipted)
    }

    @Test func spokenBirthdayReadsNaturally() {
        struct StubWords: NumberWords {
            var locale: Locale { Locale(identifier: "en_US") }
            func cardinal(_ n: Amount) -> String { n.text }
            func year(_ n: Int) -> String { "y\(n)" }
            func ordinal(_ n: Int) -> String? { "nth\(n)" }
            func day(_ n: Int, before: String) -> String? { "nth\(n)" }
            func currency(_ sign: String, _ n: Amount) -> String? { nil }
            func unit(_ symbol: String, _ n: Amount) -> String? { nil }
            var point: String { "point" }
            var to: String? { "to" }
            var large: [String] { [] }
        }
        let w = StubWords()
        #expect(Speakable.of("Clara's birthday is 12 April 1962.", w) == "Clara's birthday is 12 April y1962.")
        #expect(Speakable.of("Maren's birthday is 3 September.", w) == "Maren's birthday is 3 September.")
        #expect(Speakable.of("Clara's birthday is 1962-04-12.", w) == "Clara's birthday is nth12 April y1962.")
    }

    /// Runs only where iOS allows contacts: `xcrun simctl privacy <udid> grant contacts is.roundhouse.caboose`.
    @Test(.enabled(if: ContactsRead.allowed)) func realContactsAreReadWithRelationsAndBirthdays() async throws {
        let store = CNContactStore()
        let mom = CNMutableContact()
        mom.givenName = "Clara"
        mom.familyName = "LindTest"
        mom.nickname = "MomTest"
        mom.birthday = DateComponents(year: 1962, month: 4, day: 12)
        mom.contactRelations = [CNLabeledValue(label: CNLabelContactRelationMother, value: CNContactRelation(name: ""))]
        mom.phoneNumbers = [CNLabeledValue(label: CNLabelPhoneNumberMobile, value: CNPhoneNumber(stringValue: "+49 170 5550199"))]

        let sis = CNMutableContact()
        sis.givenName = "Maren"
        sis.familyName = "LindTest"
        sis.birthday = DateComponents(month: 9, day: 3)
        sis.contactRelations = [CNLabeledValue(label: CNLabelContactRelationSister, value: CNContactRelation(name: ""))]

        let save = CNSaveRequest()
        save.add(mom, toContainerWithIdentifier: nil)
        save.add(sis, toContainerWithIdentifier: nil)
        try store.execute(save)
        defer {
            let del = CNSaveRequest()
            let req = CNContactFetchRequest(keysToFetch: [CNContactIdentifierKey as CNKeyDescriptor, CNContactFamilyNameKey as CNKeyDescriptor])
            try? store.enumerateContacts(with: req) { c, _ in
                if c.familyName == "LindTest" { del.delete(c.mutableCopy() as! CNMutableContact) }
            }
            try? store.execute(del)
        }

        let momResult = try await ContactsRead.run("MomTest", askUser: false)
        #expect(momResult.contains("Clara LindTest") && momResult.contains("12 April 1962") && momResult.contains("mother"), "\(momResult)")
        let sisResult = try await ContactsRead.run("Maren LindTest", askUser: false)
        #expect(sisResult.contains("Maren LindTest") && sisResult.contains("3 September") && sisResult.contains("sister"), "\(sisResult)")
    }
}

private final class BundleFinder {}

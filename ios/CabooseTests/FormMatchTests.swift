import Foundation
import Testing
@testable import Caboose

/// Pure on-phone matching tests for About me, People (`Which child?`), earlier forms,
/// wrong-kind rejection, Already written protection, Not sure, and mixed languages (#461).
struct FormMatchTests {
    private let today = Day("2026-12-30")!

    private func person(id: Int, name: String, role: String, birth: String?) -> People.Person {
        let entry = FolderEntry(id: id, kind: .person, label: "", words: role, value: name, quote: "", mail: 0, at: .now)
        let dates: [FolderEntry] = birth.map {
            [FolderEntry(id: id * 10, kind: .date, label: People.birthday, words: "Birthday", value: $0, quote: "", mail: 0, at: .now, about: id)]
        } ?? []
        return People.Person(entry: entry, dates: dates, likes: [], allergies: [], next: [], owe: [], close: [])
    }

    @Test func aboutMeMatchesExactKindsAndNeverWrongKind() throws {
        let memories = [
            AboutThing(text: "Name: Lena Hartwig", learned: false, saved: false),
            AboutThing(text: "Date of birth: 14 June 1986", learned: false, saved: false),
            AboutThing(text: "Home address: Kastanienring 14, 21073 Auenfeld", learned: false, saved: false),
            AboutThing(text: "Phone: +49 151 555 0142", learned: false, saved: false),
            AboutThing(text: "Email: lena.hartwig@example.test", learned: false, saved: false),
        ]
        let card = FormCard(
            title: "Club form",
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Full name", originalLabel: "Name", kind: .fullName),
                FormAnswerField(page: 1, number: 2, label: "Date of birth", originalLabel: "Geburtsdatum", kind: .birthDate),
                FormAnswerField(page: 1, number: 3, label: "Address", originalLabel: "Anschrift", kind: .address),
                FormAnswerField(page: 1, number: 4, label: "Phone", originalLabel: "Telefon", kind: .phone),
                FormAnswerField(page: 1, number: 5, label: "E-Mail (optional)", originalLabel: "E-Mail (optional)", kind: .email),
                FormAnswerField(page: 1, number: 6, label: "Emergency contact", originalLabel: "Notfallkontakt", kind: .notes),
            ]
        )
        let matched = FormMatch.apply(to: card, context: .init(aboutMe: memories, today: today))
        #expect(matched.fields[0].state == .ready && matched.fields[0].answer == "Lena Hartwig")
        #expect(matched.fields[1].state == .ready && matched.fields[1].answer == "14 June 1986")
        #expect(matched.fields[2].state == .ready && matched.fields[2].source?.displayLine == "From About me: Home address")
        #expect(matched.fields[3].state == .ready && matched.fields[3].answer == "+49 151 555 0142")
        #expect(matched.fields[4].state == .ready && matched.fields[4].answer == "lena.hartwig@example.test")
        #expect(matched.fields[5].state == .unknown && matched.fields[5].answer == nil)

        // Wrong-kind value (email in a phone field) is never suggested.
        #expect(!FormMatch.isValidValue("lena.hartwig@example.test", for: .phone))
        #expect(!FormMatch.isValidValue("+49 151 555 0142", for: .email))
    }

    @Test func twoChildrenAskWhichChildWithNoPreselectedAnswer() throws {
        let mila = person(id: 1, name: "Mila Hartwig", role: "my daughter", birth: "2019-05-12")
        let jonas = person(id: 2, name: "Jonas Hartwig", role: "my son", birth: "2016-09-03")
        let card = FormCard(
            title: "Music school enrolment",
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", kind: .childName),
                FormAnswerField(page: 1, number: 2, label: "Date of birth", originalLabel: "Geburtsdatum", kind: .childBirthDate),
            ]
        )
        let matched = FormMatch.apply(to: card, context: .init(people: [mila, jonas], today: today))
        #expect(matched.fields[0].state == .unknown)
        #expect(matched.fields[0].answer == nil)
        #expect(matched.fields[0].chooserQuestion == FormWords.whichChild)
        #expect(matched.fields[0].peopleChoices.map(\.name) == ["Jonas Hartwig", "Mila Hartwig"])

        let pickedChoice = try #require(matched.fields[0].peopleChoices.first { $0.name == "Mila Hartwig" })
        let resolved = FormMatch.choosePerson(pickedChoice, for: matched.fields[0].id, in: matched, today: today)
        #expect(resolved.fields[0].state == .ready && resolved.fields[0].answer == "Mila Hartwig")
        #expect(resolved.fields[0].source?.displayLine == "From People: Mila Hartwig, your daughter")
        #expect(resolved.fields[1].state == .ready && resolved.fields[1].answer == "12 May 2019")
    }

    @Test func earlierFormAnswerIsAmberCheckNotReady() throws {
        let nov4 = try #require(BillCheck.date("2026-11-04"))
        let earlier = FormCard(
            title: "Workshop signup",
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Previous experience", originalLabel: "Bisherige Erfahrung", kind: .experience, state: .ready, answer: "2 years"),
            ],
            created: nov4
        )
        let current = FormCard(
            title: "Music school enrolment",
            fields: [
                FormAnswerField(page: 2, number: 7, label: "Previous experience", originalLabel: "Bisherige Erfahrung", kind: .experience),
            ]
        )
        let matched = FormMatch.apply(to: current, context: .init(earlierForms: [earlier], today: today))
        #expect(matched.fields[0].state == .check)
        #expect(matched.fields[0].answer == "2 years")
        #expect(matched.fields[0].source?.displayLine == "From your last form, 4 Nov 2026")
    }

    @Test func dismissedAndAlreadyWrittenFieldsAreNeverOverwritten() {
        let memories = [
            AboutThing(text: "Phone: +49 151 555 0142", learned: false),
            AboutThing(text: "Preferred instrument: Violin", learned: false, saved: true),
        ]
        let card = FormCard(
            title: "Music school enrolment",
            fields: [
                FormAnswerField(page: 1, number: 4, label: "Phone", originalLabel: "Telefon", kind: .phone, state: .unknown, dismissed: true),
                FormAnswerField(page: 2, number: 6, label: "Preferred instrument", originalLabel: "Wunschinstrument", handwrittenValue: true, writtenValue: "Gitarre", writtenTranslation: "Guitar", kind: .text, state: .alreadyWritten),
            ]
        )
        let matched = FormMatch.apply(to: card, context: .init(aboutMe: memories, today: today))
        #expect(matched.fields[0].state == .unknown && matched.fields[0].answer == nil && matched.fields[0].dismissed)
        #expect(matched.fields[1].state == .alreadyWritten && matched.fields[1].answer == nil)
        #expect(matched.fields[1].writtenDisplay == "Gitarre (Guitar)")
    }

    @Test func showOriginalAndMixedLanguageRulesWorkLocally() {
        let german = FormAnswerField(page: 1, number: 1, label: "Child's name", originalLabel: "Name des Kindes", printedLanguage: "German")
        let english = FormAnswerField(page: 1, number: 5, label: "E-Mail (optional)", originalLabel: "E-Mail (optional)", printedLanguage: "English")
        #expect(german.hasTranslation)
        #expect(german.shownLabel(showOriginal: false) == "Child's name")
        #expect(german.shownLabel(showOriginal: true) == "Name des Kindes")
        #expect(!english.hasTranslation)
        #expect(english.shownLabel(showOriginal: false) == "E-Mail (optional)")
        #expect(english.shownLabel(showOriginal: true) == "E-Mail (optional)")
    }

    @Test func collectChildrenUsesWholeTokensOnly() {
        let people = [
            person(id: 1, name: "Robin Berg", role: "my person", birth: "1990-01-01"),
            person(id: 2, name: "Theo Berg", role: "grandson", birth: "2022-04-04"),
            person(id: 3, name: "Kai Berg", role: "stepson", birth: "2018-02-02"),
            person(id: 4, name: "Mila Hartwig", role: "my daughter", birth: "2019-05-12"),
            person(id: 5, name: "Lukas Hartwig", role: "mein Kind", birth: "2017-08-20"),
            person(id: 6, name: "Hanna Hartwig", role: "Tochter", birth: "2020-03-15"),
            person(id: 7, name: "Jonas Hartwig", role: "Sohn", birth: "2016-09-03"),
        ]
        let names = FormMatch.collectChildren(from: people).map(\.name)
        #expect(names == ["Hanna Hartwig", "Jonas Hartwig", "Lukas Hartwig", "Mila Hartwig"])
    }

    @Test func earlierFormPersonNameDoesNotCrossMatchDifferentLabels() throws {
        let nov4 = try #require(BillCheck.date("2026-11-04"))
        let earlier = FormCard(
            title: "Camp form",
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Emergency contact", originalLabel: "Notfallkontakt", kind: .personName, state: .ready, answer: "Sabine Klein"),
            ],
            created: nov4
        )
        let current = FormCard(
            title: "Music school enrolment",
            fields: [
                FormAnswerField(page: 1, number: 1, label: "Teacher's name", originalLabel: "Name der Lehrkraft", kind: .personName),
                FormAnswerField(page: 1, number: 2, label: "Emergency contact", originalLabel: "Notfallkontakt", kind: .personName),
            ]
        )
        let matched = FormMatch.apply(to: current, context: .init(earlierForms: [earlier], today: today))
        #expect(matched.fields[0].state == .unknown && matched.fields[0].answer == nil)
        #expect(matched.fields[1].state == .check && matched.fields[1].answer == "Sabine Klein")
    }
}

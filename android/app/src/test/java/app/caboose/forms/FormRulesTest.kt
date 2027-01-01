package app.caboose.forms

import app.caboose.data.Memory
import app.caboose.data.Message
import app.caboose.folders.FolderEntry
import app.caboose.folders.People
import app.caboose.scan.Spot
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Pure unit tests for Fill a form (#461). Invented data only. */
class FormRulesTest {
    private val today = LocalDate.of(2026, 12, 30)
    private val utc = ZoneOffset.UTC
    private val nov4Ms = LocalDate.of(2026, 11, 4).atStartOfDay(utc).toInstant().toEpochMilli()
    private val nov2Ms = LocalDate.of(2026, 11, 2).atStartOfDay(utc).toInstant().toEpochMilli()

    private fun twoPageOcrText(): Map<Int, String> = mapOf(
        1 to """
            Musikschule Auenfeld
            Name des Kindes
            Geburtsdatum
            Anschrift
            Telefon
            E-Mail (optional)
            Wunschinstrument
        """.trimIndent(),
        2 to """
            Bisherige Erfahrung
            Ausweisnummer
            Unterschrift
        """.trimIndent(),
    )

    private fun twoPageServerJson(): String = """
        {
          "title": "Music school enrolment",
          "subtitle": "Musikschule Auenfeld",
          "language": "German",
          "pages": [
            {
              "page": 1,
              "language": "German",
              "fields": [
                {"label": "Name des Kindes", "translation": "Child's name", "language": "German", "kind": "child_name"},
                {"label": "Geburtsdatum", "translation": "Date of birth", "language": "German", "kind": "birth_date"},
                {"label": "Anschrift", "translation": "Address", "language": "German", "kind": "address"},
                {"label": "Telefon", "translation": "Phone", "language": "German", "kind": "phone"},
                {"label": "E-Mail (optional)", "translation": "E-Mail (optional)", "language": "English", "kind": "email"},
                {"label": "Wunschinstrument", "translation": "Preferred instrument", "language": "German", "kind": "text"},
                {"label": "Phantom Field Not On Page", "translation": "Phantom", "language": "English", "kind": "text"}
              ]
            },
            {
              "page": 2,
              "language": "German",
              "fields": [
                {"label": "Bisherige Erfahrung", "translation": "Previous experience", "language": "German", "handwrittenLabel": true, "kind": "text"},
                {"label": "Ausweisnummer", "translation": "ID document number", "language": "German", "kind": "locked", "handwrittenValue": "SHOULD-BE-WIPED"},
                {"label": "Unterschrift", "translation": "Signature", "language": "German", "kind": "signature", "handwrittenValue": "SIGN-WIPED"}
              ]
            }
          ]
        }
    """.trimIndent()

    private fun baseMemories(): List<Memory> = listOf(
        Memory(id = 1, text = "Full name: Lena Hartwig", source = "you", createdAt = nov2Ms),
        Memory(id = 2, text = "Date of birth: 1988-03-14", source = "you", createdAt = nov2Ms),
        Memory(id = 3, text = "Home address: Kastanienring 14, 21073 Auenfeld", source = "you", createdAt = nov2Ms),
        Memory(id = 4, text = "Phone: +49 151 555 0142", source = "you", createdAt = nov2Ms),
        Memory(id = 5, text = "Email: lena.hartwig@example.test", source = "you", createdAt = nov2Ms),
    )

    private fun oneChildBook(): People.Book {
        val entries = listOf(
            FolderEntry(id = 10, folderId = 1, kind = People.PERSON, value = "Lena Hartwig", words = "myself", quote = "", at = nov2Ms),
            FolderEntry(id = 11, folderId = 1, kind = People.PERSON, value = "Mila Hartwig", words = "my daughter", about = 10, quote = "", at = nov2Ms),
            FolderEntry(id = 12, folderId = 1, kind = People.DATE, label = People.BIRTHDAY, value = "2019-05-12", about = 11, quote = "", at = nov2Ms),
        )
        return People.Book(entries, today)
    }

    private fun twoChildrenBook(): People.Book {
        val entries = listOf(
            FolderEntry(id = 10, folderId = 1, kind = People.PERSON, value = "Lena Hartwig", words = "myself", quote = "", at = nov2Ms),
            FolderEntry(id = 11, folderId = 1, kind = People.PERSON, value = "Mila Hartwig", words = "my daughter", about = 10, quote = "", at = nov2Ms),
            FolderEntry(id = 12, folderId = 1, kind = People.DATE, label = People.BIRTHDAY, value = "2019-05-12", about = 11, quote = "", at = nov2Ms),
            FolderEntry(id = 13, folderId = 1, kind = People.PERSON, value = "Theo Hartwig", words = "my son", about = 10, quote = "", at = nov2Ms),
            FolderEntry(id = 14, folderId = 1, kind = People.DATE, label = People.BIRTHDAY, value = "2016-09-21", about = 13, quote = "", at = nov2Ms),
        )
        return People.Book(entries, today)
    }

    private fun earlierMusicForm(): FormNote = FormNote(
        title = "Summer workshop",
        setLanguage = "English",
        createdAt = nov4Ms,
        fields = listOf(
            FormField(
                id = "old-1",
                page = 1,
                number = 1,
                printedLabel = "Bisherige Erfahrung",
                translatedLabel = "Previous experience",
                printedLanguage = "German",
                kind = FormKind.Text,
                state = FormState.Ready,
                value = "2 years",
                sourceKind = FormSourceKind.Typed,
                sourceDate = "2026-11-04",
            ),
        ),
    )

    private fun parsedMusicForm(): FormNote {
        val parsed = FormRead.parse(
            raw = twoPageServerJson(),
            pageTexts = twoPageOcrText(),
            setLanguage = "English",
            verifyQuotes = true,
        )!!
        return FormNote(
            title = parsed.title,
            subtitle = parsed.subtitle,
            totalPages = 2,
            pages = listOf(
                FormPage(number = 1, language = "German"),
                FormPage(number = 2, language = "German"),
            ),
            fields = parsed.fields,
            setLanguage = "English",
            createdAt = today.atStartOfDay(utc).toInstant().toEpochMilli(),
        )
    }

    @Test
    fun parsesNineFieldsInPrintedOrderAndDropsMissingLabel() {
        val parsed = FormRead.parse(
            raw = twoPageServerJson(),
            pageTexts = twoPageOcrText(),
            setLanguage = "English",
            verifyQuotes = true,
        )
        assertNotNull(parsed)
        parsed!!
        assertEquals(9, parsed.fields.size)
        assertTrue(parsed.fields.none { it.printedLabel.contains("Phantom") })
        assertEquals(
            listOf(
                "Name des Kindes",
                "Geburtsdatum",
                "Anschrift",
                "Telefon",
                "E-Mail (optional)",
                "Wunschinstrument",
                "Bisherige Erfahrung",
                "Ausweisnummer",
                "Unterschrift",
            ),
            parsed.fields.map { it.printedLabel },
        )
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9), parsed.fields.map { it.number })
        assertTrue(parsed.fields[6].handwrittenLabel)
        // Model values on locked and signature fields are wiped immediately in code.
        assertEquals(FormState.Locked, parsed.fields[7].state)
        assertEquals("", parsed.fields[7].handwrittenValue)
        assertEquals("", parsed.fields[7].value)
        assertEquals(FormState.SignByHand, parsed.fields[8].state)
        assertEquals("", parsed.fields[8].handwrittenValue)
        assertEquals("", parsed.fields[8].value)
    }

    @Test
    fun matchesAboutMePeopleAndEarlierFormWithExactCountsAndSources() {
        val matched = FormMatcher.matchNote(
            note = parsedMusicForm(),
            memories = baseMemories(),
            people = oneChildBook(),
            earlierForms = listOf(earlierMusicForm()),
            today = today,
            zone = utc,
        )
        val byNum = matched.fields.associateBy { it.number }

        assertEquals("Mila Hartwig", byNum.getValue(1).value)
        assertEquals(FormState.Ready, byNum.getValue(1).state)
        assertEquals("From People: Mila Hartwig, your daughter", byNum.getValue(1).sourceLabel)

        assertEquals("12 May 2019", byNum.getValue(2).value)
        assertEquals(FormState.Ready, byNum.getValue(2).state)
        assertEquals("From People: Mila Hartwig, your daughter", byNum.getValue(2).sourceLabel)

        assertEquals("Kastanienring 14, 21073 Auenfeld", byNum.getValue(3).value)
        assertEquals("From About me: Home address", byNum.getValue(3).sourceLabel)

        assertEquals("+49 151 555 0142", byNum.getValue(4).value)
        assertEquals("From About me: Phone", byNum.getValue(4).sourceLabel)

        assertEquals("lena.hartwig@example.test", byNum.getValue(5).value)
        assertEquals("From About me: Email", byNum.getValue(5).sourceLabel)

        assertEquals(FormState.Unknown, byNum.getValue(6).state)
        assertEquals("", byNum.getValue(6).value)

        assertEquals(FormState.Check, byNum.getValue(7).state)
        assertEquals("2 years", byNum.getValue(7).value)
        assertEquals("From your last form, 4 Nov 2026", byNum.getValue(7).sourceLabel)

        assertEquals(FormState.Locked, byNum.getValue(8).state)
        assertEquals(LockedType.Id, byNum.getValue(8).lockedType)
        assertEquals("", byNum.getValue(8).value)

        assertEquals(FormState.SignByHand, byNum.getValue(9).state)
        assertEquals("", byNum.getValue(9).value)

        val counts = FormRules.counts(matched.fields)
        assertEquals(5, counts.ready)
        assertEquals(1, counts.check)
        assertEquals(3, counts.byHand)
        assertEquals("5 ready, 1 to check, 3 by hand", FormSay.countsSpoken(counts))
    }

    @Test
    fun savedAboutMeNameAlsoMatchesAdultForm() {
        val form = FormNote(
            title = "Library card",
            fields = listOf(FormField("f1", 1, 1, "Full name", kind = FormKind.Name)),
        )
        val matched = FormMatcher.matchNote(form, baseMemories(), null, emptyList(), today, utc)
        assertEquals(FormState.Ready, matched.fields[0].state)
        assertEquals("Lena Hartwig", matched.fields[0].value)
        assertEquals("From About me: Full name", matched.fields[0].sourceLabel)
    }

    @Test
    fun twoChildrenAskWhichChildWithoutGuessing() {
        val initial = FormMatcher.matchNote(
            note = parsedMusicForm(),
            memories = baseMemories(),
            people = twoChildrenBook(),
            earlierForms = emptyList(),
            today = today,
            zone = utc,
        )
        val childField = initial.fields[0]
        assertEquals(FormState.Unknown, childField.state)
        assertEquals("", childField.value)
        assertEquals("Which child?", childField.chooserQuestion)
        assertEquals(listOf("Mila Hartwig", "Theo Hartwig"), childField.choices.map { it.label })

        // Picking Mila fills child name and lets sibling birth date match Mila on re-match.
        val picked = FormRules.applyPickChild(initial, childField.id, childField.choices.first())
        val rematched = FormMatcher.matchNote(picked, baseMemories(), twoChildrenBook(), emptyList(), today, utc)
        assertEquals("Mila Hartwig", rematched.fields[0].value)
        assertEquals("12 May 2019", rematched.fields[1].value)
        assertEquals(FormState.Ready, rematched.fields[1].state)
    }

    @Test
    fun twoChildrenWithOneBirthdayNeverLeakParentsBirthDate() {
        val oneBirthdayEntries = listOf(
            FolderEntry(id = 10, folderId = 1, kind = People.PERSON, value = "Lena Hartwig", words = "myself", quote = "", at = nov2Ms),
            FolderEntry(id = 11, folderId = 1, kind = People.PERSON, value = "Mila Hartwig", words = "my daughter", about = 10, quote = "", at = nov2Ms),
            FolderEntry(id = 12, folderId = 1, kind = People.DATE, label = People.BIRTHDAY, value = "2019-05-12", about = 11, quote = "", at = nov2Ms),
            FolderEntry(id = 13, folderId = 1, kind = People.PERSON, value = "Theo Hartwig", words = "my son", about = 10, quote = "", at = nov2Ms),
        )
        val book = People.Book(oneBirthdayEntries, today)
        val initial = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), book, emptyList(), today, utc)
        assertEquals(FormState.Unknown, initial.fields[1].state)
        assertEquals("", initial.fields[1].value)

        val pickedTheo = FormRules.applyPickChild(initial, initial.fields[0].id, initial.fields[0].choices.last())
        val matchedTheo = FormMatcher.matchNote(pickedTheo, baseMemories(), book, emptyList(), today, utc)
        assertEquals("Theo Hartwig", matchedTheo.fields[0].value)
        assertEquals(FormState.Unknown, matchedTheo.fields[1].state)
        assertEquals("", matchedTheo.fields[1].value)

        val pickedMila = FormRules.applyPickChild(initial, initial.fields[0].id, initial.fields[0].choices.first())
        val matchedMila = FormMatcher.matchNote(pickedMila, baseMemories(), book, emptyList(), today, utc)
        assertEquals("12 May 2019", matchedMila.fields[1].value)
        assertEquals(FormState.Ready, matchedMila.fields[1].state)
    }

    @Test
    fun childFormWithNoChildrenNeverLeaksParentsBirthDate() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), null, emptyList(), today, utc)
        assertEquals(FormState.Unknown, matched.fields[1].state)
        assertEquals("", matched.fields[1].value)
        assertEquals(FormSourceKind.None, matched.fields[1].sourceKind)
    }

    @Test
    fun copyAllReadyMarksOnlyReadyFieldsCopiedWithoutMarkingDone() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), listOf(earlierMusicForm()), today, utc)
        assertFalse(FormRules.canSaveFilledCopy(matched.fields))
        val copied = FormRules.applyCopyAllReady(matched)
        assertTrue(FormRules.canSaveFilledCopy(copied.fields))
        assertEquals(5, copied.fields.count { it.copied })
        assertTrue(copied.fields.none { it.markedDone })
        assertTrue(copied.fields.filter { it.state != FormState.Ready }.none { it.copied })
    }

    @Test
    fun editsAndToggleOriginalClearSavedPdfMetadata() {
        val base = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), listOf(earlierMusicForm()), today, utc)
            .copy(savedPdfFile = "form_copy_1.pdf", savedPdfId = 7L, savedPdfName = "Music school enrolment, 30 Dec 2026.pdf")
        fun assertCleared(n: FormNote) {
            assertEquals("", n.savedPdfFile)
            assertEquals(0L, n.savedPdfId)
            assertEquals("", n.savedPdfName)
        }
        assertCleared(FormRules.applyConfirmAndCopy(base, base.fields[6].id))
        assertCleared(FormRules.applyNotSure(base, base.fields[6].id))
        assertCleared(FormRules.applyEdit(base, base.fields[3].id, "+49 151 555 0199", remember = false, today = today))
        assertCleared(FormRules.toggleOriginal(base))
        val hw = base.copy(fields = listOf(base.fields[5].copy(state = FormState.AlreadyWritten, handwrittenValue = "Gitarre")))
        assertCleared(FormRules.applyMarkDone(hw, hw.fields[0].id))
        assertCleared(FormRules.mergeAddedPage(base, FormPage(3), emptyList()))
        assertCleared(FormRules.mergeRetry(base, base.copy(serverState = FormServerState.Ok)))
    }

    @Test
    fun cleanPageKeepsQuoteVerificationWhenAnotherPageIsPoor() {
        val raw = """
            {
              "title": "Two page test",
              "language": "German",
              "pages": [
                {
                  "page": 1,
                  "language": "German",
                  "fields": [
                    {"label": "Name des Kindes", "translation": "Child's name", "language": "German", "kind": "child_name"},
                    {"label": "Invented On Clean Page", "translation": "Fake", "language": "English", "kind": "text"}
                  ]
                },
                {
                  "page": 2,
                  "language": "German",
                  "fields": [
                    {"label": "Bisherige Erfahrung", "translation": "Previous experience", "language": "German", "kind": "text"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = FormRead.parse(
            raw = raw,
            pageTexts = mapOf(1 to "Name des Kindes", 2 to "garbled ocr"),
            setLanguage = "English",
            verifyQuotes = true,
            poorPages = setOf(2),
        )!!
        assertEquals(listOf("Name des Kindes", "Bisherige Erfahrung"), parsed.fields.map { it.printedLabel })
    }

    @Test
    fun wrongKindValueIsNeverSuggested() {
        val form = FormNote(
            title = "Clinic check-in",
            fields = listOf(
                FormField("f1", 1, 1, "E-Mail", kind = FormKind.Email),
                FormField("f2", 1, 2, "Phone", kind = FormKind.Phone),
                FormField("f3", 1, 3, "Date of birth", kind = FormKind.BirthDate),
                FormField("f4", 1, 4, "Favorite color", kind = FormKind.Text),
            ),
        )
        val badMemories = listOf(
            Memory(id = 1, text = "Email: +49 151 555 0142", source = "you", createdAt = nov2Ms),
            Memory(id = 2, text = "Phone: lena@example.test", source = "you", createdAt = nov2Ms),
            Memory(id = 3, text = "Date of birth: +49 151 555 0142", source = "you", createdAt = nov2Ms),
            Memory(id = 4, text = "Favorite food: Pizza", source = "you", createdAt = nov2Ms),
        )
        val matched = FormMatcher.matchNote(form, badMemories, null, emptyList(), today, utc)
        matched.fields.forEach { f ->
            assertEquals(f.printedLabel, FormState.Unknown, f.state)
            assertEquals(f.printedLabel, "", f.value)
        }
    }

    @Test
    fun confirmAndCopyMarksCheckFieldReadyAndEnablesSaveFilledCopy() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), listOf(earlierMusicForm()), today, utc)
        assertFalse(FormRules.canSaveFilledCopy(matched.fields))
        val check = matched.fields.first { it.state == FormState.Check }
        val confirmed = FormRules.applyConfirmAndCopy(matched, check.id)
        val updated = confirmed.fields.first { it.id == check.id }
        assertEquals(FormState.Ready, updated.state)
        assertTrue(updated.confirmed)
        assertTrue(updated.copied)
        assertTrue(FormRules.canSaveFilledCopy(confirmed.fields))
    }

    @Test
    fun editWithoutRememberLeavesSourceTypedAndRememberAddsDateProofWithUndo() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), emptyList(), today, utc)
        val phone = matched.fields[3]

        val editedOnly = FormRules.applyEdit(matched, phone.id, "+49 151 555 0199", remember = false, today = today)
        val fOnly = editedOnly.fields[3]
        assertEquals("+49 151 555 0199", fOnly.value)
        assertEquals(FormSourceKind.Typed, fOnly.sourceKind)
        assertEquals("You typed this.", fOnly.sourceLabel)
        assertFalse(fOnly.remembered)

        val remembered = FormRules.applyEdit(matched, phone.id, "+49 151 555 0199", remember = true, today = today, memoryId = 42L)
        val fRem = remembered.fields[3]
        assertEquals(FormSourceKind.AboutMe, fRem.sourceKind)
        assertEquals("From About me: Phone, added 30 Dec 2026", fRem.sourceLabel)
        assertTrue(fRem.remembered)
        assertEquals(42L, fRem.rememberedMemoryId)

        val undone = FormRules.applyUndoRemember(remembered, phone.id, phone)
        assertEquals("+49 151 555 0142", undone.fields[3].value)
        assertFalse(undone.fields[3].remembered)
    }

    @Test
    fun notSureClearsSuggestionAndPreventsReOfferingOnSameForm() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), listOf(earlierMusicForm()), today, utc)
        val check = matched.fields[6]
        val cleared = FormRules.applyNotSure(matched, check.id)
        assertEquals(FormState.Unknown, cleared.fields[6].state)
        assertEquals("", cleared.fields[6].value)
        assertTrue("2 years" in cleared.fields[6].dismissedValues)

        val rematched = FormMatcher.matchNote(cleared, baseMemories(), oneChildBook(), listOf(earlierMusicForm()), today, utc)
        assertEquals(FormState.Unknown, rematched.fields[6].state)
        assertEquals("", rematched.fields[6].value)
    }

    @Test
    fun allLockedTypesAndSignatureAreBlockedAndAbsentFromCopyAndPdf() {
        val labels = listOf(
            "ID document number" to LockedType.Id,
            "Personalausweisnummer" to LockedType.Id,
            "Reisepassnummer" to LockedType.Passport,
            "Passnummer" to LockedType.Passport,
            "Steuer-ID" to LockedType.Tax,
            "Steueridentifikationsnummer" to LockedType.Tax,
            "Social security number" to LockedType.SocialSecurity,
            "Sozialversicherungsnr" to LockedType.SocialSecurity,
            "IBAN bank account" to LockedType.Bank,
            "Bankkontonummer" to LockedType.Bank,
            "Health insurance" to LockedType.Health,
            "Krankenversicherungsnummer" to LockedType.Health,
            "Password" to LockedType.Password,
        )
        listOf("Opinion", "Starting", "Preferred instrument").forEach { ok ->
            assertNull("Expected '$ok' not to be locked", FormRules.lockedTypeOf(ok))
        }
        labels.forEach { (label, expectedType) ->
            assertEquals(label, expectedType, FormRules.lockedTypeOf(label))
            val f = FormRules.enforcePrivacy(
                FormField("l", 1, 1, label, state = FormState.Ready, value = "SECRET-123", handwrittenValue = "HW", copied = true, confirmed = true),
            )
            assertEquals(FormState.Locked, f.state)
            assertEquals("", f.value)
            assertEquals("", f.handwrittenValue)
            assertFalse(f.copied)
            assertFalse(f.confirmed)
            assertTrue(FormRules.pdfFields(listOf(f)).isEmpty())
            assertEquals("", FormRules.copyAllReadyText(listOf(f), "English", false))
            assertFalse(FormRules.canSaveFilledCopy(listOf(f)))
        }

        val sig = FormRules.enforcePrivacy(
            FormField("s", 1, 2, "Unterschrift", state = FormState.Ready, value = "Lena Hartwig", copied = true, confirmed = true),
        )
        assertEquals(FormState.SignByHand, sig.state)
        assertEquals("", sig.value)
        assertTrue(FormRules.pdfFields(listOf(sig)).isEmpty())
        assertEquals("", FormRules.copyAllReadyText(listOf(sig), "English", false))
    }

    @Test
    fun alreadyWrittenBoxShowsTranslationInBracketsAndIsNeverOverwritten() {
        val form = FormNote(
            title = "Music school enrolment",
            setLanguage = "English",
            fields = listOf(
                FormField(
                    id = "hw1",
                    page = 1,
                    number = 1,
                    printedLabel = "Wunschinstrument",
                    translatedLabel = "Preferred instrument",
                    printedLanguage = "German",
                    handwrittenValue = "Gitarre",
                    handwrittenTranslation = "Guitar",
                    kind = FormKind.Text,
                    state = FormState.AlreadyWritten,
                ),
            ),
        )
        val memories = listOf(Memory(id = 1, text = "Preferred instrument: Violin", source = "you", createdAt = nov2Ms))
        val matched = FormMatcher.matchNote(form, memories, null, emptyList(), today, utc)
        assertEquals(FormState.AlreadyWritten, matched.fields[0].state)
        assertEquals("Gitarre", matched.fields[0].handwrittenValue)
        assertEquals("Gitarre (Guitar)", FormRules.displayHandwritten(matched.fields[0], showOriginal = false))
        assertEquals("Gitarre", FormRules.displayHandwritten(matched.fields[0], showOriginal = true))

        val done = FormRules.applyMarkDone(matched, "hw1")
        assertTrue(done.fields[0].markedDone)
        assertEquals(1, FormRules.counts(done.fields).done)
    }

    @Test
    fun mixedLanguageAndShowOriginalToggleWorkLocally() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), emptyList(), today, utc)
        val german = matched.fields[0]
        val english = matched.fields[4]

        assertEquals("Child's name" to "Name des Kindes", FormRules.displayLabel(german, "English", showOriginal = false))
        assertEquals("Name des Kindes" to null, FormRules.displayLabel(german, "English", showOriginal = true))
        assertEquals("E-Mail (optional)" to null, FormRules.displayLabel(english, "English", showOriginal = false))

        val flipped = FormRules.toggleOriginal(matched)
        assertTrue(flipped.showOriginal)
        assertEquals("Name des Kindes" to null, FormRules.displayLabel(german, "English", flipped.showOriginal))
        assertEquals("Gitarre", FormRules.displayHandwritten(FormField("x", 1, 1, "Instrument", handwrittenValue = "Gitarre", handwrittenTranslation = "Guitar"), flipped.showOriginal))
    }

    @Test
    fun retryDoesNotDuplicateFieldsOrDropTypedAnswersAndHandlesFailedPage() {
        val existing = FormNote(
            title = "Paper form",
            totalPages = 2,
            pages = listOf(
                FormPage(1, language = "German", failed = false),
                FormPage(2, language = "German", failed = true),
            ),
            fields = listOf(
                FormField("p1-f1", 1, 1, "Name des Kindes", printedLanguage = "German", value = "Mila Hartwig", typedNow = true, state = FormState.Ready),
                FormField("p1-f2", 1, 2, "Wunschinstrument", printedLanguage = "German", value = "Violin", typedNow = true, state = FormState.Ready),
            ),
            serverState = FormServerState.Away,
        )
        val fresh = FormNote(
            title = "Music school enrolment",
            totalPages = 2,
            pages = listOf(
                FormPage(1, language = "German", failed = false),
                FormPage(2, language = "German", failed = false),
            ),
            fields = listOf(
                FormField("new-1", 1, 1, "Name des Kindes", translatedLabel = "Child's name", printedLanguage = "German"),
                FormField("new-2", 1, 2, "Wunschinstrument", translatedLabel = "Preferred instrument", printedLanguage = "German"),
                FormField("new-3", 2, 3, "Telefon", translatedLabel = "Phone", printedLanguage = "German"),
            ),
            serverState = FormServerState.Ok,
        )
        val merged = FormRules.mergeRetry(existing, fresh)
        assertEquals(3, merged.fields.size)
        assertEquals("Mila Hartwig", merged.fields[0].value)
        assertEquals("Child's name", merged.fields[0].translatedLabel)
        assertEquals("Violin", merged.fields[1].value)
        assertEquals("Preferred instrument", merged.fields[1].translatedLabel)
        assertEquals("Telefon", merged.fields[2].printedLabel)
        assertEquals(FormServerState.Ok, merged.serverState)
        assertTrue(merged.pages.none { it.failed })
    }

    @Test
    fun copyAllReadyJoinsInOrderAndPdfNameAndOmissionMatchSpec() {
        val matched = FormMatcher.matchNote(parsedMusicForm(), baseMemories(), oneChildBook(), listOf(earlierMusicForm()), today, utc)
        val copiedAll = FormRules.copyAllReadyText(matched.fields, "English", false)
        assertEquals(
            listOf(
                "Child's name: Mila Hartwig",
                "Date of birth: 12 May 2019",
                "Address: Kastanienring 14, 21073 Auenfeld",
                "Phone: +49 151 555 0142",
                "E-Mail (optional): lena.hartwig@example.test",
            ).joinToString("\n"),
            copiedAll,
        )
        assertEquals("Music school enrolment, 30 Dec 2026", FormRules.pdfFileName("Music school enrolment", today))
        assertEquals("Form A B, 30 Dec 2026", FormRules.pdfFileName("Form A/B", today))

        val pdfFields = FormRules.pdfFields(matched.fields)
        assertTrue(pdfFields.none { it.state == FormState.Locked || it.state == FormState.SignByHand })
        assertTrue(pdfFields.all { it.value.isNotBlank() || it.handwrittenValue.isNotBlank() })
    }

    @Test
    fun detectsTwoFormsInOneBatchAndAddsPagesInOrder() {
        val pages = listOf(
            FormPage(1, title = "Music school enrolment"),
            FormPage(2, title = ""),
            FormPage(3, title = "Sports club membership"),
        )
        val split = FormRules.detectTwoForms(pages)
        assertNotNull(split)
        assertEquals(listOf(1, 2), split!!.firstPages)
        assertEquals(listOf(3), split.secondPages)

        val batch = FormNote(
            title = "Music school enrolment",
            totalPages = 3,
            pages = pages,
            fields = listOf(
                FormField("f1", 1, 1, "Name des Kindes"),
                FormField("f2", 2, 2, "Bemerkungen"),
                FormField("f3", 3, 3, "Mitgliedsart"),
            ),
            splitBatch = split,
            savedPdfFile = "old.pdf",
            savedPdfId = 5L,
            savedPdfName = "old.pdf",
        )
        val (firstCard, secondCard) = FormRules.splitBatch(batch, nov4Ms)!!
        assertEquals(2, firstCard.totalPages)
        assertEquals(listOf(1, 2), firstCard.pages.map { it.number })
        assertTrue(FormRules.missingPages(firstCard).isEmpty())
        assertEquals(listOf("Name des Kindes", "Bemerkungen"), firstCard.fields.map { it.printedLabel })
        assertEquals("", firstCard.savedPdfFile)
        assertEquals(1, secondCard.totalPages)
        assertEquals(listOf(1), secondCard.pages.map { it.number })
        assertTrue(FormRules.missingPages(secondCard).isEmpty())
        assertEquals(listOf(1), secondCard.fields.map { it.page })
        assertEquals(listOf("Mitgliedsart"), secondCard.fields.map { it.printedLabel })
        assertEquals("", secondCard.savedPdfFile)

        val base = FormNote(
            title = "Music school enrolment",
            totalPages = 2,
            pages = listOf(FormPage(1)),
            fields = listOf(
                FormField("f1", 1, 1, "Name des Kindes"),
                FormField("f2", 2, 2, "Bemerkungen", notInPhoto = true),
            ),
        )
        assertEquals(listOf(2), FormRules.missingPages(base))
        val added = FormRules.mergeAddedPage(base, FormPage(2), listOf(FormField("p2-1", 2, 1, "Bemerkungen")))
        assertTrue(FormRules.missingPages(added).isEmpty())
        assertEquals(2, added.fields.size)
        assertFalse(added.fields[1].notInPhoto)
    }

    @Test
    fun phoneOnlyReadWorksWithUnicodeWordsAndFormNoteFilesListsAllMedia() {
        val unicodePages = listOf(
            FormPage(
                number = 1,
                language = "German",
                lines = listOf(
                    FormLine("Name des Kindes", Spot(0.1f, 0.1f, 0.5f, 0.15f)),
                    FormLine("Straße bei Müller Café 東京", Spot(0.1f, 0.2f, 0.8f, 0.25f)),
                    FormLine("Ausweisnummer", Spot(0.1f, 0.3f, 0.5f, 0.35f)),
                ),
            ),
        )
        val phoneFields = FormRead.fromPhoneLines(unicodePages, "English")
        assertEquals(3, phoneFields.size)
        assertEquals(FormState.Locked, phoneFields[2].state)

        val note = FormNote(
            title = "Unicode form",
            pages = listOf(FormPage(1, file = "form_1_p1.jpg"), FormPage(2, file = "form_1_p2.jpg")),
            fields = listOf(FormField("f1", 1, 1, "Straße", cropFile = "form_1_p1_f1.jpg")),
        )
        val msg = note.row("chat-1", 123L, "/data/media/form_1_p1.jpg")
        assertEquals(
            setOf(
                "/data/media/form_1_p1.jpg",
                "/data/media/form_1_p2.jpg",
                "/data/media/form_1_p1_f1.jpg",
            ),
            FormNote.files(msg).toSet(),
        )
        assertEquals("Unicode form", FormNote.of(msg)?.title)
        assertEquals(FormNote.KIND, msg.kind)
    }

    @Test
    fun formWordsNeverOfferForbiddenActionsAndDetectorCatchesViolations() {
        // Mutation proof: detector MUST flag real forbidden action labels.
        listOf("Submit", "Send form", "Upload PDF", "File", "File this form", "Auto-fill", "Autofill", "Sign", "Sign this form").forEach { bad ->
            assertTrue("Expected detector to flag '$bad'", FormRules.offersForbiddenAction(bad))
        }
        // Every shipped action and string in FormSay must pass cleanly.
        FormSay.ALL_LINES.forEach { line ->
            assertFalse("Forbidden action word found in '$line'", FormRules.offersForbiddenAction(line))
        }
        assertFalse(FormRules.offersForbiddenAction(FormSay.serverAway("German")))
        assertFalse(FormRules.offersForbiddenAction(FormSay.noModel("German")))
        assertFalse(FormRules.offersForbiddenAction(FormSay.copyReadyLabel(5)))
        assertFalse(FormRules.offersForbiddenAction(FormSay.missingPageBanner(listOf(2), 2)))

        val missingField = FormField("m1", 2, 1, "Bemerkungen", notInPhoto = true)
        val missingSpoken = FormSay.fieldSpoken(missingField, 1, "English", false)
        assertTrue(missingSpoken.contains("Not in the photo"))
        assertFalse(missingSpoken.contains("Unknown"))
        assertEquals(1, Regex("Not in the photo").findAll(missingSpoken).count())

        val doneField = FormField("d1", 1, 1, "Wunschinstrument", state = FormState.AlreadyWritten, handwrittenValue = "Gitarre", markedDone = true)
        assertTrue(FormSay.fieldSpoken(doneField, 1, "English", false).contains("Done"))
    }

    @Test
    fun lockedFieldsAreMaskedInTextAndBoxesWithoutTouchingOtherColumns() {
        val lines = listOf(
            FormLine("Name: Mila Hartwig", Spot(0.05f, 0.10f, 0.50f, 0.14f), column = 1, row = 1),
            FormLine("Ausweisnummer: DE-991827364", Spot(0.05f, 0.20f, 0.42f, 0.24f), column = 1, row = 2),
            FormLine("Telefon: +49 151 555 0142", Spot(0.55f, 0.20f, 0.90f, 0.24f), column = 2, row = 2),
            FormLine("IBAN DE89 3704 0044 0532 0130 00", Spot(0.05f, 0.30f, 0.60f, 0.34f), column = 1, row = 3),
            FormLine("ID number:", Spot(0.05f, 0.40f, 0.28f, 0.44f), column = 1, row = 4),
            FormLine("99887766", Spot(0.05f, 0.46f, 0.30f, 0.50f), column = 1, row = 5),
            FormLine("ID number: ________", Spot(0.05f, 0.56f, 0.40f, 0.60f), column = 1, row = 6),
        )
        val masked = FormRun.maskLockedLines(lines)
        assertEquals(
            listOf(
                "Name: Mila Hartwig",
                "Ausweisnummer: [locked]",
                "Telefon: +49 151 555 0142",
                "IBAN [locked]",
                "ID number:",
                "[locked]",
                "ID number: ________",
            ),
            masked.map { it.text },
        )
        assertEquals(
            "Name: Mila\nTax ID: [locked]\nPhone: 555-0142",
            FormRun.maskLockedRawText("Name: Mila\nTax ID: 12-3456789\nPhone: 555-0142"),
        )
        val spots = FormRun.lockedMaskSpots(lines)
        assertEquals(5, spots.size)
        // Left-column locked box must stop before right-column Telefon (x=0.55).
        assertTrue(spots[0].right < 0.55f)
        // Unlocked Name row above (bottom=0.14) must not be covered.
        assertTrue(spots.none { it.top < 0.14f })
    }
}

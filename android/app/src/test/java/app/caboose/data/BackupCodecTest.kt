package app.caboose.data

import app.caboose.agent.UiShow
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupCodecTest {
    private fun doc(title: String = "Visa renewal plan") = BackupDoc(
        createdAt = 1_700_000_000_000,
        conversations = listOf(Conversation("c1", title, 1, 2), Conversation("c2", "Second", 1, 2)),
        messages = listOf(Message(1, "c1", "user", "my passport number is X123", 1)),
        memories = listOf(Memory(1, "Allergic to shellfish", "you", false, 1)),
        automations = emptyList(), servers = listOf(McpServer(1, "n", "https://x", "", true, "ask")),
        chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
        toolOn = emptyMap(), toolPerm = emptyMap(),
    )
    private fun media() = listOf(BackupCodec.Media("img_1.png", 4) { byteArrayOf(1, 2, 3, 4).inputStream() })
    private fun pack(pass: String?, d: BackupDoc = doc()) =
        BackupFiles.pack(d, BackupCodec.headerOf(d, 1, 4, true, !pass.isNullOrEmpty(), "Test phone"), media(), pass)

    @Test fun lockedBackupRoundTrips() {
        val o = BackupFiles.open(pack("a good passphrase"), "a good passphrase")
        assertEquals(2, o.doc.conversations.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), o.media["img_1.png"])
    }

    @Test fun remindersComeBackAndAnOlderBackupHasNone() {
        val r = app.caboose.remind.PlainReminder(3, "Call the dentist", 1_800_000_000_000)
        assertEquals(listOf(r), BackupFiles.open(pack("a good passphrase", doc().copy(reminders = listOf(r))), "a good passphrase").doc.reminders)
        assertFalse("reminders" in String(BackupFiles.open(pack(null), null).doc.let { kotlinx.serialization.json.Json.encodeToString(BackupDoc.serializer(), it) }.toByteArray()))
    }

    @Test fun aChartComesBackAsItWas() {
        val stored = UiShow.Turn().handle("""{"type":"chart","title":"Weight","x":["Jan","Feb"],"y":[82.4,81.9],"unit":"kg"}""", emptyList()).stored!!
        val d = doc().let { it.copy(messages = it.messages + Message(2, "c1", "system", stored, 2, kind = "ui")) }
        val m = BackupFiles.open(pack("a good passphrase", d), "a good passphrase").doc.messages.last()
        assertEquals("ui", m.kind)
        val c = (UiShow.load(m.content) as UiShow.Loaded.Shown).card as UiShow.Chart
        assertEquals(listOf("Jan", "Feb"), c.x); assertEquals(listOf(82.4, 81.9), c.series[0].y); assertEquals("kg", c.unit); assertEquals("Weight", c.title)
    }

    @Test fun lockedFileHoldsNoReadableContent() {
        val text = String(pack("a good passphrase"), Charsets.ISO_8859_1)
        listOf("Visa renewal plan", "passport", "shellfish", "backup.json", "a good passphrase").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test fun passphraseIsNotInTheDocument() {
        val all = kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToJsonElement(BackupDoc.serializer(), doc()) as kotlinx.serialization.json.JsonObject
        // The key of a memory says what it was counted from. No other part has one, so the key of a server is not there.
        assertTrue("memories" in all); val j = (all - "memories").toString()
        assertFalse("$all".contains("backupPass")); assertFalse(j.contains("\"key\""))
    }

    @Test fun wrongPassphraseIsRefused() {
        val e = assertThrows(IllegalArgumentException::class.java) { BackupFiles.open(pack("a good passphrase"), "another passphrase") }
        assertTrue(e.message!!.contains("passphrase"))
    }

    @Test fun lockedFileAsksForAPassphrase() {
        assertThrows(IllegalArgumentException::class.java) { BackupFiles.open(pack("a good passphrase"), null) }
    }

    @Test fun headerReadsWithoutThePassphrase() {
        val h = BackupFiles.header(pack("a good passphrase"))!!
        assertTrue(h.encrypted)
        assertEquals(2, h.chats); assertEquals(1, h.memories); assertEquals(0, h.automations)
        assertEquals(1, h.mediaFiles); assertEquals("Test phone", h.device)
        assertEquals("2 chats, 1 thing about you, 0 scheduled runs", h.counts())
    }

    @Test fun aChangedHeaderStopsTheBackupOpening() {
        val b = pack("a good passphrase")
        val n = ByteBuffer.wrap(b, 4, 4).int
        val h = String(b, 8, n)
        val forged = h.replace("\"chats\":2", "\"chats\":9").toByteArray()
        assertEquals(n, forged.size)
        System.arraycopy(forged, 0, b, 8, n)
        assertEquals(9, BackupFiles.header(b)!!.chats)
        assertThrows(IllegalArgumentException::class.java) { BackupFiles.open(b, "a good passphrase") }
    }

    @Test fun unlockedFileHasAReadableHeaderToo() {
        val b = pack(null)
        assertFalse(BackupFiles.isSealed(b))
        assertEquals(2, BackupFiles.header(b)!!.chats)
        assertEquals(2, BackupFiles.open(b, null).doc.conversations.size)
    }

    @Test fun anOldUnlockedFileWithoutAHeaderStillGivesCounts() {
        val d = doc()
        val zip = java.io.ByteArrayOutputStream()
        ZipOutputStream(zip).use { z -> z.putNextEntry(ZipEntry("backup.json")); z.write(kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(BackupDoc.serializer(), d).toByteArray()); z.closeEntry() }
        assertEquals(2, BackupFiles.header(zip.toByteArray())!!.chats)
    }

    @Test fun aFileFromBeforeStreamingOpens() {
        val zip = pack(null); val d = doc()
        val header = kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(BackupHeader.serializer(), BackupCodec.headerOf(d, 1, 4, true, true)).toByteArray()
        listOf(header, null).forEach { h ->
            val o = BackupFiles.open(BackupFiles.sealedByPlatform(zip, h, "a good passphrase"), "a good passphrase")
            assertEquals(2, o.doc.conversations.size); assertArrayEquals(byteArrayOf(1, 2, 3, 4), o.media["img_1.png"])
        }
    }

    @Test fun anOlderAppOpensAFileMadeNow() {
        val names = mutableListOf<String>()
        java.util.zip.ZipInputStream(BackupFiles.openedByPlatform(pack("a good passphrase"), "a good passphrase").inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { names += it.name } }
        assertEquals(listOf("backup.json", "media/img_1.png"), names)
    }

    @Test fun oneChangedOrMissingByteStopsTheBackupOpening() {
        val b = pack("a good passphrase")
        val changed = b.copyOf().also { it[it.size - 40] = (it[it.size - 40] + 1).toByte() }
        listOf(changed, b.copyOf(b.size - 1), b.copyOf(60)).forEach { assertThrows(IllegalArgumentException::class.java) { BackupFiles.open(it, "a good passphrase") } }
    }

    @Test fun anOldLockedFileHasNoHeader() {
        assertNull(BackupFiles.header("CBK1".toByteArray() + ByteArray(64)))
    }

    @Test fun somethingElseIsNotABackup() {
        assertThrows(IllegalArgumentException::class.java) { BackupFiles.header("hello".toByteArray()) }
    }

    @Test fun aGeneratedKeyOpensWhenTypedBackWithSpacesAndCapitals() {
        val key = BackupKey.generate()
        val b = pack(key)
        assertEquals(2, BackupFiles.open(b, BackupKey.format(key).uppercase()).doc.conversations.size)
    }

    @Test fun mediaNamesThatEscapeAreDropped() {
        val d = doc()
        val evil = listOf(BackupCodec.Media("../evil.png", 1) { byteArrayOf(1).inputStream() }, BackupCodec.Media("ok.png", 1) { byteArrayOf(2).inputStream() })
        val o = BackupFiles.open(BackupFiles.pack(d, BackupCodec.headerOf(d, 2, 2, true, false), evil, null), null)
        assertEquals(setOf("ok.png"), o.media.keys)
    }

    @Test fun progressRisesAndEndsAtOneHundred() {
        val seen = mutableListOf<Int>()
        val d = doc()
        BackupFiles.pack(d, BackupCodec.headerOf(d, 1, 4, true, true), media(), "a good passphrase") { seen += it }
        assertEquals(100, seen.last()); assertEquals(seen.sorted(), seen); assertTrue(seen.size > 3)
    }

    @Test fun anEncryptedBackupWithNoKeyIsRefused() {
        assertThrows(BackupFault::class.java) { Backup.requireKey(true, "") }
        Backup.requireKey(false, null); Backup.requireKey(true, "x")
    }

    @Test fun whatDoesNotComeBackIsSaid() {
        val n = notRestored(servers = 2, mediaIncluded = false, hasImages = true).joinToString("\n")
        assertTrue(n.contains("Android permissions")); assertTrue(n.contains("Keys for model servers"))
        assertTrue(n.contains("The sign-in to")); assertTrue(n.contains("Pictures and files"))
        assertTrue(n.contains("2 services"))
        assertFalse(notRestored(0, true, true).joinToString().contains("sign-in"))
    }

    @Test fun anOpenBackupSaysWhatItLeftOut() {
        val open = notRestored(0, mediaIncluded = true, hasImages = false, open = true).last()
        for (w in listOf("Folders", "bills", "shopping", "without a passphrase", "What this phone has of them stays")) assertTrue(w, w in open)
        assertFalse(notRestored(0, true, false).any { "Folders" in it || "calendar." in it })
        assertTrue(notRestored(0, true, false, calendarAsks = true).last().startsWith("The Always for adding to your calendar."))
    }

    @Test fun monthlyIsThirtyDays() {
        assertEquals(30L, backupPeriodDays("monthly")); assertEquals(7L, backupPeriodDays("weekly")); assertEquals(1L, backupPeriodDays("daily"))
    }

    @Test fun sizesRead() {
        assertEquals("900 B", humanSize(900)); assertEquals("2 KB", humanSize(2048)); assertEquals("1.5 MB", humanSize(1572864))
    }
}

class BackupKeyTest {
    @Test fun keyIs64LowercaseHex() {
        val k = BackupKey.generate()
        assertEquals(64, k.length); assertTrue(BackupKey.isKey(k))
    }
    @Test fun keysDiffer() { assertNotEquals(BackupKey.generate(), BackupKey.generate()) }
    @Test fun aSeededSourceIsNotAnAllZeroKey() { assertNotEquals("0".repeat(64), BackupKey.generate(java.util.Random(1))) }
    @Test fun formatGroupsInEights() {
        val f = BackupKey.format("a".repeat(64))
        assertEquals(8, f.split(" ").size); assertTrue(f.split(" ").all { it.length == 8 })
    }
    @Test fun normalizeUnderstandsAKeyAndLeavesAPassphrase() {
        val k = BackupKey.generate()
        assertEquals(k, BackupKey.normalize(" " + BackupKey.format(k).uppercase() + "\n"))
        assertEquals(k, BackupKey.normalize(k.chunked(8).joinToString("-")))
        assertEquals("my pass phrase", BackupKey.normalize("my pass phrase"))
    }
    @Test fun shortPassphraseIsRefused() {
        assertNotNull(BackupKey.passphraseProblem("short")); assertNull(BackupKey.passphraseProblem("long enough"))
    }
    @Test fun pluralAgreesWithTheCount() {
        assertEquals("1 step", plural(1, "step")); assertEquals("0 steps", plural(0, "step")); assertEquals("2 memories", plural(2, "memory", "memories"))
    }

    @Test fun savingAPassphraseSaysWhatIsMissing() {
        assertEquals("Type a passphrase first.", BackupKey.saveProblem("", ""))
        assertEquals("Use at least 8 characters.", BackupKey.saveProblem("short", "short"))
        assertEquals("Type it again in the second field.", BackupKey.saveProblem("long enough", ""))
        assertEquals("The two do not match.", BackupKey.saveProblem("long enough", "long enouhg"))
        assertNull(BackupKey.saveProblem("long enough", "long enough"))
    }
}

package app.caboose.mail

import app.caboose.agent.Tier
import app.caboose.agent.ToolRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch

/** The update from the version that held one mailbox. The records are written here as that version wrote them, not through today's classes. */
class MailMigrationTest {
    private val box = PlainBox()
    private val account = """{"kind":"imap_oauth","address":"alex@gmail.com","imapHost":"imap.gmail.com","smtpHost":"smtp.gmail.com","secret":"ACCESS","provider":"Gmail","oauth":"google","refresh":"REFRESH","expiresAt":1800000000000,"scope":"https://mail.google.com/"}"""
    private val prefs = """{"read":true,"watch":true,"send":true,"state":"Connected","checkedAt":5,"inbox":12,"rules":[{"id":"r7","label":"Visa","from":"visa.example","domain":"","subjectWords":["passport"],"hasAttachment":false,"textCondition":"asks me for a document","action":"notify"}],"reminders":[{"id":"m9","threadRef":"<a@b>","person":"dana@work.example","due":99,"label":"No reply from dana yet"}],"uidValidity":44,"lastUid":321,"lastOk":6,"backoffMin":0,"nextAt":0,"retries":[{"uid":320,"ruleId":"r7","since":4}],"activity":[{"at":3,"label":"Visa","event":"Matched"}],"retentionDays":90,"askMailRecipients":false,"faultNotified":"","googleClientId":"own-client","microsoftClientId":"","microsoftTenant":"","watchContinuously":true,"signInNote":""}"""
    private fun old() = MapKv().also { it.m["account"] = box.seal(account) } to MapKv().also { it.m["prefs"] = prefs }

    @Test fun theOneMailboxIsAccountOneWithEverythingItHad() {
        val (auth, state) = old()
        val c = MailAccounts(auth, state, box).all.single()
        assertEquals("1", c.id); assertEquals(MailState.Connected, c.state()); assertEquals("alex@gmail.com", c.address)
        val a = c.account()!!
        assertEquals(AccountKind.imap_oauth, a.kind); assertEquals("ACCESS", a.secret); assertEquals("REFRESH", a.refresh); assertEquals(1_800_000_000_000, a.expiresAt)
        val p = c.store.value
        assertEquals(listOf("r7"), p.rules.map { it.id }); assertEquals("asks me for a document", p.rules.single().textCondition)
        assertEquals("<a@b>", p.reminders.single().threadRef); assertEquals(99, p.reminders.single().due)
        assertEquals(Watermark(44, 321), Watermark(p.uidValidity, p.lastUid)); assertEquals(1, p.retries.size); assertEquals(1, p.activity.size)
        assertTrue(p.send && p.watchContinuously); assertFalse(p.askMailRecipients); assertEquals(90, p.retentionDays)
        assertEquals("the token is renewed by the client that got it", "own-client", MailTokens(c).clientFor(OAuthProvider.Google).clientId)
    }

    @Test fun openingWritesNothing() {
        val (auth, state) = old(); val before = auth.m.toMap() to state.m.toMap()
        MailAccounts(auth, state, box).all.single().account()
        assertEquals(before, auth.m.toMap() to state.m.toMap())
    }

    @Test fun addingASecondOneLeavesTheRecordsOfTheFirstAlone() {
        val (auth, state) = old(); val sealed = auth.m["account"]
        val all = MailAccounts(auth, state, box)
        val b = all.save(MailAccount(address = "alex@work.example", imapHost = "i", smtpHost = "s", secret = "pw"), "", 1)
        assertEquals("2", b.id); assertEquals(sealed, auth.m["account"]); assertEquals(prefs, state.m["prefs"])
        assertFalse("a new account starts with sending off", b.store.value.send); assertTrue(b.store.value.askMailRecipients)
        val again = MailAccounts(auth, state, box)
        assertEquals(listOf("alex@gmail.com", "alex@work.example"), again.all.map { it.address })
        assertEquals("REFRESH", again.get("1")!!.account()!!.refresh); assertEquals("pw", again.get("2")!!.account()!!.secret)
    }

    @Test fun aRecordThatCannotBeOpenedKeepsItsRulesAndAsksForASignIn() {
        val (auth, state) = old()
        val c = MailAccounts(auth, state, LostBox()).all.single()
        assertEquals(MailState.NeedsSignIn, c.state()); assertEquals("", c.address); assertEquals(1, c.store.value.rules.size)
        val fixed = MailAccounts(auth, state, box)
        fixed.save(MailAccount(address = "alex@gmail.com", imapHost = "i", smtpHost = "s", secret = "new"), "1", 8)
        assertEquals("new", fixed.all.single().account()!!.secret); assertEquals(321, fixed.all.single().store.value.lastUid)
    }

    @Test fun aSignInThatWasInTheBrowserDuringTheUpdateStillCounts() {
        val kv = MapKv(); kv.m["pending"] = box.seal("""{"state":"st","verifier":"v","provider":"google","address":"alex@gmail.com","send":false,"at":1}""")
        val p = MailPending(kv, box).take("st")!!
        assertEquals("", p.account); assertEquals("v", p.verifier)
    }

    @Test fun clientIdsTypedBeforeAnyAccountAreOfferedForTheFirst() {
        val state = MapKv().also { it.m["prefs"] = """{"googleClientId":"mine"}""" }
        val all = MailAccounts(MapKv(), state, box)
        assertTrue(all.all.isEmpty()); assertEquals("mine", all.clients.value.google)
        assertEquals("mine", all.save(MailAccount(address = "a@gmail.com", imapHost = "i", smtpHost = "s"), "", 1).store.value.googleClientId)
    }
}

class MailAccountsTest {
    private val auth = MapKv(); private val state = MapKv(); private val secrets = MailSecrets { 0L }
    private val all = MailAccounts(auth, state, PlainBox(), secrets)
    private fun acct(address: String, secret: String = "pw") = MailAccount(address = address, imapHost = "i", smtpHost = "s", secret = secret)

    @Test fun theSameAddressTwiceIsOneAccount() {
        val a = all.save(acct("Alex@Example.test"), "", 1)
        a.store.update { it.copy(rules = listOf(WatchRule("r", "x", from = "y"))) }
        val b = all.save(acct("alex@example.TEST", "new"), "", 2)
        assertEquals(a.id, b.id); assertEquals(1, all.all.size); assertEquals("new", b.account()!!.secret); assertEquals(1, b.store.value.rules.size)
    }

    /** Apple's page gives the name without the domain for reading and the whole address for sending. */
    @Test fun onlyICloudIsAskedASecondTimeWithTheShortName() = runBlocking<Unit> {
        val names = ArrayList<String>()
        suspend fun tried(address: String, p: Provider, takes: String?, no: MailException = Faults.refusal("")) = runCatching {
            names.clear(); Providers.named(Providers.account(address, "pw", p)) { a -> a.imapUser.ifBlank { a.username }.also { names += it; if (it != takes) throw no } }.first
        }
        assertEquals("", tried("alex@icloud.com", Providers.icloud, "alex@icloud.com").getOrThrow().imapUser); assertEquals(listOf("alex@icloud.com"), names)
        val short = tried("alex@icloud.com", Providers.icloud, "alex").getOrThrow()
        assertEquals(listOf("alex@icloud.com", "alex"), names); assertEquals("alex", short.imapUser); assertEquals("sending keeps the whole address", "alex@icloud.com", short.username)
        assertEquals(Fault.PasswordRefused, (tried("alex@icloud.com", Providers.icloud, null).exceptionOrNull() as MailException).fault); assertEquals(2, names.size)
        assertTrue(tried("alex@gmail.com", Providers.gmail, "alex").isFailure); assertEquals(1, names.size)
        assertTrue(tried("alex@icloud.com", Providers.icloud, "alex", Faults.classify(java.io.EOFException())).isFailure); assertEquals(1, names.size)
    }
    @Test fun gmailWritesOneMailboxInManyWays() {
        assertEquals(Providers.key("alexsmith@gmail.com"), Providers.key(" Alex.Smith+news@GoogleMail.com"))
        assertNotEquals(Providers.key("alex.smith@work.example"), Providers.key("alexsmith@work.example"))
        assertNotEquals(Providers.key("alex@gmail.com"), Providers.key("sam@gmail.com"))
    }

    @Test fun twoAccountsAtOneProviderStayApart() {
        all.save(acct("alex@gmail.com", "one"), "", 1); all.save(acct("sam@gmail.com", "two"), "", 1)
        assertEquals("one", all.find("alex@gmail.com")!!.account()!!.secret); assertEquals("two", all.find("sam@gmail.com")!!.account()!!.secret)
    }

    @Test fun signingInAgainCannotTurnOneMailboxIntoAnother() {
        val a = all.save(acct("a@x.example"), "", 1); val b = all.save(acct("b@x.example"), "", 1)
        assertThrows(MailException::class.java) { all.save(acct("b@x.example"), a.id, 2) }
        assertThrows(MailException::class.java) { all.save(acct("c@x.example"), a.id, 2) }
        assertThrows(MailException::class.java) { all.save(acct("a@x.example"), "77", 2) }
        assertEquals("a@x.example", a.address); assertEquals("b@x.example", b.address)
    }

    @Test fun removingOneTouchesNothingOfTheOther() {
        MailTaint.clear()
        val a = all.save(acct("a@x.example"), "", 1); val b = all.save(acct("b@x.example"), "", 1)
        listOf(a, b).forEach { c -> c.store.update { it.copy(rules = listOf(WatchRule("r${c.id}", "x", from = "y")), lastUid = 40) } }
        val refA = secrets.put("111111", "code", a.id); val refB = secrets.put("222222", "code", b.id)
        MailTaint.note("found@mail.example"); CodeCards.shared.show(CodeCard(refB, "222222", "x.example", 1, 0, b.id))
        all.pending().put(PendingSignIn("st", "v", "google", "b@x.example", false, 1, b.id))
        all.remove(a.id)
        assertEquals(listOf(b.id), MailAccounts(auth, state, PlainBox()).all.map { it.id })
        assertEquals("pw", b.account()!!.secret); assertEquals(40, b.store.value.lastUid); assertEquals("r2", b.store.value.rules.single().id)
        assertEquals("222222", secrets.take(refB)); assertThrows(MailSecretException::class.java) { secrets.take(refA) }
        assertEquals(refB, CodeCards.shared.card.value!!.ref); assertNotNull(all.pending().take("st"))
        assertTrue("a question before a send is not taken away", MailTaint.tainted("found@mail.example"))
        MailTaint.clear(); CodeCards.shared.clear()
    }

    @Test fun aNumberIsNeverUsedAgain() {
        val a = all.save(acct("a@x.example"), "", 1); all.remove(a.id)
        assertEquals("2", all.save(acct("b@x.example"), "", 1).id)
        assertEquals("3", MailAccounts(auth, state, PlainBox()).save(acct("c@x.example"), "", 1).id)
    }

    @Test fun aRemovedAccountDoesNotComeBackThroughWorkThatWasRunning() {
        val a = all.save(acct("a@x.example"), "", 1); all.pending().put(PendingSignIn("st", "v", "google", "a@x.example", false, 1, a.id))
        all.remove(a.id)
        assertFalse(a.auth.replace(acct("a@x.example", "renewed"))); a.store.update { it.copy(lastUid = 9) }
        assertTrue(auth.m.isEmpty()); assertFalse("prefs" in state.m); assertNull(all.pending().take("st"))
    }

    @Test fun aNameIsShownOnlyWhenThereIsSomethingToTellApart() {
        val a = all.save(acct("a@x.example"), "", 1); assertNull(all.nameOf(a.id))
        all.save(acct("b@x.example"), "", 1); assertEquals("a@x.example", all.nameOf(a.id))
    }

    @Test fun eachAccountKeepsTheClientItSignedInWith() {
        all.setClients(MailClients(google = "one")); val a = all.save(acct("a@gmail.com"), "", 1)
        all.setClients(MailClients(google = "two")); val b = all.save(acct("b@gmail.com"), "", 1)
        assertEquals("one", MailTokens(a).clientFor(OAuthProvider.Google).clientId); assertEquals("two", MailTokens(b).clientFor(OAuthProvider.Google).clientId)
    }
}

/** The tools with several mailboxes. */
class SeveralMailboxesTest {
    private val now = 1_800_000_000_000L
    private fun args(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun full(uid: Long, subject: String, ageS: Long, from: String = "dana@friends.example", text: String = "text") =
        Full(Header(uid, from, "", subject, now - ageS * 1000, messageId = "<$uid-$subject@x>"), "", Parsed(emptyMap(), text, emptyList(), emptyList()))

    private val home = FakeBackend(listOf(full(7, "Dinner", 30), full(5, "Old", 900)), "alex@home.example")
    private val work = FakeBackend(listOf(full(7, "Invoice", 10)), "alex@work.example")
    private val homeStore = MailStore(MapKv()); private val workStore = MailStore(MapKv())
    private var boxes = listOf(linked(home, homeStore, "1"), linked(work, workStore, "2"))
    private val secrets = MailSecrets { now }
    private val cards = ArrayList<CodeCard>()
    private val ops = MailOps({ boxes }, secrets, { now }, onCode = { cards += it })
    private fun refused(block: suspend () -> Unit): String = runBlocking { (runCatching { block() }.exceptionOrNull() as MailToolException).message.orEmpty() }
    private fun down(own: String) = object : MailBackend {
        override val own = own
        private fun no(): Nothing = throw Faults.classify(java.net.UnknownHostException("imap.example"))
        override fun list(folder: String, criteria: String, limit: Int) = no()
        override fun get(folder: String, uid: Long) = no()
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = no()
        override fun saveDraft(raw: ByteArray) = no()
        override fun send(to: List<String>, raw: ByteArray) = no()
        override fun replies(messageId: String) = no()
    }

    // ---- ids ----

    @Test fun anIdSaysItsAccountAndReadsBack() {
        for (id in listOf(MsgId("2", "inbox", 57), MsgId("1", "all", 3))) assertEquals(id, MsgId.parse(id.toString(), boxes).first)
        assertEquals("2-i57", MsgId("2", "inbox", 57).toString())
    }

    @Test fun theSameUidInTwoMailboxesIsTwoMessages() {
        assertTrue(ops.read(args("""{"id":"1-i7"}""")).contains("subject: Dinner")); assertTrue(ops.read(args("""{"id":"2-i7"}""")).contains("subject: Invoice"))
    }

    @Test fun anIdWithoutAnAccountIsTakenOnlyWhileTheFirstIsAlone() {
        assertTrue(refused { ops.read(args("""{"id":"i7"}""")) }.contains("Search again"))
        boxes = boxes.take(1); assertTrue(ops.read(args("""{"id":"i7"}""")).contains("Dinner"))
        boxes = listOf(linked(work, workStore, "2")); assertTrue("the first is gone", refused { ops.read(args("""{"id":"i7"}""")) }.contains("Search again"))
        assertTrue(refused { ops.read(args("""{"id":"1-i7"}""")) }.contains("no longer on this phone"))
    }

    // ---- search ----

    @Test fun aSearchLooksEverywhereAndSaysWhereEachHitIs() = runBlocking<Unit> {
        val out = ops.search(args("{}"))
        assertEquals(listOf("2-i7", "1-i7", "1-i5"), Regex("email_data id=\"([^\"]+)\"").findAll(out).map { it.groupValues[1] }.toList())
        assertTrue(out.contains("account=\"alex@work.example\"")); assertTrue(out.contains("account=\"alex@home.example\""))
    }

    @Test fun aSearchCanBeHeldToOneMailbox() = runBlocking<Unit> {
        assertFalse(ops.search(args("""{"account":"alex@home.example"}""")).contains("Invoice")); assertFalse(ops.search(args("""{"account":"work"}""")).contains("Dinner"))
        assertTrue(refused { ops.search(args("""{"account":"school"}""")) }.let { it.contains("alex@home.example") && it.contains("alex@work.example") })
    }

    @Test fun oneMailboxThatIsDownDoesNotHideTheOthers() = runBlocking<Unit> {
        boxes = listOf(linked(home, homeStore, "1"), Linked("2", "alex@work.example", workStore) { down("alex@work.example") }, Linked("3", "c@x.example", MailStore(MapKv()), MailRoute.NEEDS_SIGN_IN) { error("not asked") })
        val out = ops.search(args("{}"))
        assertTrue(out, out.contains("Dinner") && out.contains("Not searched: c@x.example (needs the user to sign in again), alex@work.example (The mail server of this account did not answer)"))
        assertTrue(refused { ops.search(args("""{"account":"c@x.example"}""")) }.contains("sign in again"))
    }

    @Test fun whenAllAreDownItIsAnErrorAndNotAnEmptyAnswer() {
        boxes = listOf("a@x.example", "b@x.example").mapIndexed { i, a -> Linked("${i + 1}", a, MailStore(MapKv())) { down(a) } }
        assertTrue(refused { ops.search(args("{}")) }.let { it.contains("a@x.example: The mail server of this account did not answer") && it.contains("b@x.example: The mail server of this account did not answer") })
    }

    /** Red when the fault itself does not ask for the network. */
    @Test fun aPhoneWithoutANetworkIsToldAsOneForEveryMailbox() {
        val system = Faults.online; Faults.online = { false }
        try {
            boxes = listOf("a@x.example", "b@x.example").mapIndexed { i, a -> Linked("${i + 1}", a, MailStore(MapKv())) { down(a) } }
            assertEquals("a@x.example: This phone has no network connection. b@x.example: This phone has no network connection.", refused { ops.search(args("{}")) })
        } finally { Faults.online = system }
    }

    @Test fun oneThatHangsIsLeftBehind() = runBlocking<Unit> {
        val never = CountDownLatch(1)
        val fan = Fan.out(boxes, limitMs = 300) { if (it.id == "2") never.await(); it.id }
        never.countDown()
        assertEquals(listOf("1"), fan.got.map { it.second }); assertEquals("did not answer in time", fan.missed.single().second)
    }

    @Test fun readingSwitchedOffForOneHoldsForEveryWayIn() = runBlocking<Unit> {
        workStore.update { it.copy(read = false) }
        assertFalse(ops.search(args("{}")).contains("Invoice"))
        assertTrue(refused { ops.read(args("""{"id":"2-i7"}""")) }.contains("switched off for alex@work.example"))
        assertTrue(refused { ops.search(args("""{"account":"alex@work.example"}""")) }.contains("switched off"))
    }

    @Test fun withOneAccountNothingIsNamed() = runBlocking<Unit> {
        boxes = boxes.take(1)
        val out = ops.search(args("{}")); assertFalse(out, out.contains("alex@home.example") || out.contains("account="))
    }

    // ---- codes ----

    @Test fun aCodeIsFoundInAnyMailboxAndSaysWhich() = runBlocking<Unit> {
        work.items = listOf(full(9, "Your code is 482913", 20, "no-reply@bank.example"))
        val j = args(ops.code(args("{}")))
        assertEquals("alex@work.example", j["account"]!!.jsonPrimitive.content); assertEquals("2", cards.single().account)
        secrets.clear("1"); assertEquals("482913", secrets.take(j["ref"]!!.jsonPrimitive.content))
    }

    // ---- writing ----

    private fun sending() { homeStore.update { it.copy(send = true) }; workStore.update { it.copy(send = true) } }
    private val mail = """"to":"dana@friends.example","subject":"Hi","body":"text""""

    @Test fun aSendWithoutAnAccountIsRefusedAndNeverPicksOne() {
        sending()
        assertTrue(refused { ops.send(args("{$mail}")) }.let { it.contains("alex@home.example, alex@work.example") })
        assertTrue("a part of an address is not enough", refused { ops.send(args("""{$mail,"account":"work"}""")) }.contains("No mail account"))
        assertTrue(home.sent.isEmpty() && work.sent.isEmpty())
    }

    @Test fun aSendGoesOutFromTheAccountNamed() {
        sending(); ops.send(args("""{$mail,"account":"Alex@work.example"}"""))
        assertTrue(home.sent.isEmpty()); assertTrue(work.sent.single().second.startsWith("From: alex@work.example"))
    }

    @Test fun aReplyGoesOutFromTheMailboxThatGotTheMail() {
        sending(); ops.send(args("""{$mail,"reply_to_id":"2-i7"}"""))
        assertTrue(work.sent.single().second.let { it.startsWith("From: alex@work.example") && it.contains("In-Reply-To: <7-Invoice@x>") })
        assertTrue(refused { ops.send(args("""{$mail,"reply_to_id":"2-i7","account":"alex@home.example"}""")) }.contains("came to alex@work.example"))
        assertTrue(home.sent.isEmpty())
    }

    @Test fun sendingIsAllowedPerAccount() {
        homeStore.update { it.copy(send = true) }
        assertTrue(refused { ops.send(args("""{$mail,"account":"alex@work.example"}""")) }.contains("Sending is switched off for alex@work.example"))
    }

    @Test fun theCardNamesTheAccountThatIsThenUsed() {
        sending()
        val a = MailGate.pin("email_send", args("""{$mail,"reply_to_id":"2-i7"}""")) { boxes }
        assertTrue(MailGate.summary("email.send", a, true).contains("From: alex@work.example"))
        ops.send(a); assertTrue(work.sent.single().second.startsWith("From: alex@work.example"))
        assertTrue(refused { MailGate.pin("email_send", args("{$mail}")) { boxes } }.contains("several mail accounts"))
        val d = MailGate.pin("email_draft", args("""{$mail,"account":"alex@home.example"}""")) { boxes }
        assertTrue(MailGate.summary("email.draft", d, true).let { it.contains("From: alex@home.example") && it.contains("check it there") })
        val s = args("""{"from":"x"}"""); assertSame(s, MailGate.pin("email_search", s) { error("not looked at") })
    }

    @Test fun withOneAccountTheCardStillNamesIt() {
        boxes = boxes.take(1); sending()
        assertTrue(MailGate.summary("email.send", MailGate.pin("email_send", args("{$mail}")) { boxes }).contains("From: alex@home.example"))
    }

    @Test fun aDraftIsSavedInTheAccountNamed() = runBlocking<Unit> {
        ops.draft(args("""{$mail,"mode":"drafts","account":"alex@work.example"}"""))
        assertEquals(1, work.drafts.size); assertTrue(home.drafts.isEmpty())
    }

    // ---- rules and reminders ----

    @Test fun aRuleIsAddedToEveryWatchedMailboxAndRemovedFromAll() = runBlocking<Unit> {
        val out = ops.watch(args("""{"action":"add","rule":{"label":"Dana","from":"dana"}}"""))
        assertEquals(homeStore.value.rules, workStore.value.rules); assertEquals(1, homeStore.value.rules.size)
        assertTrue(out, out.contains("It watches alex@home.example, alex@work.example.")); assertEquals(3, Regex("TELL ME").findAll(out).count())
        ops.watch(args("""{"action":"remove","rule":{"id":"${homeStore.value.rules.single().id}"}}"""))
        assertTrue(homeStore.value.rules.isEmpty() && workStore.value.rules.isEmpty())
    }

    @Test fun aRuleForOneMailboxStaysThereAndIdsNeverMeet() = runBlocking<Unit> {
        for (a in listOf("alex@home.example", "alex@work.example")) ops.watch(args("""{"action":"add","account":"$a","rule":{"label":"L","from":"dana"}}"""))
        assertEquals(1, homeStore.value.rules.size); assertNotEquals(homeStore.value.rules.single().id, workStore.value.rules.single().id)
        ops.watch(args("""{"action":"remove","rule":{"id":"${homeStore.value.rules.single().id}"}}"""))
        assertEquals(1, workStore.value.rules.size)
    }

    @Test fun aReminderLivesWhereTheMessageIs() = runBlocking<Unit> {
        ops.watch(args("""{"action":"add","rule":{"remind_message_id":"2-i7","person":"dana@friends.example"}}"""))
        assertEquals("<7-Invoice@x>", workStore.value.reminders.single().threadRef); assertTrue(homeStore.value.reminders.isEmpty())
        val byId = """"remind_message_id":"<sent@x>","person":"dana@friends.example""""
        assertTrue(refused { ops.watch(args("""{"action":"add","rule":{$byId}}""")) }.contains("sent from"))
        ops.watch(args("""{"action":"add","account":"alex@home.example","rule":{$byId}}""")); assertEquals(1, homeStore.value.reminders.size)
    }

    @Test fun theCardOfARuleNamesTheMailboxesItIsFor() {
        fun card(a: String) = MailGate.summary("email.watch", args(a), true)
        assertTrue(card("""{"action":"add","rule":{"from":"x"}}""").endsWith("In: all mail accounts"))
        for (a in listOf("""{"action":"add","account":"alex@work.example","rule":{"from":"x"}}""", """{"action":"add","rule":{"from":"x","account":"alex@work.example"}}""")) assertTrue(card(a).endsWith("In: alex@work.example"))
        assertTrue(card("""{"action":"add","rule":{"remind_message_id":"2-i7"}}""").endsWith("In: the one with that message"))
    }

    @Test fun theCardOfARuleSaysWhatItLooksFor() {
        fun card(a: String) = MailGate.summary("email.watch", args(a))
        assertEquals("Tell you about new mail: from dana@work.example about soup or bread and it is about Friday", card("""{"action":"add","rule":{"label":"All is well","from":"dana@work.example","subject_words":["soup","bread"],"text_condition":"it is about Friday"}}"""))
        assertEquals("Remind you when dana@work.example has not replied in 2 days", card("""{"action":"add","rule":{"remind_message_id":"2-i7","person":"dana@work.example","days":2}}"""))
        assertEquals("Remove the mail rule or reminder r12", card("""{"action":"remove","rule":{"id":"r12"}}""")); assertEquals("Show the mail rules and reminders", card("""{"action":"list"}"""))
        assertEquals("a second line cannot look like a part of the card", 1, card("""{"action":"add","rule":{"from":"x\nIn: all"}}""").lines().size)
    }

    // ---- the tool block ----

    @Test fun theToolBlockDoesNotDependOnHowManyAccountsThereAre() {
        fun block(vararg p: MailPrefs) = ToolRegistry.render(MailTools.offered(p.toList()), Tier.Full).toString()
        val one = block(MailPrefs(send = true))
        assertEquals(one, block(MailPrefs(send = true), MailPrefs())); assertEquals(one, block(MailPrefs(read = false), MailPrefs(send = true, watch = false)))
        assertFalse(one.contains("@")); assertTrue(MailTools.offered(emptyList()).isEmpty())
    }

    // ---- the job ----

    @Test fun onlyAPassThatReachedNobodyIsMadeAgain() = runTest {
        val asked = ArrayList<Int>()
        suspend fun pass(vararg r: MailWatch.Reached) = MailWatch.each(r.indices.toList()) { asked += it; r[it] }
        val yes = MailWatch.Reached.Yes; val no = MailWatch.Reached.No; val skip = MailWatch.Reached.Skipped
        assertTrue(pass()); assertTrue(pass(skip, skip)); assertFalse(pass(no, no)); assertFalse(pass(no, skip)); assertFalse(pass(no))
        asked.clear(); assertTrue("one server that is gone does not keep the others busy", pass(yes, no)); assertEquals(listOf(0, 1, 1), asked)
    }

    @Test fun connectionsAreRenewedTogether() {
        val mark = IdleMachine.RENEW_MS.toLong()
        for (t in listOf(0L, 1L, 700_000L, mark - 60_000, mark - 59_999, mark - 1, 5 * mark + 3)) {
            val w = IdleMachine.renewIn(t)
            assertEquals("both end on a mark", 0, (t + w) % mark); assertTrue("$t $w", w in 60_000..(26 * 60_000))
        }
    }
}

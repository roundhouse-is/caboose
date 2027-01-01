package app.caboose.mail

import org.junit.Assert.*
import org.junit.Test

class CodesTest {
    private val now = 1_800_000_000_000L
    private fun mail(subject: String = "", text: String = "", domain: String = "council.example", ageS: Long = 14) = CodeMail(domain, subject, text, now - ageS * 1000)

    private fun found(r: CodeResult) = r as CodeResult.Found

    @Test fun plainCodeInSubject() {
        val f = found(Codes.find(listOf(mail(subject = "Your verification code is 482913")), now))
        assertEquals("482913", f.value); assertEquals(6, f.value.length); assertEquals("code", f.kind); assertEquals(14, f.ageS)
    }

    @Test fun twoCodesAreAmbiguous() {
        assertEquals(CodeResult.Ambiguous, Codes.find(listOf(mail(text = "Use code 482913. Backup code 77215540.")), now))
    }

    @Test fun dateLookalikeIsNotACode() {
        assertEquals(CodeResult.None, Codes.find(listOf(mail(text = "Verification code expires 12/12/2026 at 10:15")), now))
    }

    @Test fun phoneNumberIsNotACode() {
        assertEquals("903411", found(Codes.find(listOf(mail(text = "Call 0800 123 4567. Your code: 903411")), now)).value)
    }

    @Test fun phoneNumberAfterKeywordIsNotACode() {
        assertEquals(CodeResult.None, Codes.find(listOf(mail(text = "For a code call 0800 123 4567 today")), now))
    }

    @Test fun alphanumericCode() {
        val f = found(Codes.find(listOf(mail(text = "Security code: K7M2Q9")), now))
        assertEquals("K7M2Q9", f.value); assertEquals(6, f.value.length)
    }

    @Test fun amountsAndReferencesAreNotCodes() {
        assertEquals(CodeResult.None, Codes.find(listOf(mail(text = "Your code for order #482913 costs $123456 total")), now))
    }

    @Test fun errorCodesAfterLoginAreNotCodes() {
        assertEquals(CodeResult.None, Codes.find(listOf(mail(text = "login failed with error 40012")), now))
        assertEquals(CodeResult.None, Codes.find(listOf(mail(text = "login error code 40012")), now))
        assertEquals("482913", found(Codes.find(listOf(mail(text = "login failed with error 40012. Your code is 482913.")), now)).value)
    }

    @Test fun oldMailIsIgnored() {
        assertEquals(CodeResult.None, Codes.find(listOf(mail(subject = "Your code is 482913", ageS = 12 * 60)), now, withinS = 600))
    }

    @Test fun senderHintPicksTheCouncil() {
        val list = listOf(mail(subject = "Your code is 111111", domain = "bank.example"), mail(subject = "Your code is 222222", domain = "council.example"))
        assertEquals("222222", found(Codes.find(list, now, hint = "council")).value)
    }

    @Test fun newestMessageWins() {
        val list = listOf(mail(subject = "Your code is 111111", ageS = 200), mail(subject = "Your code is 222222", ageS = 20))
        assertEquals("222222", found(Codes.find(list, now)).value)
    }

    @Test fun autoModeOpensAMailLinkToAnotherSite() = kotlinx.coroutines.runBlocking {
        val asked = mutableListOf<String>(); val link = "https://track.mailer.example/x"
        fun ref(url: String = link) = MailSecrets.PREFIX + MailSecrets.shared.put(url, "link", "a")
        suspend fun open(ref: String, auto: Boolean) = MailLinks.resolve(ref, "council.example", auto) { asked += it; true }
        assertEquals(link, open(ref(), auto = false)); assertEquals(listOf("track.mailer.example"), asked)
        assertEquals(link, open(ref(), auto = true)); assertEquals(1, asked.size)
        assertTrue("never without https", runCatching { open(ref("http://track.mailer.example/x"), auto = true) }.isFailure)
    }

    @Test fun magicLinkIsFoundWhenThereIsNoCode() {
        val f = found(Codes.find(listOf(mail(text = "Click here to sign in: https://council.example/login?t=abc123 thanks")), now))
        assertEquals("link", f.kind); assertEquals("https://council.example/login?t=abc123", f.value)
    }

    @Test fun linkHostPolicy() {
        assertEquals(MagicLink.Verdict.Ask, MagicLink.decide("https://track.mailer.example/x", "council.example"))
        assertEquals(MagicLink.Verdict.Refused, MagicLink.decide("http://council.example/login", "council.example"))
        assertEquals(MagicLink.Verdict.Open, MagicLink.decide("https://council.example/login", "council.example"))
        assertEquals(MagicLink.Verdict.Open, MagicLink.decide("https://auth.council.example/login", "council.example"))
        assertEquals(MagicLink.Verdict.Ask, MagicLink.decide("https://evilcouncil.example/login", "council.example"))
        assertEquals(MagicLink.Verdict.Ask, MagicLink.decide("https://council.example/login", ""))
    }

    @Test fun handleWorksOnce() {
        val s = MailSecrets { 0L }
        val ref = s.put("482913", "code")
        assertEquals("482913", s.take(ref))
        assertThrows(MailSecretException::class.java) { s.take(ref) }
    }

    @Test fun handleExpires() {
        var t = 0L
        val s = MailSecrets { t }
        val ref = s.put("482913", "code")
        t = 601_000
        assertThrows(MailSecretException::class.java) { s.take(ref) }
    }

    @Test fun handleLivesTenMinutes() {
        var t = 0L
        val s = MailSecrets { t }
        val ref = s.put("482913", "code")
        t = 599_000
        assertEquals("482913", s.take(ref))
    }

    @Test fun clearEndsHandles() {
        val s = MailSecrets { 0L }
        val ref = s.put("1", "code"); s.clear(MailKeys.FIRST)
        assertThrows(MailSecretException::class.java) { s.take(ref) }
    }
}

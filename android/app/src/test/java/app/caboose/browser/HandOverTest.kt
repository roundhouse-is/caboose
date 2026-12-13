package app.caboose.browser

import org.junit.Assert.*
import org.junit.Test

class HandOverTest {
    private fun page(els: String = "", frames: String = "", more: String = "") =
        Snapshots.parse("""{"title":"t","url":"https://example.org/","text":"x","els":[$els],"frames":[$frames]$more}""")!!
    private fun input(type: String = "text", name: String = "", ac: String = "", label: String = "", text: String = "", max: Int = -1, i: Int = 0) =
        """{"i":$i,"tag":"input","type":"$type","name":"$name","ac":"$ac","label":"$label","text":"$text","max":$max}"""
    private fun frame(src: String = "", title: String = "", name: String = "") = """{"t":"$title","n":"$name","s":"$src"}"""

    @Test fun aPasswordFieldIsASignIn() = assertEquals(YourTurn.SignIn, page(input("text", "user") + "," + input("password", "pw", i = 1)).turn)

    @Test fun codeFieldsAreFoundByAttributeNameLabelOrShape() {
        assertEquals(YourTurn.Code, page(input(ac = "one-time-code")).turn)
        assertEquals(YourTurn.Code, page(input("tel", "otp_code")).turn)
        assertEquals(YourTurn.Code, page(input(name = "x1", label = "6-digit code")).turn)
        val boxes = page((0..5).joinToString(",") { input("tel", "d$it", max = 1, i = it) })
        assertEquals(YourTurn.Code, boxes.turn); assertTrue(boxes.els.all { it.secret })
    }

    @Test fun cardFieldsAreFoundInThePageAndInThePaymentServicesFrame() {
        assertEquals(YourTurn.Payment, page(input("tel", "n", ac = "billing cc-number")).turn)
        assertEquals(YourTurn.Payment, page(input("text", "cardNumber")).turn)
        assertEquals(YourTurn.Payment, page(frames = frame(title = "Secure payment input frame")).turn)
        assertEquals(YourTurn.Payment, page(frames = frame(name = "braintree-hosted-field-number")).turn)
    }

    @Test fun ordinaryFormsAndFramesDoNotStopTheAgent() {
        assertNull(page(input("search", "q") + "," + input("email", "email_verification", i = 1)).turn)
        assertNull(page(input(name = "footprint", label = "Footprint")).turn)
        assertNull(page(input(name = "expiry", label = "Passport expiry date")).turn)
        assertNull(page(input(name = "pin", ac = "postal-code", label = "Pin code")).turn)
        assertNull(page(input("radio", "method", label = "Credit card")).turn)
        assertNull(page(frames = frame("https://www.youtube.com/embed/x", "How captchas work")).turn)
    }

    @Test fun aVisibleCaptchaIsTheUsersUntilItIsSolved() {
        listOf("https://www.google.com/recaptcha/api2/anchor?k=1&size=normal", "https://newassets.hcaptcha.com/captcha/v1/a/static/hcaptcha.html#frame=checkbox&size=normal",
            "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/h/b/turnstile/if/x", "https://geo.captcha-delivery.com/captcha/?x=1").forEach {
            assertEquals(it, YourTurn.Captcha, page(frames = frame(it)).turn)
            assertNull(it, page(frames = frame(it), more = ""","solved":true""").turn)
        }
        assertEquals(YourTurn.Captcha, page(more = ""","gate":true""").turn)
        assertEquals(YourTurn.Captcha, page(input(name = "captcha_answer")).turn)
    }

    @Test fun theBadgeOfAnInvisibleCheckIsNotACaptchaButItsPuzzleIs() {
        assertNull(page(frames = frame("https://www.google.com/recaptcha/api2/anchor?k=1&size=invisible")).turn)
        assertEquals(YourTurn.Captcha, page(frames = frame("https://www.google.com/recaptcha/api2/bframe?k=1")).turn)
        assertNull(page(frames = frame("https://example.org/recaptcha/api2/anchor")).turn)
    }

    @Test fun aFormComesBeforeItsCaptcha() =
        assertEquals(YourTurn.SignIn, page(input("password", "pw"), frame("https://www.google.com/recaptcha/api2/anchor?size=normal")).turn)

    @Test fun nothingTypedIntoASecretFieldReachesTheAgent() {
        val s = page(input(ac = "cc-number", text = "4242424242424242") + "," + input(ac = "one-time-code", text = "123456", i = 1))
        val shown = PageText.wrap(s.url, s.title, s.text, s.els)
        assertFalse("4242" in shown); assertFalse("123456" in shown)
        assertTrue(s.els.none { BrowserPolicy.mayType(it) })
    }

    // ---- when to ask ----

    @Test fun aMomentTheUserHandedBackFromIsNotAskedAgain() {
        val h = HandOver()
        assertEquals(Meet.Stop, h.meet(YourTurn.SignIn, "a.org", false))
        h.done(YourTurn.SignIn, "a.org")
        assertEquals(Meet.Go, h.meet(YourTurn.SignIn, "a.org", false))
        assertEquals("another site", Meet.Stop, h.meet(YourTurn.SignIn, "b.org", false))
        assertEquals("the next step", Meet.Stop, h.meet(YourTurn.Code, "a.org", false))
    }
    @Test fun aPageWithNothingToDoForgetsTheLastMoment() {
        val h = HandOver(); h.done(YourTurn.SignIn, "a.org")
        assertEquals(Meet.Go, h.meet(null, "a.org", false))
        assertEquals(Meet.Stop, h.meet(YourTurn.SignIn, "a.org", false))
    }
    @Test fun aCodeThatMayBeInTheMailGetsOneTryBeforeTheUserIsAsked() {
        val h = HandOver()
        assertEquals(Meet.Mail, h.meet(YourTurn.Code, "a.org", true))
        assertEquals(Meet.Stop, h.meet(YourTurn.Code, "a.org", true))
        assertEquals("only codes", Meet.Stop, HandOver().meet(YourTurn.SignIn, "a.org", true))
    }

    @Test fun theWordsNameThePlaceAndTheButton() {
        assertEquals("This page wants to check you are a person. Solve it, then tap Continue.", YourTurn.Captcha.copy("page", "tap Continue"))
        assertEquals("This screen wants to check you are a person. Solve it, then hand back.", YourTurn.Captcha.copy("screen", "hand back"))
    }
}

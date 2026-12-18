package app.caboose.automation

import app.caboose.agent.Tier
import app.caboose.agent.ToolRegistry
import app.caboose.net.RhException
import org.junit.Assert.*
import org.junit.Test

class ScreenIntentsTest {
    private val own = "is.roundhouse.caboose"
    private val installed = listOf(
        "com.example.maps" to "Maps",
        "com.example.browser" to "Web",
        "com.example.notes" to "Notes",
        "com.android.settings" to "Settings",
    )

    @Test fun parsesAllTenRoutesAndImplicitUris() {
        assertEquals(DirectKind.Link, ScreenIntents.parse(ScreenCall("open", route = "link", target = "shop://deal/42"))!!.kind)
        assertEquals(DirectKind.Maps, ScreenIntents.parse(ScreenCall("open", route = "maps", target = "12 Harbour Road"))!!.kind)
        assertEquals(DirectKind.Url, ScreenIntents.parse(ScreenCall("open", route = "url", target = "example.org/menu"))!!.kind)
        assertEquals(DirectKind.Dial, ScreenIntents.parse(ScreenCall("open", route = "dial", target = "tel:+49305550199"))!!.kind)
        assertEquals(DirectKind.Mail, ScreenIntents.parse(ScreenCall("open", route = "mail", target = "sam@example.com", subject = "Hello"))!!.kind)
        assertEquals(DirectKind.Message, ScreenIntents.parse(ScreenCall("open", route = "message", target = "smsto:+49305550199", text = "On my way"))!!.kind)
        assertEquals("07:30", ScreenIntents.parse(ScreenCall("open", route = "alarm", time = "7:30"))!!.time)
        assertEquals("300s", ScreenIntents.parse(ScreenCall("open", route = "timer", time = "5m"))!!.time)
        assertEquals(DirectKind.Calendar, ScreenIntents.parse(ScreenCall("open", route = "calendar", target = "Harbour meeting", time = "2026-12-19T14:00"))!!.kind)
        assertEquals("Meet at pier 3", ScreenIntents.parse(ScreenCall("open", route = "share", text = "Meet at pier 3"))!!.text)

        // Implicit scheme inference when route is omitted.
        assertEquals(DirectKind.Url, ScreenIntents.parse(ScreenCall("open", target = "https://example.org"))!!.kind)
        assertEquals(DirectKind.Maps, ScreenIntents.parse(ScreenCall("open", target = "geo:47.3769,8.5417"))!!.kind)
        assertEquals(DirectKind.Dial, ScreenIntents.parse(ScreenCall("open", target = "tel:+49305550199"))!!.kind)
        assertEquals(DirectKind.Mail, ScreenIntents.parse(ScreenCall("open", target = "mailto:sam@example.com"))!!.kind)
        assertEquals(DirectKind.Message, ScreenIntents.parse(ScreenCall("open", target = "smsto:+49305550199"))!!.kind)
        assertEquals(DirectKind.Link, ScreenIntents.parse(ScreenCall("open", target = "myapp://tab/2"))!!.kind)
        assertNull(ScreenIntents.parse(ScreenCall("open", app = "Maps")))
    }

    @Test fun rejectsDangerousSchemes() {
        listOf(
            "file:///etc/passwd",
            "content://com.example/secret",
            "intent:#Intent;scheme=http;end",
            "javascript:alert(1)",
            "data:text/html,hi",
            "android-app://com.android.settings",
        ).forEach { uri ->
            assertThrows(uri, RhException::class.java) { ScreenIntents.parse(ScreenCall("open", route = "link", target = uri)) }
            assertThrows(uri, RhException::class.java) { ScreenIntents.parse(ScreenCall("open", target = uri)) }
        }
    }

    @Test fun linkUpgradesCommunicationSchemesToKeepApprovalGates() {
        val mail = ScreenIntents.parse(ScreenCall("open", route = "link", target = "mailto:sam@example.com"))!!
        assertEquals(DirectKind.Mail, mail.kind); assertTrue(mail.kind.asks)
        val msg = ScreenIntents.parse(ScreenCall("open", route = "link", target = "smsto:+49305550199"))!!
        assertEquals(DirectKind.Message, msg.kind); assertTrue(msg.kind.asks)
        val dial = ScreenIntents.parse(ScreenCall("open", route = "link", target = "tel:+49305550199"))!!
        assertEquals(DirectKind.Dial, dial.kind); assertTrue(dial.kind.asks)
        assertFalse(ScreenIntents.parse(ScreenCall("open", route = "maps", target = "12 Harbour Road"))!!.kind.asks)
        assertFalse(ScreenIntents.parse(ScreenCall("open", route = "url", target = "https://example.org"))!!.kind.asks)
        assertFalse(ScreenIntents.parse(ScreenCall("open", route = "link", target = "shop://item/1"))!!.kind.asks)
    }

    @Test fun pickUsesOnlyPackageManagerResultsAndRespectsPolicy() {
        val handlers = listOf(
            ResolvedHandler(own, "Caboose"),
            ResolvedHandler("com.android.settings", "Settings"),
            ResolvedHandler("com.example.bank", "Example Bank"),
            ResolvedHandler("com.example.off", "Off Maps"),
            ResolvedHandler("com.example.alt", "Alt Maps"),
            ResolvedHandler("com.example.maps", "Maps", isDefault = true),
        )
        val book = ScreenData(apps = listOf(AppRule("com.example.off", "Off Maps", AppMode.Off)))

        // Picks the PackageManager default after filtering Caboose, blocked apps, and Off apps.
        assertEquals("com.example.maps", ScreenIntents.pick(handlers, "", installed, book, own)!!.pkg)
        // Honors preferredApp when it handles the intent.
        assertEquals("com.example.alt", ScreenIntents.pick(handlers, "Alt Maps", installed, book, own)!!.pkg)
        // Returns null to trigger fallback when preferredApp names an installed app that cannot handle the intent.
        assertNull(ScreenIntents.pick(handlers, "Notes", installed, book, own))
        // Falls back to default handler when preferredApp is a generic name not matching a different installed app.
        assertEquals("com.example.maps", ScreenIntents.pick(handlers, "Navigation", installed, book, own)!!.pkg)
        // Returns null when every resolved handler is blocked or Off.
        val blockedOnly = listOf(ResolvedHandler("com.example.bank", "Example Bank"), ResolvedHandler("com.example.off", "Off Maps"))
        assertNull(ScreenIntents.pick(blockedOnly, "", installed, book, own))
    }

    @Test fun summaryAndApprovalCardShowExactFields() {
        val mapsReq = ScreenIntents.parse(ScreenCall("open", route = "maps", target = "geo:0,0?q=12+Harbour+Road"))!!
        assertEquals("Opened Maps at 12 Harbour Road", ScreenIntents.summary(mapsReq, "Maps"))

        val mailReq = ScreenIntents.parse(ScreenCall("open", route = "mail", target = "sam@example.com", subject = "Arrival", text = "At 6"))!!
        val card = ScreenIntents.card(mailReq, ResolvedHandler("com.example.mail", "Mail"))
        assertEquals("COMPOSE MAIL - NEEDS YOUR OK", card.title)
        assertEquals("Mail", card.app)
        assertTrue(card.lines.contains("To: sam@example.com"))
        assertTrue(card.lines.contains("Subject: Arrival"))
        assertTrue(card.lines.contains("Body: At 6"))
        assertEquals(listOf("no", "always", "once"), card.choices.map { it.id })
    }

    @Test fun screenToolDefinitionIsByteStableAndCarriesNoInstalledApps() {
        val first = ToolRegistry.render(listOf(ScreenTool.def), Tier.Full).toString()
        val second = ToolRegistry.render(listOf(ScreenTool.def), Tier.Full).toString()
        assertEquals(first, second)
        assertTrue(first.contains("\"route\""))
        assertTrue(first.contains("\"target\""))
        assertFalse(first.contains("com.google.android.apps.maps"))
    }
}

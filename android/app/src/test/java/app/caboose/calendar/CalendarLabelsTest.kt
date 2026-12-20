package app.caboose.calendar

import app.caboose.agent.Builtins
import app.caboose.agent.ToolGroups
import app.caboose.mail.MailName
import app.caboose.ui.showsCalendars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarLabelsTest {
    @Test fun remoteUsesMailboxLabelNeverEmail() {
        val oneFastmail = listOf(MailName.Box("alex@example.com", "Fastmail"))
        assertEquals("Fastmail", CalendarLabels.remote(oneFastmail[0], oneFastmail))

        val twoFastmail = listOf(
            MailName.Box("alex@example.com", "Fastmail"),
            MailName.Box("sam@example.com", "Fastmail"),
        )
        assertEquals("Fastmail, alex", CalendarLabels.remote(twoFastmail[0], twoFastmail))
        assertEquals("Fastmail, sam", CalendarLabels.remote(twoFastmail[1], twoFastmail))

        val other = listOf(MailName.Box("casey@mailbox.example", "Other"))
        assertEquals("mailbox.example", CalendarLabels.remote(other[0], other))

        val blank = listOf(MailName.Box("", "Other"))
        assertEquals("Mail account", CalendarLabels.remote(blank[0], blank))

        val malformed = listOf(MailName.Box("alex@", "Other"))
        assertEquals("Mail account", CalendarLabels.remote(malformed[0], malformed))
    }

    @Test fun phoneUsesMailboxLabelOrProviderNeverEmail() {
        val mail = listOf(
            MailName.Box("alex@example.com", "Fastmail"),
            MailName.Box("sam@example.com", "Fastmail"),
        )
        val matched = PhoneCalendar(1, "Work", "alex@example.com", "LOCAL")
        assertEquals("Fastmail, alex", CalendarLabels.phone(matched, listOf(matched), mail))

        val googleOne = PhoneCalendar(2, "Work", "jordan@gmail.com", "com.google")
        val googleSameAccount = PhoneCalendar(3, "Personal", "jordan@gmail.com", "com.google")
        assertEquals("Google account", CalendarLabels.phone(googleOne, listOf(googleOne, googleSameAccount), emptyList()))

        val googleTwo = PhoneCalendar(4, "Work", "taylor@company.example", "com.google")
        val googlePair = listOf(googleOne, googleTwo)
        assertEquals("Google account, jordan", CalendarLabels.phone(googleOne, googlePair, emptyList()))
        assertEquals("Google account, taylor", CalendarLabels.phone(googleTwo, googlePair, emptyList()))

        val microsoft = PhoneCalendar(5, "Work", "morgan@outlook.com", "com.microsoft")
        assertEquals("Microsoft account", CalendarLabels.phone(microsoft, listOf(microsoft), emptyList()))

        val exchange = PhoneCalendar(6, "Work", "pat@corp.example", "com.google.android.gm.exchange")
        assertEquals("Exchange account", CalendarLabels.phone(exchange, listOf(exchange), emptyList()))

        val unknown = PhoneCalendar(7, "Home", "casey@mailbox.example", "")
        assertEquals("mailbox.example", CalendarLabels.phone(unknown, listOf(unknown), emptyList()))

        val plain = PhoneCalendar(8, "Home", "iCloud", "")
        assertEquals("iCloud", CalendarLabels.phone(plain, listOf(plain), emptyList()))

        val sameAsName = PhoneCalendar(9, "Local", "Local", "")
        assertEquals("", CalendarLabels.phone(sameAsName, listOf(sameAsName), emptyList()))

        val malformed = PhoneCalendar(10, "Work", "alex@", "")
        assertEquals("Mail account", CalendarLabels.phone(malformed, listOf(malformed), emptyList()))
    }

    @Test fun onlyCalendarReadGroupShowsCalendars() {
        val groups = ToolGroups.of(ToolGroups.builtin, Builtins.all)
        val shown = groups.filter { showsCalendars(it.second) }.map { it.first }
        assertEquals(listOf("Look at this phone"), shown)
        val about = groups.first { it.first == "About Caboose" }.second
        assertFalse(showsCalendars(about))
        val look = groups.first { it.first == "Look at this phone" }.second
        assertTrue(showsCalendars(look))
    }
}

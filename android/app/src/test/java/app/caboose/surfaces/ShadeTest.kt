package app.caboose.surfaces

import app.caboose.surfaces.Shade.Lead
import app.caboose.surfaces.Shade.Spot
import org.junit.Assert.*
import org.junit.Test

class ShadeTest {
    @Test fun noticesAboutOneThingLeadToIt() {
        assertEquals(Lead.One("1/a"), Shade.lead(listOf(Spot("1/a", "1"))))
        assertEquals("the mail and its reminder", Lead.One("1/a"), Shade.lead(listOf(Spot("1/a", "1"), Spot("1/a", "1"))))
    }

    @Test fun noticesAboutSeveralLeadToWhereTheyAreListed() {
        assertEquals("the page of their mailbox", Lead.Listed("1"), Shade.lead(listOf(Spot("1/a", "1"), Spot("1/b", "1"))))
        assertEquals("the list of mailboxes", Lead.Listed(""), Shade.lead(listOf(Spot("1/a", "1"), Spot("2/b", "2"))))
        assertEquals(Lead.Listed(""), Shade.lead(listOf(Spot("chat-1"), Spot("chat-2"))))
    }

    @Test fun theRowGoesWithTheLastOfThem() {
        assertEquals(1_800_000, Shade.stays(listOf(5_000, 1_800_000))); assertEquals("one stays", 0, Shade.stays(listOf(5_000, 0)))
    }
}

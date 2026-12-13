package app.caboose.documents

import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class WebPictureTest {
    private fun said(work: suspend () -> Unit) = try { runBlocking { work() }; null } catch (e: RhException) { e.message }

    @Test fun aServerAtHomeCanBeAskedAndGetsNoCookie() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/b.png").setHeader("Set-Cookie", "who=me"))
        s.enqueue(MockResponse().setBody("picture"))
        s.start()
        assertEquals("picture", String(runBlocking { WebPicture.fetch(s.url("/a.png")) }))
        assertEquals("/a.png", s.takeRequest().path); s.takeRequest().let { assertEquals("/b.png", it.path); assertNull(it.getHeader("Cookie")) }
    }
    @Test fun whatWentWrongIsSaid() {
        val s = MockWebServer(); s.start(); val u = s.url("/a.png")
        s.enqueue(MockResponse().setResponseCode(404)); s.enqueue(MockResponse().setBody("x".repeat(20_000)))
        assertEquals("There is no picture at this address.", said { WebPicture.fetch(u) })
        assertEquals("This picture is too large.", said { WebPicture.fetch(u, 9_000) })
        s.shutdown()
        assertEquals("This address cannot be reached.", said { WebPicture.fetch(u) })
    }
    @Test fun aLoadedPictureTakesThePlaceOfItsAddress() {
        val u = "https://e.org/a.png?x=1"
        assertEquals("![A](picture:n.jpg)\n[link]($u)\n![B](picture:n.jpg \"t\")\n![C](${u}2)", WebPicture.put("![A]($u)\n[link]($u)\n![B]($u \"t\")\n![C](${u}2)", u, "n.jpg"))
    }
}

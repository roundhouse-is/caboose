package app.caboose.notforme

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The list on the phone: a place is listed once, newest, and Suggest again takes out every row that is it. */
class NotSuggestedTest {
    private class Fake : NotSuggestedDao {
        val rows = MutableStateFlow<List<NotSuggested>>(emptyList())
        private var next = 1L
        override fun all(): Flow<List<NotSuggested>> = rows
        override suspend fun once() = rows.value.sortedWith(compareByDescending<NotSuggested> { it.at }.thenByDescending { it.id })
        override suspend fun insert(row: NotSuggested): Long { val id = if (row.id == 0L) next++ else row.id; rows.value = rows.value + row.copy(id = id); return id }
        override suspend fun delete(id: Long) { rows.value = rows.value.filter { it.id != id } }
        override suspend fun clear() { rows.value = emptyList() }
        override suspend fun insertAll(rows: List<NotSuggested>) { rows.forEach { insert(it) } }
    }

    @Test fun aPlaceIsListedOnceAndComesBack() = runBlocking {
        val d = Fake()
        d.put(NotSuggested(name = "Dr Otto Brenner", address = "Kirchgasse 17, Oberwiesen", at = 100))
        val (_, gone) = d.put(NotSuggested(name = "dr. otto brenner", address = "Kirchgasse 17", reason = "Too far", at = 200))
        assertEquals(1, gone.size)
        assertEquals(listOf("Too far"), d.once().map { it.reason })
        d.put(NotSuggested(name = "Cafe Lumen", host = "cafe-lumen.example", at = 300))
        assertEquals(listOf("Cafe Lumen", "dr. otto brenner"), d.once().map { it.name })
        val out = d.takeOut(NotForMe.Place("Otto Brenner", "Kirchgasse 17"))
        assertEquals(1, out.size)
        assertEquals(listOf("Cafe Lumen"), d.once().map { it.name })
        out.forEach { d.insert(it) }
        assertEquals(2, d.once().size)
        d.replace(listOf(NotSuggested(id = 9, name = "Marktplatz Practice", at = 1)))
        assertEquals(listOf("Marktplatz Practice"), d.once().map { it.name })
    }
}

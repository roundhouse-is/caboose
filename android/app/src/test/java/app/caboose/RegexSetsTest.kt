package app.caboose

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Both phones compile patterns with ICU, which reads a set that begins with a colon, up to a later `:]`, as a named class such as `[:alpha:]`
 * and refuses the pattern. The JVM of the unit tests takes it, so a test of the pattern alone cannot show it. In 0.12.0 such a pattern in
 * `PlanCheck` failed when the class was first used, and every booking that was read took the app down.
 */
class RegexSetsTest {
    private val colonSet = Regex("""(?<!\\)\[:(?!\]).*:\]""")

    @Test fun noSetBeginsWithAColonBeforeAClosingColon() {
        val roots = listOf(File("src/main/java"), File("../../ios/Caboose")).filter { it.isDirectory }
        val found = roots.flatMap { r -> r.walk().filter { it.extension == "kt" || it.extension == "swift" }.flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (colonSet.containsMatchIn(l)) "${f.path}:${i + 1}" else null } } }
        assertEquals(emptyList<String>(), found)
    }
}

package pro.cslauncher.app.ui

import androidx.compose.ui.graphics.vector.addPathNodes
import org.junit.Assert.assertTrue
import org.junit.Test
import pro.cslauncher.app.ui.theme.SimpleIconDataAccess
import pro.cslauncher.app.ui.theme.iconNames
import java.io.File

class SimpleIconDataTest {
    @Test fun everyIconPathParses() {
        for (n in iconNames) assertTrue("$n has no path nodes", addPathNodes(SimpleIconDataAccess.path(n)).size > 3)
    }

    /** Every quoted icon name passed to an icon parameter in the UI sources must exist (no silent "info" fallback). */
    @Test fun everyIconTheUiReferencesExists() {
        val src = listOf(File("src/main/kotlin"), File("app/src/main/kotlin")).first { it.exists() }
        val call = Regex("""(?:AppIcon|ArtIcon|IconChip|GlassIconButton|GlassTile|HeaderAction|EmptyState|QuickTile)\(\s*"([a-z_]+)"|icon\s*=\s*"([a-z_]+)"""")
        val used = src.walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> call.findAll(f.readText()).map { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } } }.toSet()
        assertTrue("found too few icon references (${used.size}); regex broken?", used.size > 20)
        val missing = used - iconNames
        assertTrue("missing icons: $missing", missing.isEmpty())
    }
}

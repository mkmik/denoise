package pub.mkm.denoise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A feature or a fix. [id] is its commit. */
data class Change(val id: String, val fix: Boolean, val title: String, val about: String) {
    companion object {
        private val SUBJECT = Regex("""(feat|fix)(?:\(.*?\))?!?: (.+)""")
        private val TRAILER = Regex("""(?m)^[\w-]+-by: .*$""", RegexOption.IGNORE_CASE)

        /** A line break that is only there to keep the lines of a commit message short. */
        private val WRAP = Regex("""(?<!\n)\n(?![\n\s*-])""")

        /** Reads the log that the build wrote: of each commit its hash, a line break, its message and U+001E. Leaves out what users don't notice. */
        fun read(log: String): List<Change> = log.split('\u001e').mapNotNull { commit ->
            val (id, subject, body) = (commit.trim() + "\n\n").split('\n', limit = 3)
            val (kind, title) = SUBJECT.matchEntire(subject)?.destructured ?: return@mapNotNull null
            Change(id, kind == "fix", title.replaceFirstChar(Char::uppercase), body.replace(TRAILER, "").trim().replace(WRAP, " "))
        }
    }
}

/** What is new in denoise since the user last opened this. */
@Composable
fun NewsScreen(changes: List<Change>, back: () -> Unit) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        Title("What's New", back)
        val (fixes, features) = changes.partition { it.fix }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            if (changes.isEmpty()) item { Text("Nothing new since you last looked here.", Modifier.padding(16.dp)) }
            for ((name, some) in listOf("Features" to features, "Fixes" to fixes)) if (some.isNotEmpty()) {
                item { Header(name) }
                items(some, { it.id }) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
                        Text(it.title, style = MaterialTheme.typography.bodyLarge)
                        if (it.about.isNotEmpty()) Text(it.about, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

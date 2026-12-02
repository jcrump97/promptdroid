package io.github.jcrump97.promptdroid.data

import io.github.jcrump97.promptdroid.engine.Folder
import io.github.jcrump97.promptdroid.engine.Library
import io.github.jcrump97.promptdroid.engine.SelectionMode
import io.github.jcrump97.promptdroid.engine.Snippet

/** First-run examples, one for each kind of feature. Delete or edit them freely. */
object Seed {
    fun library(): Library {
        val folder = Folder("examples", "Examples")
        fun s(kw: String, name: String, vararg t: String, mode: SelectionMode = SelectionMode.FIRST) =
            Snippet(id = "seed$kw", keyword = kw, name = name, folderId = folder.id, templates = t.toList(), mode = mode)
        return Library(
            folders = listOf(folder),
            snippets = listOf(
                s(",thx", "Thanks", "Thanks so much!"),
                s(",today", "Today's date", "{date:EEEE, MMMM d}"),
                s(",mtg", "Meeting time", "Does {date:next-tue:EEEE, MMM d} at {input:Time=10:00 AM} work for you?"),
                s(",hi", "Greeting", "Hi {cursor},\n\n", "Hello {cursor},\n\n", mode = SelectionMode.PICK),
                s(",tip", "Tip calculator", "Tip: \${math:{input:Bill=50}*{choice:Percent=0.18;0.20;0.15}:2}"),
            ),
        )
    }
}

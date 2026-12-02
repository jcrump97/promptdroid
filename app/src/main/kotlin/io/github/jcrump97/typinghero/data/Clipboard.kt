package io.github.jcrump97.typinghero.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import io.github.jcrump97.typinghero.engine.RenderEnv
import io.github.jcrump97.typinghero.engine.Renderer
import io.github.jcrump97.typinghero.engine.Snippet

/** Copies a snippet's first version, with defaults for anything it would ask. */
object Clipboard {
    fun copySnippet(context: Context, snippet: Snippet) {
        val lib = LibraryRepository.library.value
        val text = Renderer.renderSnippet(snippet, 0, RenderEnv(lookup = { lib.findByKeyword(it) })).text
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Typing Hero", text))
    }
}

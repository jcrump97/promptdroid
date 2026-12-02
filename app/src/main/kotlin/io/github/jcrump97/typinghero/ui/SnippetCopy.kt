package io.github.jcrump97.typinghero.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.github.jcrump97.typinghero.data.LibraryRepository
import io.github.jcrump97.typinghero.engine.CaseStyle
import io.github.jcrump97.typinghero.engine.LibraryOps
import io.github.jcrump97.typinghero.engine.RenderEnv
import io.github.jcrump97.typinghero.engine.Renderer
import io.github.jcrump97.typinghero.engine.Snippet
import io.github.jcrump97.typinghero.engine.TemplateChoice
import io.github.jcrump97.typinghero.engine.TemplateSelector
import io.github.jcrump97.typinghero.service.PendingExpansion
import io.github.jcrump97.typinghero.service.PendingExpansions

/** Copies snippets when Quick Access has no field to insert into. */
object SnippetCopy {
    /**
     * Copies [snippet] the way typing its keyword would expand it: its version mode, and the dialog for
     * a version pick, fill-ins, a contact or the clipboard. A snippet that needs none of these is copied
     * at once.
     */
    fun copy(context: Context, snippet: Snippet) {
        val lib = LibraryRepository.library.value
        val choice = TemplateSelector.select(snippet)
        if (choice is TemplateChoice.Chosen) {
            val req = Renderer.requirements(snippet, choice.index) { lib.findByKeyword(it) }
            if (req.isSilent && !req.needsClipboard) {
                val text = Renderer.renderSnippet(snippet, choice.index, RenderEnv(lookup = { lib.findByKeyword(it) })).text
                copyText(context, text)
                LibraryRepository.update { LibraryOps.recordUse(it, snippet.id, choice.updated) }
                Toast.makeText(context, "Copied ${snippet.keyword}", Toast.LENGTH_SHORT).show()
                return
            }
        }
        val chosen = choice as? TemplateChoice.Chosen
        val id = PendingExpansions.put { id ->
            PendingExpansion(id, target = null, snippet.id, chosen?.index, CaseStyle.AS_IS, chosen?.updated)
        }
        context.startActivity(
            Intent(context, ExpandActivity::class.java)
                .putExtra(ExpandActivity.EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        )
    }

    fun copyText(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Typing Hero", text))
    }
}

package io.github.jcrump97.promptdroid.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.github.jcrump97.promptdroid.data.LibraryRepository
import io.github.jcrump97.promptdroid.engine.CaseStyle
import io.github.jcrump97.promptdroid.engine.ExpansionPlan
import io.github.jcrump97.promptdroid.engine.LibraryOps
import io.github.jcrump97.promptdroid.engine.RenderEnv
import io.github.jcrump97.promptdroid.engine.Renderer
import io.github.jcrump97.promptdroid.engine.Snippet
import io.github.jcrump97.promptdroid.service.PendingExpansion
import io.github.jcrump97.promptdroid.service.PendingExpansions

/** Copies snippets when Quick Access has no field to insert into. */
object SnippetCopy {
    /**
     * Copies [snippet] the way typing its keyword would expand it: its version mode, and the dialog for
     * a version pick, fill-ins, a contact or the clipboard. A snippet that needs none of these is copied
     * at once.
     */
    fun copy(context: Context, snippet: Snippet) {
        val lib = LibraryRepository.library.value
        val plan = ExpansionPlan.of(snippet) { lib.findByKeyword(it) }
        if (plan is ExpansionPlan.Now) {
            val text = Renderer.renderSnippet(snippet, plan.index, RenderEnv(lookup = { lib.findByKeyword(it) })).text
            copyText(context, text)
            LibraryRepository.update { LibraryOps.recordUse(it, snippet.id, plan.updated) }
            Toast.makeText(context, "Copied ${snippet.keyword}", Toast.LENGTH_SHORT).show()
            return
        }
        val ask = plan as ExpansionPlan.Ask
        val id = PendingExpansions.put { id ->
            PendingExpansion(id, target = null, snippet.id, ask.index, CaseStyle.AS_IS, ask.updated)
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

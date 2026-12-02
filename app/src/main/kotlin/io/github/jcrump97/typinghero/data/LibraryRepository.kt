package io.github.jcrump97.typinghero.data

import android.content.Context
import android.util.Log
import io.github.jcrump97.typinghero.engine.BackupCodec
import io.github.jcrump97.typinghero.engine.KeywordIndex
import io.github.jcrump97.typinghero.engine.LatestSaver
import io.github.jcrump97.typinghero.engine.Library
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.Executors

/**
 * The one copy of the snippet library, shared by the app screens and the accessibility service
 * (both run in the same process). Every change is written to `library.json` in app-private storage.
 */
object LibraryRepository {
    private const val TAG = "LibraryRepository"
    private const val FILE = "library.json"

    private lateinit var file: File

    // Reads the library when it writes, so a save requested on one thread can't overwrite a newer
    // library changed on another.
    private val saver = LatestSaver(
        current = { _library.value },
        write = ::writeNow,
        executor = Executors.newSingleThreadExecutor(),
    )

    private val _library = MutableStateFlow(Library())
    val library: StateFlow<Library> = _library.asStateFlow()

    @Volatile private var indexed: Pair<Library, KeywordIndex>? = null

    @Synchronized
    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, FILE)
        _library.value = load() ?: Seed.library().also { writeNow(it) }
    }

    /** The keyword index for the current library, rebuilt only when the library changes. */
    fun index(): KeywordIndex {
        val lib = _library.value
        indexed?.let { (l, idx) -> if (l === lib) return idx }
        return KeywordIndex(lib.snippets).also { indexed = lib to it }
    }

    /** Applies [change] atomically and saves the result. */
    fun update(change: (Library) -> Library) {
        _library.update(change)
        saver.request()
    }

    /** Replaces the whole library (restore). */
    fun replace(library: Library) = update { library }

    private fun load(): Library? {
        if (!file.exists()) return null
        return try {
            BackupCodec.decode(file.readText())
        } catch (e: Exception) {
            // Keep the unreadable file for recovery and start fresh rather than crash.
            // Log only the error type: parser messages quote the file, which holds the user's snippets.
            Log.e(TAG, "Library file unreadable (${e.javaClass.simpleName}); moved aside")
            file.renameTo(File(file.parentFile, "$FILE.corrupt-${System.currentTimeMillis()}"))
            null
        }
    }

    private fun writeNow(lib: Library) {
        try {
            val tmp = File(file.parentFile, "$FILE.tmp")
            tmp.writeText(BackupCodec.encode(lib))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not save library (${e.javaClass.simpleName})")
        }
    }
}

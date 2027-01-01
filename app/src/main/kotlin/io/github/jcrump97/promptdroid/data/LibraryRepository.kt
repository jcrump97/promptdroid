package io.github.jcrump97.promptdroid.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import io.github.jcrump97.promptdroid.engine.BackupCodec
import io.github.jcrump97.promptdroid.engine.KeywordIndex
import io.github.jcrump97.promptdroid.engine.LatestSaver
import io.github.jcrump97.promptdroid.engine.Library
import io.github.jcrump97.promptdroid.engine.Seed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * The one copy of the snippet library, shared by the app screens and the accessibility service
 * (both run in the same process). Every change is written to `library.json` in app-private storage.
 */
object LibraryRepository {
    private const val TAG = "LibraryRepository"
    private const val FILE = "library.json"
    private const val UNREADABLE = "$FILE.corrupt-"
    private const val SEEN = ".kept"
    private const val RESTORED = ".restored"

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

    private val _unreadable = MutableStateFlow<File?>(null)

    /**
     * A library file that could not be read and was moved aside, until the user restores or dismisses
     * it. The app then runs on the starter snippets, so the list screen tells the user.
     */
    val unreadable: StateFlow<File?> = _unreadable.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, FILE)
        _library.value = load() ?: Seed.library().also { writeNow(it) }
        if (_unreadable.value == null) {
            // One moved aside on an earlier run that the user hasn't dealt with yet.
            _unreadable.value = file.parentFile?.listFiles { f -> f.name.startsWith(UNREADABLE) && !f.name.endsWith(SEEN) }
                ?.maxByOrNull { it.name }
        }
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

    /** What reading the moved-aside file gave. Nothing has changed yet. */
    sealed interface Recovery {
        /** [library] can replace the current one with [restore]. */
        class Ready(val aside: File, val library: Library, val droppedSnippets: Int) : Recovery

        /** Nothing can be restored; [message] says why. */
        class Refused(val message: String) : Recovery
    }

    /**
     * Reads what can be read of the library file that was moved aside: all of it if it reads cleanly
     * now, else every snippet that can still be read. Changes nothing.
     */
    fun readUnreadable(): Recovery {
        val aside = _unreadable.value ?: return Recovery.Refused("Nothing to restore")
        // Restoring again would replace everything added or edited since the first restore.
        if (isPartlyRestored(aside)) return Recovery.Refused("That file was already restored.")
        val text = try {
            aside.readText()
        } catch (e: Exception) {
            return Recovery.Refused("That file can't be read. It's kept, so you can still save a copy.")
        }
        return try {
            val recovered = BackupCodec.recover(text)
            Recovery.Ready(aside, recovered.library, recovered.droppedSnippets)
        } catch (e: BackupCodec.NothingReadableException) {
            Recovery.Refused("No prompt in that file can be read. It's kept, so you can still save a copy.")
        } catch (e: BackupCodec.BackupException) {
            Recovery.Refused(
                if (e.newerVersion) {
                    "That file is from a newer version of PromptDroid. Update the app, then restore it."
                } else {
                    "That file is too damaged to read. It's kept, so you can still save a copy."
                },
            )
        }
    }

    /** Replaces the library with what [readUnreadable] read. Returns what to tell the user. */
    fun restore(ready: Recovery.Ready): String {
        val aside = ready.aside
        if (_unreadable.value != aside) return "That file was already restored."
        replace(ready.library)
        val restored = "Restored ${ready.library.snippets.size} prompts"
        if (ready.droppedSnippets == 0) {
            markSeen(aside)
            return restored
        }
        // The file stays offered, so the snippets left out can still be saved with it, but only
        // for saving: restoring it again would undo whatever the user changes from now on.
        val restoredAside = File(aside.path + RESTORED)
        _unreadable.value = if (aside.renameTo(restoredAside)) restoredAside else aside
        return "$restored. ${ready.droppedSnippets} couldn't be read and were left out. " +
            "Save a copy to keep them, then dismiss this."
    }

    /** Copies the moved-aside library file to [out], so the user can keep it outside the app. */
    fun copyUnreadableTo(out: OutputStream) {
        val aside = _unreadable.value ?: throw FileNotFoundException("No unreadable library")
        aside.inputStream().use { it.copyTo(out) }
    }

    /** True once [aside] was restored except for the snippets that couldn't be read. */
    fun isPartlyRestored(aside: File): Boolean = aside.name.endsWith(RESTORED)

    /** Keeps the moved-aside file but stops asking about it. */
    fun dismissUnreadable() {
        _unreadable.value?.let(::markSeen)
    }

    private fun markSeen(aside: File) {
        aside.renameTo(File(aside.path + SEEN))
        _unreadable.value = null
    }

    private fun load(): Library? {
        val atomic = AtomicFile(file)
        val bytes = try {
            // AtomicFile also recovers from a write that was cut off part way.
            atomic.readFully()
        } catch (e: FileNotFoundException) {
            return null
        } catch (e: Exception) {
            Log.e(TAG, "Library file unreadable (${e.javaClass.simpleName})")
            return moveAside()
        }
        return try {
            // Not strict about keywords (issue #93): a snippet whose keyword holds whitespace, restored before
            // that was refused, stays in the library; the editor asks for a new keyword before saving it again.
            BackupCodec.decode(bytes.toString(Charsets.UTF_8), strictKeywords = false)
        } catch (e: Exception) {
            // Log only the error type: parser messages quote the file, which holds the user's snippets.
            Log.e(TAG, "Library file unreadable (${e.javaClass.simpleName}); moved aside")
            moveAside()
        }
    }

    /** Keeps the unreadable file for recovery and starts fresh rather than crash. */
    private fun moveAside(): Library? {
        val aside = File(file.parentFile, "$UNREADABLE${System.currentTimeMillis()}")
        if (file.renameTo(aside)) _unreadable.value = aside
        return null
    }

    private fun writeNow(lib: Library) {
        val atomic = AtomicFile(file)
        val out = try {
            atomic.startWrite()
        } catch (e: Exception) {
            Log.e(TAG, "Could not save library (${e.javaClass.simpleName})")
            return
        }
        try {
            out.write(BackupCodec.encode(lib).toByteArray(Charsets.UTF_8))
            // Syncs to disk before replacing the old file, so a power cut can't leave it empty.
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            Log.e(TAG, "Could not save library (${e.javaClass.simpleName})")
        }
    }
}

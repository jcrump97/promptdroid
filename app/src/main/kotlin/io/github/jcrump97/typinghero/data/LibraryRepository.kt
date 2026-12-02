package io.github.jcrump97.typinghero.data

import android.content.Context
import android.util.AtomicFile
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
import java.io.FileNotFoundException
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

    /**
     * Tries the library file that was moved aside again, and on success makes it the library.
     * Returns what to tell the user.
     */
    fun restoreUnreadable(): String {
        val aside = _unreadable.value ?: return "Nothing to restore"
        return try {
            val lib = BackupCodec.decode(aside.readText())
            replace(lib)
            markSeen(aside)
            "Restored ${lib.snippets.size} snippets"
        } catch (e: BackupCodec.BackupException) {
            "That file can't be read either: ${e.message}. It's kept in the app's storage."
        } catch (e: Exception) {
            "That file can't be read either. It's kept in the app's storage."
        }
    }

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
            BackupCodec.decode(bytes.toString(Charsets.UTF_8))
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

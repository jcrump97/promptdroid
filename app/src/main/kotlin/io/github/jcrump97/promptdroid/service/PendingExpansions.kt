package io.github.jcrump97.promptdroid.service

import android.view.accessibility.AccessibilityNodeInfo
import io.github.jcrump97.promptdroid.engine.CaseStyle
import io.github.jcrump97.promptdroid.engine.Snippet
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Where an expansion goes: the text field, and the range of the keyword (or the empty range at the
 * cursor, for Quick Access) that it replaces.
 */
class Target(
    val node: AccessibilityNodeInfo?,
    val start: Int,
    val end: Int,
    val typed: String,
    /** The app that owns the field. A fallback field from any other app is never written to. */
    val packageName: String?,
)

/** An expansion waiting on the user (a pick, fill-in fields, a contact, or clipboard access). */
data class PendingExpansion(
    val id: String,
    /** Null when the result is copied rather than inserted (Quick Access with no field to type in). */
    val target: Target?,
    val snippetId: String,
    /** Null when the user must pick the template. */
    val templateIndex: Int?,
    val caseStyle: CaseStyle,
    /** The snippet with its round-robin position moved, saved once the expansion is inserted. */
    val roundRobin: Snippet?,
)

/** Hands pending expansions from the service to the overlay activity by id. */
object PendingExpansions {
    private val map = ConcurrentHashMap<String, PendingExpansion>()

    fun put(make: (String) -> PendingExpansion): String {
        val id = UUID.randomUUID().toString()
        map[id] = make(id)
        return id
    }

    fun get(id: String): PendingExpansion? = map[id]

    fun take(id: String): PendingExpansion? = map.remove(id)
}

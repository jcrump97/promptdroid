package io.github.jcrump97.promptdroid.service

import io.github.jcrump97.promptdroid.engine.DraftStore

/** The one store that hands a `,ns` draft from the service to `MainActivity` by id (see [DraftStore]). */
object PendingDrafts : DraftStore()

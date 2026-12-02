package io.github.jcrump97.promptdroid

import android.app.Application
import io.github.jcrump97.promptdroid.data.LibraryRepository

class PromptDroidApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LibraryRepository.init(this)
    }
}

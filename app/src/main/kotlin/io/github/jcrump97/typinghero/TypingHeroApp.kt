package io.github.jcrump97.typinghero

import android.app.Application
import io.github.jcrump97.typinghero.data.LibraryRepository

class TypingHeroApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LibraryRepository.init(this)
    }
}

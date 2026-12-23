package com.chapterpulse.player

import android.app.Application
import com.chapterpulse.player.data.LyricRepository
import com.chapterpulse.player.data.PreferencesRepository
import com.chapterpulse.player.data.SafLibraryScanner
import com.chapterpulse.player.playback.PlayerController

class ChapterPulseApp : Application() {

    lateinit var preferencesRepository: PreferencesRepository
        private set

    lateinit var libraryScanner: SafLibraryScanner
        private set

    lateinit var lyricRepository: LyricRepository
        private set

    lateinit var playerController: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = PreferencesRepository(this)
        libraryScanner = SafLibraryScanner(this)
        lyricRepository = LyricRepository(this)
        playerController = PlayerController(this, preferencesRepository)
    }
}

package com.chapterpulse.player

import android.app.Application
import com.chapterpulse.player.data.LibraryCacheRepository
import com.chapterpulse.player.data.LyricRepository
import com.chapterpulse.player.data.PreferencesRepository
import com.chapterpulse.player.data.SafLibraryScanner
import com.chapterpulse.player.playback.PlayerController
import com.chapterpulse.player.update.AppUpdater
import com.chapterpulse.player.util.CrashReportManager

class ChapterPulseApp : Application() {

    lateinit var preferencesRepository: PreferencesRepository
        private set

    lateinit var libraryScanner: SafLibraryScanner
        private set

    lateinit var libraryCacheRepository: LibraryCacheRepository
        private set

    lateinit var lyricRepository: LyricRepository
        private set

    lateinit var playerController: PlayerController
        private set

    lateinit var appUpdater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        CrashReportManager.install(this)
        preferencesRepository = PreferencesRepository(this)
        libraryScanner = SafLibraryScanner(this)
        libraryCacheRepository = LibraryCacheRepository(this)
        lyricRepository = LyricRepository(this)
        playerController = PlayerController(this, preferencesRepository)
        appUpdater = AppUpdater(this)
    }
}

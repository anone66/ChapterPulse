package com.chapterpulse.player.util

import android.content.Context
import android.os.Build
import android.util.Log
import com.chapterpulse.player.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量级本地崩溃日志捕获器：
 * 在发生未捕获异常时同步落盘堆栈至 `filesDir/last_crash.txt`，
 * 下次打开应用时弹窗展示并支持一键复制，便于真机排障。
 */
object CrashReportManager {

    private const val CRASH_FILE_NAME = "last_crash.txt"

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = buildString {
                    appendLine("ChapterPulse v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Time: $timestamp")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine("---")
                    append(Log.getStackTraceString(throwable))
                }
                File(appContext.filesDir, CRASH_FILE_NAME).writeText(report, Charsets.UTF_8)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun consumeLastCrash(context: Context): String? {
        return runCatching {
            val file = File(context.applicationContext.filesDir, CRASH_FILE_NAME)
            if (!file.isFile) return null
            val content = file.readText(Charsets.UTF_8).trim()
            file.delete()
            content.ifBlank { null }
        }.getOrNull()
    }
}

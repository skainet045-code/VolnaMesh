package com.volnamesh.app.util

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object ApkSharer {
    fun prepareInstallableApk(context: Context): Uri {
        val source = File(context.applicationInfo.sourceDir)
        check(source.isFile && source.length() > 0L) { "Не найден установленный APK" }
        val destination = File(context.cacheDir, "volnamesh-share.apk")
        FileInputStream(source).use { input ->
            FileOutputStream(destination).use { output -> input.copyTo(output) }
        }
        check(destination.length() == source.length()) { "Не удалось подготовить APK к отправке" }
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destination
        )
    }
}

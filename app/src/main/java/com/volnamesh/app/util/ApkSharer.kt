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
        val shareDirectory = File(context.cacheDir, "apk_share").apply {\n            if (!exists()) mkdirs()\n            check(isDirectory) { "Не удалось создать каталог для передачи APK" }\n        }\n        val destination = File(shareDirectory, "VolnaMesh.apk")\n        if (destination.exists()) check(destination.delete()) { "Не удалось заменить предыдущий APK" }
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

package com.volnamesh.app.util

import android.content.Context
import android.net.wifi.WifiManager
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Small one-file HTTP server for devices already connected to the same local Wi-Fi. */
class LocalApkHttpServer(private val context: Context) {
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var apkFile: File? = null

    @Synchronized
    fun start(): String {
        if (running.get()) return currentUrl()
        val source = File(context.applicationInfo.sourceDir)
        check(source.isFile && source.length() > 0L) { "Не найден установленный APK" }
        val copy = File(context.cacheDir, "volnamesh-local-share.apk")
        source.inputStream().use { input -> copy.outputStream().use { output -> input.copyTo(output) } }
        check(copy.length() == source.length()) { "Не удалось подготовить APK" }
        val socket = ServerSocket(0, 4, InetAddress.getByName("0.0.0.0"))
        serverSocket = socket
        apkFile = copy
        running.set(true)
        worker = Thread({ serve(socket) }, "VolnaMesh-ApkHttp").apply {
            isDaemon = true
            start()
        }
        return runCatching { currentUrl() }.getOrElse { error ->
            stop()
            throw error
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        worker = null
    }

    private fun currentUrl(): String {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val ip = wifi.connectionInfo.ipAddress
        check(ip != 0) {
            "Не удалось определить IP Wi-Fi. Подключи оба телефона к одной локальной Wi-Fi сети."
        }
        val address = listOf(
            ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff
        ).joinToString(".")
        val port = checkNotNull(serverSocket).localPort
        return "http://$address:$port/volnamesh.apk"
    }

    private fun serve(socket: ServerSocket) {
        while (running.get()) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            client.use { respond(it) }
        }
    }

    private fun respond(client: Socket) {
        runCatching {
            client.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.US_ASCII))
            val request = reader.readLine().orEmpty()
            while (reader.readLine()?.isNotEmpty() == true) Unit
            val output = client.getOutputStream()
            val file = apkFile ?: return
            if (!request.startsWith("GET /volnamesh.apk ")) {
                val body = "Not found".toByteArray()
                output.write("HTTP/1.1 404 Not Found\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                output.write(body)
            } else {
                output.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Length: ${file.length()}\r\nConnection: close\r\n\r\n".toByteArray())
                file.inputStream().use { input -> input.copyTo(output) }
            }
            output.flush()
        }
    }
}

package com.volnamesh.app.util

import android.content.Context
import java.io.BufferedReader
import java.net.Inet4Address
import java.net.NetworkInterface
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
        if (running.get()) {
            return runCatching { currentUrl() }.getOrElse { error ->
                stop()
                throw error
            }
        }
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
        val address = findLocalIpv4Address()
            ?: throw HotspotRequiredException(
                "Включите точку доступа Wi-Fi и подключите к ней второй телефон."
            )
        val port = checkNotNull(serverSocket).localPort
        return "http://$address:$port/volnamesh.apk"
    }

    private fun findLocalIpv4Address(): String? {
        val interfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        }.getOrDefault(emptyList()).filter { network ->
            val isWifiInterface = network.name.startsWith("wlan", ignoreCase = true) ||
                network.name.startsWith("ap", ignoreCase = true) ||
                network.name.startsWith("swlan", ignoreCase = true)
            isWifiInterface && runCatching { network.isUp && !network.isLoopback }.getOrDefault(false)
        }
        val preferredNames = listOf("wlan0", "ap0", "swlan0")
        val ordered = interfaces.sortedBy { network ->
            preferredNames.indexOf(network.name).let { if (it < 0) Int.MAX_VALUE else it }
        }
        return ordered.asSequence()
            .flatMap { network -> network.inetAddresses.toList().asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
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

/** Raised when neither a Wi-Fi client address nor a hotspot interface is available. */
class HotspotRequiredException(message: String) : IllegalStateException(message)

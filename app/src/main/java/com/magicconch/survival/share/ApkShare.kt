package com.magicconch.survival.share

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** 앱 설치 파일(APK)을 꺼내 나눠 준다. */
object ApkShare {
    const val MIME = "application/vnd.android.package-archive"

    /** 번들(분할 APK)로 설치된 앱은 기본 APK 하나만으로 설치되지 않는다. */
    fun isSplit(ctx: Context): Boolean = !ctx.applicationInfo.splitSourceDirs.isNullOrEmpty()

    fun fileName(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "app"
        return "MagicConch-${v.filter { it.isLetterOrDigit() || it == '.' || it == '-' }}.apk"
    }

    /** 설치된 APK 를 캐시로 복사한다(공유 앱이 원본 경로를 못 읽는 경우가 있다). 같은 크기면 다시 복사하지 않는다. */
    fun copy(ctx: Context): File? = runCatching {
        val src = File(ctx.applicationInfo.sourceDir)
        val dir = File(ctx.cacheDir, "apk").also { it.mkdirs() }
        val out = File(dir, fileName(ctx))
        dir.listFiles()?.filter { it != out }?.forEach { it.delete() }
        if (!out.exists() || out.length() != src.length()) src.copyTo(out, overwrite = true)
        out
    }.getOrNull()

    fun shareIntent(ctx: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        return Intent(Intent.ACTION_SEND).apply {
            type = MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** 이 기기의 사설 IPv4 주소들(Wi-Fi·핫스팟). 핫스팟 인터페이스(ap/swlan)를 앞에 둔다. */
    fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("ap") || it.name.startsWith("swlan")) 0 else 1 }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress.orEmpty() } }
            .filter { it.isNotEmpty() }
            .distinct()
    }.getOrDefault(emptyList())
}

/** 안드로이드에 기대지 않는 HTTP 처리. 받을 수 있는 경로는 "/" 와 "/app.apk" 뿐이다. */
object ApkHttp {
    const val APK_PATH = "/app.apk"

    enum class Route { PAGE, APK, NOT_FOUND, BAD }

    /** "GET /app.apk HTTP/1.1" 같은 요청 줄을 본다. GET·HEAD 만 받는다. */
    fun route(requestLine: String?): Route {
        val parts = requestLine?.trim()?.split(' ') ?: return Route.BAD
        if (parts.size < 2 || parts[0] !in setOf("GET", "HEAD")) return Route.BAD
        return when (parts[1].substringBefore('?')) {
            "/", "/index.html" -> Route.PAGE
            APK_PATH -> Route.APK
            else -> Route.NOT_FOUND
        }
    }

    fun isHead(requestLine: String?) = requestLine?.startsWith("HEAD ") == true

    fun header(status: String, type: String, length: Long, extra: String = ""): ByteArray =
        ("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\nConnection: close\r\n" +
            "Cache-Control: no-store\r\n$extra\r\n").toByteArray(Charsets.US_ASCII)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** 받는 쪽 브라우저에 보여 줄 한 쪽짜리 안내. 여러 언어 사용자를 위해 짧은 영어와 앱 언어 문장을 함께 쓴다. */
    fun page(title: String, body: String, button: String, fileName: String, sizeMb: String): String = """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>${esc(title)}</title><style>body{font-family:sans-serif;max-width:560px;margin:24px auto;padding:0 16px;line-height:1.5}
        a.b{display:block;text-align:center;background:#2e7d32;color:#fff;padding:18px;border-radius:12px;font-size:20px;text-decoration:none;margin:20px 0}</style></head>
        <body><h2>${esc(title)}</h2><p>${esc(body).replace("\n", "<br>")}</p>
        <a class="b" href="$APK_PATH" download="${esc(fileName)}">${esc(button)} ($sizeMb MB)</a></body></html>
    """.trimIndent()
}

/**
 * 같은 Wi-Fi(또는 이 기기 핫스팟)에 붙은 사람이 브라우저로 APK 를 받게 하는 아주 작은 HTTP 서버.
 * 화면을 떠나면 [stop] 해야 한다. 동시에 4명까지 받는다.
 */
class ApkServer(private val apk: File, private val page: String) {
    private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4)
    val downloads = AtomicInteger(0)

    val port: Int get() = socket?.localPort ?: -1

    fun start(preferredPort: Int = 8080): Boolean {
        val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(preferredPort)) } }
            .recoverCatching { ServerSocket(0) }.getOrNull() ?: return false
        socket = s
        Thread({
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: SocketException) { break } catch (_: Exception) { continue }
                pool.execute { serve(c) }
            }
        }, "apk-server").apply { isDaemon = true }.start()
        return true
    }

    private fun serve(c: Socket) = c.use { sock ->
        runCatching {
            sock.soTimeout = 15_000
            val input = BufferedInputStream(sock.getInputStream())
            val line = readLine(input)
            // 나머지 헤더는 읽고 버린다.
            while (true) { val h = readLine(input) ?: break; if (h.isEmpty()) break }
            val out = sock.getOutputStream()
            val head = ApkHttp.isHead(line)
            when (ApkHttp.route(line)) {
                ApkHttp.Route.PAGE -> {
                    val body = page.toByteArray(Charsets.UTF_8)
                    out.write(ApkHttp.header("200 OK", "text/html; charset=utf-8", body.size.toLong()))
                    if (!head) out.write(body)
                }
                ApkHttp.Route.APK -> {
                    out.write(ApkHttp.header("200 OK", ApkShare.MIME, apk.length(), "Content-Disposition: attachment; filename=\"${apk.name}\"\r\n"))
                    if (!head) { copy(apk, out); downloads.incrementAndGet() }
                }
                ApkHttp.Route.NOT_FOUND -> out.write(ApkHttp.header("404 Not Found", "text/plain", 0))
                ApkHttp.Route.BAD -> out.write(ApkHttp.header("400 Bad Request", "text/plain", 0))
            }
            out.flush()
        }
    }

    private fun copy(f: File, out: OutputStream) = f.inputStream().use { it.copyTo(out, 64 * 1024) }

    /** CRLF 로 끝나는 한 줄. 너무 긴 줄은 자른다. */
    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 4096) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
        }
        return sb.toString()
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        pool.shutdownNow()
    }
}

/** Wi-Fi 접속 QR 의 글. 표준 형식 "WIFI:T:WPA;S:<이름>;P:<암호>;;" 이며 특수문자는 역슬래시로 감싼다. */
object WifiQr {
    private fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")

    fun text(ssid: String, password: String?): String =
        if (password.isNullOrEmpty()) "WIFI:T:nopass;S:${esc(ssid)};;"
        else "WIFI:T:WPA;S:${esc(ssid)};P:${esc(password)};;"
}

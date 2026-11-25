package com.magicconch.survival.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ApkHttpTest {
    @Test fun routes() {
        assertEquals(ApkHttp.Route.PAGE, ApkHttp.route("GET / HTTP/1.1"))
        assertEquals(ApkHttp.Route.PAGE, ApkHttp.route("GET /?x=1 HTTP/1.1"))
        assertEquals(ApkHttp.Route.APK, ApkHttp.route("GET /app.apk HTTP/1.1"))
        assertEquals(ApkHttp.Route.APK, ApkHttp.route("HEAD /app.apk HTTP/1.1"))
        assertEquals(ApkHttp.Route.NOT_FOUND, ApkHttp.route("GET /../../data HTTP/1.1"))
        assertEquals(ApkHttp.Route.BAD, ApkHttp.route("POST / HTTP/1.1"))
        assertEquals(ApkHttp.Route.BAD, ApkHttp.route(null))
        assertEquals(ApkHttp.Route.BAD, ApkHttp.route("garbage"))
    }

    @Test fun pageEscapesText() {
        val html = ApkHttp.page("<b>", "a & b", "Get", "x\".apk", "1.0")
        assertTrue(html.contains("&lt;b&gt;"))
        assertTrue(html.contains("a &amp; b"))
        assertFalse(html.contains("x\".apk"))
    }

    @Test fun wifiQrEscapes() {
        assertEquals("WIFI:T:WPA;S:My\\;Net;P:p\\:w\\\\d;;", WifiQr.text("My;Net", "p:w\\d"))
        assertEquals("WIFI:T:nopass;S:Open;;", WifiQr.text("Open", null))
    }

    /** 실제 소켓으로 안내 쪽과 파일을 받아 본다. */
    @Test fun serverServesPageAndFile() {
        val apk = File.createTempFile("test", ".apk").apply { writeBytes(ByteArray(200_000) { (it % 251).toByte() }); deleteOnExit() }
        val server = ApkServer(apk, "<html>hi</html>")
        assertTrue(server.start(0))
        try {
            val base = "http://127.0.0.1:${server.port}"
            val page = (URL("$base/").openConnection() as HttpURLConnection).run { inputStream.use { it.readBytes() }.toString(Charsets.UTF_8) }
            assertEquals("<html>hi</html>", page)
            val conn = URL("$base/app.apk").openConnection() as HttpURLConnection
            assertEquals(ApkShare.MIME, conn.contentType)
            val body = conn.inputStream.use { it.readBytes() }
            assertTrue(apk.readBytes().contentEquals(body))
            assertEquals(1, server.downloads.get())
            val missing = URL("$base/nope").openConnection() as HttpURLConnection
            assertEquals(404, missing.responseCode)
        } finally {
            server.stop()
        }
    }
}

package com.aiyifan.app.core.data.remote

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 迁移到 OkHttp 最大的风险不是性能，而是请求头悄悄变了。
 * 服务端按 `X-Region` / `BundleId` / `Version` 区分区域与客户端版本，
 * 少一个就可能拿到不同数据，而这类问题在 UI 上表现为「数据不对」而非报错。
 *
 * 这里用一个最小 HTTP 服务器捕获真实发出的请求，断言的是报文本身，
 * 不是源码里有没有那几行字符串。不引入 mockwebserver 之类的新依赖。
 */
class OkHttpHttpFetcherTest {
    private val server = CapturingServer()
    private val fetcher = OkHttpHttpFetcher(
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build(),
    )

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `get sends the same headers the server expects`() = runBlocking {
        server.respond(200, """{"api":"https://example.com"}""")
        val response = fetcher.get(server.url("/rawApp.json"))

        val request = server.awaitRequest()
        assertEquals(200, response.code)
        assertEquals("""{"api":"https://example.com"}""", response.body)
        assertEquals("Aiyifan/1.0", request.header("user-agent"))
        assertEquals("cn", request.header("x-region"))
        assertEquals("zh-CN", request.header("accept-language"))
        assertEquals("application/json,text/plain,*/*", request.header("accept"))
        assertEquals("GET", request.requestLine.split(" ").first())
    }

    @Test
    fun `postJson sends version and bundle headers`() = runBlocking {
        server.respond(200, "{}")
        fetcher.postJson(server.url("/api/List/NavigationBar"), "{}")

        val request = server.awaitRequest()
        assertEquals("POST", request.requestLine.split(" ").first())
        assertEquals("V3", request.header("version"))
        assertEquals("com.cqcsy.ifvod", request.header("bundleid"))
        assertTrue(
            "JSON 请求必须声明 application/json",
            request.header("content-type").orEmpty().startsWith("application/json"),
        )
        assertEquals("{}", request.body)
    }

    @Test
    fun `postForm keeps url encoded form semantics`() = runBlocking {
        server.respond(200, "{}")
        fetcher.postForm(server.url("/api/List/GetTitleGetData"), mapOf("SearchCriteria" to "迷城 风云"))

        val request = server.awaitRequest()
        assertTrue(
            "表单请求必须声明 x-www-form-urlencoded",
            request.header("content-type").orEmpty().startsWith("application/x-www-form-urlencoded"),
        )
        assertTrue("中文必须被百分号编码", request.body.contains("SearchCriteria=") && request.body.contains("%"))
        assertTrue("空格不能原样出现在表单里", !request.body.contains(" "))
    }

    @Test
    fun `error responses still return code and body instead of throwing`() = runBlocking {
        server.respond(500, "boom")
        val response = fetcher.get(server.url("/x"))
        assertEquals(500, response.code)
        assertEquals("boom", response.body)
    }

    private class CapturedRequest(
        val requestLine: String,
        val headers: Map<String, String>,
        val body: String,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    private class CapturingServer {
        private val socket = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        private var status = 200
        private var payload = ""
        @Volatile private var captured: CapturedRequest? = null

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    client.use {
                        val reader = BufferedReader(InputStreamReader(it.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val index = line.indexOf(':')
                            if (index > 0) {
                                headers[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
                            }
                        }
                        val length = headers["content-length"]?.toIntOrNull() ?: 0
                        val body = CharArray(length).let { buffer ->
                            var read = 0
                            while (read < length) {
                                val count = reader.read(buffer, read, length - read)
                                if (count < 0) break
                                read += count
                            }
                            String(buffer, 0, read)
                        }
                        captured = CapturedRequest(requestLine, headers, body)

                        val bytes = payload.toByteArray(Charsets.UTF_8)
                        val head = "HTTP/1.1 $status OK\r\nContent-Length: ${bytes.size}\r\n" +
                            "Content-Type: application/json; charset=UTF-8\r\nConnection: close\r\n\r\n"
                        it.getOutputStream().write(head.toByteArray(Charsets.UTF_8))
                        it.getOutputStream().write(bytes)
                        it.getOutputStream().flush()
                    }
                }
            }
        }

        fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"

        fun respond(code: Int, body: String) {
            status = code
            payload = body
        }

        fun awaitRequest(): CapturedRequest {
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                captured?.let { return it }
                Thread.sleep(10)
            }
            throw AssertionError("请求未到达本地服务器")
        }

        fun close() {
            runCatching { socket.close() }
        }
    }
}

package com.samluiz.gyst.mcp

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class McpHttpServer(
    private val protocolServer: McpStdioServer,
    private val host: String = "127.0.0.1",
    private val port: Int = 8787,
    private val bearerToken: String? = null,
) {
    private var server: HttpServer? = null

    val boundPort: Int
        get() = server?.address?.port ?: port

    fun start() {
        val http = HttpServer.create(InetSocketAddress(host, port), 0)
        http.executor = Executors.newCachedThreadPool()

        http.createContext("/health") { exchange ->
            if (exchange.requestMethod.equals("GET", ignoreCase = true)) {
                sendJson(exchange, 200, """{"status":"ok","service":"gyst-mcp"}""")
            } else {
                sendJson(exchange, 405, """{"error":"Method not allowed"}""")
            }
        }

        http.createContext("/mcp") { exchange ->
            handleMcpExchange(exchange)
        }

        http.start()
        server = http
        System.err.println(
            "[gyst-mcp] Streamable HTTP listening on http://$host:${http.address.port}/mcp " +
                "(auth=${if (bearerToken.isNullOrBlank()) "none" else "bearer"})",
        )
    }

    fun stop() {
        server?.stop(0)
        server = null
    }

    private fun handleMcpExchange(exchange: HttpExchange) {
        if (!isAuthorized(exchange)) {
            exchange.responseHeaders.add("WWW-Authenticate", "Bearer")
            sendJson(exchange, 401, """{"error":"Unauthorized"}""")
            return
        }

        if (!exchange.requestMethod.equals("POST", ignoreCase = true)) {
            sendJson(exchange, 405, """{"error":"Method not allowed. Use POST /mcp."}""")
            return
        }

        val body = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
        val reply =
            runBlocking {
                protocolServer.handleMessage(body)
            }

        if (reply == null) {
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        } else {
            sendJson(exchange, 200, reply)
        }
    }

    private fun isAuthorized(exchange: HttpExchange): Boolean {
        val expected = bearerToken?.takeIf { it.isNotBlank() } ?: return true
        val header = exchange.requestHeaders.getFirst("Authorization") ?: return false
        return header == "Bearer $expected"
    }

    private fun sendJson(
        exchange: HttpExchange,
        status: Int,
        payload: String,
    ) {
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}

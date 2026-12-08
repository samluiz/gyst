package com.samluiz.gyst.mcp

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpHttpServerTest {
    @Test
    fun streamableHttpEnforcesBearerAuthAndServesTools() {
        val tempDb = Files.createTempFile("gyst-mcp-http-", ".db")
        Files.deleteIfExists(tempDb)
        val backend = GystMcpBackend.openFile(tempDb, readOnly = true)
        val httpServer =
            McpHttpServer(
                protocolServer = McpStdioServer(backend),
                host = "127.0.0.1",
                port = 0,
                bearerToken = "secret-token-123",
            )
        httpServer.start()
        try {
            val baseUrl = "http://127.0.0.1:${httpServer.boundPort}"
            val client = HttpClient.newHttpClient()

            // 1. Health check
            val health =
                client.send(
                    HttpRequest.newBuilder(URI.create("$baseUrl/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            assertEquals(200, health.statusCode())
            assertTrue(health.body().contains("gyst-mcp"))

            // 2. Missing bearer token -> 401
            val unauth =
                client.send(
                    HttpRequest.newBuilder(URI.create("$baseUrl/mcp"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":1,"method":"ping"}"""))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            assertEquals(401, unauth.statusCode())

            // 3. Valid bearer token -> 200 + tools/list
            val listResp =
                client.send(
                    HttpRequest.newBuilder(URI.create("$baseUrl/mcp"))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer secret-token-123")
                        .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}"""))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            assertEquals(200, listResp.statusCode())
            assertTrue(listResp.body().contains("get_monthly_summary"))
        } finally {
            httpServer.stop()
            Files.deleteIfExists(tempDb)
        }
    }
}

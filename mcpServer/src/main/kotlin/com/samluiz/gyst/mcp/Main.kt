package com.samluiz.gyst.mcp

import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CountDownLatch

fun main(args: Array<String>) {
    val readOnly = args.any { it == "--read-only" }
    val httpMode = args.any { it == "--http" } || System.getenv("GYST_MCP_HTTP") == "true"
    val dbArg =
        args.firstOrNull { it.startsWith("--db=") }?.removePrefix("--db=")
            ?: System.getenv("GYST_MCP_DB")
    val dbPath =
        if (!dbArg.isNullOrBlank()) {
            Path.of(dbArg)
        } else {
            Path.of(System.getProperty("user.home"), ".gyst", "gyst.db")
        }

    val backend = GystMcpBackend.openFile(dbPath = dbPath, readOnly = readOnly)
    val protocolServer = McpStdioServer(backend = backend)

    if (httpMode) {
        val envPort = System.getenv("PORT")?.toIntOrNull()
        val port =
            args.firstOrNull { it.startsWith("--port=") }?.removePrefix("--port=")?.toIntOrNull()
                ?: envPort
                ?: 8787
        val host =
            args.firstOrNull { it.startsWith("--host=") }?.removePrefix("--host=")
                ?: if (envPort != null) "0.0.0.0" else "127.0.0.1"
        val token =
            args.firstOrNull { it.startsWith("--token=") }?.removePrefix("--token=")
                ?: System.getenv("GYST_MCP_TOKEN")

        val httpServer =
            McpHttpServer(
                protocolServer = protocolServer,
                host = host,
                port = port,
                bearerToken = token,
            )
        val shutdownLatch = CountDownLatch(1)
        Runtime.getRuntime().addShutdownHook(
            Thread {
                httpServer.stop()
                shutdownLatch.countDown()
            },
        )
        httpServer.start()
        shutdownLatch.await()
    } else {
        System.err.println("[gyst-mcp] Starting stdio MCP server (db=${dbPath.toAbsolutePath()}, readOnly=$readOnly)")
        val reader = BufferedReader(InputStreamReader(System.`in`, StandardCharsets.UTF_8))
        val writer = PrintWriter(OutputStreamWriter(System.out, StandardCharsets.UTF_8), true)
        runBlocking {
            protocolServer.serve(reader, writer)
        }
    }
}

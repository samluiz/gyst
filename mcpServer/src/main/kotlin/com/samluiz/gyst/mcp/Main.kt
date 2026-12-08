package com.samluiz.gyst.mcp

import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Path

fun main(args: Array<String>) {
    val readOnly = args.any { it == "--read-only" }
    val dbArg = args.firstOrNull { it.startsWith("--db=") }?.removePrefix("--db=")
    val dbPath =
        if (!dbArg.isNullOrBlank()) {
            Path.of(dbArg)
        } else {
            Path.of(System.getProperty("user.home"), ".gyst", "gyst.db")
        }

    System.err.println("[gyst-mcp] Starting stdio MCP server (db=${dbPath.toAbsolutePath()}, readOnly=$readOnly)")
    val backend = GystMcpBackend.openFile(dbPath = dbPath, readOnly = readOnly)
    val server = McpStdioServer(backend = backend)

    val reader = BufferedReader(InputStreamReader(System.`in`, StandardCharsets.UTF_8))
    val writer = PrintWriter(OutputStreamWriter(System.out, StandardCharsets.UTF_8), true)
    runBlocking {
        server.serve(reader, writer)
    }
}

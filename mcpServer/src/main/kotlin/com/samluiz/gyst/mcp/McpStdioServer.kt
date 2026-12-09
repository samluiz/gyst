package com.samluiz.gyst.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.PrintWriter

class McpStdioServer(
    private val backend: GystMcpBackend,
    private val serverVersion: String = "0.1.0",
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    suspend fun handleMessage(rawLine: String): String? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return null

        val request =
            runCatching { json.parseToJsonElement(trimmed).jsonObject }
                .getOrElse { err ->
                    return json.encodeToString(
                        JsonObject.serializer(),
                        errorResponse(id = null, code = -32700, message = "Parse error: ${err.message}"),
                    )
                }

        val id = request["id"]
        val method = request["method"]?.jsonPrimitive?.contentOrNull
        val params = request["params"] as? JsonObject ?: buildJsonObject {}

        if (method == null) {
            return if (id != null) {
                json.encodeToString(
                    JsonObject.serializer(),
                    errorResponse(id = id, code = -32600, message = "Invalid Request: missing method"),
                )
            } else {
                null
            }
        }

        // Notifications have no id and expect no response.
        if (id == null) return null

        val response =
            when (method) {
                "initialize" -> {
                    val requestedVersion = params["protocolVersion"]?.jsonPrimitive?.contentOrNull
                    val negotiatedVersion =
                        if (requestedVersion != null && requestedVersion in SUPPORTED_PROTOCOL_VERSIONS) {
                            requestedVersion
                        } else {
                            LATEST_PROTOCOL_VERSION
                        }
                    okResponse(
                        id = id,
                        result =
                            buildJsonObject {
                                put("protocolVersion", negotiatedVersion)
                                put(
                                    "capabilities",
                                    buildJsonObject {
                                        put("tools", buildJsonObject {})
                                    },
                                )
                                put(
                                    "serverInfo",
                                    buildJsonObject {
                                        put("name", "gyst-mcp")
                                        put("version", serverVersion)
                                    },
                                )
                            },
                    )
                }
                "ping" -> okResponse(id = id, result = buildJsonObject {})
                "tools/list" ->
                    okResponse(
                        id = id,
                        result =
                            buildJsonObject {
                                put("tools", backend.toolDefinitions())
                            },
                    )
                "tools/call" -> handleToolCall(id, params)
                else -> errorResponse(id = id, code = -32601, message = "Method not found: $method")
            }

        return json.encodeToString(JsonObject.serializer(), response)
    }

    suspend fun serve(
        reader: BufferedReader,
        writer: PrintWriter,
    ) {
        while (true) {
            val line = reader.readLine() ?: break
            val reply = handleMessage(line)
            if (reply != null) {
                writer.println(reply)
                writer.flush()
            }
        }
    }

    private suspend fun handleToolCall(
        id: JsonElement,
        params: JsonObject,
    ): JsonObject {
        val toolName = params["name"]?.jsonPrimitive?.contentOrNull
            ?: return errorResponse(id = id, code = -32602, message = "Missing tool name")
        val arguments = params["arguments"] as? JsonObject ?: buildJsonObject {}

        return runCatching {
            val payload = backend.callTool(toolName, arguments)
            val text = json.encodeToString(JsonObject.serializer(), payload)
            okResponse(
                id = id,
                result =
                    buildJsonObject {
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", text)
                                    },
                                )
                            },
                        )
                        put("isError", false)
                    },
            )
        }.getOrElse { err ->
            okResponse(
                id = id,
                result =
                    buildJsonObject {
                        put(
                            "content",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", err.message ?: err::class.simpleName.orEmpty())
                                    },
                                )
                            },
                        )
                        put("isError", true)
                    },
            )
        }
    }

    private fun okResponse(
        id: JsonElement,
        result: JsonObject,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }

    private fun errorResponse(
        id: JsonElement?,
        code: Int,
        message: String,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id ?: JsonPrimitive(null as String?))
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                },
            )
        }

    companion object {
        const val LATEST_PROTOCOL_VERSION = "2025-06-18"
        val SUPPORTED_PROTOCOL_VERSIONS = setOf("2025-06-18", "2025-03-26", "2024-11-05")
    }
}

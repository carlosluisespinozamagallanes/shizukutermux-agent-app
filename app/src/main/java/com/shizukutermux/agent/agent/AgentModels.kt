package com.shizukutermux.agent.agent

/** Backend que ejecutó (o intentó ejecutar) la acción. */
enum class Backend { TERMUX, SHIZUKU, GMAIL, SYSTEM }

enum class Role { USER, AGENT }

/**
 * Verificación posterior real a la acción (p.ej. comprobar con `stat` que el archivo
 * existe y su tamaño coincide, o que el exitCode del proceso fue 0).
 */
data class PostCheck(
    val passed: Boolean,
    val detail: String
)

/** Resultado de una herramienta. Nunca contiene datos simulados. */
data class ToolResult(
    val backend: Backend,
    val success: Boolean,
    val output: String,
    val exitCode: Int? = null,
    val postCheck: PostCheck? = null,
    val durationMs: Long = 0L
)

data class ChatMessage(
    val id: Long,
    val role: Role,
    val text: String,
    val result: ToolResult? = null,
    val timestamp: Long = System.currentTimeMillis()
)

/** Estado en tiempo real de los backends. */
data class BackendStatus(
    val termuxInstalled: Boolean = false,
    val termuxPermission: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermission: Boolean = false,
    val rishPath: String? = null,
    val gmailToken: Boolean = false
)

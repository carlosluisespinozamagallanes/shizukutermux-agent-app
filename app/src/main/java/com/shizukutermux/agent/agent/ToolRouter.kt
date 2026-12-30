package com.shizukutermux.agent.agent

/** Enruta comandos en lenguaje natural a la herramienta adecuada. */
class ToolRouter(
    private val termux: TermuxExecutor,
    private val shizuku: ShizukuExecutor,
    private val gmail: GmailBridge
) {
    private val createRegex = Regex(
        "^(?:crear|crea)\\s+(?:un\\s+)?archivo\\s+(\\S+)(?:\\s*(?:con|:)\\s*(.*))?$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val readRegex = Regex(
        "^(?:leer|lee|ver|mostrar)\\s+(?:el\\s+)?archivo\\s+(\\S+)\\s*$",
        RegexOption.IGNORE_CASE
    )

    val helpText = """
        Comandos disponibles:
        • crear archivo <nombre> con <contenido>   → Termux (~/agent_files)
        • leer archivo <nombre>                    → Termux
        • listar archivos                          → Termux
        • termux <comando>                         → comando libre en Termux
        • sh <comando>                             → shell vía rish / Shizuku
        • ver mi gmail                             → Gmail REST API
        • ayuda
    """.trimIndent()

    suspend fun route(input: String): ToolResult {
        val text = input.trim()
        val lower = text.lowercase()

        createRegex.matchEntire(text)?.let { m ->
            return termux.createFile(m.groupValues[1], m.groupValues.getOrNull(2).orEmpty())
        }
        readRegex.matchEntire(text)?.let { m ->
            return termux.readFile(m.groupValues[1])
        }
        return when {
            lower.startsWith("sh ") -> shizuku.execute(text.substring(3).trim())
            lower.startsWith("termux ") -> termux.runCommand(text.substring(7).trim())
            (lower.contains("listar") || lower.contains("lista")) && lower.contains("archivo") ->
                termux.listFiles()
            lower.contains("gmail") || lower.contains("correo") -> gmail.listRecent()
            lower == "ayuda" || lower == "help" || lower == "?" ->
                ToolResult(Backend.SYSTEM, true, helpText)
            else -> ToolResult(
                Backend.SYSTEM, false,
                "No reconozco el comando \"$text\".\n\n$helpText"
            )
        }
    }
}

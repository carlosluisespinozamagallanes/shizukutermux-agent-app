package com.shizukutermux.agent.agent

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Ejecuta comandos reales en Termux mediante el Intent `com.termux.RUN_COMMAND`.
 * El stdout/stderr/exitCode se recibe de vuelta por un PendingIntent que Termux dispara
 * al terminar el comando.
 *
 * Requisitos en el dispositivo:
 *  - Termux instalado (F-Droid / GitHub).
 *  - `allow-external-apps=true` en ~/.termux/termux.properties.
 *  - Permiso `com.termux.permission.RUN_COMMAND` concedido a esta app.
 */
class TermuxExecutor(private val context: Context) {

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
        private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

        const val TERMUX_HOME = "/data/data/com.termux/files/home"
        private const val TERMUX_SH = "/data/data/com.termux/files/usr/bin/sh"
        const val AGENT_DIR = "$TERMUX_HOME/agent_files"

        private val FILE_NAME = Regex("^[A-Za-z0-9._-]{1,100}$")
        private val requestCounter = AtomicInteger(1000)
    }

    data class TermuxOutput(
        val stdout: String,
        val stderr: String,
        val exitCode: Int?,
        val error: String? = null
    ) {
        val ok: Boolean get() = error == null && exitCode == 0
    }

    fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, RUN_COMMAND_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Ejecuta `sh -c <script> agent <args...>` en Termux. Los argumentos se pasan como
     * parámetros posicionales ($1, $2...) para evitar inyección de shell.
     */
    suspend fun runScript(
        script: String,
        args: List<String> = emptyList(),
        timeoutMs: Long = 30_000
    ): TermuxOutput {
        if (!isInstalled()) {
            return TermuxOutput("", "", null, "Termux no está instalado en el dispositivo.")
        }
        if (!hasPermission()) {
            return TermuxOutput(
                "", "", null,
                "Falta el permiso $RUN_COMMAND_PERMISSION. Toca el indicador de Termux para concederlo."
            )
        }
        val requestCode = requestCounter.incrementAndGet()
        val action = "${context.packageName}.TERMUX_RESULT_$requestCode"

        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: Intent) {
                        runCatching { context.unregisterReceiver(this) }
                        val bundle = intent.getBundleExtra("result")
                        val out = if (bundle == null) {
                            TermuxOutput("", "", null, "Termux no devolvió bundle de resultado.")
                        } else {
                            val err = bundle.getInt("err", -1)
                            val errmsg = bundle.getString("errmsg")
                            val exit = if (bundle.containsKey("exitCode")) bundle.getInt("exitCode") else null
                            TermuxOutput(
                                stdout = bundle.getString("stdout").orEmpty(),
                                stderr = bundle.getString("stderr").orEmpty(),
                                exitCode = exit,
                                // err == -1 (Activity.RESULT_OK) significa que Termux ejecutó el comando
                                error = if (err != -1 && !errmsg.isNullOrBlank()) "Termux err=$err: $errmsg" else null
                            )
                        }
                        if (cont.isActive) cont.resume(out)
                    }
                }
                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED
                )
                cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }

                val resultIntent = Intent(action).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pendingIntent = PendingIntent.getBroadcast(context, requestCode, resultIntent, flags)

                val intent = Intent(ACTION_RUN_COMMAND).apply {
                    setClassName(TERMUX_PACKAGE, RUN_COMMAND_SERVICE)
                    putExtra(EXTRA_PATH, TERMUX_SH)
                    putExtra(EXTRA_ARGUMENTS, (listOf("-c", script, "agent") + args).toTypedArray())
                    putExtra(EXTRA_WORKDIR, TERMUX_HOME)
                    putExtra(EXTRA_BACKGROUND, true)
                    putExtra(EXTRA_PENDING_INTENT, pendingIntent)
                }
                try {
                    context.startForegroundService(intent)
                } catch (e: Exception) {
                    runCatching { context.unregisterReceiver(receiver) }
                    if (cont.isActive) {
                        cont.resume(
                            TermuxOutput("", "", null, "No se pudo enviar RUN_COMMAND: ${e.javaClass.simpleName}: ${e.message}")
                        )
                    }
                }
            }
        } ?: TermuxOutput(
            "", "", null,
            "Timeout (${timeoutMs / 1000}s) esperando respuesta de Termux. ¿Está activado allow-external-apps=true en ~/.termux/termux.properties?"
        )
    }

    /** Comando libre en Termux. */
    suspend fun runCommand(command: String): ToolResult {
        val start = System.currentTimeMillis()
        val out = runScript(command)
        val elapsed = System.currentTimeMillis() - start
        if (out.error != null) {
            return ToolResult(Backend.TERMUX, false, out.error, out.exitCode,
                PostCheck(false, "Sin ejecución verificable"), elapsed)
        }
        val text = buildString {
            append(out.stdout.ifBlank { "(sin stdout)" })
            if (out.stderr.isNotBlank()) append("\n[stderr]\n").append(out.stderr)
        }
        return ToolResult(Backend.TERMUX, out.ok, text.trim(), out.exitCode,
            PostCheck(out.exitCode == 0, "exitCode real devuelto por Termux = ${out.exitCode}"), elapsed)
    }

    suspend fun createFile(name: String, content: String): ToolResult {
        val start = System.currentTimeMillis()
        if (!FILE_NAME.matches(name)) {
            return ToolResult(Backend.TERMUX, false,
                "Nombre de archivo inválido: '$name' (usa solo letras, números, . _ -)")
        }
        val expected = content.toByteArray(Charsets.UTF_8).size
        val write = runScript(
            "mkdir -p \"\$1\" && printf '%s' \"\$2\" > \"\$1/\$3\"",
            listOf(AGENT_DIR, content, name)
        )
        if (!write.ok) {
            return ToolResult(Backend.TERMUX, false,
                write.error ?: "Fallo al escribir: ${write.stderr.ifBlank { "exitCode=${write.exitCode}" }}",
                write.exitCode, PostCheck(false, "No se escribió el archivo"),
                System.currentTimeMillis() - start)
        }
        // Post-check independiente: existencia + tamaño real con stat
        val check = runScript(
            "if [ -f \"\$1\" ]; then stat -c %s \"\$1\"; else echo MISSING; exit 3; fi",
            listOf("$AGENT_DIR/$name")
        )
        val size = check.stdout.trim().toLongOrNull()
        val passed = check.ok && size == expected.toLong()
        val detail = when {
            check.error != null -> "Post-check falló: ${check.error}"
            size == null -> "El archivo NO existe tras la escritura (exit=${check.exitCode})"
            passed -> "Existe y tamaño = $size bytes (esperado $expected)"
            else -> "Existe pero tamaño = $size bytes, esperado $expected"
        }
        return ToolResult(
            Backend.TERMUX, passed,
            "Archivo creado: $AGENT_DIR/$name",
            write.exitCode, PostCheck(passed, detail), System.currentTimeMillis() - start
        )
    }

    suspend fun readFile(name: String): ToolResult {
        val start = System.currentTimeMillis()
        if (!FILE_NAME.matches(name)) {
            return ToolResult(Backend.TERMUX, false, "Nombre de archivo inválido: '$name'")
        }
        val out = runScript(
            "if [ -f \"\$1\" ]; then stat -c %s \"\$1\"; cat \"\$1\"; else echo \"No existe: \$1\" >&2; exit 2; fi",
            listOf("$AGENT_DIR/$name")
        )
        val elapsed = System.currentTimeMillis() - start
        if (!out.ok) {
            return ToolResult(Backend.TERMUX, false,
                out.error ?: out.stderr.ifBlank { "exitCode=${out.exitCode}" }.trim(),
                out.exitCode, PostCheck(false, "El archivo no existe o no se pudo leer"), elapsed)
        }
        val nl = out.stdout.indexOf('\n')
        val sizeLine = if (nl >= 0) out.stdout.substring(0, nl) else out.stdout
        val body = if (nl >= 0) out.stdout.substring(nl + 1) else ""
        val size = sizeLine.trim().toLongOrNull()
        val read = body.toByteArray(Charsets.UTF_8).size.toLong()
        val passed = size != null && size == read
        return ToolResult(
            Backend.TERMUX, true,
            body.ifEmpty { "(archivo vacío)" },
            out.exitCode,
            PostCheck(passed, "stat = $size bytes, leídos = $read bytes"),
            elapsed
        )
    }

    suspend fun listFiles(): ToolResult {
        val start = System.currentTimeMillis()
        val out = runScript(
            "mkdir -p \"\$1\" && cd \"\$1\" && for f in *; do [ -f \"\$f\" ] && printf '%s\\t%s\\n' \"\$(stat -c %s \"\$f\")\" \"\$f\"; done; true",
            listOf(AGENT_DIR)
        )
        val elapsed = System.currentTimeMillis() - start
        if (!out.ok) {
            return ToolResult(Backend.TERMUX, false,
                out.error ?: out.stderr.ifBlank { "exitCode=${out.exitCode}" },
                out.exitCode, PostCheck(false, "No se pudo listar el directorio"), elapsed)
        }
        val entries = out.stdout.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            val size = parts.getOrNull(0)?.toLongOrNull()
            val fname = parts.getOrNull(1)
            if (size != null && fname != null) fname to size else null
        }
        val text = if (entries.isEmpty()) "$AGENT_DIR está vacío."
        else "$AGENT_DIR\n" + entries.joinToString("\n") { (n, s) -> "• $n  ($s bytes)" }
        return ToolResult(
            Backend.TERMUX, true, text, out.exitCode,
            PostCheck(true, "${entries.size} archivo(s) verificados con stat en Termux"),
            elapsed
        )
    }
}

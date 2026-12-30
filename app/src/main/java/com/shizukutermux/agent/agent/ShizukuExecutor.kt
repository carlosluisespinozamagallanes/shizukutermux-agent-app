package com.shizukutermux.agent.agent

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

/**
 * Ejecuta comandos shell reales. Orden de preferencia:
 *  1. `rish -c <cmd>` si `rish` está en el PATH.
 *  2. Binder de Shizuku (uid shell/root) si Shizuku está corriendo y concedió permiso.
 *  3. `sh -c <cmd>` como fallback (uid de esta app, SIN privilegios Shizuku; se indica claramente).
 */
class ShizukuExecutor(private val context: Context) {

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val PERMISSION_REQUEST_CODE = 4242
    }

    fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun isRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean = isRunning() && runCatching {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestPermission() {
        if (isRunning() && !hasPermission()) {
            runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
        }
    }

    /** Busca `rish` en el PATH real del proceso. */
    fun findRish(): String? = runCatching {
        val p = ProcessBuilder("sh", "-c", "command -v rish").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0 && out.isNotBlank()) out else null
    }.getOrNull()

    private fun newShizukuProcess(cmd: Array<String>): Process {
        // Shizuku.newProcess es privado en la API 13; se accede por reflexión (uso habitual).
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as Process
    }

    suspend fun execute(command: String, timeoutMs: Long = 60_000): ToolResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            if (command.isBlank()) {
                return@withContext ToolResult(Backend.SHIZUKU, false, "Comando vacío.")
            }
            val rish = findRish()
            val (mode, process) = try {
                when {
                    rish != null -> "rish -c ($rish)" to ProcessBuilder(rish, "-c", command).start()
                    hasPermission() -> "Shizuku binder (uid=${Shizuku.getUid()})" to
                        newShizukuProcess(arrayOf("sh", "-c", command))
                    else -> "sh -c (fallback: uid de la app, sin privilegios Shizuku)" to
                        ProcessBuilder("sh", "-c", command).start()
                }
            } catch (e: Exception) {
                val cause = (e.cause ?: e)
                return@withContext ToolResult(
                    Backend.SHIZUKU, false,
                    "No se pudo iniciar el proceso: ${cause.javaClass.simpleName}: ${cause.message}",
                    null, PostCheck(false, "Proceso no iniciado"),
                    System.currentTimeMillis() - start
                )
            }

            coroutineScope {
                val stdout = async { runCatching { process.inputStream.bufferedReader().readText() }.getOrDefault("") }
                val stderr = async { runCatching { process.errorStream.bufferedReader().readText() }.getOrDefault("") }
                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) process.destroy()
                val exit = if (finished) process.exitValue() else null
                val out = stdout.await()
                val err = stderr.await()
                val text = buildString {
                    append("[$mode]\n")
                    append(out.ifBlank { "(sin stdout)" })
                    if (err.isNotBlank()) append("\n[stderr]\n").append(err)
                }.trim()
                ToolResult(
                    backend = if (mode.startsWith("sh -c")) Backend.SYSTEM else Backend.SHIZUKU,
                    success = exit == 0,
                    output = text,
                    exitCode = exit,
                    postCheck = PostCheck(
                        exit == 0,
                        if (exit == null) "Timeout: proceso terminado a los ${timeoutMs / 1000}s"
                        else "exitCode real = $exit · modo: $mode"
                    ),
                    durationMs = System.currentTimeMillis() - start
                )
            }
        }
}

package com.shizukutermux.agent.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Conexión real a la Gmail REST API (https://gmail.googleapis.com) usando un
 * OAuth 2.0 Bearer token (scope gmail.readonly) configurado desde la UI.
 * Si no hay token, se informa honestamente: nunca se inventan correos.
 */
class GmailBridge(context: Context) {

    private val prefs = context.getSharedPreferences("gmail_bridge", Context.MODE_PRIVATE)

    var token: String?
        get() = prefs.getString("token", null)?.trim()?.takeIf { it.isNotEmpty() }
        set(value) {
            prefs.edit().putString("token", value?.trim()?.removePrefix("Bearer ")?.trim()).apply()
        }

    fun hasToken(): Boolean = token != null

    private data class HttpResponse(val code: Int, val body: String)

    private fun get(url: String, bearer: String): HttpResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Authorization", "Bearer $bearer")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            HttpResponse(code, stream?.bufferedReader()?.readText().orEmpty())
        } finally {
            conn.disconnect()
        }
    }

    private fun apiError(body: String): String = runCatching {
        JSONObject(body).getJSONObject("error").optString("message")
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: body.take(300)

    suspend fun listRecent(max: Int = 5): ToolResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val t = token ?: return@withContext ToolResult(
            Backend.GMAIL, false,
            "No estás autenticado en Gmail: no hay un OAuth Bearer token configurado, así que no puedo " +
                "leer tu correo (y no voy a inventar mensajes). Configura un token con scope " +
                "https://www.googleapis.com/auth/gmail.readonly desde el botón ⚙ de la barra superior.",
            postCheck = PostCheck(false, "Sin token: no se realizó ninguna petición a la API")
        )
        try {
            val base = "https://gmail.googleapis.com/gmail/v1/users/me"
            val profile = get("$base/profile", t)
            if (profile.code == 401 || profile.code == 403) {
                return@withContext ToolResult(
                    Backend.GMAIL, false,
                    "Gmail rechazó el token (HTTP ${profile.code}): ${apiError(profile.body)}\n" +
                        "Genera un token nuevo (los access tokens caducan ~1 h) y vuelve a configurarlo.",
                    profile.code, PostCheck(false, "Autenticación fallida HTTP ${profile.code}"),
                    System.currentTimeMillis() - start
                )
            }
            if (profile.code != 200) {
                return@withContext ToolResult(
                    Backend.GMAIL, false, "Error HTTP ${profile.code}: ${apiError(profile.body)}",
                    profile.code, PostCheck(false, "HTTP ${profile.code}"),
                    System.currentTimeMillis() - start
                )
            }
            val email = JSONObject(profile.body).optString("emailAddress")

            val list = get("$base/messages?maxResults=$max&labelIds=INBOX", t)
            if (list.code != 200) {
                return@withContext ToolResult(
                    Backend.GMAIL, false, "Error al listar mensajes HTTP ${list.code}: ${apiError(list.body)}",
                    list.code, PostCheck(false, "HTTP ${list.code}"), System.currentTimeMillis() - start
                )
            }
            val ids = JSONObject(list.body).optJSONArray("messages")
            if (ids == null || ids.length() == 0) {
                return@withContext ToolResult(
                    Backend.GMAIL, true, "Cuenta $email: la bandeja de entrada no tiene mensajes.",
                    200, PostCheck(true, "HTTP 200 · 0 mensajes"), System.currentTimeMillis() - start
                )
            }
            val sb = StringBuilder("Cuenta: $email\nÚltimos ${ids.length()} mensajes de INBOX:\n")
            var fetched = 0
            for (i in 0 until ids.length()) {
                val id = ids.getJSONObject(i).getString("id")
                val msg = get(
                    "$base/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date",
                    t
                )
                if (msg.code != 200) {
                    sb.append("\n• [$id] error HTTP ${msg.code}")
                    continue
                }
                val json = JSONObject(msg.body)
                val headers = json.optJSONObject("payload")?.optJSONArray("headers")
                val map = mutableMapOf<String, String>()
                if (headers != null) for (h in 0 until headers.length()) {
                    val o = headers.getJSONObject(h)
                    map[o.optString("name")] = o.optString("value")
                }
                fetched++
                sb.append("\n• ${map["Subject"].orEmpty().ifBlank { "(sin asunto)" }}")
                sb.append("\n  De: ${map["From"].orEmpty()}")
                sb.append("\n  ${map["Date"].orEmpty()}")
                val snippet = json.optString("snippet")
                if (snippet.isNotBlank()) sb.append("\n  ${snippet.take(140)}")
                sb.append('\n')
            }
            ToolResult(
                Backend.GMAIL, fetched > 0, sb.toString().trim(), 200,
                PostCheck(fetched == ids.length(), "HTTP 200 · $fetched/${ids.length()} mensajes recuperados de la API"),
                System.currentTimeMillis() - start
            )
        } catch (e: Exception) {
            ToolResult(
                Backend.GMAIL, false, "Error de red: ${e.javaClass.simpleName}: ${e.message}",
                null, PostCheck(false, "Sin respuesta de la API"), System.currentTimeMillis() - start
            )
        }
    }
}

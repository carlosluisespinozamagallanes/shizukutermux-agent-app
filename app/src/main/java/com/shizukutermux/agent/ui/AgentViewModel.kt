package com.shizukutermux.agent.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shizukutermux.agent.agent.Backend
import com.shizukutermux.agent.agent.BackendStatus
import com.shizukutermux.agent.agent.ChatMessage
import com.shizukutermux.agent.agent.GmailBridge
import com.shizukutermux.agent.agent.Role
import com.shizukutermux.agent.agent.ShizukuExecutor
import com.shizukutermux.agent.agent.TermuxExecutor
import com.shizukutermux.agent.agent.ToolResult
import com.shizukutermux.agent.agent.ToolRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

class AgentViewModel(app: Application) : AndroidViewModel(app) {

    val termux = TermuxExecutor(app)
    val shizuku = ShizukuExecutor(app)
    val gmail = GmailBridge(app)
    private val router = ToolRouter(termux, shizuku, gmail)
    private val ids = AtomicLong(0)

    private val _messages = MutableStateFlow(
        listOf(ChatMessage(ids.incrementAndGet(), Role.AGENT, "Hola, soy ShizukuTermux Agent.",
            ToolResult(Backend.SYSTEM, true, router.helpText)))
    )
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow(BackendStatus())
    val status: StateFlow<BackendStatus> = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        viewModelScope.launch {
            while (isActive) {
                refreshStatus()
                delay(2_000)
            }
        }
    }

    suspend fun refreshStatus() {
        val s = withContext(Dispatchers.IO) {
            BackendStatus(
                termuxInstalled = termux.isInstalled(),
                termuxPermission = termux.hasPermission(),
                shizukuInstalled = shizuku.isInstalled(),
                shizukuRunning = shizuku.isRunning(),
                shizukuPermission = shizuku.hasPermission(),
                rishPath = shizuku.findRish(),
                gmailToken = gmail.hasToken()
            )
        }
        _status.value = s
    }

    fun send(text: String) {
        if (text.isBlank() || _busy.value) return
        _messages.update { it + ChatMessage(ids.incrementAndGet(), Role.USER, text.trim()) }
        _busy.value = true
        viewModelScope.launch {
            val result = try {
                router.route(text)
            } catch (e: Exception) {
                ToolResult(Backend.SYSTEM, false, "Excepción: ${e.javaClass.simpleName}: ${e.message}")
            }
            _messages.update { it + ChatMessage(ids.incrementAndGet(), Role.AGENT, "", result) }
            _busy.value = false
            refreshStatus()
        }
    }

    fun setGmailToken(token: String?) {
        gmail.token = token
        viewModelScope.launch { refreshStatus() }
    }

    fun requestShizukuPermission() {
        shizuku.requestPermission()
    }
}

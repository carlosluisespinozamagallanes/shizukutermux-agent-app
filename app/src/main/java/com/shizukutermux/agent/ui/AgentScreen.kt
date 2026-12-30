package com.shizukutermux.agent.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shizukutermux.agent.agent.Backend
import com.shizukutermux.agent.agent.BackendStatus
import com.shizukutermux.agent.agent.ChatMessage
import com.shizukutermux.agent.agent.Role
import com.shizukutermux.agent.agent.TermuxExecutor
import com.shizukutermux.agent.agent.ToolResult

private val quickActions = listOf(
    "Listar archivos" to "listar archivos",
    "Crear demo.txt" to "crear archivo demo.txt con Hola desde ShizukuTermux Agent",
    "Leer demo.txt" to "leer archivo demo.txt",
    "Ver mi Gmail" to "ver mi gmail",
    "sh id" to "sh id",
    "Modelo" to "sh getprop ro.product.model",
    "termux uname" to "termux uname -a",
    "Ayuda" to "ayuda"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(vm: AgentViewModel = viewModel()) {
    val messages by vm.messages.collectAsState()
    val status by vm.status.collectAsState()
    val busy by vm.busy.collectAsState()
    var input by remember { mutableStateOf("") }
    var showTokenDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val termuxPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("ShizukuTermux Agent", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { showTokenDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Configurar token de Gmail")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
        ) {
            StatusBar(
                status = status,
                onTermuxClick = {
                    if (status.termuxInstalled && !status.termuxPermission) {
                        termuxPermLauncher.launch(TermuxExecutor.RUN_COMMAND_PERMISSION)
                    }
                },
                onShizukuClick = { vm.requestShizukuPermission() },
                onGmailClick = { showTokenDialog = true }
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(quickActions) { (label, cmd) ->
                    AssistChip(onClick = { vm.send(cmd) }, label = { Text(label) }, enabled = !busy)
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { MessageBubble(it) }
                if (busy) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Ejecutando…", color = Color.Gray, fontSize = 13.sp)
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ej: crear archivo nota.txt con hola") },
                    maxLines = 4
                )
                IconButton(
                    onClick = { vm.send(input); input = "" },
                    enabled = input.isNotBlank() && !busy
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Enviar")
                }
            }
        }
    }

    if (showTokenDialog) {
        GmailTokenDialog(
            hasToken = status.gmailToken,
            onDismiss = { showTokenDialog = false },
            onSave = { vm.setGmailToken(it); showTokenDialog = false },
            onClear = { vm.setGmailToken(null); showTokenDialog = false }
        )
    }
}

@Composable
private fun StatusBar(
    status: BackendStatus,
    onTermuxClick: () -> Unit,
    onShizukuClick: () -> Unit,
    onGmailClick: () -> Unit
) {
    val termuxColor = when {
        !status.termuxInstalled -> StatusColors.Off
        !status.termuxPermission -> StatusColors.Warn
        else -> StatusColors.Ok
    }
    val termuxText = when {
        !status.termuxInstalled -> "No instalado"
        !status.termuxPermission -> "Sin permiso (toca)"
        else -> "Listo"
    }
    val shizukuColor = when {
        status.rishPath != null || status.shizukuPermission -> StatusColors.Ok
        status.shizukuInstalled -> StatusColors.Warn
        else -> StatusColors.Off
    }
    val shizukuText = when {
        status.rishPath != null -> "rish en PATH"
        status.shizukuPermission -> "Autorizado"
        status.shizukuRunning -> "Sin permiso (toca)"
        status.shizukuInstalled -> "No iniciado"
        else -> "No instalado"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StatusPill("Termux", termuxText, termuxColor, Modifier.weight(1f), onTermuxClick)
        StatusPill("Shizuku", shizukuText, shizukuColor, Modifier.weight(1f), onShizukuClick)
        StatusPill(
            "Gmail",
            if (status.gmailToken) "Token OK" else "Sin token",
            if (status.gmailToken) StatusColors.Ok else StatusColors.Off,
            Modifier.weight(1f), onGmailClick
        )
    }
}

@Composable
private fun StatusPill(
    title: String,
    subtitle: String,
    color: Color,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 10.sp, color = Color.Gray, maxLines = 1)
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage) {
    val isUser = msg.role == Role.USER
    Box(Modifier.fillMaxWidth(), contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 14.dp, topEnd = 14.dp,
                bottomStart = if (isUser) 14.dp else 2.dp,
                bottomEnd = if (isUser) 2.dp else 14.dp
            ),
            color = if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 340.dp)
        ) {
            Column(Modifier.padding(10.dp)) {
                if (msg.text.isNotBlank()) Text(msg.text, fontSize = 14.sp)
                msg.result?.let { ResultContent(it) }
            }
        }
    }
}

@Composable
private fun ResultContent(r: ToolResult) {
    val backendColor = when (r.backend) {
        Backend.TERMUX -> Color(0xFF7CDFA0)
        Backend.SHIZUKU -> Color(0xFF8AB4F8)
        Backend.GMAIL -> Color(0xFFFF8A80)
        Backend.SYSTEM -> Color(0xFFB0B7C3)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            r.backend.name,
            color = backendColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(backendColor.copy(alpha = 0.15f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            buildString {
                append(if (r.success) "OK" else "ERROR")
                r.exitCode?.let { append(" · code $it") }
                if (r.durationMs > 0) append(" · ${r.durationMs} ms")
            },
            fontSize = 11.sp,
            color = if (r.success) StatusColors.Ok else StatusColors.Off
        )
    }
    Spacer(Modifier.size(6.dp))
    SelectionContainer {
        Text(r.output, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)
    }
    r.postCheck?.let { pc ->
        Spacer(Modifier.size(6.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background((if (pc.passed) StatusColors.Ok else StatusColors.Off).copy(alpha = 0.12f))
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                (if (pc.passed) "✔ Post-check: " else "✘ Post-check: ") + pc.detail,
                fontSize = 11.sp,
                color = if (pc.passed) StatusColors.Ok else StatusColors.Off
            )
        }
    }
}

@Composable
private fun GmailTokenDialog(
    hasToken: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Token OAuth de Gmail") },
        text = {
            Column {
                Text(
                    "Pega un access token OAuth 2.0 (Bearer) con scope gmail.readonly. " +
                        "Puedes obtenerlo en OAuth 2.0 Playground. Caduca aprox. en 1 hora.",
                    fontSize = 13.sp
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    if (hasToken) "Estado: token configurado" else "Estado: sin token",
                    fontSize = 12.sp,
                    color = if (hasToken) StatusColors.Ok else StatusColors.Off
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("ya29....") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value) }, enabled = value.isNotBlank()) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (hasToken) TextButton(onClick = onClear) { Text("Borrar") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        }
    )
}

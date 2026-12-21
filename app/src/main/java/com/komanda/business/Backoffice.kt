package com.komanda.business

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun StaffGate(verify: suspend (String, String) -> Boolean, onVerified: () -> Unit, onBack: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onBack, title = { Text("Acceder al backoffice") }, text = {
        Column {
            OutlinedTextField(email, { email = it }, label = { Text("Correo del personal") }, singleLine = true)
            OutlinedTextField(password, { password = it }, label = { Text("Contraseña") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            error?.let { Text(it) }
        }
    }, confirmButton = {
        Button(enabled = !busy && email.isNotBlank() && password.isNotEmpty(), onClick = {
            busy = true
            scope.launch {
                try {
                    if (verify(email.trim(), password)) onVerified()
                    else error = "No se autorizó el acceso a este local."
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: java.io.IOException) {
                    error = "No se pudo conectar con el servidor."
                } finally {
                    busy = false
                }
            }
        }) { Text("Entrar") }
    }, dismissButton = { TextButton(onClick = onBack) { Text("Volver") } })
}

@Composable
internal fun Backoffice(tenant: String, server: String, onServerChange: (String) -> Unit,
                       onPrinters: () -> Unit, onLogout: () -> Unit, onBack: () -> Unit) {
    var url by remember(server) { mutableStateOf(server) }
    val parsed = url.trim().toHttpUrlOrNull()
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Backoffice · $tenant", style = MaterialTheme.typography.headlineMedium)
            (LocalContext.current.applicationContext as? PosUpdates)?.let {
                Text("Komanda POS ${BuildConfig.VERSION_NAME} · ${it.status}")
            }
            Button(onClick = onPrinters) { Text("Configurar impresoras") }
            OutlinedTextField(url, { url = it }, label = { Text("Servidor") }, singleLine = true)
            Button(enabled = parsed != null && (parsed.isHttps || BuildConfig.DEBUG) &&
                parsed.username.isEmpty() && parsed.password.isEmpty() && parsed.encodedPath == "/" &&
                parsed.query == null && parsed.fragment == null && url.trimEnd('/') != server.trimEnd('/'),
                onClick = { onServerChange(url.trim()) }) { Text("Cambiar servidor y cerrar sesión") }
            Button(onClick = onLogout) { Text("Salir de la cuenta") }
            TextButton(onClick = onBack) { Text("Volver a pedidos") }
        }
    }
}

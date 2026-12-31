package com.komanda.business

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.komanda.business.core.auth.BackofficeAccess
import com.komanda.business.features.catalog.ui.ProductsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun BackofficeFlow(
    tenant: String,
    server: String,
    verify: suspend (String, String) -> BackofficeAccess?,
    onServerChange: (String) -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    lastInteraction: () -> Long = { 0L },
    printers: @Composable (() -> Unit) -> Unit
) {
    var access by remember { mutableStateOf<BackofficeAccess?>(null) }
    var section by remember { mutableStateOf<Section?>(null) }
    LaunchedEffect(Unit) {
        try {
            awaitCancellation()
        } finally {
            access?.close?.invoke()
        }
    }
    val session = access
    if (session == null) {
        StaffGate(verify, onVerified = { access = it }, onBack = onBack)
        return
    }
    val backToSettings = { section = null }
    BackHandler(section != null, onBack = backToSettings)
    val editor = session.products
    var edits by remember { mutableIntStateOf(0) }
    if (editor != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onBack() }
        LaunchedEffect(lastInteraction(), edits) {
            delay(10 * 60_000L)
            onBack()
        }
    }
    when {
        section == Section.Printers -> printers(backToSettings)
        section == Section.Products && editor != null -> ProductsScreen(
            editor, onBack = backToSettings, onEdit = { edits++ }
        )
        else -> Backoffice(
            tenant, server, onServerChange,
            onPrinters = { section = Section.Printers },
            onLogout = onLogout,
            onBack = onBack,
            onProducts = if (editor != null) ({ section = Section.Products }) else null
        )
    }
}

private enum class Section { Products, Printers }

@Composable
private fun StaffGate(
    verify: suspend (String, String) -> BackofficeAccess?,
    onVerified: (BackofficeAccess) -> Unit,
    onBack: () -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onBack, title = { Text("Acceder al backoffice") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                enabled = !busy,
                label = { Text("Usuario o correo del personal") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next
                )
            )
            OutlinedTextField(password, { password = it }, enabled = !busy, label = { Text("Contraseña") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            error?.let { Text(it) }
        }
    }, confirmButton = {
        Button(enabled = !busy && email.isNotBlank() && password.isNotEmpty(), onClick = {
            if (busy) return@Button
            busy = true
            error = null
            scope.launch {
                try {
                    val access = verify(email.trim(), password)
                    if (access != null) onVerified(access)
                    else error = "No se autorizó el acceso a este local."
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: java.io.IOException) {
                    error = "No se pudo conectar con el servidor."
                } catch (_: Exception) {
                    error = "No se pudo verificar el acceso al backoffice."
                } finally {
                    busy = false
                }
            }
        }) { Text("Entrar") }
    }, dismissButton = { TextButton(onClick = onBack) { Text("Volver") } })
}

@Composable
internal fun Backoffice(tenant: String, server: String, onServerChange: (String) -> Unit,
                       onPrinters: () -> Unit, onLogout: () -> Unit, onBack: () -> Unit,
                       onProducts: (() -> Unit)?) {
    var url by remember(server) { mutableStateOf(server) }
    val parsed = url.trim().toHttpUrlOrNull()
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Backoffice · $tenant", style = MaterialTheme.typography.headlineMedium)
            (LocalContext.current.applicationContext as? PosUpdates)?.let {
                Text("Komanda POS ${BuildConfig.VERSION_NAME} · ${it.status}")
            }
            if (onProducts != null) {
                Button(onClick = onProducts) { Text("Productos") }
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

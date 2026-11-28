package com.komanda.business.features.tv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.komanda.business.features.projector.ProjectorConfigStore
import com.komanda.business.features.projector.ProjectorDisplayController
import kotlinx.coroutines.launch

@Composable
fun TvMenuSettingsScreen(
    manager: TvMenuManager,
    configStore: ProjectorConfigStore,
    displayController: ProjectorDisplayController,
    onBack: () -> Unit
) {
    val config by configStore.config.collectAsState()
    val displays by displayController.connectedDisplays.collectAsState()
    val presenting by displayController.isPresentingExternal.collectAsState()
    val state by manager.state.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { displayController.refreshDisplays() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("Volver al POS") }
        Text("Menú TV", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Conectá la TV por HDMI y seleccioná su pantalla. Podés seguir vendiendo en el POS.",
            style = MaterialTheme.typography.bodyLarge
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Mostrar menú en la TV", style = MaterialTheme.typography.titleMedium)
                Text(if (presenting) "TV activa" else "Sin transmisión activa")
            }
            Switch(
                checked = config.autoProjectOnExternalDisplay,
                onCheckedChange = {
                    configStore.setAutoProject(it)
                    displayController.refreshDisplays()
                }
            )
        }
        Text("Pantalla de destino", style = MaterialTheme.typography.titleLarge)
        Text(
            "Si aparece como “Pantalla HDMI”, elegila acá. No selecciones la pantalla trasera del Telpo.",
            fontSize = 16.sp
        )
        if (displays.isEmpty()) {
            Text("No hay pantallas conectadas. Revisá el cable HDMI y la entrada elegida en la TV.")
        }
        if (config.tvDisplayUniqueId != null && displays.none { it.uniqueId == config.tvDisplayUniqueId }) {
            Text("La TV seleccionada está desconectada. El menú volverá cuando la conectes.")
        }
        displays.forEach { display ->
            OutlinedButton(
                onClick = {
                    configStore.selectTvDisplay(display.uniqueId)
                    displayController.refreshDisplays()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "${if (config.tvDisplayUniqueId == display.uniqueId) "Seleccionada · " else ""}" +
                        "${display.name} · ${display.width} × ${display.height}"
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedButton(onClick = { displayController.refreshDisplays() }) {
                Text("Detectar pantallas")
            }
            TextButton(onClick = {
                configStore.selectTvDisplay(null)
                displayController.refreshDisplays()
            }) { Text("Selección automática") }
        }
        Text(
            "${state.items.size} productos disponibles · Imágenes 10 s · Videos completos sin sonido",
            style = MaterialTheme.typography.bodyMedium
        )
        if (state.refreshFailed) {
            Text(
                if (state.items.isNotEmpty()) "Sin conexión. Se conserva el último menú cargado."
                else "No se pudo cargar el catálogo. Revisá la conexión e intentá actualizar."
            )
        }
        OutlinedButton(
            enabled = !refreshing,
            onClick = {
                scope.launch {
                    refreshing = true
                    try { manager.refresh() } finally { refreshing = false }
                }
            }
        ) { Text(if (refreshing) "Actualizando…" else "Actualizar catálogo") }
        Text("Vista previa de imágenes", style = MaterialTheme.typography.titleLarge)
        Text("Los videos se reproducen solo en la TV para no cargar dos reproductores en el POS.")
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            TvMenuScreen(manager, playVideos = false)
        }
    }
}

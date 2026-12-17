package com.komanda.business.features.orders.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.komanda.business.features.orders.OrderAction
import com.komanda.business.features.orders.OrderActions
import com.komanda.business.ui.theme.Zinc100
import com.komanda.business.ui.theme.Zinc800

@Composable
internal fun rememberOrderActions(): OrderActions {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember {
        OrderActions(scope) { label ->
            Toast.makeText(context, "No se pudo confirmar: $label. Revisá el pedido.", Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
internal fun OrderActionHost(content: @Composable (OrderActions) -> Unit) {
    val queue = rememberOrderActions()
    Column {
        Box(Modifier.weight(1f)) { content(queue) }
        if (queue.actions.isNotEmpty()) {
            Surface(color = Zinc800) {
                LazyColumn(Modifier.navigationBarsPadding().heightIn(max = 200.dp)) {
                    items(queue.actions, key = { it.id }) { action ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(action.label, Modifier.weight(1f), color = Zinc100, fontWeight = FontWeight.SemiBold)
                            if (action.seconds > 0) UndoControls(action)
                            else Text("Procesando…", color = Zinc100)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun UndoControls(action: OrderAction) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { action.confirm() }) { Text("Confirmar ahora") }
        Button(onClick = { action.undo() }) {
            Text("Deshacer (${action.seconds} s)", fontWeight = FontWeight.Bold)
        }
    }
}

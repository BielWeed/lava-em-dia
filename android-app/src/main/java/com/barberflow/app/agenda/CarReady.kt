package com.barberflow.app.agenda

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.barberflow.app.screens.ScreenHost
import com.barberflow.app.ui.FeedbackNotice

/** Abre o WhatsApp com "seu carro está pronto" escrito; quem toca em enviar é o dono. */
@Composable
internal fun CarReadyButton(clientName: String, phone: String, car: String, host: ScreenHost) {
    val context = LocalContext.current
    Button(
        enabled = !host.busy,
        onClick = {
            if (!openCarReady(context, phone, carReadyMessage(clientName, car))) {
                host.execute { throw FeedbackNotice("Não achei o WhatsApp neste celular.") }
            }
        },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text("Avisar que está pronto", style = MaterialTheme.typography.titleMedium) }
}

@Composable
internal fun CarInWashCard(title: String, details: String, onOpen: () -> Unit, action: @Composable () -> Unit) = Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action()
    }
}

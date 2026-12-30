package com.barberflow.app.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.barberflow.app.agenda.AgendaSectionLabel
import com.barberflow.app.agenda.openCarReady
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.today.RoundGroup
import com.barberflow.app.today.RoundStop
import com.barberflow.app.ui.FeedbackNotice
import com.barberflow.app.ui.finishDespiteRotation
import com.barberflow.app.ui.theme.BarberColors

/** Abre o endereço no aplicativo de mapa; sem um, tenta o mapa no navegador. Falso quando o celular não abre nenhum. */
internal fun openMap(context: Context, address: String): Boolean {
    val query = Uri.encode(address)
    for (target in listOf("geo:0,0?q=$query", "https://www.google.com/maps/search/?api=1&query=$query")) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: ActivityNotFoundException) {
            // Tenta o próximo.
        }
    }
    return false
}

/** A seção "Buscar e entregar" da tela Hoje, uma saída depois da outra. Sem saída hoje, não ocupa lugar nenhum. */
internal fun LazyListScope.roundsSection(groups: List<RoundGroup>, db: AppDatabase, host: ScreenHost, now: () -> Long) {
    if (groups.isEmpty()) return
    item(key = "rounds-header") {
        Text(
            "Buscar e entregar",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 8.dp).semantics { heading() },
        )
    }
    groups.forEach { group ->
        val groupKey = "rounds-${group.pickup}-${group.atEpochMs}-${group.title}"
        item(key = groupKey) {
            AgendaSectionLabel(group.title, modifier = Modifier.padding(top = 4.dp))
        }
        group.stops.forEach { stop ->
            item(key = "$groupKey-${stop.appointmentId}") { RoundStopCard(stop, db, host, now) }
        }
    }
}

@Composable
private fun RoundStopCard(stop: RoundStop, db: AppDatabase, host: ScreenHost, now: () -> Long) {
    val context = LocalContext.current
    val send: () -> Unit = {
        if (!openCarReady(context, stop.phone, stop.message)) {
            host.execute { throw FeedbackNotice("Não achei o WhatsApp neste celular.") }
        } else {
            val openedAt = now()
            host.execute {
                finishDespiteRotation {
                    if (stop.pickup) db.dao().markPickupNotice(stop.appointmentId, openedAt)
                    else db.dao().markDeliveryNotice(stop.appointmentId, openedAt)
                }
                ""
            }
        }
    }
    val action = when {
        stop.noticeLabel != null -> "Avisar de novo"
        stop.pickup -> "Estou indo buscar"
        else -> "Estou levando"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (stop.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { host.onOpenAppointment(stop.appointmentId) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    Text(stop.clientName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    RoundTag(stop.pickup)
                }
                if (stop.car.isNotBlank()) {
                    Text(stop.car, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stop.address, style = MaterialTheme.typography.bodyMedium)
            }
            stop.noticeLabel?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = BarberColors.OkText) }
            if (stop.overdue) {
                Text("Passou do horário sem aviso.", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val main = Modifier.weight(1f).heightIn(min = 56.dp)
                val label: @Composable () -> Unit = {
                    Text(action, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
                if (stop.noticeLabel == null) {
                    Button(onClick = send, enabled = !host.busy, shape = MaterialTheme.shapes.medium, modifier = main) { label() }
                } else {
                    FilledTonalButton(onClick = send, enabled = !host.busy, shape = MaterialTheme.shapes.medium, modifier = main) { label() }
                }
                OutlinedButton(
                    onClick = {
                        if (!openMap(context, stop.address)) {
                            host.execute { throw FeedbackNotice("Não achei um aplicativo de mapa neste celular.") }
                        }
                    },
                    enabled = !host.busy,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Mapa", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
            }
        }
    }
}

@Composable
private fun RoundTag(pickup: Boolean) = Surface(
    shape = MaterialTheme.shapes.small,
    color = if (pickup) MaterialTheme.colorScheme.primaryContainer else BarberColors.Ok.copy(alpha = 0.15f),
) {
    Text(
        if (pickup) "Buscar" else "Entregar",
        style = MaterialTheme.typography.labelMedium,
        color = if (pickup) MaterialTheme.colorScheme.onPrimaryContainer else BarberColors.OkText,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

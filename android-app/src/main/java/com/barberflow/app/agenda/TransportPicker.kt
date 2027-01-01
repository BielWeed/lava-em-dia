package com.barberflow.app.agenda

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.barberflow.app.conversation.MAX_ADDRESS_LENGTH
import com.barberflow.app.messaging.cutAtGrapheme

/**
 * "Como o carro vem e volta": o tipo, os horários de busca e de entrega que servem e, quando [address] não é nulo, o endereço.
 * Com rodada cheia o aviso fica em vermelho e o dono marca assim mesmo; sem horário que sirva, a tela diz e não deixa salvar.
 */
@Composable
internal fun TransportSection(
    offered: List<Transport>,
    selection: RoundSelection,
    washChosen: Boolean,
    warning: String?,
    enabled: Boolean,
    onSelectTransport: (Transport) -> Unit,
    onSelectPickup: (Int) -> Unit,
    onSelectDelivery: (Int) -> Unit,
    modifier: Modifier = Modifier,
    address: String? = null,
    onAddressChange: (String) -> Unit = {},
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AgendaSectionLabel("Como o carro vem e volta")
        ChipFlow(offered, { transportLabel(it) }, { it == selection.transport }, enabled, onSelectTransport)
        if (selection.transport != Transport.OWN) {
            if (!washChosen) {
                Text(
                    "Escolha a hora da lavagem para ver os horários.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                if (selection.pickups.isNotEmpty()) {
                    AgendaSectionLabel("Busca")
                    ChipFlow(selection.pickups, { it.label }, { it == selection.pickup }, enabled) { onSelectPickup(it.minute) }
                }
                if (selection.deliveries.isNotEmpty()) {
                    AgendaSectionLabel("Entrega")
                    ChipFlow(selection.deliveries, { it.label }, { it == selection.delivery }, enabled) { onSelectDelivery(it.minute) }
                }
                selection.missingMessage()?.let { RoundNotice(it) }
                warning?.let { RoundNotice("$it Você pode marcar assim mesmo.") }
            }
            if (address != null) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { onAddressChange(cutAtGrapheme(it.replace('\n', ' '), MAX_ADDRESS_LENGTH)) },
                    readOnly = !enabled,
                    label = { Text("Endereço") },
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipFlow(items: List<T>, label: (T) -> String, selected: (T) -> Boolean, enabled: Boolean, onSelect: (T) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            SelectableChip(
                label = label(item),
                selected = selected(item),
                enabled = enabled,
                showCheckWhenSelected = false,
                maxLines = Int.MAX_VALUE,
                onClick = { if (enabled) onSelect(item) },
            )
        }
    }
}

@Composable
private fun RoundNotice(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

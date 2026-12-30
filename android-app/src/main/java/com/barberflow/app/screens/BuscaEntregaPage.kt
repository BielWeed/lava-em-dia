package com.barberflow.app.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.barberflow.app.agenda.AgendaTimePickerDialog
import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.SelectableChip
import com.barberflow.app.agenda.formatMinute
import com.barberflow.app.agenda.parseDistricts
import com.barberflow.app.barbearia.formatDaysCompact
import com.barberflow.app.barbearia.formatPriceInput
import com.barberflow.app.barbearia.formatPriceReais
import com.barberflow.app.barbearia.parsePriceCents
import com.barberflow.app.conversation.isBay
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.LocalConversationSettings
import com.barberflow.app.ui.finishDespiteRotation
import com.barberflow.app.ui.shell.ScreenColumn
import com.barberflow.app.ui.shell.SubHeader
import com.barberflow.app.ui.updateScreenAfterSave
import java.time.LocalTime

private val FIRST_PICKUP = Round(8 * 60, 1)
private val FIRST_DELIVERY = Round(17 * 60, 1)
private val WEEKDAYS = listOf("Seg", "Ter", "Qua", "Qui", "Sex", "Sáb", "Dom")

private const val DIALOG_TRIP = "tempo"
private const val DIALOG_PRICE = "preco"
private const val DIALOG_DAYS = "dias"
private const val DIALOG_DISTRICTS = "bairros"
private const val NEW_ROUND = -1

/**
 * O que está na tela antes de salvar. As duas chaves são o liga/desliga de cada lista; com as duas desligadas os horários ficam
 * guardados para religar.
 */
internal data class RoundsDraft(val pickupOn: Boolean, val deliveryOn: Boolean, val settings: RoundSettings) {
    fun withPickup(on: Boolean): RoundsDraft = copy(
        pickupOn = on,
        settings = if (on && settings.pickups.isEmpty()) settings.copy(pickups = listOf(FIRST_PICKUP)) else settings,
    )

    fun withDelivery(on: Boolean): RoundsDraft = copy(
        deliveryOn = on,
        settings = if (on && settings.deliveries.isEmpty()) settings.copy(deliveries = listOf(FIRST_DELIVERY)) else settings,
    )

    /** O que vai para o banco: com uma lista só ligada, a outra vai vazia. */
    fun toSettings(): RoundSettings = settings.copy(
        enabled = pickupOn || deliveryOn,
        pickups = if (pickupOn || !deliveryOn) settings.pickups else emptyList(),
        deliveries = if (deliveryOn || !pickupOn) settings.deliveries else emptyList(),
    )

    /** O que impede salvar; desligado sempre pode. */
    fun problem(): String? = toSettings().takeIf { it.enabled }?.problem()?.message
}

internal fun roundsDraft(stored: RoundSettings, configured: Boolean, bays: Int): RoundsDraft = RoundsDraft(
    pickupOn = stored.offersPickup,
    deliveryOn = stored.offersDelivery,
    // Só na primeira vez: quem tem uma vaga só costuma ser quem sai para buscar.
    settings = if (configured) stored else stored.copy(stopWashing = bays <= 1),
)

private fun RoundsDraft.save(): String = "${if (pickupOn) 1 else 0}${if (deliveryOn) 1 else 0}${settings.copy(enabled = false).encode()}"

private fun restoreDraft(saved: String): RoundsDraft? =
    if (saved.length < 2) null else RoundsDraft(saved[0] == '1', saved[1] == '1', RoundSettings.decode(saved.substring(2)))

/** "Busco às 08:00 · entrego às 17:00", ou "Desligado". */
internal fun roundsSummary(settings: RoundSettings): String {
    fun hours(rounds: List<Round>) = rounds.sortedBy { it.minute }.map { formatMinute(it.minute) }.let { list ->
        if (list.size <= 1) list.joinToString("") else list.dropLast(1).joinToString(", ") + " e " + list.last()
    }
    val parts = listOfNotNull(
        if (settings.offersPickup) "busco às ${hours(settings.pickups)}" else null,
        if (settings.offersDelivery) "entrego às ${hours(settings.deliveries)}" else null,
    )
    return if (parts.isEmpty()) "Desligado" else parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
}

internal fun tripLabel(minutes: Int): String = when (minutes) {
    60 -> "1 hora"
    90 -> "1h30"
    120 -> "2 horas"
    else -> "$minutes min"
}

internal fun tripPriceLabel(cents: Long): String = if (cents <= 0L) "Grátis" else formatPriceReais(cents)

/** Vazio = grátis; nulo = não dá para usar esse valor. */
internal fun parseTripPrice(raw: String): Long? =
    if (raw.isBlank()) 0L else parsePriceCents(raw)?.takeIf { it <= RoundSettings.MAX_PRICE_CENTS }

/** Lava-jato › Atendimento › Busca e entrega. */
@Composable
internal fun BuscaEntregaPage(db: AppDatabase, data: AppData, host: ScreenHost, back: () -> Unit) {
    var first by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    // Diálogo aberto; vazio = nenhum. "buscar:0" muda a hora da primeira linha, "buscar:-1" acrescenta.
    var dialog by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var typedError by rememberSaveable { mutableStateOf<String?>(null) }
    val preferences by remember(db) { db.dao().conversationPreferencesFlow() }.collectAsState(initial = null)
    val bays = data.professionals.count { it.active && isBay(it.id) }
    LaunchedEffect(data.roundsLoaded, data.professionalsLoaded) {
        if (saved.isEmpty() && data.roundsLoaded && data.professionalsLoaded) {
            first = roundsDraft(data.rounds, data.roundsConfigured, bays).save()
            saved = first
        }
    }
    val draft = remember(saved) { restoreDraft(saved) }
    fun change(next: RoundsDraft) {
        saved = next.save()
        error = null
    }
    val leave: () -> Unit = { if (saved != first) { asking = true } else { back() } }
    BackHandler(enabled = !host.busy) { leave() }
    Column(Modifier.fillMaxSize()) {
        SubHeader(title = "Busca e entrega", onBack = leave, backEnabled = !host.busy)
        if (draft == null) return@Column
        val settings = draft.settings
        ScreenColumn {
            if (preferences?.walkInOnly == true) {
                Text(
                    "Com \"Só por ordem de chegada\" ligado, o robô não oferece busca nem entrega.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            RoundListCard(
                title = "Buscar o carro",
                hint = "O robô oferece buscar no endereço do cliente.",
                on = draft.pickupOn,
                rounds = settings.pickups,
                enabled = !host.busy,
                onToggle = { change(draft.withPickup(it)) },
                onChange = { change(draft.copy(settings = settings.copy(pickups = it))) },
                onPickTime = { dialog = "buscar:$it" },
            )
            RoundListCard(
                title = "Entregar o carro",
                hint = "O robô oferece levar o carro pronto.",
                on = draft.deliveryOn,
                rounds = settings.deliveries,
                enabled = !host.busy,
                onToggle = { change(draft.withDelivery(it)) },
                onChange = { change(draft.copy(settings = settings.copy(deliveries = it))) },
                onPickTime = { dialog = "entregar:$it" },
            )
            CardBox {
                ValueRow("Tempo para ir e voltar", tripLabel(settings.tripMinutes), !host.busy) { dialog = DIALOG_TRIP }
                Line()
                SwitchRow("Paro de lavar quando saio", "Ligue se você trabalha sozinho.", settings.stopWashing, !host.busy) {
                    change(draft.copy(settings = settings.copy(stopWashing = it)))
                }
                Line()
                ValueRow("Preço de cada viagem", tripPriceLabel(settings.priceCents), !host.busy) {
                    typed = if (settings.priceCents > 0L) formatPriceInput(settings.priceCents) else ""
                    typedError = null
                    dialog = DIALOG_PRICE
                }
                Line()
                ValueRow("Dias", formatDaysCompact(settings.days).ifEmpty { "Nenhum" }, !host.busy) { dialog = DIALOG_DAYS }
                Line()
                OpenRow("Bairros", settings.districts.joinToString(", ").ifEmpty { "Toda a cidade" }, enabled = !host.busy) {
                    typed = settings.districts.joinToString(", ")
                    dialog = DIALOG_DISTRICTS
                }
            }
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            Button(
                enabled = !host.busy,
                onClick = {
                    error = draft.problem()
                    if (error == null) {
                        val next = draft.toSettings()
                        host.execute {
                            finishDespiteRotation { LocalConversationSettings(db).saveRounds(next) }
                            updateScreenAfterSave { back() }
                            if (next.enabled) "Busca e entrega salva." else "Busca e entrega desligada."
                        }
                    }
                },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Salvar", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (asking) DiscardDialog(onStay = { asking = false }, onLeave = { asking = false; back() })
    if (draft == null || dialog.isEmpty()) return
    val settings = draft.settings
    when (dialog) {
        DIALOG_TRIP -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Tempo para ir e voltar") },
            text = {
                ChoiceFlow {
                    RoundSettings.TRIP_OPTIONS.forEach { minutes ->
                        SelectableChip(
                            label = tripLabel(minutes),
                            selected = minutes == settings.tripMinutes,
                            showCheckWhenSelected = false,
                            onClick = {
                                change(draft.copy(settings = settings.copy(tripMinutes = minutes)))
                                dialog = ""
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Voltar") } },
        )
        DIALOG_DAYS -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Dias") },
            text = {
                ChoiceFlow {
                    WEEKDAYS.forEachIndexed { index, name ->
                        val day = index + 1
                        SelectableChip(
                            label = name,
                            selected = day in settings.days,
                            onClick = {
                                val days = if (day in settings.days) settings.days - day else settings.days + day
                                change(draft.copy(settings = settings.copy(days = days)))
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Pronto") } },
        )
        DIALOG_PRICE -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Preço de cada viagem") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it.take(10); typedError = null },
                        label = { Text("Preço") },
                        prefix = { Text("R$ ") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Hint("Deixe vazio para não cobrar.")
                    typedError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = parseTripPrice(typed)
                    if (cents == null) {
                        typedError = "Informe um valor de até ${formatPriceReais(RoundSettings.MAX_PRICE_CENTS)}."
                    } else {
                        change(draft.copy(settings = settings.copy(priceCents = cents)))
                        dialog = ""
                    }
                }) { Text("Pronto") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Voltar") } },
        )
        DIALOG_DISTRICTS -> AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text("Bairros") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it.take(1_200) },
                        label = { Text("Bairros, separados por vírgula") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Hint("Deixe vazio para atender a cidade toda.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    change(draft.copy(settings = settings.copy(districts = parseDistricts(typed))))
                    dialog = ""
                }) { Text("Pronto") }
            },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Voltar") } },
        )
        else -> {
            val pickup = dialog.startsWith("buscar:")
            val index = dialog.substringAfter(':').toIntOrNull() ?: NEW_ROUND
            val rounds = (if (pickup) settings.pickups else settings.deliveries).sortedBy { it.minute }
            val current = rounds.getOrNull(index)
            val suggested = current?.minute
                ?: rounds.lastOrNull()?.let { (it.minute + settings.tripMinutes).coerceAtMost(23 * 60) }
                ?: (if (pickup) FIRST_PICKUP else FIRST_DELIVERY).minute
            AgendaTimePickerDialog(
                initialTime = LocalTime.of(suggested / 60, suggested % 60),
                onDismiss = { dialog = "" },
                onSelect = { picked ->
                    val minute = picked.hour * 60 + picked.minute
                    val next = if (current == null) rounds + Round(minute, 1) else rounds.map { if (it == current) it.copy(minute = minute) else it }
                    val sorted = next.sortedBy { it.minute }
                    change(draft.copy(settings = if (pickup) settings.copy(pickups = sorted) else settings.copy(deliveries = sorted)))
                    dialog = ""
                },
                title = if (pickup) "Hora da busca" else "Hora da entrega",
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceFlow(content: @Composable () -> Unit) = FlowRow(
    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

/** A chave da lista e as linhas "hora + quantos carros". */
@Composable
private fun RoundListCard(
    title: String,
    hint: String,
    on: Boolean,
    rounds: List<Round>,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onChange: (List<Round>) -> Unit,
    onPickTime: (index: Int) -> Unit,
) = CardBox {
    SwitchRow(title, hint, on, enabled, onToggle)
    if (on) {
        val sorted = rounds.sortedBy { it.minute }
        sorted.forEachIndexed { index, round ->
            Line()
            val hour = formatMinute(round.minute)
            fun cars(count: Int) = onChange(sorted.mapIndexed { i, other -> if (i == index) other.copy(cars = count) else other })
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(enabled = enabled, onClickLabel = "Mudar a hora", role = Role.Button) { onPickTime(index) },
                    ) {
                        Text(hour, style = MaterialTheme.typography.titleMedium)
                        Hint("Carros neste horário")
                    }
                    if (sorted.size > 1) {
                        TextButton(
                            onClick = { onChange(sorted.filterIndexed { i, _ -> i != index }) },
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Tirar $hour") }
                    }
                }
                StepButton("−", "Menos carros às $hour", enabled && round.cars > 1) { cars(round.cars - 1) }
                Text(
                    "${round.cars}",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 28.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                StepButton("+", "Mais carros às $hour", enabled && round.cars < RoundSettings.MAX_CARS) { cars(round.cars + 1) }
            }
        }
        if (sorted.size < RoundSettings.MAX_ROUNDS) {
            Line()
            TextButton(
                onClick = { onPickTime(NEW_ROUND) },
                enabled = enabled,
                modifier = Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp),
            ) { Text("+ Outro horário", style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth()
        .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .padding(16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Hint(hint)
    }
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
}

@Composable
private fun ValueRow(title: String, value: String, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
    Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

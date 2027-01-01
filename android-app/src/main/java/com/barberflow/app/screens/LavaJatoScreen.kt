package com.barberflow.app.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.barberflow.app.TeamSchedulePanel
import com.barberflow.app.barbearia.DUPLICATE_SERVICE_NAME_MESSAGE
import com.barberflow.app.barbearia.formatPriceInput
import com.barberflow.app.barbearia.formatPriceReais
import com.barberflow.app.agenda.agendaNowEpochMs
import com.barberflow.app.barbearia.countFutureConfirmedAppointmentsForService
import com.barberflow.app.barbearia.countFutureFrozenPriceAppointmentsForService
import com.barberflow.app.barbearia.deactivateWithFutureAppointmentsMessage
import com.barberflow.app.barbearia.formatWorkingHoursSummary
import com.barberflow.app.barbearia.normalizeCatalogName
import com.barberflow.app.barbearia.parseDurationMinutes
import com.barberflow.app.barbearia.parsePriceCents
import com.barberflow.app.barbearia.servicePriceChangedWithFutureAppointmentsMessage
import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.bayId
import com.barberflow.app.conversation.isBay
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.LocalConversationSettings
import com.barberflow.app.data.CarsAlreadyBookedException
import com.barberflow.app.data.MAX_BAYS
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.ServiceEntity
import com.barberflow.app.data.SizePrice
import com.barberflow.app.ui.FeedbackNotice
import com.barberflow.app.ui.finishDespiteRotation
import com.barberflow.app.ui.updateScreenAfterSave
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import com.barberflow.app.ui.shell.BarbeariaSection
import com.barberflow.app.ui.shell.ScreenColumn
import com.barberflow.app.ui.shell.SubHeader
import com.barberflow.app.ui.shell.TabHeader

private val BOOKED_AT = DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm")
private const val PAGE_MAIN = ""
private const val PAGE_HOURS = "horarios"
private const val PAGE_NEW_WASH = "novo"
private const val PAGE_WASH_PREFIX = "servico:"
private const val PAGE_ROUNDS = "busca"

/** Um serviço como o dono vê: um nome e a tabela de preço por tamanho. */
internal data class WashCard(val name: String, val prices: List<SizePrice>) {
    val summary: String
        get() {
            val low = prices.minOf { it.priceCents }
            val high = prices.maxOf { it.priceCents }
            return if (low == high) formatPriceReais(low) else "De ${formatPriceReais(low)} a ${formatPriceReais(high)}"
        }
}

/** Junta as linhas ativas do mesmo serviço. Linha sem tamanho (cópia antiga) vale para todos. */
internal fun washCards(services: List<ServiceEntity>): List<WashCard> =
    services.filter { it.active }.groupBy { it.name }.map { (name, rows) ->
        WashCard(
            name,
            CarSize.entries.mapNotNull { size ->
                (rows.firstOrNull { it.carSize == size.code } ?: rows.firstOrNull { it.carSize.isEmpty() })
                    ?.let { SizePrice(size, it.priceCents, it.durationMinutes) }
            },
        )
    }.filter { it.prices.isNotEmpty() }

/** A linha da tabela como foi digitada. Preço vazio = não atende esse tamanho. */
internal data class SizeDraft(val price: String = "", val minutes: String = "")

/** O que falta na tabela, ou a lista pronta para gravar. */
internal fun readSizeDrafts(drafts: List<SizeDraft>): Pair<List<SizePrice>, String?> {
    val prices = mutableListOf<SizePrice>()
    CarSize.entries.forEachIndexed { index, size ->
        val draft = drafts[index]
        if (draft.price.isBlank()) return@forEachIndexed
        val cents = parsePriceCents(draft.price) ?: return prices to "Confira o preço de ${size.label} (ex.: 40 ou 40,50)."
        val minutes = parseDurationMinutes(draft.minutes) ?: return prices to "Informe quantos minutos leva em ${size.label}."
        prices += SizePrice(size, cents, minutes)
    }
    return prices to if (prices.isEmpty()) "Preencha o preço de pelo menos um tamanho." else null
}

/** O que salvar [prices] em [name] faz com os carros já marcados; vazio = nada. Lista de preços vazia = tirar o serviço. */
internal fun bookedCarsWarning(name: String, prices: List<SizePrice>, data: AppData, nowEpochMs: Long): String {
    val rows = data.services.filter { it.active && it.name == name }
    val (kept, leaving) = rows.partition { row -> prices.any { it.size.code == row.carSize } }
    val stuck = leaving.sumOf { countFutureConfirmedAppointmentsForService(it.id, data.appointments, nowEpochMs) }
    val oldPrice = kept.sumOf { row ->
        val new = prices.first { it.size.code == row.carSize }.priceCents
        if (new == row.priceCents) 0 else countFutureFrozenPriceAppointmentsForService(row.id, data.appointments, nowEpochMs, new)
    }
    return listOfNotNull(
        deactivateWithFutureAppointmentsMessage(stuck).takeIf { stuck > 0 },
        servicePriceChangedWithFutureAppointmentsMessage(oldPrice).takeIf { oldPrice > 0 },
    ).joinToString("\n\n")
}

/** Aba Lava-jato: serviços e preços, quantos carros ao mesmo tempo, dias e horários, busca e entrega e ordem de chegada. */
@Composable
internal fun LavaJatoScreen(db: AppDatabase, data: AppData, host: ScreenHost, section: BarbeariaSection, sectionRequest: Int) {
    var page by rememberSaveable { mutableStateOf(PAGE_MAIN) }
    var seenRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(sectionRequest) {
        if (sectionRequest != seenRequest) {
            seenRequest = sectionRequest
            page = PAGE_MAIN
        }
    }
    val cards = remember(data.services) { washCards(data.services) }
    when {
        page == PAGE_HOURS -> HoursPage(db, data, host) { page = PAGE_MAIN }
        page == PAGE_ROUNDS -> BuscaEntregaPage(db, data, host) { page = PAGE_MAIN }
        page == PAGE_NEW_WASH -> WashPage(db, data, host, cards, null) { page = PAGE_MAIN }
        page.startsWith(PAGE_WASH_PREFIX) -> {
            val card = cards.firstOrNull { it.name == page.removePrefix(PAGE_WASH_PREFIX) }
            if (card != null) WashPage(db, data, host, cards, card) { page = PAGE_MAIN }
            else LaunchedEffect(page, data.servicesLoaded) { if (data.servicesLoaded) page = PAGE_MAIN }
        }
        else -> MainPage(db, data, host, cards) { page = it }
    }
}

@Composable
private fun MainPage(db: AppDatabase, data: AppData, host: ScreenHost, cards: List<WashCard>, open: (String) -> Unit) {
    val preferences by remember(db) { db.dao().conversationPreferencesFlow() }.collectAsState(initial = null)
    val walkInOnly = preferences?.walkInOnly == true
    val bays = data.professionals.count { it.active && isBay(it.id) }.coerceAtLeast(1)
    ScreenColumn {
        TabHeader(overline = "Serviços e atendimento", title = "Lava-jato", onOpenInstalacao = host::openInstalacao)
        SectionTitle("Serviços e preços")
        if (cards.isEmpty()) {
            if (data.servicesLoaded) CardBox { Hint("Nenhum serviço ainda. Cadastre o primeiro, com o preço de cada tamanho de carro.", Modifier.padding(16.dp)) }
        } else {
            CardBox {
                cards.forEachIndexed { index, card ->
                    if (index > 0) Line()
                    OpenRow(card.name, card.summary, enabled = !host.busy) { open(PAGE_WASH_PREFIX + card.name) }
                }
            }
        }
        TextButton(onClick = { open(PAGE_NEW_WASH) }, enabled = !host.busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("+ Novo serviço", style = MaterialTheme.typography.labelLarge)
        }
        SectionTitle("Atendimento")
        CardBox {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Carros ao mesmo tempo", style = MaterialTheme.typography.titleMedium)
                    Hint("Quantos o robô pode marcar no mesmo horário.")
                }
                val change: (Int) -> Unit = { count ->
                    host.execute {
                        try {
                            finishDespiteRotation { PatioStore(db).setBayCount(count, System.currentTimeMillis()) }
                        } catch (booked: CarsAlreadyBookedException) {
                            val at = Instant.ofEpochMilli(booked.startsAtEpochMs).atZone(data.zone).format(BOOKED_AT)
                            throw FeedbackNotice("Não mudei: não consegui encaixar o carro marcado em $at. Remarque esse carro antes.")
                        }
                        if (count == 1) "O robô marca 1 carro por vez." else "O robô marca até $count carros ao mesmo tempo."
                    }
                }
                StepButton("−", "Diminuir", !host.busy && data.professionalsLoaded && bays > 1) { change(bays - 1) }
                Text(
                    "$bays",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 28.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                StepButton("+", "Aumentar", !host.busy && data.professionalsLoaded && bays < MAX_BAYS) { change(bays + 1) }
            }
            Line()
            OpenRow("Dias e horários", formatWorkingHoursSummary(bayId(1), data.workingHours), enabled = !host.busy) {
                host.execute {
                    finishDespiteRotation { PatioStore(db).ensureFirstBay() }
                    updateScreenAfterSave { open(PAGE_HOURS) }
                    ""
                }
            }
            Line()
            OpenRow("Busca e entrega", roundsSummary(data.rounds), enabled = !host.busy) { open(PAGE_ROUNDS) }
            Line()
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(value = walkInOnly, enabled = !host.busy, role = Role.Switch) { enabled ->
                        host.execute {
                            finishDespiteRotation { LocalConversationSettings(db).saveWalkInOnly(enabled) }
                            if (enabled) "O robô agora só informa preço e horário, sem marcar." else "O robô voltou a marcar horário."
                        }
                    }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Só por ordem de chegada", style = MaterialTheme.typography.titleMedium)
                    Hint("O robô informa preço e horário, sem marcar.")
                }
                Switch(checked = walkInOnly, onCheckedChange = null, enabled = !host.busy)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HoursPage(db: AppDatabase, data: AppData, host: ScreenHost, back: () -> Unit) {
    // Guardado ao girar: até o painel montar de novo, Voltar ainda precisa perguntar.
    var dirty by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val leave: () -> Unit = { if (dirty) { asking = true } else { back() } }
    BackHandler(enabled = !host.busy) { leave() }
    val bays = data.professionals.filter { it.id == bayId(1) }
    // "Apagar todos os dados" com esta página lembrada: sem a primeira vaga não haveria o que mostrar.
    LaunchedEffect(data.professionalsLoaded, bays.isEmpty()) {
        if (data.professionalsLoaded && bays.isEmpty()) {
            dirty = false
            try {
                PatioStore(db).ensureFirstBay()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                back()
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        SubHeader(title = "Dias e horários", onBack = leave, backEnabled = !host.busy)
        ScreenColumn {
            // As vagas são iguais: o painel edita a primeira, e a gravação copia para as outras.
            // Só monta com a vaga já lida do banco: montado antes (tela girada), ele trocava a vaga no mesmo quadro em que os
            // horários chegavam, concluía que o horário em edição tinha sumido e apagava o rascunho e a pergunta aberta.
            if (bays.isNotEmpty()) {
                TeamSchedulePanel(
                    db = db,
                    professionals = bays,
                    zone = data.zone,
                    busy = host.busy,
                    execute = host.execute,
                    initialProfessionalId = bayId(1),
                    onUnsavedChangesChange = { dirty = it },
                )
            }
        }
    }
    if (asking) DiscardDialog(onStay = { asking = false }, onLeave = { asking = false; back() })
}

@Composable
private fun WashPage(db: AppDatabase, data: AppData, host: ScreenHost, cards: List<WashCard>, card: WashCard?, back: () -> Unit) {
    val firstName = rememberSaveable { card?.name.orEmpty() }
    val firstRows = rememberSaveable {
        ArrayList(
            CarSize.entries.flatMap { size ->
                val price = card?.prices?.firstOrNull { it.size == size }
                listOf(price?.let { formatPriceInput(it.priceCents) }.orEmpty(), price?.minutes?.toString().orEmpty())
            },
        )
    }
    var name by rememberSaveable { mutableStateOf(firstName) }
    var rows by rememberSaveable { mutableStateOf(firstRows) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }
    val save: () -> Unit = {
        val clean = sanitizeCatalogName(name)
        val prices = readSizeDrafts(rows.chunked(2).map { SizeDraft(it[0], it[1]) }).first
        host.execute {
            finishDespiteRotation { PatioStore(db).saveWash(card?.name, clean, prices) }
            updateScreenAfterSave { back() }
            "Serviço salvo."
        }
    }
    val leave: () -> Unit = { if (name != firstName || rows != firstRows) { asking = true } else { back() } }
    fun edit(index: Int, value: String) {
        rows = ArrayList(rows).also { it[index] = value }
        error = null
    }
    BackHandler(enabled = !host.busy) { leave() }
    Column(Modifier.fillMaxSize()) {
        SubHeader(title = if (card == null) "Novo serviço" else firstName, onBack = leave, backEnabled = !host.busy)
        ScreenColumn {
            OutlinedTextField(
                value = name,
                onValueChange = { name = limitCatalogName(it); error = null },
                readOnly = host.busy,
                label = { Text("Nome") },
                placeholder = { Text("Lavagem completa") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            SectionTitle("Preço e tempo por tamanho")
            CarSize.entries.forEachIndexed { index, size ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(size.label, style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = rows[index * 2],
                            onValueChange = { edit(index * 2, it.take(12)) },
                            readOnly = host.busy,
                            label = { Text("Preço") },
                            prefix = { Text("R$ ") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Preço de ${size.label}" },
                        )
                        OutlinedTextField(
                            value = rows[index * 2 + 1],
                            onValueChange = { edit(index * 2 + 1, it.take(4)) },
                            readOnly = host.busy,
                            label = { Text("Minutos") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = if (index == CarSize.entries.lastIndex) ImeAction.Done else ImeAction.Next,
                            ),
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Minutos de ${size.label}" },
                        )
                    }
                }
            }
            Hint("Deixe o preço vazio no tamanho que você não atende.")
            error?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
            }
            Button(
                enabled = !host.busy && data.appointmentsLoaded,
                onClick = {
                    val clean = sanitizeCatalogName(name)
                    val (prices, problem) = readSizeDrafts(rows.chunked(2).map { SizeDraft(it[0], it[1]) })
                    val taken = cards.any { it.name != card?.name && normalizeCatalogName(it.name) == normalizeCatalogName(clean) }
                    error = when {
                        clean.isEmpty() -> "Informe o nome do serviço."
                        taken -> DUPLICATE_SERVICE_NAME_MESSAGE
                        else -> problem
                    }
                    if (error == null) {
                        if (card != null && bookedCarsWarning(card.name, prices, data, agendaNowEpochMs()).isNotEmpty()) saving = true else save()
                    }
                },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Salvar", style = MaterialTheme.typography.titleMedium) }
            if (card != null) {
                TextButton(onClick = { removing = true }, enabled = !host.busy && data.appointmentsLoaded, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Tirar este serviço", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (asking) DiscardDialog(onStay = { asking = false }, onLeave = { asking = false; back() })
    if (saving && card != null && data.appointmentsLoaded) {
        val prices = readSizeDrafts(rows.chunked(2).map { SizeDraft(it[0], it[1]) }).first
        AlertDialog(
            onDismissRequest = { saving = false },
            title = { Text("Salvar ${card.name}?") },
            text = { Text(bookedCarsWarning(card.name, prices, data, agendaNowEpochMs()).ifEmpty { "Nenhum carro marcado é atingido." }) },
            confirmButton = { TextButton(onClick = { saving = false; save() }) { Text("Salvar assim mesmo") } },
            dismissButton = { TextButton(onClick = { saving = false }) { Text("Voltar") } },
        )
    }
    if (removing && card != null && data.appointmentsLoaded) {
        val booked = bookedCarsWarning(card.name, emptyList(), data, agendaNowEpochMs())
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Tirar ${card.name}?") },
            text = { Text("O robô para de oferecer este serviço." + if (booked.isEmpty()) "" else "\n\n$booked") },
            confirmButton = {
                TextButton(onClick = {
                    removing = false
                    host.execute {
                        finishDespiteRotation { PatioStore(db).removeWash(card.name) }
                        updateScreenAfterSave { back() }
                        "Serviço retirado."
                    }
                }) { Text("Tirar") }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Voltar") } },
        )
    }
}

@Composable
internal fun DiscardDialog(onStay: () -> Unit, onLeave: () -> Unit) = AlertDialog(
    onDismissRequest = onStay,
    title = { Text("Sair sem salvar?") },
    text = { Text("O que você mudou aqui será perdido.") },
    confirmButton = { TextButton(onClick = onLeave) { Text("Sair sem salvar") } },
    dismissButton = { TextButton(onClick = onStay) { Text("Continuar editando") } },
)

@Composable
private fun SectionTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleLarge,
    modifier = Modifier.padding(top = 12.dp).semantics { heading() },
)

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

@Composable
internal fun Line() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceVariant)

@Composable
internal fun CardBox(content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) { Column(Modifier.fillMaxWidth(), content = content) }

@Composable
internal fun OpenRow(title: String, detail: String, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Hint(detail)
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun StepButton(sign: String, label: String, enabled: Boolean, onClick: () -> Unit) = OutlinedIconButton(
    onClick = onClick,
    enabled = enabled,
    shape = CircleShape,
    modifier = Modifier.size(48.dp).semantics { contentDescription = label },
) { Text(sign, style = MaterialTheme.typography.titleLarge) }

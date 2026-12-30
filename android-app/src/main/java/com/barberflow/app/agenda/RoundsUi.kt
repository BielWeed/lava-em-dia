package com.barberflow.app.agenda

import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.isBay
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.BookedRounds
import com.barberflow.app.data.TimeBlockEntity
import com.barberflow.app.data.ProfessionalEntity
import com.barberflow.app.data.TimeBlockEntity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/*
 * O que as telas do dono precisam saber sobre busca e entrega, em Kotlin puro. A conta de "cabe ou não" é a de [RoundPlanner], a
 * mesma que o BookingStore confere ao gravar.
 */

private const val MINUTE_MS = 60_000L

internal const val ROUND_BUSY_MESSAGE = "Nesse horário você está na rua, buscando ou entregando."

/**
 * As folgas de verdade mais as rodadas com carro marcado: usar em toda conta de horário livre. Sem rodada, devolve a mesma lista.
 * [exceptId] é o agendamento que está sendo remarcado.
 */
internal fun blocksWithRounds(
    blocks: List<TimeBlockEntity>,
    settings: RoundSettings,
    appointments: List<AppointmentEntity>,
    professionals: List<ProfessionalEntity>,
    exceptId: String? = null,
): List<TimeBlockEntity> {
    val rounds = roundBlocks(settings, appointments, professionals.map { it.id }, exceptId)
    return if (rounds.isEmpty()) blocks else blocks + rounds
}

/** Encaixe recusado só por causa de uma rodada: diz isso, e não "folga". */
internal fun encaixeMensagem(resultado: EncaixeResultado, livreSemRodadas: Boolean): String? =
    if (resultado == EncaixeResultado.NaFolga && livreSemRodadas) ROUND_BUSY_MESSAGE else encaixeMensagemErro(resultado)

/** "Como o carro vem e volta": só o que o dono cadastrou, e nunca para moto ou fora das vagas. */
internal fun offeredTransports(settings: RoundSettings, car: CarSize?, professionalId: String?): List<Transport> {
    if (car == CarSize.MOTO || !isBay(professionalId)) return listOf(Transport.OWN)
    return buildList {
        add(Transport.OWN)
        if (settings.offersPickup && settings.offersDelivery) add(Transport.BOTH)
        if (settings.offersPickup) add(Transport.PICKUP)
        if (settings.offersDelivery) add(Transport.DELIVERY)
    }
}

internal fun transportLabel(transport: Transport): String = when (transport) {
    Transport.OWN -> "Cliente leva e retira"
    Transport.BOTH -> "Buscar e entregar"
    Transport.PICKUP -> "Só buscar"
    Transport.DELIVERY -> "Só entregar"
}

/** Uma rodada que o dono pode escolher ao marcar à mão. */
internal data class RoundOption(
    val minute: Int,
    val atEpochMs: Long,
    val tripMinutes: Int,
    /** Lugares antes desta marcação; nulo = o horário que o carro já tem e que não está mais cadastrado. */
    val placesLeft: Int?,
) {
    val label: String
        get() = roundWindow(minute, tripMinutes) + " · " + when {
            placesLeft == null -> "como está"
            placesLeft <= 0 -> "cheio"
            placesLeft == 1 -> "1 lugar"
            else -> "$placesLeft lugares"
        }
}

/** A opção de busca e entrega de uma marcação, com os horários que servem e o que está escolhido. */
internal data class RoundSelection(
    val transport: Transport,
    val pickups: List<RoundOption> = emptyList(),
    val deliveries: List<RoundOption> = emptyList(),
    val pickup: RoundOption? = null,
    val delivery: RoundOption? = null,
) {
    /** Falso quando falta um horário que sirva: não dá para salvar com esta opção. */
    val complete: Boolean get() = (!transport.pickup || pickup != null) && (!transport.delivery || delivery != null)

    /** Tempo para ir e voltar que vai para o banco: o de hoje, salvo quando tudo continua como o carro já tinha. */
    val tripMinutes: Int
        get() = listOfNotNull(pickup, delivery).let { chosen -> (chosen.firstOrNull { it.placesLeft != null } ?: chosen.firstOrNull())?.tripMinutes ?: 0 }

    fun missingMessage(): String? = when {
        transport.pickup && pickup == null -> "Nenhum horário de busca termina antes dessa lavagem. Escolha outra hora ou outra opção."
        transport.delivery && delivery == null -> "Nenhum horário de entrega sai depois de o carro ficar pronto. Escolha outra hora ou outra opção."
        else -> null
    }

    /** O que vai para o banco. Nulo quando falta horário ou endereço. */
    fun booked(washStartEpochMs: Long, feeCents: Long, address: String): BookedRounds? {
        if (transport == Transport.OWN) return BookedRounds()
        if (!complete || address.isBlank()) return null
        val trip = tripMinutes
        if (pickup != null && pickup.atEpochMs + trip * MINUTE_MS > washStartEpochMs) return null
        return BookedRounds(pickup?.atEpochMs ?: 0, delivery?.atEpochMs ?: 0, trip, feeCents, address)
    }
}

/**
 * As rodadas que servem para uma lavagem, cheias ou não: a busca termina antes dela e a entrega sai depois. [current] é o carro
 * que está sendo remarcado: a rodada que ele já tem continua valendo no mesmo dia, mesmo apagada dos horários.
 */
private fun servingRounds(
    settings: RoundSettings,
    zone: ZoneId,
    pickup: Boolean,
    washStartEpochMs: Long,
    washEndEpochMs: Long,
    nowEpochMs: Long,
    others: List<AppointmentEntity>,
    current: AppointmentEntity?,
): List<RoundOption> {
    val date = Instant.ofEpochMilli(washStartEpochMs).atZone(zone).toLocalDate()
    val planner = RoundPlanner(settings, zone, 0L, emptyList(), emptyList(), emptyList(), others)
    fun fits(at: Long, trip: Int) = if (pickup) at + trip * MINUTE_MS <= washStartEpochMs else at >= washEndEpochMs
    val offered = if (pickup) settings.offersPickup else settings.offersDelivery
    val rounds = if (offered && date.dayOfWeek.value in settings.days) {
        (if (pickup) settings.pickups else settings.deliveries).mapNotNull { round ->
            val at = epochAt(date, round.minute, zone) ?: return@mapNotNull null
            if (!fits(at, settings.tripMinutes) || at + settings.tripMinutes * MINUTE_MS <= nowEpochMs) return@mapNotNull null
            RoundOption(round.minute, at, settings.tripMinutes, planner.roomLeft(date, round.minute, pickup))
        }
    } else {
        emptyList()
    }
    val kept = current?.let { booked ->
        val at = if (pickup) booked.pickupAtEpochMs else booked.deliveryAtEpochMs
        val usable = at > 0L && rounds.none { it.atEpochMs == at } && Instant.ofEpochMilli(at).atZone(zone).toLocalDate() == date &&
            fits(at, booked.roundMinutes)
        if (usable) RoundOption(minuteOf(at, zone), at, booked.roundMinutes, null) else null
    }
    return (rounds + listOfNotNull(kept)).sortedBy { it.atEpochMs }
}

/**
 * Os horários que servem e o escolhido: o toque do dono, se ainda serve; senão o horário que o carro já tinha; senão a busca mais
 * tarde que termina até a lavagem e a primeira entrega depois de pronto.
 */
internal fun roundSelection(
    settings: RoundSettings,
    zone: ZoneId,
    transport: Transport,
    washStartEpochMs: Long,
    washEndEpochMs: Long,
    nowEpochMs: Long,
    others: List<AppointmentEntity>,
    pickupChoice: Int = -1,
    deliveryChoice: Int = -1,
    current: AppointmentEntity? = null,
): RoundSelection {
    fun rounds(pickup: Boolean) = servingRounds(settings, zone, pickup, washStartEpochMs, washEndEpochMs, nowEpochMs, others, current)
    fun pick(options: List<RoundOption>, choice: Int, currentAt: Long, latest: Boolean): RoundOption? =
        options.firstOrNull { it.minute == choice }
            ?: options.firstOrNull { currentAt > 0L && it.minute == minuteOf(currentAt, zone) }
            ?: if (latest) options.lastOrNull() else options.firstOrNull()
    val pickups = if (transport.pickup) rounds(true) else emptyList()
    val deliveries = if (transport.delivery) rounds(false) else emptyList()
    return RoundSelection(
        transport = transport,
        pickups = pickups,
        deliveries = deliveries,
        pickup = pick(pickups, pickupChoice, current?.pickupAtEpochMs ?: 0L, latest = true),
        delivery = pick(deliveries, deliveryChoice, current?.deliveryAtEpochMs ?: 0L, latest = false),
    )
}

/**
 * O que o BookingStore recusaria vira aviso, e só com o aviso na tela o dono passa por cima. [others] não inclui o agendamento
 * que está sendo mudado.
 */
internal fun roundWarning(
    settings: RoundSettings,
    zone: ZoneId,
    selection: RoundSelection,
    others: List<AppointmentEntity>,
    bays: List<String> = emptyList(),
    blocks: List<TimeBlockEntity> = emptyList(),
): RoundWarning? {
    val chosen = listOfNotNull(selection.pickup?.let { true to it }, selection.delivery?.let { false to it })
    if (chosen.isEmpty()) return null
    if (!settings.enabled) return RoundWarning("A busca e entrega está desligada.", SeenWarnings.ALL)
    if (selection.tripMinutes != settings.tripMinutes) {
        return RoundWarning("O tempo para ir e voltar mudou desde que este carro foi marcado.", SeenWarnings.ALL)
    }
    val planner = RoundPlanner(settings, zone, 0L, bays, emptyList(), blocks, others)
    val problems = chosen.mapNotNull { (pickup, option) ->
        val date = Instant.ofEpochMilli(option.atEpochMs).atZone(zone).toLocalDate()
        val trip = if (pickup) "busca" else "entrega"
        val text = when {
            planner.hasRoom(date, option.minute, pickup) -> return@mapNotNull null
            date.dayOfWeek.value !in settings.days -> "Nesse dia você não faz busca nem entrega."
            (if (pickup) settings.pickups else settings.deliveries).none { it.minute == option.minute } ->
                "Esse horário de $trip não está mais cadastrado."
            planner.roomLeft(date, option.minute, pickup) <= 0 -> "Essa $trip já está cheia."
            else -> "No horário dessa $trip você já tem outra saída, lavagem ou folga."
        }
        pickup to text
    }
    if (problems.isEmpty()) return null
    return RoundWarning(
        problems.map { it.second }.distinct().joinToString(" "),
        SeenWarnings(pickup = problems.any { it.first }, delivery = problems.any { !it.first }),
    )
}

/** O aviso na tela e as viagens de que ele fala. */
internal data class RoundWarning(val text: String, val seen: SeenWarnings)

/** As viagens gravadas já são estas? Nulo = nada pedido sobre elas. */
internal fun AppointmentEntity.hasRounds(rounds: BookedRounds?): Boolean =
    rounds == null || (pickupAtEpochMs == rounds.pickupAtEpochMs && deliveryAtEpochMs == rounds.deliveryAtEpochMs)

/** O endereço da última vez deste cliente, ou vazio. */
internal fun lastAddress(appointments: List<AppointmentEntity>, clientId: String): String =
    appointments.filter { it.clientId == clientId && it.address.isNotBlank() }.maxByOrNull { it.startsAtEpochMs }?.address.orEmpty()

private fun startOf(atEpochMs: Long, zone: ZoneId): String = formatMinute(minuteOf(atEpochMs, zone))

private fun tripsName(transport: Transport): String = when (transport) {
    Transport.BOTH -> "busca e entrega"
    Transport.PICKUP -> "busca"
    Transport.DELIVERY -> "entrega"
    Transport.OWN -> ""
}

/** O detalhe do agendamento: busca, entrega, endereço e a taxa separada. Vazio quando o cliente leva e retira. */
internal fun transportLines(appointment: AppointmentEntity, zone: ZoneId): List<String> {
    val transport = appointment.transport
    if (transport == Transport.OWN) return emptyList()
    fun window(at: Long) = roundInterval(minuteOf(at, zone), appointment.roundMinutes)
    return listOfNotNull(
        if (transport.pickup) "Busca: ${window(appointment.pickupAtEpochMs)}" else null,
        if (transport.delivery) "Entrega: ${window(appointment.deliveryAtEpochMs)}" else null,
        appointment.address.takeIf { it.isNotBlank() }?.let { "Endereço: $it" },
        if (appointment.transportFeeCents > 0L) {
            "Taxa de ${tripsName(transport)}: ${formatPriceBrl(appointment.transportFeeCents)}"
        } else {
            "${tripsName(transport).replaceFirstChar { it.uppercase(AGENDA_LOCALE) }} grátis"
        },
    )
}

/** O mesmo em uma linha, para os cartões. */
internal fun transportSummaryLine(appointment: AppointmentEntity, zone: ZoneId): String {
    val transport = appointment.transport
    if (transport == Transport.OWN) return ""
    val line = joinDetails(
        if (transport.pickup) "busca ${startOf(appointment.pickupAtEpochMs, zone)}" else "",
        if (transport.delivery) "entrega ${startOf(appointment.deliveryAtEpochMs, zone)}" else "",
        appointment.address,
        if (appointment.transportFeeCents > 0L) "taxa ${formatPriceBrl(appointment.transportFeeCents)}" else "",
    )
    return line.replaceFirstChar { it.uppercase(AGENDA_LOCALE) }
}

/** Uma saída na Agenda: "Buscar 08:00 às 09:00 · 2 carros". */
internal data class AgendaRoundLine(
    val pickup: Boolean,
    val atEpochMs: Long,
    val date: LocalDate,
    val time: LocalTime,
    val tripMinutes: Int,
    val cars: Int,
) {
    val title: String
        get() = "${if (pickup) "Buscar" else "Entregar"} ${roundWindow(time.hour * 60 + time.minute, tripMinutes)} · " +
            if (cars == 1) "1 carro" else "$cars carros"
}

internal fun agendaRoundLines(appointments: List<AppointmentEntity>, zone: ZoneId): List<AgendaRoundLine> {
    val confirmed = appointments.filter { it.status == STATUS_CONFIRMED }
    val trips = confirmed.filter { it.pickupAtEpochMs > 0 }.map { Triple(true, it.pickupAtEpochMs, it.roundMinutes) } +
        confirmed.filter { it.deliveryAtEpochMs > 0 }.map { Triple(false, it.deliveryAtEpochMs, it.roundMinutes) }
    return trips.groupingBy { it }.eachCount().map { (trip, cars) ->
        val (pickup, at, minutes) = trip
        val local = Instant.ofEpochMilli(at).atZone(zone)
        AgendaRoundLine(pickup, at, local.toLocalDate(), local.toLocalTime(), minutes, cars)
    }.sortedWith(compareBy<AgendaRoundLine>({ it.atEpochMs }, { !it.pickup }, { it.tripMinutes }))
}

/** Rodapé do Novo agendamento com busca ou entrega: "Qui, 7 de jan · busca 08:00 · R$ 100". */
internal fun formatRoundBookingSummaryLine(
    date: LocalDate,
    today: LocalDate,
    startTime: LocalTime,
    durationMinutes: Int,
    selection: RoundSelection,
    totalCents: Long,
): String {
    val pickup = selection.pickup
    val wash = if (pickup != null) {
        "busca ${formatMinute(pickup.minute)}"
    } else {
        "${startTime.format(TIME_FORMATTER)} às ${startTime.plusMinutes(durationMinutes.toLong()).format(TIME_FORMATTER)}"
    }
    val delivery = selection.delivery?.takeIf { pickup == null }?.let { "entrega ${formatMinute(it.minute)}" }.orEmpty()
    return joinDetails(formatFriendlyDate(date, today), wash, delivery, formatPriceBrl(totalCents))
}

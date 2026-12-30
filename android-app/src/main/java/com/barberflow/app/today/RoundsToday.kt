package com.barberflow.app.today

import com.barberflow.app.agenda.formatMinute
import com.barberflow.app.agenda.minuteOf
import com.barberflow.app.agenda.roundInterval
import com.barberflow.app.agenda.safeDisplayName
import com.barberflow.app.barbearia.formatPriceReais
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.ServiceEntity
import com.barberflow.app.data.totalPriceCents
import java.time.Instant
import java.time.ZoneId

/* A lista "Buscar e entregar" da tela Hoje: agrupar, ordenar e vencer, sem Room nem Compose. */

private const val MINUTE_MS = 60_000L

/** Um carro dentro de uma saída. */
internal data class RoundStop(
    val appointmentId: String,
    val pickup: Boolean,
    val clientName: String,
    val phone: String,
    val car: String,
    val address: String,
    /** "Aviso aberto às 08:05"; nulo enquanto o dono não abriu a mensagem. O app não sabe se ela foi enviada. */
    val noticeLabel: String?,
    /** A rodada terminou e ninguém foi avisado. */
    val overdue: Boolean,
    /** O que o WhatsApp abre escrito. */
    val message: String,
)

internal data class RoundGroup(
    val pickup: Boolean,
    val atEpochMs: Long,
    /** "Buscar entre 08:00 e 09:00". */
    val title: String,
    val stops: List<RoundStop>,
) {
    val overdue: Boolean get() = stops.any { it.overdue }
}

private fun greeting(clientName: String): String =
    clientName.trim().substringBefore(' ').takeIf { it.isNotEmpty() }?.let { "Oi, $it! " }.orEmpty()

private fun carNote(car: String): String = car.trim().takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()

internal fun pickupMessage(clientName: String, car: String): String =
    "🚗 ${greeting(clientName)}Estamos indo buscar seu carro${carNote(car)}.\n🔑 Deixe a chave à mão, por favor."

/** O carro que é entregue não passa no balcão: por isso o total (e a chave Pix, se ligada) vai aqui. */
internal fun deliveryMessage(clientName: String, car: String, totalCents: Long, pixKey: String): String = buildString {
    append("✨ ${greeting(clientName)}Seu carro${carNote(car)} está pronto.\n🚗 Estamos levando até você.")
    if (totalCents > 0L) {
        append("\n💰 Total: ${formatPriceReais(totalCents)}")
        if (pixKey.isNotBlank()) append("\n💠 Pagamento por Pix: ${pixKey.trim()}")
    }
}

private class Trip(val pickup: Boolean, val at: Long, val noticeAt: Long, val booking: AppointmentEntity)

/**
 * As saídas de hoje, por hora. Quem ainda não foi avisado fica em cima. A rodada que terminou só continua na tela enquanto sobrar
 * alguém sem aviso. [pixKey] vazia = o dono não usa Pix.
 */
internal fun roundsToday(
    appointments: List<AppointmentEntity>,
    clients: List<ClientEntity>,
    services: List<ServiceEntity>,
    nowEpochMs: Long,
    zone: ZoneId,
    pixKey: String,
): List<RoundGroup> {
    fun dayOf(epochMs: Long) = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
    val today = dayOf(nowEpochMs)
    val trips = appointments.filter { it.status == APPOINTMENT_STATUS_CONFIRMED }.flatMap { booking ->
        listOfNotNull(
            booking.pickupAtEpochMs.takeIf { it > 0 }?.let { Trip(true, it, booking.pickupNoticeAtEpochMs, booking) },
            booking.deliveryAtEpochMs.takeIf { it > 0 }?.let { Trip(false, it, booking.deliveryNoticeAtEpochMs, booking) },
        )
    }.filter { dayOf(it.at) == today }
    if (trips.isEmpty()) return emptyList()
    val clientsById = clients.associateBy { it.id }
    val servicesById = services.associateBy { it.id }

    return trips.groupBy { Triple(it.at, it.pickup, it.booking.roundMinutes) }
        .entries
        .sortedWith(compareBy<Map.Entry<Triple<Long, Boolean, Int>, List<Trip>>>({ it.key.first }, { !it.key.second }, { it.key.third }))
        .mapNotNull { (key, cars) ->
            val (at, pickup, minutes) = key
            val ended = nowEpochMs >= at + minutes * MINUTE_MS
            if (ended && cars.all { it.noticeAt > 0 }) return@mapNotNull null
            val stops = cars
                .sortedWith(compareBy<Trip>({ it.noticeAt > 0 }, { it.noticeAt }, { it.booking.startsAtEpochMs }, { it.booking.id }))
                .map { trip ->
                    val booking = trip.booking
                    val client = clientsById[booking.clientId]
                    val name = safeDisplayName(client?.name, "")
                    val service = servicesById[booking.serviceId]
                    val total = if (service != null || booking.priceCents > 0L) totalPriceCents(booking, service) else 0L
                    RoundStop(
                        appointmentId = booking.id,
                        pickup = pickup,
                        clientName = name.ifEmpty { "Cliente" },
                        phone = client?.phone.orEmpty(),
                        car = booking.car,
                        address = booking.address,
                        noticeLabel = trip.noticeAt.takeIf { it > 0 }?.let { "Aviso aberto às ${formatMinute(minuteOf(it, zone))}" },
                        overdue = ended && trip.noticeAt == 0L,
                        message = if (pickup) pickupMessage(name, booking.car) else deliveryMessage(name, booking.car, total, pixKey),
                    )
                }
            val interval = roundInterval(minuteOf(at, zone), minutes)
            RoundGroup(pickup, at, "${if (pickup) "Buscar" else "Entregar"} $interval", stops)
        }
}

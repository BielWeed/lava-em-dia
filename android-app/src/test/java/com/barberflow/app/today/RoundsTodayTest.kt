package com.barberflow.app.today

import com.barberflow.app.conversation.bayId
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.ServiceEntity
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A lista "Buscar e entregar" da tela Hoje e as duas mensagens prontas. */
class RoundsTodayTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2027, 1, 7)
    private fun at(time: String, date: LocalDate = day) = date.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

    private val clients = listOf(ClientEntity("p", "Paulo Souza", "34999990000"), ClientEntity("m", "Marcos", ""))
    private val services = listOf(ServiceEntity("s", "Lavagem completa", 60, 7000))

    private fun booking(
        id: String,
        clientId: String,
        start: String = "09:00",
        pickup: String? = "08:00",
        delivery: String? = null,
        noticed: String? = null,
        delivered: String? = null,
        status: String = "CONFIRMED",
        date: LocalDate = day,
    ) = AppointmentEntity(
        id, clientId, bayId(1), "s", at(start, date), at(start, date) + 3_600_000, status, 7000, car = "HB20 branco",
        pickupAtEpochMs = pickup?.let { at(it, date) } ?: 0,
        deliveryAtEpochMs = delivery?.let { at(it, date) } ?: 0,
        roundMinutes = 60,
        transportFeeCents = 3000,
        address = "Rua das Flores, 123",
        pickupNoticeAtEpochMs = noticed?.let { at(it, date) } ?: 0,
        deliveryNoticeAtEpochMs = delivered?.let { at(it, date) } ?: 0,
    )

    private fun groups(vararg bookings: AppointmentEntity, now: String = "07:00", pix: String = "") =
        roundsToday(bookings.toList(), clients, services, at(now), zone, pix)

    @Test fun `agrupa por rodada e quem ja foi avisado desce`() {
        val list = groups(
            booking("a", "m", start = "09:00", noticed = "08:05", delivery = "17:00"),
            booking("b", "p", start = "10:10"),
            now = "08:10",
        )
        assertEquals(listOf("Buscar entre 08:00 e 09:00", "Entregar entre 17:00 e 18:00"), list.map { it.title })
        assertEquals(listOf("b", "a"), list[0].stops.map { it.appointmentId })
        assertEquals(null, list[0].stops[0].noticeLabel)
        assertEquals("Aviso aberto às 08:05", list[0].stops[1].noticeLabel)
        assertEquals("Paulo Souza", list[0].stops[0].clientName)
    }

    @Test fun `rodada terminada sem aviso fica vencida e com aviso some`() {
        val late = groups(booking("a", "p"), now = "09:00")
        assertTrue(late.single().stops.single().overdue)
        assertTrue(!groups(booking("a", "p"), now = "08:59").single().stops.single().overdue)
        assertTrue(groups(booking("a", "p", noticed = "08:05"), now = "09:00").isEmpty())
        // Um avisado e outro não: a rodada continua na tela enquanto houver pendência.
        val half = groups(booking("a", "p", noticed = "08:05"), booking("b", "m"), now = "09:00")
        assertEquals(2, half.single().stops.size)
    }

    @Test fun `so carros confirmados de hoje com busca ou entrega`() {
        assertTrue(groups().isEmpty())
        assertTrue(groups(booking("a", "p", status = "CANCELLED")).isEmpty())
        assertTrue(groups(booking("a", "p", date = day.plusDays(1))).isEmpty())
        assertTrue(groups(booking("a", "p", pickup = null)).isEmpty())
    }

    @Test fun `mensagens exatas das regras`() {
        assertEquals(
            "🚗 Oi, Marcos! Estamos indo buscar seu carro (HB20 branco).\n🔑 Deixe a chave à mão, por favor.",
            pickupMessage("Marcos", "HB20 branco"),
        )
        assertEquals(
            "✨ Oi, Marcos! Seu carro (HB20 branco) está pronto.\n🚗 Estamos levando até você.\n💰 Total: R$ 100",
            deliveryMessage("Marcos", "HB20 branco", 10000, ""),
        )
        assertEquals("🚗 Estamos indo buscar seu carro.\n🔑 Deixe a chave à mão, por favor.", pickupMessage("", " "))
        assertEquals("✨ Seu carro está pronto.\n🚗 Estamos levando até você.", deliveryMessage("", "", 0, "chave@pix"))
    }

    @Test fun `total inclui a taxa e o pix so vai na entrega`() {
        val list = groups(booking("a", "p", delivery = "17:00"), pix = "34999990000")
        assertTrue(!list[0].stops.single().message.contains("Pix"))
        assertEquals(
            "✨ Oi, Paulo! Seu carro (HB20 branco) está pronto.\n🚗 Estamos levando até você.\n💰 Total: R$ 100\n💠 Pagamento por Pix: 34999990000",
            list[1].stops.single().message,
        )
    }

    @Test fun `faturamento previsto conta a taxa de busca e entrega`() {
        val summary = buildTodaySummary(listOf(booking("a", "p")), services, clients, emptyList(), day, LocalTime.of(7, 0), zone)
        assertEquals(10000L, summary.expectedRevenueCents)
    }
}

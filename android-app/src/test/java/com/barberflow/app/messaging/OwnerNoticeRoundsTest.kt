package com.barberflow.app.messaging

import com.barberflow.app.conversation.BookingChangeKind
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** O aviso no celular do dono diz quando ele precisa sair. */
class OwnerNoticeRoundsTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private fun at(value: String) = LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()

    private fun notice(kind: BookingChangeKind, pickup: Long = 0, delivery: Long = 0, previous: Long? = null) = BookingNotice(
        kind = kind,
        appointmentId = "a",
        clientName = "Marcos",
        startsAtEpochMs = at("2027-01-07T09:00"),
        previousStartsAtEpochMs = previous,
        serviceName = "Lavagem completa",
        professionalName = "",
        zone = zone,
        car = "HB20 branco",
        pickupAtEpochMs = pickup,
        deliveryAtEpochMs = delivery,
    )

    @Test fun `horario novo com busca diz a hora da busca`() {
        val text = BookingAlerts.text(notice(BookingChangeKind.BOOKED, pickup = at("2027-01-07T08:00"), delivery = at("2027-01-07T17:00")))
        assertTrue(text, text.endsWith("HB20 branco · com busca às 08:00"))
    }

    @Test fun `so entrega diz a hora da entrega`() {
        val text = BookingAlerts.text(notice(BookingChangeKind.BOOKED, delivery = at("2027-01-07T17:00")))
        assertTrue(text, text.endsWith(" · com entrega às 17:00"))
    }

    @Test fun `remarcado tambem diz e cancelado nao`() {
        val previous = at("2027-01-06T10:00")
        assertEquals(
            "06/01 às 10:00 → 07/01 às 09:00 · com busca às 08:00",
            BookingAlerts.text(notice(BookingChangeKind.RESCHEDULED, pickup = at("2027-01-07T08:00"), previous = previous)),
        )
        assertEquals(
            "06/01 às 10:00 ficou livre",
            BookingAlerts.text(notice(BookingChangeKind.CANCELLED, pickup = at("2027-01-07T08:00"), previous = previous)),
        )
    }

    @Test fun `remarcar so a entrega diz a hora nova dela`() {
        val noon = notice(BookingChangeKind.RESCHEDULED, pickup = at("2027-01-07T08:00"), delivery = at("2027-01-07T12:00"))
        val evening = noon.copy(deliveryAtEpochMs = at("2027-01-07T17:00"))
        assertEquals("Agora 07/01 às 09:00 · com busca às 08:00 e entrega às 17:00", BookingAlerts.text(evening))
        assertTrue("a segunda mudança tem de tocar de novo", BookingAlerts.tagFor(noon) != BookingAlerts.tagFor(evening))
    }
}

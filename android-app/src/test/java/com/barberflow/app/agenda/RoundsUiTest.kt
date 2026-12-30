package com.barberflow.app.agenda

import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.bayId
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.BookedRounds
import com.barberflow.app.data.ProfessionalEntity
import com.barberflow.app.data.TimeBlockEntity
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** As contas de busca e entrega que as telas do dono usam. */
class RoundsUiTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2027, 1, 7)
    private val sunday = LocalDate.of(2027, 1, 10)

    private fun at(time: String, date: LocalDate = day) = date.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

    private val settings = RoundSettings(
        enabled = true,
        pickups = listOf(Round(8 * 60, 2), Round(13 * 60, 1)),
        deliveries = listOf(Round(12 * 60, 2), Round(17 * 60, 2)),
        priceCents = 1500,
    )

    private val bays = listOf(ProfessionalEntity(bayId(1), "Vaga 1"), ProfessionalEntity(bayId(2), "Vaga 2"))

    private fun booking(
        id: String = "a",
        start: String = "09:00",
        end: String = "10:00",
        pickup: String? = null,
        delivery: String? = null,
        clientId: String = "c",
        address: String = if (pickup != null || delivery != null) "Rua das Flores, 123" else "",
        fee: Long = 0,
        status: String = STATUS_CONFIRMED,
        date: LocalDate = day,
    ) = AppointmentEntity(
        id, clientId, bayId(1), "s", at(start, date), at(end, date), status,
        pickupAtEpochMs = pickup?.let { at(it, date) } ?: 0,
        deliveryAtEpochMs = delivery?.let { at(it, date) } ?: 0,
        roundMinutes = if (pickup != null || delivery != null) 60 else 0,
        transportFeeCents = fee,
        address = address,
    )

    @Test fun `sem rodada marcada as folgas sao exatamente as mesmas`() {
        val blocks = listOf(TimeBlockEntity("f", bayId(1), at("12:00"), at("13:00"), "Almoço"))
        assertSame(blocks, blocksWithRounds(blocks, settings, listOf(booking()), bays))
    }

    @Test fun `rodada com carro fecha todas as vagas menos a do proprio agendamento`() {
        val marked = listOf(booking(pickup = "08:00"))
        val closed = blocksWithRounds(emptyList(), settings, marked, bays)
        assertEquals(setOf(bayId(1), bayId(2)), closed.map { it.professionalId }.toSet())
        assertTrue(closed.all { it.startsAtEpochMs == at("08:00") && it.endsAtEpochMs == at("09:00") })
        assertTrue(blocksWithRounds(emptyList(), settings, marked, bays, exceptId = "a").isEmpty())
        assertTrue(blocksWithRounds(emptyList(), settings.copy(stopWashing = false), marked, bays).isEmpty())
        assertTrue(blocksWithRounds(emptyList(), settings, listOf(booking(pickup = "08:00", status = "CANCELLED")), bays).isEmpty())
    }

    @Test fun `opcoes seguem o que o dono cadastrou`() {
        assertEquals(
            listOf(Transport.OWN, Transport.BOTH, Transport.PICKUP, Transport.DELIVERY),
            offeredTransports(settings, CarSize.HATCH, bayId(1)),
        )
        assertEquals(listOf(Transport.OWN, Transport.PICKUP), offeredTransports(settings.copy(deliveries = emptyList()), null, bayId(1)))
        assertEquals(listOf(Transport.OWN), offeredTransports(settings.copy(enabled = false), CarSize.HATCH, bayId(1)))
        assertEquals(listOf(Transport.OWN), offeredTransports(settings, CarSize.MOTO, bayId(1)))
        assertEquals(listOf(Transport.OWN), offeredTransports(settings, CarSize.HATCH, "barbeiro"))
        assertEquals(listOf(Transport.OWN), offeredTransports(settings, CarSize.HATCH, null))
    }

    private fun selection(
        transport: Transport = Transport.BOTH,
        start: String = "14:00",
        end: String = "15:00",
        now: String = "07:00",
        others: List<AppointmentEntity> = emptyList(),
        pickupChoice: Int = -1,
        deliveryChoice: Int = -1,
        current: AppointmentEntity? = null,
        config: RoundSettings = settings,
        date: LocalDate = day,
    ) = roundSelection(config, zone, transport, at(start, date), at(end, date), at(now), others, pickupChoice, deliveryChoice, current)

    @Test fun `vem escolhida a busca mais tarde e a primeira entrega depois de pronto`() {
        val chosen = selection()
        assertEquals(listOf(8 * 60, 13 * 60), chosen.pickups.map { it.minute })
        assertEquals(13 * 60, chosen.pickup?.minute)
        assertEquals(listOf(17 * 60), chosen.deliveries.map { it.minute })
        assertEquals(17 * 60, chosen.delivery?.minute)
        assertTrue(chosen.complete)
    }

    @Test fun `busca so serve se terminar ate a lavagem e o dono pode trocar`() {
        assertEquals(listOf(8 * 60), selection(start = "13:30", end = "14:00").pickups.map { it.minute })
        assertEquals(8 * 60, selection(pickupChoice = 8 * 60).pickup?.minute)
        // Escolha que deixou de servir volta ao padrão.
        assertEquals(8 * 60, selection(start = "10:00", end = "11:00", pickupChoice = 13 * 60).pickup?.minute)
    }

    @Test fun `sem horario que sirva nao deixa salvar`() {
        val early = selection(start = "08:00", end = "09:00")
        assertNull(early.pickup)
        assertTrue(!early.complete)
        assertNull(early.booked(at("08:00"), 3000, "Rua A, 1"))
        assertTrue(early.missingMessage()!!.contains("busca"))
        // Domingo não está nos dias.
        assertTrue(selection(date = sunday).pickups.isEmpty())
    }

    @Test fun `rodada que ja terminou nao e oferecida`() {
        assertEquals(listOf(13 * 60), selection(now = "09:00").pickups.map { it.minute })
    }

    @Test fun `rodada cheia continua escolhivel e avisa`() {
        val full = listOf(booking("b", start = "14:00", end = "15:00", pickup = "13:00"))
        val chosen = selection(others = full)
        assertEquals(0, chosen.pickup?.placesLeft)
        assertEquals("13:00 às 14:00 · cheio", chosen.pickup?.label)
        assertTrue(roundWarning(settings, zone, chosen, full)!!.text.contains("cheia"))
        assertNull(roundWarning(settings, zone, selection(), emptyList()))
    }

    @Test fun `lugares restantes no rotulo`() {
        val one = listOf(booking("b", start = "10:00", end = "11:00", pickup = "08:00"))
        assertEquals("08:00 às 09:00 · 1 lugar", selection(others = one, pickupChoice = 8 * 60).pickup?.label)
        assertEquals("17:00 às 18:00 · 2 lugares", selection().delivery?.label)
    }

    @Test fun `lavagem marcada na hora da rodada vira aviso quando o dono para de lavar`() {
        val washing = listOf(booking("b", start = "13:00", end = "13:40"))
        val chosen = selection(others = washing)
        assertTrue(roundWarning(settings, zone, chosen, washing) != null)
        assertNull(roundWarning(settings.copy(stopWashing = false), zone, chosen, washing))
    }

    @Test fun `grava horas duracao taxa e endereco`() {
        assertEquals(
            BookedRounds(at("13:00"), at("17:00"), 60, 3000, "Rua A, 1"),
            selection().booked(at("14:00"), 3000, "Rua A, 1"),
        )
        assertNull(selection().booked(at("14:00"), 3000, "  "))
        assertEquals(BookedRounds(), selection(transport = Transport.OWN).booked(at("14:00"), 3000, "Rua A, 1"))
        val delivery = selection(transport = Transport.DELIVERY)
        assertNull(delivery.pickup)
        assertEquals(BookedRounds(0, at("17:00"), 60, 1500, "Rua A, 1"), delivery.booked(at("14:00"), 1500, "Rua A, 1"))
    }

    @Test fun `remarcar mantem o mesmo horario de rodada quando ele serve`() {
        val current = booking(pickup = "08:00", delivery = "17:00", fee = 3000)
        val chosen = selection(current = current, start = "14:00", end = "15:00")
        assertEquals(8 * 60, chosen.pickup?.minute)
    }

    @Test fun `horario apagado continua valendo no mesmo dia e so passa com aviso`() {
        val current = booking(pickup = "08:00", start = "09:00", end = "10:00")
        val without = settings.copy(pickups = listOf(Round(13 * 60, 1)))
        val chosen = selection(transport = Transport.PICKUP, start = "10:00", end = "11:00", current = current, config = without)
        assertEquals(at("08:00"), chosen.pickup?.atEpochMs)
        assertEquals("08:00 às 09:00 · como está", chosen.pickup?.label)
        assertTrue(roundWarning(without, zone, chosen, emptyList())!!.text.contains("cadastrado"))
        val off = settings.copy(enabled = false)
        val disabled = selection(transport = Transport.PICKUP, start = "10:00", end = "11:00", current = current, config = off)
        assertTrue(roundWarning(off, zone, disabled, emptyList())!!.text.contains("desligada"))
    }

    @Test fun `ultimo endereco do cliente`() {
        val old = booking("a", address = "Rua velha, 1")
        val new = booking("b", address = "Rua nova, 2", date = day.plusDays(1))
        val blank = booking("d", date = day.plusDays(2))
        assertEquals("Rua nova, 2", lastAddress(listOf(new, old, blank), "c"))
        assertEquals("", lastAddress(listOf(old), "outro"))
        assertEquals("", lastAddress(listOf(old), ""))
    }

    @Test fun `agenda agrupa carros por rodada`() {
        val marked = listOf(
            booking("a", pickup = "08:00", delivery = "17:00"),
            booking("b", start = "10:00", end = "11:00", pickup = "08:00"),
            booking("x", pickup = "13:00", start = "14:00", end = "15:00", status = "CANCELLED"),
            booking("y"),
        )
        assertEquals(
            listOf("Buscar 08:00 às 09:00 · 2 carros", "Entregar 17:00 às 18:00 · 1 carro"),
            agendaRoundLines(marked, zone).map { it.title },
        )
        assertTrue(agendaRoundLines(emptyList(), zone).isEmpty())
    }

    @Test fun `detalhe mostra busca entrega endereco e taxa separada`() {
        val marked = booking(pickup = "08:00", delivery = "17:00", fee = 3000)
        assertEquals(
            listOf("Busca: entre 08:00 e 09:00", "Entrega: entre 17:00 e 18:00", "Endereço: Rua das Flores, 123", "Taxa de busca e entrega: R$ 30"),
            transportLines(marked, zone),
        )
        assertEquals("Busca 08:00 · entrega 17:00 · Rua das Flores, 123 · taxa R$ 30", transportSummaryLine(marked, zone))
        assertEquals("Busca e entrega grátis", transportLines(marked.copy(transportFeeCents = 0), zone).last())
        assertTrue(transportLines(booking(), zone).isEmpty())
        assertEquals("", transportSummaryLine(booking(), zone))
    }

    @Test fun `rodape do novo agendamento fala da busca e do total`() {
        val pickup = formatRoundBookingSummaryLine(day, day.minusDays(3), LocalTime.of(14, 0), 60, selection(), 10000)
        assertEquals("Qui, 7 de jan · busca 13:00 · R$ 100", pickup)
        val delivery = formatRoundBookingSummaryLine(day, day.minusDays(3), LocalTime.of(14, 0), 60, selection(transport = Transport.DELIVERY), 8500)
        assertEquals("Qui, 7 de jan · 14:00 às 15:00 · entrega 17:00 · R$ 85", delivery)
    }

    @Test fun `encaixe recusado por rodada nao fala em folga`() {
        assertEquals(ROUND_BUSY_MESSAGE, encaixeMensagem(EncaixeResultado.NaFolga, livreSemRodadas = true))
        assertEquals(encaixeMensagemErro(EncaixeResultado.NaFolga), encaixeMensagem(EncaixeResultado.NaFolga, livreSemRodadas = false))
        assertEquals(encaixeMensagemErro(EncaixeResultado.Conflito), encaixeMensagem(EncaixeResultado.Conflito, livreSemRodadas = true))
    }
}

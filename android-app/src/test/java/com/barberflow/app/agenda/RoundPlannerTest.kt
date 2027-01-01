package com.barberflow.app.agenda

import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.TimeBlockEntity
import com.barberflow.app.data.WorkingHoursEntity
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Busca e entrega: o que cabe no dia. As contas são as do desenho aprovado (REGRAS.md). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoundPlannerTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 9, 17) // quinta
    private val wash = 70 * 60_000L
    private fun at(hour: Int, minute: Int = 0) = epochAt(day, hour * 60 + minute, zone)!!
    private fun hours(bays: List<String>, from: Int = 8, until: Int = 18) = bays.map { WorkingHoursEntity("h$it", it, 4, from * 60, until * 60) }
    private val settings = RoundSettings(
        enabled = true, pickups = listOf(Round(480, 3)), deliveries = listOf(Round(720, 3), Round(1020, 3)), stopWashing = false, priceCents = 1500,
    )

    private fun planner(
        settings: RoundSettings = this.settings,
        booked: List<AppointmentEntity> = emptyList(),
        bays: List<String> = listOf("vaga-1"),
        now: Long = at(0),
        hours: List<WorkingHoursEntity> = hours(bays),
        blocks: List<TimeBlockEntity> = emptyList(),
    ) = RoundPlanner(settings, zone, now, bays, hours, blocks, booked)

    private fun booking(id: String, bay: String, start: Long, pickup: Long = 0, delivery: Long = 0, trip: Int = 60) = AppointmentEntity(
        id, "c$id", bay, "s", start, start + wash, "CONFIRMED", 7000,
        pickupAtEpochMs = pickup, deliveryAtEpochMs = delivery, roundMinutes = if (pickup + delivery > 0) trip else 0, address = "Rua A, 1",
    )

    @Test fun `tres carros as oito com duas vagas - dois lavam as nove e o terceiro as dez e dez`() {
        val bays = listOf("vaga-1", "vaga-2")
        val booked = mutableListOf<AppointmentEntity>()
        val starts = (1..3).map { n ->
            val plan = requireNotNull(planner(booked = booked, bays = bays).washAfterPickup(day, 480, wash))
            booked += booking("$n", plan.bayId, plan.startsAtEpochMs, pickup = at(8))
            plan.startsAtEpochMs
        }
        assertEquals(listOf(at(9), at(9), at(10, 10)), starts)
        assertEquals(emptyList<Int>(), planner(booked = booked, bays = bays).pickups(day, wash, delivery = false))
    }

    @Test fun `busca no meio de uma entrega so com mais gente`() {
        val crossed = settings.copy(pickups = listOf(Round(720, 1), Round(750, 1)))
        val out = listOf(booking("a", "vaga-9", at(8), delivery = at(12)))
        assertTrue(planner(crossed, out).hasRoom(day, 750, pickup = true))
        assertFalse(planner(crossed.copy(stopWashing = true), out).hasRoom(day, 750, pickup = true))
        assertTrue("na mesma saída leva um e traz outro", planner(crossed.copy(stopWashing = true), out).hasRoom(day, 720, pickup = true))
    }

    @Test fun `folga do lava-jato inteiro fecha a rodada`() {
        fun off(bay: String) = TimeBlockEntity("f$bay", bay, at(17), at(18), "Folga")
        val bays = listOf("vaga-1", "vaga-2")
        assertEquals(listOf(720), planner(bays = bays, blocks = bays.map(::off)).deliveries(day, at(12)))
        assertEquals(listOf(720, 1020), planner(bays = bays, blocks = listOf(off("vaga-1"))).deliveries(day, at(12)))
    }

    @Test fun `a busca fecha uma hora antes`() {
        assertEquals(listOf(480), planner(now = at(7)).pickups(day, wash, delivery = false))
        assertEquals(emptyList<Int>(), planner(now = at(7) + 1).pickups(day, wash, delivery = false))
    }

    @Test fun `entrega so depois de pronto e com lugar`() {
        val full = (1..3).map { booking("e$it", "vaga-9", at(8), delivery = at(12)) }
        assertEquals(listOf(720, 1020), planner().deliveries(day, at(12)))
        assertEquals(listOf(1020), planner().deliveries(day, at(12) + 1))
        assertEquals(listOf(1020), planner(booked = full).deliveries(day, at(10)))
    }

    @Test fun `servico que termina depois da ultima entrega nao vende busca com entrega`() {
        val short = settings.copy(deliveries = listOf(Round(600, 3)))
        assertEquals(listOf(480), planner(short).pickups(day, wash, delivery = false))
        assertEquals(emptyList<Int>(), planner(short).pickups(day, wash, delivery = true))
    }

    @Test fun `quem trabalha sozinho nao lava enquanto esta na rua`() {
        val alone = settings.copy(stopWashing = true)
        // Lavagem marcada às 8:30 impede sair às 8:00.
        assertEquals(emptyList<Int>(), planner(alone, listOf(booking("a", "vaga-1", at(8, 30)))).pickups(day, wash, delivery = false))
        // A entrega das 12 às 13 para a lavagem: o carro que chega às 11 e leva 1h10 só cabe às 13.
        val out = listOf(booking("b", "vaga-1", at(8), delivery = at(12)), booking("c", "vaga-1", at(10, 10)))
        val later = alone.copy(pickups = listOf(Round(600, 3)))
        assertEquals(at(13), planner(later, out.take(1)).washAfterPickup(day, 600, wash)?.startsAtEpochMs)
        assertEquals(listOf("vaga-1"), roundBlocks(alone, out, listOf("vaga-1")).map { it.professionalId })
        assertTrue(roundBlocks(settings, out, listOf("vaga-1")).isEmpty())
        assertTrue("a própria marcação não se bloqueia", roundBlocks(alone, out, listOf("vaga-1"), exceptId = "b").isEmpty())
    }

    @Test fun `busca antes de abrir espera a abertura e o almoco nao corta a lavagem`() {
        val early = settings.copy(pickups = listOf(Round(360, 1)))
        assertEquals(at(8), planner(early).washAfterPickup(day, 360, wash)?.startsAtEpochMs)
        val lunch = listOf(WorkingHoursEntity("m", "vaga-1", 4, 480, 600), WorkingHoursEntity("t", "vaga-1", 4, 780, 1080))
        assertEquals(at(13), planner(hours = lunch).washAfterPickup(day, 480, wash)?.startsAtEpochMs)
    }

    @Test fun `dia fora da lista fechado ou rodada antiga no caminho nao vende`() {
        assertEquals(emptyList<Int>(), planner(settings.copy(days = setOf(1))).pickups(day, wash, delivery = false))
        assertEquals(emptyList<Int>(), planner(hours = emptyList()).pickups(day, wash, delivery = false))
        assertEquals(emptyList<Int>(), planner(settings.copy(enabled = false)).pickups(day, wash, delivery = false))
        // O horário mudou de 8:30 para 8:00 com um carro já combinado: quem dirige está ocupado.
        val old = booking("a", "vaga-1", at(14), pickup = at(8, 30))
        assertEquals(emptyList<Int>(), planner(booked = listOf(old)).pickups(day, wash, delivery = false))
    }

    @Test fun `plano inteiro confere as tres coisas`() {
        val plan = planner().plan(day, wash, Transport.BOTH, 480, 720, null)
        assertEquals(RoundPlan("vaga-1", at(9), at(10, 10), 480, 720), plan)
        assertNull(planner().plan(day, wash, Transport.BOTH, 480, 600, null))
        assertNull(planner().plan(day, wash, Transport.BOTH, null, 720, null))
        assertEquals(RoundPlan("vaga-1", at(9, 20), at(10, 30), null, 720), planner().plan(day, wash, Transport.DELIVERY, null, 720, at(9, 20)))
        assertNull(planner(booked = listOf(booking("a", "vaga-1", at(9)))).plan(day, wash, Transport.DELIVERY, null, 720, at(9, 20)))
    }

    @Test fun `configuracao vai e volta e o que esta estragado fica desligado`() {
        val full = settings.copy(districts = listOf("Centro", "Jardim América"), days = setOf(1, 6))
        assertEquals(full, RoundSettings.decode(full.encode()))
        assertEquals(RoundSettings(), RoundSettings.decode(""))
        assertNull(RoundSettings.read("{"))
        assertNull(RoundSettings.read(full.encode().replace("480", "9999")))
        assertFalse(RoundSettings.decode("lixo").offersPickup)
        assertEquals(RoundsProblem.TOO_CLOSE, settings.copy(pickups = listOf(Round(480, 1), Round(530, 1))).problem())
        assertEquals(RoundsProblem.NO_ROUND, RoundSettings(enabled = true).problem())
        assertEquals(RoundsProblem.NO_DAY, settings.copy(days = emptySet()).problem())
        assertEquals(RoundsProblem.PAST_MIDNIGHT, settings.copy(deliveries = listOf(Round(1410, 1))).problem())
        assertNull(settings.problem())
        assertEquals(listOf("Centro", "Jardim América"), parseDistricts(" Centro, Jardim  América;centro\n"))
    }

    @Test fun `bairro cortado no limite nao deixa meio emoji`() {
        val name = "a".repeat(RoundSettings.MAX_DISTRICT_LENGTH - 1)
        assertEquals(listOf(name), parseDistricts("$name\uD83D\uDE97"))
    }
}

package com.barberflow.app.screens

import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.RoundsProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** O rascunho da página "Busca e entrega" e os resumos dela. */
class BuscaEntregaDraftTest {
    @Test fun `vem desligada e o padrao de parar de lavar depende das vagas so na primeira vez`() {
        val first = roundsDraft(RoundSettings(), configured = false, bays = 1)
        assertTrue(!first.pickupOn && !first.deliveryOn)
        assertTrue(first.settings.stopWashing)
        assertTrue(!roundsDraft(RoundSettings(), configured = false, bays = 3).settings.stopWashing)
        assertTrue(roundsDraft(RoundSettings(stopWashing = true), configured = true, bays = 3).settings.stopWashing)
    }

    @Test fun `ligar cria um horario e desligar guarda para religar`() {
        val on = roundsDraft(RoundSettings(), configured = false, bays = 1).withPickup(true)
        assertEquals(listOf(Round(8 * 60, 1)), on.settings.pickups)
        assertEquals(listOf(Round(17 * 60, 1)), on.withDelivery(true).settings.deliveries)
        val changed = on.copy(settings = on.settings.copy(pickups = listOf(Round(9 * 60, 3))))
        assertEquals(listOf(Round(9 * 60, 3)), changed.withPickup(false).withPickup(true).settings.pickups)
    }

    @Test fun `so uma lista ligada grava a outra vazia`() {
        val draft = RoundsDraft(true, false, RoundSettings(pickups = listOf(Round(480, 2)), deliveries = listOf(Round(1020, 2))))
        val saved = draft.toSettings()
        assertTrue(saved.enabled)
        assertEquals(listOf(Round(480, 2)), saved.pickups)
        assertTrue(saved.deliveries.isEmpty())
    }

    @Test fun `as duas desligadas salvam desligado sem perder os horarios e sem erro`() {
        val draft = RoundsDraft(false, false, RoundSettings(pickups = listOf(Round(480, 2)), days = emptySet()))
        assertTrue(!draft.toSettings().enabled)
        assertEquals(listOf(Round(480, 2)), draft.toSettings().pickups)
        assertNull(draft.problem())
    }

    @Test fun `erros sao os da configuracao`() {
        val close = RoundsDraft(true, false, RoundSettings(pickups = listOf(Round(480, 1), Round(500, 1))))
        assertEquals(RoundsProblem.TOO_CLOSE.message, close.problem())
        val noDay = RoundsDraft(true, false, RoundSettings(pickups = listOf(Round(480, 1)), days = emptySet()))
        assertEquals(RoundsProblem.NO_DAY.message, noDay.problem())
        // Horário repetido na mesma lista também é perto demais.
        val twice = RoundsDraft(false, true, RoundSettings(deliveries = listOf(Round(1020, 1), Round(1020, 1))))
        assertEquals(RoundsProblem.TOO_CLOSE.message, twice.problem())
    }

    @Test fun `resumo curto`() {
        assertEquals("Desligado", roundsSummary(RoundSettings()))
        assertEquals("Desligado", roundsSummary(RoundSettings(pickups = listOf(Round(480, 1)))))
        assertEquals(
            "Busco às 08:00 · entrego às 17:00",
            roundsSummary(RoundSettings(enabled = true, pickups = listOf(Round(480, 1)), deliveries = listOf(Round(1020, 1)))),
        )
        assertEquals(
            "Busco às 08:00 e 13:00",
            roundsSummary(RoundSettings(enabled = true, pickups = listOf(Round(780, 1), Round(480, 1)))),
        )
    }

    @Test fun `rotulos dos valores`() {
        assertEquals("30 min", tripLabel(30))
        assertEquals("1 hora", tripLabel(60))
        assertEquals("1h30", tripLabel(90))
        assertEquals("2 horas", tripLabel(120))
        assertEquals("Grátis", tripPriceLabel(0))
        assertEquals("R$ 15", tripPriceLabel(1500))
    }

    @Test fun `preco da viagem aceita vazio como gratis e recusa o que passa do teto`() {
        assertEquals(0L, parseTripPrice("  "))
        assertEquals(1550L, parseTripPrice("15,50"))
        assertEquals(100_000L, parseTripPrice("1000"))
        assertNull(parseTripPrice("1000,01"))
        assertNull(parseTripPrice("abc"))
    }
}

package com.barberflow.app.conversation

import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoundTalkTest {
    private val both = RoundSettings(enabled = true, pickups = listOf(Round(480, 3)), deliveries = listOf(Round(1020, 3)), priceCents = 1500)
    private val pickupOnly = both.copy(deliveries = emptyList())
    private val deliveryOnly = both.copy(pickups = emptyList())

    @Test fun `frase clara decide e frase duvidosa pergunta de novo`() {
        mapOf(
            "leva e traz" to Transport.BOTH, "busca e entrega por favor" to Transport.BOTH, "vcs buscam e entregam" to Transport.BOTH,
            "vocês buscam" to Transport.PICKUP, "podem vir buscar" to Transport.PICKUP, "vcs entregam" to Transport.DELIVERY,
            "eu levo" to Transport.OWN, "Eu levo o carro aí" to Transport.OWN, "não precisa" to Transport.OWN, "vou levar" to Transport.OWN,
        ).forEach { (text, expected) -> assertEquals(text, expected, readTransport(text, both)) }
        listOf("buscar", "vou buscar", "levar", "pode pegar", "sim", "não", "vocês buscam?", "1", "ok", "amanhã").forEach { assertNull(it, readTransport(it, both)) }
    }

    @Test fun `com uma viagem so vale sim e nao`() {
        assertEquals(Transport.PICKUP, readTransport("sim", pickupOnly))
        assertEquals(Transport.OWN, readTransport("não", pickupOnly))
        assertEquals(Transport.PICKUP, readTransport("sim, podem buscar", pickupOnly))
        assertEquals(Transport.PICKUP, readTransport("leva e traz", pickupOnly))
        assertNull(readTransport("vocês entregam", pickupOnly))
        assertEquals(Transport.PICKUP, readTransport("sim, por favor", pickupOnly))
        assertEquals(Transport.OWN, readTransport("não, obrigado", pickupOnly))
        assertEquals(Transport.OWN, readTransport("não, eu levo", pickupOnly))
        listOf("não busquem", "não podem buscar", "não quero que busquem").forEach { assertNull(it, readTransport(it, pickupOnly)) }
        assertNull(readTransport("não vocês buscam e entregam", both))
        assertEquals(Transport.DELIVERY, readTransport("sim", deliveryOnly))
        assertEquals(Transport.OWN, readTransport("eu retiro", deliveryOnly))
    }

    @Test fun `pergunta sobre busca no menu`() {
        listOf("Vocês buscam?", "vcs buscam o carro", "tem leva e traz?", "fazem busca e entrega", "vocês entregam em casa?").forEach { assertTrue(it, asksAboutRounds(it)) }
        listOf("quero lavar meu carro", "bom dia", "hb20", "1", "eu vou buscar que horas").forEach { assertFalse(it, asksAboutRounds(it)) }
        assertEquals(
            "🚗 Sim! Buscamos entre 08:00 e 09:00 e entregamos entre 17:00 e 18:00, por R$ 15 cada viagem.",
            roundsAnswer("vocês buscam?", both, true),
        )
        assertEquals("🚗 Sim! Buscamos entre 08:00 e 09:00, por R$ 15.", roundsAnswer("vocês buscam?", pickupOnly, true))
        assertEquals("Não entregamos, mas buscamos entre 08:00 e 09:00.", roundsAnswer("vocês entregam?", pickupOnly.copy(priceCents = 0), false))
    }

    @Test fun `endereco em pedacos com numero e bairro`() {
        assertEquals("Rua das Flores, 123, Centro", cleanAddress("*Rua das Flores*\n123\nCentro "))
        assertEquals("Rua das Flores, 123", joinAddress("Rua das Flores", "123"))
        assertTrue(hasHouseNumber("Rua A, 1"))
        assertTrue(hasHouseNumber("Rua das Flores s/n"))
        assertFalse(hasHouseNumber("Rua das Flores, Centro"))
        assertFalse(hasStreet("123"))
        listOf("sem número", "S/N", "não tem").forEach { assertTrue(it, saysWithoutNumber(it)) }
        assertTrue(isMapLocation("📍 Localização"))
        assertTrue(isMapLocation("https://maps.app.goo.gl/abc123"))
        assertFalse(isMapLocation("Rua do Mapa, 10"))
        assertEquals("Jardim América", servedDistrict("rua b, 20, jardim america", listOf("Centro", "Jardim América")))
        assertNull(servedDistrict("Rua Centrolândia, 5", listOf("Centro")))
        assertTrue(cleanAddress("Rua " + "a".repeat(400)).length <= MAX_ADDRESS_LENGTH)
    }

    @Test fun `mudar de assunto nao vira endereco`() {
        listOf("cancelar", "sim", "não", "beleza", "quanto fica?", "aceita pix", "quero cancelar", "obrigado").forEach { assertTrue(it, isNotAnAddress(it)) }
        listOf("Rua das Flores", "Rua das Flores, 123", "Centro", "Avenida Brasil", "123", "Travessa do Sim, 4").forEach { assertFalse(it, isNotAnAddress(it)) }
    }

    @Test fun `mensagem guardada perde so o endereco`() {
        assertEquals(
            "🏠 *Endereço:* (endereço apagado)\n💰 *Valor:* R$ 70",
            withoutAddress("🏠 *Endereço:* Rua das Flores, 123\n💰 *Valor:* R$ 70"),
        )
        assertEquals("*É no mesmo endereço?*\n(endereço apagado)\n\n1️⃣ Sim", withoutAddress("*É no mesmo endereço?*\nRua A, 1\n\n1️⃣ Sim"))
        assertEquals("🏠 *Qual é o endereço?*\nEscreva rua, número e bairro.", withoutAddress("🏠 *Qual é o endereço?*\nEscreva rua, número e bairro."))
    }

    @Test fun `escolha vai e volta e o preco acompanha as viagens`() {
        val choice = RoundChoice(Transport.BOTH, 480, 1020, "Rua A, 1", true, 3000, 60)
        assertEquals(choice, RoundChoice.decode(choice.encode()))
        assertNull(RoundChoice.decode(""))
        assertNull(RoundChoice.decode("{\"kind\":\"X\"}"))
        assertEquals(1500L, choice.reducedTo(Transport.DELIVERY).feeCents)
        assertEquals(0L, choice.reducedTo(Transport.OWN).feeCents)
        assertEquals("R$ 100 (lavagem R$ 70 + busca e entrega R$ 30)", roundPrice(7000, 3000, Transport.BOTH))
        assertEquals("R$ 70 (busca e entrega grátis)", roundPrice(7000, 0, Transport.BOTH))
        assertNull(roundPrice(0, 0, Transport.PICKUP))
    }

    @Test fun `o numero do nome da rua nao e o da casa`() {
        listOf("Rua 15 de Novembro, Centro", "Av. 9 de Julho", "Rua 7 de Setembro", "Rua 3", "R. 1º de Maio").forEach { assertFalse(it, hasHouseNumber(it)) }
        listOf("Rua 15 de Novembro, 200", "Av 9 de Julho 1500", "Rua 3, 45", "Rua das Flores 123", "Rua 3 sem número", "Quadra 5 casa 3", "Centro 45")
            .forEach { assertTrue(it, hasHouseNumber(it)) }
    }

    @Test fun `pergunta e hora com algarismo nao sao endereco`() {
        listOf("pode ser às 10h?", "pode ser às 10h", "10:30", "às 10", "aceita em 2 vezes?").forEach { assertTrue(it, isNotAnAddress(it)) }
        listOf("Rua das Flores, 123?", "Rua A, 10, depois das 18h", "apto 12, depois das 18h", "45?", "45", "Bloco 10", "Jardim América 10")
            .forEach { assertFalse(it, isNotAnAddress(it)) }
    }

    @Test fun `corrigir quem leva o carro`() {
        assertEquals(Transport.OWN, readTransport("na verdade eu levo", both))
        assertEquals(Transport.PICKUP, readTransport("só a busca mesmo", both))
        assertEquals(Transport.DELIVERY, readTransport("só a entrega", both))
    }

    @Test fun `nao precisa buscar de quem pediu as duas viagens nao tira a entrega`() {
        assertEquals(RoundChange.TRIPS, roundChange("não precisa buscar", Transport.BOTH, both))
        assertEquals(RoundChange.OWN, roundChange("não precisa buscar", Transport.PICKUP, both))
        assertEquals(RoundChange.OWN, roundChange("na verdade eu levo", Transport.BOTH, both))
    }

    @Test fun `so quero buscar nao diz quem faz a viagem`() {
        listOf("só quero buscar", "só quero entregar").forEach { assertEquals(it, null, readTransport(it, both)) }
    }

    @Test fun `dia e preco nao viram endereco`() {
        listOf("próximo sábado", "não, na sexta", "no próximo domingo").forEach { assertEquals(it, RoundChange.DAY, roundChange(it, Transport.BOTH, both)) }
        assertTrue(isNotAnAddress("é R$ 15 a busca?"))
        assertFalse(isNotAnAddress("R 15 de Novembro, 200"))
        listOf("eu busco o carro", "podem entregar mais cedo").forEach { assertFalse(it, completesAddress(it, shown = false)) }
        listOf("apto 302 segunda torre", "em frente à escola", "próximo ao mercado").forEach { assertTrue(it, completesAddress(it, shown = true)) }
    }

    @Test fun `bairro com nome de dia ou de hora continua no endereco`() {
        listOf("Bairro Dom Almir", "bairro Dom Bosco", "bairro Quinta do Sol", "ao lado da padaria Boa Tarde").forEach {
            assertTrue(it, completesAddress(it, shown = false))
            assertTrue(it, completesAddress(it, shown = true))
        }
        assertTrue(completesAddress("Dom Almir", shown = false))
        listOf("pode ser no próximo sábado", "próximo domingo cedo", "perto do meio dia", "perto das 5 da tarde", "pode ser mais perto do meio dia").forEach {
            assertFalse(it, completesAddress(it, shown = true))
            assertFalse(it, completesAddress(it, shown = false))
        }
    }
}

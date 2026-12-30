package com.barberflow.app.agenda

import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.bayId
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.ProfessionalEntity
import com.barberflow.app.data.ServiceEntity
import com.barberflow.app.data.WorkingHoursEntity
import com.barberflow.app.screens.SizeDraft
import com.barberflow.app.screens.readSizeDrafts
import com.barberflow.app.screens.washCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class VagasTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2027, 1, 7)
    private val bays = listOf(ProfessionalEntity(bayId(1), "Vaga 1"), ProfessionalEntity(bayId(2), "Vaga 2"))
    private val wash = ServiceEntity("s", "Completa", 60, 7000, true, "HATCH")
    private val hours = bays.map { WorkingHoursEntity("h-${it.id}", it.id, day.dayOfWeek.value, 480, 1080) }
    private fun at(time: String) = day.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
    private fun booked(id: String, bay: Int, from: String, to: String, car: String = "Gol") =
        AppointmentEntity(id, "c", bayId(bay), "s", at(from), at(to), STATUS_CONFIRMED, 0L, car = car)

    private fun bayAt(time: String, encaixe: Boolean, vararg booked: AppointmentEntity) =
        firstFreeBay(bays, day, LocalTime.parse(time), wash, encaixe, at("07:00"), zone, hours, emptyList(), booked.toList())?.id

    @Test fun `o carro vai para a primeira vaga livre e para nenhuma quando lotou`() {
        assertEquals(bayId(1), bayAt("09:00", false))
        assertEquals(bayId(2), bayAt("09:00", false, booked("a", 1, "09:00", "10:00")))
        assertNull(bayAt("09:00", true, booked("a", 1, "09:00", "10:00"), booked("b", 2, "09:00", "10:00")))
    }

    @Test fun `faixas livres das vagas aparecem uma vez so`() {
        fun slot(bay: Int, from: String, to: String) =
            AgendaTimelineRow.FreeSlot(day, LocalTime.parse(from), LocalTime.parse(to), bayId(bay))
        val merged = mergeFreeSlots(listOf(slot(2, "09:00", "12:00"), slot(1, "08:00", "10:00"), slot(1, "14:00", "15:00"), slot(2, "14:00", "00:00")))
        assertEquals(listOf("08:00-12:00", "14:00-00:00"), merged.map { "${it.time}-${it.endTime}" })
    }

    @Test fun `remarcar olha todas as vagas ativas comecando pela do carro`() {
        assertEquals(listOf(bayId(2), bayId(1)), baysFor(bays, bayId(2)))
        assertEquals(listOf(bayId(1)), baysFor(listOf(bays[0], bays[1].copy(active = false)), bayId(2)))
    }

    @Test fun `a vaga nunca aparece no lugar do carro`() {
        assertEquals("HB20 branco", carOrName(booked("a", 1, "09:00", "10:00", "HB20 branco"), bays[0], "Profissional"))
        assertEquals("", carOrName(booked("a", 1, "09:00", "10:00", ""), bays[0], "Profissional"))
        assertEquals("Completa", joinDetails("Completa", ""))
    }

    @Test fun `na lavagem vai da hora marcada ate uma hora depois do fim`() {
        val car = listOf(booked("a", 1, "09:00", "10:00"))
        assertTrue(carsInWash(car, at("08:59")).isEmpty())
        assertEquals(1, carsInWash(car, at("09:00")).size)
        assertEquals(1, carsInWash(car, at("10:59")).size)
        assertTrue(carsInWash(car, at("11:00")).isEmpty())
    }

    @Test fun `aviso de pronto e numero do whatsapp`() {
        assertEquals("✨ Oi, Marcos! Seu carro (HB20 branco) está pronto.\n🚗 Pode vir buscar!", carReadyMessage("Marcos Silva", "HB20 branco"))
        assertEquals("✨ Seu carro está pronto.\n🚗 Pode vir buscar!", carReadyMessage("", ""))
        assertEquals("5534999990000", whatsAppNumber("(34) 99999-0000"))
        assertEquals("5534999990000", whatsAppNumber("+55 34 99999-0000"))
        assertNull(whatsAppNumber("99999-0000"))
        assertNull(whatsAppNumber(""))
    }

    @Test fun `servico aparece uma vez com a faixa de preco`() {
        val card = washCards(listOf(wash, wash.copy(id = "p", priceCents = 10000, carSize = "SUV"), wash.copy(id = "m", active = false, carSize = "MOTO"))).single()
        assertEquals("Completa", card.name)
        assertEquals("De R$ 70 a R$ 100", card.summary.replace("\u00a0", " ").replace(",00", ""))
        assertEquals(listOf(CarSize.HATCH, CarSize.SUV), card.prices.map { it.size })
    }

    @Test fun `tabela vazia ou pela metade diz o que falta`() {
        val empty = CarSize.entries.map { SizeDraft() }
        assertEquals("Preencha o preço de pelo menos um tamanho.", readSizeDrafts(empty).second)
        assertEquals("Informe quantos minutos leva em Hatch.", readSizeDrafts(listOf(SizeDraft("70")) + empty.drop(1)).second)
        val (prices, problem) = readSizeDrafts(listOf(SizeDraft("70,50", "60")) + empty.drop(1))
        assertNull(problem)
        assertEquals(7050L, prices.single().priceCents)
    }
}

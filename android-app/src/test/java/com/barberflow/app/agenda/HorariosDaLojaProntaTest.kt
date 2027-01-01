package com.barberflow.app.agenda

import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.TimeBlockEntity
import com.barberflow.app.data.WorkingHoursEntity
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A loja de exemplo inteira (2 vagas, 18 serviços, 30 a 300 min): todo dia em que o serviço cabe numa vaga precisa aparecer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HorariosDaLojaProntaTest {
    private val zone = ZoneId.of("America/Sao_Paulo")

    @Test fun `nenhum servico da loja pronta perde um dia em que cabe`() {
        val tables = JSONObject(File("../modelos/lava-jato-pronto.json").readText()).getJSONObject("tables")
        fun rows(name: String) = tables.getJSONArray(name).let { list: JSONArray -> (0 until list.length()).map(list::getJSONObject) }
        val hours = rows("working_hours").map { WorkingHoursEntity(it.getString("id"), it.getString("professionalId"), it.getInt("dayOfWeek"), it.getInt("startMinute"), it.getInt("endMinute")) }
        val blocks = rows("time_blocks").map { TimeBlockEntity(it.getString("id"), it.getString("professionalId"), it.getLong("startsAtEpochMs"), it.getLong("endsAtEpochMs"), "") }
        val booked = rows("appointments").map {
            AppointmentEntity(it.getString("id"), "c", it.getString("professionalId"), it.getString("serviceId"), it.getLong("startsAtEpochMs"), it.getLong("endsAtEpochMs"), it.getString("status"))
        }
        val bays = rows("professionals").map { it.getString("id") }
        val index = FreeSlotsIndex(hours, blocks, booked)
        val lost = mutableListOf<String>()
        var longDays = 0
        for (service in rows("services")) {
            val durationMs = service.getInt("durationMinutes") * 60_000L
            for (day in 0L until 30L) {
                val date = LocalDate.of(2026, 12, 31).plusDays(day)
                val now = date.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
                val fits = (7 * 12 until 19 * 12).any { step ->
                    bays.any { encaixeValido(date, LocalTime.of(step / 12, step % 12 * 5), durationMs, now, zone, hours, blocks, booked, it) == EncaixeResultado.Ok }
                }
                if (fits && durationMs >= 240 * 60_000L) longDays++
                if (fits != bays.any { index.hasAnyFreeSlot(date, durationMs, now, zone, it) }) lost += "${service.getString("name")} ${service.getString("carSize")} $date"
            }
        }
        assertTrue("o arquivo precisa ter dias em que cabe serviço longo", longDays > 20)
        assertEquals(emptyList<String>(), lost)
    }

    @Test fun `com ate dez vagas a lista nao enche e toda opcao cabe em alguma vaga`() {
        val random = java.util.Random(1012027L)
        val day = LocalDate.of(2027, 1, 7)
        fun at(minute: Int) = day.atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
        var longest = 0
        var thinned = 0
        repeat(2_000) { round ->
            val bays = (1..1 + random.nextInt(10)).map { "vaga-$it" }
            val hours = bays.map { WorkingHoursEntity(it, it, day.dayOfWeek.value, 480, 1080) }
            val trips = if (random.nextBoolean()) roundBlocks(RoundSettings(), listOf(AppointmentEntity("t", "c", "vaga-1", "s", at(0), at(1), "CONFIRMED", pickupAtEpochMs = at(480 + random.nextInt(20) * 15), roundMinutes = 60)), bays) else emptyList()
            val booked = bays.flatMap { bay ->
                var cursor = 480 + random.nextInt(60)
                List(random.nextInt(8)) { n ->
                    val end = cursor + listOf(30, 40, 45, 70, 75, 90, 105, 135, 240)[random.nextInt(9)]
                    AppointmentEntity("$bay-$n", "c", bay, "s", at(cursor), at(end), "CONFIRMED").also { cursor = end + random.nextInt(3) * 7 }
                }
            }
            val duration = listOf(30, 40, 70, 90, 120, 135, 240, 300)[random.nextInt(8)] * 60_000L
            val now = at(if (random.nextBoolean()) 420 else 480 + random.nextInt(600))
            val index = FreeSlotsIndex(hours, trips, booked)
            val perBay = bays.map { index.freeSlots(day, duration, now, zone, it) }
            val grid = { time: LocalTime -> index.isGridStart(day, time, duration, zone, "vaga-1") }
            val joined = joinBayStarts(perBay, grid)
            val all = perBay.flatten().toSet()
            val label = "rodada $round"
            assertEquals(label, all.isEmpty(), joined.isEmpty())
            assertEquals("$label: a primeira opção fica", all.minOrNull(), joined.firstOrNull())
            assertEquals(label, joined.distinct().sorted(), joined)
            assertTrue("$label: a grade fica inteira", joined.containsAll(all.filter(grid)))
            for (time in joined) {
                assertTrue("$label $time", bays.any { encaixeValido(day, time, duration, now, zone, hours, trips, booked, it) == EncaixeResultado.Ok })
            }
            if (bays.size == 1) assertEquals(label, perBay.single(), joined)
            else assertTrue("$label: $joined", joined.count { !grid(it) } <= 20)
            longest = maxOf(longest, joined.size)
            thinned += all.size - joined.size
        }
        assertTrue("maior lista: $longest", longest <= 40)
        assertTrue("o sorteio precisa exercitar o corte", thinned > 1_000)
    }
}

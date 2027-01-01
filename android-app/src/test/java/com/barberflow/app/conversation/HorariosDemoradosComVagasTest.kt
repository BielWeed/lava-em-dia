package com.barberflow.app.conversation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.BotSettingsEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.LocalConversationSettings
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.SizePrice
import com.barberflow.app.data.WorkingHoursEntity
import com.barberflow.app.data.mirrorBays
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Higienização de 4 horas num lava-jato com duas vagas, das 8h às 18h: o robô negava o dia com a vaga livre por horas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HorariosDemoradosComVagasTest {
    private lateinit var db: AppDatabase
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 9, 16) // quarta
    private var event = 0
    private fun at(time: String) = today.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
    private val rounds = RoundSettings(
        enabled = true, pickups = listOf(Round(630, 3)), deliveries = listOf(Round(1020, 3)), stopWashing = true, priceCents = 1500, days = (1..6).toSet(),
    )

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        db.dao().saveSettings(BotSettingsEntity(paused = false, timezone = zone.id))
        listOf("marcos", "ana", "leo", "outro").forEach { db.dao().saveClient(ClientEntity(it, it.replaceFirstChar(Char::uppercase), "")) }
        val patio = PatioStore(db)
        patio.ensureFirstBay()
        for (day in 1..6) db.dao().saveWorkingHours(WorkingHoursEntity("h$day", bayId(1), day, 480, 1080))
        mirrorBays(db.dao(), bayId(1))
        patio.setBayCount(2, at("07:00"))
        patio.saveWash(null, "Higienizacao", listOf(SizePrice(CarSize.HATCH, 25_000, 240)))
    }

    @After fun cleanup() = db.close()

    private suspend fun car(bay: Int, from: String, until: String, pickup: String? = null) {
        val service = db.dao().activeServices().single().id
        db.dao().insertAppointment(
            AppointmentEntity("c$bay-$from", "outro", bayId(bay), service, at(from), at(until), "CONFIRMED", 7000, pickupAtEpochMs = pickup?.let(::at) ?: 0, roundMinutes = 60),
        )
    }

    private suspend fun send(client: String, text: String, now: String = "07:00") =
        PersistentConversationCoordinator(db).process("e${event++}", "chat-$client", client, text, at(now))

    /** Vai até a pergunta do dia; [transport] é a resposta de quem leva o carro, quando há busca e entrega. */
    private suspend fun days(client: String, now: String = "07:00", transport: String? = null): String {
        for (text in listOf("oi", "1", "hb20 branco")) send(client, text, now)
        val reply = send(client, "higienizacao", now).reply!!
        return if (transport == null) reply else send(client, transport, now).reply!!
    }

    private suspend fun timesToday(client: String, now: String = "07:00", transport: String? = null): List<String> {
        val days = days(client, now, transport)
        assertTrue(days, "1️⃣ Hoje 16/09" in days)
        send(client, "1", now)
        return MenuSnapshot.read(db.menus().get("chat-$client"))!!.also { assertEquals("TIME", it.kind) }.items.map { it.id }
    }

    @Test fun `com as duas vagas ocupadas de manha o fim de cada carro vira horario e cada vaga recebe um so`() = runBlocking {
        car(1, "11:00", "12:30")
        car(2, "11:00", "12:30")
        for (client in listOf("marcos", "ana")) {
            assertEquals(listOf("12:30"), timesToday(client))
            send(client, "1")
            assertEquals(Step.COMPLETE, send(client, "1").session.step)
        }
        val booked = db.dao().futureConfirmedAppointmentsWithPrefix("vaga-", at("12:00"))
        assertEquals(setOf(bayId(1), bayId(2)), booked.map { it.professionalId }.toSet())
        assertEquals(listOf(at("12:30"), at("12:30")), booked.map { it.startsAtEpochMs })
        assertFalse("as duas vagas estão cheias", "Hoje 16/09" in days("leo"))
    }

    @Test fun `remarcar pelo robo com duas vagas oferece outra hora e muda a mesma marcacao`() = runBlocking {
        car(1, "11:00", "12:30")
        car(2, "11:00", "12:30")
        assertEquals(listOf("12:30"), timesToday("marcos"))
        send("marcos", "1")
        val mine = send("marcos", "1").bookingId!!
        for (text in listOf("quero mudar o horário da minha lavagem", "1")) send("marcos", text)
        val days = send("marcos", "1").reply!!
        assertTrue(days, "1️⃣ Hoje 16/09" in days)
        send("marcos", "1")
        // 12:30 é a hora atual e era a única do dia: entra a meia hora seguinte, uma vez só, mesmo valendo nas duas vagas.
        assertEquals(listOf("13:00"), MenuSnapshot.read(db.menus().get("chat-marcos"))!!.items.map { it.id })
        send("marcos", "1")
        assertEquals(Step.COMPLETE, send("marcos", "1").session.step)
        val booked = db.dao().futureConfirmedAppointmentsWithPrefix("vaga-", at("12:00"))
        assertEquals(listOf(mine to at("13:00")), booked.map { it.id to it.startsAtEpochMs })
    }

    @Test fun `uma vaga ocupada ainda oferece a outra`() = runBlocking {
        car(1, "11:00", "12:30")
        assertEquals(listOf("08:00", "12:00", "12:30"), timesToday("marcos"))
    }

    @Test fun `hoje no meio do dia com as vagas vazias oferece a proxima meia hora`() = runBlocking {
        assertEquals(listOf("12:30"), timesToday("marcos", now = "12:05"))
    }

    @Test fun `o fim da busca conta quando quem busca e quem lava`() = runBlocking {
        LocalConversationSettings(db).saveRounds(rounds)
        // Busca das 10:30 às 11:30 fecha as duas vagas; a 1 ainda lava até 12:10.
        car(1, "11:30", "12:10", pickup = "10:30")
        val offered = timesToday("marcos", transport = "1")
        assertEquals("11:30", offered.first())
        assertFalse("às 8h a lavagem cruzaria a busca", "08:00" in offered)
        send("marcos", "1")
        val done = send("marcos", "1")
        assertEquals(done.reply, Step.COMPLETE, done.session.step)
        assertEquals(bayId(2), db.dao().appointment(done.bookingId!!)!!.professionalId)
    }

    @Test fun `com outra pessoa buscando a viagem nao ocupa vaga`() = runBlocking {
        LocalConversationSettings(db).saveRounds(rounds.copy(stopWashing = false))
        car(1, "11:30", "12:10", pickup = "10:30")
        assertEquals("08:00", timesToday("marcos", transport = "1").first())
    }

    @Test fun `quem quer a entrega so ve horario que fica pronto antes dela`() = runBlocking {
        LocalConversationSettings(db).saveRounds(rounds)
        car(1, "11:00", "12:30")
        car(2, "08:00", "13:30")
        // 12:30 fica pronto 16:30, antes da entrega das 17h. Às 13:30 na vaga 2 ficaria pronto 17:30.
        assertEquals(listOf("12:30"), timesToday("marcos", transport = "4"))
    }
}

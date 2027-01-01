package com.barberflow.app.messaging

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.conversation.CarSize
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.BotSettingsEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.LocalConversationSettings
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.SizePrice
import com.barberflow.app.data.WorkingHoursEntity
import java.time.Instant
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

/** Busca e entrega pelo caminho das mensagens de verdade: rajada, localização, resposta automática e o "0" para voltar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BuscaEntregaCaminhoRealTest {
    private lateinit var db: AppDatabase
    private val chat = "wa:" + "b".repeat(64)
    private var clock = Instant.parse("2026-09-16T11:00:00Z").toEpochMilli() // quarta, 08:00 em São Paulo
    private var number = 0
    private val fake = FakeMessagingAdapter()

    private fun event(body: String, media: Boolean = false) = OperationalEvent("e${number++}", body, clock, own = false, media = media)

    private suspend fun receive(vararg events: OperationalEvent): String? {
        val before = fake.sent.size
        OperationalMessageProcessor(db, fake, { true }, now = { clock })
            .process(OperationalBatch(chat, OperationalIdentitySource.SHORTCUT, "Marcos", events.toList()))
        clock += 60_000
        return fake.sent.drop(before).lastOrNull()?.second
    }
    private suspend fun say(vararg texts: String): String? = texts.map { receive(event(it)) }.last()
    private fun has(reply: String?, vararg parts: String) = parts.forEach { assertTrue("faltou \"$it\" em:\n$reply", it in reply.orEmpty()) }

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        db.dao().saveSettings(BotSettingsEntity(paused = false))
        db.dao().saveClient(ClientEntity("client", "Marcos", ""))
        PatioStore(db).setBayCount(1, clock)
        for (day in 1..6) db.dao().saveWorkingHours(WorkingHoursEntity("h$day", "vaga-1", day, 480, 1080))
        PatioStore(db).saveWash(null, "Lavagem completa", listOf(SizePrice(CarSize.HATCH, 7000, 70)))
        LocalConversationSettings(db).saveRounds(
            RoundSettings(
                enabled = true, pickups = listOf(Round(480, 3)), deliveries = listOf(Round(1020, 3)), stopWashing = true, priceCents = 1500, days = (1..6).toSet(),
            ),
        )
        val bindings = ConversationBindings(db)
        bindings.observe(chat, "Marcos", clock)
        assertTrue(bindings.link(chat, "client"))
        assertTrue(bindings.resume(chat, 0))
    }

    @After fun teardown() = db.close()

    @Test fun `resposta automatica que fala de busca nao conversa sem fim`() = runBlocking {
        say("oi")
        repeat(6) { say("Fazemos busca e entrega, peça aqui") }
        assertEquals("HUMAN", db.dao().conversation(chat)!!.step)
        assertTrue("respondeu ${fake.sent.size} vezes", fake.sent.size <= 5)
    }

    @Test fun `endereco em tres mensagens seguidas vira um so`() = runBlocking {
        has(say("oi", "1", "hb20 branco", "lavagem completa", "2", "1"), "Qual é o endereço?")
        has(receive(event("Rua das Flores"), event("123"), event("Centro")), "*Endereço:* Rua das Flores, 123, Centro")
        has(say("1"), "Horário confirmado")
        assertEquals("Rua das Flores, 123, Centro", db.dao().upcoming("client", 0).single().address)
        assertEquals("a conversa encerrada não guarda o endereço", "", db.dao().conversation(chat)!!.transport)
    }

    @Test fun `sim repetido no mesmo endereco nao vira numero da casa`() = runBlocking {
        val old = clock - 7 * 86_400_000L
        db.dao().insertAppointment(
            AppointmentEntity("old", "client", "vaga-1", db.dao().activeServices().single().id, old, old + 4_200_000L, "CONFIRMED", 7000,
                pickupAtEpochMs = old - 3_600_000L, roundMinutes = 60, address = "Rua das Flores, Centro"),
        )
        has(say("oi", "1", "hb20 branco", "lavagem completa", "2", "1"), "É no mesmo endereço?")
        has(receive(event("1"), event("1")), "Qual é o número?")
        has(say("45"), "Rua das Flores, Centro, 45")
    }

    @Test fun `localizacao pede por escrito so quando o robo perguntou o endereco`() = runBlocking {
        say("oi")
        assertEquals(null, receive(event("📍 Localização", media = true)))
        say("1", "hb20 branco", "lavagem completa", "2", "1")
        has(receive(event("📍 Localização", media = true)), "Não consigo abrir a localização por aqui. Escreva rua, número e bairro.")
        has(say("Rua das Flores, 123"), "Confira")
    }

    @Test fun `faltando menos de uma hora chama o dono e diz por que`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        val id = db.dao().upcoming("client", 0).single().id
        clock = Instant.parse("2026-09-17T10:20:00Z").toEpochMilli() // 07:20; a busca é às 08:00
        say("oi", "quero cancelar")
        say("1")
        has(say("2"), "A busca do seu carro já está perto.")
        assertEquals("CONFIRMED", db.dao().appointment(id)!!.status)
        assertEquals("HUMAN", db.dao().conversation(chat)!!.step)
        val back = say("0")
        assertFalse("o 0 volta ao atendimento automático", back.isNullOrBlank())
    }

    private suspend fun untilAddress() = has(say("oi", "1", "hb20 branco", "lavagem completa", "2", "1"), "Qual é o endereço?")

    @Test fun `hora escrita antes de a pergunta do endereco sair nao vira endereco`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2")
        has(receive(event("1"), event("pode ser às 10h")), "Qual é o endereço?")
        has(say("Rua das Flores, 123"), "*Endereço:* Rua das Flores, 123\n")
    }

    @Test fun `endereco inteiro antes de a pergunta sair continua valendo`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2")
        has(receive(event("1"), event("Rua das Flores, 123")), "*Endereço:* Rua das Flores, 123\n")
    }

    @Test fun `dia trocado logo depois do endereco nao e colado nele`() = runBlocking {
        untilAddress()
        val reply = receive(event("Rua das Flores, 123, Centro"), event("na verdade é na sexta"))
        has(reply, "Qual dia pode ser?")
        assertFalse(reply, "na verdade" in reply.orEmpty())
        // O endereço não se perde.
        has(say("2"), "sexta, 18/09/2026", "*Endereço:* Rua das Flores, 123, Centro\n")
    }

    @Test fun `so a busca logo depois do endereco nao segue cobrando a entrega`() = runBlocking {
        untilAddress()
        val reply = receive(event("Rua das Flores, 123, Centro"), event("só a busca mesmo"))
        has(reply, "Como o carro vem e volta?")
        assertFalse(reply, "só a busca mesmo" in reply.orEmpty())
    }

    @Test fun `referencia comprida apartamento e frase com nao entram no endereco`() = runBlocking {
        untilAddress()
        has(
            receive(event("Rua das Flores, 123, Centro"), event("ao lado da padaria do João, portão azul de ferro")),
            "Rua das Flores, 123, Centro, ao lado da padaria do João, portão azul de ferro",
        )
        say("0", "1", "1", "lavagem completa", "2", "1", "2")
        has(receive(event("Rua Nova, 55"), event("302")), "Rua Nova, 55, 302")
        say("0", "1", "1", "lavagem completa", "2", "1", "2")
        has(receive(event("Rua Nova, 55"), event("o portão não tem campainha")), "Rua Nova, 55, o portão não tem campainha")
    }

    @Test fun `mudar a entrega com o carro no lava-jato chama o dono e diz por que`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        clock = Instant.parse("2026-09-17T14:00:00Z").toEpochMilli() // 11:00; a entrega é às 17:00
        say("oi")
        has(say("2"), "A entrega do seu carro está marcada para hoje, entre 17:00 e 18:00.", "Vou chamar o lava-jato", "número 0")
        assertEquals("HUMAN", db.dao().conversation(chat)!!.step)
        assertEquals("CONFIRMED", db.dao().upcoming("client", 0).single().status)
    }

    @Test fun `vocês buscam no segundo balao e respondido`() = runBlocking {
        has(receive(event("oi"), event("vocês buscam?")), "Buscamos entre 08:00 e 09:00", "1️⃣ *Marcar lavagem*")
        has(say("1"), "carro")
    }

    @Test fun `eu levo antes de a pergunta do dia sair tira a viagem`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa")
        val reply = receive(event("2"), event("na verdade eu levo"))
        has(reply, "Hoje 16/09")
        assertFalse(reply, "Buscamos" in reply.orEmpty())
    }

    @Test fun `outro dia antes de a pergunta do endereco sair volta aos dias`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2")
        has(receive(event("1"), event("na verdade sexta")), "Qual dia pode ser?")
    }

    @Test fun `robo de outra loja que fala de busca desde a primeira mensagem para`() = runBlocking {
        repeat(8) { say("Fazemos busca e entrega, peça aqui") }
        assertEquals("HUMAN", db.dao().conversation(chat)!!.step)
        assertTrue("respondeu ${fake.sent.size} vezes", fake.sent.size <= 5)
    }

    @Test fun `robo de outra loja para mesmo com horario marcado`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        val before = fake.sent.size
        repeat(8) { say("Fazemos busca e entrega, peça aqui") }
        assertEquals("HUMAN", db.dao().conversation(chat)!!.step)
        assertTrue("respondeu ${fake.sent.size - before} vezes", fake.sent.size - before <= 5)
    }

    @Test fun `mudar o horario no segundo balao abre a lista`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        has(receive(event("menu"), event("quero mudar o horário da minha lavagem")), "Lavagem completa, HB20 branco")
    }

    @Test fun `robo de outra loja que fala em cancelar nao conversa sem fim`() = runBlocking {
        say("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        val before = fake.sent.size
        repeat(8) { say("Olá! Para marcar, mudar ou cancelar o seu horário de atendimento conosco, digite uma das opções") }
        assertEquals("HUMAN", db.dao().conversation(chat)!!.step)
        assertTrue("respondeu ${fake.sent.size - before} vezes", fake.sent.size - before <= 5)
    }

    @Test fun `proximo sabado logo depois do endereco nao e colado nele`() = runBlocking {
        untilAddress()
        val reply = receive(event("Rua das Flores, 123, Centro"), event("pode ser no próximo sábado"))
        has(reply, "Qual dia pode ser?")
        assertFalse(reply, "próximo" in reply.orEmpty())
    }

    @Test fun `outro dia antes de a pergunta do mesmo endereco sair volta aos dias`() = runBlocking {
        untilAddress()
        say("Rua A, 10", "1", "menu", "1", "hb20 branco", "lavagem completa", "2")
        has(receive(event("1"), event("na verdade sexta")), "Qual dia pode ser?")
    }

    @Test fun `bairro com nome de dia logo depois da rua entra no endereco`() = runBlocking {
        untilAddress()
        has(receive(event("Rua das Flores, 123"), event("Bairro Dom Almir")), "Rua das Flores, 123, Bairro Dom Almir")
    }
}

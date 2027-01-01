package com.barberflow.app.conversation

import com.barberflow.app.data.TimeBlockEntity
import com.barberflow.app.agenda.SeenWarnings
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.epochAt
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.BookingStore
import com.barberflow.app.data.BotSettingsEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.LocalConversationSettings
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.SizePrice
import com.barberflow.app.data.WorkingHoursEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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

/** Busca e entrega de ponta a ponta, com o banco de verdade: o que o cliente escreve e o que o robô responde. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoundsConversationTest {
    private lateinit var db: AppDatabase
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val now = Instant.parse("2026-09-16T11:00:00Z").toEpochMilli() // quarta, 08:00 em São Paulo
    private val tomorrow = LocalDate.of(2026, 9, 17)
    private var event = 0
    private val transcript = StringBuilder()
    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = epochAt(day, hour * 60 + minute, zone)!!

    private val one = RoundSettings(
        enabled = true, pickups = listOf(Round(480, 3)), deliveries = listOf(Round(1020, 3)), stopWashing = true, priceCents = 1500, days = (1..6).toSet(),
    )

    private suspend fun send(text: String, client: String = "client", at: Long = now): ProcessResult {
        val result = PersistentConversationCoordinator(db).process("e-${event++}", "chat-$client", client, text, at)
        transcript.append("CLIENTE: $text\nROBO: ${result.reply}\n\n")
        return result
    }
    private suspend fun say(text: String, client: String = "client", at: Long = now): String =
        requireNotNull(send(text, client, at).reply) { "sem resposta a: $text\n$transcript" }
    private suspend fun upTo(vararg texts: String, client: String = "client"): String = texts.map { say(it, client) }.last()
    private fun has(reply: String, vararg parts: String) = parts.forEach { assertTrue("faltou \"$it\" em:\n$reply\n----\n$transcript", it in reply) }
    private fun hasNot(reply: String, vararg parts: String) = parts.forEach { assertFalse("sobrou \"$it\" em:\n$reply", it in reply) }
    private suspend fun use(settings: RoundSettings) = LocalConversationSettings(db).saveRounds(settings)

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        db.dao().saveSettings(BotSettingsEntity(paused = false))
        listOf("client" to "Marcos", "ana" to "Ana", "leo" to "Leo", "bia" to "Bia").forEach { (id, name) -> db.dao().saveClient(ClientEntity(id, name, "")) }
        val patio = PatioStore(db)
        patio.setBayCount(1, now)
        for (day in 1..6) db.dao().saveWorkingHours(WorkingHoursEntity("h$day", "vaga-1", day, 480, 1080))
        patio.saveWash(null, "Lavagem completa", listOf(SizePrice(CarSize.HATCH, 7000, 70), SizePrice(CarSize.MOTO, 2500, 30)))
        patio.saveWash(null, "Higienizacao", listOf(SizePrice(CarSize.HATCH, 30000, 600)))
        use(one)
    }

    @After fun cleanup() = db.close()

    @Test fun `um horario so - do oi ate confirmado, remarcar e chamar o dono em cima da hora`() = runBlocking {
        val question = upTo("oi", "1", "hb20 branco", "lavagem completa")
        has(question, "🚗 *Como o carro vem e volta?*", "1️⃣ *Eu levo e eu retiro*", "2️⃣ *Vocês buscam e entregam* — R$ 30", "3️⃣ *Vocês buscam*, eu retiro — R$ 15", "4️⃣ Eu levo, *vocês entregam* — R$ 15", "0️⃣ Menu principal")
        val days = say("2")
        has(days, "*Buscamos entre 08:00 e 09:00 e entregamos entre 17:00 e 18:00. Qual dia pode ser?*", "Hoje não temos mais busca.", "1️⃣ Amanhã 17/09", "*Eu levo o carro*")
        hasNot(days, "Hoje 16/09")
        has(say("1"), "🏠 *Qual é o endereço?*", "Escreva rua, número e bairro.")
        val review = say("Rua das Flores, 123, Centro")
        has(
            review, "📋 *Confira", "🚗 *Carro:* HB20 branco (hatch)", "🚿 *Serviço:* Lavagem completa", "📅 *Dia:* quinta, 17/09/2026",
            "⏰ *Busca:* entre 08:00 e 09:00", "⏰ *Entrega:* entre 17:00 e 18:00", "🏠 *Endereço:* Rua das Flores, 123, Centro",
            "💰 *Valor:* R$ 100 (lavagem R$ 70 + busca e entrega R$ 30)", "1️⃣ *Confirmar*", "2️⃣ *Corrigir*",
        )
        hasNot(review, "*Hora:*", "Duração", "Pronto:")
        val booked = send("1")
        has(booked.reply!!, "✅ *Horário confirmado*, *Marcos*!", "⏰ *Busca:* entre 08:00 e 09:00", "🔑 Alguém precisa estar no local para entregar e receber a chave.")
        hasNot(booked.reply!!, "Te esperamos", "Duração", "{{", "Vaga")
        val saved = requireNotNull(db.dao().appointment(booked.bookingId!!))
        assertEquals(at(tomorrow, 8), saved.pickupAtEpochMs)
        assertEquals(at(tomorrow, 9), saved.startsAtEpochMs)
        assertEquals(at(tomorrow, 17), saved.deliveryAtEpochMs)
        assertEquals(listOf(7000L, 3000L), listOf(saved.priceCents, saved.transportFeeCents))
        assertEquals("Rua das Flores, 123, Centro", saved.address)

        has(say("quero remarcar"), "Lavagem completa, HB20 branco", "busca às 08:00")
        has(say("1"), "*Reagendar*")
        val otherDays = say("1")
        has(otherDays, "Qual dia pode ser?", "1️⃣ sex. 18/09", "*Eu levo o carro*")
        hasNot(otherDays, "17/09", "Amanhã")
        val again = say("1")
        has(again, "*Novo horário:*", "sexta, 18/09/2026", "⏰ *Busca:* entre 08:00 e 09:00", "R$ 100 (lavagem R$ 70 + busca e entrega R$ 30)")
        has(say("1"), "🔄 *Agendamento reagendado*, *Marcos*!", "sexta, 18/09/2026")
        val moved = requireNotNull(db.dao().appointment(saved.id))
        assertEquals(at(tomorrow.plusDays(1), 8), moved.pickupAtEpochMs)
        assertEquals(at(tomorrow.plusDays(1), 17), moved.deliveryAtEpochMs)
        assertEquals(3000L, moved.transportFeeCents)

        val late = at(tomorrow.plusDays(1), 7, 30)
        say("agendamentos", at = late)
        say("1", at = late)
        val close = send("2", at = late)
        assertEquals(Step.HUMAN, close.session.step)
        assertEquals("CONFIRMED", db.dao().appointment(saved.id)!!.status)
        println(transcript)
    }

    private suspend fun untilReview(first: String): String {
        var reply = first
        repeat(6) {
            if ("Confira" in reply) return reply
            reply = say(if ("Qual é o endereço?" in reply) "Rua das Flores, 123, Centro" else "1")
        }
        return reply
    }

    @Test fun `eu levo o carro tira a busca e a taxa dela, e a entrega continua`() = runBlocking {
        val days = upTo("oi", "1", "hb20 branco", "lavagem completa", "2")
        val option = days.lines().first { "*Eu levo o carro*" in it }.first().toString()
        val review = untilReview(say(option))
        has(review, "⏰ *Entrega:* entre 17:00 e 18:00", "R$ 85 (lavagem R$ 70 + entrega R$ 15)")
        hasNot(review, "*Busca:*")
        val booked = send("1")
        val saved = requireNotNull(db.dao().appointment(requireNotNull(booked.bookingId)))
        assertEquals(0L, saved.pickupAtEpochMs)
        assertTrue(saved.deliveryAtEpochMs >= saved.endsAtEpochMs)
        assertEquals(1500L, saved.transportFeeCents)
    }

    @Test fun `formal e curto falam de busca sem emoji`() = runBlocking {
        for ((style, client) in listOf("FORMAL" to "client", "ENXUTO" to "ana")) {
            val before = transcript.length
            db.dao().saveConversationPreferences(requireNotNull(db.dao().conversationPreferences()).copy(stylePresetId = style))
            var reply = upTo("oi", "1", "hb20 branco", "lavagem completa", "2", client = client)
            repeat(6) { if ("*Endereço:*" !in reply) reply = say(if ("endereço?" in reply) "Rua das Flores, 123, Centro" else "1", client) }
            has(reply, "*Busca:*", "*Entrega:*", "Rua das Flores, 123, Centro", "R$ 100")
            has(say("1", client), "chave")
            listOf("🚗", "🏠", "⏰", "🔑", "📅", "💰", "🚿").forEach { assertFalse("$style tem $it\n$transcript", it in transcript.substring(before)) }
        }
        println(transcript)
    }

    @Test fun `desligado a conversa e a de sempre`() = runBlocking {
        use(one.copy(enabled = false))
        val days = upTo("oi", "1", "hb20 branco", "lavagem completa")
        has(days, "Hoje 16/09")
        hasNot(days, "vem e volta")
        hasNot(upTo("menu", "vocês buscam?"), "Sim! Buscamos")
    }

    @Test fun `eu levo segue o caminho de sempre e moto nao tem busca`() = runBlocking {
        has(upTo("oi", "1", "hb20 branco", "lavagem completa", "1"), "Hoje 16/09")
        val review = upTo("2", "1")
        has(review, "*Hora:*")
        hasNot(review, "Busca", "Endereço")
        val booked = send("sim")
        assertEquals(0L, db.dao().appointment(booked.bookingId!!)!!.transportFeeCents)
        has(upTo("oi", "1", "moto", "lavagem completa", client = "ana"), "Hoje 16/09")
    }

    @Test fun `so busca diz quando fica pronto e o endereco vem em pedacos`() = runBlocking {
        use(one.copy(deliveries = emptyList(), districts = listOf("Centro", "Jardim América")))
        has(upTo("oi", "1", "hb20 branco", "lavagem completa"), "*Quer que a gente busque o carro?*", "Buscamos em: Centro, Jardim América.", "1️⃣ Não, eu levo", "2️⃣ Sim, podem buscar — R$ 15")
        has(say("sim"), "Buscamos entre 08:00 e 09:00. Qual dia pode ser?")
        say("1")
        has(say("📍 Localização"), "Não consigo abrir a localização por aqui")
        has(say("Rua das Flores"), "*Qual é o número?*", "sem número")
        has(say("1"), "*Fica em um destes bairros?*", "Centro, Jardim América.", "1️⃣ Sim", "2️⃣ Não")
        has(say("jardim america"), "⏰ *Pronto:* por volta das 10:10. Avisamos você.", "Rua das Flores, 1, Jardim América", "R$ 85 (lavagem R$ 70 + busca R$ 15)")
        has(say("sim"), "entregar a chave.")
        has(upTo("oi", "1", "1", "lavagem completa", "2", "1"), "*É no mesmo endereço?*", "Rua das Flores, 1, Jardim América")
        has(say("1"), "*Endereço:* Rua das Flores, 1, Jardim América")
    }

    @Test fun `fora do bairro oferece levar`() = runBlocking {
        use(one.copy(districts = listOf("Centro")))
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1")
        say("Rua Longe, 9, Distrito")
        has(say("2"), "Ainda não buscamos nesse bairro.", "1️⃣ *Eu levo e eu retiro*", "2️⃣ *Falar com o lava-jato*")
        has(say("1"), "Hoje 16/09")
    }

    @Test fun `so entrega mostra a hora de trazer e nao vende horario sem entrega`() = runBlocking {
        use(one.copy(pickups = emptyList(), deliveries = listOf(Round(660, 1), Round(1020, 1))))
        has(upTo("oi", "1", "hb20 branco", "lavagem completa"), "*Quer que a gente entregue o carro pronto?*")
        say("2")
        val times = say("2")
        has(times, "08:00")
        hasNot(times, "16:")
        has(say("1"), "*Quando podemos entregar?*", "1️⃣ 11:00 às 12:00", "2️⃣ 17:00 às 18:00")
        say("2")
        val review = say("Rua A, 10")
        has(review, "⏰ *Trazer o carro:* às 08:00", "⏰ *Entrega:* entre 17:00 e 18:00", "entrega R$ 15")
        val saved = db.dao().appointment(send("1").bookingId!!)!!
        assertEquals(listOf(0L, at(tomorrow, 17)), listOf(saved.pickupAtEpochMs, saved.deliveryAtEpochMs))
    }

    @Test fun `varios horarios perguntam depois do dia`() = runBlocking {
        use(one.copy(pickups = listOf(Round(480, 1), Round(780, 1)), deliveries = listOf(Round(720, 2), Round(1020, 2))))
        has(upTo("oi", "1", "hb20 branco", "lavagem completa", "2"), "*Qual dia podemos buscar?*")
        has(say("2"), "⏰ *Quando podemos buscar?*", "1️⃣ 08:00 às 09:00", "2️⃣ 13:00 às 14:00")
        has(say("1"), "⏰ *Quando podemos entregar?*", "1️⃣ 12:00 às 13:00", "2️⃣ 17:00 às 18:00")
        has(say("1"), "endereço")
        has(say("Rua A, 10"), "*Busca:* entre 08:00 e 09:00", "*Entrega:* entre 12:00 e 13:00")
    }

    @Test fun `gratis aparece na pergunta e no valor e o dia pode ser escrito`() = runBlocking {
        use(one.copy(priceCents = 0))
        has(upTo("oi", "1", "hb20 branco", "lavagem completa"), "Busca e entrega grátis.")
        say("busca e entrega")
        has(say("pode ser na sexta"), "endereço")
        has(say("Rua A, 10"), "sexta, 18/09/2026", "R$ 70 (busca e entrega grátis)")
    }

    @Test fun `bairro recusado e resposta solta repetem a recusa`() = runBlocking {
        use(one.copy(districts = listOf("Centro")))
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1")
        say("Rua Longe, 9, Distrito")
        say("2")
        has(say("mas é perto"), "Ainda não buscamos nesse bairro.", "1️⃣ *Eu levo e eu retiro*")
        hasNot(say("1"), "mesmo endereço", "Rua Longe")
    }

    @Test fun `folga no horario da entrega nao vende a entrega`() = runBlocking {
        db.dao().saveTimeBlock(TimeBlockEntity("f", "vaga-1", at(LocalDate.of(2026, 9, 17), 17), at(LocalDate.of(2026, 9, 17), 18), "Folga"))
        hasNot(upTo("oi", "1", "hb20 branco", "lavagem completa", "2"), "17/09")
    }

    @Test fun `mudar de assunto na pergunta do endereco nao vira endereco`() = runBlocking {
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1")
        has(say("quanto fica?"), "Qual é o endereço?")
        has(say("sim"), "Qual é o endereço?")
        hasNot(say("cancelar"), "número?", "Endereço:")
    }

    @Test fun `servico longo e semana cheia tem saida`() = runBlocking {
        val long = upTo("oi", "1", "hb20 branco", "higienizacao", "2")
        has(long, "Não temos mais busca", "*Eu levo o carro*")
        use(one.copy(stopWashing = false, deliveries = listOf(Round(600, 3))))
        has(
            upTo("oi", "1", "hb20 branco", "lavagem completa", "2", client = "ana"),
            "Esse serviço leva 1h10 e termina depois do nosso último horário de entrega.", "1️⃣ *Vocês buscam*, eu retiro", "2️⃣ *Eu levo e eu retiro*",
        )
        has(say("1", "ana"), "Qual dia pode ser?")
    }

    @Test fun `lotou antes do sim nao marca e oferece outro dia`() = runBlocking {
        use(one.copy(pickups = listOf(Round(480, 1))))
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10")
        upTo("oi", "1", "hb20 preto", "lavagem completa", "2", "1", "Rua B, 20", client = "ana")
        send("1", "ana")
        val lost = send("1")
        has(lost.reply!!, "Esse horário de busca acabou de lotar.", "*Eu levo o carro*")
        assertEquals(1, db.dao().confirmedTouching(at(tomorrow, 0), at(tomorrow, 23)).size)
        // O endereço não se perde: escolhido outro dia, volta direto ao resumo.
        has(say("1"), "📋 *Confira", "Rua A, 10")
    }

    @Test fun `dois sim ao mesmo tempo para a ultima busca marcam um so`() = runBlocking {
        use(one.copy(pickups = listOf(Round(480, 1))))
        val clients = listOf("client", "ana", "leo", "bia")
        clients.forEach { upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", client = it) }
        val results = clients.map { client ->
            async(Dispatchers.Default) { PersistentConversationCoordinator(db).process("sim-$client", "chat-$client", client, "1", now) }
        }.awaitAll()
        assertEquals(1, results.count { it.bookingId != null })
        assertEquals(1, db.dao().confirmedTouching(at(tomorrow, 0), at(tomorrow, 23)).size)
        results.filter { it.bookingId == null }.forEach { has(it.reply.orEmpty(), "Esse horário de busca acabou de lotar.") }
    }

    @Test fun `cancelar e remarcar devolvem o lugar da busca`() = runBlocking {
        use(one.copy(pickups = listOf(Round(480, 1))))
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        hasNot(upTo("oi", "1", "hb20 preto", "lavagem completa", "2", client = "ana"), "Amanhã 17/09")
        upTo("quero remarcar", "1", "1", "1", "1") // sai da quinta para a sexta
        has(upTo("menu", "1", "1", "lavagem completa", "2", client = "ana"), "Amanhã 17/09")
        hasNot(upTo("oi", "1", "hb20 azul", "lavagem completa", "2", client = "leo"), "18/09")
        upTo("quero cancelar", "1", "2", "1")
        has(upTo("menu", "1", "1", "lavagem completa", "2", client = "leo"), "18/09")
    }

    @Test fun `preco mudou no meio pede nova conferencia`() = runBlocking {
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10")
        use(one.copy(priceCents = 2000))
        has(say("1"), "mudou agora há pouco", "busca e entrega R$ 40")
        assertEquals(4000L, db.dao().appointment(send("1").bookingId!!)!!.transportFeeCents)
    }

    @Test fun `quem trabalha sozinho nao marca lavagem em cima da busca`() = runBlocking {
        val first = send(listOf("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10").onEach { send(it) }.let { "1" })
        assertTrue(first.bookingId != null)
        val times = upTo("oi", "1", "hb20 preto", "lavagem completa", "1", "2", client = "ana")
        hasNot(times, "08:00", "17:00")
        val service = db.dao().activeServices().first { it.name == "Lavagem completa" && it.carSize == "HATCH" }
        val clash = AppointmentEntity("x", "leo", "vaga-1", service.id, at(tomorrow, 8), at(tomorrow, 9, 10), "CONFIRMED", 7000)
        assertFalse(BookingStore(db).reserve(clash))
        assertFalse("nem com o dono insistindo", BookingStore(db).reserve(clash, ownerDecided = SeenWarnings.ALL))
    }

    @Test fun `corrigir voltar e pergunta sobre a busca`() = runBlocking {
        has(upTo("oi", "vocês buscam?"), "🚗 Sim! Buscamos entre 08:00 e 09:00 e entregamos entre 17:00 e 18:00", "1️⃣ *Marcar lavagem*")
        has(upTo("1", "hb20 branco", "lavagem completa", "vocês buscam e entregam"), "Qual dia pode ser?")
        has(say("voltar"), "Como o carro vem e volta?")
        has(say("buscar"), "Não consegui entender", "Como o carro vem e volta?")
        upTo("2", "1", "Rua A, 10")
        has(say("2"), "Como o carro vem e volta?")
        has(upTo("3", "1"), "*É no mesmo endereço?*", "Rua A, 10")
        has(say("Rua Nova, 55"), "Rua Nova, 55", "*Pronto:*", "R$ 85")
    }

    @Test fun `quem ja marcou e pergunta se buscam ve o horario que tem`() = runBlocking {
        val booked = send(listOf("oi", "1", "hb20 branco", "lavagem completa", "1", "2", "1").onEach { send(it) }.let { "sim" })
        assertTrue(transcript.toString(), booked.bookingId != null)
        val after = say("vocês buscam?") // logo depois do "Horário confirmado"
        has(after, "Sim! Buscamos entre", "Você já tem horário marcado", "Lavagem completa, HB20 branco", "17/09/2026", "2️⃣ *Ver, mudar ou cancelar*", "3️⃣ *Falar com o lava-jato*")
        hasNot(after, "Marcar lavagem", "já foi concluída")
        has(say("2"), "Lavagem completa, HB20 branco")
        val fromMenu = upTo("menu", "vocês buscam?")
        has(fromMenu, "Sim! Buscamos entre", "Você já tem horário marcado", "combinar busca ou entrega nele, fale com o lava-jato")
        hasNot(fromMenu, "Marcar lavagem")
        assertEquals(Step.HUMAN, send("3").session.step)
        assertEquals(1, db.dao().upcoming("client", now).size)
    }

    @Test fun `quem ja tem a busca marcada nao e mandado combinar a busca`() = runBlocking {
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        val answer = upTo("menu", "vocês buscam?")
        has(answer, "Você já tem horário marcado", "busca às 08:00")
        hasNot(answer, "combinar busca")
    }

    @Test fun `depois de cancelar a pergunta sobre a busca volta a oferecer marcar`() = runBlocking {
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1", "quero cancelar", "1", "2", "1")
        has(say("vocês buscam?"), "Sim! Buscamos entre", "1️⃣ *Marcar lavagem*")
    }

    private suspend fun askedAddress(client: String = "client") = has(upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", client = client), "Qual é o endereço?")

    @Test fun `pergunta ou hora na vez do endereco nao vira endereco`() = runBlocking {
        askedAddress()
        listOf("pode ser às 10h?", "pode ser às 10h", "aceita cartão em 2x?").forEach { has(say(it), "Qual é o endereço?") }
        has(say("Rua das Flores"), "Qual é o número?")
        has(say("pode ser às 10h?"), "Qual é o número?")
        has(say("45"), "*Endereço:* Rua das Flores, 45\n")
    }

    @Test fun `eu levo na vez do endereco tira a busca e a taxa`() = runBlocking {
        askedAddress()
        val days = say("eu levo")
        has(days, "Hoje 16/09")
        val review = upTo("2", "1")
        has(review, "R$ 70")
        hasNot(review, "Busca", "Entrega", "Endereço", "R$ 100")
        askedAddress("ana")
        say("Rua das Flores", "ana")
        has(say("na verdade eu levo o carro", "ana"), "Hoje 16/09")
        askedAddress("leo")
        has(say("não quero mais a busca", "leo"), "Como o carro vem e volta?")
    }

    @Test fun `quem ja leva o carro e quer so a entrega nao perde a entrega`() = runBlocking {
        has(upTo("oi", "1", "hb20 branco", "lavagem completa", "4", "2", "1"), "Qual é o endereço?")
        has(say("eu levo"), "Qual é o endereço?")
        has(say("Rua A, 10"), "*Entrega:*", "entrega R$ 15")
    }

    @Test fun `rua com numero no nome ainda pergunta o numero da casa`() = runBlocking {
        askedAddress()
        has(say("Rua 15 de Novembro, Centro"), "Qual é o número?")
        has(say("200"), "Rua 15 de Novembro, Centro, 200")
    }

    @Test fun `complemento com o resumo na tela entra no endereco`() = runBlocking {
        askedAddress()
        say("Rua das Flores, 123, Centro")
        has(say("apto 302"), "📋 *Confira", "Rua das Flores, 123, Centro, apto 302", "1️⃣ *Confirmar*")
        listOf("vou pensar", "achei meio caro").forEach { hasNot(say(it), it) }
        assertEquals("Rua das Flores, 123, Centro, apto 302", db.dao().appointment(send("1").bookingId!!)!!.address)
    }

    @Test fun `com o carro no lava-jato mexer na entrega chama o dono`() = runBlocking {
        val id = send(listOf("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10").onEach { send(it) }.let { "1" }).bookingId!!
        val during = at(tomorrow, 11)
        assertEquals(Step.HUMAN, send("quero remarcar", at = during).session.step)
        assertEquals("CONFIRMED", db.dao().appointment(id)!!.status)
        has(say("agendamentos", "ana", during), "não tem próximos horários")
    }

    @Test fun `entrega terminada nao chama o dono`() = runBlocking {
        upTo("oi", "1", "hb20 branco", "lavagem completa", "2", "1", "Rua A, 10", "1")
        has(say("agendamentos", at = at(tomorrow, 18, 30)), "não tem próximos horários")
    }

    @Test fun `a primeira mensagem perguntando da busca e respondida`() = runBlocking {
        val first = say("Vocês buscam o carro?")
        has(first, "Sim! Buscamos entre 08:00 e 09:00", "1️⃣ *Marcar lavagem*", "3️⃣ *Falar com o lava-jato*")
        has(say("1"), "carro")
        db.dao().saveClient(ClientEntity("novo", "Cliente WhatsApp", "", source = "whatsapp", nameConfirmed = false))
        has(say("Vocês buscam o carro?", "novo"), "Sim! Buscamos entre 08:00 e 09:00", "nome")
        has(say("vocês entregam?", "novo"), "entregamos entre 17:00 e 18:00", "nome")
        has(say("Paulo", "novo"), "1️⃣ *Marcar lavagem*")
        assertEquals("Paulo", db.dao().client("novo")!!.name)
    }

    @Test fun `proximo sabado com o resumo na tela troca o dia`() = runBlocking {
        listOf("pode ser no próximo sábado", "próximo sábado", "na verdade é no próximo sábado").forEach { wish ->
            upTo("menu", "1", "hb20 branco", "lavagem completa", "2", "1")
            say("Rua das Flores, 123, Centro")
            assertEquals("REVIEW", db.dao().conversation("chat-client")?.step)
            val reply = say(wish)
            has(reply, "Qual dia pode ser?")
            hasNot(reply, wish)
        }
    }

    @Test fun `perto de outra coisa com o resumo na tela nao entra no endereco`() = runBlocking {
        askedAddress()
        say("Rua das Flores, 123, Centro")
        listOf("pode ser mais perto do meio dia", "achei um mais perto de casa").forEach { hasNot(say(it), it) }
        has(say("ao lado da padaria"), "Rua das Flores, 123, Centro, ao lado da padaria")
    }

    @Test fun `quem ja marcou e nao pode levar recebe resposta sobre a busca`() = runBlocking {
        upTo("oi", "1", "hb20 branco", "lavagem completa", "1", "2", "1", "sim")
        listOf("não vou poder levar, vocês buscam?", "não posso levar, tem leva e traz?").forEach {
            has(upTo("menu", it), "Sim! Buscamos entre", "Você já tem horário marcado", "2️⃣ *Ver, mudar ou cancelar*", "3️⃣ *Falar com o lava-jato*")
        }
        has(upTo("menu", "não vou poder ir"), "1️⃣ Lavagem completa, HB20 branco")
    }

    @Test fun `logo depois de confirmar outras formas de mudar abrem os horarios`() = runBlocking {
        listOf("não vou mais", "não vou hoje", "não posso mais", "tem como mudar?", "posso mudar?", "tem como trocar pra mais cedo?").forEach {
            assertTrue(it, asksToChangeBooking(it))
        }
        listOf("tem como parcelar?", "posso pagar no pix?", "não vou querer cera").forEach { assertFalse(it, asksToChangeBooking(it)) }
    }
}

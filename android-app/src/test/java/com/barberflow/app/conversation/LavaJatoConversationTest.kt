package com.barberflow.app.conversation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.BotSettingsEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.ConversationPreferencesEntity
import com.barberflow.app.data.MessageTemplateEntity
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.PreferenceStoreForTest
import com.barberflow.app.data.SizePrice
import com.barberflow.app.data.WorkingHoursEntity
import com.barberflow.app.data.mirrorBays
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** A conversa do lava-jato de ponta a ponta, com o banco de verdade: o que o cliente escreve e o que o robô responde. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LavaJatoConversationTest {
    private lateinit var db: AppDatabase
    private val now = Instant.parse("2026-09-16T11:00:00Z").toEpochMilli() // quarta, 08:00 em São Paulo
    private var event = 0
    private val transcript = StringBuilder()

    private suspend fun send(text: String, client: String = "client", at: Long = now): ProcessResult {
        val result = PersistentConversationCoordinator(db).process("e-${event++}", "chat-$client", client, text, at)
        transcript.append("CLIENTE: $text\nROBO: ${result.reply}\n\n")
        return result
    }

    private suspend fun say(text: String, client: String = "client", at: Long = now): String = requireNotNull(send(text, client, at).reply) { "sem resposta a: $text\n$transcript" }

    private fun has(reply: String, vararg parts: String) = parts.forEach { assertTrue("faltou \"$it\" em:\n$reply", it in reply) }
    private fun hasNot(reply: String, vararg parts: String) = parts.forEach { assertFalse("sobrou \"$it\" em:\n$reply", it in reply) }

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        db.dao().saveSettings(BotSettingsEntity(paused = false))
        listOf("client" to "Marcos", "ana" to "Ana", "leo" to "Leo").forEach { (id, name) -> db.dao().saveClient(ClientEntity(id, name, "")) }
        val patio = PatioStore(db)
        patio.setBayCount(1, now)
        for (day in 1..6) db.dao().saveWorkingHours(WorkingHoursEntity("h$day", "vaga-1", day, 480, 1080))
        patio.saveWash(null, "Lavagem simples", listOf(SizePrice(CarSize.HATCH, 4000, 40), SizePrice(CarSize.SEDAN, 4500, 45), SizePrice(CarSize.CAMINHONETE, 6500, 60), SizePrice(CarSize.MOTO, 2500, 30)))
        patio.saveWash(null, "Lavagem completa", listOf(SizePrice(CarSize.HATCH, 7000, 70), SizePrice(CarSize.SEDAN, 7500, 75), SizePrice(CarSize.CAMINHONETE, 10000, 105)))
        patio.saveWash(null, "Lavagem com cera", listOf(SizePrice(CarSize.HATCH, 9000, 90)))
    }

    @After fun cleanup() = db.close()

    @Test fun `conversa inteira do oi ate cancelar`() = runBlocking {
        has(say("boa tarde"), "Marcar lavagem", "Falar com o lava-jato")
        val cars = say("1")
        has(cars, "Qual é o seu carro?", "1️⃣ Hatch", "2️⃣ Sedã", "3️⃣ Caminhonete", "4️⃣ Moto", "0️⃣ Menu principal")
        hasNot(cars, "SUV", "última vez")
        val washes = say("hb20 branco")
        has(washes, "*HB20 branco (hatch)*", "Lavagem com cera — R$ 90 · 1h30", "Lavagem completa — R$ 70 · 1h10", "Lavagem simples — R$ 40 · 40 min", "Trocar o carro")
        hasNot(washes, "R$ 45", "R$ 100", "Vaga")
        has(say("completa"), "Hoje 16/09", "Amanhã 17/09")
        val times = say("2")
        has(times, "08:00")
        hasNot(times, "Vaga", "rofissional")
        val review = say("1")
        has(review, "*Carro:* HB20 branco (hatch)", "*Serviço:* Lavagem completa", "*Dia:* quinta, 17/09/2026", "*Hora:* 08:00", "*Valor:* R$ 70")
        hasNot(review, "Vaga", "rofissional")
        val booked = send("sim")
        has(booked.reply!!, "Horário confirmado", "HB20 branco", "Lavagem completa", "R$ 70")
        hasNot(booked.reply!!, "Vaga", "rofissional", "{{")
        val saved = requireNotNull(db.dao().appointment(booked.bookingId!!))
        assertEquals("HB20 branco", saved.car)
        assertEquals("vaga-1", saved.professionalId)
        assertEquals(7000L, saved.priceCents)
        assertEquals(70 * 60_000L, saved.endsAtEpochMs - saved.startsAtEpochMs)

        val list = say("quero remarcar")
        has(list, "1️⃣ Lavagem completa, HB20 branco, quinta, 17/09/2026 às 08:00")
        has(say("1"), "1️⃣ *Reagendar*", "2️⃣ *Cancelar*")
        has(say("1"), "Hoje 16/09")
        has(say("2"), "09:10")
        val again = say("2")
        has(again, "*Novo horário:*", "HB20 branco", "R$ 70")
        val moved = say("1")
        has(moved, "HB20 branco")
        hasNot(moved, "Vaga", "rofissional", "{{")
        assertTrue(requireNotNull(db.dao().appointment(saved.id)).startsAtEpochMs > saved.startsAtEpochMs)

        has(say("cancelar"), "Lavagem completa, HB20 branco")
        say("1")
        has(say("2"), "Cancelar *Lavagem completa, HB20 branco")
        val cancelled = say("1")
        has(cancelled, "cancelado", "HB20 branco")
        hasNot(cancelled, "Vaga", " com ")
        assertEquals("CANCELLED", db.dao().appointment(saved.id)!!.status)
        println(transcript)
    }

    private suspend fun wholeConversation(client: String): List<String> =
        listOf("oi", "1", "hb20 branco", "completa", "2", "1", "sim", "quero remarcar", "1", "1", "2", "2", "1", "cancelar", "1", "2", "1").map { say(it, client) }

    @Test fun `cada linha tem o emoji do que ela e e a esponja nao volta`() = runBlocking {
        // Texto da 1.0.0 guardado no aparelho: o robô não usa, e a esponja não pode voltar por ele.
        db.templates().save(MessageTemplateEntity("greeting", "*Olá!* Que bom ter você por aqui. \uD83E\uDDFD"))
        db.templates().save(MessageTemplateEntity("choose_service", "\uD83E\uDDFD *Vamos agendar seu horário*"))
        val replies = wholeConversation("client")
        has(replies[0], "*Olá, Marcos!* Que bom ter você por aqui. 👋")
        has(replies[1], "🚗 *Qual é o seu carro?*")
        has(replies[2], "🚗 *HB20 branco (hatch)*\n🚿 O que vamos fazer?")
        has(replies[3], "📅 *Qual dia")
        has(replies[4], "⏰ *Escolha o melhor horário:*", "🌅 Manhã", "☀️ Tarde")
        has(replies[5], "📋 *Confira", "🚗 *Carro:*", "🚿 *Serviço:*", "📅 *Dia:*", "⏰ *Hora:*", "💰 *Valor:*")
        has(replies[6], "✅ *Horário confirmado*", "📅 *Dia:*", "⏰ *Hora:*", "🚗 *Carro:*", "🚿 *Serviço:*", "💰 *Valor total:*", "⏱️ *Duração:*")
        has(replies[12], "🔄 *Agendamento reagendado*")
        has(replies[16], "❌ *Agendamento cancelado*")
        val pictograph = Regex("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{23E9}-\\x{23FA}]")
        replies.forEach { reply ->
            hasNot(reply, "\uD83E\uDDFD")
            // Resposta que começa com marcador de mídia do WhatsApp volta como mídia e pausa a conversa.
            listOf("📷", "🎥", "📹", "🎞", "👾", "🎤", "🎵", "🎧", "💟", "📄", "📊", "📍", "👤", "🚫").forEach { assertFalse("começa com $it: $reply", reply.startsWith(it)) }
            reply.lines().forEach { assertTrue("mais de um emoji em: $it", pictograph.findAll(it).count() <= 1) }
        }
    }

    @Test fun `formal e curto continuam sem emoji`() = runBlocking {
        val pictograph = Regex("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{23E9}-\\x{23FA}]")
        listOf(ConversationStyles.FORMAL to "ana", ConversationStyles.ENXUTO to "leo").forEach { (style, client) ->
            db.dao().saveConversationPreferences(ConversationPreferencesEntity(stylePresetId = style))
            wholeConversation(client).forEach { assertFalse("emoji no estilo $style: $it", pictograph.containsMatchIn(it)) }
        }
    }

    @Test fun `falar com o dono por numero e por escrito`() = runBlocking {
        say("oi")
        assertEquals(Step.HUMAN, send("3").session.step)
        say("oi", "ana")
        assertEquals(Step.HUMAN, send("falar com o lava-jato", "ana").session.step)
    }

    @Test fun `conversa devolvida ao robo recomeca pelo menu`() = runBlocking {
        for (hello in listOf("oi", "e aí", "tá aí?")) {
            send("menu")
            send("3")
            assertEquals(null, send(hello).reply)
            assertTrue(PersistentConversationCoordinator(db).resume("chat-client", now))
            has(say(hello), "1️⃣ *Marcar lavagem*", "3️⃣ *Falar com o lava-jato*")
            has(say("1"), "Qual é o seu carro?")
        }
        send("menu")
        send("3")
        assertTrue(PersistentConversationCoordinator(db).resume("chat-client", now))
        has(say("valeu"), "Por nada!", "0️⃣ Menu principal")
        has(say("0"), "1️⃣ *Marcar lavagem*")
    }

    @Test fun `quem ja veio escolhe o carro da ultima vez`() = runBlocking {
        listOf("oi", "1", "hilux preta", "1", "2", "1", "sim").forEach { send(it) }
        assertNotNull(db.dao().lastAppointmentWithCar("client"))
        say("menu")
        has(say("1"), "1️⃣ Hilux preta (o da última vez)", "2️⃣ Hatch")
        has(say("1"), "*Hilux preta (caminhonete)*", "R$ 65")
    }

    @Test fun `modelo desconhecido pede o tamanho e guarda o nome`() = runBlocking {
        say("oi"); say("1")
        val ask = say("lifan 320 azul")
        has(ask, "*Lifan 320 azul*", "1️⃣ Hatch", "2️⃣ Sedã")
        has(say("2"), "*Lifan 320 azul (sedã)*", "R$ 45")
    }

    @Test fun `trocar o carro no meio da escolha`() = runBlocking {
        say("oi"); say("1"); say("hb20")
        has(say("4"), "Qual é o seu carro?")
        say("onix")
        has(say("na verdade é a hilux"), "*Hilux (caminhonete)*", "R$ 100")
        has(say("voltar"), "Qual é o seu carro?")
    }

    @Test fun `servico antes do carro nao e erro e carro nao atendido avisa`() = runBlocking {
        say("oi"); say("1")
        val early = send("completa")
        assertFalse(early.unrecognizedInput)
        has(early.reply!!, "preço depende do carro", "1️⃣ Hatch")
        has(say("compass"), "Ainda não atendemos *Compass (SUV)*", "1️⃣ Hatch")
        assertTrue(send("onix ou hilux").unrecognizedInput)
    }

    @Test fun `pedido direto no menu pula perguntas mas nao marca nada`() = runBlocking {
        say("oi")
        has(say("quero lavar minha hilux"), "*Hilux (caminhonete)*", "R$ 65")
        say("menu")
        has(say("quanto custa a lavagem?"), "Qual é o seu carro?")
        assertEquals(0, db.dao().upcoming("client", now).size)
    }

    @Test fun `voltar dos dias mostra os servicos do mesmo carro`() = runBlocking {
        say("oi"); say("1"); say("hilux"); say("1")
        has(say("voltar"), "*Hilux (caminhonete)*", "R$ 65")
        hasNot(say("xyz"), "R$ 40")
    }

    @Test fun `duas vagas aceitam dois carros no mesmo horario e o terceiro nao`() = runBlocking {
        PatioStore(db).setBayCount(2, now)
        for (client in listOf("client", "ana")) listOf("oi", "1", "onix", "simples", "2", "1", "sim").forEach { send(it, client) }
        val at = db.dao().upcoming("client", now).single()
        val other = db.dao().upcoming("ana", now).single()
        assertEquals(at.startsAtEpochMs, other.startsAtEpochMs)
        assertEquals(setOf("vaga-1", "vaga-2"), setOf(at.professionalId, other.professionalId))
        listOf("oi", "1", "onix", "simples").forEach { send(it, "leo") }
        hasNot(say("2", "leo"), "08:00")
    }

    @Test fun `remarcar usa qualquer vaga livre`() = runBlocking {
        PatioStore(db).setBayCount(2, now)
        listOf("oi", "1", "onix", "simples", "2", "1", "sim").forEach { send(it) }
        val mine = db.dao().upcoming("client", now).single()
        val hour = 3_600_000L
        val busy = AppointmentEntity("busy", "ana", mine.professionalId, mine.serviceId, mine.startsAtEpochMs + hour, mine.startsAtEpochMs + 3 * hour, "CONFIRMED")
        db.dao().insertAppointment(busy)
        say("remarcar"); say("1"); say("1")
        has(say("2"), "09:20")
        val slot = say("09:20").let { menu -> Regex("(\\d)️⃣ 09:20").find(menu)!!.groupValues[1] }
        say(slot)
        send("1")
        val moved = db.dao().appointment(mine.id)!!
        assertTrue(moved.startsAtEpochMs > mine.startsAtEpochMs)
        assertFalse(moved.professionalId == mine.professionalId)
        assertEquals(1, db.dao().upcoming("client", now).size)
    }

    @Test fun `fechar vaga com carro sem lugar nao muda nada e o horario nao e vendido de novo`() = runBlocking {
        PatioStore(db).setBayCount(2, now)
        for (client in listOf("client", "ana")) listOf("oi", "1", "onix", "simples", "2", "1", "sim").forEach { send(it, client) }
        val booked = db.dao().upcoming("client", now) + db.dao().upcoming("ana", now)
        assertEquals(setOf("vaga-1", "vaga-2"), booked.map { it.professionalId }.toSet())
        try {
            PatioStore(db).setBayCount(1, now)
            org.junit.Assert.fail("fechou a vaga com carro marcado")
        } catch (refused: com.barberflow.app.data.CarsAlreadyBookedException) {
            assertEquals(booked.first().startsAtEpochMs, refused.startsAtEpochMs)
        }
        assertEquals(2, db.dao().activeProfessionals().size)
        assertEquals(booked, db.dao().upcoming("client", now) + db.dao().upcoming("ana", now))
        listOf("oi", "1", "onix", "simples").forEach { say(it, "leo") }
        hasNot(say("2", "leo"), "08:00")
    }

    @Test fun `ordem de chegada ligada no meio da conversa nao marca`() = runBlocking {
        listOf("oi", "1", "onix", "simples", "2", "1").forEach { say(it) }
        PreferenceStoreForTest.walkIn(db, true)
        has(say("1"), "ordem de chegada", "Lavagem simples — R$ 40")
        assertTrue(db.dao().upcoming("client", now).isEmpty())
    }

    @Test fun `ordem de chegada respeita a folga`() = runBlocking {
        PreferenceStoreForTest.walkIn(db, true)
        val eight = now
        db.dao().saveTimeBlock(com.barberflow.app.data.TimeBlockEntity("almoco", "vaga-1", eight + 4 * 3_600_000L, eight + 5 * 3_600_000L, "almoço"))
        say("oi"); say("1")
        has(say("hilux"), "Hoje atendemos das 08:00 às 12:00 e das 13:00 às 18:00.")
        db.dao().saveTimeBlock(com.barberflow.app.data.TimeBlockEntity("folga", "vaga-1", eight - 8 * 3_600_000L, eight + 16 * 3_600_000L, "folga"))
        has(say("onix"), "Amanhã atendemos das 08:00 às 18:00.")
    }

    @Test fun `servico tirado e cadastrado de novo mantem as marcacoes`() = runBlocking {
        val patio = PatioStore(db)
        repeat(6) {
            patio.removeWash("Lavagem com cera")
            patio.saveWash(null, "Lavagem com cera", listOf(SizePrice(CarSize.HATCH, 9000, 90)))
            val live = db.dao().activeServices().single { it.name == "Lavagem com cera" }.id
            patio.saveWash("Lavagem com cera", "Lavagem com cera", listOf(SizePrice(CarSize.HATCH, 9500, 90)))
            assertEquals(live, db.dao().activeServices().single { it.name == "Lavagem com cera" }.id)
        }
    }

    @Test fun `diminuir as vagas leva o carro marcado para a vaga que fica`() = runBlocking {
        PatioStore(db).setBayCount(2, now)
        val service = db.dao().activeServices().first()
        db.dao().insertAppointment(AppointmentEntity("b", "ana", "vaga-2", service.id, now + 7_200_000, now + 10_800_000, "CONFIRMED"))
        PatioStore(db).setBayCount(1, now)
        assertEquals("vaga-1", db.dao().appointment("b")!!.professionalId)
        assertEquals(listOf("vaga-1"), db.dao().activeProfessionals().map { it.id })
    }

    @Test fun `ordem de chegada informa preco e horario sem marcar`() = runBlocking {
        PreferenceStoreForTest.walkIn(db, true)
        val menu = say("oi")
        has(menu, "Ver preços e horário", "2️⃣ *Falar com o lava-jato*")
        hasNot(menu, "Marcar lavagem")
        say("1")
        val prices = say("hilux")
        has(prices, "Lavagem completa — R$ 100", "ordem de chegada", "Hoje atendemos das 08:00 às 18:00.")
        has(say("e a moto?"), "Lavagem simples — R$ 25")
        assertEquals(0, db.dao().upcoming("client", now).size)
        say("oi")
        assertEquals(Step.HUMAN, send("2").session.step)
    }

    @Test fun `preco mudou no meio da conversa volta para a lista`() = runBlocking {
        say("oi"); say("1"); say("onix"); say("simples"); say("2"); say("1")
        PatioStore(db).saveWash("Lavagem simples", "Lavagem simples", listOf(SizePrice(CarSize.HATCH, 5000, 40)))
        val reply = say("1")
        has(reply, "O serviço mudou", "R$ 50", "*Onix (hatch)*")
        assertEquals(0, db.dao().upcoming("client", now).size)
    }

    @Test fun `quero remarcar no dia seguinte abre os horarios`() = runBlocking {
        listOf("oi", "1", "onix", "simples", "2", "3", "sim").forEach { send(it) }
        has(say("preciso remarcar", at = now + 10 * 3_600_000L), "Lavagem simples, Onix")
    }

    @Test fun `folga e horario valem para todas as vagas`() = runBlocking {
        PatioStore(db).setBayCount(3, now)
        assertEquals(18, db.dao().allWorkingHours().size)
        db.dao().deleteWorkingHours("h4")
        mirrorBays(db.dao(), "vaga-1")
        assertEquals(15, db.dao().allWorkingHours().size)
        assertNull(db.dao().allWorkingHours().firstOrNull { it.dayOfWeek == 4 })
    }

    @Test fun `tirar um tamanho da tabela preserva o servico marcado`() = runBlocking {
        listOf("oi", "1", "hilux", "completa", "2", "1", "sim").forEach { send(it) }
        val booking = db.dao().upcoming("client", now).single()
        PatioStore(db).saveWash("Lavagem completa", "Completa", listOf(SizePrice(CarSize.HATCH, 7000, 70)))
        assertEquals("Completa", db.dao().service(booking.serviceId)!!.name)
        assertFalse(db.dao().service(booking.serviceId)!!.active)
        PatioStore(db).saveWash("Completa", "Completa", listOf(SizePrice(CarSize.HATCH, 7000, 70), SizePrice(CarSize.CAMINHONETE, 11000, 105)))
        assertTrue(db.dao().service(booking.serviceId)!!.active)
        assertEquals(10000L, booking.priceCents)
    }

    private val chatter = listOf("opa", "e aí", "oie", "bom dia", "tudo bem?", "valeu", "tá aí?")

    /** Leva um cliente novo até um passo, manda o cumprimento e confere que nada andou: mesmo passo, mesma pergunta, nenhuma marcação. */
    private suspend fun greetAt(name: String, path: List<String>, vararg question: String) {
        chatter.forEachIndexed { index, greeting ->
            val client = "$name-$index"
            db.dao().saveClient(ClientEntity(client, "Bia", ""))
            path.forEach { say(it, client) }
            val before = requireNotNull(db.dao().conversation("chat-$client"))
            val answer = send(greeting, client)
            val reply = requireNotNull(answer.reply) { "$name: sem resposta a $greeting" }
            has(reply, *question)
            assertTrue("$name / $greeting: $reply", listOf("Olá!", "Bom dia!", "Por nada!", "Estou aqui!", "*Ainda não está marcado.*").any { reply.startsWith(it) })
            hasNot(reply, "Não entendi", "Não encontrei", "Encontrei", "quis dizer", "confirmado")
            val after = requireNotNull(db.dao().conversation("chat-$client"))
            assertEquals("$name / $greeting", listOf(before.step, before.service, before.car, before.date, before.time), listOf(after.step, after.service, after.car, after.date, after.time))
            assertNull(answer.bookingId)
            assertTrue(db.dao().upcoming(client, now).isEmpty())
        }
    }

    @Test fun `cumprimento sozinho repete a pergunta de cada passo e nao decide nada`() = runBlocking {
        greetAt("menu", listOf("oi"), "Marcar lavagem")
        greetAt("carro", listOf("oi", "1"), "Hatch", "Sedã")
        greetAt("servico", listOf("oi", "1", "hb20"), "Lavagem completa", "Lavagem simples")
        greetAt("dia", listOf("oi", "1", "hb20", "completa"), "Amanhã 17/09")
        greetAt("hora", listOf("oi", "1", "hb20", "completa", "2"), "08:00")
        greetAt("resumo", listOf("oi", "1", "hb20", "completa", "2", "1"), "*Ainda não está marcado.*", "1️⃣ *Confirmar*")
    }

    @Test fun `cumprimento nao vira nome nem cancela`() = runBlocking {
        chatter.forEachIndexed { index, greeting ->
            db.dao().saveClient(ClientEntity("novo$index", "Contato", "", source = "whatsapp", nameConfirmed = false))
            say("oi", "novo$index")
            has(say(greeting, "novo$index"), "Qual é o seu *nome*?")
            assertFalse(requireNotNull(db.dao().client("novo$index")).nameConfirmed)
        }
        for (text in listOf("oi", "1", "hb20", "completa", "2", "1", "sim")) say(text)
        has(say("valeu"), "Por nada!", "0️⃣ Menu principal")
        val saved = db.dao().upcoming("client", now).single()
        say("cancelar"); say("1"); say("2")
        chatter.forEach { say(it) }
        assertEquals("CONFIRMED", requireNotNull(db.dao().appointment(saved.id)).status)
    }

    @Test fun `agradecer sem confirmar avisa que nada foi feito`() = runBlocking {
        for (text in listOf("oi", "1", "hb20", "completa", "2", "1")) say(text)
        val thanks = say("Beleza, obrigado!")
        has(thanks, "*Ainda não está marcado.*", "1️⃣ *Confirmar*")
        hasNot(thanks, "Por nada!")
        assertTrue(db.dao().upcoming("client", now).isEmpty())
        say("1")
        val saved = db.dao().upcoming("client", now).single()
        say("remarcar"); say("1"); say("1"); say("2"); say("2")
        has(say("valeu"), "*Ainda não mudei o horário.*")
        // Aqui "cancelar" não decide nada, e o robô diz que o 1 é do novo horário.
        has(say("cancelar"), "*Ainda não mudei o horário.*", "O *1* muda para o horário novo.", "Para cancelar o agendamento, responda *0* e depois *2*.")
        assertEquals(saved, db.dao().appointment(saved.id))
        say("menu"); say("cancelar"); say("1"); say("2")
        has(say("falou"), "*Ainda não cancelei.*")
        assertEquals("CONFIRMED", requireNotNull(db.dao().appointment(saved.id)).status)
    }

    @Test fun `desistir no resumo diz o que o 1 faz e como sair`() = runBlocking {
        val givingUp = listOf("cancelar", "deixa pra lá", "não vou mais poder ir", "quero cancelar")
        givingUp.forEachIndexed { index, text ->
            val client = "desiste-$index"
            db.dao().saveClient(ClientEntity(client, "Bia", ""))
            for (step in listOf("oi", "1", "hb20", "completa", "2", "1")) say(step, client)
            has(say(text, client), "*Ainda não está marcado.*", "O *1* marca este horário.", "responda *0* e nada fica marcado", "1️⃣ *Confirmar*")
            assertTrue(text, db.dao().upcoming(client, now).isEmpty())
            has(say("0", client), "Marcar lavagem")
            assertTrue(text, db.dao().upcoming(client, now).isEmpty())
        }
        for (step in listOf("oi", "1", "hb20", "completa", "2", "1", "1")) say(step)
        val saved = db.dao().upcoming("client", now).single()
        say("remarcar"); say("1"); say("1"); say("2"); say("2")
        for (text in givingUp) has(say(text), "*Ainda não mudei o horário.*", "O *1* muda para o horário novo.")
        // O caminho que a mensagem ensina cancela mesmo.
        say("0"); say("2"); say("1"); say("2")
        for (text in listOf("deixa pra lá", "não quero mais")) has(say(text), "*Ainda não cancelei.*", "O *1* cancela.", "responda *0* e o horário continua marcado")
        assertEquals(saved, db.dao().appointment(saved.id))
        say("1")
        assertEquals("CANCELLED", requireNotNull(db.dao().appointment(saved.id)).status)
    }

    @Test fun `ordem de chegada agradece sem reabrir o menu e avisa quando esta fechado`() = runBlocking {
        PreferenceStoreForTest.walkIn(db, true)
        say("oi"); say("1"); say("hilux")
        val thanks = say("valeu")
        has(thanks, "Por nada!", "0️⃣ Menu principal")
        hasNot(thanks, "Ver preços e horário")
        has(say("e a moto?"), "Lavagem simples — R$ 25")
        val day = 24 * 3_600_000L
        db.dao().saveTimeBlock(com.barberflow.app.data.TimeBlockEntity("ferias", "vaga-1", now - day, now + 15 * day, "férias"))
        has(say("onix"), "O próximo dia de atendimento é ")
        db.dao().saveTimeBlock(com.barberflow.app.data.TimeBlockEntity("ferias", "vaga-1", now - day, now + 90 * day, "férias"))
        has(say("onix"), "No momento não há dia de atendimento previsto.")
    }

    @Test fun `ordem de chegada sem horario cadastrado diz que nao ha dia previsto`() = runBlocking {
        PreferenceStoreForTest.walkIn(db, true)
        for (day in 1..6) db.dao().deleteWorkingHours("h$day")
        say("oi"); say("1")
        has(say("hilux"), "No momento não há dia de atendimento previsto.")
    }

    @Test fun `servico com nome terminado em cumprimento e achado pelo nome inteiro`() = runBlocking {
        PatioStore(db).saveWash(null, "Banho de beleza", listOf(SizePrice(CarSize.HATCH, 12000, 60)))
        say("oi"); say("1"); say("hb20")
        has(say("banho de beleza"), "Hoje 16/09")
        assertEquals("Banho de beleza", db.dao().service(requireNotNull(db.dao().conversation("chat-client")).service!!)!!.name)
    }

    @Test fun `cumprimento junto com pedido segue para o pedido`() = runBlocking {
        say("oi")
        has(say("Opa, quero lavar o carro"), "Qual é o seu carro?")
        has(say("bom dia, hb20 branco"), "*HB20 branco (hatch)*")
        has(say("opa, tudo bem? completa, valeu"), "Hoje 16/09")
    }

    @Test fun `so a mensagem inteira e conversa curta`() {
        listOf("opaaaa", "ôpa", "E aí, beleza?", "eae", "oiiii", "olá, tudo bem?", "BOA NOITE", "bom dia amigo", "fala chefe", "salve", "👋", "blz?", "como vai?").forEach { assertEquals(it, SmallTalk.HELLO, smallTalk(it)) }
        listOf("ta ai", "oi, tem alguém aí?", "vc ta ai?").forEach { assertEquals(it, SmallTalk.PRESENCE, smallTalk(it)) }
        listOf("valeuuu", "obrigada, boa noite", "vlw", "blz, valeu").forEach { assertEquals(it, SmallTalk.THANKS, smallTalk(it)) }
        assertEquals(SmallTalk.BYE, smallTalk("tchau"))
        listOf("sim", "ok", "beleza", "👍", "1", "opa, 1", "opala", "salvador", "olavo", "cera", "opa, tem cera?", "fala com o dono", "tudo", "?", "", "não").forEach { assertNull(it, smallTalk(it)) }
        assertEquals("tem cera?", withoutGreeting("e aí chefe, tem cera?"))
        assertEquals("quero a completa", withoutGreeting("quero a completa, obrigado"))
        listOf("opa, 1", "opa, sim", "opa", "completa", "bom dia").forEach { assertEquals(it, withoutGreeting(it)) }
    }

    private suspend fun booked(client: String = "client", car: String = "hilux"): String =
        listOf("oi", "1", car, "completa", "2", "1", "sim").map { send(it, client) }.last().bookingId!!

    @Test fun `quem quer mudar ou cancelar pelo menu ve os horarios que tem`() = runBlocking {
        val id = booked()
        listOf(
            "quero mudar o horário da minha lavagem", "preciso adiar a lavagem pra sexta", "quero trocar o horário da Hilux", "mudar",
            "queria cancelar a lavagem da minha Hilux que está marcada pra amanhã às 9", "preciso cancelar a lavagem que marquei pra amanhã cedo",
            "não vou poder ir amanhã levar o carro",
        ).forEach { text ->
            say("menu")
            val list = say(text)
            has(list, "1️⃣ Lavagem completa, Hilux, quinta, 17/09/2026 às 08:00")
            hasNot(list, "Qual é o seu carro?", "O que vamos fazer?")
        }
        assertEquals("CONFIRMED", db.dao().appointment(id)!!.status)
        assertEquals("só abriu a lista", 1, db.dao().upcoming("client", now).size)
        // Primeira mensagem do dia seguinte, sem menu nenhum antes.
        has(say("quero mudar o horário da minha lavagem", at = now + 3 * 3_600_000L), "Lavagem completa, Hilux")
    }

    @Test fun `logo depois de confirmar mudar ou desistir abre os horarios`() = runBlocking {
        listOf("client" to "quero mudar pras 10h", "ana" to "não vou poder ir, quero cancelar", "leo" to "não vou conseguir ir").forEach { (client, text) ->
            val id = booked(client)
            val list = say(text, client)
            has(list, "1️⃣ Lavagem completa, Hilux, quinta, 17/09/2026")
            hasNot(list, "Tudo certo")
            assertEquals("CONFIRMED", db.dao().appointment(id)!!.status)
        }
    }

    @Test fun `trocar o carro e nao cancelar nao abrem os horarios`() = runBlocking {
        booked()
        listOf("quero trocar o carro", "não cancela não", "não quero cancelar", "quero lavar o carro").forEach {
            say("menu")
            hasNot(say(it), "17/09/2026")
        }
        say("oi", "ana")
        has(say("quero mudar o horário da minha lavagem", "ana"), "Qual é o seu carro?") // sem horário marcado, segue como antes
    }

    @Test fun `trocar o oleo nao abre a lista de quem ja tem horario`() = runBlocking {
        PatioStore(db).saveWash(null, "Troca de óleo", CarSize.entries.map { SizePrice(it, 12000, 30) })
        booked()
        for (text in listOf("quero trocar meu óleo", "troca de óleo", "trocar o óleo do carro", "trocar o óleo amanhã", "quero trocar de carro")) {
            for (path in listOf(listOf("menu"), listOf("menu", "1"), listOf("menu", "1", "hilux"))) {
                path.forEach { say(it) }
                hasNot(say(text), "17/09/2026")
                assertFalse("$path $text", db.menus().get("chat-client")?.kind == "APPOINTMENTS")
            }
        }
        say("menu"); say("1"); say("hilux")
        has(say("quero trocar meu óleo"), "Troca de óleo")
        say("menu")
        has(say("quero mudar o horário da minha lavagem"), "1️⃣ Lavagem completa, Hilux, quinta, 17/09/2026 às 08:00")
        assertEquals("nada mudou só por pedir", 1, db.dao().upcoming("client", now).size)
    }

    @Test fun `passar e mudar com outras palavras abrem a lista em todas as telas de escolha`() = runBlocking {
        booked()
        for (text in listOf("quero passar minha lavagem pra sexta", "mude meu horário", "mudar a Hilux pra sexta")) {
            for (path in listOf(listOf("menu"), listOf("menu", "1"), listOf("menu", "1", "hilux"))) {
                path.forEach { say(it) }
                has(say(text), "1️⃣ Lavagem completa, Hilux, quinta, 17/09/2026 às 08:00")
            }
        }
    }

    @Test fun `dois veiculos na mesma frase pede um por vez`() = runBlocking {
        say("oi")
        val asked = say("Quero lavar meu Corolla e minha moto")
        has(asked, "Qual é o seu carro?")
        has(say("corolla e moto"), "Escreva *um* modelo de carro")
    }

    @Test fun `perguntar o preco de outro carro mostra os precos dele`() = runBlocking {
        listOf("client" to "a completa da hilux", "ana" to "quanto é a lavagem da Hilux?", "leo" to "completa da hilux").forEach { (client, text) ->
            say("oi", client); say("1", client); has(say("hb20", client), "R$ 70")
            val list = say(text, client)
            has(list, "Hilux (caminhonete)", "R$ 100 · 1h45")
            hasNot(list, "R$ 70")
        }
        has(say("a completa da hilux", "leo"), "completa") // o mesmo carro continua escolhendo o serviço
    }

    @Test fun `servico com nome de carro continua escolhido pelo nome`() = runBlocking {
        PatioStore(db).saveWash(null, "Lavagem de moto", listOf(SizePrice(CarSize.HATCH, 3000, 30)))
        say("oi"); say("1"); say("hb20")
        has(say("lavagem de moto"), "Hoje 16/09")
    }

    @Test fun `tamanho por escrito guarda o modelo ja dito`() = runBlocking {
        say("oi"); say("1")
        has(say("lifan 320 azul"), "*Lifan 320 azul*")
        has(say("sedã"), "*Lifan 320 azul (sedã)*")
        say("0"); say("1"); say("corsa prata")
        has(say("é um corolla"), "*Corolla (sedã)*") // outro modelo escrito vale no lugar do primeiro
    }
}

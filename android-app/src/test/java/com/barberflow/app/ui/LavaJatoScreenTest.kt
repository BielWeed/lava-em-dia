package com.barberflow.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.agendaNowEpochMs
import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.bayId
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.LocalConversationSettings
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.SizePrice
import com.barberflow.app.data.WorkingHoursEntity
import com.barberflow.app.data.mirrorBays
import com.barberflow.app.screens.hojeNowEpochMs
import com.barberflow.app.ui.shell.AppNavigationState
import com.barberflow.app.ui.shell.Destination
import com.barberflow.app.ui.shell.MainTab
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** O dono usando o Lava em Dia: cadastra, abre vagas, marca um carro à mão. Com LAVA_FOTOS=<pasta>, guarda a foto de cada tela. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(FreshSandboxRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class LavaJatoScreenTest : ShellHarness() {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2027, 1, 7)
    private val realAgenda = agendaNowEpochMs
    private val realHoje = hojeNowEpochMs
    private fun at(time: String) = day.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

    @After fun restoreClock() {
        agendaNowEpochMs = realAgenda
        hojeNowEpochMs = realHoje
    }

    private fun clockAt(time: String) {
        agendaNowEpochMs = { at(time) }
        hojeNowEpochMs = { at(time) }
    }

    private fun photo(name: String) {
        val folder = System.getenv("LAVA_FOTOS") ?: return
        val view = requireNotNull(controller).get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        // Folhas e avisos moram em janelas próprias, por cima.
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.window?.decorView?.draw(Canvas(bitmap)) }
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun ShellTestActivity.node(wanted: (SemanticsNode) -> Boolean): SemanticsNode {
        var tries = 0
        while (true) {
            roots(this).asReversed().flatMap { it.walk().toList() }.firstOrNull(wanted)?.let { return it }
            check(tries++ < 200) { "não achei; tem: ${texts(this)}" }
            Thread.sleep(25)
            settle()
        }
    }

    private fun SemanticsNode.says(label: String) =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == label } ||
            walk().any { child -> child.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } }

    private fun ShellTestActivity.type(label: String, value: String) {
        node { it.config.contains(SemanticsActions.SetText) && it.says(label) }.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))
        settle()
    }

    private fun ShellTestActivity.tap(description: String) {
        node { it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled) && it.says(description) }
            .config[SemanticsActions.OnClick].action!!.invoke()
        settle()
    }

    private fun <T> eventually(expected: T, read: suspend () -> T) {
        var tries = 0
        while (runBlocking { read() } != expected && tries++ < 200) { Thread.sleep(25); settle() }
        assertEquals(expected, runBlocking { read() })
    }

    private fun shop(bays: Int = 2) = runBlocking {
        val patio = PatioStore(db)
        patio.saveWash(null, "Lavagem completa", listOf(
            SizePrice(CarSize.HATCH, 7000, 60), SizePrice(CarSize.SEDAN, 8000, 70), SizePrice(CarSize.SUV, 9000, 80),
            SizePrice(CarSize.CAMINHONETE, 10000, 90), SizePrice(CarSize.MOTO, 4000, 40)))
        patio.saveWash(null, "Lavagem simples", listOf(SizePrice(CarSize.HATCH, 4000, 40), SizePrice(CarSize.SEDAN, 4500, 40)))
        patio.ensureFirstBay()
        for (weekday in 1..6) db.dao().saveWorkingHours(WorkingHoursEntity("h$weekday", bayId(1), weekday, 480, 1080))
        mirrorBays(db.dao(), bayId(1))
        patio.setBayCount(bays, at("07:00"))
        db.dao().saveClient(ClientEntity("marcos", "Marcos", "34999990000"))
        db.dao().saveClient(ClientEntity("ana", "Ana", ""))
    }

    private fun tab(tab: MainTab) = AppNavigationState(Destination.Tab(tab), tab)

    @Test fun `cadastra um servico com preco por tamanho`() {
        val app = launch(tab(MainTab.BARBEARIA))
        app.shows("Serviços e preços", "Nenhum serviço ainda", "Carros ao mesmo tempo", "Dias e horários", "Só por ordem de chegada")
        app.click("+ Novo serviço")
        app.type("Nome", "Lavagem completa")
        app.type("Preço de Hatch", "70")
        app.click("Salvar")
        app.shows("Informe quantos minutos leva em Hatch.")
        app.type("Minutos de Hatch", "60")
        app.type("Preço de SUV", "90")
        app.type("Minutos de SUV", "80")
        photo("servico")
        app.click("Salvar")
        app.shows("Lavagem completa", "De R$")
        val saved = runBlocking { db.dao().activeServices() }
        assertEquals(setOf("HATCH" to 7000L, "SUV" to 9000L), saved.map { it.carSize to it.priceCents }.toSet())
    }

    @Test fun `horarios lembrados depois de apagar tudo nao ficam em branco`() {
        shop(bays = 1)
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Dias e horários")
        app.shows("Salvar jornada")
        app.click("Hoje")
        kotlin.concurrent.thread { db.clearAllTables() }
        eventually(0) { db.dao().allProfessionals().size }
        app.click("Lava-jato")
        app.shows("Dias e horários", "Salvar jornada")
        eventually(listOf(bayId(1))) { db.dao().allProfessionals().filter { it.active }.map { it.id } }
    }

    @Test fun `vagas e ordem de chegada mudam com um toque`() {
        shop(bays = 1)
        val app = launch(tab(MainTab.BARBEARIA))
        app.shows("Lavagem completa", "Seg a sáb")
        app.tap("Aumentar")
        eventually(2) { db.dao().allProfessionals().count { it.active } }
        app.shows("O robô marca até 2 carros")
        photo("lava-jato")
        app.tap("Diminuir")
        eventually(1) { db.dao().allProfessionals().count { it.active } }
        val switch = app.node { it.config.contains(SemanticsProperties.ToggleableState) && it.says("Só por ordem de chegada") }
        switch.config[SemanticsActions.OnClick].action!!.invoke()
        eventually(true) { db.dao().conversationPreferences()?.walkInOnly }
    }

    @Test fun `nome repetido e recusado e sair com mudanca pergunta antes`() {
        shop()
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Lavagem simples")
        app.type("Nome", "lavagem COMPLETA")
        app.click("Salvar")
        app.shows(com.barberflow.app.barbearia.DUPLICATE_SERVICE_NAME_MESSAGE)
        app.tap("Voltar")
        app.shows("Sair sem salvar?")
        assertEquals(setOf("Lavagem completa", "Lavagem simples"), runBlocking { db.dao().activeServices().map { it.name }.toSet() })
    }

    @Test fun `diminuir carros com horario cheio avisa e nao muda`() {
        shop()
        runBlocking {
            val hatch = db.dao().activeServices().first { it.carSize == "HATCH" }
            val start = System.currentTimeMillis() + 86_400_000L
            db.dao().insertAppointment(AppointmentEntity("a", "marcos", bayId(1), hatch.id, start, start + 3_600_000L, "CONFIRMED", 7000, car = "Gol"))
            db.dao().insertAppointment(AppointmentEntity("b", "ana", bayId(2), hatch.id, start, start + 3_600_000L, "CONFIRMED", 7000, car = "Onix"))
        }
        val app = launch(tab(MainTab.BARBEARIA))
        app.shows("Lavagem completa", "Carros ao mesmo tempo")
        app.tap("Diminuir")
        app.shows("Não mudei: não consegui encaixar o carro marcado em")
        assertEquals(2, runBlocking { db.dao().activeProfessionals().size })
    }

    @Test fun `horarios abrem sem ter vaga cadastrada`() {
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Dias e horários")
        app.shows("Jornada semanal", "Abertura")
        app.doesNotShow("Vaga 1")
        photo("horarios")
    }

    @Test fun `marca um carro a mao e o app escolhe a vaga livre`() {
        shop()
        clockAt("07:30")
        runBlocking { db.dao().insertAppointment(AppointmentEntity("a", "ana", bayId(1), db.dao().activeServices().first { it.carSize == "SUV" }.id, at("09:00"), at("10:20"), "CONFIRMED", 9000, car = "Compass preto")) }
        val app = launch(AppNavigationState(Destination.NovoAgendamento(date = day.toString()), MainTab.AGENDA))
        app.shows("Marcos", "Modelo e cor", "Escolha o tamanho do carro")
        app.doesNotShow("Com quem", "Vaga 1")
        app.click("Marcos")
        app.type("Modelo e cor", "HB20 branco")
        app.node { it.config.contains(SemanticsActions.OnClick) && it.walk().any { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t -> t.text.startsWith("Lavagem completa") } } }
            .config[SemanticsActions.OnClick].action!!.invoke()
        settle()
        app.click("09:00")
        photo("marcar")
        app.click("Confirmar agendamento")
        eventually(listOf("HB20 branco" to bayId(2))) {
            db.dao().futureConfirmedAppointmentsWithPrefix("vaga-", at("07:30")).filter { it.clientId == "marcos" }.map { it.car to it.professionalId }
        }
    }

    @Test fun `trocar de cliente nao leva o carro do outro e a cor nao desfaz o tamanho`() {
        shop()
        clockAt("07:30")
        val app = launch(AppNavigationState(Destination.NovoAgendamento(date = day.toString()), MainTab.AGENDA))
        fun field() = app.node { it.config.contains(SemanticsActions.SetText) && it.says("Modelo e cor") }.config[SemanticsProperties.EditableText].text
        fun chosen(size: String) = app.node { it.config.contains(SemanticsActions.OnClick) && it.says(size) }.config.getOrNull(SemanticsProperties.Selected)
        app.click("Marcos")
        app.type("Modelo e cor", "Onix")
        assertEquals(true, chosen("Hatch"))
        app.click("Sedã")
        app.type("Modelo e cor", "Onix prata")
        assertEquals(true, chosen("Sedã"))
        app.click("Trocar")
        app.click("Ana")
        repeat(20) { Thread.sleep(25); settle() }
        assertEquals("", field())
        assertEquals(false, chosen("Sedã"))
    }

    @Test fun `hoje mostra o carro na lavagem com o aviso de pronto`() {
        shop()
        clockAt("09:30")
        runBlocking {
            val hatch = db.dao().activeServices().first { it.carSize == "HATCH" }
            db.dao().insertAppointment(AppointmentEntity("a", "marcos", bayId(1), hatch.id, at("09:00"), at("10:00"), "CONFIRMED", 7000, car = "HB20 branco"))
            db.dao().insertAppointment(AppointmentEntity("b", "ana", bayId(2), hatch.id, at("11:00"), at("12:00"), "CONFIRMED", 7000, car = "Gol prata"))
        }
        val app = launch(tab(MainTab.HOJE))
        app.shows("Na lavagem", "HB20 branco", "Avisar que está pronto", "Gol prata")
        assertTrue(texts(app).none { it.contains("Vaga ") })
        photo("hoje")
        app.click("Agenda")
        app.shows("HB20 branco", "Gol prata", "Livre")
        assertTrue(texts(app).none { it.contains("Vaga ") })
        photo("agenda")
    }

    private fun roundsOn(deliveryCars: Int = 1) = runBlocking {
        LocalConversationSettings(db).saveRounds(
            RoundSettings(
                enabled = true, pickups = listOf(Round(480, 1)), deliveries = listOf(Round(1020, deliveryCars)), stopWashing = true, priceCents = 1500,
                days = (1..6).toSet(),
            ),
        )
    }

    private fun bookedWithRounds() = AppointmentEntity(
        "a", "marcos", bayId(1), runBlocking { db.dao().activeServices().first { it.carSize == "HATCH" }.id }, at("09:00"), at("10:00"), "CONFIRMED", 7000,
        car = "HB20 branco", pickupAtEpochMs = at("08:00"), deliveryAtEpochMs = at("17:00"), roundMinutes = 60, transportFeeCents = 3000,
        address = "Rua das Flores, 123, Centro",
    )

    @Test fun `liga a busca e a entrega e o banco guarda`() {
        shop(bays = 1)
        val app = launch(tab(MainTab.BARBEARIA))
        app.shows("Busca e entrega", "Desligado")
        app.tap("Busca e entrega")
        app.shows("Buscar o carro", "Entregar o carro", "Tempo para ir e voltar")
        fun switch(label: String) {
            app.node { it.config.contains(SemanticsProperties.ToggleableState) && it.says(label) }.config[SemanticsActions.OnClick].action!!.invoke()
            settle()
        }
        switch("Buscar o carro")
        switch("Entregar o carro")
        app.shows("08:00", "17:00", "Grátis")
        app.tap("Mais carros às 08:00")
        photo("busca-ajustes")
        app.click("Salvar")
        eventually(listOf(Round(480, 2)) to listOf(Round(1020, 1))) { RoundSettings.decode(db.dao().conversationPreferences()?.transport).let { it.pickups to it.deliveries } }
        app.shows("Busco às 08:00 · entrego às 17:00")
    }

    @Test fun `marca a mao com busca e entrega e endereco`() {
        shop(bays = 1)
        roundsOn()
        clockAt("06:30")
        val app = launch(AppNavigationState(Destination.NovoAgendamento(date = day.toString()), MainTab.AGENDA))
        app.click("Marcos")
        app.type("Modelo e cor", "HB20 branco")
        app.node { it.config.contains(SemanticsActions.OnClick) && it.walk().any { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t -> t.text.startsWith("Lavagem completa") } } }
            .config[SemanticsActions.OnClick].action!!.invoke()
        settle()
        app.tap("09:00")
        app.tap("Buscar e entregar")
        app.type("Endereço", "Rua das Flores, 123, Centro")
        photo("busca-marcar")
        app.click("Confirmar agendamento")
        eventually(listOf(at("08:00"), at("17:00"), 3000L, "Rua das Flores, 123, Centro")) {
            db.dao().futureConfirmedAppointmentsWithPrefix("vaga-", at("06:30")).firstOrNull { it.clientId == "marcos" }
                ?.let { listOf(it.pickupAtEpochMs, it.deliveryAtEpochMs, it.transportFeeCents, it.address) }
        }
    }

    @Test fun `hoje separa quem buscar e quem entregar`() {
        shop(bays = 1)
        roundsOn()
        clockAt("07:40")
        runBlocking { db.dao().insertAppointment(bookedWithRounds()) }
        val app = launch(tab(MainTab.HOJE))
        app.shows("HB20 branco", "Rua das Flores, 123, Centro", "Estou indo buscar", "Mapa")
        photo("busca-hoje")
    }

    @Test fun `o dono tira a busca sem mudar a hora da lavagem`() {
        shop(bays = 1)
        roundsOn()
        clockAt("06:30")
        runBlocking { db.dao().insertAppointment(bookedWithRounds()) }
        val app = launch(tab(MainTab.HOJE))
        app.tap("Rua das Flores, 123, Centro")
        app.tap("Remarcar horário")
        app.tap("09:00")
        fun disabled() = app.node { it.config.contains(SemanticsActions.OnClick) && it.says("Confirmar novo horário") }.config.contains(SemanticsProperties.Disabled)
        assertTrue("nada mudou ainda", disabled())
        app.tap("Cliente leva e retira")
        photo("busca-remarcar")
        app.tap("Confirmar novo horário")
        eventually(listOf(at("09:00"), 0L, 0L)) { db.dao().appointment("a")!!.let { listOf(it.startsAtEpochMs, it.pickupAtEpochMs, it.deliveryAtEpochMs) } }
    }

    @Test fun `primeira abertura pergunta pelo arquivo pronto`() {
        finishOnboarding(false)
        val app = launch(null)
        app.shows("Vamos preparar seu lava-jato", "Já tem um arquivo pronto do lava-jato?", "Escolher o arquivo", "Dias e horários")
        photo("primeira-vez")
    }

    /** Três carros futuros (dois Hatch, um SUV), um que já passou e um cancelado, todos em "Lavagem completa". */
    private fun booked() = runBlocking {
        val rows = db.dao().activeServices().filter { it.name == "Lavagem completa" }
        suspend fun book(id: String, size: String, start: String, end: String, bay: Int = 1, status: String = "CONFIRMED") {
            val service = rows.first { it.carSize == size }
            db.dao().insertAppointment(AppointmentEntity(id, "marcos", bayId(bay), service.id, at(start), at(end), status, service.priceCents, car = "HB20 branco"))
        }
        book("passou", "HATCH", "08:00", "09:00")
        book("h1", "HATCH", "13:00", "14:00")
        book("h2", "HATCH", "13:00", "14:00", bay = 2)
        book("s1", "SUV", "15:00", "16:20")
        book("fora", "HATCH", "16:30", "17:30", status = "CANCELLED")
    }

    @Test fun `tirar servico diz quantos carros marcados sao atingidos`() {
        shop()
        booked()
        clockAt("12:00")
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Lavagem completa")
        app.click("Tirar este serviço")
        assertTrue(texts(app).toString(), texts(app).any { "3 carros já marcados" in it && "não poderão mudar de horário" in it })
        photo("tirar-servico")
        app.click("Tirar")
        eventually(setOf("Lavagem simples")) { db.dao().activeServices().map { it.name }.toSet() }
    }

    @Test fun `tirar servico sem carro marcado nao fala de carro preso`() {
        shop()
        clockAt("12:00")
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Lavagem completa")
        app.click("Tirar este serviço")
        app.shows("Tirar Lavagem completa?")
        assertTrue(texts(app).none { "mudar de horário" in it })
    }

    @Test fun `apagar o preco de um tamanho com carro marcado pergunta antes`() {
        shop()
        booked()
        clockAt("12:00")
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Lavagem completa")
        app.type("Preço de SUV", "")
        app.click("Salvar")
        assertTrue(texts(app).toString(), texts(app).any { "1 carro já marcado" in it && "não poderá mudar de horário" in it })
        assertTrue("nada pode ser salvo antes da resposta", runBlocking { db.dao().activeServices() }.any { it.carSize == "SUV" })
        app.click("Salvar assim mesmo")
        eventually(false) { db.dao().activeServices().any { it.carSize == "SUV" } }
    }

    @Test fun `mudar o preco com carro marcado avisa que fica o preco antigo`() {
        shop()
        booked()
        clockAt("12:00")
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Lavagem completa")
        app.type("Preço de Hatch", "75")
        app.click("Salvar")
        assertTrue(texts(app).toString(), texts(app).any { "2 carros já marcados" in it && "preço antigo" in it })
        photo("mudar-preco")
        app.click("Voltar")
        assertEquals(7000L, runBlocking { db.dao().activeServices() }.first { it.name == "Lavagem completa" && it.carSize == "HATCH" }.priceCents)
        app.click("Salvar")
        app.click("Salvar assim mesmo")
        eventually(7500L) { db.dao().activeServices().first { it.name == "Lavagem completa" && it.carSize == "HATCH" }.priceCents }
        assertEquals(7000L, runBlocking { db.dao().appointment("h1") }?.priceCents)
    }

    @Test fun `salvar sem atingir carro marcado nao pergunta`() {
        shop()
        booked()
        clockAt("12:00")
        val app = launch(tab(MainTab.BARBEARIA))
        app.click("Lavagem completa")
        app.type("Preço de Moto", "45")
        app.click("Salvar")
        eventually(4500L) { db.dao().activeServices().first { it.carSize == "MOTO" }.priceCents }
    }

    @Test fun `trocar o cliente do horario cita o carro antes de passar`() {
        shop()
        clockAt("12:00")
        runBlocking {
            val suv = db.dao().activeServices().first { it.carSize == "SUV" }
            db.dao().insertAppointment(AppointmentEntity("s1", "marcos", bayId(1), suv.id, at("15:00"), at("16:20"), "CONFIRMED", 9000, car = "HB20 branco"))
        }
        val app = launch(tab(MainTab.AGENDA))
        app.node { n -> n.config.contains(SemanticsActions.OnClick) && n.walk().any { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "HB20 branco" in it.text } } }
            .config[SemanticsActions.OnClick].action!!.invoke()
        settle()
        app.click("Trocar cliente")
        app.click("Ana")
        assertTrue(texts(app).toString(), texts(app).any { "O carro continua HB20 branco (SUV, R$ 90)" in it && "cancele este horário e marque de novo" in it })
        photo("trocar-cliente")
        app.click("Passar horário")
        eventually("ana" to "HB20 branco") { db.dao().appointment("s1")!!.let { it.clientId to it.car } }
    }

    @Test fun `emoji na ponta do nome do carro nao estraga a copia de seguranca`() {
        shop()
        clockAt("07:30")
        val app = launch(AppNavigationState(Destination.NovoAgendamento(date = day.toString()), MainTab.AGENDA))
        app.click("Marcos")
        app.type("Modelo e cor", "HB20 branco com adesivo azul \uD83D\uDE97")
        app.node { it.config.contains(SemanticsActions.OnClick) && it.walk().any { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t -> t.text.startsWith("Lavagem completa") } } }
            .config[SemanticsActions.OnClick].action!!.invoke()
        settle()
        app.click("09:00")
        app.click("Confirmar agendamento")
        eventually("HB20 branco com adesivo azul") { db.dao().lastAppointmentWithCar("marcos")?.car?.trim() }
        assertTrue("HB20 branco com adesivo azul" in runBlocking { com.barberflow.app.LocalDataTransfer(db).exportJson() })
    }
}

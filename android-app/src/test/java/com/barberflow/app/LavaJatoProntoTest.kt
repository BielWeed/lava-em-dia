package com.barberflow.app

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.activation.ActivationResult
import com.barberflow.app.activation.ActivationRuntime
import com.barberflow.app.agenda.whatsAppNumber
import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.PersistentConversationCoordinator
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.BotSettingsEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.ServiceEntity
import com.barberflow.app.data.businessNameOf
import com.barberflow.app.licensing.LicenseVerifier
import com.barberflow.app.messaging.MessagingSettings
import com.barberflow.app.messaging.clearLocalDataAndStopRobotExtras
import com.barberflow.licensing.DeviceCode
import com.barberflow.licensetool.ActivationIssuer
import com.barberflow.licensetool.KeyVault
import java.io.File
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * O arquivo `modelos/lava-jato-pronto.json`, restaurado pelo mesmo caminho do botão "Restaurar" da tela
 * (leitura do arquivo, validação, pausa, troca dos dados e limpeza das preferências), num banco em arquivo e vazio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LavaJatoProntoTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val arquivo = File("../modelos/lava-jato-pronto.json")
    private lateinit var db: AppDatabase

    @Before fun abrir() {
        db = Room.databaseBuilder(context, AppDatabase::class.java, "lava-jato-pronto-teste.db").build()
    }

    @After fun fechar() {
        db.close()
        context.deleteDatabase("lava-jato-pronto-teste.db")
    }

    private suspend fun restaurar(): RestoreCompletion {
        val messaging = MessagingSettings(context)
        return restoreBackupFromUri(
            context = context,
            db = db,
            uri = Uri.fromFile(arquivo.absoluteFile),
            openInputStream = { _, _ -> arquivo.inputStream() },
            clearPreferences = { check(clearLocalDataAndStopRobotExtras(context) { messaging.clearLocalData() }) },
        )
    }

    @Test fun `instalacao limpa fica com servicos precos e horarios`() = runBlocking {
        assertTrue(db.dao().allServices().isEmpty())
        assertEquals(RestoreCompletion.COMPLETE, restaurar())

        val tabela = db.dao().allServices().onEach { assertTrue(it.active) }
            .groupBy { it.name }
            .mapValues { (_, linhas) -> linhas.associate { CarSize.of(it.carSize)!! to (it.priceCents to it.durationMinutes) } }
        val (h, s, u, c, m) = CarSize.entries
        assertEquals(
            mapOf(
                "Lavagem simples" to mapOf(h to (4000L to 40), s to (4500L to 45), u to (5500L to 50), c to (6500L to 60), m to (2500L to 30)),
                "Lavagem completa" to mapOf(h to (7000L to 70), s to (7500L to 75), u to (9000L to 90), c to (10000L to 105), m to (4000L to 45)),
                "Lavagem com cera" to mapOf(h to (9000L to 90), s to (10000L to 100), u to (12000L to 120), c to (14000L to 135)),
                "Higienização interna" to mapOf(h to (25000L to 240), s to (28000L to 240), u to (32000L to 270), c to (35000L to 300)),
            ),
            tabela,
        )
        assertEquals(setOf("vaga-1", "vaga-2"), db.dao().allProfessionals().filter { it.active }.map { it.id }.toSet())
        for (vaga in listOf("vaga-1", "vaga-2")) {
            val dias = db.dao().allWorkingHours().filter { it.professionalId == vaga }.associate { it.dayOfWeek to (it.startMinute to it.endMinute) }
            assertEquals((1..6).associateWith { 480 to if (it == 6) 840 else 1080 }, dias)
        }
        assertEquals("Lava-jato Exemplo", businessNameOf(db.dao().conversationPreferences()!!.frameTitle))
        assertEquals(24, db.dao().clients().first().size)
    }

    @Test fun `restaurar troca o que havia e deixa o robo desligado mesmo que estivesse ligado`() = runBlocking {
        db.dao().saveService(ServiceEntity("antigo", "Serviço do dono", 30, 1000))
        db.dao().saveClient(ClientEntity("antigo", "Cliente do dono", ""))
        db.dao().saveSettings(BotSettingsEntity(paused = false))
        MessagingSettings(context).apply { operationalEnabled = true; paused = false }
        assertTrue(MessagingSettings(context).operationalEnabled)
        assertFalse(MessagingSettings(context).paused)

        assertEquals(RestoreCompletion.COMPLETE, restaurar())

        assertTrue(db.dao().allServices().none { it.id == "antigo" })
        assertTrue(db.dao().clientsByIds(listOf("antigo")).isEmpty())
        assertTrue(db.dao().settingsValue()!!.paused)
        assertFalse(MessagingSettings(context).operationalEnabled)
        assertTrue(MessagingSettings(context).paused)
    }

    @Test fun `a ativacao do aparelho continua valendo depois de restaurar`() = runBlocking {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "0123456789abcdef")
        val cofre = KeyVault(temporary.newFolder("cofre"))
        val publica = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(cofre.create("led-ensaio"))))
        val verificador = LicenseVerifier(mapOf("led-ensaio" to publica))
        val codigo = ActivationIssuer("led-ensaio", cofre.load().second, clock = { Instant.parse("2026-12-30T12:00:00Z") })
            .issue(DeviceCode.deviceIdFor("0123456789abcdef", context.packageName))
        val antes = ActivationRuntime.newController(context, verificador)
        antes.initialize()
        assertEquals(ActivationResult.ACTIVATED, antes.activate(codigo))
        val guardado = File(context.noBackupFilesDir, "activation.v1")
        val bytes = guardado.readBytes()

        assertEquals(RestoreCompletion.COMPLETE, restaurar())

        assertArrayEquals(bytes, guardado.readBytes())
        val depois = ActivationRuntime.newController(context, verificador)
        depois.initialize()
        assertTrue(depois.view().automationAllowed)
        assertNull(depois.view().problem)
    }

    @Test fun `o arquivo nao ativa um aparelho que nao estava ativado`() = runBlocking {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "0123456789abcdef")
        restaurar()
        val controle = ActivationRuntime.newController(context, LicenseVerifier(ActivationRuntime.publicKeys()))
        controle.initialize()
        assertFalse(controle.view().automationAllowed)
        assertFalse(File(context.noBackupFilesDir, "activation.v1").exists())
    }

    @Test fun `o arquivo nao leva chave nem codigo e os telefones nao existem`() = runBlocking {
        val texto = arquivo.readText()
        for (proibido in listOf("eyJ", "led-", "MFkw", "MIG", "\"paused\":0")) assertFalse(proibido, proibido in texto)
        assertTrue("\"pixKey\":\"\"" in texto)
        restaurar()
        for (cliente in db.dao().clients().first()) {
            assertTrue(cliente.name, cliente.name.endsWith(" Exemplo"))
            assertTrue(cliente.phone, cliente.phone.startsWith("(00) ")) // DDD que não existe
            assertNull("não pode abrir conversa com um número", whatsAppNumber(cliente.phone))
        }
    }

    @Test fun `depois de restaurar nada fica para enviar lembrar ou avisar`() = runBlocking {
        restaurar()
        val leitura = db.openHelper.readableDatabase
        for (tabela in listOf("outbox", "reminders", "messaging_bindings", "conversation_sessions", "conversation_menus", "inbound_events", "message_templates")) {
            assertEquals(tabela, 0, leitura.query("SELECT COUNT(*) FROM $tabela").use { it.moveToFirst(); it.getInt(0) })
        }
        assertEquals(0, shadowOf(context.getSystemService(NotificationManager::class.java)).size())
        assertNull(shadowOf(context as Application).nextStartedActivity)
    }

    @Test fun `todo dia util ate 30 de janeiro tem carros marcados e horario livre para o robo`() = runBlocking {
        restaurar()
        db.dao().saveSettings(BotSettingsEntity(paused = false))
        val zona = ZoneId.of("America/Sao_Paulo")
        val confirmados = db.dao().appointments().first().filter { it.status == "CONFIRMED" }
            .groupingBy { Instant.ofEpochMilli(it.startsAtEpochMs).atZone(zona).toLocalDate() }.eachCount()
        var dia = LocalDate.parse("2026-12-30")
        while (dia <= LocalDate.parse("2027-01-30")) {
            val fechado = dia.dayOfWeek.value == 7 || dia == LocalDate.parse("2027-01-01")
            if (fechado) assertNull(dia.toString(), confirmados[dia]) else assertTrue("$dia: ${confirmados[dia]}", (confirmados[dia] ?: 0) >= 2)
            dia = dia.plusDays(1)
        }
        assertTrue("histórico", confirmados.filterKeys { it < LocalDate.parse("2026-12-30") }.values.sum() > 150)

        var n = 0
        for (data in listOf("2026-12-30", "2026-12-31", "2027-01-04", "2027-01-15", "2027-01-29")) {
            val pessoa = "novo-$data"
            db.dao().saveClient(ClientEntity(pessoa, "Pessoa Nova", ""))
            val agora = LocalDate.parse(data).atTime(8, 5).atZone(zona).toInstant().toEpochMilli()
            suspend fun diz(texto: String) =
                PersistentConversationCoordinator(db).process("e-${n++}", "chat-$data", pessoa, texto, agora).reply.orEmpty()
            assertTrue(diz("oi").contains("Marcar lavagem"))
            diz("1")
            val servicos = diz("hb20 branco")
            for (parte in listOf("Lavagem simples — R$ 40", "Lavagem completa — R$ 70", "Lavagem com cera — R$ 90", "Higienização interna — R$ 250")) {
                assertTrue("faltou $parte em $servicos", parte in servicos)
            }
            diz("lavagem simples")
            diz("1")
            val resumo = diz("1")
            assertTrue("$data: $resumo", "R$ 40" in resumo)
            assertTrue(data, diz("1").contains("Horário confirmado"))
        }
    }
}

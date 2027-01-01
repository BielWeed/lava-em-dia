package com.barberflow.app.conversation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.data.AppDatabase
import com.barberflow.app.data.BotSettingsEntity
import com.barberflow.app.data.ClientEntity
import com.barberflow.app.data.ConversationPreferencesEntity
import com.barberflow.app.data.PatioStore
import com.barberflow.app.data.SizePrice
import com.barberflow.app.data.WorkingHoursEntity
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Sem busca e entrega ligada, o robô escreve exatamente o que escrevia na 1.0.1. O arquivo `conversa-1.0.1.txt` foi gerado por
 * esta mesma classe rodando no código da 1.0.1 (5c8eacc); por isso ela só usa o que já existia lá.
 *
 * Em 31/12/2026 o arquivo mudou só nas horas oferecidas (e na numeração e nas escolhas que dependem delas): hoje a lista começa na
 * próxima meia hora e inclui o fim de cada carro. Nenhuma frase mudou.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ConversaIgualA101Test {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val now = Instant.parse("2026-09-16T11:00:00Z").toEpochMilli() // quarta, 08:00 em São Paulo

    private val scripts = listOf(
        listOf("oi", "1", "hb20 branco", "lavagem completa", "1", "3", "1", "agendamentos", "1", "1", "2", "2", "1", "agendamentos", "1", "2", "1"),
        listOf("bom dia", "1", "compass", "2", "2", "voltar", "1", "1", "2", "voltar", "3", "2", "1", "1", "obrigado"),
        listOf("oi", "vocês buscam?", "tem leva e traz?", "busca e entrega", "1", "moto", "1", "vocês buscam", "1", "sim", "2", "1", "sim"),
        listOf("oi", "1", "4", "voltar", "1", "1", "99", "abc", "1", "77", "xyz", "zzz"),
        listOf("quero lavar meu hb20 amanhã às 10", "1", "1", "1", "1"),
        listOf("oi", "2", "3"),
        listOf("oi", "1", "gol", "lavagem completa", "Rua das Flores, 123", "1", "menu", "0", "1", "voltar", "voltar"),
        listOf("oi", "1", "s10", "lavagem", "1", "1", "2", "1", "1", "1", "quero cancelar", "1", "2", "1"),
    )

    private suspend fun transcript(style: String, walkIn: Boolean): String {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        val out = StringBuilder("##### $style chegada=$walkIn\n")
        try {
            val dao = db.dao()
            dao.saveSettings(BotSettingsEntity(paused = false))
            val patio = PatioStore(db)
            patio.setBayCount(1, now)
            for (day in 1..6) dao.saveWorkingHours(WorkingHoursEntity("h$day", "vaga-1", day, 480, 1080))
            patio.saveWash(null, "Lavagem completa", CarSize.entries.mapIndexed { i, size -> SizePrice(size, 5000L + i * 1000, 60 + i * 10) })
            patio.saveWash(null, "Ducha", CarSize.entries.map { SizePrice(it, 0, 30) })
            dao.saveConversationPreferences(
                (dao.conversationPreferences() ?: ConversationPreferencesEntity()).copy(stylePresetId = style, walkInOnly = walkIn, paymentMode = "PIX", pixKey = "loja@exemplo.com"),
            )
            scripts.forEachIndexed { number, texts ->
                dao.saveClient(ClientEntity("c$number", "Cliente Teste", ""))
                out.append("=== conversa $number\n")
                texts.forEachIndexed { index, text ->
                    val result = PersistentConversationCoordinator(db).process("e-$number-$index", "chat-$number", "c$number", text, now + index)
                    out.append("CLIENTE: ").append(text).append("\nROBO: ").append(result.reply ?: "(nada)").append("\n")
                }
                dao.lastBookings("c$number", zone, out)
            }
        } finally {
            db.close()
        }
        return out.toString()
    }

    private suspend fun com.barberflow.app.data.BarberDao.lastBookings(client: String, zone: ZoneId, out: StringBuilder) =
        upcoming(client, 0).forEach { booking ->
            out.append("MARCADO: ").append(Instant.ofEpochMilli(booking.startsAtEpochMs).atZone(zone)).append(' ')
                .append(booking.professionalId).append(' ').append(booking.status).append(' ').append(booking.priceCents).append(' ').append(booking.car).append("\n")
        }

    @Test fun `desligado o robo escreve igual a 1-0-1`() = runBlocking {
        val actual = STYLES.map { style -> transcript(style, walkIn = false) }.joinToString("") + transcript(STYLES.first(), walkIn = true)
        File("build").mkdirs()
        println("<<<TRANSCRICAO\n${actual}TRANSCRICAO>>>")
        assertEquals(File("src/test/resources/conversa-1.0.1.txt").readText().replace("\r\n", "\n"), actual)
    }

    private companion object {
        val STYLES = listOf("PADRAO", "FORMAL", "DESCONTRAIDO", "ENXUTO")
    }
}

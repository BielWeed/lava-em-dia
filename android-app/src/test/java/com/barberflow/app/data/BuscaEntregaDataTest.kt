package com.barberflow.app.data

import com.barberflow.app.conversation.CarSize
import com.barberflow.app.agenda.SeenWarnings
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.LocalDataTransfer
import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.epochAt
import com.barberflow.app.clientesconversas.ClientesAcoes
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Banco 19, reserva e cópia de segurança da busca e entrega. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BuscaEntregaDataTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2031, 9, 18) // quinta
    private fun at(hour: Int, minute: Int = 0, on: LocalDate = day) = epochAt(on, hour * 60 + minute, zone)!!
    private val settings = RoundSettings(
        enabled = true, pickups = listOf(Round(480, 1)), deliveries = listOf(Round(1020, 2)), stopWashing = true, priceCents = 1500,
    )

    private fun memory() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    private suspend fun seed(db: AppDatabase, bays: Int = 2) {
        val dao = db.dao()
        dao.saveSettings(BotSettingsEntity(paused = false, timezone = "America/Sao_Paulo"))
        listOf("c", "d", "e").forEach { dao.saveClient(ClientEntity(it, "Cliente $it", "")) }
        PatioStore(db).setBayCount(bays, 0)
        dao.saveService(ServiceEntity("s", "Lavagem", 60, 7000))
        (1..bays).forEach { bay -> (4..5).forEach { dao.saveWorkingHours(WorkingHoursEntity("h$bay-$it", "vaga-$bay", it, 480, 1080)) } }
        LocalConversationSettings(db).saveRounds(settings)
    }

    private fun trip(id: String, client: String, bay: String = "vaga-1", start: Long = at(9)) = AppointmentEntity(
        id, client, bay, "s", start, start + 3_600_000, "CONFIRMED", 7000,
        pickupAtEpochMs = at(8), deliveryAtEpochMs = at(17), roundMinutes = 60, transportFeeCents = 3000, address = "Rua A, 1",
    )

    @Test fun `banco 18 abre no 19 sem perder nada`() = runBlocking {
        val name = "lava-18.db"
        context.deleteDatabase(name)
        val schema = JSONObject(File("schemas/com.barberflow.app.data.AppDatabase/18.json").readText()).getJSONObject("database")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(18) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val entity = entities.getJSONObject(i)
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                        val indices = entity.optJSONArray("indices") ?: continue
                        for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                    db.execSQL(
                        "INSERT INTO appointments(id,clientId,professionalId,serviceId,startsAtEpochMs,endsAtEpochMs,status,priceCents,car) " +
                            "VALUES('a','c','vaga-1','s',1000,2000,'CONFIRMED',4000,'Gol')",
                    )
                    db.execSQL("INSERT INTO conversation_preferences(singleton,timeoutMinutes,greeting,invalidInput,metricsConsent,pixKey,walkInOnly) VALUES(1,45,'Oi','Hein',0,'chave',1)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        helper.writableDatabase
        helper.close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_18_19).build()
        try {
            assertEquals(19, db.openHelper.readableDatabase.version)
            assertEquals(AppointmentEntity("a", "c", "vaga-1", "s", 1000, 2000, "CONFIRMED", 4000, car = "Gol"), db.dao().appointment("a"))
            val preferences = db.dao().conversationPreferences()!!
            assertEquals(45, preferences.timeoutMinutes)
            assertTrue(preferences.walkInOnly)
            assertFalse("atualizar não liga a busca de ninguém", RoundSettings.decode(preferences.transport).enabled)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    /** Uma linha preenchida em cada tabela da 1.0.1: depois de atualizar, toda coluna antiga continua com o mesmo valor. */
    @Test fun `atualizar da 1-0-1 guarda cada coluna de cada tabela`() {
        val name = "lava-18-cheio.db"
        context.deleteDatabase(name)
        val entities = JSONObject(File("schemas/com.barberflow.app.data.AppDatabase/18.json").readText())
            .getJSONObject("database").getJSONArray("entities").let { all -> (0 until all.length()).map(all::getJSONObject) }
        fun columns(entity: JSONObject) = entity.getJSONArray("fields").let { all -> (0 until all.length()).map { all.getJSONObject(it).getString("columnName") } }
        fun dump(db: SupportSQLiteDatabase) = entities.associate { entity ->
            val names = columns(entity)
            entity.getString("tableName") to db.query("SELECT ${names.joinToString(",") { "`$it`" }} FROM `${entity.getString("tableName")}`").use { cursor ->
                buildList { while (cursor.moveToNext()) add(names.indices.map { cursor.getString(it) }) }
            }
        }
        var before = emptyMap<String, List<List<String?>>>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(18) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    entities.forEachIndexed { index, entity ->
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                        entity.optJSONArray("indices")?.let { all ->
                            for (j in 0 until all.length()) db.execSQL(all.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                        }
                        val fields = entity.getJSONArray("fields").let { all -> (0 until all.length()).map(all::getJSONObject) }
                        val values = fields.mapIndexed { i, field -> if (field.getString("affinity") == "TEXT") "'texto $index-$i ção'" else "${index * 100 + i + 1}" }
                        db.execSQL("INSERT INTO `$table`(${columns(entity).joinToString(",") { "`$it`" }}) VALUES(${values.joinToString(",")})")
                    }
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        before = dump(helper.writableDatabase)
        helper.close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_18_19).allowMainThreadQueries().build()
        try {
            assertTrue(before.size > 8 && before.values.all { it.size == 1 })
            assertEquals(before, dump(db.openHelper.readableDatabase))
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun `rodada cheia so com o dono decidindo`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            assertTrue(BookingStore(db).reserve(trip("a", "c")))
            val second = trip("b", "d", bay = "vaga-2")
            assertFalse(BookingStore(db).reserve(second))
            assertEquals(null, db.dao().appointment("b"))
            assertFalse("viu só o aviso da entrega", BookingStore(db).reserve(second, ownerDecided = SeenWarnings(delivery = true)))
            assertTrue(BookingStore(db).reserve(second, ownerDecided = SeenWarnings.ALL))
        } finally {
            db.close()
        }
    }

    @Test fun `reserva sem sentido e recusada mesmo com o dono decidindo`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            val store = BookingStore(db)
            val good = trip("a", "c")
            listOf(
                good.copy(address = " "),
                good.copy(roundMinutes = 45),
                good.copy(startsAtEpochMs = at(8, 30), endsAtEpochMs = at(9, 30)),
                good.copy(deliveryAtEpochMs = at(9, 30)),
                good.copy(transportFeeCents = -1),
                good.copy(pickupAtEpochMs = 0, deliveryAtEpochMs = 0),
            ).forEach { assertFalse("$it", store.reserve(it, ownerDecided = SeenWarnings.ALL)) }
            assertTrue(store.reserve(good))
        } finally {
            db.close()
        }
    }

    @Test fun `sozinho a lavagem nao cai em cima da rodada nem a rodada em cima da lavagem`() = runBlocking {
        val db = memory()
        try {
            seed(db, bays = 1)
            val store = BookingStore(db)
            assertTrue(store.reserve(trip("a", "c")))
            fun plain(id: String, start: Long) = AppointmentEntity(id, "d", "vaga-1", "s", start, start + 3_600_000, "CONFIRMED", 7000)
            assertFalse(store.reserve(plain("b", at(8))))
            assertFalse(store.reserve(plain("b", at(16, 30))))
            assertTrue(store.reserve(plain("b", at(16))))
            // Sexta: já há lavagem às 8:00, então não dá para sair buscar às 8:00.
            val friday = day.plusDays(1)
            assertTrue(store.reserve(plain("f", at(8, on = friday))))
            assertFalse(store.reserve(trip("g", "e", start = at(9, on = friday)).copy(pickupAtEpochMs = at(8, on = friday), deliveryAtEpochMs = at(17, on = friday))))
        } finally {
            db.close()
        }
    }

    @Test fun `remarcar leva a rodada junto e zera so o aviso que mudou`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            val store = BookingStore(db)
            assertTrue(store.reserve(trip("a", "c")))
            assertEquals(1, db.dao().markPickupNotice("a", 5))
            // Sem dizer nada das rodadas, mudar o dia deixaria a busca no dia velho: recusa.
            assertFalse(store.reschedule("a", at(9, on = day.plusDays(1)), at(10, on = day.plusDays(1)), "op1"))
            val friday = day.plusDays(1)
            assertTrue(
                store.reschedule(
                    "a", at(9, on = friday), at(10, on = friday), "op2",
                    rounds = BookedRounds(at(8, on = friday), at(17, on = friday), 60, 3000, "Rua A, 1"),
                ),
            )
            val moved = db.dao().appointment("a")!!
            assertEquals(listOf(at(8, on = friday), at(17, on = friday), 0L), listOf(moved.pickupAtEpochMs, moved.deliveryAtEpochMs, moved.pickupNoticeAtEpochMs))
            // O cliente passa a trazer: a taxa some junto.
            assertTrue(store.reschedule("a", at(9, on = friday), at(10, on = friday), "op3", rounds = BookedRounds()))
            assertEquals(7000L, totalPriceCents(db.dao().appointment("a")!!, null))
        } finally {
            db.close()
        }
    }

    @Test fun `trocar o cliente nao leva o endereco do outro`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            assertTrue(BookingStore(db).reserve(trip("a", "c")))
            assertFalse(BookingStore(db).changeClient("a", "d").changed)
            assertEquals("c", db.dao().appointment("a")!!.clientId)
        } finally {
            db.close()
        }
    }

    @Test fun `apagar endereco limpa o que passou e guarda o que falta fazer`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            val dao = db.dao()
            dao.saveMessagingBinding(MessagingBindingEntity(conversationId = "chat", clientId = "c", displayLabel = "Ana", paused = false, lastSeenAt = 1))
            dao.enqueue(OutboxEntity("m", "chat", "🏠 *Endereço:* Rua A, 1, Centro\nValor", "m", state = "SENT"))
            dao.saveConversation(ConversationSessionEntity("chat", "c", "REVIEW", "s", null, null, null, false, 1, "k", transport = "{}"))
            assertTrue(BookingStore(db).reserve(trip("a", "c")))
            val acoes = ClientesAcoes(db)
            assertEquals("a entrega das 17 às 18 ainda não terminou", 0, acoes.apagarEndereco("c", at(17, 59)))
            assertEquals("Rua A, 1", dao.appointment("a")!!.address)
            assertEquals(1, acoes.apagarEndereco("c", at(18)))
            assertEquals("", dao.appointment("a")!!.address)
            assertEquals("🏠 *Endereço:* (endereço apagado)\nValor", dao.outboxMessage("m")!!.body)
            assertEquals(null, dao.conversation("chat"))
            // A cópia feita depois de apagar continua restaurando.
            val other = memory()
            try {
                LocalDataTransfer(other).restoreJson(LocalDataTransfer(db).exportJson())
                assertEquals("", other.dao().appointment("a")!!.address)
            } finally {
                other.close()
            }
        } finally {
            db.close()
        }
    }

    @Test fun `copia leva a busca e entrega e copia antiga continua servindo`() = runBlocking {
        val from = memory()
        val to = memory()
        try {
            seed(from)
            assertTrue(BookingStore(from).reserve(trip("a", "c")))
            from.dao().markPickupNotice("a", 5)
            val json = LocalDataTransfer(from).exportJson()
            LocalDataTransfer(to).restoreJson(json)
            assertEquals(from.dao().appointment("a"), to.dao().appointment("a"))
            assertEquals(settings, RoundSettings.decode(to.dao().conversationPreferences()!!.transport))

            val old = JSONObject(json).put("databaseVersion", 18)
            val tables = old.getJSONObject("tables")
            tables.getJSONArray("appointments").getJSONObject(0).apply {
                listOf("pickupAtEpochMs", "deliveryAtEpochMs", "roundMinutes", "transportFeeCents", "address", "pickupNoticeAtEpochMs", "deliveryNoticeAtEpochMs").forEach(::remove)
            }
            tables.getJSONArray("conversation_preferences").getJSONObject(0).remove("transport")
            LocalDataTransfer(to).restoreJson(old.toString())
            assertEquals(0L, to.dao().appointment("a")!!.pickupAtEpochMs)
            assertFalse(RoundSettings.decode(to.dao().conversationPreferences()!!.transport).enabled)

            val broken = JSONObject(json)
            broken.getJSONObject("tables").getJSONArray("conversation_preferences").getJSONObject(0).put("transport", "{")
            assertThrows(Exception::class.java) { runBlocking { LocalDataTransfer(to).restoreJson(broken.toString()) } }
            Unit
        } finally {
            from.close()
            to.close()
        }
    }

    @Test fun `servico criado de novo com o mesmo nome volta a valer para os carros marcados`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            val patio = PatioStore(db)
            val prices = listOf(SizePrice(CarSize.HATCH, 7000, 60), SizePrice(CarSize.SUV, 9000, 60))
            patio.saveWash(null, "Lavagem completa", prices)
            val before = db.dao().activeServices().filter { it.name == "Lavagem completa" }.associate { it.carSize to it.id }
            val store = BookingStore(db) { at(7) }
            assertTrue(store.reserve(AppointmentEntity("a", "c", "vaga-1", before.getValue("HATCH"), at(9), at(10), "CONFIRMED", 7000)))
            patio.removeWash("Lavagem completa")
            assertFalse(store.reschedule("a", at(11), at(12)))

            // Outro nome não pega o cadastro antigo; o mesmo nome, ainda que com outra caixa ou acento, pega.
            patio.saveWash(null, "Lavagem simples", prices)
            assertTrue(db.dao().activeServices().filter { it.name == "Lavagem simples" }.none { it.id in before.values })
            patio.saveWash(null, "lavagem Completa", listOf(SizePrice(CarSize.HATCH, 7500, 50)))

            val now = db.dao().activeServices().single { it.name == "lavagem Completa" }
            assertEquals(before.getValue("HATCH"), now.id)
            assertEquals(7500L to 50, now.priceCents to now.durationMinutes)
            assertTrue(store.reschedule("a", at(13), at(14)))
            assertEquals(7000L, db.dao().appointment("a")?.priceCents)
            assertFalse(db.dao().service(before.getValue("SUV"))!!.active)
        } finally {
            db.close()
        }
    }

    @Test fun `com dois cadastros retirados iguais volta o que tem carro marcado`() = runBlocking {
        val db = memory()
        try {
            seed(db)
            listOf("x1", "x2", "x3").forEach { db.dao().saveService(ServiceEntity(it, "Cera", 60, 9000, active = false, carSize = "HATCH")) }
            db.dao().insertAppointment(AppointmentEntity("a", "c", "vaga-1", "x2", at(9), at(10), "CONFIRMED", 9000))
            PatioStore(db).saveWash(null, "Cera", listOf(SizePrice(CarSize.HATCH, 9000, 60)))
            assertEquals("x2", db.dao().activeServices().single { it.name == "Cera" }.id)
        } finally {
            db.close()
        }
    }
}

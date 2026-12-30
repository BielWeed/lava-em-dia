package com.barberflow.app.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.barberflow.app.LocalDataTransfer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LavaJatoMigration17To18Test {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** O banco 17 nasce do próprio esquema gravado pelo Room, e o 18 é conferido por ele ao abrir. */
    @Test fun `banco 17 abre no 18 sem perder nada`() = runBlocking {
        val name = "lava-17.db"
        context.deleteDatabase(name)
        val schema = JSONObject(File("schemas/com.barberflow.app.data.AppDatabase/17.json").readText()).getJSONObject("database")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(17) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val entity = entities.getJSONObject(i)
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                        val indices = entity.optJSONArray("indices") ?: continue
                        for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                    db.execSQL("INSERT INTO services(id,name,durationMinutes,priceCents,active) VALUES('s','Lavagem',40,4000,1)")
                    db.execSQL("INSERT INTO appointments(id,clientId,professionalId,serviceId,startsAtEpochMs,endsAtEpochMs,status,priceCents) VALUES('a','c','p','s',1000,2000,'CONFIRMED',4000)")
                    db.execSQL("INSERT INTO conversation_preferences(singleton,timeoutMinutes,greeting,invalidInput,metricsConsent,pixKey) VALUES(1,45,'Oi','Hein',0,'chave')")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        helper.writableDatabase
        helper.close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19).build()
        try {
            assertEquals(19, db.openHelper.readableDatabase.version)
            assertEquals(ServiceEntity("s", "Lavagem", 40, 4000), db.dao().service("s"))
            assertEquals(AppointmentEntity("a", "c", "p", "s", 1000, 2000, "CONFIRMED", 4000), db.dao().appointment("a"))
            val preferences = db.dao().conversationPreferences()!!
            assertEquals(45, preferences.timeoutMinutes)
            assertEquals("chave", preferences.pixKey)
            assertEquals(false, preferences.walkInOnly)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun memory() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    @Test fun `copia de seguranca leva carro tamanho vagas e ordem de chegada`() = runBlocking {
        val from = memory()
        val to = memory()
        try {
            val dao = from.dao()
            dao.saveSettings(BotSettingsEntity(paused = false))
            dao.saveClient(ClientEntity("c", "Ana", ""))
            PatioStore(from).setBayCount(2, 0)
            dao.saveService(ServiceEntity("s", "Lavagem", 40, 4000, carSize = "SUV"))
            dao.saveWorkingHours(WorkingHoursEntity("h", "vaga-1", 1, 480, 1080))
            dao.insertAppointment(AppointmentEntity("a", "c", "vaga-2", "s", 1000, 2000, "CONFIRMED", 4000, car = "Compass"))
            PreferenceStoreForTest.walkIn(from, true)
            val json = LocalDataTransfer(from).exportJson()
            LocalDataTransfer(to).restoreJson(json)
            assertEquals("SUV", to.dao().service("s")!!.carSize)
            assertEquals("Compass", to.dao().appointment("a")!!.car)
            assertEquals(listOf("vaga-1", "vaga-2"), to.dao().activeProfessionals().map { it.id })
            assertTrue(to.dao().conversationPreferences()!!.walkInOnly)

            // Cópia sem os campos novos continua servindo; tamanho que o app não conhece é recusado.
            LocalDataTransfer(to).restoreJson(json.replace("\"carSize\":\"SUV\",", "").replace(",\"carSize\":\"SUV\"", "").replace(",\"car\":\"Compass\"", ""))
            assertEquals("", to.dao().service("s")!!.carSize)
            assertEquals("", to.dao().appointment("a")!!.car)
            assertThrows(Exception::class.java) { runBlocking { LocalDataTransfer(to).restoreJson(json.replace("\"carSize\":\"SUV\"", "\"carSize\":\"ONIBUS\"")) } }
            Unit
        } finally {
            from.close()
            to.close()
        }
    }
}

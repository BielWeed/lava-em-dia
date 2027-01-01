package com.barberflow.app.data

import androidx.room.withTransaction
import com.barberflow.app.barbearia.normalizeCatalogName
import com.barberflow.app.conversation.BAY_ID_PREFIX
import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.bayId
import com.barberflow.app.conversation.bayName
import com.barberflow.app.conversation.isBay

const val MAX_BAYS = 10

/** Preço e tempo de um serviço para um tamanho de carro. */
data class SizePrice(val size: CarSize, val priceCents: Long, val minutes: Int)

/** Diminuir as vagas deixaria um carro já marcado sem lugar. Nada foi mudado. */
class CarsAlreadyBookedException(val startsAtEpochMs: Long) : Exception()

/**
 * O pátio: quantos carros ao mesmo tempo e os serviços por tamanho. As vagas são iguais: mesmos dias, horários e folgas,
 * sempre copiados da primeira ([mirrorBays]).
 */
class PatioStore(private val db: AppDatabase) {
    /** Cria a primeira vaga se ainda não houver nenhuma. */
    suspend fun ensureFirstBay(): String = db.withTransaction {
        val first = bayId(1)
        if (db.dao().professional(first)?.active != true) db.dao().saveProfessional(ProfessionalEntity(first, bayName(1)))
        first
    }

    /** Abre ou fecha vagas. Os carros das vagas que fecham passam para as que ficam; se um não couber, nada muda ([CarsAlreadyBookedException]). */
    suspend fun setBayCount(count: Int, nowEpochMs: Long): Unit = db.withTransaction {
        require(count in 1..MAX_BAYS)
        val dao = db.dao()
        val first = ensureFirstBay()
        for (number in 1..count) dao.saveProfessional(ProfessionalEntity(bayId(number), bayName(number)))
        val kept = (1..count).map(::bayId)
        val leaving = dao.allProfessionals().filter { it.active && isBay(it.id) && it.id !in kept }
        for (bay in leaving) {
            for (booking in dao.confirmedAppointmentsEndingAfter(bay.id, nowEpochMs)) {
                val free = kept.firstOrNull { dao.overlapCount(it, booking.startsAtEpochMs, booking.endsAtEpochMs) == 0 }
                // Carro numa vaga fechada deixaria de ocupar lugar, e o robô venderia o horário dele de novo.
                    ?: throw CarsAlreadyBookedException(booking.startsAtEpochMs)
                dao.updateAppointment(booking.copy(professionalId = free))
            }
            dao.saveProfessional(bay.copy(active = false))
        }
        mirrorBays(dao, first)
    }

    /**
     * Grava um serviço: uma linha por tamanho. [previousName] é o nome antes da edição. Tamanho que saiu da tabela fica inativo
     * (as marcações antigas continuam apontando para ele) e volta com o mesmo id se o preço for preenchido de novo. Serviço retirado
     * e criado outra vez com o mesmo nome também volta com os mesmos ids: os carros já marcados podem mudar de horário de novo.
     */
    suspend fun saveWash(previousName: String?, name: String, prices: List<SizePrice>, nowEpochMs: Long = System.currentTimeMillis()) = db.withTransaction {
        require(name.isNotBlank() && prices.isNotEmpty() && prices.map { it.size }.distinct().size == prices.size)
        val dao = db.dao()
        val existing = dao.allServices()
        // Se foi retirado mais de uma vez, vale o cadastro que ainda tem carro marcado.
        val booked = if (previousName == null) dao.futureConfirmedAppointmentsWithPrefix(BAY_ID_PREFIX, nowEpochMs).groupingBy { it.serviceId }.eachCount() else emptyMap()
        val rows = if (previousName == null) existing.filter { !it.active && normalizeCatalogName(it.name) == normalizeCatalogName(name) }.sortedByDescending { booked[it.id] ?: 0 }
        else existing.filter { it.name == previousName }.sortedByDescending { it.active }
        if (previousName != null && rows.isEmpty()) error("Serviço não encontrado.")
        val used = mutableSetOf<String>()
        for (price in prices) {
            val old = rows.firstOrNull { it.carSize == price.size.code }
            val id = old?.id ?: java.util.UUID.randomUUID().toString()
            used += id
            dao.saveService(ServiceEntity(id, name, price.minutes, price.priceCents, active = true, carSize = price.size.code))
        }
        rows.filter { it.id !in used }.forEach { dao.saveService(it.copy(name = name, active = false)) }
    }

    /** Tira o serviço do robô. As marcações já feitas ficam. */
    suspend fun removeWash(name: String) = db.withTransaction {
        db.dao().allServices().filter { it.name == name && it.active }.forEach { db.dao().saveService(it.copy(active = false)) }
    }
}

/** Copia dias, horários e folgas da vaga [source] para todas as outras. Chamar na mesma transação da mudança. */
internal suspend fun mirrorBays(dao: BarberDao, source: String) {
    if (!isBay(source)) return
    val others = dao.allProfessionals().map { it.id }.filter { isBay(it) && it != source }
    val hours = dao.allWorkingHours().filter { it.professionalId == source }
    val blocks = dao.allTimeBlocks().filter { it.professionalId == source }
    for (bay in others) {
        dao.deleteWorkingHoursOf(bay)
        dao.deleteTimeBlocksOf(bay)
        hours.forEach { dao.saveWorkingHours(it.copy(id = "$bay:${it.id.removePrefix("$source:")}", professionalId = bay)) }
        blocks.forEach { dao.saveTimeBlock(it.copy(id = "$bay:${it.id.removePrefix("$source:")}", professionalId = bay)) }
    }
}

/** Marcações futuras que uma mudança de horário ou folga em [professional] atinge: numa vaga, as de todas as vagas. */
internal suspend fun futureAppointmentsSharing(dao: BarberDao, professional: String, nowEpochMs: Long): List<AppointmentEntity> =
    if (!isBay(professional)) dao.futureConfirmedAppointmentsForProfessional(professional, nowEpochMs)
    else dao.futureConfirmedAppointmentsWithPrefix(BAY_ID_PREFIX, nowEpochMs).map { it.copy(professionalId = professional) }

/** Carros com busca ou entrega que ainda vai acontecer dentro de [start]..[end], mesmo que a lavagem já tenha começado. */
internal suspend fun roundsTouching(dao: BarberDao, professional: String, start: Long, end: Long, nowEpochMs: Long): List<AppointmentEntity> {
    if (!isBay(professional)) return emptyList()
    return dao.confirmedTouching(start, end).filter { booking ->
        isBay(booking.professionalId) && listOf(booking.pickupAtEpochMs, booking.deliveryAtEpochMs).any { at ->
            val until = at + booking.roundMinutes * 60_000L
            at > 0 && at < end && until > start && until > nowEpochMs
        }
    }
}

internal suspend fun removeTimeBlock(db: AppDatabase, block: TimeBlockEntity) = db.withTransaction {
    db.dao().deleteTimeBlock(block.id)
    mirrorBays(db.dao(), block.professionalId)
}

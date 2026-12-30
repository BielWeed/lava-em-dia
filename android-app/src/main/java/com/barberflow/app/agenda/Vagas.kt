package com.barberflow.app.agenda

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.barberflow.app.conversation.CarReading
import com.barberflow.app.conversation.CarSize
import com.barberflow.app.conversation.isBay
import com.barberflow.app.conversation.readCar
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.ProfessionalEntity
import com.barberflow.app.data.ServiceEntity
import com.barberflow.app.data.TimeBlockEntity
import com.barberflow.app.data.WorkingHoursEntity
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** As vagas são iguais: ninguém escolhe uma. Verdadeiro quando tudo o que atende é vaga. */
internal fun onlyBays(active: List<ProfessionalEntity>): Boolean = active.isNotEmpty() && active.all { isBay(it.id) }

/** Onde um carro marcado em [current] pode ficar: todas as vagas ativas, começando pela que ele já ocupa. */
internal fun baysFor(professionals: List<ProfessionalEntity>, current: String): List<String> =
    if (!isBay(current)) {
        listOf(current)
    } else {
        professionals.filter { it.active && isBay(it.id) }.map { it.id }.sortedBy { if (it == current) 0 else 1 }.ifEmpty { listOf(current) }
    }

/** A primeira vaga em que [time] cabe: pela grade e, se o encaixe estiver ligado, fora dela. */
internal fun firstFreeBay(
    bays: List<ProfessionalEntity>,
    date: LocalDate,
    time: LocalTime?,
    service: ServiceEntity?,
    encaixe: Boolean,
    nowEpochMs: Long,
    zone: ZoneId,
    workingHours: List<WorkingHoursEntity>,
    blocks: List<TimeBlockEntity>,
    appointments: List<AppointmentEntity>,
): ProfessionalEntity? {
    if (time == null || service == null) return null
    return bays.firstOrNull { time in bookingFreeSlots(date, service, it, nowEpochMs, zone, workingHours, blocks, appointments) }
        ?: bays.takeIf { encaixe }?.firstOrNull {
            encaixeValido(date, time, service.durationMinutes * 60_000L, nowEpochMs, zone, workingHours, blocks, appointments, it.id) == EncaixeResultado.Ok
        }
}

/** Junta as faixas livres das vagas: das 8h às 12h numa e das 9h às 12h na outra aparece uma vez só, das 8h às 12h. */
internal fun mergeFreeSlots(slots: List<AgendaTimelineRow.FreeSlot>): List<AgendaTimelineRow.FreeSlot> {
    val merged = mutableListOf<AgendaTimelineRow.FreeSlot>()
    // Fim à meia-noite é o fim do dia, não o começo.
    fun end(slot: AgendaTimelineRow.FreeSlot) = if (slot.endTime == LocalTime.MIDNIGHT) 24 * 3600 else slot.endTime.toSecondOfDay()
    for (slot in slots.sortedWith(compareBy({ it.time }, { it.bookingTime }))) {
        val last = merged.lastOrNull()
        if (last == null || slot.time.toSecondOfDay() >= end(last)) merged += slot
        else if (end(slot) > end(last)) merged[merged.lastIndex] = last.copy(endTime = slot.endTime)
    }
    return merged
}

/** O que aparece depois do serviço: o carro. Marcação sem carro numa vaga não mostra nada, porque "Vaga 2" não ajuda o dono. */
internal fun carOrName(appointment: AppointmentEntity, professional: ProfessionalEntity?, fallback: String): String = when {
    appointment.car.isNotBlank() -> safeDisplayName(appointment.car, "")
    isBay(appointment.professionalId) -> ""
    else -> safeDisplayName(professional?.name, fallback)
}

/** "Lavagem completa · HB20 branco", sem ponto sobrando quando falta um dos dois. */
internal fun joinDetails(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString(" · ")

/** O tamanho do carro de uma marcação antiga: o do serviço; se o serviço não tem tamanho, o que o modelo indica. */
internal fun carSizeOfBooking(booking: AppointmentEntity, services: List<ServiceEntity>): CarSize? =
    CarSize.of(services.firstOrNull { it.id == booking.serviceId }?.carSize) ?: (readCar(booking.car) as? CarReading.Known)?.car?.size

private const val READY_NOTICE_GRACE_MS = 60 * 60_000L

/** Carros que já entraram e podem estar prontos: da hora marcada até uma hora depois do fim previsto. */
internal fun carsInWash(appointments: List<AppointmentEntity>, nowEpochMs: Long): List<AppointmentEntity> =
    appointments.filter {
        it.status == STATUS_CONFIRMED && isBay(it.professionalId) &&
            it.startsAtEpochMs <= nowEpochMs && nowEpochMs < it.endsAtEpochMs + READY_NOTICE_GRACE_MS
    }.sortedWith(compareBy({ it.startsAtEpochMs }, { it.id }))

internal fun carReadyMessage(clientName: String, car: String): String {
    val greeting = clientName.trim().substringBefore(' ').takeIf { it.isNotEmpty() }?.let { "Oi, $it! " }.orEmpty()
    return "✨ ${greeting}Seu carro${car.trim().takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()} está pronto.\n🚗 Pode vir buscar!"
}

/** Telefone para o `wa.me`: só dígitos com o 55. Nulo quando não dá para ter certeza do número. */
internal fun whatsAppNumber(phone: String): String? {
    val digits = phone.filter { it in '0'..'9' }.trimStart('0')
    return when {
        digits.length in 12..13 && digits.startsWith("55") -> digits
        digits.length in 10..11 -> "55$digits"
        else -> null
    }
}

/**
 * Abre o WhatsApp Business com a mensagem pronta; quem envia é o dono. Sem telefone no cadastro (cliente que só escreveu ao robô),
 * o WhatsApp pergunta para quem mandar. Falso quando não há WhatsApp no aparelho.
 */
internal fun openCarReady(context: Context, phone: String, message: String): Boolean {
    val number = whatsAppNumber(phone)
    fun intent(app: String?) = if (number != null) {
        Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=${Uri.encode(message)}")).setPackage(app)
    } else {
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message).setPackage(app)
    }
    for (app in listOf("com.whatsapp.w4b", "com.whatsapp")) {
        try {
            context.startActivity(intent(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: ActivityNotFoundException) {
            // Tenta o próximo aplicativo.
        }
    }
    return false
}

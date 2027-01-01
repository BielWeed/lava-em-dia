package com.barberflow.app.agenda

import com.barberflow.app.conversation.isBay
import com.barberflow.app.data.AppointmentEntity
import com.barberflow.app.data.TimeBlockEntity
import com.barberflow.app.data.WorkingHoursEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * Busca e entrega do carro (30/12/2026), no modelo do ônibus: o dono cadastra a hora em que sai e quantos carros consegue, e o
 * robô só vende lugar que existe. Kotlin puro: a conversa, a gravação e as telas usam a mesma conta.
 */

private const val MINUTE_MS = 60_000L
private const val MINUTES_IN_DAY = 24 * 60

/** Uma saída: a hora (minutos desde a meia-noite) e quantos carros cabem. */
data class Round(val minute: Int, val cars: Int)

enum class RoundsProblem(val message: String) {
    NO_ROUND("Cadastre pelo menos um horário para buscar ou para entregar."),
    NO_DAY("Escolha pelo menos um dia."),
    TOO_CLOSE("Dois horários estão muito perto. Deixe entre eles o tempo de ir e voltar."),
    PAST_MIDNIGHT("O último horário termina depois da meia-noite. Escolha um mais cedo."),
}

data class RoundSettings(
    val enabled: Boolean = false,
    val pickups: List<Round> = emptyList(),
    val deliveries: List<Round> = emptyList(),
    /** Tempo para ir e voltar. */
    val tripMinutes: Int = DEFAULT_TRIP_MINUTES,
    /** Quem sai para buscar é quem lava: rodada com carro marcado e lavagem não se cruzam. */
    val stopWashing: Boolean = true,
    /** Preço de cada viagem; 0 = grátis. */
    val priceCents: Long = 0,
    /** Dias da semana (1 = segunda … 7 = domingo). */
    val days: Set<Int> = (1..6).toSet(),
    /** Bairros atendidos; vazio = o robô não confere. */
    val districts: List<String> = emptyList(),
) {
    val offersPickup: Boolean get() = enabled && pickups.isNotEmpty()
    val offersDelivery: Boolean get() = enabled && deliveries.isNotEmpty()

    /** O que impede ligar, ou nulo. */
    fun problem(): RoundsProblem? = when {
        pickups.isEmpty() && deliveries.isEmpty() -> RoundsProblem.NO_ROUND
        days.isEmpty() -> RoundsProblem.NO_DAY
        listOf(pickups, deliveries).any { list ->
            list.map { it.minute }.sorted().zipWithNext().any { (a, b) -> b - a < tripMinutes }
        } -> RoundsProblem.TOO_CLOSE
        (pickups + deliveries).any { it.minute + tripMinutes > MINUTES_IN_DAY } -> RoundsProblem.PAST_MIDNIGHT
        else -> null
    }

    fun encode(): String {
        fun rounds(list: List<Round>) = JSONArray().also { array ->
            list.sortedBy { it.minute }.forEach { array.put(JSONArray().put(it.minute).put(it.cars)) }
        }
        return JSONObject()
            .put("on", enabled)
            .put("pickups", rounds(pickups))
            .put("deliveries", rounds(deliveries))
            .put("trip", tripMinutes)
            .put("stop", stopWashing)
            .put("price", priceCents)
            .put("days", JSONArray().also { array -> days.sorted().forEach { array.put(it) } })
            .put("districts", JSONArray().also { array -> districts.forEach { array.put(it) } })
            .toString()
    }

    private fun isSane(): Boolean =
        tripMinutes in TRIP_OPTIONS && priceCents in 0..MAX_PRICE_CENTS && days.all { it in 1..7 } &&
            listOf(pickups, deliveries).all { list ->
                list.size <= MAX_ROUNDS && list.all { it.minute in 0 until MINUTES_IN_DAY && it.cars in 1..MAX_CARS }
            } &&
            districts.size <= MAX_DISTRICTS && districts.all { it.isNotBlank() && it.length <= MAX_DISTRICT_LENGTH } &&
            (!enabled || problem() == null)

    companion object {
        const val DEFAULT_TRIP_MINUTES = 60
        const val MAX_CARS = 20
        const val MAX_ROUNDS = 8
        const val MAX_DISTRICTS = 30
        const val MAX_DISTRICT_LENGTH = 40
        const val MAX_ENCODED_LENGTH = 4_000
        const val MAX_PRICE_CENTS = 100_000L
        val TRIP_OPTIONS = listOf(30, 60, 90, 120)

        /** Vazio ou ilegível = desligado: na dúvida o robô não promete buscar ninguém. */
        fun decode(encoded: String?): RoundSettings = read(encoded) ?: RoundSettings()

        /** Nulo quando [encoded] tem conteúdo e não é uma configuração válida (cópia de segurança estragada). */
        fun read(encoded: String?): RoundSettings? {
            if (encoded.isNullOrBlank()) return RoundSettings()
            if (encoded.length > MAX_ENCODED_LENGTH) return null
            return try {
                val json = JSONObject(encoded)
                fun rounds(name: String): List<Round> = json.getJSONArray(name).let { array ->
                    (0 until array.length()).map { i -> array.getJSONArray(i).let { Round(it.getInt(0), it.getInt(1)) } }
                }
                val days = json.getJSONArray("days")
                val districts = json.getJSONArray("districts")
                RoundSettings(
                    enabled = json.getBoolean("on"),
                    pickups = rounds("pickups"),
                    deliveries = rounds("deliveries"),
                    tripMinutes = json.getInt("trip"),
                    stopWashing = json.getBoolean("stop"),
                    priceCents = json.getLong("price"),
                    days = (0 until days.length()).map { days.getInt(it) }.toSet(),
                    districts = (0 until districts.length()).map { districts.getString(it) },
                ).takeIf { it.isSane() }
            } catch (_: JSONException) {
                null
            }
        }
    }
}

/** "Centro, Jardim América" como o dono digita: separado por vírgula ou linha, sem repetir. */
fun parseDistricts(text: String): List<String> =
    text.split(',', ';', '\n')
        .map { com.barberflow.app.messaging.cutAtGrapheme(it.replace(Regex("[*_~`\\s]+"), " ").trim(), RoundSettings.MAX_DISTRICT_LENGTH).trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(RoundSettings.MAX_DISTRICTS)

fun formatMinute(minute: Int): String = "%02d:%02d".format(Locale.ROOT, minute / 60 % 24, minute % 60)

/** "08:00 às 09:00". */
fun roundWindow(minute: Int, tripMinutes: Int): String = "${formatMinute(minute)} às ${formatMinute(minute + tripMinutes)}"

/** "entre 08:00 e 09:00": o carro de um cliente é um dos que cabem na rodada, então a hora exata seria mentira. */
fun roundInterval(minute: Int, tripMinutes: Int): String = "entre ${formatMinute(minute)} e ${formatMinute(minute + tripMinutes)}"

enum class Transport(val pickup: Boolean, val delivery: Boolean) {
    OWN(false, false),
    BOTH(true, true),
    PICKUP(true, false),
    DELIVERY(false, true);

    val trips: Int get() = (if (pickup) 1 else 0) + (if (delivery) 1 else 0)

    companion object {
        fun of(pickup: Boolean, delivery: Boolean): Transport = entries.first { it.pickup == pickup && it.delivery == delivery }
    }
}

val AppointmentEntity.transport: Transport get() = Transport.of(pickupAtEpochMs > 0, deliveryAtEpochMs > 0)
val AppointmentEntity.pickupEndsAtEpochMs: Long get() = pickupAtEpochMs + roundMinutes * MINUTE_MS
val AppointmentEntity.deliveryEndsAtEpochMs: Long get() = deliveryAtEpochMs + roundMinutes * MINUTE_MS

/** Os intervalos em que alguém está na rua por causa desta marcação. */
fun AppointmentEntity.roundIntervals(): List<Pair<Long, Long>> = buildList {
    if (pickupAtEpochMs > 0) add(pickupAtEpochMs to pickupEndsAtEpochMs)
    if (deliveryAtEpochMs > 0) add(deliveryAtEpochMs to deliveryEndsAtEpochMs)
}

/** A busca fecha uma hora antes: menos que isso o dono pode já ter saído. */
const val PICKUP_CLOSES_MS = 60 * MINUTE_MS

/** Falta menos de uma hora para a busca (ou ela já passou): mudar ou cancelar é conversa com o dono. */
fun pickupIsClose(booking: AppointmentEntity, nowEpochMs: Long): Boolean =
    booking.pickupAtEpochMs > 0 && nowEpochMs > booking.pickupAtEpochMs - PICKUP_CLOSES_MS

/** O instante de [minute] no dia, ou nulo quando a hora não existe ou se repete (horário de verão). */
fun epochAt(date: LocalDate, minute: Int, zone: ZoneId): Long? {
    val local = date.atStartOfDay().plusMinutes(minute.toLong())
    val offset = zone.rules.getValidOffsets(local).singleOrNull() ?: return null
    return local.toInstant(offset).toEpochMilli()
}

fun minuteOf(epochMs: Long, zone: ZoneId): Int = Instant.ofEpochMilli(epochMs).atZone(zone).let { it.hour * 60 + it.minute }

/**
 * Com "Paro de lavar quando saio", cada rodada com carro marcado fecha todas as vagas, como uma folga. Somar às folgas de verdade
 * em toda conta de horário livre.
 */
fun roundBlocks(
    settings: RoundSettings,
    appointments: List<AppointmentEntity>,
    professionalIds: Collection<String>,
    exceptId: String? = null,
): List<TimeBlockEntity> {
    // Desligar a busca não desmarca o que já foi combinado: quem dirige ainda sai.
    if (!settings.stopWashing) return emptyList()
    val bays = professionalIds.filter(::isBay)
    return appointments
        .filter { it.status == STATUS_CONFIRMED && it.id != exceptId }
        .flatMap { it.roundIntervals() }
        .filter { (from, until) -> until > from }
        .distinct()
        .flatMap { (from, until) -> bays.map { TimeBlockEntity("round:$it:$from:$until", it, from, until, "Busca e entrega") } }
}

/** As viagens em que o dono viu o aviso na tela e marcou assim mesmo; as outras continuam conferidas na gravação. */
data class SeenWarnings(val pickup: Boolean = false, val delivery: Boolean = false) {
    companion object {
        val NONE = SeenWarnings()
        val ALL = SeenWarnings(pickup = true, delivery = true)
    }
}

/** Tudo decidido para um carro: a vaga, a lavagem e as rodadas. */
data class RoundPlan(
    val bayId: String,
    val startsAtEpochMs: Long,
    val endsAtEpochMs: Long,
    val pickupMinute: Int?,
    val deliveryMinute: Int?,
)

/**
 * Responde o que cabe. [appointments] são os confirmados em volta das datas consultadas, já sem a marcação que está sendo mudada;
 * [workingHours] e [blocks] são os das [bays].
 */
class RoundPlanner(
    private val settings: RoundSettings,
    private val zone: ZoneId,
    private val nowEpochMs: Long,
    private val bays: List<String>,
    private val workingHours: List<WorkingHoursEntity>,
    private val blocks: List<TimeBlockEntity>,
    appointments: List<AppointmentEntity>,
) {
    private val booked = appointments.filter { it.status == STATUS_CONFIRMED }
    private val closed = blocks + roundBlocks(settings, booked, bays)
    private val tripMs = settings.tripMinutes * MINUTE_MS

    /** As buscas do dia em que o carro cabe inteiro: busca, lavagem e, se [delivery], entrega. */
    fun pickups(date: LocalDate, durationMs: Long, delivery: Boolean): List<Int> =
        settings.pickups.map { it.minute }.sorted().filter { minute ->
            val wash = washAfterPickup(date, minute, durationMs)
            wash != null && (!delivery || deliveries(date, wash.endsAtEpochMs).isNotEmpty())
        }

    /** As entregas do dia que saem depois de o carro ficar pronto e ainda têm lugar. */
    fun deliveries(date: LocalDate, readyAtEpochMs: Long): List<Int> =
        settings.deliveries.map { it.minute }.sorted().filter { minute ->
            val at = epochAt(date, minute, zone)
            at != null && at >= readyAtEpochMs && at > nowEpochMs && hasRoom(date, minute, pickup = false)
        }

    /** A lavagem mais cedo depois da busca, na primeira vaga livre. O carro pode esperar no pátio. */
    fun washAfterPickup(date: LocalDate, pickupMinute: Int, durationMs: Long): RoundPlan? {
        val pickupAt = epochAt(date, pickupMinute, zone) ?: return null
        if (durationMs <= 0L || pickupAt - nowEpochMs < PICKUP_CLOSES_MS || !hasRoom(date, pickupMinute, pickup = true)) return null
        return bays.mapNotNull { bay -> earliestStart(bay, date, pickupAt + tripMs, durationMs)?.let { bay to it } }
            .minByOrNull { it.second }
            ?.let { (bay, start) -> RoundPlan(bay, start, start + durationMs, pickupMinute, null) }
    }

    /** O pedido inteiro, conferido de novo na hora de gravar. [washStartEpochMs] só para quem traz o carro. */
    fun plan(
        date: LocalDate,
        durationMs: Long,
        transport: Transport,
        pickupMinute: Int?,
        deliveryMinute: Int?,
        washStartEpochMs: Long?,
    ): RoundPlan? {
        val wash = if (transport.pickup) {
            pickupMinute?.let { washAfterPickup(date, it, durationMs) }
        } else {
            washStartEpochMs?.let { start ->
                bays.firstOrNull { fits(it, date, start, durationMs) }?.let { RoundPlan(it, start, start + durationMs, null, null) }
            }
        } ?: return null
        return when {
            !transport.delivery -> wash
            deliveryMinute != null && deliveryMinute in deliveries(date, wash.endsAtEpochMs) -> wash.copy(deliveryMinute = deliveryMinute)
            else -> null
        }
    }

    /** Algum horário de entrega do dia, cheio ou não, sai depois de [readyAtEpochMs]? */
    fun anyDeliveryAfter(date: LocalDate, readyAtEpochMs: Long): Boolean =
        settings.deliveries.any { round -> epochAt(date, round.minute, zone)?.let { it >= readyAtEpochMs } == true }

    /** Quantos carros ainda cabem na rodada; 0 quando ela não existe. */
    fun roomLeft(date: LocalDate, minute: Int, pickup: Boolean): Int {
        val cars = (if (pickup) settings.pickups else settings.deliveries).firstOrNull { it.minute == minute }?.cars ?: return 0
        val at = epochAt(date, minute, zone) ?: return 0
        return cars - booked.count { (if (pickup) it.pickupAtEpochMs else it.deliveryAtEpochMs) == at }
    }

    /** Há lugar nesta rodada, e quem dirige está livre nela. */
    fun hasRoom(date: LocalDate, minute: Int, pickup: Boolean): Boolean {
        if (!settings.enabled || date.dayOfWeek.value !in settings.days || roomLeft(date, minute, pickup) <= 0) return false
        val from = epochAt(date, minute, zone) ?: return false
        val until = from + tripMs
        // Horário trocado depois de marcar: a rodada antiga ainda ocupa quem dirige.
        val busyDriving = booked.any { other ->
            val at = if (pickup) other.pickupAtEpochMs else other.deliveryAtEpochMs
            val end = if (pickup) other.pickupEndsAtEpochMs else other.deliveryEndsAtEpochMs
            at > 0 && at != from && at < until && end > from
        }
        // Quem trabalha sozinho não faz uma busca no meio de uma entrega. Na mesma hora é uma saída só: leva um carro e traz outro.
        val busyOnTheOther = settings.stopWashing && booked.any { other ->
            val at = if (pickup) other.deliveryAtEpochMs else other.pickupAtEpochMs
            val end = if (pickup) other.deliveryEndsAtEpochMs else other.pickupEndsAtEpochMs
            at > 0 && at != from && at < until && end > from
        }
        // Folga do lava-jato inteiro: ninguém para dirigir.
        val dayOff = bays.isNotEmpty() && bays.all { bay ->
            blocks.any { it.professionalId == bay && it.startsAtEpochMs < until && it.endsAtEpochMs > from }
        }
        val busyWashing = settings.stopWashing &&
            booked.any { isBay(it.professionalId) && it.startsAtEpochMs < until && it.endsAtEpochMs > from }
        return !busyDriving && !busyOnTheOther && !dayOff && !busyWashing
    }

    private fun fits(bay: String, date: LocalDate, start: Long, durationMs: Long): Boolean =
        start > nowEpochMs &&
            mergedWorkingHourEpochRanges(workingHours, bay, date, zone).any { (from, until) -> start >= from && start + durationMs <= until } &&
            busyOf(bay).none { (from, until) -> from < start + durationMs && until > start }

    private fun busyOf(bay: String): List<Pair<Long, Long>> =
        closed.filter { it.professionalId == bay }.map { it.startsAtEpochMs to it.endsAtEpochMs } +
            booked.filter { it.professionalId == bay }.map { it.startsAtEpochMs to it.endsAtEpochMs }

    /** O começo mais cedo é sempre a chegada do carro, a abertura de um turno ou o fim de algo que ocupava a vaga. */
    private fun earliestStart(bay: String, date: LocalDate, notBefore: Long, durationMs: Long): Long? {
        val openings = mergedWorkingHourEpochRanges(workingHours, bay, date, zone).map { it.first }
        val candidates = listOf(notBefore) + openings + busyOf(bay).map { it.second }
        return candidates.filter { it >= notBefore }.sorted().firstOrNull { fits(bay, date, it, durationMs) }
    }
}

package com.barberflow.app.conversation

import com.barberflow.app.agenda.Round
import com.barberflow.app.agenda.RoundSettings
import com.barberflow.app.agenda.Transport
import com.barberflow.app.agenda.roundInterval
import com.barberflow.app.messaging.truncateWithEllipsis
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale
import org.json.JSONException
import org.json.JSONObject

/* O que se fala sobre busca e entrega: entender o cliente e montar os textos. Kotlin puro; quem decide a etapa é o coordenador. */

/** O que já foi escolhido nesta conversa. [feeCents] e [tripMinutes] são os que o cliente viu. */
data class RoundChoice(
    val kind: Transport,
    val pickupMinute: Int? = null,
    val deliveryMinute: Int? = null,
    val address: String = "",
    /** O endereço já passou pelas perguntas (número e bairro). */
    val addressReady: Boolean = false,
    val feeCents: Long = 0,
    val tripMinutes: Int = RoundSettings.DEFAULT_TRIP_MINUTES,
) {
    fun encode(): String = JSONObject()
        .put("kind", kind.name)
        .apply {
            pickupMinute?.let { put("pickup", it) }
            deliveryMinute?.let { put("delivery", it) }
        }
        .put("address", address)
        .put("ready", addressReady)
        .put("fee", feeCents)
        .put("trip", tripMinutes)
        .toString()

    /** Tira viagens do pedido; o preço acompanha o número de viagens. */
    fun reducedTo(next: Transport): RoundChoice = copy(
        kind = next,
        pickupMinute = null,
        deliveryMinute = null,
        feeCents = if (kind.trips == 0) 0 else feeCents * next.trips / kind.trips,
        address = if (next == Transport.OWN) "" else address,
    )

    companion object {
        fun decode(encoded: String): RoundChoice? {
            if (encoded.isBlank()) return null
            return try {
                val json = JSONObject(encoded)
                RoundChoice(
                    kind = Transport.entries.first { it.name == json.getString("kind") },
                    pickupMinute = if (json.has("pickup")) json.getInt("pickup") else null,
                    deliveryMinute = if (json.has("delivery")) json.getInt("delivery") else null,
                    address = json.getString("address"),
                    addressReady = json.getBoolean("ready"),
                    feeCents = json.getLong("fee"),
                    tripMinutes = json.getInt("trip"),
                )
            } catch (_: JSONException) {
                null
            } catch (_: NoSuchElementException) {
                null
            }
        }
    }
}

private val TALK_ACCENTS = Regex("\\p{Mn}+")
private val TALK_SEPARATORS = Regex("[^a-z0-9]+")

private fun spoken(text: String): List<String> =
    TALK_ACCENTS.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)
        .split(TALK_SEPARATORS).filter { it.isNotEmpty() }

/** Palavras que não dizem quem faz a viagem. */
private val FILLER = setOf(
    "por", "favor", "pf", "pfv", "entao", "prefiro", "quero", "queria", "gostaria", "que", "o", "meu", "carro", "a", "de", "do", "ai", "la", "mesmo", "ok",
    "aqui", "em", "casa", "obrigado", "obrigada", "obg", "claro", "na", "verdade", "melhor", "alias",
)
private val SAME_WORD = mapOf(
    "vcs" to "voces", "vc" to "voces", "voce" to "voces", "ces" to "voces", "busquem" to "buscam", "entreguem" to "entregam", "tras" to "traz",
    "pegam" to "buscam", "peguem" to "buscam", "trazem" to "entregam", "tragam" to "entregam",
)
private val SAYS_BOTH = setOf(
    "leva e traz", "leva traz", "busca e entrega", "busca entrega", "busca e leva", "buscam e entregam", "voces buscam e entregam", "buscar e entregar",
    "podem buscar e entregar", "voces podem buscar e entregar", "voces buscam entregam",
)
private val SAYS_PICKUP = setOf(
    "voces buscam", "buscam", "podem buscar", "voces podem buscar", "venham buscar", "vem buscar", "podem vir buscar", "voces buscam eu retiro",
    "voces buscam e eu retiro", "so voces buscam", "voces so buscam", "so busca",
)
private val SAYS_DELIVERY = setOf(
    "voces entregam", "entregam", "podem entregar", "voces podem entregar", "eu levo voces entregam", "eu levo e voces entregam", "voces so entregam", "so entrega",
)
private val SAYS_OWN = setOf(
    "eu levo", "levo", "levo eu", "eu levo e retiro", "eu levo e eu retiro", "eu levo e busco", "eu levo e eu busco", "eu levo eu retiro", "nao precisa",
    "nao precisa buscar", "nao precisa nao", "vou levar", "eu vou levar", "eu deixo", "eu trago",
)

/**
 * Quem busca e quem leva, quando a frase inteira é clara. "Buscar", "vou buscar", "levar" e "pode pegar" não dizem quem faz: nulo, e
 * o robô repete a pergunta. Só com uma das duas viagens oferecida a pergunta é de sim ou não, e "sim" e "não" valem.
 */
internal fun readTransport(text: String, settings: RoundSettings): Transport? {
    if ('?' in text) return null
    val pickup = settings.offersPickup
    val delivery = settings.offersDelivery
    val only = when {
        pickup && !delivery -> Transport.PICKUP
        delivery && !pickup -> Transport.DELIVERY
        else -> null
    }
    val all = spoken(text)
    val refused = all.firstOrNull() == "nao" && all.getOrNull(1) != "precisa"
    val answer = if (refused || all.firstOrNull() == "sim") all.drop(1) else all
    val said = answer.filter { it !in FILLER }.joinToString(" ") { SAME_WORD[it] ?: it }
    if (said.isEmpty() && answer.size < all.size) return if (only == null) null else if (refused) Transport.OWN else only
    val wanted = when (said) {
        in SAYS_BOTH -> Transport.BOTH
        in SAYS_PICKUP -> Transport.PICKUP
        in SAYS_DELIVERY -> Transport.DELIVERY
        in SAYS_OWN -> Transport.OWN
        "eu retiro", "eu busco" -> if (only == Transport.DELIVERY) Transport.OWN else null
        else -> null
    } ?: return null
    // "Não busquem": o "não" só combina com "eu levo". Na dúvida, pergunta de novo em vez de cobrar uma viagem.
    if (refused && wanted != Transport.OWN) return null
    return when {
        wanted == Transport.OWN -> wanted
        wanted == Transport.BOTH && only != null -> only
        wanted.pickup && !pickup || wanted.delivery && !delivery -> null
        else -> wanted
    }
}

/** "Vocês buscam?", "tem leva e traz?", "entregam em casa": pergunta sobre o serviço, no menu principal. */
internal fun asksAboutRounds(text: String): Boolean {
    val words = spoken(text).map { SAME_WORD[it] ?: it }
    if (words.isEmpty() || words.size > 12) return false
    val said = words.joinToString(" ", prefix = " ", postfix = " ")
    if (" leva e traz " in said || " busca e entrega " in said) return true
    val trip = words.any { it in setOf("buscam", "entregam", "buscar", "entregar", "busca", "entrega") }
    val asked = "voces" in words || "tem" in words || "fazem" in words || "buscam" in words || "entregam" in words
    return trip && asked && "eu" !in words
}

// Endereço

internal const val MAX_ADDRESS_LENGTH = 160
private val ADDRESS_MARKS = Regex("[*_~`]+")
private val ADDRESS_BREAKS = Regex("\\s*[\\r\\n]+\\s*")
private val ADDRESS_SPACES = Regex("\\s+")
private val MAP_LINK = Regex("maps\\.app\\.goo\\.gl|goo\\.gl/maps|google\\.[a-z.]+/maps|maps\\.google\\.|waze\\.com", RegexOption.IGNORE_CASE)
private const val PIN = "\uD83D\uDCCD"
private val WITHOUT_NUMBER = setOf("sem numero", "s n", "sn", "nao tem", "nao tem numero", "nao", "sem", "e sem numero", "casa sem numero")
private val STREET_WORDS = setOf("rua", "r", "av", "avenida", "travessa", "alameda", "praca", "rodovia", "estrada", "beco", "viela", "largo", "servidao", "quadra", "condominio")

/** Localização ou link de mapa: o robô não abre, pede por escrito. */
internal fun isMapLocation(text: String): Boolean = text.trim().startsWith(PIN) || MAP_LINK.containsMatchIn(text)

/** Mensagem com quebras vira um endereço só, sem marcas de negrito, no tamanho que cabe no resumo. */
internal fun cleanAddress(text: String): String {
    val oneLine = ADDRESS_BREAKS.replace(ADDRESS_MARKS.replace(normalizeUnicodeSpaces(text), "").trim(), ", ")
    return truncateWithEllipsis(ADDRESS_SPACES.replace(oneLine, " ").replace(", ,", ",").trim(' ', ',', ';'), MAX_ADDRESS_LENGTH)
}

internal fun joinAddress(address: String, more: String): String = cleanAddress(if (address.isBlank()) more else "$address, $more")

private val WEEKDAY_WORDS = mapOf(
    "segunda" to 1, "seg" to 1, "terca" to 2, "ter" to 2, "quarta" to 3, "qua" to 3, "quinta" to 4, "qui" to 4,
    "sexta" to 5, "sex" to 5, "sabado" to 6, "sab" to 6, "domingo" to 7, "dom" to 7,
)
private val DAY_FILLER = setOf("na", "no", "pode", "ser", "feira", "dia", "quero", "de", "por", "favor", "sim", "a", "para", "pra", "entao")

/** Palavras de quem mudou de assunto na pergunta do endereço. */
private val OFF_TOPIC = setOf("quanto", "quando", "aceita", "aceitam", "pix", "cancelar", "cancela", "desisto", "desisti", "atendente")

/** "10h", "às 10", "10:30": hora, não número de casa. */
private val CLOCK = Regex("\\b\\d{1,2}(:\\d{2}|\\s*(horas?|hrs?|hs?)(\\d{2})?\\b)|(?:^|\\s)[aà]s\\s+\\d{1,2}\\b", RegexOption.IGNORE_CASE)

/**
 * Com cara de pergunta, hora, desistência ou cortesia: não é endereço. Quem escreveu o nome da rua junto do número deu o endereço,
 * mesmo com "?" ou hora no meio.
 */
internal fun isNotAnAddress(text: String): Boolean {
    if (text.any(Char::isDigit)) {
        // O "R" de "R$ 15" não é "rua".
        if (spoken(text.replace("R$", " ", ignoreCase = true)).any { it in STREET_WORDS }) return false
        return '?' in text && hasStreet(text) || CLOCK.containsMatchIn(text) && CLOCK.replace(text, " ").none(Char::isDigit)
    }
    return '?' in text || isClearYes(text) || isPlainNo(text) || smallTalk(text) != null || isAppointmentCommand(text) || spoken(text).any { it in OFF_TOPIC }
}

/** O que o cliente mudou quando já se falava do endereço ou do resumo. */
internal enum class RoundChange {
    /** Ele mesmo leva e retira. */
    OWN,
    /** Outra combinação de busca e entrega: pergunta de novo, com os preços. */
    TRIPS,
    DAY,
}

private val TRIP_WORDS = setOf("busca", "buscar", "buscam", "busquem", "entrega", "entregar", "entregam", "entreguem", "levo", "levar", "deixo", "trago", "leva", "traz")
private val DAY_WORDS = WEEKDAY_WORDS.keys + setOf("hoje", "amanha")
private val DAY_CHANGE_WORDS = DAY_WORDS + DAY_FILLER + setOf("verdade", "e", "melhor", "alias", "so", "mudar", "muda", "trocar", "troca", "proxima", "proximo", "que", "vem", "prefiro", "nao")

/** "Na verdade eu levo", "só a busca mesmo", "é na sexta": mudança do pedido, só quando a frase inteira é isso. */
internal fun roundChange(text: String, kind: Transport, settings: RoundSettings): RoundChange? {
    val words = spoken(text)
    if ('?' in text || words.any { it in STREET_WORDS }) return null
    if (words.any { it in DAY_WORDS } && words.all { it in DAY_CHANGE_WORDS }) return RoundChange.DAY
    if (words.none { it in TRIP_WORDS }) return null
    val wanted = readTransport(text, settings)
    return when {
        // Quem já leva o carro e quer só a entrega não está desistindo dela ao dizer "eu levo".
        // "Não precisa buscar" de quem pediu as duas viagens não fala da entrega: pergunta de novo.
        wanted == Transport.OWN && kind == Transport.BOTH && "nao" in words && "buscar" in words -> RoundChange.TRIPS
        wanted == Transport.OWN -> if (kind.pickup) RoundChange.OWN else null
        wanted != null -> RoundChange.TRIPS.takeIf { wanted != kind }
        else -> RoundChange.TRIPS.takeIf { words.size <= 8 && "nao" in words && words.any { it in REFUSABLE } && words.any { it in REFUSING } }
    }
}

/** "Eu levo" de quem já levava: responde a uma pergunta anterior, não é o endereço. */
internal fun repeatsTransport(text: String, settings: RoundSettings): Boolean =
    spoken(text).any { it in TRIP_WORDS } && readTransport(text, settings) != null

private val REFUSABLE = setOf("busca", "buscar", "busquem", "entrega", "entregar", "entreguem")
private val REFUSING = setOf("quero", "precisa", "preciso", "mais")

/** Palavras que só completam um endereço. */
private val COMPLEMENT_WORDS = setOf(
    "apto", "ap", "apt", "apartamento", "bloco", "portao", "porteiro", "portaria", "interfone", "campainha", "fundos", "andar", "torre", "sobrado", "predio",
)
/** Também completam, mas servem para outras coisas: "no próximo sábado", "achei um mais perto de casa". */
private val NEARBY_WORDS = setOf("lado", "frente", "esquina", "perto", "proximo", "atras", "referencia", "bairro")
private val STARTS_NEARBY = Regex("(e |fica )?(ao lado d|do lado d|em frente|na frente d|perto d[aeo]s? |proximo (a|ao|d[aeo]s?) |atras d|na esquina|esquina|bairro |ponto de referencia|referencia).*")
private val TIME_WORDS = setOf("tarde", "manha", "noite", "meio", "cedo", "hora", "horas")
/** Palavras que mudam o pedido em vez de completar o endereço. */
private val CHANGE_WORDS = setOf("quero", "muda", "mudar", "horario", "cancelar", "cancela", "confirmar", "desisto", "desisti")
/** Sem as abreviações: "Dom Almir" e "Dom Pedro" são bairros. "Sex" e "dom" sozinhos já foram lidos como dia antes daqui. */
private val NOT_ADDRESS = CHANGE_WORDS + DAY_WORDS.filter { it.length > 3 } + setOf(
    "nao", "hora", "dia", "outro", "outra", "verdade", "so", "busca", "entrega", "retiro", "levo", "busco", "buscar", "buscam", "entregar", "entregam",
    "podem", "cedo",
)

/**
 * [text] completa o endereço de um pedido pronto ("Centro", "302", "ao lado da padaria, portão azul")? Com o resumo já na tela
 * ([shown]) só vale o que não pode ser outra coisa: "vou pensar" não é endereço, e "302" sozinho pode ser engano.
 */
internal fun completesAddress(text: String, shown: Boolean): Boolean {
    val words = spoken(text)
    if ('?' in text || text.length > MAX_ADDRESS_LENGTH || isClearYes(text) || smallTalk(text) != null || isNotAnAddress(text)) return false
    if (words.any { it in COMPLEMENT_WORDS }) return words.none { it in CHANGE_WORDS } && !(shown && startsLikeStreet(text))
    if (words.any { it in NEARBY_WORDS }) {
        if (words.any { it in CHANGE_WORDS }) return false
        val isPlace = STARTS_NEARBY.matches(words.joinToString(" "))
        // "Bairro Dom Almir" e "ao lado da padaria Boa Tarde" são lugares; "perto do meio dia" é hora.
        val isCertain = isPlace && words.take(2).none { it == "perto" || it == "proximo" }
        if (!isCertain && words.any { it in DAY_WORDS || it in TIME_WORDS }) return false
        return !shown || isPlace && !startsLikeStreet(text)
    }
    if (shown) return false
    if (hasLetterOrDigit(text) && text.none(Char::isLetter)) return (menuOptionNumber(text) ?: 0) >= 10
    return words.size <= 8 && text.any(Char::isLetter) && words.none { it in NOT_ADDRESS }
}

private val ADDRESS_IN_MESSAGE = Regex("(\\*Endereço:\\* |\\*É no mesmo endereço\\?\\*\\n)[^\\n]*")

/** O resumo já enviado, sem o endereço. */
internal fun withoutAddress(message: String): String = ADDRESS_IN_MESSAGE.replace(message, "$1(endereço apagado)")

/** "Sexta", "amanhã" ou "pode ser no sábado" num menu de dias: só quando a frase é só isso e o dia está na lista. */
internal fun MenuSnapshot.writtenDay(text: String, today: LocalDate): MenuChoice? {
    val word = spoken(text).filter { it !in DAY_FILLER }.singleOrNull() ?: return null
    val days = items.mapNotNull { item -> runCatching { LocalDate.parse(item.id) }.getOrNull()?.let { it to item } }
    return when (word) {
        "hoje" -> days.firstOrNull { it.first == today }
        "amanha" -> days.firstOrNull { it.first == today.plusDays(1) }
        else -> WEEKDAY_WORDS[word]?.let { wanted -> days.singleOrNull { it.first.dayOfWeek.value == wanted } }
    }?.second
}

internal fun hasLetterOrDigit(text: String): Boolean = text.codePoints().anyMatch(Character::isLetterOrDigit)

/** Um endereço tem nome de rua: pelo menos três letras. "123" sozinho não é endereço. */
internal fun hasStreet(text: String): Boolean = text.count(Char::isLetter) >= 3

internal fun saysWithoutNumber(text: String): Boolean = spoken(text).joinToString(" ") in WITHOUT_NUMBER

/** Ruas que têm número no nome. */
private val NUMBERED_STREETS = setOf("rua", "r", "av", "avenida", "travessa", "alameda", "praca", "beco", "viela")

/** O 15 de "Rua 15 de Novembro" é o nome da rua, não o número da casa. */
internal fun hasHouseNumber(address: String): Boolean {
    val words = spoken(address)
    return words.indices.any { words[it].any(Char::isDigit) && words.getOrNull(it - 1) !in NUMBERED_STREETS } ||
        " ${words.joinToString(" ")} ".let { " sem numero " in it || " s n " in it }
}

/** "Rua das Flores, 123" escrito de novo na pergunta do número troca o endereço inteiro. */
internal fun startsLikeStreet(text: String): Boolean = spoken(text).let { it.size >= 2 && it.first() in STREET_WORDS }

/** O bairro atendido citado em [address], ou nulo. Lista vazia não confere nada. */
internal fun servedDistrict(address: String, districts: List<String>): String? {
    val said = " ${spoken(address).joinToString(" ")} "
    return districts.firstOrNull { district -> spoken(district).let { it.isNotEmpty() && " ${it.joinToString(" ")} " in said } }
}

// Textos

internal const val HOUSE_SIGN = "🏠 "
internal const val KEY_SIGN = "🔑 "
internal const val PIX_SIGN = "💠 "

private fun intervals(rounds: List<Round>, trip: Int): String =
    rounds.sortedBy { it.minute }.map { roundInterval(it.minute, trip) }.let { parts ->
        if (parts.size <= 1) parts.joinToString("") else parts.dropLast(1).joinToString(", ") + " ou " + parts.last()
    }

/** "busca e entrega", "busca" ou "entrega": o que está sendo cobrado. */
internal fun tripName(kind: Transport): String = when (kind) {
    Transport.BOTH -> "busca e entrega"
    Transport.PICKUP -> "busca"
    Transport.DELIVERY -> "entrega"
    Transport.OWN -> ""
}

/** As opções na ordem do desenho. "Eu levo" é a 1: quem responde 1 sem ler não gera viagem. */
internal fun transportChoices(settings: RoundSettings): List<MenuChoice> {
    fun price(trips: Int) = formatServicePrice(settings.priceCents * trips)?.let { "— $it" }.orEmpty()
    fun choice(kind: Transport, label: String) = MenuChoice(kind.name, label, "transport", price(kind.trips))
    return when {
        settings.offersPickup && settings.offersDelivery -> listOf(
            choice(Transport.OWN, "*Eu levo e eu retiro*"),
            choice(Transport.BOTH, "*Vocês buscam e entregam*"),
            choice(Transport.PICKUP, "*Vocês buscam*, eu retiro"),
            choice(Transport.DELIVERY, "Eu levo, *vocês entregam*"),
        )
        settings.offersPickup -> listOf(choice(Transport.OWN, "Não, eu levo"), choice(Transport.PICKUP, "Sim, podem buscar"))
        else -> listOf(choice(Transport.OWN, "Não, eu retiro"), choice(Transport.DELIVERY, "Sim, podem entregar"))
    }
}

internal fun transportQuestion(settings: RoundSettings, withEmojis: Boolean): String {
    val question = when {
        settings.offersPickup && settings.offersDelivery -> "*Como o carro vem e volta?*"
        settings.offersPickup -> "*Quer que a gente busque o carro?*"
        else -> "*Quer que a gente entregue o carro pronto?*"
    }
    val offered = when {
        settings.offersPickup && settings.offersDelivery -> Transport.BOTH
        settings.offersPickup -> Transport.PICKUP
        else -> Transport.DELIVERY
    }
    val free = if (settings.priceCents > 0) "" else "\n${tripName(offered).replaceFirstChar { it.uppercase(Locale.ROOT) }} grátis."
    val where = if (settings.districts.isEmpty()) "" else "\n${if (settings.offersPickup) "Buscamos" else "Entregamos"} em: ${settings.districts.joinToString(", ")}."
    return sign(CAR_SIGN, withEmojis) + question + free + where
}

/** Com um horário só, ele vai junto com a pergunta do dia: uma mensagem a menos. */
internal fun roundDayQuestion(settings: RoundSettings, kind: Transport, withEmojis: Boolean): String {
    val pickup = settings.pickups.singleOrNull()?.let { "Buscamos ${roundInterval(it.minute, settings.tripMinutes)}" }
        ?: return sign(DATE_SIGN, withEmojis) + "*Qual dia podemos buscar?*"
    val delivery = settings.deliveries.singleOrNull()?.takeIf { kind.delivery }?.let { " e entregamos ${roundInterval(it.minute, settings.tripMinutes)}" }.orEmpty()
    return sign(CAR_SIGN, withEmojis) + "*$pickup$delivery. Qual dia pode ser?*"
}

/** Resposta a "vocês buscam?". */
internal fun roundsAnswer(text: String, settings: RoundSettings, withEmojis: Boolean): String {
    val words = spoken(text).map { SAME_WORD[it] ?: it }
    val asksDelivery = words.any { it.startsWith("entreg") } && words.none { it.startsWith("busca") }
    val pickup = if (settings.offersPickup) "buscamos ${intervals(settings.pickups, settings.tripMinutes)}" else ""
    val delivery = if (settings.offersDelivery) "entregamos ${intervals(settings.deliveries, settings.tripMinutes)}" else ""
    val what = listOf(pickup, delivery).filter { it.isNotEmpty() }.joinToString(" e ")
    val price = formatServicePrice(settings.priceCents)?.let { ", por $it" + if (pickup.isNotEmpty() && delivery.isNotEmpty()) " cada viagem" else "" }.orEmpty()
    val opening = when {
        asksDelivery && !settings.offersDelivery -> "Não entregamos, mas "
        !asksDelivery && !settings.offersPickup -> "Não buscamos, mas "
        else -> "Sim! "
    }
    val sentence = if (opening == "Sim! ") what.replaceFirstChar { it.uppercase(Locale.ROOT) } else what
    return sign(CAR_SIGN, withEmojis) + opening + sentence + price + "."
}

/** "R$ 100 (lavagem R$ 70 + busca e entrega R$ 30)" ou "R$ 40 (busca e entrega grátis)". */
internal fun roundPrice(washCents: Long, feeCents: Long, kind: Transport): String? {
    val wash = formatServicePrice(washCents)
    val fee = formatServicePrice(feeCents) ?: return wash?.let { "$it (${tripName(kind)} grátis)" }
    return if (wash == null) "$fee (${tripName(kind)})" else "${formatServicePrice(washCents + feeCents)} (lavagem $wash + ${tripName(kind)} $fee)"
}

/** O que o resumo e a confirmação mostram, na mesma ordem. */
internal data class RoundSummary(
    val choice: RoundChoice,
    val car: String,
    val service: String,
    val date: String,
    /** Começo e fim da lavagem ("09:10"): só aparecem para quem traz ou retira o carro. */
    val washStart: String,
    val washEnd: String,
    val washPriceCents: Long,
    val pix: String = "",
) {
    fun lines(withEmojis: Boolean): String {
        fun line(emoji: String, label: String, value: String) = sign(emoji, withEmojis) + "*$label:* $value"
        val kind = choice.kind
        return listOfNotNull(
            car.takeIf { it.isNotBlank() }?.let { line(CAR_SIGN, "Carro", it) },
            line(WASH_SIGN, "Serviço", service),
            line(DATE_SIGN, "Dia", date),
            if (kind.pickup) choice.pickupMinute?.let { line(TIME_SIGN, "Busca", roundInterval(it, choice.tripMinutes)) }
            else line(TIME_SIGN, "Trazer o carro", "às $washStart"),
            if (kind.delivery) choice.deliveryMinute?.let { line(TIME_SIGN, "Entrega", roundInterval(it, choice.tripMinutes)) }
            else line(TIME_SIGN, "Pronto", "por volta das $washEnd. Avisamos você."),
            line(HOUSE_SIGN, "Endereço", choice.address),
            roundPrice(washPriceCents, choice.feeCents, kind)?.let { line(PRICE_SIGN, "Valor", it) },
            pix.takeIf { it.isNotBlank() }?.let { line(PIX_SIGN, "Pagamento por Pix", it) },
        ).joinToString("\n")
    }
}

internal fun keyReminder(kind: Transport, withEmojis: Boolean): String = sign(KEY_SIGN, withEmojis) + when (kind) {
    Transport.PICKUP -> "Alguém precisa estar no local para entregar a chave."
    Transport.DELIVERY -> "Alguém precisa estar no local para receber a chave."
    else -> "Alguém precisa estar no local para entregar e receber a chave."
}

/** O carro está no lava-jato e a entrega ainda vai acontecer: mudar é conversa com o dono. [day] é "hoje" ou vazio. */
internal fun deliveryIsSet(minute: Int, trip: Int, day: String): String =
    "A entrega do seu carro está marcada para ${if (day.isEmpty()) "" else "$day, "}${roundInterval(minute, trip)}. " +
        "Vou chamar o lava-jato para falar com você. Se quiser voltar ao atendimento automático, é só mandar o número 0."

internal const val PICKUP_IS_CLOSE =
    "A busca do seu carro já está perto. Vou chamar o lava-jato para falar com você. Se quiser voltar ao atendimento automático, é só mandar o número 0."

package com.barberflow.app.conversation

import com.barberflow.app.messaging.stripInvisibleChars
import com.barberflow.app.messaging.truncateWithEllipsis
import java.text.Normalizer
import java.util.Locale

/*
 * O que só o lava-jato tem: o tamanho do carro (que decide preço e tempo) e as vagas.
 *
 * - Cada serviço vira uma linha por tamanho em `services` (mesmo nome, `carSize` diferente). `carSize` vazio serve a todos.
 * - Cada vaga é um "profissional" com id `vaga-N`. Enquanto só houver vagas ativas, o robô pergunta o carro e nunca com quem.
 */

/** Tamanhos na ordem do menu. [code] é gravado no banco e na cópia de segurança: nunca muda. */
enum class CarSize(val code: String, val label: String, val examples: String) {
    HATCH("HATCH", "Hatch", "Onix, HB20"),
    SEDAN("SEDAN", "Sedã", "Corolla, Voyage"),
    SUV("SUV", "SUV", "Compass, Creta"),
    CAMINHONETE("CAMINHONETE", "Caminhonete", "Strada, Hilux"),
    MOTO("MOTO", "Moto", ""),
    ;

    companion object {
        fun of(code: String?): CarSize? = entries.firstOrNull { it.code == code }
    }
}

internal const val BAY_ID_PREFIX = "vaga-"
internal const val MAX_CAR_LABEL_LENGTH = 30

fun bayId(number: Int): String = "$BAY_ID_PREFIX$number"
fun bayName(number: Int): String = "Vaga $number"
fun isBay(professionalId: String?): Boolean = professionalId?.startsWith(BAY_ID_PREFIX) == true

/** O carro do cliente nesta conversa: o texto que aparece na agenda e o tamanho que decide o preço. */
private const val CAR_QUESTION = "*Qual é o seu carro?*\nEscreva o modelo (ex.: *HB20 branco*) ou responda com o *número*:"

/** Emoji que diz o que a linha é. Os estilos Formal e Curto não usam. */
internal const val CAR_SIGN = "🚗 "
internal const val WASH_SIGN = "🚿 "
internal const val DATE_SIGN = "📅 "
internal const val TIME_SIGN = "⏰ "
internal const val PRICE_SIGN = "💰 "
internal fun sign(emoji: String, withEmojis: Boolean): String = if (withEmojis) emoji else ""

internal fun carQuestion(withEmojis: Boolean): String = sign(CAR_SIGN, withEmojis) + CAR_QUESTION

/** O carro numa linha e a pergunta na outra. */
internal fun washQuestion(car: String, withEmojis: Boolean): String =
    if (withEmojis) "$CAR_SIGN*$car*\n${WASH_SIGN}O que vamos fazer?" else "*$car*. O que vamos fazer?"

data class Car(val label: String, val size: CarSize) {
    /** "HB20 branco (hatch)"; quando o texto já diz o tamanho, só "Hatch prata". */
    fun title(): String {
        val written = plainWords(label)
        return if (plainWords(size.label).all { it in written }) label else "$label (${sizeInSentence(size)})"
    }
}

private fun sizeInSentence(size: CarSize): String = if (size == CarSize.SUV) size.label else size.label.lowercase(Locale.ROOT)

/** O que deu para entender do texto do cliente. */
internal sealed interface CarReading {
    data class Known(val car: Car) : CarReading

    /** Modelo que não está na lista, ou que existe em mais de um tamanho: guarda o texto e pergunta o tamanho. */
    data class NeedsSize(val label: String) : CarReading

    /** Dois carros, dois tamanhos, recusa ou conversa: pergunta de novo, sem adivinhar. */
    data object Unclear : CarReading
}

private val NOT_WORD = Regex("[^a-z0-9]+")
private val ACCENTS = Regex("\\p{M}+")
private fun plain(text: String): String =
    Normalizer.normalize(stripInvisibleChars(normalizeUnicodeSpaces(text)), Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(Locale.ROOT)
private fun plainWords(text: String): List<String> = plain(text).split(NOT_WORD).filter { it.isNotEmpty() }

private val SIZE_WORDS: Map<String, CarSize> = buildMap {
    listOf("hatch", "hatchs", "hatchback").forEach { put(it, CarSize.HATCH) }
    listOf("seda", "sedas", "sedan", "sedans", "sedam").forEach { put(it, CarSize.SEDAN) }
    listOf("suv", "suvs").forEach { put(it, CarSize.SUV) }
    listOf("caminhonete", "caminhonetes", "camionete", "caminhoneta", "camioneta", "caminhonet", "picape", "pickup").forEach { put(it, CarSize.CAMINHONETE) }
    listOf("moto", "motos", "motocicleta", "motoca", "scooter").forEach { put(it, CarSize.MOTO) }
}

private class Model(val display: String, val size: CarSize?)

/**
 * Modelos comuns no Brasil. A chave é o nome sem acento, espaço nem hífen ("hrv", "hb20s"). Tamanho nulo = o modelo existe em
 * mais de um tamanho (Corsa, City...) ou depende do lava-jato (perua, van): o robô pergunta.
 */
private val MODELS: Map<String, Model> = buildMap {
    fun add(size: CarSize?, names: String) = names.split(',').map(String::trim).filter(String::isNotEmpty).forEach { name ->
        put(plain(name).replace(NOT_WORD, ""), Model(name, size))
    }
    add(
        CarSize.HATCH,
        "Onix, HB20, HB20X, Gol, Polo, Argo, Mobi, Kwid, Uno, Palio, Celta, Ka, Fox, CrossFox, Up, Golf, Fusca, Sandero, Stepway, " +
            "Clio, March, Punto, Bravo, Stilo, Agile, Sonic, Fit, i30, Picanto, Swift, C3, 206, 207, 208, 307, 308, Kadett, Brasilia, " +
            "Dolphin, Dolphin Mini, Mini Cooper, Veloster, Fiat 147, Fiat 500, Corsa Hatch, New Beetle",
    )
    add(
        CarSize.SEDAN,
        "Corolla, Civic, Onix Plus, Prisma, HB20S, Virtus, Voyage, Cronos, Versa, Sentra, Logan, Siena, Grand Siena, Cobalt, Jetta, " +
            "Classic, Corsa Classic, Corsa Sedan, Accord, Camry, Passat, Santana, Bora, Linea, Marea, Tempra, Symbol, Fluence, Elantra, " +
            "Azera, Sonata, Cerato, Omega, Monza, Opala, Chevette, Fusion, Mondeo, 408, Lancer, C4 Pallas, C4 Lounge, Del Rey",
    )
    add(
        CarSize.SUV,
        "Compass, Renegade, Commander, Creta, HR-V, WR-V, ZR-V, CR-V, Kicks, T-Cross, Nivus, Taos, Tiguan, Tera, Tracker, Equinox, " +
            "Trailblazer, Captiva, Duster, Captur, Kardian, EcoSport, Tucson, ix35, Santa Fe, Sportage, Sorento, RAV4, Corolla Cross, " +
            "Yaris Cross, SW4, Hilux SW4, Pulse, Fastback, Basalt, Aircross, C3 Aircross, C4 Cactus, 2008, 3008, 5008, Territory, " +
            "Bronco, Tiggo, Tiggo 2, Tiggo 3x, Tiggo 5x, Tiggo 7, Tiggo 8, Haval, Haval H6, Yuan, Yuan Plus, Song Plus, Song Pro, Pajero, " +
            "Outlander, ASX, Eclipse Cross, Jimny, Vitara, Grand Vitara, X1, X3, X5, Q3, Q5, Q7, Evoque, Discovery, Freelander, Blazer, " +
            "Spin, Troller, Veracruz, Grand Cherokee, Cherokee, Wrangler",
    )
    add(
        CarSize.CAMINHONETE,
        "Strada, Toro, Hilux, S10, Ranger, Saveiro, Montana, Amarok, L200, L200 Triton, Triton, Frontier, Oroch, Duster Oroch, " +
            "Maverick, Rampage, Ram, F250, F1000, D20, Titano, Courier, Hoggar, Silverado, Chevy 500, Pampa",
    )
    add(
        CarSize.MOTO,
        "CG, CG 125, CG 150, CG 160, Titan, Titan 150, Titan 160, Fan 125, Fan 150, Fan 160, Biz, Biz 100, Biz 110, Biz 125, Pop 100, Pop 110, " +
            "Bros, Bros 160, XRE, XRE 190, XRE 300, Twister, CB 300, CB 500, CB 250, Hornet, Fazer 150, Fazer 250, Factor, Factor 125, " +
            "Factor 150, YBR, Lander, Crosser, NMAX, PCX, Burgman, MT-03, MT-07, MT-09, XJ6, Tenere, Harley, Intruder, Yes 125, " +
            "Sahara, Sahara 300, Tornado, XTZ, " +
            // O nome inteiro da mesma moto, como o dono dela escreve.
            "CG Titan, CG Titan 125, CG Titan 150, CG Titan 160, CG 125 Titan, CG 150 Titan, CG 160 Titan, CG Fan, CG Fan 125, CG Fan 150, CG Fan 160, " +
            "CG 125 Fan, CG 150 Fan, CG 160 Fan, CG Start, CG 160 Start, CG Cargo, CG 160 Cargo, NXR Bros, NXR 150 Bros, NXR 160 Bros, " +
            "YBR Factor, YBR Factor 125, YBR Factor 150, YBR 125 Factor, YBR 150 Factor, XTZ Lander, XTZ Lander 250, XTZ 250 Lander, " +
            "XTZ Crosser, XTZ Crosser 150, XTZ 150 Crosser, XTZ Tenere, XTZ Tenere 250, XTZ 250 Tenere, CB Twister, CB 250 Twister, CB 300 Twister, " +
            "CB Hornet, CB 500 Hornet",
    )
    add(
        null,
        "Corsa, City, Cruze, Fiesta, Focus, Yaris, Etios, C4, Megane, Astra, Vectra, A3, Palio Weekend, Weekend, Parati, SpaceFox, " +
            "Fielder, Doblo, Kombi, Fiorino, Kangoo, Partner, Idea, Meriva, Zafira, Livina, Grand Livina, Picasso, Xsara Picasso, C3 Picasso, C4 Picasso, Grand C4 Picasso, Escort, " +
            "Tiida, Elba, Quantum, Caravan, Ducato, Sprinter, Van",
    )
}
private const val MAX_MODEL_WORDS = 3

private val COLORS = setOf(
    "branco", "branca", "preto", "preta", "prata", "cinza", "vermelho", "vermelha", "azul", "verde", "amarelo", "amarela", "marrom",
    "bege", "dourado", "dourada", "vinho", "laranja", "grafite", "chumbo", "roxo", "roxa", "rosa", "bordo", "champagne", "escuro", "escura",
    "claro", "clara",
)
private val BRANDS = setOf(
    "fiat", "chevrolet", "gm", "volkswagen", "vw", "ford", "honda", "toyota", "hyundai", "renault", "nissan", "jeep", "peugeot", "citroen",
    "mitsubishi", "kia", "bmw", "audi", "mercedes", "volvo", "chery", "caoa", "byd", "suzuki", "yamaha", "gwm",
)
private val UPPER_BRANDS = setOf("gm", "vw", "bmw", "byd", "gwm")

/** Palavras que só ligam a frase: "o meu é um hb20 branco", "quero lavar minha hilux". */
private val LINKING = setOf(
    "o", "a", "os", "as", "um", "uma", "e", "eh", "de", "do", "da", "no", "na", "em", "pra", "pro", "para", "com", "que", "eu", "ele", "ela",
    "meu", "minha", "meus", "minhas", "carro", "carrinho", "veiculo", "automovel", "modelo", "tenho", "seria", "sou", "to", "estou",
    "quero", "queria", "gostaria", "preciso", "vou", "lavar", "marcar", "agendar", "agora", "la", "tipo", "ser", "aqui", "por", "favor",
    "voces", "vcs", "voce", "vc", "atendem", "atende", "lavam", "lava", "fazem", "oi", "ola", "bom", "boa", "dia", "tarde", "noite",
    "dessa", "desta", "vez", "hoje", "amanha", "porte", "tamanho", "ano", "cor", "marca", "acho", "portas", "placa",
)

/** Sozinhas não são carro nenhum. Com um modelo conhecido na frase, não atrapalham. */
private val NOT_A_CAR = setOf(
    "sim", "ok", "blz", "beleza", "obrigado", "obrigada", "obg", "valeu", "vlw", "tudo", "bem", "certo", "isso", "pode", "quanto", "custa",
    "qual", "quais", "quando", "onde", "como", "quem", "porque", "preco", "precos", "valor", "valores", "horario", "horarios", "vaga", "vagas",
    "tem", "aceita", "aceitam", "endereco", "lavagem", "lavagens", "lavacao", "ducha", "simples", "completa", "completo", "cera", "polimento",
    "enceramento", "higienizacao", "motor", "interna", "externa", "detalhada", "servico", "servicos", "grande", "pequeno", "pequena",
    "medio", "media", "normal", "comum", "popular", "voltar", "menu", "cancelar", "remarcar", "agendamento", "atendente", "falar", "dono",
    "sair", "nada", "nenhum", "nenhuma", "sei", "outro", "outra", "qualquer", "tanto", "faz", "depende", "varios", "dois", "duas", "tres",
    "carros", "manha", "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo", "semana", "feira", "kkk", "kkkk", "rs", "ah",
    "ta", "opa", "eai", "ai", "mais", "muito", "sujo", "suja", "barro", "trabalho", "casa", "esposa", "marido", "mae", "pai", "mesmo", "mesma",
    "demora", "demorar", "esperar", "espera", "deixa", "momento", "pronto", "hora", "horas", "minuto", "minutos",
)
private val REFUSED = setOf("nao", "nem", "nunca", "menos", "exceto")
private const val MAX_UNKNOWN_WORDS = 3

private class Piece(val words: List<String>, val model: Model? = null, val size: CarSize? = null) {
    val word: String get() = words.first()
    val isNumber: Boolean get() = words.size == 1 && word.all(Char::isDigit)
}

private fun pieces(words: List<String>): List<Piece> {
    val found = mutableListOf<Piece>()
    var at = 0
    while (at < words.size) {
        // O pedaço mais comprido vence: "corolla cross" não é Corolla, "pick up" não é Up.
        val piece = (minOf(MAX_MODEL_WORDS, words.size - at) downTo 1).firstNotNullOfOrNull { length ->
            val slice = words.subList(at, at + length)
            val key = slice.joinToString("")
            val model = MODELS[key]
            val size = SIZE_WORDS[key]
            if (model == null && size == null) null else Piece(slice, model, size.takeIf { model == null })
        } ?: Piece(listOf(words[at]))
        found += piece
        at += piece.words.size
    }
    // "Gol 2008": com um modelo escrito por nome, o número é o ano, não o Peugeot 2008.
    val named = found.any { it.model != null && !it.isNumber }
    return if (named) found.map { if (it.model != null && it.isNumber) Piece(it.words) else it } else found
}

/** "9h", "10h30", "9hs": a hora pedida não é ano nem placa. */
private val HOUR_WORD = Regex("\\d{1,2}h(\\d{2}|rs?|s|oras?)?")
private val SPLIT_PLATE = Regex("\\b(placa\\s+)?([a-z]{3})(\\s*-\\s*|\\s+)(\\d[a-z0-9]\\d{2})\\b")

/** "ABC-1D23" e "ABC 1D23" viram uma palavra só. "Gol-2015" e "das 1h30" não são placa. */
private fun joinPlates(plainText: String): String = SPLIT_PLATE.replace(plainText) { found ->
    val (label, letters, between, numbers) = found.destructured
    val year = numbers.all(Char::isDigit)
    val isPlate = label.isNotEmpty() || !HOUR_WORD.matches(numbers) &&
        (!year || '-' in between && letters !in MODELS && letters !in BRANDS && letters !in SIZE_WORDS && letters !in LINKING)
    if (isPlate) "$label$letters$numbers" else found.value
}

private val HOW_MANY = setOf("dois", "duas", "tres")
/** O 3 de "Mazda 3" e "BMW série 3" é do nome: algarismo só conta carros no começo da frase ou depois destas palavras. */
private val BEFORE_HOW_MANY = setOf("tenho", "quero", "lavar", "lava", "sao", "com", "os", "as", "meus", "minhas", "pra", "para")
private val ANOTHER_CAR = setOf("e", "um", "uma", "meu", "minha", "outro", "outra", "mais", "com")

/**
 * "Corolla e moto", "Hilux e um hatch", "duas Hilux": mais de um veículo na frase. "Onix preto sedan" é um só: entre o modelo e o
 * tamanho não há "e", "um" ou "minha". "Onix é sedan" cai junto, porque "é" sem acento vira "e": na dúvida, pergunta.
 */
private fun moreThanOne(parts: List<Piece>): Boolean {
    fun isCar(piece: Piece) = piece.model != null || piece.size != null
    val several = parts.indices.any { at ->
        val counts = parts[at].word in HOW_MANY || parts[at].word in setOf("2", "3") && (at == 0 || parts[at - 1].word in BEFORE_HOW_MANY)
        counts && parts[at].model == null && parts.getOrNull(at + 1)?.let(::isCar) == true
    }
    if (several) return true
    val model = parts.indexOfFirst { it.model != null }
    val size = parts.indexOfFirst { it.size != null }
    if (model < 0 || size < 0) return false
    val usual = parts[model].model?.size
    val said = parts[size].size
    if ((usual == CarSize.MOTO) != (said == CarSize.MOTO)) return true
    if (usual == null || usual == said) return false
    return parts.subList(minOf(model, size) + 1, maxOf(model, size)).any { it.word in ANOTHER_CAR }
}

/** O texto diz o modelo, e não só o tamanho? */
internal fun namesAModel(text: String): Boolean = pieces(plainWords(text)).any { it.model != null }

/** [text] fala de um carro diferente de [current]: outro tamanho ou outro modelo. */
internal fun otherCar(text: String, current: Car): Car? {
    val said = (readCar(text) as? CarReading.Known)?.car ?: return null
    fun models(value: String) = pieces(plainWords(value)).mapNotNull { it.model?.display }.toSet()
    return said.takeIf { it.size != current.size || !models(current.label).containsAll(models(it.label)) }
}

/** "Lavagem de moto" é um serviço, mesmo com nome de carro dentro. */
internal fun namesThisWash(text: String, name: String): Boolean = plainWords(text).containsAll(plainWords(name)) && readCar(name) is CarReading.Known

/** Lê o carro escrito pelo cliente. Nunca escolhe entre dois; o que não conhece vira pergunta. */
internal fun readCar(text: String): CarReading {
    if ('\n' in text.trim() || text.length > 120 || REFUSAL_SIGNS.any { it in text }) return CarReading.Unclear
    val words = joinPlates(plain(text)).split(NOT_WORD).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.any { it in REFUSED } || "ou" in words) return CarReading.Unclear
    val parts = pieces(words)
    val models = parts.mapNotNull { it.model }.distinctBy { it.display }
    val sizes = parts.mapNotNull { it.size }.distinct()
    if (models.size > 1 || sizes.size > 1 || moreThanOne(parts)) return CarReading.Unclear
    val model = models.singleOrNull()
    val said = sizes.singleOrNull()
    val loose = parts.filter { it.model == null && it.size == null }.map { it.word }
        .filter { it !in LINKING && !(it.length <= 2 && it.all(Char::isDigit)) && !HOUR_WORD.matches(it) }
    if (model == null && said == null) {
        if ('?' in text) return CarReading.Unclear
        val named = loose.filter { it !in COLORS }
        if (named.isEmpty() || named.size > MAX_UNKNOWN_WORDS || named.any { it in NOT_A_CAR }) return CarReading.Unclear
        if (named.none { word -> word.count(Char::isLetter) >= 2 }) return CarReading.Unclear
        return CarReading.NeedsSize(carLabel(parts, loose.toSet()))
    }
    // Ficam o carro, a marca, a cor, o ano e a placa; o resto é conversa e não vai para a agenda.
    val label = carLabel(parts, loose.filter { word -> word in COLORS || word in BRANDS || word.any(Char::isDigit) }.toSet())
    val size = said ?: model?.size ?: return CarReading.NeedsSize(label)
    return CarReading.Known(Car(label, size))
}

private fun carLabel(parts: List<Piece>, extras: Set<String>): String {
    val shown = parts.mapNotNull { part ->
        val word = part.word
        when {
            part.model != null -> part.model.display
            part.size != null -> sizeInSentence(part.size)
            word !in extras -> null
            word in COLORS -> word
            word in UPPER_BRANDS || word.any(Char::isDigit) -> word.uppercase(Locale.ROOT)
            else -> word.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
    }.distinct()
    // "i30" e "ix35" começam minúsculos de propósito.
    val startsWithModel = parts.firstOrNull { it.model != null }?.model?.display == shown.firstOrNull()
    val text = shown.joinToString(" ").let { joined -> if (startsWithModel) joined else joined.replaceFirstChar { it.uppercase(Locale.ROOT) } }
    return truncateWithEllipsis(text, MAX_CAR_LABEL_LENGTH, preferWordBoundary = true)
}

/** Também são nome ou sobrenome de gente: na pergunta do nome, valem como nome. */
private val PEOPLE = setOf("santana", "siena", "bravo", "montana", "logan", "bora", "elba", "omega")

/** "Onix preto" respondido à pergunta do nome é o carro, não a pessoa. */
internal fun isOnlyACar(text: String): Boolean {
    val words = plainWords(text)
    if (words.isEmpty()) return false
    val parts = pieces(words)
    return parts.any { it.size != null || (it.model != null && it.word !in PEOPLE) } && parts.all { part ->
        part.model != null || part.size != null || part.word in LINKING || part.word in COLORS || part.word in BRANDS
    }
}

private val WASH_WORDS = setOf(
    "lavar", "lavagem", "lavacao", "ducha", "polimento", "polir", "higienizar", "higienizacao", "encerar", "enceramento", "marcar", "agendar",
    "preco", "precos", "valor", "valores", "tabela",
)

/** No menu principal, "quero lavar o carro" e "quanto é a lavagem" levam ao mesmo lugar que a opção 1. */
internal fun asksForWash(text: String): Boolean {
    val words = plainWords(text)
    return words.size <= 12 && words.none { it in REFUSED } && words.any { it in WASH_WORDS }
}

private val WASH_NOISE = setOf("lavagem", "lavacao", "lavar", "a", "o", "um", "uma", "com", "de", "quero", "queria", "por", "favor")

/** "Completa" é a "Lavagem completa": tirando a palavra que todo serviço tem, o nome é o mesmo. Pergunta não vale. */
internal fun isSameWash(text: String, name: String): Boolean {
    val said = plainWords(text).filter { it !in WASH_NOISE }
    return '?' !in text && said.isNotEmpty() && said == plainWords(name).filter { it !in WASH_NOISE }
}

/** "1h10", "45 min": do jeito que se fala no balcão. */
internal fun formatWashDuration(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        minutes <= 0 -> ""
        hours == 0 -> "$rest min"
        rest == 0 -> "${hours}h"
        else -> "${hours}h${rest.toString().padStart(2, '0')}"
    }
}

internal fun formatWashDetail(priceCents: Long, minutes: Int): String {
    val shown = listOf(formatServicePrice(priceCents).orEmpty(), formatWashDuration(minutes)).filter { it.isNotEmpty() }
    return if (shown.isEmpty()) "" else "— " + shown.joinToString(" · ")
}

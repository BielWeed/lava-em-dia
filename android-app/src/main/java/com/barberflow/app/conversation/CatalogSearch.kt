package com.barberflow.app.conversation

/*
 * Busca por nome de serviço e de profissional. Regra do dono (29/12/2026): procurar é flexível, decidir é exato. Só estas
 * duas telas chamam [searchCatalog]; dia, horário, resumo e cancelamento nunca comparam nomes parecidos.
 */

/** Quem combina com o texto, na ordem para mostrar. Vazio = procurou e não achou. [straight] = nome escrito igual e nada mais parecido. */
internal data class CatalogMatch(val ids: List<String>, val straight: Boolean = false)

private const val MAX_SEARCH_WORDS = 5
private const val MIN_SEARCH_LETTERS = 3

/** Saudação e pergunta: com elas o texto nunca escolhe sozinho, mesmo sem ponto de interrogação ("quanto custa a barba"). */
private val ASKING_WORDS = setOf(
    "oi", "ola", "bom dia", "boa tarde", "boa noite", "tem", "teria", "faz", "fazem", "voce", "voces", "vc", "vcs", "posso", "quer",
    "quanto", "custa", "qual", "valor", "preco", "disponivel",
)
private val SUPPORT_WORDS = ASKING_WORDS + setOf(
    "eu", "me", "quero", "queria", "gostaria", "preciso", "vou", "ser", "pode ser", "fazer", "agendar", "marcar", "um", "uma", "uns", "umas",
    "meu", "minha", "horario", "agendamento", "por favor", "favor", "pfv", "servico", "atendente", "barbeira", "profissional",
)
internal val SERVICE_EQUIVALENTS = listOf(
    setOf("corte", "cabelo", "cortar"), setOf("degrade", "fade"),
    setOf("lavagem", "lavar", "lavacao"), setOf("cera", "encerar", "enceramento"), setOf("polimento", "polir"), setOf("higienizacao", "higienizar"),
)
private val APPOINTMENT_COMMANDS = setOf(
    "cancelar", "cancela", "desmarcar", "desmarca", "remarcar", "remarca", "remarque", "reagendar", "reagenda", "reagende", "adiar", "adia", "adie",
)
private val REFUSALS = setOf("nao", "nem", "nunca", "menos", "exceto")
internal val REFUSAL_SIGNS = listOf("👎", "❌", "🚫", "🙅")
private const val EITHER = "ou"
private val WITH = Regex("\\s+com\\s+", RegexOption.IGNORE_CASE)
private val NOT_LETTERS = Regex("[^a-z0-9]+")

/** Todas as palavras escritas, sem acento: [recognizedQuery] tira "ou" e "nem", que mudam o sentido. */
private fun writtenWords(text: String): List<String> =
    java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase(java.util.Locale.ROOT).split(NOT_LETTERS).filter { it.isNotEmpty() }

/** "Não", "não!": só isso, sem mais nada. */
internal fun isPlainNo(text: String): Boolean = writtenWords(text) == listOf("nao")

/** "Quero cancelar meu corte": vem antes da busca e só abre a lista de agendamentos; nada é cancelado aqui. */
internal fun isAppointmentCommand(text: String): Boolean {
    if (writtenWords(text).any { it in REFUSALS }) return false
    val words = recognizedQuery(text, SUPPORT_WORDS).split(' ')
    return words.size <= MAX_SEARCH_WORDS && words.any { it in APPOINTMENT_COMMANDS }
}

private val MOVES_BOOKING = APPOINTMENT_COMMANDS + setOf("antecipar", "antecipa", "antecipe")
/** Sozinhos não dizem nada ("trocar o carro", "mudar meu nome"): ver [clauseAsksToMove]. */
private val CHANGE_VERBS = setOf("mudar", "muda", "mude", "trocar", "troca", "troque", "alterar", "altera", "altere")
private val PASS_VERBS = setOf("passar", "passa", "passe")
private val MINE = setOf("meu", "minha", "meus", "minhas")
private val BOOKING_WORDS = setOf("horario", "horarios", "hora", "agendamento", "agendamentos", "marcacao", "reserva", "data", "dia")
private val WHEN_WORDS = BOOKING_WORDS + setOf(
    "hoje", "amanha", "depois", "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo", "manha", "tarde", "noite", "cedo", "semana", "mes",
)
/** O nome que toda lavagem tem, e as viagens: falam do que já está marcado, não de um serviço do catálogo. */
private val WASH_HEADS = setOf("lavagem", "lavagens", "lavada")
private val TRIP_HEADS = setOf("busca", "entrega", "retirada")
/** "A lavagem marcada", "a lavagem que marquei": a que já existe, não uma nova. */
private val ALREADY_BOOKED = setOf("marcada", "marquei", "agendada", "agendei")
private val CAR_HEADS = setOf("carro", "veiculo", "moto")
private val DAY_PARTS = setOf("manha", "tarde", "noite")
private val SHOP_HOURS = setOf("funcionamento", "feriado")
private val TO = setOf("para", "pra", "pro", "pras", "pros")
private val INSTEAD_OF = setOf("por", "pelo", "pela", "pelos", "pelas")
private val SMALL_WORDS = setOf("o", "a", "os", "as", "ao", "um", "uma", "de", "do", "da", "das", "dos", "outro", "outra", "proximo", "proxima", "mais", "essa", "esse", "esta", "este")
/** O que pode vir entre o verbo e a coisa: "muda pra mim por favor a minha lavagem". */
private val BEFORE_SUBJECT = SMALL_WORDS + MINE + TO + setOf("mim", "por", "favor", "so", "somente", "apenas", "ai", "nosso", "nossa", "aquele", "aquela")
private val SERVICE_ENDS = setOf("de", "do", "da", "com", "no", "na", "as")
private val HOUR_UNITS = setOf("h", "hr", "hrs", "hora", "horas")
private val CLAUSE_END = Regex("[;!?\\n]|[.,](?!\\d)|\\bmas\\b", RegexOption.IGNORE_CASE)
private val ONLY_ASKING = setOf(
    "quero", "queria", "preciso", "gostaria", "de", "eu", "por", "favor", "tem", "como", "posso", "da", "pra", "para", "mais", "cedo",
)
/** "Não quero mais mudar" recusa; "hoje não dá, quero remarcar" não: entre a recusa e o verbo só cabem estas palavras. */
private val REFUSAL_LINKS = setOf("quero", "queria", "vou", "vai", "preciso", "precisa", "posso", "pode", "gostaria", "mais", "de", "ter", "que")
private val CANNOT_COME = Regex(" nao (vou|vai|posso|consigo|poderei|conseguirei)( mais)?( (poder|conseguir|dar))?( mais)? (ir|dar|comparecer|levar|aparecer|poder|conseguir)\\b| nao (vou|posso|consigo)( mais| hoje| amanha)+$")
/** "Não vou poder levar", "não vou mais": falta ao horário, sem dizer se quer mudar ou cancelar. */
internal fun cannotCome(text: String): Boolean = CANNOT_COME.containsMatchIn(" " + writtenWords(text).joinToString(" "))

/**
 * "Quero mudar o horário da minha lavagem", "não vou poder ir": quem já tem horário fala dele. Frase de qualquer tamanho; quem
 * chama só abre a lista de horários, e só para cliente que tem algum. [services] são os nomes do catálogo: com "Troca de óleo" nele,
 * "trocar meu óleo" é pedir o serviço. "Trocar minha lavagem por completa" e "trocar de carro" também não mudam o horário.
 */
internal fun asksToChangeBooking(text: String, services: List<String> = emptyList()): Boolean =
    cannotCome(text) || text.split(CLAUSE_END).any { clauseAsksToMove(it, services.distinct()) }

private fun clauseAsksToMove(clause: String, services: List<String>): Boolean {
    val words = writtenWords(clause)
    if (words.lastOrNull() in REFUSALS) return false
    return words.indices.any { at ->
        val verb = words[at]
        val moves = verb in MOVES_BOOKING
        (moves || verb in CHANGE_VERBS || verb in PASS_VERBS) &&
            words.take(at).dropLastWhile { it in REFUSAL_LINKS }.lastOrNull() !in REFUSALS &&
            (moves || changesTime(words, at, services))
    }
}

/** O que vem depois do verbo em [at] é o horário do cliente, ou vai para outro dia ou hora? */
private fun changesTime(words: List<String>, at: Int, services: List<String>): Boolean {
    val verb = words[at]
    val rest = words.drop(at + 1)
    fun search(said: List<String>) = searchCatalog(said.joinToString(" "), services.map { it to it }, SERVICE_EQUIVALENTS)
    val turn = rest.indices.firstOrNull { i ->
        val next = rest.getOrNull(i + 1)
        rest[i] in TO && next != "mim" || rest[i] in INSTEAD_OF && next != "favor"
    } ?: rest.size
    val subject = rest.take(turn)
    // "Quinta por sexta" troca o dia; "a lavagem por completa" e "o carro por hoje" não: com "por", o dia ou a hora de antes tem de ser dito.
    val turns = rest.getOrNull(turn) in TO || rest.getOrNull(turn) in INSTEAD_OF && subject.indices.any { isTime(subject, it) }
    val toAnotherTime = turns && saysWhen(rest.drop(turn)) && search(rest.drop(turn + 1))?.straight != true
    val first = subject.indexOfFirst { it !in BEFORE_SUBJECT }
    // "Trocar 2 palhetas": o número conta as peças, não é a hora.
    val counted = first in 0 until subject.lastIndex && subject[first].all(Char::isDigit) && !isTime(subject, first)
    val start = if (counted) first + 1 else first
    // Serviço que já tem o verbo no nome: "troca de óleo", "trocar a palheta".
    val sameVerb = services.map(::writtenWords).mapNotNull { name ->
        name.indexOfFirst { it in CHANGE_VERBS || it in PASS_VERBS }.takeIf { it >= 0 && name[it].take(4) == verb.take(4) }?.let { name.drop(it + 1) }
    }
    if (start < 0) {
        if (verb in PASS_VERBS) return false
        return toAnotherTime || sameVerb.isEmpty() && words.all { it in CHANGE_VERBS || it in ONLY_ASKING }
    }
    val head = subject[start]
    val before = subject.take(start)
    val mine = before.any { it in MINE }
    // "Me passa o horário" pergunta e "passar cera" é serviço: só "passar o meu ... para sexta" muda.
    if (verb in PASS_VERBS && (!mine || !toAnotherTime)) return false
    if (head in BOOKING_WORDS) return subject.none { it in SHOP_HOURS }
    if (sameVerb.any { name -> name.any { it.length > 2 && it.removeSuffix("s") == head.removeSuffix("s") } }) return false
    // "De quinta pra sexta", "das 10h para as 11h": de um dia ou hora para outro.
    if (toAnotherTime && isTime(subject, start)) return true
    val item = subject.drop(start)
    if (head in TRIP_HEADS) return toAnotherTime || turn == rest.size
    if (head in WASH_HEADS) {
        return toAnotherTime || turn == rest.size &&
            (mine || item.any { it in WHEN_WORDS || it in ALREADY_BOOKED } || readCar(item.drop(1).joinToString(" ")) is CarReading.Known)
    }
    val isCar = head in CAR_HEADS || counted && head.removeSuffix("s") in CAR_HEADS || readCar(item.joinToString(" ")) is CarReading.Known
    if (isCar) return toAnotherTime && "de" !in before
    // "Trocar meu pneu" é a peça, mesmo com "Pretinho nos pneus" no catálogo: trocar só muda o horário com outro dia ou hora.
    val swaps = verb.startsWith("tro")
    if (counted && swaps || !toAnotherTime && (turn < rest.size || !mine || swaps)) return false
    return services.any { name -> head.length > 2 && head in writtenWords(name) } ||
        !search(item.takeWhile { it !in SERVICE_ENDS })?.ids.isNullOrEmpty()
}

/** A palavra em [at] é um dia ou uma hora? "10h", "15:30", "2 da tarde" e um número sozinho são; "2 palhetas" e "4 pneus" contam coisas. */
private fun isTime(words: List<String>, at: Int): Boolean {
    val word = words[at]
    if (!word[0].isDigit()) return word in WHEN_WORDS
    val next = words.getOrNull(at + 1) ?: return true
    return !word.all(Char::isDigit) || next[0].isDigit() || next == "e" || next in HOUR_UNITS || next in SMALL_WORDS || next in WHEN_WORDS
}

/** [words] começa em "para" ou "por": o destino é um dia ou uma hora? Número sozinho não é: na tela, "muda pra 2" é a opção 2. */
private fun saysWhen(words: List<String>): Boolean {
    val at = (1 until words.size).firstOrNull { words[it] !in SMALL_WORDS } ?: return false
    val word = words[at]
    val next = words.getOrNull(at + 1).orEmpty()
    if (!word[0].isDigit()) return word in WHEN_WORDS || word == "meio" && next == "dia"
    // "4 da tarde", "10 e meia": hora dita por extenso. "2 de óleo" não.
    val after = words.getOrNull(at + 2)
    if (next in setOf("da", "de") && after in DAY_PARTS || next == "e" && after == "meia") return true
    return !word.all(Char::isDigit) || words[at - 1] in setOf("as", "pras") || next in HOUR_UNITS || next.firstOrNull()?.isDigit() == true
}

/** Procura [text] em [names] (id e nome); com [nicknames], o começo do nome também serve. Nulo = o texto não é uma busca (número, "sim", recusa, frase longa, só palavras de apoio). */
internal fun searchCatalog(
    text: String,
    names: List<Pair<String, String>>,
    equivalents: List<Set<String>> = emptyList(),
    nicknames: Boolean = false,
): CatalogMatch? {
    if ('\n' in text.trim() || menuOptionNumber(text) != null || isClearYes(text)) return null
    val spoken = writtenWords(text)
    if (spoken.any { it in REFUSALS } || REFUSAL_SIGNS.any { it in text }) return null
    val query = recognizedQuery(text, SUPPORT_WORDS)
    val written = setOf(recognizedQuery(text), query) - ""
    val same = names.filter { (_, name) -> recognizedQuery(name) in written }.map { it.first }
    val words = query.split(' ')
    val searchable = words.size <= MAX_SEARCH_WORDS && words.any { word -> word.count(Char::isLetter) >= MIN_SEARCH_LETTERS }
    if (same.isEmpty() && !searchable) return null
    // "Corte com barba" oferece as duas coisas: para a busca, a barba vale tanto quanto o corte.
    val entries = names.map { (id, name) -> NameEntry(id, WITH.replace(name, " + "), group = "") }
    fun find(part: String) = findByName(part, entries, SUPPORT_WORDS, equivalents = equivalents)
    val match = find(text)
    val either = EITHER in spoken
    val found = if (words.size > 1 && WITHOUT_WORD !in words && (either || match is NameMatch.Maybe || match == NameMatch.None)) {
        // "Cabelo e barba" sem combo, "corte ou barba": mostra tudo o que serve para cada palavra.
        val each = words.map(::find).filter { it !is NameMatch.Maybe }.flatMap { it.ids() } + match.ids()
        names.map { it.first }.filter { it in each }
    } else {
        match.ids()
    }
    val ids = (same + found).distinct().ifEmpty {
        // "Rafa" é Rafael: começo do nome só serve para perguntar, nunca para escolher.
        if (!nicknames || words.size > 1) emptyList() else names.filter { (_, name) -> writtenWords(name).any { it.startsWith(query) } }.map { it.first }
    }
    // Pergunta ("Rafael?", "e o corte"), saudação ("bom dia, Rafael") e alternativa nunca escolhem: o robô confirma antes.
    val wholeName = names.any { (id, name) -> id in same && recognizedQuery(name) == recognizedQuery(text) }
    val asking = '?' in text || spoken.first() == "e" || (!wholeName && query != recognizedQuery(text, SUPPORT_WORDS - ASKING_WORDS))
    val stated = !either && !asking
    return CatalogMatch(ids, straight = stated && same.size == 1 && ids.size == 1)
}

private const val WITHOUT_WORD = "sem"

private fun NameMatch.ids(): List<String> = when (this) {
    is NameMatch.Clear -> listOf(id)
    is NameMatch.Several -> ids
    is NameMatch.Maybe -> ids
    is NameMatch.Type -> ids
    is NameMatch.Related -> ids
    NameMatch.None -> emptyList()
}

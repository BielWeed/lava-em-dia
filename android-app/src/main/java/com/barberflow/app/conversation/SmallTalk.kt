package com.barberflow.app.conversation

import java.text.Normalizer
import java.util.Locale

/** Conversa curta sem pedido nenhum. Nunca é serviço, carro, nome nem confirmação. */
internal enum class SmallTalk { HELLO, PRESENCE, THANKS, BYE }

private fun phrases(vararg values: String) = values.map { it.split(' ') }

/** Sem acento e sem letra repetida, como [talkWords] devolve ("opaaa" = "opa", "hello" = "helo"). */
private val TALK: Map<SmallTalk, List<List<String>>> = mapOf(
    SmallTalk.PRESENCE to phrases(
        "tem alguem ai", "alguem ai", "voce ta ai", "vc ta ai", "voce esta ai", "ta ai", "esta ai", "ta on", "ta online",
    ),
    SmallTalk.THANKS to phrases(
        "muito obrigado", "muito obrigada", "obrigado", "obrigada", "brigado", "brigada", "obrigadao", "obg", "obgd", "valeu", "vlw", "tmj", "agradeco",
    ),
    SmallTalk.BYE to phrases("tchau", "ate mais", "ate logo", "ate amanha", "falou", "flw"),
    SmallTalk.HELLO to phrases(
        "bom dia", "boa tarde", "boa noite", "e ai", "e ae", "eai", "eae", "iae", "opa", "oi", "oie", "ola", "alo", "hey", "helo", "salve", "coe",
        "tudo bem", "tudo bom", "tudo joia", "tudo certo", "tudo tranquilo", "tudo bao", "td bem", "td bom", "td certo", "blz", "beleza", "tranquilo", "bao",
        "como vai", "como voce esta", "como vc esta", "como voce vai",
        "fala ai", "fala tu", "fala chefe", "fala mano", "fala meu", "fala amigo", "fala parceiro", "fala irmao",
    ),
)

/** A quem se fala ("bom dia, chefe", "tudo bem com você?"): sozinho não quer dizer nada. */
private val ADDRESSING = phrases("com voce", "com vc", "chefe", "amigo", "amiga", "mano", "irmao", "parceiro", "pessoal", "gente", "moca", "moco", "meu", "viu", "ai")

private val WAVE = "\uD83D\uDC4B"
private val ACCENTS = Regex("\\p{Mn}+")
private val REPEATED = Regex("(\\p{L})\\1+")
private val WORD = Regex("[\\p{L}\\p{Mn}\\p{N}]+")

private fun talkWord(word: String): String =
    REPEATED.replace(ACCENTS.replace(Normalizer.normalize(word, Normalizer.Form.NFD), "").lowercase(Locale.ROOT), "$1")

private fun talkWords(text: String): List<String> = WORD.findAll(text).map { talkWord(it.value) }.toList()

private fun matchAt(words: List<String>, at: Int, options: List<List<String>>): Int =
    options.filter { at + it.size <= words.size && words.subList(at, at + it.size) == it }.maxOfOrNull { it.size } ?: 0

private fun talkAt(words: List<String>, at: Int): Pair<SmallTalk, Int>? =
    TALK.map { (kind, options) -> kind to matchAt(words, at, options) }.maxBy { it.second }.takeIf { it.second > 0 }

/** A mensagem INTEIRA é conversa curta? "Opa" e "bom dia, tudo bem?" sim; "opa, 1", "beleza" (é um sim) e "opa, tem cera?" não. */
internal fun smallTalk(text: String): SmallTalk? {
    if (isClearYes(text)) return null
    val words = talkWords(text)
    if (words.isEmpty()) return SmallTalk.HELLO.takeIf { WAVE in text }
    var at = 0
    val found = mutableListOf<SmallTalk>()
    while (at < words.size) {
        val talk = talkAt(words, at)
        val size = talk?.second ?: matchAt(words, at, ADDRESSING)
        if (size == 0) return null
        talk?.let { found += it.first }
        at += size
    }
    // "Oi, tem alguém aí?" é presença e "obrigado, boa noite" é agradecimento: o cumprimento só vale quando é o que sobra.
    return found.minByOrNull { it == SmallTalk.HELLO }
}

/** "Opa, tudo bem? Quero a completa, valeu" vale como "Quero a completa". Número e "sim" continuam exigindo a mensagem limpa. */
internal fun withoutGreeting(text: String): String {
    val matches = WORD.findAll(text).toList()
    val words = matches.map { talkWord(it.value) }
    var from = 0
    while (from < words.size) {
        val size = talkAt(words, from)?.second ?: if (from > 0) matchAt(words, from, ADDRESSING) else 0
        if (size == 0) break
        from += size
    }
    if (from == words.size) return text
    var to = words.size
    while (to > from) {
        val size = (minOf(4, to - from) downTo 1).firstOrNull { size -> talkAt(words, to - size)?.second == size } ?: break
        to -= size
    }
    if (to == from || (from == 0 && to == words.size)) return text
    val end = if (to == words.size) text.length else matches[to - 1].range.last + 1
    val rest = text.substring(matches[from].range.first, end).trim()
    return if (menuOptionNumber(rest) != null || isClearYes(rest)) text else rest
}

/** O que o robô diz antes de repetir a pergunta. Sem emoji: serve aos quatro jeitos de falar. */
internal fun smallTalkReply(kind: SmallTalk, text: String): String = when (kind) {
    SmallTalk.HELLO -> {
        val said = talkWords(text).joinToString(" ")
        when {
            "bom dia" in said -> "Bom dia!"
            "boa tarde" in said -> "Boa tarde!"
            "boa noite" in said -> "Boa noite!"
            else -> "Olá!"
        }
    }
    SmallTalk.PRESENCE -> "Estou aqui!"
    SmallTalk.THANKS -> "Por nada!"
    SmallTalk.BYE -> "Até logo!"
}

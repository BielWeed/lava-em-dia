package com.barberflow.app.conversation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** O que é pedir para mudar um horário já marcado, e o que é pedir outro serviço, outro carro ou só perguntar. */
class PedidoDeMudancaTest {
    private val washes = listOf("Lavagem simples", "Lavagem completa", "Lavagem com cera", "Higienização interna")
    private val withSwaps = washes + listOf("Troca de óleo", "Troca de palhetas")

    private fun opens(services: List<String>, vararg texts: String) = texts.forEach { assertTrue(it, asksToChangeBooking(it, services)) }
    private fun staysOut(services: List<String>, vararg texts: String) = texts.forEach { assertFalse(it, asksToChangeBooking(it, services)) }

    @Test fun `servico com troca no nome nao e mudanca de horario`() {
        for (services in listOf(withSwaps, washes)) {
            staysOut(
                services, "quero trocar meu óleo", "troca de óleo", "trocar o óleo do carro", "quero trocar o óleo do meu carro amanhã", "troca de óleo sexta",
                "trocar o óleo pra sexta", "quero trocar meu óleo pra amanhã às 10h", "trocar a palheta hoje", "trocar as palhetas", "quero uma troca de óleo para sábado",
            )
        }
        staysOut(withSwaps, "troca", "quero trocar meu óleo e o filtro")
    }

    @Test fun `o horario da troca de oleo continua podendo mudar`() {
        opens(
            withSwaps, "quero mudar o horário da minha troca de óleo", "trocar o horário da troca de óleo", "mudar minha troca de óleo pra sexta", "remarcar a troca de óleo",
            "cancelar a troca de óleo",
        )
    }

    @Test fun `trocar o carro ou a placa nao e mudanca de horario`() {
        staysOut(
            washes, "trocar de carro", "quero trocar o carro", "trocar meu carro", "quero trocar meu carro por outro", "trocar o carro para uma hilux", "mudar a placa",
            "mudar a placa pra ABC1D23", "mudar a placa do carro", "mudar meu nome", "mudar o endereço", "trocar de carro hoje", "vou trocar de carro amanhã",
        )
        opens(washes, "mudar o Corolla pra sexta", "quero mudar meu carro para amanhã", "quero trocar o horário da Hilux")
    }

    @Test fun `os jeitos comuns de pedir outro horario`() {
        opens(
            washes, "quero mudar o horário da minha lavagem", "Quero mudar meu horário", "mudar o horário", "muda meu horário por favor", "posso trocar de horário?",
            "trocar minha lavagem pra sexta", "trocar a minha lavagem de amanhã para sábado", "queria mudar minha lavagem para as 16h", "mudar minha lavagem pra outro dia",
            "trocar minha lavagem pra mais tarde", "trocar meu horário por outro", "mudar a data da lavagem", "alterar meu agendamento", "mudar a lavagem de amanhã",
            "quero passar minha lavagem pra sexta", "passar o meu horário para 15:30", "passa minha higienização pra semana que vem", "quero mudar para sexta", "mudar",
            "adiar", "quero adiar minha lavagem", "preciso adiar a lavagem pra sexta", "quero antecipar", "remarcar minha lavagem", "quero reagendar", "reagende por favor",
            "mudar minha lavagem para 15/10", "mudar minha lavagem pras 16", "quero mudar pras 10h", "quero mudar só o horário da minha lavagem", "muda aí meu horário",
            "troque meu horário", "mude meu horário", "altere meu horário", "muda pra mim o horário", "quero mudar pro dia 20", "tem como mudar?", "tem como trocar pra mais cedo?",
            "não vou conseguir ir amanhã, posso mudar meu horário?", "preciso remarcar minha lavagem pq não vou poder ir", "quero mudar meu horário porque não vou conseguir ir amanhã",
            "Bom dia, tudo bem? Queria remarcar meu horário de amanhã, surgiu um imprevisto", "hoje não dá quero remarcar", "não, quero mudar o horário",
            "não quero cancelar quero mudar o horário", "mudar a busca pra 10h", "quero mudar a entrega", "mudar a higienização pra sexta",
        )
    }

    @Test fun `outro servico, pergunta ou recusa nao abrem a lista`() {
        staysOut(
            washes, "quero trocar a lavagem simples pela completa", "trocar minha lavagem por completa", "mudar minha lavagem pra completa", "quero mudar a lavagem",
            "me passa o horário", "me passa os horários pra sexta", "quero passar cera", "quero passar cera na minha hilux pra sexta", "vou passar aí pra fazer minha lavagem sexta",
            "muda pra 2", "troca para o 3", "o valor da lavagem muda dependendo do dia?", "o preço muda no sábado?", "muda o horário de funcionamento no natal?",
            "me passa o valor da minha lavagem pra sexta", "não quero mais mudar meu horário", "não quero remarcar minha lavagem", "mudar meu horário não", "não precisa mudar o horário",
            "nunca muda o horário", "não cancela não", "não quero cancelar", "quero lavar o carro", "lavagem", "oi", "",
        )
    }

    @Test fun `de um dia ou hora para outro e mudanca`() {
        opens(
            washes, "mudar de quinta pra sexta", "trocar quinta pra sexta", "mudar da quinta para a sexta", "trocar das 10h para as 11h", "mudar das 10h pras 15h",
            "mudar a lavagem da hilux", "quero mudar a lavagem marcada", "mudar a lavagem que marquei", "mudar a lavagem agendada",
        )
        staysOut(washes, "quero mudar a lavagem", "mudar a lavagem da hilux pela completa", "trocar a lavagem marcada por completa")
    }

    @Test fun `trocar uma peca que aparece em outro servico nao e mudanca`() {
        val shop = washes + listOf("Óleo e filtro", "Pretinho nos pneus", "Polimento de farol")
        staysOut(shop, "quero trocar meu óleo", "quero trocar meu pneu", "quero trocar meu farol", "troca meu óleo por favor")
        opens(shop, "trocar meu polimento pra sexta", "quero mudar minha higienização")
    }

    @Test fun `trocar um dia ou uma hora por outro e mudanca`() {
        opens(
            washes, "trocar quinta por sexta", "quero trocar quinta por sexta", "posso trocar a quinta pela sexta?", "trocar 10h por 11h", "trocar as 10h pelas 11h",
            "trocar minha lavagem de quinta por sexta", "trocar hoje por amanhã", "trocar as 10 horas por 15:30", "mudar 10 e meia pra 11h",
            "mudar 2 da tarde pra 16h", "trocar 15/10 por 16/10", "mudar 15:30 pra 16:30",
        )
        staysOut(
            washes, "trocar a lavagem de sexta pela completa", "trocar o carro por uma moto", "trocar de carro por hoje", "trocar o óleo por sexta",
            "trocar a simples pela completa",
        )
    }

    @Test fun `quantidade de pecas nao e hora`() {
        val shop = washes + listOf("Óleo e filtro", "Pretinho nos pneus", "Polimento de farol")
        for (services in listOf(washes, withSwaps, shop)) {
            staysOut(
                services, "trocar 2 palhetas pra sexta", "quero trocar as 2 palhetas pra amanhã", "trocar os 4 pneus pra amanhã", "trocar 4 pneus pra sexta às 10h",
                "trocar 2 palhetas por sexta", "trocar 2 palhetas",
            )
            opens(
                services, "mudar 2 lavagens pra sexta", "trocar as 2 lavagens pra sexta", "mudar os 2 carros pra sexta", "mudar 2 higienizações pra sexta",
                "trocar 10 pra 11h",
            )
        }
    }

    @Test fun `o destino dito como se fala tambem e hora`() {
        for (text in listOf(
            "quero mudar pra 4 da tarde", "muda pra 9 da manhã", "mudar minha lavagem pra 4 da tarde", "passar minha lavagem pra 4 da tarde", "pode mudar pra 10 e meia?",
            "mudar minha lavagem pro meio dia", "mudar minha lavagem pro meio-dia", "mudar das 2 da tarde pra 4 da tarde", "trocar 2 da tarde por 4 da tarde",
        )) opens(washes, text)
        staysOut(washes + "Troca de óleo", "muda pra 2", "troca para o 3", "muda pra 2 de óleo", "trocar os 2 pneus pra 4 da tarde", "trocar o óleo pra 4 da tarde", "muda pra 2 e 3")
    }
}

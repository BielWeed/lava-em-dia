package com.barberflow.app.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarWashTest {
    private fun known(text: String): Car {
        val reading = readCar(text)
        assertTrue("$text -> $reading", reading is CarReading.Known)
        return (reading as CarReading.Known).car
    }

    @Test fun `modelos comuns acham o tamanho e guardam a cor`() {
        listOf(
            Triple("hb20 branco", "HB20 branco", CarSize.HATCH),
            Triple("HB 20", "HB20", CarSize.HATCH),
            Triple("hb20s prata", "HB20S prata", CarSize.SEDAN),
            Triple("o meu é um onix preto", "Onix preto", CarSize.HATCH),
            Triple("onix plus", "Onix Plus", CarSize.SEDAN),
            Triple("Corolla Cross", "Corolla Cross", CarSize.SUV),
            Triple("corolla", "Corolla", CarSize.SEDAN),
            Triple("HR-V vermelha", "HR-V vermelha", CarSize.SUV),
            Triple("hrv", "HR-V", CarSize.SUV),
            Triple("t cross", "T-Cross", CarSize.SUV),
            Triple("quero lavar minha hilux", "Hilux", CarSize.CAMINHONETE),
            Triple("s 10", "S10", CarSize.CAMINHONETE),
            Triple("cg 160", "CG 160", CarSize.MOTO),
            Triple("biz", "Biz", CarSize.MOTO),
            Triple("moto", "Moto", CarSize.MOTO),
            Triple("honda biz vermelha", "Honda Biz vermelha", CarSize.MOTO),
            Triple("uma caminhonete", "Caminhonete", CarSize.CAMINHONETE),
            Triple("pick up", "Caminhonete", CarSize.CAMINHONETE),
            Triple("suv", "SUV", CarSize.SUV),
            Triple("sedã prata", "Sedã prata", CarSize.SEDAN),
            Triple("gol 1.0", "Gol", CarSize.HATCH),
            Triple("vw gol", "VW Gol", CarSize.HATCH),
            Triple("ix35", "ix35", CarSize.SUV),
            Triple("peugeot 2008", "Peugeot 2008", CarSize.SUV),
            Triple("vocês lavam hilux?", "Hilux", CarSize.CAMINHONETE),
        ).forEach { (text, label, size) -> assertEquals(text, Car(label, size), known(text)) }
    }

    @Test fun `numero depois do modelo e o ano`() {
        assertEquals(Car("Gol 2008", CarSize.HATCH), known("gol 2008"))
        assertEquals(Car("Corolla 2008", CarSize.SEDAN), known("corolla 2008"))
    }

    @Test fun `tamanho escrito vence o modelo`() {
        assertEquals(CarSize.SEDAN, known("fiesta sedan").size)
        assertEquals(CarSize.HATCH, known("corsa hatch preto").size)
    }

    @Test fun `dois carros dois tamanhos ou recusa nunca escolhem`() {
        listOf(
            "onix ou hilux", "onix e hilux", "hatch ou sedan", "suv caminhonete", "não é hilux", "nem onix", "onix ou hb20", "👎 onix",
            "", "sim", "ok", "obrigado", "quanto custa", "completa", "lavagem completa", "carro", "meu carro", "branco", "grande", "bom dia",
            "hoje", "10", "tanto faz", "1.5", "não sei",
        ).forEach { assertEquals(it, CarReading.Unclear, readCar(it)) }
    }

    @Test fun `modelo desconhecido ou de dois tamanhos pergunta o tamanho`() {
        listOf("corsa" to "Corsa", "city prata" to "City prata", "fiat xpto" to "Fiat Xpto", "lifan 320" to "Lifan 320", "kombi" to "Kombi")
            .forEach { (text, label) -> assertEquals(text, CarReading.NeedsSize(label), readCar(text)) }
    }

    /** Todo modelo da lista: com cor, com "meu", em maiúsculas e com hífen trocado por espaço, o tamanho é o mesmo. */
    @Test fun `o jeito de escrever nao muda o tamanho`() {
        val models = listOf(
            "onix", "hb20", "gol", "argo", "kwid", "civic", "voyage", "onix plus", "grand siena", "hr-v", "cr-v", "t-cross", "tiggo 7",
            "corolla cross", "strada", "l200 triton", "f250", "ranger", "cg 150", "mt-07", "pop 110",
        )
        for (model in models) {
            val size = known(model).size
            for (text in listOf("$model branco", "meu $model", "MEU ${model.uppercase()}", model.replace('-', ' '), model.replace(" ", ""), "é um $model preto por favor", "$model!")) {
                assertEquals(text, size, known(text).size)
            }
            for (other in models) {
                if (other != model && !other.startsWith(model) && !model.startsWith(other)) {
                    assertEquals("$model ou $other", CarReading.Unclear, readCar("$model ou $other"))
                    assertEquals("$model e $other", CarReading.Unclear, readCar("$model e $other"))
                }
            }
        }
    }

    @Test fun `etiqueta nunca passa do limite nem leva a conversa junto`() {
        val label = known("oi boa tarde eu queria lavar meu hb20 branco que esta parado na garagem do vizinho desde ontem cedo").label
        assertEquals("HB20 branco", label)
        assertTrue(known("chevrolet onix plus premier turbo 2023").label.length <= MAX_CAR_LABEL_LENGTH)
    }

    @Test fun `titulo mostra o tamanho uma vez so`() {
        assertEquals("HB20 branco (hatch)", Car("HB20 branco", CarSize.HATCH).title())
        assertEquals("Compass (SUV)", Car("Compass", CarSize.SUV).title())
        assertEquals("Hatch", Car("Hatch", CarSize.HATCH).title())
        assertEquals("Moto", Car("Moto", CarSize.MOTO).title())
    }

    @Test fun `resposta a pergunta do nome`() {
        listOf("onix", "Onix preto", "hb20", "minha hilux", "moto", "lavagem completa", "quero lavar").forEach { assertEquals(it, null, parseClientName(it)) }
        listOf("Santana", "João Santana", "Mercedes", "Maria", "José da Silva", "Logan", "Rosa Santana", "Clara Santana", "Rosa Bravo").forEach { assertTrue(it, parseClientName(it) != null) }
        assertFalse(isOnlyACar("Carlos"))
    }

    @Test fun `tempo do jeito do balcao`() {
        assertEquals("45 min", formatWashDuration(45))
        assertEquals("1h", formatWashDuration(60))
        assertEquals("1h10", formatWashDuration(70))
        assertEquals("2h05", formatWashDuration(125))
    }

    @Test fun `dois veiculos na mesma frase nunca viram um`() {
        listOf(
            "corolla e moto", "Quero lavar meu Corolla e minha moto", "hilux e um hatch", "duas hilux", "tenho duas Hilux pra lavar", "2 hilux", "fiesta e uma moto",
            "duas motos",
        ).forEach { assertEquals(it, CarReading.Unclear, readCar(it)) }
        assertEquals(CarSize.SEDAN, known("onix sedan").size)
        assertEquals(CarSize.SEDAN, known("onix preto sedan").size)
        assertEquals(CarSize.CAMINHONETE, known("hilux duas portas").size)
    }

    @Test fun `hora nao gruda no carro e a placa fica inteira`() {
        listOf("minha hilux amanhã 9h", "hilux hoje 14h", "hilux 10h30", "hilux 9hs", "hilux às 9horas").forEach { assertEquals(it, "Hilux", known(it).label) }
        listOf("hilux placa ABC-1D23", "hilux placa ABC 1D23", "hilux abc1d23", "hilux ABC 1D23").forEach { assertEquals(it, "Hilux ABC1D23", known(it).label) }
        listOf("gol ABC-1234", "gol placa abc 1234").forEach { assertEquals(it, "Gol ABC1234", known(it).label) }
        assertEquals("Gol 2015", known("gol-2015").label)
        assertEquals("Gol 2015", known("gol ano 2015").label)
        assertEquals("Hilux", known("hilux das 1h30").label)
    }

    @Test fun `nome composto e um veiculo so`() {
        listOf("cg titan 160", "CG 160 Fan", "cg fan", "YBR Factor 125", "XTZ Lander", "cg 150 titan").forEach { assertEquals(it, CarSize.MOTO, known(it).size) }
        assertEquals("CG Titan 160 preta", known("cg titan 160 preta").label)
        listOf("C3 Picasso", "C4 Picasso").forEach { assertEquals(it, CarReading.NeedsSize(it), readCar(it)) }
        listOf("onix, hb20", "onix e hb20", "cg e biz").forEach { assertEquals(it, CarReading.Unclear, readCar(it)) }
    }

    @Test fun `pergunta e desistencia nao viram carro`() {
        listOf("demora?", "demora", "dá pra esperar?", "deixa pra lá", "um momento", "tá pronto?", "tem estacionamento?").forEach { assertEquals(it, CarReading.Unclear, readCar(it)) }
        assertEquals("HB20", known("lava hb20?").label)
    }

    @Test fun `numero do modelo e versao nao contam como outro carro`() {
        listOf("onix premier sedan", "hb20 comfort sedan", "mazda 3 sedan", "bmw serie 3 sedan").forEach { assertEquals(it, CarSize.SEDAN, known(it).size) }
        listOf("tenho 2 hilux", "quero lavar 2 hilux", "hilux e hatch").forEach { assertEquals(it, CarReading.Unclear, readCar(it)) }
    }
}

# Lava em Dia

Aplicativo Android para lava-jato: o robô responde os clientes no WhatsApp Business, mostra os serviços e preços, marca o
horário sozinho, e o dono acompanha a agenda no celular. Sem servidor e sem internet para a agenda.

Nasceu do Barber Flow 0.5.94 (commit `2022ca03`). O nome "Lava em Dia" é provisório.

## O que é diferente do Barber Flow

| No Barber Flow | Aqui |
| --- | --- |
| Serviço com um preço | Serviço com preço e tempo para cada tamanho: Hatch, Sedã, SUV, Caminhonete e Moto |
| O cliente escolhe o barbeiro | Ninguém escolhe: o app usa a primeira vaga livre ("Carros ao mesmo tempo") |
| Só o nome do cliente | O robô também pergunta o carro e lembra dele na próxima vez |
| Só com hora marcada | Dá para ligar "Só por ordem de chegada": o robô informa preço e horário, sem marcar |

Por dentro, cada vaga é um registro de `professionals` com id `vaga-N`, e todas têm sempre a mesma jornada e as mesmas folgas
(`data/PatioStore.kt`). Cada tamanho é uma linha de `services` com `carSize`. O pacote do código continua `com.barberflow.app`;
o que identifica o aplicativo é o `applicationId` `com.lavaemdia.app`.

## Onde fica cada coisa

| Pasta | O que tem |
| --- | --- |
| `android-app/` | O aplicativo |
| `licensing-core/`, `license-tool/` | Código de ativação (geração no PC do dono) |
| `docs/desenho/` | O desenho das telas e da conversa |

Arquivos próprios do lava-jato: `conversation/CarWash.kt` (carro e tamanhos), `data/PatioStore.kt` (vagas e preços),
`agenda/Vagas.kt` e `agenda/CarReady.kt` (agenda e aviso de pronto), `screens/LavaJatoScreen.kt` (aba Lava-jato).

## Montar e testar

Precisa de JDK 17 e do Android SDK.

```powershell
.\gradlew.bat --no-daemon :android-app:assembleDebug
```

```powershell
.\gradlew.bat --no-daemon :android-app:testDebugUnitTest
```

No Windows, os testes precisam de pasta temporária curta: `$env:JAVA_TOOL_OPTIONS = '-Djava.io.tmpdir=C:\rt'`.

## Chaves e publicação

As chaves moram fora deste repositório, no computador do dono: a de ativação em `Documents\LavaEmDia-Licencas`, e as de assinatura
do APK e de atualização em `Documents\LavaEmDia-Release`. Aqui ficam só as partes públicas. O APK de venda é assinado nesse
computador, nunca no GitHub. O passo a passo está em [docs/PUBLICAR-VERSAO.md](docs/PUBLICAR-VERSAO.md).

A política de privacidade é [docs/index.html](docs/index.html).

`modelos/` tem um lava-jato de exemplo, com clientes inventados, para restaurar no aplicativo e experimentar.

O robô ainda não foi testado num WhatsApp Business de verdade.

Chave, senha e dado de cliente nunca entram neste repositório.

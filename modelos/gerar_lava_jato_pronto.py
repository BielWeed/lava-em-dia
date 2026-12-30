"""Gera lava-jato-pronto.json: um lava-jato INVENTADO que parece já estar em uso, para testar o aplicativo.

Uso: python modelos/gerar_lava_jato_pronto.py [AAAA-MM-DD]   (a data é o "hoje" do exemplo; sem ela, a data do computador)
O histórico começa 6 semanas antes e a agenda vai até 31 dias depois. Mesma data, mesmo arquivo.
"""
import json, random, sys, uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

HOJE = date.fromisoformat(sys.argv[1]) if len(sys.argv) > 1 else date.today()
FUSO = timezone(timedelta(hours=-3))  # Brasília, sem horário de verão
SORTE = random.Random(20261230)
BASE = uuid.UUID("6f1d2c3b-4a59-4e68-8777-a6b5c4d3e2f1")
novo_id = lambda texto: str(uuid.uuid5(BASE, texto))
ms = lambda dia, minuto: int((datetime(dia.year, dia.month, dia.day, tzinfo=FUSO) + timedelta(minutes=minuto)).timestamp() * 1000)

TAMANHOS = ["HATCH", "SEDAN", "SUV", "CAMINHONETE", "MOTO"]
SERVICOS = {  # nome: [(preço em centavos, minutos) por tamanho]
    "Lavagem simples": [(4000, 40), (4500, 45), (5500, 50), (6500, 60), (2500, 30)],
    "Lavagem completa": [(7000, 70), (7500, 75), (9000, 90), (10000, 105), (4000, 45)],
    "Lavagem com cera": [(9000, 90), (10000, 100), (12000, 120), (14000, 135)],
    "Higienização interna": [(25000, 240), (28000, 240), (32000, 270), (35000, 300)],
}
servicos = [
    dict(id=novo_id(f"{nome}/{t}"), name=nome, durationMinutes=minutos, priceCents=preco, active=1, carSize=t)
    for nome, linhas in SERVICOS.items() for t, (preco, minutos) in zip(TAMANHOS, linhas)
]
servico = {(s["name"], s["carSize"]): s for s in servicos}

# Sobrenome "Exemplo" em todos e DDD 00, que não existe: nenhum telefone pode ser de alguém.
CARROS = """Ana|HB20 branco|HATCH;Bruno|Onix prata|HATCH;Carla|Gol vermelho|HATCH;Daniel|Argo cinza|HATCH;Elisa|Kwid laranja|HATCH
Fábio|Polo azul|HATCH;Gisele|Mobi branco|HATCH;Hugo|Corolla preto|SEDAN;Irene|Civic cinza|SEDAN;Jonas|Voyage prata|SEDAN
Kátia|Virtus branco|SEDAN;Lucas|Onix Plus azul|SEDAN;Marta|Compass branco|SUV;Nelson|Creta prata|SUV;Olívia|T-Cross cinza|SUV
Paulo|Renegade verde|SUV;Queila|Kicks vermelho|SUV;Rafael|Strada branca|CAMINHONETE;Sônia|Toro vermelha|CAMINHONETE
Tiago|Hilux prata|CAMINHONETE;Úrsula|S10 preta|CAMINHONETE;Vítor|CG 160 preta|MOTO;Wilma|Biz vermelha|MOTO;Yago|Fazer azul|MOTO"""
clientes, carros = [], []
for n, item in enumerate(CARROS.replace("\n", ";").split(";"), 1):
    nome, carro, tamanho = item.split("|")
    clientes.append(dict(id=novo_id(f"cliente/{n}"), name=f"{nome} Exemplo", phone=f"(00) 90000-00{n:02d}", source=None, nameConfirmed=1))
    carros.append((clientes[-1]["id"], carro, tamanho))

VAGAS = ["vaga-1", "vaga-2"]
fecha = lambda dia: 14 * 60 if dia.isoweekday() == 6 else 18 * 60
horas = [
    dict(id=f"{v}:{d}:480", professionalId=v, dayOfWeek=d, startMinute=480, endMinute=840 if d == 6 else 1080)
    for v in VAGAS for d in range(1, 7)
]
feriados = {(12, 25), (1, 1)}

folgas, marcacoes = [], []
dia = HOJE - timedelta(days=42)
while dia <= HOJE + timedelta(days=31):
    if (dia.month, dia.day) in feriados:
        for v in VAGAS:
            folgas.append(dict(id=f"{v}:feriado-{dia}", professionalId=v, startsAtEpochMs=ms(dia, 0),
                               endsAtEpochMs=ms(dia + timedelta(days=1), 0), reason="Feriado"))
    elif dia.isoweekday() != 7:
        usados = set()
        for v in VAGAS:
            minuto = 480 + SORTE.choice([0, 0, 30, 60])
            while True:
                cliente, carro, tamanho = SORTE.choice([c for c in carros if c[0] not in usados])
                nome = SORTE.choices(["Lavagem simples", "Lavagem completa", "Lavagem com cera", "Higienização interna"], [46, 36, 14, 4])[0]
                s = servico.get((nome, tamanho)) or servico[("Lavagem simples", tamanho)]
                fim = minuto + s["durationMinutes"]
                if fim > fecha(dia):
                    break
                usados.add(cliente)
                cancelada = SORTE.random() < 0.1
                marcacoes.append(dict(
                    id=novo_id(f"{dia}/{v}/{minuto}"), clientId=cliente, professionalId=v, serviceId=s["id"],
                    startsAtEpochMs=ms(dia, minuto), endsAtEpochMs=ms(dia, fim),
                    status="CANCELLED" if cancelada else "CONFIRMED", priceCents=s["priceCents"], car=carro))
                # Sempre sobra horário livre; mais para a frente a agenda ainda está enchendo.
                folga = [60, 90, 120, 180] if dia <= HOJE + timedelta(days=14) else [120, 180, 240]
                minuto = (fim + SORTE.choice(folga) + 9) // 10 * 10
    dia += timedelta(days=1)

tabelas = {nome: [] for nome in [
    "services", "professionals", "clients", "working_hours", "time_blocks", "appointments", "bot_settings", "conversation_sessions",
    "outbox", "messaging_bindings", "conversation_preferences", "conversation_metrics", "reminders", "local_audit_events",
    "conversation_menus", "message_templates"]}
tabelas.update(
    services=servicos, clients=clientes, working_hours=horas, time_blocks=folgas, appointments=marcacoes,
    professionals=[dict(id=v, name=f"Vaga {n}", active=1) for n, v in enumerate(VAGAS, 1)],
    bot_settings=[dict(singleton=1, paused=1, timezone="America/Sao_Paulo")],
    # \u2063 é a marca que o aplicativo põe antes do nome do negócio (encodeBusinessName).
    conversation_preferences=[dict(
        singleton=1, timeoutMinutes=30, greeting="Olá!", invalidInput="Não entendi.", metricsConsent=0, menusOnly=0, stylePresetId="PADRAO",
        styleEmojis=1, styleFormal=0, styleConcise=0, frameStyle="NENHUMA", frameTitle="\u2063Lava-jato Exemplo", paymentMode="BARBEARIA",
        pixKey="", walkInOnly=0)])
copia = dict(application="Lava em Dia", databaseVersion=18, exportedAt=f"{HOJE}T03:00:00Z", tables=tabelas, ownerMarks=[])
destino = Path(__file__).with_name("lava-jato-pronto.json")
destino.write_text(json.dumps(copia, ensure_ascii=False, separators=(",", ":")), encoding="utf-8", newline="")

feitas = [m for m in marcacoes if m["status"] == "CONFIRMED" and m["endsAtEpochMs"] <= ms(HOJE, 0)]
print(f"{destino.name}: {len(clientes)} clientes, {len(feitas)} lavagens feitas (R$ {sum(m['priceCents'] for m in feitas) / 100:.2f}), "
      f"{sum(m['status'] == 'CANCELLED' for m in marcacoes)} canceladas, "
      f"{sum(m['status'] == 'CONFIRMED' for m in marcacoes) - len(feitas)} marcadas de {HOJE} a {HOJE + timedelta(days=31)}")

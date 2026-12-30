# Gera o desenho das telas do Lava em Dia para o FigCraft: python -X utf8 desenho.py saida.json
import json,sys
from base_tela import *
T=[]
H=780
def tela(nome):
    q=Tela(nome,len(T)*400,1.0,H); T.append(q); return q
def abas(q,i):
    q.aba=i; q.ret(0,H-64,360,64,"#FFFFFF",BD)
    for k,a in enumerate(ABAS): q.txt(k*90,H-42,a,12,700 if k==i else 400,VD if k==i else CZ,90,"CENTER")
def zap(nome,falas):
    q=tela(nome); q.ret(0,0,360,H,"#EFE7DE"); q.ret(0,0,360,64,"#0B5C50"); q.ret(14,14,36,36,"#D7E9E5",None,18)
    q.txt(14,22,"LJ",13,700,"#0B5C50",36,"CENTER"); q.txt(60,13,"Lava-Jato do Zé",16,700,"#FFFFFF"); q.txt(60,35,"conta comercial",12,400,"#CFE5E0")
    y=68
    for quem,texto in falas:
        t=13; lh=round(t*1.38); linhas=[]
        for l in texto.split("\n"): linhas+=quebra(l,t,400,250) if l else [""]
        w=min(274,max(larg(l,t,700) for l in linhas if l)+24); h=len(linhas)*lh+14; x=360-w-10 if quem=="c" else 10
        q.ret(x,y,w,h,"#D9FDD3" if quem=="c" else "#FFFFFF",None,10)
        for i,l in enumerate(linhas):
            b=l.startswith("*"); 
            if l: q.txt(x+12,y+7+i*lh,l.strip("*"),t,700 if b else 400,TX,260)
        y+=h+4
    print(nome,"termina em",y,"de",H,"PASSOU" if y>H else ""); return q
zap("1 Conversa: marcar",[
 ("c","Boa tarde"),
 ("r","*Olá! Aqui é o Lava-Jato do Zé.*\n1. Marcar lavagem\n2. Ver, mudar ou cancelar\n3. Falar com o lava-jato"),
 ("c","1"),
 ("r","*Qual é o seu carro?*\nEscreva o modelo (ex.: Onix) ou o número:\n1. Hatch\n2. Sedã\n3. SUV\n4. Caminhonete\n5. Moto"),
 ("c","hb20 branco"),
 ("r","*HB20 branco (hatch). O que vamos fazer?*\n1. Lavagem simples, R$ 40, 40 min\n2. Lavagem completa, R$ 70, 1h10\n3. Lavagem com cera, R$ 90, 1h30\nResponda o número ou escreva o nome."),
 ("c","completa"),
 ("r","*Qual dia?*\n1. Hoje\n2. Amanhã, quinta\n3. Sexta, 08/01"),
 ("c","2")])
zap("2 Conversa: confirmar",[
 ("r","*Que horas?*\n1. 08:00\n2. 09:10\n3. 10:20\n4. 13:00"),
 ("c","2"),
 ("r","*Confira antes de confirmar:*\nCarro: HB20 branco (hatch)\nServiço: Lavagem completa\nDia: quinta, 07/01, às 09:10\nValor: R$ 70\n1. Confirmar\n2. Corrigir"),
 ("c","sim"),
 ("r","*Lavagem marcada!*\nHB20 branco, quinta, 07/01, às 09:10.\nPara mudar ou cancelar, é só escrever aqui."),
 ("c","quero remarcar"),
 ("r","*Lavagem completa, quinta às 09:10*\n1. Mudar o horário\n2. Cancelar"),
 ("c","2"),
 ("r","*Cancelar a lavagem de quinta, 09:10?*\n1. Sim, cancelar\n2. Voltar"),
 ("c","1"),
 ("r","*Cancelada.*\nQuando quiser, é só chamar.")])
def carro(q,hora,nome,carro,serv,preco,botao=None,agora=False):
    y=q.y; h=118 if botao else 82
    q.ret(24,y,312,h,"#FFFFFF",VD if agora else BD,16); q.txt(40,y+14,hora,18,700,VD if agora else TX,60)
    q.txt(104,y+12,carro,16,700,TX,216); q.txt(104,y+34,nome+", "+serv,13,400,CZ,216); q.txt(104,y+53,preco,13,500,TX,216)
    if botao: q.ret(104,y+76,216,32,VC,None,10); q.txt(104,y+83,botao,13,700,VD,216,"CENTER")
    q.y+=h+10
a=tela("3 Hoje"); a.topo("Hoje",False); a.txt(24,a.y-6,"Quinta, 7 de janeiro",13,400,CZ); a.y+=20
a.ret(24,a.y,312,48,"#DFF0E6",None,14); a.txt(40,a.y+14,"Robô respondendo no WhatsApp",14,500,"#1E6B47"); a.y+=60
a.ret(24,a.y,312,78,"#12323D",None,16)
for x,n,r in((40,"6","carros hoje"),(142,"2","já prontos"),(244,"R$ 430","previsto")): a.txt(x,a.y+14,n,22,700,"#FFFFFF",90); a.txt(x,a.y+48,r,12,400,"#B9D3DC",90)
a.y+=90; a.rot("AGORA E EM SEGUIDA")
carro(a,"09:10","Marcos","HB20 branco","completa","R$ 70","Avisar que está pronto",True)
carro(a,"10:20","Juliana","Compass","simples","R$ 55")
carro(a,"13:00","Paulo","Hilux","completa","R$ 100")
abas(a,0)
b=tela("4 Agenda"); b.topo("Agenda",False)
for i,(d,n) in enumerate((("Q","6"),("Q","7"),("S","8"),("S","9"),("S","11"))):
    x=24+i*63; s=i==1; b.ret(x,b.y,56,56,VD if s else "#FFFFFF",None if s else BD,12); b.txt(x,b.y+8,d,12,500,"#FFFFFF" if s else CZ,56,"CENTER"); b.txt(x,b.y+27,n,16,700,"#FFFFFF" if s else TX,56,"CENTER")
b.y+=70
for h,ls in (("09:10",["HB20 branco, Marcos","Fox, Renata"]),("10:20",["Compass, Juliana"]),("13:00",["Hilux, Paulo"])):
    n=2; b.txt(24,b.y+14,h,14,700,VD,54)
    for k in range(n):
        yy=b.y+k*50
        if k<len(ls): b.ret(84,yy,252,44,"#FFFFFF",BD,12); b.txt(98,yy+12,ls[k],15,500,TX,226)
        else: b.ret(84,yy,252,44,FU,CT,12); b.txt(98,yy+12,"1 vaga livre",14,400,CZ,130); b.txt(230,yy+12,"+ Marcar",14,700,VD,92,"RIGHT")
    b.y+=n*50+12
b.ret(150,H-134,186,52,VD,None,16); b.txt(150,H-119,"+ Marcar carro",15,700,"#FFFFFF",186,"CENTER"); abas(b,1)
c=tela("5 Meu lava-jato"); c.topo("Lava-jato",False); c.rot("SERVIÇOS E PREÇOS")
c.grupo([("Lavagem simples","De R$ 25 a R$ 65"),("Lavagem completa","De R$ 35 a R$ 100"),("Lavagem com cera","De R$ 90 a R$ 120")]); c.mais("+ Novo serviço"); c.rot("ATENDIMENTO")
y=c.y; c.ret(24,y,312,92,"#FFFFFF",BD,16); c.txt(40,y+12,"Carros ao mesmo tempo",16,500,TX,170); c.txt(40,y+54,"Quantos o robô pode marcar",13,400,CZ,180)
for bx,s in((222,"−"),(292,"+")): c.ret(bx,y+26,36,36,"#FFFFFF",CT,18); c.txt(bx,y+31,s,17,500,TX,36,"CENTER")
c.txt(258,y+32,"2",17,700,TX,34,"CENTER"); c.y+=102
c.grupo([("Dias e horários","Seg a sáb, 8h às 18h"),("Só por ordem de chegada","O robô informa preço e horário, sem marcar","des")]); abas(c,3)
d=tela("6 Um serviço"); d.topo("Lavagem completa"); d.campo("Nome","Lavagem completa"); d.rot("PREÇO E TEMPO POR TAMANHO")
for n,p,m in (("Hatch","R$ 70","1h10"),("Sedã","R$ 75","1h15"),("SUV","R$ 85","1h30"),("Caminhonete","R$ 100","1h45"),("Moto","Não faço","")):
    f=p=="Não faço"; d.txt(24,d.y+14,n,15,500,TX,104); d.ret(132,d.y,110,48,"#FFFFFF",CT,12); d.txt(144,d.y+14,p,15,400,CZ if f else TX,92); d.ret(250,d.y,86,48,"#FFFFFF",CT,12); d.txt(262,d.y+14,m or "-",15,400,CZ if f else TX,66); d.y+=56
d.txt(24,d.y+2,"Deixe o preço vazio no tamanho que você não atende.",13,400,CZ); d.botao("Salvar")
json.dump(dict(name="Lava em Dia",schemaVersion=0,document=dict(id="0:0",name="Document",type="DOCUMENT",children=[dict(id="0:1",name="Telas",type="CANVAS",backgroundColor=cor("#CBD5D9"),children=[q.no() for q in T])]),components={},styles={}),open(sys.argv[1],"w",encoding="utf-8"),ensure_ascii=False)

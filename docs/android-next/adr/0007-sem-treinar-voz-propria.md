# ADR 0007 — Não treinar voz enquanto uma pronta ganhar

**Data:** 24/12/2026 · **Situação:** proposto · **Tarefas:** V05-07, V05-32 a V05-35

## Contexto

O plano prevê ensinar ao Pocket TTS um jeito mais falado, se faltar voz boa pronta. O dono do produto pediu,
desde o começo, vozes prontas.

O que se sabe hoje, só pela nota de uma rede ([V05-07](../evidence/V05-07.md)): o Phonon ganha do app nos
papéis comparados, e consertar a gravação de referência do Pocket baixou os erros de palavra de 5,8% para
1,1%, sem treinar nada. E treinar pede uma placa de pelo menos 16 GB, centenas de horas de áudio e gravações
de conversa com licença limpa, que não achamos ([V05-32](../evidence/V05-32.md)).

## Decisão

- Usar vozes prontas, com licença que permita redistribuir, e consertar o que está mal ligado antes de pensar
  em treino.
- Não gastar placa, aluguel de máquina nem tempo com voz própria na 0.5. As V05-34 e V05-35 ficam abertas, sem
  execução.
- O treino volta à mesa só se três coisas forem verdade: ouvintes rejeitarem as vozes prontas para uma pessoa
  do elenco; houver dados que passem na ficha da V05-32; e o dono autorizar o custo.

## Alternativas

- *Treinar já, por garantia.* Custo certo, ganho incerto, e mais um modelo para manter.
- *Copiar a voz de alguém.* Fora de questão.

## Consequências

- Irlanda, Escócia, norte da Inglaterra e Índia continuam no motor de hoje até aparecer voz pronta com esses
  sotaques.
- Os ouvidos do app continuam podendo ser treinados: eles julgam sons, não imitam ninguém.

## Como voltar atrás

Reabrir as V05-33 e V05-34 com a ficha de dados pronta.

# ADR 0005 — A boca segue o som que se ouve, não o que foi entregue

**Data:** 24/12/2026 · **Situação:** proposto; implementado, sem medida em celular · **Tarefas:** V05-28, V05-29, V05-30

## Contexto

A boca era escolhida pela posição do tocador, em degraus de 20 ms. Essa posição diz quanto som o sistema
**pegou**. Até sair do alto-falante passam alguns centésimos de segundo, e mais com fone sem fio. A 30 quadros
por segundo, um “p” rápido podia cair entre dois quadros.

## Decisão

- `PlayClock` guarda qual amostra está sendo ouvida. O sistema responde de vez em quando
  (`AudioTrack.getTimestamp`); no meio o relógio anda sozinho. Nunca volta atrás e nunca passa do que foi
  entregue.
- Enquanto o sistema não responde, vale o último atraso medido nesta saída (0,05 s no começo).
- `LipTrack` dá a boca entre duas posições. Se os lábios se fecharam desde o quadro anterior, mostra-os
  fechados.
- Boca, cabeça e olhos têm velocidade máxima. O que acontece na conversa entra numa fila, e só quem desenha
  mexe no rosto.
- Os quadros são pedidos no compasso da tela, 30 por segundo. O diário registra a regularidade deles.

## Alternativas

- *Atraso fixo no código.* Errado em qualquer outro aparelho ou fone.
- *60 quadros por segundo.* O dobro de trabalho num celular que já ouve, pensa e fala.

## Consequências

- Interromper fecha a boca em até um décimo de segundo, em vez de um estalo.
- O desvio real entre boca e som **não foi medido**. Precisa de um celular filmado de fora, com alto-falante,
  fio e Bluetooth.

## Como voltar atrás

O relógio está isolado em `LipTrack.kt`. Quando o sistema não responde, a posição do tocador continua sendo a
saída.

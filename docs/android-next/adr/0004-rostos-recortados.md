# ADR 0004 — A pessoa é recortada e a parede atrás dela não se mexe

**Data:** 24/12/2026 · **Situação:** proposto; implementado nos 20 rostos · **Tarefas:** V05-26, V05-27, V05-30

## Contexto

O retrato era uma imagem só. Quando a cabeça virava, a parede ao lado ia junto, porque não havia imagem do
que ela escondia: no maior movimento que o app faz, de 22% a 40% da parede andava mais de 2 px. Quadros e
janelas entortavam ([V05-01](../evidence/V05-01.md)).

## Decisão

- Cada rosto passa a ter dois arquivos: a pessoa recortada (`face.webp`, com transparência) e a parede
  (`wall.webp`), que nunca se move. Uma rede completa a parede só na beirada que a cabeça descobre.
- O movimento dos olhos é escrito a partir do lugar da íris, igual para os dois. A pálpebra acompanha.
- Entre duas bocas, uma imagem dá lugar à outra depressa, desenhada onde os lábios estão naquele instante.
- O enquadramento é calculado num lugar só (`Framing`), para a foto e para o rosto vivo. Em telas largas a
  imagem sobe até o queixo aparecer.
- Rostos da primeira versão continuam sendo lidos. As redes usadas (BiRefNet lite, LaMa, pontos do
  LivePortrait) ficam no laboratório.

## Alternativas

- *Mover menos a cabeça.* Era o remendo de antes; tira a vida do rosto.
- *Gerar vídeo no celular.* Pesado demais para dividir o aparelho com ouvido e voz.
- *Refazer todos os rostos.* Troca a identidade de quem o aluno já conhece.

## Consequências

- 0,4 MB a mais no APK e mais uma textura por pessoa na tela.
- Um retrato novo passa por mais um passo: `animate.py` e depois `settle.py`.
- Se a placa de vídeo recusar o desenho, a ligação segue com a foto.

## Como voltar atrás

Os arquivos antigos estão no histórico do repositório e o código ainda os lê.

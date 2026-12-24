# ADR 0002 — Um só lugar decide quem fala uma frase

**Data:** 24/12/2026 · **Situação:** proposto; o núcleo está pronto, o app ainda não usa · **Tarefas:** V05-05, V05-06, V05-13, V05-14

## Contexto

Hoje a escolha da voz está espalhada: `CallSession` pede algumas falas direto a `Voices`, a aula pede por
`Booth`, e as frases curtas de espera têm um caminho próprio. Com um segundo e um terceiro motor, cada
caminho teria de repetir as mesmas perguntas: o aluno quer? os arquivos estão inteiros? cabe na memória?
esta pessoa tem essa voz? E, se falhar, quem repete?

## Decisão

- `Router`, em `core/voice/Speaking.kt`, é o único que escolhe. A ordem é fixa: vontade do aluno, arquivos,
  aparelho e memória, voz desta pessoa, para que serve a frase. No primeiro “não” fala a voz de sempre, e o
  motivo fica guardado.
- `Speaking` faz a frase ser dita. Se o motor experimental falha **antes** do primeiro som, a voz de sempre
  assume uma vez. Depois do primeiro som ninguém recomeça: meia frase duas vezes, em duas vozes, é pior que
  meia frase.
- Interromper não é falha. Não chama outra voz e não conta contra o motor.
- Quem falhou descansa até a próxima ligação ou aula, para a pessoa não ficar trocando de voz.
- O que já foi dito fica só na memória, até 12 MB. O nome de cada som leva tudo o que muda um som: motor,
  revisão, pessoa, texto lido, intenção, ritmo, qual leitura e de qual perfil (`Kept.kt`).
- A gravação do aluno nunca passa por aqui.

## Alternativas

- *Um `if` em cada tela.* É o que existe; cresce com cada motor.
- *Deixar cada motor cuidar da própria falha.* O aluno poderia ouvir a mesma frase duas vezes.

## Consequências

- As regras são testadas sem celular (`SpeakingTest`).
- `Engines.speak`, `Stage`, `Booth` e as falas de espera de `CallSession` precisam passar por aqui. Enquanto
  um deles escapar, a chave de Opções não vale para tudo.
- O diário registra quem foi pedido, quem falou e por quê, sem o texto.

## Como voltar atrás

Sem pacote opcional e com a chave desligada, o resultado é a voz de hoje.

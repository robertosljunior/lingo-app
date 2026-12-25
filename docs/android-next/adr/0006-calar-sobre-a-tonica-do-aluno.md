# ADR 0006 — Sem prova, o app ensina a sílaba forte e não julga a do aluno

**Data:** 24/12/2026 · **Situação:** proposto; é como o app se comporta hoje · **Tarefas:** V05-16 a V05-21

## Contexto

O app sabe onde está a força de quase toda palavra que usa. É tentador comparar com o que o aluno disse. Mas
são três perguntas diferentes: qual é a referência, o que a voz do personagem fez e o que o aluno fez. Acertar
as duas primeiras não autoriza nota na terceira. Vogal longa ou voz mais aguda, sozinhas, não provam a tônica.
Corrigir errado ensina errado.

## Decisão

- **Referência:** vem do dicionário e do sentido da frase (`WordStress.kt`, `Homographs.kt`). Se as formas
  discordam ou a frase não decide, o app mostra as opções ou não mostra nada.
- **Aluno:** só se fala nisso depois de duas provas. Primeiro, um exame com professores e nativos, com os
  critérios escritos antes do resultado ([V05-02](../evidence/V05-02.md)). Depois, um piloto com brasileiros,
  ouvidos e marcados por gente.
- Até as duas, nenhuma nota, XP, revisão ou “você errou a sílaba”. Os campos `stressCorrect` e
  `stressedSyllable` ficam vazios.
- Depois das duas, o app ainda pode calar: há o que ele ouve bem, o que ouve mal e o que não sabe.

## Alternativas

- *Regra por volume, duração e altura.* É o começo, não a prova.
- *Mostrar uma dica “talvez”.* Quem aprende lê “talvez” como “errei”.

## Consequências

- O aluno ouve, vê e repete a sílaba certa, e compara com a própria gravação quando ela existe.
- O treino em `lab/stress` pode dar certo e mesmo assim não entrar na 0.5.

## Como voltar atrás

Não se aplica: a decisão é não ligar.

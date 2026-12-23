# ADR 0001 — Motor pedagógico novo em vez de portar o V2/V3

**Data:** 23/12/2026 · **Situação:** aceito · **Muda:** AND-08 (#124) e AND-10 (#126)

## Contexto

O plano previa portar o núcleo V2 do PWA para Kotlin, com paridade, antes de qualquer tela. Depois
o dono do produto deu liberdade para reinventar o motor e fixou o que importa:

- cenários ilimitados de conversa, em que o app descobre os erros e cria módulos a partir deles;
- treinar **frases**, como no inglês falado: palavra solta só quando ajuda, e nunca como um robô;
- uso pessoal, por duas pessoas (um adulto e uma criança), sem loja.

O V2/V3 é forte em evidência auditável e em revisão, mas foi feito para poucas construções (still,
but, yet) com texto na tela. Portá-lo com paridade levaria o mesmo limite para o app novo.

## Decisão

Escrever um motor novo em `android/core`, aproveitando os princípios do V2 e não o código:

| Princípio do V2 | Como ficou |
|---|---|
| Evidência é gravada uma vez e nunca editada | tabela `evidence`; tudo o que a tela mostra pode ser recalculado |
| Revisar não é repetir uma palavra, é recuperar um uso | palavra difícil volta dentro de uma frase nova; frase errada volta corrigida |
| Conteúdo escrito por gente, nunca montado por encaixe | 15.500 frases de nativos (Tatoeba) com tradução, indexadas por som e estrutura |
| Sem nota quando não há medida | estados explícitos de “não avaliado” em sons, gramática e relatório |

O que é novo:

- **Aulas sem receita fixa.** `ModuleFactory` escolhe um entre vários formatos (começar pela frase,
  pelo ouvido, por uma pergunta, por um erro seu) e não repete o anterior. `LessonFlow` muda a aula
  enquanto ela acontece: pula o que está bom, isola uma palavra só quando o aluno tropeça nela,
  volta para a frase e encurta quando está difícil.
- **Fala emendada.** `ConnectedSpeech` mostra onde as palavras grudam (“pick‿it‿up”) e as formas do
  dia a dia (“wanna”). A avaliação aceita essas formas como certas.
- **Hábitos do português.** Erros típicos têm detectores próprios, com limites medidos em nativos.

## Consequências

- Não há paridade com o V2, e os testes dourados do PWA não se aplicam ao app novo. O PWA segue
  intacto e com os próprios testes.
- O histórico do PWA não é importado. São modelos de aluno diferentes, e misturá-los daria números
  sem sentido.
- A meta de variedade do plano foi mantida: 225 textos diferentes em 240 atividades (meta: 200).

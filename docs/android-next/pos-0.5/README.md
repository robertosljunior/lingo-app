# Lingo Android · plano de expansão após a 0.5 beta

> **Situação em 25/12/2026:** o plano foi executado e está em pull requests, à espera do dono. Nada foi juntado nem publicado. O que passou, o que não passou e o que depende de gente ou de um celular: [as 40 tarefas, uma por uma](evidence/README.md).

**25/12/2026 · Planejamento para implementação.** 40 tarefas e 32 cenários de conversa. Prioridades indicam ordem de investimento. Não determinam numeração de versões, lançamento ou aprovação de modelos.

## Começar aqui

| Prioridade | Meta para o aluno | Tarefas | Demonstração |
|---|---|---:|---|
| [P0 · Voz e rostos](P0-voz-e-rostos.md) | Ouvir fala natural e acompanhar o rosto sem distrações | 8 | Mesma pessoa em ligação normal, lenta, interrompida e com Bluetooth |
| [P1 · Pronúncia](P1-pronuncia.md) | Receber uma correção confiável em inglês com explicação em português | 8 | Corrigir um contraste real e abster-se em áudio ambíguo |
| [P2 · Experiência](P2-experiencia.md) | Praticar, retomar e revisar sem perder o ritmo | 8 | Dois dias de aula, repetição e revisão sem duplicação |
| [P3 · Emoções vocais e grupo](P3-conversa.md) | Participar de uma conversa em que cada pessoa escuta e reage ao contexto | 16 | Beto e Ana discutem um piloto, discordam, cedem a palavra e convidam o aluno |

Consultar [motor e exemplos](motor.md), [cenários para testes](cenarios.tsv), [treino no Colab e bibliotecas](colab.md) e [critérios de decisão](validacao.md).

## Base de engenharia

O plano fica em uma pasta isolada para conviver com [a 0.4](https://github.com/robertosljunior/lingo-app/pull/147), [o plano 0.5](https://github.com/robertosljunior/lingo-app/pull/146) e [a frente 0.5](https://github.com/robertosljunior/lingo-app/issues/137). Na inspeção, main estava em [38bfaef](https://github.com/robertosljunior/lingo-app/commit/38bfaef19518bd2fa58602f92ed399aaac407bd5). A implementação de referência está em `android-next/v05-c-new-voices`. Ler o [mapa de engenharia](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/arquitetura-e-engenharia.md), o [parecer da beta](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/docs/android-next/evidence/V05-41.md) e a [correção posterior de navegação](https://github.com/robertosljunior/lingo-app/commit/1d29bdf253c517e2adb7d7c18726b158f19334d7). Os links de código nas fichas apontam para a fotografia examinada, não para uma base obrigatória.

1. **P0-01 primeiro.** Atualizar referências remotas, conferir PRs, localizar a linha mais recente que contém a 0.5 e os consertos posteriores e registrar o SHA. Não começar implementação na branch documental. Se o plano ainda estiver em PR, ler seus arquivos pelo Git. Preservar o trabalho em andamento e os modelos da 0.4.
2. **Executar por dependência.** Após inventário, priorizar P0. Preparar P1 e reproduzir P2 enquanto a escuta de P0 estiver pendente. Prototipar a máquina de estados P3 em testes puros. A integração segue os pré-requisitos das tabelas. Se faltar avaliação humana, registrar o bloqueio e seguir com as frentes independentes.
3. **Dividir por risco.** Um PR por mudança revisável, separando instrumentação, comportamento, interface e pesos. Indicar IDs, base, como testar, resultados e como reverter. Atualizar documentação conforme o que efetivamente entrar. Evitar reimplementar código presente. Não alterar a aplicação web nem juntar branches de versão por conveniência.
4. **Começar pequeno no P3.** Primeiro provar que Ana entende a proposta e respeita a vez do Beto. Depois acrescentar interrupção, interpretação vocal e modelo aprendido. O grupo continua funcional offline se o modelo for descartado.

## Prompt para o Opus

> No repositório robertosljunior/lingo-app, leia a pasta docs/android-next/pos-0.5 da branch docs/android-pos-05-conversa. Trabalhe sobre a implementação Android mais recente que contém a 0.5 beta. Comece em P0-01 e implemente P0 a P3 por dependência, em PRs pequenos, com testes, evidências e documentação atualizada. Preserve dados, funcionamento offline e modelos existentes. No P3 prove primeiro a conversa entre Beto, Ana e o aluno com regras. Compare depois com o modelo do Colab. Registre pendências reais, avance no que for independente e não faça merge nem publique versões.

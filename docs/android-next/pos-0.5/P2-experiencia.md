# P2 · Fluidez, motivação e revisão

[Plano mestre](README.md) · [Protocolo e evidências](validacao.md)

Objetivo de uso diário. Abrir o app, saber o que praticar, responder, entender uma correção e avançar sem perder o fio. Aproveitar as telas Compose e o agendamento existentes. Usar Duolingo como referência de interação visual. A metodologia e os critérios fonéticos seguem os do Lingo.

O [ajuste 1d29bdf](https://github.com/robertosljunior/lingo-app/commit/1d29bdf253c517e2adb7d7c18726b158f19334d7) já trata a tela abandonada antes do primeiro desenho. Preservar QuickTapsTest. O [ensaio anterior de lição](https://github.com/robertosljunior/lingo-app/actions/runs/51718605651/job/159880975683) pede reprodução controlada do caminho que terminou sem revisões. Verificar primeiro se havia evidência elegível.

## Trabalho em ordem de dependência

| ID | Depende de | Entrega | Critério de conclusão |
|---|---|---|---|
| P2-01 | P0-01 | Mapear início, aula, chamada, retomada, relatório e revisão. | Registrar cliques, espera, abandono e próximo passo em cada fluxo. Capturar telas com perfil fictício. |
| P2-02 | P2-01 | Isolar o caso de revisão vazia em aula nos dois dias. | Relógio e entradas fixos, com e sem novas vozes. Erro elegível gera item e vencimento corretos. Acerto, ruído ou ausência de evidência respeitam a regra vigente. |
| P2-03 | P2-01 | Destacar uma ação principal no início e permitir continuar de onde parou. | Exercício em curso, revisão vencida e novo estudo têm prioridade explícita. Trocar perfil ou restaurar cópia nunca mistura sessões. |
| P2-04 | P2-02 | Mostrar explicação curta no lugar da resposta e ouvir só o trecho. | Uma dica, exemplo e nova tentativa visíveis sem abrir sequência de modais. Texto grande não encobre a ação. Abstenção mantém o estado. |
| P2-05 | P2-03 P2-04 | Suavizar avanço horizontal e volta em Shell e LessonUi. | Uma transação por toque. Cobrir toque duplo, voltar antes do quadro, rotação, tela de fundo e interrupção de áudio. Movimento reduzido sem animação. |
| P2-06 | P2-04 | Simplificar chamada com legenda por falante, indicador de escuta, pausa e mais tempo. | Fala curta não rouba foco, painel ou legenda principal. Controles continuam acionáveis com TalkBack e teclado. |
| P2-07 | P2-02 P2-03 | Conectar meta pessoal, progresso semanal e revisão espaçada a exemplos concretos. | Mostrar o que melhorou e a próxima prática. Sem XP repetido, perda por falha técnica ou revisão por emoção. Conferir troca de dia e fuso. |
| P2-08 | P2-05 P2-06 P2-07 | Medir conclusão, compreensão, retenção e acessibilidade. | Comparar com a mesma versão sem mudanças. Publicar percentis, falhas e desistências. Reverter transições e manter dados em caso de regressão. |

## Fluxos a testar

1. **Início.** “Continuar a reunião · faltam duas respostas”. Concluir uma vez, voltar e ver o próximo objetivo. Se não houver sessão aberta, mostrar revisão vencida e depois nova prática.
2. **Aula.** Responder → receber uma pista → ouvir trecho → tentar de novo ou avançar. Deslizar só após salvar. Durante a transição, bloquear duplicação e liberar entrada ao cancelar. Alvo inicial de 180–240 ms, respeitando a preferência do sistema.
3. **Chamada.** Manter a posição dos participantes. Mostrar quem fala por nome e sinal visual além da cor. Legenda secundária breve, sem alternância frenética. Gesto de ouvir uma palavra suspende reações novas e preserva o contexto.
4. **Relatório.** Ligar uma evidência real a uma prática curta com frase nova. Sem dados suficientes, convidar a praticar. Revisão e progresso não dependem de habilitar P3.
5. **Recuperação.** Matar o processo antes e depois da gravação, restaurar backup e trocar A→B→A. Conferir passo, perfil, XP, agenda, posição e preferências. Uma tentativa pendente nunca vira duas.

Seguir [Shell](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/ui/Shell.kt), [LessonUi](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/ui/LessonUi.kt), [Call](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/ui/Call.kt), [Study](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/app/src/main/kotlin/app/lingo/speak/data/Study.kt), [Memory](https://github.com/robertosljunior/lingo-app/blob/282664c253a6df978c84678b61def1983ae49ade/android/core/src/main/kotlin/app/lingo/core/learning/Memory.kt) e WeekReview. Separar lógica de progresso e estado transitório da interface. Validar em tela pequena e grande, fonte normal e ampliada, fala digitada, leitor de tela e modo avião. Medir retorno no dia seguinte e após sete dias em piloto consentido. Amostra exploratória serve para descobrir problemas, sem alegar ganho de aprendizagem.

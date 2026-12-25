# Lingo Android · arquitetura e engenharia

[Instalação e comandos](../../android/README.md) · [Decisão do motor nativo](adr/0001-motor-novo.md) · [Parecer da 0.5](evidence/V05-41.md) · [Provas](evidence/README.md) · [Plano da 0.5](v0.5-beta/README.md)

Este mapa começou na [0.3.0, commit 38bfaef](https://github.com/robertosljunior/lingo-app/tree/38bfaef19518bd2fa58602f92ed399aaac407bd5), em 24/12/2026. O que a 0.4 e a 0.5 mudaram está na [revisão da linha da 0.5](#revisão-da-linha-da-05), e o que veio depois na [revisão da linha depois da 0.5](#revisão-da-linha-depois-da-05). Quando discordarem, vale a mais nova.

## Componentes e responsabilidades

O PWA da raiz e o aplicativo nativo têm ciclos próprios. O [ADR 0001](adr/0001-motor-novo.md) registra a decisão de construir o motor nativo. O [plano Android Next original](02-architecture.md) explica o histórico. Para depurar o APK, começar pelo código abaixo.

| Onde entrar | O que encontrar | O que testar se mudar |
|---|---|---|
| [Gradle do app](../../android/app/build.gradle.kts) e [versões](../../android/gradle/libs.versions.toml) | `app.lingo.speak`, minSdk 28, target 37, compilação 37.2, versão 0.5.0-beta código 7. APKs arm64-v8a e x86_64. Kotlin, Compose, KSP | Atualização com a mesma identidade de assinatura e ABI correta. A configuração de release desta base usa chave de debug para distribuição interna |
| [LingoApp e Kit](../../android/app/src/main/kotlin/app/lingo/speak/LingoApp.kt) | Composição única. Abre diagnóstico, preferências, Room, catálogo, conhecimento, motores, aulas, cópias de segurança, perfil ativo e fila de avaliação. `Senses` permite substituir a borda de áudio nos testes | Reinício durante download, conversa e avaliação. Alternância de perfil e falta de memória |
| [Interface](../../android/app/src/main/kotlin/app/lingo/speak/ui) | `Shell`, `Home`, `Setup`, `Call`, `Report`, `LessonUi`, `Study`, `Words` e `Failures`. `SelfView` é a câmera local, separada dos rostos fictícios | Navegação, voltar, perda de foco, estados de permissão, TalkBack e tamanho de fonte |
| [Domínio Kotlin](../../android/core/src/main/kotlin/app/lingo/core) | `content` e `scenario` fornecem material e situações. `people` descreve o elenco. `talk` trata turnos, respostas e animação. `speech`, `grammar` e `learning` tratam evidência, correção, revisão e progresso | Regras e resultados com entradas conhecidas, sem aparelho ou download ao vivo |
| [Integração de modelos](../../android/app/src/main/kotlin/app/lingo/speak/speech) | `Knowledge` lê conteúdo. `Engines` cria recursos por demanda. `Models`, `Weights` e `Voices` fazem inferência, carregamento e síntese com sherpa-onnx 2.0.4, ONNX Runtime 1.32.0 e LiteRT-LM 0.21.0 | Forma, taxa, vocabulário, versão, memória, concorrência e liberação de cada recurso |
| [Aplicação e conversa](../../android/app/src/main/kotlin/app/lingo/speak/talk) | `CallSession` coordena. `Stage` encena as falas. `Desk` processa a avaliação pendente. `Booth` atende aos exercícios | Conversa guiada e livre, grupo, interrupção, cancelamento, repetição e conclusão |
| [Áudio](../../android/app/src/main/kotlin/app/lingo/speak/audio) e [rosto](../../android/app/src/main/kotlin/app/lingo/speak/avatar/Avatar.kt) | Microfone, reprodução, ambiente e composição OpenGL ES 3. Lábios derivados do som do personagem | Sincronia com fone e alto-falante, ritmo de quadros e recuperação da superfície |
| [Dados](../../android/app/src/main/kotlin/app/lingo/speak/data) | Room, preferências, gravações locais, progresso por perfil, exportação e restauração | Migrações, exclusão, retenção, isolamento, reprocessamento e integridade referencial |
| [Ferramentas](../../android/tools) | `content` produz dicionário e conteúdo. `lab` avalia, converte, calibra e gera recursos fora do APK | Revisão da fonte, licença, arquivos reproduzíveis, equivalência e desempenho no APK |

## De uma fala à resposta

```mermaid
flowchart TD
  M["Microfone e fim do turno"] --> E["Transcrição e confiança"]
  E --> C["CallSession"]
  C --> R["Roteiro ou Gemma"]
  R --> S["Stage e voz do personagem"]
  S --> P["AudioTrack"]
  P --> F["Lábios, ator e rosto"]
  C --> D["Desk e avaliação"]
  D --> B["Study e Room"]
  B --> A["Relatório, aula e revisão"]
```

1. **Captura.** `Listener` entrega áudio mono a 16 kHz. Silero detecta voz. `Ahead`, `TurnDetector` e o modelo adicional de fim de turno, quando disponível, participam da escolha do instante de responder. Registrar separadamente espera de fim de turno e tempo de reconhecimento.
2. **Compreensão.** `Engines.hear` usa `Ears` para obter palavras, confiança e indicação de português. `GuidedTalk`, `GroupTalk` e o código de cenários selecionam respostas. A correspondência de objetivos pode usar `grammar/intent.onnx`. Na conversa livre `Mind` gera texto localmente com Gemma, sujeito à disponibilidade. A decisão pedagógica tem caminho próprio.
3. **Saída.** [CallSession](../../android/app/src/main/kotlin/app/lingo/speak/talk/CallSession.kt) passa eventos ao [Stage](../../android/app/src/main/kotlin/app/lingo/speak/talk/Stage.kt). `Voicing`, na ligação, e [Booth](../../android/app/src/main/kotlin/app/lingo/speak/talk/Booth.kt), nas aulas e na revisão, chamam `Engines.say`, que passa tudo ao [VoiceDesk](../../android/app/src/main/kotlin/app/lingo/speak/speech/VoiceDesk.kt). Só ele chega a [Voices](../../android/app/src/main/kotlin/app/lingo/speak/speech/Voices.kt) e às vozes opcionais. Ouvir a própria gravação é reprodução independente.
4. **Som e rosto.** A síntese entrega blocos de PCM e taxa de amostragem. [Speaker](../../android/app/src/main/kotlin/app/lingo/speak/audio/Audio.kt) toca via `AudioTrack`, ajusta velocidade e acompanha a posição reproduzida. [LipSync](../../android/core/src/main/kotlin/app/lingo/core/talk/LipSync.kt) obtém poses do áudio. Cada lugar no palco tem seu [Actor](../../android/core/src/main/kotlin/app/lingo/core/talk/Actor.kt). [Call](../../android/app/src/main/kotlin/app/lingo/speak/ui/Call.kt) liga o palco à superfície e ao modo estático. O [plano de rostos](v0.5-beta/03-rostos-e-interface.md) detalha os pontos de observação.
5. **Avaliação.** A gravação do aluno e o texto dão origem a uma avaliação separada, que pode terminar depois da chamada. O som sintetizado não é evidência de acerto. Em laboratório medir separadamente o tempo até a primeira resposta e o tempo até o relatório.

## Da evidência à próxima aula

- [PronunciationAssessor](../../android/core/src/main/kotlin/app/lingo/core/speech/PronunciationAssessor.kt) combina informação acústica, alinhamento CTC, calibração e verificações auxiliares. O reconhecimento de palavras e a análise fonética respondem a perguntas diferentes. Verificar a qualidade do áudio e preservar os motivos de `NotAssessed`. [Lexicon](../../android/core/src/main/kotlin/app/lingo/core/speech/Lexicon.kt), [StrongSyllable](../../android/core/src/main/kotlin/app/lingo/core/speech/StrongSyllable.kt) e [ConnectedSpeech](../../android/core/src/main/kotlin/app/lingo/core/speech/ConnectedSpeech.kt) fornecem referências para o inglês. Uma sílaba destacada na tela não prova como a pessoa a pronunciou.
- [Gramática](../../android/core/src/main/kotlin/app/lingo/core/grammar) combina modelo e regras. `LessonFlow`, `LearnerModel`, `CallSummary`, `Memory`, `Modules` e `Skill` separam observação, seleção de atividades, revisão e progresso. Conferir o contexto de prática e a quantidade mínima de evidência antes de comparar notas. Nesta base, `Fairness.WORDS` é 30. O modelo de conversa não é o árbitro de aprendizado.
- [Desk](../../android/app/src/main/kotlin/app/lingo/speak/talk/Desk.kt) coordena pendências e retomada. [Study](../../android/app/src/main/kotlin/app/lingo/speak/data/Study.kt) usa transações ligadas por `Kit`. Rastrear `finishCall` e `recount` ao investigar correções. Reprocessar o mesmo turno não deve multiplicar tentativas, XP ou dias de estudo.
- [Db](../../android/app/src/main/kotlin/app/lingo/speak/data/Db.kt) e [esquemas exportados](../../android/app/schemas) são a referência para perfis, sessões, turnos, evidências, habilidades, módulos, revisões, dias, fatos, medalhas, itens vistos e cenas. Room v2 inclui migração 1 → 2. [Backup](../../android/app/src/main/kotlin/app/lingo/speak/data/Backup.kt) trabalha com JSON comprimido, remapeia IDs e exclui gravações. Verificar o que é realmente exportado antes de incluir novas preferências.
- [Settings](../../android/app/src/main/kotlin/app/lingo/speak/data/Settings.kt) usa DataStore. Conferir o escopo de cada chave. `keepVoice` desliga a retenção por perfil e aciona a remoção da voz já guardada. A UI informa 30 dias. Não copiar gravação, transcrição, nome, segredo ou backup pessoal para Git, issues, telemetria ou treinamento. Testar exportar, restaurar e apagar com dados fictícios.

### Permissões e fronteiras de dados

O [manifesto](../../android/app/src/main/AndroidManifest.xml) declara internet e estado de rede, microfone, câmera, serviço em primeiro plano para sincronização e notificações. O microfone é requisito de hardware e a câmera é opcional. O backup automático do Android está desabilitado. A cópia manual do aplicativo tem contrato próprio. Ao mudar o fluxo, testar a negativa das permissões, interrupção de download e a chamada sem câmera. A opção experimental de voz não exige permissão para captar imagem ou gravar material novo.

## Modelos, recursos e memória

[Catálogo v2](../../android/app/src/main/assets/models.json) · [Armazenamento](../../android/app/src/main/kotlin/app/lingo/speak/models/ModelStore.kt) · [Licenças](../../android/LICENCAS.md). Tamanhos arredondados em MB decimais somando `bytes` dos arquivos. Não representam a RAM necessária.

| Pacote | Uso | Arquivos base | Adicional |
|---|---|---:|---|
| `ears` | Parakeet TDT 0.6B v2 int8 para palavras | 661 MB | Smart Turn v3.2, cerca de 9 MB |
| `phones` | wav2vec2 XLS-R 300M para fonemas | 355 MB | Ver também recursos de calibração no APK |
| `voices` | Piper/VITS e Pocket TTS, léxicos e dados auxiliares | 276 MB | [Inventário das 20 vozes](v0.5-beta/elenco.tsv) |
| `grammar` | gec-t5_small para correção | 94 MB | `intent.onnx`, cerca de 31 MB |
| `mind` | Gemma 4 E2B para conversa livre | 2.482 MB | Pacote inteiro opcional |

`ModelsScreen` e `PackRow` em [Setup](../../android/app/src/main/kotlin/app/lingo/speak/ui/Setup.kt) apresentam o catálogo. A transferência passa por `DownloadService` e `ModelStore`. O download parcial usa `.part`, tamanho e SHA-256. `present` verifica presença por tamanho e ignora os arquivos marcados `extra`. Não confundir esse atalho com verificação integral. Há download oportunista de extras. Para um pacote que exige escolha explícita, testar todas as rotas de download, reparo, remoção e atualização.

[Engines](../../android/app/src/main/kotlin/app/lingo/speak/speech/Engines.kt) serializa o uso por `Slot` com um `Mutex`. Isso não limita a soma de todos os modelos. `hasMind` depende de arquivo, guarda e memória total acima de 5 bilhões de bytes. O catálogo recomenda 6 GB ou mais. `roomForMind`, `roomy` e `gasping` tratam situações diferentes. Medir a memória do processo, do sistema e o custo de recarregar modelos durante uma ligação. `MindGuard` e [BlackBox](../../android/app/src/main/kotlin/app/lingo/speak/diagnostics/BlackBox.kt) ajudam a investigar encerramentos e degradação controlada.

Ao trocar um peso mapeado por [Weights](../../android/app/src/main/kotlin/app/lingo/speak/speech/Weights.kt), conferir o pequeno arquivo correspondente em `assets/slim`. Reproduzir [slim.py](../../android/tools/lab/slim.py) ou [slim_pocket.py](../../android/tools/lab/slim_pocket.py) conforme o modelo. No Pocket atual, a referência na API seleciona uma entrada pré-calculada. Trocar um WAV isolado não basta. Conferir equivalência numérica, ordem do elenco, dicionário, hashes, licença e endereço imutável do conjunto.

## Como desenvolver e reproduzir

Na raiz, usar o Gradle Wrapper do projeto e o SDK do módulo. O [CI Android](../../.github/workflows/android.yml) usa Temurin 25 para carregar as classes usadas pelos testes, com nível Java 17 no módulo. Conferir as versões antes de reproduzir em outra revisão.

```sh
cd android
./gradlew :core:test --console=plain
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain
```

- Os [testes do app](../../android/app/src/test/kotlin/app/lingo/speak) usam Robolectric e substitutos para cenários controlados. Começar por `JourneyTest`, `HistoryTest`, `DeskTest`, `FirstInstallTest`, `SecondDatabaseTest`, `AccessibleTest`, `LargeLettersTest` e `MindGuardTest`. `:core:bench` prepara o laboratório Java. Teste com substituto não comprova inferência móvel.
- [Laboratório de voz](../../.github/workflows/android-lab-voices.yml), [rostos](../../.github/workflows/android-lab-avatars.yml) e [telefone](../../.github/workflows/android-lab-phone.yml) respondem a perguntas diferentes. Verificar gatilho, permissões, versão, artefatos e custo antes de executar. O telefone instala a 0.5 por cima de `android-v0.3.0` (`PUBLISHED`) e da 0.4.0 (`BEFORE`). Ao publicar outra versão, trocar as duas.
- [Preparação de modelos](../../.github/workflows/android-models.yml) tem capacidade de publicação. Não disparar para validar documentação. Separar teste sem publicação da promoção de pesos. A versão do catálogo e os nomes das releases de arquivos são independentes.
- Em caso de falha, recolher versão, ABI, estado de memória, pacote, rota e último evento técnico pelo registro de falhas. Reproduzir com entradas sintéticas ou autorizadas. Priorizar recuperação de pacote e desativação do recurso experimental. Preservar o banco e a chave de atualização.

## Revisão da linha da 0.5

Conferida em 25/12/2026 na 0.5.0-beta (código 7, etiqueta `android-v0.5.0-beta`), que contém a 0.4.0. O texto acima foi escrito para a 0.3.0 e continua valendo onde esta seção não diz outra coisa. As três trilhas, de Opções à voz, da nota à evidência e do rosto a quem o fez, estão na [V05-37](evidence/V05-37.md).

```mermaid
flowchart LR
  A["Ligação, grupo, aula, revisão, palavra, prévia"] --> L["Line: pessoa, texto, ritmo, intenção, finalidade, perfil"]
  L --> D["VoiceDesk e Router"]
  D -->|"pedido, arquivos, celular, pessoa, finalidade"| Q["Qwen"]
  D --> N["Phonon"]
  D --> P["Pocket"]
  D --> V["Piper"]
  Q & N & P & V --> H["HeadStart e Kept"]
  H --> S["Stage ou Booth, Speaker, rosto"]
```

| Onde | O que mudou | O que testar se mudar |
|---|---|---|
| [core/voice](../../android/core/src/main/kotlin/app/lingo/core/voice) | `Line` é o pedido, `Ability` o que uma voz sabe fazer, `Router` escolhe, `Speaking` fala e recorre à próxima voz se falhar antes do primeiro som, `Kept` guarda o que foi dito. `HeadStart` segura os primeiros pedaços de uma voz lenta. `Direction` transforma o que aconteceu na ligação em intenção. `Phonon`, `Pieces` e `Qwen` são motores escritos em Kotlin | `SpeakingTest`, `HeadStartTest`, `DirectionTest`, `PhononTest`, `QwenTest` |
| [app/speech/VoiceDesk](../../android/app/src/main/kotlin/app/lingo/speak/speech/VoiceDesk.kt) | O único lugar por onde se pede uma fala. Junta o desejo do perfil, os arquivos, o que este celular mostrou e a voz da pessoa. Um motor novo entra como `Studio` | `VoiceDeskTest` |
| [app/speech/Phonons](../../android/app/src/main/kotlin/app/lingo/speak/speech/Phonons.kt), [Qwens](../../android/app/src/main/kotlin/app/lingo/speak/speech/Qwens.kt) | Os dois pacotes opcionais. Os pesos do Phonon ficam no arquivo (`assets/slim/new-voices`). O Qwen tem guarda, medida e memória próprios (`QwenMemo`), e está **congelado** desde 25/12/2026 ([V05-15](evidence/V05-15.md)) | `SlimTest`, `QwenOptionTest` |
| [app/speech/Voices](../../android/app/src/main/kotlin/app/lingo/speak/speech/Voices.kt) | As vozes de lista falam como na 0.4, e desaceleram por si quando o aluno pede. Grace e Marcus ouvem a gravação inteira. `WordList` dá nome próprio às palavras que mudam de som com a frase e ao nome do aluno | `WordListTest`, `OwnNameTest`, `voice_audit.py` |
| [core/speech](../../android/core/src/main/kotlin/app/lingo/core/speech) | `Homographs` e `WordStress` dizem qual sílaba é forte, ou calam. `StressTip` explica em português. `SentencePlan` marca blocos, foco e palavras fracas. `VoiceBlocks` sabe que voz erra que palavra. Na 0.4, `Linking` tem limites para fala rápida e para lenta | `HomographsTest`, `WordStressTest`, `SayingTest`, `StrongWordsTest`, `LinkingTest` |
| [core/talk](../../android/core/src/main/kotlin/app/lingo/core/talk) | `Actor` recebe o que acontece numa fila e não dá trancos. `FaceMix` mistura bocas e olhos. `LipTrack` tem o relógio do som, o compasso dos quadros e a regularidade deles | `FaceTest` |
| [app/avatar](../../android/app/src/main/kotlin/app/lingo/speak/avatar) | Pessoa e parede em imagens separadas (`Avatar`), quadros no compasso da tela (`FaceView`), foto e rosto no mesmo lugar (`Photo`, `Framing`). Falha da placa de vídeo leva à foto | `FacesTest`, celulares virtuais filmados |
| [app/audio](../../android/app/src/main/kotlin/app/lingo/speak/audio/Audio.kt) | `Speaker.mouth` pergunta ao sistema o que já saiu do alto-falante | medir num celular |
| [app/models](../../android/app/src/main/kotlin/app/lingo/speak/models/ModelStore.kt) | Um pacote `manual` não aparece na instalação nem é baixado ou consertado sozinho | `PackTest` |
| [app/ui](../../android/app/src/main/kotlin/app/lingo/speak/ui) | `VoiceOptions` e `QwenOption` comparam, ligam e apagam vozes. `Strong` explica a sílaba forte | `QwenOptionTest`, `StrongWordsTest`, letras grandes |
| [tools/lab](../../android/tools/lab) | Vozes: `voice_audit`, `voice_rivals`, `voice_cast`, `voice_listen`, `voice_large`, `phonon`, `phonon_memory`, `qwen`, `pocket_refs`, `names_spelled`, `voice_check`. Rostos: `avatars/film`, `avatars/settle` | textos congelados, ver [V05-02](evidence/V05-02.md) |
| [Telefone virtual](../../.github/workflows/android-lab-phone.yml) | `drive.py` usa o app, também com rostos e vozes novas (`--qwen` existe, e não roda mais sozinho). `update.py` instala por cima da 0.3.0 e da 0.4.0 com dois perfis. `compare.py` mede 0.4 e 0.5 na mesma máquina. `lesson.py` faz duas aulas e a revisão do dia seguinte, dizendo o que a tela mostra | cada um diz o que não prova |

**Diagnosticar uma voz.** Opções diz quem fala e por quê. No registro técnico, cada fala tem uma linha: `voz: pedida PHONON, falou PIPER (TOO_SLOW), nova, começou em 420 ms, 2,1 s em 900 ms, Whole`. O motivo está em `Reason`. `a voz esperou por 1,2 s de som` é o `HeadStart`; `voz Qwen medida neste celular` é a prova do Qwen.

**Voltar atrás.** Desligar “Usar as vozes novas” ou “Usar voz Qwen (beta)” vale na próxima fala e não precisa de internet. “Apagar do celular” tira os arquivos. Nenhuma das duas mexe no banco: a 0.5 usa o mesmo banco 2 da 0.3 e da 0.4. Para voltar o código, publicar uma versão com número maior a partir do ramo anterior; o Android não instala por cima com número menor, e desinstalar apaga os dados.

Decisões desta linha: [quem escolhe a voz](adr/0002-um-lugar-decide-quem-fala.md), [vozes em pacotes opcionais](adr/0003-vozes-em-pacotes-opcionais.md), [rostos recortados](adr/0004-rostos-recortados.md), [relógio do som](adr/0005-relogio-do-som.md), [calar sobre a tônica do aluno](adr/0006-calar-sobre-a-tonica-do-aluno.md), [não treinar voz própria](adr/0007-sem-treinar-voz-propria.md). O que sai do celular e as licenças novas: [privacidade e licenças](privacidade-e-licencas.md).

## Revisão da linha depois da 0.5

Conferida em 25/12/2026 nos ramos `pos05/*`, que partem da 0.5.0-beta. **Nada disto está publicado.** O banco continua na versão 2, sem migração. O que muda o que se ouve ou o que se corrige nasce desligado. O estado e a prova de cada tarefa: [as 40 tarefas](pos-0.5/evidence/README.md).

```mermaid
flowchart LR
  W["Quem escreve as falas: a cena ou o Gemma"] --> D["Director: quem fala, o que ainda vale, o que cabe numa pausa"]
  A["O que o aluno disse"] --> D
  D --> S["Stage: uma voz por pessoa e um canal baixinho"]
  S --> C["CallClock: o que já se ouviu"]
  C --> S
  S --> R["Rosto, boca e legenda de cada um"]
  S --> M["Microfone do aluno"]
```

| Onde | O que mudou | O que testar se mudar |
|---|---|---|
| [core/floor](../../android/core/src/main/kotlin/app/lingo/core/floor) | A conversa em grupo, em Kotlin puro. `Floor` recebe eventos e diz quem tem a vez. `Ledger` guarda cada ideia: de quem é, se é sim ou não, o que já se decidiu. `Reading` lê o que o aluno **escolheu**, e não o que ele citou (“I work on Friday, so Saturday is better”); `Question` diz o que isso resolve na cena. `Repartee` propõe o que cada pessoa diria, só do que está escrito. `Director` fica entre quem escreve e o palco. `Breaths` descobre qual silêncio do som é qual ponto do texto. `Temper` é o jeito de cada um, `Agreement` o que o aluno decidiu, `Retold` o que o modelo de linguagem ainda disse da ideia | `ReadingTest`: toda frase mal lida vira uma linha em [respostas.tsv](pos-0.5/respostas.tsv); `AnswersInCallsTest`, `DirectorTest`, `FloorTest`, `BreathsTest`, `RetoldTest` |
| [assets/groups.txt](../../android/app/src/main/assets/groups.txt) | Linhas com `%`: uma ideia, quem a apoia, quem duvida e a resposta, o que perguntar. `[if party]` e `[if not party]` são dois caminhos. O formato está no alto do arquivo | `GroupTest`, `DirectorTest.aRefusalInEveryScene` |
| [core/talk](../../android/core/src/main/kotlin/app/lingo/core/talk) | `CallClock` sabe quando cada fala foi pedida, feita, **ouvida** e terminada; `OutputClock` quanto cada saída atrasa. `Lips` e `Follower` fecham os lábios pelo texto (`lips.tsv`). `CaptionLines` dá a cada pessoa a sua linha | `CallClockTest`, `FollowerTest`, `CaptionLinesTest` |
| [app/talk](../../android/app/src/main/kotlin/app/lingo/speak/talk) | `DirectedPartner` põe o diretor na ligação e sabe que falas já começaram: quem corta não ouviu o resto, e não disse sim a ele. `Stage` tem três sons por pessoa: voz, risada e sinal. `Murmurs` lê os sons aprovados, e hoje não há nenhum. `GoingOn` continua uma ligação interrompida, e descobre pelo que ficou escrito até onde a cena tinha ido (`GroupTalk.isNext`). O microfone ignora a última sílaba dos outros, que ainda está no alto-falante | `LivelyCallTest`, `AsideTest`, `StageTest`, `GoingOnTest`, `EarTest` |
| [core/voice](../../android/core/src/main/kotlin/app/lingo/core/voice) e [app/speech](../../android/app/src/main/kotlin/app/lingo/speak/speech) | `Ability.intents`: jeitos que uma voz tem gravados (`Throat.Mood`, Grace e Marcus). `Ability.breathes` e `rests`: pausas da fala lenta, com `Phrasing`. As linhas com `=` em `voice-blocks.txt` dizem qual som de cada voz foi examinado | `MoodTableTest`, `MoodsTest`, `SpeakingTest`, `VoiceDeskTest`, `StrongWordsTest` |
| [app/avatar](../../android/app/src/main/kotlin/app/lingo/speak/avatar) | `limits` em `rig.json`: até onde a boca de cada pessoa abre. Uma boca aberta de cada vez | `FacesTest` |
| [core/speech](../../android/core/src/main/kotlin/app/lingo/core/speech) | Antes de chegar a alguém, o que o juiz ouve passa por `Breaths` e `Hesitation` (pausas e “um”), `Meeting` (dois sons igualmente certos), `InPassing` (palavrinhas em conversa) e `Approved` (a lista do que se corrige). `InnerEar` e `InnerHead`: o segundo juiz, desligado, que só conta | `TracksTest`, `FrozenJudgeTest`, `InnerHeadTest`, `SecondJudgeTest` |
| [core/learning](../../android/core/src/main/kotlin/app/lingo/core/learning) | `Approved`: toda correção de som passa por uma lista (`approved.json`), uma para leitura e outra para conversa. `OneHint`: uma dica por vez. `Elsewhere`: o som que saiu volta em outra frase. `NextUp`: o que aparece primeiro no início. `DayGoal`: a meta do dia | `ApprovedTest`, `OnlyWhatPassedTest`, `OneHintTest`, `HintTest`, `LessonFlowTest` |
| [app/data](../../android/app/src/main/kotlin/app/lingo/speak/data) | Uma aula ou revisão pela metade é uma sessão aberta com `LessonDraft` nas notas; é gravada depois de cada resposta. O que o aluno decidiu numa cena mora na tabela de lembranças, marcado, por 60 dias | `GoOnTest`, `GoingOnTest`, `CyclesTest`, `LivelyCallTest` |
| [app/ui](../../android/app/src/main/kotlin/app/lingo/speak/ui) | `Moving`: um só tempo e sentido para mudar de tela. `LivelyOptions`: as seis escolhas do grupo, por perfil | `MovingTest`, `QuickTapsTest`, `CallPageTest` |
| [tools/lab](../../android/tools/lab) | Vozes: `voice_lips`, `voice_phrasing`, `acted`, `murmurs`, `phonon_moods`. Rostos: `avatars/watch`. Sons: `judge`, `marks`, `inner`, `rights`, `thinking`, `beside`. Conversa: `moments`, `lively`, `eval_ideas`, `listen_page`. [tools/pilot](../../android/tools/pilot): o piloto com brasileiros | cada fluxo `android-lab-*.yml` diz o que não prova |
| [Telefone virtual](../../android/tools/lab/phone) | `cycles.py`: dedo nervoso. `group.py`: a conversa em grupo, com tudo desligado e ligado. `beside.py`: os dois juízes | um celular virtual não é um celular |

**Diagnosticar uma ligação.** No registro técnico, sem nenhuma palavra: `relógio A, PIPER quente: 9 falas; som pronto em…; espera…; emenda…` diz o que foi lento e em quem; `conversa viva: CASUAL, 7 sinais previstos, 6 numa pausa, 0 com som; BUILD 2, HOLD 1` diz o que o grupo fez; no fim da linha `voz:` aparece o jeito, quando houve um.

**Voltar atrás.** Na ligação, “Modo normal”. Em Opções, cada escolha por si. A lista `approved.json` anterior devolve as correções de antes, sem refazer histórico. A 0.5.0-beta lê o banco deste código.

## Histórico e manutenção

A [primeira rodada](evidence/2026-12-23-app-nativo.md), a [segunda](evidence/2026-12-23-segunda-rodada.md), a [terceira](evidence/2026-12-24-terceira-rodada.md), a [fila de evolução](evolucao.md) e o [piloto PT-BR](piloto-pt-br.md) distinguem testes, hipóteses e limites. Na terceira rodada não houve homologação em aparelho real nem aprovação das vozes por audição. A ênfase sob comando e o critério fonético AND-07 ainda não passaram.

Em cada PR que muda um contrato, atualizar este mapa, o guia Android, a tarefa e sua evidência. Criar um ADR para decisões duradouras, com alternativas, consequência no dispositivo, privacidade, compatibilidade e reversão. Para modelos, acrescentar ficha de dados, versão de código e pesos, licença, medições e manifesto. Manter separado o que está no APK, o que ficou em laboratório e o que foi rejeitado.

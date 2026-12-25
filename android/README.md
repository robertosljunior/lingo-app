# Lingo para Android

**Versão atual: 0.5.0-beta.** [Arquitetura e engenharia](../docs/android-next/arquitetura-e-engenharia.md) · [Parecer da 0.5](../docs/android-next/evidence/V05-41.md) · [Todas as provas](../docs/android-next/evidence/README.md) · [Plano da 0.5](../docs/android-next/v0.5-beta/README.md)

Aplicativo nativo para aprender inglês **falando**: pessoas fictícias ligam por vídeo, sozinhas ou em
grupo, de lugares com som de verdade; você conversa, e o app mostra o que melhorar e monta aulas com os seus próprios tropeços. Tudo roda dentro do
celular. Depois do primeiro download não precisa de internet, e nenhuma fala sai do aparelho.

O PWA que está na raiz do repositório continua igual; nada aqui depende dele.

## Instalar

1. Baixe o arquivo `lingo-…-arm64.apk` na página de [Releases](https://github.com/robertosljunior/lingo-app/releases) e abra no celular (Android 9 ou mais novo). Numa atualização, guarde antes uma cópia de cada perfil em **Opções → Cópia de segurança → Guardar**, e instale por cima.
2. Na primeira vez o app baixa as partes essenciais (cerca de 1,4 GB), de preferência no Wi-Fi. Numa atualização, só o que mudou.
3. A parte **Conversa livre** (2,5 GB) é opcional. O catálogo indica um celular com 6 GB de memória ou mais. A ativação depende também da memória livre e das condições do aparelho. Sem ela as ligações seguem um roteiro que reage ao que você diz.

## O que há de novo na 0.5 beta

- As pessoas dizem o seu nome como em casa, e Grace e Marcus falam mais claro.
- Toque numa palavra para ver onde cai a sílaba forte, em português, e ouvir na frase.
- Os rostos olham com os dois olhos, a parede fica parada, e a boca segue o som que sai do alto-falante.
- **Opções → Vozes**: um pacote opcional de 165 MB com outra voz para 14 das 20 pessoas. Três pessoas ouviram às cegas; quando escolheram uma das duas, foi a nova em 79% das vezes. Compare e escolha. Desligado por padrão.
- **Opções → Voz Qwen (beta)**: um experimento de 812 MB para seis pessoas, **congelado**. Continua no app, desligado; na maioria dos celulares serve só para comparar.
- **Opções → Rosto acompanha a cena (teste)**: desligado por padrão.
- Da 0.4: depois de falar, o app mostra quais palavras saíram juntas (“not at all”) e quais saíram separadas.

O que ainda não foi provado, e por quê, está no [parecer da beta](../docs/android-next/evidence/V05-41.md).

## Depois da 0.5 beta, ainda não publicado

- **Início.** Uma coisa na frente: a aula que ficou no meio, a revisão que venceu, ou algo novo. Tudo continua de onde parou.
- **Aula.** Uma dica por vez, no lugar da frase, com o pedaço para ouvir na voz do professor e na sua. Um som que saiu depois da dica volta numa frase nova.
- **Ligação.** Cada pessoa na sua linha, “Mais tempo” à vista, e lábios que fecham em P, B e M.
- **Opções → Ligação em grupo (teste):** as pessoas retomam a ideia uma da outra, discordam, pedem para terminar e lembram do que você decidiu. Tudo desligado de fábrica, com “Modo normal” na própria ligação.
- **Pronúncia:** uma pausa ou um “um” não valem mais como erro. O que o app corrige passa por uma lista, que só muda quando brasileiros gravarem o exame. Em **Opções → Registro de falhas** há um segundo juiz para comparar, desligado: ele só conta, e ocupa 0,7 MB.

O estado de cada parte, com a prova: [as 40 tarefas](../docs/android-next/pos-0.5/evidence/README.md).

## Como é por dentro

| Pasta | O que tem |
|---|---|
| `core/` | Kotlin puro, sem Android: avaliação dos sons, gramática, situações, aulas, revisão, níveis. Coberto por testes rápidos. |
| `app/` | Telas (Compose), banco (Room), áudio, rosto animado (OpenGL ES 3) e os motores que rodam no aparelho. |
| `tools/lab/` | Laboratório em Python: exporta modelos, mede e calibra. Roda na nuvem do GitHub e **nunca** vai no APK. |
| `tools/content/` | Gera o dicionário e o banco de frases a partir das fontes abertas. |

O caminho de uma fala:

```
microfone → fim da fala (Silero) → palavras (Parakeet) → resposta (Gemma ou roteiro) → voz (Pocket, Piper, Phonon ou Qwen) → rosto
                                 ↘ sons (wav2vec2 + segundo ouvido) → nota, erros, aulas
                                 ↘ gramática (T5 + regras de brasileiro) → frase certa e a regra
```

Antes de entrar no app, cada frase dos exercícios passa por filtros e por uma leitura
(`tools/content/review_sentences.py`): quem pode ler, e se a tradução diz o mesmo.

Numa ligação em grupo há um palco (`talk/Stage.kt`): cada pessoa tem rosto e voz próprios, quase todas também uma risada, e elas se interrompem,
riem juntas e falam umas das outras. O roteiro (`assets/groups.txt`) diz o que acontece; com a Conversa livre, o modelo
improvisa em cima dele a partir do que você disse. Atrás das vozes há um lugar (`audio/Ambience.kt`) que silencia quando é
a sua vez, a não ser que você use fones.

A inteligência de conversa só faz o papel da outra pessoa e sugere frases mais naturais. Ela **não**
dá nota e não decide o que você aprendeu. Quando algo não pode ser avaliado, o app diz isso em vez
de inventar um número.

## Memória

Os modelos somam 4 GB no disco, e um celular não tem isso para dar a um app só. Do Android 17 em diante, o sistema fecha
quem passa de uma cota (5 GB num aparelho de 8 GB). Por isso:

- Os dois modelos maiores ficam no arquivo que foi baixado e são lidos de lá (`speech/Weights.kt`). O sistema pode esquecer
  qualquer parte quando a memória aperta, e o app busca de volta, em blocos grandes, o que faltar antes de cada uso. Isso
  pede um arquivo pequeno ao lado do grande, em `assets/slim`. **Se um desses modelos mudar em `models.json`, gere o
  pequeno de novo** com `tools/lab/slim.py` (ou `slim_pocket.py`, para a voz expressiva); um teste avisa quando não combinam.
- Com a Conversa livre em aparelhos de menos de 12 GB, as notas ficam para depois da ligação.
- A memória é medida antes e depois de carregar tudo. Sem folga, a ligação segue o roteiro (`Engines.gasping`).

## Quando o app fecha sozinho

`diagnostics/BlackBox.kt` anota o que cada parte faz, pergunta ao Android por que o app foi fechado e mostra tudo em
Opções, *Registro de falhas*, de onde o dono pode enviar. Nunca anota o que foi dito ou escrito. Se o modelo de conversa
derrubar o app, `MindGuard` tenta de um jeito mais leve na vez seguinte e, se insistir, liga sem ele.

Na versão de desenvolvimento dá para provocar cada tipo de queda e medir partes do app no próprio aparelho, ver
`diagnostics/Lab.kt`. O fluxo `android-lab-phone.yml` usa o app como uma pessoa usaria, em emuladores de 6 e 8 GB; `android-lab-cycles.yml` faz isso com um dedo nervoso, e `android-lab-group-phone.yml` com a conversa em grupo ligada.

## Montar e testar

Use o Gradle Wrapper do projeto e o SDK indicado pelo módulo (37.2 nesta revisão). Para reproduzir a compilação e a suíte de testes do [CI Android](../.github/workflows/android.yml), use Temurin 25. As classes do modelo de linguagem usadas nos testes exigem essa versão do Java.

```
cd android
./gradlew :core:test              # regras de aprendizado, notas e conteúdo
./gradlew :app:testDebugUnitTest # telas e banco com Robolectric (-Plingo.cycles=100: cem vezes cada caminho)
./gradlew :app:lintDebug         # análise estática
./gradlew :app:assembleDebug      # APK de desenvolvimento, um por processador
./gradlew :app:assembleRelease    # APK para instalar no celular
```

No Windows, o Java que vem com o Android Studio traz uma biblioteca antiga da Microsoft, e os dois testes que usam o
segundo ouvido são pulados. Com outro Java (Temurin 25, por exemplo) todos rodam. O GitHub
roda todos, menos os dois que pedem as redes grandes das vozes (`PhononTest` e `QwenTest`).

Para medir com o código do app: `./gradlew :core:bench` monta a pasta `core/build/bench`, que só precisa de Java. Ver
`Bench.kt` (pronúncia) e `GrammarBench.kt` (gramática) em `core/src/test`.

No emulador, a versão de desenvolvimento aceita dois atalhos, dentro de `files/` do app:

- `mic/*.wav` (16 kHz, mono): cada arquivo vira uma fala, em ordem alfabética;
- `models/mind/dev.litertlm`: um modelo de conversa pequeno no lugar do Gemma.

## Modelos

O app baixa cada arquivo do endereço listado em `app/src/main/assets/models.json` e só o usa depois
de conferir tamanho e SHA-256. O catálogo também referencia as releases de modelos `android-models-1`, `android-models-2` e `android-models-3`. A terceira inclui `grammar/intent.onnx`. O [fluxo de preparação](../.github/workflows/android-models.yml) tem permissão de publicação. Um arquivo publicado mantém o conteúdo e uma revisão nova ganha endereço próprio. Consulte [LICENCAS.md](LICENCAS.md).

## Decisões e medidas

- [Por que um motor novo](../docs/android-next/adr/0001-motor-novo.md)
- [Primeira rodada de medições](../docs/android-next/evidence/2026-12-23-app-nativo.md)

# Rostos, movimento e interface de chamada

[Plano](README.md) · [V05-26 a 31](tarefas.md#v05-26) · [Integração de emoções](02-prosodia-e-expressoes.md) · [Elenco](elenco.tsv) · [Validação](04-validacao-e-entrega.md)

**Resultado desejado.** Durante a ligação, o olhar acompanha a conversa, a boca fecha nas consoantes e no silêncio, o contorno se mantém estável e o retorno à escuta é suave. A imagem continua utilizável quando o usuário prefere menos movimento. Preservar identidade, enquadramento e estilo dos rostos.

## Diagnóstico com o código atual

A [segunda rodada](../evidence/2026-12-23-segunda-rodada.md) relata rasgo leve próximo da orelha em rotação ampla e redução da amplitude para contorná-lo. O relato atual é de detalhes que parecem artificiais. **Os demais itens abaixo são hipóteses para reprodução**, sem alegar que foram observados no celular.

| Etapa | O que existe em 38bfaef | O que isolar no ensaio |
|---|---|---|
| Construção fora do celular | [animate.py](../../../android/tools/lab/avatars/animate.py) e [fluxo de geração](../../../.github/workflows/android-lab-avatars.yml). Retrato fictício, poses, campos de deslocamento e regiões locais | Separar defeito no retrato de origem, rastreamento, campo, máscara, compactação e renderização |
| Arquivos | [people](../../../android/app/src/main/assets/people) por ID. `face.webp`, `patches.webp`, `rig.json` e `rig.bin`. Leitura em [Rig](../../../android/app/src/main/kotlin/app/lingo/speak/avatar/Avatar.kt) | Compatibilidade RIG1, dimensões, escala, retângulos, bordas e correspondência com o retrato |
| Composição | `Mix` combina campos de cabeça, expressão e recortes. Limiares de contribuição e limites de camadas. A GPU amostra texturas e adiciona ruído | Saltos ao cruzar limiar, camada perdida, máscara em movimento, dente duplicado, halo na pele, granulação temporal |
| Movimento | [Actor](../../../android/core/src/main/kotlin/app/lingo/core/talk/Actor.kt) usa semente individual, fases e filtros. Primeiros disparos de piscar, olhar e acenar começam em 1,5 s, 3 s e 2,5 s | Ações coletivas no início, excesso de oscilação ou reinício brusco na troca entre escutar, pensar e falar |
| Som e boca | [LipSync](../../../android/core/src/main/kotlin/app/lingo/core/talk/LipSync.kt) calcula poses a aproximadamente 50 Hz. [Speaker](../../../android/app/src/main/kotlin/app/lingo/speak/audio/Audio.kt) consulta uma posição inteira a partir de `playbackHeadPosition` | Pose repetida ou saltada, boca aberta em pausa e atraso específico da rota de áudio. A diferença de frequências por si só não demonstra defeito |
| Sobreposição | [Seat](../../../android/app/src/main/kotlin/app/lingo/speak/talk/Stage.kt) escolhe a maior abertura entre voz e risada. Cada personagem tem seu próprio ator | Alternância brusca de formato quando duas aberturas se cruzam, reação disparada no participante errado |
| Quadro e UI | [Faces](../../../android/app/src/main/kotlin/app/lingo/speak/ui/Call.kt) integra `GLSurfaceView`, `AvatarRenderer` e alternativa estática. O renderizador controla a cadência com `Thread.sleep`, alvo próximo de 33 ms e passo máximo de 100 ms | Engasgo ao retornar, composição com câmera, instabilidade ao revelar botões, participantes cortados e diferença entre 60, 90 e 120 Hz |

## V05-26 · Reproduzir antes de corrigir

1. Criar no laboratório uma sequência fixa por ID com versão do retrato e rig, semente, eventos, direção, tempo monotônico, velocidade e áudio autorizado ou de teste. Reproduzir a mesma sequência com tempos regulares e com atrasos controlados. A câmera do estudante fica desligada. Para testar a composição de câmera usar um quadro de teste.
2. Registrar repouso, primeira piscada, olhar lateral e retorno, giro nos dois sentidos, sorriso com fala, silêncio após frase curta, risada interrompida, saída para o fundo e restauração. Combinar movimentos e testar isoladamente nos extremos válidos do rig.
3. Cobrir os 20 rostos. Começar por um caso de cada combinação de contorno, cabelo, óculos quando houver, iluminação, enquadramento e abertura de boca. Rever grupos de dois e três participantes e o mesmo rosto em célula menor. Anotar em qual ID, quadro, região e condição o sintoma ocorre.
4. Comparar sequência completa a velocidade normal, câmera lenta e quadros vizinhos. Uma captura isolada não revela tremor. Guardar referência visual permitida fora do histórico Git quando pesada, com identificador e checksum. Distinguir relato sem reprodução, defeito confirmado e melhoria estética.
5. Usar gravidade por impacto. Falha de chamada, tela preta, personagem incorreto ou movimento residual após saída bloqueiam o caso. Rasgo, dentes duplicados ou piscada quebrada em uso normal exigem correção ou alternativa segura. Registrar desvios discretos visíveis só quadro a quadro com prioridade própria.

## V05-27 · Corrigir a região responsável

- **Contorno e orelhas.** Sobrepor o campo à silhueta e às bordas do cabelo, maxilar, pescoço e fundo. Verificar deslocamento fora da imagem, dobras e descontinuidade de escala. Comparar campo original, máscara suavizada na borda e limitação local de rotação. Preservar movimento onde não há defeito.
- **Olhos.** Isolar direção da íris, tamanho da abertura e fechamento da pálpebra. Ensaiar olhar para os extremos durante piscada. A íris deve permanecer sob a pálpebra. Evitar nitidez ou cor dissonante ao cruzar o recorte. Reduzir combinação apenas no rosto que excede seus limites.
- **Boca.** Conferir oclusão, dentes, língua, cantos e integração com o sorriso. Inspecionar o atlas com margem interna, coordenadas limitadas ao recorte e interpolação de textura. `CLAMP_TO_EDGE` na textura inteira não protege sozinho o limite entre recortes vizinhos.
- **Mistura.** Traçar os pesos e a ordem das camadas. Testar cruzamentos de 0,002 e 0,004 e saturação das listas em `Mix`. Avaliar transição contínua, normalização por grupo e prioridade de oclusão sobre sorriso. Comparar o ruído do shader ligado e desligado. Medir custo e textura em movimento.
- **Regeneração mínima.** O fluxo atual seleciona rigs ausentes. Para refazer um defeituoso, criar seleção explícita por ID e saída temporária, comparar e só então substituir o conjunto correspondente. Não apagar o acervo nem regenerar tudo para forçar a execução. Versionar formato, ferramentas, licença e compatibilidade de leitura. Manter alternativa anterior reversível.

## V05-28 e V05-29 · Tempo, expressão e fala

**Atuação.** Usar tempo decorrido real e transições contínuas. Conferir quem escreve o estado entre corrotinas e renderizador, preferindo uma fila de eventos com uma única atualização de pose por quadro ou um estado imutável coerente. Experimentar fases iniciais determinísticas por pessoa e por sessão. Controlar os limites de velocidade, aceleração e amplitude de olhar, inclinação e sobrancelha. Permitir escuta quieta. Piscar e concordar o tempo inteiro também parecem artificiais.

**Boca.** Tomar como referência o áudio efetivamente apresentado ao usuário. Para cada trilha, obter a posição fracionária em passos de `hopSamples`. Interpolar poses adjacentes disponíveis usando o resto da divisão, preservando o fechamento de /p/, /b/ e /m/. Testar ataque e relaxamento diferentes sem atrasar o som. Na ausência de um próximo bloco, distinguir atraso de produção, pausa verdadeira, cancelamento e fim. Medir o efeito antes de introduzir qualquer compensação fixa.

- Manter a posição em amostras da taxa efetiva. Conferir `playbackHeadPosition`, reinício, `flush`, estouro do contador, troca de saída e disponibilidade de timestamp. Não multiplicar novamente pela velocidade quando o relógio já avançou nas amostras da fonte.
- Na troca de fala para risada testar transição curta com prioridade por evento e estabilidade em torno da igualdade de abertura. O som de fundo e a voz do aluno nunca devem mover o personagem. Invalidar callbacks anteriores quando o turno termina.
- Ensaiar “Maybe Bob paid by Monday”, “Five very vivid views” e “We were really ready”, verificando fechamento, lábio inferior, arredondamento e abertura. Medir início, eventos internos e final em pelo menos duas velocidades por rota.
- A expressão recebe uma direção válida do mesmo turno. Se o personagem for interrompido, cessar o gesto anterior suavemente. Não usar o áudio futuro ou o instante de pedir síntese como se já estivesse tocando.

## V05-30 e V05-31 · Tela e acessibilidade

Comparar o controle atual a um agendamento sincronizado com a tela, por exemplo [Choreographer](https://developer.android.com/reference/android/view/Choreographer) com pedidos de renderização à [GLSurfaceView](https://developer.android.com/reference/android/opengl/GLSurfaceView). A thread de desenho mantém a propriedade do contexto GL. Instrumentar tempo real de apresentação e quadros atrasados. Medir 30 fps estáveis antes de aumentar resolução ou cadência. Não aumentar o consumo em repouso sem justificativa. Conferir a documentação de [AudioTrack](https://developer.android.com/reference/android/media/AudioTrack) na versão alvo.

- Fixar a célula de cada participante por identidade e adaptar o recorte ao tamanho real. Evitar salto entre retrato, carregamento e primeiro quadro. Conferir que legendas, estado de microfone, teclado, histórico e botões não cobrem olhos ou boca. Manter foco de acessibilidade e áreas de toque estáveis.
- Testar entrada e saída, rotação quando permitida, minimizar, bloquear, interrupção telefônica, troca de perfil, reconstrução da superfície, falha ao decodificar textura e memória limitada. Liberar texturas e recursos uma única vez. Ao voltar, retomar do estado atual sem reproduzir poses antigas.
- Preservar **Rosto parado**, redução de animações do sistema e ausência de câmera. Com rig ausente, corrompido ou falha de GL, exibir retrato confiável ou identificação legível sem derrubar o áudio. Confirmar que o modo parado deixa de gastar trabalho de animação.
- Preencher a ficha de cada personagem com reprodução, gravidade, parte corrigida, antes/depois e decisão. Comparar identidade, naturalidade, desvio de boca, cadência, memória e consumo com a mesma condição da 0.4. Ver [protocolo](04-validacao-e-entrega.md). Um relatório sem vídeo inspecionado deve declarar a limitação.

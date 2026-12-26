# Fontes e licenças

## Modelos (baixados pelo app)

| Parte | Origem | Licença |
|---|---|---|
| Palavras | NVIDIA Parakeet TDT 0.6B v2, int8 do projeto sherpa-onnx | CC BY 4.0 |
| Sons | mouthfool/wav2vec2-xls-r-300m-english-phoneme, convertido para ONNX int8 | Apache-2.0 |
| Gramática | Unbabel/gec-t5_small, convertido para ONNX int8 | Apache-2.0 |
| Vozes de Grace e Marcus | Kyutai Pocket TTS, int8 para sherpa-onnx, a partir de gravações do CSTR VCTK Corpus; o app leva só o que a rede tirou delas (`assets/slim/voices/pocket/people.slim`) | CC BY 4.0 |
| Vozes de Mei, Sofia, Leila, Elena, Zoe, Noah e Camila | Piper en_US libritts_r (LibriTTS-R, 904 leitores) | CC BY 4.0 |
| Vozes de Olivia, Priya, Lindiwe, Amina, Lily e Rohan | Piper en_GB vctk (CSTR VCTK Corpus, 109 falantes) | CC BY 4.0 |
| Voz do Tom | Piper en_GB northern_english_male (dados OpenSLR 83) | CC BY-SA 4.0 |
| Voz da Dorothy | Piper en_GB cori (Hi-Fi Multi-Speaker TTS Dataset, NVIDIA) | CC BY 4.0 |
| Voz da Aoife | Piper en_GB jenny_dioco: a voz se chama **Jenny (Dioco)** | livre, com crédito a “Jenny (Dioco)” onde o app fala |
| Voz da Isla | Piper en_GB alba (Universidade de Edimburgo) | CC BY 4.0 |
| Voz do Arjun | Piper en_US arctic, só o falante `ksp` do CMU ARCTIC | livre, com o aviso da CMU (em `assets/licences/cmu-arctic.txt`) |
| Conversa livre | Google Gemma 4 E2B, LiteRT-LM | Apache-2.0 |
| Vozes novas, em teste (opcional) | Gradium Phonon 31M e as vozes que vêm com ele, convertidos por onnx-community | Apache-2.0 |
| Voz Qwen, em teste (opcional) | Alibaba Qwen3-TTS 0.6B Base, convertido para ONNX por YofarDev | Apache-2.0 |

## Dentro do APK

| Parte | Origem | Licença |
|---|---|---|
| Dicionário de pronúncia | CMU Pronouncing Dictionary | BSD-2-Clause |
| Frases e traduções | Tatoeba, só de falantes nativos | CC BY 2.0 FR |
| Fim da fala | Silero VAD | MIT |
| Notas de pronúncia | ajustadas com speechocean762 (OpenSLR 101) | CC BY 4.0 |
| Segundo juiz dos sons, em teste | treinado aqui com speechocean762 (OpenSLR 101), resumido com LibriSpeech (OpenSLR 12) e com vozes do Piper (VCTK e LibriTTS-R) | CC BY 4.0 |
| Segundo ouvido | treinado aqui com LibriSpeech (OpenSLR 12 e 31) | CC BY 4.0 |
| Limites do que se corrige: sotaques e palavras lidas pela escrita (`habits.json`, `misread.json`) | medidos aqui com leitores do CSTR VCTK Corpus, com LibriSpeech e com vozes do Piper (LibriTTS-R) | CC BY 4.0 |
| Ouvido das ligações | treinado aqui com LibriSpeech (OpenSLR 12) e as marcas de tempo de Lugosch et al. (Zenodo 2619474) | CC BY 4.0 |
| Som de cada letra, para os lábios (`lips.tsv`) | médias medidas aqui nas vozes sintéticas do app, em `tools/lab/voice_lips.py` | |
| Sons dos lugares | DEMAND (um canal, recortado) | CC BY 4.0 |
| Cachorro, pássaros, risadas, louça e outros | FSD50K, clipes do Freesound | CC0 e CC BY 3.0; cada autor em `assets/licences/sounds.txt` |
| Gente falando ao fundo e avisos de alto-falante | sintetizados com as vozes acima | |
| Sons de jogo | desenhados com código, em `tools/lab/places/build_places.py` | |
| Letras | Gabarito, Atkinson Hyperlegible Next, Andika | OFL 1.1 (textos em `app/src/main/assets/licences`) |
| Ícones | formas do Material Symbols | Apache-2.0 |
| Motores | ONNX Runtime (MIT), sherpa-onnx (Apache-2.0), LiteRT-LM (Apache-2.0), AndroidX e Kotlin (Apache-2.0) | |

Na hora de medir, e só nela, também foram usados: Gemma 4 E4B (leu as frases do banco), UTMOS (naturalidade das vozes),
ECAPA do SpeechBrain (sotaque e semelhança entre vozes), um modelo de idade da audEERING (CC BY-NC-SA, por isso só no
laboratório), o CLAP da LAION (que som é este), as reuniões do AMI Meeting Corpus (quanto dura um “uh”, CC BY 4.0) e o Speech Accent Archive (brasileiros de verdade, CC BY-NC-SA 4.0: só
como prova, nunca para treinar). Leitores do VCTK (CC BY 4.0) dizem até onde vai o sotaque de um nativo. O L2-ARCTIC e o
EpaDB (alunos com cada som marcado, CC BY-NC 4.0) só ensinam no laboratório: nenhuma rede do app aprendeu com eles. Nada disso vai no app.

O pacote `arctic` traz outros falantes, alguns sem licença declarada. O app só usa o `ksp`.

O app mostra estes créditos e os textos completos das licenças em Opções, “Fontes e licenças”.

## Rostos

Todas as pessoas são fictícias. Os retratos foram criados a partir de texto com Z-Image-Turbo
(Apache-2.0); nenhuma foto de gente real foi usada. Os movimentos vieram do LivePortrait (MIT) e do
RAFT (BSD), que rodaram uma única vez, no laboratório. Na 0.5 o BiRefNet lite (MIT) recortou cada pessoa e o LaMa
(Apache-2.0) completou a parede atrás dela. O detector usado foi o YuNet (MIT), e não o
InsightFace, cujos modelos são só para pesquisa.

As vozes já vêm prontas dos projetos acima: nenhuma foi treinada aqui, e nenhuma imita alguém conhecido. As seis da voz
Qwen foram inventadas: o Qwen3-TTS VoiceDesign (Apache-2.0) leu uma descrição escrita de cada pessoa, e o app leva só os
números que resumem o timbre (`assets/qwen`). As crianças falam
com vozes de adultos jovens, em que o tom e a ressonância sobem juntos, como numa garganta menor.

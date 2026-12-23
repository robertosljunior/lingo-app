# Fontes e licenças

## Modelos (baixados pelo app)

| Parte | Origem | Licença |
|---|---|---|
| Palavras | NVIDIA Parakeet TDT 0.6B v2, int8 para sherpa-onnx | CC BY 4.0 |
| Sons | mouthfool/wav2vec2-xls-r-300m-english-phoneme, convertido para ONNX int8 | Apache-2.0 |
| Gramática | Unbabel/gec-t5_small, convertido para ONNX int8 | Apache-2.0 |
| Vozes americanas | Kyutai Pocket TTS, int8 para sherpa-onnx, com gravações do CSTR VCTK Corpus | CC BY 4.0 |
| Vozes britânicas | Piper en_GB (dados OpenSLR 83) | CC BY-SA 4.0 |
| Conversa livre | Google Gemma 4 E2B, LiteRT-LM | Apache-2.0 |

## Dentro do APK

| Parte | Origem | Licença |
|---|---|---|
| Dicionário de pronúncia | CMU Pronouncing Dictionary | BSD-2-Clause |
| Frases e traduções | Tatoeba, só de falantes nativos | CC BY 2.0 FR |
| Fim da fala | Silero VAD | MIT |
| Notas de pronúncia | ajustadas com speechocean762 (OpenSLR 101) | CC BY 4.0 |
| Segundo ouvido | treinado aqui com LibriSpeech (OpenSLR 12 e 31) | CC BY 4.0 |
| Letras | Gabarito, Atkinson Hyperlegible Next, Andika | OFL 1.1 (textos em `app/src/main/assets/licences`) |
| Ícones | formas do Material Symbols | Apache-2.0 |
| Motores | ONNX Runtime (MIT), sherpa-onnx (Apache-2.0), LiteRT-LM (Apache-2.0), AndroidX e Kotlin (Apache-2.0) | |

Na hora de medir, e só nela, também foram usadas as vozes Piper `en_GB-vctk` e `en_US-libritts_r` e o Gemma 4 E4B, que leu
as frases do banco. Nada disso vai no app.

O app mostra estes créditos e os textos completos das licenças em Opções, “Fontes e licenças”.

## Rostos

Todas as pessoas são fictícias. Os retratos foram criados a partir de texto com Z-Image-Turbo
(Apache-2.0); nenhuma foto de gente real foi usada. Os movimentos vieram do LivePortrait (MIT) e do
RAFT (BSD), que rodaram uma única vez, no laboratório. O detector usado foi o YuNet (MIT), e não o
InsightFace, cujos modelos são só para pesquisa.

As vozes partem de gravações públicas feitas para este fim. Elas não imitam nem identificam ninguém.

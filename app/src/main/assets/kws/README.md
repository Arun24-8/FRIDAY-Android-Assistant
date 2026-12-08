# FRIDAY wake-word model

The files in this directory use Sherpa-ONNX's English
` sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01 ` model, downloaded from
the official release:

https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2

The model archive metadata declares Apache License 2.0. This is an open-vocabulary
keyword-spotting model, not a model pretrained specifically for FRIDAY. The sole
keyword in `keywords.txt` (`▁F RI DAY @FRIDAY`) was generated from `FRIDAY` with
Sherpa-ONNX 2.0.3's `text2token` using this model's `tokens.txt` and `bpe.model`, so
it matches the exact BPE tokenization the model expects. The BPE file is needed to
regenerate the keyword file but is not needed at runtime.

Only the quantized encoder, decoder, and joiner are packaged. The app runs wake
detection locally on the device and does not send microphone audio to a server.

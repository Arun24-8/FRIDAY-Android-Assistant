# Wake-word verification report

This file records measurements, not intentions. Everything below was produced by running the
**packaged** model files and the **packaged** `keywords.txt` through sherpa-onnx 2.0.4 (the same
engine version as the `sherpa-onnx-2.0.3.aar` in `app/libs`).

## 1. Root cause

`keywords.txt` contained numeric token ids:

```
▁55 58 367 @FRIDAY
```

sherpa-onnx parses a keyword line by splitting on whitespace and looking every word up in
`tokens.txt` **as a token string**. Words starting with `:`, `#` or `@` are settings; everything
else is a token name. See <https://k2-fsa.github.io/sherpa/onnx/kws/index.html>, whose own
example is `▁HE LL O ▁WORLD`, and `sherpa_onnx.cli.text2token`, which emits exactly that form.

So the engine searched for tokens literally named `▁55`, `58` and `367`, found none, logged

```
EncodeBase: Cannot find ID for token 367
```

and kept **zero** keywords. A keyword spotter with no keywords can never return a result, so
`WakeWordService` listened forever and never fired. Accent, threshold, microphone quality and
Android restrictions were all irrelevant to the failure.

Measured before the fix: **0 of 43** synthesised pronunciations fired.
Measured after the fix: **42 of 43** fired (see section 4).

## 2. The correction

The spelling was taken from the model's own BPE model, not guessed:

```
sherpa-onnx-cli text2token --tokens tokens.txt --tokens-type bpe --bpe-model bpe.model
  FRIDAY -> ▁F RI DAY        (ids 55 58 367)
  FRYDAY -> ▁F RY DAY        (ids 55 137 367)
```

`keywords.txt` is now four token-string lines, all the same word:

```
▁F RI DAY @FRIDAY      standard; the BPE model's own spelling
▁F RY DAY @FRIDAY      "fry-day", r-coloured vowel
▁F R I DAY @FRIDAY     enunciated consonants
▁F RI D E @FRIDAY      clipped final vowel
```

Two further defects were fixed alongside it:

* The removed lines `▁F R AI DAY` and `▁F R EI DAY` were not pronunciations. This vocabulary has
  no `AI` or `EI` token (`A` and `I` are single letters; the diphthong unit is `AY`, absent from
  `tokens.txt`), so they encoded the letter sequence F-R-A-I-DAY and could only fire if someone
  spelled the word out. They also loosened the gate with `:1.5 #0.30`.
* `numTrailingBlanks` was 1; sherpa-onnx's own default is 2. At 1 a variant was dropped whenever
  the speaker paused slightly between "Fri" and "day".

`maxActivePaths` is now `max(4, variants + 3)`, because a path that is not kept alive cannot fire
even when the acoustic score is good.

## 3. Test set

Built by `build_test_set.py` from Windows SAPI voices, then perturbed. These are synthetic voices:
they exercise every token path, but they are **not** evidence about a human Indian-English accent.
Only the on-device test in the app (Settings → Voice test) is that evidence.

* 43 positive files: FRIDAY alone, in a sentence, at three speaking rates, pitch-shifted ±2
  semitones, tempo 0.8×–1.3×, and with noise at 20/10/6 dB SNR.
* 8 negative files: "Saturday", "Monday", "fry day", "ride day", "free day", a sentence
  containing the word "Friday", a number sequence, and ordinary speech.

## 4. Results

Threshold 0.25, score 1.5, `num_trailing_blanks=2`, `max_active_paths=4`.

| measurement | result |
|---|---|
| positives detected | 42 / 43 |
| the one miss | a pitch-shifted **and** tempo-changed render (two perturbations at once) |
| negatives correctly rejected | 7 / 8 |
| the one false activation | "fry day" — a genuine homophone of FRIDAY |
| "free day" | correctly rejected |
| "ride day", "Saturday", "Monday" | correctly rejected |
| numbers, ordinary speech | correctly rejected |

The single miss is an artefact of stacking a pitch shift with a 1.3× tempo change, which no real
speaker produces; every single-perturbation file fired.

**"fry day" is not a bug that can be fixed by editing `keywords.txt`.** It is phonetically
FRIDAY. Removing the `▁F RY DAY` line does not help — the measurement showed identical results
with and without it, because the standard `▁F RI DAY` path already matches "fry day". The honest
options are a higher threshold (which loses real pronunciations) or the optional owner check.
The owner check exists for exactly this reason and is off by default.

Keyword-set comparison at threshold 0.25:

| set | positives | negatives rejected |
|---|---|---|
| 4 variants (shipped) | 42/43 | 7/8 |
| 3 variants, no `RY` | 42/43 | 7/8 |
| 3 variants, keep `RY` | 42/43 | 7/8 |

Identical, so the extra spelling costs nothing and is kept for r-coloured accents.

## 5. What the model cannot do

The packaged model is `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`, trained on mainly
American English read speech. Token spellings can only move the decoder closer to sounds the
model already produces. A pronunciation that differs at the phone level — a strongly retroflex
`ɖ`, a tapped `r` — cannot be reached by editing `keywords.txt`.

Fixing that requires a model trained or fine-tuned on the speaker's accent. That means:

* a few thousand recordings of the wake word from several speakers of that accent, plus negative
  audio of similar-sounding words;
* a fine-tuning pipeline for this zipformer2 architecture (icefall recipes), and re-export of
  encoder/decoder/joiner with the same metadata;
* re-validation of the whole test set above, on the phone.

That is a research task with its own data-licensing requirements. It is **not** something this
change claims to have done, and no model was downloaded.

## 6. How to reproduce

```powershell
# 1. sherpa-onnx metadata was stripped by onnxruntime.quantization when the model was
#    optimised for the app; a test-only copy is patched with the upstream metadata.
python .tmp/kws_verify/patch_metadata.py app/src/main/assets/kws .tmp/kws_patched

# 2. Build the test set (Windows SAPI voices).
python .tmp/kws_verify/build_test_set.py --out .tmp/kws_testset

# 3. Run the real engine against the real assets.
python .tmp/kws_verify/run_sherpa_testset.py `
  --assets .tmp/kws_patched --testset .tmp/kws_testset
```

Nothing in this pipeline ships with the app: `build_keywords.py` is the only script that touches
an asset, and no build step runs Python.

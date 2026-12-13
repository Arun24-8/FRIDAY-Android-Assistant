"""Regenerates keywords.txt for the FRIDAY wake word.

Run with Python 3 (UTF-8) after editing VARIANTS, then run the unit tests:

    python build_keywords.py

## The bug this file fixed

sherpa-onnx does **not** accept numeric token ids in a keyword line. Each space-separated word
is looked up in `tokens.txt` as a token *string*
(see https://k2-fsa.github.io/sherpa/onnx/kws/index.html and `sherpa_onnx.cli.text2token`,
which emits `▁HE LL O ▁WORLD`). The previous revision shipped lines such as

    ▁55 58 367 @FRIDAY

so sherpa tried to look up the tokens `▁55`, `58` and `367`, logged
`Cannot find ID for token 367`, and kept zero keywords. With no keyword loaded, the spotter
can never report a result, which is exactly the reported "FRIDAY never wakes" behaviour.

The spelling below is what the model's own BPE model produces for the word FRIDAY, confirmed by
`sherpa-onnx-cli text2token --bpe-model bpe.model`:

    FRIDAY -> ▁F RI DAY

## Variants

Every line is the SAME wake word. They differ only in how the middle of the word is spelled in
this vocabulary; a line does not teach the acoustic model an accent, it changes which token
path the decoder may match. All variants carry the same score and threshold.

    ▁F RI DAY      "fr-ai-day", the standard and the BPE model's own spelling
    ▁F RY DAY      "fry-day": the r-coloured vowel realisations (Frriday / Fryday) land here
    ▁F R I DAY     enunciated consonants, common in careful Indian English
    ▁F RI D E      clipped final vowel ("friday")

`sherpa-onnx-cli text2token` confirms `FRYDAY -> ▁F RY DAY` (ids 55 137 367).
"""

import pathlib
import sys

# BPE word-boundary marker (U+2581). It must be real UTF-8, never "?" or "\u2581".
WORD_START = "\u2581"

# Label appended to every line so logcat and the recognizer show which variant fired.
PHRASE = "@FRIDAY"

# (token pieces, boost, threshold). None inherits KeywordSpotterConfig's values
# (score 1.5, threshold from WakeWordSensitivity in WakeWordService).
VARIANTS = [
    # Standard: what the BPE model produces for "FRIDAY".
    ((WORD_START + "F", "RI", "DAY"), None, None),
    # r-coloured vowel: "fry-day", "frriday", "fridai" spoken quickly.
    ((WORD_START + "F", "RY", "DAY"), None, None),
    # Enunciated: each consonant separated.
    ((WORD_START + "F", "R", "I", "DAY"), None, None),
    # Clipped final vowel: "friday".
    ((WORD_START + "F", "RI", "D", "E"), None, None),
]


def load_tokens(path):
    tokens = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("<"):
            continue
        token, _, index = line.rpartition(" ")
        if token and index.isdigit():
            tokens[token] = int(index)
    return tokens


def render(pieces, boost, threshold):
    line = " ".join(pieces) + " " + PHRASE
    if boost is not None:
        line += f" :{boost}"
    if threshold is not None:
        line += f" #{threshold}"
    return line


def main():
    here = pathlib.Path(__file__).resolve().parent
    tokens = load_tokens(here / "tokens.txt")
    lines = []
    for pieces, boost, threshold in VARIANTS:
        missing = [piece for piece in pieces if piece not in tokens]
        if missing:
            print(f"skip (not in tokens.txt): {missing}")
            continue
        lines.append(render(pieces, boost, threshold))
    if not lines:
        print("no wake words could be encoded; leaving keywords.txt unchanged")
        return 1
    output = "\n".join(lines) + "\n"
    (here / "keywords.txt").write_text(output, encoding="utf-8", newline="\n")
    print(output, end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())

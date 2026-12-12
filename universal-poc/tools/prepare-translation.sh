#!/usr/bin/env bash
set -euo pipefail
# Bound network stalls in the translation preparation subprocess as well.
function curl() {
  command curl --connect-timeout 30 --max-time 900 --retry-max-time 1800 "$@"
}
output="${1:?asset directory required}"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
curl -fsSL --retry 3 'https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b12868' -o "$scratch/llama.tar.gz"
printf '%s  %s\n' '1d7075ace6b91eb508c517d688aae91f28d541722bfca71cd7adf78ccd5d60c8' "$scratch/llama.tar.gz" | sha256sum -c
mkdir -p build/llama.cpp "$output"
tar -xzf "$scratch/llama.tar.gz" --strip-components=1 -C build/llama.cpp
cp build/llama.cpp/LICENSE "$output/llama.cpp-LICENSE.txt"
python3 -m pip install --timeout 30 --retries 3 --quiet --target "$scratch/python" sentencepiece==0.2.1
while read -r pair name hash url; do
  curl -fsSL --retry 3 "$url" -o "$scratch/$pair-$name"
  printf '%s  %s\n' "$hash" "$scratch/$pair-$name" | sha256sum -c
done < tools/opus-tokenizers.lock
PYTHONPATH="$scratch/python" python3 - "$scratch" "$output" <<'PY'
import json
from pathlib import Path
import sys

import sentencepiece as sp

scratch, assets = map(Path, sys.argv[1:])
for pair in ("ru-en", "en-ru", "en-zh", "zh-en"):
    model = sp.SentencePieceProcessor(model_file=str(scratch / f"{pair}-source.spm"))
    vocab = json.loads((scratch / f"{pair}-vocab.json").read_text())
    source = [[model.id_to_piece(i), model.get_score(i)]
              for i in range(model.get_piece_size()) if not model.is_control(i)]
    (assets / f"opus-{pair}.json").write_text(json.dumps({"source": source, "vocab": vocab},
        ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
PY
cp tools/translation-NOTICE.txt "$output/translation-NOTICE.txt"

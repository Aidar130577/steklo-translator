#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
# Bound stalled downloads; retry only within curl’s retry budget.
# Large model transfers retain a generous per-attempt timeout.
function curl() {
  command curl --connect-timeout 30 --max-time 900 --retry-max-time 1800 "$@"
}
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
curl --fail --silent --show-error --location --retry 3 \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-static-link-onnxruntime-2.0.3.aar \
  -o "$scratch/sherpa.aar"
curl --fail --silent --show-error --location --retry 3 \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2 \
  -o "$scratch/whisper.tar.bz2"
curl --fail --silent --show-error --location --retry 3 \
  https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip -o "$scratch/vosk-ru.zip"
curl --fail --silent --show-error --location --retry 3 \
  https://alphacephei.com/vosk/models/vosk-model-small-kz-0.42.zip -o "$scratch/vosk-kz.zip"
curl --fail --silent --show-error --location --retry 3 \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx \
  -o "$scratch/campplus.onnx"
(
  cd "$scratch"
  sha256sum -c <<'SUMS'
7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4  sherpa.aar
911b2083efd7c0dca2ac3b358b75222660dc09fb716d64fbfc417ba6c99ff3de  whisper.tar.bz2
b6d6bfe6195c866805bd18b1f56723e4d2ba4866e81df1481006d0c5704fda4f  vosk-kz.zip
961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4  vosk-ru.zip
53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b  campplus.onnx
SUMS
)
output=build/whisper
mkdir -p "$output"
# Rebuild generated assets to avoid obsolete files from previous builds.
rm -rf -- "$output/assets"
mkdir -p "$output/assets"
mv "$scratch/sherpa.aar" "$output/sherpa.aar"
tar -xjf "$scratch/whisper.tar.bz2" -C "$output/assets" --strip-components=1 \
  sherpa-onnx-whisper-base/base-encoder.int8.onnx \
  sherpa-onnx-whisper-base/base-decoder.int8.onnx \
  sherpa-onnx-whisper-base/base-tokens.txt
curl --fail --silent --show-error --location --retry 3 \
  https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v2.0.3/LICENSE -o "$output/assets/sherpa-onnx-LICENSE.txt"
curl --fail --silent --show-error --location --retry 3 \
  https://raw.githubusercontent.com/openai/whisper/v20240930/LICENSE -o "$output/assets/whisper-LICENSE.txt"
unzip -q -o "$scratch/vosk-kz.zip" -d "$output/assets"
printf '%s\n' 'vosk-model-small-kz-0.42' > "$output/assets/vosk-model-small-kz-0.42/uuid"
curl --fail --silent --show-error --location --retry 3 \
  https://raw.githubusercontent.com/alphacep/vosk-api/master/COPYING -o "$output/assets/vosk-LICENSE.txt"
unzip -q -o "$scratch/vosk-ru.zip" -d "$output/assets"
printf '%s\n' 'vosk-model-small-ru-0.22' > "$output/assets/vosk-model-small-ru-0.22/uuid"
mv "$scratch/campplus.onnx" "$output/assets/campplus.onnx"
curl --fail --silent --show-error --location --retry 3 \
  https://raw.githubusercontent.com/modelscope/3D-Speaker/main/LICENSE -o "$output/assets/3d-speaker-LICENSE.txt"
bash tools/prepare-translation.sh "$output/assets"

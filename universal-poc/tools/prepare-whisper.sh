#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
curl --fail --silent --show-error --location --retry 3 \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-static-link-onnxruntime-2.0.3.aar \
  -o "$scratch/sherpa.aar"
curl --fail --silent --show-error --location --retry 3 \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2 \
  -o "$scratch/whisper.tar.bz2"
(
  cd "$scratch"
  sha256sum -c <<'SUMS'
7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4  sherpa.aar
c46116994e539aa165266d96b325252728429c12535eb9d8b6a2b10f129e66b1  whisper.tar.bz2
SUMS
)
output=build/whisper
mkdir -p "$output/assets"
mv "$scratch/sherpa.aar" "$output/sherpa.aar"
tar -xjf "$scratch/whisper.tar.bz2" -C "$output/assets" --strip-components=1 \
  sherpa-onnx-whisper-tiny/tiny-encoder.int8.onnx \
  sherpa-onnx-whisper-tiny/tiny-decoder.int8.onnx \
  sherpa-onnx-whisper-tiny/tiny-tokens.txt
curl --fail --silent --show-error --location --retry 3 \
  https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v2.0.3/LICENSE -o "$output/assets/sherpa-onnx-LICENSE.txt"
curl --fail --silent --show-error --location --retry 3 \
  https://raw.githubusercontent.com/openai/whisper/v20240930/LICENSE -o "$output/assets/whisper-LICENSE.txt"

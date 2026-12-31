#!/usr/bin/env bash
# Downloads the speech and voice files that are too big for the repo (about 360 MB) and checks every one.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); assets=$root/android/app/src/main/assets; libs=$root/android/app/libs
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
sherpa=https://github.com/k2-fsa/sherpa-onnx/releases/download

get() { curl -fsSL --retry 3 -o "$work/$1" "$3"; echo "$2  $work/$1" | sha256sum -c --quiet; }
get lib.aar 0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087 $sherpa/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar &  a=$!
get hearing.zip 30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498 https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip &  b=$!
get slow.tar.bz2 986f8279096a8feeba7debbb229c9d878cb52caed46ad53279b2a0557bf121d7 $sherpa/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2 &  c=$!
get fast.tar.bz2 82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427 $sherpa/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2 &  d=$!
for one in $a $b $c $d; do wait "$one"; done

mkdir "$work/hearing" "$work/slow" "$work/fast"
unzip -q "$work/hearing.zip" -d "$work/hearing"
tar xjf "$work/slow.tar.bz2" -C "$work/slow" --strip-components=1
tar xjf "$work/fast.tar.bz2" -C "$work/fast" --strip-components=1

mkdir -p "$libs" "$assets/hearing" "$assets/voices/slow" "$assets/voices/fast"
cp "$work/lib.aar" "$libs/sherpa-onnx-2.0.4.aar"
cp -r "$work"/hearing/vosk-model-small-en-us-0.15/. "$assets/hearing/"
cp "$work"/slow/{model.int8.onnx,voices.bin,tokens.txt,lexicon-us-en.txt} "$assets/voices/slow/"
cp "$work"/fast/{duration_predictor,text_encoder,vector_estimator,vocoder}.int8.onnx "$work"/fast/{tts.json,unicode_indexer.bin,voice.bin} "$assets/voices/fast/"
cd "$assets" && sha256sum -c --quiet "$root/scripts/models.sha256"
echo "All speech and voice files are in place."

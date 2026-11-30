#!/usr/bin/env bash
# Downloads the OpenCV face models used by face search into files_storage/models (or the directory given).
#   YuNet (face detection, MIT licence)  and  SFace (face recognition, Apache-2.0 licence) from opencv_zoo.
set -euo pipefail
DIR="${1:-$(dirname "$0")/../files_storage/models}"
mkdir -p "$DIR"
BASE=https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models
fetch() {
  local path=$1 sha=$2 out="$DIR/$(basename "$1")"
  if [ -f "$out" ] && echo "$sha  $out" | sha256sum -c --status; then echo "ok   $out"; return; fi
  echo "get  $out"
  curl -fL --retry 3 -o "$out" "$BASE/$path"
  echo "$sha  $out" | sha256sum -c
}
fetch face_detection_yunet/face_detection_yunet_2023mar.onnx  8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4
fetch face_recognition_sface/face_recognition_sface_2021dec.onnx 0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79

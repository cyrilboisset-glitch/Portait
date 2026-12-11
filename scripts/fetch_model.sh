#!/usr/bin/env bash
# Télécharge Depth Anything V2 « Small » (ONNX, licence Apache-2.0) et le place dans les assets de l'application.
#
#   ./scripts/fetch_model.sh              # variante float32 (≈ 99 Mo, recommandée)
#   ./scripts/fetch_model.sh quantized    # variante quantifiée (≈ 27 Mo, qualité à vérifier)
#
# ATTENTION : seul le modèle « Small » est sous licence Apache-2.0. Les modèles Base/Large/Giant de
# Depth Anything V2 sont sous licence CC-BY-NC (usage non commercial) : ne pas les utiliser ici.
set -euo pipefail

VARIANT="${1:-fp32}"
REPO="onnx-community/depth-anything-v2-small"
case "$VARIANT" in
  fp32)      FILE="model.onnx" ;;
  quantized) FILE="model_quantized.onnx" ;;
  *) echo "Usage : $0 [fp32|quantized]" >&2; exit 1 ;;
esac

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/app/src/main/assets/models/depth_anything_v2_small.onnx"
URL="https://huggingface.co/$REPO/resolve/main/onnx/$FILE"

mkdir -p "$(dirname "$DEST")"
echo "Téléchargement : $URL"
curl --fail --location --retry 3 --progress-bar -o "$DEST.part" "$URL"

SIZE=$(wc -c < "$DEST.part")
if [ "$SIZE" -lt 10000000 ]; then
  echo "Fichier trop petit ($SIZE octets) : le téléchargement a échoué ou l'URL a changé." >&2
  rm -f "$DEST.part"
  exit 1
fi
mv "$DEST.part" "$DEST"

echo "OK : $DEST ($SIZE octets)"
if command -v sha256sum >/dev/null 2>&1; then sha256sum "$DEST"; elif command -v shasum >/dev/null 2>&1; then shasum -a 256 "$DEST"; fi
echo "Recompilez l'application : ./gradlew assembleDebug"

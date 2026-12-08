#!/usr/bin/env bash
set -euo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
set -a
source "${NEATRIDE_CONFIG:-$root/.env}"
set +a
: "${NEATRIDE_CAMERA_DEVICE:?Set the camera device in .env}"
[[ -e "$NEATRIDE_CAMERA_DEVICE" ]] || { echo 'Camera device does not exist.' >&2; exit 1; }
exec gst-launch-1.0 -e v4l2src device="$NEATRIDE_CAMERA_DEVICE"   ! "video/x-raw,format=YUY2,width=${CAMERA_WIDTH:-640},height=${CAMERA_HEIGHT:-480},framerate=30/1"   ! videoconvert ! video/x-raw,format=NV12   ! tcpserversink host=127.0.0.1 port="${CAMERA_PORT:-6000}" sync=false

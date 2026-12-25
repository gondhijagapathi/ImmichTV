#!/usr/bin/env bash
set -euo pipefail

# Regenerates docs/screenshots/*.jpg by running the app's Compose TV screens headlessly
# through Robolectric Native Graphics against tools/mock-immich-server with the CC0 StockSnap
# demo photo library (--seed 16).

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PHOTOS_DIR="${IMMICHTV_DEMO_PHOTOS:-$HOME/.cache/mock-immich-server/demo-photos}"
OUTPUT_DIR="${IMMICHTV_SCREENSHOTS_DIR:-$ROOT_DIR/docs/screenshots}"
SEED="${IMMICHTV_DEMO_SEED:-16}"
PORT="${IMMICHTV_MOCK_PORT:-}"

if ! command -v magick >/dev/null 2>&1; then
    echo "Error: ImageMagick 7 ('magick') is required by mock-immich-server." >&2
    exit 1
fi

if [ ! -d "$PHOTOS_DIR/people" ] || [ -z "$(ls -A "$PHOTOS_DIR/people" 2>/dev/null)" ]; then
    echo "Fetching CC0 demo photos into $PHOTOS_DIR..."
    python3 "$ROOT_DIR/tools/mock-immich-server/fetch_demo_photos.py" "$PHOTOS_DIR"
fi

if [ -z "$PORT" ]; then
    PORT="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')"
fi

SERVER_LOG="$(mktemp)"
cleanup() {
    if [ -n "${SERVER_PID:-}" ]; then
        kill "$SERVER_PID" 2>/dev/null || true
        wait "$SERVER_PID" 2>/dev/null || true
    fi
    rm -f "$SERVER_LOG"
}
trap cleanup EXIT

echo "Starting mock Immich server on http://127.0.0.1:$PORT (seed $SEED)..."
python3 "$ROOT_DIR/tools/mock-immich-server/mock_immich_server.py" \
    --photos "$PHOTOS_DIR" \
    --seed "$SEED" \
    --port "$PORT" >"$SERVER_LOG" 2>&1 &
SERVER_PID=$!

for _ in $(seq 1 120); do
    if curl -fsS "http://127.0.0.1:$PORT/api/server/ping" >/dev/null 2>&1; then
        break
    fi
    if ! kill -0 "$SERVER_PID" 2>/dev/null; then
        cat "$SERVER_LOG" >&2
        echo "Error: mock Immich server exited early." >&2
        exit 1
    fi
    sleep 0.5
done

if ! curl -fsS "http://127.0.0.1:$PORT/api/server/ping" >/dev/null 2>&1; then
    cat "$SERVER_LOG" >&2
    echo "Error: mock Immich server did not become ready in time." >&2
    exit 1
fi

echo "Rendering screenshots into $OUTPUT_DIR..."
cd "$ROOT_DIR"
./gradlew :app:testDebugUnitTest \
    --tests "com.jagapathi.immichtv.screenshots.ReadmeScreenshotGenerator" \
    -Dimmichtv.generateScreenshots=true \
    -Dimmichtv.screenshots.serverUrl="http://127.0.0.1:$PORT" \
    -Dimmichtv.screenshots.outputDir="$OUTPUT_DIR" \
    --rerun-tasks

echo "Updated screenshots in $OUTPUT_DIR:"
ls -lh "$OUTPUT_DIR"/*.jpg

if [ "$OUTPUT_DIR" = "$ROOT_DIR/docs/screenshots" ]; then
    FASTLANE_IMAGES="$ROOT_DIR/fastlane/metadata/android/en-US/images"
    mkdir -p "$FASTLANE_IMAGES/tvScreenshots" "$FASTLANE_IMAGES/phoneScreenshots"
    FASTLANE_SHOTS=(timeline scrubber photo details albums search)
    for i in "${!FASTLANE_SHOTS[@]}"; do
        n=$((i + 1))
        src="$OUTPUT_DIR/${FASTLANE_SHOTS[$i]}.jpg"
        if [ -f "$src" ]; then
            cp "$src" "$FASTLANE_IMAGES/tvScreenshots/${n}.jpg"
            cp "$src" "$FASTLANE_IMAGES/phoneScreenshots/${n}.jpg"
        fi
    done
    echo "Synced Fastlane screenshots under $FASTLANE_IMAGES"
fi

#!/usr/bin/env bash
# Run one T3 client scenario in Docker + Xvfb + Mesa llvmpipe.
#
#   ./gradle/t3_client/run.sh mixin-contract-client
#
# The host needs Docker and an existing ~/.gradle cache. A hardlink copy is
# created at ~/.gradle-t3 so container Gradle locks never collide with the
# host build; set AE2E_T3_GRADLE_HOME to use another directory.
set -euo pipefail

SCENARIO=${1:-mixin-contract-client}
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
IMAGE=${AE2E_T3_IMAGE:-ae2e/t3-client:latest}
GRADLE_HOME=${AE2E_T3_GRADLE_HOME:-$HOME/.gradle-t3}

if [ ! -d "$GRADLE_HOME" ]; then
  printf 't3-client: creating isolated Gradle home %s\n' "$GRADLE_HOME"
  cp -al "$HOME/.gradle" "$GRADLE_HOME" 2>/dev/null || cp -a "$HOME/.gradle" "$GRADLE_HOME"
fi

docker build -q -t "$IMAGE" "$HERE" >/dev/null

exec docker run --rm \
  --user "$(id -u):$(id -g)" \
  -e HOME=/tmp \
  -e GRADLE_USER_HOME=/gradle \
  -v "$REPO:/work" \
  -v "$GRADLE_HOME:/gradle" \
  -w /work \
  --entrypoint bash "$IMAGE" -lc '
    Xvfb :99 -screen 0 1280x720x24 >/tmp/xvfb.log 2>&1 &
    sleep 2
    export DISPLAY=:99
    export LIBGL_ALWAYS_SOFTWARE=1
    ./gradlew --no-daemon clientScenarioTest -Pscenario='"$SCENARIO"'
  '

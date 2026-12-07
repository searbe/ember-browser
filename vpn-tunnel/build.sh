#!/usr/bin/env bash
# Builds libs/tunnel.aar, the in-app WireGuard tunnel, from the Go code in go/.
# Run it through the build container, from Android/:  ../dev vpn-tunnel/build.sh
set -euo pipefail
cd "$(dirname "$0")/go"
go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
go test -count=1 ./...
mkdir -p ../libs
gomobile bind -target=android/arm64,android/amd64 -androidapi 28 -ldflags="-s -w" -o ../libs/tunnel.aar .

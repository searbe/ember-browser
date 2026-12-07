# vpn-tunnel

A WireGuard tunnel that runs inside the browser, without Android's system VPN slot.

- `go/`: the tunnel and the loopback proxy that leads into it. `go test ./...` proves that traffic sent to the
  proxy travels through the tunnel.
- `libs/tunnel.aar`: the built Android library the app depends on. It is checked in so that building the app
  does not need Go.
- `build.sh`: rebuilds the library. From `Android/`: `../dev vpn-tunnel/build.sh`.

The app side is `app/src/main/java/com/duckduckgo/app/browser/vpn/BrowserTunnel.kt`.

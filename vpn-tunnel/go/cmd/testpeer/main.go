// Command testpeer stands in for a VPN provider when trying the tunnel on an emulator. It runs a WireGuard
// peer whose only service is a web page at 10.9.0.1, an address that exists nowhere but inside the tunnel,
// and prints the configuration the browser needs to reach it.
package main

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"net/netip"
	"time"

	"golang.org/x/crypto/curve25519"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

func key() (private, public []byte) {
	private = make([]byte, 32)
	if _, err := rand.Read(private); err != nil {
		log.Fatal(err)
	}
	public, err := curve25519.X25519(private, curve25519.Basepoint)
	if err != nil {
		log.Fatal(err)
	}
	return private, public
}

func main() {
	port := flag.Int("port", 51877, "UDP port to listen on")
	endpoint := flag.String("endpoint", "10.0.2.2", "address the browser reaches this machine at")
	flag.Parse()

	peerPrivate, peerPublic := key()
	clientPrivate, clientPublic := key()

	tun, tnet, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.9.0.1")}, nil, 1280)
	if err != nil {
		log.Fatal(err)
	}
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "peer: "))
	uapi := fmt.Sprintf("private_key=%s\nlisten_port=%d\npublic_key=%s\nallowed_ip=10.9.0.2/32\n",
		hex.EncodeToString(peerPrivate), *port, hex.EncodeToString(clientPublic))
	if err := dev.IpcSet(uapi); err != nil {
		log.Fatal(err)
	}
	if err := dev.Up(); err != nil {
		log.Fatal(err)
	}
	listener, err := tnet.ListenTCP(&net.TCPAddr{Port: 80})
	if err != nil {
		log.Fatal(err)
	}
	fmt.Printf("[Interface]\nPrivateKey = %s\nAddress = 10.9.0.2/32\n\n[Peer]\nPublicKey = %s\nEndpoint = %s:%d\nAllowedIPs = 0.0.0.0/0\n",
		base64.StdEncoding.EncodeToString(clientPrivate), base64.StdEncoding.EncodeToString(peerPublic), *endpoint, *port)
	log.Fatal(http.Serve(listener, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		log.Printf("request for %s from %s", r.URL.Path, r.RemoteAddr)
		// A file that takes a while to arrive, for trying downloads that outlast the tab that started them.
		if r.URL.Path == "/file" {
			w.Header().Set("Content-Disposition", "attachment; filename=tunnel-test.bin")
			w.Header().Set("Content-Type", "application/octet-stream")
			w.Header().Set("Content-Length", fmt.Sprint(3000*4096))
			for i := 0; i < 3000; i++ {
				if _, err := w.Write(make([]byte, 4096)); err != nil {
					return
				}
				w.(http.Flusher).Flush()
				time.Sleep(100 * time.Millisecond)
			}
			return
		}
		fmt.Fprintf(w, "<!doctype html><meta name=viewport content='width=device-width'><h2>Inside the tunnel</h2><p>Seen from %s</p><p><a href='/file'>TUNNELFILE</a></p>", r.RemoteAddr)
	})))
}

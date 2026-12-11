package tunnel

import (
	"bufio"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"testing"
	"time"

	"golang.org/x/crypto/curve25519"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

const insideAddress = "10.9.0.1"

func newKey(t *testing.T) (private, public []byte) {
	t.Helper()
	private = make([]byte, 32)
	if _, err := rand.Read(private); err != nil {
		t.Fatal(err)
	}
	public, err := curve25519.X25519(private, curve25519.Basepoint)
	if err != nil {
		t.Fatal(err)
	}
	return private, public
}

// startPeer stands in for a VPN provider: a second WireGuard device whose only reachable service is a web
// server at an address that exists nowhere but inside the tunnel.
func startPeer(t *testing.T, private, clientPublic []byte, port int) {
	t.Helper()
	tun, tnet, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr(insideAddress)}, nil, 1280)
	if err != nil {
		t.Fatal(err)
	}
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "peer: "))
	uapi := fmt.Sprintf("private_key=%s\nlisten_port=%d\npublic_key=%s\nallowed_ip=10.9.0.2/32\n",
		hex.EncodeToString(private), port, hex.EncodeToString(clientPublic))
	if err := dev.IpcSet(uapi); err != nil {
		t.Fatal(err)
	}
	if err := dev.Up(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(dev.Close)
	listener, err := tnet.ListenTCP(&net.TCPAddr{Port: 80})
	if err != nil {
		t.Fatal(err)
	}
	go http.Serve(listener, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprintf(w, "inside the tunnel, seen from %s", r.RemoteAddr)
	}))
}

func TestTrafficSentToTheProxyTravelsThroughTheTunnel(t *testing.T) {
	const port = 51877
	peerPrivate, peerPublic := newKey(t)
	clientPrivate, clientPublic := newKey(t)
	startPeer(t, peerPrivate, clientPublic, port)

	config := fmt.Sprintf(`
[Interface]
PrivateKey = %s
Address = 10.9.0.2/32

[Peer]
PublicKey = %s
Endpoint = 127.0.0.1:%d
AllowedIPs = 0.0.0.0/0
`, base64.StdEncoding.EncodeToString(clientPrivate), base64.StdEncoding.EncodeToString(peerPublic), port)

	proxy, err := Start(config, "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(Stop)
	if !IsRunning() {
		t.Fatal("the tunnel should be reported as running")
	}

	body := fetchThroughProxy(t, proxy, insideAddress, 80)
	if !strings.Contains(body, "inside the tunnel, seen from 10.9.0.2") {
		t.Fatalf("the page did not come through the tunnel: %q", body)
	}
	if got := ContactedAddress(insideAddress); got != insideAddress {
		t.Fatalf("the address reached through the tunnel was recorded as %q", got)
	}
	if got := ContactedAddress("never.example"); got != "" {
		t.Fatalf("a host nothing was sent to has the address %q", got)
	}

	Stop()
	if IsRunning() {
		t.Fatal("the tunnel should be reported as stopped")
	}
	if conn, err := net.DialTimeout("tcp", proxy, time.Second); err == nil {
		conn.Close()
		t.Fatal("the proxy should stop accepting connections with the tunnel")
	}
}

func TestAConfigurationWithoutAnAddressIsRefused(t *testing.T) {
	if _, err := Start("[Interface]\nPrivateKey = "+base64.StdEncoding.EncodeToString(make([]byte, 32)), "127.0.0.1:0"); err == nil {
		Stop()
		t.Fatal("expected an error")
	}
}

// fetchThroughProxy speaks SOCKS5 by hand, the way the browser's network stack does, and then HTTP.
func fetchThroughProxy(t *testing.T, proxy, host string, port int) string {
	t.Helper()
	conn, err := net.DialTimeout("tcp", proxy, 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(20 * time.Second))
	conn.Write([]byte{5, 1, 0})
	greeting := make([]byte, 2)
	if _, err := io.ReadFull(conn, greeting); err != nil {
		t.Fatal(err)
	}
	request := append([]byte{5, 1, 0, 3, byte(len(host))}, host...)
	request = append(request, byte(port>>8), byte(port))
	conn.Write(request)
	answer := make([]byte, 10)
	if _, err := io.ReadFull(conn, answer); err != nil {
		t.Fatal(err)
	}
	if answer[1] != 0 {
		t.Fatalf("the proxy refused the connection: code %d", answer[1])
	}
	fmt.Fprintf(conn, "GET / HTTP/1.0\r\nHost: %s\r\n\r\n", host)
	response, err := http.ReadResponse(bufio.NewReader(conn), nil)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	body, _ := io.ReadAll(response.Body)
	return string(body)
}

func TestAGeneratedKeyPairIsAccepted(t *testing.T) {
	pair, err := GenerateKeyPair()
	if err != nil {
		t.Fatal(err)
	}
	private, public, found := strings.Cut(pair, "\n")
	if !found {
		t.Fatalf("expected two keys, got %q", pair)
	}
	rawPrivate, _ := base64.StdEncoding.DecodeString(private)
	rawPublic, _ := base64.StdEncoding.DecodeString(public)
	derived, err := curve25519.X25519(rawPrivate, curve25519.Basepoint)
	if err != nil || len(rawPublic) != 32 || string(derived) != string(rawPublic) {
		t.Fatal("the public key does not belong to the private key")
	}
}

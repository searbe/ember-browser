// Package tunnel runs a WireGuard tunnel inside the app, without the operating system's VPN slot.
//
// Android gives one app at a time the system VPN. A browser that wants its own route while another VPN
// holds that slot has to carry the tunnel itself. This package does that: the WireGuard device and the
// network stack behind it live in the app's memory, and the only way in is a SOCKS5 proxy on the loopback
// address. Traffic sent to the proxy leaves through the tunnel. The tunnel's own packets leave the phone
// the ordinary way, so they follow whatever the operating system routes them through.
package tunnel

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"

	"golang.org/x/crypto/curve25519"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

type running struct {
	dev      *device.Device
	net      *netstack.Net
	listener net.Listener
	dns      []netip.Addr
	// The address each host was last reached at through the tunnel.
	contacted map[string]string
}

// Enough hosts for a long session. Past this the record starts again.
const contactedLimit = 2000

var (
	mu      sync.Mutex
	current *running
)

// Start brings up the tunnel described by config, a WireGuard configuration in the usual wg-quick form,
// and serves a SOCKS5 proxy on listen (for example "127.0.0.1:0"). It returns the address the proxy is
// listening on. A tunnel that is already up is replaced.
func Start(config string, listen string) (string, error) {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()

	parsed, err := parseConfig(config)
	if err != nil {
		return "", err
	}
	tun, tnet, err := netstack.CreateNetTUN(parsed.addresses, parsed.dns, parsed.mtu)
	if err != nil {
		return "", fmt.Errorf("creating the network stack: %w", err)
	}
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "tunnel: "))
	if err := dev.IpcSet(parsed.uapi); err != nil {
		dev.Close()
		return "", fmt.Errorf("applying the configuration: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return "", fmt.Errorf("bringing the tunnel up: %w", err)
	}
	listener, err := net.Listen("tcp", listen)
	if err != nil {
		dev.Close()
		return "", fmt.Errorf("listening on %s: %w", listen, err)
	}
	current = &running{dev: dev, net: tnet, listener: listener, dns: parsed.dns, contacted: map[string]string{}}
	go serve(listener, tnet)
	return listener.Addr().String(), nil
}

// Stop takes the tunnel down and closes the proxy. Connections through it end.
func Stop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

// IsRunning reports whether a tunnel is up.
func IsRunning() bool {
	mu.Lock()
	defer mu.Unlock()
	return current != nil
}

// ContactedAddress returns the address the tunnel last connected to for host, as the far end's DNS resolved
// it, or "" if nothing has been sent to that host since the tunnel came up.
func ContactedAddress(host string) string {
	mu.Lock()
	defer mu.Unlock()
	if current == nil {
		return ""
	}
	return current.contacted[strings.ToLower(host)]
}

// DnsServers returns the DNS servers the tunnel resolves names with, separated by commas. They are the ones
// its configuration names, and they are asked through the tunnel.
func DnsServers() string {
	mu.Lock()
	defer mu.Unlock()
	if current == nil {
		return ""
	}
	servers := make([]string, 0, len(current.dns))
	for _, server := range current.dns {
		servers = append(servers, server.String())
	}
	return strings.Join(servers, ",")
}

func noteContacted(tnet *netstack.Net, host string, address string) {
	mu.Lock()
	defer mu.Unlock()
	if current == nil || current.net != tnet {
		return
	}
	if len(current.contacted) >= contactedLimit {
		current.contacted = map[string]string{}
	}
	current.contacted[strings.ToLower(host)] = address
}

// GenerateKeyPair makes a new WireGuard key pair and returns it as "private\npublic", both in base64.
// Providers that set a tunnel up through an API are given the public half; the private half goes in the
// configuration and never leaves the device.
func GenerateKeyPair() (string, error) {
	private := make([]byte, 32)
	if _, err := rand.Read(private); err != nil {
		return "", err
	}
	public, err := curve25519.X25519(private, curve25519.Basepoint)
	if err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(private) + "\n" + base64.StdEncoding.EncodeToString(public), nil
}

func stopLocked() {
	if current == nil {
		return
	}
	current.listener.Close()
	current.dev.Close()
	current = nil
}

type parsedConfig struct {
	addresses []netip.Addr
	dns       []netip.Addr
	mtu       int
	uapi      string
}

// parseConfig turns a wg-quick style configuration into the settings the device takes. Keys arrive in
// base64 and the device wants hex; an endpoint may be a host name and the device wants an address.
func parseConfig(text string) (*parsedConfig, error) {
	out := &parsedConfig{mtu: 1280}
	var uapi strings.Builder
	section := ""
	scanner := bufio.NewScanner(strings.NewReader(text))
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if i := strings.IndexAny(line, "#;"); i >= 0 {
			line = strings.TrimSpace(line[:i])
		}
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "[") {
			section = strings.ToLower(strings.Trim(line, "[]"))
			continue
		}
		key, value, found := strings.Cut(line, "=")
		if !found {
			return nil, fmt.Errorf("line without a value: %q", line)
		}
		key = strings.ToLower(strings.TrimSpace(key))
		value = strings.TrimSpace(value)
		switch section + "." + key {
		case "interface.privatekey":
			k, err := hexKey(value)
			if err != nil {
				return nil, fmt.Errorf("private key: %w", err)
			}
			fmt.Fprintf(&uapi, "private_key=%s\n", k)
		case "interface.address":
			for _, item := range splitList(value) {
				prefix, err := netip.ParsePrefix(item)
				if err != nil {
					addr, err2 := netip.ParseAddr(item)
					if err2 != nil {
						return nil, fmt.Errorf("address %q: %w", item, err)
					}
					out.addresses = append(out.addresses, addr)
					continue
				}
				out.addresses = append(out.addresses, prefix.Addr())
			}
		case "interface.dns":
			for _, item := range splitList(value) {
				if addr, err := netip.ParseAddr(item); err == nil {
					out.dns = append(out.dns, addr)
				}
			}
		case "interface.mtu":
			mtu, err := strconv.Atoi(value)
			if err != nil {
				return nil, fmt.Errorf("mtu: %w", err)
			}
			out.mtu = mtu
		case "peer.publickey":
			k, err := hexKey(value)
			if err != nil {
				return nil, fmt.Errorf("peer public key: %w", err)
			}
			fmt.Fprintf(&uapi, "public_key=%s\n", k)
		case "peer.presharedkey":
			k, err := hexKey(value)
			if err != nil {
				return nil, fmt.Errorf("preshared key: %w", err)
			}
			fmt.Fprintf(&uapi, "preshared_key=%s\n", k)
		case "peer.endpoint":
			endpoint, err := resolveEndpoint(value)
			if err != nil {
				return nil, err
			}
			fmt.Fprintf(&uapi, "endpoint=%s\n", endpoint)
		case "peer.allowedips":
			for _, item := range splitList(value) {
				fmt.Fprintf(&uapi, "allowed_ip=%s\n", item)
			}
		case "peer.persistentkeepalive":
			fmt.Fprintf(&uapi, "persistent_keepalive_interval=%s\n", value)
		}
	}
	if len(out.addresses) == 0 {
		return nil, errors.New("the configuration has no Address")
	}
	out.uapi = uapi.String()
	return out, nil
}

func splitList(value string) []string {
	var items []string
	for _, item := range strings.Split(value, ",") {
		if item = strings.TrimSpace(item); item != "" {
			items = append(items, item)
		}
	}
	return items
}

func hexKey(b64 string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(b64)
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", fmt.Errorf("expected 32 bytes, got %d", len(raw))
	}
	return hex.EncodeToString(raw), nil
}

func resolveEndpoint(value string) (string, error) {
	host, port, err := net.SplitHostPort(value)
	if err != nil {
		return "", fmt.Errorf("endpoint %q: %w", value, err)
	}
	if _, err := netip.ParseAddr(host); err == nil {
		return value, nil
	}
	addrs, err := net.DefaultResolver.LookupHost(context.Background(), host)
	if err != nil || len(addrs) == 0 {
		return "", fmt.Errorf("looking up endpoint %q: %w", host, err)
	}
	return net.JoinHostPort(addrs[0], port), nil
}

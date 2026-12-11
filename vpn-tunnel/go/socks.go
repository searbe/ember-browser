package tunnel

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"strconv"
	"time"

	"golang.zx2c4.com/wireguard/tun/netstack"
)

// The proxy speaks just enough SOCKS5 for a browser: no authentication, and the CONNECT command. Host names
// are passed through and looked up inside the tunnel, so the device's own DNS never sees them.

const (
	socksVersion   = 5
	cmdConnect     = 1
	addrIPv4       = 1
	addrDomain     = 3
	addrIPv6       = 4
	replyOK        = 0
	replyFailure   = 1
	replyBadCmd    = 7
	dialTimeout    = 20 * time.Second
	handshakeLimit = 15 * time.Second
)

func serve(listener net.Listener, tnet *netstack.Net) {
	for {
		client, err := listener.Accept()
		if err != nil {
			return
		}
		go handle(client, tnet)
	}
}

func handle(client net.Conn, tnet *netstack.Net) {
	defer client.Close()
	client.SetDeadline(time.Now().Add(handshakeLimit))
	target, err := handshake(client)
	if err != nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), dialTimeout)
	remote, err := tnet.DialContext(ctx, "tcp", target)
	cancel()
	if err != nil {
		reply(client, replyFailure)
		return
	}
	defer remote.Close()
	if host, _, err := net.SplitHostPort(target); err == nil {
		if address, _, err := net.SplitHostPort(remote.RemoteAddr().String()); err == nil {
			noteContacted(tnet, host, address)
		}
	}
	if reply(client, replyOK) != nil {
		return
	}
	client.SetDeadline(time.Time{})
	done := make(chan struct{}, 2)
	go func() { io.Copy(remote, client); done <- struct{}{} }()
	go func() { io.Copy(client, remote); done <- struct{}{} }()
	<-done
}

// handshake reads the client's greeting and request and returns the "host:port" it wants to reach.
func handshake(client net.Conn) (string, error) {
	header := make([]byte, 2)
	if _, err := io.ReadFull(client, header); err != nil {
		return "", err
	}
	if header[0] != socksVersion {
		return "", errors.New("not SOCKS5")
	}
	methods := make([]byte, int(header[1]))
	if _, err := io.ReadFull(client, methods); err != nil {
		return "", err
	}
	if _, err := client.Write([]byte{socksVersion, 0}); err != nil {
		return "", err
	}
	request := make([]byte, 4)
	if _, err := io.ReadFull(client, request); err != nil {
		return "", err
	}
	if request[1] != cmdConnect {
		reply(client, replyBadCmd)
		return "", errors.New("only CONNECT is supported")
	}
	var host string
	switch request[3] {
	case addrIPv4:
		raw := make([]byte, 4)
		if _, err := io.ReadFull(client, raw); err != nil {
			return "", err
		}
		host = net.IP(raw).String()
	case addrIPv6:
		raw := make([]byte, 16)
		if _, err := io.ReadFull(client, raw); err != nil {
			return "", err
		}
		host = net.IP(raw).String()
	case addrDomain:
		length := make([]byte, 1)
		if _, err := io.ReadFull(client, length); err != nil {
			return "", err
		}
		raw := make([]byte, int(length[0]))
		if _, err := io.ReadFull(client, raw); err != nil {
			return "", err
		}
		host = string(raw)
	default:
		return "", errors.New("unknown address type")
	}
	rawPort := make([]byte, 2)
	if _, err := io.ReadFull(client, rawPort); err != nil {
		return "", err
	}
	return net.JoinHostPort(host, strconv.Itoa(int(binary.BigEndian.Uint16(rawPort)))), nil
}

func reply(client net.Conn, code byte) error {
	_, err := client.Write([]byte{socksVersion, code, 0, addrIPv4, 0, 0, 0, 0, 0, 0})
	return err
}

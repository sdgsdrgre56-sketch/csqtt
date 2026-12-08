package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"flag"
	"log"
	"net"
	"os"
	"strings"
	"sync/atomic"
	"time"
)

// Режим клиента для Android-приложения «Бухта»:
//
//	-tunnel client -udp 127.0.0.1:17777
//
// Приложение читает IP-пакеты из TUN (VpnService) и шлёт их UDP-датаграммами
// на этот локальный порт; ответы возвращаются на тот же адрес. Сам процесс
// принадлежит приложению, которое исключено из VPN (addDisallowedApplication),
// поэтому его соединение с мостом Saby не заворачивается обратно в туннель.
var clientUDP = flag.String("udp", "127.0.0.1:17777", "локальный UDP-адрес для приложения (режим client)")

func init() {
	// На Android нет /etc/resolv.conf, и чистый Go-резолвер ничего не находит. Берём DNS телефона
	// (приложение передаёт их в BUHTA_DNS), затем запасные (Google, Cloudflare). В мобильных сетях с белыми списками
	// Google DNS (8.8.8.8) часто закрыт — поэтому проверяем, какой реально отвечает.
	if onAndroid() {
		dns := pickDNS()
		net.DefaultResolver = &net.Resolver{
			PreferGo: true,
			Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
				d := net.Dialer{Timeout: 3 * time.Second}
				return d.DialContext(ctx, "udp", dns)
			},
		}
	}
}

func dnsCandidates() []string {
	var out []string
	seen := map[string]bool{}
	add := func(s string) {
		s = strings.TrimSpace(s)
		if s == "" {
			return
		}
		if ip := net.ParseIP(s); ip != nil {
			s = net.JoinHostPort(ip.String(), "53")
		}
		if !seen[s] {
			seen[s] = true
			out = append(out, s)
		}
	}
	for _, s := range strings.Split(os.Getenv("BUHTA_DNS"), ",") {
		add(s)
	}
	for _, s := range []string{"8.8.8.8", "1.1.1.1"} {
		add(s)
	}
	return out
}

// pickDNS возвращает первый DNS, который реально отвечает на запрос адреса Saby.
func pickDNS() string {
	cands := dnsCandidates()
	// Сразу после обрыва (смена сети, перезапуск) сети может ещё не быть: пробуем несколько раз.
	for round := 0; round < 6; round++ {
		if srv := pickDNSOnce(cands); srv != "" {
			return srv
		}
		time.Sleep(3 * time.Second)
	}
	return cands[0]
}

func pickDNSOnce(cands []string) string {
	for _, srv := range cands {
		srv := srv
		r := &net.Resolver{PreferGo: true, Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := net.Dialer{Timeout: 2 * time.Second}
			return d.DialContext(ctx, "udp", srv)
		}}
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		_, err := r.LookupHost(ctx, "vcall.saby.ru")
		cancel()
		if err == nil {
			log.Printf("[dns] %s", srv)
			return srv
		}
		log.Printf("[dns] %s не отвечает: %v", srv, err)
	}
	return ""
}

func runClient(t *Tunnel) {
	addr, err := net.ResolveUDPAddr("udp", *clientUDP)
	if err != nil {
		log.Printf("[status] error bad -udp: %v", err)
		os.Exit(2)
	}
	conn, err := net.ListenUDP("udp", addr)
	if err != nil {
		log.Printf("[status] error listen: %v", err)
		os.Exit(2)
	}
	var peer atomic.Value // *net.UDPAddr
	if *clientKey != "" {
		t.OnPacket = func(pkt []byte) {
			if p, ok := peer.Load().(*net.UDPAddr); ok {
				conn.WriteToUDP(pkt, p)
			}
		}
		runClientSecure(t, conn, &peer)
		return
	}
	// Без ключа комната общая: сюда приходят пакеты ВСЕХ телефонов. Чужие выбрасываем сразу,
	// не гоняя через приложение и систему (меньше работы процессору и нагрева). Свой адрес узнаём
	// по своим же исходящим пакетам; пока не узнали — пропускаем всё, как раньше.
	var ownIP atomic.Uint32
	var dropped atomic.Uint64
	t.OnPacket = func(pkt []byte) {
		if own := ownIP.Load(); own != 0 && len(pkt) >= 20 && pkt[0]>>4 == 4 &&
			binary.BigEndian.Uint32(pkt[16:20]) != own {
			dropped.Add(1)
			return
		}
		if p, ok := peer.Load().(*net.UDPAddr); ok {
			conn.WriteToUDP(pkt, p)
		}
	}
	go func() {
		for {
			time.Sleep(60 * time.Second)
			if n := dropped.Swap(0); n > 0 {
				log.Printf("[filter] чужих пакетов отброшено за минуту: %d", n)
			}
		}
	}()
	log.Printf("[status] connected")
	buf := make([]byte, 4096)
	for {
		n, from, err := conn.ReadFromUDP(buf)
		if err != nil {
			return
		}
		peer.Store(from)
		if n >= len(KeepMagic) && bytes.Equal(buf[:len(KeepMagic)], KeepMagic) {
			continue // приманка от концентратора: только запоминаем адрес, в Saby не шлём
		}
		if n >= 20 && buf[0]>>4 == 4 && buf[12] == 10 && buf[13] == 77 {
			ownIP.Store(binary.BigEndian.Uint32(buf[12:16]))
		}
		t.SendPacket(append([]byte(nil), buf[:n]...))
	}
}

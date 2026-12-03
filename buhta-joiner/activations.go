package main

// Коды активации «Маяка людям»: один код — один телефон.
// Телефон после подключения шлёт номер кода и свой идентификатор UDP-пакетом на 10.77.0.1:8789
// (только изнутри туннеля). Сервер запоминает первую привязку и отказывает другим телефонам.

import (
	"encoding/json"
	"log"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
)

type activation struct {
	Device string `json:"device"`
	First  int64  `json:"first"`
	Last   int64  `json:"last"`
}

type activations struct {
	mu   sync.Mutex
	path string
	m    map[string]*activation
}

var actSerialRE = regexp.MustCompile(`^[0-9]{1,9}$`)
var actDeviceRE = regexp.MustCompile(`^[0-9a-f]{16,64}$`)

func loadActivations(dir string) *activations {
	a := &activations{path: filepath.Join(dir, "activations.json"), m: map[string]*activation{}}
	if b, err := os.ReadFile(a.path); err == nil {
		_ = json.Unmarshal(b, &a.m)
	}
	return a
}

func (a *activations) saveLocked() {
	b, _ := json.MarshalIndent(a.m, "", "  ")
	tmp := a.path + ".tmp"
	if os.WriteFile(tmp, b, 0o600) == nil {
		_ = os.Rename(tmp, a.path)
	}
}

// bind: true — код свободен или уже на этом телефоне; false — занят другим.
func (a *activations) bind(serial, device string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	now := time.Now().Unix()
	if cur, ok := a.m[serial]; ok {
		if cur.Device != device {
			return false
		}
		cur.Last = now
		a.saveLocked()
		return true
	}
	a.m[serial] = &activation{Device: device, First: now, Last: now}
	a.saveLocked()
	return true
}

func (a *activations) reset(serial string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	if _, ok := a.m[serial]; !ok {
		return false
	}
	delete(a.m, serial)
	a.saveLocked()
	return true
}

// listenUDP: телефон шлёт через туннель UDP-пакет «BACT1 <номер> <телефон>» на 10.77.0.1:8789,
// сервер отвечает «OK <номер>» или «USED <номер>». Работает и с ключами, и без (через TUN сервера).
func (a *activations) listenUDP(addr string) {
	for {
		pc, err := net.ListenPacket("udp4", addr)
		if err != nil {
			time.Sleep(5 * time.Second) // buhta0 ещё без адреса
			continue
		}
		log.Printf("[act] коды активации: %s", addr)
		buf := make([]byte, 512)
		for {
			n, from, err := pc.ReadFrom(buf)
			if err != nil {
				break
			}
			f := strings.Fields(string(buf[:n]))
			if len(f) != 3 || f[0] != "BACT1" || !actSerialRE.MatchString(f[1]) || !actDeviceRE.MatchString(f[2]) {
				continue
			}
			reply := "OK " + f[1]
			if !a.bind(f[1], f[2]) {
				reply = "USED " + f[1]
			}
			pc.WriteTo([]byte(reply), from)
		}
		pc.Close()
	}
}

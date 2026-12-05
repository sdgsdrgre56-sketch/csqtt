package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// peopleLimiter — предел скорости к каждому телефону без ключа («Маяк людям»), по его адресу 10.77.x.N.
// Значение лежит в <data>/people.json ({"limit_mbps": 5}, 0 — без ограничения). Его меняют
// админка (по SSH) или панель; все процессы сервера перечитывают файл раз в 5 с, без перезапуска.
// Пакеты сверх предела отбрасываются: TCP у телефона сам сбавляет скорость.
type peopleLimiter struct {
	mu      sync.Mutex
	path    string
	mbps    float64
	checked time.Time
	mod     time.Time
	per     map[uint16]*peopleBucket
}

type peopleBucket struct {
	mbps float64
	b    bucket
}

type peopleConf struct {
	LimitMbps float64 `json:"limit_mbps"`
}

func newPeopleLimiter(dir string) *peopleLimiter {
	return &peopleLimiter{path: filepath.Join(dir, "people.json"), per: map[uint16]*peopleBucket{}}
}

// current — действующий предел, Мбит/с (0 — без ограничения). Вызывается под pl.mu.
func (pl *peopleLimiter) current() float64 {
	now := time.Now()
	if now.Sub(pl.checked) < 5*time.Second {
		return pl.mbps
	}
	pl.checked = now
	fi, err := os.Stat(pl.path)
	if err != nil {
		pl.mbps, pl.mod = 0, time.Time{}
		return 0
	}
	if fi.ModTime().Equal(pl.mod) {
		return pl.mbps
	}
	pl.mod = fi.ModTime()
	var c peopleConf
	if raw, err := os.ReadFile(pl.path); err == nil && json.Unmarshal(raw, &c) == nil && c.LimitMbps >= 0 {
		pl.mbps = c.LimitMbps
	} else {
		pl.mbps = 0
	}
	return pl.mbps
}

// allow — можно ли отдать пакет pkt (IPv4, адрес получателя 10.77.x.N) телефону.
func (pl *peopleLimiter) allow(pkt []byte) bool {
	if pl == nil || len(pkt) < 20 {
		return true
	}
	pl.mu.Lock()
	r := pl.current()
	if r <= 0 {
		pl.mu.Unlock()
		return true
	}
	key := uint16(pkt[18])<<8 | uint16(pkt[19])
	pb := pl.per[key]
	if pb == nil {
		pb = &peopleBucket{}
		pl.per[key] = pb
	}
	if pb.mbps != r {
		pb.mbps = r
		pb.b.setRate(r)
	}
	pl.mu.Unlock()
	return pb.b.allow(len(pkt))
}

// setPeopleLimit записывает предел в people.json (для панели).
func setPeopleLimit(dir string, mbps float64) error {
	raw, _ := json.Marshal(peopleConf{LimitMbps: mbps})
	tmp := filepath.Join(dir, "people.json.tmp")
	if err := os.WriteFile(tmp, raw, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, filepath.Join(dir, "people.json"))
}

// readPeopleLimit — текущий предел из people.json (для панели).
func readPeopleLimit(dir string) float64 {
	var c peopleConf
	if raw, err := os.ReadFile(filepath.Join(dir, "people.json")); err == nil && json.Unmarshal(raw, &c) == nil {
		return c.LimitMbps
	}
	return 0
}

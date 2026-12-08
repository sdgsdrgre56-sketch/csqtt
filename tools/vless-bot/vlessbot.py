#!/usr/bin/env python3
"""Telegram-бот: собирает открытые списки VLESS, проверяет их и раздаёт одну подписку для Happ.

Без сторонних библиотек (только Python 3.8+). Настройки — в /etc/vlessbot.env:
  BOT_TOKEN=...            токен от @BotFather (обязательно)
  PUBLIC_URL=http://IP:8088  адрес, по которому Happ будет забирать подписку
  PORT=8088                порт подписки
  SUB_SECRET=...           секретная часть ссылки (создаётся при установке)
  REFRESH_MIN=30           как часто обновлять списки, минут
  MAX_ITEMS=120            сколько серверов держать в подписке
  EXTRA_SOURCES=url1,url2  свои источники (необязательно)
"""
import base64
import concurrent.futures as cf
import json
import os
import socket
import sys
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# (метка, [зеркала]). Белые списки идут первыми — они нужны на мобильном при ограничениях.
SOURCES = [
    ("БС", [
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-checked.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-SNI-RU-all.txt",
    ]),
    ("БС", [
        "https://raw.githubusercontent.com/zieng2/wl/main/vless_universal.txt",
        "https://codeberg.org/zieng2/wl/raw/branch/main/vless_universal.txt",
        "https://gitlab.com/zieng2/wl/raw/main/vless_universal.txt",
    ]),
    ("Обычный", [
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
    ]),
]


def env(name, default=""):
    return os.environ.get(name, default).strip()


BOT_TOKEN = env("BOT_TOKEN")
PORT = int(env("PORT", "8088") or 8088)
PUBLIC_URL = env("PUBLIC_URL").rstrip("/")
SUB_SECRET = env("SUB_SECRET", "sub")
REFRESH_MIN = max(5, int(env("REFRESH_MIN", "30") or 30))
MAX_ITEMS = max(10, int(env("MAX_ITEMS", "120") or 120))
STATE_DIR = env("STATE_DIR", "/var/lib/vlessbot")
for extra in filter(None, (u.strip() for u in env("EXTRA_SOURCES").split(","))):
    SOURCES.append(("Свой", [extra]))

state_lock = threading.Lock()
state = {"items": [], "updated": 0, "checked": 0, "alive": 0}


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def http_get(url, timeout=25, data=None):
    req = urllib.request.Request(url, data=data, headers={"User-Agent": "vlessbot/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def decode_list(raw):
    text = raw.decode("utf-8", "replace").strip()
    if "://" not in text:  # подписка может быть в base64
        try:
            pad = "=" * (-len(text) % 4)
            text = base64.b64decode(text + pad).decode("utf-8", "replace")
        except Exception:
            return []
    return [l.strip() for l in text.splitlines() if l.strip().startswith("vless://")]


def parse(link):
    """Возвращает (host, port, ключ для дублей) или None."""
    try:
        u = urllib.parse.urlsplit(link)
        host, port = u.hostname, u.port or 443
        if not host or not u.username:
            return None
        return host, port, (u.username, host.lower(), port, u.query)
    except Exception:
        return None


def rename(link, label, n):
    base, _, frag = link.partition("#")
    name = urllib.parse.unquote(frag).strip() or "сервер"
    name = f"{'🏳️' if label == 'БС' else '🌐'} {label} {n} · {name}"[:60]
    return base + "#" + urllib.parse.quote(name)


def tcp_ping(host, port, timeout=3.0):
    t = time.monotonic()
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return (time.monotonic() - t) * 1000
    except Exception:
        return None


def refresh():
    found, seen = [], set()
    for label, mirrors in SOURCES:
        for url in mirrors:
            try:
                links = decode_list(http_get(url))
            except Exception as e:
                log("источник недоступен:", url, e)
                continue
            for link in links:
                p = parse(link)
                if p and p[2] not in seen:
                    seen.add(p[2])
                    found.append((label, link, p[0], p[1]))
    if not found:
        log("ни одного сервера не скачалось — оставляю прежний список")
        return
    with cf.ThreadPoolExecutor(64) as pool:
        pings = list(pool.map(lambda f: tcp_ping(f[2], f[3]), found))
    alive = [(f, ms) for f, ms in zip(found, pings) if ms is not None]
    order = {"БС": 0, "Свой": 1, "Обычный": 2}
    alive.sort(key=lambda x: (order.get(x[0][0], 3), x[1]))
    counters, items = {}, []
    for (label, link, _, _), _ms in alive[:MAX_ITEMS]:
        counters[label] = counters.get(label, 0) + 1
        items.append(rename(link, label, counters[label]))
    with state_lock:
        if items:
            state.update(items=items, updated=time.time(), checked=len(found), alive=len(alive))
    save_state()
    log(f"обновлено: найдено {len(found)}, отвечают {len(alive)}, в подписке {len(items)}")


def save_state():
    try:
        os.makedirs(STATE_DIR, exist_ok=True)
        with state_lock:
            data = json.dumps(state, ensure_ascii=False)
        tmp = os.path.join(STATE_DIR, "state.json.tmp")
        with open(tmp, "w", encoding="utf-8") as f:
            f.write(data)
        os.replace(tmp, os.path.join(STATE_DIR, "state.json"))
    except Exception as e:
        log("не сохранил состояние:", e)


def load_state():
    try:
        with open(os.path.join(STATE_DIR, "state.json"), encoding="utf-8") as f:
            state.update(json.load(f))
    except Exception:
        pass


def refresher():
    while True:
        try:
            refresh()
        except Exception as e:
            log("ошибка обновления:", e)
        time.sleep(REFRESH_MIN * 60)


def sub_url():
    return f"{PUBLIC_URL}/{SUB_SECRET}"


class Sub(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.split("?")[0].rstrip("/") != "/" + SUB_SECRET:
            self.send_error(404)
            return
        with state_lock:
            body = base64.b64encode("\n".join(state["items"]).encode()).decode()
        title = "base64:" + base64.b64encode("VLESS · белые списки".encode()).decode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("profile-title", title)
        self.send_header("profile-update-interval", "1")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body.encode())

    def log_message(self, *a):
        pass


def tg(method, **params):
    data = urllib.parse.urlencode(params).encode()
    raw = http_get(f"https://api.telegram.org/bot{BOT_TOKEN}/{method}", timeout=40, data=data)
    return json.loads(raw)


def answer_text():
    with state_lock:
        n, upd, chk, alive = len(state["items"]), state["updated"], state["checked"], state["alive"]
    when = time.strftime("%d.%m %H:%M", time.localtime(upd)) if upd else "ещё не обновлялся"
    wl = sum(1 for i in state["items"] if "%F0%9F%8F%B3" in i.partition("#")[2])
    return (
        "Подписка для Happ (обновляется сама):\n\n"
        f"{sub_url()}\n\n"
        "Как добавить: скопируйте ссылку → Happ → «+» → «Вставить из буфера».\n"
        "Или нажмите, чтобы открыть сразу в Happ:\n"
        f"happ://add/{sub_url()}\n\n"
        f"Сейчас серверов: {n} (из них для белых списков: {wl}).\n"
        f"Проверено {chk}, отвечают {alive}. Обновлено: {when}.\n\n"
        "🏳️ БС — для мобильного при белых списках, 🌐 — для обычного интернета.\n"
        "В Happ нажмите «Тест», чтобы выбрать самый быстрый.\n\n"
        "⚠️ Это бесплатные чужие серверы: не вводите через них пароли от банков и госуслуг."
    )


def bot_loop():
    offset, last = 0, {}
    while True:
        try:
            res = tg("getUpdates", offset=offset, timeout=30)
            for upd in res.get("result", []):
                offset = upd["update_id"] + 1
                msg = upd.get("message") or {}
                chat = (msg.get("chat") or {}).get("id")
                if not chat:
                    continue
                now = time.time()
                if now - last.get(chat, 0) < 3:  # не чаще раза в 3 секунды на человека
                    continue
                last[chat] = now
                tg("sendMessage", chat_id=chat, text=answer_text(), disable_web_page_preview="true")
        except Exception as e:
            log("Telegram недоступен:", e)
            time.sleep(10)


def main():
    if "--check" in sys.argv:  # одно обновление и выход (для проверки)
        refresh()
        print("\n".join(state["items"][:5]))
        return
    if not BOT_TOKEN or not PUBLIC_URL:
        sys.exit("нужны BOT_TOKEN и PUBLIC_URL в /etc/vlessbot.env")
    load_state()
    threading.Thread(target=refresher, daemon=True).start()
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Sub)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    log("подписка:", sub_url())
    bot_loop()


if __name__ == "__main__":
    main()

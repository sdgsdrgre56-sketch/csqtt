#!/usr/bin/env python3
"""Telegram-бот: собирает открытые списки VLESS, проверяет их и раздаёт одну подписку для Happ.

Без сторонних библиотек (только Python 3.8+). Настройки — в /etc/vlessbot.env:
  BOT_TOKEN=...            токен от @BotFather (обязательно)
  PUBLIC_URL=http://IP:8088  адрес, по которому Happ будет забирать подписку
  PORT=8088                порт подписки
  SUB_SECRET=...           секретная часть ссылки (создаётся при установке)
  REFRESH_MIN=360          как часто обновлять списки, минут (раз в 6 часов)
  MAX_ITEMS=400            сколько серверов держать в подписке
  EXTRA_SOURCES=url1,url2  свои источники (необязательно)
"""
VERSION = "14"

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
    ("БС", [
        "https://raw.githubusercontent.com/zieng2/wl/main/vless_lite.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/WHITE-CIDR-RU-all.txt",
    ]),
    ("Обычный", [
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
        "https://raw.githubusercontent.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS.txt",
    ]),
    # Большие мировые сборники: берём только часть, иначе проверка займёт слишком долго
    ("Обычный:300", [
        "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/vless.txt",
    ]),
    ("Обычный:400", [
        "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/vless.txt",
    ]),
    # Списки, присланные владельцем. AUTO — БС или обычный по пометке в названии ключа ([WL]/[BL], «БС»…)
    ("БС", ["https://raw.githubusercontent.com/LimeHi/LimeVPN/refs/heads/main/whitelist.txt"]),
    ("AUTO", ["https://hub.mos.ru/akelladejavu/bunker/-/raw/main/BLWL_MIX.txt"]),
    ("AUTO", ["https://pozor.bond/sub/9xlxh5mfz5"]),
    ("AUTO", ["https://raw.githubusercontent.com/Diversan313/apex-parser/main/subs/main/alive_full.txt"]),
    ("AUTO", ["https://raw.githubusercontent.com/Diversan313/apex-parser/main/subs/other/countries/IN/alive_plain_IN.txt"]),
    ("AUTO", ["https://raw.githubusercontent.com/Ilyacom4ik/free-v2ray-2026/refs/heads/main/subscriptions/FreeCFGHub1.txt"]),
    ("AUTO", ["https://raw.githubusercontent.com/GooseDev72/netherite-parser/refs/heads/main/sub/default"]),
    ("AUTO", ["https://gist.githubusercontent.com/SlavaKat/2d75a18830db8315ee79d58f5ee62e30/raw/"]),
    ("AUTO", ["https://gist.githubusercontent.com/Diman331/8c868070c0b5a5ec0c7d94507717b67b/raw/subscription.txt"]),
    ("AUTO", ["https://mirror.gidroksi.fun/sub/57586c7c"]),
    ("AUTO", ["https://raw.githubusercontent.com/gooseteam-hackers/GooseVPN/refs/heads/main/configs/balanced.txt"]),
    ("AUTO", ["https://dds.yandexdns-api-service.help/sub/GK73WT9SZK/"]),
    ("AUTO", ["https://vpnkeys.me/sub/for-russia"]),
    ("AUTO", ["file:///opt/vlessbot/extra_keys.txt"]),
    # tiagorrg.github.io/vless-checker: JSON по странам, w_* — белые списки
    ("JSON", [
        "https://tiagorrg.github.io/vless-checker/keys.json",
        "https://raw.githubusercontent.com/tiagorrg/vless-checker/main/docs/keys.json",
    ]),
]

COUNTRY_RU = {
    "RU": "Россия", "FI": "Финляндия", "DE": "Германия", "NL": "Нидерланды", "SE": "Швеция",
    "PL": "Польша", "LV": "Латвия", "LT": "Литва", "EE": "Эстония", "US": "США", "GB": "Англия",
    "FR": "Франция", "JP": "Япония", "KZ": "Казахстан", "TR": "Турция", "AE": "ОАЭ", "CH": "Швейцария",
    "CZ": "Чехия", "AT": "Австрия", "IT": "Италия", "ES": "Испания", "SG": "Сингапур", "CA": "Канада",
    "UA": "Украина", "BY": "Беларусь", "AM": "Армения", "GE": "Грузия", "RO": "Румыния", "BG": "Болгария",
    "HU": "Венгрия", "MD": "Молдова", "RS": "Сербия", "NO": "Норвегия", "DK": "Дания", "IE": "Ирландия",
    "KR": "Корея", "HK": "Гонконг", "IN": "Индия", "IL": "Израиль", "BR": "Бразилия", "UZ": "Узбекистан",
    "GR": "Греция", "PT": "Португалия", "BE": "Бельгия", "LU": "Люксембург", "SK": "Словакия", "SI": "Словения",
    "HR": "Хорватия", "CY": "Кипр", "IS": "Исландия", "AZ": "Азербайджан", "KG": "Киргизия", "TW": "Тайвань",
    "VN": "Вьетнам", "TH": "Таиланд", "ID": "Индонезия", "MY": "Малайзия", "AU": "Австралия", "MX": "Мексика",
    "AR": "Аргентина", "CL": "Чили", "ZA": "ЮАР", "IR": "Иран", "SA": "Саудовская Аравия", "CN": "Китай",
}


def country_of(link):
    """Код страны по флажку в названии ключа ('' — не определить, например CDN/Anycast)."""
    name = urllib.parse.unquote(link.partition("#")[2]).strip()
    if name.startswith("🌐"):
        return ""
    ri = [c for c in name if 0x1F1E6 <= ord(c) <= 0x1F1FF]
    if len(ri) < 2:
        return ""
    return chr(ord(ri[0]) - 0x1F1E6 + 65) + chr(ord(ri[1]) - 0x1F1E6 + 65)


def flag(cc):
    return "".join(chr(0x1F1E6 + ord(c) - 65) for c in cc) if cc else "🌐"


def json_links(raw):
    """(метка, ключ) из keys.json: категории w_* — белые списки."""
    out = []
    def walk(node, white):
        if isinstance(node, dict):
            for k, v in node.items():
                if isinstance(v, str) and v.startswith("vless://"):
                    out.append(("БС" if white else "Обычный", v))
                else:
                    walk(v, white or str(k).startswith("w_"))
        elif isinstance(node, list):
            for v in node:
                walk(v, white)
    walk(json.loads(raw), False)
    return out


def env(name, default=""):
    return os.environ.get(name, default).strip()


BOT_TOKEN = env("BOT_TOKEN")
PORT = int(env("PORT", "8088") or 8088)
PUBLIC_URL = env("PUBLIC_URL").rstrip("/")
SUB_SECRET = env("SUB_SECRET", "sub")
REFRESH_MIN = max(5, int(env("REFRESH_MIN", "360") or 360))
MAX_ITEMS = max(10, int(env("MAX_ITEMS", "400") or 400))
MIN_MBPS = float(env("MIN_MBPS", "0.5") or 0.5)  # медленнее — в подписку не берём
STATE_DIR = env("STATE_DIR", "/var/lib/vlessbot")
for extra in filter(None, (u.strip() for u in env("EXTRA_SOURCES").split(","))):
    SOURCES.append(("Свой", [extra]))

state_lock = threading.Lock()
state = {"items": [], "updated": 0, "checked": 0, "alive": 0}  # items: [{link, cc, ms, wl}]


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def http_get(url, timeout=25, data=None):
    if url.startswith("file://"):
        with open(url[7:], "rb") as f:
            return f.read()
    # панели подписок (Remnawave/Marzban) отдают список ключей клиентам вроде v2rayNG
    req = urllib.request.Request(url, data=data, headers={"User-Agent": "v2rayNG/1.9.0"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


import re
WL_MARK = re.compile(r"\bWL\b|\[WL|БС|БЕЛ|WHITE|LTE")


def decode_list(raw):
    text = raw.decode("utf-8", "replace").strip()
    if "://" not in text:  # подписка может быть в base64
        try:
            pad = "=" * (-len(text) % 4)
            text = base64.b64decode(text + pad).decode("utf-8", "replace")
        except Exception:
            return []
    return re.findall(r"vless://[^\s\"'<>]+", text)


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


def rename(link, label, cc, ms, mbps=None):
    country = COUNTRY_RU.get(cc, cc) if cc else "CDN"
    name = f"{flag(cc)} {country} · {round(ms)} мс"
    if mbps:
        name += f" · {mbps:g} Мбит/с"
    name += " · БС" if label == "БС" else ""
    return link.partition("#")[0] + "#" + urllib.parse.quote(name)


def tcp_ping(host, port, timeout=3.0):
    t = time.monotonic()
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return (time.monotonic() - t) * 1000
    except Exception:
        return None


# ---------- Настоящая проверка через Xray: открывается ли интернет и Telegram ----------
XRAY = env("XRAY", "/opt/vlessbot/xray")
CHECK_BATCH = 80
CHECK_BASE_PORT = 21000


def xray_outbound(link, tag):
    u = urllib.parse.urlsplit(link)
    q = dict(urllib.parse.parse_qsl(u.query, keep_blank_values=True))
    host, port = u.hostname, u.port or 443
    user = {"id": urllib.parse.unquote(u.username or ""), "encryption": q.get("encryption") or "none"}
    if q.get("flow"):
        user["flow"] = q["flow"]
    net = (q.get("type") or "tcp").lower()
    if net == "splithttp":
        net = "xhttp"
    sec = (q.get("security") or "none").lower()
    ss = {"network": net, "security": sec}
    sni = q.get("sni") or q.get("host") or host
    fp = q.get("fp") or "chrome"
    if sec == "tls":
        tls = {"serverName": sni, "fingerprint": fp,
               "allowInsecure": q.get("allowInsecure") in ("1", "true") or q.get("insecure") in ("1", "true")}
        if q.get("alpn"):
            tls["alpn"] = [a for a in q["alpn"].split(",") if a]
        ss["tlsSettings"] = tls
    elif sec == "reality":
        ss["realitySettings"] = {"serverName": q.get("sni", ""), "fingerprint": fp, "publicKey": q.get("pbk", ""),
                                 "shortId": q.get("sid", ""), "spiderX": q.get("spx", "")}
    elif sec != "none":
        raise ValueError("security " + sec)
    path, h = q.get("path") or "/", q.get("host") or ""
    if net == "ws":
        ss["wsSettings"] = {"path": path, "headers": {"Host": h} if h else {}}
    elif net == "grpc":
        ss["grpcSettings"] = {"serviceName": q.get("serviceName", ""), "multiMode": q.get("mode") == "multi"}
    elif net == "httpupgrade":
        ss["httpupgradeSettings"] = {"path": path, "host": h}
    elif net == "xhttp":
        x = {"path": path, "host": h, "mode": q.get("mode") or "auto"}
        if q.get("extra"):
            try:
                x["extra"] = json.loads(q["extra"])
            except Exception:
                pass
        ss["xhttpSettings"] = x
    elif net in ("tcp", "raw"):
        if q.get("headerType") == "http":
            ss["tcpSettings"] = {"header": {"type": "http", "request": {
                "path": [path], "headers": {"Host": [h]} if h else {}}}}
    else:
        raise ValueError("network " + net)
    return {"tag": tag, "protocol": "vless",
            "settings": {"vnext": [{"address": host, "port": port, "users": [user]}]},
            "streamSettings": ss}


def xray_config(outs):
    inbounds, rules = [], []
    for n, (port, ob) in enumerate(outs):
        inbounds.append({"tag": f"in{n}", "listen": "127.0.0.1", "port": port, "protocol": "socks",
                         "settings": {"udp": False}})
        rules.append({"type": "field", "inboundTag": [f"in{n}"], "outboundTag": ob["tag"]})
    return {"log": {"loglevel": "none"}, "inbounds": inbounds,
            "outbounds": [ob for _, ob in outs] + [{"tag": "block", "protocol": "blackhole"}],
            "routing": {"rules": rules}}


def xray_ok(cfg_path):
    import subprocess
    try:
        r = subprocess.run([XRAY, "run", "-test", "-c", cfg_path], capture_output=True, timeout=30)
        return r.returncode == 0
    except Exception:
        return False


def socks_open(port, host, dport, timeout):
    s = socket.create_connection(("127.0.0.1", port), timeout=timeout)
    s.settimeout(timeout)
    s.sendall(b"\x05\x01\x00")
    if s.recv(2) != b"\x05\x00":
        raise OSError("socks auth")
    hb = host.encode()
    s.sendall(b"\x05\x01\x00\x03" + bytes([len(hb)]) + hb + dport.to_bytes(2, "big"))
    rep = s.recv(10)
    if len(rep) < 2 or rep[1] != 0:
        raise OSError("socks connect")
    return s


def probe(port, timeout=10.0):
    """Мс до ответа сайта через ключ, если открываются и интернет, и Telegram; иначе None."""
    import ssl
    try:
        t = time.monotonic()
        s = socks_open(port, "www.gstatic.com", 80, timeout)
        s.sendall(b"GET /generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n")
        head = s.recv(64)
        s.close()
        if b" 204" not in head:
            return None
        ms = (time.monotonic() - t) * 1000
        s = socks_open(port, "api.telegram.org", 443, timeout)
        ctx = ssl.create_default_context()
        with ctx.wrap_socket(s, server_hostname="api.telegram.org") as tls:
            tls.sendall(b"HEAD / HTTP/1.1\r\nHost: api.telegram.org\r\nConnection: close\r\n\r\n")
            if not tls.recv(16).startswith(b"HTTP/"):
                return None
        return ms
    except Exception:
        return None


SPEED_URLS = [("cachefly.cachefly.net", "/1mb.test"), ("speedtest.tele2.net", "/1MB.zip")]
SPEED_BYTES = 500_000


def speed_probe(port, limit=12.0):
    """Мбит/с при скачивании ~1 МБ через ключ (если не успел за limit — по тому, что успел)."""
    for host, path in SPEED_URLS:
        try:
            s = socks_open(port, host, 80, 10)
            s.sendall(f"GET {path} HTTP/1.1\r\nHost: {host}\r\nConnection: close\r\n\r\n".encode())
            t0, got, head = time.monotonic(), 0, b""
            s.settimeout(5)
            while True:
                if time.monotonic() - t0 > limit:
                    break
                chunk = s.recv(65536)
                if not chunk:
                    break
                if not head:
                    head = chunk[:12]
                    if b" 200" not in head:
                        raise OSError("bad status")
                got += len(chunk)
                if got >= SPEED_BYTES:
                    break
            s.close()
            dt = time.monotonic() - t0
            if got > 100_000 and dt > 0:
                return round(got * 8 / dt / 1_000_000, 1)
        except Exception:
            continue
    return None


def real_check(cands, fn=None, workers=32):
    """cands: [(label, link, host, port)] -> список fn(port)/None той же длины. None вместо списка — Xray нет."""
    fn = fn or probe
    import subprocess
    if not os.access(XRAY, os.X_OK):
        return None
    os.makedirs(STATE_DIR, exist_ok=True)
    cfg = os.path.join(STATE_DIR, "check.json")
    result = [None] * len(cands)
    outs = []
    for n, c in enumerate(cands):
        try:
            outs.append((n, xray_outbound(c[1], f"o{n}")))
        except Exception:
            pass
    for b in range(0, len(outs), CHECK_BATCH):
        batch = outs[b:b + CHECK_BATCH]
        ported = [(CHECK_BASE_PORT + k, ob) for k, (_, ob) in enumerate(batch)]
        with open(cfg, "w") as f:
            json.dump(xray_config(ported), f)
        if not xray_ok(cfg):
            # где-то кривой ключ: проверяем по одному и выкидываем негодные
            good = []
            for k, (n, ob) in enumerate(batch):
                with open(cfg, "w") as f:
                    json.dump(xray_config([(CHECK_BASE_PORT, ob)]), f)
                if xray_ok(cfg):
                    good.append((n, ob))
            batch = good
            ported = [(CHECK_BASE_PORT + k, ob) for k, (_, ob) in enumerate(batch)]
            with open(cfg, "w") as f:
                json.dump(xray_config(ported), f)
            if not batch:
                continue
        proc = subprocess.Popen([XRAY, "run", "-c", cfg], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            time.sleep(2)
            with cf.ThreadPoolExecutor(workers) as pool:
                res = list(pool.map(lambda pk: fn(pk[0]), ported))
            for (n, _), ms in zip(batch, res):
                result[n] = ms
        finally:
            proc.terminate()
            try:
                proc.wait(10)
            except Exception:
                proc.kill()
    return result


def refresh():
    found, seen = [], set()
    for label, mirrors in SOURCES:
        label, _, cap = label.partition(":")
        for url in mirrors:
            try:
                raw = http_get(url, timeout=60)
                pairs = json_links(raw) if label == "JSON" else [(label, l) for l in decode_list(raw)]
                if cap:
                    import random
                    random.shuffle(pairs)
                    pairs = pairs[:int(cap)]
            except Exception as e:
                log("источник недоступен:", url, e)
                continue
            for lab, link in pairs:
                if lab == "AUTO":
                    lab = "БС" if WL_MARK.search(urllib.parse.unquote(link.partition("#")[2]).upper()) else "Обычный"
                p = parse(link)
                if p and p[2] not in seen:
                    seen.add(p[2])
                    found.append((lab, link, p[0], p[1]))
            if label == "JSON" and pairs:
                break  # второе зеркало того же файла не нужно
    if not found:
        log("ни одного сервера не скачалось — оставляю прежний список")
        return
    with cf.ThreadPoolExecutor(64) as pool:
        pings = list(pool.map(lambda f: tcp_ping(f[2], f[3]), found))
    alive = [(f, ms) for f, ms in zip(found, pings) if ms is not None]
    tcp_alive = len(alive)
    # белые списки — первыми, внутри по TCP-пингу; настоящую проверку делаем не больше чем для 1200
    alive.sort(key=lambda x: (0 if x[0][0] == "БС" else 1, x[1]))
    alive = alive[:1200]
    real = real_check([f for f, _ in alive])
    real_alive = [(f, ms) for (f, _), ms in zip(alive, real or []) if ms is not None]
    if real is not None and (real_alive or tcp_alive < 20):
        alive = real_alive
        log(f"настоящая проверка: из {tcp_alive} открывают интернет и Telegram {len(alive)}")
        mode = "real"
    else:
        if real is not None:
            log("настоящая проверка не прошла ни у одного ключа — похоже, сломан Xray; оставляю простую проверку")
        mode = "tcp"
    # Сначала белые списки, внутри — по пингу по возрастанию; затем остальные тоже по пингу.
    alive.sort(key=lambda x: (0 if x[0][0] == "БС" else 1, x[1]))
    top = alive[:MAX_ITEMS]
    speeds = None
    if mode == "real":
        speeds = real_check([f for f, _ in top], fn=speed_probe, workers=8)
        if speeds:
            fast = [k for k in range(len(top)) if (speeds[k] or 0) >= MIN_MBPS]
            log(f"скорость: из {len(top)} рабочих не медленнее {MIN_MBPS:g} Мбит/с — {len(fast)}")
            if fast:  # оставляем только достаточно быстрые
                top = [top[k] for k in fast]
                speeds = [speeds[k] for k in fast]
    speeds = speeds or [None] * len(top)
    # внутри групп (сначала белые списки) — от самых быстрых к медленным
    order = sorted(range(len(top)), key=lambda k: (0 if top[k][0][0] == "БС" else 1,
                                                    -(speeds[k] or 0), top[k][1]))
    items = []
    for k in order:
        (label, link, _, _), ms = top[k]
        cc, mbps = country_of(link), speeds[k]
        items.append({"link": rename(link, label, cc, ms, mbps), "cc": cc, "ms": round(ms),
                      "mbps": mbps, "wl": label == "БС"})
    with state_lock:
        if items:
            state.update(items=items, updated=time.time(), checked=len(found), alive=len(items), mode=mode)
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
        parts = self.path.split("?")[0].strip("/").split("/")
        if len(parts) == 3 and parts[0] == SUB_SECRET and parts[1] in ("open", "k"):
            self.open_page(parts[1], parts[2])
            return
        if not parts or parts[0] != SUB_SECRET or len(parts) > 2:
            self.send_error(404)
            return
        want = parts[1].upper() if len(parts) == 2 else ""
        with state_lock:
            items = [i for i in state["items"] if isinstance(i, dict)]
        if want == "BS":
            items, title = [i for i in items if i["wl"]], "VLESS · белые списки"
        elif want == "LIST":
            items = sorted(items, key=lambda i: (-(i.get("mbps") or 0), i["ms"]))
            title = "VLESS · сплошной список по скорости"
        elif want:
            items = [i for i in items if i["cc"] == want]
            title = f"VLESS · {flag(want)} {COUNTRY_RU.get(want, want)}"
        else:
            title = "VLESS · все страны"
        body = base64.b64encode("\n".join(i["link"] for i in items).encode()).decode()
        title = "base64:" + base64.b64encode(title.encode()).decode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("profile-title", title)
        self.send_header("profile-update-interval", "1")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body.encode())

    def open_page(self, kind, arg):
        """Страница-переходник: Telegram пускает в кнопках только http(s), отсюда открываем Happ."""
        if kind == "open":
            target = sub_url() + ("" if arg == "all" else "/" + arg)
            title = "Добавить подписку в Happ"
        else:
            with state_lock:
                hit = [i["link"] for i in state["items"] if isinstance(i, dict) and key_id(i["link"]) == arg]
            if not hit:
                data = ("<meta charset=utf-8><meta name=viewport content='width=device-width'>"
                        "<h3>Список уже обновился — нажмите кнопку в боте ещё раз, там свежие ключи.</h3>").encode()
                self.send_response(404)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            target, title = hit[0], "Добавить ключ в Happ"
        deep = "happ://add/" + target
        esc = lambda t: t.replace("&", "&amp;").replace("<", "&lt;").replace('"', "&quot;")
        page = f"""<!doctype html><html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>{title}</title>
<style>body{{font-family:-apple-system,system-ui,sans-serif;max-width:480px;margin:40px auto;padding:0 18px;text-align:center}}
a.b,button{{display:block;width:100%;box-sizing:border-box;padding:16px;margin:12px 0;border-radius:12px;border:0;
font-size:18px;font-weight:600;text-decoration:none}}a.b{{background:#2f7cf6;color:#fff}}button{{background:#e9eef6;color:#123}}
textarea{{width:100%;height:90px;font-size:12px;margin-top:8px}}p{{color:#555}}</style></head><body>
<h2>{title}</h2>
<a class="b" href="{esc(deep)}">Открыть в Happ</a>
<button onclick="navigator.clipboard.writeText(document.getElementById('t').value).then(()=>this.textContent='Скопировано ✓')">Скопировать</button>
<p>Если Happ не открылся — нажмите «Скопировать», затем в Happ «+» → «Вставить из буфера».</p>
<textarea id="t" readonly>{esc(target)}</textarea>
<script>setTimeout(function(){{location.href={json.dumps(deep)};}},300);</script>
</body></html>"""
        data = page.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *a):
        pass


def key_id(link):
    import hashlib
    return hashlib.sha1(link.encode()).hexdigest()[:10]


def open_url(arg):
    return f"{sub_url()}/open/{arg}"


def tg(method, **params):
    data = urllib.parse.urlencode(params).encode()
    raw = http_get(f"https://api.telegram.org/bot{BOT_TOKEN}/{method}", timeout=40, data=data)
    return json.loads(raw)


def answer_text():
    with state_lock:
        items = [i for i in state["items"] if isinstance(i, dict)]
        upd, chk, alive = state["updated"], state["checked"], state["alive"]
    when = time.strftime("%d.%m %H:%M", time.localtime(upd)) if upd else "ещё не обновлялся"
    wl = [i for i in items if i["wl"]]
    by_cc = {}
    for i in items:
        if i["cc"]:
            by_cc.setdefault(i["cc"], []).append(i["ms"])
    lines = [
        "Подписки для Happ (обновляются сами, серверы по пингу — от быстрых к медленным).",
        "Скопируйте ссылку → Happ → «+» → «Вставить из буфера».",
        "",
        f"🌍 Все страны ({len(items)}):",
        sub_url(),
        "",
        f"🏳️ Для белых списков на мобильном ({len(wl)}):",
        sub_url() + "/bs",
    ]
    if by_cc:
        lines += ["", "По странам:"]
        for cc, ms in sorted(by_cc.items(), key=lambda x: (-len(x[1]), min(x[1])))[:15]:
            lines.append(f"{flag(cc)} {COUNTRY_RU.get(cc, cc)} — {len(ms)} шт., от {min(ms)} мс:")
            lines.append(f"{sub_url()}/{cc.lower()}")
    lines += [
        "",
        f"Проверено {chk}, рабочих {alive}. Обновлено: {when}. Версия бота {VERSION}.",
        ("✅ Каждый ключ проверен по-настоящему: через него открываются сайты и Telegram."
         if state.get("mode") == "real" else "Проверено только соединение с сервером ключа."),
        "Пинг — время ответа сайта через ключ с сервера бота; в Happ нажмите «Тест», чтобы увидеть ваш.",
        "",
        "⚠️ Это бесплатные чужие серверы: не вводите через них пароли от банков и госуслуг.",
    ]
    return "\n".join(lines)


def start_menu():
    return json.dumps({"inline_keyboard": [
        [{"text": "➕ В Happ: все страны", "url": open_url("all")}],
        [{"text": "➕ В Happ: белые списки", "url": open_url("bs")}],
        [{"text": "🏳️ Ключи для белых списков", "callback_data": "BS"}],
        [{"text": "🔑 Все ключи", "callback_data": "KEYS"}, {"text": "📃 Сплошной список", "callback_data": "LIST"}],
    ]})


def keys_menu(items):
    rows, row = [], []
    for n, i in enumerate(items, 1):
        cc = i["cc"]
        row.append({"text": f"{n} {flag(cc)} {i['ms']} мс", "url": f"{sub_url()}/k/{key_id(i['link'])}"})
        if len(row) == 2:
            rows.append(row)
            row = []
    if row:
        rows.append(row)
    rows.append([{"text": "📋 Подписки", "callback_data": "SUBS"}])
    return json.dumps({"inline_keyboard": rows})


MENU = json.dumps({"inline_keyboard": [
    [{"text": "🏳️ Ключи для белых списков", "callback_data": "BS"}],
    [{"text": "🔑 Все ключи", "callback_data": "KEYS"}],
    [{"text": "📃 Сплошной список", "callback_data": "LIST"}],
    [{"text": "📋 Подписки", "callback_data": "SUBS"}],
]})

COMMANDS = json.dumps([
    {"command": "bs", "description": "🏳️ Белые списки — ссылка для Happ"},
    {"command": "keys", "description": "🔑 Все ключи — ссылка для Happ"},
    {"command": "list", "description": "📃 Сплошной список по скорости — ссылка для Happ"},
], ensure_ascii=False)

KEYBOARD = json.dumps({
    "keyboard": [[{"text": "🏳️ Белые списки"}, {"text": "🔑 Все ключи"}, {"text": "📃 Сплошной список"}]],
    "resize_keyboard": True,
})


def keys_text(want):
    """Топ-10 ключей vless:// по пингу: want = 'BS' | '' (все) | код страны."""
    with state_lock:
        items = [i for i in state["items"] if isinstance(i, dict)]
    if want == "BS":
        items, head = [i for i in items if i["wl"]], "🏳️ Ключи для белых списков"
    elif want:
        items, head = [i for i in items if i["cc"] == want], f"{flag(want)} {COUNTRY_RU.get(want, want)}"
    else:
        head = "🔑 Все страны"
    items = sorted(items, key=lambda i: i["ms"])[:10]
    keys_text.last = items
    if not items:
        return ["Пока нет рабочих ключей, попробуйте через несколько минут."]
    esc = lambda t: t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    chunks = [f"<b>{head}</b> — кнопка с номером под списком сразу открывает ключ в Happ. "
              "Или нажмите на ключ — он скопируется, затем в Happ «+» → «Вставить из буфера»."]
    for n, i in enumerate(items, 1):
        name = urllib.parse.unquote(i["link"].partition("#")[2])
        entry = f"{n}. {esc(name)}\n<code>{esc(i['link'])}</code>"
        if len(chunks[-1]) + len(entry) + 2 > 3900:  # лимит сообщения Telegram — 4096
            chunks.append(entry)
        else:
            chunks[-1] += "\n\n" + entry
    return chunks


LIST_MAX = 60


def list_text():
    """Все страны вместе, по пингу: блоками, каждый блок копируется одним нажатием."""
    with state_lock:
        items = sorted((i for i in state["items"] if isinstance(i, dict)), key=lambda i: i["ms"])[:LIST_MAX]
    if not items:
        return ["Пока нет рабочих ключей, попробуйте через несколько минут."]
    esc = lambda t: t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    blocks, cur = [], []
    for i in items:
        if cur and sum(len(esc(x)) + 1 for x in cur) + len(esc(i["link"])) > 3800:
            blocks.append(cur)
            cur = []
        cur.append(i["link"])
    blocks.append(cur)
    out, start = [], 1
    for b in blocks:
        end = start + len(b) - 1
        out.append(f"<b>📃 Ключи {start}–{end} из {len(items)}</b> (по пингу)\n"
                   f"<code>{esc(chr(10).join(b))}</code>")
        start = end + 1
    out[0] = ("Нажмите на блок — скопируются все ключи из него. В Happ: «+» → «Вставить из буфера», "
              "добавятся все сразу.\n\n" + out[0])
    return out


SIMPLE = {
    "BS": ("🏳️ Белые списки", "bs", "для мобильного интернета, когда работают только белые списки"),
    "KEYS": ("🔑 Все ключи", "all", "все страны: сначала ключи для белых списков, потом остальные, внутри — по скорости"),
    "LIST": ("📃 Сплошной список", "list", "все страны вперемешку, от самого быстрого по скорости к медленному"),
}


def simple_text(kind):
    title, path, about = SIMPLE[kind]
    with state_lock:
        items = [i for i in state["items"] if isinstance(i, dict)]
        upd = state["updated"]
    n = len([i for i in items if i["wl"]]) if kind == "BS" else len(items)
    link = sub_url() + ("" if path == "all" else "/" + path)
    when = time.strftime("%d.%m %H:%M", time.localtime(upd)) if upd else "—"
    text = (f"<b>{title}</b> — {about}.\n\n"
            f"Нажмите кнопку ниже — откроется Happ и добавит подписку ({n} рабочих ключей, "
            f"обновляются сами).\n\nИли нажмите на ссылку — она скопируется, затем в Happ «+» → «Вставить из буфера»:\n"
            f"<code>{link}</code>\n\nОбновлено: {when}")
    markup = json.dumps({"inline_keyboard": [
        [{"text": "➕ Открыть в Happ", "url": open_url(path)}],
        [{"text": SIMPLE[k][0], "callback_data": k} for k in SIMPLE if k != kind],
    ]})
    return text, markup


def reply(chat, text):
    want = text.strip().lstrip("/").split("@")[0].upper()
    if "БЕЛЫ" in want or want == "BS":
        kind = "BS"
    elif "ВСЕ КЛЮЧИ" in want or want in ("KEYS", "ALL"):
        kind = "KEYS"
    elif "СПЛОШНОЙ" in want or want == "LIST":
        kind = "LIST"
    else:
        kind = None
    if kind:
        body, markup = simple_text(kind)
        html = True
    else:
        body = ("Выберите, что добавить в Happ — каждая кнопка даёт одну ссылку-подписку:\n\n"
                "🏳️ Белые списки — для мобильного при ограничениях\n"
                "🔑 Все ключи — все страны\n"
                "📃 Сплошной список — все страны, по скорости\n\n"
                "В названии ключа — пинг и скорость (Мбит/с), измеренные с сервера бота; у вас на телефоне будет ниже.\n\n"
                f"В подписке только проверенные ключи: через каждый открываются сайты и Telegram, скорость не ниже {MIN_MBPS:g} Мбит/с.\n"
                "⚠️ Это бесплатные чужие серверы: не вводите через них пароли от банков и госуслуг.")
        markup = json.dumps({"inline_keyboard": [[{"text": SIMPLE[k][0], "callback_data": k}] for k in SIMPLE]})
        html = False
    params = dict(chat_id=chat, text=body, disable_web_page_preview="true", reply_markup=markup)
    if html:
        params["parse_mode"] = "HTML"
    try:
        tg("sendMessage", **params)
    except Exception as e:
        log("кнопки не приняты, шлю без них:", e)
        params["reply_markup"] = KEYBOARD
        tg("sendMessage", **params)


def bot_loop():
    offset, last = 0, {}
    try:
        tg("setMyCommands", commands=COMMANDS)
        tg("setChatMenuButton", menu_button=json.dumps({"type": "commands"}))
    except Exception as e:
        log("меню не установилось:", e)
    while True:
        try:
            res = tg("getUpdates", offset=offset, timeout=30)
            for upd in res.get("result", []):
                offset = upd["update_id"] + 1
                cb = upd.get("callback_query")
                if cb:
                    try:
                        tg("answerCallbackQuery", callback_query_id=cb["id"])
                        chat = ((cb.get("message") or {}).get("chat") or {}).get("id")
                        if chat:
                            reply(chat, cb.get("data") or "")
                    except Exception as e:
                        log("не ответил на кнопку:", e)
                    continue
                msg = upd.get("message") or {}
                chat = (msg.get("chat") or {}).get("id")
                if not chat:
                    continue
                now = time.time()
                if now - last.get(chat, 0) < 2:  # не чаще раза в 2 секунды на человека
                    continue
                last[chat] = now
                try:
                    reply(chat, msg.get("text") or "")
                except Exception as e:
                    log("не ответил:", e)
        except Exception as e:
            log("Telegram недоступен:", e)
            time.sleep(10)


def main():
    if "--check" in sys.argv:  # одно обновление и выход (для проверки)
        refresh()
        for i in state["items"][:8]:
            print(urllib.parse.unquote(i["link"].partition("#")[2]))
        print(answer_text())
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

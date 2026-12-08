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
VERSION = "4"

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
REFRESH_MIN = max(5, int(env("REFRESH_MIN", "30") or 30))
MAX_ITEMS = max(10, int(env("MAX_ITEMS", "120") or 120))
STATE_DIR = env("STATE_DIR", "/var/lib/vlessbot")
for extra in filter(None, (u.strip() for u in env("EXTRA_SOURCES").split(","))):
    SOURCES.append(("Свой", [extra]))

state_lock = threading.Lock()
state = {"items": [], "updated": 0, "checked": 0, "alive": 0}  # items: [{link, cc, ms, wl}]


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


def rename(link, label, cc, ms):
    country = COUNTRY_RU.get(cc, cc) if cc else "CDN"
    name = f"{flag(cc)} {country} · {round(ms)} мс" + (" · БС" if label == "БС" else "")
    return link.partition("#")[0] + "#" + urllib.parse.quote(name)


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
                raw = http_get(url)
                pairs = json_links(raw) if label == "JSON" else [(label, l) for l in decode_list(raw)]
            except Exception as e:
                log("источник недоступен:", url, e)
                continue
            for lab, link in pairs:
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
    # Сначала белые списки, внутри — по пингу по возрастанию; затем остальные тоже по пингу.
    alive.sort(key=lambda x: (0 if x[0][0] == "БС" else 1, x[1]))
    items = []
    for (label, link, _, _), ms in alive[:MAX_ITEMS]:
        cc = country_of(link)
        items.append({"link": rename(link, label, cc, ms), "cc": cc, "ms": round(ms), "wl": label == "БС"})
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
        parts = self.path.split("?")[0].strip("/").split("/")
        if not parts or parts[0] != SUB_SECRET or len(parts) > 2:
            self.send_error(404)
            return
        want = parts[1].upper() if len(parts) == 2 else ""
        with state_lock:
            items = [i for i in state["items"] if isinstance(i, dict)]
        if want == "BS":
            items, title = [i for i in items if i["wl"]], "VLESS · белые списки"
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

    def log_message(self, *a):
        pass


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
        f"Проверено {chk}, отвечают {alive}. Обновлено: {when}. Версия бота {VERSION}.",
        "Пинг измерен с сервера бота; в Happ нажмите «Тест», чтобы увидеть ваш.",
        "",
        "⚠️ Это бесплатные чужие серверы: не вводите через них пароли от банков и госуслуг.",
    ]
    return "\n".join(lines)


MENU = json.dumps({"inline_keyboard": [
    [{"text": "🏳️ Ключи для белых списков", "callback_data": "BS"}],
    [{"text": "🔑 Все ключи", "callback_data": "KEYS"}],
    [{"text": "📃 Сплошной список", "callback_data": "LIST"}],
    [{"text": "📋 Подписки", "callback_data": "SUBS"}],
]})

COMMANDS = json.dumps([
    {"command": "bs", "description": "🏳️ Ключи VLESS для белых списков"},
    {"command": "keys", "description": "🔑 Все ключи VLESS"},
    {"command": "list", "description": "📃 Сплошной список ключей (все страны вместе)"},
    {"command": "start", "description": "📋 Подписки для Happ"},
], ensure_ascii=False)

KEYBOARD = json.dumps({
    "keyboard": [[{"text": "🏳️ Ключи для белых списков"}, {"text": "🔑 Все ключи"}],
                 [{"text": "📃 Сплошной список"}, {"text": "📋 Подписки"}]],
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
    if not items:
        return ["Пока нет рабочих ключей, попробуйте через несколько минут."]
    esc = lambda t: t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    chunks = [f"<b>{head}</b> — нажмите на ключ, он скопируется, затем в Happ «+» → «Вставить из буфера»."]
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


def reply(chat, text):
    want = text.strip().lstrip("/").split("@")[0].upper()
    if want == "SUBS":
        want = "START"
    if "СПЛОШНОЙ" in want or want == "LIST":
        bodies, html = list_text(), True
    elif "БЕЛЫХ" in want or want == "BS":
        bodies, html = keys_text("BS"), True
    elif "ВСЕ КЛЮЧИ" in want or want == "KEYS":
        bodies, html = keys_text(""), True
    elif len(want) == 2 and want.isalpha() and want.isascii():
        bodies, html = keys_text(want), True
    else:
        bodies = [answer_text() + "\n\nКлючи vless:// — кнопками ниже, через «Меню» или командой страны, например /nl"]
        html = False
    for n, body in enumerate(bodies):
        markup = MENU if (not html or n == len(bodies) - 1) else KEYBOARD
        params = dict(chat_id=chat, text=body[:4096], disable_web_page_preview="true", reply_markup=markup)
        if html:
            params["parse_mode"] = "HTML"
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

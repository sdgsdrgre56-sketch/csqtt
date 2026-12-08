#!/usr/bin/env bash
# Установка Telegram-бота с подпиской VLESS для Happ.
# Запуск на сервере (под root):
#   curl -fsSL https://raw.githubusercontent.com/sdgsdrgre56-sketch/csqtt/mayak-admin-buhta/tools/vless-bot/install.sh | bash -s -- ТОКЕН_БОТА
# Повторный запуск обновляет бота и сохраняет прежнюю ссылку подписки.
set -euo pipefail
TOKEN="${1:-}"
PORT="${PORT:-8088}"
RAW="https://raw.githubusercontent.com/sdgsdrgre56-sketch/csqtt/mayak-admin-buhta/tools/vless-bot"

[ "$(id -u)" = 0 ] || { echo "[ERR] Запустите под root (sudo -i)"; exit 1; }
command -v python3 >/dev/null || { apt-get update -qq && apt-get install -y -qq python3; }

mkdir -p /opt/vlessbot
# Свежая версия без кеша GitHub (raw-ссылки кешируются до 5 минут)
curl -fsSL -H "Accept: application/vnd.github.raw" \
  "https://api.github.com/repos/sdgsdrgre56-sketch/csqtt/contents/tools/vless-bot/vlessbot.py?ref=mayak-admin-buhta" \
  -o /opt/vlessbot/vlessbot.py || curl -fsSL "$RAW/vlessbot.py?t=$(date +%s)" -o /opt/vlessbot/vlessbot.py
python3 -m py_compile /opt/vlessbot/vlessbot.py
curl -fsSL -H "Accept: application/vnd.github.raw" \
  "https://api.github.com/repos/sdgsdrgre56-sketch/csqtt/contents/tools/vless-bot/extra_keys.txt?ref=mayak-admin-buhta" \
  -o /opt/vlessbot/extra_keys.txt || true
chmod 644 /opt/vlessbot/extra_keys.txt 2>/dev/null || true

# Xray — чтобы проверять, что ключ правда открывает сайты и Telegram
case "$(uname -m)" in
  x86_64|amd64) XA=64 ;;
  aarch64|arm64) XA=arm64-v8a ;;
  armv7l) XA=arm32-v7a ;;
  *) XA="" ;;
esac
if [ -n "$XA" ] && [ ! -x /opt/vlessbot/xray ]; then
  if curl -fsSL -m 120 -o /tmp/xray.zip "https://github.com/XTLS/Xray-core/releases/latest/download/Xray-linux-$XA.zip" \
     && python3 -c "import zipfile;zipfile.ZipFile('/tmp/xray.zip').extract('xray','/opt/vlessbot')"; then
    chmod 755 /opt/vlessbot/xray
    echo "[OK] Xray $(/opt/vlessbot/xray version | head -1 | awk '{print $2}') — ключи будут проверяться по-настоящему"
  else
    echo "[WARN] Xray не скачался — будет только простая проверка ключей"
  fi
  rm -f /tmp/xray.zip
fi

ENVF=/etc/vlessbot.env
if [ -f "$ENVF" ]; then
  # shellcheck disable=SC1090
  . "$ENVF"
  [ -n "$TOKEN" ] && sed -i "s|^BOT_TOKEN=.*|BOT_TOKEN=$TOKEN|" "$ENVF"
  # проверка ключей — раз в 6 часов
  if grep -q '^MAX_ITEMS=' "$ENVF"; then sed -i 's|^MAX_ITEMS=.*|MAX_ITEMS=400|' "$ENVF"; fi
  if grep -q '^REFRESH_MIN=' "$ENVF"; then sed -i 's|^REFRESH_MIN=.*|REFRESH_MIN=360|' "$ENVF"; else echo 'REFRESH_MIN=360' >> "$ENVF"; fi
else
  [ -n "$TOKEN" ] || { echo "[ERR] Укажите токен бота: ... | bash -s -- ТОКЕН"; exit 1; }
  IP=$(curl -4 -fsS -m 10 https://api.ipify.org || hostname -I | awk '{print $1}')
  SECRET=$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')
  ( umask 077; printf 'BOT_TOKEN=%s\nPUBLIC_URL=http://%s:%s\nPORT=%s\nSUB_SECRET=%s\nREFRESH_MIN=360\nMAX_ITEMS=400\n' \
      "$TOKEN" "$IP" "$PORT" "$PORT" "$SECRET" > "$ENVF" )
fi

cat > /etc/systemd/system/vlessbot.service <<'EOF'
[Unit]
Description=VLESS subscription Telegram bot
After=network-online.target
Wants=network-online.target

[Service]
EnvironmentFile=/etc/vlessbot.env
ExecStart=/usr/bin/python3 /opt/vlessbot/vlessbot.py
Restart=always
RestartSec=10
DynamicUser=yes
StateDirectory=vlessbot
Environment=STATE_DIR=/var/lib/vlessbot
MemoryMax=400M

[Install]
WantedBy=multi-user.target
EOF

. "$ENVF"
if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then ufw allow "$PORT"/tcp >/dev/null; fi
iptables -C INPUT -p tcp --dport "$PORT" -j ACCEPT 2>/dev/null || iptables -I INPUT -p tcp --dport "$PORT" -j ACCEPT 2>/dev/null || true

systemctl daemon-reload
systemctl enable --now vlessbot >/dev/null
systemctl restart vlessbot
sleep 5
if systemctl is-active -q vlessbot; then
  echo "[OK] Бот запущен, версия $(grep -m1 '^VERSION' /opt/vlessbot/vlessbot.py | cut -d'"' -f2). Подписка: $PUBLIC_URL/$SUB_SECRET"
  if curl -fsS -m 10 "https://api.telegram.org/bot$BOT_TOKEN/getMe" >/dev/null; then
    echo "[OK] Telegram отвечает — напишите боту /start"
  else
    echo "[WARN] С этого сервера не открывается Telegram — бот не сможет отвечать. Поставьте его на другой сервер."
  fi
else
  echo "[ERR] Бот не запустился:"; journalctl -u vlessbot -n 20 --no-pager
fi

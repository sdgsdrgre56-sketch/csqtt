#!/bin/bash
# Проверка «Маяка людям» в эмуляторе: установка, запуск, все вкладки, ввод кода активации,
# скриншоты каждого экрана, поиск падений в logcat. Аргументы: APK, папка для скриншотов.
set -u
APK="$1"; OUT="$2"; mkdir -p "$OUT"
PKG=app.mayak.beacon
fail=0
note() { echo "== $*"; echo "$*" >> "$OUT/report.txt"; }

shot() { sleep 2; adb exec-out screencap -p > "$OUT/$1.png"; note "скриншот $1"; }

# центр элемента с текстом/описанием $1 из uiautomator
find_xy() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > "$OUT/ui.xml" 2>/dev/null
  python3 - "$1" "$OUT/ui.xml" <<'PY'
import re, sys
want, path = sys.argv[1], sys.argv[2]
xml = open(path, encoding="utf-8", errors="ignore").read()
for m in re.finditer(r'<node [^>]*>', xml):
    n = m.group(0)
    t = re.search(r' text="([^"]*)"', n); d = re.search(r'content-desc="([^"]*)"', n)
    if want in ((t.group(1) if t else "") + "|" + (d.group(1) if d else "")):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if b:
            x1, y1, x2, y2 = map(int, b.groups()); print((x1 + x2) // 2, (y1 + y2) // 2); break
PY
}

tap_text() {
  local xy; xy=$(find_xy "$1")
  if [ -z "$xy" ]; then note "НЕ НАЙДЕНО: «$1»"; return 1; fi
  adb shell input tap $xy; return 0
}

has_text() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -q "$1"; }

# Ширина как у обычного телефона (~390 dp): эмулятор 320 px при density 130.
adb shell wm density 130 >/dev/null 2>&1 || true
adb logcat -c
note "установка"
adb install -r -g "$APK" || { note "ОШИБКА установки"; exit 1; }
# без окна «работа в фоне»: сразу разрешаем как исключение из экономии батареи
adb shell dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1
adb shell cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 12
# системные окна (батарея, уведомления, обновление) закрываем, пока появляются
dismiss() {
  for round in 1 2 3 4; do
    local hit=0
    for w in "Allow" "Разрешить" "ALLOW" "Пропустить" "Понятно" "Позже" "Not now"; do
      if [ -n "$(find_xy "$w")" ]; then tap_text "$w" >/dev/null 2>&1; hit=1; sleep 2; fi
    done
    [ $hit = 0 ] && break
  done
}
dismiss; sleep 3; dismiss
shot 01-главная
dismiss

if has_text "Нужен код активации\|Пробный доступ"; then note "OK: на главной просят код активации"; else note "ОШИБКА: нет блока кода активации"; fail=1; fi
# «ВК» отдельным словом (не «ВКЛЮЧИТЬ»)
if adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell cat /sdcard/ui.xml | grep -o 'text="[^"]*"' | grep -qE 'VK|(^|[^А-ЯЁа-яё])ВК([^А-ЯЁа-яё]|$)|хэш|Хэш'; then note "ОШИБКА: на главной есть упоминание ВК/хэшей"; fail=1; else note "OK: на главной нет ВК"; fi

# неверный код
xy=$(find_xy "XXXX-XXXX")
if [ -n "$xy" ]; then
  adb shell input tap $xy; sleep 1
  adb shell input text "AAAA-BBBB-CCCC-DDDD-EEEE-FFFF"; adb shell input keyevent 111; sleep 1
  tap_text "Активировать"; sleep 2; shot 02-неверный-код
  if has_text "не подходит"; then note "OK: неверный код отклонён"; else note "ОШИБКА: неверный код не отклонён"; fail=1; fi
  # верный код на 30 дней (сделан тем же секретом, что и в админке)
  CODE=$(python3 "$(dirname "$0")/buhta_gen_code.py" 30)
  adb shell input tap $xy; sleep 1
  adb shell input keyevent KEYCODE_MOVE_END; for i in $(seq 1 40); do adb shell input keyevent 67; done
  adb shell input text "$CODE"; adb shell input keyevent 111; sleep 1
  tap_text "Активировать"; sleep 3; shot 03-код-принят
  if has_text "Код принят\|Доступ до"; then note "OK: верный код принят, срок показан"; else note "ОШИБКА: верный код не принят"; fail=1; fi
  # повторно тот же код
  tap_text "Ввести код" && { sleep 1; xy2=$(find_xy "XXXX-XXXX"); [ -n "$xy2" ] && adb shell input tap $xy2; adb shell input text "$CODE"; adb shell input keyevent 111; tap_text "Активировать"; sleep 2; shot 04-повтор-кода
    if has_text "уже был использован"; then note "OK: повтор кода отклонён"; else note "ОШИБКА: повтор кода не отклонён"; fail=1; fi; }
else
  note "ОШИБКА: нет поля для кода"; fail=1
fi

adb shell input keyevent 111; sleep 1  # спрятать клавиатуру (не «назад»: он закрывает приложение)
for tab in "Серверы" "Исключения" "Логи" "Помощь"; do
  if tap_text "$tab"; then
    shot "05-вкладка-$tab"
    if [ "$tab" = "Серверы" ]; then
      if has_text "Хэши звонков\|Режим кредов\|Откуда брать хэши\|Транспорт"; then note "ОШИБКА: на «Ссылке» остались настройки ВК"; fail=1; else note "OK: на «Ссылке» нет настроек ВК"; fi
      if has_text "194.87.30.212\|Сервер\|серв"; then note "OK: встроенный сервер виден"; fi
    fi
  else fail=1; fi
done

# включение маяка без сервера в эмуляторе: приложение не должно падать
tap_text "Главная" && sleep 2
xy=$(find_xy "Включить")
if [ -n "$xy" ]; then
  adb shell input tap $xy; sleep 4
  tap_text "OK" >/dev/null 2>&1; tap_text "ОК" >/dev/null 2>&1   # системное окно VPN
  sleep 15; shot 06-после-включения
fi

adb logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  note "ОШИБКА: приложение упало (FATAL EXCEPTION)"; grep -A20 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -40 >> "$OUT/report.txt"; fail=1
else
  note "OK: падений нет"
fi
pidof_out=$(adb shell pidof "$PKG"); [ -n "$pidof_out" ] && note "OK: приложение работает (pid $pidof_out)" || { note "ОШИБКА: процесс приложения не найден"; fail=1; }
echo "fail=$fail" >> "$OUT/report.txt"
exit $fail

package main

// Корневые сертификаты для Android. Go берёт их из /system/etc/security/cacerts, а там на части
// телефонов нет нужного корня (обновлённые корни лежат в APEX, а российский корень Минцифры —
// у пользователя). Тогда «x509: certificate signed by unknown authority» к vcall.saby.ru.
// Поэтому кладём свой набор (Mozilla + российский корень, если CI его добавил) в файл и
// указываем его Go через SSL_CERT_FILE, а каталоги телефона — через SSL_CERT_DIR.

import (
	_ "embed"
	"os"
	"path/filepath"
	"runtime"
)

//go:embed roots.pem
var embeddedRoots []byte

func init() {
	if runtime.GOOS != "android" || os.Getenv("SSL_CERT_FILE") != "" {
		return
	}
	dir := os.Getenv("BUHTA_CACHE")
	if dir == "" {
		dir = os.TempDir()
	}
	path := filepath.Join(dir, "buhta-roots.pem")
	if err := os.WriteFile(path, embeddedRoots, 0o600); err == nil {
		os.Setenv("SSL_CERT_FILE", path)
	}
	if os.Getenv("SSL_CERT_DIR") == "" {
		os.Setenv("SSL_CERT_DIR", "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts:/data/misc/user/0/cacerts-added")
	}
}

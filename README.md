# Android Proxy Manager (Rooted)

Quản lý proxy toàn diện cho Android rooted: system-wide, per-app, CLI/Intent API.

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                     Android App (APK)                        │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────────┐  │
│  │  Compose UI  │  │  ViewModel   │  │  Room Database   │  │
│  │  - HomeScreen│  │  ProxyVM     │  │  - proxies       │  │
│  │  - AddProxy  │  │              │  │  - app_proxies   │  │
│  │  - AppProxy  │  │              │  │                  │  │
│  │  - Settings  │  │              │  │                  │  │
│  └──────────────┘  └──────────────┘  └──────────────────┘  │
│                                                              │
│  ┌──────────────────────────────────────────────────────┐   │
│  │              Intent/CLI API (BroadcastReceiver)       │   │
│  │  SET_GLOBAL_PROXY | CLEAR_GLOBAL | SET_APP_PROXY ...  │   │
│  └──────────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────────┘
         │ su                              │ config.json
         ▼                                 ▼
┌─────────────────────┐    ┌──────────────────────────────────┐
│   Magisk Module     │    │         LSPosed Module            │
│                     │    │                                   │
│  service.sh (root)  │    │  XposedInit.kt                   │
│  - iptables TPROXY  │    │  - Hook ProxySelector            │
│  - Settings.Global  │    │  - Hook OkHttp3                  │
│  - Named pipe IPC   │    │  - Hook WebView                  │
│                     │    │  - Per-app config from JSON      │
└─────────────────────┘    └──────────────────────────────────┘
         │
         ▼
┌─────────────────────┐
│  /data/local/       │
│  proxy-manager/     │
│  ├── config.json    │  ← shared config (app ↔ magisk ↔ lsposed)
│  ├── cmd.pipe       │  ← named pipe for IPC
│  └── service.pid    │
└─────────────────────┘
```

## Features

| Feature | Method | Layer |
|---------|--------|-------|
| System-wide HTTP proxy | `Settings.Global.HTTP_PROXY` | Magisk (root) |
| Transparent proxy (all TCP) | `iptables TPROXY` | Magisk (root) |
| Per-app proxy (iptables) | `iptables -m owner --uid-owner` | Magisk (root) |
| Per-app proxy (hook) | OkHttp/ProxySelector hooks | LSPosed |
| Proxy list management | Room DB | App |
| Proxy testing | OkHttp direct test | App |
| CLI/Intent API | BroadcastReceiver | App |

## Proxy Modes

- **SYSTEM** — Sets `Settings.Global.HTTP_PROXY` (affects HTTP/HTTPS in most apps)
- **TPROXY** — iptables transparent proxy (all TCP, requires local proxy listener)
- **PER_APP** — Per-UID iptables rules + LSPosed hooks

## Installation

### 1. Magisk Module
```bash
# Zip the magisk-module directory
cd magisk-module
zip -r proxy-manager-magisk.zip .
# Flash via Magisk Manager
```

### 2. Android App (includes LSPosed module)
```bash
cd app
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 3. LSPosed Setup
1. Open LSPosed Manager
2. Enable **Proxy Manager** module
3. Select target apps in scope
4. Reboot or force-stop target apps

## CLI / Intent API

```bash
# Set global proxy (HTTP mode)
adb shell am broadcast -a com.proxymanager.SET_GLOBAL_PROXY \
    --es host "1.2.3.4" --ei port 8080 --es mode "SYSTEM"

# Set global proxy (TPROXY mode)
adb shell am broadcast -a com.proxymanager.SET_GLOBAL_PROXY \
    --es host "1.2.3.4" --ei port 8080 --es mode "TPROXY"

# Clear global proxy
adb shell am broadcast -a com.proxymanager.CLEAR_GLOBAL_PROXY

# Set per-app proxy (proxy_id from DB)
adb shell am broadcast -a com.proxymanager.SET_APP_PROXY \
    --es package "com.example.app" --el proxy_id 1

# Clear per-app proxy
adb shell am broadcast -a com.proxymanager.CLEAR_APP_PROXY \
    --es package "com.example.app"

# Toggle proxy on/off
adb shell am broadcast -a com.proxymanager.TOGGLE_PROXY

# Reload config (after manual config.json edit)
adb shell am broadcast -a com.proxymanager.RELOAD_CONFIG
```

## Config File

Shared config at `/data/local/proxy-manager/config.json`:

```json
{
  "enabled": true,
  "mode": "tproxy",
  "global_proxy": "1.2.3.4:8080",
  "tproxy_port": 8118,
  "app_proxies": {
    "com.example.app": {
      "host": "1.2.3.4",
      "port": 8080,
      "type": "HTTP",
      "uid": 10123,
      "enabled": true
    }
  }
}
```

## Project Structure

```
android-proxy-rooted/
├── magisk-module/              # Magisk module (flash as zip)
│   ├── module.prop
│   ├── customize.sh            # Installer
│   ├── post-fs-data.sh         # Early boot setup
│   ├── service.sh              # Root service (iptables + IPC)
│   └── META-INF/
│
└── app/                        # Android Studio project
    └── app/src/main/
        ├── AndroidManifest.xml
        ├── assets/xposed_init  # LSPosed entry point
        └── java/com/proxymanager/
            ├── data/           # Room DB, Repository, DataStore
            ├── root/           # RootCommand, IptablesManager, ProxyTester
            ├── service/        # ProxyService, IntentReceiver, BootReceiver
            ├── ui/             # Compose screens
            ├── viewmodel/      # ProxyViewModel
            ├── xposed/         # LSPosed hooks (XposedInit)
            └── di/             # Hilt modules
```

## Requirements

- Android 8.0+ (API 26+)
- Magisk 20.4+
- LSPosed (for per-app hook mode)
- Root access granted to ProxyManager app

## Security Notes

- The `com.proxymanager.CONTROL` permission is `signature|privileged` — only apps signed with the same key or system apps can send control intents
- For ADB usage (testing/automation), use `adb shell` which runs as shell user with broadcast permissions
- Config file at `/data/local/proxy-manager/` is world-readable (needed for LSPosed hooks running in other app processes)

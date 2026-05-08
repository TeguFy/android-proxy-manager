#!/system/bin/sh
# post-fs-data.sh - Runs early in boot with root

MODDIR="${0%/*}"
CONFIG_DIR="/data/local/proxy-manager"

# Ensure config directory exists
mkdir -p "$CONFIG_DIR"
chmod 777 "$CONFIG_DIR"

# Create default config if not exists
if [ ! -f "$CONFIG_DIR/config.json" ]; then
    cat > "$CONFIG_DIR/config.json" << 'EOF'
{
  "enabled": false,
  "mode": "disabled",
  "global_proxy": null,
  "app_proxies": {},
  "bypass_apps": ["com.android.vending", "com.google.android.gms"]
}
EOF
    chmod 666 "$CONFIG_DIR/config.json"
fi

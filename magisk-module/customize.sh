#!/system/bin/sh
# Magisk Module Installer Script

SKIPUNZIP=1

# Extract module files
unzip -o "$ZIPFILE" 'system/*' -d "$MODPATH" >&2
unzip -o "$ZIPFILE" 'service.sh' -d "$MODPATH" >&2
unzip -o "$ZIPFILE" 'post-fs-data.sh' -d "$MODPATH" >&2
unzip -o "$ZIPFILE" 'module.prop' -d "$MODPATH" >&2

# Set permissions
set_perm_recursive "$MODPATH" root root 0755 0644
set_perm "$MODPATH/service.sh" root root 0755
set_perm "$MODPATH/post-fs-data.sh" root root 0755

# Create config directory
mkdir -p /data/local/proxy-manager
chmod 777 /data/local/proxy-manager

ui_print "- Proxy Manager Magisk Module installed"
ui_print "- Install the ProxyManager APK to manage proxies"

#!/system/bin/sh
# service.sh - Runs as root after boot, manages iptables proxy rules

MODDIR="${0%/*}"
CONFIG_DIR="/data/local/proxy-manager"
SOCKET_PATH="$CONFIG_DIR/proxy.sock"
PID_FILE="$CONFIG_DIR/service.pid"
LOG_FILE="$CONFIG_DIR/service.log"

log() {
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*" >> "$LOG_FILE"
}

# ─── iptables TPROXY setup ────────────────────────────────────────────────────

PROXY_MARK=0x01
PROXY_TABLE=100
TPROXY_PORT=8118   # local tproxy listener port (set by app)

setup_tproxy_rules() {
    local proxy_host="$1"
    local proxy_port="$2"

    log "Setting up TPROXY rules → $proxy_host:$proxy_port"

    # Routing: packets marked with PROXY_MARK go to loopback
    ip rule add fwmark "$PROXY_MARK" table "$PROXY_TABLE" 2>/dev/null
    ip route add local default dev lo table "$PROXY_TABLE" 2>/dev/null

    # Mangle table: redirect TCP to tproxy port
    iptables -t mangle -N PROXY_TPROXY 2>/dev/null
    iptables -t mangle -F PROXY_TPROXY

    # Skip local/private addresses
    iptables -t mangle -A PROXY_TPROXY -d 127.0.0.0/8 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -d 10.0.0.0/8 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -d 172.16.0.0/12 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -d 192.168.0.0/16 -j RETURN

    # TPROXY all TCP traffic
    iptables -t mangle -A PROXY_TPROXY -p tcp -j TPROXY \
        --tproxy-mark "$PROXY_MARK" \
        --on-port "$TPROXY_PORT"

    iptables -t mangle -A PREROUTING -j PROXY_TPROXY

    log "TPROXY rules applied"
}

setup_app_tproxy() {
    local uid="$1"
    local proxy_host="$2"
    local proxy_port="$3"

    log "Setting up per-app TPROXY for UID $uid → $proxy_host:$proxy_port"

    # Ensure routing rules are in place (idempotent)
    ip rule add fwmark "$PROXY_MARK" table "$PROXY_TABLE" 2>/dev/null
    ip route add local default dev lo table "$PROXY_TABLE" 2>/dev/null

    # Ensure PREROUTING TPROXY chain exists for inbound/forwarded traffic
    iptables -t mangle -N PROXY_TPROXY 2>/dev/null
    iptables -t mangle -F PROXY_TPROXY
    iptables -t mangle -A PROXY_TPROXY -d 127.0.0.0/8 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -d 10.0.0.0/8 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -d 172.16.0.0/12 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -d 192.168.0.0/16 -j RETURN
    iptables -t mangle -A PROXY_TPROXY -p tcp -j TPROXY \
        --tproxy-mark "$PROXY_MARK" \
        --on-port "$TPROXY_PORT"
    iptables -t mangle -D PREROUTING -j PROXY_TPROXY 2>/dev/null
    iptables -t mangle -A PREROUTING -j PROXY_TPROXY

    # Per-app OUTPUT: mark packets from this UID so they re-enter via loopback
    # TPROXY cannot be used in OUTPUT; use MARK + reroute instead
    iptables -t mangle -N "PROXY_APP_$uid" 2>/dev/null
    iptables -t mangle -F "PROXY_APP_$uid"
    iptables -t mangle -A "PROXY_APP_$uid" -d 127.0.0.0/8 -j RETURN
    iptables -t mangle -A "PROXY_APP_$uid" -d 10.0.0.0/8 -j RETURN
    iptables -t mangle -A "PROXY_APP_$uid" -d 172.16.0.0/12 -j RETURN
    iptables -t mangle -A "PROXY_APP_$uid" -d 192.168.0.0/16 -j RETURN
    iptables -t mangle -A "PROXY_APP_$uid" -p tcp -j MARK --set-mark "$PROXY_MARK"

    iptables -t mangle -D OUTPUT -m owner --uid-owner "$uid" -j "PROXY_APP_$uid" 2>/dev/null
    iptables -t mangle -A OUTPUT -m owner --uid-owner "$uid" -j "PROXY_APP_$uid"

    log "Per-app TPROXY rules applied for UID $uid"
}

teardown_tproxy_rules() {
    log "Tearing down TPROXY rules"
    iptables -t mangle -D PREROUTING -j PROXY_TPROXY 2>/dev/null
    iptables -t mangle -F PROXY_TPROXY 2>/dev/null
    iptables -t mangle -X PROXY_TPROXY 2>/dev/null
    ip rule del fwmark "$PROXY_MARK" table "$PROXY_TABLE" 2>/dev/null
    ip route del local default dev lo table "$PROXY_TABLE" 2>/dev/null
}

set_system_proxy() {
    local host="$1"
    local port="$2"
    settings put global http_proxy "$host:$port"
    settings put global global_http_proxy_host "$host"
    settings put global global_http_proxy_port "$port"
    log "System proxy set: $host:$port"
}

clear_system_proxy() {
    settings put global http_proxy ":0"
    settings delete global global_http_proxy_host
    settings delete global global_http_proxy_port
    log "System proxy cleared"
}

# ─── Command socket server ─────────────────────────────────────────────────────

handle_command() {
    local cmd="$1"
    local args="$2"

    case "$cmd" in
        SET_GLOBAL)
            # args: host:port
            local host="${args%%:*}"
            local port="${args##*:}"
            set_system_proxy "$host" "$port"
            setup_tproxy_rules "$host" "$port"
            echo "OK"
            ;;
        CLEAR_GLOBAL)
            clear_system_proxy
            teardown_tproxy_rules
            echo "OK"
            ;;
        SET_APP)
            # args: uid:host:port
            local uid="${args%%:*}"
            local rest="${args#*:}"
            local host="${rest%%:*}"
            local port="${rest##*:}"
            setup_app_tproxy "$uid" "$host" "$port"
            echo "OK"
            ;;
        CLEAR_APP)
            local uid="$args"
            iptables -t mangle -D OUTPUT -m owner --uid-owner "$uid" -j "PROXY_APP_$uid" 2>/dev/null
            iptables -t mangle -F "PROXY_APP_$uid" 2>/dev/null
            iptables -t mangle -X "PROXY_APP_$uid" 2>/dev/null
            echo "OK"
            ;;
        STATUS)
            echo "RUNNING"
            ;;
        RELOAD)
            apply_config
            echo "OK"
            ;;
        *)
            echo "UNKNOWN_CMD"
            ;;
    esac
}

apply_config() {
    if [ ! -f "$CONFIG_DIR/config.json" ]; then
        return
    fi

    local enabled mode global_proxy
    enabled=$(grep -o '"enabled":[^,}]*' "$CONFIG_DIR/config.json" | grep -o 'true\|false')
    mode=$(grep -o '"mode":"[^"]*"' "$CONFIG_DIR/config.json" | cut -d'"' -f4)

    if [ "$enabled" = "true" ]; then
        case "$mode" in
            global)
                local proxy_str
                proxy_str=$(grep -o '"global_proxy":"[^"]*"' "$CONFIG_DIR/config.json" | cut -d'"' -f4)
                if [ -n "$proxy_str" ]; then
                    local host="${proxy_str%%:*}"
                    local port="${proxy_str##*:}"
                    set_system_proxy "$host" "$port"
                fi
                ;;
            tproxy)
                local proxy_str
                proxy_str=$(grep -o '"global_proxy":"[^"]*"' "$CONFIG_DIR/config.json" | cut -d'"' -f4)
                if [ -n "$proxy_str" ]; then
                    local host="${proxy_str%%:*}"
                    local port="${proxy_str##*:}"
                    setup_tproxy_rules "$host" "$port"
                fi
                ;;
        esac
    else
        teardown_tproxy_rules
        clear_system_proxy
    fi
}

# ─── Main loop ─────────────────────────────────────────────────────────────────

log "Proxy Manager service starting..."
echo $$ > "$PID_FILE"

# Apply config on boot
sleep 5
apply_config

# Watch for config changes and commands via named pipe
PIPE="$CONFIG_DIR/cmd.pipe"
rm -f "$PIPE"
mkfifo "$PIPE"
chmod 600 "$PIPE"

log "Listening for commands on $PIPE"

while true; do
    if read -r line < "$PIPE"; then
        cmd="${line%% *}"
        args="${line#* }"
        [ "$args" = "$cmd" ] && args=""
        response=$(handle_command "$cmd" "$args")
        echo "$response" > "$CONFIG_DIR/cmd.response"
        log "CMD: $cmd $args → $response"
    fi
done

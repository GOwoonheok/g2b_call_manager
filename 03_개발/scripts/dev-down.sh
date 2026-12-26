#!/usr/bin/env bash
# 사용: dev-down.sh [--purge]   (--purge 는 DB 볼륨·네트워크·비밀·이미지까지 지운다. pps-* 만)
set -u
for c in pps-proxy pps-web pps-lawmcp pps-db; do podman rm -f "$c" >/dev/null 2>&1; done
if [ "${1:-}" = "--purge" ]; then
  podman volume rm -f pps-db-data >/dev/null 2>&1
  podman network rm -f pps-front pps-back >/dev/null 2>&1
  podman secret rm pps_db_password pps_bootstrap_password pps_secret_key pps_lawmcp_token >/dev/null 2>&1
  podman rmi -f localhost/pps-web:dev localhost/pps-proxy:dev localhost/pps-lawmcp:dev >/dev/null 2>&1
fi
podman ps -a --filter name=pps- --format '{{.Names}} {{.Status}}'

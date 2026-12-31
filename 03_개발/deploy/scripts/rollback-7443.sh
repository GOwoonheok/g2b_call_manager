#!/usr/bin/env bash
# 되돌리기: 평가공정성(fair)이 다시 7443 을 직접 열고, 통합 입구는 서버 안 6443 으로 물러난다. root 세션에서 실행한다.
set -euo pipefail
UNIT=/etc/systemd/system/fair.service
ENVF=/srv/pps/conf/pps.env
die() { echo "FATAL: $*" >&2; exit 1; }
[ "$(id -u)" = "0" ] || die "root 세션이 아니다"
BAK="$(ls -1t "$UNIT".bak-portal-* 2>/dev/null | head -1 || true)"
[ -n "$BAK" ] || die "fair.service 사본(.bak-portal-*)이 없다 — 손으로 '-p \${FAIR_PORT}:7443 \\' 줄을 되살린다"

echo "[1] 입구를 서버 안 6443 으로(7443 을 놓는다)"
if [ -f "$ENVF" ]; then
  # 전환 전 값을 cutover 가 남긴 사본에서 되살린다(6443 이 아닌 포트로 설치한 경우 대비). 사본이 없으면 127.0.0.1:6443.
  EBAK="$(ls -1t "$ENVF".bak-portal-* 2>/dev/null | head -1 || true)"
  PREV=""
  [ -n "$EBAK" ] && PREV="$(grep -m1 '^PPS_PUBLISH=' "$EBAK" | cut -d= -f2- || true)"
  [ -n "$PREV" ] || PREV=127.0.0.1:6443
  sed -i "s|^PPS_PUBLISH=.*|PPS_PUBLISH=$PREV|" "$ENVF"
  systemctl restart pps-proxy || echo "  (pps-proxy 를 다시 띄우지 못했다 — podman stop pps-proxy 로 7443 을 놓게 한다)" >&2
fi
echo "[2] fair.service 복원: $BAK"
cp -p "$UNIT" "$UNIT.portal-$(date +%Y%m%d-%H%M%S)"
cp -p "$BAK" "$UNIT"
systemctl daemon-reload
systemctl restart fair
echo "[3] 확인 — 최대 2분"
for i in $(seq 1 60); do
  b="$(curl -ks -o /dev/null -w '%{http_code}' https://localhost:7443/healthz || true)"
  [ "$b" = "200" ] && break
  sleep 2
done
echo "  평가공정성 healthz(7443 직접): ${b:-?}"
[ "${b:-}" = "200" ] && echo "되돌림 완료." || { echo "★응답 없음: podman logs --tail 40 fair" >&2; exit 1; }

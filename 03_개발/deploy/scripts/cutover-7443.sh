#!/usr/bin/env bash
# 전환: 7443 을 평가공정성(fair)에서 통합 입구(pps-proxy)로 넘긴다. root 세션에서 실행한다(su/sudo 를 쓰지 않는다).
#   하는 일  ① fair.service 사본을 남기고, 호스트 포트 줄(-p ${FAIR_PORT}:7443)을 플랫폼 망(--network pps-front --network-alias fair)으로 바꿈
#            (별칭 fair: 입구 nginx 가 'fair' 라는 이름으로 찾으므로, 컨테이너 이름이 fair 가 아니어도 닿게 한다)
#            ② fair 다시 띄움(자료는 그대로, 7443 을 놓음)  ③ 입구를 7443 으로 다시 띄움  ④ 확인
#   되돌리기  rollback-7443.sh
# 방화벽은 바꾸지 않는다(7443 은 이미 열려 있다).
set -euo pipefail
UNIT=/etc/systemd/system/fair.service
ENVF=/srv/pps/conf/pps.env
TS="$(date +%Y%m%d-%H%M%S)"
die() { echo "FATAL: $*" >&2; exit 1; }

[ "$(id -u)" = "0" ] || die "root 세션이 아니다(root 직접 로그인으로 실행한다)"
[ -f "$UNIT" ] || die "$UNIT 가 없다"
[ -f "$ENVF" ] || die "$ENVF 가 없다 — 플랫폼을 먼저 설치한다(INSTALL-통합7443.md 3~6절)"
podman network exists pps-front || die "pps-front 망이 없다 — 플랫폼을 먼저 띄운다"
[ -n "$(podman ps -q --filter name=^pps-web$ --filter status=running)" ] || die "pps-web 이 떠 있지 않다 — 플랫폼을 먼저 확인한다"

if grep -q -- '--network pps-front' "$UNIT"; then
  echo "[1] fair.service 는 이미 플랫폼 망을 쓴다 — 고치지 않는다"
else
  grep -qE '^[[:space:]]*-p \$\{FAIR_PORT\}:7443 \\$' "$UNIT" || die "fair.service 에 '-p \${FAIR_PORT}:7443 \\' 줄이 없다 — 손으로 확인한다(고치지 않았다)"
  cp -p "$UNIT" "$UNIT.bak-portal-$TS"
  sed -i -E 's|^([[:space:]]*)-p \$\{FAIR_PORT\}:7443 \\$|\1--network pps-front --network-alias fair \\|' "$UNIT"
  echo "[1] fair.service 수정(사본: $UNIT.bak-portal-$TS)"
fi

echo "[2] fair 다시 띄움 — 여기서부터 서비스가 잠깐 멈춘다"
systemctl daemon-reload
systemctl restart fair

echo "[3] 입구를 7443 으로"
cp -p "$ENVF" "$ENVF.bak-portal-$TS"
if grep -q '^PPS_PUBLISH=' "$ENVF"; then sed -i 's|^PPS_PUBLISH=.*|PPS_PUBLISH=7443|' "$ENVF"; else echo 'PPS_PUBLISH=7443' >> "$ENVF"; fi
systemctl restart pps-proxy

echo "[4] 확인 — 최대 2분"
ok=0
for i in $(seq 1 60); do
  a="$(curl -ks -o /dev/null -w '%{http_code}' https://localhost:7443/pps-industry/login || true)"
  b="$(curl -ks -o /dev/null -w '%{http_code}' https://localhost:7443/healthz || true)"
  [ "$a" = "200" ] && [ "$b" = "200" ] && { ok=1; break; }
  sleep 2
done
echo "  플랫폼 로그인 화면: ${a:-?}   평가공정성 healthz: ${b:-?}"
echo "  평가공정성 준비상태: $(curl -ks https://localhost:7443/readyz || true)"
if [ "$ok" = "1" ]; then
  echo "완료. 브라우저에서 https://<서버>:7443/ → 메인 화면 → 메뉴 '평가공정성 점검' → 로그인까지 눈으로 확인한다."
else
  echo "★확인 실패. 로그: podman logs --tail 40 pps-proxy / podman logs --tail 40 fair" >&2
  echo "  되돌리기: bash rollback-7443.sh" >&2
  exit 1
fi

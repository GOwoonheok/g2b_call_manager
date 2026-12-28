#!/usr/bin/env bash
# 개발 PC(Podman machine)에서 pps-db / pps-web / pps-proxy 를 빌드·기동한다. pps-* 이름의 자원만 다룬다.
set -euo pipefail
export MSYS_NO_PATHCONV=1
ROOT="$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))"
SEC="$ROOT/.dev-secrets"
mkdir -p "$SEC/tls"

# 1) 비밀·인증서 (없을 때만 만든다. 값은 이 폴더에만 있고 문서·채팅에 쓰지 않는다)
mk_secret() {  # podman 4.9 의 --replace 는 secret 이 없으면 실패한다 → 없으면 그냥 만든다. 값은 표준입력으로
  if podman secret exists "$1"; then podman secret create --replace "$1" - >/dev/null
  else podman secret create "$1" - >/dev/null; fi
}
[ -f "$SEC/db_password" ]        || openssl rand -hex 24 | tr -d '\r\n' > "$SEC/db_password"
[ -f "$SEC/secret_key" ]        || openssl rand -hex 32 | tr -d '\r\n' > "$SEC/secret_key"
[ -f "$SEC/agency_jwt_secret" ] || openssl rand -hex 32 | tr -d '\r\n' > "$SEC/agency_jwt_secret"
[ -f "$SEC/bootstrap_password" ] || openssl rand -base64 18 | tr -d '\r\n=/+' > "$SEC/bootstrap_password"
if [ ! -f "$SEC/tls/server.crt" ]; then
  openssl req -x509 -newkey rsa:2048 -nodes -days 365 -keyout "$SEC/tls/server.key" -out "$SEC/tls/server.crt" \
    -subj "/CN=pps.local" -addext "subjectAltName=DNS:localhost,DNS:pps.local,IP:127.0.0.1" 2>/dev/null
  chmod 644 "$SEC/tls/server.key"   # 개발용: 컨테이너 사용자(101)가 읽어야 한다
fi
printf %s "$(cat "$SEC/db_password")"        | mk_secret pps_db_password
printf %s "$(cat "$SEC/bootstrap_password")" | mk_secret pps_bootstrap_password
printf %s "$(cat "$SEC/secret_key")" | mk_secret pps_secret_key
printf %s "$(cat "$SEC/agency_jwt_secret")" | mk_secret pps_agency_jwt
[ -f "$SEC/lawmcp_token" ] || openssl rand -hex 32 | tr -d '\r\n' > "$SEC/lawmcp_token"
printf %s "$(cat "$SEC/lawmcp_token")" | mk_secret pps_lawmcp_token

# 2) 네트워크·볼륨
podman network exists pps-back  || podman network create --internal pps-back  >/dev/null
podman network exists pps-front || podman network create pps-front >/dev/null
podman volume exists pps-db-data || podman volume create pps-db-data >/dev/null

# 3) 이미지 빌드
podman build -q -t localhost/pps-web:dev   "$ROOT/pps-web"
podman build -q -t localhost/pps-proxy:dev "$ROOT/pps-proxy"
podman build -q -t localhost/pps-lawmcp:dev "$ROOT/pps-lawmcp"   # 법령 MCP 서버(korean-law-mcp, 판 고정). 처음 한 번만 npm 에서 받는다

# 4) 기동 (이미 있으면 교체)
for c in pps-proxy pps-web pps-lawmcp pps-db; do podman rm -f "$c" >/dev/null 2>&1 || true; done

podman run -d --name pps-db --network pps-back --network-alias pps-db \
  --memory 512m --pids-limit 200 --security-opt no-new-privileges \
  -e POSTGRES_DB=pps -e POSTGRES_USER=pps_app -e POSTGRES_PASSWORD_FILE=/run/secrets/pg_pw \
  --secret pps_db_password,target=pg_pw \
  -v pps-db-data:/var/lib/postgresql/data \
  --health-cmd 'pg_isready -U pps_app -d pps' --health-interval 10s --health-retries 6 \
  docker.io/library/postgres:16 >/dev/null

until [ "$(podman inspect -f '{{.State.Health.Status}}' pps-db)" = healthy ]; do sleep 2; done

# 법령 MCP 서버: 바깥(법제처)으로 나가야 하므로 pps-front 에 둔다. 호스트로는 열지 않는다. 인증값(OC)은 넣지 않는다(pps-web 이 요청마다 넘김).
# LAW_REFERER 는 법제처에 등록한 이 시스템의 주소. 개발 PC 는 등록돼 있지 않으므로 법제처가 거절하는 것이 정상이다.
PPS_PORT="${PPS_PORT:-7443}"   # 브라우저가 붙는 호스트 포트(평가공정성 점검과 함께 쓰는 통합 입구)
PPS_LAW_REFERER="${PPS_LAW_REFERER:-https://localhost:$PPS_PORT/}"
podman run -d --name pps-lawmcp --network pps-front --network-alias pps-lawmcp \
  --memory 512m --pids-limit 200 --read-only --tmpfs /tmp --security-opt no-new-privileges --cap-drop ALL \
  --secret pps_lawmcp_token,type=env,target=MCP_AUTH_TOKEN \
  -e LAW_REFERER="$PPS_LAW_REFERER" -e LAW_USER_AGENT="pps-industry-lawmcp/1.0" -e ALLOW_QUERY_API_KEY=0 -e FALLBACK_RATE_LIMIT_RPM=0 \
  localhost/pps-lawmcp:dev >/dev/null

# 사내 TLS 검사망(외부 HTTPS 가 사내 CA 로 재서명됨)이면 .dev-secrets/trust/cacerts.p12(기본 cacerts + 사내 CA)를 쓴다.
# 만드는 법: 사내 CA 를 trust/pps-ca.pem 으로 두고 keytool -importcert 로 cacerts 사본에 추가(개발 PC 전용, 폐쇄망 서버는 외부로 안 나감).
TRUST_OPTS=()
if [ -f "$SEC/trust/cacerts.p12" ]; then
  TRUST_OPTS=(-v "$SEC/trust:/etc/pps/trust:ro" \
    -e "JAVA_TOOL_OPTIONS=-Xmx512m -XX:+ExitOnOutOfMemoryError -Djavax.net.ssl.trustStore=/etc/pps/trust/cacerts.p12 -Djavax.net.ssl.trustStorePassword=changeit")
fi

podman run -d --name pps-web --network pps-back --network pps-front \
  "${TRUST_OPTS[@]}" \
  --memory 768m --pids-limit 300 --read-only --tmpfs /tmp --security-opt no-new-privileges --cap-drop ALL \
  -e PPS_DB_URL=jdbc:postgresql://pps-db:5432/pps -e PPS_DB_USER=pps_app \
  --secret pps_db_password,type=env,target=PPS_DB_PASSWORD \
  --secret pps_bootstrap_password,type=env,target=PPS_BOOTSTRAP_PASSWORD \
  --secret pps_secret_key,type=env,target=PPS_SECRET_KEY \
  --secret pps_agency_jwt,type=env,target=PPS_AGENCY_JWT_SECRET \
  --secret pps_lawmcp_token,type=env,target=PPS_LAWMCP_TOKEN \
  -e PPS_EMBED_BASE=${PPS_EMBED_BASE-http://host.containers.internal:11434/v1} -e PPS_EMBED_MODEL=${PPS_EMBED_MODEL-bge-m3} -e PPS_LAWMCP_BASE=${PPS_LAWMCP_BASE-http://pps-lawmcp:8000} -e PPS_LAW_REFERER="$PPS_LAW_REFERER" \
  -e PPS_AGENCY_ORG=${PPS_AGENCY_ORG:-1230000} \
  -e PPS_LAW_RELAY_BASE=${PPS_LAW_RELAY_BASE-http://company.i-bricks.co.kr:40404/pps-industry} \
  -e PPS_AGENCY_BASE=${PPS_AGENCY_BASE-$( [ -d "$ROOT/.dev-agency/venv" ] && { h="${AGENCY_HOST:-$(ipconfig 2>/dev/null | tr -d '\r' | grep -a 'IPv4' | grep -o '172\.[0-9.]*' | head -1)}"; echo "http://${h:-host.containers.internal}:8002"; } )} \
  -e PPS_LLM_BASE_URL=${PPS_LLM_BASE_URL:-http://host.containers.internal:11434/v1} -e PPS_LLM_MODEL=${PPS_LLM_MODEL:-qwen3:8b} -e PPS_OCR_MODEL=${PPS_OCR_MODEL-gemma4:12b} \
  -v "$ROOT/data:/srv/pps/import:ro" \
  localhost/pps-web:dev >/dev/null

podman run -d --name pps-proxy --network pps-front -p "$PPS_PORT:8443" \
  --memory 128m --read-only --tmpfs /tmp --security-opt no-new-privileges --cap-drop ALL \
  -v "$SEC/tls:/etc/pps/tls:ro" \
  localhost/pps-proxy:dev >/dev/null

# 평가공정성 점검(개발 PC 는 fair-portal, 망 별칭 fair)이 만들어져 있으면 같이 켠다. 없으면 그 메뉴만 "연결할 수 없습니다"로 나온다.
podman container exists fair-portal && podman start fair-portal >/dev/null || true

# 기관특화 검색 서비스(호스트에서 도는 search-agency·워커·Qdrant). 실행 환경(.dev-agency/venv)이 있을 때만, 꺼져 있으면 켠다.
# 켜져 있으면 건드리지 않는다. 같이 켜지 않으려면 PPS_SKIP_AGENCY=1.
if [ "${PPS_SKIP_AGENCY:-0}" != 1 ] && [ -d "$ROOT/.dev-agency/venv" ]; then
  AG="$ROOT/scripts/dev-agency.sh"
  if bash "$AG" status 2>/dev/null | grep -q '"status":"ok"'; then
    echo "기관특화 검색 서비스: 이미 켜져 있음"
  else
    bash "$AG" down >/dev/null 2>&1 || true          # 일부만 살아 있으면 겹쳐 뜨지 않게 내리고 다시 켠다
    bash "$AG" up </dev/null >/dev/null 2>&1 || true
    ok=0; for _ in $(seq 1 60); do bash "$AG" status 2>/dev/null | grep -q '"status":"ok"' && { ok=1; break; }; sleep 3; done
    [ "$ok" = 1 ] && echo "기관특화 검색 서비스: 켬" || echo "기관특화 검색 서비스: 응답 없음 — $ROOT/.dev-agency/uvicorn.log 확인"
  fi
fi

echo "기동 요청 완료. 상태 확인: podman ps --filter name=pps-   /  https://localhost:$PPS_PORT/pps-industry/"

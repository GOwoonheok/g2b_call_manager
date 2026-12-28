#!/usr/bin/env bash
# 개발 PC에서 기관특화 검색 서비스(99_PPS_AI: search-agency + 워커 + Qdrant)를 띄우고 내린다.
# 99_PPS_AI 폴더는 고치지 않는다. 실행 환경·데이터·로그는 03_개발/.dev-agency, 토큰 키는 .dev-secrets/agency_jwt_secret.
# 실제 모델(bge-m3·gte)이 기본. 모델 없이 가볍게 띄우려면 AGENCY_LITE=1 (단, 색인이 모델별로 달라 바꾸면 Qdrant 컬렉션을 지우고 재색인해야 한다).
#   bash scripts/dev-agency.sh setup   # 처음 한 번: uv 로 실행 환경 만들기(내려받기 있음)
#   bash scripts/dev-agency.sh up | down | status
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd -W 2>/dev/null || pwd)"
SRC="$ROOT/../99_PPS_AI"; D="$ROOT/.dev-agency"; PY="$D/venv/Scripts/python.exe"
HOST="${AGENCY_HOST:-$(ipconfig 2>/dev/null | tr -d '\r' | grep -a 'IPv4' | grep -o '172\.[0-9.]*' | head -1)}"
HOST="${HOST:-127.0.0.1}"
export PATH="$HOME/.local/bin:$PATH" UV_NATIVE_TLS=1
# 모델 폴더가 비어 있으면 가벼운 모드(AGENCY_LITE=1)가 기본 — 실제 모델(bge-m3·gte)을 받으면 자동으로 0
export AGENCY_DATA_DIR="$D/data" AGENCY_MODELS_DIR="$SRC/.local/models" QDRANT_URL=http://127.0.0.1:6333 APP_ENV=dev
export AGENCY_LITE="${AGENCY_LITE:-$([ -n "$(ls -A "$SRC/.local/models" 2>/dev/null)" ] && echo 0 || echo 1)}"
export JWT_SECRET_FILE="$ROOT/.dev-secrets/agency_jwt_secret" PYTHONUTF8=1 PYTHONDONTWRITEBYTECODE=1
# SSL_CERT_FILE 이 없는 파일을 가리키면(폴더 이름 변경 등) httpx 가 기동에 실패한다 → 저장소의 사내 CA 번들로 보정
if [ ! -f "${SSL_CERT_FILE:-}" ] && [ -f "$SRC/.local/corp-ca-bundle.pem" ]; then export SSL_CERT_FILE="$SRC/.local/corp-ca-bundle.pem"; fi
mkdir -p "$D/data"
case "${1:-status}" in
  setup)
    [ -f "$JWT_SECRET_FILE" ] || openssl rand -hex 32 | tr -d '\r\n' > "$JWT_SECRET_FILE"
    (cd "$SRC" && uv python install 3.13.16 && UV_PROJECT_ENVIRONMENT="$D/venv" uv sync --frozen --no-dev) ;;
  up)
    [ -x "$PY" ] || { echo "먼저: bash scripts/dev-agency.sh setup"; exit 1; }
    curl -s -m 2 -o /dev/null http://127.0.0.1:6333/readyz || (cd "$SRC/.local/qdrant" && QDRANT__STORAGE__STORAGE_PATH="$D/qdrant-storage" QDRANT__STORAGE__SNAPSHOTS_PATH="$D/qdrant-snapshots" \
      QDRANT__SERVICE__HOST=127.0.0.1 QDRANT__SERVICE__HTTP_PORT=6333 QDRANT__SERVICE__GRPC_PORT=6334 QDRANT__SERVICE__ENABLE_STATIC_CONTENT=false QDRANT__TELEMETRY_DISABLED=true \
      nohup ./qdrant.exe > "$D/qdrant.log" 2>&1 & echo $! > "$D/qdrant.pid")
    sleep 5
    (cd "$SRC" && nohup "$PY" -m uvicorn search_agency.main:app --host "$HOST" --port 8002 --no-access-log > "$D/uvicorn.log" 2>&1 & echo $! > "$D/uvicorn.pid")
    (cd "$SRC" && nohup "$PY" -m search_agency.ingest.worker > "$D/worker.log" 2>&1 & echo $! > "$D/worker.pid")
    echo "기동 요청 완료: http://$HOST:8002/health  (컨테이너에서는 http://host.containers.internal:8002)" ;;
  down)
    for n in worker uvicorn qdrant; do [ -f "$D/$n.pid" ] && kill "$(cat "$D/$n.pid")" 2>/dev/null || true; rm -f "$D/$n.pid"; done; echo "내림" ;;
  status)
    curl -s -m 3 "http://$HOST:8002/health" || echo "search-agency 응답 없음 ($HOST:8002)"; echo ;;
esac

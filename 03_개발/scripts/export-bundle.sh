#!/usr/bin/env bash
# 인터넷이 되는 PC 에서 폐쇄망 반입용 묶음을 만든다: 이미지 4개(tar) + 설치 파일 + 해시 목록.
# 사용: bash scripts/export-bundle.sh [버전]   → dist/pps-bundle-<버전>/
set -euo pipefail
export MSYS_NO_PATHCONV=1
ROOT="$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))"
VER="${1:-0.1.0}"
OUT="$ROOT/dist/pps-bundle-$VER"
mkdir -p "$OUT/images" "$OUT/quadlet" "$OUT/systemd" "$OUT/scripts" "$OUT/conf"

podman tag localhost/pps-web:dev   localhost/pps-web:$VER
podman tag localhost/pps-proxy:dev localhost/pps-proxy:$VER
podman tag localhost/pps-lawmcp:dev localhost/pps-lawmcp:$VER
podman image exists docker.io/library/postgres:16 || podman pull -q docker.io/library/postgres:16 >/dev/null

podman save -o "$OUT/images/pps-web-$VER.tar"   localhost/pps-web:$VER
podman save -o "$OUT/images/pps-proxy-$VER.tar" localhost/pps-proxy:$VER
podman save -o "$OUT/images/pps-lawmcp-$VER.tar" localhost/pps-lawmcp:$VER
podman save -o "$OUT/images/postgres-16.tar"    docker.io/library/postgres:16

cp "$ROOT"/deploy/quadlet/* "$OUT/quadlet/"
cp "$ROOT/deploy/pps.env.example" "$OUT/conf/"
cp "$ROOT/deploy/INSTALL.md" "$ROOT/deploy/INSTALL-통합7443.md" "$OUT/"
cp "$ROOT"/deploy/설치가이드_*.txt "$OUT/" 2>/dev/null || true   # 단계별 설치 가이드(기대 결과 포함)
# 통합 입구(7443, 평가공정성 점검과 함께): root 의 systemd 유닛과 전환·되돌리기 스크립트
cp "$ROOT"/deploy/systemd/*.service "$OUT/systemd/"
cp "$ROOT"/deploy/scripts/*.sh "$OUT/scripts/"
sed -i "s/@VERSION@/$VER/g" "$OUT/conf/pps.env.example"
sed -i "s/\r$//" "$OUT"/systemd/*.service "$OUT"/scripts/*.sh "$OUT"/conf/pps.env.example "$OUT"/quadlet/*   # 서버는 줄 끝이 LF 여야 한다
sed -i "s/@VERSION@/$VER/g" "$OUT"/quadlet/*.container
# 초기 적재 데이터(원본에서 변환한 TSV 3개)는 별도 반입 대상이다. 같은 묶음에 넣되 재배포 금지.
for f in industries history relation; do
  [ -f "$ROOT/data/$f.tsv" ] || { echo "FATAL: data/$f.tsv 가 없다 — 초기 데이터 TSV 3개를 03_개발/data/ 에 넣고 다시 실행한다(없이 만들려면 PPS_ALLOW_EMPTY_IMPORT=1)" >&2; [ "${PPS_ALLOW_EMPTY_IMPORT:-0}" = "1" ] || exit 1; }
done
mkdir -p "$OUT/import" && cp "$ROOT"/data/*.tsv "$OUT/import/" 2>/dev/null || true

( cd "$OUT" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS )
echo "완료: $OUT"; du -sh "$OUT" | cut -f1; wc -l < "$OUT/SHA256SUMS" | xargs echo "파일 수:"

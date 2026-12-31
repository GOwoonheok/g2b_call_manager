# 폐쇄망 설치 안내 — 통합 화면(7443): G2B 업무지원 플랫폼 + 평가공정성 점검

> **아직 서버에서 실행해 보지 않았다.** 개발 PC(Podman 6.2)에서 같은 구성(입구 7443 → 플랫폼 / 평가공정성)을 띄워 확인했고, 유닛·스크립트는 문법만 확인했다. 서버에서 다르게 동작하면 그 단계에서 멈추고 9절로 되돌린다.

## 한눈에

| | 지금 | 전환 뒤 |
|---|---|---|
| 7443 을 여는 것 | `fair` 컨테이너 | 통합 입구 `pps-proxy` |
| `https://<서버>:7443/` | 평가공정성 화면 | 플랫폼 메인 화면 |
| 평가공정성 | 7443 직접 | 메뉴 "평가공정성 점검" (`/app.html` 주소도 그대로 열림) |
| `fair` 컨테이너 | 호스트 포트 7443 | 호스트 포트 없음, 내부 망 `pps-front` 에서만 받음. 자료·계정·이미지는 그대로 |

- 주소로 나눈다: `/pps-industry/…` → 플랫폼(`pps-web`), 그 밖의 주소 → 평가공정성(`fair`, 내부 7443).
- 실행 방식은 평가공정성과 같다: **root 의 systemd + `podman run`**. su/sudo 를 쓰지 않고 root 로 직접 로그인해 실행한다.
- 순서: **1~6절은 평가공정성에 영향이 없다**(플랫폼을 서버 안 6443 으로만 띄워 확인). **7절(전환)에서만 몇 분 멈춘다.**
- 방화벽은 바꾸지 않는다(7443 은 이미 열려 있다. 6443 은 서버 안에서만 쓴다).

## 0. 묶음 만들기 (인터넷이 되는 개발 PC)
```
cd 03_개발
bash scripts/dev-up.sh                 # 이미지 3개를 최신 소스로 빌드(개발 PC 에서 띄워 확인까지)
bash scripts/export-bundle.sh <버전>   # → dist/pps-bundle-<버전>/   예: 0.2.0
```
묶음 안: `images/`(tar 4개) · `systemd/`(유닛 4개) · `scripts/`(전환·되돌리기) · `conf/pps.env.example` · `import/`(기준 데이터 TSV 3개) · `SHA256SUMS` · 이 문서.
평가공정성 이미지는 이 묶음에 없다(서버의 것을 그대로 쓴다).

## 1. 서버 사전 점검 (읽기만)
```
podman --version ; cat /etc/os-release | head -2
podman info | grep -i networkBackend        # netavark 여야 한다(컨테이너 이름으로 서로 찾는다). cni 면 멈추고 알린다
systemctl is-active fair ; podman ps        # fair 가 7443 으로 떠 있는지
ss -ltnp | grep -E ':(6443|7443)\b'         # 7443 = fair, 6443 은 비어 있어야 한다(쓰는 중이면 3절의 PPS_PUBLISH 를 다른 번호로)
getenforce ; df -h /var/lib/containers /srv 2>/dev/null
```

## 2. 묶음 확인 · 이미지 적재
```
cd pps-bundle-<버전>
sha256sum -c SHA256SUMS
podman load -i images/postgres-16.tar
podman load -i images/pps-web-<버전>.tar
podman load -i images/pps-proxy-<버전>.tar
podman load -i images/pps-lawmcp-<버전>.tar
podman images | grep -E 'pps-|postgres'
```

## 3. 폴더 · 설정 · 인증서
```
mkdir -p /srv/pps/conf /srv/pps/import /srv/pps/tls
cp conf/pps.env.example /srv/pps/conf/pps.env
cp import/*.tsv /srv/pps/import/
vi /srv/pps/conf/pps.env
```
`pps.env` 에서 채울 것(비밀값은 쓰지 않는다):
- `PPS_VERSION` — 묶음 버전(이미 채워져 있다). `PPS_PUBLISH=127.0.0.1:6443` 은 그대로 둔다(전환 때 스크립트가 7443 으로 바꾼다).
- `PPS_LLM_BASE_URL`, `PPS_LLM_MODEL` — 내부 AI 서버. 없으면 `PPS_LLM_ENABLED=false`.
- `PPS_EMBED_BASE` — 내부 임베딩 서버(없으면 비워 둔다).
- `PPS_LAW_REFERER`, `LAW_REFERER` — 법제처에 등록한 이 서버 주소.
- `PPS_AGENCY_BASE` — 검색 서비스 주소(없으면 비워 둔다. 상담·지식 메뉴가 "연결되지 않음"으로 나온다).

인증서: 사용자 브라우저가 만나는 것이 통합 입구로 바뀌므로 **지금 평가공정성이 쓰는 서버 인증서를 입구에도 둔다.**
```
grep FAIR_CERT_DIR /opt/fair/.env                      # 평가공정성 인증서 폴더
cp <그 폴더>/server.crt /srv/pps/tls/server.crt        # 파일 이름이 다르면 server.crt / server.key 로 맞춘다
cp <그 폴더>/server.key /srv/pps/tls/server.key
chown 101:101 /srv/pps/tls/server.crt /srv/pps/tls/server.key ; chmod 600 /srv/pps/tls/server.key   # 입구 컨테이너의 사용자(101)가 읽는다
```

## 4. 비밀 등록 (값을 파일·문서·셸 기록에 남기지 않는다)
```
openssl rand -hex 24 | tr -d '\r\n' | podman secret create pps_db_password -
read -rs PW ; printf %s "$PW" | podman secret create pps_bootstrap_password - ; unset PW   # 초기 관리자 비밀번호 12자 이상. read 를 치면 커서만 깜박인다 — 비밀번호 입력 후 Enter(셸 기록에 안 남음)
openssl rand -hex 32 | tr -d '\r\n' | podman secret create pps_secret_key -
openssl rand -hex 32 | tr -d '\r\n' | podman secret create pps_lawmcp_token -
openssl rand -hex 32 | tr -d '\r\n' | podman secret create pps_agency_jwt -     # 검색 서비스를 쓰면 그쪽 JWT 비밀과 같은 값으로
podman secret ls
```

## 5. 유닛 설치 · 기동 (아직 7443 은 건드리지 않는다)
```
cp systemd/pps-*.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable pps-db pps-web pps-lawmcp pps-proxy
systemctl start pps-db pps-web pps-lawmcp pps-proxy       # 순서: db → web → proxy
podman ps                                                 # pps-db, pps-web, pps-lawmcp, pps-proxy + fair
```

## 6. 플랫폼만 확인 (서버 안 6443)
```
curl -k -o /dev/null -w '%{http_code}\n' https://localhost:6443/pps-industry/login    # 200 (처음 기동은 1~2분 걸린다)
podman logs pps-web 2>&1 | grep '적재 대사'                                            # 활성 2922 · 이력 2297 · 관계 740
curl -k https://localhost:6443/app.html | head -3                                      # 아직은 "연결할 수 없습니다" 안내가 정상(fair 가 망에 없다)
```
여기까지 이상이 있으면 전환하지 않는다. 평가공정성은 그대로 7443 에서 돌고 있다.

## 7. 전환 (★여기서만 몇 분 멈춘다 — 사용자에게 미리 알린다)
```
bash /opt/fair/scripts/snapshot.sh         # 평가공정성 자료 백업(그쪽 절차대로)
bash scripts/cutover-7443.sh
```
스크립트가 하는 일: ① `/etc/systemd/system/fair.service` 사본을 남기고 `-p ${FAIR_PORT}:7443` 줄을 `--network pps-front` 로 바꿈 ② `fair` 다시 띄움 ③ `pps.env` 의 `PPS_PUBLISH` 를 `7443` 으로 바꾸고 입구 다시 띄움 ④ 플랫폼 로그인 화면·평가공정성 `healthz`·`readyz` 확인.

## 8. 눈으로 확인 (업무 PC 브라우저)
1. `https://<서버>:7443/` → 플랫폼 메인 화면
2. 왼쪽 메뉴 "평가공정성 점검" → 평가공정성 화면 → 쓰던 계정으로 로그인 → 기존 자료가 보이는지
3. 예전 주소 `https://<서버>:7443/app.html` 도 그대로 열리는지
4. 플랫폼 관리자 로그인(`admin` + 4절의 초기 비밀번호) → 비밀번호 변경 → 법제처 연계 설정·LLM 설정 입력

## 9. 되돌리기
```
bash scripts/rollback-7443.sh
```
평가공정성이 다시 7443 을 직접 열고(사본 `fair.service.bak-portal-*` 복원), 플랫폼 입구는 서버 안 6443 으로 물러난다. 플랫폼 자료는 지워지지 않는다.

## 알아 둘 것
- **평가공정성을 새 판으로 교체할 때**: 그쪽 `install.sh` 가 `fair.service` 를 덮어쓰면 `fair` 가 다시 7443 을 직접 열려고 해서 입구와 부딪힌다. 교체 뒤 `bash scripts/cutover-7443.sh` 를 한 번 더 돌린다(유닛을 다시 고치고 두 서비스를 다시 띄운다). 평가공정성 쪽 유닛에 이 변경을 정식으로 넣기 전까지의 절차다.
- **평가공정성의 점검 스크립트**(`start.sh`, `gates.sh`)는 `https://localhost:7443/…` 을 부른다. 전환 뒤에는 입구를 거쳐 응답하므로 그대로 동작하지만, "7443 에서 TLS 를 끝내는 것이 fair 다"라는 게이트 설명은 맞지 않게 된다.
- **접속자 IP**: 전환 뒤 평가공정성의 감사 기록에는 접속자 대신 입구(프록시) 주소가 남는다. 평가공정성 내장 nginx 에 "입구가 넘긴 IP 를 쓴다"는 설정을 넣은 새 판이 필요하다(미반영).
- **HSTS**: 입구는 HSTS 머리말을 보내지 않는다(평가공정성 쪽 규칙과 같음).
- **재부팅**: 유닛 4개와 `fair` 가 다시 뜬다. `fair` 가 `pps-front` 망을 쓰므로 망이 먼저 있어야 한다(망은 한 번 만들면 남는다).
- **첫 화면**: `https://<서버>:7443/` 는 이제 플랫폼 메인이다. 평가공정성 사용자에게 알린다.
- **로그인**: 두 서비스의 계정은 따로다.
- **확인 필요(서버)**: Podman 4.9 에서 `--secret …,type=env`, 망 이름 찾기(netavark), SELinux `:Z`, 재부팅 뒤 기동 순서.

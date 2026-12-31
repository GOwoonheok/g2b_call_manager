# 폐쇄망 설치 안내 (프로파일 Q: rootless Podman + Quadlet)

> **평가공정성 점검과 합쳐 7443 으로 여는 설치는 `INSTALL-통합7443.md` 를 따른다**(root 의 systemd 방식, `systemd/`·`scripts/`). 이 문서는 플랫폼만 따로 설치하는 예전 방식이며, 아래 본문의 6443 은 그때의 포트다(Quadlet 유닛은 7443 으로 바뀌었다).

> 이 묶음은 **개발 PC 에서만 시험**했다(Podman 6.2). 대상 서버(Rocky 8 + Podman 4.9 등)에서는 아직 실행해 보지 않았다. 아래 "서버 사전 점검"을 먼저 하고, 결과가 다르면 rootful 방식(`INSTALL-통합7443.md`)을 쓴다.

## 묶음 만들기 (인터넷이 되는 PC 에서, 폐쇄망에 가져가기 전)
```
git clone <저장소 주소> && cd <폴더>/03_개발
# 기준 데이터 TSV 3개(industries·history·relation)는 저장소에 없다. data/ 에 따로 넣는다.
podman build -t localhost/pps-web:dev    pps-web      # 처음에는 Maven·기반 이미지를 내려받는다
podman build -t localhost/pps-proxy:dev  pps-proxy
podman build -t localhost/pps-lawmcp:dev pps-lawmcp   # npm 에서 korean-law-mcp 를 내려받는다
bash scripts/export-bundle.sh 0.1.0                   # → dist/pps-bundle-0.1.0/ (이미지 4개 tar + 설치 파일 + 해시)
```
- 묶음 폴더를 통째로 폐쇄망 서버로 옮긴 뒤 아래 순서로 설치한다. `scripts/dev-up.sh` 는 개발 PC 용이라 운영 서버에서 쓰지 않는다.
- 기관특화 검색 서비스(99_PPS_AI)와 벡터 DB 는 이 묶음에 없다. 그쪽 저장소의 배포 절차로 따로 설치하고, 주소를 `pps.env` 의 `PPS_AGENCY_BASE` 에 적는다.
- AI 모델(답변·글자 인식·임베딩)은 내부 vLLM 등에 따로 올린다. 설치 뒤 관리자 화면의 LLM 설정에서 프로필을 등록한다.

## 0. 서버 사전 점검 (읽기만)
```
podman --version ; cat /etc/os-release | head -2 ; stat -fc %T /sys/fs/cgroup   # cgroup2fs 이면 v2
ss -ltnp | grep -E ':6443\b' || echo "6443 비어 있음"   # 6443 은 Kubernetes API 기본 포트와 같다
getenforce ; loginctl show-user $(id -un) -p Linger
```

## 1. 묶음 확인·이미지 적재
```
sha256sum -c SHA256SUMS
podman load -i images/postgres-16.tar ; podman load -i images/pps-web-<버전>.tar ; podman load -i images/pps-proxy-<버전>.tar ; podman load -i images/pps-lawmcp-<버전>.tar
```

## 2. 디렉터리·설정 (서비스 계정 `ppsrun` 로)
```
sudo mkdir -p /srv/pps/{conf,import,tls}   # 소유자는 ppsrun
cp conf/pps.env.example /srv/pps/conf/pps.env     # 주소·모델 이름을 채운다(비밀은 쓰지 않는다)
cp import/*.tsv /srv/pps/import/                  # 초기 적재 데이터(비어 있는 DB 에서 첫 기동 때 한 번 적재·대사)
# TLS: 내부 CA 가 발급한 server.crt / server.key 를 /srv/pps/tls 에 둔다(개발용 자체 서명은 운영에 쓰지 않는다)
```

## 3. 비밀 등록 (값은 파일·문서·셸 기록에 남기지 않는다)
```
openssl rand -hex 24 | tr -d '\r\n' | podman secret create pps_db_password -
# 최초 관리자 계정 비밀번호(12자 이상). 첫 로그인 뒤 교체하고, 이 비밀은 지운다.
printf %s '<초기-비밀번호>' | podman secret create pps_bootstrap_password -
# LLM API 키 암호화용 비밀(16자 이상, 바꾸면 저장된 키를 다시 입력해야 한다)
openssl rand -hex 32 | tr -d '\r\n' | podman secret create pps_secret_key -
# 법령 MCP 서버(pps-lawmcp)를 pps-web 만 부를 수 있게 하는 사내 토큰
openssl rand -hex 32 | tr -d '\r\n' | podman secret create pps_lawmcp_token -
# 기관특화 검색 서비스와 주고받는 서명 비밀(32자 이상). 검색 서비스 쪽 JWT 비밀과 같은 값이어야 한다.
# 검색 서비스를 쓰지 않아도 등록은 해 둔다(없으면 pps-web 이 뜨지 않는다).
openssl rand -hex 32 | tr -d '\r\n' | podman secret create pps_agency_jwt -
# 법제처 인증값(OC)은 비밀로 넣지 않고, 설치 후 관리자 화면(법제처 연계 설정)에서 입력한다(암호화 저장).
```

## 4. 유닛 설치·기동
```
mkdir -p ~/.config/containers/systemd && cp quadlet/* ~/.config/containers/systemd/
systemctl --user daemon-reload
systemctl --user start pps-lawmcp.service     # 법령 MCP 서버(없어도 나머지는 동작한다)
systemctl --user start pps-proxy.service      # 의존 순서: db → web → proxy
loginctl enable-linger $(id -un)              # 로그아웃해도 유지
sudo firewall-cmd --add-port=6443/tcp --permanent && sudo firewall-cmd --reload   # 필요할 때만
```

## 5. 확인
```
systemctl --user status pps-db pps-web pps-proxy pps-lawmcp
podman exec pps-lawmcp wget -q -O - http://127.0.0.1:8000/health          # {"status":"ok",...}
curl -k -o /dev/null -w '%{http_code}\n' https://localhost:6443/pps-industry/login     # 200
journalctl --user -u pps-web | grep '적재 대사'    # 활성 2922 · 이력 2297 · 관계 740 일치
```
- 초기 계정은 **admin 1개만** 만들어진다(같은 비밀번호의 기본 계정을 여럿 만들지 않음, CWE-1392). 나머지 계정은 admin 으로 로그인해 **관리자 > 사용자 관리(/admin/users)** 에서 만든다.
- `/pps-industry/actuator/` 는 프록시에서 404 로 막혀 있다.

## 법령 MCP 서버(pps-lawmcp) 메모
- 내용물: korean-law-mcp 4.15.75 (광진구청 AI동호회 제작, MIT). 이미지 안에 모두 들어 있어 폐쇄망에서 npm 을 쓰지 않는다. 판을 올리려면 인터넷 PC 에서 `pps-lawmcp/Containerfile` 의 `MCP_VERSION` 을 바꿔 다시 만들어 반입한다.
- 나가는 곳: `www.law.go.kr`(법제처 OPEN API) 443. 방화벽에서 이 서버 → 법제처가 열려 있어야 한다. 일부 도구는 다른 기관 주소(국세청 `taxlaw.nts.go.kr`, 생활법령 `open.easylaw.go.kr` 등)를 부르는데, 막혀 있으면 그 도구만 실패한다.
- 법제처 등록: 인증값(OC)에 **이 서버의 IP 와 도메인**이 등록돼 있어야 한다. `pps.env` 의 `PPS_LAW_REFERER` / `LAW_REFERER` 에 등록한 주소를 넣는다(두 값은 같게).
- 인증값(OC): MCP 서버에는 넣지 않는다. 관리자 화면(법제처 연계 설정)에 저장된 값을 pps-web 이 요청마다 넘긴다.
- 호스트 포트를 열지 않는다. 다른 시스템(내부 LLM 에이전트 등)이 직접 붙어야 하면 따로 검토한다(토큰·접근 통제 필요).
- 확인: 로그인 → 법령조회 > 법령 도구 → "법령 찾기" 실행.

## 뜻 기준 유사 탐색(선택)

법령 업무함에서 표현이 달라도 뜻이 가까운 업종을 찾으려면 내부망에 임베딩 서버가 있어야 한다(OpenAI 호환 `/v1/embeddings`, 모델 bge-m3 권장 — vLLM·TEI·Ollama 모두 가능).

- `pps.env` 에 `PPS_EMBED_BASE=http://<내부 임베딩 서버>:<포트>/v1`, `PPS_EMBED_MODEL=<모델 이름>` 을 적는다. 인증키가 필요하면 `PPS_EMBED_KEY` 를 시크릿으로 준다.
- 비워 두면 꺼지고 글자 기준(이름 일치)으로만 찾는다. 외부 주소는 넣지 않는다.
- 처음 기동할 때 업종 이름 2,900여 건의 벡터를 만든다(1분 안팎). 모델을 바꾸면 다시 만든다.
- 기준 점수 `PPS_EMBED_MIN`(기본 0.62)은 bge-m3 기준이다. 다른 모델이면 실제 법령으로 다시 맞춘다.
- 확인: *법령 업무함 > 1단계* 화면 아래 "뜻 기준 유사 탐색: 켜짐 … 업종 이름 벡터 N건".

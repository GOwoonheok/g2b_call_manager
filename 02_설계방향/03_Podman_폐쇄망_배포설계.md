# 03. Podman 폐쇄망 배포 설계 (6443)

> 작성: 2026-12-16 · 상태: 초안 2판(2차 개정) · 대상 독자: 서버 담당자(구축·운영)
> **개정 2026-12-16(2차)**: 사용자 답변 5건(Q-01·03·04·05·09·16) 반영 — 변경 요약은 [00 §1.1](00_설계_전제_결정사항.md). 이 문서의 변경 절: 0, 0.1(P-01·03·06·07 개정, P-08~P-16 신설), 1, 2(2.1~2.3·2.6·2.8·2.9 보강, 2.10~2.12 신설), 3(프로파일 안내), 4(`pps-egress` 기본 세트), 5(5.1~5.6 보강, **5.7 신설: 게시 포트 변경 절차**), 6(6.5 HSTS·6.8 신뢰 번들), 7(7.1·7.3·7.4·7.5), 8(유닛 개정, 8.10 신설), 9~12, 13, 14(4.9 열 채움, 14.1·14.2 개정), 15(AT-42~AT-57 신설: 15.6, 총 57개), 16(NFR-S-09·NFR-O-07·CON-07·FR-J-02·FR-A-05 행, 16.1 ADR 표), **17 신설(부록: 배포 프로파일 R, 17.1~17.11)**. 8.10(Podman 4.9.4 대체 표기)·10.8(모델 가중치 반입)도 신설.
> 이 문서는 [00 설계 전제·결정 사항](00_설계_전제_결정사항.md)의 공통 규약(컨테이너·네트워크 이름, 경로, 계정, 게시 포트 기본값 6443, ADR, Q-xx, D-xx)을 따른다. 값을 바꿔야 할 사유는 이 문서가 아니라 00 문서에서 먼저 정한다.
> Podman 기능·버전의 근거는 [참고자료/podman_공식문서_확인.md](참고자료/podman_공식문서_확인.md)(이하 "참고자료")다. 참고자료에서 확인되지 않은 키·옵션·명령은 **[확인 필요]**로 표시했고, 단정하지 않는다. 운영 호스트에서 `podman-system-generator --dryrun`(8.9절)과 각 절의 검증 절차로 확정한다. 2차 개정에서 추가로 읽은 조사 결과: Podman 4.9·RHEL 8·GPU(CDI)·프로파일 R 은 [R-1](참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md), vLLM·법제처 API 공개 문서는 [R-2](참고자료/vLLM_법제처API_공개문서_확인.md), 인접 폐쇄망 운영 교훈은 [R-3](참고자료/인접_폐쇄망_운영_교훈.md)이다. 셋 다 **서버 실측이 아닌 문서·소스 근거**이며 이 문서는 그 [확인 필요]를 그대로 이어받는다.
> 원본 분석 근거는 [01_소스분석](../01_소스분석/07_아키텍처_기술스택_보안점검.md)의 절 번호로 표시한다.
> 표기: **[확정]** 사용자 요청·확인 · **[가정]** 확인이 필요한 전제(Q-xx) · **[권고]** 제안 · **[관찰]** 원본에서 확인한 사실 · **[추정]** · **[확인 필요]** 확인하지 못한 것 · **[인접 기록]** 사용자의 다른 프로젝트 서버 기록에서 온 사실(**이 프로젝트 서버와 같은지 미확인**, Q-28) · **[제안]** 근거가 없는 숫자·이름

---

## 0. 이 문서의 사용법

1. 처음 구축하는 담당자는 **1절 → 2절 → 3절 → 4절 …** 순서로 따라 한다. 각 절 끝의 "합격 기준"을 만족하면 다음 절로 간다.
2. 명령 블록의 첫 줄 주석에 **실행 계정**을 적었다. `root(sudo)` 는 관리자, `ppsrun` 은 서비스 계정이다. 관리자 계정에서 `ppsrun` 으로 명령을 실행하는 방법은 3.4절의 `pps-as` 래퍼를 쓴다. 프로파일 R(rootful, 17절)에서는 `ppsrun` 이 없고 root 가 직접 실행한다. `sudo` 가 금지된 호스트(Q-28 [인접 기록])에서는 `root(sudo)` 를 "root 로 직접 로그인해 실행"으로 읽는다.
3. `<꺾쇠>` 로 표시한 것은 현장 값으로 바꾼다. 비밀번호·키는 문서에 쓰지 않는다(`<비밀번호>`). 내부 IP·실제 호스트명·인증값(OC)도 쓰지 않고 `<내부-IP>`, `<호스트 FQDN>`, `<OC 인증값>` 같은 자리표시자로 둔다.
4. 폐쇄망 원칙(개정 CON-01, NFR-O-05, NFR-S-09): **설치·업그레이드는 인터넷 의존 0**이고, **런타임 외부 호출은 승인된 허용 목록(법제처 API 경로, LLM 호스트)만** 하며 그 밖은 0 이다. 외부 의존이 생기는 지점은 해당 절에 **반입 방법 또는 제거 방법**을 함께 적었고, 7.3절에 한 표로 모았다. 허용 목록으로 나가는 길은 `pps-worker` 한 곳(ADR-16)이며 `pps-egress`(4절)와 호스트 방화벽이 지킨다.
5. 이 문서가 다루지 않는 것: 앱 내부 설계(02), 법령 직접 조회(`LawGateway`)·반입 폴백 파이프라인과 LLM 모델 선정(04), 인증·하드닝·외부 호출 통제 정책·모니터링의 세부 정책(05), 개발 계획(06), 외부 연계 점검(09), 소스 인수·이식(10). 필요한 연결점만 적었다.
6. **배포 프로파일 두 가지**(ADR-15): **Q** = rootless Quadlet(서비스 계정 `ppsrun`, 이 문서 3~11절의 기본 서술), **R** = rootful systemd 서비스 + `podman run`(인접 폐쇄망 운영 관행, 17절). 컨테이너·네트워크·이미지·데이터 경로·6443 은 같고 유닛 형태와 권한 모델만 다르다. 어느 쪽을 쓸지는 2절 점검(cgroup 버전·권한 모델·sudo 정책)으로 정한다. 특히 호스트가 RHEL 8 계열 기본(cgroup v1)이면 프로파일 Q 는 자원 제한이 적용되지 않고 Quadlet 기동이 막힐 수 있어 **R 이 기본이 된다**(2.1절, R-1 §4.2).
7. **접근제어(PAM) 환경 주의**(Q-28 [인접 기록]): 인접 서버에서는 스크립트 실행·권한 상승·일부 명령 문형(예: 출력 모양 지정 `--format '{{…}}'`)이 차단되고 **차단 명령을 반복하면 계정이 잠긴다**고 기록돼 있다(R-3 L-01~L-03). 이 서버가 같은지는 모르므로 ① 서버에서 사람이 치는 확인 명령은 2.12절의 **한 줄씩 손으로 치는 목록**을 기본으로 하고 ② 이 문서의 스크립트·`{{ }}` 명령은 **실행 허용을 항목별로 서면 확인한 뒤**에만 쓰며 ③ **명령이 차단·세션이 끊기면 같은 명령을 다시 치지 않고** 치던 명령과 시각을 적어 담당자에게 알린다.

### 0.1 이 문서에서 정한 결정 (요약)

| ID | 결정 | 이유 | 대안 |
|---|---|---|---|
| P-01 | **프로파일 Q**: 5개 컨테이너 모두 **rootless Quadlet 유닛**으로 관리한다(ADR-01, ADR-15). 호스트 정책(cgroup v1, sudo 금지 등)상 어렵거나 인접 서버 기록과 같은 환경이면 **프로파일 R**(rootful systemd 서비스 + `podman run`, 17절)로 같은 컨테이너·네트워크·이미지·경로·6443 을 띄운다. `podman compose`·`kube play` 는 운영에 쓰지 않는다 | 참고자료 2-11: 공식 권고가 systemd 실행 시 Quadlet. compose 는 외부 provider 를 폐쇄망에 따로 반입·관리해야 한다. Rocky 8 기본(cgroup v1)에서는 rootless 자원 제한이 버려지고 일반 사용자 Quadlet 이 실패할 수 있다(R-1 §4.2). 인접 서버 기록(Rocky 8.10·Podman 4.9.4·rootful·sudo 금지)은 R 에 가깝다 [인접 기록, Q-28] | 운영 Podman 이 Quadlet 미지원이면 프로파일 R 의 `podman run` 서비스. `podman generate systemd` 는 4.7.0 부터 deprecated(R-1 §6.1) |
| P-02 | 이미지 갱신은 `podman auto-update` 가 아니라 **반입 → 검증 → 명시적 재시작** | 참고자료 2-4: 다이제스트 고정과 자동 갱신은 양립하기 어렵고, 서명·검사 후 반입 통제가 목적이다 | 내부 레지스트리가 있으면 `AutoUpdate=registry`(검토 후) |
| P-03 | (프로파일 Q) 앱 컨테이너(`pps-web`, `pps-worker`, `pps-proxy`)는 `UserNS=keep-id` 로 **호스트 `ppsrun` = 컨테이너 UID 10001** 로 맞춘다. DB 는 UID 999. (프로파일 R) rootful 에서는 `keep-id` 를 쓰지 않고 `--user 10001:10001`(DB 999) + **우리가 만든 전용 경로에만** `:Z,U`, 인증서 같은 **공유 경로에는 `:U` 금지**(R-3 L-10) | 바인드 마운트한 `/srv/pps/*` 의 소유자가 `ppsrun` 이라 `:U` 재귀 chown 없이 읽고 쓴다. `keep-id:uid=,gid=` 옵션은 4.5.0 부터 지원(R-1 §2.1, 4.9.4 소스·릴리스 노트 근거, 실제 소유자 대응은 [확인 필요]). rootful 의 `keep-id` 는 의미가 달라 권하지 않는다(R-1 §6.2) | 기본 userns + `:Z,U`(8.4절 대안), `auto` 는 `keep-id` 와 섞어 쓰면 실패(참고자료 2-9) |
| P-04 | 정적 파일(CSS·JS·글꼴·pdf.js)은 **`pps-proxy` 이미지에 포함**한다 | 릴리스 한 세트로 함께 롤백된다. 글꼴·pdf.js 반입 누락이 없다([관찰] 폐쇄망 이전 시 woff2 372개 반입 필요: [07 §8.3](../01_소스분석/07_아키텍처_기술스택_보안점검.md)) | `pps-web` 이 정적 파일을 서비스하고 프록시는 캐시만 |
| P-05 | TLS 개인키·인증서는 podman secret 이 아니라 **디렉터리 마운트(`/srv/pps/certs`)** | 인증서 교체를 컨테이너 재시작 없이 `nginx -s reload` 로 끝낸다(참고자료 2-6: secret `--replace` 는 새 컨테이너부터 적용) | 시크릿 mount + 프록시 재시작 |
| P-06 | **HSTS 는 기본 끔**(`headers-*.conf` 에서 주석 처리). 같은 호스트 이름의 다른 포트에 평문 서비스가 있거나 있는지 모르면 켜지 않는다. 확인 뒤 켜기로 하면 시범 2주 `max-age=300` → 확인 후 `31536000`(05 §4.1·§4.2, 6.5절) | HSTS 는 포트가 아니라 **호스트 이름 단위**라 같은 이름의 평문 포트(CON-04 추가 서비스)를 되돌릴 수 없게 깬다. 인접 서버 기록: 평문 포트 8080·7110 이 있어 "켜지 않는다"로 결정됨 [인접 기록, R-3 L-07] | 전용 FQDN 이 확정되고 같은 이름의 평문 포트가 없음을 확인하면 시범 → 본 적용 |
| P-07 | `pps-front` 의 아웃바운드 기본 거부는 **호스트(또는 앞단) 방화벽**으로 구현하되 방식은 [확인 필요], 검증 절차를 합격 조건으로 한다. `pps-egress` 로 나가는 길은 법제처 경로·LLM 호스트의 **주소:포트 단위 허용 목록**만 연다(P-09) | 참고자료에 rootless 컨테이너 아웃바운드 제어 절차가 없다 | 4.6절 |
| P-08 | **게시 포트 6443 은 기본값이며 변경 가능한 구조**다(ADR-14, NFR-O-07). 변경 지점은 **5.7절의 한 목록**으로 관리하고, 컨테이너 내부 포트(프록시 8443)·이미지는 바꾸지 않는다. 프록시 설정에서 포트가 나타나는 곳은 한 줄(`$pps_public_port`)이고 스크립트는 `PPS_PUBLIC_PORT`(공통 환경 파일)를 읽는다. 구축 전 점유 점검(`ss`)은 필수(2.6절) | 사용자 확인(2026-12-16): 6443 사용 가능, 별도 점검 예정, 필요하면 수정 가능(Q-09 해소). 6443 은 Kubernetes API 기본 포트라 충돌 가능성이 남는다 | 6443 이 점유되거나 정책상 불가하면 5.7절 절차로 변경 |
| P-09 | **`pps-egress` 는 기본 세트**다. `pps-worker` 가 `pps-back` + `pps-egress` 에 붙고(법제처 직접 조회, 별도 호스트 LLM), `pps-web`·`pps-proxy`·`pps-db` 는 붙지 않는다(ADR-16). `LAW_API_MODE=import` 이고 LLM 이 같은 호스트(`pps-llm`)이면 `pps-egress` 는 필요 없다(4절) | ADR-04(법제처 직접 조회 기본), ADR-05(배치 b), ADR-16(외부 호출 한 곳). 외부 경로의 신원이 하나라 방화벽 허용·감사·차단이 쉽다 | 인수 소스가 `pps-web` 의 직접 호출을 구조적으로 요구하면 ADR 로 예외 승인(02·10) |
| P-10 | **프로파일 Q·R 은 호스트 점검 결과로 고른다**(ADR-15): `stat -fc %T /sys/fs/cgroup` 가 `cgroup2fs` 면 Q·R 모두 가능, `tmpfs`(v1)이면 R. sudo 금지·root 직접 로그인 환경도 R. 이 문서 3~11절의 서술은 Q 기준이고 R 에서 달라지는 점은 17절에 모았다 | R-1 §4.2: cgroup v1 + rootless 에서 4.9.4 는 `Memory`·`PidsLimit`·CPU 제한을 경고만 남기고 버린다. 인접 기록은 rootful + sudo 금지 [인접 기록] | Q-28 확인 후 하나로 좁힌다 |
| P-11 | **Quadlet 키는 Podman 4.9.4 도 해석하는 표기(교집합)를 본문에 쓴다**: `After=pps-db.service`(`.container` 이름 번역은 5.5.0 부터), `Memory=` 대신 `PodmanArgs=--memory=…`(`Memory=` 는 5.5.0 부터). **버전별로 갈리는 `Notify=healthy`(5.0.0 부터)는 본문에 그대로 두고** 4.9 변형은 8.10절 표에 둔다 (NFR-C-03) | R-1 §2.1·§3.1: 4.9.4 에서 `Memory=` 는 유닛 생성 실패, `Notify=healthy` 는 오류 없이 거짓 처리(DB healthy 대기가 조용히 사라짐), `.container` 이름은 번역되지 않아 기동 순서 의존이 걸리지 않는다 | 호스트가 5.5 이상이면 `Memory=`·`.container` 표기도 된다 |
| P-12 | **`pps-llm` 은 vLLM**(`docker.io/vllm/vllm-openai:v<고정 버전>` 전체 이름, 숫자 태그)을 반입해 같은 호스트에서 돌릴 때(배치 a)만 설치한다. GPU 는 CDI(`AddDevice=nvidia.com/gpu=all`), 공유 메모리는 `ShmSize`(`--ipc=host` 는 R 에서 피함), 모델은 `/srv/pps/models` 를 `:ro` 로 마운트하고 `--model /models/<모델>`, 오프라인·통계 차단 환경 변수 세트(`VLLM_NO_USAGE_STATS=1`, `DO_NOT_TRACK=1`, `HF_HUB_OFFLINE=1`, `HF_HUB_DISABLE_TELEMETRY=1`), 키는 podman secret `pps_llm_key` 를 환경 변수 `VLLM_API_KEY` 로(명령줄 인자 금지). 호스트 게시 없음. 기존 vLLM 호스트(배치 b)면 유닛을 만들지 않고 `LLM_BASE_URL` 만 지정 | ADR-05, R-2 §A, R-1 §5. 확인하지 못한 것(CUDA·드라이버 호환, 비권한 USER 실행, `--shm-size` 크기)은 8.8절에 [확인 필요]로 남긴다 | 같은 호스트 GPU 가 아니거나 승인 전이면 `pps-llm` 생략, 개발·시연은 Ollama(13절) |
| P-13 | **신뢰 번들(합본)**: 호스트 `/srv/pps/certs/trust/ca-bundle.pem`(시스템 CA + 내부 CA + 정부 CA)을 **폴더째** `pps-worker` 의 `/etc/pps/trust/`(파일은 `/etc/pps/trust/ca-bundle.pem`)로 `:ro` 마운트한다(파일 하나를 붙이면 교체 때 inode 가 바뀐다). Python 의 `SSL_CERT_FILE` 은 공개 CA 를 **덮어쓰므로** 합본이어야 하고(Node `NODE_EXTRA_CA_CERTS` 는 추가), 경로 오타는 오류 없이 공개 CA 로만 동작하니 기동 후 검사한다. 서버 개인키와 같은 폴더·비슷한 이름으로 두지 않는다(6.8절) | R-3 K-13: Python 이 공개 CA 148장 → 1장으로 줄어 다른 HTTPS 가 끊긴 사례, 서버 개인키를 CA 로 복사한 사고 [인접 기록]. NFR-S-09(TLS 검증) | 사내 TLS 검사 장비·정부 CA 가 없으면 시스템 CA 만으로 충분할 수 있다 |
| P-14 | **공유 인증서 마운트**(같은 호스트의 다른 서비스와 인증서를 나눌 때): 원본 경로를 `:ro` **만**으로 마운트하고 SELinux 라벨 변경 접미사(`:Z`·`:z`)를 붙이지 않는다(기존 서비스가 자기 인증서를 못 읽게 될 수 있다). `:ro` 에서 거부가 날 때만 복사로 내려간다(6.5절) | R-3 L-08 [인접 기록]. 이 서버가 인증서를 공유하는지는 Q-28 | 전용 인증서면 기존 `/srv/pps/certs` 방식(P-05) |
| P-15 | **반영 확인은 세 줄**: ① `podman ps` 의 IMAGE 칸(이름·태그) ② 앱이 스스로 말하는 버전(02 §9 F11 의 헬스 응답에 빌드 태그를 싣는 것을 요청 [제안]) ③ `/pps-industry/health/ready`. 셋이 모두 새 값이어야 반영이다. `systemctl status` 의 `active` 로 판정하지 않는다(11.1절, 17.8절) | R-3 L-05: 옛 이미지도 `active` 로 보인 사례 [인접 기록] | Q 의 `Type=notify` 서비스는 컨테이너 상태를 systemd 가 알지만 이미지 대조는 여전히 필요하다 |
| P-16 | **접근제어 환경(Q-28)에서는 한 줄씩 손으로 치는 명령 목록(2.12절)이 기본**이고, 스크립트(2.9·11절)는 실행 허용을 항목별로 서면 확인한 뒤에만 쓴다. 차단되면 같은 명령을 반복하지 않는다. 방화벽 변경은 요청서 작성 + 승인 후 사람이 입력한다(4.6절, 5.2절) | R-3 L-01·L-03·L-13: 스크립트 실행·권한 상승·출력 모양 지정이 차단되고 반복하면 계정이 잠긴 사고 3건 [인접 기록]. "접속 허용 ≠ 스크립트 허용"(L-04) | 허용이 서면으로 확인되면 스크립트 사용 |

---

## 1. 한눈에 보기

### 1.1 D-03 컨테이너 배치와 6443 (Mermaid)

```mermaid
flowchart LR
  client["사용자 PC (내부망 브라우저)"]
  subgraph host["서비스 호스트 (RHEL 8/9 호환, 프로파일 Q rootless ppsrun 또는 R rootful)"]
    port["호스트 6443/tcp (유일한 게시 포트, 기본값·변경 가능)"]
    subgraph front["네트워크 pps-front (일반 bridge, 10.89.60.0/24)"]
      proxy["pps-proxy :8443 (TLS 종단)"]
    end
    subgraph back["네트워크 pps-back (Internal=true, 10.89.61.0/24)"]
      db["pps-db :5432"]
      worker["pps-worker :8081 (LawGateway 내부 HTTP)"]
      llm["pps-llm :8000 (선택, 같은 호스트 GPU)"]
    end
    egress["네트워크 pps-egress (일반 bridge, 10.89.62.0/24, 방화벽 허용 목록)"]
    web["pps-web :8080 (pps-front 와 pps-back 양쪽)"]
    inbox["/srv/pps/import/inbox (폴백·초기 적재)"]
  end
  law["법제처 Open API (허용 경로: 직접 또는 프록시·게이트웨이)"]
  gpu["기존 vLLM 호스트 (선택, 배치 b)"]
  client -->|"HTTPS 6443"| port --> proxy
  proxy -->|"HTTP 8080"| web
  web -->|"SQL 5432"| db
  web -->|"HTTP 8081 LawGateway"| worker
  worker -->|"SQL 5432"| db
  worker -->|"OpenAI 호환 HTTP 8000"| llm
  inbox -->|"반입 패키지"| worker
  worker -.->|"pps-egress"| egress
  egress -.->|"허용 대상만"| law
  egress -.->|"허용 대상 하나"| gpu
```

### 1.2 D-03 텍스트 그림

```text
 사용자 PC (내부망 브라우저, 내부 CA 루트 신뢰)
        │  HTTPS  <호스트 FQDN>:6443   (게시 포트는 기본값, 변경 가능: 5.7절)
        ▼
┌─────── 서비스 호스트 (RHEL 8/9 호환 · SELinux enforcing · firewalld · 프로파일 Q 또는 R) ────────┐
│  firewalld: 6443/tcp 허용(사용자 대역만, 방화벽 변경은 요청서 + 승인 후)                         │
│  호스트 6443/tcp ──(Q: rootlessport · R: 브리지+DNAT)──▶ [pps-proxy :8443 TLS 1.2+] ◀─ pps-front │
│                                              │ HTTP 8080                         (일반 bridge)   │
│                                              ▼                                                   │
│                                      [pps-web :8080] ◀─ pps-front 와 pps-back 에 모두 연결       │
│                                              │ HTTP 8081 (LawGateway, 호스트 게시 없음)          │
│  ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ │ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─           │
│  네트워크 pps-back (Internal=true: 호스트 밖으로 나가는 경로 없음)  │ SQL 5432                   │
│                                              ▼                                                   │
│              [pps-worker :8081] ─ SQL 5432 ▶ [pps-db :5432]  ─▶ /srv/pps/pgdata                  │
│                 │  OpenAI 호환 HTTP 8000        (LawGateway·LLM 어댑터: 호스트 밖으로            │
│                 ▼                                나가는 호출은 여기 한 곳, ADR-16)               │
│              [pps-llm :8000] (선택, 같은 호스트 GPU)                                             │
│  /srv/pps/import/inbox ──▶ pps-worker (서명 검증 후 적재: 폴백·초기 적재)                        │
│  pps-worker ══[pps-egress: 방화벽 허용 주소:포트만]══▶ 법제처 API 경로 / 기존 vLLM 호스트        │
└──────────────────────────────────────────────────────────────────────────────────────────────────┘
 호스트에 게시되는 포트는 6443/tcp 하나뿐이다(CON-03). 5432·8080·8081·8000 은 어디에도 게시하지 않는다.
```

### 1.3 포트

| 항목 | 값 | 비고 |
|---|---|---|
| 서비스 URL | `https://<호스트 FQDN>:6443/pps-industry/` | [확정] 포트(**기본값**, 사용자 확인 2026-12-16: 사용 가능·필요시 변경 가능, ADR-14), 경로는 ADR-09. 포트를 바꾸면 URL 의 숫자만 바뀐다(5.7절) |
| 호스트 게시 | **6443/tcp**(기본값) → `pps-proxy` 8443 | `PublishPort=6443:8443`, 이 한 곳만. 변경은 5.7절 |
| 컨테이너 내부 | proxy 8443(TLS), web 8080, db 5432, llm 8000, **worker 8081(`LawGateway` 내부 HTTP)** | 호스트에 게시하지 않음. 8081 은 `pps-back` 에서만 닿고 `pps-web` 이 `LAW_GATEWAY_URL=http://pps-worker:8081` 로 요청한다(ADR-16) |
| 프록시 헬스 | `127.0.0.1:8081`(**`pps-proxy` 컨테이너 안** 전용) | 호스트에 게시하지 않음, 7.5절. `pps-worker` 의 8081 과 **다른 컨테이너의 다른 용도**다(번호만 같다) |
| 특권 포트 | 해당 없음 | 6443·8443 은 1024 이상이라 rootless 바인딩 가능(참고자료 3항), 특권 포트 sysctl 변경 불필요. 프로파일 R(root)도 해당 없음 |
| 공통 설정 키 | `PPS_PUBLIC_PORT`(기본 6443), `PPS_PUBLIC_BASE_URL`, `APP_CONTEXT_PATH`(`/pps-industry/`), `PPS_ALLOWED_ORIGINS` | 스크립트·점검·문서가 읽는 값. 한 파일 `/srv/pps/app/env/pps-common.env`(1.5절)에 둔다. 앱이 읽는 키는 `pps-web.env` 와 `pps-worker.env` 에도 같은 값을 둔다 |

### 1.4 계정·그룹

| 이름 | 용도 | 비고 |
|---|---|---|
| `ppsrun` | (프로파일 Q) rootless Podman 서비스 계정. 컨테이너와 Quadlet 유닛의 소유자 | 일반 사용자, 암호 로그인 잠금, `enable-linger` (3절). 프로파일 R 에서는 만들지 않는다(root 서비스, 17절) |
| `ppsops` | 운영 담당자 그룹. `/srv/pps` 의 읽기·로그 열람 | 관리자 계정을 이 그룹에 넣는다 [제안]. 프로파일 R 에서도 같은 용도로 둔다 |
| 컨테이너 내부 UID | web·worker·proxy = 10001, db = 999 | P-03. 두 프로파일 모두 같다(컨테이너 안은 비권한 USER) |

### 1.5 경로

| 경로 | 내용 | 마운트 대상 |
|---|---|---|
| `/home/ppsrun/.config/containers/systemd/` | (Q) Quadlet 유닛(8절) | systemd 사용자 유닛 생성기가 읽는다 |
| `/etc/systemd/system/pps-*.service` | (R) `podman run` 서비스 유닛(17절). rootful Quadlet 변형은 `/etc/containers/systemd/`(R-1 §3.3) | root 의 systemd |
| `/home/ppsrun/.config/systemd/user/` | (Q) 백업 타이머 등 일반 사용자 유닛(11절). R 은 `/etc/systemd/system/` | - |
| `/home/ppsrun/.config/containers/{policy.json,registries.conf}` | (Q) 이미지 서명 정책, 레지스트리 차단(10절). R 은 `/etc/containers/` | - |
| `/srv/pps/pgdata` | PostgreSQL 데이터 | `pps-db` `/var/lib/postgresql/data` |
| `/srv/pps/app/{env,proxy,bin}` | 환경 파일, 프록시 설정, 운영 스크립트 | env→각 컨테이너, proxy→`pps-proxy`. env 에 `pps-common.env`(`PPS_PUBLIC_PORT` 등 공통 키, 스크립트가 읽음) |
| `/srv/pps/law` | 법령 원문·별표(PDF/HWP) | `pps-worker` 읽기·쓰기, `pps-web` 읽기 전용 |
| `/srv/pps/import/{inbox,processed,rejected}` | 반입 패키지 | `pps-worker` |
| `/srv/pps/logs/{proxy,web,worker}` | 접근 로그·파일 로그 | 각 컨테이너 |
| `/srv/pps/logs/{monitor,backup}` | 모니터 결과(`status.json`·`metrics.csv`·`alerts.log`), 백업 로그·`backup.ok` | 호스트 타이머(쓰기), `pps-web`(monitor 읽기 전용) |
| `/srv/pps/backup/{db,config,images,units}` | 백업, 릴리스 이미지·유닛 보관 | 호스트 스크립트 |
| `/srv/pps/certs` | TLS 개인키·인증서 | `pps-proxy` 읽기 전용. 공유 인증서를 쓰면 이 폴더 대신 원본 경로를 `:ro` 로(6.5절) |
| `/srv/pps/certs/trust/ca-bundle.pem` | **신뢰 번들**(시스템 CA + 내부 CA + 정부 CA 합본, 6.8절). 서버 개인키와 다른 하위 폴더 | `pps-worker` 만, 폴더째 컨테이너 `/etc/pps/trust/` 에 `:ro`(그 안의 `ca-bundle.pem`). `pps-llm`·`pps-web` 은 외부 TLS 호출을 하지 않으므로 붙이지 않는다 |
| `/srv/pps/models` | LLM 모델 가중치(배치 a 에서만) | `pps-llm` 읽기 전용 |
| `<ppsrun 홈>/.local/share/containers/storage` | (Q) 이미지·컨테이너·시크릿 저장소(rootless 기본, 참고자료 8항) | - |
| `/var/lib/containers/storage` | (R) rootful 저장소 기본. **같은 호스트의 다른 서비스와 공유**된다(R-3 L-11, 17.7절) | - |

### 1.6 구축 순서

| 단계 | 내용 | 절 |
|---|---|---|
| 1 | 호스트 사전 점검(RHEL 8 항목·GPU·외부 경로·운영 정책), 6443 충돌 점검, **프로파일 Q/R 판정** | 2 |
| 2 | 서비스 계정·디렉터리·linger (Q) / 디렉터리·root 서비스 준비 (R) | 3, 17 |
| 3 | 네트워크 유닛 작성과 격리 검증(`pps-egress` 포함) | 4, 8 |
| 4 | 인증서 요청·설치, 신뢰 번들(합본) 준비 | 6 |
| 5 | 이미지 반입·검증·적재(vLLM 이미지·모델은 배치 a 만), 정책 파일 | 10, 7 |
| 6 | 시크릿 등록(`pps_law_oc`, `pps_llm_key` 포함) | 9 |
| 7 | 유닛 배치, dryrun, 기동 (R: 서비스 파일 배치) | 8, 17 |
| 8 | 방화벽(6443·외부 경로 허용 목록: 요청서 + 승인 후)·6443 게시·접속 확인 | 4.6~4.7, 5 |
| 9 | 외부 연동 시험(`LawGateway`·LLM 연결 시험)과 포트 변경 리허설 | 15.6, 5.7 |
| 10 | 수용 시험 | 15 |
| 11 | 백업 타이머, 정기 점검 시작 | 11 |

---

## 2. 호스트 사전 점검 체크리스트

목적: 구축 전에 "이 호스트에서 이 설계가 돌아가는가"를 판정하고, **기존 서비스와 충돌하지 않음(CON-04)**을 증명한다. 결과는 점검표(2.9절)에 기록해 보관한다. 호스트 가정은 00 문서 3.3절([가정] Q-02 갱신: RHEL 8/9 호환, SELinux enforcing, firewalld. 인접 서버 기록은 Rocky 8.10·Podman 4.9.4 [인접 기록, 이 서버와 같은지 미확인])이다. 다르면 해당 항목의 "판정" 열에 따라 영향 절을 고친다.

이 절의 점검 결과로 정하는 것 세 가지: ① **프로파일 Q 인가 R 인가**(2.1·2.2·2.12절, ADR-15) ② 네트워크 이름 해석이 되는 백엔드인가(2.2절, 4.3절) ③ 외부 경로(법제처·LLM)와 GPU 를 어떻게 쓰는가(2.10·2.11절).

> **접근제어 환경에서의 읽는 법**: 2.1~2.8절의 명령 블록은 파이프(`|`)·`awk`·`grep` 로 한 번에 보는 형태라 **스크립트 실행·특정 문형이 차단되는 호스트(Q-28 [인접 기록])에서는 막힐 수 있다.** 그런 호스트에서는 이 절의 표·블록을 "무엇을 볼지" 안내로만 읽고, 실제 명령은 **2.12절의 한 줄씩 손으로 치는 목록**을 쓴다. 차단되면 같은 명령을 다시 치지 않는다(0절 7번).

### 2.1 OS·커널·cgroup

```bash
# 실행 계정: root(sudo)
cat /etc/os-release | head -4
uname -r ; uname -m                      # x86_64 기대
stat -fc %T /sys/fs/cgroup               # cgroup2fs 이면 cgroup v2
findmnt -no FSTYPE /srv /var             # xfs 기대 (ext4 도 가능)
xfs_info /srv 2>/dev/null | grep -o 'ftype=[01]'   # xfs 이면 ftype=1 (overlay 요건)
sysctl user.max_user_namespaces          # 0 이면 rootless 불가
```

| 항목 | 통과 기준 | 실패 시 |
|---|---|---|
| cgroup | **`cgroup2fs`(v2)이면 프로파일 Q·R 모두 가능. `tmpfs`(v1, RHEL 8 기본)이면 프로파일 R 만**(자원 제한은 rootful 에서만 적용). 6.0 부터 cgroups v1 미지원(참고자료 1항), 4.8.0 부터 deprecated, 4.9.4 man: "Quadlet requires the use of cgroup v2"(R-1 §3.3) | RHEL 9 는 기본 v2. **v1 이면 (a) 프로파일 R 로 전환(권고)** 하거나 (b) 부팅 인자 `systemd.unified_cgroup_hierarchy=1` + 재부팅(변경 계획서·같은 호스트의 다른 서비스 영향 승인 필요, R-1 §4.2 [확인-2차]). 공유 서버에서는 (a) 가 현실적이다 [추정] |
| rootless + v1 의 자원 제한 | cgroup v1 + rootless 이면 4.9.4 는 `Memory`·`PidsLimit`·CPU 제한을 **경고("Resource limits are not supported and ignored on cgroups V1 rootless systems")만 남기고 버린다** | 프로파일 Q 를 v1 에서 쓰면 8.2절의 자원 상한이 **적용되지 않는다**. rootful(R)은 커널이 지원하면 적용된다(R-1 §4.2 [확인: 4.9.4 소스]) |
| user namespace | `user.max_user_namespaces` > 0 | 0 이면 rootless 불가 → 프로파일 R 로 전환하거나 구축 중단, 보안 담당자 협의. **프로파일 R(rootful)에서는 해당 없음.** RHEL 8 의 기본값은 [확인 필요] |
| ftype | xfs `ftype=1` | 0 이면 overlay 저장소 불가, 파일시스템 재생성 |

### 2.2 Podman 계열 패키지와 systemd 버전

```bash
# 실행 계정: root(sudo)
podman --version
rpm -q podman podman-catatonit podman-plugins netavark aardvark-dns containernetworking-plugins \
       passt slirp4netns fuse-overlayfs crun runc conmon container-selinux skopeo \
       systemd shadow-utils nftables firewalld chrony audit policycoreutils-python-utils \
       glibc-langpack-ko openssl curl jq gnupg2 rsync
systemctl --version | head -1
netavark --version 2>/dev/null
ls -l /usr/lib/systemd/system-generators/podman-system-generator /usr/libexec/podman/quadlet 2>&1
command -v pasta slirp4netns
# 프로파일 Q 는 ppsrun 로 (3절 이후), 프로파일 R 은 root 로 확인
podman info | grep -Ei 'rootless|networkBackend|cgroupVersion|ociRuntime|graphDriverName|selinuxEnabled|logDriver|rootlessNetworkCmd'
```

| 항목 | 기준 | 판정 |
|---|---|---|
| Podman | **5.x 이상 권장**. RHEL 9.6 기본은 5.4.0(참고자료 13항, 중간 확신). RHEL 8 은 4.9.4 빌드 [인접 기록: 인접 서버 `podman` 4.9.4, 이 서버와 같은지 미확인(Q-28)] | **4.9.x(RHEL 8 빌드 포함)는 8.10절의 대체 표기를 적용하면 사용할 수 있다.** 단 프로파일 Q 는 cgroup v2 가 필요하고(2.1절), 4.9 는 `Memory=`(5.5.0+)·`Notify=healthy`(5.0.0+)·`.container` 이름 변환(5.5.0+)을 지원하지 않는다(참고자료 [R-1](참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md) §2). 사용 시 8.9절 dryrun 을 통과해야 한다. Ubuntu 24.04 의 4.9 는 개발 PC 용이다(13절) |
| 네트워킹 | `networkBackend: netavark`, `aardvark-dns` 설치. **RHEL 8 의 podman 패키지는 CNI 에 의존하고 netavark 는 선택 의존**(R-1 §6.1) | CNI 이면 **`Internal=true` 네트워크에서 DNS 가 꺼져 `pps-db` 같은 이름을 못 푼다**(R-1 §6.2 [확인: 4.9.4 man]). 이 설계의 이름 해석·Internal 동작을 보장할 수 없다(6.0 에서 CNI 제거). 대응 4가지는 4.3절 |
| rootless 네트워크 | 5.x 이상 `pasta`(= `passt` 패키지), 4.x 는 `slirp4netns`(4.9 의 기본, pasta 기본은 5.0.0 부터) | 6.0 에서 slirp4netns 제거(참고자료 1항). 프로파일 R(rootful)은 해당 없음 |
| 방화벽 도구 | `nftables` 또는 `iptables` 존재 | rootlessport 가 원 출발지 IP 를 보존하려면 nft 또는 iptables 가 필요(참고자료 3항). 프로파일 R 은 브리지 + DNAT 이라 별도 확인(5.6절) |
| systemd | 기록만 한다 | `SetMountsDependency=Wants` 는 systemd 256 이상(참고자료 2-1). 이 문서는 쓰지 않는다. RHEL 8 은 systemd 239 계열 [추정, 확인 필요] — Quadlet 생성기 dryrun 에 `systemd-analyze --user --generators=true verify` 가 되는지는 8.9절에서 [확인 필요] |
| quadlet 생성기 | `/usr/libexec/podman/quadlet`(podman 패키지)과 `/usr/lib/systemd/system-generators/podman-system-generator`(`podman-catatonit` 패키지 [확인 필요: RHEL 8 빌드의 패키지 배치]) 중 하나가 존재 | 둘 다 없으면 Quadlet 미지원 → 프로파일 R 의 `podman run` 서비스(17절)로 가거나 ADR-01 의 "바꾸는 조건" 적용 |
| 보조 패키지 | `podman-catatonit`·`containernetworking-plugins`·`podman-plugins`·`slirp4netns`·`fuse-overlayfs`·`crun`/`runc` 의 설치 여부 기록 | 없으면 설치 요청서에 올린다. 설치는 변경 계획서 후에만(0절 4번). `rpm -q` 결과는 값이 아니라 "설치됨/없음"으로 기록한다(2.9절) |

### 2.3 SELinux·firewalld

```bash
# 실행 계정: root(sudo)
getenforce ; sestatus | head -8          # Enforcing 기대
rpm -q container-selinux selinux-policy-targeted
systemctl is-active firewalld ; firewall-cmd --state
firewall-cmd --get-active-zones
firewall-cmd --list-all                  # 현재 열린 서비스·포트 기록
ausearch -m avc -ts boot 2>/dev/null | tail -5    # 기존 AVC 거부 기록(기준선)
```

- 기준: `Enforcing` 유지. **구축을 위해 `setenforce 0` 을 하지 않는다.** `Permissive` 이면 원인을 기록하고 보안 담당자와 협의한다.
- 기존 AVC 가 있으면 구축 전 기준선으로 기록해 두어, 구축 후 새로 생긴 거부와 구분한다.
- **`container-selinux` 버전을 기록한다**(`rpm -q container-selinux`). RHEL 8 계열은 버전이 낮을 수 있고, GPU 장치 접근에 쓰는 SELinux 불리언(`container_use_devices`·`container_use_xserver_devices`)이 이 패키지 정책에 있는지는 그 버전에 달려 있다 [확인 필요: 이 서버의 정책 버전. 2.10절의 `getsebool` 로 존재 여부 확인].
- **공유 서버에서는 서비스 간 SELinux 레이블이 서로 건드려지지 않아야 한다.** 이 설계의 쓰기 대상은 `/srv/pps` 아래뿐이고, 다른 서비스가 쓰는 경로는 **`:Z`·`:U` 로 마운트하지 않는다**(P-03, 6.5절, 17절). 레이블 변경(`:z`/`:Z`)은 마운트한 호스트 경로 전체의 레이블을 바꾸므로, 다른 서비스와 공유하는 경로에 쓰면 그 서비스가 거부된다(R-3 L-08 [인접 기록]).

### 2.4 디스크·메모리·CPU

```bash
# 실행 계정: root(sudo)
nproc ; free -h ; swapon --show
df -hT /srv /var /home /tmp
lsblk -o NAME,SIZE,TYPE,MOUNTPOINT,ROTA
```

| 항목 | 최소(제안) | 근거 |
|---|---|---|
| CPU/메모리 | 8 vCPU / 32 GB | 00 문서 3.3절 [가정]. 컨테이너 메모리 상한 합계는 약 18.5 GB(8.2절), 나머지는 OS 와 PostgreSQL 페이지 캐시 |
| `/srv` | 500 GB SSD | 아래 배분표. 업종 데이터 자체는 작다([07 §12.2](../01_소스분석/07_아키텍처_기술스택_보안점검.md): 업종 2,922건·히스토리 2,297건·포함관계 574건)이고 법령 사본·백업·이미지가 용량을 쓴다 |
| `/home/ppsrun` | 20 GB 이상(vLLM 이미지를 같은 호스트에 두면 60 GB 이상 [제안]) | (Q) rootless 이미지·컨테이너 저장소가 여기에 있다. 홈이 작은 파티션이면 3.2절의 `storage.conf` 로 위치를 옮긴다 |
| `/var/lib/containers` | (R) 같은 호스트의 다른 서비스가 이미 쓰는 저장소의 **남은 용량**을 기록 | rootful 저장소는 **공유**다(R-3 L-11). 이 설계가 쓸 용량을 합산해 요청서에 쓴다. 다른 서비스 이미지는 건드리지 않는다(17.7절) |

배분 [제안, 근거 약함 — 법령 사본 크기는 04 문서에서 확정]: pgdata 50 GB, law 50~150 GB, 이미지 저장소 20 GB(**`pps-llm` = vLLM 이미지를 같은 호스트에 적재하면 압축 상태로도 약 10 GB([R-2](참고자료/vLLM_법제처API_공개문서_확인.md) §A.5)이고 풀면 더 커지므로 60 GB 이상으로 잡는다** [확인 필요: 적재 후 실제 크기]), logs 20 GB, backup 150 GB, models 0~60 GB(LLM 을 같은 호스트에 둘 때, 배치 a). 백업은 **같은 디스크만으로 충분하지 않다**: 11.5절의 호스트 밖 복사를 반드시 계획한다. GPU 를 쓰면 VRAM 은 2.10절에서 별도로 기록한다(디스크와 무관).

### 2.5 시간·로케일

```bash
# 실행 계정: root(sudo)
timedatectl                              # Time zone: Asia/Seoul, System clock synchronized: yes
chronyc tracking ; chronyc sources -v    # 내부 NTP 서버만 보여야 한다
grep -E '^(server|pool)' /etc/chrony.conf
localectl status                         # LANG=ko_KR.UTF-8 권장
locale -a | grep -i ko_KR                # ko_KR.utf8 존재 (glibc-langpack-ko)
```

- 기준: 시간대 `Asia/Seoul`, NTP 가 **내부 서버**에 동기(`pool 2.rhel.pool.ntp.org` 같은 외부 풀이 남아 있으면 제거: CON-01). 시계 오차는 TLS 유효기간·세션·감사 로그·배치 시각에 모두 영향을 준다(12절).
- 로케일: 호스트는 `ko_KR.UTF-8` 권장. 컨테이너 로케일과 타임존은 이미지·환경 변수로 별도 지정한다(7.4절 `TZ`, `LANG`).

### 2.6 6443 충돌 점검 (CON-03, CON-04, Q-09 해소, ADR-14)

**상태**: 6443 을 이 서비스가 쓸 수 있는지는 **사용자가 확인했다**(2026-12-16: 사용 가능, 필요하면 변경 가능 — Q-09 해소, 00 §1.1). 그래서 게시 포트 6443 은 **바뀔 수 있는 기본값**이다(ADR-14, 값을 못 박지 않는다). 그래도 이 서버 안에서의 점유 여부는 **구축 전과 구축 후 둘 다 직접 확인**한다. 근거는 사용자 답변이 아니라 **이 서버 안에서 본 `ss -ltnp` 출력**이다. 바깥에서 접속을 시도해 응답이 오고 안 오는 것은 근거가 되지 않는다 — 앞단 장비(방화벽·로드밸런서)가 다른 곳으로 전달하거나 막고 있을 수 있기 때문이다(R-3 L-12 [인접 기록, 이 서버와 같은지 미확인(Q-28)]).

6443 은 Kubernetes API 서버(kube-apiserver)의 기본 포트다(참고자료 12항). 같은 호스트에 k3s·kubeadm·OpenShift·RKE2·MicroShift 가 있으면 충돌하므로 점검한다. **점유가 나오면 포트를 바꿀 수 있다 — 변경 지점 전수 목록과 절차는 5.7절**. 이 절의 명령은 `6443` 대신 선택한 포트를 넣어 그대로 다시 쓴다.

```bash
# 실행 계정: root(sudo)  — 프로세스 이름을 보려면 root 가 필요하다
ss -ltnp 'sport = :6443'                 # 출력이 없어야 한다 (포트를 바꿨다면 새 포트로)
ss -ltnp 'sport = :8443'                 # 인접 서비스의 호스트 8443 사용 여부 기록 [인접 기록, 확인 필요]. 이 설계는 8443 을 컨테이너 안에서만 쓴다
ss -ltnp | grep -E ':6443\b' || echo "6443 미사용"
ss -ltn | awk 'NR>1{print $4}' | sort -u # 사용 중인 모든 리슨 포트 기록(기존 서비스 목록)
# (프로파일 R 호스트) 같은 호스트의 다른 서비스가 rootful 컨테이너로 게시한 포트는 DNAT 규칙이라 ss 에 안 보일 수 있다 [확인 필요]. 목록을 읽기만 한다
podman ps | grep -w 6443 || echo "rootful 컨테이너의 6443 게시 없음"
nft list ruleset 2>/dev/null | grep -w 6443 || iptables -t nat -S 2>/dev/null | grep -w 6443 || echo "방화벽 NAT 규칙에 6443 없음"
# 쿠버네티스 계열 존재 여부
systemctl list-unit-files --no-legend | grep -Ei 'k3s|rke2|kubelet|kube-|microshift|crio|openshift|minikube' || echo "없음"
command -v kubectl kubeadm k3s rke2 oc microshift 2>/dev/null
ls -d /etc/kubernetes /etc/rancher /var/lib/rancher /var/lib/kubelet /etc/microshift 2>/dev/null
ps -eo pid,user,args | grep -E 'kube-apiserver|k3s|rke2|microshift' | grep -v grep
# 포트 예약·SELinux 포트 타입 (참고용)
sysctl net.ipv4.ip_local_reserved_ports net.ipv4.ip_local_port_range
semanage port -l | grep -w 6443          # 라벨 유무 기록 [확인 필요: 6443 의 SELinux 포트 타입은 참고자료에서 확인하지 못함]
# 방화벽에 6443 규칙이 이미 있는가
firewall-cmd --list-all | grep -w 6443
```

| 결과 | 조치 |
|---|---|
| 모두 없음 | 통과(Q-09: 사용자 확인 + 이 서버 `ss -ltnp` 점검 둘 다 충족). 기록표에 "6443 미점유, 점검 일시" 를 남긴다 |
| `ss` 에 6443 리슨이 있음 | **구축을 멈추고** 점유 프로세스와 소유 부서를 확인한 뒤 둘 중 하나로 간다. (a) 기존 서비스 쪽 포트 변경 요청, (b) **이 설계의 게시 포트를 다른 값으로 바꾼다(ADR-14, 5.7절).** (b) 는 사용자가 허용한 선택이고 `pps-proxy.container` 의 `PublishPort` 한 줄과 5.7절 목록의 연동 항목만 바뀐다 — **코드·이미지 재빌드가 필요 없다.** 어느 쪽이든 결정 일자와 근거를 기록표에 남긴다 |
| 쿠버네티스 계열 존재, 아직 6443 미사용 | 경고 기록. 향후 컨트롤 플레인이 올라오면 충돌하므로 운영 부서와 포트 사용 합의서를 남기거나, 처음부터 다른 포트로 시작하는 것을 검토한다(5.7절) |
| 방화벽에 6443 이 이미 열려 있음 | 어떤 목적의 규칙인지 확인(구축과 무관한 허용이면 5.2절에서 대상을 좁힌다). 규칙 변경은 요청서 + 승인 후 사람이 입력한다(5.2절) |
| 앞단 장비가 6443 을 이 서버로 전달하는지 모름 | 이 서버 안의 점검만으로는 알 수 없다. 네트워크 담당에게 "<호스트 FQDN>:6443 이 이 서버로 전달되는가" 를 **요청서로 확인**한다(5.2절). 답이 없으면 AT-07 접속 시험의 실패 원인 후보로 남겨 둔다 [확인 필요] |

### 2.7 subuid·subgid·사용자 네임스페이스 도구

```bash
# 실행 계정: root(sudo)
cat /etc/subuid /etc/subgid              # 기존 범위 기록 (ppsrun 범위가 겹치면 안 된다)
ls -l /usr/bin/newuidmap /usr/bin/newgidmap   # setuid(-rwsr-xr-x) 이어야 함
rpm -q shadow-utils
```

기준: 3.1절에서 `ppsrun` 에 **65,536 이상**의 겹치지 않는 범위를 준다. 기존 계정의 범위 끝 다음부터 시작한다. **프로파일 R(rootful)은 `ppsrun` 이 없으므로 이 절의 범위 배정이 필요 없다**(컨테이너 안 UID 는 `--user 10001:10001` 로 지정하고 호스트 쪽 소유자를 맞춘다, 17절). 다만 `/etc/subuid`·`/etc/subgid` 의 기존 범위는 기록해 둔다(다른 서비스가 rootless 로 돌고 있을 수 있다).

### 2.8 외부로 나가려는 호스트 기본 동작 점검 (CON-01)

폐쇄망이라도 OS 가 기본으로 외부를 두드리는 항목이 있다. 연결 시도 로그·지연·경고를 없애기 위해 **끄거나 내부 주소로 바꾼다**(사내 정책이 우선).

```bash
# 실행 계정: root(sudo)
systemctl list-timers --all --no-pager | grep -Ei 'dnf|makecache|rhsm|insights|fwupd|packagekit'
systemctl is-enabled rhsmcertd insights-client.timer dnf-makecache.timer packagekit 2>&1
dnf repolist 2>&1 | head                 # 내부 저장소만 보여야 한다
grep -E '^(server|pool)' /etc/chrony.conf
cat /etc/resolv.conf                     # 내부 DNS 만
nmcli -f GENERAL.STATE,IP4.GATEWAY device show | head   # 게이트웨이 유무 기록
# 프로파일 Q: ppsrun 로 (3절 이후): auto-update 타이머가 켜져 있지 않아야 한다(P-02)
systemctl --user is-enabled podman-auto-update.timer 2>&1
# 프로파일 R: root 로. 아래 세 유닛의 부팅 시 자동 동작 여부를 기록한다 (R-1 §8 A10)
systemctl is-enabled podman-restart.service podman-auto-update.timer podman.socket 2>&1
```

- `podman-auto-update.timer` 는 `disabled` 여야 한다(P-02: 이미지 자동 갱신 금지, 폐쇄망이라 갱신할 곳도 없다). **`enabled` 이고 같은 호스트의 다른 서비스가 쓰는 것이면 끄지 말고 기록만 한다** — 이 설계의 유닛은 `AutoUpdate=` 를 쓰지 않으므로 영향이 없다(8.2절, P-02).
- `podman-restart.service` 가 `enabled` 이면 재부팅 때 `restart-policy=always` 컨테이너를 되살린다. 프로파일 R 의 서비스 형태 B(권고)는 `--restart` 를 쓰지 않으므로 겹치지 않는다. 형태 C(인접 관행: `--restart unless-stopped`)로 가면 **재부팅 때 `podman run --replace` 와 `podman-restart.service` 가 같은 컨테이너를 두고 겹칠 수 있다** [추정, 확인 필요: R-1 §6.3]. 이 서비스는 같은 호스트의 다른 서비스와 공유할 수 있으므로 끄지 않는다(17절).

### 2.9 점검 스크립트와 기록표

아래 스크립트는 핵심 항목만 PASS/WARN/FAIL 로 요약한다. 전체 출력은 `/srv/pps/backup/config/preflight-<날짜>.txt` 로 보관한다. (3절 이전에는 `/srv/pps` 가 없으므로 `/tmp` 에 저장 후 옮긴다.)

> **이 스크립트를 쓸 수 있는 호스트인지 먼저 확인한다.** 스크립트·`{{ }}` 서식·파이프가 접근제어(PAM·명령 감시)에 걸리는 호스트(Q-28 [인접 기록])에서는 **스크립트를 올리거나 실행하지 말고 2.12절의 손으로 치는 목록**을 쓴다. 이 스크립트가 본 항목은 그 목록의 항목과 같은 것을 한꺼번에 보는 편의일 뿐이다. 스크립트는 **읽기 전용**이고 외부로 연결을 시도하지 않는다(법제처·LLM 도달성은 2.11절의 허용 경로 확인 뒤에 따로 본다).

```bash
#!/bin/bash
# 실행 계정: root(sudo)  파일: /srv/pps/app/bin/pps-preflight.sh (3절 이후 배치) 또는 임시 위치
# 읽기 전용 점검. 외부로 연결하지 않는다. 포트는 pps-common.env 의 PPS_PUBLIC_PORT(없으면 6443)
set -u
ok(){ echo "PASS  $*"; }; warn(){ echo "WARN  $*"; }; fail(){ echo "FAIL  $*"; RC=1; }
RC=0
PORT=6443
[ -r /srv/pps/app/env/pps-common.env ] && PORT="$(sed -n 's/^PPS_PUBLIC_PORT=//p' /srv/pps/app/env/pps-common.env | head -1)"
PORT="${PORT:-6443}"
CG="$(stat -fc %T /sys/fs/cgroup)"
if [ "$CG" = "cgroup2fs" ]; then ok "cgroup v2: 프로파일 Q·R 가능"; else warn "cgroup v1($CG): 프로파일 R 만 가능(2.1절)"; fi
[ "$(sysctl -n user.max_user_namespaces)" -gt 0 ] && ok "user namespace" || warn "user namespace 0: 프로파일 Q 불가(R 만)"
[ "$(getenforce)" = "Enforcing" ] && ok "SELinux Enforcing" || warn "SELinux $(getenforce)"
systemctl is-active --quiet firewalld && ok "firewalld active" || warn "firewalld 비활성"
if ss -ltn "sport = :$PORT" | grep -q LISTEN; then fail "$PORT 이미 사용 중(5.7절로 포트 변경 또는 점유 해소)"; else ok "$PORT 미사용"; fi
command -v podman >/dev/null && ok "podman $(podman --version | awk '{print $3}')" || fail "podman 없음"
for p in container-selinux conmon skopeo; do rpm -q $p >/dev/null 2>&1 && ok "rpm $p" || fail "rpm $p 없음"; done
rpm -q crun >/dev/null 2>&1 || rpm -q runc >/dev/null 2>&1 && ok "OCI 런타임(crun 또는 runc)" || fail "crun/runc 없음"
rpm -q netavark >/dev/null 2>&1 && rpm -q aardvark-dns >/dev/null 2>&1 && ok "netavark/aardvark-dns" || warn "netavark/aardvark-dns 없음: CNI 이면 Internal 네트워크에서 이름 해석 불가(4.3절)"
rpm -q slirp4netns >/dev/null 2>&1 || rpm -q passt >/dev/null 2>&1 && ok "rootless 네트워크 도구(slirp4netns 또는 passt)" || warn "slirp4netns/passt 없음(프로파일 Q 에서만 필요)"
command -v nft >/dev/null || command -v iptables >/dev/null && ok "nft/iptables" || warn "nft/iptables 없음(원 IP 보존 영향)"
if command -v nvidia-smi >/dev/null; then ok "nvidia-smi 있음(GPU 점검은 2.10절)"; else echo "INFO  nvidia-smi 없음: 같은 호스트 GPU 없음(배치 b 또는 LLM 미사용)"; fi
ls /etc/cdi/nvidia.yaml /var/run/cdi/nvidia.yaml >/dev/null 2>&1 && ok "CDI 스펙 존재" || echo "INFO  CDI 스펙 없음(배치 a 를 쓸 때만 필요)"
timedatectl show -p Timezone --value | grep -qx Asia/Seoul && ok "TZ Asia/Seoul" || warn "TZ 확인"
[ "$(timedatectl show -p NTPSynchronized --value)" = "yes" ] && ok "시간 동기" || fail "시간 동기 아님"
grep -Eq '^(pool|server) .*(pool\.ntp\.org|rhel\.pool)' /etc/chrony.conf && warn "외부 NTP 풀 설정 존재" || ok "외부 NTP 풀 없음"
locale -a | grep -qi 'ko_KR.utf' && ok "ko_KR.UTF-8" || warn "ko_KR 로케일 없음(glibc-langpack-ko)"
(df -P /srv | awk 'NR==2{exit !($4 > 200*1024*1024)}') && ok "/srv 여유 200GB+" || warn "/srv 여유 부족"
free -g | awk '/Mem:/{exit !($2 >= 30)}' && ok "메모리 30GB+" || warn "메모리 부족(32GB 제안)"
exit $RC
```

| 기록표 항목 | 값 | 판정자·일자 |
|---|---|---|
| OS·커널·Podman·netavark·aardvark-dns·slirp4netns/passt·systemd 버전, **cgroup 버전, 네트워크 백엔드** | | |
| **프로파일 판정(Q 또는 R)과 근거**(cgroup·user namespace·접근 정책, 2.1·2.12절) | | |
| SELinux·firewalld 상태, 기존 AVC 건수, `container-selinux` 버전 | | |
| 6443(또는 선택한 포트) 점검 결과(ss·k8s 계열·방화벽·앞단 전달 확인 요청) | | |
| 기존 리슨 포트 목록(CON-04 기준선) | | |
| NTP 서버·시간대·로케일 | | |
| 디스크·메모리·CPU, 이미지 저장소 위치와 여유 | | |
| 외부 접근 시도 항목 정리 결과 | | |
| GPU 점검 결과(2.10절, 배치 a 일 때) | | |
| 외부 경로 점검 결과(2.11절: 허용 경로·이름 해석 방식·프록시 유무) | | |
| 운영 정책 점검 결과(2.12절: 권한 모델·스크립트 허용 여부·금지 명령) | | |

기록표에는 **버전·유무·판정만** 적는다. 계정 이름·호스트 이름·IP·경로의 실제 값은 적지 않는다(R-3 L-23 [인접 기록]).

**합격 기준**: 스크립트 FAIL 0건(스크립트를 쓸 수 없는 호스트는 2.12절 목록 완료), 6443(또는 선택한 포트) 점검 "없음", **프로파일 판정 기록**, 기록표 작성 완료.

### 2.10 GPU 점검 (배치 a 에서만, 읽기 전용, Q-27)

> 서버에서 확인할 항목 체크리스트는 [09 §6](09_폐쇄망_연계_점검.md), LLM 연결 방식(배치 a/b) 판정은 [09 §4](09_폐쇄망_연계_점검.md)를 본다.

`pps-llm`(vLLM)을 **같은 호스트(배치 a)** 에 둘 때만 한다. 기존 vLLM 호스트를 쓰는 배치 b 이거나 LLM 을 쓰지 않으면(`LLM_ENABLED=false`) 이 절은 건너뛴다. 아래 명령은 모두 **읽기 전용**이다. CDI 스펙 생성(`nvidia-ctk cdi generate`)·SELinux 불리언 변경(`setsebool`)·드라이버·툴킷 설치는 **변경 작업**이라 여기에 넣지 않고 변경 계획서(0절 4번)와 8.8절에서 따로 다룬다. 근거는 [R-1](참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md) §5·§8 과 [R-2](참고자료/vLLM_법제처API_공개문서_확인.md) §A.5 이며, **둘 다 문서 기반이고 이 서버에서 실측한 것이 아니다**.

```bash
# 실행 계정: root(sudo)  — 모두 읽기 전용 [안전]. 한 줄씩 친다
nvidia-smi -L                                  # GPU 목록. 오류면 드라이버 문제
nvidia-smi                                     # 드라이버·CUDA 버전, VRAM 총량·사용량(다른 서비스가 GPU 를 쓰는지)
nvidia-ctk --version                           # 툴킷 버전: 1.12.0 이상, 1.20.2 는 피한다
nvidia-ctk cdi list                            # CDI 이름: nvidia.com/gpu=all 등(읽기만 하고 파일을 만들지 않는다)
ls -l /etc/cdi /var/run/cdi                    # CDI 스펙 파일(nvidia.yaml) 존재
ls -lZ /dev/nvidia*                            # 장치 파일의 소유자·모드·SELinux 라벨
rpm -qa 'nvidia*' 'libnvidia*'                 # 설치된 NVIDIA 패키지(툴킷 RPM 4개가 같은 버전인지)
rpm -q container-selinux                       # 정책 패키지 버전
getsebool container_use_devices container_use_xserver_devices   # 현재값만 읽는다
systemctl is-enabled nvidia-cdi-refresh.path nvidia-cdi-refresh.service   # 1.18.0+ 의 자동 재생성 여부
```

| 항목 | 기준 | 판정·조치 |
|---|---|---|
| GPU 인식 | `nvidia-smi -L` 이 GPU 를 보여 준다 | 오류면 배치 a 불가 → 배치 b(기존 vLLM 호스트)로(Q-27) |
| 드라이버·CUDA 호환 | vLLM 이미지가 요구하는 CUDA·최소 드라이버와 호스트 드라이버를 대조 | R-2 §A.5: **태그별 CUDA 버전·최소 드라이버를 확인하지 못했다** [확인 필요] → 반입 전 릴리스 노트로 대조, 맞지 않으면 이미지 태그를 바꾼다(10절) |
| VRAM | 총량·다른 서비스의 사용량을 기록한다 | 모델 가중치 + KV 캐시가 들어가는지는 04 §7.4 로 판정(R-2 §A.6). 다른 서비스와 GPU 를 나누면 `--gpu-memory-utilization` 을 **값으로 명시**(기본값은 버전마다 다르다) |
| CDI 스펙 | `nvidia.com/gpu=all` 이 목록에 있다 | 없으면 스펙 생성(변경 작업)이 필요하다. 툴킷 **1.20.2 로 만든 스펙은 사용자 네임스페이스 컨테이너(프로파일 Q)를 띄우지 못한다**(R-2 §A.5) → 다른 버전. 1.18.0+ 는 재부팅·업그레이드 때 스펙을 자동 재생성한다 |
| SELinux | `/dev/nvidia*` 라벨과 두 불리언의 현재값을 기록한다 | GPU 컨테이너가 막히면 **좁은 것부터** ① `container_use_xserver_devices` ② `container_use_devices` ③ `SecurityLabelDisable=true`(마지막 수단, 8.8절). **`setenforce 0` 은 하지 않는다.** 불리언 변경은 변경 계획서 후(R-1 §5.3). 두 불리언이 정책에 존재하는지는 `container-selinux` 버전에 달렸다 [확인 필요] |
| 툴킷 RPM | 4개 패키지가 같은 버전, 1.20.2 아님 | 섞여 있으면 반입 계획을 고친다(10절) |

### 2.11 외부 경로 점검 (법제처·LLM, 읽기 전용, ADR-16)

> 서버에서 확인할 항목 체크리스트는 [09 §6](09_폐쇄망_연계_점검.md), 법제처 연결 방식 판정은 [09 §3](09_폐쇄망_연계_점검.md)·LLM 은 [09 §4](09_폐쇄망_연계_점검.md)를 본다.

법제처 Open API 와 (배치 b 일 때) 기존 vLLM 호스트는 **허용된 경로로만, `pps-worker` 어댑터 한 곳에서만** 호출한다(CON-01 개정, NFR-S-09, ADR-16). 이 절은 "이 호스트에서 어떤 경로가 열려 있고 이름을 어떻게 푸는가"를 **연결을 시도하지 않고** 먼저 확인하고, **허용된 경로가 확인된 뒤에만** 도달성 시험(2.11.2)을 한다. 업종 DB 의 원본 사이트로는 어떤 요청도 보내지 않는다(0절 1번).

#### 2.11.1 경로 확인 (연결을 만들지 않는다)

```bash
# 실행 계정: root(sudo)  — 모두 읽기 전용, 연결을 만들지 않는다 [안전] 또는 [확인]. 출력의 주소는 문서에 옮기지 않는다
cat /etc/resolv.conf                           # 이름 해석 서버(내부 DNS 인지)
cat /etc/hosts                                 # 고정 매핑(법제처·LLM 호스트가 hosts 로 풀리는지)
printenv HTTPS_PROXY HTTP_PROXY NO_PROXY       # 프록시 환경 변수 유무(없으면 출력이 비어 있다)
ip route                                       # default 경로의 유무와 방향
firewall-cmd --list-all                        # 아웃바운드 제한(rich rule·direct rule) 유무
```

| 확인할 것 | 결과에 따른 설계 |
|---|---|
| **허용된 호출 경로가 무엇인가**: (a) 호스트 방화벽이 법제처 주소:포트만 열어 둔 직접 호출, (b) 사내 프록시 경유(`LAW_API_PROXY_URL`), (c) 중계 게이트웨이(`LAW_API_BASE_URL` 을 게이트웨이로) | **[확인 필요] Q-26** — 서버 담당자에게 요청서로 확인한다. 이 문서는 세 경로를 모두 설정 키로 수용한다(4.7절). 어느 경로든 호출 주체는 `pps-worker` 하나다 |
| 이름 해석 | 내부 DNS 가 대상 이름을 풀면 그대로. 못 풀면 `/etc/hosts` 고정 또는 유닛의 `PodmanArgs=--add-host=<이름>:<내부-IP>`(Quadlet `AddHost=` 키는 5.3.0+ 라 4.9 에서 쓰지 않는다, 4.7절) |
| 프록시 | 있으면 `LAW_API_PROXY_URL`(또는 컨테이너 `HTTPS_PROXY`)과 `NO_PROXY` 를 정한다. **`NO_PROXY` 에 내부 이름(`pps-db`, `pps-worker`, `pps-llm`)을 넣지 않으면 내부 호출이 프록시로 샌다** |
| TLS 검사 장비(사내 CA 로 재서명) | 있으면 그 CA 를 신뢰 번들에 합친다(6.8절). 경로 오타는 공개 CA 로 조용히 되돌아가므로 기동 뒤 CA 개수를 확인한다(R-3 K-13 [인접 기록]) |
| 아웃바운드 방화벽 | `pps-egress` 대역에서 **허용 대상 `<내부-IP>`:포트만** 열어 달라는 요청서를 쓴다(4.6절). 변경은 승인 후 사람이 입력한다(5.2절) |

#### 2.11.2 도달성 시험 (허용 경로 확인 후, 한 번만)

조건: ① 허용 경로가 서면으로 확인됨 ② 방화벽·프록시 변경이 끝남 ③ `pps_law_oc`(OC 인증값)가 시크릿에 등록됨(9절). 법제처 쪽의 **서버 IP 등록·호출 한도는 공개 문서에서 확인하지 못했으므로**(R-2 §B.1 [확인 필요], Q-26) 반복 시험을 하지 않는다.

- **시험 주체는 `pps-worker` 컨테이너 안의 어댑터**다. 앱의 외부 연동 **'연결 시험'**(감사 이벤트 `EXT_CONNECTION_TEST`, 이름 정본은 [05 §5.2](05_보안_운영_설계.md), 화면은 [08 §3.15.1](08_UI_핸드오프_스펙.md), 3단계 구성은 04 §3.3.10)을 **한 번** 실행한다. 호스트에서 `curl` 로 직접 두드리면 프록시·신뢰 번들·네트워크가 실제 호출 경로와 달라 **오판**한다.
- **법제처·LLM 주소로 `openssl s_client`·`curl`·`ping` 을 직접 치지 않는다**(D-04, 05 §7.8.1 의 8번). 수동 핸드셰이크 시험은 두지 않는다. 확인은 앱의 연결 시험과 [09 §6](09_폐쇄망_연계_점검.md) 의 읽기 전용 점검표로만 한다. (호스트 자신의 6443 TLS 점검용 `openssl s_client` 는 6절·AT-08 에 그대로 있다.)
- 성공 판정은 **응답의 모양**(예: 목록이 JSON 으로 오고 건수 필드가 있다)으로 한다. 상태 코드만으로 성공이라 하지 않는다(R-3 K-04 [인접 기록]: 오류 안내가 200 으로 오는 경우가 있다).
- 실패하면 12절 T 표(법제처 불통)의 순서로 원인을 가른다. **OC 값은 명령 이력·로그·화면에 남기지 않는다**(`<OC 인증값>`).

#### 2.11.3 LLM 경로

| 배치 | 경로 | 점검 |
|---|---|---|
| a. 같은 호스트(`pps-llm`) | `pps-back` 안의 `http://pps-llm:8000`. 호스트 밖으로 나가지 않는다 | 2.10절 GPU 점검, 8.8절 |
| b. 기존 vLLM 호스트 | `LLM_BASE_URL=http://<내부-IP>:<포트>` 한 곳. `pps-worker` 가 `pps-egress` 로만 호출 | 방화벽 허용 목록에 그 주소:포트 하나(4.6절), TLS 면 `LLM_CA_BUNDLE`, 키는 `pps_llm_key`. `/health` 는 키 없이 열려 있고 `/v1` 은 키를 요구한다(R-2 §A.1) — 연결 시험은 앱의 'LLM 연결 시험' 으로 한 번 |
| LLM 없음 | `LLM_ENABLED=false` | 이 절 불필요. 배치 판단은 Q-27 |

### 2.12 운영 정책 점검과 손으로 치는 명령 목록 (Q-28, P-16)

> 서버에서 확인할 항목 체크리스트는 [09 §6](09_폐쇄망_연계_점검.md), 배포 프로파일 Q/R 판정표는 [09 §5.1](09_폐쇄망_연계_점검.md)을 본다.

**왜 필요한가**: 인접 폐쇄망 서버의 운영 기록(R-3 [인접 기록] — **이 서버가 같은지는 미확인, Q-28**)에는 `sudo` 금지·root 직접 로그인, 접근제어(PAM)가 일부 명령과 스크립트·`{{ }}` 서식을 차단, 차단된 명령을 반복하면 계정이 잠긴다는 내용이 있다. 이 서버가 그렇다면 2.1~2.9절의 묶음 명령과 점검 스크립트가 **막혀 구축이 멈춘다.** 그래서 정책을 먼저 확인하고, 정책이 엄격한 호스트에서는 아래 **한 줄씩 손으로 치는 목록**으로 같은 점검을 한다.

#### 2.12.1 담당자에게 문서로 확인할 것 (명령으로 시험하지 않는다)

1. 서비스 운영 계정의 형태: root 직접 로그인인가, 일반 계정 + `sudo` 인가 → **프로파일 Q/R 판정의 한 입력**(ADR-15). `sudo` 가 되는지는 **시험 호출로 확인하지 않는다**(권한 상승 시도가 차단·잠금 대상일 수 있다).
2. 허용되는 명령 형태: 파이프·`awk`·서식(`--format`)·스크립트 업로드·`bash -c` 가 되는가.
3. 변경 절차: 변경 계획서 양식, 결재선, 업무 시간 제한(R-3 L-21: 업무 시간 중 배포 금지), 방화벽은 요청서 → 승인 → 담당자 입력(L-13).
4. 기존 nginx·인증서 공유 허용 여부와 공유 경로(6.5절).
5. 이미 쓰는 포트 목록과 `pps-` 접두사 이름 충돌 가능성.
6. OS·Podman 버전, 저장소(rootful) 공유 여부와 다른 서비스의 이미지·볼륨 목록(건드리지 않는다).
7. 외부 경로(법제처·LLM)의 허용 범위(2.11절, Q-26·Q-27).

#### 2.12.2 규칙

- **한 줄씩 손으로 친다.** 스크립트로 묶지 않는다. **차단되면 같은 명령을 다시 치지 않고** 멈춰서 담당자에게 알린다. 알릴 것은 명령 문구(비밀 없음)·오류 문구·시각이다.
- 등급: **[안전]** 상태를 바꾸지 않고 출력에 비밀이 없다. **[확인]** 읽기 전용이지만 root 가 필요하거나 다른 서비스의 이름·경로·프로세스가 섞여 나올 수 있다 → 결과를 문서에 옮기기 전에 가리고, 정책상 차단될 수 있으면 담당자에게 먼저 알린다. **[금지]** 아래 표 끝의 명령.
- 이 목록에는 **변경하는 명령이 없다**(설치·`setsebool`·`nvidia-ctk cdi generate`·`podman network create`·`systemctl enable` 등은 각 절차에서 변경 계획서 후에 따로 다룬다).
- 파이프와 `{{ }}` 서식을 쓰지 않았다. 필터가 필요하면 출력에서 해당 줄을 눈으로 찾는다. (`podman info --format '{{…}}'` 같은 서식 형태는 **스크립트가 허용된 호스트에서만** 쓴다. 본문 명령 중 `{{ }}` 가 있는 곳은 손 입력용으로 평문 대안을 함께 적는다.)
- `podman` 명령을 root 로 치면 rootful 저장소 기준이다. 프로파일 Q 에서 rootless 상태를 보려면 서비스 계정으로 같은 명령을 친다.
- 결과는 **버전·유무·판정만** 기록표(2.9절)에 적는다. 계정·경로·주소의 실제 값은 옮기지 않는다.

#### 2.12.3 명령 목록

| ID | 명령(한 줄) | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| HC-01 | `cat /etc/os-release` | OS 이름·버전 | RHEL 8 계열이면 이 문서의 RHEL 8 항목(8.10절, 14절)을 적용 | [안전] |
| HC-02 | `uname -r` | 커널 | 4.18 계열 [인접 기록] | [안전] |
| HC-03 | `systemctl --version` | systemd 버전 | 239 계열 예상 [확인 필요]. 기록 | [안전] |
| HC-04 | `podman --version` | Podman 버전 | 4.9.4 이면 8.10절 대체 표기 | [안전] |
| HC-05 | `rpm -q podman podman-catatonit podman-plugins netavark aardvark-dns containernetworking-plugins slirp4netns passt fuse-overlayfs crun runc conmon container-selinux skopeo` | 설치 여부와 정확한 버전 | "is not installed" 는 미설치. **netavark·aardvark-dns 가 없으면 4.3절** | [안전] |
| HC-06 | `ls -l /usr/libexec/podman/quadlet /usr/lib/systemd/system-generators/podman-system-generator` | Quadlet 실행 파일·생성기 존재 | 둘 다 있으면 Quadlet 가능. 없으면 프로파일 R 의 `podman run` 서비스(17절) | [안전] |
| HC-07 | `systemctl is-enabled podman-restart.service podman-auto-update.timer podman.socket` | 부팅 시 자동 동작 | `podman-auto-update.timer` 는 `disabled` 기대(P-02) | [안전] |
| HC-08 | `stat -fc %T /sys/fs/cgroup` | cgroup 버전 | `cgroup2fs`=v2, **`tmpfs`=v1 → 프로파일 R**(2.1절) | [안전] |
| HC-09 | `podman info` | 한 번에 보는 전체 상태 | 출력이 길다. `cgroupVersion`·`networkBackend`·`ociRuntime`·`graphDriverName`·`rootless` 줄을 눈으로 찾는다. **`networkBackend: cni` 면 4.3절** | [안전] |
| HC-10 | `sysctl user.max_user_namespaces` | 사용자 네임스페이스 상한 | 0 이면 프로파일 Q 불가 | [안전] |
| HC-11 | `getenforce` | SELinux 모드 | `Enforcing` 유지(2.3절) | [안전] |
| HC-12 | `rpm -q container-selinux selinux-policy-targeted` | 정책 패키지 버전 | `container-selinux` 버전 기록(GPU 불리언 존재 여부와 연결) | [안전] |
| HC-13 | `ausearch -m avc -ts boot` | 부팅 이후 AVC 거부 | **건수만** 기준선으로 기록 | [확인: root, 다른 서비스 정보 포함 가능] |
| HC-14 | `ss -ltn` | 열린 포트 목록(CON-04 기준선) | 6443(또는 선택한 포트)이 없어야 한다 | [안전] |
| HC-15 | `ss -ltnp` | 6443·8443 을 쥔 프로세스 | 있으면 2.6절 조치. 프로세스 이름은 가려서 기록. **다른 서비스가 rootful 로 게시한 포트는 DNAT 규칙이라 `ss` 에 안 보일 수 있다** [확인 필요] → HC-19 의 PORTS 열도 본다 | [확인: root] |
| HC-16 | `firewall-cmd --list-all` | 열린 서비스·포트(기준선) | 6443 규칙의 목적 확인(2.6절) | [안전] |
| HC-17 | `semanage port -l` | SELinux 포트 타입 | 출력이 길다. 6443 이 어느 타입인지 눈으로 찾는다(5.3절) | [확인: root] |
| HC-18 | `podman network ls` | 이 호스트의 Podman 네트워크 | 다른 서비스 네트워크가 있는지. 있으면 `podman network inspect <이름>` 한 줄로 서브넷을 보고 10.89.60~62.0/24 와 겹치는지(4.1절). 이름은 가려서 기록 | [확인] |
| HC-19 | `podman ps -a` | 이미 있는 컨테이너 | **`pps-` 접두사 이름이 겹치지 않는지.** 다른 서비스 컨테이너 이름은 문서에 옮기지 않는다 | [확인] |
| HC-20 | `podman images` | 적재된 이미지 | 다른 서비스 이미지는 건드리지 않는다. 구축 전후 목록 비교용(17.7절) | [확인] |
| HC-21 | `df -hT /var/lib/containers` | rootful 저장소 디스크 | 이 설계의 이미지(vLLM 포함 시 60 GB 이상 [제안], 2.4절)가 들어가는지 | [안전] |
| HC-22 | `ls -lZ <공유 후보 인증서 폴더>` | 공유 인증서의 소유자·모드·SELinux 라벨 | 우리 컨테이너가 `:ro` 로 읽을 수 있는지(6.5절). **`chcon`·`:Z` 로 라벨을 바꾸지 않는다** | [확인] |
| HC-23 | `timedatectl` | 시간대·동기 상태 | `Asia/Seoul`, 동기 yes(2.5절) | [안전] |
| HC-24 | `chronyc tracking` | 시계 오차 | 내부 NTP 만 보여야 한다 | [안전] |
| HC-25 | `df -hT /srv` | `/srv` 디스크 | 여유 200 GB 이상 [제안] | [안전] |
| HC-26 | `free -h` | 메모리 | 32 GB 제안(2.4절) | [안전] |
| HC-27 | 2.10절의 GPU 명령 열 줄 | GPU·CDI·SELinux 라벨 | 배치 a 일 때만 | [안전] |
| HC-28 | 2.11.1절의 경로 확인 명령 다섯 줄 | 이름 해석·프록시·default 경로 | 연결을 만들지 않는다. 주소는 옮기지 않는다 | [안전]/[확인] |

**[금지] — 이 설계의 어떤 절차에서도 치지 않는다**

| 명령 | 이유 |
|---|---|
| `setenforce 0` | SELinux 를 끄고 구축하지 않는다(2.3절). 막히면 원인을 기록하고 좁은 설정부터(2.10절·8.8절) |
| `podman system prune -a`·`podman image prune -a`·`podman volume prune`·`podman container prune` | **rootful 저장소는 같은 호스트의 다른 서비스와 공유**다. 4.9.4 의 `volume prune` 은 쓰이지 않는 **이름 있는 볼륨 전부**를 지운다(R-1 §6.4). 정리는 `pps-` 로 시작하는 **이름을 직접 적어서**만 한다 |
| `podman stop -a`·`podman rm -a`·`podman rmi -a` | 다른 서비스 컨테이너·이미지를 함께 지운다(R-3 L-11 [인접 기록]) |
| `podman system reset` | 저장소 전체를 지운다. 네트워크 백엔드 전환 같은 변경 계획서 항목에서만(4.3절) |
| `sudo` 시험 호출·차단된 명령의 재시도 | 권한 상승 시도·반복은 계정 잠금 대상일 수 있다 [인접 기록] |

---

## 3. 서비스 계정 `ppsrun` 준비

> **이 절은 프로파일 Q(rootless Quadlet)의 준비다.** 2.1·2.12절 판정으로 **프로파일 R(rootful systemd + `podman run`)** 을 쓰는 호스트에서는 `ppsrun` 을 만들지 않고(3.1·3.2·3.4·3.5절 건너뜀) 17절을 따른다. 3.3절(디렉터리·SELinux 라벨 규칙)은 R 에서도 같은 경로 구성을 쓰되 **소유자와 라벨 옵션이 다르다** — 17.3절 표. 두 프로파일 모두 컨테이너 안은 비권한 UID(10001/999)로 돈다.

### 3.1 계정·그룹·subuid/subgid

```bash
# 실행 계정: root(sudo)
# 운영자 그룹과 서비스 계정. 셸은 유지한다(사용자 systemd 버스 접속에 필요). 암호 로그인은 잠근다.
groupadd --system ppsops
useradd --create-home --shell /bin/bash --comment "PPS service (rootless podman)" ppsrun
passwd -l ppsrun
usermod -aG ppsops <관리자 계정>          # 운영 담당자마다 반복

# subuid/subgid: 기존 범위(2.7절)와 겹치지 않게 65,536 이상. useradd 가 자동 배정했는지 먼저 본다.
grep ppsrun /etc/subuid /etc/subgid
# 없거나 겹치면 (예시 범위, 현장 값으로)
usermod --add-subuids 200000-265535 --add-subgids 200000-265535 ppsrun
grep ppsrun /etc/subuid /etc/subgid       # 두 파일 모두 65536 개 범위가 있어야 한다
id ppsrun                                 # UID 를 기록한다 (이하 <PPS_UID>)
```

[권고] `ppsrun` 에 SSH 키 로그인을 허용하지 않고 관리자가 `sudo` 로 접근한다(3.4절). 사내 규정상 `ppsrun` 직접 로그인이 필요하면 SSH 키만 허용한다.

### 3.2 linger (부팅 시 사용자 서비스 기동)

```bash
# 실행 계정: root(sudo)
loginctl enable-linger ppsrun
loginctl show-user ppsrun | grep -E 'Linger|State'    # Linger=yes
ls /var/lib/systemd/linger/                           # ppsrun 파일 존재
ls -ld /run/user/$(id -u ppsrun)                      # 로그인 없이도 존재
```

- 근거: 로그인 없이 부팅 시 사용자 서비스를 올리려면 `loginctl enable-linger` 가 필요하다는 것이 RHEL 가이드다(참고자료 4항, 2차 근거). Podman 4.9.4 의 `podman generate systemd` man 이 `loginctl enable-linger` 를 직접 안내한다(R-1 §3, Oracle Linux 문서도 같음) — 이전에는 Podman 공식 man 에서 직접 확인하지 못했던 부분이다. **합격은 15절 AT-21(재부팅 시험)로 확정한다.**
- 저널을 영속으로 둔다(재부팅 뒤에도 로그 열람, NFR-O-03). `ls /var/log/journal` 이 없으면:

```bash
# 실행 계정: root(sudo)
mkdir -p /var/log/journal && systemd-tmpfiles --create --prefix /var/log/journal
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nStorage=persistent\nSystemMaxUse=2G\nMaxRetentionSec=90day\nMaxFileSec=1week\n' > /etc/systemd/journald.conf.d/10-pps.conf   # 05 문서 10.3절과 같은 값 [제안]
systemctl restart systemd-journald
```

- (선택, **cgroup v2 일 때만 의미가 있다**) cgroup 자원 제한(`PodmanArgs=--memory=…`, `PidsLimit=`)이 rootless 에서 적용되려면 사용자 슬라이스에 컨트롤러가 위임되어야 한다. **cgroup v1 + rootless 에서는 4.9.4 가 자원 제한을 경고("Resource limits are not supported and ignored on cgroups V1 rootless systems")만 남기고 버리므로 이 위임 조치를 해도 소용이 없다**(R-1 §4.2 [확인: 4.9.4 소스]) — 그런 호스트는 프로파일 R 로 간다(2.1절). 위임 절차 자체는 **[확인 필요]** 참고자료가 다루지 않는다. 확인과 조치:

```bash
# 실행 계정: root(sudo)
cat /sys/fs/cgroup/user.slice/user-$(id -u ppsrun).slice/user@$(id -u ppsrun).service/cgroup.controllers
# memory pids 가 있어야 Memory=/PidsLimit= 가 동작한다. cpu 는 기본 위임에서 빠질 수 있다 → CPU 상한은 쓰지 않거나 아래로 위임
mkdir -p /etc/systemd/system/user@.service.d
printf '[Service]\nDelegate=cpu cpuset io memory pids\n' > /etc/systemd/system/user@.service.d/delegate.conf
systemctl daemon-reload      # 적용은 ppsrun 사용자 매니저 재시작(재부팅)이 필요할 수 있다
```

### 3.3 디렉터리와 권한

[확정 경로] 00 문서 3.2절의 `/srv/pps/` 하위 구성을 그대로 쓴다.

```bash
# 실행 계정: root(sudo)
install -d -o ppsrun -g ppsops -m 2750 /srv/pps
for d in app app/env app/proxy app/bin law import import/inbox import/processed import/rejected \
         logs logs/proxy logs/web logs/worker logs/monitor logs/backup backup backup/db backup/config backup/images backup/units models; do
  install -d -o ppsrun -g ppsops -m 2750 /srv/pps/$d
done
install -d -o ppsrun -g ppsrun -m 0700 /srv/pps/pgdata /srv/pps/certs     # 운영자 그룹도 읽지 못한다
install -d -o ppsrun -g ppsrun -m 0700 /srv/pps/certs/new
install -d -o ppsrun -g ppsrun -m 0700 /srv/pps/certs/trust               # 신뢰 번들(합본 CA, 6.8절). 서버 개인키와 다른 하위 폴더
chmod 2770 /srv/pps/import/inbox                                          # 반입 담당(ppsops)이 파일을 넣는다
install -d -o ppsrun -g ppsrun -m 0700 /home/ppsrun/.config/containers/systemd /home/ppsrun/.config/systemd/user
ls -ld /srv/pps /srv/pps/*
```

| 경로 | 소유 | 모드 | 이유 |
|---|---|---|---|
| `/srv/pps/pgdata` | ppsrun:ppsrun | 0700 | DB 파일. PostgreSQL 은 데이터 디렉터리가 0700/0750 이 아니면 기동을 거부한다 |
| `/srv/pps/certs` | ppsrun:ppsrun | 0700 (개인키 0600) | 개인키 보호 |
| `/srv/pps/certs/trust` | ppsrun:ppsrun | 0700 (번들 파일 0644) | 신뢰 번들. 공개 인증서뿐이지만 변조되면 TLS 검증이 무력화되므로 쓰기는 `ppsrun` 만 |
| `/srv/pps/import/inbox` | ppsrun:ppsops | 2770 | 반입 담당자가 쓰기, `pps-worker` 가 읽기 |
| 그 외 `/srv/pps/*` | ppsrun:ppsops | 2750 | 운영자는 읽기만, 쓰기는 `ppsrun` |

P-03 에 따라 `keep-id` 로 컨테이너 UID 10001 이 호스트 `ppsrun` 에 대응하므로, 위 소유자 설정만으로 컨테이너가 읽고 쓴다. 대응이 동작하는지는 8.9절 시험(`podman unshare`)에서 확인한다. (프로파일 R 은 `ppsrun` 이 없다. 컨테이너를 `--user 10001:10001` 로 돌리고 호스트 소유자를 그 UID 로 맞추며, **전용 경로에만** `:Z,U` 를 쓴다 — 17.3절.)

#### SELinux 라벨 규칙

| 대상 | Quadlet `Volume=` 옵션 | 설명 |
|---|---|---|
| 한 컨테이너만 쓰는 경로(`pgdata`, `logs/*`, `import`) | `:Z` | 비공유 라벨. 컨테이너 전용 MCS 범주가 붙는다 |
| 여러 컨테이너가 쓰는 경로(`law`: worker 쓰기·web 읽기, `models`) | `:z` | 공유 라벨 |
| 읽기 전용 설정(`app/proxy`) | `:ro,Z` 또는 `:ro,z` | |
| 인증서 폴더 `certs/`(`pps-proxy`)와 그 하위 신뢰 번들 **폴더** `certs/trust/`(`pps-worker` 만) | 둘 다 **`:ro,z`** | `:Z` 는 재귀 relabel 이라 프록시가 시작할 때마다 하위 `trust/` 의 라벨을 덮어써 워커가 번들을 읽지 못하게 된다(8.7절). 번들은 공개 인증서만 담고(6.8절) 개인키는 0600 이며 프록시에만 마운트한다 |
| **다른 서비스와 공유하는 경로**(공유 인증서 원본 등, 6.5절) | **`:ro` 만. `:z`·`:Z`·`:U` 를 붙이지 않는다** | 라벨·소유자가 바뀌면 원래 서비스가 파일을 못 읽는다(R-3 L-08·L-10 [인접 기록]) |

- **`/srv/pps` 상위(루트)나 홈 디렉터리 전체에 `:Z` 를 쓰지 않는다.** 시스템·홈 디렉터리 relabel 은 금지이고 필요하면 `label=disable` 을 쓰라는 것이 공식 문서의 경고다(참고자료 2-7). 리프 디렉터리만 마운트한다.
- `:Z` 는 컨테이너가 시작될 때마다 트리 전체를 재귀 relabel 한다. `law/` 처럼 파일이 많은 경로는 시작이 느려질 수 있으므로 `:z` 를 쓰고, 그래도 느리면 `semanage fcontext` + `restorecon` 으로 영구 라벨을 주는 대안을 검토한다 **[확인 필요: 참고자료 7항, semanage 절차는 공식 문서로 확인하지 못함]**.
- Quadlet 의 `Volume=` 이 `z/Z/U` 를 그대로 전달하는지는 문서 서술이 없으므로 **8.9절 dryrun 출력에서 `--volume ...:Z` 가 보이는지 확인**한다(참고자료 2-7, 4항 5번).

### 3.4 관리자 → `ppsrun` 실행 래퍼 (`pps-as`)

`sudo -iu ppsrun` 만으로는 사용자 systemd 버스에 접속하지 못해 `systemctl --user` 가 실패한다("Failed to connect to bus"). 아래 래퍼를 둔다. (`machinectl shell ppsrun@` 도 대안이지만 `systemd-container` 패키지가 필요하다 **[확인 필요]**.)

> **`sudo` 가 금지된 호스트(Q-28 [인접 기록])에서는 이 래퍼를 쓸 수 없다**(래퍼가 `sudo -u` 를 부른다). 그런 호스트는 프로파일 R(root 직접 로그인, 17절)로 가는 것이 자연스럽다. 프로파일 Q 를 고집한다면 대안은 `ppsrun` 으로 직접 로그인(SSH 키만 허용, 3.1절)하거나 `machinectl shell` 이며, 둘 다 호스트 정책 확인이 필요하다 [확인 필요].

```bash
# 실행 계정: root(sudo)   파일: /usr/local/bin/pps-as
cat > /usr/local/bin/pps-as <<'EOF'
#!/bin/bash
# 사용법: pps-as <명령...>   예) pps-as systemctl --user status pps-proxy
U=ppsrun
PUID=$(id -u "$U")
exec sudo -u "$U" env HOME="$(getent passwd "$U" | cut -d: -f6)" \
  XDG_RUNTIME_DIR="/run/user/$PUID" \
  DBUS_SESSION_BUS_ADDRESS="unix:path=/run/user/$PUID/bus" "$@"
EOF
chmod 0755 /usr/local/bin/pps-as
# sudoers: ppsops 그룹이 ppsrun 로만 실행하도록 제한(파일 /etc/sudoers.d/pps-as, visudo -f 로 편집)
#   %ppsops ALL=(ppsrun) NOPASSWD: ALL
pps-as systemctl --user is-system-running    # running 또는 degraded
pps-as podman info | grep -i rootless        # rootless: true
```

이 문서의 이후 명령은 `ppsrun` 계정에서 실행한다고 가정한다. 관리자 계정에서는 앞에 `pps-as` 를 붙인다.

### 3.5 rootless 저장소 위치 (홈이 작을 때)

rootless 이미지 저장소는 기본 `~/.local/share/containers/storage` 이고 `/etc/containers/storage.conf` 의 graphroot 는 무시된다. 옮기려면 사용자별 파일로 재정의한다(참고자료 8항).

```bash
# 실행 계정: ppsrun   (이미지를 적재하기 전에 한다 — 이미 적재했다면 podman system reset 이 필요하므로 계획 단계에서 결정)
install -d -m 0700 /srv/pps/containers-storage
mkdir -p ~/.config/containers
cat > ~/.config/containers/storage.conf <<'EOF'
[storage]
driver = "overlay"
graphroot = "/srv/pps/containers-storage"
EOF
podman info | grep -i graphRoot
```

(SELinux 컨텍스트와 저장소 이동 시 라벨 문제는 **[확인 필요]**. 홈 용량이 충분하면 기본 위치를 쓰는 것이 단순하다.)

### 3.6 합격 기준

| 확인 | 명령 | 기대 |
|---|---|---|
| 계정 | `id ppsrun` | 일반 UID(1000 이상), 그룹 ppsrun |
| subuid | `grep ppsrun /etc/subuid /etc/subgid` | 65,536 이상 |
| linger | `loginctl show-user ppsrun -p Linger` | `Linger=yes` |
| 사용자 버스 | `pps-as systemctl --user is-system-running` | running/degraded |
| rootless | `pps-as podman info \| grep -i 'rootless:'` | `true` |
| 권한 | `ls -ld /srv/pps/pgdata /srv/pps/certs` | `drwx------ ppsrun ppsrun` |

---

## 4. 네트워크

[확정 규약] 00 문서 3.2절의 구성을 그대로 따른다. 이 절은 구현(Quadlet `.network`), 이름 해석, 대역, 그리고 **대상 서버에서 확인해야 하는 동작**(검증 절차)을 정한다.

### 4.1 구성

| 네트워크 | 종류 | 붙는 컨테이너 | 대역 | 목적 |
|---|---|---|---|---|
| `pps-front` | 일반 사용자 정의 bridge | `pps-proxy`, `pps-web` | 10.89.60.0/24 (예시) | 호스트 6443 게시 경로, 프록시 ↔ 웹 |
| `pps-back` | `Internal=true` | `pps-web`, `pps-worker`, `pps-db`, `pps-llm` | 10.89.61.0/24 (예시) | DB·배치·LLM(배치 a)·`LawGateway` 내부 HTTP(worker 8081). 호스트 밖으로 나가는 경로 없음 |
| `pps-egress` | 일반 bridge, **기본 세트**(ADR-16, 개정 2026-12-16) | **`pps-worker` 만** | 10.89.62.0/24 [제안: 00 문서에 대역 없음] | 법제처 Open API 호출(`LAW_API_MODE` 가 `hybrid`·`direct` 일 때)과 기존 vLLM 호스트(배치 b)를 부르는 **유일한 외부 출구**. 호스트 방화벽 허용 목록과 짝(4.6절) |

```mermaid
flowchart LR
  subgraph F["pps-front (일반 bridge)"]
    proxy["pps-proxy"]
    web["pps-web"]
  end
  subgraph B["pps-back (Internal=true)"]
    web2["pps-web (같은 컨테이너)"]
    db["pps-db"]
    worker["pps-worker :8081"]
    llm["pps-llm (선택, 배치 a)"]
  end
  subgraph E["pps-egress (일반 bridge, 기본 세트)"]
    worker2["pps-worker (같은 컨테이너)"]
  end
  proxy --> web
  web2 --> db
  web2 -->|"HTTP 8081 LawGateway"| worker
  worker --> db
  worker --> llm
  worker2 -.->|"허용 목록만 (ADR-16)"| law["법제처 Open API 경로 (직접·프록시·게이트웨이)"]
  worker2 -.->|"허용 대상 하나"| ext["기존 vLLM 호스트 (선택, 배치 b)"]
```

연결 규칙(ADR-16): `pps-proxy` 는 `pps-front` 에만, `pps-db` 는 `pps-back` 에만, `pps-web` 은 `pps-front`+`pps-back`, **`pps-worker` 는 `pps-back` + `pps-egress`**, `pps-llm` 은 `pps-back` 에만 붙인다. **`pps-web`·`pps-proxy`·`pps-db` 는 `pps-egress` 에 붙이지 않는다** — 호스트 밖으로 나가는 호출이 `pps-worker` 어댑터 한 곳에 모이므로 통제·감사(NFR-S-09)와 방화벽 허용 목록이 한 곳에서 끝난다. 웹이 법제처 데이터가 필요하면 `LAW_GATEWAY_URL=http://pps-worker:8081` 로 worker 를 거친다. 대역은 예시이므로 **사내 대역과 겹치지 않는지 확인**한다. 프로파일 R 에서는 네트워크를 `.network` 유닛이 아니라 멱등 생성 스크립트로 만든다(17.4절). 이름·대역·`Internal` 여부는 같다.

```bash
# 실행 계정: root(sudo) 또는 ppsrun — 사내 라우팅 대역과 충돌 확인
ip -4 route | grep -E '10\.89\.(60|61|62)\.' || echo "겹침 없음"
ip -4 addr | grep -E 'inet 10\.89\.' || echo "호스트 인터페이스 겹침 없음"
# 겹치면 Subnet 값을 바꾸고(예: 10.<다른 값>.60.0/24) 00 문서 3.2절의 예시 대역 개정을 요청한다
```

### 4.2 Quadlet 네트워크 유닛

파일 위치: `/home/ppsrun/.config/containers/systemd/` (유닛 전체 세트는 8절).

```ini
# pps-front.network
[Unit]
Description=PPS front network (pps-proxy and pps-web)

[Network]
NetworkName=pps-front
Subnet=10.89.60.0/24
Gateway=10.89.60.1
```

```ini
# pps-back.network
[Unit]
Description=PPS back network (internal, no route to outside)

[Network]
NetworkName=pps-back
Internal=true
Subnet=10.89.61.0/24
```

```ini
# pps-egress.network
# 기본 세트(ADR-16): pps-worker 만 붙는다. 법제처·LLM 호출의 유일한 외부 출구이며 호스트 방화벽 허용 목록(4.6절)과 짝이다.
[Unit]
Description=PPS egress network (pps-worker to allowed external hosts)

[Network]
NetworkName=pps-egress
Subnet=10.89.62.0/24
Gateway=10.89.62.1
```

- 확인된 키: `NetworkName=`, `Internal=`(참고자료 3항, 3-1). `Subnet=`·`Gateway=`·`Internal=` 는 **4.4.0 man 부터**, `NetworkName=` 은 **4.7.0 부터** 있다 — **4.9 에서 모두 사용할 수 있다**(R-1 §2 [확인: 4.9.4 man·소스]). 개발 PC 의 Podman 6.2.1 dryrun 에서는 `podman network create --subnet … --gateway …` 로 변환됨을 확인했다(8.9절). **키를 모르면 유닛이 생성되지 않으므로**(4.9.4 의 dryrun 메시지: `unsupported key '<키>' in group '<그룹>'`) 그 경우 `Subnet=`·`Gateway=` 줄을 빼고 Podman 이 배정한 대역을 `podman network inspect pps-front` 로 기록해 4.1절 표와 방화벽 규칙에 반영한다.
- 생성되는 서비스 이름은 `pps-front-network.service`, `pps-back-network.service`, `pps-egress-network.service` 다(참고자료 2-4: `x.network` → `x-network.service`). `.container` 의 `Network=pps-front.network` 줄이 의존성을 자동 생성한다(참고자료 2항). `pps-egress.network` 는 **기본 세트**이므로 `pps-worker.container`(8.6절)가 이 네트워크를 **기본으로** 붙인다. 법제처를 쓰지 않고(`LAW_API_MODE=import`) LLM 도 같은 호스트일 때만 이 유닛과 `pps-worker` 의 두 번째 `Network=` 줄을 뺄 수 있다(4.7절).
- **`Internal=true`(`pps-back`) + 네트워크 백엔드가 CNI 이면 DNS 가 꺼진다.** 4.3절의 조건과 해결 후보를 먼저 본다.

### 4.3 이름 해석

- **전제: 네트워크 백엔드가 netavark(+aardvark-dns)일 때.** 사용자 정의 네트워크는 DNS(aardvark-dns)가 기본 활성이고 컨테이너 이름이 항상 등록된다(참고자료 3항). 컨테이너 이름은 `ContainerName=` 으로 고정한다(미지정이면 `systemd-%N`: 참고자료 2-2). **RHEL 8 의 podman 패키지는 CNI 를 필수로, netavark 를 선택으로 두므로 이 서버가 CNI 일 수 있다**(2.2절, R-1 §4.4). 백엔드는 2.12절 HC-09 의 `podman info` 에서 `networkBackend` 줄로 확인한다.
- 접속 주소: 프록시 → `pps-web:8080`, 웹·배치 → `pps-db:5432`, **웹 → `pps-worker:8081`(LawGateway)**, 배치 → `pps-llm:8000`(배치 a). IP 를 설정에 쓰지 않는다.
- `Internal=true` 네트워크의 aardvark-dns 는 컨테이너 이름만 해석하고 나머지는 NXDOMAIN 이다(참고자료 3항). 따라서 `pps-back` 에서는 외부 이름 해석도 되지 않는다(의도된 동작). **이것은 netavark 일 때만 맞다.** `pps-worker` 의 외부 이름 해석은 `pps-egress`(Internal 아님)쪽으로 한다(4.7절).
- **백엔드가 CNI 이면**: man(4.9.4) `podman network create --internal` 은 "CNI 백엔드에서는 DNS 가 자동으로 비활성"이라 적는다(R-1 §4.4 [확인: 4.9.4 man]). 그러면 `pps-back` 에서 `pps-web`·`pps-worker` 가 `pps-db` 를 이름으로 찾지 못한다. 해결 후보는 아래 네 가지이고 **모두 서버 실측이 필요하다 [확인 필요]**:

| # | 후보 | 내용 | 비용·위험 |
|---|---|---|---|
| 1 | 호스트 백엔드를 netavark 로 전환 | `containers.conf` 의 `[network] network_backend = "netavark"` + `netavark`·`aardvark-dns` 설치 | Red Hat 문서(2차)는 전환 시 **저장소 초기화(`podman system reset`)와 재부팅**이 필요하다고 안내한다. **같은 호스트의 다른 서비스 컨테이너·이미지가 지워진다.** 변경 계획서·명시 승인 없이는 하지 않는다. 문서 본문은 열람하지 못했다 |
| 2 | `pps-back` 에서 `Internal=true` 를 뺀다(DNS 유지) | 일반 bridge 로 두고 **호스트 방화벽으로 아웃바운드를 막는다**(4.6절의 방식 A·B 와 같은 원리, 프로파일 R 은 FORWARD 체인) | 격리가 `Internal` 이 아니라 방화벽 규칙에 달린다 → V-NET-03·AT-17 의 판정 기준이 "default 경로 없음"에서 "방화벽 drop 카운터 증가"로 바뀐다 |
| 3 | 고정 IP + `--add-host` | `PodmanArgs=--ip=<고정 IP>`(`pps-db`)와 소비자 유닛의 `PodmanArgs=--add-host=pps-db:<고정 IP>`. `AddHost=` 키는 5.3.0+ 라 4.9 에서 쓸 수 없다 | 이름-IP 표를 손으로 유지한다. IP 를 설정에 쓰지 않는다는 원칙의 예외가 된다 |
| 4 | rootful Pod | 프로파일 R 에서 `podman pod create` 로 db·web 을 한 Pod 에 두고 localhost 로 연결 | 유닛 형태가 크게 달라진다. 이 문서는 다루지 않는다(17절 범위 밖) |

어느 후보를 택했는지, 택하지 못해 어떤 잔여 위험이 남는지를 점검 기록표(2.9절)와 05 의 위험 목록에 남긴다.
- `pps-proxy` 는 `pps-back` 에 붙지 않으므로 `pps-db`·`pps-worker` 이름을 해석하지 못한다. 이것이 네트워크 분리의 1차 시험이다(V-NET-02).
- 컨테이너 재기동 시 IP 가 바뀔 수 있다. nginx 는 기본으로 시작 시 한 번만 이름을 해석하므로 7.5절 설정은 `resolver` + 변수 `proxy_pass` 로 다시 해석하게 했다. resolver 주소는 `pps-front` 의 aardvark-dns 주소(보통 게이트웨이 `10.89.60.1`)이며, 실제 값은 `podman exec pps-proxy cat /etc/resolv.conf` 로 확인한다 **[확인 필요]**.

### 4.4 게시 포트를 쥔 `pps-proxy` 는 Internal 이 아닌 `pps-front` 에만 붙인다

**결정**: `pps-proxy` 를 `pps-front` 에만 붙이고, `pps-front` 에는 `Internal=true` 를 쓰지 않는다 (00 문서 3.2절).

이유:
1. 참고자료 2-3: "internal 네트워크의 컨테이너는 포트 게시 경로가 어떻게 동작하는지(프록시가 internal 과 일반 네트워크 둘 다 붙는 경우) 대상 서버에서 확인해야 한다." 문서만으로 보장되지 않는 동작에 6443 서비스의 생사를 걸지 않는다.
2. `--internal` 은 해당 브리지의 IP 포워딩을 끄고 기본 경로를 넣지 않는다(참고자료 3항). 게시 경로가 어떤 방식으로 동작하든 가장 안전한 구성은 "게시 포트를 쥔 컨테이너가 일반 bridge 에만 있는 것"이다.
3. 대신 외부로 나가는 경로가 필요 없는 `pps-db`·`pps-worker`·`pps-llm` 은 `Internal` 네트워크에 가둔다. 침해되어도 데이터가 호스트 밖으로 나가지 못한다.

대안: 프록시를 `pps-back` 에도 붙이면 `pps-web` 을 `pps-front` 에서 뺄 수 있으나 게시 경로 동작이 미확인이므로 채택하지 않는다.

### 4.5 대상 서버 검증 절차 (V-NET)

컨테이너를 기동한 뒤(8절) 수행한다. 모두 통과해야 15절 AT-17~AT-20 으로 넘어간다. 점검용 임시 컨테이너는 worker 이미지를 쓰며 `--entrypoint` 로 셸을 연다. 이미지에 `getent`, `ip`, `bash` 가 있어야 하므로 7.4절 Containerfile 에 `iproute2`, `curl` 를 포함시킨다.

| ID | 시험 | 명령(ppsrun) | 기대 결과 |
|---|---|---|---|
| V-NET-01 | web 이 DB 이름을 해석 | `podman exec pps-web getent hosts pps-db` | `10.89.61.x pps-db` |
| V-NET-02 | proxy 가 DB 이름을 해석하지 못함 | `podman exec pps-proxy getent hosts pps-db; echo rc=$?` | 출력 없음, `rc=2` |
| V-NET-03 | `pps-back` 에 외부 경로 없음 | `podman run --rm --network pps-back --entrypoint /bin/bash localhost/pps/worker:<태그> -c 'ip route; timeout 3 bash -c "</dev/tcp/<외부 IP>/443"; echo rc=$?'` | default 경로 없음, `rc` 가 0 이 아님 |
| V-NET-04 | web 의 이중 연결과 기본 경로 | `podman exec pps-web ip -4 -o addr; podman exec pps-web ip route` | 인터페이스 2개(10.89.60.x, 10.89.61.x), default 는 `pps-front` 쪽 또는 없음 [확인 필요: 기본 경로가 어느 쪽인지는 참고자료에 없음. 기록하고 4.6절 규칙에 반영] |
| V-NET-05 | 게시 경로 동작 | 클라이언트 PC: `curl --cacert <ca.pem> -sS -o /dev/null -w '%{http_code}\n' https://<호스트 FQDN>:6443/pps-industry/auth/login.do` | `200` |
| V-NET-06 | DB·웹·worker·LLM 이 호스트에 게시되지 않음 | `ss -ltnp \| grep -E ':(5432\|8080\|8081\|8000\|8443)\b'` | 출력 없음. `ss -ltnp` 에서 이 서비스의 리슨은 6443(또는 선택한 포트) 하나 |
| V-NET-07 | worker → LLM(같은 호스트 `pps-llm` 을 쓰는 경우) | `podman exec pps-worker curl -fsS --max-time 5 http://pps-llm:8000/health` | 성공(경로는 LLM 이미지의 헬스 경로로 바꾼다) |
| V-NET-08 | web 재기동 후 proxy 가 새 IP 로 연결 | `systemctl --user restart pps-web` 뒤 30초 이내 `curl` 6443 | 200 (프록시 재시작 없이). 실패 시 `Requires=` 전파로 프록시가 같이 재시작되는지 확인 |
| V-NET-09 | 대역 정합 | `podman network inspect pps-front pps-back \| grep -Ei 'subnet\|internal\|gateway'` | 4.1절 표와 같음, `pps-back` 은 `"internal": true` |
| V-NET-10 | pps-front 아웃바운드 거부 | 4.6절 | 허용 목록 밖은 차단되고 카운터가 증가 |
| V-NET-11 | worker 의 이름 해석과 허용 대상 연결 | `podman exec pps-worker getent hosts <허용 대상 이름>`; `podman exec pps-worker bash -c 'timeout 5 bash -c "</dev/tcp/<허용 대상 이름>/<포트>"; echo rc=$?'`; 같은 형식으로 허용 목록에 **없는** `<내부 IP>` 시도; `podman exec pps-worker ip route` | 이름이 해석됨(내부 DNS 또는 `--add-host`). 허용 대상은 `rc=0`, 목록 밖은 `rc` 가 0 이 아니고 방화벽 drop 카운터 증가. default 경로는 `pps-egress` 쪽 [확인 필요: 기록하고 4.6절 규칙에 반영]. **허용 경로가 아직 없으면 이 시험은 건너뛰고 기록한다(2.11절)** |
| V-NET-12 | **`pps-web` 에는 외부 경로가 없다(ADR-16)** | `podman exec pps-web ip -4 -o addr`; `podman exec pps-web bash -c 'timeout 3 bash -c "</dev/tcp/<허용 대상 이름>/<포트>"; echo rc=$?'` | 인터페이스에 `pps-egress` 대역(10.89.62.x)이 **없다**. 연결 시도는 방식 A·방식 R(출발지 대역으로 구분)에서 `rc` ≠ 0. **4.6절 방식 B(UID 기반)는 컨테이너를 구분하지 못해 `rc=0` 일 수 있다** — 그 경우 잔여 위험으로 기록하고 05 에 올린다. `pps-web.env` 에 `LAW_API_*` 키가 없음도 7.3절 점검으로 확인 |
| V-NET-13 | `pps-web` → `pps-worker:8081`(LawGateway) | `podman exec pps-web bash -c 'timeout 3 bash -c "</dev/tcp/pps-worker/8081"; echo rc=$?'`; `podman exec pps-proxy getent hosts pps-worker; echo rc=$?` | 웹은 `rc=0`. 프록시는 출력 없음·`rc=2`(`pps-back` 에 없음, V-NET-02 와 같은 원리). 헬스 응답 모양은 `<LawGateway 헬스 경로>` [확인 필요: 04 와 맞춘다] |
| V-NET-14 | 8081 이 호스트에 게시되지 않음 | 호스트: `ss -ltnp`(8081 리슨 없음), `bash -c '</dev/tcp/127.0.0.1/8081'` | 연결 실패. (`pps-proxy` 컨테이너 **안**의 `127.0.0.1:8081` 헬스 리스너는 다른 컨테이너의 다른 용도이며 호스트에서는 보이지 않는다) |

손으로 치는 호스트(2.12절)에서는 위 표의 파이프(`\|`)·`grep`·`;` 연결을 한 줄씩 나누어 치고, `ss -ltnp` 전체 출력에서 해당 포트를 눈으로 찾는다. V-NET-05 의 `6443` 은 기본값이다(포트를 바꿨으면 5.7절).

V-NET-05 가 실패하고 나머지는 통과하는 경우의 원인 후보는 5.2~5.3절(방화벽, SELinux)이다. 클라이언트에서 6443 이 안 닿는데 호스트 안 `ss -ltnp` 에 리슨이 있으면 **앞단 장비가 6443 을 전달하지 않는 것**일 수 있다(2.6절 마지막 행).

### 4.6 `pps-front` 의 아웃바운드 기본 거부와 `pps-egress` 허용 목록 (호스트 방화벽)

목적: ① 침해된 `pps-proxy`·`pps-web` 이 호스트 밖으로 연결하지 못하게 한다(NFR-S-05). ② `pps-egress` 로 나가는 `pps-worker` 의 호출을 **허용 목록**(법제처 허용 경로·LLM 호스트)으로 한정한다(NFR-S-09, ADR-16). **rootless Podman 의 컨테이너 아웃바운드를 호스트 방화벽으로 제어하는 공식 절차는 참고자료에서 확인하지 못했다. [확인 필요]** 아래는 후보 방식과 검증 절차이며, 현장에서 **검증을 통과한 방식 하나를 채택**하고 AT-19 로 확정한다.

> **방화벽 변경 절차(R-3 L-13 [인접 기록])**: 이 절의 규칙은 서버 담당자가 **직접 입력하는 내용**이 아니라 **요청서에 붙일 내용**이다. 요청서 → 승인 → 담당자가 입력 순서로 간다. 요청서에는 **출발지 대역**(서비스 호스트, 프로파일 R 이면 `pps-egress` 대역), 대상 `<내부-IP>`:포트, 프로토콜, 용도, 기간, 담당자를 적는다. 출발지 대역이 없으면 승인되지 않는다. 승인 번호는 기록표(2.9절)에 남긴다.

배경(동작 원리 [추정]): rootless 컨테이너의 bridge 는 `ppsrun` 의 사용자 네임스페이스 안 네트워크 네임스페이스에 있고, 호스트 밖으로 나가는 패킷은 `pasta`(5.x 이상) 프로세스가 `ppsrun` 소유 소켓으로 내보낸다(참고자료 3항: rootless 기본 pasta). 따라서 호스트에서는 **"UID 가 `ppsrun` 인 프로세스가 만든 아웃바운드 연결"**로 보일 가능성이 높다. 같은 이유로 `FORWARD` 체인이 아니라 `OUTPUT` 체인을 보게 된다.

| 방식 | 내용 | 장점 | 한계 |
|---|---|---|---|
| **A. 앞단 네트워크 방화벽(권고 1순위)** | 서비스 호스트의 아웃바운드를 NTP·DNS·내부 CA/레지스트리·**법제처 허용 경로**·(선택)LLM 호스트만 허용하도록 네트워크 장비·보안 그룹에서 제한 | 호스트 침해와 무관하게 동작. 컨테이너·호스트 모두 보호 | 인프라 부서 요청 필요. 4.1절 대역은 호스트 NAT 뒤라 출발지는 호스트 IP 하나(컨테이너 종류를 구분하지 못한다) |
| **B. 호스트 nftables, UID 기반 `output` 규칙**(프로파일 Q) | `meta skuid` 로 `ppsrun` 소유 연결만 허용 목록에 한정 | 호스트에서 독립 시행 | 컨테이너별 구분 불가(모든 컨테이너가 같은 UID). `pps-egress` 로 허용한 대상은 `pps-web` 도 이론상 닿는다(포트로 한정) → V-NET-12 의 잔여 위험. pasta·slirp4netns 의 소켓 UID 가 기대대로인지 검증 필요(4.9 는 `slirp4netns`) |
| C. rootless netns 안의 nft 규칙 | `podman unshare --rootless-netns` 로 들어가 `pps-front` 출발 트래픽 차단 | 컨테이너 대역으로 구분 가능 | 네임스페이스가 재생성될 때마다 규칙을 다시 넣는 장치 필요, 참고자료 미확인. **채택하지 않는다** |
| **R. 호스트 nftables, 출발지 대역 기반 `forward` 규칙**(프로파일 R) | rootful 컨테이너의 브리지는 호스트 네트워크 네임스페이스에 있어 컨테이너 출발 트래픽이 `FORWARD` 체인을 지난다 [추정, 확인 필요]. `pps-front`·`pps-back`·`pps-egress` 의 **출발지 대역으로 컨테이너 종류를 구분**해 `pps-egress` 대역만 허용 목록으로 내보낸다 | 컨테이너 종류별 구분 가능(`pps-web` 은 허용 대상에 닿지 못한다). 방식 B 의 한계가 없다 | firewalld·netavark 가 만드는 `FORWARD` 규칙과의 공존·우선순위는 [확인 필요]. 같은 호스트의 다른 서비스 트래픽을 건드리지 않도록 **우리 대역(10.89.60~62.0/24)만** 매치한다 |

방식 B 예시(`root` 소유, 허용 목록은 현장 값):

```bash
# 실행 계정: root(sudo)   파일: /etc/nftables/pps-egress.nft
cat > /etc/nftables/pps-egress.nft <<'EOF'
# ppsrun 이 만드는 아웃바운드 연결을 허용 목록으로 제한한다. 다른 UID(시스템, 다른 서비스)는 영향 없음.
table inet pps_egress {
  set allowed_dst {
    type ipv4_addr
    flags interval
    elements = { <내부 DNS IP>, <내부 레지스트리 IP>, <내부 CA/CRL 서버 IP> }
  }
  # LDAPS(02 F-06): pps-web 은 pps-front 에 있으므로 pps-egress 가 아니라 여기서 허용한다(LDAP 을 쓸 때만).
  # chain 안에 한 줄 추가: ip daddr <LDAP 서버 IP> tcp dport 636 accept
  chain output {
    type filter hook output priority filter; policy accept;
    meta skuid != <PPS_UID> return
    oifname "lo" accept
    ct state established,related accept
    ip daddr @allowed_dst accept
    # pps-egress 는 기본 세트다. 승인된 법제처 허용 경로(직접이면 법제처 주소, 프록시·게이트웨이면 그 주소)의 주소:포트를 한 줄씩 추가한다
    ip daddr <법제처 허용 경로 IP> tcp dport 443 accept     # 05 AL-01(조회)
    # 첨부 내려받기(05 AL-02)는 AL-01 과 호스트·경로가 달라 별도 허용 항목이다. 서면 승인이 난 경우에만 아래 줄의 주석을 풀고, 호스트와 경로 둘 다 요청서에 적는다
    # ip daddr <법제처 첨부 경로 IP> tcp dport 443 accept   # 05 AL-02(첨부, 승인 후)
    # 배치 b(기존 vLLM 호스트)를 쓰는 경우에만 한 줄 추가: 주소:포트 하나
    # ip daddr <LLM 호스트 IP> tcp dport <LLM 포트> accept   # 05 AL-03(배치 b)
    counter log prefix "pps-egress-deny: " drop
  }
}
EOF
nft -c -f /etc/nftables/pps-egress.nft && echo "문법 OK"
```

적용·유지(방화벽 서비스와 공존 여부는 **[확인 필요]**: RHEL 9 firewalld 는 nftables 백엔드이며 별도 테이블 `inet pps_egress` 를 만들어도 firewalld 가 지우지 않는지 시험으로 확인한다):

```bash
# 실행 계정: root(sudo)   파일: /etc/systemd/system/pps-egress-nft.service
cat > /etc/systemd/system/pps-egress-nft.service <<'EOF'
[Unit]
Description=PPS egress filter for ppsrun
After=network-pre.target firewalld.service
Before=network.target

[Service]
Type=oneshot
RemainAfterExit=yes
ExecStart=/usr/sbin/nft -f /etc/nftables/pps-egress.nft
ExecStop=/usr/sbin/nft delete table inet pps_egress

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload && systemctl enable --now pps-egress-nft.service
nft list table inet pps_egress
```

검증(V-NET-10, AT-19):

```bash
# 실행 계정: ppsrun   — 허용 목록 밖의 내부 주소로 연결 시도(실제 서비스가 없는 주소여도 된다)
podman exec pps-web bash -c 'timeout 3 bash -c "</dev/tcp/<허용 목록에 없는 내부 IP>/443"; echo rc=$?'    # rc != 0
# 실행 계정: root(sudo)
nft list chain inet pps_egress output | grep counter   # drop 카운터 증가 확인
journalctl -k --since "5 min ago" | grep pps-egress-deny
# 같은 시각 6443 접속은 정상(응답 패킷이 established 로 통과)
```

**검증이 실패하는 경우**(차단되지 않거나, 6443 응답까지 막히는 경우)의 처리: 방식 B 를 채택하지 않고 방식 A 를 인프라 부서에 요청한다. 그동안의 잔여 위험(침해된 컨테이너의 외부 연결 가능)을 기록하고 05 문서의 위험 목록에 올린다. `pps-front` 의 두 컨테이너는 외부 연결이 필요한 기능이 없으므로(프록시·웹), 앱 설정에서 외부 URL·프록시 설정이 없음을 7.3절 점검으로 확인한다.

**프로파일 R 의 방식 R 예시**(`root` 소유, 요청서 승인 뒤 담당자가 입력. 허용 목록은 현장 값). 위 방식 B 와 같은 모양의 서비스(`pps-egress-nft.service`)에서 `ExecStart`·`ExecStop` 의 파일명·테이블 이름만 바꿔 쓴다. **문법 검사(`nft -c`)만 통과해도 동작을 보장하지 않는다 — V-NET-10~12 로 확정한다.**

```bash
# 실행 계정: root   파일: /etc/nftables/pps-egress-r.nft   (프로파일 R 전용, 서비스 간 영향이 없도록 우리 대역만 매치)
cat > /etc/nftables/pps-egress-r.nft <<'EOF'
# 컨테이너 대역에서 호스트 밖으로 나가는(forward) 연결을 출발지 대역별로 제한한다. 다른 서비스의 트래픽은 대역이 달라 영향 없음.
table inet pps_egress_r {
  set allowed_worker {
    type ipv4_addr
    flags interval
    elements = { <법제처 허용 경로 IP>, <LLM 호스트 IP> }
  }
  set allowed_front {
    type ipv4_addr
    flags interval
    elements = { <내부 CA/CRL 서버 IP> }
  }
  chain forward {
    type filter hook forward priority filter; policy accept;
    ct state established,related accept
    ip saddr 10.89.62.0/24 ip daddr @allowed_worker tcp dport { 443, <LLM 포트> } accept
    ip saddr 10.89.62.0/24 counter log prefix "pps-egress-deny: " drop
    ip saddr 10.89.60.0/24 ip daddr @allowed_front accept
    ip saddr 10.89.60.0/24 counter log prefix "pps-egress-deny: " drop
    ip saddr 10.89.61.0/24 counter log prefix "pps-egress-deny: " drop
  }
}
EOF
nft -c -f /etc/nftables/pps-egress-r.nft && echo "문법 OK"
```

- 위 파일의 `pps-front`(10.89.60.0/24) 쪽 허용 목록에서 LDAP(`pps-web` → 636)이 필요하면 `ip daddr <LDAP 서버 IP> tcp dport 636 accept` 한 줄을 `10.89.60.0/24` drop 앞에 추가한다.
- **DNS 이름 해석은 이 규칙에 걸리지 않는다** — 컨테이너의 DNS 질의는 브리지의 aardvark-dns(호스트 입력 체인)로 가고, 상위 DNS 로의 전달은 호스트가 한다(`OUTPUT` 체인). 그래서 4.7절의 이름 해석은 별도 허용이 필요 없지만, 호스트가 쓰는 상위 DNS 는 2.8절 기준으로 **내부 DNS 만** 가리켜야 한다.
- 프록시 경유(`LAW_API_PROXY_URL`)이면 `allowed_worker` 에는 **프록시 주소:포트**를 넣고 법제처 주소는 넣지 않는다.

**요청서에 넣을 허용 대상 표**:

| 대상 | 출발지 | 포트 | 용도 | 상태 |
|---|---|---|---|---|
| 법제처 Open API 의 허용 경로(직접이면 법제처 주소, 프록시·게이트웨이면 그 주소) | 서비스 호스트 `pps-egress` 대역(Q: 서비스 호스트 한 주소) | 443 또는 확인된 값 | `LawGateway` 호출(`pps-worker` 만) | **[확인 필요] Q-26** — 경로·포트·주소가 확정돼야 요청서가 완성된다 |
| 기존 vLLM 호스트 `<내부-IP>` | 같음 | `<LLM 포트>` | LLM 호출(배치 b, `pps-worker` 만) | Q-27 에서 배치 b 일 때만 |
| 내부 DNS `<내부-IP>` | 서비스 호스트 | 53 | 이름 해석 | 2.8절 |
| 사내 LDAP `<내부-IP>` | 서비스 호스트(`pps-web`) | 636 | 02 F-06 인증 | Q-06, 쓸 때만 |
| NTP·내부 CA/CRL·내부 레지스트리 | 서비스 호스트 | 123·80/443 | 시간·인증서 검증·이미지 | 2.5절 |

법제처 호스트의 주소는 바뀔 수 있다. 직접 허용으로 가면 이름 → IP 해석 결과가 바뀔 때 허용 목록이 어긋나므로 **담당자와 갱신 절차를 정한다** [확인 필요]. 프록시·게이트웨이 경유는 주소가 고정되어 운영이 단순하다 [추정].

DNS 주의: 컨테이너가 외부 이름을 조회하면 aardvark-dns 가 호스트의 상위 DNS 로 전달할 수 있다(`pps-front` 는 Internal 이 아님). 방식 B 의 허용 목록에는 내부 DNS 만 넣어, 터널링 등 외부 조회를 막는다.

### 4.7 `pps-egress` 의 사용 방법과 설정 (기본 세트, ADR-16)

`pps-egress` 는 **기본 세트**다(2026-12-16 개정: 종전의 조건부 생성 방침을 폐기). 붙는 컨테이너는 `pps-worker` 하나이고, 어떤 대상으로 나갈지는 **환경 파일의 설정 키**와 **호스트 방화벽 허용 목록**(4.6절)이 정한다. 키 이름은 00 §3.4 를 따른다.

| 경우 | 설정 | 호스트 방화벽 |
|---|---|---|
| **법제처 Open API 호출**(`LAW_API_MODE` = `hybrid`(기본)·`direct`, ADR-04 개정) | `pps-worker.env`: `LAW_API_MODE`, `LAW_API_BASE_URL`(허용 경로의 기본 주소), 프록시 경유면 `LAW_API_PROXY_URL`, 사설 CA 면 `LAW_API_CA_BUNDLE`(6.8절), `LAW_API_TIMEOUT_MS`(10000 [제안]), `LAW_API_RATE_PER_MIN`(30 [제안]), `LAW_API_DAILY_CAP`·`LAW_API_MAX_BYTES`·`LAW_API_CONCURRENCY`(한도 키, 00 §3.4 와 04 §3.3.11), `LAW_API_CACHE_TTL_LIST_S`·`LAW_API_CACHE_TTL_TEXT_S`. **OC 인증값은 환경 파일이 아니라 시크릿 `pps_law_oc`**(9절) | 4.6절 요청서의 허용 경로 주소:포트(Q-26 [확인 필요]) |
| **기존 vLLM 호스트 호출**(배치 b, Q-27) | `LLM_ENABLED=true`, `LLM_BASE_URL=https://<내부-IP 또는 이름>:<포트>/v1`, `LLM_MODEL`, 사설 CA 면 `LLM_CA_BUNDLE`, 키는 시크릿 `pps_llm_key`(선택). 나머지 `LLM_*` 는 8.6절 | 그 주소:포트 **하나만** |
| 같은 호스트 `pps-llm`(배치 a) | `LLM_BASE_URL=http://pps-llm:8000/v1`. `pps-back` 안에서 끝나므로 `pps-egress` 를 거치지 않는다 | 규칙 불필요 |
| 사내 LDAP/AD 인증(Q-06, 02 F-06) | `pps-egress` 를 **쓰지 않는다**. `pps-web` 이 이미 `pps-front` 에 있으므로 `PPS_LDAP_URL=ldaps://<LDAP 서버>:636` 만 지정 | `<LDAP 서버 IP>` 의 636/tcp 한 줄 허용(4.6절 방식 A·B·R). 내부 CA 루트가 이미지·JVM 신뢰 저장소에 있어야 한다(7.4절) |
| 법제처를 쓰지 않고(`LAW_API_MODE=import`) LLM 도 같은 호스트이거나 쓰지 않는 경우 | `pps-egress.network` 와 `pps-worker.container` 의 두 번째 `Network=` 줄을 **뺄 수 있다**. 빼도 이 유닛 파일을 남겨 두면 모드를 바꿀 때 편하다 | 규칙 불필요 |

**이름 해석(외부 이름)**: `pps-worker` 는 `pps-back`(Internal)과 `pps-egress` 두 네트워크에 붙는다. 외부 이름은 내부 DNS 가 풀 수 있어야 한다. 풀지 못하면 `PodmanArgs=--add-host=<이름>:<내부-IP>`(4.9 호환, `AddHost=` 키는 5.3.0+)로 고정한다. **두 네트워크의 DNS 응답이 겹칠 때(내부 네트워크의 DNS 가 외부 이름에 "없음"을 먼저 돌려주는 경우)의 순서는 확인하지 못했다 [확인 필요: V-NET-11 에서 `getent hosts <허용 대상 이름>` 으로 실측].** 실패하면 `--add-host` 고정이 가장 확실한 우회다.

**프록시 경유**: `LAW_API_PROXY_URL=http://<프록시 내부-IP>:<포트>` 를 쓰면 어댑터가 그 프록시로만 나간다. **컨테이너 전역 `HTTPS_PROXY` 는 쓰지 않는 것을 권한다** — 내부 호출(`pps-db`·`pps-llm`·`pps-worker`)이 프록시로 새기 때문이다. 쓸 수밖에 없으면 `NO_PROXY=pps-db,pps-llm,pps-worker,pps-web,localhost,127.0.0.1` 을 함께 둔다. 프록시가 TLS 를 가로채 사내 CA 로 재서명하면 그 CA 를 신뢰 번들에 합친다(6.8절).

주의: `Internal=true` 네트워크는 호스트 밖으로 나갈 수 없으므로, 별도 호스트의 LLM·법제처는 `pps-back` 만으로 닿지 않는다(00 문서 3.2절). 개발 PC 의 LLM 시험은 13절.

---

## 5. 6443 게시 (기본값, 변경 가능)

> **6443 은 바뀔 수 있는 기본값이다**(ADR-14, NFR-O-07, 사용자 확인 2026-12-16: 사용 가능·필요시 변경 가능). 컨테이너 **내부** 포트 8443 은 바뀌지 않고, 호스트 게시 포트만 바뀐다. 바꿀 때 고치는 곳은 **5.7절 한 목록**에 모두 있다. 이 절과 이 문서의 예시 명령·URL 에 적힌 `6443` 은 기본값이다.

### 5.1 프록시 PublishPort

`pps-proxy.container`(8.7절)의 한 줄이 호스트 게시 포트를 만든다. **포트를 바꾸려면 이 한 줄의 앞 숫자와 5.7절의 나머지 항목을 바꾼다.**

```ini
PublishPort=6443:8443
```

- 호스트에 NIC 가 여러 개이면 서비스용 인터페이스 IP 로 좁힌다: `PublishPort=<서비스 IP>:6443:8443` [권고]. 형식은 참고자료 3항(`PublishPort=127.0.0.1:8080:80` 과 같은 형식)과 같다. IP 를 생략하면 모든 주소에 바인딩된다.
- 게시 방식(프로파일 Q): rootless 의 사용자 정의 bridge 는 기본 `rootlessport` 가 포트를 전달한다(참고자료 3항). 호스트에서는 `ppsrun` 소유 프로세스가 6443 을 리슨한다. 프로파일 R(rootful)은 브리지 + 방화벽 DNAT 이다(5.2·5.6절 [확인 필요]). 17절 템플릿에서는 `podman run` 의 `-p 6443:8443` 한 곳이다.
- 컨테이너 내부 포트를 8443(1024 이상)으로 두므로 `NET_BIND_SERVICE` 도 필요 없다(참고자료 3-5 주석).
- 게시 포트 한 개 외에 `PublishPort=` 를 가진 유닛이 없어야 한다(CON-03). 확인(Q): `grep -R PublishPort ~/.config/containers/systemd/` 결과가 한 줄. 프로파일 R 의 `podman run` 서비스 형태는 `grep -n -e '-p ' -e publish /etc/systemd/system/pps-*.service` 로 같은 확인을 한다. 손으로 치는 호스트(2.12절)에서는 위 `grep` 대신 `podman ps` 의 PORTS 열(5.4절)로 본다.

### 5.2 방화벽 개방 (firewalld)

프로파일 Q: rootless 는 호스트의 `ppsrun` 프로세스가 게시 포트(기본 6443)를 리슨하므로(NAT 가 아니라 **로컬 입력 트래픽**) 호스트 방화벽의 입력 규칙이 그 포트를 허용해야 한다 [추정]. 프로파일 R: rootful 은 브리지 + 방화벽 DNAT 으로 전달되어 규칙이 입력 체인이 아니라 DNAT·`FORWARD` 경로에 걸릴 수 있다 [추정, 확인 필요: R-1 §4.3]. 어느 쪽이든 **적용 뒤 5.5절 시험으로 확인**한다.

> **방화벽 변경 절차(R-3 L-13 [인접 기록], P-16)**: 아래 명령은 서버 담당자가 직접 치는 것이 아니라 **요청서에 붙이는 내용**이다. 요청서 → 승인 → 담당자가 입력 순서로 간다. 요청서에는 **출발지 대역(사용자 PC 대역)** 을 반드시 적는다(출발지가 없으면 승인되지 않는다). 대상은 서비스 호스트의 `<게시 포트>/tcp`, 용도는 "업종 DB 관리 시스템 접속", 기간·담당자를 적는다. 승인 번호는 기록표(2.9절)에 남긴다. **포트를 바꿀 때는 새 포트 허용을 먼저, 이전 포트 폐기를 나중에 요청한다(5.7절).**

> **[확인 필요]** firewalld 에서 게시 포트를 여는 공식 절차와 Podman 의 nftables 드라이버와의 상호작용은 참고자료가 확인하지 못했다(참고자료 4항 1번). 아래 명령은 일반적으로 쓰이는 firewalld 명령이며 근거 있는 사실로 취급하지 않는다. 적용 뒤 **반드시 5.5절 시험으로 확인**한다.

```bash
# 실행 계정: root(sudo)   — 승인 뒤 담당자가 입력하는 내용(요청서에 첨부)
firewall-cmd --get-active-zones
ZONE=<서비스 NIC 의 존>                                         # 예: internal, public
PORT=6443                                                       # 기본값. 포트를 바꿨다면 선택한 포트(5.7절)
# (1) 사용자 대역에서만 허용 [권고]
firewall-cmd --permanent --zone=$ZONE --add-rich-rule="rule family=\"ipv4\" source address=\"<사용자 대역>/<마스크>\" port port=\"$PORT\" protocol=\"tcp\" accept"
# (2) 대역 제한이 불가능하면 포트 전체 허용
# firewall-cmd --permanent --zone=$ZONE --add-port=$PORT/tcp
firewall-cmd --reload
firewall-cmd --zone=$ZONE --list-all | grep -E "$PORT|rich"
```

| 확인 | 기대 |
|---|---|
| 허용 범위 | 사용자 대역만(가능한 경우). 관리 대역에서 시험 |
| 다른 서비스 | 기존 규칙이 변하지 않음(2.3절 기록과 `diff`) |
| 방화벽 변경 승인 | 변경관리 절차 번호를 점검 기록표에 남긴다 |
| 앞단 장비 | 서비스 호스트 앞에 방화벽·로드밸런서가 있으면 그 장비도 `<게시 포트>` 를 이 서버로 전달해야 한다. 이 서버 안의 방화벽만으로는 알 수 없다(2.6절 마지막 행) |

### 5.3 SELinux 점검 (ausearch)

rootless 로 6443 을 바인딩할 때의 SELinux 이슈는 **근거 없음**이다. 6443 은 sysctl 제한 대상이 아니고, 6443 의 SELinux 포트 타입은 확인하지 못했다(참고자료 2-7). 유닛을 기동한 뒤 직접 검증한다. **게시 포트를 6443 이 아닌 값으로 바꾸면 새 포트의 SELinux 포트 타입이 다를 수 있다**(예: 이미 다른 서비스 타입에 속한 번호) — 5.7절 ③ 에서 `semanage port -l` 로 새 포트를 먼저 확인하고, 타입을 임의로 정하지 않는다. 프로파일 R(rootful)에서 포트 바인딩 거부의 모양이 다를 수 있으나 같은 방법으로 확인한다 [확인 필요].

```bash
# 실행 계정: root(sudo)
ausearch -m avc,user_avc -ts recent 2>/dev/null | tail -20       # 기동 직후 5분간 거부 기록
ausearch -m avc -ts today | grep -E 'name_bind|6443' | head      # 포트 바인딩 거부 여부
ausearch -m avc -ts today | audit2why 2>/dev/null | head -30     # 원인 설명(policycoreutils-python-utils)
semanage port -l | grep -w 6443                                  # 6443 라벨 확인 [확인 필요]
```

| 결과 | 조치 |
|---|---|
| AVC 없음 | 통과 |
| `name_bind` 거부(게시 포트) | `audit2why` 가 제시한 포트 타입을 보안 담당자와 확정해 `semanage port -a -t <타입> -p tcp <게시 포트>` 를 변경관리 후 적용. 타입을 임의로 정하지 않는다 |
| 볼륨 접근 거부(`container_file_t`) | 3.3절 라벨 규칙 재확인(`:Z`/`:z`), 마운트 경로 확인 |
| **공유 인증서 원본**(다른 서비스 경로를 `:ro` 로 마운트)의 읽기 거부 | 원본에 `:z`·`:Z`·`chcon` 을 쓰지 않는다(원래 서비스가 죽는다). 6.5절의 **복사 폴백**(원본을 `/srv/pps/certs` 로 복사)으로 내려간다 |
| GPU 장치(`/dev/nvidia*`) 접근 거부 | 2.10절·8.8절의 좁은 설정부터(불리언 → 라벨 분리 해제). `setenforce 0` 금지 |
| 허용 정책 모듈(`audit2allow -M`)로 우회 | 마지막 수단. 생성된 규칙을 보안 담당자가 검토하기 전에는 적용하지 않는다 |

### 5.4 호스트에서의 확인

```bash
# 실행 계정: root(sudo)   — 6443 은 기본값. 포트를 바꿨다면 선택한 포트로(5.7절)
ss -ltnp 'sport = :6443'                       # (Q) users:(("rootlessport",pid=...)) 형태, ppsrun 소유. (R) 브리지 + DNAT 이라 listener 의 모양이 다를 수 있다 [확인 필요]
ss -ltnp | grep -c LISTEN                      # 2.6절 기준선 + 게시 포트 한 개
pps-as podman ps                               # (Q) 기본 표. PORTS 열에서 pps-proxy 만 0.0.0.0:6443->8443/tcp. (R) root 로 `podman ps`
pps-as podman port pps-proxy
```

`podman ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'` 같은 **`{{ }}` 서식 형태는 스크립트가 허용된 호스트에서만** 쓴다(2.12절, R-3 L-02 [인접 기록]). 손으로 치는 호스트에서는 위처럼 기본 표를 그대로 읽는다. 프로파일 R 에서는 `pps-as` 없이 root 로 `podman ps`·`podman port pps-proxy` 를 친다.

### 5.5 클라이언트 접속 확인

클라이언트 PC(사용자 대역의 별도 장비)에서 수행한다. 내부 CA 루트는 클라이언트의 신뢰 저장소 또는 `--cacert` 로 지정한다. 아래 `6443` 은 기본값이며 포트를 바꿨으면 숫자만 바꾼다(5.7절).

```bash
# 도달성
curl -sS -o /dev/null -w 'tcp+tls=%{time_connect}/%{time_appconnect}s http=%{http_code}\n' \
  --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do
# Windows PowerShell
#   Test-NetConnection <호스트 FQDN> -Port 6443
#   curl.exe --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/
# 인증서·프로토콜
openssl s_client -connect <호스트 FQDN>:6443 -servername <호스트 FQDN> -tls1_2 </dev/null 2>/dev/null | grep -E 'Protocol|Cipher|Verify return'
openssl s_client -connect <호스트 FQDN>:6443 -tls1_1 </dev/null 2>&1 | head -3   # 실패해야 한다
# 브라우저: https://<호스트 FQDN>:6443/pps-industry/  → 자물쇠 정상, 대시보드 표시
```

문제 구분: ① 시간 초과 = 방화벽/경로 ② 연결 거부 = 리슨 없음(컨테이너 미기동) ③ TLS 오류 = 6절 ④ 502/504 = `pps-web` 문제(12절).

### 5.6 원본 IP 보존 확인 시험

접근 로그·감사 로그(FR-A-04)에 사용자 PC 의 IP 가 남아야 한다. rootlessport 는 원격 TCP 연결의 출발지 IP 를 보존하지만(nft 또는 iptables 필요), **같은 호스트·loopback 에서의 시험은 변환된 IP 가 나올 수 있다**(참고자료 3항, 2-3). **이 보존 동작은 Podman 5.x 기준 자료이고, 4.9 에서 사용자 정의 네트워크 + rootlessport 가 출발지 IP 를 보존하는지는 원문으로 확인하지 못했다 [확인 필요]** — 그래서 아래 시험이 판정 근거다(R-1 §4.3). 프로파일 R(브리지 + 방화벽 DNAT)도 **같은 시험**으로 확인한다.

```bash
# (1) 클라이언트 PC(호스트와 다른 장비)에서 — PC 의 IP 확인 후 요청
curl -sS -o /dev/null --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do
# (2) 호스트(ppsrun)에서 — 마지막 접근 로그
tail -n 3 /srv/pps/logs/proxy/access.log
#   첫 필드($remote_addr)가 클라이언트 PC 의 IP 여야 한다. 10.89.60.1(브리지 게이트웨이) 이면 보존 실패.
# (3) 호스트 자기 자신에서 요청하면 변환된 주소가 보이는 것이 정상일 수 있다(시험 대상이 아님)
```

| 결과 | 판단·조치 |
|---|---|
| 클라이언트 IP 가 찍힘 | 통과. `pps-web` 은 `X-Forwarded-For` 를 **프록시 대역(10.89.60.0/24)에서 온 것만** 신뢰하도록 설정(06 개발 문서와 합의) |
| 게이트웨이 IP 가 찍힘 | `nft`/`iptables` 존재 확인(2.2절). 그래도 실패하면 `containers.conf` 의 `rootless_port_forwarder="pasta"`(**6.0 에서 추가, 실험적, 특정 passt 버전 필요**: 참고자료 3항) 사용 시험 **[확인 필요]**. 최후 수단: 원 IP 를 감사 목적으로 쓰지 않는 것으로 05 문서 위험에 기록 |

### 5.7 게시 포트 변경 절차 (ADR-14, NFR-O-07)

**원칙(ADR-14)**: 6443 은 **기본값**이다. 호스트 게시 포트를 바꿔도 **컨테이너 내부 포트(프록시 8443)·이미지·코드는 바뀌지 않는다.** 바꿀 때 손대는 곳은 이 절의 목록(①~⑦)이 **전부**이고, 목록 밖에서 포트 번호가 발견되면 그것은 설계 결함이므로 이 목록에 추가하고 설정 키로 옮긴다. 전환은 **교체**다(CON-03: 한 시점에 게시 포트는 하나). 병행하는 것은 방화벽 허용뿐이며 이유는 롤백이다.

**언제 바꾸나**: ① 2.6절에서 6443 이 점유되어 있다 ② 보안·네트워크 정책이 6443 을 허용하지 않는다 ③ 같은 호스트의 다른 서비스가 6443 을 쓰게 된다(예: 쿠버네티스 계열 도입) ④ 앞단 장비의 정책이 바뀐다.

#### 5.7.1 변경 지점 전수 목록

| # | 위치 | 기본값 → 바꾸는 값 | 비고 |
|---|---|---|---|
| ① | `pps-proxy.container` 의 `PublishPort=`(8.7절). 프로파일 R 은 서비스의 `-p`(17.5절) | `6443:8443` → `<새 포트>:8443` | 앞 숫자(호스트)만 바뀐다. 뒤 8443(컨테이너 내부)은 그대로. NIC 를 좁혔으면 `<서비스 IP>:<새 포트>:8443` |
| ② | 호스트 방화벽(5.2절)과 앞단 장비 | 6443 허용 → **새 포트 허용을 먼저**, 검증 뒤 6443 폐기 | 요청서 + 승인 후 담당자 입력(출발지 대역 필수, R-3 L-13). 앞단 방화벽·로드밸런서가 있으면 그 장비도 |
| ③ | SELinux 포트 타입(5.3절) | 6443 은 거부 근거 없음 → 새 포트가 다른 타입에 속하면 `semanage port` | 변경 전 `semanage port -l` 로 새 포트를 확인. 타입을 임의로 정하지 않는다 |
| ④ | 프록시 설정에서 포트가 나타나는 곳(7.5절) | **`nginx.conf` 의 `map $host $pps_public_port { default 6443; }` 한 줄**만 바꾼다 | 아래 표 |
| ⑤ | 앱 설정: `PPS_PUBLIC_PORT`, `PPS_PUBLIC_BASE_URL`, `PPS_ALLOWED_ORIGINS` (`pps-common.env`·`pps-web.env`·`pps-worker.env`, 8.2절) | `6443`·`https://<호스트 FQDN>:6443` → 새 포트 | 환경 파일이므로 이미지는 그대로(재빌드 불필요). 06 §4.2 가 정했다: `PPS_PUBLIC_BASE_URL`·`PPS_ALLOWED_ORIGINS` 는 앱이 읽는 값이고 `PPS_PUBLIC_PORT` 는 스크립트·점검·문서용이며 앱 코드는 읽지 않는다. 쿠키는 포트를 구분하지 않으므로 같은 FQDN 의 다른 포트 서비스와 쿠키 이름·경로(`/pps-industry/`)가 겹치지 않는지도 확인한다 [확인 필요] |
| ⑥ | 인증서 | 변경 없음 | SAN 에 포트를 쓰지 않는다(6.1절) → 재발급·교체 불필요 |
| ⑦ | 점검·스크립트·문서·안내 | `6443` 을 읽거나 적은 곳 → 새 포트 | 스크립트는 `/srv/pps/app/env/pps-common.env` 의 `PPS_PUBLIC_PORT` 를 읽는다(2.9·9·11절의 `curl`, 모니터 `pps-check`). 이 문서의 예시 숫자·AT 표, 사용자 북마크·안내문, 방화벽 개방 요청서, 사용자 PC 쪽 방화벽의 아웃바운드 허용 [확인 필요] |

**④ 프록시 설정에서 포트가 나타나는 곳(7.5절)**: 아래 표의 "변수"는 모두 같은 `$pps_public_port` 를 읽으므로 **바꾸는 곳은 `map` 한 줄**이다.

| 위치 | 어떻게 쓰나 | 포트와의 관계 |
|---|---|---|
| `nginx.conf` 의 `map $host $pps_public_port { default 6443; }` | 포트의 **유일한 정의** | 여기만 바꾼다 |
| `proxy-base.conf` 의 `proxy_set_header X-Forwarded-Port $pps_public_port;` | 변수 | 손대지 않는다 |
| 평문 HTTP 안내 `return 400 "HTTPS 로 접속하십시오: https://<호스트 FQDN>:$pps_public_port/\n"` | 변수. 문구의 `<호스트 FQDN>` 은 구축 때 채운 값 | 손대지 않는다 |
| 301 로 바꿀 때의 `error_page 497 =301 https://$http_host$request_uri;` | **포트 무관**(클라이언트가 보낸 host:port 를 그대로 쓴다) | 손대지 않는다 |
| `location = / { return 302 /pps-industry/; }` 등 리다이렉트 | **상대 경로**(절대 URL 에 포트를 넣지 않는다) | 손대지 않는다 |
| `proxy_set_header Host $http_host;` | 클라이언트가 보낸 Host(포트 포함)를 앱에 통과 | 손대지 않는다 |
| CSP·CORS(`'self'`, `frame-ancestors`) | 출처 비교는 브라우저가 현재 주소로 한다. 외부 출처 허용 목록은 쓰지 않는다 | 손대지 않는다 |

#### 5.7.2 변경 전 준비

```bash
# 실행 계정: root(sudo)   — <새 포트> 는 1024 이상, 사내 포트 사용 목록과 겹치지 않는 값
ss -ltnp 'sport = :<새 포트>'                   # 출력이 없어야 한다(2.6절과 같은 점검)
ss -ltnp 'sport = :6443'                        # 변경 전 기준선: 이 서비스의 리슨이 있어야 한다
semanage port -l                                # 새 포트의 SELinux 포트 타입을 눈으로 찾는다(5.3절)
podman ps                                       # 변경 전 IMAGE 칸을 기록한다(V-PORT-08 비교용). 프로파일 Q 는 ppsrun 로
podman image ls --digests                       # 이미지 이름·다이제스트를 기록한다
```

- 방화벽 요청서(5.2절)에 **새 포트 허용**을 적어 먼저 승인받는다. 앞단 장비가 있으면 새 포트 전달도 함께 요청한다. 이전 포트의 폐기는 **검증 뒤**의 별도 요청이다.
- 변경 계획서(0절 4번)를 받고 **업무 시간 외**에 한다(R-3 L-21 [인접 기록]). `pps-worker` 의 일일 배치가 도는 중이 아닌지 확인한다(11절).
- 사용자에게 포트 변경 일정·새 주소를 안내한다(북마크).

#### 5.7.3 변경 절차

```bash
# 실행 계정: root(sudo)   — 되돌릴 사본을 먼저 만든다
install -d -m 0700 /srv/pps/backup/config/ports-<시각>
cp -p /srv/pps/app/env/pps-common.env /srv/pps/app/env/pps-web.env /srv/pps/app/env/pps-worker.env /srv/pps/backup/config/ports-<시각>/
cp -p /srv/pps/app/proxy/nginx.conf /srv/pps/backup/config/ports-<시각>/
cp -p /home/ppsrun/.config/containers/systemd/pps-proxy.container /srv/pps/backup/config/ports-<시각>/   # 프로파일 R: /etc/systemd/system/pps-proxy.service
```

1. 환경 파일 세 곳의 `PPS_PUBLIC_PORT`, `PPS_PUBLIC_BASE_URL`, `PPS_ALLOWED_ORIGINS` 를 새 포트로 바꾼다(⑤).
2. `/srv/pps/app/proxy/nginx.conf` 의 `map` 한 줄을 바꾼다(④).
3. `pps-proxy.container` 의 `PublishPort=` 앞 숫자를 바꾼다(①). 프로파일 R 은 서비스 파일의 `-p`.
4. 문법·적용:

```bash
# 실행 계정: ppsrun   (프로파일 Q. 관리자는 pps-as 를 붙인다)
systemctl --user daemon-reload                      # PublishPort 변경 반영
podman exec pps-proxy nginx -t                      # 새 nginx 설정의 문법 검사(바인드 마운트라 파일은 이미 새 내용)
systemctl --user restart pps-web pps-proxy          # 앱 설정과 게시 포트를 함께 반영. 서비스가 몇 초 끊긴다
```

```bash
# 실행 계정: root   (프로파일 R, 17절)
systemctl daemon-reload
systemctl restart pps-web.service pps-proxy.service
```

5. `pps-worker` 가 `PPS_PUBLIC_*` 를 읽으면(링크 생성 등 [확인 필요]) 일일 배치가 도는 중이 아닐 때 `pps-worker` 도 재시작한다.
6. 방화벽(②)·SELinux(③)는 승인된 변경이 먼저 적용되어 있어야 한다. 순서가 어긋나면 `pps-proxy` 기동 실패(바인딩 거부)나 접속 시간 초과가 나온다(12절 T-01·T-06).

#### 5.7.4 검증 (V-PORT)

| ID | 시험 | 명령 | 기대 |
|---|---|---|---|
| V-PORT-01 | 새 포트만 리슨 | 호스트: `ss -ltnp 'sport = :<새 포트>'`, `ss -ltnp 'sport = :6443'` | 새 포트에 이 서비스의 리슨이 하나, 이전 포트에는 이 서비스의 리슨이 없다 |
| V-PORT-02 | 게시 확인 | `podman ps`(PORTS 열) 또는 `podman port pps-proxy` | `pps-proxy` 만 `0.0.0.0:<새 포트>->8443/tcp` |
| V-PORT-03 | 접속·로그인 | 클라이언트: `curl --cacert ca-root.pem -sS -o /dev/null -w '%{http_code}\n' https://<호스트 FQDN>:<새 포트>/pps-industry/auth/login.do`, 브라우저 로그인 | `200`, 로그인 정상(CSRF·Origin 검사 통과) |
| V-PORT-04 | 리다이렉트에 옛 포트 없음 | 클라이언트: `curl -sI --cacert ca-root.pem https://<호스트 FQDN>:<새 포트>/` | `302`, `Location: /pps-industry/`(상대 경로) |
| V-PORT-05 | 평문 안내 | 클라이언트: `curl -s http://<호스트 FQDN>:<새 포트>/` | `400` + 안내 문구에 **새 포트**(301 로 바꿨다면 `Location` 이 같은 host:port 의 https) |
| V-PORT-06 | 옛 포트 문자열 잔존 없음 | 클라이언트: 로그인 화면과 주요 화면의 응답 본문·헤더(`curl -sI`)에서 옛 포트(`:6443`)를 찾는다 | 0건(`Location`·`Set-Cookie`·CSP·본문 링크) |
| V-PORT-07 | 파일·PDF 뷰어 | 브라우저: 법령 별표 PDF 열기, 엑셀 내려받기 | 정상(CSP `'self'`·`frame-ancestors` 가 새 포트에서도 통과, AT-14·37 과 같은 기준) |
| V-PORT-08 | **재빌드 불필요** | 5.7.2 에서 기록한 `podman ps` IMAGE 칸·`podman image ls --digests` 와 변경 뒤 값을 비교 | 이미지 이름·다이제스트·태그가 **변경 전과 같다**(이미지는 그대로, 바뀐 것은 호스트 파일뿐) |
| V-PORT-09 | 스크립트·점검 | 상태 확인(`pps-ctl status`)과 `pps-check` 한 번 | 새 포트를 읽어 정상(`PPS_PUBLIC_PORT`) |
| V-PORT-10 | 이전 포트 폐기 | (방화벽 폐기 승인·적용 뒤) 클라이언트에서 옛 포트로 `curl` | 연결 실패. 앞단 장비 규칙도 정리 |

#### 5.7.5 롤백

1. `/srv/pps/backup/config/ports-<시각>/` 의 사본을 원래 위치로 되돌린다(환경 파일 3개, `nginx.conf`, 유닛 파일).
2. `systemctl --user daemon-reload`(프로파일 R 은 `systemctl daemon-reload`) 후 `pps-web`·`pps-proxy` 를 재시작한다.
3. V-PORT-01~03 을 이전 포트로 다시 확인하고 사유를 기록한다.
4. **이전 포트의 방화벽 허용은 검증 통과 전에는 폐기하지 않는다** — 그래야 롤백이 즉시 된다.

#### 5.7.6 "코드·이미지 재빌드 불필요" 확인법

- **변경 내용이 호스트 파일뿐인가**: 변경 전 사본과 현재 파일의 차이가 유닛 한 줄(①), `map` 한 줄(④), 환경 파일의 세 키(⑤)뿐인지 `diff` 로 확인한다. 그 밖의 줄이 바뀌었다면 목록에 없는 변경이다.
- **이미지가 그대로인가**: V-PORT-08. 이미지 이름·다이제스트·태그가 같으면 새로 빌드하거나 반입한 것이 없다.
- **하드코딩이 없는가**: 앱·프록시 이미지의 **빌드 입력**(소스·설정)에 `6443` 문자열이 남아 있지 않아야 한다. 빌드 점검(7.4절·10절)에 문자열 검색 항목을 둔다 [제안]. 발견되면 설정 키(⑤)로 옮기는 결함으로 접수한다(06 문서).
- **6443 점유 점검 명령**(2.6절)은 포트를 바꾼 뒤에도 그대로 유지한다. 새 포트로 `ss -ltnp 'sport = :<새 포트>'` 를 구축 전·후에 돌린다. 인접 서비스가 쓰는 8443 도 함께 본다(2.6절).

---

## 6. TLS

고정 규약(00 문서 3.1절)으로 서비스는 HTTPS(TLS 1.2 이상, NFR-S-01), 내부 CA 서명 인증서를 쓴다. 종단은 `pps-proxy`(ADR-03). [가정 Q-10] 내부 CA 와 내부 DNS 사용 가능.

### 6.1 준비물과 이름

| 항목 | 값 |
|---|---|
| 서비스 FQDN | `<호스트 FQDN>` (내부 DNS 에 A 레코드 등록. 클라이언트가 이 이름으로 접속) |
| SAN | 최소 `DNS:<호스트 FQDN>`. 별칭 FQDN 이 있으면 모두. IP 로 접속하는 사용자가 있으면 `IP:<서비스 IP>` |
| 키 | RSA 3072 [제안] 또는 ECDSA P-256. 내부 CA 정책 우선 |
| 유효기간 | 내부 CA 정책(예: 1년). 만료 30일 전 알람(11.9절) |
| 포트 | **인증서는 포트와 무관**하다. 6443(또는 변경한 게시 포트)은 SAN 에 쓰지 않는다 → 포트를 바꿔도 재발급이 필요 없다(5.7절 ⑥) |

### 6.2 CSR 만들기

```bash
# 실행 계정: ppsrun   작업 위치: /srv/pps/certs
cd /srv/pps/certs
umask 077
cat > pps.cnf <<'EOF'
[req]
default_md         = sha256
prompt             = no
distinguished_name = dn
req_extensions     = v3_req

[dn]
C  = KR
O  = <기관명>
OU = <부서명>
CN = <호스트 FQDN>

[v3_req]
basicConstraints = CA:FALSE
keyUsage         = critical, digitalSignature, keyEncipherment
extendedKeyUsage = serverAuth
subjectAltName   = @alt

[alt]
DNS.1 = <호스트 FQDN>
# DNS.2 = <별칭 FQDN>
# IP.1  = <서비스 IP>
EOF
openssl genrsa -out pps.key 3072                       # 개인키: 호스트 밖으로 내보내지 않는다
chmod 0600 pps.key
openssl req -new -key pps.key -out pps.csr -config pps.cnf
openssl req -in pps.csr -noout -subject -verify
openssl req -in pps.csr -noout -text | grep -A1 'Subject Alternative Name'
# ECDSA 를 쓰려면: openssl ecparam -genkey -name prime256v1 -noout -out pps.key
```

`pps.csr` 만 내부 CA 담당자에게 전달한다(개인키는 전달하지 않는다). 내부 CA 에 **AIA(OCSP) 와 CRL 배포 지점을 인터넷 주소로 넣지 않도록** 요청한다(6.6절).

### 6.3 인증서 수령·검증·배치

받을 파일: 서버 인증서(`pps.crt`), 중간 CA 인증서(있으면), 루트 CA 인증서(`ca-root.pem`).

```bash
# 실행 계정: ppsrun   작업 위치: /srv/pps/certs/new  (받은 파일을 여기에 둔다)
cd /srv/pps/certs/new
cat pps.crt intermediate.pem > fullchain.pem            # 순서: 서버 인증서 → 중간 CA (루트는 넣지 않는다)
openssl verify -CAfile ca-root.pem -untrusted intermediate.pem pps.crt     # OK
openssl x509 -in pps.crt -noout -subject -issuer -dates -ext subjectAltName,extendedKeyUsage
# 개인키와 인증서의 쌍이 맞는지
diff <(openssl x509 -in pps.crt -noout -pubkey) <(openssl pkey -in ../pps.key -pubout) && echo "키 일치"
# 배치
install -m 0644 fullchain.pem /srv/pps/certs/fullchain.pem
install -m 0644 ca-root.pem   /srv/pps/certs/ca-root.pem
ls -l /srv/pps/certs                                    # pps.key 0600, fullchain.pem 0644
```

배치 위치와 마운트: `/srv/pps/certs/{pps.key, fullchain.pem, ca-root.pem}` → 컨테이너 `/etc/pps-certs/`(읽기 전용). **개별 파일이 아니라 디렉터리를 마운트**한다. 파일 하나를 바인드 마운트하면 교체 시 inode 가 바뀌어 컨테이너가 옛 파일을 계속 본다.

### 6.4 프록시 TLS 설정

전체 설정은 7.5절. TLS 부분만 요약한다.

```nginx
ssl_protocols              TLSv1.2 TLSv1.3;
ssl_ciphers                ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305;
ssl_prefer_server_ciphers  off;
ssl_session_cache          shared:SSL:10m;
ssl_session_timeout        1d;
ssl_session_tickets        off;
ssl_stapling               off;
ssl_certificate            /etc/pps-certs/fullchain.pem;
ssl_certificate_key        /etc/pps-certs/pps.key;
```

- TLS 1.3 암호군은 nginx/OpenSSL 기본값을 따른다(TLS 1.2 용 목록만 지정). 사내 보안 기준이 암호군을 지정하면 그 목록으로 바꾼다.
- 평문 HTTP 를 게시 포트(기본 6443)로 보낸 요청은 [05 §4.2](05_보안_운영_설계.md)의 기본(거부 또는 400)에 따라 프록시가 `400` 으로 답한다(7.5절 `error_page 497`). 사용자 편의를 위해 `https://…` 로 301 을 돌려주는 방식도 nginx 에서 가능하나(`https://$http_host$request_uri` — 클라이언트가 보낸 host:port 를 그대로 써서 **포트 무관**), 05 문서가 리다이렉트를 **[확인 필요]**로 두었으므로 승인 뒤에만 바꾼다.
- 80/443 포트는 열지 않는다(CON-03). "http 로 접속하면 안내"가 필요하면 기존 서비스의 웹 서버 쪽 몫이다.

### 6.5 HSTS·쿠키와 공유 인증서

- `Secure` 쿠키는 앱이 설정한다(NFR-S-02, 원본 [ARCH-07](../01_소스분석/07_아키텍처_기술스택_보안점검.md)). 프록시는 `X-Forwarded-Proto: https` 를 전달해 앱이 HTTPS 로 인식하게 한다. 쿠키는 포트를 구분하지 않으므로 같은 FQDN 의 다른 포트 서비스와 이름·경로(`/pps-industry/`)가 겹치지 않아야 한다 [확인 필요: 앱 설정, 02·05].
- **HSTS(P-06 개정): 기본은 켜지 않는다.** `Strict-Transport-Security` 는 포트가 아니라 **호스트 이름**에 적용된다. 같은 FQDN 의 다른 포트에 평문 HTTP 서비스가 있으면(CON-04) 브라우저가 그 접속을 HTTPS 로 올려 막는다. 인접 서버 기록에 평문 포트가 있는 구성이 있었다(R-3 L-07 [인접 기록], 이 서버와 같은지 미확인 Q-28). 그래서 7.5절 `headers-*.conf` 의 `Strict-Transport-Security` 줄은 **주석 처리가 기본**이다. 켜는 조건은 ① 같은 FQDN 의 다른 포트에 평문 서비스가 없음을 확인(Q-28) ② 보안 담당의 요구다. 켤 때는 [05 §4.1](05_보안_운영_설계.md)에 맞춰 **처음 2주(시범 운영)는 `max-age=300`** 으로 시작하고 문제가 없음을 확인한 뒤 `31536000`(1년)으로 올린다. `includeSubDomains`·`preload` 는 쓰지 않는다. (05 §4.1 의 헤더 정본 값에는 시범값이 들어 있어 05 와 합의가 필요하다.)
- **공유 인증서(P-14)**: 같은 호스트의 다른 서비스가 이미 쓰는 서버 인증서를 **함께 쓰는** 경우다(Q-28. 이 설계의 기본은 6.2~6.3절에서 새로 발급받는 것이다). 규칙:
  1. **원본 경로를 `:ro` 로만 마운트한다. `:z`·`:Z`·`:U`(라벨·소유자를 바꾸는 접미사)를 붙이지 않는다.** 원본의 SELinux 라벨·소유자가 바뀌면 원래 서비스가 파일을 읽지 못한다(R-3 L-08·L-10 [인접 기록]).
  2. 파일 하나가 아니라 **상위 디렉터리**를 마운트한다(6.3절: 갱신 때 inode 가 바뀐다). 그 디렉터리에 **다른 서비스의 다른 개인키가 함께 있으면 마운트하지 않고** 복사 폴백(3번)으로 간다 — 우리 컨테이너가 다른 서비스의 키를 볼 수 없어야 한다.
  3. **복사 폴백**: 원본 읽기가 SELinux·권한으로 거부되면(5.3절 AVC) 원본 담당이 갱신할 때 `/srv/pps/certs/` 로 복사해 주고, 우리는 6.7절과 같은 검증 뒤 reload 만 한다. 원본에 `chcon`·`restorecon`·모드 변경을 하지 않는다.
  4. **갱신 연동**: 원본 담당이 갱신하면 `pps-proxy` 도 reload 해야 새 인증서를 쓴다. 갱신 통보와 reload 절차를 담당과 정한다(R-3 L-09 [인접 기록]). 만료 감시(11.9절)는 우리 쪽에서도 한다.
  5. 마운트 형태는 8.7절 `pps-proxy.container` 의 줄 시작 주석으로 보인다(기본 줄은 `/srv/pps/certs` 마운트).

### 6.6 인증서 상태 확인(OCSP/CRL) 비활성의 근거

1. **OCSP stapling**(`ssl_stapling on`)은 서버가 CA 의 OCSP 응답기(인증서의 AIA 주소)에 접속해야 한다. 폐쇄망에서 응답기가 없거나 인터넷 주소이면 접속이 실패해 경고 로그와 지연만 만든다(CON-01 개정: 런타임 외부 호출은 허용 목록만이고 OCSP 응답기는 허용 목록에 없다). 그래서 `ssl_stapling off`, `ssl_stapling_verify` 도 쓰지 않는다.
2. 클라이언트가 스스로 하는 해지 확인(OS 의 CRL/OCSP 조회)은 인증서의 CRL 배포 지점·AIA 에 달려 있다. 도달할 수 없는 주소가 들어 있으면 일부 클라이언트에서 접속 지연이나 "해지 확인 불가" 오류가 날 수 있다. 그래서 **발급 요청 시 AIA(OCSP)·CRL 배포 지점을 넣지 않거나 사내에서 도달 가능한 주소만 넣도록** 내부 CA 에 요구한다 **[확인 필요: 내부 CA 정책 Q-10]**.
3. 해지 대응은 "단기 유효기간 + 침해 시 즉시 교체"(6.7절)로 하고, 사내 CA 가 CRL 을 배포한다면 클라이언트가 접근할 수 있는 사내 주소로 제한한다.
4. 시험: AT-11(`openssl s_client -status` 에 OCSP 응답 없음, 연결 지연 없음).

### 6.7 교체·갱신 절차 (무중단 reload)

만료 30일 전에 시작한다. 절차는 11.8절에도 요약했다.

```bash
# 실행 계정: ppsrun
# 1) 새 CSR(키 재생성 권고) → CA → 새 인증서를 /srv/pps/certs/new/ 에 받는다 (6.2~6.3절 반복)
# 2) 검증 후 교체 — 배치 스크립트: /srv/pps/app/bin/pps-cert-install.sh
cat > /srv/pps/app/bin/pps-cert-install.sh <<'EOF'
#!/bin/bash
set -euo pipefail
D=/srv/pps/certs; N=$D/new
openssl verify -CAfile "$N/ca-root.pem" -untrusted "$N/intermediate.pem" "$N/pps.crt" >/dev/null
openssl x509 -in "$N/pps.crt" -noout -checkend $((7*86400)) >/dev/null   # 7일 이상 남았나
KEY=${1:-$D/pps.key}                              # 새 키를 만들었으면 인자로 경로를 준다
diff <(openssl x509 -in "$N/pps.crt" -noout -pubkey) <(openssl pkey -in "$KEY" -pubout) >/dev/null
TS=$(date +%Y%m%d%H%M%S); mkdir -p /srv/pps/backup/config/certs-$TS
cp -a $D/fullchain.pem $D/pps.key /srv/pps/backup/config/certs-$TS/      # 롤백용(개인키 포함: 접근 권한 0700 유지)
cat "$N/pps.crt" "$N/intermediate.pem" > "$D/fullchain.pem.tmp"
[ "$KEY" = "$D/pps.key" ] || install -m 0600 "$KEY" "$D/pps.key.tmp"
mv -f "$D/fullchain.pem.tmp" "$D/fullchain.pem"
[ -f "$D/pps.key.tmp" ] && mv -f "$D/pps.key.tmp" "$D/pps.key"
podman exec pps-proxy nginx -t                    # 설정·인증서 읽기 시험
podman exec pps-proxy nginx -s reload             # 연결을 끊지 않고 새 인증서 적용
echo "reloaded. backup: /srv/pps/backup/config/certs-$TS"
EOF
chmod 0750 /srv/pps/app/bin/pps-cert-install.sh
```

- reload 방식은 nginx 의 `-s reload` 다. Quadlet 의 `ExecReload` 패턴과 프록시별 reload 명령은 참고자료가 확인하지 못했으므로(참고자료 2-6) `podman exec` 를 쓴다. 대안: `podman kill --signal=HUP pps-proxy` **[확인 필요]**.
- 교체 후: `openssl s_client -connect <호스트 FQDN>:6443 -servername <호스트 FQDN> </dev/null 2>/dev/null | openssl x509 -noout -dates -serial`(6443 은 기본값, 포트를 바꿨으면 그 값) 로 새 인증서를 확인한다. 실패하면 `backup/config/certs-<시각>` 을 되돌리고 같은 reload.
- 클라이언트 신뢰 저장소의 **루트 CA 가 바뀌는 경우**는 별도 일정(배포 담당)이 필요하다.
- **공유 인증서(6.5절)를 쓰는 호스트는 이 절차를 우리가 하지 않는다.** 원본 담당이 갱신하고 우리는 reload(`podman exec pps-proxy nginx -s reload`)와 새 일련번호 확인만 한다. 복사 폴백이면 위 스크립트의 검증 단계(`openssl verify`·키 쌍 확인)를 거친 뒤 복사한다.
- 인증서 갱신은 **서버 인증서(위 절차)** 와 **신뢰 번들(6.8절)** 이 서로 다른 파일이다. 사내 루트 CA 가 바뀌면 둘 다 갱신 대상이다.

### 6.8 신뢰 번들 (합본 CA, P-13)

**왜 필요한가**: `pps-worker` 가 법제처 Open API(허용 경로가 TLS 일 때)나 기존 vLLM 호스트(배치 b, TLS 일 때)를 호출하면 상대 서버 인증서를 검증해야 한다. 그러려면 **OS 기본 CA + 사내 CA(+ 정부 CA)** 를 합친 하나의 번들이 필요하다. 사설 CA 만 담은 번들로 바꾸면 공개 CA 가 서명한 서버로 가는 연결이 깨진다 [인접 기록: R-3 K-13 — 런타임마다 동작이 다르다].

| 런타임 | 환경 변수의 효과 | 주의 |
|---|---|---|
| Python(`requests`·`ssl`) | `SSL_CERT_FILE` 를 지정하면 기본 번들을 **대체**한다(덮어쓴다) | 사설 CA 만 담으면 공개 CA 연결이 깨진다 → **합본**으로 지정 |
| Node.js | `NODE_EXTRA_CA_CERTS` 는 기본 번들에 **추가**한다 | 합본이 아니어도 되나 같은 파일을 써도 무방 |
| Java | PEM 번들을 직접 읽지 않는다. 앱이 PEM 을 읽어 자체 `SSLContext` 를 만들거나, 번들을 PKCS12·JKS 로 변환해 `-Djavax.net.ssl.trustStore` 로 준다 | 구현 선택은 04·06 과 합의 [확인 필요]. 앱 설정 키는 `LAW_API_CA_BUNDLE`·`LLM_CA_BUNDLE` |
| 공통 | **경로 오타는 일부 런타임에서 조용히 기본(공개 CA)으로 되돌아간다** | 기동 뒤 인증서 개수(아래)와 연결 시험(2.11.2절)으로 확인 |

**만드는 절차** — 새 파일을 만들고 **원본 시스템 번들은 덮어쓰지 않는다**(원본은 읽기만):

```bash
# 실행 계정: ppsrun (프로파일 R: root)   작업 위치: /srv/pps/certs/trust
cd /srv/pps/certs/trust
umask 022
# RHEL 계열 시스템 번들(읽기만)과 사내 CA 루트·중간 CA, 정부 CA(법제처가 정부 CA 로 서명한 경우 [확인 필요: Q-26])를 합쳐 새 파일로
cat /etc/pki/ca-trust/extracted/pem/tls-ca-bundle.pem /srv/pps/certs/ca-root.pem <정부 CA PEM 파일들> > ca-bundle.pem.new
grep -c 'BEGIN CERTIFICATE' ca-bundle.pem.new                    # 인증서 개수를 기록한다
openssl x509 -in /srv/pps/certs/ca-root.pem -noout -subject      # 사내 CA 가 들어갔는지 대조할 값
install -m 0644 ca-bundle.pem.new ca-bundle.pem && rm -f ca-bundle.pem.new
ls -l /srv/pps/certs/trust
```

- **정부 CA 인증서는 반입 패키지(10절)에 지문 목록과 함께 넣어** 들여온다 [제안]. 서버에서 인터넷으로 내려받지 않는다.
- **서버 개인키와 다른 폴더**(`/srv/pps/certs/trust/`)에 둔다. 번들에는 공개 인증서만 들어간다. 폴더 소유자는 서비스 UID(프로파일 Q 는 `ppsrun`, 프로파일 R 은 컨테이너 UID 10001 로 맞춘다: 17.3절), 폴더 0700·번들 파일 0644.
- 마운트: **폴더**를 `pps-worker` 에만 `:ro,z` 로 붙인다(`Volume=/srv/pps/certs/trust:/etc/pps/trust:ro,z`, 8.6절). 상위 `/srv/pps/certs` 를 붙이는 `pps-proxy` 도 `:ro,z` 다 — 한쪽이 `:Z` 이면 재귀 relabel 이 서로의 라벨을 덮어쓴다(3.3절, 8.7절). 파일 하나를 붙이면 교체 때 inode 가 바뀌어 옛 파일을 본다(6.3절과 같은 이유). 컨테이너 안 경로는 `/etc/pps/trust/ca-bundle.pem`. 다른 컨테이너는 외부 TLS 호출을 하지 않으므로 붙이지 않는다(`pps-web` 의 LDAPS 는 이미지 신뢰 저장소, 7.4절).
- **번들을 바꾼 뒤에는 `pps-worker` 를 재시작한다**(앱이 시작 때 읽는다 [확인 필요: 04·06]).
- 기동 뒤 확인(손으로 치는 호스트는 한 줄씩):

```bash
# 실행 계정: ppsrun (프로파일 R: root)
podman exec pps-worker ls -l /etc/pps/trust/ca-bundle.pem
podman exec pps-worker grep -c 'BEGIN CERTIFICATE' /etc/pps/trust/ca-bundle.pem    # 호스트에서 센 개수와 같아야 한다
```

- 변경 이력: 번들을 만들 때마다 `backup/config/trust-<시각>/` 에 이전 번들을 보관하고 인증서 개수·사내 CA 포함 여부를 기록표에 적는다. OS 의 CA 패키지가 갱신되면 이 번들은 낡으므로 분기마다 재생성한다 [제안].
- 효과 확인은 연결 시험이다(2.11.2절). 허용 경로가 TLS 검사 장비라면 **사내 CA 서명 서버로의 성공**이 번들 적용의 증거다. 실패 원인 가르기: 12절의 CA 오류 행.

---

## 7. 이미지

### 7.1 이미지 목록과 베이스 후보

이름 규약(00 문서 3.2절): `registry.internal/pps/<이름>:<버전>`, 내부 레지스트리가 없으면 `localhost/pps/<이름>:<버전>`. 버전은 날짜+빌드 번호(`YYYYMMDD-NN`, 예 `20261216-01`)이고, 운영 유닛은 **다이제스트로 고정**한다(7.2절).

| 이미지 | 컨테이너 | 역할 | 베이스 후보 [제안, 발주처 승인 필요] | 실행 UID |
|---|---|---|---|---|
| `pps/proxy` | `pps-proxy` | nginx, 정적 파일(CSS·JS·글꼴·pdf.js), 보안 헤더 | nginx 안정 계열 alpine(`nginxinc/nginx-unprivileged` 계열) 또는 UBI 9 nginx | 10001 |
| `pps/web` | `pps-web` | **경로 S(잠정 기본, ADR-13)**: 인수한 WAR 를 Tomcat 9 에 올린 것(ADR-07 개정, [10](10_소스_인수_이식_계획.md)). 경로 H·C(폴백): Java/Spring Boot 서버 렌더링 신규 구현 | 경로 S: 공식 Tomcat 9.0.x 계열 JRE 이미지 [추정: 인수 스택이 Servlet 4.0·`javax.*` 라 Tomcat 10 이상은 아니다, 10 문서 AC-08. JDK 버전은 미확인]. 경로 H·C: Eclipse Temurin 21 JRE 또는 UBI 9 openjdk-21-runtime | 10001 |
| `pps/worker` | `pps-worker` | Python 배치·분석 + **`LawGateway`(내부 HTTP 8081)·LLM 어댑터**(신규 모듈, ADR-07 개정·ADR-16). **호스트 밖으로 나가는 호출은 이 이미지의 어댑터 한 곳** | Python 3.12 slim 또는 UBI 9 python-312 | 10001 |
| `pps/db` | `pps-db` | PostgreSQL | postgres 공식 이미지 Debian 계열(16 LTS 이상 [제안]) 위에 로케일·초기화 스크립트·기동 인자만 얹음 | 999 |
| `vllm/vllm-openai` (공식 이미지 그대로) | `pps-llm`(선택, **배치 a 에서만**) | OpenAI 호환 추론 서버 **vLLM**(ADR-05 개정). 자체 빌드를 하지 않는다 | `docker.io/vllm/vllm-openai:v<고정 버전>` 숫자 태그 + 다이제스트 고정. `latest`·`nightly` 금지. 2026-12-16 기준 최신 릴리스 v0.35.0 [확인], 압축 약 10 GB([R-2](참고자료/vLLM_법제처API_공개문서_확인.md) §A.5). 컨테이너를 root 로 돌려도 되는지·비권한 사용자·읽기 전용 루트 가능 여부는 문서에 없다 [확인 필요] | 공식 예시는 root. 비권한화는 단계적으로 시험(8.8절) |

- 버전 번호(Java 21, Python 3.12, PostgreSQL 16)는 **제안**이다. 발주처의 승인 소프트웨어 목록(Q-07, Q-08)과 지원 기간을 확인해 고정한다. **베이스 이미지 계열(Debian·Alpine·UBI)이 승인 대상인지는 빌드 전에 문의한다**(R-3 L-22 [인접 기록], Q-28).
- 5개 이미지(`pps-llm` 을 쓰지 않으면 4개)는 **같은 태그의 한 릴리스 세트**로 빌드·반입한다. `release-<태그>.manifest`(10.3절)가 세트의 단위다. **vLLM 이미지는 우리가 빌드하지 않으므로** 세트에는 "이미지 이름·다이제스트·원본 태그"로 포함하고 태그는 vLLM 의 것을 쓴다.
- PostgreSQL 이미지는 주 버전이 바뀌면 `PGDATA` 기본 경로나 데이터 레이아웃이 달라질 수 있다. 이 문서는 `PGDATA` 를 환경 변수로 **명시**하고(7.4절 `pps-db.env`), 주 버전 상향은 덤프·복원으로 한다(11.6절) **[확인 필요: 대상 이미지 문서]**.

### 7.2 다이제스트 고정 정책

1. **베이스 이미지**: Containerfile 의 `FROM` 은 태그가 아니라 `@sha256:` 다이제스트로 쓴다. 베이스 갱신은 보안 공지에 따라 의도적으로 한다.
2. **릴리스 이미지**: 빌드 직후 매니페스트 다이제스트와 이미지 ID 를 `release-<태그>.manifest` 에 기록한다(10.3절).
3. **운영 유닛**: `Image=registry.internal/pps/web@sha256:<다이제스트>` 형식(참고자료 3-3 의 예와 같다). 사람이 읽는 태그는 유닛 주석에 적는다.
4. **반입 후 비교**: 형식 변환이 개입하면 다이제스트가 달라질 수 있다(참고자료 2-5). 반입 전 값을 기록하고 반입 후 같은지 비교한다.
   - 같으면: 위 3번대로 `@sha256` 고정.
   - 다르면(예: `podman load` 경로에서 매니페스트가 재구성되는 경우 **[확인 필요]**): 로컬 태그 `localhost/pps/web:<태그>` 로 고정하고, **이미지 ID**(`podman image inspect --format '{{.Id}}'`)를 매니페스트와 비교하는 것을 기동 전 검사로 한다. 내부 레지스트리 경로(`skopeo copy --preserve-digests`)는 다이제스트가 유지되는지 시험한다.
   - 확인 방법: `podman image inspect <이미지>` 출력에서 `Digest`·`RepoDigests` 줄을 눈으로 찾는다. **`RepoDigests` 가 비어 있으면 `@sha256:` 참조가 되지 않는다** — `podman load` 로 들여온 이미지가 그 다이제스트로 조회되는지는 4.9.4 man 에 서술이 없다(R-1 §4.6 [확인 필요]). 그러면 위 "다르면" 처리(태그 + 이미지 ID 대조)로 간다. 스크립트가 허용된 호스트에서는 `--format '{{.Digest}} {{.RepoDigests}}'` 로 한 줄에 본다.
   - **vLLM 공식 이미지**도 같다: 반입 전 다이제스트를 기록하고 반입 후 비교한다. 태그는 `v<버전>` 숫자 태그만(R-2 §A.5).
5. **태그 재사용 금지**: 같은 `<태그>` 를 다른 내용으로 다시 빌드하지 않는다. 수정은 빌드 번호를 올린다.
6. 고정과 `podman auto-update` 는 양립하지 않는다(참고자료 2-4). 그래서 P-02 에 따라 사용하지 않고, `podman-auto-update.timer` 가 꺼져 있는지 2.8절에서 확인한다.

### 7.3 외부 의존 제거 점검표 (CON-01, NFR-O-05)

| 의존 | 원본 관찰 | 폐쇄망 처리 | 반입 방법 |
|---|---|---|---|
| 글꼴 | `noto-sans-kr.css` 253,612바이트, @font-face 372개(124조각×3굵기), woff2 파일은 별도 경로([07 §8.3](../01_소스분석/07_아키텍처_기술스택_보안점검.md), [08 §11.1](../01_소스분석/08_프런트엔드_접근성.md)) | `pps-proxy` 이미지에 woff2 와 CSS 를 포함. 외부 글꼴 서버 참조 0 | 인터넷 영역에서 OFL 라이선스 파일과 함께 빌드 컨텍스트에 포함 |
| pdf.js | 법령 별표·서식 PDF 를 보는 뷰어, 같은 출처 iframe([03 §법령 모달](../01_소스분석/03_AI리포트_영향업종_검토.md), `viewer.html` 67,729바이트) | `pps-proxy` 이미지에 번들 포함, 버전 고정, 뷰어 CSP 는 같은 출처만(7.5절). `file=` 인자는 같은 출처 경로만 허용([ARCH-13](../01_소스분석/07_아키텍처_기술스택_보안점검.md)) | 번들 버전·해시를 `release-<태그>.manifest` 에 기록 |
| 타임존 데이터 | - | 이미지에 tzdata 포함, `TZ=Asia/Seoul`(7.4절). JVM 은 자체 tzdata | 베이스 이미지에 포함됨을 빌드 시 확인(`ls /usr/share/zoneinfo/Asia/Seoul`) |
| 로케일 | - | `ko_KR.UTF-8`: db 이미지(`locales` 설치 후 `localedef`), 호스트 `glibc-langpack-ko` | 인터넷 영역 빌드에서 설치 |
| CA 인증서 | - | 내부 CA 루트를 이미지의 신뢰 저장소(및 JVM `cacerts`)에 추가(LDAPS 용). **`pps-worker` 의 외부 TLS 호출(법제처·LLM)용 CA 는 이미지에 굽지 않고 합본 신뢰 번들을 마운트한다**(6.8절). 공용 CA 번들 갱신 호출 없음 | `ca-root.pem` 을 빌드 컨텍스트에 포함. 정부 CA 는 반입 패키지(지문 목록 포함) |
| **법제처 Open API(런타임 호출)** | - | **허용 경로로만, `pps-worker` 한 곳에서만**(CON-01 개정, NFR-S-09, ADR-16). `pps-egress` + 호스트 방화벽 허용 목록(4.6절) + 신뢰 번들(6.8절) + 시크릿 `pps_law_oc`. `LAW_API_MODE=import` 이면 호출 0. 호출 한도·서버 IP 등록은 확인하지 못했다(Q-26, [R-2](참고자료/vLLM_법제처API_공개문서_확인.md) §B) | 호출은 설정으로 켠다. 반입물은 정부 CA·(폴백) 법령 반입 패키지뿐 |
| 법령 링크 | 법령명 링크 279건이 `www.law.go.kr` 새 창([ARCH-14](../01_소스분석/07_아키텍처_기술스택_보안점검.md)) | 사용자 PC 의 외부 링크는 제거하거나 내부 사본 화면으로 대체(02·06 결정). **서버 쪽 법제처 호출(위 행)과 별개다** — 사용자 브라우저가 외부로 나가지 않는다 | - |
| 패키지(maven, pip) | - | 이미지 안에서 설치하지 않는다. 빌드는 인터넷 영역(또는 사내 미러)에서 하고 결과 이미지만 반입. **인수 소스의 의존 jar 는 오프라인 Maven 저장소(`mvn -o`)로 반입**한다(10 문서의 P-1 오프라인 빌드 재현과 같은 절차) | 빌드 서버 책임, 의존 사본·해시를 `release-<태그>.manifest` 에 |
| Tomcat 이미지(경로 S) | 인수 스택이 Tomcat 9 [추정, 10 문서 AC-08] | 기본 앱(`webapps` 의 manager·examples·docs)을 제거하고 인수 WAR 만 올린다. 오류 화면의 버전 노출 끄기(ARCH-06). 기동 후 외부 연결 시도 0 | 공식 이미지를 인터넷 영역에서 받아 서명·체크섬(10절) |
| **vLLM 이미지**(배치 a) | - | 공식 이미지에는 **사용 통계 전송·모델 내려받기**가 있다. 유닛에서 `VLLM_NO_USAGE_STATS=1`, `DO_NOT_TRACK=1`, `HF_HUB_OFFLINE=1`, `HF_HUB_DISABLE_TELEMETRY=1`, `VLLM_USE_MODELSCOPE=False` 를 고정하고 `VLLM_SERVER_DEV_MODE` 는 끈다(8.8절). 모델은 로컬 경로(`/models/<모델>`)만 쓴다 | 인터넷 영역에서 `podman pull` → `podman save`, 압축 약 10 GB, 서명·체크섬(10절) |
| 모델 가중치 | - | **배치 a 에서만.** `/srv/pps/models/<모델>` 에 반입 파일로 둔다(읽기 전용 마운트 `/models`). 기동 시 외부 다운로드 금지(`HF_HUB_OFFLINE=1` 등 서빙 SW 의 오프라인 설정, 04 문서). 라이선스·출처는 `release-<태그>.manifest` 에 | 승인 매체, 해시 검증. 파일이 크므로(수 GB~) 반입 매체 용량을 확인 |
| 업데이트 확인 | - | JVM·Python·nginx·pdf.js·서빙 SW 의 업데이트 확인·텔레메트리 비활성. 이미지 기동 후 **허용 목록 밖** 외부 연결 시도 0 확인(AT-36) | - |
| 인증서 상태 확인 | - | 6.6절 | - |
| 시간 동기 | - | 내부 NTP(2.5절) | - |

### 7.4 Containerfile 예시

공통 규칙: 비루트 UID 10001, 읽기 전용 루트에서 동작(쓰기는 `/tmp`와 마운트 경로), 불필요한 셸 도구를 늘리지 않되 헬스체크·점검에 필요한 `curl`, `iproute2` 는 포함, 로케일·타임존 설정, 빌드 인자로 다이제스트 주입. **`HEALTHCHECK` 지시자는 OCI 형식 빌드에서 무시될 수 있으므로 쓰지 않고 Quadlet 의 `HealthCmd=` 로 정의한다 [확인 필요]**.

웹 이미지는 **경로에 따라 둘 중 하나**다. **경로 S(잠정 기본)** 는 아래 `Containerfile.web.tomcat`(인수 WAR + Tomcat 9), **경로 H·C(폴백)** 는 `Containerfile.web`(신규 구현 JAR)이다. 구성은 [10 문서](10_소스_인수_이식_계획.md)의 P-2(컨테이너화)와 같아야 하며, 인수 스택의 JDK·Servlet 요구는 G0 의 PoC 로 확정한다 [확인 필요].

```dockerfile
# Containerfile.web  — 경로 H·C(신규 구현 JAR). 인터넷 영역(또는 사내 미러가 있는 빌드 서버)에서 빌드
ARG BUILD_BASE=<빌드 베이스>@sha256:<다이제스트>     # maven + JDK 21
ARG RUN_BASE=<런타임 베이스>@sha256:<다이제스트>     # temurin JRE 21

FROM ${BUILD_BASE} AS build
WORKDIR /src
COPY pom.xml ./
COPY src ./src
# 사내 미러 또는 사전 채운 로컬 저장소를 쓰면 오프라인 빌드: mvn -o -B -DskipTests package
RUN mvn -B -DskipTests package

FROM ${RUN_BASE}
ENV TZ=Asia/Seoul LANG=ko_KR.UTF-8 LC_ALL=ko_KR.UTF-8 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -Duser.timezone=Asia/Seoul -Dfile.encoding=UTF-8 -Djava.security.egd=file:/dev/urandom"
RUN groupadd -g 10001 pps && useradd -u 10001 -g 10001 -M -d /app -s /sbin/nologin pps \
 && apt-get update && apt-get install -y --no-install-recommends curl iproute2 locales ca-certificates \
 && sed -i 's/# ko_KR.UTF-8/ko_KR.UTF-8/' /etc/locale.gen && locale-gen \
 && rm -rf /var/lib/apt/lists/*
COPY ca-root.pem /usr/local/share/ca-certificates/pps-internal-ca.crt
RUN update-ca-certificates && keytool -importcert -noprompt -trustcacerts -alias pps-internal-ca \
      -file /usr/local/share/ca-certificates/pps-internal-ca.crt -cacerts -storepass changeit   # JDK 배포본의 공개된 기본 cacerts 암호(비밀 아님, 배포본이 다르면 [확인 필요]). 운영 비밀 값으로 쓰지 않는다
COPY --from=build /src/target/pps-web.jar /app/pps-web.jar
COPY healthcheck.sh /app/healthcheck.sh
RUN chmod 0555 /app/healthcheck.sh
USER 10001:10001
WORKDIR /app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/pps-web.jar"]
# 헬스체크 스크립트 예: curl -fsS --max-time 3 http://127.0.0.1:8080${APP_CONTEXT_PATH}/health/ready
```

```dockerfile
# Containerfile.web.tomcat  — 경로 S(인수 WAR + Tomcat 9). 인터넷 영역에서 빌드하고, WAR 는 오프라인 Maven 빌드(10 문서 P-1)의 산출물
ARG RUN_BASE=<Tomcat 9.0.x JRE 베이스>@sha256:<다이제스트>     # 공식 Tomcat 9.0 계열 [확인 필요: 인수 스택의 JDK 요구는 10 문서 AC-08 로 확정]
FROM ${RUN_BASE}
ENV TZ=Asia/Seoul LANG=ko_KR.UTF-8 LC_ALL=ko_KR.UTF-8 \
    CATALINA_OPTS="-XX:MaxRAMPercentage=70 -Duser.timezone=Asia/Seoul -Dfile.encoding=UTF-8 -Djava.security.egd=file:/dev/urandom"
RUN groupadd -g 10001 pps && useradd -u 10001 -g 10001 -M -d /usr/local/tomcat -s /sbin/nologin pps \
 && apt-get update && apt-get install -y --no-install-recommends curl iproute2 locales tzdata ca-certificates \
 && sed -i 's/# ko_KR.UTF-8/ko_KR.UTF-8/' /etc/locale.gen && locale-gen \
 && rm -rf /var/lib/apt/lists/* \
 && rm -rf /usr/local/tomcat/webapps/* /usr/local/tomcat/webapps.dist      # manager·examples·docs·기본 ROOT 제거(ARCH-06·IS-12: 관리 콘솔 비노출)
COPY ca-root.pem /usr/local/share/ca-certificates/pps-internal-ca.crt
RUN update-ca-certificates && keytool -importcert -noprompt -trustcacerts -alias pps-internal-ca \
      -file /usr/local/share/ca-certificates/pps-internal-ca.crt -cacerts -storepass changeit   # LDAPS 용. 공개된 기본 cacerts 암호(비밀 아님), 배포본이 다르면 [확인 필요]
# 인수 WAR 를 풀어서 둔다(읽기 전용 루트에서 기동 때 WAR 를 풀지 않으려고 unpackWARs=false 와 함께 쓴다). 컨텍스트 경로는 /pps-industry (ADR-09)
COPY pps-industry.war /tmp/pps-industry.war
RUN mkdir -p /usr/local/tomcat/webapps/pps-industry && cd /usr/local/tomcat/webapps/pps-industry \
 && jar xf /tmp/pps-industry.war && rm -f /tmp/pps-industry.war
# server.xml: HTTP 커넥터 8080 만(AJP 없음), <Server port="-1"> 로 종료 포트 끔, ErrorReportValve showReport/showServerInfo=false,
#   RemoteIpValve 는 프록시 대역(pps-front, 10.89.60.0/24)에서 온 X-Forwarded-* 만 신뢰(5.6절)
COPY tomcat/server.xml /usr/local/tomcat/conf/server.xml
COPY healthcheck.sh /app/healthcheck.sh
RUN chmod 0555 /app/healthcheck.sh \
 && chown -R 10001:10001 /usr/local/tomcat/webapps /usr/local/tomcat/conf
USER 10001:10001
WORKDIR /usr/local/tomcat
EXPOSE 8080
CMD ["catalina.sh", "run"]
# 읽기 전용 루트: 쓰기 경로 /usr/local/tomcat/{work,temp,logs}·/tmp 는 유닛의 Tmpfs= 로 둔다(8.5절). 로그는 stdout(저널·json-file)
# 헬스체크 스크립트 예: curl -fsS --max-time 3 http://127.0.0.1:8080/pps-industry/health/ready  — 이 경로(02 문서 F11)가 인수 WAR 에 없으면 P-3·P-5 에서 추가한다 [확인 필요]
```

```dockerfile
# Containerfile.worker
ARG RUN_BASE=<런타임 베이스>@sha256:<다이제스트>     # python 3.12 slim
FROM ${RUN_BASE} AS build
WORKDIR /build
COPY requirements.lock ./
COPY wheelhouse ./wheelhouse                         # 인터넷 영역에서 `pip download` 로 미리 받은 휠
RUN python -m venv /opt/venv && /opt/venv/bin/pip install --no-index --find-links=./wheelhouse -r requirements.lock

FROM ${RUN_BASE}
ENV TZ=Asia/Seoul LANG=ko_KR.UTF-8 LC_ALL=ko_KR.UTF-8 \
    PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PATH=/opt/venv/bin:$PATH \
    # TRANSFORMERS_OFFLINE 은 효력을 확인하지 못했다: 두되 가정하지 않는다(8.8절 pps-llm.env 와 같다)
    HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1
RUN groupadd -g 10001 pps && useradd -u 10001 -g 10001 -M -d /app -s /sbin/nologin pps \
 && apt-get update && apt-get install -y --no-install-recommends curl iproute2 tzdata locales ca-certificates \
 && sed -i 's/# ko_KR.UTF-8/ko_KR.UTF-8/' /etc/locale.gen && locale-gen \
 && rm -rf /var/lib/apt/lists/*
COPY ca-root.pem /usr/local/share/ca-certificates/pps-internal-ca.crt
RUN update-ca-certificates
COPY --from=build /opt/venv /opt/venv
COPY src /app/src
COPY healthcheck.sh /app/healthcheck.sh
RUN chmod 0555 /app/healthcheck.sh
USER 10001:10001
WORKDIR /app/src
EXPOSE 8081
ENTRYPOINT ["python", "-m", "pps_worker"]
# EXPOSE 8081 = LawGateway 내부 HTTP(문서용 표시일 뿐 호스트에 게시하지 않는다, 8.6절). 법제처·LLM 호출 어댑터가 이 이미지 안에 있다(ADR-16)
# 신뢰 번들(SSL_CERT_FILE·LAW_API_CA_BUNDLE·LLM_CA_BUNDLE)은 이미지가 아니라 유닛의 환경 파일에서 준다(6.8절·8.6절). 경로 오타는 조용히 공개 CA 로 되돌아가므로 이미지에 박지 않는다
# 헬스체크: 하트비트 파일 갱신 시각(예: /tmp/pps-worker.heartbeat 가 120초 이내) 확인 — 04 문서의 스케줄러 설계와 맞춘다
```

```dockerfile
# Containerfile.db  — 공식 이미지 위에 얹는 최소 변경
ARG DB_BASE=<postgres 베이스>@sha256:<다이제스트>
FROM ${DB_BASE}
RUN apt-get update && apt-get install -y --no-install-recommends locales tzdata \
 && sed -i 's/# ko_KR.UTF-8/ko_KR.UTF-8/' /etc/locale.gen && locale-gen && rm -rf /var/lib/apt/lists/*
ENV TZ=Asia/Seoul LANG=ko_KR.UTF-8
COPY initdb.d/ /docker-entrypoint-initdb.d/          # 역할(pps_web, pps_worker) 생성: /run/secrets/* 를 읽는다
# 읽기 전용 루트에서 소켓 디렉터리를 /tmp 로 옮기고 기본 설정을 인자로 고정한다
CMD ["postgres", "-c", "unix_socket_directories=/tmp", "-c", "timezone=Asia/Seoul", "-c", "log_timezone=Asia/Seoul", "-c", "listen_addresses=*"]
```

```dockerfile
# Containerfile.proxy
ARG PROXY_BASE=<nginx unprivileged alpine>@sha256:<다이제스트>
FROM ${PROXY_BASE}
USER root
RUN addgroup -g 10001 pps && adduser -D -u 10001 -G pps -H pps && apk add --no-cache tzdata
ENV TZ=Asia/Seoul
# 정적 파일: 웹 빌드 산출물(css, js, images) + 글꼴(woff2) + pdf.js 번들. 경로 = /usr/share/pps/static/pps-industry/...
COPY static/ /usr/share/pps/static/pps-industry/
# 기본 설정(마운트로 덮어쓸 수 있다): 7.5절의 파일 4개
COPY nginx/ /etc/nginx/pps/
USER 10001:10001
EXPOSE 8443
CMD ["nginx", "-c", "/etc/nginx/pps/nginx.conf", "-g", "daemon off;"]
```

- 위 예시는 Debian/Alpine 계열 패키지 명령을 쓴다. UBI 베이스를 쓰면 `microdnf` 로 바꾼다.
- `pps-db.env`(예, 비밀 없음): `POSTGRES_USER=pps_admin`, `POSTGRES_DB=pps`, `POSTGRES_PASSWORD_FILE=/run/secrets/pps_db_admin_password`, `PGDATA=/var/lib/postgresql/data/pgdata`, `POSTGRES_INITDB_ARGS=--encoding=UTF8 --locale=ko_KR.UTF-8`, `TZ=Asia/Seoul`. 정렬 규칙(`ko_KR` 대 ICU)은 DB 설계에서 확정한다 **[확인 필요]**.
- `pps-web.env` 의 `APP_CONTEXT_PATH=/pps-industry`(00 문서 3.1절), `pps-worker.env` 의 `LLM_BASE_URL=http://pps-llm:8000/v1` 등 변수명은 **예시**이며 06 개발 문서와 맞춘다. 외부 연동 키(`LAW_API_*`, `LLM_*`)와 공통 키(`PPS_PUBLIC_PORT` 등)의 이름·기본값은 00 문서 3.4절이 정본이고 8.2·8.6절에 모았다. 비밀은 파일 경로(`*_FILE`)로만 준다(9절).
- **웹 이미지에 포트 번호(6443)를 굽지 않는다.** 게시 포트는 환경 파일의 `PPS_PUBLIC_PORT`·`PPS_PUBLIC_BASE_URL`·`PPS_ALLOWED_ORIGINS` 로만 준다(5.7절 ⑤). 그래야 포트를 바꿀 때 이미지를 다시 빌드하지 않는다(ADR-14).
- 경로 S 의 `Containerfile.web.tomcat` 은 **예시**이며 최종은 G0 의 PoC(10 문서)로 확정한다. 인수 WAR 가 `javax.*`(Servlet 4.0) 이면 Tomcat 9 이어야 하고 10 이상으로 올리면 동작하지 않는다 [추정: 10 문서 AC-08].

### 7.5 프록시 설정 파일 (nginx 계열)

위치: `/srv/pps/app/proxy/` (컨테이너 `/etc/nginx/pps/`, 읽기 전용 마운트). 파일 5개: `nginx.conf`, `proxy-base.conf`, 응답 헤더 3종 `headers-app.conf`·`headers-pdfjs.conf`·`headers-file.conf`. 설정을 바꾸면 `podman exec pps-proxy nginx -t && podman exec pps-proxy nginx -s reload`.

```nginx
# nginx.conf
worker_processes  auto;
pid               /tmp/nginx.pid;
error_log         /dev/stderr warn;
events { worker_connections 2048; }

http {
    include       /etc/nginx/mime.types;
    default_type  application/octet-stream;
    charset       utf-8;
    server_tokens off;                                   # 버전 비노출([ARCH-06] 개선)

    # 읽기 전용 루트 파일시스템: 임시 경로는 모두 /tmp (tmpfs)
    client_body_temp_path /tmp/client_temp;
    proxy_temp_path       /tmp/proxy_temp;
    fastcgi_temp_path     /tmp/fastcgi_temp;
    uwsgi_temp_path       /tmp/uwsgi_temp;
    scgi_temp_path        /tmp/scgi_temp;

    # 요청 번호: 프록시가 UUID 형태(8-4-4-4-12)로 만든다. 클라이언트가 보낸 X-Request-Id 는 쓰지 않는다(02 문서 §9.7)
    map $request_id $pps_req_id {
        "~^(?<a>.{8})(?<b>.{4})(?<c>.{4})(?<d>.{4})(?<e>.{12})$"  "$a-$b-$c-$d-$e";
        default $request_id;
    }
    # 게시 포트(5.7절). **포트 번호가 나타나는 곳은 이 한 줄뿐이다** — 아래 평문 안내·X-Forwarded-Port 가 이 변수를 읽는다. 컨테이너 안의 listen 8443 은 바뀌지 않는다.
    # map 변수는 쓰는 순간 계산되므로 error_page 497 의 안내 문구에서도 값이 나온다(server 수준 set 은 497 처리에서 아직 실행되지 않을 수 있다)
    map $host $pps_public_port { default 6443; }
    # 접근 로그(한 줄 JSON, 05 문서 §8.1): 시각은 KST 오프셋 포함, **쿼리 문자열은 남기지 않는다**($uri 만) — Q&A 검색어 등 개인정보 유입 방지
    log_format pps_json escape=json
        '{"time":"$time_iso8601","request_id":"$pps_req_id","remote_addr":"$remote_addr","method":"$request_method",'
        '"path":"$uri","status":$status,"bytes":$body_bytes_sent,"request_time":$request_time,'
        '"upstream_time":"$upstream_response_time","ua":"$http_user_agent"}';
    access_log /var/log/pps/access.log pps_json;

    # 요청 크기·시간 제한 (업로드 기능이 관찰되지 않았으므로 작게 [제안])
    client_max_body_size        2m;
    client_header_timeout       15s;
    client_body_timeout         15s;
    send_timeout                60s;
    keepalive_timeout           30s;
    large_client_header_buffers 4 16k;
    limit_conn_zone $binary_remote_addr zone=pps_conn:10m;
    limit_req_zone  $binary_remote_addr zone=pps_req:10m rate=30r/s;

    # 압축: 원본은 압축이 꺼져 있었다([ARCH-09]). CSRF 토큰이 HTML 에 들어가면 토큰 마스킹(05 문서)과 함께 쓴다(BREACH).
    gzip on; gzip_comp_level 5; gzip_min_length 1024; gzip_vary on;
    gzip_types text/html text/css application/javascript application/json image/svg+xml;

    # TLS (6.4절)
    ssl_protocols              TLSv1.2 TLSv1.3;
    ssl_ciphers                ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305;
    ssl_prefer_server_ciphers  off;
    ssl_session_cache          shared:SSL:10m;
    ssl_session_timeout        1d;
    ssl_session_tickets        off;
    ssl_stapling               off;                      # 6.6절: 폐쇄망에는 OCSP 응답기가 없다

    # 컨테이너 내부 전용 헬스 리스너(호스트에 게시하지 않는다)
    server {
        listen 127.0.0.1:8081;
        access_log off;
        location = /healthz { default_type text/plain; return 200 "ok\n"; }
    }

    server {
        listen 8443 ssl;
        http2 on;                                        # nginx 1.25.1 이상. 더 낮으면 `listen 8443 ssl http2;`
        server_name <호스트 FQDN> _;
        ssl_certificate      /etc/pps-certs/fullchain.pem;
        ssl_certificate_key  /etc/pps-certs/pps.key;
        error_page 497 =400 @plain_http;                     # 평문 HTTP 로 게시 포트에 온 요청: 400 (05 §4.2). 301 리다이렉트는 승인 뒤: `error_page 497 =301 https://$http_host$request_uri;` (클라이언트가 보낸 host:port 를 그대로 써서 포트 무관)
        location @plain_http { default_type text/plain; return 400 "HTTPS 로 접속하십시오: https://<호스트 FQDN>:$pps_public_port/\n"; }

        limit_conn pps_conn 50;
        limit_req  zone=pps_req burst=60 nodelay;

        # 이름을 다시 해석하도록 resolver + 변수 사용(4.3절). 주소는 podman exec pps-proxy cat /etc/resolv.conf 로 확인 [확인 필요]
        resolver 10.89.60.1 valid=10s ipv6=off;
        resolver_timeout 3s;
        set $pps_web "pps-web:8080";

        # 허용 메서드는 GET, POST, HEAD 만(05 문서 H-19). TRACE·PUT·DELETE·CONNECT 는 거부
        if ($request_method !~ ^(GET|POST|HEAD)$) { return 405; }

        location = / { return 302 /pps-industry/; }      # 컨텍스트 경로 유지(ADR-09)

        # 외부에 노출하지 않는 경로: 컨테이너 안 헬스(02 문서 F11)와 관리 엔드포인트 → 404 (05 문서 H-19)
        location ~ ^/pps-industry/(health|actuator) { return 404; }

        # pdf.js 뷰어: 같은 출처 iframe, 뷰어 전용 CSP(wasm 허용). ^~ 이므로 아래 정규식 location 보다 우선
        location ^~ /pps-industry/js/pdfjs/ {
            root /usr/share/pps/static;
            include /etc/nginx/pps/headers-pdfjs.conf;
            add_header Cache-Control "public, max-age=3600" always;
            try_files $uri =404;
        }

        # 정적 파일: 프록시가 직접 서비스(P-04). 파일명에 내용 해시가 있으면 1년 immutable(05 문서 §4.1). 해시가 없는 동안은 max-age=3600 으로 낮춘다([ARCH-11])
        location ~ ^/pps-industry/(css|js|images|fonts)/ {
            root /usr/share/pps/static;
            include /etc/nginx/pps/headers-app.conf;
            add_header Cache-Control "public, max-age=31536000, immutable" always;   # 해시 파일명일 때. 아니면 "public, max-age=3600"
            access_log off;
            try_files $uri =404;
        }

        # 법령 파일(PDF·HWP) 응답: 05 문서 §4.1 의 파일 응답 헤더로 프록시가 최종 값을 정한다
        location ~ ^/pps-industry/report/aiReportLawFile\.do$ {
            include /etc/nginx/pps/proxy-base.conf;
            include /etc/nginx/pps/headers-file.conf;
            proxy_read_timeout 120s;
            proxy_pass http://$pps_web;
        }

        # 엑셀 내려받기(*Excel.do): 즉석 생성이라 읽기 제한을 늘린다(관찰 2.5초대, [제안] 180초)
        location ~ ^/pps-industry/.+Excel\.do$ {
            include /etc/nginx/pps/proxy-base.conf;
            include /etc/nginx/pps/headers-app.conf;
            add_header Cache-Control "no-store" always;
            proxy_read_timeout 180s;
            proxy_buffering off;
            proxy_pass http://$pps_web;
        }

        # CSP 위반 보고 수신(05 문서 §4.1): 본문 작게, 속도 제한은 서버 공통 limit_req 를 따른다
        location = /pps-industry/csp-report {
            include /etc/nginx/pps/proxy-base.conf;
            include /etc/nginx/pps/headers-app.conf;
            add_header Cache-Control "no-store" always;
            client_max_body_size 16k;
            proxy_pass http://$pps_web;
        }

        # 업무 화면·API (SSR, .do)
        location /pps-industry/ {
            include /etc/nginx/pps/proxy-base.conf;
            include /etc/nginx/pps/headers-app.conf;
            add_header Cache-Control "no-store" always;
            proxy_pass http://$pps_web;
        }

        location / { return 404; }
    }
}
```

```nginx
# proxy-base.conf  (업스트림으로 넘기는 location 이 공통으로 include)
proxy_http_version 1.1;
proxy_set_header Host               $http_host;
proxy_set_header X-Forwarded-For    $remote_addr;        # 클라이언트가 보낸 값은 버린다(앞단 프록시가 없는 구성)
proxy_set_header X-Forwarded-Proto  https;
proxy_set_header X-Forwarded-Port   6443;
proxy_set_header X-Request-Id       $pps_req_id;         # 클라이언트 값을 덮어쓴다
proxy_set_header Connection         "";
proxy_connect_timeout 5s;
proxy_send_timeout    60s;
proxy_read_timeout    60s;
# 프록시가 최종 값을 정한다(05 문서 §4.1): 앱이 낸 같은 이름의 헤더는 버리고 아래 headers-*.conf 의 값만 나간다
proxy_hide_header X-Powered-By;
proxy_hide_header Server;
proxy_hide_header Via;
proxy_hide_header Cache-Control;
proxy_hide_header Content-Security-Policy;
proxy_hide_header X-Frame-Options;
proxy_hide_header X-Content-Type-Options;
proxy_hide_header Referrer-Policy;
proxy_hide_header Permissions-Policy;
proxy_hide_header Strict-Transport-Security;
```

```nginx
# headers-app.conf  — 일반 화면·JSON·엑셀·정적 자원. 값은 05 문서 §4.1 이 정본이다.
# add_header 는 location 단위로 상속이 끊기므로 헤더가 필요한 모든 location 에서 include 한다. Cache-Control 은 location 별로 따로 둔다.
# HSTS(P-06): 시범 2주는 max-age=300, 인증서·접속 문제가 없음을 확인하면 31536000. includeSubDomains·preload 는 쓰지 않는다.
#   같은 FQDN 의 다른 포트에 평문 서비스가 있으면 브라우저가 그쪽을 HTTPS 로 올려 접속이 막히므로 먼저 확인한다(05 문서 §4.1, Q-09·Q-10).
add_header Strict-Transport-Security "max-age=300" always;
# CSP 도입 순서(05 문서 §4.1): 시험 환경에서는 헤더 이름을 Content-Security-Policy-Report-Only 로 바꿔 위반 0건을 만든 뒤 강제로 전환한다.
add_header Content-Security-Policy "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; frame-src 'self'; form-action 'self'; base-uri 'none'; object-src 'none'; frame-ancestors 'none'; manifest-src 'self'; report-uri /pps-industry/csp-report" always;
add_header X-Content-Type-Options        "nosniff" always;
add_header X-Frame-Options               "DENY" always;
add_header Referrer-Policy               "same-origin" always;
add_header Permissions-Policy            "camera=(), microphone=(), geolocation=(), payment=(), usb=(), serial=(), bluetooth=(), display-capture=(), clipboard-write=(self)" always;
add_header Cross-Origin-Opener-Policy    "same-origin" always;
add_header Cross-Origin-Resource-Policy  "same-origin" always;
# Cache-Control 은 이 파일에 두지 않는다: location 마다 값이 달라(no-store, 정적 immutable, 파일 private) 중복 헤더를 피하려고 각 location 에서 한 번만 쓴다
```

```nginx
# headers-pdfjs.conf  — /pps-industry/js/pdfjs/ (같은 출처 iframe 으로만 보임). 05 문서 §4.1 의 뷰어 값
add_header Strict-Transport-Security "max-age=300" always;
add_header Content-Security-Policy "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; style-src 'self'; img-src 'self' blob: data:; media-src blob:; font-src 'self' data:; connect-src 'self' blob: data:; base-uri 'none'; form-action 'none'; frame-ancestors 'self'" always;
add_header X-Content-Type-Options "nosniff" always;
add_header X-Frame-Options        "SAMEORIGIN" always;
add_header Referrer-Policy        "same-origin" always;
```

```nginx
# headers-file.conf  — 법령 파일(PDF·HWP) 응답. Content-Disposition 은 앱이 정한다(PDF=inline 뷰어용, HWP=attachment)
add_header Strict-Transport-Security "max-age=300" always;
add_header Content-Security-Policy "default-src 'none'; sandbox" always;
add_header X-Content-Type-Options "nosniff" always;
add_header Cache-Control          "private, no-store" always;
```

설계 근거와 주의:
- **헤더 값의 정본은 [05 §4.1](05_보안_운영_설계.md)**이다. 이 절은 그 값을 nginx 문법으로 옮긴 것이며 값이 바뀌면 05 문서를 먼저 고친다. 원본은 인라인 스크립트·`style=`·`on*=` 이 0개라 엄격한 CSP 를 바로 적용할 수 있다([ARCH-05·15](../01_소스분석/07_아키텍처_기술스택_보안점검.md)). 새 구현이 인라인 코드를 만들면 CSP 위반이 된다(06·08 문서와 합의).
- **`Cache-Control` 중복 주의**: nginx 는 같은 블록 안 `add_header` 를 모두 보내므로 `Cache-Control` 을 공통 include 에 두면 location 별 값과 겹쳐 헤더가 2개가 된다. 그래서 `headers-*.conf` 에서 빼고(`headers-file.conf` 는 파일 응답 전용이라 예외) location 마다 한 번만 쓴다(HTML·JSON·엑셀=`no-store`, 정적=`public, max-age=31536000, immutable`(해시 파일명) 또는 `3600`, 법령 파일=`private, no-store`). 법령 파일 location 의 `headers-file.conf` 가 이미 `Cache-Control` 을 내므로 그 location 에는 별도 줄을 두지 않았다. **대상 서버에서 `curl -sI` 로 응답마다 `Cache-Control` 이 하나인지 확인한다(AT-14)**.
- **법령 파일 경로(`aiReportLawFile.do`)는 원본 분석에서 관찰한 이름이다**([10 이슈 목록](../01_소스분석/10_종합_엔드포인트_이슈목록.md), 02 문서 C1 과 같은 경로이며 다르면 이 location 을 고친다 **[확인 필요]**).
- 뷰어 CSP 는 05 문서가 "반입한 pdf.js 버전에서 위반 보고가 나오는 항목은 [확인 필요]"라 했다. 대상 번들로 브라우저 콘솔의 CSP 위반을 확인하고(AT-37), 필요하면 `style-src` 등을 최소한으로만 넓힌다. 뷰어 HTML 의 자체 메타 CSP 와 헤더 CSP 는 둘 다 만족해야 한다(08 문서).
- `frame-ancestors 'none'` + `X-Frame-Options: DENY` 인 일반 화면에서 법령 PDF 뷰어(같은 출처 iframe)는 `/pps-industry/js/pdfjs/` 경로의 별도 헤더(`'self'`)로만 보인다. 뷰어를 여는 부모 화면은 `frame-src 'self'` 로 허용된다.
- **요청 번호**: 프록시가 `$request_id` 에서 만든 UUID 형태 값을 `X-Request-Id` 로 앱에 넘기고 접근 로그의 `request_id` 에 쓴다([02 §9.7](02_아키텍처_설계.md)). 앱 로그·감사 행·오류 화면이 같은 값을 쓰는지는 06 문서와 합의 사항이다. 원본은 입력 오류를 502 로 돌려줬다([ARCH-08](../01_소스분석/07_아키텍처_기술스택_보안점검.md)). 새 구현은 400 을 돌려주어야 하며, 프록시가 502/504 를 내는 것은 업스트림 장애일 때뿐이어야 한다.
- 이 설정 파일의 nginx 지시어 중 `http2 on;` 은 1.25.1 이상이다. 베이스 이미지 버전에 맞춰 7.4절의 `PROXY_BASE` 를 고른다. `nginx -t` 로 문법을 확인하고, **지시어 호환(`map` 정규식 이름 캡처, `escape=json`)은 대상 이미지의 nginx 버전에서 시험한다 [확인 필요]**.

---

## 8. Quadlet 유닛 전체 세트

### 8.1 파일 목록과 서비스 이름

위치(프로파일 Q): `/home/ppsrun/.config/containers/systemd/` (참고자료 2항: rootless 유닛 위치). 파일을 만든 뒤 `systemctl --user daemon-reload` 가 생성기를 실행한다. **프로파일 R(rootful)** 은 같은 컨테이너를 `podman run` 서비스(`/etc/systemd/system/pps-*.service`, 17.5절)로 띄운다. 이 절의 유닛을 rootful Quadlet(`/etc/containers/systemd/`, R-1 §6.1 형태 A)에 그대로 쓸 수 있는지는 서버에서 시험해 정한다 [확인 필요: cgroup v1 에서 Quadlet 이 실제로 기동되는지, R-1 §6.1].

**이 절의 유닛 본문은 Podman 4.9.4(RHEL 8 빌드)도 해석하는 표기(교집합)로 썼다**(P-11): `Memory=` 대신 `PodmanArgs=--memory=`, `After=`·`Requires=` 에는 `.service` 이름. 4.9.4 에서 효과가 달라지는 것은 `Notify=healthy` 하나이며 8.10절에 모았다.

| 파일 | 만들어지는 서비스 | 필수 | 절 |
|---|---|---|---|
| `pps-front.network` | `pps-front-network.service` | 필수 | 4.2 |
| `pps-back.network` | `pps-back-network.service` | 필수 | 4.2 |
| `pps-egress.network` | `pps-egress-network.service` | **기본 세트**(ADR-16: 법제처·LLM 호출의 유일한 출구). `LAW_API_MODE=import` 이고 LLM 이 같은 호스트일 때만 생략 | 4.2, 4.7 |
| `pps-worktmp.volume` | `pps-worktmp-volume.service` | 필수 | 8.3 |
| `pps-llmcache.volume` | `pps-llmcache-volume.service` | `pps-llm` 사용 시(배치 a) | 8.3 |
| `pps-db.container` | `pps-db.service` | 필수 | 8.4 |
| `pps-web.container` | `pps-web.service` | 필수 | 8.5 |
| `pps-worker.container` | `pps-worker.service` | 필수. 기본으로 `pps-back` + `pps-egress` 에 붙고, 8081(LawGateway)은 호스트에 게시하지 않는다 | 8.6 |
| `pps-proxy.container` | `pps-proxy.service` | 필수. 호스트 게시 포트는 이 유닛의 `PublishPort=` 한 줄뿐이다(5.7절) | 8.7 |
| `pps-llm.container` | `pps-llm.service` | 선택(배치 a: 같은 호스트의 vLLM 만) | 8.8 |

릴리스 유닛 사본은 위 10개 파일(`.network` 3, `.volume` 2, `.container` 5)이다. 환경 파일(`/srv/pps/app/env/*.env`, 비밀 없음)의 키는 8.2절, 유닛 사이의 기동 순서는 8.9절, 이 유닛을 그대로 쓰지 못하는 호스트(Podman 4.9.4·cgroup v1·sudo 금지 등)의 대체 표기는 8.10절과 17절이다.

### 8.2 설계 원칙과 사용한 키

| 원칙 | 구현 | 근거 |
|---|---|---|
| 호환(NFR-C-03) | 본문 유닛은 **Podman 4.9.4 도 해석하는 표기(교집합)** 를 쓴다(P-11). 아래 키 표의 "4.9.4" 열은 R-1 §2 의 도입 버전 조사(태그별 man·4.9.4 소스)로 채웠다. **모르는 키가 있으면 그 유닛이 생성되지 않는다**(4.9.4 의 dryrun 메시지: `unsupported key '<키>' in group '<그룹>'`, R-1 §3.3). 반영 전에 8.9절 dryrun 으로 확인한다 | 00 문서 3.3절 호환 규칙, R-1 §2~§3 |
| 기동 순서 | `After=`/`Requires=` 에는 **서비스 이름**(`pps-db.service`)을 쓴다(`.container` 이름 번역은 5.5.0 부터라 4.9.4 에서는 순서 의존이 걸리지 않는다). DB·웹에 `HealthCmd` + `Notify=healthy`(5.0.0 부터. **4.9.4 는 오류·경고 없이 거짓으로 처리**해 "healthy 가 될 때까지 기다림"이 사라진다 → 8.10절). "기동 순서"이지 "쿼리 가능" 보장은 아니므로 헬스체크가 쿼리 가능 여부를 본다 | 참고자료 2-2, R-1 §2.1·§3.1 (정확한 시퀀스는 대상 서버에서 확인: 8.9절) |
| 재시작·정지 | `Restart=always`, `RestartSec=5s`, 헬스 실패는 `HealthOnFailure=kill` → systemd 가 재시작. **정지 예산**: `TimeoutStopSec` 은 systemd 가 기다리는 총 시간이고, 컨테이너 안 프로세스에 SIGTERM 을 준 뒤 SIGKILL 까지의 시간은 Podman 의 stop timeout(기본 10초)이다. 안에서 정리에 10초보다 오래 걸리는 것(DB 체크포인트, 진행 중 배치)은 `PodmanArgs=--stop-timeout=<초>` 로 늘리고 `TimeoutStopSec` 을 그보다 크게 둔다 | 참고자료 2-4, R-3 L-16 [인접 기록] |
| 자원 | 컨테이너마다 `PodmanArgs=--memory=<값>`(`Memory=` 는 5.5.0 부터라 4.9.4 에서 유닛이 생성되지 않는다), `PidsLimit=`(4.7.0 부터) 명시. CPU 상한은 직접 대응 키가 없어 기본 미사용(필요 시 `PodmanArgs=--cpus=N`, cpu 컨트롤러 위임 필요). **cgroup v1 + rootless 이면 이 한도가 경고만 남기고 버려진다**(2.1절) — 그런 호스트는 프로파일 R | 참고자료 2-9, 3.2절, R-1 §4.2 |
| 최소 권한 | `ReadOnly=true`, `Tmpfs=/tmp`, `DropCapability=ALL`, `NoNewPrivileges=true`(기본 false 이므로 명시), 비루트 `User=`. 프로파일 R 에서는 컨테이너 탈출이 곧 호스트 root 이므로 이 항목이 **필수**다(17.10절) | 참고자료 2-9, R-1 §6.5 |
| 비밀 | `Secret=...,type=mount` 로 파일 주입. 환경 변수로 비밀을 주지 않는다. **예외 한 곳**: vLLM 은 키를 `--api-key` 인자 또는 환경 변수 `VLLM_API_KEY` 로만 받으므로(R-2 §A.1) `pps-llm` 만 `type=env` 시크릿을 쓴다(8.8절) | 9절 |
| 외부 호출 | 호스트 밖으로 나가는 길은 `pps-worker` 의 `pps-egress` 한 곳(ADR-16). `LAW_API_*`·`LLM_*` 환경 키와 시크릿 `pps_law_oc`·`pps_llm_key` 는 `pps-worker` 에만 준다. `pps-web` 에는 `LAW_GATEWAY_URL` 만 준다. 게시 포트는 `pps-proxy` 의 한 줄뿐(5.7절) | 00 문서 3.4절, 06 §4.2 설정 규칙 (5) |
| 이미지 | `Image=...@sha256:` 고정, 폐쇄망이므로 로컬 적재 우선. `AutoUpdate=` 미사용. `Pull=never`(4.6.0 부터)는 이미지를 로컬에 적재한 뒤 주석을 풀면 레지스트리 접속 시도를 막는다(`pps-llm` 은 처음부터 켠다) | 7.2절, P-02, R-1 §2.1 |

"4.9.4" 열은 R-1 §2 의 조사(태그별 `podman-systemd.unit.5.md` 와 4.9.4 소스 `quadlet.go` 대조, 서버 실측이 아니다)다. 도입 버전은 "그 태그의 man 에 처음 실린 버전"이다(공식 문서에는 "Added in" 표기가 없다).

| 키 | 용도 | 확인(참고자료·6.2.1 dryrun) | 4.9.4 (R-1 §2) |
|---|---|---|---|
| `[Container]` `Image`, `ContainerName`, `Network=x.network`, `PublishPort`, `EnvironmentFile`, `Volume=`, `Tmpfs`, `ReadOnly`, `NoNewPrivileges`, `DropCapability`, `AddCapability`, `User`, `Group`, `PodmanArgs`, `Exec`, `AddDevice` | 컨테이너 정의 | 참고자료 3, 4, 9, 10항 | **예**(4.4.0 부터). `AddDevice` 는 값을 `--device=` 로 그대로 넘긴다(CDI 이름 가능) |
| `Secret=`(옵션 `uid=`,`gid=`,`mode=` 포함) | 시크릿 주입·파일 소유·권한 | 참고자료 6항(`podman run --secret`) + 6.2.1 dryrun 에서 옵션이 `--secret` 인자로 전달됨. 파일 권한 동작은 미확인 | **예**(4.5.0 부터). 값을 `--secret` 로 그대로 전달. 파일 권한 동작은 **[확인 필요]** |
| `UserNS=keep-id:uid=<n>,gid=<n>` | 호스트 `ppsrun` ↔ 컨테이너 UID 대응 | 6.2.1 dryrun 에서 `--userns keep-id:uid=,gid=` 로 변환(`keep-id` 자체는 참고자료 9항). **실제 소유자 대응은 미확인** | **예**(4.5.0 부터, uid/gid 지정 포함). 실제 대응은 **[확인 필요]**. rootful 에서는 의미가 달라 쓰지 않는다(17.3절) |
| `HealthCmd`, `HealthInterval`, `HealthRetries`, `HealthStartPeriod`, `HealthTimeout`, `HealthOnFailure` / `LogDriver` / `SecurityLabelDisable` | 헬스·로그·SELinux 라벨 분리 | 6.2.1 dryrun: `--health-*`, `--log-driver journald`, `--security-opt label=disable` 로 변환 | **예**(4.5.0 부터). `LogDriver` 대체 `PodmanArgs=--log-driver=journald` |
| `Volume=` 의 `:Z`, `:z`, `:ro`, `,U` | SELinux 라벨·소유자 | 6.2.1 dryrun 에서 `:Z`, `:z`, `:ro,z` 가 `-v` 인자로 전달됨(`,U` 는 시험하지 않음) | **예**(소스가 옵션 부분을 가공 없이 `-v` 로 넘긴다) |
| `Pull=never` | 폐쇄망에서 이미지가 없을 때 레지스트리 접속 시도 방지 | 6.2.1 dryrun 에서 `--pull never` 로 변환 | **예**(4.6.0 부터). 대체 `PodmanArgs=--pull=never` |
| `PidsLimit`, `ShmSize` | 프로세스 수·`/dev/shm` 크기 | 6.2.1 dryrun: `--pids-limit`, `--shm-size` | **예**(4.7.0 부터). `PidsLimit` 은 cgroup v1 + rootless 에서 무시된다(2.1절) |
| `Notify=healthy` | 서비스를 healthy 가 될 때까지 "시작 중"으로 둔다 | 6.2.1 dryrun: `Type=notify`, `--sdnotify=healthy` | **의미가 다르다**(5.0.0 부터). 4.9.4 는 `healthy` 를 거짓으로 보고 `--sdnotify=conmon` 으로 만든다(오류·경고 없음) → 8.10절 |
| `Memory` | 메모리 상한 | 6.2.1 dryrun 은 이전 판 유닛의 `Memory=` 를 `--memory` 로 변환했다(6.2.1 은 지원) | **아니오**(5.5.0 부터). 알 수 없는 키라 유닛이 생성되지 않는다 → `PodmanArgs=--memory=<값>` |
| `[Unit]` `After`, `Requires`, `Wants`, `Description` / `[Service]` `Restart`, `RestartSec`, `TimeoutStartSec`, `TimeoutStopSec` / `[Install]` `WantedBy=default.target` | 순서·재시작·부팅 | 참고자료 2항, 3-3. 6.2.1 dryrun 에서 `After=pps-db.container` 가 `After=pps-db.service` 로 번역됨 | systemd 가 해석하므로 **예**. 단 **`x.container` 이름 번역은 5.5.0 부터**라 `.service` 이름을 쓴다 |
| `[Network]` `NetworkName`, `Internal`, `Subnet`, `Gateway` / `[Volume]` `VolumeName` | 네트워크·볼륨 | 참고자료 3-1, 3-2. 6.2.1 dryrun 에서 `podman network create --subnet … --gateway …` 로 변환 | **예**(`Subnet`·`Gateway`·`Internal` 은 4.4.0 man 부터, `NetworkName`·`VolumeName` 은 4.7.0 부터) |

- **5.4(RHEL 9.6 기본 5.4.0 [참고자료 13항, 중간 확신])에서도 `Memory=` 와 `.container` 의존 이름은 5.5.0 부터라 같은 이유로 쓸 수 없다**(R-1 §2.1). 그래서 교집합 표기를 본문에 둔다. 5.5 이상이면 `Memory=8g`·`After=pps-db.container` 도 된다.
- 위 판정이 틀렸을 때의 증상은 모두 dryrun 에서 `unsupported key '<키>' in group '<그룹>'`(유닛이 아예 생성되지 않음)이거나 조용한 무효(`Notify=healthy`, `.container` 이름)로 나타난다. 8.9절 dryrun 과 `--sdnotify=conmon` 점검이 이를 잡는다.

#### 환경 파일(비밀 없음)과 키

환경 파일은 `/srv/pps/app/env/` 에 둔다. **값에 비밀을 넣지 않는다**(비밀은 시크릿, 9절). 키 이름·기본값의 정본은 00 문서 3.4절이다. 설정 화면(`integration_profile`)에서 바꾸는 값은 환경 파일의 값을 **초기값**으로 쓴다 [확인 필요: 04·06 과 합의]. 외부 연동 키는 `pps-worker.env` 에만 두고 `pps-web.env` 에는 `LAW_GATEWAY_URL` 만 둔다(ADR-16, 06 §4.2 설정 규칙 (5)).

| 파일 | 쓰는 유닛 | 키(기본값) |
|---|---|---|
| `pps-common.env` | 스크립트·점검(컨테이너에 붙이지 않음) | `PPS_PUBLIC_PORT`(6443), `PPS_PUBLIC_BASE_URL`, `APP_CONTEXT_PATH`(`/pps-industry/`), `PPS_ALLOWED_ORIGINS` |
| `pps-web.env` | `pps-web` | 위 공통 키 + `LAW_GATEWAY_URL`(`http://pps-worker:8081`). `LAW_API_*`·`LLM_*` 는 넣지 않는다 |
| `pps-worker.env` | `pps-worker` | 공통 키 + 법제처: `LAW_API_MODE`(`hybrid`\|`direct`\|`import`), `LAW_API_BASE_URL`, `LAW_API_PROXY_URL`(선택), `LAW_API_CA_BUNDLE`, `LAW_API_TIMEOUT_MS`(10000 [제안]), `LAW_API_RATE_PER_MIN`(30 [제안]), `LAW_API_DAILY_CAP`(2000/일 [제안]), `LAW_API_MAX_BYTES`(목록·본문·첨부 상한 MiB, 5,20,50 [제안]), `LAW_API_CONCURRENCY`(2 [제안]), `LAW_API_CACHE_TTL_LIST_S`, `LAW_API_CACHE_TTL_TEXT_S` + LLM: `LLM_ENABLED`, `LLM_PROFILE`, `LLM_BASE_URL`, `LLM_MODEL`, `LLM_TIMEOUT_MS`, `LLM_MAX_TOKENS`, `LLM_TEMPERATURE`(0), `LLM_JSON_MODE`(`off`\|`object`\|`schema`), `LLM_CA_BUNDLE` + `SSL_CERT_FILE`(Python 용 합본, 6.8절) |
| `pps-db.env` | `pps-db` | 7.4절 |
| `pps-llm.env` | `pps-llm`(배치 a) | vLLM 오프라인·통계 차단·캐시 위치(8.8절) |

```text
# /srv/pps/app/env/pps-worker.env (예. 비밀 값은 넣지 않는다. 줄 맨 앞 # 만 주석이다)
TZ=Asia/Seoul
PPS_PUBLIC_PORT=6443
PPS_PUBLIC_BASE_URL=https://<호스트 FQDN>:6443
PPS_ALLOWED_ORIGINS=https://<호스트 FQDN>:6443
APP_CONTEXT_PATH=/pps-industry/
LAW_API_MODE=hybrid
LAW_API_BASE_URL=<법제처 Open API 허용 경로의 기본 주소>
#LAW_API_PROXY_URL=<허용된 프록시 주소>
LAW_API_CA_BUNDLE=/etc/pps/trust/ca-bundle.pem
LAW_API_TIMEOUT_MS=10000
LAW_API_RATE_PER_MIN=30
LAW_API_DAILY_CAP=2000
LAW_API_MAX_BYTES=<목록,본문,첨부 상한 MiB: 04 §3.3.11 에서 확정, 제안 5,20,50>
LAW_API_CONCURRENCY=2
LAW_API_CACHE_TTL_LIST_S=<초: 04 에서 확정>
LAW_API_CACHE_TTL_TEXT_S=<초: 04 에서 확정>
LLM_ENABLED=true
LLM_PROFILE=vllm
LLM_BASE_URL=http://pps-llm:8000/v1
LLM_MODEL=<모델 이름>
LLM_TIMEOUT_MS=<04 에서 확정>
LLM_MAX_TOKENS=<토큰 수>
LLM_TEMPERATURE=0
LLM_JSON_MODE=off
LLM_CA_BUNDLE=/etc/pps/trust/ca-bundle.pem
SSL_CERT_FILE=/etc/pps/trust/ca-bundle.pem
```

- `LLM_BASE_URL` 은 배치 a 가 `http://pps-llm:8000/v1`, 배치 b(기존 vLLM 호스트)는 `https://<내부-IP 또는 이름>:<포트>/v1` 이다(4.7절). `LAW_API_MODE=import` 이거나 `LLM_ENABLED=false` 는 외부 호출 차단 스위치다(NFR-S-09).
- `SSL_CERT_FILE` 은 Python 의 기본 CA 를 **덮어쓰므로** 합본 번들이어야 한다(P-13, 6.8절). 경로 오타는 오류 없이 공개 CA 로 되돌아가니 기동 뒤 6.8절 확인을 한다. 번들 폴더 마운트는 8.6절.
- 시크릿(`pps_law_oc`, `pps_llm_key` 등)의 값은 `/run/secrets/<이름>` 파일(9.1절)이다. 앱이 경로를 환경 변수로 받을 때의 변수 이름(`*_FILE`)은 04·06 과 맞춘다 [확인 필요].

### 8.3 볼륨 유닛

00 문서의 데이터는 호스트 경로(`/srv/pps/*`)로 바인드 마운트한다(운영자가 백업·점검하기 쉽다). Podman 관리 볼륨은 **호스트에서 열어볼 필요가 없는 대용량 임시 공간**에만 쓴다.

```ini
# pps-worktmp.volume : pps-worker 작업 공간(법령 패키지 풀기, 분석 중간 산출물). 백업 대상 아님
[Volume]
VolumeName=pps-worktmp
```

```ini
# pps-llmcache.volume : pps-llm 의 쓰기 캐시(vLLM 캐시 VLLM_CACHE_ROOT, 허브 캐시 HF_HOME 의 자리). pps-llm 을 쓸 때만(배치 a). 백업 대상 아님
[Volume]
VolumeName=pps-llmcache
```

- 이름 있는 볼륨은 바인드 마운트보다 권한 문제가 적다(참고자료 2-8). `pgdata` 를 이름 있는 볼륨으로 바꾸는 대안도 가능하나, 00 문서의 `/srv/pps/pgdata` 규약과 운영자 접근성을 위해 바인드 마운트를 택했다(이 문서 결정, 00 과 충돌 시 conflicts 로 보고).
- 6.0 부터 `podman volume prune` 은 기본이 미사용 **익명** 볼륨만이다(참고자료 1항). **4.9.4(RHEL 8)의 `podman volume prune` 은 사용 중이 아닌 이름 있는 볼륨을 전부 지운다**(R-1 §7.2, 4.9.4 man). 정지해 둔 동안 `pps-worktmp`·`pps-llmcache` 도 지워질 수 있으므로 어느 버전에서도 `podman volume prune` 을 쓰지 않는다(11.7절, 프로파일 R 은 17.7절).
- 프로파일 R 에서는 `.volume` 유닛이 없다. 두 볼륨은 17.4절의 생성 스크립트가 만든다(`podman volume exists` 로 확인한 뒤 `podman volume create`).

### 8.4 `pps-db.container`

```ini
# pps-db.container  — release 20261216-01
[Unit]
Description=PPS PostgreSQL (pps-db)

[Container]
ContainerName=pps-db
Image=registry.internal/pps/db@sha256:<다이제스트>
#Pull=never
Network=pps-back.network
EnvironmentFile=/srv/pps/app/env/pps-db.env
Volume=/srv/pps/pgdata:/var/lib/postgresql/data:Z
Secret=pps_db_admin_password,type=mount,uid=999,gid=999,mode=0400
Secret=pps_db_web_password,type=mount,uid=999,gid=999,mode=0400
Secret=pps_db_worker_password,type=mount,uid=999,gid=999,mode=0400

# 호스트 ppsrun 을 컨테이너 postgres(999) 로 대응 → pgdata 소유자 변경(:U) 불필요, root 로 기동하지 않으므로 DropCapability=ALL 가능
UserNS=keep-id:uid=999,gid=999
User=999
Group=999
ReadOnly=true
Tmpfs=/tmp
NoNewPrivileges=true
DropCapability=ALL
# Memory= 는 Podman 5.5.0 부터라 4.9.4(RHEL 8)·5.4 에서는 유닛이 생성되지 않는다 → PodmanArgs 로 준다(8.10절). cgroup v1 + rootless 이면 이 한도는 무시된다(2.1절)
PodmanArgs=--memory=8g
# 정지 예산(초): 컨테이너 안 PostgreSQL 이 정리할 시간. 기본 10초면 체크포인트가 길 때 SIGKILL 되어 다음 기동마다 복구를 돈다. TimeoutStopSec 보다 작게 둔다 [제안]
PodmanArgs=--stop-timeout=100
PidsLimit=512

# 쿼리 가능할 때만 healthy. 소켓은 /tmp (Containerfile.db 의 unix_socket_directories)
HealthCmd=pg_isready -U pps_admin -d pps -h /tmp
HealthInterval=15s
HealthRetries=5
HealthStartPeriod=60s
HealthTimeout=5s
HealthOnFailure=kill
# Notify=healthy 는 Podman 5.0.0 부터다. 4.9.4 에서는 오류 없이 무시되어 서비스가 healthy 를 기다리지 않는다(웹·워커가 DB 보다 먼저 시작될 수 있음) → 8.10절
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). LogDriver= 는 4.5.0 부터라 4.9.4 도 해석한다(R-1 §2). 모르는 버전이면 PodmanArgs=--log-driver=journald 로 바꾼다
LogDriver=journald

[Service]
Restart=always
RestartSec=5s
TimeoutStartSec=300
TimeoutStopSec=120

[Install]
WantedBy=default.target
```

주의 (이미지·환경에 따라 달라지는 부분):
- 참고자료 3-3 의 경고처럼 `DropCapability=ALL` 은 postgres 이미지가 **root 로 기동해 chown/gosu 를 쓰는 경로**에서만 문제다. 이 설계는 처음부터 999 로 기동하므로 해당 경로를 타지 않는다. 그래도 최초 기동(initdb)에서 `operation not permitted` 가 나면 `AddCapability=` 를 추가하지 말고 원인(디렉터리 소유자)을 먼저 확인한다 **[확인 필요: 이미지 동작은 참고자료가 미확인]**.
- `Notify=healthy` 이므로(5.0.0 이상일 때) 최초 initdb 가 끝나 `pg_isready` 가 성공할 때까지 서비스가 "시작 중"이다. 데이터가 크거나 느린 디스크에서는 `TimeoutStartSec` 를 늘린다. **4.9.4 에서는 이 줄이 무시된다**(8.10절): 서비스는 컨테이너가 떠 있기만 하면 "시작됨"으로 보고하므로 웹·워커가 먼저 시작될 수 있고, 이때의 안전망은 앱의 DB 재연결이다(06 §3.4 요구사항).
- **정지 예산**(R-3 L-16 [인접 기록]): `TimeoutStopSec=120` 은 systemd 가 기다리는 총 시간이다. 컨테이너 안 PostgreSQL 에 주는 시간은 `--stop-timeout=100`(초, [제안])이며 기본값 10초로는 체크포인트가 긴 DB 가 SIGKILL 되어 다음 기동마다 복구(recovery)를 돈다. 4.9.4 의 `podman rm -f`(Quadlet 의 정지 명령)가 이 값을 따르는지는 **[확인 필요]** — 정지 시험(AT-23 DB 정지·복구, AT-21 재부팅)에서 `podman logs pps-db` 에 `database system is shut down` 줄이 있는지와 정지 소요 시간으로 확인한다. 프로파일 R 은 `podman stop -t <초>` 를 직접 쓴다(17.5절).
- DB 비밀번호 파일은 `POSTGRES_PASSWORD_FILE` 로 읽는다. 역할 생성 스크립트(`initdb.d/`)가 `pps_web`·`pps_worker` 의 비밀번호를 `/run/secrets/` 에서 읽는다. 이 스크립트는 **최초 initdb 때만** 실행된다(비밀번호 교체는 9.4절).
- 로컬 소켓 인증이 `trust` 인지(백업 스크립트가 비밀번호 없이 `pg_dump` 를 쓰는 전제)는 이미지 동작이므로 `podman exec pps-db cat /var/lib/postgresql/data/pgdata/pg_hba.conf` 로 확인한다 **[확인 필요]**. `trust` 가 아니면 백업 스크립트가 시크릿 파일을 `PGPASSFILE` 로 쓰게 바꾼다(11.5절).
- 읽기 전용 루트(`ReadOnly=true`)에서 쓰는 경로는 데이터 마운트와 `/tmp` 뿐이어야 한다. 쓰기 오류가 나면 `podman logs pps-db` 에서 경로를 확인해 `Tmpfs=` 또는 `Volume=` 으로 추가한다(참고자료 2-9). 해결되지 않으면 `ReadOnly=false` 로 두고 이유를 기록한다.
- 대안(기본 userns): `UserNS=` 와 `User=` 를 빼고 `Volume=/srv/pps/pgdata:/var/lib/postgresql/data:Z,U` 로 컨테이너 postgres 의 UID(공식 이미지 999 로 알려짐: 참고자료 2-8 미확인)에 소유자를 재귀 변경한다. 이 경우 호스트의 `ppsrun` 이 `pgdata` 를 직접 읽지 못하며(`podman unshare` 필요) `:U` 는 큰 디렉터리에서 느리다(참고자료 2-8).

---

### 8.5 `pps-web.container`

```ini
# pps-web.container  — release 20261216-01
[Unit]
Description=PPS web (pps-web)
# After=/Requires= 에는 서비스 이름(.service)을 쓴다. .container 이름 번역은 Podman 5.5.0 부터다(8.2절)
After=pps-db.service
Requires=pps-db.service

[Container]
ContainerName=pps-web
Image=registry.internal/pps/web@sha256:<다이제스트>
#Pull=never
# pps-web 은 pps-front + pps-back 에만 붙고 pps-egress 에는 붙지 않는다(ADR-16)
Network=pps-front.network
Network=pps-back.network
# pps-web.env: 공통 키 + LAW_GATEWAY_URL=http://pps-worker:8081 (법제처 데이터는 pps-worker 의 LawGateway 에 요청한다). LAW_API_*·LLM_* 는 넣지 않는다(8.2절)
EnvironmentFile=/srv/pps/app/env/pps-web.env
Volume=/srv/pps/law:/data/law:ro,z
Volume=/srv/pps/logs/web:/var/log/pps:Z
# 05 §8.2: 관리 화면이 status.json 을 읽는다(읽기 전용, 호스트 타이머가 쓴다). 유닛 파일에서 주석은 반드시 줄 맨 앞에 쓴다(줄 끝 주석은 값에 포함된다)
Volume=/srv/pps/logs/monitor:/var/log/pps-monitor:ro,z
# 05 §8.3 의 status.json 대체안(앱이 직접 상태 파일을 쓰는 방식)을 택하면 pps-web 에 쓰기 가능한 마운트(위 :ro 가 아닌 별도 경로)가 필요하다. 읽기 전용 루트·최소 권한 원칙과 맞바꾸는 것이므로 채택 전에 05 와 정한다 [제안·확인 필요]
Secret=pps_db_web_password,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_session_key,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_audit_hmac_key,type=mount,uid=10001,gid=10001,mode=0400
#Secret=pps_ldap_bind_password,type=mount,uid=10001,gid=10001,mode=0400

UserNS=keep-id:uid=10001,gid=10001
User=10001
Group=10001
ReadOnly=true
Tmpfs=/tmp
# 경로 S(Tomcat 9 웹 이미지, 7.4절 Containerfile.web.tomcat)에서 읽기 전용 루트일 때 Tomcat 이 쓰는 경로. 다른 웹 이미지면 그 이미지의 쓰기 경로로 바꾼다
Tmpfs=/usr/local/tomcat/work
Tmpfs=/usr/local/tomcat/temp
Tmpfs=/usr/local/tomcat/logs
NoNewPrivileges=true
DropCapability=ALL
# Memory= 는 5.5.0 부터라 PodmanArgs 로 준다(8.10절)
PodmanArgs=--memory=4g
# 정지 예산(초): Tomcat 이 진행 중 요청을 마칠 시간. TimeoutStopSec 보다 작게 [제안]
PodmanArgs=--stop-timeout=45
PidsLimit=512

# 헬스 [확정 D-02]: /app/healthcheck.sh 는 02 §9.6 F11 의 생존 경로(/pps-industry/health/live)만 부른다. HealthOnFailure=kill 은 생존 실패(프로세스 무응답)에만 걸린다. 준비 경로(/pps-industry/health/ready: DB 연결·감사 기록 쓰기)는 모니터링·반영 확인 ③·pps-proxy 상태 표시에만 쓰고 컨테이너를 죽이지 않는다(R-3 L-15 [인접 기록])
HealthCmd=/app/healthcheck.sh
HealthInterval=15s
HealthRetries=4
HealthStartPeriod=90s
HealthTimeout=5s
HealthOnFailure=kill
# Notify=healthy 는 5.0.0 부터. 4.9.4 에서는 무시된다(8.10절)
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). LogDriver= 는 4.5.0 부터라 4.9.4 도 해석한다(R-1 §2). 모르는 버전이면 PodmanArgs=--log-driver=journald 로 바꾼다
LogDriver=journald

[Service]
Restart=always
RestartSec=5s
TimeoutStartSec=240
TimeoutStopSec=60

[Install]
WantedBy=default.target
```

- 두 네트워크에 붙는 것은 `Network=` 를 두 번 쓴다(참고자료 3-4). `pps-front` 는 프록시가 접속하는 면, `pps-back` 은 DB 로 가는 면이다.
- `law` 는 읽기 전용으로 마운트한다(웹은 법령 파일을 읽기만 한다: [07 §12.2](../01_소스분석/07_아키텍처_기술스택_보안점검.md) 파일 저장 행). 쓰기는 `pps-worker` 만 한다.
- `After=`/`Requires=` 에는 **서비스 이름**(`pps-db.service`)을 쓴다. `.container` 이름을 `.service` 로 번역하는 기능은 5.5.0 부터라 4.9.4·5.4 에서는 `.container` 이름이 번역되지 않은 채 남아 순서 의존이 걸리지 않는다(R-1 §3.1). 5.0 이상에서는 DB 가 `Notify=healthy` 이므로 DB 가 쿼리 가능해진 뒤에 웹이 시작된다 **[확인 필요: 정확한 시퀀스, 8.9절 시험]**. **4.9.4 에서는 `Notify=healthy` 가 무시되므로**(8.10절) 웹이 DB 컨테이너가 시작되자마자 시작될 수 있고, 그동안 웹은 DB 연결 실패를 견디고 재연결해야 한다(06 §3.4).
- Tomcat 이미지(경로 S, 7.4절)는 읽기 전용 루트에서 `work`·`temp`·`logs` 에 쓴다. 위 `Tmpfs=` 세 줄이 그 경로이고 크기는 컨테이너 메모리 한도 안에서 쓰인다 — 로그는 stdout(저널)이라 `logs` 는 작다. 쓰기 오류(`Read-only file system`)가 나면 12절 T-23 로 경로를 더한다.
- 웹 컨테이너에는 법제처·LLM 설정(`LAW_API_*`·`LLM_*`)과 시크릿(`pps_law_oc`·`pps_llm_key`)을 넣지 않는다. 법제처 데이터가 필요하면 `LAW_GATEWAY_URL=http://pps-worker:8081` 로 `pps-worker` 의 LawGateway 를 부른다(`pps-back` 안, V-NET-13). 이 구조가 지켜지는지는 V-NET-12 와 7.3절 점검이 확인한다.
- DB 가 **자동 재시작**(크래시)할 때는 `Requires=` 가 웹을 같이 재시작하지 않는다(명시적 stop/restart 만 전파: systemd 동작). 웹은 DB 연결 풀이 재연결해야 한다(06 개발 문서에 요구사항으로 전달, 헬스체크가 이를 확인).
- 모니터링 스크립트가 `healthcheck` systemd 유닛 이름을 하드코딩하면 6.2.0 의 이름 변경(참고자료 2-1)에 영향을 받는다. 헬스는 `podman healthcheck run` 으로 본다(11.2절).

### 8.6 `pps-worker.container`

```ini
# pps-worker.container  — release 20261216-01
[Unit]
Description=PPS worker (pps-worker: batch, LawGateway 8081, LLM adapter)
# After=/Requires= 에는 서비스 이름(.service)을 쓴다(8.2절)
After=pps-db.service
Requires=pps-db.service
# pps-llm 을 같은 호스트에서 쓰면(배치 a) 아래 한 줄의 주석을 푼다. After= 는 걸지 않는다: 모델 적재가 수 분 걸려도 워커가 기다리지 않고 뜨며, 그동안의 LLM 불통은 앱이 규칙층만의 결과로 흡수한다 [제안]
#Wants=pps-llm.service

[Container]
ContainerName=pps-worker
Image=registry.internal/pps/worker@sha256:<다이제스트>
#Pull=never
# 기본 구성(ADR-16): 안쪽 pps-back(DB, LawGateway 8081, pps-llm) + 바깥 pps-egress(법제처, 기존 vLLM 호스트). pps-egress 는 호스트 방화벽 허용 목록과 짝이다(4.6절). 외부 호출은 이 컨테이너 한 곳에서만 나간다
# LAW_API_MODE=import 이고 LLM 이 같은 호스트(pps-llm)일 때만 아래 pps-egress 줄을 지운다(4.7절)
Network=pps-back.network
Network=pps-egress.network
# 8081(LawGateway 내부 HTTP)은 호스트에 게시하지 않는다. 이 유닛에 PublishPort 줄이 없는 것이 정상이다(V-NET-14)
# pps-worker.env: LAW_API_*, LLM_*, SSL_CERT_FILE 등(8.2절). 비밀 값은 넣지 않는다
EnvironmentFile=/srv/pps/app/env/pps-worker.env
Volume=/srv/pps/law:/data/law:z
Volume=/srv/pps/import:/data/import:Z
Volume=/srv/pps/logs/worker:/var/log/pps:Z
Volume=pps-worktmp.volume:/work
# 신뢰 번들(합본 CA, 6.8절): 파일이 아니라 폴더를 이 컨테이너에만 :ro 로 붙인다. 컨테이너 안 경로는 /etc/pps/trust/ca-bundle.pem
Volume=/srv/pps/certs/trust:/etc/pps/trust:ro,z
Secret=pps_db_worker_password,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_audit_hmac_key,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_pkg_pubkey,type=mount,uid=10001,gid=10001,mode=0444
# 법제처 OC 인증값(9절): LAW_API_MODE 가 hybrid 또는 direct 일 때 필수. 값은 환경 파일에 쓰지 않는다. OC 를 아직 받지 못했으면 임시 값을 넣지 말고 LAW_API_MODE=import 로 두고 이 줄을 주석 처리한다
Secret=pps_law_oc,type=mount,uid=10001,gid=10001,mode=0400
# LLM 서버가 키를 요구하면(pps-llm 은 키를 켠다: 8.8절) 주석을 푼다. 시크릿 이름은 pps_llm_key 다(00 §3.4)
#Secret=pps_llm_key,type=mount,uid=10001,gid=10001,mode=0400

UserNS=keep-id:uid=10001,gid=10001
User=10001
Group=10001
ReadOnly=true
Tmpfs=/tmp
NoNewPrivileges=true
DropCapability=ALL
# Memory= 는 5.5.0 부터라 PodmanArgs 로 준다(8.10절)
PodmanArgs=--memory=6g
# 정지 예산(초): 진행 중 배치와 외부 호출을 정리할 시간. TimeoutStopSec 보다 작게 [제안]
PodmanArgs=--stop-timeout=100
PidsLimit=512

# 헬스는 프로세스·DB·하트비트만 본다. 법제처·LLM 불통은 헬스 실패가 아니라 앱의 degraded 응답이다(R-3 L-15). 외부 불통 때마다 HealthOnFailure=kill 로 재시작되지 않게 한다
HealthCmd=/app/healthcheck.sh
HealthInterval=30s
HealthRetries=4
HealthStartPeriod=60s
HealthTimeout=10s
HealthOnFailure=kill
# Notify=healthy 는 5.0.0 부터. 4.9.4 에서는 무시된다(8.10절)
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). LogDriver= 는 4.5.0 부터라 4.9.4 도 해석한다(R-1 §2). 모르는 버전이면 PodmanArgs=--log-driver=journald 로 바꾼다
LogDriver=journald

[Service]
Restart=always
RestartSec=10s
TimeoutStartSec=180
TimeoutStopSec=120

[Install]
WantedBy=default.target
```

- 배치(일 1회, 2시간 이내: NFR-P-03)가 도는 도중 `HealthOnFailure=kill` 로 재시작되지 않도록, 워커의 헬스체크는 "작업 중에도 하트비트를 갱신"하는 방식이어야 한다(04 문서와 맞춘다). `TimeoutStopSec=120` 은 진행 중 작업이 안전하게 멈출 시간이며 작업은 재시작 후 이어서 처리 가능해야 한다(FR-J-04).
- `import` 는 3개 하위 디렉터리(`inbox`, `processed`, `rejected`)를 한 번에 마운트한다. 반입 담당자가 `inbox` 에 파일을 두는 것은 호스트 권한(3.3절 2770)으로 한다.
- 서명 공개키(`pps_pkg_pubkey`)는 비밀이 아니라 **무결성**이 중요한 값이라 0444 로 두었다. 키가 교체되면 9.4절.
- **`pps-egress` 와 8081**: 두 번째 `Network=` 줄이 법제처·LLM 호출의 유일한 출구다. 이 줄이 있어도 호스트 방화벽 허용 목록(4.6절)에 없는 주소로는 나가지 못한다(V-NET-11). 8081 은 `pps-back` 안에서 `pps-web` 이 부르는 LawGateway 이고 호스트에 게시하지 않는다(V-NET-13·V-NET-14). 허용 대상의 이름 해석은 4.7절(내부 DNS 또는 `--add-host`).
- **신뢰 번들·시크릿**: 번들 폴더는 `:ro,z` 이고(6.8절), 번들을 바꾸면 `pps-worker` 를 재시작한다(앱이 시작 때 읽는다 [확인 필요: 04·06]). `pps_law_oc` 는 법제처 인증값(OC)이며 값을 로그·화면·`external_call_log`·환경 파일에 쓰지 않는다(NFR-S-05, 04 §3.3). 컨테이너 안 파일은 `/run/secrets/pps_law_oc`, `/run/secrets/pps_llm_key` 다.
- **헬스는 외부를 보지 않는다**(R-3 L-15 [인접 기록]): 법제처·LLM 불통과 방화벽 차단은 앱이 `degraded` 로 알리고 폴백(캐시 → 반입분 → 불통 고지, 규칙층만)으로 계속한다. `HealthCmd` 가 외부 연결을 보면 외부 불통 때마다 `HealthOnFailure=kill` 이 워커를 재시작해 진행 중 배치를 끊는다.
- 같은 컨테이너의 프로파일 R 형태는 17.5절(`-p` 없음, `--network pps-back --network pps-egress`)이다.

### 8.7 `pps-proxy.container`

```ini
# pps-proxy.container  — release 20261216-01
[Unit]
Description=PPS reverse proxy (pps-proxy, host 6443)
# After=/Requires= 에는 서비스 이름(.service)을 쓴다(8.2절)
After=pps-web.service
Requires=pps-web.service

[Container]
ContainerName=pps-proxy
Image=registry.internal/pps/proxy@sha256:<다이제스트>
#Pull=never
# 게시 포트를 쥔 컨테이너는 Internal 이 아닌 pps-front 에만 붙인다 (4.4절). pps-back·pps-egress 에는 붙이지 않는다
Network=pps-front.network
# 호스트 게시 포트는 아래 한 줄이 전부다. 6443 은 기본값이며 바뀔 수 있다(ADR-14): 변경 지점 전수 목록과 순서는 5.7절. 바꿀 때는 앞 숫자(호스트)만 바꾸고 뒤 8443(컨테이너 안)은 그대로 둔다
PublishPort=6443:8443
# NIC 를 하나로 좁히려면(5.1절) 위 줄을 지우고 아래 줄을 쓴다
#PublishPort=<서비스 IP>:6443:8443
Volume=/srv/pps/app/proxy:/etc/nginx/pps:ro,Z
# 이 서비스 전용 인증서 폴더(P-05). 하위 trust/ 를 pps-worker 가 :ro,z 로 붙이므로 같은 트리에 :Z 를 쓰면 기동 때마다 서로 라벨을 덮어쓴다 → 공유 라벨 z (3.3절). 개인키는 0600 이고 다른 컨테이너에는 마운트하지 않는다
Volume=/srv/pps/certs:/etc/pps-certs:ro,z
# 같은 호스트의 다른 서비스와 인증서를 공유하는 경우(P-14, 6.5절): 위 줄 대신 원본의 상위 디렉터리를 :ro 만으로 붙인다. :z :Z :U 는 쓰지 않는다(원본의 라벨·소유자가 바뀌어 원래 서비스가 읽지 못한다)
#Volume=<공유 인증서 원본 디렉터리>:/etc/pps-certs:ro
Volume=/srv/pps/logs/proxy:/var/log/pps:Z

UserNS=keep-id:uid=10001,gid=10001
User=10001
Group=10001
ReadOnly=true
Tmpfs=/tmp
NoNewPrivileges=true
DropCapability=ALL
# Memory= 는 5.5.0 부터라 PodmanArgs 로 준다(8.10절)
PodmanArgs=--memory=512m
PidsLimit=256

# 이 8081 은 프록시 컨테이너 안(127.0.0.1)의 헬스 리스너다. pps-worker 의 LawGateway 8081 과는 다른 컨테이너·다른 용도이며 호스트에서 보이지 않는다(V-NET-14)
HealthCmd=wget -q -O /dev/null http://127.0.0.1:8081/healthz
HealthInterval=15s
HealthRetries=3
HealthStartPeriod=10s
HealthTimeout=3s
HealthOnFailure=kill
# Notify=healthy 는 5.0.0 부터. 4.9.4 에서는 무시된다(8.10절)
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). LogDriver= 는 4.5.0 부터라 4.9.4 도 해석한다(R-1 §2). 모르는 버전이면 PodmanArgs=--log-driver=journald 로 바꾼다
LogDriver=journald

[Service]
Restart=always
RestartSec=3s
TimeoutStartSec=60

[Install]
WantedBy=default.target
```

- `AutoUpdate=` 를 쓰지 않는다(P-02). `AddCapability=NET_BIND_SERVICE` 도 필요 없다(내부 포트 8443, 참고자료 3-5).
- `Requires=pps-web.service` 때문에 `systemctl --user restart pps-web` 은 프록시도 재시작한다(명시적 restart 전파). 6443 이 몇 초 끊기는 것을 감수하는 대신 새 IP 를 항상 다시 해석한다(4.3절의 `resolver` 와 이중 안전장치).
- 로그 디렉터리는 `:Z` 이므로 프록시만 쓴다. 로그 회전은 11.3절.
- **인증서 마운트의 라벨**: 이 서비스 전용 인증서 폴더(`/srv/pps/certs`)는 `:ro,z`(공유 라벨)로 붙인다. 하위 `trust/` 를 `pps-worker` 가 `:ro,z` 로 붙이는데, 프록시가 같은 트리를 `:Z`(전용 라벨, 재귀 relabel)로 붙이면 두 컨테이너가 시작할 때마다 `trust/` 의 라벨을 서로 덮어써 나중에 시작한 쪽만 읽게 된다(R-3 L-08·L-10 [인접 기록]의 같은 종류). 마운트되지 않은 경로는 다른 컨테이너에서 보이지 않고 개인키는 0600 이다. 다만 `:Z` 가 주던 컨테이너 간 SELinux 범주 분리는 이 트리에 없으므로 **잔여 위험**으로 05 에 기록한다 [제안]. 공유 인증서(P-14)는 위 주석 줄의 형태(`:ro` 만)다.
- 이 유닛에는 `pps-worker` 에 관한 줄이 없다. 프록시는 `pps-back`·`pps-egress` 에 붙지 않아 `pps-db`·`pps-worker` 이름을 해석하지 못한다(V-NET-02·V-NET-13).

### 8.8 `pps-llm.container` (선택, 배치 a)

LLM 을 **같은 호스트**에서 서빙할 때(배치 a)만 설치한다(Q-27, ADR-05 개정). 기존 vLLM 호스트(배치 b)나 사내 공용 게이트웨이이면 이 유닛을 만들지 않고 4.7절의 `pps-egress` 와 `LLM_BASE_URL` 만 쓴다. 근거는 [R-2](참고자료/vLLM_법제처API_공개문서_확인.md) §A·§C.2(vLLM 공식 문서·GitHub 문서를 읽은 결과)와 [R-1](참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md) §5(GPU·CDI)이며 **둘 다 서버 실측이 아니다.** 아래 [확인 필요]는 이 서버에서 시험으로 정한다.

```ini
# pps-llm.container  — 선택(배치 a). vLLM(OpenAI 호환 /v1) + GPU(CDI) 예
[Unit]
Description=PPS LLM server (pps-llm, vLLM OpenAI compatible, optional)

[Container]
ContainerName=pps-llm
# 공식 이미지를 그대로 반입한다(7.1절: 자체 빌드 없음). 전체 이름 + 숫자 태그, latest·nightly 금지. 다이제스트 고정은 7.2절 4번(podman load 경로에서 다이제스트가 달라지면 태그 + 이미지 ID 대조)
Image=docker.io/vllm/vllm-openai:v<고정 버전>
# 이름이 docker.io 이므로 처음부터 pull 을 막는다(registries.conf 의 docker.io 차단과 이중 안전장치, 10.6절)
Pull=never
# 호스트에 게시하지 않는다(PublishPort 없음). pps-back 안에서만 http://pps-llm:8000/v1
Network=pps-back.network
# pps-llm.env: 오프라인·통계 차단·캐시 위치 환경 변수(아래 표). 비밀 값은 넣지 않는다
EnvironmentFile=/srv/pps/app/env/pps-llm.env
# 모델 가중치는 읽기만(7.3절, 호스트 /srv/pps/models/<모델>). 쓰기 캐시는 볼륨(VLLM_CACHE_ROOT, HF_HOME 이 /cache 아래)
Volume=/srv/pps/models:/models:ro,z
Volume=pps-llmcache.volume:/cache
# 접근 키: vLLM 은 --api-key 인자 또는 환경 변수 VLLM_API_KEY 로만 받는다(R-2 §A.1). 인자는 ps 와 podman inspect 에 보이므로 환경 변수 형식 시크릿을 쓴다(8.2절 비밀 원칙의 예외 한 곳)
Secret=pps_llm_key,type=env,target=VLLM_API_KEY

# GPU(CDI): 4.9.4 소스는 AddDevice 값을 --device= 로 그대로 넘긴다(R-1 §5.2). 실제 GPU 인식은 서버에서 확인한다(2.10절, 15.6절)
AddDevice=nvidia.com/gpu=all
# SELinux 가 GPU 장치를 막을 때만, 좁은 것부터(모두 승인 사항): 불리언 container_use_xserver_devices, 불리언 container_use_devices, 마지막 수단으로 아래 줄. setenforce 0 은 하지 않는다
#SecurityLabelDisable=true
# 보안 옵션은 단계 적용: 공식 문서에 비권한 사용자·읽기 전용 루트로 돌려도 되는 근거가 없다(R-2 §A.5 [확인 필요]). 컨테이너 안은 기본 root 로 두고, 아래 둘이 기동을 막으면 원인을 기록한 뒤 필요한 것만 푼다
NoNewPrivileges=true
DropCapability=ALL
# Memory= 는 5.5.0 부터라 PodmanArgs 로 준다(8.10절). 값은 모델 가중치와 호스트 쪽 메모리에 맞춰 정한다
PodmanArgs=--memory=<모델에 맞춰 설정>
PidsLimit=1024
# 공유 메모리: --ipc=host 대신 크기를 준다(호스트 IPC 네임스페이스를 공유하지 않는다). 문서에 권고 수치가 없어 시험으로 정한다 [확인 필요]
ShmSize=<공유 메모리 크기>

# 실행 인자(이미지의 ENTRYPOINT 뒤에 붙는다). 모델은 로컬 경로. --api-key(인자)와 --trust-remote-code 는 쓰지 않는다. --gpu-memory-utilization 은 버전마다 기본값이 달라 반드시 명시한다
Exec=--model /models/<모델 디렉터리> --served-model-name <LLM_MODEL 과 같은 이름> --max-model-len <값> --gpu-memory-utilization <값> --max-num-seqs <값> --host 0.0.0.0 --port 8000

# /health 는 키 없이 응답한다(R-2 §A.1). 이미지에 curl 이 없으면 아래 주석 줄(python3)로 바꾼다 [확인 필요]
HealthCmd=curl -fsS --max-time 4 http://127.0.0.1:8000/health
#HealthCmd=python3 -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/health', timeout=4)"
HealthInterval=30s
HealthRetries=5
HealthStartPeriod=300s
HealthTimeout=5s
HealthOnFailure=kill
# Notify=healthy 는 5.0.0 부터. 4.9.4 에서는 무시된다(8.10절)
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). LogDriver= 는 4.5.0 부터라 4.9.4 도 해석한다(R-1 §2). 모르는 버전이면 PodmanArgs=--log-driver=journald 로 바꾼다
LogDriver=journald

[Service]
Restart=always
RestartSec=10s
# 모델 적재에 수 분이 걸릴 수 있다 [제안]
TimeoutStartSec=600

[Install]
WantedBy=default.target
```

R-2 의 반영 사항과 확인 상태(위 유닛의 근거):

| 항목 | 유닛에서의 값 | 근거 | 상태 |
|---|---|---|---|
| 이미지 | `docker.io/vllm/vllm-openai:v<고정 버전>`. 2026-12-16 기준 최신 릴리스 v0.35.0, 압축 약 10 GB | R-2 §A.5 | [확인]. 반입할 태그의 CUDA 요구와 호스트 드라이버의 호환은 **[확인 필요]**(태그별 최소 드라이버를 확인하지 못했다) |
| GPU | `AddDevice=nvidia.com/gpu=all`(CDI). 스펙 생성 `nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml` | R-1 §5, R-2 §A.5 | 문서·소스 [확인]. 실제 GPU 인식은 **[확인 필요]** |
| 공유 메모리 | `ShmSize=<크기>` | R-2 §A.5 | 크기 권고 수치 없음 **[확인 필요]**. 단일 GPU·텐서 병렬 1 이면 `--shm-size` 로 충분하다고 본다 [제안] |
| 환경 변수(`pps-llm.env`) | `VLLM_NO_USAGE_STATS=1`, `DO_NOT_TRACK=1`, `HF_HUB_OFFLINE=1`, `HF_HUB_DISABLE_TELEMETRY=1`, `VLLM_USE_MODELSCOPE=False`, `VLLM_CACHE_ROOT=/cache/vllm`, `HF_HOME=/cache/hf`, `VLLM_LOGGING_LEVEL=INFO`. `VLLM_SERVER_DEV_MODE` 는 넣지 않는다(꺼짐). `TRANSFORMERS_OFFLINE=1` 은 효력을 확인하지 못해 가정하지 않는다 | R-2 §A.3 | [확인]. 통계 전송 대상 주소는 문서에 없다 |
| 인자 | `--model /models/<모델>`, `--served-model-name <LLM_MODEL>`, `--max-model-len <값>`, `--gpu-memory-utilization <값 명시>`, `--max-num-seqs <값>`, `--host 0.0.0.0`, `--port 8000`. `--api-key` 인자·`--trust-remote-code` 는 쓰지 않는다 | R-2 §A.2 | `--max-model-len` 은 04 §7.3 의 컨텍스트 길이(16k 이상 [제안])와 맞춘다. KV 캐시가 한 요청의 최대 길이를 담지 못하면 서버가 기동하지 않는다. `--max-num-seqs` 의 기본값은 확인하지 못했다 **[확인 필요]** |
| 마운트 | `/srv/pps/models:/models:ro,z`, `pps-llmcache` 볼륨 `/cache` | R-2 §A.3, §C.2 | SELinux 라벨 옵션은 서버에서 시험 **[확인 필요]**. 모델은 로컬 디스크에 둔다(공유 파일시스템에서는 적재가 멈출 수 있다) |
| 네트워크·포트 | `pps-back` 에서만, 호스트 게시 없음. 앱은 `http://pps-llm:8000/v1` | R-2 §C.2 | 키는 `/v1` 경로에만 걸린다. **`/health`·`/metrics`·`/version` 은 키 보호 대상이 아니므로** 호스트와 `pps-front` 에 노출하지 않는다 |
| 보안 옵션 | `NoNewPrivileges=true`, `DropCapability=ALL`. 읽기 전용 루트·비권한 USER 는 시험 후 | R-2 §A.5 | 비권한 실행 근거 없음 **[확인 필요]** |
| 기동 확인 | ① `/health` 200 ② `/v1/models`(키 필요)에 `LLM_MODEL` 이 있고 `max_model_len` 이 설정과 같다 ③ 한 토큰 생성 ④ 기동 직후 호스트 `ss -tnp` 에서 외부 연결 시도가 없다 | R-2 §A.1·§A.3·§C.2 | 앱의 'LLM 연결 시험'(04 §7.1, `EXT_CONNECTION_TEST`)이 ①~③ 을 한다. 모델 적재 시간은 시험으로 정한다 [제안: `TimeoutStartSec=600`] |

- **GPU 준비(호스트, 변경 작업이라 승인 필요)**: NVIDIA 드라이버와 Container Toolkit 은 **인터넷 영역에서 받아 반입**한다. NVIDIA 설치 안내에 오프라인 절차가 없으므로 RPM 4개(`nvidia-container-toolkit`, `nvidia-container-toolkit-base`, `libnvidia-container-tools`, `libnvidia-container1`)를 **같은 버전**으로 의존 패키지와 함께 반입하고 서명 키 지문은 별도 경로로 확인한다(R-1 §5.5, 10절). CDI 스펙은 `nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml`(Toolkit 1.12.0 이상)로 만들고, 1.18.0 부터는 `nvidia-cdi-refresh` 가 자동 재생성하나 RHEL 8 의 systemd 239 에서 동작은 **[확인 필요]**. **Toolkit 1.20.2 로 만든 스펙은 사용자 네임스페이스 컨테이너를 못 띄우므로**(R-1 §5.2) 반입 버전을 1.20.2 로 하지 않는다. 드라이버·구성이 바뀌면 스펙을 다시 만든다(오래된 스펙이 남으면 GPU 가 보이지 않는다: 12절 T-27).
- **프로파일**: Rocky 8 기본(cgroup v1)에서는 rootless Quadlet 을 기대하기 어렵고, rootless 에서는 GPU 장치가 바인드 마운트되어 호스트 장치 파일의 권한·SELinux 라벨을 그대로 받는다(R-1 §5.4). 그래서 `pps-llm` 은 **프로파일 R(rootful)** 이 현실적이다 [추정]. 이 유닛을 rootful Quadlet 으로 쓰거나(R-1 §6.1 A) 17.5절의 `podman run` 서비스로 쓴다. 프로파일 R 에서는 컨테이너 root 가 호스트 root 이므로 위 `DropCapability=ALL`·`NoNewPrivileges` 가 특히 중요하다(17.10절).
- **SELinux 선택지(좁은 것부터, 모두 승인 사항)**: ① `container_use_xserver_devices`(GPU 용 불리언. `/dev/nvidia*` 가 `xserver_misc_device_t` 로 라벨링된 호스트일 때: `ls -Z /dev/nvidia*` 로 확인) ② `container_use_devices`(**호스트 전체 컨테이너**에 모든 장치 접근을 허용) ③ `SecurityLabelDisable=true`(이 컨테이너의 SELinux 분리를 끈다. NVIDIA 예제의 `--security-opt=label=disable`). 막힘은 `ausearch -m avc -ts recent` 로 거부 항목을 먼저 적는다. RHEL 9.2 의 container-selinux 2.205.0 에서 `container_use_devices` 가 켜져 있어도 `nvidia-smi` 가 실패하고 2.218.0 에서 고쳐졌다는 기록이 있어(R-1 §5.3) RHEL 8 의 해당 여부는 `rpm -q container-selinux` 로 확인한다 **[확인 필요]**.
- **모델 가중치**: `/srv/pps/models/<모델>/`(safetensors, `config.json`, 토크나이저 파일)에 반입 매체로 둔다(7.3절, 10절). 해시 목록·라이선스·출처를 `release-<태그>.manifest` 에 적는다. 기동 시 외부 다운로드를 시도하지 않도록 위 환경 변수 세트를 고정하고 모델은 로컬 경로로만 지정한다. 컨테이너는 `UserNS=` 를 지정하지 않은 기본 userns 다(프로파일 Q 에서는 컨테이너 root = 호스트 `ppsrun`, 모델 파일의 소유자). `--gpu-memory-utilization` 은 같은 GPU 를 다른 서비스와 나누면 낮추고 기동 로그의 KV 캐시 크기로 판정한다(R-2 §A.6, 04 §7.4).

### 8.9 기동 순서, dryrun, 배치 절차

#### 기동 순서

```mermaid
flowchart LR
  nf["pps-front-network"] --> proxy
  nb["pps-back-network"] --> db
  ne["pps-egress-network"] --> worker
  vol["pps-worktmp-volume"] --> worker
  lvol["pps-llmcache-volume (선택)"] -.-> llm
  db["pps-db (healthy)"] --> web["pps-web (healthy)"]
  db --> worker["pps-worker (healthy)"]
  web --> proxy["pps-proxy (healthy)"]
  llm["pps-llm (선택, healthy)"] -.-> worker
  nb --> web
  nf --> web
  nb --> worker
  nb --> llm
```

- 사용자 서비스 매니저는 linger 로 부팅 때 시작되고(3.2절) `default.target` 의 `WantedBy` 유닛들이 올라온다. Quadlet 은 rootless 에서 `podman-user-wait-network-online.service` 에 `After/Wants` 를 자동 추가한다(참고자료 2-2). 호스트의 네트워크 온라인 대기가 길면 기동이 늦어진다(12절). 프로파일 R 의 부팅 기동은 17.6절.
- 그림의 `(healthy)` 는 `Notify=healthy` 가 동작하는 Podman 5.0.0 이상에서의 순서다. **4.9.4 에서는 이 조건이 무시되어** 컨테이너가 시작되면 곧바로 다음 유닛이 시작된다(8.10절). 그때 "DB 가 쿼리 가능해진 뒤 웹·워커 시작"을 보장하는 것은 앱의 DB 재연결이다(06 §3.4).
- `pps-egress` 네트워크는 `pps-worker` 의 두 번째 `Network=` 줄이 끌어와 만들어진다(생성은 `pps-egress.network`, 8.3절). `pps-llm`(선택)은 워커에 `Wants=` 만 건다 — 모델 적재가 몇 분 걸려도 웹·워커는 떠야 하고 LLM 불통은 앱이 규칙층만의 결과로 흡수한다(FR-J-06, 04).
- 기동 소요 목표(제안): DB 60초, 웹 90초, 프록시 10초 → 전체 3분 이내(15절 AT-06). `pps-llm` 은 모델 적재 때문에 5분 이상 걸릴 수 있어 이 목표에서 빼고 `TimeoutStartSec=600`(8.8절)으로 따로 본다 [제안].

#### 배치와 dryrun

```bash
# 실행 계정: ppsrun (스크립트가 막히는 호스트에서는 아래 줄을 한 줄씩 손으로 친다: 2.12절)
cd ~/.config/containers/systemd
# (1) 유닛 파일 배치(8.4~8.8절 내용). 권한 0640
ls -l
# (2) 생성 결과와 오류 미리 보기 — 반영하기 전에 항상 먼저 한다
/usr/lib/systemd/system-generators/podman-system-generator --user --dryrun 2>&1 | tee /tmp/quadlet-dryrun.txt
#   4.9.4(RHEL 8)에도 위 경로와 /usr/libexec/podman/quadlet 이 둘 다 있다(R-1 §3.3). 후자의 형식: /usr/libexec/podman/quadlet -dryrun -user
#   배치 전에 한 폴더만 시험하려면 환경 변수 QUADLET_UNIT_DIRS 에 절대 경로(여러 개는 콜론으로)를 준다. 상대 경로는 거부된다
grep -Ei 'unsupported key|unsupported|unknown|invalid|error|warn' /tmp/quadlet-dryrun.txt || echo "경고 없음"
#   "unsupported key '<키>' in group '<그룹>'" 이 보이면 이 Podman 이 모르는 키다. 그 유닛만 생성되지 않는다 → 8.10절 대체 표기
grep -nE 'sdnotify' /tmp/quadlet-dryrun.txt
#   Notify=healthy 를 쓴 유닛에서 --sdnotify=healthy 가 아니라 --sdnotify=conmon 이 나오면 그 줄이 무시된 것이다(4.9.4 의 정상 모습, 8.10절)
#   dryrun 은 <다이제스트>, <모델에 맞춰 설정> 같은 자리표시자도 통과시킨다(실행하면 실패). 주석이 아닌 줄에 남았는지 확인한다
grep -nE '^[^#]*<[^>]+>' ~/.config/containers/systemd/* && echo "자리표시자가 남았다: 값을 채우고 다시 dryrun" || echo "자리표시자 없음"
# (3) 반영
systemctl --user daemon-reload
systemctl --user list-unit-files 'pps-*' --no-pager
#   아래 verify 줄의 --generators 옵션이 systemd 239(RHEL 8)에 있는지 확인하지 못했다 [확인 필요: systemd-analyze --help]. 옵션 오류가 나면 건너뛰고 systemctl --user cat pps-web.service 로 생성 결과를 본다
systemd-analyze --user --generators=true verify pps-web.service pps-proxy.service
# (4) 이미지가 로컬에 있는지(폐쇄망에서는 pull 하지 않는다)
podman image ls --digests | grep -E 'pps/(proxy|web|worker|db)|vllm'
```

프로파일 R(rootful systemd + `podman run`, 17절)에는 변환 단계가 없다. `/etc/systemd/system/pps-*.service` 가 최종 모양이므로 `systemd-analyze verify /etc/systemd/system/pps-*.service`(경고만 본다), `systemctl cat pps-web.service`, `systemctl daemon-reload` 뒤 `systemctl list-unit-files 'pps-*'` 로 확인하고, `podman run` 인자는 아래 대응표의 오른쪽 열과 눈으로 맞춘다. rootful Quadlet(R-1 §6.1 A)을 쓰면 위 dryrun 을 `-user` 없이, 유닛을 `/etc/containers/systemd/` 에 두고 한다.

dryrun 출력에서 키가 번역되었는지 확인하는 대응표(출력의 `podman run` 인자):

| 유닛 키 | 기대되는 `podman run` 인자 | 확인 목적 |
|---|---|---|
| `PublishPort=6443:8443` | `--publish 6443:8443` (pps-proxy 에만) | CON-03, 5.7절 |
| `Network=pps-back.network` + `Network=pps-egress.network`(pps-worker) | `--network pps-back --network pps-egress` | 4절, ADR-16 |
| `UserNS=keep-id:uid=10001,gid=10001` | `--userns keep-id:uid=10001,gid=10001` | P-03 |
| `Volume=...:Z` | `--volume ...:Z` | 3.3절 |
| `Volume=/srv/pps/certs/trust:/etc/pps/trust:ro,z`(pps-worker) | `--volume /srv/pps/certs/trust:/etc/pps/trust:ro,z` | 6.8절 |
| `Secret=...,uid=,gid=,mode=` | `--secret name,type=mount,uid=...,mode=...` | 9절 |
| `Secret=pps_llm_key,type=env,target=VLLM_API_KEY`(pps-llm) | `--secret pps_llm_key,type=env,target=VLLM_API_KEY` | 9.1절의 예외 |
| `ReadOnly`, `DropCapability=ALL`, `NoNewPrivileges` | `--read-only`, `--cap-drop all`, `--security-opt no-new-privileges` | NFR-S-05 |
| `PodmanArgs=--memory=…`, `PidsLimit` | `--memory=…`, `--pids-limit` | 자원 제한 |
| `PodmanArgs=--stop-timeout=…` | `--stop-timeout=…` | 정지 예산(8.4절) |
| `ShmSize=…`(pps-llm) | `--shm-size=…` | 8.8절 |
| `AddDevice=nvidia.com/gpu=all`(pps-llm) | `--device=nvidia.com/gpu=all` | 2.10절 |
| `Exec=--model …`(pps-llm) | 이미지 이름 바로 뒤에 `--model …` 이 그대로 붙는다 | 8.8절 |
| `HealthCmd`…, `Notify=healthy` | `--health-cmd`…. 5.0 이상은 `--sdnotify=healthy`, **4.9.4 는 `--sdnotify=conmon`** | 기동 순서, 8.10절 |
| `LogDriver=journald` | `--log-driver journald` | 05 문서 8.1절 |

**dryrun 실패의 처리**: 유닛이 `not found` 이거나 목록에 없으면 문법 오류이거나 설치된 Podman 이 해당 키를 모르는 경우다(참고자료 2-2). 4.9.4 의 오류 문구는 `unsupported key '<키>' in group '<그룹>'` 이고 그 유닛만 생성되지 않는다(R-1 §3.3). 의심 키(`Subnet`, `Gateway`, `keep-id:uid=`, `Secret=` 옵션, `Pull`)를 하나씩 주석 처리해 원인 키를 찾고, 해당 키의 대안을 쓴다:

| 모르는 키 | 대안 |
|---|---|
| `Memory=`(5.5.0 부터) | `PodmanArgs=--memory=<값>`. 본문 유닛은 처음부터 이 표기다 |
| `Notify=healthy`(5.0.0 부터. 4.9.4 는 **오류 없이 무시**) | 8.10절의 대체(`PodmanArgs=--sdnotify=healthy` 시험, `ExecStartPre` 대기, 앱의 DB 재연결) |
| `After=x.container`, `Requires=x.container`(이름 번역은 5.5.0 부터) | `.service` 이름(`pps-db.service`). 본문 유닛은 처음부터 이 표기다 |
| `StopTimeout=`(5.0.0 부터) | `PodmanArgs=--stop-timeout=<초>`(본문 유닛 표기) |
| `Subnet=`, `Gateway=` | 줄 삭제, 배정된 대역을 `podman network inspect` 로 기록(4.2절) |
| `UserNS=keep-id:uid=…,gid=…` | `UserNS=keep-id` + 이미지의 `USER` 를 호스트 `ppsrun` UID 로 맞추거나, 기본 userns 와 `Volume=…:Z,U` |
| `Secret=` 의 `uid/gid/mode` | 기본(0444, root)으로 두고 마운트 대상 파일 권한을 앱에서 처리. 시크릿 파일은 컨테이너 내부 사용자만 접근 가능하므로 위험이 작지만 NFR-S-05 예외로 기록 |
| `Pull=never` | 줄 삭제(폐쇄망에서 이미지가 없으면 시작이 지연될 뿐 보안 영향 없음). `pps-llm` 은 이미지 이름이 `docker.io` 라 줄을 지우지 않고 10.6절의 레지스트리 차단과 함께 둔다 |
| `LogDriver=journald` | 줄 삭제하고 `PodmanArgs=--log-driver=journald` (둘 다 안 되면 기본 드라이버로 두고 05 문서 8.1절의 로그 수집 경로를 호스트 설정에서 확인) |

#### 개발 PC 변환 확인 결과 (Podman 6.2.1, 2026-12-16, 이전 판 유닛 세트)

이 문서 **이전 판(초안 1판, 사용자 답변 반영 전)** 의 8.4~8.8절 유닛 10개(`.network` 3, `.volume` 2, `.container` 5)를 그대로 추출해 개발 PC 의 Podman machine(Fedora 45, Podman 6.2.1, systemd 262)에서 **변환만** 해 보았다. `-dryrun` 은 생성될 유닛을 화면에 출력할 뿐이어서 컨테이너·네트워크를 만들지도 기동하지도 않았다. **이번 개정판의 유닛**(`.service` 의존 이름, `PodmanArgs=--memory`·`--stop-timeout`, `Secret=pps_law_oc`, `type=env` 시크릿, `ShmSize=`, `Exec=`, 추가 `Tmpfs=`, `pps-egress` 상시 연결, 교체된 `pps-llm`)로는 이 변환 확인을 **아직 반복하지 않았다** [확인 필요: 같은 절차로 다시 한다].

```bash
# Podman machine 안에서. QUADLET_UNIT_DIRS 로 유닛 폴더를 지정한다(기본 위치 대신)
QUADLET_UNIT_DIRS=<유닛 폴더> /usr/libexec/podman/quadlet -dryrun -user
# 6.2.1 에서 /usr/lib/systemd/system-generators/podman-system-generator 는 위 바이너리를 가리키는 심볼릭 링크였다
```

| 확인한 것(이전 판 유닛) | 결과 |
|---|---|
| 유닛 10개 변환 | 서비스 10개 생성, 종료 코드 0, 오류·경고 문구 없음 |
| `Subnet=`, `Gateway=`, `Internal=true` | `podman network create --ignore --internal --subnet 10.89.61.0/24 pps-back` 등으로 변환 |
| `UserNS=keep-id:uid=999,gid=999` + `User=`, `Group=` | `--user 999:999 --userns keep-id:uid=999,gid=999` |
| `Secret=…,type=mount,uid=,gid=,mode=` | 같은 옵션이 `--secret` 인자로 그대로 전달 |
| `Volume=…:Z`, `:z`, `:ro,z`, `pps-worktmp.volume:/work` | `-v /srv/pps/pgdata:…:Z`, `-v …:ro,z`, `-v pps-worktmp:/work` |
| `PublishPort=6443:8443` | `--publish 6443:8443` (프록시 유닛에만 있음) |
| `Notify=healthy`, `HealthCmd…`, `HealthOnFailure=kill` | `Type=notify`, `--sdnotify=healthy`, `--health-cmd …`, `--health-on-failure kill`. **6.2.1 은 `Notify=healthy` 를 해석한다. 4.9.4 는 그렇지 않다(8.10절)** |
| 이전 판의 `After=pps-db.container` | `After=pps-db.service` 로 번역됨(5.5.0 이상의 기능). 이번 판 유닛은 처음부터 `.service` 이름이라 번역에 의존하지 않고, 4.9.4 는 번역하지 않는다(R-1 §3.1). 선택 줄(`After=pps-llm.container`, `Wants=…`, `Network=pps-egress.network`)을 켜도 정상 변환됐다 |
| 시험용으로 켠 키 | `Pull=never` → `--pull never`, `AddDevice=nvidia.com/gpu=all` → `--device nvidia.com/gpu=all`, `SecurityLabelDisable=true` → `--security-opt label=disable`, `LogDriver=journald` → `--log-driver journald`, `PodmanArgs=--cpus=2` → `--cpus=2` |

한계(중요):

1. **문법·번역 확인일 뿐이다.** 컨테이너를 기동하지 않았으므로 `keep-id` 의 실제 소유자 대응, 시크릿 파일 권한, 헬스 기동 순서, GPU(CDI) 동작, SELinux 라벨 효과, 6443 바인딩은 **여전히 미확인**이다. 15절의 수용 시험으로 확정한다.
2. **6.2.1 만 확인했다.** 운영 호스트가 4.9.4(RHEL 8 계열)나 5.4.0 이면 14절의 `[확인 필요]` 는 그대로이고, 운영 호스트에서 위 절차를 다시 한다(14.2절에 결과를 적는다). **4.9.4 의 키 지원은 Podman 4.9.4 태그의 man·소스로 확인한 것이고(R-1 §2) 실제 기동은 미확인이다.** 개발 PC(6.2.1)로는 4.9.4 의 `unsupported key` 오류를 재현할 수 없다(6.2.1 은 더 많은 키를 안다).
3. **자리표시자는 dryrun 이 통과시킨다.** `Image=…@sha256:<다이제스트>`, `PodmanArgs=--memory=<모델에 맞춰 설정>`, `Exec=… <값>` 도 오류 없이 변환되지만 실행하면 실패한다. 위 스크립트의 `grep -nE '^[^#]*<[^>]+>'` 로 남은 값을 확인한다.
4. **이번 판 유닛의 변환은 아직 확인하지 않았다**(위 첫 문단). 8.4~8.8절을 고친 뒤에는 위 표를 새 결과로 바꾸고 이 문장을 지운다.

#### 기동 시험(처음 한 번)

```bash
# 실행 계정: ppsrun
systemctl --user start pps-proxy.service        # Requires 체인으로 네트워크 → db → web → proxy 순서로 올라온다
systemctl --user start pps-worker.service       # pps-back + pps-egress 에 붙는다(DB 가 먼저 떠 있어야 한다)
systemctl --user status pps-db pps-web pps-worker pps-proxy --no-pager | grep -E 'Active|Loaded'
podman ps --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}'    # (healthy) 표시, IMAGE 칸이 이번 태그인지. `{{ }}` 가 막히면 podman ps 만 친다
podman network ls                                # pps-front, pps-back, pps-egress 세 개
podman network inspect pps-egress                # 붙은 컨테이너가 pps-worker 하나뿐인가(ADR-16, V-NET-12)
journalctl --user -u pps-db -u pps-web -u pps-worker -u pps-proxy --since "10 min ago" --no-pager | tail -50
# 기동 순서 증거: 서비스 시작 시각이 db < web < proxy 인가
systemctl --user show pps-db pps-web pps-proxy -p ActiveEnterTimestamp
# keep-id 대응 확인
podman exec pps-web id                                   # uid=10001
podman exec pps-web stat -c '%u:%g %n' /data/law /var/log/pps
stat -c '%U:%G %n' /srv/pps/law /srv/pps/logs/web         # ppsrun
podman exec pps-db id                                    # uid=999
```

기대: 4개 서비스 `active (running)`, 시작 시각이 `db → web → proxy` 순, 컨테이너 UID 가 위 표대로, `pps-egress` 에는 `pps-worker` 만 붙어 있다. 같은 로그에서 **외부 연결 시도가 없는지**(`pps-llm` 의 통계 전송, 모델 다운로드)도 본다. **4.9.4 에서는 시작 시각 순서가 `Notify=healthy` 의 효과가 아니므로**(8.10절) 위 순서 증거만으로 "DB healthy 뒤 웹 시작"이 증명되지 않는다 — 웹·워커 로그에 DB 연결 재시도가 남고 오류 없이 연결을 되찾는지를 15.6절의 시험으로 확인한다. 이어서 선택 서비스를 시작한다: `systemctl --user start pps-llm.service`(8.8절의 기동 확인 4단계를 거친다). 반영이 끝난 뒤의 **세 줄 확인**(`podman ps` 의 IMAGE, 버전 응답, 준비 응답)은 17.8절과 같다.

### 8.10 Podman 4.9.4(RHEL 8) 대체 표기

운영 호스트가 RHEL 8 계열이면 Podman 은 4.9.4(`container-tools:rhel8` 모듈, 빌드 `4.9.4-NN.module+el8.10.0`)다 [인접 기록: 이 프로젝트 서버와 같은지 미확인(Q-28)]. 8.4~8.8절의 본문 유닛은 **4.9.4 와 그 이후 버전에서 같은 뜻으로 해석되는 표기**(교집합)로 썼다(P-11). 이 절은 (1) 본문에서 일부러 쓰지 않은 표기, (2) 4.9.4 에서 효과가 달라지는 한 가지(`Notify=healthy`), (3) 4.9.4 가 만드는 서비스의 모양과 없는 기능을 모은다. 근거는 [R-1](참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md) §2~§3(Podman 4.9.4 태그의 man·소스·릴리스 노트를 읽은 결과)이며 **서버 실측이 아니다** — 운영 호스트에서 8.9절의 dryrun 으로 확인한다.

**(1) 표기 대응**

| 항목 | 본문 표기(모든 버전) | 쓰지 않은 표기 | 4.9.4 에서의 모습 |
|---|---|---|---|
| 메모리 한도 | `PodmanArgs=--memory=<값>` | `Memory=<값>`(5.5.0 부터) | `Memory=` 를 쓰면 `unsupported key 'Memory'` 로 그 `.container` 가 생성되지 않는다(5.4 도 같다) |
| 서비스 의존 | `After=pps-db.service`, `Requires=…service` | `After=pps-db.container`(번역은 5.5.0 부터) | `.container` 이름은 번역되지 않은 채 남아 **순서 의존이 걸리지 않는다**(오류도 없이) |
| 정지 시간 | `PodmanArgs=--stop-timeout=<초>` | `StopTimeout=<초>`(5.0.0 부터) | 쓰면 `unsupported key` |
| 공유 메모리·PID 한도 | `ShmSize=`, `PidsLimit=`(둘 다 4.7.0 부터) | — | 지원 |
| 헬스 대기 기동 | `Notify=healthy`(5.0.0 부터) | — | **오류 없이 무시**되고 `--sdnotify=conmon` 으로 생성된다(아래 (2)) |
| 나머지 키 | `Pull=`(4.6.0), `Secret=`(4.5.0, 값은 `--secret` 로 그대로 전달), `UserNS=keep-id:uid=,gid=`(4.5.0), `Health*`·`LogDriver=`·`SecurityLabelDisable=`(4.5.0), `NetworkName=`·`VolumeName=`(4.7.0), `Subnet=`·`Gateway=`·`Internal=`(4.4.0 man), `AddDevice=`·`Exec=`·`PodmanArgs=`(4.4.0) | — | 지원(전체 표는 8.2절) |

**(2) `Notify=healthy` 가 무시될 때(4.9.4)**: 서비스는 컨테이너가 떠 있으면 곧바로 "시작됨"을 보고하므로 `pps-web`·`pps-worker` 가 DB 가 쿼리 가능해지기 전에 시작될 수 있다. 서비스 이름으로 건 `After=`·`Requires=` 는 **컨테이너 시작** 순서만 보장한다. 대응은 아래 세 가지이며 (c) 가 환경에 의존하지 않는 기본 안전망이다.

| 번호 | 방법 | 내용 | 상태 |
|---|---|---|---|
| (a) | 본문의 `Notify=healthy` 줄을 지우고 `PodmanArgs=--sdnotify=healthy` | `--sdnotify=healthy` 는 4.7.0 에서 추가됐다. Quadlet 이 앞에 `--sdnotify=conmon` 을 넣고 `PodmanArgs` 를 뒤에 붙이므로 뒤의 값이 이길 것으로 보이나 4.9.4 에서의 실제 동작은 **[확인 필요: dryrun 출력과 실제 기동]**. rootless 에서 `healthy` 가 패닉하던 오류가 5.2.0 에서 고쳐졌으므로 4.9 에서는 **rootful(프로파일 R)에서 먼저** 시험하고 백포트 여부는 [확인 필요] | [제안] |
| (b) | 웹·워커 유닛 `[Service]` 의 `ExecStartPre=` 로 DB 헬스를 기다림 | 예: `podman healthcheck run pps-db` 가 0 을 돌려줄 때까지 짧게 반복하는 한 줄. 스크립트 실행이 제한된 접근제어 환경(R-3 L-01·L-02 [인접 기록])에서는 못 쓸 수 있다 | [제안], [확인 필요] |
| (c) | 앱의 DB 연결 풀이 재시도·재연결 | 웹·워커는 DB 연결 실패로 기동을 포기하지 않고 재시도하며, 준비 응답은 `degraded` 로 알린다. 8.5절이 이미 06 에 요구사항으로 전달한 항목이다 | 요구사항 전달됨, 구현은 06 |

시험 방법: DB 만 재시작하고(`systemctl --user restart pps-db`, 프로파일 R 은 `systemctl restart pps-db`) 웹·워커 로그에 재연결이 남는지, 사용자 화면이 요청 번호가 있는 오류에서 정상으로 돌아오는지를 본다(15.6절).

**(3) 4.9.4 Quadlet 이 만드는 서비스의 모양**(R-1 §3.2, 소스 확인): `.container` 하나당 `[Service]` 에 `Type=notify`, `NotifyAccess=all`, `KillMode=mixed`, `Delegate=yes`, `SyslogIdentifier=%N`, `Environment=PODMAN_SYSTEMD_UNIT=%n`, `[Unit]` 에 `RequiresMountsFor=%t/containers`, `ExecStart=podman run --name=<이름> --cidfile=%t/%N.cid --replace --rm --cgroups=split … -d --sdnotify=conmon …`(키에서 온 인자, `PodmanArgs`, 이미지 순), `ExecStop`·`ExecStopPost` 는 `podman rm -v -f -i --cidfile=%t/%N.cid` 다. 네트워크·볼륨 유닛은 `Type=oneshot` 이고 네트워크는 `podman network create --ignore …` 를 부르며 서비스를 멈춰도 네트워크는 지워지지 않는다. `--rm` 때문에 **컨테이너 안에만 둔 데이터는 서비스를 정지하면 사라진다** — 이 문서의 유닛은 데이터를 모두 `Volume=` 으로 밖에 둔다. 이 모양이 프로파일 R 의 권장 템플릿(17.5절)의 근거이기도 하다.

**(4) 4.9.4 에 없거나 다른 것**

- 생성기 경로는 `/usr/lib/systemd/system-generators/podman-system-generator`(`podman-catatonit` 하위 패키지)와 `/usr/libexec/podman/quadlet`(`podman` 본 패키지) **둘 다 있다**(R-1 §3.3). 한 폴더만 시험할 때 `QUADLET_UNIT_DIRS` 는 절대 경로이고 콜론으로 여러 개를 준다.
- rootful 검색 경로는 `/etc/containers/systemd/` 와 `/usr/share/containers/systemd/` 두 곳이다(`/run/containers/systemd/` 는 4.9.4 에 없다). `podman quadlet install/list/print/rm` 명령도 없다 — 이 문서는 쓰지 않는다. `Umask=`·`SetMountsDependency=`(6.2.0 에서 추가)와 `.pod`(5.0.0)·`.build`(5.2.0) 유닛도 쓰지 않는다.
- **cgroup**: 4.9.4 man 은 "Quadlet 은 cgroup v2 를 요구한다"고 적는다. RHEL 8 의 기본은 cgroup v1 이므로 rootless(프로파일 Q)의 자원 한도는 경고만 남기고 무시된다("Resource limits are not supported and ignored on cgroups V1 rootless systems", 12절 T-24). 그래서 v1 호스트에서는 프로파일 R 이 기본 후보다(2.1절). cgroup v1 호스트에서 rootful Quadlet(형태 A)이 실제로 도는지는 **[확인 필요]**이고, 확인되기 전에는 형태 B(`podman run` 서비스, 17.5절)를 쓴다.
- `podman volume prune` 이 **미사용 이름 있는 볼륨 전부**를 지운다(6.0 부터 익명 볼륨만). 이 문서의 어떤 절차도 `volume prune`·`system prune -a` 를 쓰지 않는다(11.7절).

**(5) 본문 유닛을 4.9.4 에 넣을 때 바꿀 줄**: 없다. 본문이 이미 교집합 표기이므로 그대로 넣고 8.9절의 dryrun 으로 `unsupported key` 가 0건인지 본다. `Notify=healthy` 줄은 남겨 두어도 오류가 아니라 무시되며, 위 (2) 의 (a)·(b)·(c) 중 선택한 대응만 더하면 된다.

---

## 9. 시크릿 관리 (podman secret)

NFR-S-05: 비밀번호·키는 이미지, 유닛 파일, 환경 파일, 저장소에 넣지 않는다. 컨테이너에는 `podman secret` 을 **파일로 마운트**(`type=mount`)해 주고, 앱은 `*_FILE` 경로로 읽는다. 환경 변수(`type=env`)는 `podman inspect`·`/proc/<pid>/environ` 으로 새기 쉬워 쓰지 않는다. **예외는 한 곳**이다: `pps-llm`(vLLM)은 접근 키를 파일로 받지 못하고 `--api-key` 인자나 환경 변수 `VLLM_API_KEY` 로만 받는다(R-2 §A.1). 인자는 `ps`·`podman inspect` 에 값이 그대로 보이므로 환경 변수 형식 시크릿(`Secret=pps_llm_key,type=env,target=VLLM_API_KEY`, 8.8절)을 쓰고 노출 범위를 9.3절에 적었다.

이 절의 새 시크릿 이름은 `pps_law_oc`(법제처 OC)와 `pps_llm_key`(LLM 접근 키)다([00 §3.4](00_설계_전제_결정사항.md)의 고정 이름). 종전 판의 LLM 키 시크릿 이름은 폐기했고, 이 문서·유닛·스크립트에서 LLM 키는 `pps_llm_key` 하나로 쓴다.

### 9.1 목록

| 시크릿 이름 | 내용 | 주입 대상(유닛) | 컨테이너 안 경로 | 필수 | 비고 |
|---|---|---|---|---|---|
| `pps_db_admin_password` | PostgreSQL 관리 역할 `pps_admin` 비밀번호 | `pps-db` | `/run/secrets/pps_db_admin_password` | 필수 | 최초 initdb 에서만 사용(`POSTGRES_PASSWORD_FILE`) |
| `pps_db_web_password` | 역할 `pps_web` 비밀번호 | `pps-web`, `pps-db`(역할 생성용) | `/run/secrets/pps_db_web_password` | 필수 | 최소 권한 역할 |
| `pps_db_worker_password` | 역할 `pps_worker` 비밀번호 | `pps-worker`, `pps-db`(역할 생성용) | `/run/secrets/pps_db_worker_password` | 필수 | |
| `pps_session_key` | 세션·CSRF 토큰 서명 키(무작위 48바이트 이상) | `pps-web` | `/run/secrets/pps_session_key` | 필수 | NFR-S-02 |
| `pps_audit_hmac_key` | 감사 로그 무결성(해시 체인/HMAC) 키 | `pps-web`, `pps-worker`(반입·배치 감사 기록, 감사 봉인·검증 작업) | `/run/secrets/pps_audit_hmac_key` | 필수 | NFR-S-04 [제안]. 두 컨테이너가 같은 키 ID 로 같은 체인에 쓴다. 교체 방식은 05 문서(5.4절, 6.2절) |
| `pps_pkg_pubkey` | 법령 반입 패키지 **서명 검증 공개키** | `pps-worker` | `/run/secrets/pps_pkg_pubkey` | 필수 | FR-J-01. 비밀이 아니라 무결성 값. 개인키는 인터넷 영역에만 있다 |
| `pps_law_oc` | 법제처 국가법령정보 공동활용 API 의 **OC**(신청해 받은 API 인증값) | `pps-worker`(`type=mount`) | `/run/secrets/pps_law_oc` | `LAW_API_MODE` 가 `hybrid`·`direct` 이면 필수, `import` 이면 불필요 | FR-J-02, ADR-13, Q-26. OC 는 호출 URL 의 요청 변수라(R-2 §B) 앱이 URL 을 로그·`external_call_log`·오류 메시지에 그대로 남기지 않아야 한다(04·06 요구사항). 값을 환경 파일·화면·문서에 쓰지 않는다. 서버 IP 등록 여부는 [확인 필요: Q-26] |
| `pps_llm_key` | `pps-llm`(vLLM)의 접근 키, 또는 사내 LLM 게이트웨이·기존 vLLM 호스트의 키 | `pps-llm`(**`type=env`**, 컨테이너 안 환경 변수 `VLLM_API_KEY`), `pps-worker`(`type=mount`) | `pps-worker`: `/run/secrets/pps_llm_key`. `pps-llm`: 환경 변수 | 선택(LLM 서버가 키를 요구하면 필수) | Q-05, ADR-05. 종전 판의 LLM 키 이름을 대체(00 §3.4). 배치 a 이면 이 서버에서 만든 값을 두 컨테이너가 같이 쓰고, 배치 b·게이트웨이이면 그 서버가 정한 값을 `pps-worker` 에만 둔다. 환경 변수 형식은 8.8절·이 절 위의 예외 한 곳 |
| `pps_ldap_bind_password` | LDAP/AD 바인드 계정 비밀번호 | `pps-web` | `/run/secrets/pps_ldap_bind_password` | 선택 | Q-06, FR-A-01 |
| `pps_app_enc_key` | TOTP 비밀 등 앱 암호화 키(05 §6.2) | `pps-web` | `/run/secrets/pps_app_enc_key` | 05 문서의 2차 인증을 쓰면 필수 | 분실하면 TOTP 복호 불가. 재생성 불가 키이므로 봉인 보관 2곳(9.5절). 연 1회 교체 |

05 문서(§6.2)가 더 정한 값: **`pps_owner`**(DDL 마이그레이션 역할)의 비밀번호는 **호스트에 두지 않고** 봉인 보관했다가 배포 때만 일회성으로 주입하며, 초기 관리자 부트스트랩 토큰도 같은 방식이다. 이 문서의 유닛에는 `pps_owner` 시크릿을 넣지 않는다(마이그레이션을 하는 배포 절차에서 05·06 문서가 정한다). 05 문서는 `pps_backup`(읽기 전용 백업 역할)도 제안했으나 이 문서의 백업 스크립트는 관리 역할 `pps_admin` 의 로컬 소켓 접속(8.4절 [확인 필요])을 쓴다 **[확인 필요: 05 와 맞추기]**.

TLS 개인키는 시크릿이 아니라 `/srv/pps/certs/pps.key`(0600)에 둔다(P-05). 이유는 인증서 교체를 컨테이너 재시작 없이 reload 로 끝내기 위해서다(`podman secret create --replace` 는 실행 중 컨테이너에 반영되지 않는다: 참고자료 6항).

### 9.2 생성

값을 화면·셸 기록·프로세스 목록에 남기지 않는다. 무작위 값은 만들면서 곧바로 시크릿에 넣는다. 사람이 정해야 하는 값만 `read -s` 로 받는다.

```bash
# 실행 계정: ppsrun
umask 077
# 무작위 비밀번호·키 (값을 출력하지 않는다)
for n in pps_db_admin_password pps_db_web_password pps_db_worker_password; do
  openssl rand -hex 24 | tr -d '\n' | podman secret create "$n" -
done
openssl rand -base64 48 | tr -d '\n' | podman secret create pps_session_key -
openssl rand -base64 48 | tr -d '\n' | podman secret create pps_audit_hmac_key -
# 공개키: 인터넷 영역에서 받은 파일(지문을 담당자 간에 별도 경로로 확인한 뒤)
sha256sum /srv/pps/import/inbox/pkg-sign.pub.pem                       # 발급자가 전달한 값과 대조
podman secret create pps_pkg_pubkey /srv/pps/import/inbox/pkg-sign.pub.pem
# 사람이 정하는 값(선택 시크릿)
read -rsp 'LDAP bind password: ' P; echo; printf '%s' "$P" | podman secret create pps_ldap_bind_password -; unset P
# 법제처 OC: 신청해 받은 사람이 직접 입력한다(화면에 보이지 않게). 값을 파일·셸 기록·메신저·문서에 남기지 않는다. LAW_API_MODE=import 로만 쓰면 만들지 않는다
read -rsp 'law OC: ' P; echo; printf '%s' "$P" | podman secret create pps_law_oc -; unset P
# LLM 접근 키: 배치 a(pps-llm)이면 이 서버에서 무작위로 만들어 곧바로 시크릿에 넣는다(값을 출력하지 않는다). 배치 b·게이트웨이이면 그 서버 관리자가 알려 준 값을 위와 같이 read -rsp 로 입력한다
openssl rand -base64 36 | tr -d '\n' | podman secret create pps_llm_key -
podman secret ls
```

프로파일 R 에서는 위 명령을 root 로 실행하고 시크릿은 root 의 저장소에 만들어진다(17.2절). `podman secret ls` 는 이름만 보이며 값은 보이지 않는다. 임시 값으로 만들었다가 나중에 바꾸는 식의 운영은 하지 않는다 — OC 를 아직 받지 못했으면 `pps_law_oc` 를 만들지 않고 `LAW_API_MODE=import` 로 시작한다.

### 9.3 보호 수준과 한계

- 기본 드라이버 `file` 은 "읽기 보호된 파일"이며 **암호화한다고는 하지 않는다**(참고자료 2-6). 저장 위치는 `ppsrun` 의 컨테이너 저장소(`~/.local/share/containers/storage/secrets` 하위)이고, `ppsrun` 계정과 root 는 `podman secret inspect --showsecret <이름>` 으로 값을 볼 수 있다. 따라서 **`ppsrun` 계정 접근 통제(3.1절, sudo 제한)와 디스크 암호화**가 보호의 핵심이다.
- 더 강한 저장이 필요하면 `pass` 드라이버(GPG)를 검토한다(참고자료 2-6). 폐쇄망에서 GPG 키 관리 부담이 늘어나므로 05 문서의 보안 등급에 따라 결정한다 **[확인 필요: 운영 절차는 미검증]**.
- 시크릿은 최대 512 kB(참고자료 6항)다. 값은 줄바꿈 없이 넣는다(`tr -d '\n'`).
- 마운트된 시크릿은 컨테이너 안에서 `uid/gid/mode` 로 지정한 소유·권한을 가진다(기본 uid/gid 0, mode 0444: 참고자료 6항). 이 문서는 컨테이너 사용자(10001, DB 999)만 읽도록 0400 으로 지정했다.
- **환경 변수 형식(`pps-llm` 의 `VLLM_API_KEY`) 한 곳의 노출 범위**: 값이 컨테이너 프로세스의 환경에 들어가므로 같은 컨테이너 안의 프로세스(`/proc/1/environ`)와 호스트의 root, 그리고 `podman exec pps-llm env` 를 칠 수 있는 계정이 볼 수 있다. 이 계정들은 어차피 `podman secret inspect --showsecret` 으로도 볼 수 있어 **노출 집단이 늘지는 않는다** [추정]. 다만 `podman inspect pps-llm` 의 환경 목록에 값이 나타나는지는 4.9.4 에서 확인하지 못했다 **[확인 필요: 15.6절의 시험]** — 나타나면 `podman inspect` 출력을 문서·티켓에 옮기지 않는다. 키는 `/v1/…` 경로만 보호하고 `/health`·`/metrics` 는 키 없이 열려 있으므로(R-2 §A.1) `pps-llm` 은 호스트에 게시하지 않는다(8.8절).
- **OC**(`pps_law_oc`)는 호출 URL 의 요청 변수라 앱·프록시·방화벽·법제처 쪽 접속 이력에 URL 형태로 남을 수 있다. 호스트의 `pps-proxy` 접근 로그는 법제처로 가는 호출을 보지 않는다(외부 호출은 `pps-worker` 에서만 나간다, ADR-16). `external_call_log` 와 앱 오류 메시지에서는 질의 문자열을 가린다(04·06 요구사항 [확인 필요]). 이 값이 노출됐다고 의심되면 9.4절의 재발급 절차를 한다.

### 9.4 교체 절차

공통: `podman secret create --replace` 는 **실행 중인 컨테이너에 영향을 주지 않고 새로 만들어지는 컨테이너부터 적용**된다(참고자료 6항). 따라서 교체 후 해당 유닛을 재시작한다. 모든 교체는 점검 창구(계획 정지 허용: NFR-O-04)에서 하고 감사 기록(05 문서)을 남긴다.

| 시크릿 | 순서 | 영향 |
|---|---|---|
| DB 역할 비밀번호(`pps_db_web_password`, `pps_db_worker_password`) | ① DB 에서 `ALTER ROLE` ② 시크릿 `--replace` ③ 해당 유닛 재시작 | ①~③ 사이 해당 앱의 DB 연결 실패. 5분 이내로 끝낸다 |
| `pps_db_admin_password` | 같은 방식으로 `pps_admin` 에 적용. 앱은 이 역할을 쓰지 않는다 | 영향 거의 없음 |
| `pps_session_key` | `--replace` 후 `pps-web` 재시작 | **모든 로그인 세션이 끊긴다**(재로그인) |
| `pps_audit_hmac_key` | 키 식별자를 두고 이전 키를 보존한 채 신규 키로 전환(검증에 이전 키가 필요) | 05 문서 절차 따름. 임의 교체 금지 [제안] |
| `pps_pkg_pubkey` | 새 공개키 지문 확인 → 이전 키와 함께 한 파일에 넣거나 전환 기간을 둠 → `--replace` → `pps-worker` 재시작 | 교체 전·후 키로 서명된 패키지가 섞이면 전환 기간 동안 두 키 모두 필요 |
| `pps_law_oc` | 법제처(OC 소유자)가 새 인증값을 알리면 사람이 직접 입력해 `--replace`(9.2절) → `pps-worker` 재시작 → 설정 화면의 '연결 시험'으로 확인(`EXT_CONNECTION_TEST`) | 재시작 동안 워커의 법제처 조회와 배치가 멈춘다(웹은 캐시·반입분으로 계속). 값이 노출됐다고 의심되면 즉시 법제처에서 인증값을 재발급하고 이 절차를 한다 |
| `pps_llm_key` | 배치 a: 새 무작위 값을 만들어 `--replace` → **`pps-llm` 과 `pps-worker` 를 둘 다 재시작**(한쪽만 바꾸면 인증 실패). 배치 b·게이트웨이: 그 서버 관리자가 새 키를 알리면 `--replace` → `pps-worker` 재시작 | 재시작 동안 LLM 호출이 안 되며 앱은 규칙층만의 결과로 계속한다(FR-J-06). 연결 시험으로 확인 |
| `pps_ldap_bind_password` | 발급처에서 새 값 수령 → `--replace` → 해당 유닛 재시작 | |

DB 역할 비밀번호 교체 예(값은 표준 입력으로만 전달해 프로세스 목록에 남기지 않는다):

```bash
# 실행 계정: ppsrun
NEW=$(openssl rand -hex 24)
printf "ALTER ROLE pps_web PASSWORD '%s';\n" "$NEW" | podman exec -i pps-db psql -h /tmp -U pps_admin -d pps -v ON_ERROR_STOP=1
printf '%s' "$NEW" | podman secret create --replace pps_db_web_password -
unset NEW
systemctl --user restart pps-web.service            # 프록시도 Requires 로 함께 재시작된다
podman exec pps-web sh -c 'test -s /run/secrets/pps_db_web_password && echo mounted'
curl -fsS --cacert /srv/pps/certs/ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do
```

### 9.5 보관·백업·분실

- 시크릿 값은 백업 스크립트(11.5절)에 **포함하지 않는다**(평문 복사본을 늘리지 않는다). 복구 시 새 무작위 값으로 만들 수 있는 것(DB 비밀번호, 세션 키)은 새로 생성하고, **되살려야 하는 값**(공개키, `pps_audit_hmac_key`, LDAP 비밀번호, 배치 b·게이트웨이의 LLM 키)은 조직의 비밀 보관소(봉인 봉투 또는 승인된 금고)에 이중 보관한다. 보관 위치·담당자는 05 문서에서 정한다.
- **`pps_law_oc` 는 이 서버나 문서에서 되살리지 못한다.** 값을 잃으면 OC 소유자가 법제처 포털의 신청 정보에서 확인하거나 재발급받아야 한다(R-2 §B, Q-26). 그 사이에는 `LAW_API_MODE=import`(반입분·캐시)로 운영한다. OC 값 자체는 이 문서·설정 화면 캡처·티켓·메신저에 적지 않는다(적어도 `<OC 인증값>` 자리표시자로만 쓴다).
- 점검: `podman secret ls` 의 이름이 9.1절 표와 일치(폐기된 종전 LLM 키 이름이 남아 있지 않음), `podman inspect pps-web --format '{{.Config.Env}}'` 에 비밀 값이 나오지 않음(AT-33). `pps-llm` 은 같은 점검에서 `VLLM_API_KEY` 값이 나오는지 따로 본다(9.3절, 15.6절).

---

## 10. 이미지 공급망 (D-10)

NFR-S-06, CON-05: 이미지·패키지는 반입 절차를 거치고, 서명·SBOM·취약점 검사 후에만 운영에 들어간다. 폐쇄망의 서비스 호스트는 외부 레지스트리에서 아무것도 받지 않는다.

반입 대상은 네 갈래다. (1) **자체 빌드 이미지 4종**(`pps/proxy`, `pps/web`, `pps/worker`, `pps/db`). (2) **공식 이미지 그대로인 `vllm/vllm-openai`**(배치 a 일 때만, 약 10 GB). (3) **모델 가중치**(배치 a 일 때만, 이미지와 별도 패키지, 10.8절). (4) 정부 CA 등 **신뢰 번들**과 법령 반입 패키지(6.8절, FR-J-01). Tomcat 공식 이미지(경로 S)는 `pps/web` 의 베이스로 **빌드할 때만** 받고(7.3절) 서비스 호스트에는 결과 이미지 `pps/web` 만 들어온다. 이 절은 인접 프로젝트 기록의 교훈([인접 기록] R-3 L-06·L-18·L-21·L-22, 이 프로젝트 서버와 같은지 미확인(Q-28))을 더했다: 옛 코드가 섞이는 길 5가지 점검과 파일 지문 목록(10.2절), `--no-cache`, 핀·해시, 날짜 태그만(`latest` 금지), 베이스 이미지 계열 승인 질의(7.1절).

### 10.1 D-10 이미지 빌드·반입·기동 파이프라인 (Mermaid)

```mermaid
flowchart TB
  subgraph NET["인터넷 영역 (빌드 서버)"]
    src["소스, Containerfile, 베이스 다이제스트"] --> build["podman build --no-cache (자체 이미지 4종)"]
    official["공식 vLLM 이미지와 모델 가중치 (배치 a 만): 받기, 다이제스트와 해시 기록"] --> scan
    build --> scan["취약점 검사 (예: Trivy)"]
    scan --> sbom["SBOM 생성 (예: Syft, CycloneDX)"]
    sbom --> save["이미지 저장 (oci-archive 또는 dir)"]
    save --> sign["SHA256SUMS 작성과 서명 (gpg detach-sign)"]
  end
  sign --> media["반입 매체 (승인 USB, DVD, 또는 망연계)"]
  media --> av["반입 승인과 악성코드 검사"]
  subgraph CLOSED["폐쇄망 서비스 호스트"]
    av --> verify["검증 (gpg --verify, sha256sum -c)"]
    verify -->|"실패"| reject["거부와 기록 (rejected)"]
    verify -->|"성공"| load["podman load 또는 skopeo copy 로 내부 레지스트리"]
    load --> digest["다이제스트와 이미지 ID 비교"]
    digest -->|"불일치"| reject
    digest -->|"일치"| unit["유닛 Image= 갱신 (이전 유닛 보관)"]
    unit --> restart["재시작과 헬스 확인"]
    restart -->|"실패"| rollback["롤백 (이전 유닛과 이미지, 15분 이내)"]
    restart -->|"성공"| done["완료와 기록"]
  end
```

### 10.2 인터넷 영역: 빌드 → 검사 → SBOM → 저장 → 서명

> 인터넷 영역 빌드 서버의 도구(Trivy, Syft 등)는 **제안 예시**이며 참고자료의 확인 범위 밖이다. 조직이 승인한 도구로 바꿀 수 있다. 취약점 DB 는 인터넷 영역에서 갱신한다.

```bash
# 인터넷 영역 빌드 서버. TAG=YYYYMMDD-NN (날짜 태그만 쓴다. latest 금지)
export TAG=20261216-01
# (0) 빌드 전 점검: 아래 "옛 코드가 섞이는 5가지 길" 을 먼저 확인한다
# (1) 자체 이미지는 항상 --no-cache (빌드 캐시가 앞 판 레이어를 재사용하지 않게)
for n in proxy web worker db; do
  podman build --no-cache --format oci -f Containerfile.$n -t localhost/pps/$n:$TAG .
done
# (2) 배치 a(pps-llm)를 쓸 때만: 공식 vLLM 이미지는 빌드하지 않고 받아서 같은 방식으로 저장한다. 숫자 태그만(latest·nightly 금지)
export VLLM_TAG=v<고정 버전>
podman pull docker.io/vllm/vllm-openai:$VLLM_TAG
mkdir -p rel/images rel/sbom rel/scan rel/units rel/fingerprint
for n in proxy web worker db; do
  trivy image --severity HIGH,CRITICAL --format json -o rel/scan/$n.json localhost/pps/$n:$TAG      # 예시 도구
  syft localhost/pps/$n:$TAG -o cyclonedx-json=rel/sbom/$n.cdx.json                                   # 예시 도구
  # 이미지 속 앱 파일의 해시 목록: 옛 코드 혼입의 마지막 관문이다. 서버에서 같은 명령으로 다시 만들어 대조한다(17.8절). 앱 경로는 7.4절 Containerfile 의 값 [제안]
  case $n in worker) APP=/app;; web) APP=/usr/local/tomcat/webapps/pps-industry;; proxy) APP=/usr/share/pps/static/pps-industry;; db) APP=/docker-entrypoint-initdb.d;; esac
  podman run --rm --entrypoint sh localhost/pps/$n:$TAG -c "cd $APP && find . -type f | sort | xargs sha256sum" > rel/fingerprint/$n.sha256
  # 경로 L(레지스트리 없음): oci-archive.   경로 R(내부 레지스트리): dir 형식
  podman save --format oci-archive -o rel/images/${n}_$TAG.tar localhost/pps/$n:$TAG
  skopeo copy containers-storage:localhost/pps/$n:$TAG dir:rel/images/${n}_$TAG.dir
  # 매니페스트 다이제스트(dir 형식의 manifest.json 해시)와 이미지 ID 를 기록
  printf '%s\t%s\t%s\t%s\n' "$n" "$TAG" "sha256:$(sha256sum rel/images/${n}_$TAG.dir/manifest.json | cut -d' ' -f1)" \
    "$(podman image inspect --format '{{.Id}}' localhost/pps/$n:$TAG)" >> rel/release-$TAG.manifest
done
# (2) 공식 vLLM 이미지(배치 a): 같은 검사·SBOM·저장. manifest 의 첫 칸에는 전체 이름을 그대로 적는다(유닛의 Image= 와 같은 이름). 경로 L·R 중 쓰는 형식만 만든다(약 10 GB)
trivy image --severity HIGH,CRITICAL --format json -o rel/scan/vllm-openai.json docker.io/vllm/vllm-openai:$VLLM_TAG      # 예시 도구
syft docker.io/vllm/vllm-openai:$VLLM_TAG -o cyclonedx-json=rel/sbom/vllm-openai.cdx.json                                   # 예시 도구
podman save --format oci-archive -o rel/images/vllm-openai_$VLLM_TAG.tar docker.io/vllm/vllm-openai:$VLLM_TAG
skopeo copy containers-storage:docker.io/vllm/vllm-openai:$VLLM_TAG dir:rel/images/vllm-openai_$VLLM_TAG.dir
printf '%s\t%s\t%s\t%s\n' "docker.io/vllm/vllm-openai" "$VLLM_TAG" "sha256:$(sha256sum rel/images/vllm-openai_$VLLM_TAG.dir/manifest.json | cut -d' ' -f1)" \
  "$(podman image inspect --format '{{.Id}}' docker.io/vllm/vllm-openai:$VLLM_TAG)" >> rel/release-$TAG.manifest
printf 'TAG=%s\nBUILT=%s\nSCHEMA_CHANGE=<예/아니오>\nSOURCE_COMMIT=<커밋>\nVLLM_TAG=%s\n' "$TAG" "$(date -Is)" "${VLLM_TAG:-없음}" > rel/RELEASE.txt
(cd rel && find . -type f ! -name 'SHA256SUMS*' -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
gpg --batch --yes --armor --detach-sign -u <서명 키 ID> rel/SHA256SUMS       # rel/SHA256SUMS.asc
```

- 서명은 **패키지 단위**(SHA256SUMS 의 분리 서명)가 기본이다. 폐쇄망에서 추가 인프라 없이 `gpg --verify` 로 검증할 수 있다. 개인키는 인터넷 영역의 승인된 서명 담당자만 가진다.
- 이미지 자체의 서명(`skopeo copy --sign-by`, `--sign-by-sigstore`)과 `policy.json` 의 `signedBy`/`sigstoreSigned` 강제는 참고자료 2-5 에서 지원은 확인했으나 **오프라인 검증 방식(특히 sigstore 의 Fulcio/Rekor)과 skopeo 사용 예는 확인하지 못했다 [확인 필요]**. 따라서 2단계 도입으로 한다: 1단계 = 패키지 서명 + `policy.json` default reject(10.6절), 2단계 = 키 기반(GPG 공개키 `keyPath`) 이미지 서명을 대상 서버에서 시험한 뒤 강제.
- **옛 코드가 번들에 섞이는 5가지 길**(R-3 L-06 [인접 기록] — 이 프로젝트의 빌드 환경에서도 같은 길이 있는지는 미확인(Q-28)). 빌드 전에 각각 확인하고 결과를 `RELEASE.txt` 옆 기록에 남긴다: ① 소스 갱신(`git pull` 등)이 실패했는데 모르고 굽기 ② 커밋하지 않은 고침·옛 파일이 작업 폴더에 남아 있음 ③ 다른 사본을 가리키는 링크(정션·심볼릭)에서 복사 ④ 스테이징(빌드 컨텍스트 복사)을 새로 만들지 않고 지난 복사본으로 굽기 ⑤ 빌드 캐시가 앞 판 레이어를 재사용(→ 위 스크립트의 `--no-cache`). **마지막 관문은 파일 지문 목록**이다: 이미지 속 앱 파일의 해시 목록(`rel/fingerprint/<이름>.sha256`)을 패키지에 싣고, 서버에서 컨테이너 안의 같은 경로를 같은 명령으로 해시해 대조한다(17.8절, 11.6절). 인수한 소스(경로 S)의 원본 불변 보관·패치 규칙은 10 문서가 가진다.
- **공급망 점검**(R-3 L-18 [인접 기록]을 이 스택에 맞춘 [제안]): 의존 출처를 공식 저장소(Maven Central·PyPI·배포판 보안 저장소)로 고정하고, 의존 전부를 버전 고정(`requirements.lock` 의 `==`, 오프라인 Maven 저장소 스냅샷)·해시 대조하며, **이름이 비슷한 패키지는 오타 사칭을 의심해 소유 주체까지 확인**한다. 컴파일된 바이너리(휠·jar)는 역분석이 범위 밖임을 한계로 적는다. 취약점 지정 목록(CVE)에 올라온 부품은 공격 경로가 닫혀 있어도 이미지에 남기지 않는다. 이미지 안의 `pip freeze`·jar 목록은 선언한 목록과 대조한다. 상세는 05 §7.
- **베이스 이미지 계열**(Debian·Alpine·UBI)과 공식 이미지(Tomcat, vLLM, PostgreSQL)는 조직 정책상 반입 승인에서 반려될 수 있다. **번들을 만들기 전에** 계열 승인 여부를 묻는다(R-3 L-22 [인접 기록], 7.1절, Q-28). 승인 전에는 한 계열로 고정하지 않는다.
- **날짜 태그만** 쓴다(`YYYYMMDD-NN`, 7.1절). `latest`·`nightly` 를 이미지 이름에 쓰지 않는다(R-3 L-21 [인접 기록]). 공식 이미지(vLLM)의 태그는 그 프로젝트의 숫자 태그(`v<버전>`)를 그대로 쓰되 다이제스트를 함께 고정한다(7.2절).

### 10.3 반입 패키지 구성

```text
release-<태그>/
  RELEASE.txt                    # TAG, 빌드 일시, 소스 커밋, 스키마 변경 여부(DB 롤백 영향), VLLM_TAG(배치 a 만)
  release-<태그>.manifest        # 이름 \t 태그 \t 매니페스트 다이제스트 \t 이미지 ID (자체 4종 + 공식 vLLM 이미지는 전체 이름 docker.io/vllm/vllm-openai, 배치 a 만)
  images/<이름>_<태그>.tar       # 경로 L(podman load)
  images/<이름>_<태그>.dir/      # 경로 R(skopeo copy → 내부 레지스트리)
  fingerprint/<이름>.sha256      # 이미지 속 앱 파일의 해시 목록(자체 4종. 옛 코드 혼입 점검, 17.8절·11.6절)
  units/*.container              # Image= 가 새 다이제스트로 채워진 유닛 사본(프로파일 R 은 units/*.service, 17.5절)
  sbom/<이름>.cdx.json  scan/<이름>.json
  SHA256SUMS  SHA256SUMS.asc
```

pdf.js 번들 버전과 글꼴 파일 해시도 `RELEASE.txt` 에 적는다(7.3절). **모델 가중치는 이 패키지에 넣지 않고** 별도 패키지로 반입한다(10.8절). 정부 CA 번들과 지문 목록은 6.8절의 별도 절차다.

### 10.4 반입 체크리스트

- [ ] 반입 요청서(릴리스 태그, 변경 요약, 스키마 변경 여부) 승인
- [ ] 매체 악성코드 검사 결과 첨부(반입 담당 부서)
- [ ] 서명 키 지문이 최초 구축 때 별도 경로로 확인한 값과 같음
- [ ] `gpg --verify SHA256SUMS.asc SHA256SUMS` 성공
- [ ] `sha256sum -c SHA256SUMS` 전부 OK
- [ ] 취약점 검사 결과: HIGH/CRITICAL 항목에 대한 판단(예외 승인 포함) 기록
- [ ] SBOM 보관(`/srv/pps/backup/images/<태그>/sbom`)
- [ ] **옛 코드 혼입 5가지 길 점검 기록**과 이미지 `--no-cache` 빌드 확인(10.2절). 적재 후 파일 지문 목록 대조 결과(17.8절) 첨부
- [ ] 베이스·공식 이미지 계열(Debian·Alpine·UBI, Tomcat, vLLM, PostgreSQL) 반입 승인 확인(7.1절, Q-28)
- [ ] (배치 a) vLLM 이미지: 태그·다이제스트·압축 크기 기록, 반입 매체 용량 확인, **필요한 CUDA·드라이버 요구와 호스트 드라이버 대조**(2.10절, 8.8절 [확인 필요])
- [ ] (배치 a) 모델 가중치 패키지(10.8절): 서명·체크섬·라이선스·출처 확인
- [ ] 반영 시각이 **업무 시간 밖**이고 무중단이 아님을 사전 공지(R-3 L-21, 11.6절)
- [ ] 적재 후 이미지 ID·다이제스트가 매니페스트와 일치(10.5절)
- [ ] **직전 릴리스 이미지와 유닛이 보관되어 있음**(롤백용, 10.7절)
- [ ] 업그레이드 직전 백업 성공 확인(11.5절)
- [ ] 반입 기록(일시, 담당자, 태그, 결과) 점검표에 기록

### 10.5 폐쇄망: 검증 → 적재 스크립트

```bash
#!/bin/bash
# 실행 계정: ppsrun(프로파일 R 은 서비스 저장소를 쥔 root: 17.2절)   파일: /srv/pps/app/bin/pps-import-release.sh   사용: pps-import-release.sh <release 디렉터리> [L|R]
set -euo pipefail
R=${1:?release 디렉터리}; MODE=${2:-L}
export GNUPGHOME=/srv/pps/app/gnupg                    # 서명 공개키만 들어 있는 전용 키링(최초 구축 때 import)
cd "$R"
gpg --verify SHA256SUMS.asc SHA256SUMS                 # 실패하면 set -e 로 중단
sha256sum -c SHA256SUMS
TAG=$(sed -n 's/^TAG=//p' RELEASE.txt)
case "$TAG" in [0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-[0-9][0-9]) ;; *) echo "태그 형식 오류"; exit 1;; esac
mkdir -p "/srv/pps/backup/images/$TAG" && cp -a . "/srv/pps/backup/images/$TAG/"      # 롤백용 보관
while IFS=$'\t' read -r name tag mdigest iid; do
  case "$name" in \#*|"") continue;; esac
  # 공식 이미지(vLLM)는 이름에 / 가 있다(docker.io/vllm/vllm-openai). 그 이름 그대로 적재해야 pps-llm.container 의 Image= 와 맞는다
  base=${name##*/}
  case "$name" in */*) LOCAL="${name}:${tag}";; *) LOCAL="localhost/pps/${name}:${tag}";; esac
  if [ "$MODE" = L ]; then
    podman load -i "images/${base}_${tag}.tar" >/dev/null
    REF="$LOCAL"                                                           # 적재 후 이름이 위 값과 같은지 podman image ls 로 본다. 다르면 podman tag [확인 필요]
  else
    skopeo copy --preserve-digests "dir:images/${base}_${tag}.dir" "docker://registry.internal/pps/${base}:${tag}"
    REF="registry.internal/pps/${base}:${tag}"; podman pull "$REF" >/dev/null     # 경로 R 에서는 pps-llm.container 의 Image= 도 이 이름으로 바꾼다
  fi
  got=$(podman image inspect --format '{{.Id}}' "$REF")
  [ "$got" = "$iid" ] || { echo "이미지 ID 불일치: $name ($got != $iid)"; exit 1; }
  dg=$(podman image inspect --format '{{.Digest}}' "$REF")
  echo "OK $name:$tag id=$got digest=$dg manifest=$mdigest $( [ "$dg" = "$mdigest" ] && echo '(다이제스트 일치)' || echo '(다이제스트 다름: 태그+이미지ID 로 고정)' )"
done < "release-$TAG.manifest"
echo "반입 검증 완료: $TAG  → 파일 지문 목록 대조(17.8절)와 유닛 갱신은 11.6절"
```

- 경로 R 의 `skopeo copy dir:` → `docker://` 와 `--preserve-digests` 는 참고자료 2-5, 5항에서 확인했다. 경로 L 의 `podman load -i` 도 확인됐다. `oci-archive:` 를 skopeo 의 소스·대상으로 쓰는 것은 확인하지 못했으므로(참고자료 5항) 이 문서는 `podman save`/`podman load` 와 `dir:` 로만 구성했다.
- 경로 R 에서 `podman pull` 은 내부 레지스트리에서만 받는다(10.6절 정책이 외부를 막는다).
- 이 스크립트가 스크립트 실행을 제한하는 호스트(R-3 L-01·L-02 [인접 기록], Q-28)에서 막히면 서명 확인(`gpg --verify`)·체크섬(`sha256sum -c`)·적재(`podman load -i`)·ID 확인(`podman image inspect`)을 **한 줄씩 손으로** 친다. 차단된 명령은 반복하지 않고 담당자에게 알린다(2.12절).
- **파일 지문 목록 대조**: 적재 직후(기동 전)에 이미지 속 앱 파일 해시가 패키지의 `fingerprint/<이름>.sha256` 과 같은지 본다 — `podman run --rm --entrypoint sh <이미지> -c "cd <앱 경로> && find . -type f | sort | xargs sha256sum"` 의 출력이 목록과 한 줄도 다르지 않아야 한다(10.2절의 같은 명령). 다르면 옛 코드·다른 판이 섞인 것이므로 반영을 멈춘다.

### 10.6 `policy.json` 과 `registries.conf` (외부 레지스트리 차단)

위치: `~ppsrun/.config/containers/` 에 두면 `/etc/containers/` 보다 우선한다(참고자료 5항). 시스템 전체 영향을 피하려고 사용자 위치를 쓴다.

```json
{
  "default": [ { "type": "reject" } ],
  "transports": {
    "docker": {
      "registry.internal/pps": [ { "type": "insecureAcceptAnything" } ]
    },
    "dir":                { "": [ { "type": "insecureAcceptAnything" } ] },
    "oci-archive":        { "": [ { "type": "insecureAcceptAnything" } ] },
    "docker-archive":     { "": [ { "type": "insecureAcceptAnything" } ] },
    "containers-storage": { "": [ { "type": "insecureAcceptAnything" } ] }
  }
}
```

- `default: reject` 가 핵심이다(참고자료 2-5: 공식 문서가 강하게 권장). 내부 레지스트리 범위와 **서명·체크섬이 이미 검증된 로컬 전송**만 허용하고 그 밖의 모든 출처는 거부한다.
- 로컬 전송을 `insecureAcceptAnything` 으로 둔 이유: 무결성은 10.5절의 서명·체크섬 검증이 책임진다. 2단계 도입 시 `registry.internal/pps` 항목을 `{"type":"signedBy","keyType":"GPGKeys","keyPath":"<공개키 경로>"}` 로 바꾼다 **[확인 필요: 서명이 레지스트리에 함께 저장되는 방식(lookaside)을 대상 서버에서 시험]**.
- 각 전송(`dir`, `oci-archive` 등)에 정책이 적용되는지는 도구에 따라 다를 수 있다 **[확인 필요]**. 아래 시험으로 확정한다.

```toml
# ~/.config/containers/registries.conf
unqualified-search-registries = []
short-name-mode = "enforcing"

[[registry]]
prefix   = "registry.internal"
location = "registry.internal"
insecure = false

# 외부 레지스트리 차단(이중 안전장치). 필요한 만큼 추가
[[registry]]
prefix = "docker.io"
location = "docker.io"
blocked = true
[[registry]]
prefix = "quay.io"
location = "quay.io"
blocked = true
[[registry]]
prefix = "ghcr.io"
location = "ghcr.io"
blocked = true
[[registry]]
prefix = "registry.access.redhat.com"
location = "registry.access.redhat.com"
blocked = true
[[registry]]
prefix = "registry.redhat.io"
location = "registry.redhat.io"
blocked = true
```

- 짧은 이름 pull 을 막기 위해 `unqualified-search-registries` 를 비우고 `short-name-mode` 를 `enforcing` 으로 둔다(참고자료 2-5).
- 내부 레지스트리가 **내부 CA 인증서**를 쓰면 CA 를 `~/.config/containers/certs.d/registry.internal/ca.crt` 에 둔다 **[확인 필요: 참고자료 미확인의 containers 일반 규약]**.
- 시험(AT-05): `podman pull docker.io/library/alpine:latest` 가 **실패**(정책 거부 또는 차단 메시지)하고, 실패 시점에 외부 연결 시도 로그가 없다(`ss -tn state syn-sent`), `podman load -i <검증된 tar>` 는 성공한다.
- **`pps-llm` 의 이미지 이름과 `docker.io` 차단**: 공식 vLLM 이미지의 이름은 `docker.io/vllm/vllm-openai:v<버전>` 이고 위 설정은 `docker.io` 를 차단한다. 로컬에 적재된 이 이미지를 `Pull=never` 로 기동하는 것은 되어야 하는데, 차단 설정이 로컬 이미지 조회까지 막는지는 확인하지 못했다 **[확인 필요: 15.6절 시험]**. 막으면 적재 직후 `podman tag docker.io/vllm/vllm-openai:v<버전> localhost/pps/vllm-openai:<태그>` 로 로컬 이름을 더 붙이고 `pps-llm.container` 의 `Image=` 를 그 이름으로 바꾼다 [제안].
- **프로파일 R(rootful)에서는 이 두 파일이 `/etc/containers/` 의 시스템 파일이다.** 같은 호스트의 다른 서비스의 이미지 받기에도 영향을 주므로 **바꾸지 않는 것이 기본**이다 [제안]. 이 서비스의 이미지는 반입 절차로 적재한 것만 쓰므로 모든 기동에 `--pull=never`(`Pull=never`)를 쓰고 `podman pull` 을 하지 않는다(17.5절). 시스템 파일에 `default: reject`·`docker.io` 차단을 넣는 것은 호스트 담당자의 승인 사항이며, 바꾸기 전에 파일을 백업하고 전/후 `podman pull` 시험 대상을 이 서비스 이름으로만 한정한다(17.7절). 승인되지 않으면 AT-05 는 "이 서비스의 절차에 pull 이 없음"(저널 확인)으로 대신한다.

### 10.7 롤백용 이전 이미지 보관

- 최근 **3개 릴리스**의 이미지(tar 또는 dir)와 유닛 사본을 `/srv/pps/backup/images/<태그>/` 에 보관한다(10.5절 스크립트가 복사). 각 릴리스의 로컬 태그 `localhost/pps/<이름>:<태그>` 도 저장소에 남긴다.
- **`podman system prune -a` 와 `podman image prune -a` 를 쓰지 않는다**(사용하지 않는 이전 릴리스 이미지를 지운다). 정리는 11.7절의 절차로 한다.
- 4번째 이전 릴리스부터는 이미지 저장소에서 `podman rmi` 하고 tar 만 보관한다(필요 시 `podman load` 로 복원). `podman rmi` 는 **이름을 직접 적어** 지운다(`pps/` 접두사 이미지만. 와일드카드·`-a` 금지).
- vLLM 이미지(약 10 GB)와 모델 가중치는 자체 이미지보다 드물게 바뀌므로 **직전 버전 1개까지만** 로컬에 남기고 나머지는 매체에만 보관한다 [제안]. 디스크는 2.4절 배분 안에서 확인한다.
- **롤백은 이미지 태그를 이전 값으로 되돌리고 재시작**하는 것이다. 데이터(`pgdata`, `law` 등)는 이미지와 분리된 경로에 있어 영향이 없다. **무중단이 아니므로** 업무 시간 중 배포하지 않는다(R-3 L-21 [인접 기록], 11.6절). 스키마 변경이 있었던 릴리스는 DB 롤백에 영향이 있다(`RELEASE.txt` 의 `SCHEMA_CHANGE`).
- 프로파일 R 의 저장소는 root 저장소(`/var/lib/containers/storage`)이며 같은 호스트의 다른 서비스와 같은 저장소일 수 있다. 정리는 이 서비스의 이름만 대상으로 하고 `podman system prune`·`podman image prune -a`·`podman volume prune` 을 쓰지 않는다(17.7절).

### 10.8 모델 가중치 반입 (배치 a, 별도 패키지)

모델 가중치는 수 GB~수십 GB 이고 이미지보다 드물게 바뀌므로 **이미지 릴리스와 별도 패키지**로 반입한다 [제안]. 어떤 모델을 쓸지·라이선스 적합성·컨텍스트 길이는 04 문서와 발주처가 정하며 이 문서는 정하지 않는다. 배치 b(기존 vLLM 호스트)이거나 `LLM_ENABLED=false` 이면 이 절은 건너뛴다.

```text
model-<모델 이름>-<YYYYMMDD>/
  MODEL.txt       # 모델 이름, 출처(공개 저장소 이름과 고정한 리비전), 라이선스 이름·사용 조건 요약, 컨텍스트 길이, 양자화 여부, 필요한 GPU 메모리(대략), 반입 승인 번호
  LICENSE.txt     # 라이선스 원문
  files/          # safetensors 조각, config.json, 토크나이저 파일, 생성 설정
  SHA256SUMS  SHA256SUMS.asc
```

- **받기(인터넷 영역)**: 공개 저장소에서 **리비전을 고정**해 받는다(도구는 승인된 방법). 형식은 **safetensors** 만 받는다 — 역직렬화 때 코드가 실행될 수 있는 형식(`.bin` pickle 등)은 받지 않는다 [제안]. 모델 폴더에 실행 코드(`*.py`)가 있으면 반입하지 않는다. 서빙 인자 `--trust-remote-code` 는 쓰지 않으므로(8.8절) 그런 모델은 쓸 수 없다.
- **서명·해시**: 파일별 `sha256sum` 목록을 만들고 이미지 릴리스와 같은 방식으로 서명한다(10.2절). 폐쇄망에서는 `gpg --verify SHA256SUMS.asc SHA256SUMS`, `sha256sum -c SHA256SUMS`, 악성코드 검사(반입 담당 부서)를 거친다(10.4절 체크리스트).
- **배치**: 검증 후 `/srv/pps/models/<모델 이름>/` 로 복사한다. 소유자는 `ppsrun`(프로파일 R 은 root), 디렉터리 0755·파일 0644 로 **읽기 전용**이며 `pps-llm` 은 `:ro,z` 로만 마운트한다(8.8절). 라이선스·출처·해시 목록 파일은 모델 폴더 옆에 둔다. 용량은 반입 매체와 `/srv` 배분(2.4절)을 먼저 확인한다.
- **적용**: `pps-llm` 을 재시작하고 8.8절의 기동 확인 4단계(`/health` → `/v1/models` 에서 모델 이름과 `max_model_len` → 한 토큰 생성 → 외부 연결 없음)와 앱의 'LLM 연결 시험'(`EXT_CONNECTION_TEST`)을 통과해야 `LLM_MODEL`·`LLM_ENABLED` 설정을 바꾼다. 모델이 바뀌면 04 의 프롬프트·JSON 모드 시험(04 §7)을 다시 한다.
- **롤백**: 이전 모델 폴더를 지우지 않고 남겨 두었다가(직전 1개) `--model` 경로·`--served-model-name` 과 `LLM_MODEL` 을 이전 값으로 되돌린다.
- 모델 파일은 크므로 **백업 대상이 아니다**(11.5절). 반입 매체와 비밀 보관소의 원본이 복원 수단이다.

---

## 11. 운영 절차 (runbook)

> 모든 명령은 `ppsrun` 계정에서 실행한다(관리자는 `pps-as` 를 앞에 붙인다: 3.4절. sudo 가 금지된 호스트에서는 쓰지 못한다). 서비스 이름은 8.1절 표를 따른다. 계획 정지·변경은 변경관리 절차를 거친다.
>
> **프로파일 R**(rootful systemd + `podman run`, 17절)에서는 같은 작업의 명령이 `systemctl --user …` → `systemctl …`, `journalctl --user -u …` → `journalctl -u …`, `podman …` 은 root 저장소 기준으로 바뀐다(17.2절 표). 이 절의 명령은 프로파일 Q 로 적었다.
>
> **운영 규율**(R-3 [인접 기록], 이 프로젝트 서버와 같은지 미확인(Q-28)): ① 접근제어가 걸린 호스트에서는 명령을 **한 줄씩 손으로** 치고, 차단된 명령을 반복하지 않는다(2.12절, L-01·L-03). ② 반영의 증거는 `systemctl status` 의 `active` 가 아니라 **세 줄**(이미지 이름·버전 응답·준비 응답, 17.8절)이다(L-05). ③ **업무 시간 중에는 배포·재시작하지 않는다** — 롤백은 있어도 무중단이 아니다(L-21). ④ 방화벽 변경은 요청서를 쓰고 승인 뒤 사람이 입력한다(L-13, 4.6절).

### 11.1 기동·정지·재시작·상태

운영 래퍼 `pps-ctl` (기동은 의존 순서대로, 정지는 역순):

```bash
#!/bin/bash
# 파일: /srv/pps/app/bin/pps-ctl   실행 계정: ppsrun(프로파일 R 은 root 로 PPS_SC=systemctl)   사용: pps-ctl start|stop|restart|status|health
set -u
SC=${PPS_SC:-systemctl --user}
ORDER="pps-db pps-llm pps-web pps-worker pps-proxy"
have(){ $SC cat "$1.service" >/dev/null 2>&1; }
case "${1:-}" in
  start)   for u in $ORDER; do have $u || continue; echo "start $u"
             # pps-llm 은 모델 적재가 수 분 걸려 기다리지 않는다(워커는 Wants 만 건다, 8.6절)
             if [ "$u" = pps-llm ]; then $SC start --no-block $u.service; else $SC start $u.service || exit 1; fi; done ;;   # 5.0 이상은 Notify=healthy 로 healthy 가 될 때까지 대기. 4.9.4 는 대기하지 않는다(8.10절)
  stop)    for u in $(echo $ORDER | tr ' ' '\n' | tac); do have $u && { echo "stop $u"; $SC stop $u.service; }; done ;;
  restart) "$0" stop; "$0" start ;;
  status)  $SC list-units 'pps-*' --no-pager --plain; podman ps --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}' ;;
  health)  rc=0; for u in $ORDER; do have $u || continue
             if podman healthcheck run $u >/dev/null 2>&1; then echo "OK   $u"; else echo "FAIL $u"; rc=1; fi; done; exit $rc ;;
  *) echo "usage: $0 start|stop|restart|status|health"; exit 2 ;;
esac
```

| 작업 | 명령 | 비고 |
|---|---|---|
| 전체 기동 | `pps-ctl start` | 5.0 이상: `pps-db` 가 healthy 가 된 뒤 웹·워커, 마지막에 프록시. **4.9.4 는 컨테이너 시작 순서만 보장**(8.10절)하고 웹·워커가 DB 연결을 재시도해 따라온다. `pps-llm` 은 기다리지 않는다 |
| 전체 정지 | `pps-ctl stop` | 프록시부터 정지(사용자 요청 차단) → DB 마지막. DB 는 정상 종료 후 정지(`TimeoutStopSec=120`, 컨테이너 정지 예산 `--stop-timeout=100`, 8.4절) |
| 서비스 하나 재시작 | `systemctl --user restart pps-web` | `pps-proxy` 가 `Requires` 로 함께 재시작(6443 몇 초 중단) |
| 상태 | `pps-ctl status` | 이미지 칸이 이번 태그인지 눈으로 본다(17.8절) |
| 부팅 시 자동 기동 확인 | `systemctl --user is-enabled pps-proxy` 는 생성 유닛이라 `generated` 로 나올 수 있다. **재부팅 시험(AT-21)** 으로 확인 | Quadlet 의 `[Install]` 은 생성 시점에 적용된다(참고자료 2항). 프로파일 R 은 17.6절 |
| 유닛 수정 반영 | `systemctl --user daemon-reload` 후 해당 서비스 재시작 | 먼저 8.9절 dryrun |
| **법제처·LLM 연결 확인** | 앱 설정 화면의 '연결 시험'(`EXT_CONNECTION_TEST`, 04 §7.1) 또는 11.2절 | 외부 호출은 `pps-worker` 한 곳에서만 나간다(ADR-16). 호스트에서 `curl` 로 법제처·LLM 에 직접 접속하지 않는다(허용 목록·감사 기록 밖의 경로가 된다) |
| **게시 포트 변경**(6443 → 다른 번호) | 5.7절의 순서와 V-PORT-01~10 | 이미지·컨테이너 내부 포트(8443)는 바꾸지 않는다(V-PORT-08). `PPS_PUBLIC_PORT` 와 유닛의 `PublishPort=` 앞 숫자, 방화벽·앞단 장비·클라이언트 안내만 바꾼다 |

**서비스를 영구 중지하려면**(예: 점검 기간) `systemctl --user disable` 이 아니라 유닛 파일을 치우거나 `mask` 를 쓴다 **[확인 필요: 생성된 유닛의 disable 동작]**.

### 11.2 헬스 확인

```bash
# 컨테이너 단위 (healthy / unhealthy / starting)
for c in pps-db pps-web pps-worker pps-proxy pps-llm; do       # pps-llm 은 배치 a 일 때만 있다
  printf '%-12s %s\n' $c "$(podman inspect --format '{{.State.Health.Status}}' $c 2>/dev/null)"
done
podman healthcheck run pps-web ; echo rc=$?          # 0 이면 건강
# 사용자 관점(서비스 전체): 클라이언트 PC 에서
curl -sS -o /dev/null -w '%{http_code} %{time_total}s\n' --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do
# DB 쿼리 가능 여부
podman exec pps-db psql -h /tmp -U pps_admin -d pps -Atc 'select now(), count(*) from pg_stat_activity'
# 외부 연결(법제처·LLM)의 정본 확인은 앱의 '연결 시험'(EXT_CONNECTION_TEST)이다. 아래는 pps-worker 안에서 허용 대상의 이름 해석만 본다(V-NET-11, 4.7절)
podman exec pps-worker getent hosts <허용 대상 이름>
# 같은 호스트 pps-llm(배치 a): 헬스 → 모델 목록(키는 컨테이너 안의 환경 변수를 쓰므로 값이 화면에 나오지 않는다). 이미지에 curl 이 없으면 python3 로(8.8절 [확인 필요])
podman exec pps-llm curl -fsS --max-time 5 http://127.0.0.1:8000/health
podman exec pps-llm sh -c 'curl -fsS --max-time 10 -H "Authorization: Bearer $VLLM_API_KEY" http://127.0.0.1:8000/v1/models'
```

- 컨테이너 헬스 경로는 [02 §9.6 F11](02_아키텍처_설계.md)의 `/pps-industry/health/live`·`/health/ready`(컨테이너 안에서만, **`pps-proxy` 가 외부로 노출하지 않고 404**)이다. **[확정 D-01]** 이름의 정본은 02 F11 이며, 줄임말 `/healthz`·`/readyz` 는 이 문서에서 `pps-web` 에 쓰지 않는다(인접 기록 R-3 이 같은 용도를 그렇게 부른다는 것만 `[인접 기록]` 으로 밝힌다). **별개 엔드포인트**: `pps-proxy` 컨테이너 안(127.0.0.1:8081)의 nginx 자체 점검 `/healthz`(6.2절·8.7절)와 `pps-worker` 8081 의 LawGateway·자체 `/healthz` 는 `pps-web` 의 경로와 섞어 쓰지 않는다. `pps-web` 의 `HealthCmd` 는 **`/pps-industry/health/live`(생존)만** 부른다 **[확정 D-02]**(원본에는 상태 점검 엔드포인트가 없다: [07 §11](../01_소스분석/07_아키텍처_기술스택_보안점검.md) "가용성"). 사용자 관점의 종단 점검은 [05 §8.2](05_보안_운영_설계.md)에 따라 공개 경로 `/pps-industry/auth/login.do` 를 쓴다.
- **헬스는 외부를 보지 않고 DB 순간 불통에 재시작하지 않는다**(R-3 L-15 [인접 기록], 06 §3.4): 법제처·LLM 불통은 앱이 `degraded` 로 알리고 폴백하며(FR-J-02·FR-J-06) 컨테이너를 죽이지 않는다. `HealthCmd` 가 DB 연결까지 포함한 준비 응답을 부르면 DB 가 잠시 내려갈 때 `HealthOnFailure=kill` 이 웹을 반복 재시작할 수 있다. **`HealthCmd` 는 생존(`live`)만 보고 `HealthOnFailure=kill` 은 생존 실패에만 걸린다. 준비(`ready`: DB 연결·감사 기록 쓰기 가능)는 모니터링, 반영 확인 ③, `pps-proxy` 의 상태 표시에만 쓰고 컨테이너를 죽이지 않는다** [확정 D-02, 8.5절 주석]. DB 순간 불통은 앱이 재연결하고 `ready` 가 준비 안 됨으로 표시하며, 법제처·LLM 불통은 `ready` 를 실패시키지 않고 `degraded` 로만 표시한다. `pps-worker` 의 헬스는 DB 하트비트 갱신 시각(배치 중에도 갱신), `pps-db` 는 `pg_isready` 다.
- 헬스 실패가 반복되면 `HealthOnFailure=kill` 로 재시작되고 systemd 가 `Restart=always` 로 올린다. 재시작 횟수는 `systemctl --user show pps-web -p NRestarts` 로 본다.

### 11.3 로그 조회와 회전

```bash
# 서비스 로그(journald)
journalctl --user -u pps-web.service -n 200 --no-pager
journalctl --user -u pps-web.service -f                       # 실시간
journalctl --user -u pps-worker.service --since "today" --no-pager | grep -iE 'error|exception|failed'
journalctl --user -u pps-db.service --since "1 hour ago" --no-pager
podman logs --since 1h pps-proxy                              # 컨테이너 로그
podman info | grep -i logDriver                               # 기본 로그 드라이버 확인 [확인 필요: 기본값]
# 프록시 접근 로그 (파일)
tail -f /srv/pps/logs/proxy/access.log
grep -E '"status":5[0-9][0-9]' /srv/pps/logs/proxy/access.log | tail -20      # 5xx (한 줄 JSON 이라 jq 가 없어도 동작)
grep '<요청 번호>' /srv/pps/logs/proxy/access.log          # 오류 화면의 요청 번호(request_id)로 추적. 쿼리 문자열은 로그에 없다(05 §8.1)
```

로그 회전(프록시 접근 로그, 일 1회, 보존 90일 [제안: 감사 보존 기간은 05 문서 확정]). 파일 소유자가 `ppsrun` 과 같으므로(P-03) 사용자 타이머로 처리한다.

```bash
# 실행 계정: ppsrun   파일: /srv/pps/app/bin/pps-logrotate.sh
cat > /srv/pps/app/bin/pps-logrotate.sh <<'EOF'
#!/bin/bash
set -euo pipefail
D=/srv/pps/logs/proxy; KEEP=${KEEP_DAYS:-90}
[ -s "$D/access.log" ] && mv "$D/access.log" "$D/access.log.$(date +%Y%m%d)"
podman exec pps-proxy nginx -s reopen                  # 새 파일로 다시 열기
find "$D" -name 'access.log.2*' ! -name '*.gz' -mtime +1 -exec gzip -f {} \;
find "$D" -name 'access.log.*.gz' -mtime +$KEEP -delete
EOF
chmod 0750 /srv/pps/app/bin/pps-logrotate.sh
cat > ~/.config/systemd/user/pps-logrotate.service <<'EOF'
[Unit]
Description=PPS proxy log rotate
[Service]
Type=oneshot
ExecStart=/srv/pps/app/bin/pps-logrotate.sh
EOF
cat > ~/.config/systemd/user/pps-logrotate.timer <<'EOF'
[Unit]
Description=PPS proxy log rotate daily
[Timer]
OnCalendar=*-*-* 00:10:00
Persistent=true
[Install]
WantedBy=timers.target
EOF
systemctl --user daemon-reload && systemctl --user enable --now pps-logrotate.timer
systemctl --user list-timers --no-pager | grep pps
```

저널은 `SystemMaxUse`(3.2절)로 용량을 제한한다. 웹·워커의 파일 로그(`/srv/pps/logs/web`, `worker`)가 있으면 같은 방식으로 회전한다(로그 형식·경로는 05·06 문서).

- **외부 호출 기록**: 법제처·LLM 호출은 DB 의 `external_call_log`(04)에 대상·상태·지연·건수만 남기고, **호출 URL 의 질의 문자열(OC 포함)·응답 본문·질의 내용은 남기지 않는다**(9.3절, NFR-S-05). 호스트 로그에서는 `podman logs pps-worker`·`journalctl --user -u pps-worker` 로 오류만 본다(`grep -iE 'timeout|refused|certificate|blocked'`). 방화벽이 차단하면 앱이 `EXT_CALL_BLOCKED` 를 감사에 남긴다.
- **로그 드라이버**(R-3 L-14 [인접 기록]): 컨테이너 로그를 `journald` 로 보내면(8.4~8.8절 유닛의 `LogDriver=journald`, 05 §8.1) 컨테이너 단위의 크기 제한이 듣지 않고 질의·개인정보가 시스템 저널로 새기 쉽다. 이 문서의 프로파일 Q 유닛은 05 의 결정을 따라 `journald` 이고 저널 용량은 `SystemMaxUse` 로 제한한다. **프로파일 R 의 템플릿은 `--log-driver json-file --log-opt max-size=10m --log-opt max-file=5`(총 50 MB)를 명시한다**(17.5절) [제안]. 어느 쪽이든 기동 뒤 `podman inspect` 의 `LogConfig` 로 실제 적용을 점검하고(`podman info | grep -i logDriver` 도 같이), 우리 로그에는 질의·Q&A 본문을 남기지 않는다(05).
- 프로파일 R: `journalctl -u pps-web.service`(시스템 저널), 컨테이너 로그는 `podman logs`(json-file). 로그 회전 타이머는 사용자 타이머가 아니라 시스템 타이머다(17.5절).

### 11.4 임계 경보 (NFR-O-06)

알림 경로와 감시 항목의 정본은 [05 §8.3](05_보안_운영_설계.md)(M-01~M-23)이다. 05 문서는 **사용자 타이머 `pps-monitor.timer`(1분 간격)** 가 `status.json`·`metrics.csv`·`alerts.log` 를 `/srv/pps/logs/monitor/` 에 쓰도록 정했고, 이 절의 `pps-check.sh` 는 그중 **호스트 단독으로 동작하는 인프라 항목**(M-01·M-04·M-06·M-13·M-15·M-16)을 구현한 것이다. DB 질의가 필요한 업무 항목(M-07~M-12 등)은 같은 타이머에서 호출하는 `pps-monitor` 의 다른 부분이며 05·06 문서가 만든다. 결과는 `logger` 로 저널에 우선순위와 함께 남기고, 같은 내용을 `alerts.log` 와 `status.json` 에 쓴다. `pps-web` 은 이 디렉터리를 **읽기 전용**으로 마운트해(8.5절) 관리 화면에서 보여 준다([05 §8.2](05_보안_운영_설계.md)).

```bash
#!/bin/bash
# 파일: /srv/pps/app/bin/pps-check.sh   실행 계정: ppsrun (pps-monitor.timer 가 1분 주기로 호출, 11.1절과 같은 방식)
M=/srv/pps/logs/monitor; mkdir -p "$M"; : > "$M/.cur"
warn(){ logger -t pps-check -p user.warning "$*"; echo "$(date -Is) WARN $*" | tee -a "$M/alerts.log" >> "$M/.cur"; }
crit(){ logger -t pps-check -p user.crit    "$*"; echo "$(date -Is) CRIT $*" | tee -a "$M/alerts.log" >> "$M/.cur"; }
# M-04 디스크·inode: 80% 경고, 90% 위급 (/srv/pps, 컨테이너 저장소, /var/log, /)
for p in /srv/pps "$HOME/.local/share/containers" /var/log /; do
  for k in "" "-i"; do
    u=$(df -P $k "$p" 2>/dev/null | awk 'NR==2{gsub("%","",$5);print $5}'); [ -z "$u" ] && continue
    [ "$u" -ge 90 ] && crit "disk$k $p ${u}%" || { [ "$u" -ge 80 ] && warn "disk$k $p ${u}%"; }
  done
done
# M-06 메모리: 호스트 가용 10% 미만 경고
free | awk '/Mem:/{exit !($7/$2 < 0.10)}' && warn "memory available < 10%"
# M-01 서비스·헬스
for u in pps-db pps-web pps-worker pps-proxy; do
  systemctl --user is-active --quiet $u.service || crit "$u not active"
  [ "$(podman inspect --format '{{.State.Health.Status}}' $u 2>/dev/null)" = healthy ] || warn "$u not healthy"
done
# M-13 인증서: 30일 경고, 14일 위급
openssl x509 -in /srv/pps/certs/fullchain.pem -noout -checkend $((14*86400)) >/dev/null || crit "TLS cert expires within 14 days"
openssl x509 -in /srv/pps/certs/fullchain.pem -noout -checkend $((30*86400)) >/dev/null || warn "TLS cert expires within 30 days"
# M-16 백업 신선도: 26시간 경고, 50시간 위급 (백업 스크립트가 성공 때 backup.ok 를 갱신한다고 가정, 11.5.2)
B=/srv/pps/logs/backup/backup.ok
[ -n "$(find "$B" -mmin -$((50*60)) 2>/dev/null)" ] || crit "no DB backup in 50h"
[ -n "$(find "$B" -mmin -$((26*60)) 2>/dev/null)" ] || warn "no DB backup in 26h"
# M-15 시간 동기: 오차 0.5초 경고, 1초 또는 동기 끊김 위급
off=$(chronyc tracking 2>/dev/null | awk '/System time/{print $4}')
[ -z "$off" ] && crit "chrony not responding" || awk -v o="$off" 'BEGIN{exit !(o>=1)}' && crit "time offset ${off}s" || { awk -v o="$off" 'BEGIN{exit !(o>=0.5)}' && warn "time offset ${off}s"; }
# 상태 파일: 이번 점검의 경보가 없으면 ok
if [ -s "$M/.cur" ]; then s=alert; else s=ok; fi
printf '{"time":"%s","status":"%s","alerts":%s}\n' "$(date -Is)" "$s" "$(wc -l < "$M/.cur")" > "$M/status.json.tmp" && mv "$M/status.json.tmp" "$M/status.json"
```

| 임계(05 §8.3) | WARN | CRIT | 비고 |
|---|---|---|---|
| 디스크·inode (M-04) | 80% | 90% | 70% 는 화면 INFO(05 문서). 정리 순서 11.7절 |
| 가용 메모리 (M-06) | 10% 미만 | OOM 반복 | OOM 은 `journalctl -k` 로 05 의 `pps-monitor` 가 본다 |
| 인증서 만료 (M-13) | 30일 | 14일 | 교체 절차 11.8절 |
| 백업 신선도 (M-16) | 26시간 | 50시간 | RPO 24시간(NFR-O-02) + 여유. `backup.ok` 는 `pps-backup.sh` 가 성공할 때 갱신 |
| 시간 동기 (M-15) | 0.5초 | 1초 또는 끊김 | 내부 NTP(chrony) |

- 타이머 단위: `~ppsrun/.config/systemd/user/pps-monitor.timer`(`OnCalendar=minutely`)와 `pps-monitor.service`(`ExecStart=/srv/pps/app/bin/pps-check.sh`, 05 문서의 업무 점검이 생기면 같은 서비스에서 이어서 호출). 이 두 유닛은 Quadlet 이 아닌 일반 사용자 유닛이다(11.1절 `pps-backup.timer` 와 같은 방식).
- 이전 판의 "5분 주기·백업 26시간 위급"은 05 §8.3 의 "1분 주기, 26시간 WARN·50시간 CRIT" 으로 맞췄다.
- 이 스크립트는 **외부(법제처·LLM)에 직접 접속하지 않는다**(외부 호출은 `pps-worker` 한 곳, ADR-16). 외부 연결 상태는 앱이 `degraded` 와 `external_call_log` 로 알리고 05 의 `pps-monitor` 가 감시한다. `pps-llm` 이 있으면 위 M-01 루프에 `pps-llm` 을 더한다(`systemctl --user cat pps-llm.service` 가 성공할 때만).
- 프로파일 R: `systemctl --user` → `systemctl`, 컨테이너 저장소 경로 `$HOME/.local/share/containers` → `/var/lib/containers`(**같은 호스트의 다른 서비스와 공유하는 디스크이므로 사용률만 보고 다른 서비스의 컨테이너 이름은 기록하지 않는다**, 17.7절). 타이머는 시스템 유닛(`/etc/systemd/system/pps-monitor.timer`)이다.

---

### 11.5 백업과 복구 (NFR-O-02: RPO 24시간, RTO 4시간 — 제안)

#### 11.5.1 무엇을 백업하는가

| 대상 | 방법 | 주기·보존 [제안] | 비고 |
|---|---|---|---|
| PostgreSQL | `pg_dump -Fc`(논리 백업, 실행 중 일관된 스냅숏) + `pg_dumpall --globals-only` + 테이블별 건수 | 매일 / 일 14, 주 8, 월 12 | 볼륨(`pgdata`)을 실행 중에 복사하지 않는다. 일관성이 보장되지 않는다(참고자료 2-8) |
| 설정 | `/srv/pps/app/{env,proxy,bin}`, Quadlet 유닛(프로파일 R 은 `/etc/systemd/system/pps-*.service`와 네트워크·볼륨 생성 스크립트), 사용자 systemd 유닛, `policy.json`/`registries.conf`, **방화벽 요청서·허용 목록 사본(4.6절)**, 외부 연결 설정(`LAW_API_*`·`LLM_*`가 든 환경 파일) | 매일 | 시크릿 값은 제외(9.5절). `pps_law_oc`·`pps_llm_key` 는 백업하지 않는다 |
| TLS 개인키·인증서 | `/srv/pps/certs` 를 **GPG 로 암호화**해 보관 | 매일(변경 시) | 암호화 수신자 키는 조직 보관(05 문서) |
| 법령 파일 | `/srv/pps/law` 증분 사본(`rsync --link-dest`) | 매일 | 크기가 커질 수 있어 하드링크 증분 |
| 반입 이력·원본 패키지 | `/srv/pps/import/processed` | 매일 | |
| 릴리스 이미지·유닛 | `/srv/pps/backup/images/<태그>` | 반입 시 | 10.7절 |
| 이름 있는 볼륨 | `pps-worktmp`, `pps-llmcache` | **백업하지 않음**(재생성 가능) | 필요하면 정지 상태에서 `podman volume export`(참고자료 8항) |
| 모델 가중치 | 반입 매체 원본을 보관 | 변경 시 | `/srv/pps/models` |

**호스트 밖 복사 필수**: 같은 디스크의 백업은 디스크·호스트 장애에 무력하다. `OFFHOST_DEST`(사내 백업 서버 경로 또는 승인 매체 반출 절차)를 정한다. 대상은 아직 정해지지 않았다 [가정: 사내 백업 서버 사용 가능 — 확인 필요, 열린 질문 참조].

#### 11.5.2 백업 스크립트

```bash
#!/bin/bash
# 파일: /srv/pps/app/bin/pps-backup.sh   실행 계정: ppsrun
set -euo pipefail
B=/srv/pps/backup; TS=$(date +%Y%m%d_%H%M); umask 027
OFFHOST_DEST=${OFFHOST_DEST:-}              # 예: backup01:/backup/pps/   (미지정이면 호스트 밖 복사를 건너뛰고 경고)
GPG_RCPT=${GPG_RCPT:-}                      # 백업 암호화 수신자(공개키만 호스트에 둔다)
mkdir -p $B/db/weekly $B/db/monthly $B/config $B/law-snap

# 1) DB: 일관된 논리 백업 → 완성 후에만 최종 이름으로
podman exec pps-db pg_dump -h /tmp -U pps_admin -d pps -Fc > $B/db/pps_$TS.dump.part
podman exec -i pps-db pg_restore --list < $B/db/pps_$TS.dump.part > /dev/null      # 덤프가 읽히는지 검증
mv $B/db/pps_$TS.dump.part $B/db/pps_$TS.dump
podman exec pps-db pg_dumpall -h /tmp -U pps_admin --globals-only > $B/db/globals_$TS.sql
echo "select format('select %L as t, count(*) from %I.%I', relname, schemaname, relname) \gexec" \
  | podman exec -i pps-db psql -h /tmp -U pps_admin -d pps -At > $B/db/counts_$TS.txt    # 복구 후 비교용
( cd $B/db && sha256sum pps_$TS.dump globals_$TS.sql counts_$TS.txt > sha256_$TS.txt )   # 평문 기준 체크섬
# 1b) 암호화(05 §9.2): 수신자 **공개키**로 암호화하고 평문은 지운다. 호스트에는 공개키만 둔다. 복호 개인키는 호스트 밖(2인 분할 보관)
if [ -n "$GPG_RCPT" ]; then
  for f in $B/db/pps_$TS.dump $B/db/globals_$TS.sql; do
    gpg --batch --yes --trust-model always --encrypt -r "$GPG_RCPT" -o "$f.gpg" "$f" && rm -f "$f"
  done
else logger -t pps-backup -p user.warning "GPG_RCPT 미지정: DB 백업이 평문으로 남는다(05 §9.2 위반, 운영 전 지정 필수)"; fi

# 2) 설정(시크릿 제외)
tar -C / -czf $B/config/config_$TS.tgz --exclude='srv/pps/app/gnupg/private*' \
  srv/pps/app/env srv/pps/app/proxy srv/pps/app/bin \
  home/ppsrun/.config/containers home/ppsrun/.config/systemd/user
# 3) 인증서(암호화) — 수신자 키가 없으면 보관하지 않고 경고
if [ -n "$GPG_RCPT" ]; then tar -C / -cz srv/pps/certs | gpg --batch --yes --encrypt -r "$GPG_RCPT" -o $B/config/certs_$TS.tgz.gpg
else logger -t pps-backup -p user.warning "GPG_RCPT 미지정: 인증서 백업 생략"; fi
# 4) 법령 파일·반입 이력 증분 (하드링크 스냅숏)
PREV=$(ls -1d $B/law-snap/20* 2>/dev/null | tail -1 || true)
rsync -a ${PREV:+--link-dest=$PREV} /srv/pps/law/ $B/law-snap/$TS/
rsync -a /srv/pps/import/processed/ $B/import-processed/ 2>/dev/null || true

# 5) 주·월 보관 (일요일은 weekly, 매월 1일은 monthly 로 하드링크)
DUMPF=$(ls $B/db/pps_$TS.dump* | head -1)                          # .dump 또는 .dump.gpg
[ "$(date +%u)" = 7 ]  && ln -f $DUMPF $B/db/weekly/
[ "$(date +%d)" = 01 ] && ln -f $DUMPF $B/db/monthly/
# 6) 보존 정리
find $B/db -maxdepth 1 -name 'pps_*.dump*' -mtime +14 -delete
find $B/db -maxdepth 1 \( -name 'globals_*' -o -name 'counts_*' -o -name 'sha256_*' \) -mtime +14 -delete
find $B/db/weekly  -name 'pps_*.dump*' -mtime +56  -delete
find $B/db/monthly -name 'pps_*.dump*' -mtime +366 -delete
find $B/config -type f -mtime +30 -delete
ls -1d $B/law-snap/20* | head -n -14 | xargs -r rm -rf
# 7) 호스트 밖 복사
if [ -n "$OFFHOST_DEST" ]; then rsync -a --delete-after $B/ "$OFFHOST_DEST"; else logger -t pps-backup -p user.warning "OFFHOST_DEST 미지정: 호스트 밖 복사 생략"; fi
mkdir -p /srv/pps/logs/backup && touch /srv/pps/logs/backup/backup.ok       # 11.4절 pps-check.sh 의 M-16 이 이 파일의 시각을 본다
logger -t pps-backup "backup ok $TS"
```

타이머(사용자 유닛). 배치 시각(FR-A-05, 04 문서)과 **겹치지 않게** 시각을 정한다. 아래 01:30 은 예시다.

```bash
# 실행 계정: ppsrun
chmod 0750 /srv/pps/app/bin/pps-backup.sh
cat > ~/.config/systemd/user/pps-backup.service <<'EOF'
[Unit]
Description=PPS backup (DB dump, config, law files)
[Service]
Type=oneshot
Environment=OFFHOST_DEST=<백업 대상>
Environment=GPG_RCPT=<백업 암호화 키 ID>
ExecStart=/srv/pps/app/bin/pps-backup.sh
Nice=10
IOSchedulingClass=idle
TimeoutStartSec=2h
EOF
cat > ~/.config/systemd/user/pps-backup.timer <<'EOF'
[Unit]
Description=PPS backup daily
[Timer]
OnCalendar=*-*-* 01:30:00
RandomizedDelaySec=300
Persistent=true
[Install]
WantedBy=timers.target
EOF
systemctl --user daemon-reload && systemctl --user enable --now pps-backup.timer
systemctl --user start pps-backup.service && journalctl --user -u pps-backup -n 20 --no-pager   # 첫 실행을 수동으로 시험
ls -lh /srv/pps/backup/db | tail
```

실패 감지는 11.4절(`pps-check.sh` 의 M-16 "백업 신선도" 26시간 WARN·50시간 CRIT)과 저널의 `pps-backup` 태그로 한다.

#### 11.5.3 복구 — DB 만 (같은 호스트, 예: 데이터 손상·오조작)

```bash
#!/bin/bash
# 파일: /srv/pps/app/bin/pps-restore-db.sh   실행 계정: ppsrun   사용: pps-restore-db.sh /srv/pps/backup/db/pps_<시각>.dump
set -euo pipefail
DUMP=${1:?덤프 파일}
case "$DUMP" in *.gpg)                                                               # 암호화된 백업: 복호 개인키는 호스트 밖에 있다
  echo "복호 개인키를 임시로 ppsrun 키링에 가져온 상태여야 한다(작업 뒤 삭제). 05 §9.2"
  TMP=$(mktemp -p /srv/pps/backup/db .restore.XXXXXX); trap 'shred -u "$TMP" 2>/dev/null || rm -f "$TMP"' EXIT
  gpg --batch --decrypt -o "$TMP" "$DUMP"; ORIG=$DUMP; DUMP=$TMP;; esac
( cd "$(dirname "${ORIG:-$DUMP}")" && f=$(basename "${ORIG:-$DUMP}" .gpg) && grep " $f\$" sha256_*.txt | sed "s# $f# $DUMP#" | sha256sum -c - ) # 평문 체크섬 확인
read -rp "DB 'pps' 를 이 덤프로 덮어씁니다. 계속하려면 yes: " a; [ "$a" = yes ]
systemctl --user stop pps-proxy pps-worker pps-web                                       # DB 만 남기고 정지
podman exec pps-db pg_dump -h /tmp -U pps_admin -d pps -Fc > /srv/pps/backup/db/pre_restore_$(date +%Y%m%d_%H%M).dump   # 되돌릴 안전망
podman exec -i pps-db pg_restore -h /tmp -U pps_admin -d pps --clean --if-exists --no-owner --exit-on-error < "$DUMP"
echo "select format('select %L as t, count(*) from %I.%I', relname, schemaname, relname) \gexec" \
  | podman exec -i pps-db psql -h /tmp -U pps_admin -d pps -At > /tmp/counts_after.txt
N=$(basename "${ORIG:-$DUMP}" .gpg); diff "$(dirname "${ORIG:-$DUMP}")/counts_$(basename "$N" .dump | sed 's/^pps_//').txt" /tmp/counts_after.txt && echo "건수 일치"
systemctl --user start pps-web pps-worker pps-proxy
```

- `pg_restore --exit-on-error` 로 부분 실패를 허용하지 않는다. 비밀번호 없이 로컬 소켓으로 접속하는 전제는 8.4절의 [확인 필요]에 따른다.
- 복원 뒤 확인: `counts_*.txt` 와 건수 일치, 대시보드·업종 조회·리포트 화면 열림, 마지막 반입 이력과 최근 리포트 날짜가 백업 시점과 일치.

#### 11.5.4 복구 — 호스트 전체 (재해)

| 순서 | 작업 | 절 | 목표 시간(제안) |
|---|---|---|---|
| 1 | 호스트 준비(OS, 패키지, 2절 점검, 6443 점검) | 2 | 60분 |
| 2 | `ppsrun`, 디렉터리, linger | 3 | 15분 |
| 3 | 설정 복원: `config_<시각>.tgz` 풀기(유닛·env·프록시·정책 파일). 인증서는 GPG 백업을 복호화하거나 재발급 | 6 | 15분 |
| 4 | 이미지 복원: `backup/images/<현재 태그>` 에서 `pps-import-release.sh`(서명 재검증) | 10.5 | 15분 |
| 5 | 시크릿 재생성: 새로 만들 수 있는 값은 새 값, 보존 값은 비밀 보관소에서 | 9 | 15분 |
| 6 | 빈 `pgdata` 로 `pps-db` 기동(역할 자동 생성) → `pg_restore` | 11.5.3 | 30~60분(크기에 비례) |
| 7 | `law/`, `import/processed` 복원(`rsync`) | - | 데이터 크기에 비례 |
| 8 | 나머지 기동, 방화벽·6443 | 5, 8.9 | 15분 |
| 9 | 수용 시험 중 핵심(AT-07, AT-13, AT-14, AT-22, AT-28) | 15 | 30분 |

합계 약 3~4시간(RTO 4시간 목표에 근접 — 제안). **복구 훈련**은 반기 1회 이상, 별도 호스트 또는 임시 컨테이너 세트에서 수행하고 소요 시간을 기록해 RTO 가정을 검증한다(AT-28).

---

### 11.6 업그레이드와 롤백 (NFR-O-04: 롤백 15분 이내 — 제안)

한 릴리스 = 자체 이미지 4종(+ 배치 a 의 공식 vLLM 이미지) + 유닛 사본(10.3절). **업그레이드와 롤백은 같은 스크립트로 "유닛 세트를 다른 태그의 것으로 교체"** 하는 것이다. 유닛의 `Image=` 만 바뀌므로 태그·다이제스트 교체가 곧 배포다. **무중단이 아니므로 업무 시간 중에는 하지 않는다**(R-3 L-21 [인접 기록]): 점검 창구(05 §11.2)에서 사용자 공지 뒤에 한다. 같은 날짜 태그를 다른 내용으로 다시 만들지 않는다(7.2절). 프로파일 R 의 같은 작업은 17.9절이다.

```bash
#!/bin/bash
# 파일: /srv/pps/app/bin/pps-switch-release.sh   실행 계정: ppsrun   사용: pps-switch-release.sh <태그>
set -euo pipefail
NEW=${1:?태그 예 20261216-01}
SRC=/srv/pps/backup/images/$NEW/units; U=$HOME/.config/containers/systemd
[ -d "$SRC" ] || { echo "릴리스 유닛 없음: $SRC (먼저 pps-import-release.sh)"; exit 1; }
CUR=$(sed -n 's/.*release \([0-9]\{8\}-[0-9]\{2\}\).*/\1/p' "$U/pps-web.container" | head -1)
echo "현재 $CUR → 새 $NEW"
# 1) 새 릴리스의 이미지가 모두 로컬에 있는가(폐쇄망: 여기서 pull 하지 않는다)
for f in "$SRC"/*.container; do
  ref=$(sed -n 's/^Image=//p' "$f"); podman image inspect "$ref" >/dev/null || { echo "이미지 없음: $ref"; exit 1; }
done
# 2) 현재 유닛 보관(롤백용)
mkdir -p "/srv/pps/backup/units/$CUR" && cp -a "$U"/pps-*.container "$U"/pps-*.network "$U"/pps-*.volume "/srv/pps/backup/units/$CUR/" 2>/dev/null || true
# 3) 교체 → dryrun → 반영
cp -a "$SRC"/*.container "$U"/
/usr/lib/systemd/system-generators/podman-system-generator --user --dryrun >/tmp/quadlet-dryrun.txt 2>&1 || { echo "dryrun 실패: /tmp/quadlet-dryrun.txt"; exit 1; }
grep -qi 'unsupported key' /tmp/quadlet-dryrun.txt && { echo "모르는 키: /tmp/quadlet-dryrun.txt (8.10절)"; exit 1; }     # 4.9.4 는 모르는 키가 있으면 그 유닛만 만들지 않는다
systemctl --user daemon-reload
# 4) 전체 재기동(정지 시간 약 3~5분) 후 헬스
/srv/pps/app/bin/pps-ctl restart
sleep 5; /srv/pps/app/bin/pps-ctl health || { echo "헬스 실패 → 롤백: $0 $CUR"; exit 1; }
curl -fsS --max-time 10 --cacert /srv/pps/certs/ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do >/dev/null && echo "스모크 OK: $NEW"
# 5) 반영 확인 세 줄(17.8절): active 만으로는 옛 이미지가 떠 있어도 통과한다. ① 이미지 칸이 새 태그인가 (② 앱 버전 응답, ③ 준비 응답은 17.8절의 명령)
podman ps --format 'table {{.Names}}\t{{.Image}}'
```

업그레이드 절차(계획 정지 허용, 야간 [제안]):

| 단계 | 내용 | 목표 시간 |
|---|---|---|
| 0 | **업무 시간 밖인지 확인**, 사용자 공지, 직전 릴리스 보관 확인(10.7절), **즉시 백업 실행**(`systemctl --user start pps-backup.service`) | 15분 |
| 1 | 반입 검증·적재(10.4~10.5절), **파일 지문 목록 대조**(10.5절) | 20분 |
| 2 | DB 스키마 변경 릴리스인지 `RELEASE.txt` 확인(변경이면 롤백 계획 별도: 아래) | 5분 |
| 3 | `pps-switch-release.sh <새 태그>` | 5분 |
| 4 | **반영 확인 세 줄**(17.8절) + 수용 시험 핵심 항목(AT-07, AT-14, AT-22) + 외부 연결 시험(법제처·LLM, 15.6절) | 15분 |
| 5 | 기록(점검표), 공지 해제 | 5분 |

롤백(장애 감지 후): `pps-switch-release.sh <직전 태그>`. 직전 릴리스의 유닛 사본과 이미지는 이미 로컬에 있다.

```mermaid
sequenceDiagram
  participant OP as 운영 담당자
  participant SW as pps-switch-release.sh
  participant SD as systemd 사용자 유닛
  participant PM as Podman 이미지 저장소
  OP->>SW: 롤백 실행 (직전 태그)
  SW->>PM: 이전 이미지 존재 확인 (pull 없음)
  SW->>SW: 현재 유닛 보관, 이전 유닛 복사
  SW->>SD: dryrun, daemon-reload, 재기동
  SD->>PM: 이전 이미지로 컨테이너 생성
  SD-->>SW: db, web, worker, proxy healthy
  SW-->>OP: 스모크 OK (10~12분)
```

| 롤백 시간 예산(제안) | 분 |
|---|---|
| 장애 확인·결정 | 3 |
| 스크립트 실행(유닛 교체·dryrun) | 1 |
| 재기동(db healthy → web → proxy) | 3~5 |
| 헬스·스모크 | 3 |
| 합계 | 10~12 (15분 이내) |

**DB 스키마가 바뀐 릴리스의 롤백**: 이전 이미지는 새 스키마를 모를 수 있다. 15분 안의 롤백을 지키려면 마이그레이션을 **하위 호환(확장 후 정리: expand/contract)** 으로 설계해야 한다 — 06 개발 문서에 요구사항으로 전달한다 [권고]. 불가능하면 롤백은 "이전 이미지 + 업그레이드 직전 백업 복구"가 되어 15분을 넘는다(복구 소요는 DB 크기에 비례). 이 경우 `RELEASE.txt` 에 `SCHEMA_CHANGE=예` 로 표시하고 변경관리에 "롤백 = 데이터 복구, 약 1시간+" 를 명시한다.

**호스트 패치·Podman 버전 상향**: 변경 전 `podman --version`, dryrun 출력, `podman info` 를 저장 → `pps-ctl stop` → 내부 저장소로 패키지 갱신 → 재부팅 → dryrun 출력 비교(**`unsupported key` 0건**, `--sdnotify` 값이 바뀌었는지: 8.10절) → `pps-ctl start` → 핵심 시험. RHEL 8 계열의 Podman 은 배포판 모듈이 정한 4.9.4 빌드를 따르며(R-1 §1) 모듈 갱신 뒤에도 14.2절 기록표를 다시 채운다. **`nvidia-container-toolkit`·NVIDIA 드라이버가 바뀌면 CDI 스펙을 다시 만들고**(8.8절) `nvidia-smi -L` 을 확인한다. Toolkit 1.20.2 는 쓰지 않는다. **Podman 5.x → 6.x** 는 참고자료 2-1 에 따라 5.8 로 먼저 올리고 재부팅한 뒤 6 으로 올리는 경로를 쓰고(Fedora 제안 기준, 2차 자료), `netavark`·`aardvark-dns`·`passt`·`systemd` 버전을 함께 맞춘다. 6.0 은 BoltDB 를 SQLite 로 자동 이전하려 시도하고 Quadlet 설치물을 하위 디렉터리로 추적한다(참고자료 1항, 2-1). **[확인 필요]** 반드시 테스트 호스트에서 먼저 한다.

### 11.7 디스크 정리

```bash
podman system df                                   # 이미지·컨테이너·볼륨 사용량(이미지 reclaimable 은 공유 레이어를 중복 계산해 과대 표시될 수 있음)
du -sh /srv/pps/* 2>/dev/null | sort -h | tail
df -h /srv /home
```

| 안전하게 지워도 되는 것 | 명령 |
|---|---|
| 오래된 접근 로그 | 회전 스크립트가 보존일 초과분을 삭제(11.3절). 급하면 `find /srv/pps/logs/proxy -name '*.gz' -mtime +30 -delete` |
| 4번째 이전 릴리스 이미지 | `podman rmi localhost/pps/<이름>:<오래된 태그>` (tar 가 `backup/images` 에 있는 것만) |
| 이름 없는(dangling) 이미지 | `podman image prune` (프로파일 Q 의 `ppsrun` 저장소에서만. **프로파일 R 의 공유 저장소에서는 쓰지 않는다** — 다른 서비스의 이미지도 지운다, 17.7절) |
| 오래된 백업 | 백업 스크립트의 보존 정책 |
| 저널 | `sudo journalctl --vacuum-time=90d` (또는 `--vacuum-size`) |

| **쓰지 않는 것** | 이유 |
|---|---|
| `podman system prune -a`, `podman image prune -a` | 사용하지 않는 이전 릴리스 이미지를 지워 롤백 불가(10.7절) |
| `podman volume prune` | 6.0 부터 기본이 익명 볼륨만이지만(참고자료 1항), **4.9.4 의 기본은 사용 중이 아닌 이름 있는 볼륨 전부**다(R-1 §2, man 4.9.4). 서비스가 멈춰 있는 동안 `pps-worktmp`·`pps-llmcache`(와 같은 호스트의 **다른 서비스의 볼륨**)가 지워진다. 쓰지 않는다 |
| `podman system prune`(옵션 없이도), `podman network prune`, `podman container prune`, `podman pod prune` | 프로파일 R 의 공유 rootful 저장소에서는 다른 서비스의 정지된 컨테이너·고아 네트워크까지 지울 수 있다. **지울 때는 `pps-` 접두사의 이름을 직접 적은 대상만** 지우고 전/후로 `podman ps -a`·`podman images` 를 비교한다(17.7절, R-3 L-11 [인접 기록]) |
| `pgdata` 안 파일 직접 삭제(WAL 포함) | DB 파괴. 디스크 부족으로 DB 가 안 올라오면 먼저 다른 공간을 비우고 `pps-db` 로그를 본다 |

디스크 90% 초과(위급) 시 순서: ① `pps-worker` 의 진행 중 배치를 확인하고 정지 ② 로그·이전 이미지 정리 ③ 백업 일부를 호스트 밖으로 이동 후 삭제 ④ 용량 증설 요청.

### 11.8 인증서 교체 요약

6.7절 절차: ① 만료 30일 전 경보 확인 ② 새 CSR(키 재생성 권고) → CA → `/srv/pps/certs/new/` ③ `pps-cert-install.sh` 로 검증·교체·`nginx -s reload` ④ `openssl s_client` 로 새 일련번호 확인 ⑤ 실패 시 `backup/config/certs-<시각>` 복구 후 reload ⑥ 점검표 기록. 교체 중 서비스 중단은 없다(AT-29). **같은 호스트의 다른 서비스와 인증서 원본을 공유하는 경우(P-14, 6.5절)** 원본의 교체는 그 서비스의 담당자가 하며, 이 서비스는 `nginx -s reload` 만 한다 — 원본 파일을 이 서비스가 쓰거나 소유자·라벨을 바꾸지 않는다. **신뢰 번들**(6.8절, 정부 CA 추가·교체)을 바꾸면 `pps-worker` 를 재시작하고 연결 시험(AT-44 계열, 15.6절)으로 확인한다.

### 11.9 정기 점검표

| 주기 | 항목 | 명령·기준 | 담당 |
|---|---|---|---|
| 매일 | 서비스·헬스 | `pps-ctl health` 전부 OK | 운영 |
| 매일 | 백업 성공·크기 | `journalctl --user -u pps-backup -n 5`, `ls -lh /srv/pps/backup/db \| tail -3` | 운영 |
| 매일 | 일일 배치 결과 | 리포트 생성 완료(FR-J-05 상태 화면), 반입 `rejected/` 신규 파일 없음 | 운영 |
| 매일 | 디스크·메모리 | `pps-check.sh` 경보 없음 | 운영 |
| 주 | 접근 로그 5xx·4xx 추이 | `grep -E '"status":5[0-9][0-9]'` | 운영 |
| 주 | 저널 오류 | `journalctl --user -p err --since '7 days ago'` | 운영 |
| 주 | `ausearch -m avc -ts this-week` 신규 AVC | 기준선(2.3절) 대비 증가 없음 | 보안 |
| 월 | 인증서 만료일 | `openssl x509 -enddate -noout -in /srv/pps/certs/fullchain.pem` 30일 이상 | 운영 |
| 월 | 백업 복원 시험(DB 덤프를 임시 DB 에 복원, 건수 비교) | AT-28 축약판 | 운영 |
| 월 | 호스트 밖 백업 사본 존재·최신 | 대상 서버 확인 | 운영 |
| 월 | 시간 동기 | `chronyc tracking` 오차 < 1초 | 운영 |
| 월 | 보안 패치 검토 | 호스트 OS·Podman·베이스 이미지 공지 확인 → 반입 계획 | 보안·운영 |
| 매일 | 외부 연결 상태(법제처·LLM) | 앱 상태 화면의 `degraded` 여부, `external_call_log` 의 실패·차단 건수(04). 호스트에서 직접 접속해 보지 않는다 | 운영 |
| 주 | 방화벽 허용 목록과 실제 대상의 일치 | 4.6절의 요청서·허용 목록 대 현재 규칙, V-NET-11·AT-19. 변경은 요청서 + 승인 후 사람이 입력(R-3 L-13) | 보안 |
| 월 | 법제처 OC 상태(만료·재발급·서버 IP 등록 변경) | OC 소유자가 법제처 포털에서 확인(Q-26, R-2 §B). 값은 적지 않고 "정상/변경 필요"만 점검표에 기록 | 보안 |
| 월 | 신뢰 번들(정부 CA) 만료일 | 6.8절 `openssl x509 -enddate -noout`(번들 안 인증서 각각) 30일 이상 | 운영 |
| 월 | LLM 이미지·모델 점검(배치 a) | vLLM 이미지 보안 공지, 호스트 드라이버·CUDA 정합, 모델 라이선스·리비전(10.4·10.8절) | 보안·운영 |
| 월 | 새 리슨·게시 포트 | `ss -ltn` 에서 이 서비스의 리슨이 게시 포트 하나뿐(CON-04, AT-12) | 보안 |
| 분기 | 게시 포트 변경 리허설(테스트 호스트) | 5.7절의 순서와 V-PORT-01~10, 롤백 포함 | 운영 |
| 분기 | 사용자·권한 점검, 감사 로그 열람 | 05 문서 | 보안 |
| 분기 | 롤백 시험(테스트 호스트 또는 점검 창구) | AT-30 | 운영 |
| 분기 | 방화벽·아웃바운드 규칙 점검 | AT-19, AT-12 | 보안 |
| 반기 | 복구 훈련(호스트 전체) | 11.5.4절, 소요 시간 기록 | 운영 |
| 반기 | 시크릿 교체 주기 점검 | 9.4절(정책은 05 문서) | 보안 |
| 연 | 인증서 갱신, 이미지 베이스·의존성 대규모 갱신, 용량 계획 | | 운영 |

---

## 12. 문제 해결표 (증상 / 원인 / 조치)

| # | 증상 | 원인 | 조치 |
|---|---|---|---|
| T-01 | `pps-proxy` 기동 실패, "address already in use" 또는 6443 바인딩 실패 | 6443 을 다른 프로세스(k3s·kube-apiserver 등)가 사용, 또는 이전 `rootlessport` 잔존 | `ss -ltnp 'sport = :6443'`(root), 2.6절 절차. 잔존이면 `pgrep -a rootlessport` 확인 후 `systemctl --user restart pps-proxy`. 타 서비스면 구축 중단·협의. 6443 을 쓸 수 없으면 **게시 포트를 바꾼다**(5.7절 순서, ADR-14: 변경 지점이 한 목록으로 정리되어 있고 이미지는 재빌드하지 않는다) |
| T-02 | `pps-*.service not found` / `list-unit-files` 에 없음 | 유닛 문법 오류, 설치된 Podman 이 모르는 키, 파일 위치·확장자 오류 | `podman-system-generator --user --dryrun` 의 오류 확인(참고자료 2-2), 의심 키를 8.9절 표대로 대체. **4.9.4 의 메시지는 `unsupported key '<키>' in group '<그룹>'` 이고 그 유닛만 생성되지 않는다**(T-35). 위치 `~/.config/containers/systemd/`(프로파일 R 의 rootful Quadlet 은 `/etc/containers/systemd/`), 확장자 `.container/.network/.volume` |
| T-03 | `systemctl --user` → "Failed to connect to bus" | `XDG_RUNTIME_DIR` 미설정(`sudo -iu` 로 접근) | `pps-as systemctl --user ...` 또는 `ppsrun` 으로 SSH 로그인(3.4절) |
| T-04 | 재부팅 뒤 서비스가 올라오지 않음 | `enable-linger` 미설정, 사용자 매니저 미기동, 네트워크 온라인 대기 지연 | `loginctl show-user ppsrun -p Linger`(3.2절), `ls /run/user/$(id -u ppsrun)`, `journalctl -b -u user@$(id -u ppsrun)`. 대기: `systemctl --user status podman-user-wait-network-online.service`(참고자료 2-2). **프로파일 R**: `systemctl is-enabled pps-db.service`(`enabled`, `WantedBy=multi-user.target`), `systemctl list-dependencies multi-user.target \| grep pps`, `journalctl -b -u pps-db.service`, 호스트의 `podman-restart.service` 와의 중복 기동 여부(2.1절, 17.6절) |
| T-05 | 볼륨에서 `Permission denied`, AVC 거부 | SELinux 라벨 미적용, `:Z`/`:z` 누락 | `ausearch -m avc -ts recent`(5.3절), `ls -dZ /srv/pps/<경로>`, 해당 `Volume=` 에 `:Z`/`:z`, 8.9절 dryrun 에 `:Z` 가 보이는지 확인. **상위 경로 전체를 relabel 하지 않는다**(3.3절) |
| T-06 | 외부에서 6443 연결 시간 초과 | firewalld 미개방, 앞단 방화벽 차단, 서비스 NIC 불일치 | `firewall-cmd --list-all`(5.2절), `ss -ltnp 'sport = :6443'`, `PublishPort=<서비스 IP>:6443:8443` 의 IP 확인, 네트워크 팀에 앞단 규칙 확인 |
| T-07 | 6443 "연결 거부" | `pps-proxy` 미기동 또는 unhealthy | `pps-ctl status`, `journalctl --user -u pps-proxy -n 50` |
| T-08 | 컨테이너 간 이름 해석 실패(`pps-db` unknown host) | 서로 다른 네트워크, CNI 백엔드, `aardvark-dns` 미설치 | `podman network inspect pps-back`, `podman info \| grep -i networkBackend`(netavark 이어야 함), `rpm -q aardvark-dns`. **RHEL 8 의 기본 백엔드는 CNI 일 수 있고 CNI 에서는 `Internal` 네트워크의 DNS 가 자동으로 꺼진다**(R-1 §4.4) → 4.3절의 해결 4가지(netavark 전환, `--add-host`, 고정 IP, 일반 bridge + 방화벽). **`pps-proxy` 에서 `pps-db` 가 안 풀리는 것은 정상(의도)** (V-NET-02) |
| T-09 | `pps-back` 컨테이너가 외부 이름·IP 에 접속 못 함 | `Internal=true` 의 의도된 동작(참고자료 3항) | 정상. 외부 경로가 정말 필요하면 `pps-egress` 설계(4.7절)로, `pps-back` 의 Internal 을 끄지 않는다 |
| T-10 | `pgdata` 에서 "Permission denied", "could not change permissions", "data directory has wrong ownership" | UID 대응 불일치(`keep-id:uid=` 가 해석되지 않음), 모드 0700 아님 | `podman exec pps-db id`(999 여야 함), `stat -c '%U %a' /srv/pps/pgdata`(ppsrun 700), `podman unshare ls -ln /srv/pps/pgdata`. dryrun 에서 `--userns keep-id:uid=999,gid=999` 가 보이는지 확인. 안 보이면 8.4절 대안(`:Z,U`, 기본 userns) |
| T-11 | `pps-db` 가 `starting` 에서 오래 멈춤 | 최초 initdb, 디스크 느림, `HealthStartPeriod` 부족, 복구 중 | `podman logs pps-db`, `TimeoutStartSec`·`HealthStartPeriod` 증가 |
| T-12 | 컨테이너가 `unhealthy` 로 반복 재시작 | `HealthCmd` 경로·도구 부재(curl/wget), 앱 기동 지연, 헬스 경로 불일치 | `podman inspect pps-web --format '{{json .State.Health.Log}}'`, `podman exec pps-web /app/healthcheck.sh; echo $?`, `HealthStartPeriod` 증가. 장시간 작업이 헬스를 막는 경우(워커)는 하트비트 방식으로 변경 |
| T-13 | `pps-web` 은 떠도 화면 오류(DB 연결 실패) | 시크릿 값 불일치, 역할 미생성(이미 있던 `pgdata` 라 initdb 스크립트 미실행), 비밀번호 교체 순서 오류 | `podman logs pps-web`, `printf 'select 1' \| podman exec -i pps-db psql -h /tmp -U pps_admin -d pps`, `\du` 로 역할 확인, 9.4절 순서 재수행 |
| T-14 | `image not known`, 기동이 90초 이상 지연 후 실패 | 이미지 미반입, 레지스트리 접속 시도(폐쇄망) | `podman image ls --digests`, 10.5절 import 재실행, `Pull=never`(4.6.0 부터 지원, 8.2절). 참고자료 2-2: pull 이 90초를 넘기면 `TimeoutStartSec` 문제. **`pps-llm`**: 이미지 이름이 `docker.io/vllm/vllm-openai:v<버전>` 이라 적재된 이름과 `Image=` 가 정확히 같아야 하고, `docker.io` 차단 설정이 로컬 조회를 막는지는 확인 대상이다(10.6절 [확인 필요]) |
| T-15 | `podman pull docker.io/...` 가 거부됨 | `policy.json` default reject·`registries.conf` 차단(의도) | 정상. 내부 이미지는 `registry.internal/...` 완전한 이름으로(짧은 이름 금지, 10.6절) |
| T-16 | `Image=...@sha256:` 가 해석되지 않음(로컬에서 못 찾음) | `podman load` 경로에서 매니페스트 다이제스트가 달라짐 | `podman image inspect <이미지> --format '{{.Digest}} {{.Id}}'` 를 매니페스트와 비교, 7.2절 4번(태그+이미지 ID 고정)으로 전환 |
| T-17 | TLS 오류 "not yet valid/expired", 로그인 직후 세션 만료, 로그 시각 어긋남 | 호스트 시계 불일치, NTP 미동기, 컨테이너 `TZ` 누락 | `timedatectl`, `chronyc tracking`, 내부 NTP 확인(2.5절). 컨테이너: `podman exec pps-web date` 와 호스트 비교 |
| T-18 | 6443 에서 502/504 | `pps-web` 다운·unhealthy, 프록시가 옛 IP 보유, 업스트림 시간 초과 | `podman logs pps-proxy`(error_log), `podman exec pps-proxy getent hosts pps-web`, V-NET-08, `pps-web` 로그. 요청 번호로 추적(11.3절) |
| T-19 | 접근 로그의 클라이언트 IP 가 `10.89.60.1` | 원 출발지 IP 보존 실패(nft/iptables 부재, 호스트 자체에서의 시험) | 5.6절. 클라이언트 PC 에서 다시 시험, 2.2절 `nft` 확인 |
| T-20 | 브라우저 "인증서 신뢰 안 됨" / "이름 불일치" | 루트 CA 가 클라이언트에 없음, 접속 이름이 SAN 에 없음, 중간 CA 누락 | `openssl s_client -showcerts`, `fullchain.pem` 에 중간 CA 포함 확인, SAN 확인(6.3절), 접속은 FQDN 으로 |
| T-21 | `pps-proxy` 기동 실패 "cannot load certificate", "Permission denied" | 개인키 권한·소유, 마운트 라벨 | `ls -l /srv/pps/certs`(키 0600 ppsrun), `podman logs pps-proxy`, 마운트 옵션 `:ro,z` 확인(8.7절), `ausearch -m avc` |
| T-22 | 컨테이너가 갑자기 종료·재시작(`OOMKilled`) | `PodmanArgs=--memory` 한도 초과 | `podman inspect pps-web --format '{{.State.OOMKilled}}'`, `journalctl --user -u pps-web \| grep -i oom`, 한도·JVM `MaxRAMPercentage`·쿼리 점검 |
| T-23 | `Read-only file system` 오류 | `ReadOnly=true` 인데 쓰기 경로를 지정하지 않음 | 로그의 경로를 확인해 `Tmpfs=`/`Volume=` 추가(참고자료 2-9). 반복되면 해당 컨테이너만 `ReadOnly=false` 로 두고 사유 기록 |
| T-24 | `Resource limits are not supported and ignored on cgroups V1 rootless systems` 경고, 또는 `--memory`·`PidsLimit` 가 적용되지 않음 | **cgroup v1 + rootless**(RHEL 8 기본)에서는 4.9.4 가 메모리·PID·CPU 한도를 경고만 남기고 버린다(R-1 §4.2). cgroup v2 인데 컨트롤러 위임이 부족한 경우도 있다 | `stat -fc %T /sys/fs/cgroup`(`tmpfs`=v1, `cgroup2fs`=v2). **v1 이면 프로파일 R(rootful)로 전환**(2.1절, ADR-15: 프로파일 R 은 `podman run --memory` 가 적용된다) 하거나 호스트를 cgroup v2 로 전환(부팅 인자 `systemd.unified_cgroup_hierarchy=1` + 재부팅, 공유 서버 영향이라 변경 계획서). v2 이면 3.2절 `cgroup.controllers` 확인과 `Delegate=` 설정 [확인 필요]. 적용 확인은 `podman stats --no-stream`(AT-52) |
| T-25 | 배치 중 `pps-worker` 가 재시작 반복 | 헬스체크가 작업 중 응답하지 못함, `--memory` 한도 부족. **외부(법제처·LLM) 불통이 헬스 실패가 되도록 구현된 경우**(헬스는 외부를 보지 않는다: 8.6절, R-3 L-15) | 하트비트 헬스로 변경(04·06 문서와 합의), `HealthRetries`·`HealthInterval` 조정, 메모리 사용 점검 |
| T-26 | 로그인·화면은 되는데 파일(별표 PDF) 열기 실패 | `law` 마운트 라벨·권한, pdf.js CSP 위반 | `podman exec pps-web ls -l /data/law`, 브라우저 콘솔 CSP 위반 확인, `headers-pdfjs.conf`(7.5절) |
| T-27 | `pps-llm` 컨테이너에서 GPU 가 보이지 않음(`nvidia-smi -L` 이 비어 있거나 오류) | ① CDI 스펙이 없거나 낡음(드라이버·구성 변경 뒤 재생성 안 함) ② SELinux 가 장치 접근을 거부(AVC) ③ Toolkit 1.20.2 가 만든 스펙이 사용자 네임스페이스 컨테이너를 못 띄움(R-1 §5.2) ④ rootless + cgroup v1 에서 장치 권한 ⑤ 드라이버·CUDA 불일치 | 호스트에서 `nvidia-smi -L`(보이는가), `nvidia-ctk cdi list`·`ls -l /etc/cdi`(스펙 존재·시각), `ausearch -m avc -ts recent`(`nvidia`·`device` 거부), `ls -Z /dev/nvidia*`, `rpm -q nvidia-container-toolkit container-selinux`. 조치는 좁은 것부터: 스펙 재생성(`nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml`) → 불리언 `container_use_xserver_devices` → `container_use_devices` → 마지막 `SecurityLabelDisable=true`(모두 승인 사항, `setenforce 0` 금지). Toolkit 이 1.20.2 이면 다른 버전으로(4개 RPM 같은 버전). rootless 이면 프로파일 R 로(8.8절). 이 구성은 **서버 실측 전 미검증**이다 |
| T-28 | 반입 패키지 검증 실패 | 파일 손상·변조, 서명 키 불일치 | `rejected/` 로 이동·기록, 원본 재전달 요청. **임의로 `sha256sum -c` 를 건너뛰지 않는다** |
| T-29 | 평문 `http://` 로 6443 에 접속 | 사용자가 `http` 로 입력 | 프록시가 400 으로 안내 문구 응답(`error_page 497`, 05 §4.2 기본). 사용자는 주소를 `https://` 로 고쳐 입력. 301 로 바꾸려면 7.5절 주석의 줄을 쓴다 [확인 필요] |
| T-30 | 디스크 가득 차 DB 가 쓰기 실패 | 로그·백업·이미지 누적 | 11.7절 순서. `pgdata` 파일을 직접 지우지 않는다 |
| T-31 | **법제처 조회가 안 된다**(앱이 `degraded`, '연결 시험' 실패, 법령 갱신 지연) | ① 방화벽 허용 목록에 대상이 없거나 규칙이 아직 적용 안 됨(`EXT_CALL_BLOCKED`) ② 대상 이름 해석 실패(내부 DNS·`--add-host` 미설정, 4.7절) ③ TLS 검증 실패(신뢰 번들에 정부 CA 없음: T-33) ④ OC 오류, **서버 IP 의 법제처 등록 여부**(공개 문서로 확인하지 못함, Q-26) ⑤ 호출 한도 초과(`LAW_API_RATE_PER_MIN`; 법제처의 한도 수치는 미확인) ⑥ 법제처 쪽 점검·장애 | 위에서부터 한 줄씩. `podman exec pps-worker getent hosts <허용 대상 이름>`(②), `podman exec pps-worker bash -c 'timeout 5 bash -c "</dev/tcp/<허용 대상 이름>/<포트>"; echo rc=$?'`(①·④의 연결), `podman logs pps-worker` 에서 `certificate`·`blocked`·`timeout` 검색(③), 앱 감사의 `EXT_CALL_BLOCKED`, OC 소유자가 법제처 포털의 `IP 접속이력`·`오류자가진단` 확인(R-2 §B). **임시 조치**: `LAW_API_MODE=import`(또는 `hybrid` 의 캐시·반입분 폴백)로 운영하고 변경을 감사에 남긴다(`LAW_MODE_CHANGE`). 호스트에서 `curl` 로 법제처를 직접 부르지 않는다 |
| T-32 | **LLM 연결 시험 실패**, 앱이 규칙층만으로 동작(`degraded`) | ① 배치 a: `pps-llm` 미기동·모델 적재 중(`/health` 가 아직 아님) ② `pps_llm_key` 불일치(401) ③ `LLM_MODEL` 이 `--served-model-name` 과 다름(404) ④ `LLM_BASE_URL` 오타, 배치 b 면 방화벽·이름 해석·TLS(`LLM_CA_BUNDLE`) ⑤ 요청이 `--max-model-len` 초과(400) ⑥ 시간 초과(`LLM_TIMEOUT_MS`), GPU 메모리 부족 | `podman ps`(`pps-llm` healthy?), `podman logs pps-llm`(적재 진행·오류), 11.2절의 `/health`·`/v1/models`(모델 이름·`max_model_len` 일치), 키는 값을 보지 않고 두 시크릿을 같은 값으로 다시 만든다(9.4절), 배치 b 는 V-NET-11. **임시 조치**: `LLM_ENABLED=false`(규칙층만, FR-J-06)로 두고 감사에 남긴다(`EXT_PROFILE_CHANGE`) |
| T-33 | 법제처·LLM 호출이 `CERTIFICATE_VERIFY_FAILED`, 또는 반대로 **다른 HTTPS 호출이 갑자기 끊김** | 신뢰 번들에 정부 CA·내부 CA 가 빠짐, `LAW_API_CA_BUNDLE`·`SSL_CERT_FILE` 경로 오타(**오타는 오류 없이 공개 CA 로만 동작**), Python 의 `SSL_CERT_FILE` 은 공개 CA 를 **덮어쓰므로** 1장짜리 번들이면 다른 HTTPS 가 끊김(R-3 K-13 [인접 기록]), 번들을 바꾸고 재시작하지 않음 | `podman exec pps-worker ls -l /etc/pps/trust/ca-bundle.pem`(경로·크기), `grep -c 'BEGIN CERTIFICATE' /srv/pps/certs/trust/ca-bundle.pem`(합본이면 수십 장), `grep -c 'PRIVATE KEY' /srv/pps/certs/trust/ca-bundle.pem` 이 **0**(개인키가 섞이면 안 된다), 6.8절의 기동 뒤 확인, 번들을 바꿨으면 `pps-worker` 재시작 |
| T-34 | `pps-llm` 기동 실패 또는 모델 적재 중 종료 | GPU 메모리 부족(`--gpu-memory-utilization` 과대, 다른 프로세스와 GPU 공유), `--max-model-len` 이 KV 캐시 용량 초과, 공유 메모리 부족(`ShmSize`), 모델 경로·권한(AVC), 드라이버·CUDA 불일치, `TimeoutStartSec` 부족, 기동 중 외부 다운로드 시도(오프라인 환경 변수 누락) | `podman logs pps-llm`(마지막 오류), 호스트 `nvidia-smi`(점유 프로세스), `ausearch -m avc -ts recent`, `ls -ld /srv/pps/models/<모델>`, `pps-llm.env` 의 `HF_HUB_OFFLINE=1`·`VLLM_NO_USAGE_STATS=1` 확인. `--gpu-memory-utilization`·`--max-model-len` 을 낮춰 재시도(04 §7.4 와 맞춘다), `TimeoutStartSec` 증가 |
| T-35 | dryrun 에 `unsupported key '<키>' in group '<그룹>'` 가 나오고 일부 `.container` 가 생성되지 않음(4.9.4) | 이 Podman 이 모르는 키(`Memory=` 5.5.0~, `StopTimeout=` 5.0.0~ 등). 유닛 하나만 빠지므로 **나머지 서비스는 떠서** 부분 장애로 보인다 | 8.9절 "모르는 키 → 대안" 표대로 교체(`PodmanArgs=--memory=…`, `--stop-timeout`), 다시 dryrun 으로 `unsupported key` 0건 확인(AT-53). 본문 유닛은 이미 교집합 표기이므로 이 오류는 **고쳐 넣은 유닛**에서 주로 난다 |
| T-36 | 서비스는 올라왔는데 웹·워커가 DB 연결 오류를 남기며 시작하거나 반복 재시작(4.9.4) | `Notify=healthy` 가 4.9.4 에서 무시되어 DB 가 쿼리 가능해지기 전에 웹·워커가 시작됨(8.10절) | 앱이 DB 재연결로 따라와야 한다(06 §3.4). 안 따라오면 8.10절 (a) `PodmanArgs=--sdnotify=healthy`(rootful 먼저) 또는 (b) `ExecStartPre` 대기를 적용하고 재연결 구현을 06 에 재요청. 확인은 AT-54 |
| T-37 | 게시 포트를 바꾼 뒤 로그인 실패, 리다이렉트가 옛 포트, "허용되지 않은 출처"(Origin) 오류 | `PPS_PUBLIC_PORT`·`PPS_PUBLIC_BASE_URL`·`PPS_ALLOWED_ORIGINS` 중 하나가 옛 값, 앞단 장비·방화벽 미변경(인증서는 포트와 무관, SAN 은 이름만) | 5.7절의 변경 지점 목록을 한 줄씩 다시 확인, V-PORT-03·04·06 시험, 로그인 응답의 `Location`·`Set-Cookie` 에 옛 포트가 없는지(AT-48). 이미지를 다시 빌드하지 않는다(V-PORT-08) |
| T-38 | 법제처 별표·서식(HWP/PDF) 내려받기 실패, 또는 **HTML 오류 페이지가 파일로 저장됨** | 첨부는 본문과 다른 경로(`https://www.law.go.kr` + `/LSW/flDownload.do?flSeq=…`)라 허용 목록에서 빠짐, OC·세션 요구 여부가 공개 문서에 없음(R-2 §B [확인 필요, Q-26]), 응답이 오류 HTML | 허용 목록에 첨부 경로의 대상이 있는지(4.6절), 앱이 받은 응답의 `Content-Type`·크기를 검사해 HTML 이면 저장하지 않는지(04), 허용된 서버에서 1건 시험한 뒤에만 원인을 단정한다. 실패는 `degraded`·재시도로 흡수한다 |
| T-39 | 서비스는 `active` 인데 옛 화면·옛 동작(반영된 것 같지 않음) | 옛 이미지가 떠 있음, 유닛의 `Image=` 가 옛 태그, 프로파일 R 형태 C(`Type=oneshot`)에서 systemd 가 컨테이너 상태를 못 봄, 호스트의 `podman-restart.service` 가 옛 컨테이너를 다시 올림(2.1절), 옛 코드가 번들에 섞임(10.2절) | **반영 확인 세 줄**(17.8절): ① `podman ps` 의 IMAGE ② 앱 버전 응답 ③ 준비 응답. 하나라도 옛 값이면 미반영이다. `systemctl status` 의 `active` 로 판정하지 않는다(R-3 L-05 [인접 기록]). 파일 지문 목록 대조(10.5절) |
| T-40 | (프로파일 R) 같은 호스트의 다른 서비스가 파일을 못 읽거나 이미지·볼륨이 사라짐 | 공유 경로에 `:Z`·`:U`·`restorecon` 적용, 공유 저장소에서 `prune`, 이름이 겹치는 컨테이너·네트워크 조작(R-3 L-10·L-11 [인접 기록]) | **즉시 중단하고 담당자에게 알린다.** 라벨은 변경 전 기록(17.3절의 전/후 `ls -dZ`)으로 되돌리고, 사라진 이미지는 반입 매체에서 `podman load`(10.5절). 이후 `pps-` 접두사 밖의 대상은 건드리지 않고 전/후로 `podman ps -a`·`podman images` 를 비교한다(17.7절) |

---

## 13. 개발 PC(Windows, Podman 6.2.1)에서의 사전 검증 절차

### 13.1 목적과 한계

개발 PC 에서 운영 구성(5개 컨테이너, 세 네트워크 `pps-front`·`pps-back`·`pps-egress`, 헬스 기반 기동 순서, 6443 TLS)을 **미리 돌려 보고** 유닛·설정의 오류를 먼저 걸러낸다. 개발 PC 의 machine 은 rootless Quadlet(프로파일 Q 형태)이며 프로파일 R(17절)은 여기서 시험하지 못한다(13.6절). 다만 개발 PC 는 운영과 다르다(13.6절). **개발 PC 에서 통과한 것은 "운영에서 반드시 다시 확인할 것"(13.6절)을 줄여 주지 않는다.**

개발 PC 현황(참고자료 14항, 00 문서 3.3절): Windows, Podman **6.2.1**(WSL machine `podman-machine-default`에 연결된 원격 클라이언트), machine CPU 8 / 메모리 **2 GiB** / 디스크 100 GiB, Ollama(`qwen3:8b`). 이 문서는 machine 설정을 변경하지 않았고, 아래 변경 명령은 **사용자가 판단해 실행**한다.

### 13.2 현재 상태 확인 (읽기 전용)

```powershell
podman --version
podman machine list
podman machine inspect podman-machine-default
podman info | Select-String -Pattern 'rootless|networkBackend|cgroupVersion|ociRuntime|host.containers'
podman network ls
```

### 13.3 machine 메모리 8 GiB 로 조정 (명령만 제시, 사용자가 판단)

전체 스택을 올리려면 메모리가 필요하다. 개발용 한도(아래 13.4절)로 줄여도 DB·JVM·파이썬·nginx 와 VM 자신을 합치면 2 GiB 는 부족하다 [제안: 8 GiB].

```powershell
# 변경 전: 실행 중인 컨테이너 정리 후 machine 정지
podman machine stop podman-machine-default
podman machine set --cpus 8 --memory 8192 podman-machine-default      # MiB 단위(참고자료 14항: set --cpus N -m MiB --disk-size GiB)
podman machine start podman-machine-default
podman machine inspect podman-machine-default | Select-String -Pattern 'Memory|CPUs'
podman machine ssh "free -m"                                          # VM 안에서 실제 메모리 확인
```

- **[확인 필요]** 참고자료 2-14: `podman machine set` 문서는 cpus/memory 가 QEMU 전용이라고 쓰지만 6.2.1 로컬 help 에는 그런 제한이 없다. WSL 에서 실제로 적용되는지는 변경하지 않았으므로 미확인이다. 적용되지 않으면 Windows 의 `%UserProfile%\.wslconfig` 의 `[wsl2]` 섹션 `memory=` 로 조정하고 `wsl --shutdown` 한다(WSL 은 모든 배포판이 CPU/메모리를 공유하는 방식이다: 참고자료 2-14) **[확인 필요: 구체 절차는 이번에 확인하지 않음]**.
- 디스크 100 GiB 는 이미지·DB 시험에 충분한지 확인한다(`podman system df`).

### 13.4 시험 방법 A — machine 안에서 Quadlet (운영과 가장 유사)

운영 유닛을 그대로 쓰되 **자원·경로·이름만 개발용으로 바꾼 사본**을 만든다. machine 은 systemd 를 가진 리눅스 VM 이므로 Quadlet 을 쓸 수 있다 **[확인 필요: machine 의 사용자 서비스·linger 동작]**.

| 항목 | 운영 값 | 개발용 값 |
|---|---|---|
| 메모리 | db 8g, web 4g, worker 6g, proxy 512m | db 1g, web 1g, worker 1g, proxy 256m |
| 데이터 경로 | `/srv/pps/...` | machine 안 `~/pps/...`(Windows 마운트 `/mnt/c` 는 성능·권한 문제로 피한다 [확인 필요: 참고자료 2-14 는 EXT4 성능이 필요한 작업은 Linux 쪽에서 하라고만 서술]) |
| 이미지 | `registry.internal/pps/<이름>@sha256:` | `localhost/pps/<이름>:dev` |
| 인증서 | 내부 CA 서명 | 임시 개발 CA(아래) |
| 유닛 키 표기 | 4.9.4 교집합 표기(`PodmanArgs=--memory=…`, `.service` 의존 이름: 8.10절) | **운영과 같은 표기를 그대로 쓴다.** 6.2.1 은 `Memory=` 도 알지만 그걸로 바꾸면 운영(4.9.4)에서 `unsupported key` 를 개발에서 못 잡는다 |
| 법제처 | `LAW_API_MODE=hybrid`(기본) + 허용 목록 + 신뢰 번들 + `pps_law_oc` | `LAW_API_MODE=import`(호출 0) 또는 스텁. **실제 OC 를 개발 PC 에 두지 않는다** |
| LLM | `pps-llm`(vLLM + GPU) 또는 기존 vLLM 호스트 | Windows 의 Ollama(vLLM 의 **대체**, `pps-egress` 로 호출, 아래) |

```powershell
# 1) 유닛 사본을 machine 안으로 복사 (개발용으로 값을 바꾼 파일을 ./dev-units 에 준비)
podman machine ssh "mkdir -p ~/.config/containers/systemd ~/pps/{pgdata,app/env,app/proxy,law,import/inbox,logs/proxy,certs}"
Get-ChildItem .\dev-units\* | ForEach-Object { Get-Content $_.FullName -Raw | podman machine ssh "cat > ~/.config/containers/systemd/$($_.Name)" }
# 2) dryrun → 반영 → 기동 (8.9절과 같다)
podman machine ssh "/usr/lib/systemd/system-generators/podman-system-generator --user --dryrun | head -80"
podman machine ssh "systemctl --user daemon-reload && systemctl --user start pps-proxy.service && systemctl --user status pps-proxy --no-pager"
# 3) Windows 에서 접속(게시 포트는 127.0.0.1 에 바인딩: 참고자료 2-14)
curl.exe -k https://localhost:6443/pps-industry/auth/login.do
```

대안으로 `podman quadlet install <파일>` 이 6.2.1 로컬 help 에 존재한다(참고자료 1항). 원격 클라이언트에서 machine 으로 설치되는지는 **[확인 필요]**.

임시 개발 CA 와 서버 인증서(운영에는 쓰지 않는다):

```bash
# machine 안, ~/pps/certs
openssl req -x509 -newkey rsa:3072 -nodes -days 30 -keyout dev-ca.key -out ca-root.pem -subj "/O=PPS DEV/CN=PPS Dev CA"
openssl req -new -newkey rsa:3072 -nodes -keyout pps.key -out pps.csr -subj "/O=PPS DEV/CN=localhost" -addext "subjectAltName=DNS:localhost,IP:127.0.0.1"
openssl x509 -req -in pps.csr -CA ca-root.pem -CAkey dev-ca.key -CAcreateserial -days 30 -copy_extensions copy -out pps.crt
cat pps.crt > fullchain.pem; chmod 600 pps.key
```

**Ollama 로 LLM 을 대신하는 시험(개발 전용)**: `pps-back` 은 Internal 이라 호스트의 Ollama 에 닿지 않지만, 이 문서의 `pps-worker.container` 는 이미 `pps-egress` 에 붙어 있으므로(8.6절) 유닛에 줄을 더할 필요가 없다. `pps-worker.env`(개발용)를 다음처럼 둔다.

- `LLM_ENABLED=true`, `LLM_BASE_URL=http://host.containers.internal:11434/v1`(`host.containers.internal` 은 machine 에서 gvproxy DNS 가 해석: 참고자료 2-14), `LLM_MODEL=qwen3:8b`(개발 PC 에 있는 모델 이름 그대로), `LLM_PROFILE` 은 `vllm` 프로필 이름을 그대로 두고 주소만 바꾼다. 키가 필요 없으면 `pps_llm_key` 시크릿과 `Secret=` 줄은 만들지 않는다.
- Windows 의 Ollama 가 loopback 에만 듣고 있으면 machine 에서 닿지 않을 수 있다 **[확인 필요]**. 이 시험은 4.7절 "기존 vLLM 호스트(배치 b)" 형태의 예행이다.
- **vLLM 과 같다고 가정하지 않는다**: Ollama 의 OpenAI 호환 `/v1` 이 구조화 출력(`LLM_JSON_MODE=object`·`schema`)을 vLLM 과 같은 방식으로 받는지는 **[확인 필요: 개발 PC 의 Ollama 문서·버전]** 이고 GPU 없는 8B 급 모델의 답변 품질·지연은 운영 모델과 크게 다르다. 그래서 `LLM_JSON_MODE=off` 부터 시작해 04 의 구조화 출력 시험을 따로 한다. 이 시험이 보여 주는 것은 **연결·시간 초과·폴백 동작**이지 분석 품질이 아니다.
- 법제처는 개발에서 `LAW_API_MODE=import` 로 두고 외부에 접속하지 않는다(실제 OC 를 개발 PC 에 두지 않는다). 법제처 경로(허용 목록·TLS·번들)는 대상 서버(또는 테스트 호스트)에서만 시험한다(15.6절).

### 13.5 시험 방법 B — compose 대체 구성 (빠른 스모크용, 운영 아님)

운영은 Quadlet(프로파일 Q) 또는 rootful systemd 서비스(프로파일 R)이지만(P-01), 개발 PC 에서 이미지·환경 변수·헬스·네트워크 격리를 빨리 보려면 compose 를 쓸 수 있다. `podman compose` 는 외부 provider(docker-compose 또는 podman-compose)를 호출하는 얇은 래퍼이므로 provider 가 설치되어 있어야 한다(참고자료 2-11). **운영 폐쇄망에는 provider 를 반입하지 않는다**(Quadlet 만 사용).

```yaml
# compose.dev.yaml (개발 전용)
name: pps-dev
services:
  pps-db:
    image: localhost/pps/db:dev
    networks: [pps-back]
    env_file: ./dev/pps-db.env
    secrets: [pps_db_admin_password, pps_db_web_password, pps_db_worker_password]
    volumes: [ "./dev/pgdata:/var/lib/postgresql/data" ]
    healthcheck: { test: ["CMD", "pg_isready", "-U", "pps_admin", "-d", "pps", "-h", "/tmp"], interval: 10s, retries: 6, start_period: 30s }
  pps-web:
    image: localhost/pps/web:dev
    networks: [pps-front, pps-back]
    env_file: ./dev/pps-web.env
    secrets: [pps_db_web_password, pps_session_key, pps_audit_hmac_key]
    depends_on: { pps-db: { condition: service_healthy } }
    healthcheck: { test: ["CMD", "/app/healthcheck.sh"], interval: 10s, retries: 6, start_period: 60s }
  pps-worker:
    image: localhost/pps/worker:dev
    networks: [pps-back, pps-egress]   # 기본 구성(ADR-16): 외부 호출은 워커 한 곳. 8081(LawGateway)은 게시하지 않는다
    env_file: ./dev/pps-worker.env
    secrets: [pps_db_worker_password, pps_audit_hmac_key, pps_pkg_pubkey]
    depends_on: { pps-db: { condition: service_healthy } }
  pps-proxy:
    image: localhost/pps/proxy:dev
    networks: [pps-front]
    ports: [ "6443:8443" ]
    volumes: [ "./dev/proxy:/etc/nginx/pps:ro", "./dev/certs:/etc/pps-certs:ro" ]
    depends_on: { pps-web: { condition: service_started } }
networks:
  pps-front: {}
  pps-back: { internal: true }
  pps-egress: {}                    # 개발에서는 일반 bridge. 호스트 방화벽 허용 목록은 개발 PC 에서 검증하지 못한다
secrets:
  pps_db_admin_password: { file: ./dev/secrets/pps_db_admin_password }
  pps_db_web_password:   { file: ./dev/secrets/pps_db_web_password }
  pps_db_worker_password: { file: ./dev/secrets/pps_db_worker_password }
  pps_session_key:       { file: ./dev/secrets/pps_session_key }
  pps_audit_hmac_key:    { file: ./dev/secrets/pps_audit_hmac_key }
  pps_pkg_pubkey:        { file: ./dev/secrets/pps_pkg_pubkey }
```

- compose 는 `UserNS=keep-id` 대응, `Notify=healthy` 기동 순서, `ReadOnly`/`cap-drop` 등 **운영 유닛의 핵심 키를 검증하지 못한다.** compose 로 통과해도 8.9절 dryrun 을 대신하지 못한다. 4.9.4 의 `unsupported key` 와 `Notify=healthy` 무시(8.10절)도 compose 에서는 드러나지 않는다.
- 이 compose 는 `pps-llm`(vLLM + GPU)을 포함하지 않는다(개발 PC 에 GPU 가 없다). LLM 은 13.4절의 Ollama 대체로 시험한다.
- compose 의 `secrets: file:` 은 `/run/secrets/<이름>` 에 마운트되어 `*_FILE` 방식 앱 설정을 시험하기에 적합하다.

### 13.6 개발 PC 와 운영의 차이, 그리고 "운영에서 반드시 다시 확인할 것"

| # | 항목 | 개발 PC | 운영(가정) | 영향 |
|---|---|---|---|---|
| 1 | Podman 버전 | 6.2.1 | RHEL 8 계열은 4.9.4(R-1 §1), RHEL 9.6 은 5.4.0, Ubuntu 24.04 는 4.9.3(참고자료 13항) | 6.x 에서 통과한 Quadlet 키를 4.9·5.x 가 모를 수 있다(`Memory=` 5.5.0~, `StopTimeout=`·`Notify=healthy` 5.0.0~) → 유닛 미생성 또는 **조용한 무시**(8.10절) |
| 2 | 클라이언트 구조 | WSL machine 에 연결된 원격 클라이언트 | 로컬 rootless(프로파일 Q) 또는 로컬 rootful(프로파일 R) | 명령 대부분 동일, `podman quadlet`(4.9.4 에 없음)·경로 동작이 다를 수 있다 |
| 3 | OS | machine(Fedora 계열 VM) | RHEL 8·9 호환(Rocky 8.10 등) | 패키지 버전(netavark/CNI, aardvark-dns, passt, systemd 239 대 262) 차이 |
| 4 | SELinux | 없음/다름 | enforcing | `:Z` 라벨·AVC 는 개발에서 드러나지 않는다 |
| 5 | firewalld | 없음 | 사용 | 6443 개방·UID 기반 아웃바운드 규칙은 개발에서 검증 불가 |
| 6 | 게시 포트 바인딩 | 127.0.0.1(참고자료 2-14) | 모든 NIC(또는 지정 IP) | 외부 접속·원 IP 보존(5.6절) 시험 불가 |
| 7 | 6443 충돌 | Windows 에서 6443 사용 프로세스만 의미 | Kubernetes 계열 존재 가능 | 2.6절은 운영에서만 의미 |
| 8 | 파일시스템·권한 | WSL EXT4, `/mnt/c` 혼재 | xfs, `/srv/pps` | `keep-id`·소유자·성능 차이 |
| 9 | 시간 동기 | Windows 시계 | 내부 NTP | T-17 류 문제는 운영에서만 |
| 10 | linger·재부팅 | machine 재시작 동작 | 호스트 재부팅 | AT-21 은 운영에서만 의미 |
| 11 | cgroup 버전·위임 | machine(cgroup v2 [확인 필요: machine 에서 `stat -fc %T /sys/fs/cgroup`]) | RHEL 8 은 기본 v1(rootless 자원 한도가 버려진다) | 자원 제한 동작(T-24), 프로파일 Q·R 판정(ADR-15)은 운영에서만 |
| 12 | 인터넷 | 있음 | 없음 | 외부 의존이 숨어 있어도 개발에서는 실패하지 않는다 → **개발에서도 `--network` 차단 또는 방화벽으로 외부 접속을 막고 시험**한다 |
| 13 | LLM/GPU | Windows 의 Ollama, GPU 없음 | `pps-llm`(vLLM + CDI) 또는 기존 vLLM 호스트 | CDI·`AddDevice`·`ShmSize`·vLLM 인자·CUDA 호환은 개발에서 검증 불가. Ollama 는 vLLM 이 아니라 구조화 출력·품질·지연이 다르다(13.4절) |
| 14 | 포트 전달 | gvproxy | rootlessport/pasta | 원 IP, 성능, `Internal` 게시 경로 동작이 다를 수 있다 |
| 15 | 외부 호출(법제처·LLM) | 인터넷이 열려 있어 **방화벽 허용 목록 없이도 호출이 된다** | 폐쇄망, `pps-egress` + 허용 목록 + 신뢰 번들 | 차단·이름 해석·TLS·번들 오류는 개발에서 드러나지 않는다(T-31~T-33) → 운영(또는 테스트 호스트)에서 15.6절 시험 |
| 16 | 프로파일 | rootless Quadlet(프로파일 Q 형태) | cgroup v1·sudo 금지면 프로파일 R(rootful systemd + `podman run`) | 17절의 서비스 파일·공유 rootful 저장소·SELinux 라벨 규칙은 개발에서 검증 불가 |

**운영에서 반드시 다시 확인할 것** (개발 PC 통과 여부와 무관하게 대상 서버에서 수행):

1. `podman-system-generator --dryrun` 으로 **모든 키가 해석**되는지(8.9절): `Subnet`, `Gateway`, `UserNS=keep-id:uid=,gid=`, `Secret=` 옵션(`type=env` 포함), `Volume=…:Z`, `Pull`, `ShmSize`, `AddDevice`, `Exec`. **출력에 `unsupported key` 가 0건**이고 `Notify=healthy` 가 무시되었는지(`--sdnotify`)도 본다(8.10절).
2. 6443 충돌 점검과 k8s 계열 유무(2.6절).
3. `firewalld` 6443 개방과 앞단 방화벽(5.2절), 클라이언트 PC 에서의 접속(5.5절).
4. SELinux: AVC 없음, `:Z`/`:z` 라벨 적용(5.3절, 3.3절).
5. 원 출발지 IP 보존(5.6절).
6. `Internal` 네트워크 격리와 게시 경로(V-NET-01~14, 4.5절), `pps-egress` 의 단일 출구(웹·프록시·DB 에 외부 경로 없음)와 아웃바운드 거부(4.6절).
7. `Notify=healthy` 와 `Requires/After` 로 DB 준비 뒤에 웹이 기동하는 시퀀스(8.9절). **4.9.4 에서는 `Notify=healthy` 가 무시되므로 앱의 DB 재연결을 함께 확인**(8.10절, AT-54).
8. linger(프로파일 Q) 또는 `multi-user.target`(프로파일 R)으로 로그인 없는 재부팅 자동 기동(AT-21, AT-50).
9. 자원 한도 적용: 프로파일 Q 는 cgroup v2 에서만(T-24), 프로파일 R 은 `podman stats`(AT-52).
10. 이미지 반입 검증·`policy.json` 차단·다이제스트 비교(10절, AT-04, AT-05), 파일 지문 목록 대조(10.5절).
11. 시간 동기와 로케일(2.5절), 허용 목록 밖 외부 접속 시도 0(AT-36).
12. 백업·복구 훈련과 롤백 시간(AT-28, AT-30).
13. 법제처 경로(허용 목록·이름 해석·TLS·신뢰 번들·OC)와 폴백(AT-42~AT-44), LLM 연결·폴백(AT-45~AT-47).
14. 게시 포트 변경 리허설(5.7절, AT-48).

---

## 14. 버전 호환 매트릭스 (Podman 4.9 / 5.4 / 6.x)

근거는 참고자료이며, **참고자료가 확인하지 못한 칸은 "[확인 필요]"** 로 둔다. "도입 버전 미확인" 은 해당 기능이 오래된 버전에 없다는 뜻이 아니라 **이 문서의 근거 자료가 알려 주지 않는다**는 뜻이다. 비어 있는 칸은 11절·8.9절 시험으로 채운다.

**4.9 열**은 RHEL 8.10 의 빌드(4.9.4)를 기준으로 [R-1](참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md) §2~§4·§7.2 에서 옮겼다. 근거는 Podman 4.9.4 태그의 man·소스·릴리스 노트를 읽은 것이며 **서버 실측이 아니다.** **5.4 열의 "유추"** 는 R-1 이 적은 도입 버전이 5.4 이하라는 사실에서 이끌어 낸 것이고 5.4 의 man·소스를 직접 읽은 것은 아니다. 6.x 열의 "변환 확인" 은 개발 PC(6.2.1)에서 **이전 판 유닛 세트**로 한 dryrun 결과다(8.9절).

| 기능·키 | 4.9 (RHEL 8.10 빌드 4.9.4) | 5.4 (RHEL 9.6/10.0) | 6.x (개발 PC 6.2.1) | 이 문서의 사용 | 근거 |
|---|---|---|---|---|---|
| 배포판 기본 버전 | RHEL 8.10 `container-tools:rhel8` = 4.9.4(빌드 `4.9.4-NN.module+el8.10.0`) [확인-2차/spec]. Ubuntu 24.04 는 4.9.3 | 5.4.0 (중간 확신) | 6.2.1 최신, 5.x 는 5.8.11 까지 병행 | - | 참고자료 1, 13항, R-1 §1 |
| Quadlet(`.container` `.network` `.volume`) | **4.4.0 부터**(man v4.4.0). RHEL 8 패키지에 포함(spec). RHEL 문서는 "v4.6 이상" 안내 [확인-2차] | 지원(4.4.0 부터, 유추) | 지원(6.2.1 문서) | 사용 | 참고자료 2항, 4항 4번, R-1 §2.1·§7.2 |
| Quadlet `.pod` `.kube` `.build` `.image` `.artifact` | `.kube` 4.4.0, `.image` 4.8.0, `.pod` 5.0.0(4.9 에 없음), `.build` 5.2.0(4.9 에 없음), `.artifact` [확인 필요] | `.pod`·`.build` 지원(유추), `.artifact` [확인 필요] | 문서에 존재(`.artifact` 는 experimental) | 미사용 | 참고자료 2항, R-1 §7.2 |
| `[Install]` `WantedBy=default.target`, 생성 시점 적용 | 4.4.0 부터. 지원 키 `Alias`·`WantedBy`·`RequiredBy` | 지원(유추) | 지원 | 사용 | 참고자료 2항, R-1 §7.2 |
| `HealthCmd` 류(`HealthStartPeriod`, `HealthOnFailure` 등) | Health 키 **4.5.0** 부터(지원) | 지원(유추) | 지원 | 사용 | 참고자료 4항, R-1 §7.2 |
| `Notify=healthy`(DB healthy 뒤 기동) | **5.0.0 부터 → 4.9 불가: 오류 없이 무시되고 `--sdnotify=conmon` 으로 생성**. 대체 `PodmanArgs=--sdnotify=healthy`(`--sdnotify=healthy` 는 4.7.0) [확인 필요] | 지원(5.0.0 부터, 유추) | 지원 | 사용(기동 순서). 4.9.4 는 8.10절 | 참고자료 4항, R-1 §2.1·§3.1 |
| `Memory=` | **5.5.0 부터 → 4.9 불가: `unsupported key 'Memory'` 로 그 유닛이 생성되지 않음** | **불가**(5.5.0 미만, 유추. RHEL 9.6 의 5.4 도 해당) | 지원 | **미사용**(`PodmanArgs=--memory=` 를 쓴다) | R-1 §2.1·§3.1 |
| `After=`·`Requires=`·`Wants=` 의 `x.container` 이름 번역 | **5.5.0 부터 → 4.9 불가: 번역되지 않아 순서 의존이 걸리지 않음** | 불가(유추) | 지원 | **미사용**(`.service` 이름을 쓴다) | R-1 §2.1·§3.1 |
| `StopTimeout=` | 5.0.0 부터 → 4.9 불가 | 지원(유추) | 지원 | 미사용(`PodmanArgs=--stop-timeout=<초>`) | R-1 §2.1 |
| `ShmSize=`, `PidsLimit=` | 4.7.0 부터(지원) | 지원 | 지원 | 사용 | R-1 §2.1 |
| `NetworkName=`, `VolumeName=` | 4.7.0 부터(지원) | 지원 | 지원 | 선택 | R-1 §2.2 |
| `Secret=name,type=mount,uid=,gid=,mode=` 와 `type=env` | **4.5.0**. 옵션은 `--secret` 로 그대로 전달(소스). 파일 권한 동작은 [확인 필요] | 지원(유추) | **변환 확인**(6.2.1 dryrun: 옵션이 `--secret` 로 전달). 파일 권한 동작은 미확인 | 사용 | 참고자료 6항, 8.9절 실측, R-1 §2.1 |
| `UserNS=keep-id` | **4.5.0**(`uid=`·`gid=` 지정 포함), `--userns` 로 그대로 전달. rootless 에서만 의미가 있다(rootful 은 17절) | 지원(유추) | **변환 확인**(6.2.1 dryrun: `--userns keep-id:uid=,gid=`). 실제 소유자 대응은 미확인 | 사용(프로파일 Q) | 참고자료 9항, 8.9절 실측, R-1 §2.1 |
| `Subnet=`, `Gateway=`, `Internal=`(`.network`) | **4.4.0 man 부터**(4.9 사용 가능) | 지원(유추) | **변환 확인**(6.2.1 dryrun: `podman network create --subnet … --gateway …`) | 사용(없으면 삭제) | 8.9절 실측, R-1 §2.2 |
| `Pull=`(`.container`) | **4.6.0** 부터 | 지원(유추) | **변환 확인**(6.2.1 dryrun: `--pull never`) | 사용(`pps-llm`), 나머지는 선택 | 8.9절 실측, R-1 §2.1 |
| `LogDriver=`(`.container`) | **4.5.0** 부터 | 지원(유추) | **변환 확인**(6.2.1 dryrun: `--log-driver journald`) | 사용(05 문서 8.1절) | 8.9절 실측, R-1 §2.1 |
| `SecurityLabelDisable=` | 4.5.0 부터 | 지원(유추) | **변환 확인**(6.2.1 dryrun: `--security-opt label=disable`) | 선택(GPU 가 SELinux 에 막힐 때만, 8.8절) | 8.9절 실측, R-1 §2.1 |
| `PodmanArgs=`(`--cpus`·`--memory`·`--stop-timeout` 등) | **4.4.0** 부터. **cgroup v1 + rootless 에서는 한도가 무시**된다 | 지원(유추) | **변환 확인**(6.2.1 dryrun: `--cpus=2` 전달). cpu 컨트롤러 위임은 별도(3.2절) | 사용(`--memory`, `--stop-timeout`) | 참고자료 4항 6번, 8.9절 실측, R-1 §2.1·§4.2 |
| 유닛 미리 보기 dryrun | `/usr/lib/systemd/system-generators/podman-system-generator --dryrun` 와 `/usr/libexec/podman/quadlet -dryrun [-user]` **둘 다 4.9.4 에 있음**. `QUADLET_UNIT_DIRS`(절대 경로·콜론) 지원. 오류 문구 `unsupported key` | [확인 필요] | 지원(생성기는 `/usr/libexec/podman/quadlet` 의 심볼릭 링크. `QUADLET_UNIT_DIRS` 로 폴더 지정 가능, 6.2.1 확인) | 사용 | 참고자료 2항, 8.9절 실측, R-1 §3.3 |
| `podman quadlet install/list/print/rm` | **4.9.4 에 없음**(5.6.0 에는 있음) | 없음(5.6.0 미만, 유추) | 로컬 6.2.1 에서 존재 확인 | 미사용(대안) | 참고자료 2항, R-1 §7.2 |
| `Umask`, `SetMountsDependency` | 없음 | 없음 | 6.2.0 추가(`Wants` 는 systemd 256+) | 미사용 | 참고자료 1, 2-1 |
| rootless 기본 네트워크 | **slirp4netns**(4.9.4 man) | pasta(5.0.0 부터) | pasta (slirp4netns 는 6.0 에서 제거) | 프로파일 Q 에서 pasta 가정. 4.9.4 는 slirp4netns | 참고자료 1, 3항, R-1 §7.2 |
| 네트워크 백엔드 | RHEL 8: **CNI 필수·netavark 선택, 기본 CNI** [확인: spec/2차]. **`Internal` + CNI 이면 DNS 자동 비활성**(man) | netavark 필수 점검(CNI 병존 가능 [확인 필요]) | netavark 만(CNI 제거) | netavark 요구. CNI 이면 4.3절의 해결 4가지 | 참고자료 1항, R-1 §4.4 |
| 방화벽 드라이버 | [확인 필요: 4.9 netavark 의 nftables/iptables 선택은 확인하지 못함] | iptables 또는 nftables [확인 필요] | nftables(iptables 드라이버 제거) | `nft` 존재 확인 | 참고자료 1항 |
| rootlessport 원 IP 보존(nft/iptables 필요) | [확인 필요] | 지원(버전 미명시) | 지원, `rootless_port_forwarder="pasta"` 실험적(6.0) | 시험 필수(5.6절, 프로파일 R 도 같은 시험) | 참고자료 3항 |
| cgroups | **v1 기본(RHEL 8)**. 4.8.0 에서 v1 deprecated. **rootless + v1 에서는 자원 제한이 무시**된다. 4.9.4 man: "Quadlet requires the use of cgroup v2" | v2 권장 [확인 필요] | **v2 필수**(v1 미지원) | 프로파일 Q 는 v2, **v1 이면 프로파일 R**(ADR-15) | 참고자료 1항, R-1 §3.3·§4.2 |
| 저장소 DB | 4.8.0 부터 신규 설치 기본 SQLite, 기존 BoltDB 는 유지(릴리스 노트). RHEL 8 의 실제 값은 [확인 필요] | BoltDB 또는 SQLite [확인 필요] | SQLite(BoltDB 자동 이전 시도) | - | 참고자료 1항, R-1 §7.2 |
| `volume prune` 기본 | **미사용 이름 있는 볼륨 전부**(4.9.4 man) | 동일(6.0 이전, 유추) | 익명 볼륨만(6.0) | 사용 금지(11.7절) | 참고자료 1항, R-1 §7.2 |
| `podman secret create --replace`, `inspect --showsecret` | `--replace` **4.7.0**. `--showsecret` 의 도입은 [확인 필요] | `--replace` 지원(유추) | 로컬 6.2.1 help 로 확인 | 사용(9절) | 참고자료 6항, R-1 §7.2 |
| `skopeo copy dir:`, `--preserve-digests`, `podman save --format oci-archive`, `podman load -i` | `save`/`load` 의 oci-archive·docker-archive 는 4.9.4 man 확인. skopeo 는 [확인 필요: RHEL 8 `skopeo` 버전] | 지원 [확인 필요: 버전별] | 지원 | 사용(10절) | 참고자료 5항, R-1 §7.2 |
| `podman volume export/import` | **3.4.0** 부터 | 지원 | 문서 확인 | 선택 | 참고자료 8항, R-1 §7.2 |
| CDI GPU(`--device nvidia.com/gpu=all`) | **4.1.0 이상**(NVIDIA), 릴리스 노트상 CDI 는 3.2.0 부터 | 지원 | 지원 | 선택(8.8절) | 참고자료 10항, R-1 §7.2 |
| Quadlet `AddDevice=` 에 CDI 이름 | 4.9.4 소스가 `--device=` 로 그대로 전달 → 사용 가능(실제 GPU 인식은 서버 실측) | [확인 필요] | **변환 확인**(6.2.1 dryrun: `--device nvidia.com/gpu=all`). 실제 GPU 사용은 미검증 | 선택(`pps-llm`) | 참고자료 10항, 8.9절 실측, R-1 §5.2 |
| `podman auto-update`(`registry`/`local`) | `local` 정책은 3.x 부터(릴리스 노트) | 지원(유추) | 문서 확인 | **미사용** | 참고자료 2-4, R-1 §7.2 |
| 헬스 systemd 유닛 이름 | 6.2.0 변경 사항이므로 해당 없음(이름 하드코딩 금지 원칙은 유지) | - | 6.2.0 에서 변경 | 이름 하드코딩 금지 | 참고자료 1항, R-1 §7.2 |
| companion 도구 요구(Buildah 1.44, Skopeo 1.23, Netavark/Aardvark 2.0) | 6.0 부터이므로 해당 없음. RHEL 8 패키지 세트(`podman` 의 `Requires`)를 따른다 | - | 6.0 부터(2차 보도) | 6.x 채택 시 확인 | 참고자료 2-1, R-1 §7.2 |

### 14.1 버전별 권고

| 버전 | 판단 | 조건 |
|---|---|---|
| **5.4 이상 (RHEL 9.6 기본 5.4.0)** | **기준선(권고)** | 8.9절 dryrun 통과가 합격 조건. 5.4 도 `Memory=`·`.container` 이름 번역이 없으므로 본문의 교집합 표기를 그대로 쓴다(P-11). `[확인 필요]` 키가 해석되지 않으면 8.9절 대체 표 적용 |
| 6.x | 허용 | 6.0 변경(slirp4netns·CNI·BoltDB·cgroups v1 제거, nftables)이 호스트 구성과 맞는지, companion 도구 버전이 함께 맞는지 확인. 5.x 에서 올릴 때는 5.8 경유(11.6절) |
| **4.9 (RHEL 8.10 빌드 4.9.4)** | **조건부 사용**(8.10절 대체 표기, cgroup 판정). 종전의 "비권장" 을 고쳤다 | 본문의 교집합 표기로 유닛이 생성된다. 조건: ① `Notify=healthy` 가 무시되므로 앱의 DB 재연결을 시험으로 확인(8.10절, AT-54) ② **cgroup v1 이면 프로파일 R(rootful, 17절)** — rootless 의 자원 한도는 버려진다(T-24) ③ 네트워크 백엔드가 CNI 이면 `Internal` 네트워크의 DNS 가 꺼지므로 4.3절의 해결 4가지 중 하나 ④ `podman quadlet` 명령과 `/run/containers/systemd/` 가 없음 ⑤ 8.9절 dryrun 에 `unsupported key` 0건(AT-53). 증명하지 못한 키는 `podman run` 서비스(프로파일 R 의 형태 B, 17.5절)로 대체한다 |

### 14.2 운영 호스트 확정 결과 기록

값은 확인 직후 적는다. IP·계정·호스트 이름은 적지 않는다(`<내부-IP>` 처럼 가려서).

| 항목 | 값 | 확인자·일자 |
|---|---|---|
| `podman --version` | | |
| `netavark` / `aardvark-dns` / `passt` / `systemd`(239 계열 예상 [확인 필요]) | | |
| `cgroupVersion`(`stat -fc %T /sys/fs/cgroup`: `cgroup2fs`=v2, `tmpfs`=v1) | | |
| `networkBackend`(`netavark`/`cni`), `ociRuntime`, `graphDriverName` | | |
| 생성기 경로(`ls -l /usr/lib/systemd/system-generators/podman-system-generator /usr/libexec/podman/quadlet`)와 `rpm -qf` 의 소속 패키지 | | |
| dryrun 이 모르는 키(`unsupported key` 목록) | | |
| 대체한 키(`Memory=`→`PodmanArgs`, `Notify=healthy` 대응 (a)(b)(c) 중 무엇) | | |
| 프로파일 결정(Q 또는 R)과 사유(cgroup·sudo·정책), 형태(A rootful Quadlet / B 템플릿 / C 인접 방식) | | |
| `rootlessport` 원 IP 보존 | 보존 / 미보존 | |
| `Internal` 네트워크 게시 경로(참고 시험) | 동작 / 미동작 / 미시험 | |
| GPU(배치 a): `nvidia-smi -L`, `nvidia-ctk --version`(1.20.2 아님), `rpm -q container-selinux`, `ls -Z /dev/nvidia*` | | |
| `docker.io` 차단 설정에서 로컬 vLLM 이미지의 `Pull=never` 기동 | 됨 / 안 됨 / 미시험 | |

---

## 15. 수용 시험 체크리스트

운영 호스트에서 구축 완료 후(그리고 릴리스마다 핵심 항목) 수행한다. 각 항목의 결과(통과/실패, 일시, 담당자, 증빙 파일)를 점검표에 기록한다. "클라이언트"는 사용자 대역의 별도 PC 이다. 합격은 **전 항목 통과**이며, 예외는 승인 근거와 함께 기록한다.

**읽는 법**: 이 표의 명령은 프로파일 Q·게시 포트 6443 기준이다. 게시 포트를 바꿨다면 `6443` 을 그 번호로 읽고(5.7절, V-PORT), 프로파일 R(17절)이면 `systemctl --user`·`pps-as` 를 17.2절 표대로 바꿔 읽는다. 접근제어가 걸린 호스트(Q-28)에서는 `--format '{{ }}'` 서식과 스크립트를 쓰지 않고 한 줄씩 손으로 치며, 그때는 같은 출력을 `grep` 으로 찾는 대안을 각 항목에 적었다(2.12절). 15.6절은 이번 개정에서 신설한 시험(법제처·LLM·포트 변경·프로파일 R·Podman 4.9.4)이다.

### 15.1 설치·반입

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-01 | 호스트 사전 점검 | 2.9절 `pps-preflight.sh`(또는 2.12절 손으로 치는 목록), 기록표 작성 | FAIL 0, 게시 포트(기본 6443) 미사용 확인, cgroup 버전·프로파일 판정(Q/R)이 14.2절 표에 기록됨 | CON-04, ADR-14, ADR-15 |
| AT-02 | 게시 포트(기본 6443) 단독 점유와 기존 서비스 무영향 | 구축 전후 `ss -ltn` 목록 비교(2.6절 기준선). 프로파일 R 은 `ss` 에 리슨이 안 보일 수 있어 `podman ps` PORTS 열과 방화벽 NAT 규칙도 비교한다 [확인 필요, 17.11절] | 새로 생긴 리슨(또는 게시)이 게시 포트 하나(Q 는 `rootlessport`), 기존 포트 변화 없음 | CON-03, CON-04 |
| AT-03 | Quadlet 해석(프로파일 Q·형태 A) | 8.9절 dryrun. Podman 4.9.4 이면 8.10절 표기로 | 오류·**`unsupported key` 0**, 유닛 전부 생성(네트워크 3, 볼륨 1~2, 컨테이너 4~5), 대응표의 인자가 모두 확인. 프로파일 R 의 형태 B·C 는 `systemd-analyze verify` 통과로 대신하고 AT-53 으로 이어진다 | NFR-C-03 |
| AT-04 | 반입 검증 | 10.4~10.5절. **파일 지문 목록 대조**(10.5절)와 vLLM·모델 패키지(10.2절, 10.8절) 포함 | 서명·체크섬 통과, 이미지 ID 일치, 지문 목록 대조 차이 0, 다이제스트 일치 여부 기록 | NFR-S-06, CON-05, CON-07 |
| AT-05 | 외부 레지스트리 차단 | `podman pull docker.io/library/alpine:latest`. **시스템 정책 파일을 바꾸지 않는 호스트(프로파일 R, 10.6절)** 에서는 이 시험 대신 "우리 서비스의 절차에 `pull` 이 없고 모든 기동이 `--pull=never`(`Pull=never`)" 임을 서비스 파일·저널로 확인 | 실패(정책 거부/차단). 실패 시점 외부 연결 시도 없음. 검증된 tar 의 `podman load` 는 성공. 이미지 이름이 `docker.io` 인 `pps-llm` 이 `Pull=never` 로 로컬 이미지에서 기동(AT-57) | CON-01, NFR-S-06 |
| AT-06 | 전체 기동과 순서 | 8.9절 기동 시험(워커 포함, `pps-egress` 에 `pps-worker` 만 붙었는지 확인) | 컨테이너 4개(`db`·`web`·`worker`·`proxy`) healthy, 시작 시각 `db < web`·`worker < proxy`, 3분 이내. 배치 a 의 `pps-llm` 은 모델 적재가 끝나는 대로 healthy(수 분, 이 3분에 넣지 않는다). **4.9.4 는 컨테이너 시작 순서만 보장**한다(8.10절) | NFR-O-01 |
| AT-32 | 컨테이너 보안 설정 | `podman info`(Q: rootless true, R: rootless false), 컨테이너마다 `podman inspect <이름>` 전체 출력에서 `CapDrop`·`ReadonlyRootfs`·`User`·`SecurityOpt` 줄을 찾는다(서식 `--format '{{.HostConfig.CapDrop}} {{.HostConfig.ReadonlyRootfs}} {{.Config.User}} {{.HostConfig.SecurityOpt}}'` 는 스크립트가 허용된 호스트에서만) | Q 는 rootless, **R 은 아래 모두 필수**(17.10절): `ALL` 드롭, 읽기 전용(`pps-llm` 제외), 비루트 UID(10001/999; `pps-llm` 은 이미지 기본), `no-new-privileges`, `--privileged`·호스트 네임스페이스·소켓 마운트 없음 | NFR-S-05, CON-02, ADR-15 |
| AT-33 | 시크릿 비노출 | `podman inspect pps-web` 의 `Env` 부분을 눈으로(또는 `--format '{{.Config.Env}}'`), `podman exec pps-web env`, 이미지 `podman history --no-trunc`. `pps-worker`·`pps-llm` 은 AT-42·AT-56 | 비밀 값이 환경 변수·이미지 레이어·유닛 파일에 없음. 시크릿은 `/run/secrets/*`(0400). `pps-web` 에 `LAW_API_*`·`LLM_*`·`pps_law_oc` 가 없다 | NFR-S-05, NFR-S-09 |

### 15.2 6443 접속·TLS·헤더

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-07 | 6443 접속 | 클라이언트 `curl --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/` 와 브라우저 | 200, 대시보드 표시, 자물쇠 정상 | CON-03, NFR-S-01 |
| AT-08 | TLS 버전 | `openssl s_client -tls1_2`/`-tls1_3` 성공, `-tls1_1`/`-tls1` 실패 | 1.2·1.3 만 허용 | NFR-S-01 |
| AT-09 | 인증서 | `openssl s_client -showcerts`, `openssl x509 -noout -ext subjectAltName` | 내부 CA 체인 검증 OK, SAN 에 접속 FQDN, 유효기간 정상 | NFR-S-01 |
| AT-10 | 평문 접근 | 클라이언트 `curl -i http://<호스트 FQDN>:6443/` | 301 → `https://…:6443/` 또는 오류. 평문 응답 본문 없음 | NFR-S-01 |
| AT-11 | OCSP 비활성 | `openssl s_client -connect … -status </dev/null` | "no response sent"(stapling 없음), 연결 지연 없음(1초 이내) | CON-01 |
| AT-12 | 게시 포트 단일 | 호스트 `ss -ltnp`(R 은 `podman ps` PORTS 열도), 가능하면 클라이언트에서 5432·8080·8081·8000·8443 접속. 8081(`pps-worker` 의 LawGateway)은 `pps-back` 안에서만 열린다(V-NET-14) | 이 서비스의 리슨(게시)은 게시 포트(기본 6443) 하나, 나머지 접속 불가 | CON-03, ADR-14 |
| AT-13 | 원 IP 보존 | 5.6절 | 접근 로그 `$remote_addr` 가 클라이언트 IP | NFR-S-04 |
| AT-14 | 보안 헤더 | `curl -sI --cacert … https://<호스트 FQDN>:6443/pps-industry/` 와 `/pps-industry/js/pdfjs/web/viewer.html` | 05 §4.1 의 값이 모든 응답에: CSP(일반 `frame-ancestors 'none'`, 뷰어 `'self'`), `X-Content-Type-Options: nosniff`, `X-Frame-Options`(일반 DENY, 뷰어 SAMEORIGIN), `Referrer-Policy`, `Permissions-Policy`, `Strict-Transport-Security`(시범 `max-age=300`), `Cache-Control` 이 **응답마다 하나**(HTML=no-store). `Server` 버전 없음 | NFR-S-03 |
| AT-15 | 쿠키 속성 | 로그인 응답의 `Set-Cookie` | `Secure; HttpOnly; SameSite=…` | NFR-S-02 |
| AT-16 | 정보 비노출 | 없는 경로 404, `/robots.txt`, 잘못된 요청 | 서버 이름·버전·스택 트레이스 없음, 오류 화면에 요청 번호, 입력 오류는 400(502 아님) | NFR-S-03 |
| AT-37 | 정적 자원·pdf.js | 브라우저에서 글꼴 로드, 법령 별표 PDF 열기, 콘솔 CSP 위반 확인 | 외부 요청 0건, 글꼴·pdf.js 정상, CSP 위반 0 | CON-01, FR-R-09 |

### 15.3 네트워크 격리

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-17 | `pps-back` 외부 경로 없음 | V-NET-03 | 외부 IP 접속 실패, default 경로 없음 | NFR-S-05 |
| AT-18 | 프록시에서 DB 접근 불가 | V-NET-02 | `pps-db` 해석 불가, 접속 불가 | NFR-S-05 |
| AT-19 | `pps-front` 아웃바운드 기본 거부 | 4.6절 검증 | 허용 목록 밖 접속 실패, 카운터 증가, 6443 은 정상 | NFR-S-05 |
| AT-20 | 비게시 포트 | V-NET-06, 호스트에서 `bash -c '</dev/tcp/127.0.0.1/5432'` | 5432·8080·8000 접속 불가 | CON-03 |

### 15.4 운영·장애 주입

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-21 | 재부팅 후 자동 기동 | 관리자가 `reboot`, **누구도 로그인하지 않음**(Q 는 linger, R 은 `multi-user.target`: 17.6절). 프로파일 R 의 확장은 AT-50 | 10분 이내 전체 healthy, 게시 포트(기본 6443) 응답 200 | NFR-O-01 |
| AT-22 | 장애 주입: 웹 프로세스 종료 | `podman kill pps-web` | 60초 이내 재기동·healthy, 프록시 요청 복구 | NFR-O-01 |
| AT-23 | 장애 주입: DB 정지·복구 | `systemctl --user stop pps-db`(R 은 `systemctl stop pps-db`) 후 시작. 4.9.4 의 재연결은 AT-54 | 정지 중 화면은 요청 번호가 있는 오류, 복구 후 재시작 없이(또는 자동) 정상, 정지에 `SIGKILL` 이 필요하지 않았다(`database system is shut down`, 8.4절) | NFR-O-01 |
| AT-25 | 헬스 실패 주입 | 임시로 `HealthCmd` 를 실패하게 한 시험 유닛 또는 앱의 헬스 실패 모드 | `HealthOnFailure=kill` 후 systemd 가 재시작 | NFR-O-01 |
| AT-26 | 시간 오차 영향 | 시험 호스트에서 시계 +10분(운영에서는 하지 않고 `chronyc tracking` 점검) | NTP 미동기 경보 발생(`pps-check.sh`), 인증서·세션 영향 기록 | NFR-O-06 |
| AT-24 | 임계 경보 | 임시 큰 파일로 `/srv` 사용률 80%/90% 유발(시험 후 삭제) | 경고·위급이 저널에 `pps-check` 태그로 기록 | NFR-O-06 |
| AT-34 | 로그·요청 번호 | 일부러 오류 화면을 만들고 요청 번호로 `request_id` 검색 | 접근 로그·앱 로그에서 같은 요청 추적, 재부팅 후에도 저널 보존 | NFR-O-03 |
| AT-35 | 성능 스모크 | 클라이언트 `ab -n 400 -c 20 -k https://…/pps-industry/` 등 주요 화면(업종 조회, 히스토리, 리포트) | p95 2초 이하(동시 20), 오류 0 | NFR-P-01 |
| AT-38 | 일일 배치 | 배치 1회 수동 실행 | 2시간 이내 완료, 컨테이너 재시작 없음, `pps-check` 경보 없음 | NFR-P-03 |
| AT-39 | 비노출 경로·메서드 제한 | 클라이언트 PC: `curl -s -o /dev/null -w '%{http_code}\n' --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/health/ready` 와 `/pps-industry/actuator/health`, `curl -X TRACE …/pps-industry/`, `curl -X DELETE …` | 앞의 둘 모두 404(컨테이너 안 `podman healthcheck run pps-web` 은 0), TRACE·DELETE 는 405 | NFR-S-03, 05 H-19 |
| AT-40 | 접근 로그 형식 | 로그인 화면을 쿼리 문자열을 붙여 1회 요청(`…/auth/login.do?x=test1234`) 뒤 `tail -n 1 /srv/pps/logs/proxy/access.log` | 한 줄 JSON(`time`, `request_id`, `method`, `path`, `status`, `request_time`), **`test1234` 문자열이 로그에 없음**, `request_id` 가 응답 헤더 `X-Request-Id` 와 같음은 앱과 합의 후 확인 [확인 필요] | NFR-S-04, 05 §8.1 |
| AT-41 | 모니터 상태 파일 | 호스트에서 `cat /srv/pps/logs/monitor/status.json`, `podman exec pps-web ls -l /var/log/pps-monitor`, `podman exec pps-web touch /var/log/pps-monitor/x` | 상태 파일이 1분 안의 시각, 컨테이너에서 읽기만 가능(쓰기 거부) | NFR-O-06, 05 §8.2 |

### 15.5 백업·복구·릴리스

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-27 | 백업 실행 | `systemctl --user start pps-backup.service`, 타이머 `list-timers` | 덤프·globals·counts·config·law 사본 생성, 체크섬 OK, 보존 정리 동작, 호스트 밖 복사 | NFR-O-02 |
| AT-28 | 복구 훈련 | 11.5.3~11.5.4절을 임시 호스트/컨테이너 세트에서 | 건수 일치, 화면 정상, 소요 시간 기록(RTO 4시간 이내, RPO 24시간) | NFR-O-02 |
| AT-29 | 인증서 교체 무중단 | 6.7절 수행 중 클라이언트에서 `while true; do curl -s -o /dev/null -w '%{http_code}\n' …; sleep 0.5; done` | 실패 0, 새 일련번호 확인 | NFR-O-05 |
| AT-30 | 업그레이드·롤백 | 새 태그 적용 → 직전 태그로 롤백(11.6절). 매번 **반영 확인 세 줄**(17.8절)과 업무 시간 밖 수행. R 은 AT-51 | 롤백 15분 이내, 롤백 후 AT-07 통과, 세 줄이 직전 태그 값 | NFR-O-04 |
| AT-31 | 반입 위변조 거부 | 패키지 tar 1바이트 변경 또는 `SHA256SUMS.asc` 삭제 후 `pps-import-release.sh` | 실패로 중단, `rejected/` 기록, 이미지 적재 없음 | NFR-S-06, FR-J-01 |
| AT-36 | 오프라인 점검 | 호스트의 외부 경로를 앞단에서 차단한 상태(허용 목록의 법제처·LLM 항목 포함)로 전체 재기동·접속·배치 실행(`LAW_API_MODE=import`, `LLM_ENABLED=false` 구성 포함), `ss -tn state syn-sent`·방화벽 drop 카운터 관찰. 허용 목록을 열어 둔 상태의 시험은 15.6절 | 기능 정상(법제처·LLM 은 폴백), **허용 목록 밖** 연결 시도 0, 외부 차단 중에도 컨테이너 재시작 없음 | CON-01, NFR-O-05, NFR-S-09 |

### 15.6 외부 연동·포트 변경·프로파일 R·Podman 4.9.4 시험 (신설)

이번 개정(법제처 직접 조회, vLLM, `pps-egress`, 게시 포트 변경, 프로파일 R, Podman 4.9.4 표기)에서 추가되는 시험이다. 외부 호출 시험은 **승인된 허용 대상**(법제처 Open API 주소, LLM 호스트)에만 하고, 호출 횟수는 최소로 한다(요청 빈도 제한·서버 IP 등록 같은 법제처 쪽 조건은 공개 문서에 없어 확인하지 못했다: Q-26 [확인 필요]). 방화벽 허용 목록의 변경이 필요한 시험은 요청서 + 승인 뒤 담당자가 입력한다(4.6절, L-13). **OC 인증값과 LLM 키는 시험 기록·화면 캡처·보고서에 옮기지 않는다.**

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-42 | 법제처 직접 조회 성공과 OC 비노출 | 앱의 '연결 시험'(`EXT_CONNECTION_TEST`, 04 §7.1)과 법령 목록·본문 1건 조회(`LAW_API_MODE=hybrid`). 비노출: `podman exec pps-worker sh -c 'grep -rlF -f /run/secrets/pps_law_oc /var/log/pps /tmp'`(일치한 **파일 이름만** 나온다), 환경 파일·서비스 파일·`podman inspect pps-worker`·이미지 레이어에서 OC 값 검색 | 조회 성공, `external_call_log` 에 성공 기록, 호출 대상은 허용 목록의 법제처 주소뿐. **OC 값이 로그·응답·화면·환경 파일·`inspect` 어디에도 없다**(검색 결과 파일 0개). 연결 시험이 감사 이벤트로 남는다 | FR-J-06, FR-J-02, NFR-S-09, ADR-04, ADR-16 |
| AT-43 | 법제처 불통 폴백 | 시험 호스트(또는 승인된 점검 창)에서 허용 목록의 법제처 항목을 빼거나 `LAW_API_PROXY_URL` 을 막힌 곳으로 둔 뒤 조회. 이어서 `LAW_API_MODE=import` 로 전환(`LAW_MODE_CHANGE`) | 앱이 `degraded` 로 알리고 캐시·반입분으로 응답한다. **컨테이너 재시작이 없다**(`pps-worker` 헬스 healthy, `NRestarts` 불변). `external_call_log` 에 실패·차단 사유(`EXT_CALL_BLOCKED`), 복구 뒤 자동 정상. `import` 에서는 외부 연결 시도 0 | FR-J-06, FR-J-02, NFR-S-09, CON-01 |
| AT-44 | 신뢰 번들·TLS 검증 | `podman exec pps-worker ls -l /etc/pps/trust/ca-bundle.pem`(0644), `podman exec pps-worker touch /etc/pps/trust/x`(`:ro` 라 거부), 번들 인증서 장수 `podman exec pps-worker grep -c 'BEGIN CERTIFICATE' /etc/pps/trust/ca-bundle.pem`, 호스트 `ls /srv/pps/certs/trust`(개인키 없음). 번들 변경 후 워커 재시작 + 연결 시험(11.8절). 음성 시험(시험 호스트만): 내부 CA 를 뺀 임시 번들로 연결 시험 | 번들은 **시스템 공개 CA + 내부 CA + 정부 CA 의 합본**(내부 CA 한 장이 아니다, P-13)이고 개인키가 같은 폴더에 없다. TLS 검증이 켜진 채 법제처·LLM 연결 성공. 번들이 틀리면 연결 시험이 사유와 함께 **실패**한다(조용한 성공 없음) | NFR-S-09, FR-A-05, NFR-S-01 |
| AT-45 | LLM 연결 시험 | 앱의 LLM 프로필 '연결 시험'. 같은 순서로 직접: 헬스 → `/v1/models` → 1토큰 생성(11.2절, 04 §7.1). 배치 a 는 `podman exec pps-worker curl -fsS --max-time 5 http://pps-llm:8000/health`(V-NET-07), 배치 b 는 허용 목록의 LLM 호스트 | `/health` 응답 → `/v1/models` 에 `LLM_MODEL` 이름 → 1토큰 응답이 `LLM_TIMEOUT_MS` 안. 키가 필요한 서버에서 **키 없는 요청은 거부**. 로그에 키가 없다. 소요 시간 기록 | ADR-05, FR-A-05, NFR-S-09 |
| AT-46 | LLM 불통 폴백 | `LLM_ENABLED=false` 로 두거나 `pps-llm` 을 정지(또는 허용 목록에서 LLM 항목 제거) 뒤 분석 1회 | **규칙층만의 결과**로 진행(요약 문장은 템플릿, ADR-10), `degraded` 표시, 컨테이너 재시작 없음, 복구 뒤 자동 정상. 변경이 `EXT_PROFILE_CHANGE` 로 감사된다 | ADR-05, ADR-10, NFR-S-09 |
| AT-47 | `pps-llm` GPU 인식과 기동 시 외부 연결 없음(배치 a) | 호스트 `nvidia-smi -L`, 컨테이너 안 GPU 인식(`podman exec pps-llm nvidia-smi -L` 또는 기동 로그), 기동·모델 적재 중 `ss -tn state syn-sent`·방화벽 drop 카운터, `/health`→`/v1/models`, 호스트 포트 게시 여부(V-NET-06) | GPU 가 컨테이너에서 보인다. 모델 적재가 끝나고 healthy. **외부 연결 시도 0**(`HF_HUB_OFFLINE`·`VLLM_NO_USAGE_STATS` 가 지켜진다). 8000 은 호스트에 게시되지 않음. SELinux AVC 가 없거나 승인된 완화만 있다 | ADR-05, CON-01, NFR-S-09 |
| AT-48 | 게시 포트 변경 리허설 | **테스트 호스트(또는 승인된 점검 창)** 에서 5.7절 순서 전체와 V-PORT-01~10, 롤백까지(T-37) | V-PORT-01~10 통과. 이미지 이름·다이제스트 **불변**(V-PORT-08). 옛 포트 문자열 잔존 0(V-PORT-06). 롤백 뒤 AT-07 통과. 소요 시간 기록 | NFR-O-07, ADR-14, CON-03 |
| AT-49 | `pps-egress` 단일 출구 | V-NET-12(웹에 `pps-egress` 인터페이스가 없고 외부 접속 실패), V-NET-13(웹→`pps-worker:8081` 성공, 프록시는 `pps-worker` 해석 불가), V-NET-14(8081 호스트 미게시), V-NET-11(워커의 허용 대상 연결과 목록 밖 거부), `podman network inspect pps-egress` 의 연결 컨테이너 | `pps-egress` 에 붙은 컨테이너는 `pps-worker` 하나. 웹·프록시·DB 에는 외부 경로가 없다. 허용 목록 밖 접속은 실패하고 drop 카운터가 올라간다 | ADR-16, NFR-S-09, FR-J-06 |
| AT-50 | 프로파일 R 부팅·정지 예산·세 줄 | 재부팅(승인 창, 누구도 로그인하지 않음) 뒤 10분 이내 기동 확인 → 17.8절 세 줄. 전체 정지 시간을 재고 `journalctl -u pps-db` 에서 `database system is shut down` 확인(17.6절). 형태 B 는 `podman kill pps-web` 뒤 `Restart=always` 로 재기동되는지, 형태 C 는 `active (exited)` 한계를 기록 | 10분 이내 전체 기동, `systemctl is-enabled` 가 `enabled`. 정지는 17.6절 예산 이내이고 `SIGKILL` 없이 종료. 세 줄 통과. 형태 B 는 컨테이너 종료를 systemd 가 알고 재시작한다 | NFR-O-01, ADR-15 |
| AT-51 | 프로파일 R 롤백 | 17.9절 순서로 직전 태그로 롤백 → 17.8절 세 줄 → AT-07 → 다시 새 태그 적용(업무 시간 밖) | 15분 이내, 세 줄이 직전 태그 값, 롤백 앞뒤로 다른 서비스 변동 없음(AT-55) | NFR-O-04, ADR-15 |
| AT-52 | cgroup 한도 반영 | `podman stats --no-stream` 의 메모리 한도 칸을 8절 값(`pps-db` 8g, `pps-web` 4g, `pps-worker` 6g, `pps-proxy` 512m)과 비교. `podman info` 의 `cgroupVersion` 기록. 프로파일 Q 는 기동 저널에 `Resource limits are not supported and ignored on cgroups V1 rootless systems` 가 있는지 검색(T-24) | 한도가 값대로 적용된다. **cgroup v1 + rootless(Q) 에서 위 경고가 보이면 불합격**이며 프로파일 R 로 간다(ADR-15) | NFR-C-03, NFR-S-05, ADR-15 |
| AT-53 | dryrun `unsupported key` 0건 | 8.9절 dryrun 출력에서 `unsupported key` 검색(`grep -ci`), 생성된 서비스에서 `--sdnotify` 가 어떻게 들어갔는지 확인(8.10절). Podman 4.9.4·5.4 호스트가 대상. 프로파일 R 의 형태 B·C 는 `systemd-analyze verify` | 0건, 유닛 전부 생성. `Notify=healthy` 가 무시된 호스트에서는 8.10절 (a)(b)(c) 중 채택한 대응이 점검표에 기록됨. 패치 뒤에도 0건(11.6절) | NFR-C-03, ADR-15 |
| AT-54 | DB 재시작 시 웹·워커 재연결 | `systemctl restart pps-db`(Q 는 `--user`) 동안과 직후에 웹 화면·워커 로그 확인. 4.9.4 에서 웹이 DB 보다 먼저 시작되는 상황(부팅 직후)도 포함 | DB 정지 중 화면은 요청 번호가 있는 오류, 복구 뒤 **웹·워커 재시작 없이** 정상. 헬스가 DB 순간 불통에 컨테이너를 죽이지 않는다(`NRestarts` 가 반복 증가하지 않음, 11.2절) | NFR-O-01, FR-A-05 |
| AT-55 | 공유 rootful 저장소 영향 없음(프로파일 R) | 구축·업그레이드·정리의 전/후 스냅샷을 `diff`(17.7절), 라벨 전/후 `ls -dZ`(17.3절) | **`pps-` 가 아닌 대상**(다른 서비스의 컨테이너·이미지·네트워크·볼륨·리슨 포트·경로 라벨)의 변화 0. 서브넷·이름 충돌 0 | CON-04, ADR-15 |
| AT-56 | 시크릿 노출 점검(`pps-llm`·`pps-worker`) | `podman inspect pps-llm` 전체 출력에서 `VLLM_API_KEY` 가 값으로 보이는지, `podman exec pps-llm env`, 호스트·컨테이너의 프로세스 명령줄(`--api-key` 없음), 유닛·환경 파일·이미지·로그에서 `pps_llm_key`·OC 검색 | 키·OC 가 **명령줄 인자·환경 파일·유닛 파일·이미지 레이어·로그에 없다**. `type=env` 시크릿의 노출 범위(컨테이너 안 `env`, `podman inspect`)를 기록하고 보안 담당이 승인한다(9.5절) [확인 필요] | NFR-S-05, NFR-S-09 |
| AT-57 | `docker.io` 차단 하의 `pps-llm` 로컬 기동(배치 a) | `docker.io` 로의 접속·`registries.conf` 가 막힌 상태에서 `podman load` 로 적재한 `docker.io/vllm/vllm-openai:v<버전>` 을 `Pull=never` 로 기동(10.6절 [확인 필요]) | 기동 성공, 외부 접속 시도 0. 안 되면 10.6절의 `podman tag` 대체 이름으로 기동하고 사유·이미지 ID 대조를 기록 | CON-01, CON-05, ADR-05 |

총 57개(요청 25개 이상, 종전 41개 + 15.6절 16개). 실패 항목은 12절 문제 해결표를 먼저 본다.

---

## 16. 추적 표

이 문서가 충족하는 요구사항과 해당 절이다. (ID 는 [00 문서 7절](00_설계_전제_결정사항.md) 목록 기준. 이번 개정으로 00 의 합계는 FR 44 · NFR 25 · CON 7 = 76 이고, 이 문서가 새로 다루는 ID 는 NFR-S-09·NFR-O-07·CON-07 이다((신설) 표시). "일부"는 이 문서가 배포·운영 측면만 담당하고 나머지는 다른 문서가 담당한다는 뜻이다.)

| 요구사항 ID | 충족 내용 | 절 |
|---|---|---|
| CON-01 | 인터넷 직접 접속 없음. **런타임 외부 호출은 승인된 허용 목록(법제처 API 경로, LLM 호스트)만 허용하고 그 밖은 0**. 외부 의존 표, 레지스트리 차단, OCSP 비활성, 내부 NTP, `pps-egress` 허용 목록 | 0, 2.8, 2.11, 4.6, 4.7, 6.6, 7.3, 10.6, AT-05·11·36·43·47·49 |
| CON-02 | Podman 컨테이너. **기본 rootless(프로파일 Q, `ppsrun`), 호스트 정책상 필요하면 rootful systemd 서비스(프로파일 R, ADR-15)**. 어느 쪽이든 컨테이너 안은 비루트 | 2.1, 3, 8, 17, AT-32·50·52·55 |
| CON-03 | 호스트 게시 포트 **단일(기본 6443, 변경은 5.7절 절차)**, 프록시 한 곳, 비게시 포트(8081 포함) 시험 | 1, 5, 5.7, 17.11, V-NET-06·14, V-PORT-01~10, AT-02·12·20·48 |
| CON-04 | 게시 포트 충돌 점검, 기존 서비스 기준선, 방화벽 규칙 무변경 확인, 자원 한도, 프로파일 R 의 공유 저장소 규칙(전/후 비교) | 2.6, 5.2, 8, 17.7, AT-01·02·55 |
| CON-05 | 이미지·패키지 반입 절차, 서명·체크섬 검증, 파일 지문 목록 대조, vLLM 공식 이미지·모델 가중치 패키지, 보관 | 10, 10.8, AT-04·31·57 |
| CON-07 | **(신설)** 인수물 통제(일부: 악성코드·SAST·SCA·비밀·외부 호출 검사 자체는 10 문서): 인수한 소스·산출물은 반입 절차를 거치고, 이미지는 `--no-cache` 로 빌드해 파일 지문 목록·공급망 점검(해시 고정, 오타 패키지 점검)을 통과한 것만 적재 | 7.4, 10.2, 10.5, 17.8, AT-04·31 |
| NFR-S-01 | TLS 1.2+, 게시 포트(기본 6443) 단일, CSR·교체 절차, 포트 변경 시 인증서 무관(SAN 은 이름만) | 5, 5.7, 6, AT-07~11·44 |
| NFR-S-02 | `X-Forwarded-Proto` 전달, Secure 쿠키 시험, 세션 키 시크릿(일부) | 6.5, 7.5, 9, AT-15 |
| NFR-S-03 | 프록시 보안 응답 헤더·CSP·Cache-Control·비노출 경로·메서드 제한 | 7.5, AT-14·16·39 |
| NFR-S-04 | 원 IP 보존, 접근 로그 보존·회전, 감사 HMAC 키 시크릿(일부) | 5.6, 9, 11.3, AT-13·40 |
| NFR-S-05 | rootless(프로파일 R 은 비루트 USER·cap-drop·no-new-privileges 필수), read-only, podman secret, 네트워크 격리 | 4, 8, 9, 17.10, AT-17~19·32·33·56 |
| NFR-S-06 | 서명·SBOM·취약점 검사 후 반입, 정책 차단 | 10, AT-04·05·31 |
| NFR-S-09 | **(신설)** 외부 호출 통제(일부: 호출 감사 `external_call_log`·시간/크기 상한·차단 스위치 로직은 04·06): 외부 호출은 `pps-worker` 어댑터 한 곳(`pps-egress`)으로만, 허용 목록(주소:포트), TLS 검증(신뢰 번들), OC·LLM 키는 podman secret | 4, 4.6, 4.7, 6.8, 7.3, 8.6, 9, 11.2, 11.8, AT-42~47·49·56 |
| NFR-O-01 | systemd 자동 기동·재시작·헬스체크(프로파일 R 의 부팅·정지 예산, 4.9.4 의 DB 재연결 포함) | 8, 8.10, 11.1~11.2, 17.6, AT-06·21~25·50·54 |
| NFR-O-02 | 일 1회 백업, 복구 절차·훈련, RPO/RTO 검증 | 11.5, AT-27·28 |
| NFR-O-03 | journald·프록시 접근 로그·요청 번호 | 3.2, 11.3, AT-34 |
| NFR-O-04 | 롤백 15분 이내 절차와 시간 예산(프로파일 R 은 17.9절) | 10.7, 11.6, 17.9, AT-30·51 |
| NFR-O-05 | 오프라인 설치·업그레이드(인터넷 의존 0). 런타임 외부 호출은 CON-01 허용 목록만 | 7.3, 10, 11.6, AT-29·36·43 |
| NFR-O-06 | 디스크·메모리 임계 경보 | 11.4, 11.7, AT-24·26·41 |
| NFR-O-07 | **(신설)** 게시 포트 변경 가능성: 변경 지점 한 목록, 이미지 재빌드 없음, 순서·점검·롤백, 프로파일 R 의 차이 | 5.1, 5.7, 8.7, 11.1, 17.11, AT-48 |
| NFR-C-03 | 운영 Podman 버전(4.9.4 포함)에서 해석되는 유닛(교집합 표기, `unsupported key` 0), dryrun, 호환 매트릭스 | 8.2, 8.9, 8.10, 13, 14, AT-03·52·53 |
| NFR-P-01 | 수용 시험의 성능 스모크(일부: 프록시 압축·캐시 포함) | 7.5, AT-35 |
| NFR-P-03 | 배치 2시간 완료 확인(일부: 컨테이너 자원·헬스 설정) | 8.6, AT-38 |
| NFR-M-01 | 설정 외부화(환경 파일·시크릿·릴리스 매니페스트), 운영 문서(일부) | 7.4, 9, 10.3, 11 |
| FR-J-01 | 반입 패키지 서명 공개키 시크릿, 검증 후 적재(일부: 서명 검증 앱 로직은 04) | 9.1, 10.5, AT-31 |
| FR-J-02 | 법령 데이터 적재·반입 이력·직접 조회 캐시(일부: 적재·캐시 로직은 04): 반입 경로(`/srv/pps/import`, `/srv/pps/law`)와 `pps-worker` 마운트·작업 볼륨, 폴백 반입 | 7.3, 8.6, 10.5, AT-42·43 |
| FR-A-05 | 시스템 설정의 외부 연동 프로필(일부: 화면·저장·연결 시험 로직은 02·04·06): 환경 키(`LAW_API_*`·`LLM_*`), 신뢰 번들, 시크릿(`pps_law_oc`·`pps_llm_key`), 변경 절차 | 6.8, 7.3, 9, 11.2, 11.8, AT-44·45 |
| FR-J-06 | 법제처 Open API 직접 조회 경로(일부: `LawGateway` 로직·캐시·모드 전환은 04): `pps-worker` 만 붙는 `pps-egress`, 호스트 방화벽 허용 목록, 신뢰 번들, OC 시크릿, `pps-web` 의 내부 호출 `LAW_GATEWAY_URL`(8081 은 비게시) | 4, 4.6, 4.7, 6.8, 8.6, 9, AT-42·43·44·49 |
| FR-R-09 | pdf.js 번들·CSP 지원(일부: 화면 동작은 02·08) | 7.3, 7.5, AT-37 |
| FR-R-11, FR-I-04, FR-H-02, FR-L-02, FR-X-01 | 엑셀 즉석 생성용 프록시 읽기 제한 시간·버퍼링 해제(일부) | 7.5 |

### 16.1 결정(ADR)과 이 문서의 절

| 결정 | 이 문서에서의 반영 | 절 |
|---|---|---|
| ADR-01 (프로파일 Q 기본, R 병기) | 컨테이너를 Quadlet 유닛으로 관리하고 유닛 키는 4.9.4 도 해석하는 교집합 표기로 쓴다. R 은 17절 | 8, 8.10, 17 |
| ADR-02 (단일 서버, 게시 포트 하나) | 호스트 게시는 `pps-proxy` 한 곳, 나머지는 내부 네트워크 | 1, 4, 5, 8.7 |
| ADR-04 (법제처 직접 조회 기본) | `pps-worker` 만 붙는 `pps-egress`, 허용 목록, 신뢰 번들, OC 시크릿, 폴백(반입) 경로 | 4.6, 4.7, 6.8, 8.6, 9, 10.5 |
| ADR-05 (vLLM + 연결 프로필) | `pps-llm`(배치 a: CDI·`ShmSize`·키 시크릿·오프라인 환경 변수), 배치 b 는 유닛 없이 허용 목록만 | 2.10, 8.8, 9, 10.8 |
| ADR-07 (경로 S: 인수 스택 유지, Tomcat 9 웹 이미지) | `pps-web` 이미지의 쓰기 경로(`Tmpfs`), `LAW_GATEWAY_URL` | 7.4, 8.5 |
| ADR-13 (경로 S 잠정 기본) | 인수 소스로 자체 이미지 4종을 빌드·반입·지문 목록 대조(이식 판단과 보안 점검은 10 문서) | 7.4, 10.2, 10.5 |
| ADR-14 (게시 포트 기본 6443, 변경 가능) | 변경 지점 한 목록, 점유 점검, V-PORT-01~10, 프로파일 R 의 차이 | 2.6, 5.1, 5.7, 8.7, 17.11 |
| ADR-15 (배포 프로파일 Q·R) | 판정 표, 서비스 템플릿(형태 B·C), 경로·라벨, 공유 저장소 규칙, 보안 주의, 롤백 | 2.1, 2.12, 14, 17 |
| ADR-16 (외부 호출은 `pps-worker` 한 곳) | `pps-egress` 는 워커만, 웹·프록시·DB 는 붙지 않는다(V-NET-11~14) | 4, 4.7, 8.5~8.7, AT-49 |

---

## 17. 배포 프로파일 R: rootful systemd + `podman run` (ADR-15)

> 이 절은 **프로파일 R** 의 부록이다. 3~11절은 프로파일 Q(rootless Quadlet)로 적었고, R 에서 **달라지는 점만** 여기에 모았다. R 에서도 컨테이너(`pps-db`·`pps-web`·`pps-worker`·`pps-proxy`, 선택 `pps-llm`), 네트워크 3개(`pps-front`·`pps-back`·`pps-egress`), 이미지 이름, 데이터 경로(`/srv/pps`), 환경 파일, 시크릿 이름, 게시 포트(기본 6443 → 컨테이너 8443), 헬스 명령, 자원 한도 값은 같다. 다른 것은 **유닛의 형태와 권한 모델**이다.
>
> **근거의 등급**: 형태 B 의 모양은 Podman 4.9.4 의 Quadlet 이 만드는 서비스를 소스에서 읽은 것이다 [확인: R-1 §3.2, §6.2]. 형태 C·공유 저장소·명령 제한에 대한 규칙은 인접 폐쇄망 운영 기록이다 [인접 기록: 이 프로젝트 서버와 같은지 미확인(Q-28), R-3]. **이 절의 서비스 파일은 어느 것도 대상 서버에서 기동해 본 적이 없다.** 15.6절 AT-50 으로 확정한다.

### 17.1 언제 쓰는가

판정은 2.1절·2.12절의 점검 결과로 하고 14.2절 표에 기록한다(ADR-15, P-10).

| 점검 결과 | 프로파일 | 근거 |
|---|---|---|
| cgroup v2(`cgroup2fs`), `sudo`·`ppsrun` 사용 가능, Quadlet 생성기 존재 | **Q**(기본) | ADR-01 |
| cgroup v1(`tmpfs`, RHEL 8 기본) | **R** | rootless 에서 4.9.4 는 자원 한도를 경고만 남기고 버린다(T-24). 4.9.4 man 은 Quadlet 이 cgroup v2 를 요구한다고 적는다 [확인: R-1 §3.3, §4.2] |
| `sudo` 금지, root 직접 로그인만 허용 [인접 기록, Q-28] | **R** | `pps-as` 래퍼(3.4절)가 `sudo -u` 를 부른다 |
| `user.max_user_namespaces` 가 0 | **R** | rootless 불가(2.1절) |
| Quadlet 생성기가 없다(HC-06) | **R**(형태 B) | 8절 유닛을 쓸 수 없다 |
| `pps-llm`(GPU)을 같은 호스트에서 쓰고 cgroup v1 | **R** [추정] | rootless + cgroup v1 의 자원 한도·GPU 제약(8.8절, R-1 §5.4) |

한 호스트에서 **프로파일을 섞지 않는다.** rootless 와 rootful 은 저장소·네트워크가 서로 보이지 않아(같은 이름의 `pps-back` 이 둘 생긴다) 컨테이너끼리 통신하지 못한다. 예외는 `pps-llm` 을 다른 호스트에 두는 배치 b 이며, 호스트가 달라 프로파일과 무관하다.

R 의 유닛 형태 후보(R-1 §6.1, ADR-15 가 이 절에 맡긴 비교)는 다음과 같다. R-1 의 권고 시험 순서는 A → B → C 이다.

| 형태 | 모양 | 장점 | 단점·주의 | 이 문서의 위치 |
|---|---|---|---|---|
| **A. rootful Quadlet** | `/etc/containers/systemd/*.container` + `systemctl daemon-reload`. 8절 유닛을 거의 그대로 | 생성기가 서비스·의존·네트워크·볼륨을 만든다. "파일 배치 + `daemon-reload`" 만 필요해 접근제어 환경에도 맞는다 | rootful 에서 `UserNS=keep-id` 는 뜻이 다르므로 지우고 `User=`·`Group=` 만 남긴다. **cgroup v1 에서 실제로 기동되는지는 [확인 필요]**(man 은 v2 를 요구, Oracle Linux 문서는 root 는 된다고 안내 [확인: R-1 §6.1]) | 시험 후보. 동작이 확인되면 8절 유닛에서 `UserNS=` 를 지운 사본을 쓰고, dryrun 은 8.9절 명령에서 `--user` 만 뺀다(`/etc/containers/systemd/` 가 검색 경로) |
| **B. `podman run` 서비스(Quadlet 모양 모방)** | `Type=notify`, `NotifyAccess=all`, `--sdnotify=conmon`, `-d --replace --rm --cgroups=split`, `Delegate=yes`, `KillMode=mixed`, `Restart=always` | systemd 가 컨테이너 종료를 알고 재시작한다. 업스트림이 권하는 구조(Quadlet 이 만드는 것과 같다) | 유닛을 손으로 유지한다. `--cgroups=split` 의 cgroup v1 동작은 **[확인 필요]** | **기본 템플릿(17.5절)** |
| **C. `podman run` 서비스(인접 관행)** | `Type=oneshot`, `RemainAfterExit=yes`, `podman run -d --replace --pull=never --restart unless-stopped …`, `ExecStop=podman stop -t <초>` | 운영자에게 익숙하고 cgroup v1 에서도 동작한다 [인접 기록] | systemd 가 컨테이너 상태를 모른다(`active (exited)` 인데 컨테이너는 죽어 있을 수 있다). 4.9.4 man 은 systemd 서비스에서 `--restart` 를 쓰지 말라고 안내한다. `podman-restart.service` 와 겹칠 수 있다(2.1절) | **호환 안내(17.5절 끝)** |
| D. `podman generate systemd` | `Type=forking`, `PIDFile`, `KillMode=none` | 오래된 방식 | 4.7.0 부터 deprecated(4.9.4 man 첫머리 `[DEPRECATED]`) | 쓰지 않는다 |

### 17.2 Q 와 R 의 차이표

| 항목 | 프로파일 Q (rootless Quadlet) | 프로파일 R (rootful systemd) |
|---|---|---|
| 서비스 계정 | `ppsrun`(로그인 셸 필요, linger) | **계정 없음.** root 서비스. 컨테이너 안은 비권한 `USER` 가 **필수**다(컨테이너 탈출 = 호스트 root, 17.10절) |
| 관리자 접근 | `pps-as`(`sudo -u ppsrun`, 3.4절) | root 직접 로그인 또는 허용된 방법. `sudo` 가 금지된 호스트에서도 같다 [인접 기록] |
| 유닛 위치 | `~ppsrun/.config/containers/systemd/*.container` | B·C: `/etc/systemd/system/pps-<이름>.service`. A: `/etc/containers/systemd/*.container` |
| 유닛 반영 | `systemctl --user daemon-reload` | `systemctl daemon-reload` |
| 네트워크·볼륨 생성 | `.network`·`.volume` 유닛이 만든다 | A: 같은 유닛. B·C: 생성 명령(17.4절) |
| 사용자 ID 매핑 | `UserNS=keep-id`: 호스트 `ppsrun` = 컨테이너 10001(P-03) | 매핑 없음. `--user 10001:10001`(DB 는 999)이고 **호스트 UID 가 곧 컨테이너 UID** 다. 호스트 쪽 소유자를 그 번호로 맞춘다(17.3절) |
| 저장소 | `~ppsrun/.local/share/containers`(우리 것만) | `/var/lib/containers/storage`(**같은 호스트의 다른 서비스와 공유**, 17.7절) |
| 시크릿 저장소 | `ppsrun` 의 podman 저장소 | root 의 podman 저장소. `podman secret create`·`ls` 를 root 로 실행(9절). 값은 보이지 않는다 |
| 자원 제한(cgroup v1) | **무시된다**(T-24) | 적용된다(커널이 지원할 때). `podman stats` 로 확인(AT-52) [확인: R-1 §4.2] |
| 기본 네트워크 방식 | slirp4netns + rootlessport(4.9) | 브리지 + 방화벽 DNAT(netavark 또는 CNI). `ss` 에 `rootlessport` 리슨이 보이지 않을 수 있다 [확인 필요, 5.4절] |
| `Internal` + CNI | 같은 제약(4.3절) | 같은 제약(4.3절) |
| 로그 | 사용자 저널(`journalctl --user -u`) | 시스템 저널(`journalctl -u`) 또는 `json-file`(크기 제한). 템플릿 기본은 `json-file` 10 MB × 5 [제안, 17.5절] |
| 부팅 자동 기동 | linger + `default.target` | `multi-user.target`(linger 불필요). 증거는 AT-21·AT-50 |
| 기동 순서 증거 | `systemctl --user show -p ActiveEnterTimestamp` | `systemctl show -p ActiveEnterTimestamp` |
| 보안 사고 범위 | `ppsrun` 권한 | 호스트 root. 비루트 USER·`--cap-drop ALL`·`no-new-privileges`·읽기 전용 루트 **필수** |
| 외부 호출 통제 방식 | 방식 A·B(4.6절). B 는 UID 기반이라 컨테이너를 구분하지 못한다 | 방식 R(출발지 대역 기반 `forward` 규칙)이 자연스럽다(4.6절) |

**명령 대응** (11절의 명령을 R 에서 쓸 때):

| 11절(Q)의 명령 | R 에서 |
|---|---|
| `pps-as podman …` | `podman …`(root). 목록 명령은 다른 서비스의 컨테이너도 보인다 → `--filter name=pps-` 를 붙인다 |
| `systemctl --user <동작> pps-<이름>` | `systemctl <동작> pps-<이름>` |
| `journalctl --user -u pps-<이름>` | `journalctl -u pps-<이름>`(저널 대신 `json-file` 이면 `podman logs pps-<이름>`) |
| `pps-ctl …` | `PPS_SC=systemctl pps-ctl …`(11.1절 래퍼가 `PPS_SC` 를 읽는다) |
| `loginctl enable-linger ppsrun` | 필요 없다 |
| `~/.config/containers/systemd/` 의 유닛 사본 | `/etc/systemd/system/pps-*.service` 의 사본(11.6절 롤백용 보관) |
| 3.3절의 `ppsrun` 소유 경로 | 17.3절 표 |

### 17.3 경로·소유자·SELinux 라벨 옵션

경로 구성은 3.3절과 같고 **소유자와 마운트 옵션이 다르다.** 프로파일 R 에는 UID 매핑이 없어(17.2절) 호스트 디렉터리의 소유자를 컨테이너 UID 로 직접 맞춘다. 번호만 있는 소유자(계정이 없는 UID)여도 된다.

| 경로 | 마운트하는 컨테이너 | 호스트 소유자:그룹 | 모드 | `-v` 옵션 | 비고 |
|---|---|---|---|---|---|
| `/srv/pps/pgdata` | `pps-db`(999) | `999:999` | 0700 | `:Z` | 전용 경로. 소유자를 미리 맞추면 `:U` 가 필요 없다(PostgreSQL 은 0700/0750 이 아니면 기동을 거부한다) |
| `/srv/pps/law` | `pps-worker` 쓰기, `pps-web` 읽기 | `10001:ppsops` | 2750 | worker `:z`, web `:ro,z` | 두 컨테이너가 쓰므로 공유 라벨 |
| `/srv/pps/import` (`inbox` 는 2770) | `pps-worker` | `10001:ppsops` | 2750 | `:Z` | 반입 담당(`ppsops`)이 `inbox` 에 파일을 넣는다 |
| `/srv/pps/logs/web`·`worker`·`proxy` | 각각 하나 | `10001:ppsops` | 2750 | `:Z` | 전용 경로 |
| `/srv/pps/logs/monitor` | `pps-web`(읽기만) | `root:ppsops` | 2755 | `:ro,z` | 점검 타이머(root)가 쓰고 컨테이너는 읽기만(05 §8.2) |
| `/srv/pps/app/proxy` | `pps-proxy` | `root:ppsops` | 0755(파일 0644) | `:ro,Z` | 설정 읽기 전용 |
| `/srv/pps/certs` | `pps-proxy` | `10001:10001` | 0700(개인키 0600) | `:ro,z` | **이 서비스 전용 인증서** 일 때. 아래 신뢰 폴더와 같은 트리라 `:Z` 를 쓰지 않는다(3.3절) |
| `/srv/pps/certs/trust` | `pps-worker` | `10001:10001` | 0700(번들 0644) | `:ro,z` | 신뢰 번들(6.8절). 폴더째 마운트 |
| `/srv/pps/models` | `pps-llm`(배치 a) | `root:ppsops` | 2750 | `:ro,z` | 모델 가중치는 읽기만(8.8절) |
| **공유 인증서 원본**(같은 호스트의 다른 서비스와 공유할 때, 6.5절) | `pps-proxy` | **바꾸지 않는다** | **바꾸지 않는다** | **`:ro` 만** | `:z`·`:Z`·`:U` 금지. 라벨·소유자가 바뀌면 원래 서비스가 파일을 못 읽는다(P-14, R-3 L-08·L-10 [인접 기록]). 컨테이너 UID 가 읽지 못하면 복사로 내려간다(6.5절) |

- **`:U` 는 전용 경로에만, 그것도 필요할 때만** 쓴다(R-3 L-10). `:U` 는 컨테이너 시작 때마다 대상 트리의 소유자를 바꾸므로 파일이 많은 경로(`pgdata`, `law`)는 시작이 느려지고, 공유 경로에 쓰면 사고가 난다. 인접 관행은 `:Z,U` 이지만 이 문서는 **소유자를 미리 맞추고 `:U` 를 생략하는 쪽을 기본**으로 둔다 [제안].
- `/srv/pps` 상위나 홈 디렉터리에 `:Z` 를 쓰지 않는다(3.3절). 공유 경로를 `:ro` 만으로 붙였는데 SELinux 가 막으면(AVC: `ausearch -m avc,user_avc -ts recent`, 5.3절) 라벨 접미사를 붙이지 말고 6.5절대로 복사로 내려가거나 호스트 담당자의 승인을 받는다.
- 경로를 만드는 명령(한 줄씩 손으로 칠 수 있다. 3.3절과 같은 디렉터리 목록이고 컨테이너가 쓰지 않는 곳은 `root:ppsops` 다):

```bash
# 실행 계정: root   프로파일 R 전용. ppsops 그룹은 2.3절·3.1절의 용도와 같다(없으면 만든다)
getent group ppsops >/dev/null || groupadd --system ppsops
install -d -o root  -g ppsops   -m 2750  /srv/pps /srv/pps/app /srv/pps/app/env /srv/pps/app/proxy /srv/pps/app/bin /srv/pps/models /srv/pps/logs /srv/pps/logs/backup
install -d -o root  -g ppsops   -m 2750  /srv/pps/backup /srv/pps/backup/db /srv/pps/backup/config /srv/pps/backup/images /srv/pps/backup/units
install -d -o root  -g ppsops   -m 2755  /srv/pps/logs/monitor
install -d -o 999   -g 999      -m 0700  /srv/pps/pgdata
install -d -o 10001 -g 10001    -m 0700  /srv/pps/certs /srv/pps/certs/new /srv/pps/certs/trust
install -d -o 10001 -g ppsops   -m 2750  /srv/pps/law /srv/pps/import /srv/pps/import/processed /srv/pps/import/rejected /srv/pps/logs/web /srv/pps/logs/worker /srv/pps/logs/proxy
install -d -o 10001 -g ppsops   -m 2770  /srv/pps/import/inbox
# 전/후 기록: 라벨을 바꾸는 옵션(:z :Z :U)을 처음 적용하는 날 앞뒤로 두 번 떠서 바뀐 곳이 우리 경로뿐인지 본다
ls -dZ /srv/pps /srv/pps/*
```

- **전/후 기록**: 서비스를 처음 기동하기 전과 후에 위 `ls -dZ` 출력을 `/srv/pps/backup/config/` 에 날짜와 함께 저장한다. 바뀐 줄이 우리 경로가 아니면 즉시 중단하고 되돌린다(12절 T-40).
- 컨테이너 UID 로 읽고 쓰는지는 **서비스를 올리기 전에** 한 번 시험한다: `podman run --rm --pull=never --user 10001:10001 -v /srv/pps/law:/t:z --entrypoint sh <worker 이미지> -c 'touch /t/.w && rm /t/.w'`. 이미지에 `sh` 가 없으면 `/bin/bash` 로 바꾼다.

### 17.4 네트워크·볼륨 생성 (형태 B·C)

형태 A(rootful Quadlet)는 4.2절·8.3절의 `.network`·`.volume` 유닛이 만든다. 형태 B·C 에서는 유닛이 없으므로 **구축 때 한 번** 아래를 친다(한 줄씩 손으로 쳐도 된다). 이미 있으면 넘어가므로 다시 쳐도 같은 결과다 [확인: R-1 §6.5, `podman network create --ignore` 는 4.4.0 노트].

```bash
# 실행 계정: root   서비스를 처음 올리기 전. 대역은 4.1절 표와 같은 예시다(사내 대역과 겹치면 바꾼다)
podman network create --ignore --subnet 10.89.60.0/24 --gateway 10.89.60.1 pps-front
podman network create --ignore --internal --subnet 10.89.61.0/24 pps-back
podman network create --ignore --subnet 10.89.62.0/24 --gateway 10.89.62.1 pps-egress
podman volume exists pps-worktmp || podman volume create pps-worktmp
podman volume exists pps-llmcache || podman volume create pps-llmcache       # pps-llm 을 쓸 때만
# 만든 값 확인(V-NET-09): pps-back 만 internal true, 대역이 4.1절과 같다
podman network inspect pps-front pps-back pps-egress | grep -Ei 'subnet|internal|gateway'
```

| 유닛 키 | 생성 명령 |
|---|---|
| `NetworkName=` | 마지막 인자(이름) |
| `Subnet=`, `Gateway=` | `--subnet`, `--gateway` |
| `Internal=true` | `--internal` |
| `VolumeName=` | `podman volume create <이름>` |

- **`--ignore` 는 이미 같은 이름이 있으면 아무것도 바꾸지 않고 넘어간다.** 대역이 다른 같은 이름이 있어도 통과하므로 생성 뒤 `inspect` 로 값을 반드시 본다(V-NET-09).
- 만들기 전에 `podman network ls` 와 `ip -4 route` 로 기존 대역과 겹치지 않는지 확인한다(HC-18, 4.1절). rootful 네트워크 설정은 **다른 서비스와 같은 위치**(네트워크 백엔드가 CNI 이면 `/etc/cni/net.d/`, netavark 이면 `/etc/containers/networks/` [확인 필요])에 우리 파일이 하나씩 추가된다 — 다른 서비스의 파일은 건드리지 않는다.
- 백엔드가 CNI 이면 `--internal` 네트워크에서 이름 해석(DNS)이 꺼진다. 4.3절의 해결 4가지 중 하나를 쓰고 V-NET-01 로 확인한다.
- 지우는 명령은 이름을 직접 적는다: `podman network rm pps-egress`. `network prune` 은 쓰지 않는다(17.7절).
- 서비스를 시작할 때마다 같은 생성 명령을 `ExecStartPre=-/usr/bin/podman network create --ignore …` 로 걸 수도 있으나 **기본은 구축 때 한 번**이다 [제안]. 네트워크는 재부팅 뒤에도 남는다.

### 17.5 `pps-*.service` 템플릿 (형태 B 기본, 형태 C 호환)

형태 B 는 Podman 4.9.4 의 Quadlet 이 만드는 서비스(8.10절 (3))를 그대로 따르고, **다섯 곳을 이 설계에 맞게 바꾼다.** ① `Wants=`·`After=network-online.target` 을 둔다(생성기가 하는 일, 참고자료 2-2). ② `ExecStop` 은 `podman rm -f` 가 아니라 `podman stop -t <초>` 로 **정지 예산을 명시**한다(R-3 L-16, 8.4절의 `--stop-timeout` 과 같은 값). ③ 로그 드라이버 기본을 `json-file`(10 MB × 5)로 둔다 [제안, 11.3절]. ④ `Restart=` 는 systemd 가 하고 `--restart` 는 쓰지 않는다(4.9.4 man, R-1 §6.3). ⑤ `--user` 와 `:Z`·`:z` 옵션은 17.3절을 따른다.

예: `pps-proxy.service`(게시 포트를 쥔 유일한 서비스). 파일 안의 주석은 반드시 줄 맨 앞에 쓴다(줄 끝 주석은 값에 포함된다, 8.2절).

```bash
# 실행 계정: root   파일: /etc/systemd/system/pps-proxy.service   (프로파일 R, 형태 B. 이미지 참조는 8.7절 Image= 와 같은 문자열)
cat > /etc/systemd/system/pps-proxy.service <<'EOF'
[Unit]
Description=PPS reverse proxy (pps-proxy, host 6443) - profile R
Wants=network-online.target
After=network-online.target pps-web.service
Requires=pps-web.service
RequiresMountsFor=%t/containers

[Service]
Type=notify
NotifyAccess=all
Environment=PODMAN_SYSTEMD_UNIT=%n
KillMode=mixed
Delegate=yes
SyslogIdentifier=%N
Restart=always
RestartSec=3s
TimeoutStartSec=60
# TimeoutStopSec 는 아래 podman stop -t 값보다 20초 크게 둔다 [제안]
TimeoutStopSec=35
# 호스트 게시는 -p 한 줄이 전부다(CON-03). 앞 숫자(호스트)만 바꾼다(5.7절). NIC 를 좁히려면 -p <서비스 IP>:6443:8443
ExecStart=/usr/bin/podman run \
    --name=pps-proxy --cidfile=%t/%N.cid --replace --rm \
    --cgroups=split --sdnotify=conmon -d \
    --pull=never \
    --network pps-front \
    -p 6443:8443 \
    --user 10001:10001 --read-only --tmpfs /tmp \
    --cap-drop ALL --security-opt no-new-privileges \
    --memory 512m --pids-limit 256 \
    --log-driver json-file --log-opt max-size=10m --log-opt max-file=5 \
    -v /srv/pps/app/proxy:/etc/nginx/pps:ro,Z \
    -v /srv/pps/certs:/etc/pps-certs:ro,z \
    -v /srv/pps/logs/proxy:/var/log/pps:Z \
    --health-cmd "wget -q -O /dev/null http://127.0.0.1:8081/healthz" \
    --health-interval 15s --health-retries 3 --health-start-period 10s --health-timeout 3s \
    --health-on-failure kill \
    registry.internal/pps/proxy@sha256:<다이제스트>
ExecStop=/usr/bin/podman stop --ignore -t 15 --cidfile=%t/%N.cid
ExecStopPost=-/usr/bin/podman rm -v -f -i --cidfile=%t/%N.cid

[Install]
WantedBy=multi-user.target
EOF
# 문법 검사 후 반영
systemd-analyze verify /etc/systemd/system/pps-proxy.service
systemctl daemon-reload
```

**8절 Quadlet 키와 `podman run` 인자의 대응**(8.4~8.8절 유닛을 서비스로 옮길 때):

| Quadlet 키 | `podman run` 인자 | 비고 |
|---|---|---|
| `ContainerName=x` | `--name=x` | 템플릿이 `--cidfile=%t/%N.cid --replace --rm` 을 함께 둔다 |
| `Image=…` | 마지막 인자(이미지) | 그 뒤에 오는 것은 컨테이너에 넘기는 인자(`pps-llm` 의 `Exec=`) |
| `Pull=never` | `--pull=never` | 모든 서비스에 쓴다(10.6절) |
| `Network=a.network` (여러 줄) | `--network a` (반복) | 여러 네트워크에 붙었는지 `podman inspect` 로 확인 [확인 필요: 4.9.4 에서 `--network` 반복] |
| `PublishPort=6443:8443` | `-p 6443:8443` | `pps-proxy` 한 곳만 |
| `EnvironmentFile=` | `--env-file` | 파일 형식은 `KEY=VALUE`(8.2절). root 가 읽는다 |
| `Volume=` | `-v` | 라벨·소유자 옵션은 17.3절 |
| `Secret=n,type=mount,uid=,gid=,mode=` | `--secret n,type=mount,uid=,gid=,mode=` | 값은 root 의 시크릿 저장소(9절) |
| `Secret=n,type=env,target=VLLM_API_KEY` | `--secret n,type=env,target=VLLM_API_KEY` | `pps-llm` 한 곳(8.8절) |
| `User=`·`Group=` | `--user 10001:10001` | `UserNS=keep-id` 는 **쓰지 않는다**(17.2절) |
| `ReadOnly=true`, `Tmpfs=` | `--read-only`, `--tmpfs` | `pps-llm` 은 읽기 전용 루트를 쓰지 않는다(8.8절) |
| `NoNewPrivileges=true`, `DropCapability=ALL` | `--security-opt no-new-privileges`, `--cap-drop ALL` | 17.10절: R 에서는 필수 |
| `PodmanArgs=--memory=…`, `--stop-timeout=…` | `--memory`, `--stop-timeout` | 같은 값. `PidsLimit=`→`--pids-limit`, `ShmSize=`→`--shm-size` |
| `AddDevice=nvidia.com/gpu=all` | `--device nvidia.com/gpu=all` | `pps-llm` |
| `SecurityLabelDisable=true` | `--security-opt label=disable` | 승인 사항(8.8절). 기본은 쓰지 않는다 |
| `HealthCmd=` 외 `Health*=` | `--health-cmd`, `--health-interval`, `--health-retries`, `--health-start-period`, `--health-timeout`, `--health-on-failure` | 값은 8절 유닛과 같다 |
| `LogDriver=journald` | `--log-driver json-file --log-opt max-size=10m --log-opt max-file=5` | R 의 기본 [제안]. journald 를 쓰려면 `--log-driver journald` 와 저널 용량 한도(3.2절) |
| `Notify=healthy` | `pps-db` 만 `--sdnotify=healthy`(conmon 대신) | 4.7.0 부터. 4.9.4 rootful 에서의 동작은 **[확인 필요]**(8.10절). 안 되면 `ExecStartPre` 대기나 앱 재연결 |
| `[Service]` 의 `Restart=`·`TimeoutStartSec=` 등 | 같은 키를 서비스 파일에 | `TimeoutStopSec` 는 `-t` 보다 20초 크게 |
| `[Unit]` 의 `After=`·`Requires=`·`Wants=` | 같은 키(`.service` 이름) | |
| `[Install] WantedBy=default.target` | `WantedBy=multi-user.target` | |

**서비스별 값** (모든 서비스 공통: `[Unit]` 의 `Wants=network-online.target`·`After=network-online.target`·`RequiresMountsFor=%t/containers`, `[Service]` 의 `Type=notify`·`NotifyAccess=all`·`KillMode=mixed`·`Delegate=yes`·`Restart=always`, `[Install]` 의 `WantedBy=multi-user.target`, `podman run` 의 `--name --cidfile --replace --rm --cgroups=split --sdnotify=conmon -d --pull=never --cap-drop ALL --security-opt no-new-privileges --log-driver json-file …`):

| 서비스 | 의존 | 네트워크 | 사용자 | 마운트·시크릿·환경 | 자원·정지 예산 | 헬스 |
|---|---|---|---|---|---|---|
| `pps-db` | `After=network-online.target` | `pps-back` | `--user 999:999`, `--read-only --tmpfs /tmp` | `-v /srv/pps/pgdata:/var/lib/postgresql/data:Z`, `--secret pps_db_admin_password`·`pps_db_web_password`·`pps_db_worker_password`(`type=mount,uid=999,gid=999,mode=0400`), `--env-file /srv/pps/app/env/pps-db.env` | `--memory 8g --pids-limit 512 --stop-timeout 100`, `ExecStop … -t 100`, `TimeoutStopSec=120`, `TimeoutStartSec=300`, `RestartSec=5s` | `pg_isready -U pps_admin -d pps -h /tmp`, 15s/5회/시작 60s/제한 5s, **`--sdnotify=healthy`** |
| `pps-web` | `After=`·`Requires=pps-db.service` | `pps-front`, `pps-back` | `--user 10001:10001`, `--read-only --tmpfs /tmp --tmpfs /usr/local/tomcat/work --tmpfs /usr/local/tomcat/temp --tmpfs /usr/local/tomcat/logs` | `-v /srv/pps/law:/data/law:ro,z`, `-v /srv/pps/logs/web:/var/log/pps:Z`, `-v /srv/pps/logs/monitor:/var/log/pps-monitor:ro,z`, `--secret pps_db_web_password`·`pps_session_key`·`pps_audit_hmac_key`(`uid=10001,gid=10001,mode=0400`), `--env-file …/pps-web.env` | `--memory 4g --pids-limit 512 --stop-timeout 45`, `-t 45`, `TimeoutStopSec=60`, `TimeoutStartSec=240` | `/app/healthcheck.sh`, 15s/4회/시작 90s/제한 5s |
| `pps-worker` | `After=`·`Requires=pps-db.service`. 방식 R 방화벽 서비스를 쓰면 `After=pps-egress-nft.service`, 배치 a 이면 `Wants=pps-llm.service`(`After=` 는 걸지 않는다) | `pps-back`, **`pps-egress`**(8081 은 게시하지 않는다) | `--user 10001:10001`, `--read-only --tmpfs /tmp` | `-v /srv/pps/law:/data/law:z`, `-v /srv/pps/import:/data/import:Z`, `-v /srv/pps/logs/worker:/var/log/pps:Z`, `-v pps-worktmp:/work`, `-v /srv/pps/certs/trust:/etc/pps/trust:ro,z`, `--secret pps_db_worker_password`·`pps_audit_hmac_key`·`pps_law_oc`(`type=mount,uid=10001,gid=10001,mode=0400`), `--secret pps_pkg_pubkey`(`mode=0444`), 배치 a 이고 키를 요구하면 `pps_llm_key`, `--env-file …/pps-worker.env` | `--memory 6g --pids-limit 512 --stop-timeout 100`, `-t 100`, `TimeoutStopSec=120`, `TimeoutStartSec=180`, `RestartSec=10s` | `/app/healthcheck.sh`, 30s/4회/시작 60s/제한 10s. 외부(법제처·LLM) 불통은 헬스 실패가 아니다 |
| `pps-proxy` | `After=`·`Requires=pps-web.service` | `pps-front` | `--user 10001:10001`, `--read-only --tmpfs /tmp` | 위 예 | `--memory 512m --pids-limit 256`, `-t 15`, `TimeoutStopSec=35` | 컨테이너 안 `127.0.0.1:8081/healthz`(`pps-worker` 의 8081 과 다르다) |
| `pps-llm`(선택) | `Wants=network-online.target` 만 | `pps-back` | 이미지 기본(8.8절) | `-v /srv/pps/models:/models:ro,z`, `-v pps-llmcache:/cache`, `--secret pps_llm_key,type=env,target=VLLM_API_KEY`, `--env-file …/pps-llm.env`, `--device nvidia.com/gpu=all`, `--shm-size <크기>` | `--memory <값> --pids-limit 1024`, `TimeoutStartSec=600`, `Restart=always`, `RestartSec=10s` | `curl -fsS --max-time 4 http://127.0.0.1:8000/health`, 30s/5회/시작 300s/제한 5s. 이미지는 `docker.io/vllm/vllm-openai:v<고정 버전>`(`--pull=never`), 인자 `--model /models/<모델> --served-model-name <LLM_MODEL> … --host 0.0.0.0 --port 8000` 은 이미지 뒤에 둔다 |

**첫 기동 전 확인할 것(모두 [확인 필요])**: ① `--cgroups=split` 과 `Delegate=yes` 가 cgroup v1 rootful 에서 도는지, ② `pps-db` 의 `--sdnotify=healthy` 가 4.9.4 rootful 에서 healthy 일 때만 서비스를 "시작됨"으로 보고하는지, ③ `--network` 반복으로 두 네트워크에 붙는지, ④ `podman stop --ignore -t <초> --cidfile=…` 가 4.9.4 에서 받아들여지는지, ⑤ `json-file` 의 `--log-opt max-size`·`max-file` 이 적용되는지(`podman inspect` 의 `LogConfig`). ②가 안 되면 8.10절 (b)(c)로 간다. (b)는 `ExecStartPre=/bin/sh -c 'i=0; while [ $$i -lt 60 ]; do /usr/bin/podman healthcheck run pps-db >/dev/null 2>&1 && exit 0; i=$$((i+1)); sleep 2; done; exit 1'` 한 줄이며 `TimeoutStartSec` 을 그만큼 늘린다. 스크립트 실행이 제한된 호스트(Q-28)에서는 쓰지 않고 앱의 DB 재연결(8.10절 (c))에 맡긴다.

**형태 C(인접 관행) 호환 안내**: 인접 서버 기록의 방식은 서비스 하나가 `Type=oneshot`, `RemainAfterExit=yes`, `ExecStart=/usr/bin/podman run -d --replace --pull=never --restart unless-stopped --name pps-<이름> …`, `ExecStop=/usr/bin/podman stop -t <초> pps-<이름>` 이다 [인접 기록, R-1 §6.1]. 이 방식을 이미 쓰는 호스트라면 그대로 이어 쓸 수 있고 위 표의 값(`--user`, `-v`, `--secret`, 자원·정지 예산)은 같다. 다만 ① systemd 가 컨테이너 상태를 모르므로 `systemctl status` 의 `active (exited)` 는 아무것도 증명하지 않는다 — **17.8절의 세 줄이 유일한 판정**이다. ② `Restart=` 가 듣지 않아 재시작은 `--restart` 와 `podman-restart.service` 에 기댄다. 4.9.4 man 은 systemd 서비스에서 `--restart` 를 쓰지 말라고 하고, 재부팅 때 서비스의 `podman run --replace` 와 `podman-restart.service` 가 같은 컨테이너를 두고 겹칠 수 있다 [추정, 2.1절]. 그래서 이 문서는 B 를 기본으로 하고 C 는 호환으로만 둔다.

형태 C 의 예(`pps-proxy`). 인접 관행(R-1 §6.1, [인접 기록])을 이 설계의 이름·경로에 옮긴 것이다. 전용 경로(`logs/proxy`)에만 `:Z,U`, 공유 인증서 원본은 `:ro` 만, `--cap-drop ALL`·`no-new-privileges`·로그 크기 제한은 B 와 같다.

```bash
# 실행 계정: root   파일: /etc/systemd/system/pps-proxy.service   (프로파일 R, 형태 C. 기본은 형태 B 다)
cat > /etc/systemd/system/pps-proxy.service <<'EOF'
[Unit]
Description=PPS reverse proxy (pps-proxy, host 6443) - profile R, form C
After=network-online.target pps-web.service
Requires=pps-web.service

[Service]
Type=oneshot
RemainAfterExit=yes
TimeoutStartSec=120
TimeoutStopSec=35
ExecStart=/usr/bin/podman run -d --name pps-proxy --replace --pull=never --restart unless-stopped \
    --network pps-front -p 6443:8443 \
    --user 10001:10001 --read-only --tmpfs /tmp \
    --cap-drop ALL --security-opt no-new-privileges \
    --memory 512m --pids-limit 256 \
    --log-driver json-file --log-opt max-size=10m --log-opt max-file=5 \
    -v /srv/pps/app/proxy:/etc/nginx/pps:ro,Z \
    -v <공유 인증서 원본 디렉터리>:/etc/pps-certs:ro \
    -v /srv/pps/logs/proxy:/var/log/pps:Z,U \
    --health-cmd "wget -q -O /dev/null http://127.0.0.1:8081/healthz" \
    --health-interval 15s --health-retries 3 --health-start-period 10s --health-timeout 3s \
    --health-on-failure kill \
    registry.internal/pps/proxy@sha256:<다이제스트>
ExecStop=/usr/bin/podman stop -t 15 pps-proxy

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
```

- 이 서비스는 `Type=oneshot` 이므로 `systemctl status` 가 `active (exited)` 여도 컨테이너가 살아 있다는 뜻이 아니다. 판정은 17.8절 세 줄로 한다.
- 이 서비스 전용 인증서(P-05)를 쓰면 인증서 줄을 `-v /srv/pps/certs:/etc/pps-certs:ro,z`(17.3절)로 바꾼다. 위 줄은 **같은 호스트의 다른 서비스와 인증서를 공유할 때**(P-14, 6.5절)의 모양이다.
- 형태 C 에서 `--health-on-failure kill` 로 죽인 컨테이너를 `--restart` 정책이 되살리는지는 **[확인 필요]** 다. 4.9.4 man 은 `podman kill`·`podman stop` 으로 멈춘 컨테이너에는 재시작 정책이 적용되지 않는다고 하므로(R-1 §6.3) 헬스 실패 복구가 안 될 수 있다 — systemd 의 `Restart=` 가 듣는 형태 B 를 기본으로 두는 이유 중 하나다. `--health-on-failure restart` 는 `--restart` 와 함께 쓰지 않는다(man).

### 17.6 기동·정지 순서와 부팅 자동 기동

**구축 순서(프로파일 R)**: ① 경로와 소유자(17.3절) → ② 네트워크·볼륨(17.4절) → ③ 시크릿(9절, root 로) → ④ 이미지 적재와 지문 목록 대조(10.5절) → ⑤ 서비스 파일 작성, `systemd-analyze verify`, `systemctl daemon-reload`(17.5절) → ⑥ `systemctl enable pps-db pps-web pps-worker pps-proxy`(배치 a 면 `pps-llm` 도) → ⑦ 순서대로 기동: `systemctl start pps-db` → `podman healthcheck run pps-db` 가 `rc=0` 이 될 때까지 기다림 → `pps-web`·`pps-worker` → `pps-proxy` → (`pps-llm` 은 `--no-block` 으로 시작하고 모델 적재를 기다리지 않는다) → ⑧ 17.8절의 세 줄과 15.6절 시험. 11.1절의 `pps-ctl` 은 `PPS_SC=systemctl` 로 같은 순서를 낸다.

**부팅 자동 기동**: 서비스는 `WantedBy=multi-user.target` 이라 로그인 없이 올라온다(linger 불필요). `systemctl is-enabled pps-proxy` 가 `enabled` 인지 보고, **재부팅 시험(AT-21, AT-50)** 으로 확정한다. `podman-restart.service` 는 우리가 켜지도 끄지도 않는다 — 다른 서비스가 쓸 수 있다. 형태 B 는 `--restart` 를 쓰지 않아 겹치지 않는다(`systemctl is-enabled podman-restart.service` 로 상태만 기록: HC-07). 형태 C 는 겹칠 수 있다(17.5절).

**순서와 의존**: `pps-proxy` → `pps-web` → `pps-db`, `pps-worker` → `pps-db`(`Requires=` + `After=`). 정지는 역순이고 `Requires=` 때문에 `pps-db` 를 멈추면 의존하는 서비스가 함께 멈춘다(Q 와 같다). 4.9.4 에서 **컨테이너 시작 순서만 보장되고 DB 쿼리 가능 여부는 기다리지 않는** 문제는 `pps-db` 의 `--sdnotify=healthy` 로 푼다 [확인 필요] — 안 되면 8.10절 (b)(c).

**정지 예산** [제안]: 서비스별 `ExecStop … -t <초>` 와 `TimeoutStopSec` 는 17.5절 표의 값이다(`pps-proxy` 15/35, `pps-web` 45/60, `pps-worker` 100/120, `pps-db` 100/120). 전체를 한 번에 멈출 때 최악의 합은 proxy 35 → web·worker 병행 중 큰 값 120 → db 120 = **약 275초**이며 평소에는 훨씬 짧다. 호스트 재부팅 승인 창구에는 이 최악값을 알린다. 정지 중 `SIGKILL` 이 필요했는지는 `journalctl -u pps-db` 에서 `database system is shut down` 줄과 소요 시간으로 확인한다(R-3 L-16, AT-50).

**호스트 방화벽 서비스와의 순서**: 4.6절 방식 R 의 `pps-egress-nft.service` 를 쓰면 `pps-worker.service` 에 `After=pps-egress-nft.service` 를 건다 [제안] — 허용 목록이 올라오기 전에 워커가 외부로 나가지 못하게 한다. 이 서비스는 요청서·승인 뒤 담당자가 설치한다(4.6절, L-13).

**GPU(`pps-llm`)**: CDI 사양 파일(`/etc/cdi/nvidia.yaml`)이 부팅 때 없으면 기동이 실패한다. 사양 갱신 서비스가 있는 툴킷(1.18.0 이상, R-1 §5.2)이면 그 서비스를 `After=` 에 거는 것을 시험한다 [확인 필요]. 드라이버·툴킷 갱신 뒤에는 사양을 다시 만들고(11.6절) `pps-llm` 을 재시작한다.

### 17.7 공유 rootful 저장소 규칙

프로파일 R 은 `/var/lib/containers/storage` 와 네트워크 설정을 **같은 호스트의 다른 서비스와 공유**한다(R-3 L-11 [인접 기록]). 우리 작업이 다른 서비스를 지우거나 바꾸면 사고다(T-40, AT-55).

| 하지 않는 것 | 이유 | 대신 |
|---|---|---|
| `podman system prune`(`-a` 포함), `podman image prune -a`, `podman rmi -a` | 다른 서비스의 이미지·중지된 컨테이너·네트워크까지 지운다 | 지울 이미지를 **이름으로** 적는다: `podman rmi registry.internal/pps/web:<옛 태그>` |
| `podman container prune`, `podman network prune`, `podman pod prune` | 다른 서비스의 중지된 컨테이너·미사용 네트워크 | `podman rm pps-<이름>`, `podman network rm pps-<이름>` |
| `podman volume prune` | 4.9.4 는 **미사용 이름 있는 볼륨을 전부** 지운다(14절). 다른 서비스의 데이터일 수 있다 | `podman volume rm pps-worktmp` |
| `podman system reset`, 저장소 설정 변경 | 저장소 전체를 건드린다 | 변경 계획서에 따른 승인 작업만(4.3절) |
| `podman stop --all`, `podman kill --all`, `systemctl restart podman*` | 다른 서비스의 컨테이너가 멈춘다 | `systemctl stop pps-<이름>` |
| `/etc/containers/` 의 `policy.json`·`registries.conf`·`storage.conf`·`containers.conf` 수정 | 다른 서비스의 이미지 출처·저장소·기본 동작이 바뀐다 | **기본은 수정하지 않는다**(10.6절). 승인받아 바꾸면 전/후 차이와 영향을 기록한다 |
| 네트워크 설정 파일(`/etc/cni/net.d/`, `/etc/containers/networks/`)을 손으로 편집 | 다른 서비스 네트워크 | `podman network` 명령으로 `pps-` 이름만 |

- **이름 규칙**: 컨테이너·네트워크·볼륨·시크릿·서비스는 모두 `pps-` 접두사다. 이미지는 `…/pps/…` 경로다. 겹치면 구축을 멈추고 이름을 바꾼다(HC-19).
- **전/후 스냅샷**: 구축·업그레이드·정리의 전과 후에 같은 명령을 쳐서 파일로 남기고 비교한다(한 줄씩 손으로 칠 수 있다). `pps-` 가 아닌 줄이 달라졌으면 즉시 중단한다.

```bash
# 실행 계정: root   S 는 날짜가 붙은 새 디렉터리(예: snap-<날짜>-before, 후에는 -after). 이 파일에는 다른 서비스의 이름이 들어 있으므로 호스트 밖으로 가져가지 않고 문서·보고서에 옮기지 않는다
S=/srv/pps/backup/config/snap-<날짜>-before
mkdir -p $S
podman ps -a > $S/ps.txt
podman images > $S/images.txt
podman network ls > $S/networks.txt
podman volume ls > $S/volumes.txt
podman secret ls > $S/secrets.txt
ss -ltn > $S/ss.txt
df -h /var/lib/containers > $S/df.txt
# 후: 같은 명령을 -after 디렉터리로 하고 비교한다
diff -r /srv/pps/backup/config/snap-<날짜>-before /srv/pps/backup/config/snap-<날짜>-after
```

- **용량**: 저장소의 남은 용량은 읽기만 한다(`df -h`, `podman system df`). vLLM 이미지는 약 10 GB 이고 모델 가중치는 `/srv/pps/models` 에 따로 쌓인다(8.8절, 10.8절). 합산한 필요 용량을 구축 전 요청서에 쓴다(2.4절).
- **서브넷**: 우리 대역(10.89.60~62.0/24 예시)이 `podman network ls` 와 `ip -4 route` 의 기존 대역과 겹치지 않는지 구축 전에 본다(HC-18). 기본 `podman` 네트워크(기존 서비스가 쓸 수 있다)는 건드리지 않는다.
- **이미지 반입**: `podman load` 는 공유 저장소에 우리 이미지를 **추가**할 뿐 다른 이미지를 바꾸지 않는다. 같은 이름·태그를 다른 내용으로 덮어쓰지 않는다(날짜 태그, 7.2절).
- **호스트 패치**: `dnf` 가 `podman`·`crun`·`netavark`·`conmon` 을 올리면 같은 호스트의 다른 서비스에도 영향이 간다. 변경관리와 11.6절의 호스트 패치 절차를 따르고, 패치 뒤 `unsupported key` 가 0건인지 서비스 파일을 `systemd-analyze verify` 로 다시 본다.
- **ID 대역**: rootful 컨테이너의 `--user` 는 호스트 UID 와 같다. 10001·999 와 같은 번호의 계정이 호스트에 이미 있으면 그 계정이 우리 파일(`pgdata`, `law` 등)에 접근할 수 있으므로 `getent passwd 10001 999` 가 비어 있는지 구축 전에 확인한다 [제안].

### 17.8 반영 확인 세 줄

`systemctl status` 의 `active` 는 **반영의 증거가 아니다.** 옛 이미지가 떠 있어도 `active` 이고(R-3 L-05 [인접 기록]), 형태 C 는 컨테이너가 죽어도 `active (exited)` 다. 배포·재시작·롤백 직후에는 **세 줄이 모두 새 값**이어야 반영이다(P-15).

```bash
# 실행 계정: root   한 줄씩. {{ }} 서식과 스크립트를 쓰지 않는다(2.12절)
podman ps --filter name=pps-
podman exec pps-web curl -s http://127.0.0.1:8080/pps-industry/health/live
podman exec pps-web curl -s http://127.0.0.1:8080/pps-industry/health/ready
# curl 이 없으면 위 둘 대신(종료 코드만): podman healthcheck run pps-web ; echo rc=$?
```

| 줄 | 보는 것 | 새 값이라는 뜻 |
|---|---|---|
| ① | `podman ps` 의 **IMAGE 칸** | 이번 릴리스의 이름·태그(또는 다이제스트). 옛 태그면 미반영 |
| ② | 앱 스스로의 버전 응답 | 02 §9 F11 의 헬스 응답에 **빌드 태그를 싣는 것을 요청**한다 [제안]. 그것이 확정되기 전에는 `podman inspect pps-web` 의 `"Image"` 줄(이미지 ID)과 `podman image ls` 의 IMAGE ID 가 같은지 눈으로 본다 |
| ③ | 준비 응답(`/pps-industry/health/ready`) | 200 또는 `ready`. **외부(법제처·LLM) 불통은 준비 실패가 아니라 `degraded`** 다(8.6절) |

- 컨테이너 안의 포트(8080)·`curl` 의 유무·경로 이름은 02·05·06 과 맞춰야 한다 [확인 필요]. 02 는 `/pps-industry/health/live`·`/ready`, 06 §3.4 와 인접 기록은 `/healthz`·`/readyz` 를 쓴다(11.2절). 외부(프록시 경유)에서는 이 경로가 404 다(AT-39).
- **파일 지문 목록 대조**(10.5절의 같은 명령): 컨테이너 안의 앱 파일 해시가 패키지의 `fingerprint/<이름>.sha256` 과 **한 줄도 다르지 않아야** 한다. 어긋나면 옛 코드·다른 판이 섞인 것이므로 10.2절의 다섯 가지 길(git pull 실패, 미커밋 파일, junction/symlink, 오래된 스테이징, 빌드 캐시)을 점검한다.

```bash
# 실행 계정: root   예: pps-worker. 앱 경로는 아래 표(7.4절 Containerfile 의 값 [제안]). <태그> 는 이번 릴리스 디렉터리
diff <(podman exec pps-worker sh -c 'cd /app && find . -type f | sort | xargs sha256sum') /srv/pps/backup/images/<태그>/fingerprint/worker.sha256 && echo "일치: worker"
```

| 컨테이너 | 앱 경로 | 지문 목록 |
|---|---|---|
| `pps-worker` | `/app` | `fingerprint/worker.sha256` |
| `pps-web` | `/usr/local/tomcat/webapps/pps-industry` | `fingerprint/web.sha256` |
| `pps-proxy` | `/usr/share/pps/static/pps-industry` | `fingerprint/proxy.sha256` |
| `pps-db` | `/docker-entrypoint-initdb.d` | `fingerprint/db.sha256` |

### 17.9 롤백 (프로파일 R)

11.6절의 `pps-switch-release.sh` 와 `pps-ctl` 은 프로파일 Q 용이다. R 에서는 같은 순서를 아래처럼 바꾼다. 롤백은 있어도 **무중단이 아니다** — 업무 시간 중에 하지 않는다(L-21 [인접 기록], NFR-O-04 목표 15분).

1. 업무 시간 밖인지 확인하고 사용자 공지를 한다. 직전 릴리스의 이미지가 **로컬에 있는지** `podman images` 로 본다(10.7절: 직전 1개 릴리스 보관).
2. 현재 `/etc/systemd/system/pps-*.service` 를 `/srv/pps/backup/units/<현재 태그>/` 에 복사한다(롤백용, 이미 있으면 덮어쓰지 않는다).
3. 직전 릴리스의 서비스 파일 사본(`/srv/pps/backup/units/<직전 태그>/`)을 `/etc/systemd/system/` 에 되돌리거나, 각 파일의 이미지 참조만 직전 태그(다이제스트)로 고친다. **날짜 태그만 쓰고 `latest` 는 쓰지 않는다**(7.2절).
4. `systemd-analyze verify /etc/systemd/system/pps-*.service` → `systemctl daemon-reload` → `PPS_SC=systemctl pps-ctl restart`(또는 17.6절 순서를 손으로).
5. **17.8절의 세 줄**과 AT-07·AT-14·AT-22 핵심 항목, AT-51 을 수행한다.
6. DB 스키마가 바뀐 릴리스이면 롤백 계획을 별도로 따른다(11.6절). 사용하지 않게 된 이미지의 삭제는 보관 기한이 지난 뒤 **이름을 지정해서만**(17.7절).

### 17.10 프로파일 R 의 보안 주의

rootful 에서는 **컨테이너 탈출이 곧 호스트 root** 다(R-1 §6.5). Q 에서는 선택이던 항목이 R 에서는 **필수**이고, 수용 시험 AT-32 가 이를 확인한다.

- 컨테이너 안은 **비권한 USER**(`pps-web`·`pps-worker`·`pps-proxy` 10001, `pps-db` 999). `--cap-drop ALL`, `--security-opt no-new-privileges`, `--read-only`(`pps-llm` 제외)를 모든 서비스 파일에 둔다. 기본 seccomp 를 끄지 않는다.
- **쓰지 않는 것**: `--privileged`, `--pid=host`, `--ipc=host`, `--network=host`, `--userns=host` 류, 소켓 마운트(`/run/podman/podman.sock` 등), 상위 디렉터리 바인드(`-v /:…`, `-v /etc:…`), `--device` 는 GPU(`nvidia.com/gpu=all`) 한 가지뿐. 바인드 마운트의 원본은 `/srv/pps` 아래뿐이다(17.3절 표). 공유 인증서 원본은 `:ro` 로만.
- `podman.socket`(루트 API 소켓)을 우리가 켜지 않는다. 이미 켜져 있으면 우리 서비스는 쓰지 않고 상태만 기록한다(HC-07).
- **`pps-llm` 이 가장 위험한 컨테이너**다: 이미지 안 기본 사용자가 root 일 수 있고(8.8절 [확인 필요]), GPU 장치를 받는다. 출처·버전 고정·취약점 점검(10.2절), `--trust-remote-code` 금지, `--cap-drop ALL`·`no-new-privileges`, 모델 폴더 `:ro`, SELinux 완화는 좁은 것부터 승인받아(8.8절) 단계적으로 푼다. 컨테이너 안 root 가 호스트 root 와 같은 UID 0 이라는 점을 승인 요청서에 쓴다.
- 시크릿은 root 의 podman 저장소에 있고 값은 `podman secret ls` 에 보이지 않는다. `type=env` 시크릿(`VLLM_API_KEY`)이 `podman inspect`·`/proc` 으로 어디까지 보이는지는 시험으로 확인한다(9.5절, AT-56).
- root 세션의 명령 기록은 호스트의 표준 기록 정책을 따른다 [확인 필요: 호스트 담당자]. 우리 쪽 조치는 위 항목의 설정과 AT-32 시험 결과를 점검표에 남기는 것이다.

### 17.11 게시 포트(6443) 변경 시 차이

변경 순서와 시험은 5.7절 그대로이고(V-PORT-01~10), **프로파일 R 에서 달라지는 곳만** 아래에 둔다. 컨테이너 내부 포트(8443)와 이미지는 바꾸지 않는다(V-PORT-08).

| 5.7절의 항목 | 프로파일 R 에서 |
|---|---|
| 변경 지점 ① | `pps-proxy.service` 의 `-p 6443:8443` 에서 **앞 숫자만** 바꾼다. 나머지 지점(`PPS_PUBLIC_PORT`·`PPS_PUBLIC_BASE_URL`·`PPS_ALLOWED_ORIGINS`, 방화벽·앞단 장비, 클라이언트 안내)은 같다 |
| 반영 | `systemctl daemon-reload` → `systemctl restart pps-proxy`(환경 값이 바뀌었으면 `pps-web` 도). `pps-ctl` 은 `PPS_SC=systemctl` |
| 충돌 점검(2.6절) | rootful 의 게시 포트는 **DNAT 규칙**이라 `ss` 에 리슨이 보이지 않을 수 있다 [확인 필요]. 새 포트가 비었는지는 `ss -ltn` 에 더해 `podman ps` 의 PORTS 열(HC-19)과 방화벽 규칙(`nft list ruleset` 또는 `iptables -t nat -S` 에서 새 번호 검색, 읽기만)도 본다 |
| V-PORT-01 새 포트만 리슨 | `ss` 에 리슨이 없으면 `podman port pps-proxy` 와 방화벽 규칙의 새 번호(NAT 규칙)로 대신하고 V-PORT-03(클라이언트 접속)으로 확정한다 |
| 방화벽(5.2절) | 입력 규칙이 아니라 DNAT·`FORWARD` 경로에서 걸릴 수 있다 [확인 필요]. 승인 요청서에 "새 포트(게시)"와 함께 "프로파일 R" 을 적는다 |
| SELinux 포트 타입(5.3절) | 게시가 DNAT 이면 호스트 프로세스의 `name_bind` 가 없어 AVC 가 안 날 수 있다 [추정, 확인 필요]. 변경 뒤 `ausearch -m avc,user_avc -ts recent` 로 확인한다 |
| 롤백 | 같은 파일의 `-p` 를 이전 값으로 되돌리고 같은 반영 순서(V-PORT-01~03 재확인) |

---

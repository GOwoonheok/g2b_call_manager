# 03. Podman 폐쇄망 배포 설계 (6443)

> 작성: 2026-12-16 · 상태: 초안 1판 · 대상 독자: 서버 담당자(구축·운영)
> 이 문서는 [00 설계 전제·결정 사항](00_설계_전제_결정사항.md)의 고정 규약(포트 6443, 컨테이너·네트워크 이름, 경로, 계정, ADR, Q-xx, D-xx)을 따른다. 값을 바꿔야 할 사유는 이 문서가 아니라 00 문서에서 먼저 정한다.
> Podman 기능·버전의 근거는 [참고자료/podman_공식문서_확인.md](참고자료/podman_공식문서_확인.md)(이하 "참고자료")다. 참고자료에서 확인되지 않은 키·옵션·명령은 **[확인 필요]**로 표시했고, 단정하지 않는다. 운영 호스트에서 `podman-system-generator --dryrun`(8.9절)과 각 절의 검증 절차로 확정한다.
> 원본 분석 근거는 [01_소스분석](../01_소스분석/07_아키텍처_기술스택_보안점검.md)의 절 번호로 표시한다.
> 표기: **[확정]** 사용자 요청 · **[가정]** 확인이 필요한 전제(Q-xx) · **[권고]** 제안 · **[관찰]** 원본에서 확인한 사실 · **[추정]** · **[확인 필요]**

---

## 0. 이 문서의 사용법

1. 처음 구축하는 담당자는 **1절 → 2절 → 3절 → 4절 …** 순서로 따라 한다. 각 절 끝의 "합격 기준"을 만족하면 다음 절로 간다.
2. 명령 블록의 첫 줄 주석에 **실행 계정**을 적었다. `root(sudo)` 는 관리자, `ppsrun` 은 서비스 계정이다. 관리자 계정에서 `ppsrun` 으로 명령을 실행하는 방법은 3.4절의 `pps-as` 래퍼를 쓴다.
3. `<꺾쇠>` 로 표시한 것은 현장 값으로 바꾼다. 비밀번호·키는 문서에 쓰지 않는다(`<비밀번호>`).
4. 폐쇄망 원칙(CON-01, NFR-O-05): 설치·기동·운영 어느 단계에서도 인터넷에 접근하지 않는다. 외부 의존이 생기는 지점은 해당 절에 **반입 방법 또는 제거 방법**을 함께 적었고, 7.3절에 한 표로 모았다.
5. 이 문서가 다루지 않는 것: 앱 내부 설계(02), 법령 반입 파이프라인과 LLM 모델 선정(04), 인증·하드닝·모니터링의 세부 정책(05), 개발 계획(06). 필요한 연결점만 적었다.

### 0.1 이 문서에서 정한 결정 (요약)

| ID | 결정 | 이유 | 대안 |
|---|---|---|---|
| P-01 | 5개 컨테이너 모두 **rootless Quadlet 유닛**으로 관리하고 `podman compose`·`kube play` 는 운영에 쓰지 않는다 (ADR-01) | 참고자료 2-11: 공식 권고가 systemd 실행 시 Quadlet. compose 는 외부 provider 를 폐쇄망에 따로 반입·관리해야 한다 | 운영 Podman 이 Quadlet 미지원이면 `podman generate systemd`(신규 기능 없음) |
| P-02 | 이미지 갱신은 `podman auto-update` 가 아니라 **반입 → 검증 → 명시적 재시작** | 참고자료 2-4: 다이제스트 고정과 자동 갱신은 양립하기 어렵고, 서명·검사 후 반입 통제가 목적이다 | 내부 레지스트리가 있으면 `AutoUpdate=registry`(검토 후) |
| P-03 | 앱 컨테이너(`pps-web`, `pps-worker`, `pps-proxy`)는 `UserNS=keep-id` 로 **호스트 `ppsrun` = 컨테이너 UID 10001** 로 맞춘다. DB 는 UID 999 | 바인드 마운트한 `/srv/pps/*` 의 소유자가 `ppsrun` 이라 `:U` 재귀 chown 없이 읽고 쓴다. `keep-id:uid=,gid=` 옵션은 **[확인 필요]**(참고자료는 `keep-id` 만 확인) | 기본 userns + `:Z,U`(8.4절 대안), `auto` 는 `keep-id` 와 섞어 쓰면 실패(참고자료 2-9) |
| P-04 | 정적 파일(CSS·JS·글꼴·pdf.js)은 **`pps-proxy` 이미지에 포함**한다 | 릴리스 한 세트로 함께 롤백된다. 글꼴·pdf.js 반입 누락이 없다([관찰] 폐쇄망 이전 시 woff2 372개 반입 필요: [07 §8.3](../01_소스분석/07_아키텍처_기술스택_보안점검.md)) | `pps-web` 이 정적 파일을 서비스하고 프록시는 캐시만 |
| P-05 | TLS 개인키·인증서는 podman secret 이 아니라 **디렉터리 마운트(`/srv/pps/certs`)** | 인증서 교체를 컨테이너 재시작 없이 `nginx -s reload` 로 끝낸다(참고자료 2-6: secret `--replace` 는 새 컨테이너부터 적용) | 시크릿 mount + 프록시 재시작 |
| P-06 | HSTS 는 시범 2주 `max-age=300` 으로 시작해 확인 뒤 `31536000` 으로(05 §4.1, 6.5절) | HSTS 는 호스트 이름 단위라 같은 FQDN 의 다른 포트에 평문 서비스가 있으면(CON-04 추가 서비스) 그 접속을 막는다 | 전용 FQDN 이 확정되면 `max-age` 를 늘린다 |
| P-07 | `pps-front` 의 아웃바운드 기본 거부는 **호스트(또는 앞단) 방화벽**으로 구현하되 방식은 [확인 필요], 검증 절차를 합격 조건으로 한다 | 참고자료에 rootless 컨테이너 아웃바운드 제어 절차가 없다 | 4.6절 |

---

## 1. 한눈에 보기

### 1.1 D-03 컨테이너 배치와 6443 (Mermaid)

```mermaid
flowchart LR
  client["사용자 PC (내부망 브라우저)"]
  subgraph host["서비스 호스트 (RHEL 9 호환, rootless Podman, 계정 ppsrun)"]
    port["호스트 6443/tcp (유일한 게시 포트)"]
    subgraph front["네트워크 pps-front (일반 bridge, 10.89.60.0/24)"]
      proxy["pps-proxy :8443 (TLS 종단)"]
    end
    subgraph back["네트워크 pps-back (Internal=true, 10.89.61.0/24)"]
      db["pps-db :5432"]
      worker["pps-worker"]
      llm["pps-llm :8000 (선택)"]
    end
    web["pps-web :8080 (pps-front 와 pps-back 양쪽)"]
    inbox["/srv/pps/import/inbox"]
  end
  gpu["별도 GPU 호스트의 LLM (선택, pps-egress 경유)"]
  client -->|"HTTPS 6443"| port --> proxy
  proxy -->|"HTTP 8080"| web
  web -->|"SQL 5432"| db
  worker -->|"SQL 5432"| db
  worker -->|"OpenAI 호환 HTTP 8000"| llm
  inbox -->|"반입 패키지"| worker
  worker -.->|"허용 대상 하나만"| gpu
```

### 1.2 D-03 텍스트 그림

```text
 사용자 PC (내부망 브라우저, 내부 CA 루트 신뢰)
        │  HTTPS  <호스트 FQDN>:6443
        ▼
┌──────────────── 서비스 호스트 (RHEL 9 호환 · SELinux enforcing · firewalld) ────────────────┐
│  firewalld: 6443/tcp 허용(사용자 대역만)                                                    │
│  호스트 6443/tcp ──(rootlessport)──▶ [pps-proxy :8443  TLS 1.2+]       ◀── 네트워크 pps-front │
│                                              │ HTTP 8080                (일반 bridge)        │
│                                              ▼                                              │
│                                      [pps-web :8080] ◀─ pps-front 와 pps-back 에 모두 연결  │
│  ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ │ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ │
│  네트워크 pps-back (Internal=true: 호스트 밖으로 나가는 경로 없음)  │ SQL 5432              │
│                                              ▼                                              │
│                     [pps-worker] ─ SQL 5432 ▶ [pps-db :5432]  ─▶ /srv/pps/pgdata            │
│                          │  OpenAI 호환 HTTP 8000                                           │
│                          ▼                                                                  │
│                     [pps-llm :8000] (선택, 같은 호스트 GPU)                                  │
│  /srv/pps/import/inbox ──▶ pps-worker (서명 검증 후 적재)                                    │
│  (선택) pps-worker ──[pps-egress, 방화벽으로 주소:포트 하나만]──▶ 별도 GPU 호스트의 LLM       │
└─────────────────────────────────────────────────────────────────────────────────────────────┘
 호스트에 게시되는 포트는 6443/tcp 하나뿐이다(CON-03). 5432·8080·8000 은 어디에도 게시하지 않는다.
```

### 1.3 포트

| 항목 | 값 | 비고 |
|---|---|---|
| 서비스 URL | `https://<호스트 FQDN>:6443/pps-industry/` | [확정] 포트, 경로는 ADR-09 |
| 호스트 게시 | **6443/tcp** → `pps-proxy` 8443 | `PublishPort=6443:8443`, 이 한 곳만 |
| 컨테이너 내부 | proxy 8443(TLS), web 8080, db 5432, llm 8000 | 호스트에 게시하지 않음 |
| 프록시 헬스 | `127.0.0.1:8081`(컨테이너 안 전용) | 호스트에 게시하지 않음, 7.5절 |
| 특권 포트 | 해당 없음 | 6443 은 1024 이상이라 rootless 바인딩 가능(참고자료 3항), 특권 포트 sysctl 변경 불필요 |

### 1.4 계정·그룹

| 이름 | 용도 | 비고 |
|---|---|---|
| `ppsrun` | rootless Podman 서비스 계정. 컨테이너와 Quadlet 유닛의 소유자 | 일반 사용자, 암호 로그인 잠금, `enable-linger` (3절) |
| `ppsops` | 운영 담당자 그룹. `/srv/pps` 의 읽기·로그 열람 | 관리자 계정을 이 그룹에 넣는다 [제안] |
| 컨테이너 내부 UID | web·worker·proxy = 10001, db = 999 | P-03 |

### 1.5 경로

| 경로 | 내용 | 마운트 대상 |
|---|---|---|
| `/home/ppsrun/.config/containers/systemd/` | Quadlet 유닛(8절) | systemd 사용자 유닛 생성기가 읽는다 |
| `/home/ppsrun/.config/systemd/user/` | 백업 타이머 등 일반 사용자 유닛(11절) | - |
| `/home/ppsrun/.config/containers/{policy.json,registries.conf}` | 이미지 서명 정책, 레지스트리 차단(10절) | - |
| `/srv/pps/pgdata` | PostgreSQL 데이터 | `pps-db` `/var/lib/postgresql/data` |
| `/srv/pps/app/{env,proxy,bin}` | 환경 파일, 프록시 설정, 운영 스크립트 | env→각 컨테이너, proxy→`pps-proxy` |
| `/srv/pps/law` | 법령 원문·별표(PDF/HWP) | `pps-worker` 읽기·쓰기, `pps-web` 읽기 전용 |
| `/srv/pps/import/{inbox,processed,rejected}` | 반입 패키지 | `pps-worker` |
| `/srv/pps/logs/{proxy,web,worker}` | 접근 로그·파일 로그 | 각 컨테이너 |
| `/srv/pps/logs/{monitor,backup}` | 모니터 결과(`status.json`·`metrics.csv`·`alerts.log`), 백업 로그·`backup.ok` | 호스트 타이머(쓰기), `pps-web`(monitor 읽기 전용) |
| `/srv/pps/backup/{db,config,images,units}` | 백업, 릴리스 이미지·유닛 보관 | 호스트 스크립트 |
| `/srv/pps/certs` | TLS 개인키·인증서 | `pps-proxy` 읽기 전용 |
| `/srv/pps/models` | LLM 모델 가중치(선택) | `pps-llm` 읽기 전용 |
| `<ppsrun 홈>/.local/share/containers/storage` | 이미지·컨테이너·시크릿 저장소(rootless 기본, 참고자료 8항) | - |

### 1.6 구축 순서

| 단계 | 내용 | 절 |
|---|---|---|
| 1 | 호스트 사전 점검, 6443 충돌 점검 | 2 |
| 2 | 서비스 계정·디렉터리·linger | 3 |
| 3 | 네트워크 유닛 작성과 격리 검증 | 4, 8 |
| 4 | 인증서 요청·설치 | 6 |
| 5 | 이미지 반입·검증·적재, 정책 파일 | 10, 7 |
| 6 | 시크릿 등록 | 9 |
| 7 | 유닛 배치, dryrun, 기동 | 8 |
| 8 | 방화벽·6443 게시·접속 확인 | 5 |
| 9 | 수용 시험 | 15 |
| 10 | 백업 타이머, 정기 점검 시작 | 11 |

---

## 2. 호스트 사전 점검 체크리스트

목적: 구축 전에 "이 호스트에서 이 설계가 돌아가는가"를 판정하고, **기존 서비스와 충돌하지 않음(CON-04)**을 증명한다. 결과는 점검표(2.9절)에 기록해 보관한다. 호스트 가정은 00 문서 3.3절([가정] Q-02: RHEL 9 호환, SELinux enforcing, firewalld)이다. 다르면 해당 항목의 "판정" 열에 따라 영향 절을 고친다.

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
| cgroup | `cgroup2fs` (6.0 부터 cgroups v1 미지원: 참고자료 1항, Quadlet 도 v2 필요) | RHEL 9 는 기본 v2. 아니면 부팅 인자 조정 후 재부팅(변경 계획서 필요) |
| user namespace | `user.max_user_namespaces` > 0 | 0 이면 rootless 불가 → 구축 중단, 보안 담당자 협의 |
| ftype | xfs `ftype=1` | 0 이면 overlay 저장소 불가, 파일시스템 재생성 |

### 2.2 Podman 계열 패키지와 systemd 버전

```bash
# 실행 계정: root(sudo)
podman --version
rpm -q podman netavark aardvark-dns passt crun conmon container-selinux skopeo \
       systemd shadow-utils nftables firewalld chrony audit policycoreutils-python-utils \
       glibc-langpack-ko openssl curl jq gnupg2 rsync
systemctl --version | head -1
netavark --version 2>/dev/null
ls -l /usr/lib/systemd/system-generators/podman-system-generator /usr/libexec/podman/quadlet 2>&1
command -v pasta slirp4netns
# ppsrun 로 (3절 이후) 확인
podman info | grep -Ei 'rootless|networkBackend|cgroupVersion|ociRuntime|graphDriverName|selinuxEnabled|logDriver|rootlessNetworkCmd'
```

| 항목 | 기준 | 판정 |
|---|---|---|
| Podman | **5.x 이상 권장**. RHEL 9.6 기본은 5.4.0(참고자료 13항, 중간 확신) | 4.9(Ubuntu 24.04): 14절 매트릭스상 [확인 필요]가 많아 **비권장**. 사용 시 8.9절 dryrun 을 통과해야 한다 |
| 네트워킹 | `networkBackend: netavark`, `aardvark-dns` 설치 | CNI 이면 이 설계의 이름 해석·Internal 동작을 보장할 수 없다(6.0 에서 CNI 제거) |
| rootless 네트워크 | 5.x 이상 `pasta`(= `passt` 패키지), 4.x 는 `slirp4netns` | 6.0 에서 slirp4netns 제거(참고자료 1항) |
| 방화벽 도구 | `nftables` 또는 `iptables` 존재 | rootlessport 가 원 출발지 IP 를 보존하려면 nft 또는 iptables 가 필요(참고자료 3항) |
| systemd | 기록만 한다 | `SetMountsDependency=Wants` 는 systemd 256 이상(참고자료 2-1). 이 문서는 쓰지 않는다 |
| quadlet 생성기 | 위 두 경로 중 하나가 존재 | 둘 다 없으면 Quadlet 미지원 → ADR-01 의 "바꾸는 조건" 적용 |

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
| `/home/ppsrun` | 20 GB 이상 | rootless 이미지·컨테이너 저장소가 여기에 있다. 홈이 작은 파티션이면 3.2절의 `storage.conf` 로 위치를 옮긴다 |

배분 [제안, 근거 약함 — 법령 사본 크기는 04 문서에서 확정]: pgdata 50 GB, law 50~150 GB, 이미지 저장소 20 GB, logs 20 GB, backup 150 GB, models 0~60 GB(LLM 을 같은 호스트에 둘 때). 백업은 **같은 디스크만으로 충분하지 않다**: 11.5절의 호스트 밖 복사를 반드시 계획한다.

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

### 2.6 6443 충돌 점검 (CON-03, CON-04, Q-09)

6443 은 Kubernetes API 서버(kube-apiserver)의 기본 포트다(참고자료 12항). 같은 호스트에 k3s·kubeadm·OpenShift·RKE2·MicroShift 가 있으면 충돌하므로 **구축 전과 구축 후 둘 다** 점검한다.

```bash
# 실행 계정: root(sudo)  — 프로세스 이름을 보려면 root 가 필요하다
ss -ltnp 'sport = :6443'                 # 출력이 없어야 한다
ss -ltnp | grep -E ':6443\b' || echo "6443 미사용"
ss -ltn | awk 'NR>1{print $4}' | sort -u # 사용 중인 모든 리슨 포트 기록(기존 서비스 목록)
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
| 모두 없음 | 통과(Q-09 기본 가정 "6443 을 쓰는 서비스 없음" 충족) |
| `ss` 에 6443 리슨이 있음 | **구축 중단.** 점유 프로세스와 소유 부서를 확인하고 (a) 기존 서비스 포트 변경 요청, (b) 6443 대신 다른 포트로 변경은 00 문서 개정이 필요하므로 기획 담당과 협의 |
| 쿠버네티스 계열 존재, 아직 6443 미사용 | 경고 기록. 향후 컨트롤 플레인이 올라오면 충돌하므로 운영 부서와 포트 사용 합의서를 남긴다 |
| 방화벽에 6443 이 이미 열려 있음 | 어떤 목적의 규칙인지 확인(구축과 무관한 허용이면 5.2절에서 대상을 좁힌다) |

### 2.7 subuid·subgid·사용자 네임스페이스 도구

```bash
# 실행 계정: root(sudo)
cat /etc/subuid /etc/subgid              # 기존 범위 기록 (ppsrun 범위가 겹치면 안 된다)
ls -l /usr/bin/newuidmap /usr/bin/newgidmap   # setuid(-rwsr-xr-x) 이어야 함
rpm -q shadow-utils
```

기준: 3.1절에서 `ppsrun` 에 **65,536 이상**의 겹치지 않는 범위를 준다. 기존 계정의 범위 끝 다음부터 시작한다.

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
# ppsrun 로 (3절 이후): auto-update 타이머가 켜져 있지 않아야 한다(P-02)
systemctl --user is-enabled podman-auto-update.timer 2>&1
```

### 2.9 점검 스크립트와 기록표

아래 스크립트는 핵심 항목만 PASS/WARN/FAIL 로 요약한다. 전체 출력은 `/srv/pps/backup/config/preflight-<날짜>.txt` 로 보관한다. (3절 이전에는 `/srv/pps` 가 없으므로 `/tmp` 에 저장 후 옮긴다.)

```bash
#!/bin/bash
# 실행 계정: root(sudo)  파일: /srv/pps/app/bin/pps-preflight.sh (3절 이후 배치) 또는 임시 위치
set -u
ok(){ echo "PASS  $*"; }; warn(){ echo "WARN  $*"; }; fail(){ echo "FAIL  $*"; RC=1; }
RC=0
[ "$(stat -fc %T /sys/fs/cgroup)" = "cgroup2fs" ] && ok "cgroup v2" || fail "cgroup v2 아님"
[ "$(sysctl -n user.max_user_namespaces)" -gt 0 ] && ok "user namespace" || fail "user namespace 0"
[ "$(getenforce)" = "Enforcing" ] && ok "SELinux Enforcing" || warn "SELinux $(getenforce)"
systemctl is-active --quiet firewalld && ok "firewalld active" || warn "firewalld 비활성"
if ss -ltn 'sport = :6443' | grep -q LISTEN; then fail "6443 이미 사용 중"; else ok "6443 미사용"; fi
command -v podman >/dev/null && ok "podman $(podman --version | awk '{print $3}')" || fail "podman 없음"
rpm -q netavark aardvark-dns passt container-selinux >/dev/null 2>&1 && ok "netavark/aardvark/passt/container-selinux" || fail "네트워크·SELinux 패키지 누락"
command -v nft >/dev/null || command -v iptables >/dev/null && ok "nft/iptables" || warn "nft/iptables 없음(원 IP 보존 영향)"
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
| OS·커널·Podman·netavark·aardvark-dns·passt·systemd 버전 | | |
| SELinux·firewalld 상태, 기존 AVC 건수 | | |
| 6443 점검 결과(ss·k8s 계열·방화벽) | | |
| 기존 리슨 포트 목록(CON-04 기준선) | | |
| NTP 서버·시간대·로케일 | | |
| 디스크·메모리·CPU | | |
| 외부 접근 시도 항목 정리 결과 | | |

**합격 기준**: 스크립트 FAIL 0건, 6443 점검 "없음", 기록표 작성 완료.

---

## 3. 서비스 계정 `ppsrun` 준비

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

- 근거: 로그인 없이 부팅 시 사용자 서비스를 올리려면 `loginctl enable-linger` 가 필요하다는 것이 RHEL 가이드다(참고자료 4항, 2차 근거). Podman 공식 man 페이지에서는 이 명령을 직접 확인하지 못했다. **합격은 15절 AT-21(재부팅 시험)로 확정한다.**
- 저널을 영속으로 둔다(재부팅 뒤에도 로그 열람, NFR-O-03). `ls /var/log/journal` 이 없으면:

```bash
# 실행 계정: root(sudo)
mkdir -p /var/log/journal && systemd-tmpfiles --create --prefix /var/log/journal
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nStorage=persistent\nSystemMaxUse=2G\nMaxRetentionSec=90day\nMaxFileSec=1week\n' > /etc/systemd/journald.conf.d/10-pps.conf   # 05 문서 10.3절과 같은 값 [제안]
systemctl restart systemd-journald
```

- (선택) cgroup 자원 제한(`Memory=`, `PidsLimit=`)이 rootless 에서 적용되려면 사용자 슬라이스에 컨트롤러가 위임되어야 한다. **[확인 필요]** 참고자료는 위임 절차를 다루지 않는다. 확인과 조치:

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
chmod 2770 /srv/pps/import/inbox                                          # 반입 담당(ppsops)이 파일을 넣는다
install -d -o ppsrun -g ppsrun -m 0700 /home/ppsrun/.config/containers/systemd /home/ppsrun/.config/systemd/user
ls -ld /srv/pps /srv/pps/*
```

| 경로 | 소유 | 모드 | 이유 |
|---|---|---|---|
| `/srv/pps/pgdata` | ppsrun:ppsrun | 0700 | DB 파일. PostgreSQL 은 데이터 디렉터리가 0700/0750 이 아니면 기동을 거부한다 |
| `/srv/pps/certs` | ppsrun:ppsrun | 0700 (개인키 0600) | 개인키 보호 |
| `/srv/pps/import/inbox` | ppsrun:ppsops | 2770 | 반입 담당자가 쓰기, `pps-worker` 가 읽기 |
| 그 외 `/srv/pps/*` | ppsrun:ppsops | 2750 | 운영자는 읽기만, 쓰기는 `ppsrun` |

P-03 에 따라 `keep-id` 로 컨테이너 UID 10001 이 호스트 `ppsrun` 에 대응하므로, 위 소유자 설정만으로 컨테이너가 읽고 쓴다. 대응이 동작하는지는 8.9절 시험(`podman unshare`)에서 확인한다.

#### SELinux 라벨 규칙

| 대상 | Quadlet `Volume=` 옵션 | 설명 |
|---|---|---|
| 한 컨테이너만 쓰는 경로(`pgdata`, `certs`, `logs/*`, `import`) | `:Z` | 비공유 라벨. 컨테이너 전용 MCS 범주가 붙는다 |
| 여러 컨테이너가 쓰는 경로(`law`: worker 쓰기·web 읽기, `models`) | `:z` | 공유 라벨 |
| 읽기 전용 설정(`app/proxy`, `certs`) | `:ro,Z` 또는 `:ro,z` | |

- **`/srv/pps` 상위(루트)나 홈 디렉터리 전체에 `:Z` 를 쓰지 않는다.** 시스템·홈 디렉터리 relabel 은 금지이고 필요하면 `label=disable` 을 쓰라는 것이 공식 문서의 경고다(참고자료 2-7). 리프 디렉터리만 마운트한다.
- `:Z` 는 컨테이너가 시작될 때마다 트리 전체를 재귀 relabel 한다. `law/` 처럼 파일이 많은 경로는 시작이 느려질 수 있으므로 `:z` 를 쓰고, 그래도 느리면 `semanage fcontext` + `restorecon` 으로 영구 라벨을 주는 대안을 검토한다 **[확인 필요: 참고자료 7항, semanage 절차는 공식 문서로 확인하지 못함]**.
- Quadlet 의 `Volume=` 이 `z/Z/U` 를 그대로 전달하는지는 문서 서술이 없으므로 **8.9절 dryrun 출력에서 `--volume ...:Z` 가 보이는지 확인**한다(참고자료 2-7, 4항 5번).

### 3.4 관리자 → `ppsrun` 실행 래퍼 (`pps-as`)

`sudo -iu ppsrun` 만으로는 사용자 systemd 버스에 접속하지 못해 `systemctl --user` 가 실패한다("Failed to connect to bus"). 아래 래퍼를 둔다. (`machinectl shell ppsrun@` 도 대안이지만 `systemd-container` 패키지가 필요하다 **[확인 필요]**.)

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
| `pps-back` | `Internal=true` | `pps-web`, `pps-worker`, `pps-db`, `pps-llm` | 10.89.61.0/24 (예시) | DB·배치·LLM. 호스트 밖으로 나가는 경로 없음 |
| `pps-egress` | 일반 bridge, **필요할 때만** | `pps-worker` | 10.89.62.0/24 [제안: 00 문서에 대역 없음] | 별도 GPU 호스트의 LLM, 옵션 B(FR-J-06) |

```mermaid
flowchart LR
  subgraph F["pps-front (일반 bridge)"]
    proxy["pps-proxy"]
    web["pps-web"]
  end
  subgraph B["pps-back (Internal=true)"]
    web2["pps-web (같은 컨테이너)"]
    db["pps-db"]
    worker["pps-worker"]
    llm["pps-llm"]
  end
  subgraph E["pps-egress (선택)"]
    worker2["pps-worker (같은 컨테이너)"]
  end
  proxy --> web
  web2 --> db
  worker --> db
  worker --> llm
  worker2 -.->|"방화벽으로 허용 대상 하나"| ext["별도 GPU 호스트 LLM"]
```

연결 규칙: `pps-proxy` 는 `pps-front` 에만, `pps-db` 는 `pps-back` 에만, `pps-web` 은 둘 다, `pps-worker` 는 `pps-back`(필요 시 + `pps-egress`)에 붙인다. 대역은 예시이므로 **사내 대역과 겹치지 않는지 확인**한다.

```bash
# 실행 계정: root(sudo) 또는 ppsrun — 사내 라우팅 대역과 충돌 확인
ip -4 route | grep -E '10\.89\.(60|61|62)\.' || echo "겹침 없음"
ip -4 addr | grep -E 'inet 10\.89\.' || echo "호스트 인터페이스 겹침 없음"
# 겹치면 Subnet 값을 바꾸고(예: 10.99.60.0/24) 00 문서 3.2절의 예시 대역 개정을 요청한다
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
# pps-egress.network   (필요할 때만 만든다. 기본 구성에서는 만들지 않는다)
[Unit]
Description=PPS egress network (pps-worker to one allowed external host)

[Network]
NetworkName=pps-egress
Subnet=10.89.62.0/24
Gateway=10.89.62.1
```

- 확인된 키: `NetworkName=`, `Internal=`(참고자료 3항, 3-1). **`Subnet=`, `Gateway=` 는 참고자료에서 확인하지 못했으나**, 개발 PC 의 Podman 6.2.1 dryrun 에서 `podman network create --subnet … --gateway …` 로 변환됨을 확인했다(8.9절). 5.4·4.9 에서는 **[확인 필요]** 이고 `podman network create` 에 대응 옵션이 있으나(참고자료 S9) Quadlet 키 이름은 운영 호스트의 8.9절 dryrun 으로 확인한다. 키를 모르면 유닛이 생성되지 않으므로 그 경우 `Subnet=`·`Gateway=` 줄을 빼고 Podman 이 배정한 대역을 `podman network inspect pps-front` 로 기록해 4.1절 표와 방화벽 규칙에 반영한다.
- 생성되는 서비스 이름은 `pps-front-network.service`, `pps-back-network.service` 다(참고자료 2-4: `x.network` → `x-network.service`). `.container` 의 `Network=pps-front.network` 줄이 의존성을 자동 생성한다(참고자료 2항).

### 4.3 이름 해석

- 사용자 정의 네트워크는 DNS(aardvark-dns)가 기본 활성이고 컨테이너 이름이 항상 등록된다(참고자료 3항). 컨테이너 이름은 `ContainerName=` 으로 고정한다(미지정이면 `systemd-%N`: 참고자료 2-2).
- 접속 주소: 프록시 → `pps-web:8080`, 웹·배치 → `pps-db:5432`, 배치 → `pps-llm:8000`. IP 를 설정에 쓰지 않는다.
- `Internal=true` 네트워크의 aardvark-dns 는 컨테이너 이름만 해석하고 나머지는 NXDOMAIN 이다(참고자료 3항). 따라서 `pps-back` 에서는 외부 이름 해석도 되지 않는다(의도된 동작).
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
| V-NET-06 | DB·웹·LLM 이 호스트에 게시되지 않음 | `ss -ltnp \| grep -E ':(5432\|8080\|8000\|8443)\b'` | 출력 없음. `ss -ltnp` 에서 ppsrun 의 리슨은 6443 하나 |
| V-NET-07 | worker → LLM(같은 호스트 `pps-llm` 을 쓰는 경우) | `podman exec pps-worker curl -fsS --max-time 5 http://pps-llm:8000/health` | 성공(경로는 LLM 이미지의 헬스 경로로 바꾼다) |
| V-NET-08 | web 재기동 후 proxy 가 새 IP 로 연결 | `systemctl --user restart pps-web` 뒤 30초 이내 `curl` 6443 | 200 (프록시 재시작 없이). 실패 시 `Requires=` 전파로 프록시가 같이 재시작되는지 확인 |
| V-NET-09 | 대역 정합 | `podman network inspect pps-front pps-back \| grep -Ei 'subnet\|internal\|gateway'` | 4.1절 표와 같음, `pps-back` 은 `"internal": true` |
| V-NET-10 | pps-front 아웃바운드 거부 | 4.6절 | 허용 목록 밖은 차단되고 카운터가 증가 |

V-NET-05 가 실패하고 나머지는 통과하는 경우의 원인 후보는 5.2~5.3절(방화벽, SELinux)이다.

### 4.6 `pps-front` 의 아웃바운드 기본 거부 (호스트 방화벽)

목적: 침해된 `pps-proxy`·`pps-web` 이 호스트 밖으로 연결하지 못하게 한다(NFR-S-05). **rootless Podman 의 컨테이너 아웃바운드를 호스트 방화벽으로 제어하는 공식 절차는 참고자료에서 확인하지 못했다. [확인 필요]** 아래는 후보 방식 3개와 검증 절차이며, 현장에서 **검증을 통과한 방식 하나를 채택**하고 AT-19 로 확정한다.

배경(동작 원리 [추정]): rootless 컨테이너의 bridge 는 `ppsrun` 의 사용자 네임스페이스 안 네트워크 네임스페이스에 있고, 호스트 밖으로 나가는 패킷은 `pasta`(5.x 이상) 프로세스가 `ppsrun` 소유 소켓으로 내보낸다(참고자료 3항: rootless 기본 pasta). 따라서 호스트에서는 **"UID 가 `ppsrun` 인 프로세스가 만든 아웃바운드 연결"**로 보일 가능성이 높다. 같은 이유로 `FORWARD` 체인이 아니라 `OUTPUT` 체인을 보게 된다.

| 방식 | 내용 | 장점 | 한계 |
|---|---|---|---|
| **A. 앞단 네트워크 방화벽(권고 1순위)** | 서비스 호스트의 아웃바운드를 NTP·DNS·내부 CA/레지스트리·(선택)LLM 호스트만 허용하도록 네트워크 장비·보안 그룹에서 제한 | 호스트 침해와 무관하게 동작. 컨테이너·호스트 모두 보호 | 인프라 부서 요청 필요. 4.1절 대역은 호스트 NAT 뒤라 출발지는 호스트 IP 하나 |
| **B. 호스트 nftables, UID 기반 `output` 규칙** | `meta skuid` 로 `ppsrun` 소유 연결만 허용 목록에 한정 | 호스트에서 독립 시행 | 컨테이너별 구분 불가(모든 컨테이너가 같은 UID). `pps-egress` 로 허용한 대상은 `pps-web` 도 이론상 닿는다(포트로 한정). pasta 의 소켓 UID 가 기대대로인지 검증 필요 |
| C. rootless netns 안의 nft 규칙 | `podman unshare --rootless-netns` 로 들어가 `pps-front` 출발 트래픽 차단 | 컨테이너 대역으로 구분 가능 | 네임스페이스가 재생성될 때마다 규칙을 다시 넣는 장치 필요, 참고자료 미확인. **채택하지 않는다** |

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
    # pps-egress 를 쓰는 경우에만 한 줄 추가: 별도 GPU 호스트의 주소:포트 하나
    # ip daddr <LLM 호스트 IP> tcp dport <LLM 포트> accept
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

DNS 주의: 컨테이너가 외부 이름을 조회하면 aardvark-dns 가 호스트의 상위 DNS 로 전달할 수 있다(`pps-front` 는 Internal 이 아님). 방식 B 의 허용 목록에는 내부 DNS 만 넣어, 터널링 등 외부 조회를 막는다.

### 4.7 `pps-egress` 를 써야 하는 경우와 절차

| 경우 | 설정 | 호스트 방화벽 |
|---|---|---|
| LLM 서버가 별도 GPU 호스트(Q-05) | `pps-worker.container` 에 `Network=pps-egress.network` 줄을 **추가**(8.6절 주석 해제). `LLM_BASE_URL=https://<GPU 호스트>:<포트>/v1` | `<GPU 호스트 IP>`의 `<포트>` **하나만** 허용(방식 A 또는 B) |
| 옵션 B: 화이트리스트 프록시 경유 법령 수집(FR-J-06, ADR-04) | 동일. `pps-worker` 의 아웃바운드 프록시 주소를 환경 파일에 지정 | 프록시 주소:포트 하나만 허용. 법제처 호스트는 프록시가 제한 |
| 사내 LDAP/AD 인증(Q-06, 02 F-06) | `pps-egress` 를 **쓰지 않는다**. `pps-web` 이 이미 `pps-front` 에 있으므로 `PPS_LDAP_URL=ldaps://<LDAP 서버>:636` 만 지정 | `<LDAP 서버 IP>` 의 636/tcp 한 줄 허용(4.6절 방식 A 또는 B). 내부 CA 루트가 이미지·JVM 신뢰 저장소에 있어야 한다(7.4절) |
| 기본 구성(같은 호스트 `pps-llm`, 법령은 반입) | **만들지 않는다** | 규칙 불필요 |

주의: `Internal=true` 네트워크는 호스트 밖으로 나갈 수 없으므로, 별도 호스트의 LLM 은 `pps-back` 만으로 닿지 않는다(00 문서 3.2절). 개발 PC 의 Ollama 시험도 같은 이유로 `pps-egress` 형태가 필요하다(13절).

---

## 5. 6443 게시

### 5.1 프록시 PublishPort

`pps-proxy.container`(8.7절)의 한 줄이 호스트 6443 을 만든다.

```ini
PublishPort=6443:8443
```

- 호스트에 NIC 가 여러 개이면 서비스용 인터페이스 IP 로 좁힌다: `PublishPort=<서비스 IP>:6443:8443` [권고]. 형식은 참고자료 3항(`PublishPort=127.0.0.1:8080:80` 과 같은 형식)과 같다. IP 를 생략하면 모든 주소에 바인딩된다.
- 게시 방식: rootless 의 사용자 정의 bridge 는 기본 `rootlessport` 가 포트를 전달한다(참고자료 3항). 호스트에서는 `ppsrun` 소유 프로세스가 6443 을 리슨한다.
- 컨테이너 내부 포트를 8443(1024 이상)으로 두므로 `NET_BIND_SERVICE` 도 필요 없다(참고자료 3-5 주석).
- 6443 외에 `PublishPort=` 를 가진 유닛이 없어야 한다(CON-03). 확인: `grep -R PublishPort ~/.config/containers/systemd/` 결과가 한 줄.

### 5.2 방화벽 개방 (firewalld)

rootless 는 호스트의 `ppsrun` 프로세스가 6443 을 리슨하므로(NAT 가 아니라 **로컬 입력 트래픽**) 호스트 방화벽의 입력 규칙이 6443 을 허용해야 한다 [추정].

> **[확인 필요]** firewalld 에서 6443/tcp 를 여는 공식 절차와 Podman 6.0 의 nftables 드라이버와의 상호작용은 참고자료가 확인하지 못했다(참고자료 4항 1번). 아래 명령은 일반적으로 쓰이는 firewalld 명령이며 근거 있는 사실로 취급하지 않는다. 적용 뒤 **반드시 5.5절 시험으로 확인**한다.

```bash
# 실행 계정: root(sudo)
firewall-cmd --get-active-zones
ZONE=<서비스 NIC 의 존>                                         # 예: internal, public
# (1) 사용자 대역에서만 허용 [권고]
firewall-cmd --permanent --zone=$ZONE --add-rich-rule='rule family="ipv4" source address="<사용자 대역>/<마스크>" port port="6443" protocol="tcp" accept'
# (2) 대역 제한이 불가능하면 포트 전체 허용
# firewall-cmd --permanent --zone=$ZONE --add-port=6443/tcp
firewall-cmd --reload
firewall-cmd --zone=$ZONE --list-all | grep -E '6443|rich'
```

| 확인 | 기대 |
|---|---|
| 허용 범위 | 사용자 대역만(가능한 경우). 관리 대역에서 시험 |
| 다른 서비스 | 기존 규칙이 변하지 않음(2.3절 기록과 `diff`) |
| 방화벽 변경 승인 | 변경관리 절차 번호를 점검 기록표에 남긴다 |

### 5.3 SELinux 점검 (ausearch)

rootless 로 6443 을 바인딩할 때의 SELinux 이슈는 **근거 없음**이다. 6443 은 sysctl 제한 대상이 아니고, 6443 의 SELinux 포트 타입은 확인하지 못했다(참고자료 2-7). 유닛을 기동한 뒤 직접 검증한다.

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
| `name_bind` 거부(6443) | `audit2why` 가 제시한 포트 타입을 보안 담당자와 확정해 `semanage port -a -t <타입> -p tcp 6443` 을 변경관리 후 적용. 타입을 임의로 정하지 않는다 |
| 볼륨 접근 거부(`container_file_t`) | 3.3절 라벨 규칙 재확인(`:Z`/`:z`), 마운트 경로 확인 |
| 허용 정책 모듈(`audit2allow -M`)로 우회 | 마지막 수단. 생성된 규칙을 보안 담당자가 검토하기 전에는 적용하지 않는다 |

### 5.4 호스트에서의 확인

```bash
# 실행 계정: root(sudo)
ss -ltnp 'sport = :6443'                       # users:(("rootlessport",pid=...)) 형태, ppsrun 소유
ss -ltnp | grep -c LISTEN                      # 2.6절 기준선 + 6443 한 개
pps-as podman ps --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'   # pps-proxy 만 0.0.0.0:6443->8443/tcp
pps-as podman port pps-proxy
```

### 5.5 클라이언트 접속 확인

클라이언트 PC(사용자 대역의 별도 장비)에서 수행한다. 내부 CA 루트는 클라이언트의 신뢰 저장소 또는 `--cacert` 로 지정한다.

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

접근 로그·감사 로그(FR-A-04)에 사용자 PC 의 IP 가 남아야 한다. rootlessport 는 원격 TCP 연결의 출발지 IP 를 보존하지만(nft 또는 iptables 필요), **같은 호스트·loopback 에서의 시험은 변환된 IP 가 나올 수 있다**(참고자료 3항, 2-3).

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
| 포트 | **인증서는 포트와 무관**하다. 6443 은 SAN 에 쓰지 않는다 |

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
- 평문 HTTP 를 6443 으로 보낸 요청은 [05 §4.2](05_보안_운영_설계.md)의 기본(거부 또는 400)에 따라 프록시가 `400` 으로 답한다(7.5절 `error_page 497`). 사용자 편의를 위해 `https://…:6443` 으로 301 을 돌려주는 방식도 nginx 에서 가능하나, 05 문서가 리다이렉트를 **[확인 필요]**로 두었으므로 승인 뒤에만 바꾼다.
- 80/443 포트는 열지 않는다(CON-03). "http 로 접속하면 안내"가 필요하면 기존 서비스의 웹 서버 쪽 몫이다.

### 6.5 HSTS 와 쿠키

- `Secure` 쿠키는 앱이 설정한다(NFR-S-02, 원본 [ARCH-07](../01_소스분석/07_아키텍처_기술스택_보안점검.md)). 프록시는 `X-Forwarded-Proto: https` 를 전달해 앱이 HTTPS 로 인식하게 한다.
- **HSTS(P-06)**: `Strict-Transport-Security` 는 포트가 아니라 **호스트 이름**에 적용된다. 같은 FQDN 의 다른 포트에 평문 HTTP 서비스가 있으면(CON-04) 브라우저가 그 접속을 막는다. 따라서 [05 §4.1](05_보안_운영_설계.md)에 맞춰 **처음 2주(시범 운영)는 `max-age=300`** 으로 시작하고 인증서·접속 문제가 없음을 확인한 뒤 `31536000`(1년)으로 올린다. `includeSubDomains`·`preload` 는 쓰지 않는다. 같은 FQDN 에 평문 서비스가 있는지(Q-09·Q-10) 먼저 확인한다. 설정은 7.5절의 `headers-*.conf` 에 있다.

### 6.6 인증서 상태 확인(OCSP/CRL) 비활성의 근거

1. **OCSP stapling**(`ssl_stapling on`)은 서버가 CA 의 OCSP 응답기(인증서의 AIA 주소)에 접속해야 한다. 폐쇄망에서 응답기가 없거나 인터넷 주소이면 접속이 실패해 경고 로그와 지연만 만든다(CON-01: 런타임 외부 호출 0). 그래서 `ssl_stapling off`, `ssl_stapling_verify` 도 쓰지 않는다.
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
- 교체 후: `openssl s_client -connect <호스트 FQDN>:6443 -servername <호스트 FQDN> </dev/null 2>/dev/null | openssl x509 -noout -dates -serial` 로 새 인증서를 확인한다. 실패하면 `backup/config/certs-<시각>` 을 되돌리고 같은 reload.
- 클라이언트 신뢰 저장소의 **루트 CA 가 바뀌는 경우**는 별도 일정(배포 담당)이 필요하다.

---

## 7. 이미지

### 7.1 이미지 목록과 베이스 후보

이름 규약(00 문서 3.2절): `registry.internal/pps/<이름>:<버전>`, 내부 레지스트리가 없으면 `localhost/pps/<이름>:<버전>`. 버전은 날짜+빌드 번호(`YYYYMMDD-NN`, 예 `20261216-01`)이고, 운영 유닛은 **다이제스트로 고정**한다(7.2절).

| 이미지 | 컨테이너 | 역할 | 베이스 후보 [제안, 발주처 승인 필요] | 실행 UID |
|---|---|---|---|---|
| `pps/proxy` | `pps-proxy` | nginx, 정적 파일(CSS·JS·글꼴·pdf.js), 보안 헤더 | nginx 안정 계열 alpine(`nginxinc/nginx-unprivileged` 계열) 또는 UBI 9 nginx | 10001 |
| `pps/web` | `pps-web` | Java/Spring Boot SSR(ADR-07) | Eclipse Temurin 21 JRE 또는 UBI 9 openjdk-21-runtime | 10001 |
| `pps/worker` | `pps-worker` | Python 배치·분석(ADR-07) | Python 3.12 slim 또는 UBI 9 python-312 | 10001 |
| `pps/db` | `pps-db` | PostgreSQL | postgres 공식 이미지 Debian 계열(16 LTS 이상 [제안]) 위에 로케일·초기화 스크립트·기동 인자만 얹음 | 999 |
| `pps/llm` | `pps-llm`(선택) | OpenAI 호환 추론 서버 | 서빙 소프트웨어는 [04](04_데이터_AI파이프라인_설계.md)에서 선정(vLLM, llama.cpp 서버, Ollama 등). 8000 포트에서 OpenAI 호환 API 를 내면 이 문서의 유닛 틀을 쓴다 | 이미지 규약 |

- 버전 번호(Java 21, Python 3.12, PostgreSQL 16)는 **제안**이다. 발주처의 승인 소프트웨어 목록(Q-07, Q-08)과 지원 기간을 확인해 고정한다.
- 5개 이미지는 **같은 태그의 한 릴리스 세트**로 빌드·반입한다. `release-<태그>.manifest`(10.3절)가 세트의 단위다.
- PostgreSQL 이미지는 주 버전이 바뀌면 `PGDATA` 기본 경로나 데이터 레이아웃이 달라질 수 있다. 이 문서는 `PGDATA` 를 환경 변수로 **명시**하고(7.4절 `pps-db.env`), 주 버전 상향은 덤프·복원으로 한다(11.6절) **[확인 필요: 대상 이미지 문서]**.

### 7.2 다이제스트 고정 정책

1. **베이스 이미지**: Containerfile 의 `FROM` 은 태그가 아니라 `@sha256:` 다이제스트로 쓴다. 베이스 갱신은 보안 공지에 따라 의도적으로 한다.
2. **릴리스 이미지**: 빌드 직후 매니페스트 다이제스트와 이미지 ID 를 `release-<태그>.manifest` 에 기록한다(10.3절).
3. **운영 유닛**: `Image=registry.internal/pps/web@sha256:<다이제스트>` 형식(참고자료 3-3 의 예와 같다). 사람이 읽는 태그는 유닛 주석에 적는다.
4. **반입 후 비교**: 형식 변환이 개입하면 다이제스트가 달라질 수 있다(참고자료 2-5). 반입 전 값을 기록하고 반입 후 같은지 비교한다.
   - 같으면: 위 3번대로 `@sha256` 고정.
   - 다르면(예: `podman load` 경로에서 매니페스트가 재구성되는 경우 **[확인 필요]**): 로컬 태그 `localhost/pps/web:<태그>` 로 고정하고, **이미지 ID**(`podman image inspect --format '{{.Id}}'`)를 매니페스트와 비교하는 것을 기동 전 검사로 한다. 내부 레지스트리 경로(`skopeo copy --preserve-digests`)는 다이제스트가 유지되는지 시험한다.
5. **태그 재사용 금지**: 같은 `<태그>` 를 다른 내용으로 다시 빌드하지 않는다. 수정은 빌드 번호를 올린다.
6. 고정과 `podman auto-update` 는 양립하지 않는다(참고자료 2-4). 그래서 P-02 에 따라 사용하지 않고, `podman-auto-update.timer` 가 꺼져 있는지 2.8절에서 확인한다.

### 7.3 외부 의존 제거 점검표 (CON-01, NFR-O-05)

| 의존 | 원본 관찰 | 폐쇄망 처리 | 반입 방법 |
|---|---|---|---|
| 글꼴 | `noto-sans-kr.css` 253,612바이트, @font-face 372개(124조각×3굵기), woff2 파일은 별도 경로([07 §8.3](../01_소스분석/07_아키텍처_기술스택_보안점검.md), [08 §11.1](../01_소스분석/08_프런트엔드_접근성.md)) | `pps-proxy` 이미지에 woff2 와 CSS 를 포함. 외부 글꼴 서버 참조 0 | 인터넷 영역에서 OFL 라이선스 파일과 함께 빌드 컨텍스트에 포함 |
| pdf.js | 법령 별표·서식 PDF 를 보는 뷰어, 같은 출처 iframe([03 §법령 모달](../01_소스분석/03_AI리포트_영향업종_검토.md), `viewer.html` 67,729바이트) | `pps-proxy` 이미지에 번들 포함, 버전 고정, 뷰어 CSP 는 같은 출처만(7.5절). `file=` 인자는 같은 출처 경로만 허용([ARCH-13](../01_소스분석/07_아키텍처_기술스택_보안점검.md)) | 번들 버전·해시를 `release-<태그>.manifest` 에 기록 |
| 타임존 데이터 | - | 이미지에 tzdata 포함, `TZ=Asia/Seoul`(7.4절). JVM 은 자체 tzdata | 베이스 이미지에 포함됨을 빌드 시 확인(`ls /usr/share/zoneinfo/Asia/Seoul`) |
| 로케일 | - | `ko_KR.UTF-8`: db 이미지(`locales` 설치 후 `localedef`), 호스트 `glibc-langpack-ko` | 인터넷 영역 빌드에서 설치 |
| CA 인증서 | - | 내부 CA 루트를 이미지의 신뢰 저장소(및 JVM `cacerts`)에 추가(LDAPS·LLM HTTPS 용). 공용 CA 번들 갱신 호출 없음 | `ca-root.pem` 을 빌드 컨텍스트에 포함 |
| 법령 링크 | 법령명 링크 279건이 `www.law.go.kr` 새 창([ARCH-14](../01_소스분석/07_아키텍처_기술스택_보안점검.md)) | 외부 링크 제거 또는 내부 사본 화면(02·06 결정) | - |
| 패키지(maven, pip) | - | 이미지 안에서 설치하지 않는다. 빌드는 인터넷 영역(또는 사내 미러)에서 하고 결과 이미지만 반입 | 빌드 서버 책임 |
| 모델 가중치 | - | `/srv/pps/models` 에 반입 파일로 둔다. 기동 시 외부 다운로드 금지(`HF_HUB_OFFLINE=1` 등 서빙 SW 의 오프라인 설정, 04 문서) | 승인 매체, 해시 검증 |
| 업데이트 확인 | - | JVM·Python·nginx·pdf.js·서빙 SW 의 업데이트 확인·텔레메트리 비활성. 이미지 기동 후 외부 연결 시도 0 확인(AT-36) | - |
| 인증서 상태 확인 | - | 6.6절 | - |
| 시간 동기 | - | 내부 NTP(2.5절) | - |

### 7.4 Containerfile 예시

공통 규칙: 비루트 UID 10001, 읽기 전용 루트에서 동작(쓰기는 `/tmp`와 마운트 경로), 불필요한 셸 도구를 늘리지 않되 헬스체크·점검에 필요한 `curl`, `iproute2` 는 포함, 로케일·타임존 설정, 빌드 인자로 다이제스트 주입. **`HEALTHCHECK` 지시자는 OCI 형식 빌드에서 무시될 수 있으므로 쓰지 않고 Quadlet 의 `HealthCmd=` 로 정의한다 [확인 필요]**.

```dockerfile
# Containerfile.web  — 인터넷 영역(또는 사내 미러가 있는 빌드 서버)에서 빌드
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
ENTRYPOINT ["python", "-m", "pps_worker"]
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
- `pps-web.env` 의 `APP_CONTEXT_PATH=/pps-industry`(00 문서 3.1절), `pps-worker.env` 의 `LLM_BASE_URL=http://pps-llm:8000/v1` 등 변수명은 **예시**이며 06 개발 문서와 맞춘다. 비밀은 파일 경로(`*_FILE`)로만 준다(9절).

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
        error_page 497 =400 @plain_http;                     # 평문 HTTP 로 6443 에 온 요청: 400 (05 §4.2). 301 리다이렉트는 승인 뒤: `error_page 497 =301 https://$host:6443$request_uri;`
        location @plain_http { default_type text/plain; return 400 "HTTPS 로 접속하십시오: https://<호스트 FQDN>:6443/\n"; }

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

위치: `/home/ppsrun/.config/containers/systemd/` (참고자료 2항: rootless 유닛 위치). 파일을 만든 뒤 `systemctl --user daemon-reload` 가 생성기를 실행한다.

| 파일 | 만들어지는 서비스 | 필수 | 절 |
|---|---|---|---|
| `pps-front.network` | `pps-front-network.service` | 필수 | 4.2 |
| `pps-back.network` | `pps-back-network.service` | 필수 | 4.2 |
| `pps-egress.network` | `pps-egress-network.service` | 선택 | 4.2, 4.7 |
| `pps-worktmp.volume` | `pps-worktmp-volume.service` | 필수 | 8.3 |
| `pps-llmcache.volume` | `pps-llmcache-volume.service` | `pps-llm` 사용 시 | 8.3 |
| `pps-db.container` | `pps-db.service` | 필수 | 8.4 |
| `pps-web.container` | `pps-web.service` | 필수 | 8.5 |
| `pps-worker.container` | `pps-worker.service` | 필수 | 8.6 |
| `pps-proxy.container` | `pps-proxy.service` | 필수 | 8.7 |
| `pps-llm.container` | `pps-llm.service` | 선택 | 8.8 |

### 8.2 설계 원칙과 사용한 키

| 원칙 | 구현 | 근거 |
|---|---|---|
| 호환(NFR-C-03) | 아래 표의 "확인" 열이 `참고자료`인 키를 우선 쓰고, `[확인 필요]` 키는 8.9절 dryrun 에서 해석되는지 보고 쓴다. **모르는 키가 있으면 유닛이 생성되지 않는다** | 00 문서 3.3절 호환 규칙 |
| 기동 순서 | `After=`/`Requires=` + DB·웹에 `HealthCmd` + `Notify=healthy`. "기동 순서"이지 "쿼리 가능" 보장은 아니므로 헬스체크가 쿼리 가능 여부를 본다 | 참고자료 2-2 (정확한 시퀀스는 대상 서버에서 확인: 8.9절) |
| 재시작 | `Restart=always`, `RestartSec=5s`, 헬스 실패는 `HealthOnFailure=kill` → systemd 가 재시작 | 참고자료 2-4 |
| 자원 | 컨테이너마다 `Memory=`, `PidsLimit=` 명시. CPU 상한은 직접 대응 키가 확인되지 않아 기본 미사용(필요 시 `PodmanArgs=--cpus=N`, cpu 컨트롤러 위임 필요) | 참고자료 2-9, 3.2절 |
| 최소 권한 | `ReadOnly=true`, `Tmpfs=/tmp`, `DropCapability=ALL`, `NoNewPrivileges=true`(기본 false 이므로 명시), 비루트 `User=` | 참고자료 2-9 |
| 비밀 | `Secret=...,type=mount` 로 파일 주입. 환경 변수로 비밀을 주지 않는다 | 9절 |
| 이미지 | `Image=...@sha256:` 고정, 폐쇄망이므로 로컬 적재 우선. `AutoUpdate=` 미사용 | 7.2절, P-02 |

| 키 | 용도 | 확인 |
|---|---|---|
| `[Container]` `Image`, `ContainerName`, `Network=x.network`, `PublishPort`, `EnvironmentFile`, `Volume=`, `Secret=`, `Tmpfs`, `ReadOnly`, `NoNewPrivileges`, `DropCapability`, `AddCapability`, `Memory`, `PidsLimit`, `User`, `Group`, `UserNS`, `HealthCmd/Interval/Retries/StartPeriod/Timeout/OnFailure`, `Notify=healthy`, `SecurityLabelDisable`, `AddDevice` | 컨테이너 정의 | 참고자료 3, 4, 9, 10항 |
| `[Unit]` `After`, `Requires`, `Description` / `[Service]` `Restart`, `TimeoutStartSec` / `[Install]` `WantedBy=default.target` | 순서·재시작·부팅 | 참고자료 2항, 3-3 |
| `[Network]` `NetworkName`, `Internal` / `[Volume]` `VolumeName` | 네트워크·볼륨 | 참고자료 3-1, 3-2 |
| `[Network]` `Subnet`, `Gateway` | 대역 고정 | 6.2.1 dryrun 에서 변환 확인(8.9절). 5.4·4.9 는 **[확인 필요]** |
| `UserNS=keep-id:uid=<n>,gid=<n>` 의 옵션 부분 | 호스트 `ppsrun` ↔ 컨테이너 UID 대응 | 6.2.1 dryrun 에서 `--userns keep-id:uid=,gid=` 로 변환 확인(`keep-id` 자체는 참고자료 9항). **실제 소유자 대응은 미확인**, 5.4·4.9 는 **[확인 필요]** |
| `Secret=` 의 `uid=`,`gid=`,`mode=` | 시크릿 파일 소유·권한 | 참고자료 6항(`podman run --secret`) + 6.2.1 dryrun 에서 옵션이 `--secret` 인자로 전달됨을 확인. 파일 권한 동작은 미확인, 5.4·4.9 는 **[확인 필요]** |
| `Volume=` 의 `:Z`, `:z`, `:ro`, `,U` 전달 | SELinux 라벨 | 참고자료 7항(podman run) + 6.2.1 dryrun 에서 `:Z`, `:z`, `:ro,z` 가 `-v` 인자로 전달됨을 확인(`,U` 는 시험하지 않음). 5.4·4.9 는 **[확인 필요]** |
| `Pull=never`(선택) | 폐쇄망에서 이미지가 없을 때 레지스트리 접속 시도 방지 | 6.2.1 dryrun 에서 `--pull never` 로 변환 확인. 5.4·4.9 는 **[확인 필요]**(대체 `PodmanArgs=--pull=never` 는 시험하지 않음) |
| `AddDevice=nvidia.com/gpu=all` | GPU(CDI) | 참고자료 10항 + 6.2.1 dryrun 에서 `--device nvidia.com/gpu=all` 로 변환 확인. **실제 GPU 사용은 미검증** |
| `LogDriver=journald` | 컨테이너 로그를 사용자 저널로(05 문서 8.1절) | 6.2.1 dryrun 에서 `--log-driver journald` 로 변환 확인. 5.4·4.9 는 **[확인 필요]**, 대체 `PodmanArgs=--log-driver=journald` |

### 8.3 볼륨 유닛

00 문서의 데이터는 호스트 경로(`/srv/pps/*`)로 바인드 마운트한다(운영자가 백업·점검하기 쉽다). Podman 관리 볼륨은 **호스트에서 열어볼 필요가 없는 대용량 임시 공간**에만 쓴다.

```ini
# pps-worktmp.volume : pps-worker 작업 공간(법령 패키지 풀기, 분석 중간 산출물). 백업 대상 아님
[Volume]
VolumeName=pps-worktmp
```

```ini
# pps-llmcache.volume : pps-llm 캐시(컴파일 커널 등). pps-llm 을 쓸 때만. 백업 대상 아님
[Volume]
VolumeName=pps-llmcache
```

- 이름 있는 볼륨은 바인드 마운트보다 권한 문제가 적다(참고자료 2-8). `pgdata` 를 이름 있는 볼륨으로 바꾸는 대안도 가능하나, 00 문서의 `/srv/pps/pgdata` 규약과 운영자 접근성을 위해 바인드 마운트를 택했다(이 문서 결정, 00 과 충돌 시 conflicts 로 보고).
- 6.0 부터 `podman volume prune` 은 기본이 미사용 **익명** 볼륨만이다(참고자료 1항). 그래도 이름 있는 볼륨을 `--all` 로 지우지 않는다.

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
Memory=8g
PidsLimit=512

# 쿼리 가능할 때만 healthy. 소켓은 /tmp (Containerfile.db 의 unix_socket_directories)
HealthCmd=pg_isready -U pps_admin -d pps -h /tmp
HealthInterval=15s
HealthRetries=5
HealthStartPeriod=60s
HealthTimeout=5s
HealthOnFailure=kill
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). 모르는 키이면 PodmanArgs=--log-driver=journald 로 바꾼다 [확인 필요: 5.4·4.9]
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
- `Notify=healthy` 이므로 최초 initdb 가 끝나 `pg_isready` 가 성공할 때까지 서비스가 "시작 중"이다. 데이터가 크거나 느린 디스크에서는 `TimeoutStartSec` 를 늘린다.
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
After=pps-db.container
Requires=pps-db.container

[Container]
ContainerName=pps-web
Image=registry.internal/pps/web@sha256:<다이제스트>
#Pull=never
Network=pps-front.network
Network=pps-back.network
EnvironmentFile=/srv/pps/app/env/pps-web.env
Volume=/srv/pps/law:/data/law:ro,z
Volume=/srv/pps/logs/web:/var/log/pps:Z
# 05 §8.2: 관리 화면이 status.json 을 읽는다(읽기 전용, 호스트 타이머가 쓴다). 유닛 파일에서 주석은 반드시 줄 맨 앞에 쓴다(줄 끝 주석은 값에 포함된다)
Volume=/srv/pps/logs/monitor:/var/log/pps-monitor:ro,z
Secret=pps_db_web_password,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_session_key,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_audit_hmac_key,type=mount,uid=10001,gid=10001,mode=0400
#Secret=pps_ldap_bind_password,type=mount,uid=10001,gid=10001,mode=0400

UserNS=keep-id:uid=10001,gid=10001
User=10001
Group=10001
ReadOnly=true
Tmpfs=/tmp
NoNewPrivileges=true
DropCapability=ALL
Memory=4g
PidsLimit=512

HealthCmd=/app/healthcheck.sh
HealthInterval=15s
HealthRetries=4
HealthStartPeriod=90s
HealthTimeout=5s
HealthOnFailure=kill
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). 모르는 키이면 PodmanArgs=--log-driver=journald 로 바꾼다 [확인 필요: 5.4·4.9]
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
- `After=`/`Requires=` 에 `.container` 이름을 쓴다(참고자료 2항). DB 가 `Notify=healthy` 이므로 DB 가 쿼리 가능해진 뒤에 웹이 시작된다 **[확인 필요: 정확한 시퀀스, 8.9절 시험]**.
- DB 가 **자동 재시작**(크래시)할 때는 `Requires=` 가 웹을 같이 재시작하지 않는다(명시적 stop/restart 만 전파: systemd 동작). 웹은 DB 연결 풀이 재연결해야 한다(06 개발 문서에 요구사항으로 전달, 헬스체크가 이를 확인).
- 모니터링 스크립트가 `healthcheck` systemd 유닛 이름을 하드코딩하면 6.2.0 의 이름 변경(참고자료 2-1)에 영향을 받는다. 헬스는 `podman healthcheck run` 으로 본다(11.2절).

### 8.6 `pps-worker.container`

```ini
# pps-worker.container  — release 20261216-01
[Unit]
Description=PPS worker (pps-worker)
After=pps-db.container
Requires=pps-db.container
# pps-llm 을 같은 호스트에서 쓰면 아래 두 줄의 주석을 푼다
#After=pps-llm.container
#Wants=pps-llm.container

[Container]
ContainerName=pps-worker
Image=registry.internal/pps/worker@sha256:<다이제스트>
#Pull=never
Network=pps-back.network
# 별도 GPU 호스트의 LLM 또는 옵션 B(FR-J-06)를 쓸 때만 아래 줄의 주석을 풀고 4.6~4.7절의 방화벽 규칙을 먼저 적용한다
#Network=pps-egress.network
EnvironmentFile=/srv/pps/app/env/pps-worker.env
Volume=/srv/pps/law:/data/law:z
Volume=/srv/pps/import:/data/import:Z
Volume=/srv/pps/logs/worker:/var/log/pps:Z
Volume=pps-worktmp.volume:/work
Secret=pps_db_worker_password,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_audit_hmac_key,type=mount,uid=10001,gid=10001,mode=0400
Secret=pps_pkg_pubkey,type=mount,uid=10001,gid=10001,mode=0444
#Secret=pps_llm_api_key,type=mount,uid=10001,gid=10001,mode=0400

UserNS=keep-id:uid=10001,gid=10001
User=10001
Group=10001
ReadOnly=true
Tmpfs=/tmp
NoNewPrivileges=true
DropCapability=ALL
Memory=6g
PidsLimit=512

HealthCmd=/app/healthcheck.sh
HealthInterval=30s
HealthRetries=4
HealthStartPeriod=60s
HealthTimeout=10s
HealthOnFailure=kill
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). 모르는 키이면 PodmanArgs=--log-driver=journald 로 바꾼다 [확인 필요: 5.4·4.9]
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

### 8.7 `pps-proxy.container`

```ini
# pps-proxy.container  — release 20261216-01
[Unit]
Description=PPS reverse proxy (pps-proxy, host 6443)
After=pps-web.container
Requires=pps-web.container

[Container]
ContainerName=pps-proxy
Image=registry.internal/pps/proxy@sha256:<다이제스트>
#Pull=never
# 게시 포트를 쥔 컨테이너는 Internal 이 아닌 pps-front 에만 붙인다 (4.4절)
Network=pps-front.network
PublishPort=6443:8443
#PublishPort=<서비스 IP>:6443:8443
Volume=/srv/pps/app/proxy:/etc/nginx/pps:ro,Z
Volume=/srv/pps/certs:/etc/pps-certs:ro,Z
Volume=/srv/pps/logs/proxy:/var/log/pps:Z

UserNS=keep-id:uid=10001,gid=10001
User=10001
Group=10001
ReadOnly=true
Tmpfs=/tmp
NoNewPrivileges=true
DropCapability=ALL
Memory=512m
PidsLimit=256

HealthCmd=wget -q -O /dev/null http://127.0.0.1:8081/healthz
HealthInterval=15s
HealthRetries=3
HealthStartPeriod=10s
HealthTimeout=3s
HealthOnFailure=kill
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). 모르는 키이면 PodmanArgs=--log-driver=journald 로 바꾼다 [확인 필요: 5.4·4.9]
LogDriver=journald

[Service]
Restart=always
RestartSec=3s
TimeoutStartSec=60

[Install]
WantedBy=default.target
```

- `AutoUpdate=` 를 쓰지 않는다(P-02). `AddCapability=NET_BIND_SERVICE` 도 필요 없다(내부 포트 8443, 참고자료 3-5).
- `Requires=pps-web.container` 때문에 `systemctl --user restart pps-web` 은 프록시도 재시작한다(명시적 restart 전파). 6443 이 몇 초 끊기는 것을 감수하는 대신 새 IP 를 항상 다시 해석한다(4.3절의 `resolver` 와 이중 안전장치).
- 로그 디렉터리는 `:Z` 이므로 프록시만 쓴다. 로그 회전은 11.3절.

### 8.8 `pps-llm.container` (선택)

LLM 을 **같은 호스트**에서 서빙할 때만 설치한다(Q-05). 별도 GPU 호스트나 사내 공용 LLM 이면 이 유닛을 만들지 않고 4.7절의 `pps-egress` 와 `LLM_BASE_URL` 만 쓴다(ADR-05).

```ini
# pps-llm.container  — 선택. GPU 사용 예
[Unit]
Description=PPS LLM server (pps-llm, OpenAI compatible, optional)

[Container]
ContainerName=pps-llm
Image=registry.internal/pps/llm@sha256:<다이제스트>
#Pull=never
Network=pps-back.network
EnvironmentFile=/srv/pps/app/env/pps-llm.env
Volume=/srv/pps/models:/models:ro,z
Volume=pps-llmcache.volume:/cache
#Secret=pps_llm_api_key,type=mount,mode=0400

# GPU(CDI). 참고자료 10항: CDI 이름을 AddDevice 에 쓰는 것은 문서에 명시가 없어 검증 필요. rootless 설정 절차도 확인하지 못했다.
#AddDevice=nvidia.com/gpu=all
#SecurityLabelDisable=true
NoNewPrivileges=true
DropCapability=ALL
Memory=<모델에 맞춰 설정>
PidsLimit=1024

HealthCmd=curl -fsS --max-time 4 http://127.0.0.1:8000/health
HealthInterval=30s
HealthRetries=5
HealthStartPeriod=300s
HealthTimeout=5s
HealthOnFailure=kill
Notify=healthy

# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 8.1절). 모르는 키이면 PodmanArgs=--log-driver=journald 로 바꾼다 [확인 필요: 5.4·4.9]
LogDriver=journald

[Service]
Restart=always
RestartSec=10s
TimeoutStartSec=600

[Install]
WantedBy=default.target
```

- GPU 준비(호스트): NVIDIA 드라이버·container toolkit 은 **인터넷 영역에서 받아 반입**한다(참고자료 2-10: 오프라인 설치 안내 없음). CDI 스펙은 `nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml` 로 만들고(참고자료 10항), toolkit 1.20.2 로 만든 스펙은 사용자 네임스페이스 컨테이너 기동을 막는 문제가 있어 업그레이드 후 재생성한다.
- `SecurityLabelDisable=true` 는 GPU 예제가 `--security-opt=label=disable` 을 쓰기 때문이다. SELinux 를 약화시키므로 보안 담당자 승인 사항이다.
- 컨테이너는 기본 userns 로 두었다(컨테이너 root = 호스트 `ppsrun`). 모델 파일(소유자 `ppsrun`)을 읽기만 한다. `HealthCmd` 의 경로(`/health`)는 서빙 소프트웨어에 맞게 바꾼다.
- 모델 가중치는 `/srv/pps/models` 에 반입 매체로 둔다(7.3절). 기동 시 외부 다운로드를 시도하지 않도록 서빙 소프트웨어의 오프라인 옵션을 환경 파일에 넣는다(04 문서).

### 8.9 기동 순서, dryrun, 배치 절차

#### 기동 순서

```mermaid
flowchart LR
  nf["pps-front-network"] --> proxy
  nb["pps-back-network"] --> db
  vol["pps-worktmp-volume"] --> worker
  db["pps-db (healthy)"] --> web["pps-web (healthy)"]
  db --> worker["pps-worker (healthy)"]
  web --> proxy["pps-proxy (healthy)"]
  llm["pps-llm (선택, healthy)"] -.-> worker
  nb --> web
  nf --> web
  nb --> worker
  nb --> llm
```

- 사용자 서비스 매니저는 linger 로 부팅 때 시작되고(3.2절) `default.target` 의 `WantedBy` 유닛들이 올라온다. Quadlet 은 rootless 에서 `podman-user-wait-network-online.service` 에 `After/Wants` 를 자동 추가한다(참고자료 2-2). 호스트의 네트워크 온라인 대기가 길면 기동이 늦어진다(12절).
- 기동 소요 목표(제안): DB 60초, 웹 90초, 프록시 10초 → 전체 3분 이내(15절 AT-21).

#### 배치와 dryrun

```bash
# 실행 계정: ppsrun
cd ~/.config/containers/systemd
# (1) 유닛 파일 배치(8.4~8.8절 내용). 권한 0640
ls -l
# (2) 생성 결과와 오류 미리 보기 — 반영하기 전에 항상 먼저 한다
/usr/lib/systemd/system-generators/podman-system-generator --user --dryrun 2>&1 | tee /tmp/quadlet-dryrun.txt
#   위 경로가 없는 구버전에서는 /usr/libexec/podman/quadlet -dryrun -user  [확인 필요: 구버전의 위치·옵션 표기]
grep -Ei 'unsupported|unknown|invalid|error|warn' /tmp/quadlet-dryrun.txt || echo "경고 없음"
#   dryrun 은 <다이제스트>, Memory=<모델에 맞춰 설정> 같은 자리표시자도 통과시킨다(실행하면 실패). 주석이 아닌 줄에 남았는지 확인한다
grep -nE '^[^#]*<[^>]+>' ~/.config/containers/systemd/* && echo "자리표시자가 남았다: 값을 채우고 다시 dryrun" || echo "자리표시자 없음"
# (3) 반영
systemctl --user daemon-reload
systemctl --user list-unit-files 'pps-*' --no-pager
systemd-analyze --user --generators=true verify pps-web.service pps-proxy.service
# (4) 이미지가 로컬에 있는지(폐쇄망에서는 pull 하지 않는다)
podman image ls --digests | grep -E 'pps/(proxy|web|worker|db|llm)'
```

dryrun 출력에서 키가 번역되었는지 확인하는 대응표(출력의 `podman run` 인자):

| 유닛 키 | 기대되는 `podman run` 인자 | 확인 목적 |
|---|---|---|
| `PublishPort=6443:8443` | `--publish 6443:8443` (pps-proxy 에만) | CON-03 |
| `Network=pps-front.network` ×2 계열 | `--network pps-front` 등 | 4절 |
| `UserNS=keep-id:uid=10001,gid=10001` | `--userns keep-id:uid=10001,gid=10001` | P-03 |
| `Volume=...:Z` | `--volume ...:Z` | 3.3절 |
| `Secret=...,uid=,gid=,mode=` | `--secret name,type=mount,uid=...,mode=...` | 9절 |
| `ReadOnly`, `DropCapability=ALL`, `NoNewPrivileges` | `--read-only`, `--cap-drop all`, `--security-opt no-new-privileges` | NFR-S-05 |
| `Memory`, `PidsLimit` | `--memory`, `--pids-limit` | 자원 제한 |
| `HealthCmd`…`Notify=healthy` | `--health-cmd`…, `--sdnotify` 계열 | 기동 순서 |

**dryrun 실패의 처리**: 유닛이 `not found` 이거나 목록에 없으면 문법 오류이거나 설치된 Podman 이 해당 키를 모르는 경우다(참고자료 2-2). 의심 키(`Subnet`, `Gateway`, `keep-id:uid=`, `Secret=` 옵션, `Pull`)를 하나씩 주석 처리해 원인 키를 찾고, 해당 키의 대안을 쓴다:

| 모르는 키 | 대안 |
|---|---|
| `Subnet=`, `Gateway=` | 줄 삭제, 배정된 대역을 `podman network inspect` 로 기록(4.2절) |
| `UserNS=keep-id:uid=…,gid=…` | `UserNS=keep-id` + 이미지의 `USER` 를 호스트 `ppsrun` UID 로 맞추거나, 기본 userns 와 `Volume=…:Z,U` |
| `Secret=` 의 `uid/gid/mode` | 기본(0444, root)으로 두고 마운트 대상 파일 권한을 앱에서 처리. 시크릿 파일은 컨테이너 내부 사용자만 접근 가능하므로 위험이 작지만 NFR-S-05 예외로 기록 |
| `Pull=never` | 줄 삭제(폐쇄망에서 이미지가 없으면 시작이 지연될 뿐 보안 영향 없음) |
| `LogDriver=journald` | 줄 삭제하고 `PodmanArgs=--log-driver=journald` (둘 다 안 되면 기본 드라이버로 두고 05 문서 8.1절의 로그 수집 경로를 호스트 설정에서 확인) |

#### 개발 PC 변환 확인 결과 (Podman 6.2.1, 2026-12-16)

이 문서 8.4~8.8절의 유닛 10개(`.network` 3, `.volume` 2, `.container` 5)를 그대로 추출해 개발 PC 의 Podman machine(Fedora 45, Podman 6.2.1, systemd 262)에서 **변환만** 해 보았다. `-dryrun` 은 생성될 유닛을 화면에 출력할 뿐이어서 컨테이너·네트워크를 만들지도 기동하지도 않았다.

```bash
# Podman machine 안에서. QUADLET_UNIT_DIRS 로 유닛 폴더를 지정한다(기본 위치 대신)
QUADLET_UNIT_DIRS=<유닛 폴더> /usr/libexec/podman/quadlet -dryrun -user
# 6.2.1 에서 /usr/lib/systemd/system-generators/podman-system-generator 는 위 바이너리를 가리키는 심볼릭 링크였다
```

| 확인한 것 | 결과 |
|---|---|
| 유닛 10개 변환 | 서비스 10개 생성, 종료 코드 0, 오류·경고 문구 없음 |
| `Subnet=`, `Gateway=`, `Internal=true` | `podman network create --ignore --internal --subnet 10.89.61.0/24 pps-back` 등으로 변환 |
| `UserNS=keep-id:uid=999,gid=999` + `User=`, `Group=` | `--user 999:999 --userns keep-id:uid=999,gid=999` |
| `Secret=…,type=mount,uid=,gid=,mode=` | 같은 옵션이 `--secret` 인자로 그대로 전달 |
| `Volume=…:Z`, `:z`, `:ro,z`, `pps-worktmp.volume:/work` | `-v /srv/pps/pgdata:…:Z`, `-v …:ro,z`, `-v pps-worktmp:/work` |
| `PublishPort=6443:8443` | `--publish 6443:8443` (프록시 유닛에만 있음) |
| `Notify=healthy`, `HealthCmd…`, `HealthOnFailure=kill` | `Type=notify`, `--sdnotify=healthy`, `--health-cmd …`, `--health-on-failure kill` |
| `[Unit]` 의 `After=pps-db.container` | `After=pps-db.service` 로 바뀜. 선택 줄(`After=pps-llm.container`, `Wants=…`, `Network=pps-egress.network`)을 켜도 정상 변환 |
| 시험용으로 켠 키 | `Pull=never` → `--pull never`, `AddDevice=nvidia.com/gpu=all` → `--device nvidia.com/gpu=all`, `SecurityLabelDisable=true` → `--security-opt label=disable`, `LogDriver=journald` → `--log-driver journald`, `PodmanArgs=--cpus=2` → `--cpus=2` |

한계(중요):

1. **문법·번역 확인일 뿐이다.** 컨테이너를 기동하지 않았으므로 `keep-id` 의 실제 소유자 대응, 시크릿 파일 권한, 헬스 기동 순서, GPU(CDI) 동작, SELinux 라벨 효과, 6443 바인딩은 **여전히 미확인**이다. 15절의 수용 시험으로 확정한다.
2. **6.2.1 만 확인했다.** 운영 호스트가 5.4.0 이나 4.9.3 이면 14절의 `[확인 필요]` 는 그대로이고, 운영 호스트에서 위 절차를 다시 한다(14.2절에 결과를 적는다).
3. **자리표시자는 dryrun 이 통과시킨다.** `Image=…@sha256:<다이제스트>`, `Memory=<모델에 맞춰 설정>` 도 오류 없이 변환되지만 실행하면 실패한다. 위 스크립트의 `grep -nE '^[^#]*<[^>]+>'` 로 남은 값을 확인한다.

#### 기동 시험(처음 한 번)

```bash
# 실행 계정: ppsrun
systemctl --user start pps-proxy.service        # Requires 체인으로 네트워크 → db → web → proxy 순서로 올라온다
systemctl --user status pps-db pps-web pps-proxy --no-pager | grep -E 'Active|Loaded'
podman ps --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}'    # (healthy) 표시
journalctl --user -u pps-db -u pps-web -u pps-proxy --since "10 min ago" --no-pager | tail -50
# 기동 순서 증거: 서비스 시작 시각이 db < web < proxy 인가
systemctl --user show pps-db pps-web pps-proxy -p ActiveEnterTimestamp
# keep-id 대응 확인
podman exec pps-web id                                   # uid=10001
podman exec pps-web stat -c '%u:%g %n' /data/law /var/log/pps
stat -c '%U:%G %n' /srv/pps/law /srv/pps/logs/web         # ppsrun
podman exec pps-db id                                    # uid=999
```

기대: 3개 서비스 `active (running)`, 시작 시각이 `db → web → proxy` 순, 컨테이너 UID 가 위 표대로. 이어서 `pps-worker` 를 시작한다: `systemctl --user start pps-worker.service`.

---

## 9. 시크릿 관리 (podman secret)

NFR-S-05: 비밀번호·키는 이미지, 유닛 파일, 환경 파일, 저장소에 넣지 않는다. 컨테이너에는 `podman secret` 을 **파일로 마운트**(`type=mount`)해 주고, 앱은 `*_FILE` 경로로 읽는다. 환경 변수(`type=env`)는 `podman inspect`·`/proc/<pid>/environ` 으로 새기 쉬워 쓰지 않는다.

### 9.1 목록

| 시크릿 이름 | 내용 | 주입 대상(유닛) | 컨테이너 안 경로 | 필수 | 비고 |
|---|---|---|---|---|---|
| `pps_db_admin_password` | PostgreSQL 관리 역할 `pps_admin` 비밀번호 | `pps-db` | `/run/secrets/pps_db_admin_password` | 필수 | 최초 initdb 에서만 사용(`POSTGRES_PASSWORD_FILE`) |
| `pps_db_web_password` | 역할 `pps_web` 비밀번호 | `pps-web`, `pps-db`(역할 생성용) | `/run/secrets/pps_db_web_password` | 필수 | 최소 권한 역할 |
| `pps_db_worker_password` | 역할 `pps_worker` 비밀번호 | `pps-worker`, `pps-db`(역할 생성용) | `/run/secrets/pps_db_worker_password` | 필수 | |
| `pps_session_key` | 세션·CSRF 토큰 서명 키(무작위 48바이트 이상) | `pps-web` | `/run/secrets/pps_session_key` | 필수 | NFR-S-02 |
| `pps_audit_hmac_key` | 감사 로그 무결성(해시 체인/HMAC) 키 | `pps-web`, `pps-worker`(반입·배치 감사 기록, 감사 봉인·검증 작업) | `/run/secrets/pps_audit_hmac_key` | 필수 | NFR-S-04 [제안]. 두 컨테이너가 같은 키 ID 로 같은 체인에 쓴다. 교체 방식은 05 문서(5.4절, 6.2절) |
| `pps_pkg_pubkey` | 법령 반입 패키지 **서명 검증 공개키** | `pps-worker` | `/run/secrets/pps_pkg_pubkey` | 필수 | FR-J-01. 비밀이 아니라 무결성 값. 개인키는 인터넷 영역에만 있다 |
| `pps_llm_api_key` | `pps-llm` 또는 사내 LLM 게이트웨이 API 키 | `pps-worker`, `pps-llm` | `/run/secrets/pps_llm_api_key` | 선택 | Q-05 |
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
podman secret ls
```

### 9.3 보호 수준과 한계

- 기본 드라이버 `file` 은 "읽기 보호된 파일"이며 **암호화한다고는 하지 않는다**(참고자료 2-6). 저장 위치는 `ppsrun` 의 컨테이너 저장소(`~/.local/share/containers/storage/secrets` 하위)이고, `ppsrun` 계정과 root 는 `podman secret inspect --showsecret <이름>` 으로 값을 볼 수 있다. 따라서 **`ppsrun` 계정 접근 통제(3.1절, sudo 제한)와 디스크 암호화**가 보호의 핵심이다.
- 더 강한 저장이 필요하면 `pass` 드라이버(GPG)를 검토한다(참고자료 2-6). 폐쇄망에서 GPG 키 관리 부담이 늘어나므로 05 문서의 보안 등급에 따라 결정한다 **[확인 필요: 운영 절차는 미검증]**.
- 시크릿은 최대 512 kB(참고자료 6항)다. 값은 줄바꿈 없이 넣는다(`tr -d '\n'`).
- 마운트된 시크릿은 컨테이너 안에서 `uid/gid/mode` 로 지정한 소유·권한을 가진다(기본 uid/gid 0, mode 0444: 참고자료 6항). 이 문서는 컨테이너 사용자(10001, DB 999)만 읽도록 0400 으로 지정했다.

### 9.4 교체 절차

공통: `podman secret create --replace` 는 **실행 중인 컨테이너에 영향을 주지 않고 새로 만들어지는 컨테이너부터 적용**된다(참고자료 6항). 따라서 교체 후 해당 유닛을 재시작한다. 모든 교체는 점검 창구(계획 정지 허용: NFR-O-04)에서 하고 감사 기록(05 문서)을 남긴다.

| 시크릿 | 순서 | 영향 |
|---|---|---|
| DB 역할 비밀번호(`pps_db_web_password`, `pps_db_worker_password`) | ① DB 에서 `ALTER ROLE` ② 시크릿 `--replace` ③ 해당 유닛 재시작 | ①~③ 사이 해당 앱의 DB 연결 실패. 5분 이내로 끝낸다 |
| `pps_db_admin_password` | 같은 방식으로 `pps_admin` 에 적용. 앱은 이 역할을 쓰지 않는다 | 영향 거의 없음 |
| `pps_session_key` | `--replace` 후 `pps-web` 재시작 | **모든 로그인 세션이 끊긴다**(재로그인) |
| `pps_audit_hmac_key` | 키 식별자를 두고 이전 키를 보존한 채 신규 키로 전환(검증에 이전 키가 필요) | 05 문서 절차 따름. 임의 교체 금지 [제안] |
| `pps_pkg_pubkey` | 새 공개키 지문 확인 → 이전 키와 함께 한 파일에 넣거나 전환 기간을 둠 → `--replace` → `pps-worker` 재시작 | 교체 전·후 키로 서명된 패키지가 섞이면 전환 기간 동안 두 키 모두 필요 |
| `pps_llm_api_key`, `pps_ldap_bind_password` | 발급처에서 새 값 수령 → `--replace` → 해당 유닛 재시작 | |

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

- 시크릿 값은 백업 스크립트(11.5절)에 **포함하지 않는다**(평문 복사본을 늘리지 않는다). 복구 시 새 무작위 값으로 만들 수 있는 것(DB 비밀번호, 세션 키)은 새로 생성하고, **되살려야 하는 값**(공개키, `pps_audit_hmac_key`, LDAP 비밀번호, LLM API 키)은 조직의 비밀 보관소(봉인 봉투 또는 승인된 금고)에 이중 보관한다. 보관 위치·담당자는 05 문서에서 정한다.
- 점검: `podman secret ls` 의 이름이 9.1절 표와 일치, `podman inspect pps-web --format '{{.Config.Env}}'` 에 비밀 값이 나오지 않음(AT-33).

---

## 10. 이미지 공급망 (D-10)

NFR-S-06, CON-05: 이미지·패키지는 반입 절차를 거치고, 서명·SBOM·취약점 검사 후에만 운영에 들어간다. 폐쇄망의 서비스 호스트는 외부 레지스트리에서 아무것도 받지 않는다.

### 10.1 D-10 이미지 빌드·반입·기동 파이프라인 (Mermaid)

```mermaid
flowchart TB
  subgraph NET["인터넷 영역 (빌드 서버)"]
    src["소스, Containerfile, 베이스 다이제스트"] --> build["podman build (이미지 5종)"]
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
# 인터넷 영역 빌드 서버. TAG=YYYYMMDD-NN
export TAG=20261216-01
for n in proxy web worker db; do
  podman build --format oci -f Containerfile.$n -t localhost/pps/$n:$TAG .
done
# (pps/llm 은 04 문서에서 확정한 서빙 이미지를 같은 방식으로)
mkdir -p rel/images rel/sbom rel/scan rel/units
for n in proxy web worker db; do
  trivy image --severity HIGH,CRITICAL --format json -o rel/scan/$n.json localhost/pps/$n:$TAG      # 예시 도구
  syft localhost/pps/$n:$TAG -o cyclonedx-json=rel/sbom/$n.cdx.json                                   # 예시 도구
  # 경로 L(레지스트리 없음): oci-archive.   경로 R(내부 레지스트리): dir 형식
  podman save --format oci-archive -o rel/images/${n}_$TAG.tar localhost/pps/$n:$TAG
  skopeo copy containers-storage:localhost/pps/$n:$TAG dir:rel/images/${n}_$TAG.dir
  # 매니페스트 다이제스트(dir 형식의 manifest.json 해시)와 이미지 ID 를 기록
  printf '%s\t%s\t%s\t%s\n' "$n" "$TAG" "sha256:$(sha256sum rel/images/${n}_$TAG.dir/manifest.json | cut -d' ' -f1)" \
    "$(podman image inspect --format '{{.Id}}' localhost/pps/$n:$TAG)" >> rel/release-$TAG.manifest
done
printf 'TAG=%s\nBUILT=%s\nSCHEMA_CHANGE=<예/아니오>\nSOURCE_COMMIT=<커밋>\n' "$TAG" "$(date -Is)" > rel/RELEASE.txt
(cd rel && find . -type f ! -name 'SHA256SUMS*' -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
gpg --batch --yes --armor --detach-sign -u <서명 키 ID> rel/SHA256SUMS       # rel/SHA256SUMS.asc
```

- 서명은 **패키지 단위**(SHA256SUMS 의 분리 서명)가 기본이다. 폐쇄망에서 추가 인프라 없이 `gpg --verify` 로 검증할 수 있다. 개인키는 인터넷 영역의 승인된 서명 담당자만 가진다.
- 이미지 자체의 서명(`skopeo copy --sign-by`, `--sign-by-sigstore`)과 `policy.json` 의 `signedBy`/`sigstoreSigned` 강제는 참고자료 2-5 에서 지원은 확인했으나 **오프라인 검증 방식(특히 sigstore 의 Fulcio/Rekor)과 skopeo 사용 예는 확인하지 못했다 [확인 필요]**. 따라서 2단계 도입으로 한다: 1단계 = 패키지 서명 + `policy.json` default reject(10.6절), 2단계 = 키 기반(GPG 공개키 `keyPath`) 이미지 서명을 대상 서버에서 시험한 뒤 강제.

### 10.3 반입 패키지 구성

```text
release-<태그>/
  RELEASE.txt                    # TAG, 빌드 일시, 소스 커밋, 스키마 변경 여부(DB 롤백 영향)
  release-<태그>.manifest        # 이름 \t 태그 \t 매니페스트 다이제스트 \t 이미지 ID (이미지 5종)
  images/<이름>_<태그>.tar       # 경로 L(podman load)
  images/<이름>_<태그>.dir/      # 경로 R(skopeo copy → 내부 레지스트리)
  units/*.container              # Image= 가 새 다이제스트로 채워진 유닛 사본
  sbom/<이름>.cdx.json  scan/<이름>.json
  SHA256SUMS  SHA256SUMS.asc
```

pdf.js 번들 버전과 글꼴 파일 해시도 `RELEASE.txt` 에 적는다(7.3절).

### 10.4 반입 체크리스트

- [ ] 반입 요청서(릴리스 태그, 변경 요약, 스키마 변경 여부) 승인
- [ ] 매체 악성코드 검사 결과 첨부(반입 담당 부서)
- [ ] 서명 키 지문이 최초 구축 때 별도 경로로 확인한 값과 같음
- [ ] `gpg --verify SHA256SUMS.asc SHA256SUMS` 성공
- [ ] `sha256sum -c SHA256SUMS` 전부 OK
- [ ] 취약점 검사 결과: HIGH/CRITICAL 항목에 대한 판단(예외 승인 포함) 기록
- [ ] SBOM 보관(`/srv/pps/backup/images/<태그>/sbom`)
- [ ] 적재 후 이미지 ID·다이제스트가 매니페스트와 일치(10.5절)
- [ ] **직전 릴리스 이미지와 유닛이 보관되어 있음**(롤백용, 10.7절)
- [ ] 업그레이드 직전 백업 성공 확인(11.5절)
- [ ] 반입 기록(일시, 담당자, 태그, 결과) 점검표에 기록

### 10.5 폐쇄망: 검증 → 적재 스크립트

```bash
#!/bin/bash
# 실행 계정: ppsrun   파일: /srv/pps/app/bin/pps-import-release.sh   사용: pps-import-release.sh <release 디렉터리> [L|R]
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
  if [ "$MODE" = L ]; then
    podman load -i "images/${name}_${tag}.tar" >/dev/null
    REF="localhost/pps/${name}:${tag}"
  else
    skopeo copy --preserve-digests "dir:images/${name}_${tag}.dir" "docker://registry.internal/pps/${name}:${tag}"
    REF="registry.internal/pps/${name}:${tag}"; podman pull "$REF" >/dev/null
  fi
  got=$(podman image inspect --format '{{.Id}}' "$REF")
  [ "$got" = "$iid" ] || { echo "이미지 ID 불일치: $name ($got != $iid)"; exit 1; }
  dg=$(podman image inspect --format '{{.Digest}}' "$REF")
  echo "OK $name:$tag id=$got digest=$dg manifest=$mdigest $( [ "$dg" = "$mdigest" ] && echo '(다이제스트 일치)' || echo '(다이제스트 다름: 태그+이미지ID 로 고정)' )"
done < "release-$TAG.manifest"
echo "반입 검증 완료: $TAG  → 유닛 갱신은 11.6절"
```

- 경로 R 의 `skopeo copy dir:` → `docker://` 와 `--preserve-digests` 는 참고자료 2-5, 5항에서 확인했다. 경로 L 의 `podman load -i` 도 확인됐다. `oci-archive:` 를 skopeo 의 소스·대상으로 쓰는 것은 확인하지 못했으므로(참고자료 5항) 이 문서는 `podman save`/`podman load` 와 `dir:` 로만 구성했다.
- 경로 R 에서 `podman pull` 은 내부 레지스트리에서만 받는다(10.6절 정책이 외부를 막는다).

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

### 10.7 롤백용 이전 이미지 보관

- 최근 **3개 릴리스**의 이미지(tar 또는 dir)와 유닛 사본을 `/srv/pps/backup/images/<태그>/` 에 보관한다(10.5절 스크립트가 복사). 각 릴리스의 로컬 태그 `localhost/pps/<이름>:<태그>` 도 저장소에 남긴다.
- **`podman system prune -a` 와 `podman image prune -a` 를 쓰지 않는다**(사용하지 않는 이전 릴리스 이미지를 지운다). 정리는 11.7절의 절차로 한다.
- 4번째 이전 릴리스부터는 이미지 저장소에서 `podman rmi` 하고 tar 만 보관한다(필요 시 `podman load` 로 복원).

---

## 11. 운영 절차 (runbook)

> 모든 명령은 `ppsrun` 계정에서 실행한다(관리자는 `pps-as` 를 앞에 붙인다: 3.4절). 서비스 이름은 8.1절 표를 따른다. 계획 정지·변경은 변경관리 절차를 거친다.

### 11.1 기동·정지·재시작·상태

운영 래퍼 `pps-ctl` (기동은 의존 순서대로, 정지는 역순):

```bash
#!/bin/bash
# 파일: /srv/pps/app/bin/pps-ctl   실행 계정: ppsrun   사용: pps-ctl start|stop|restart|status|health
set -u
ORDER="pps-db pps-llm pps-web pps-worker pps-proxy"
have(){ systemctl --user cat "$1.service" >/dev/null 2>&1; }
case "${1:-}" in
  start)   for u in $ORDER; do have $u && { echo "start $u"; systemctl --user start $u.service || exit 1; }; done ;;   # Notify=healthy: healthy 가 될 때까지 대기
  stop)    for u in $(echo $ORDER | tr ' ' '\n' | tac); do have $u && { echo "stop $u"; systemctl --user stop $u.service; }; done ;;
  restart) "$0" stop; "$0" start ;;
  status)  systemctl --user list-units 'pps-*' --no-pager --plain; podman ps --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}' ;;
  health)  rc=0; for u in $ORDER; do have $u || continue
             if podman healthcheck run $u >/dev/null 2>&1; then echo "OK   $u"; else echo "FAIL $u"; rc=1; fi; done; exit $rc ;;
  *) echo "usage: $0 start|stop|restart|status|health"; exit 2 ;;
esac
```

| 작업 | 명령 | 비고 |
|---|---|---|
| 전체 기동 | `pps-ctl start` | `pps-db` 가 healthy 가 된 뒤 웹·워커, 마지막에 프록시 |
| 전체 정지 | `pps-ctl stop` | 프록시부터 정지(사용자 요청 차단) → DB 마지막. DB 는 정상 종료 후 정지(`TimeoutStopSec=120`) |
| 서비스 하나 재시작 | `systemctl --user restart pps-web` | `pps-proxy` 가 `Requires` 로 함께 재시작(6443 몇 초 중단) |
| 상태 | `pps-ctl status` | |
| 부팅 시 자동 기동 확인 | `systemctl --user is-enabled pps-proxy` 는 생성 유닛이라 `generated` 로 나올 수 있다. **재부팅 시험(AT-21)** 으로 확인 | Quadlet 의 `[Install]` 은 생성 시점에 적용된다(참고자료 2항) |
| 유닛 수정 반영 | `systemctl --user daemon-reload` 후 해당 서비스 재시작 | 먼저 8.9절 dryrun |

**서비스를 영구 중지하려면**(예: 점검 기간) `systemctl --user disable` 이 아니라 유닛 파일을 치우거나 `mask` 를 쓴다 **[확인 필요: 생성된 유닛의 disable 동작]**.

### 11.2 헬스 확인

```bash
# 컨테이너 단위 (healthy / unhealthy / starting)
for c in pps-db pps-web pps-worker pps-proxy; do
  printf '%-12s %s\n' $c "$(podman inspect --format '{{.State.Health.Status}}' $c 2>/dev/null)"
done
podman healthcheck run pps-web ; echo rc=$?          # 0 이면 건강
# 사용자 관점(서비스 전체): 클라이언트 PC 에서
curl -sS -o /dev/null -w '%{http_code} %{time_total}s\n' --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do
# DB 쿼리 가능 여부
podman exec pps-db psql -h /tmp -U pps_admin -d pps -Atc 'select now(), count(*) from pg_stat_activity'
```

- 컨테이너 헬스 경로는 [02 §9.6 F11](02_아키텍처_설계.md)의 `/pps-industry/health/live`·`/health/ready`(컨테이너 안에서만, **`pps-proxy` 가 외부로 노출하지 않고 404**)이다. `pps-web` 의 `HealthCmd` 는 `/pps-industry/health/ready`(DB 연결 포함)를 부른다(원본에는 상태 점검 엔드포인트가 없다: [07 §11](../01_소스분석/07_아키텍처_기술스택_보안점검.md) "가용성"). 사용자 관점의 종단 점검은 [05 §8.2](05_보안_운영_설계.md)에 따라 공개 경로 `/pps-industry/auth/login.do` 를 쓴다.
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

---

### 11.5 백업과 복구 (NFR-O-02: RPO 24시간, RTO 4시간 — 제안)

#### 11.5.1 무엇을 백업하는가

| 대상 | 방법 | 주기·보존 [제안] | 비고 |
|---|---|---|---|
| PostgreSQL | `pg_dump -Fc`(논리 백업, 실행 중 일관된 스냅숏) + `pg_dumpall --globals-only` + 테이블별 건수 | 매일 / 일 14, 주 8, 월 12 | 볼륨(`pgdata`)을 실행 중에 복사하지 않는다. 일관성이 보장되지 않는다(참고자료 2-8) |
| 설정 | `/srv/pps/app/{env,proxy,bin}`, Quadlet 유닛, 사용자 systemd 유닛, `policy.json`/`registries.conf` | 매일 | 시크릿 값은 제외(9.5절) |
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

한 릴리스 = 이미지 5종 + 유닛 사본(10.3절). **업그레이드와 롤백은 같은 스크립트로 "유닛 세트를 다른 태그의 것으로 교체"** 하는 것이다. 유닛의 `Image=` 만 바뀌므로 태그·다이제스트 교체가 곧 배포다.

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
systemctl --user daemon-reload
# 4) 전체 재기동(정지 시간 약 3~5분) 후 헬스
/srv/pps/app/bin/pps-ctl restart
sleep 5; /srv/pps/app/bin/pps-ctl health || { echo "헬스 실패 → 롤백: $0 $CUR"; exit 1; }
curl -fsS --max-time 10 --cacert /srv/pps/certs/ca-root.pem https://<호스트 FQDN>:6443/pps-industry/auth/login.do >/dev/null && echo "스모크 OK: $NEW"
```

업그레이드 절차(계획 정지 허용, 야간 [제안]):

| 단계 | 내용 | 목표 시간 |
|---|---|---|
| 0 | 사용자 공지, 직전 릴리스 보관 확인(10.7절), **즉시 백업 실행**(`systemctl --user start pps-backup.service`) | 15분 |
| 1 | 반입 검증·적재(10.4~10.5절) | 20분 |
| 2 | DB 스키마 변경 릴리스인지 `RELEASE.txt` 확인(변경이면 롤백 계획 별도: 아래) | 5분 |
| 3 | `pps-switch-release.sh <새 태그>` | 5분 |
| 4 | 수용 시험 핵심 항목(AT-07, AT-14, AT-22) | 15분 |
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

**호스트 패치·Podman 버전 상향**: 변경 전 `podman --version`, dryrun 출력, `podman info` 를 저장 → `pps-ctl stop` → 내부 저장소로 패키지 갱신 → 재부팅 → dryrun 출력 비교 → `pps-ctl start` → 핵심 시험. **Podman 5.x → 6.x** 는 참고자료 2-1 에 따라 5.8 로 먼저 올리고 재부팅한 뒤 6 으로 올리는 경로를 쓰고(Fedora 제안 기준, 2차 자료), `netavark`·`aardvark-dns`·`passt`·`systemd` 버전을 함께 맞춘다. 6.0 은 BoltDB 를 SQLite 로 자동 이전하려 시도하고 Quadlet 설치물을 하위 디렉터리로 추적한다(참고자료 1항, 2-1). **[확인 필요]** 반드시 테스트 호스트에서 먼저 한다.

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
| 이름 없는(dangling) 이미지 | `podman image prune` |
| 오래된 백업 | 백업 스크립트의 보존 정책 |
| 저널 | `sudo journalctl --vacuum-time=90d` (또는 `--vacuum-size`) |

| **쓰지 않는 것** | 이유 |
|---|---|
| `podman system prune -a`, `podman image prune -a` | 사용하지 않는 이전 릴리스 이미지를 지워 롤백 불가(10.7절) |
| `podman volume prune` | 6.0 부터 기본이 익명 볼륨만이지만(참고자료 1항), **5.x 에서는 사용 중이 아닌 이름 있는 볼륨도 지울 수 있다**고 본다 [확인 필요]. 쓰지 않는다 |
| `pgdata` 안 파일 직접 삭제(WAL 포함) | DB 파괴. 디스크 부족으로 DB 가 안 올라오면 먼저 다른 공간을 비우고 `pps-db` 로그를 본다 |

디스크 90% 초과(위급) 시 순서: ① `pps-worker` 의 진행 중 배치를 확인하고 정지 ② 로그·이전 이미지 정리 ③ 백업 일부를 호스트 밖으로 이동 후 삭제 ④ 용량 증설 요청.

### 11.8 인증서 교체 요약

6.7절 절차: ① 만료 30일 전 경보 확인 ② 새 CSR(키 재생성 권고) → CA → `/srv/pps/certs/new/` ③ `pps-cert-install.sh` 로 검증·교체·`nginx -s reload` ④ `openssl s_client` 로 새 일련번호 확인 ⑤ 실패 시 `backup/config/certs-<시각>` 복구 후 reload ⑥ 점검표 기록. 교체 중 서비스 중단은 없다(AT-29).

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
| T-01 | `pps-proxy` 기동 실패, "address already in use" 또는 6443 바인딩 실패 | 6443 을 다른 프로세스(k3s·kube-apiserver 등)가 사용, 또는 이전 `rootlessport` 잔존 | `ss -ltnp 'sport = :6443'`(root), 2.6절 절차. 잔존이면 `pgrep -a rootlessport` 확인 후 `systemctl --user restart pps-proxy`. 타 서비스면 구축 중단·협의(포트 변경은 00 문서 개정 필요) |
| T-02 | `pps-*.service not found` / `list-unit-files` 에 없음 | 유닛 문법 오류, 설치된 Podman 이 모르는 키, 파일 위치·확장자 오류 | `podman-system-generator --user --dryrun` 의 오류 확인(참고자료 2-2), 의심 키를 8.9절 표대로 대체. 위치 `~/.config/containers/systemd/`, 확장자 `.container/.network/.volume` |
| T-03 | `systemctl --user` → "Failed to connect to bus" | `XDG_RUNTIME_DIR` 미설정(`sudo -iu` 로 접근) | `pps-as systemctl --user ...` 또는 `ppsrun` 으로 SSH 로그인(3.4절) |
| T-04 | 재부팅 뒤 서비스가 올라오지 않음 | `enable-linger` 미설정, 사용자 매니저 미기동, 네트워크 온라인 대기 지연 | `loginctl show-user ppsrun -p Linger`(3.2절), `ls /run/user/$(id -u ppsrun)`, `journalctl -b -u user@$(id -u ppsrun)`. 대기: `systemctl --user status podman-user-wait-network-online.service`(참고자료 2-2) |
| T-05 | 볼륨에서 `Permission denied`, AVC 거부 | SELinux 라벨 미적용, `:Z`/`:z` 누락 | `ausearch -m avc -ts recent`(5.3절), `ls -dZ /srv/pps/<경로>`, 해당 `Volume=` 에 `:Z`/`:z`, 8.9절 dryrun 에 `:Z` 가 보이는지 확인. **상위 경로 전체를 relabel 하지 않는다**(3.3절) |
| T-06 | 외부에서 6443 연결 시간 초과 | firewalld 미개방, 앞단 방화벽 차단, 서비스 NIC 불일치 | `firewall-cmd --list-all`(5.2절), `ss -ltnp 'sport = :6443'`, `PublishPort=<서비스 IP>:6443:8443` 의 IP 확인, 네트워크 팀에 앞단 규칙 확인 |
| T-07 | 6443 "연결 거부" | `pps-proxy` 미기동 또는 unhealthy | `pps-ctl status`, `journalctl --user -u pps-proxy -n 50` |
| T-08 | 컨테이너 간 이름 해석 실패(`pps-db` unknown host) | 서로 다른 네트워크, CNI 백엔드, `aardvark-dns` 미설치 | `podman network inspect pps-back`, `podman info \| grep -i networkBackend`(netavark 이어야 함), `rpm -q aardvark-dns`. **`pps-proxy` 에서 `pps-db` 가 안 풀리는 것은 정상(의도)** (V-NET-02) |
| T-09 | `pps-back` 컨테이너가 외부 이름·IP 에 접속 못 함 | `Internal=true` 의 의도된 동작(참고자료 3항) | 정상. 외부 경로가 정말 필요하면 `pps-egress` 설계(4.7절)로, `pps-back` 의 Internal 을 끄지 않는다 |
| T-10 | `pgdata` 에서 "Permission denied", "could not change permissions", "data directory has wrong ownership" | UID 대응 불일치(`keep-id:uid=` 가 해석되지 않음), 모드 0700 아님 | `podman exec pps-db id`(999 여야 함), `stat -c '%U %a' /srv/pps/pgdata`(ppsrun 700), `podman unshare ls -ln /srv/pps/pgdata`. dryrun 에서 `--userns keep-id:uid=999,gid=999` 가 보이는지 확인. 안 보이면 8.4절 대안(`:Z,U`, 기본 userns) |
| T-11 | `pps-db` 가 `starting` 에서 오래 멈춤 | 최초 initdb, 디스크 느림, `HealthStartPeriod` 부족, 복구 중 | `podman logs pps-db`, `TimeoutStartSec`·`HealthStartPeriod` 증가 |
| T-12 | 컨테이너가 `unhealthy` 로 반복 재시작 | `HealthCmd` 경로·도구 부재(curl/wget), 앱 기동 지연, 헬스 경로 불일치 | `podman inspect pps-web --format '{{json .State.Health.Log}}'`, `podman exec pps-web /app/healthcheck.sh; echo $?`, `HealthStartPeriod` 증가. 장시간 작업이 헬스를 막는 경우(워커)는 하트비트 방식으로 변경 |
| T-13 | `pps-web` 은 떠도 화면 오류(DB 연결 실패) | 시크릿 값 불일치, 역할 미생성(이미 있던 `pgdata` 라 initdb 스크립트 미실행), 비밀번호 교체 순서 오류 | `podman logs pps-web`, `printf 'select 1' \| podman exec -i pps-db psql -h /tmp -U pps_admin -d pps`, `\du` 로 역할 확인, 9.4절 순서 재수행 |
| T-14 | `image not known`, 기동이 90초 이상 지연 후 실패 | 이미지 미반입, 레지스트리 접속 시도(폐쇄망) | `podman image ls --digests`, 10.5절 import 재실행, `Pull=never`(8.2절 [확인 필요]). 참고자료 2-2: pull 이 90초를 넘기면 `TimeoutStartSec` 문제 |
| T-15 | `podman pull docker.io/...` 가 거부됨 | `policy.json` default reject·`registries.conf` 차단(의도) | 정상. 내부 이미지는 `registry.internal/...` 완전한 이름으로(짧은 이름 금지, 10.6절) |
| T-16 | `Image=...@sha256:` 가 해석되지 않음(로컬에서 못 찾음) | `podman load` 경로에서 매니페스트 다이제스트가 달라짐 | `podman image inspect <이미지> --format '{{.Digest}} {{.Id}}'` 를 매니페스트와 비교, 7.2절 4번(태그+이미지 ID 고정)으로 전환 |
| T-17 | TLS 오류 "not yet valid/expired", 로그인 직후 세션 만료, 로그 시각 어긋남 | 호스트 시계 불일치, NTP 미동기, 컨테이너 `TZ` 누락 | `timedatectl`, `chronyc tracking`, 내부 NTP 확인(2.5절). 컨테이너: `podman exec pps-web date` 와 호스트 비교 |
| T-18 | 6443 에서 502/504 | `pps-web` 다운·unhealthy, 프록시가 옛 IP 보유, 업스트림 시간 초과 | `podman logs pps-proxy`(error_log), `podman exec pps-proxy getent hosts pps-web`, V-NET-08, `pps-web` 로그. 요청 번호로 추적(11.3절) |
| T-19 | 접근 로그의 클라이언트 IP 가 `10.89.60.1` | 원 출발지 IP 보존 실패(nft/iptables 부재, 호스트 자체에서의 시험) | 5.6절. 클라이언트 PC 에서 다시 시험, 2.2절 `nft` 확인 |
| T-20 | 브라우저 "인증서 신뢰 안 됨" / "이름 불일치" | 루트 CA 가 클라이언트에 없음, 접속 이름이 SAN 에 없음, 중간 CA 누락 | `openssl s_client -showcerts`, `fullchain.pem` 에 중간 CA 포함 확인, SAN 확인(6.3절), 접속은 FQDN 으로 |
| T-21 | `pps-proxy` 기동 실패 "cannot load certificate", "Permission denied" | 개인키 권한·소유, 마운트 라벨 | `ls -l /srv/pps/certs`(키 0600 ppsrun), `podman logs pps-proxy`, `:ro,Z` 확인, `ausearch` |
| T-22 | 컨테이너가 갑자기 종료·재시작(`OOMKilled`) | `Memory=` 한도 초과 | `podman inspect pps-web --format '{{.State.OOMKilled}}'`, `journalctl --user -u pps-web \| grep -i oom`, 한도·JVM `MaxRAMPercentage`·쿼리 점검 |
| T-23 | `Read-only file system` 오류 | `ReadOnly=true` 인데 쓰기 경로를 지정하지 않음 | 로그의 경로를 확인해 `Tmpfs=`/`Volume=` 추가(참고자료 2-9). 반복되면 해당 컨테이너만 `ReadOnly=false` 로 두고 사유 기록 |
| T-24 | `Memory=`·`PidsLimit=` 가 적용되지 않는다는 경고 | rootless 에서 cgroup 컨트롤러 위임 부족 | 3.2절 `cgroup.controllers` 확인과 `Delegate=` 설정 [확인 필요], 재부팅 |
| T-25 | 배치 중 `pps-worker` 가 재시작 반복 | 헬스체크가 작업 중 응답하지 못함, `Memory=` 부족 | 하트비트 헬스로 변경(04·06 문서와 합의), `HealthRetries`·`HealthInterval` 조정, 메모리 사용 점검 |
| T-26 | 로그인·화면은 되는데 파일(별표 PDF) 열기 실패 | `law` 마운트 라벨·권한, pdf.js CSP 위반 | `podman exec pps-web ls -l /data/law`, 브라우저 콘솔 CSP 위반 확인, `headers-pdfjs.conf`(7.5절) |
| T-27 | `pps-llm` 이 GPU 를 찾지 못함 | CDI 스펙 미생성·오래됨, rootless 설정 미비 | `nvidia-ctk cdi list`, 스펙 재생성(참고자료 10항), toolkit 1.20.2 스펙 문제 확인. 이 구성은 **검증 필요**(8.8절) |
| T-28 | 반입 패키지 검증 실패 | 파일 손상·변조, 서명 키 불일치 | `rejected/` 로 이동·기록, 원본 재전달 요청. **임의로 `sha256sum -c` 를 건너뛰지 않는다** |
| T-29 | 평문 `http://` 로 6443 에 접속 | 사용자가 `http` 로 입력 | 프록시가 400 으로 안내 문구 응답(`error_page 497`, 05 §4.2 기본). 사용자는 주소를 `https://` 로 고쳐 입력. 301 로 바꾸려면 7.5절 주석의 줄을 쓴다 [확인 필요] |
| T-30 | 디스크 가득 차 DB 가 쓰기 실패 | 로그·백업·이미지 누적 | 11.7절 순서. `pgdata` 파일을 직접 지우지 않는다 |

---

## 13. 개발 PC(Windows, Podman 6.2.1)에서의 사전 검증 절차

### 13.1 목적과 한계

개발 PC 에서 운영 구성(5개 컨테이너, 두 네트워크, 헬스 기반 기동 순서, 6443 TLS)을 **미리 돌려 보고** 유닛·설정의 오류를 먼저 걸러낸다. 다만 개발 PC 는 운영과 다르다(13.6절). **개발 PC 에서 통과한 것은 "운영에서 반드시 다시 확인할 것"(13.6절)을 줄여 주지 않는다.**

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
| LLM | `pps-llm` 또는 별도 GPU 호스트 | Windows 의 Ollama(`pps-egress` 형태, 아래) |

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

Ollama 연동(시험용): `pps-back` 은 Internal 이라 호스트의 Ollama 에 닿지 않는다. 개발용 `pps-worker.container` 에 `Network=pps-egress.network` 를 추가하고 `LLM_BASE_URL=http://host.containers.internal:11434/v1` 로 한다(`host.containers.internal` 은 machine 에서 gvproxy DNS 가 해석: 참고자료 2-14). Windows 의 Ollama 가 loopback 에만 듣고 있으면 닿지 않을 수 있다 **[확인 필요]**. 이 시험은 4.7절 "별도 GPU 호스트" 형태의 예행이다.

### 13.5 시험 방법 B — compose 대체 구성 (빠른 스모크용, 운영 아님)

운영은 Quadlet 이지만(P-01), 개발 PC 에서 이미지·환경 변수·헬스·네트워크 격리를 빨리 보려면 compose 를 쓸 수 있다. `podman compose` 는 외부 provider(docker-compose 또는 podman-compose)를 호출하는 얇은 래퍼이므로 provider 가 설치되어 있어야 한다(참고자료 2-11). **운영 폐쇄망에는 provider 를 반입하지 않는다**(Quadlet 만 사용).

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
    networks: [pps-back]            # Ollama 시험 시 pps-egress 추가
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
secrets:
  pps_db_admin_password: { file: ./dev/secrets/pps_db_admin_password }
  pps_db_web_password:   { file: ./dev/secrets/pps_db_web_password }
  pps_db_worker_password: { file: ./dev/secrets/pps_db_worker_password }
  pps_session_key:       { file: ./dev/secrets/pps_session_key }
  pps_audit_hmac_key:    { file: ./dev/secrets/pps_audit_hmac_key }
  pps_pkg_pubkey:        { file: ./dev/secrets/pps_pkg_pubkey }
```

- compose 는 `UserNS=keep-id` 대응, `Notify=healthy` 기동 순서, `ReadOnly`/`cap-drop` 등 **운영 유닛의 핵심 키를 검증하지 못한다.** compose 로 통과해도 8.9절 dryrun 을 대신하지 못한다.
- compose 의 `secrets: file:` 은 `/run/secrets/<이름>` 에 마운트되어 `*_FILE` 방식 앱 설정을 시험하기에 적합하다.

### 13.6 개발 PC 와 운영의 차이, 그리고 "운영에서 반드시 다시 확인할 것"

| # | 항목 | 개발 PC | 운영(가정) | 영향 |
|---|---|---|---|---|
| 1 | Podman 버전 | 6.2.1 | RHEL 9.6 은 5.4.0, Ubuntu 24.04 는 4.9.3(참고자료 13항) | 6.x 에서 통과한 Quadlet 키를 5.x/4.x 가 모를 수 있다 → 유닛 미생성 |
| 2 | 클라이언트 구조 | WSL machine 에 연결된 원격 클라이언트 | 로컬 rootless | 명령 대부분 동일, `podman quadlet`·경로 동작이 다를 수 있다 |
| 3 | OS | machine(Fedora 계열 VM) | RHEL 9 호환 | 패키지 버전(netavark, aardvark-dns, passt, systemd) 차이 |
| 4 | SELinux | 없음/다름 | enforcing | `:Z` 라벨·AVC 는 개발에서 드러나지 않는다 |
| 5 | firewalld | 없음 | 사용 | 6443 개방·UID 기반 아웃바운드 규칙은 개발에서 검증 불가 |
| 6 | 게시 포트 바인딩 | 127.0.0.1(참고자료 2-14) | 모든 NIC(또는 지정 IP) | 외부 접속·원 IP 보존(5.6절) 시험 불가 |
| 7 | 6443 충돌 | Windows 에서 6443 사용 프로세스만 의미 | Kubernetes 계열 존재 가능 | 2.6절은 운영에서만 의미 |
| 8 | 파일시스템·권한 | WSL EXT4, `/mnt/c` 혼재 | xfs, `/srv/pps` | `keep-id`·소유자·성능 차이 |
| 9 | 시간 동기 | Windows 시계 | 내부 NTP | T-17 류 문제는 운영에서만 |
| 10 | linger·재부팅 | machine 재시작 동작 | 호스트 재부팅 | AT-21 은 운영에서만 의미 |
| 11 | cgroup 위임 | machine 설정 | 호스트 `user@.service` | 자원 제한 동작(T-24) |
| 12 | 인터넷 | 있음 | 없음 | 외부 의존이 숨어 있어도 개발에서는 실패하지 않는다 → **개발에서도 `--network` 차단 또는 방화벽으로 외부 접속을 막고 시험**한다 |
| 13 | LLM/GPU | Windows 의 Ollama, GPU 없음 | `pps-llm`(CDI) 또는 별도 호스트 | CDI·`AddDevice` 는 개발에서 검증 불가 |
| 14 | 포트 전달 | gvproxy | rootlessport/pasta | 원 IP, 성능, `Internal` 게시 경로 동작이 다를 수 있다 |

**운영에서 반드시 다시 확인할 것** (개발 PC 통과 여부와 무관하게 대상 서버에서 수행):

1. `podman-system-generator --dryrun` 으로 **모든 키가 해석**되는지(8.9절): `Subnet`, `Gateway`, `UserNS=keep-id:uid=,gid=`, `Secret=` 옵션, `Volume=…:Z`, `Pull`.
2. 6443 충돌 점검과 k8s 계열 유무(2.6절).
3. `firewalld` 6443 개방과 앞단 방화벽(5.2절), 클라이언트 PC 에서의 접속(5.5절).
4. SELinux: AVC 없음, `:Z`/`:z` 라벨 적용(5.3절, 3.3절).
5. 원 출발지 IP 보존(5.6절).
6. `Internal` 네트워크 격리와 게시 경로(V-NET-01~10, 4.5절), 아웃바운드 거부(4.6절).
7. `Notify=healthy` 와 `Requires/After` 로 DB 준비 뒤에 웹이 기동하는 시퀀스(8.9절).
8. linger 로 로그인 없는 재부팅 자동 기동(AT-21).
9. rootless 에서 `Memory=`·`PidsLimit=` 적용(cgroup 위임, 3.2절).
10. 이미지 반입 검증·`policy.json` 차단·다이제스트 비교(10절, AT-04, AT-05).
11. 시간 동기와 로케일(2.5절), 외부 접속 시도 0(AT-36).
12. 백업·복구 훈련과 롤백 시간(AT-28, AT-30).

---

## 14. 버전 호환 매트릭스 (Podman 4.9 / 5.4 / 6.x)

근거는 참고자료이며, **참고자료가 확인하지 못한 칸은 "[확인 필요]"** 로 둔다. "도입 버전 미확인" 은 해당 기능이 오래된 버전에 없다는 뜻이 아니라 **이 문서의 근거 자료가 알려 주지 않는다**는 뜻이다. 비어 있는 칸은 11절·8.9절 시험으로 채운다.

| 기능·키 | 4.9 (Ubuntu 24.04) | 5.4 (RHEL 9.6/10.0) | 6.x (개발 PC 6.2.1) | 이 문서의 사용 | 근거 |
|---|---|---|---|---|---|
| 배포판 기본 버전 | 4.9.3 | 5.4.0 (중간 확신) | 6.2.1 최신, 5.x 는 5.8.11 까지 병행 | - | 참고자료 1, 13항 |
| Quadlet(`.container` `.network` `.volume`) | [확인 필요] 도입 버전 미확인 | [확인 필요] 도입 버전 미확인 | 지원(6.2.1 문서) | 사용 | 참고자료 2항, 4항 4번 |
| Quadlet `.pod` `.kube` `.build` `.image` `.artifact` | [확인 필요] | [확인 필요] | 문서에 존재(`.artifact` 는 experimental) | 미사용 | 참고자료 2항 |
| `[Install]` `WantedBy=default.target`, 생성 시점 적용 | [확인 필요] | [확인 필요] | 지원 | 사용 | 참고자료 2항 |
| `HealthCmd` 류 + `Notify=healthy` | [확인 필요] | [확인 필요] | 지원 | 사용(기동 순서) | 참고자료 4항 |
| `Secret=name,type=mount,uid=,gid=,mode=` | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: 옵션이 `--secret` 로 전달). 파일 권한 동작은 미확인 | 사용 | 참고자료 6항, 8.9절 실측 |
| `UserNS=keep-id` | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: `--userns keep-id:uid=,gid=`). 실제 소유자 대응은 미확인 | 사용 | 참고자료 9항, 8.9절 실측 |
| `Subnet=`, `Gateway=`(`.network`) | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: `podman network create --subnet … --gateway …`) | 사용(없으면 삭제) | 8.9절 실측 |
| `Pull=`(`.container`) | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: `--pull never`) | 선택 | 8.9절 실측 |
| `LogDriver=`(`.container`) | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: `--log-driver journald`) | 사용(05 문서 8.1절) | 8.9절 실측 |
| `PodmanArgs=--cpus` 우회 | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: `--cpus=2` 전달). cpu 컨트롤러 위임은 별도(3.2절) | 미사용 | 참고자료 4항 6번, 8.9절 실측 |
| 유닛 미리 보기 `podman-system-generator --user --dryrun` | [확인 필요] 구버전은 `quadlet` 바이너리 | [확인 필요] | 지원(`/usr/lib/systemd/system-generators/podman-system-generator` 는 `/usr/libexec/podman/quadlet` 의 심볼릭 링크. `QUADLET_UNIT_DIRS` 로 폴더 지정 가능, 6.2.1 확인) | 사용 | 참고자료 2항, 8.9절 실측 |
| `podman quadlet install/list/print/rm` | [확인 필요] | [확인 필요] | 로컬 6.2.1 에서 존재 확인 | 미사용(대안) | 참고자료 2항 |
| `Umask`, `SetMountsDependency` | 없음 [확인 필요] | 없음 [확인 필요] | 6.2.0 추가(`Wants` 는 systemd 256+) | 미사용 | 참고자료 1, 2-1 |
| rootless 기본 네트워크 | slirp4netns [확인 필요: 참고자료는 pasta 기본이 5.0 부터라고만 서술] | pasta | pasta (slirp4netns 는 6.0 에서 제거) | pasta 가정 | 참고자료 1, 3항 |
| 네트워크 백엔드 | netavark 또는 CNI [확인 필요] | netavark 필수 점검(CNI 병존 가능 [확인 필요]) | netavark 만(CNI 제거) | netavark 요구 | 참고자료 1항 |
| 방화벽 드라이버 | [확인 필요] | iptables 또는 nftables [확인 필요] | nftables(iptables 드라이버 제거) | `nft` 존재 확인 | 참고자료 1항 |
| rootlessport 원 IP 보존(nft/iptables 필요) | [확인 필요] | 지원(버전 미명시) | 지원, `rootless_port_forwarder="pasta"` 실험적(6.0) | 시험 필수(5.6절) | 참고자료 3항 |
| cgroups | v1/v2 [확인 필요] | v2 권장 [확인 필요] | **v2 필수**(v1 미지원) | v2 요구 | 참고자료 1항 |
| 저장소 DB | BoltDB [확인 필요] | BoltDB 또는 SQLite [확인 필요] | SQLite(BoltDB 자동 이전 시도) | - | 참고자료 1항 |
| `volume prune` 기본 | 모든 미사용 이름 있는 볼륨 [확인 필요] | 동일 [확인 필요] | 익명 볼륨만(6.0) | 사용 금지(11.7절) | 참고자료 1항 |
| `podman secret create --replace`, `inspect --showsecret` | [확인 필요] | [확인 필요] | 로컬 6.2.1 help 로 확인 | 사용(9절) | 참고자료 6항 |
| `skopeo copy dir:`, `--preserve-digests`, `podman save --format oci-archive`, `podman load -i` | 지원 [확인 필요: 버전별] | 지원 [확인 필요: 버전별] | 지원 | 사용(10절) | 참고자료 5항 |
| `podman volume export/import` | [확인 필요] | [확인 필요] | 문서 확인 | 선택 | 참고자료 8항 |
| CDI GPU(`--device nvidia.com/gpu=all`) | 4.1.0 이상에서 CDI 이름 지원 | 지원 | 지원 | 선택(8.8절) | 참고자료 10항 |
| Quadlet `AddDevice=` 에 CDI 이름 | [확인 필요] | [확인 필요] | **변환 확인**(6.2.1 dryrun: `--device nvidia.com/gpu=all`). 실제 GPU 사용은 미검증 | 선택 | 참고자료 10항, 8.9절 실측 |
| `podman auto-update`(`registry`/`local`) | [확인 필요] | [확인 필요] | 문서 확인 | **미사용** | 참고자료 2-4 |
| 헬스 systemd 유닛 이름 | - | - | 6.2.0 에서 변경 | 이름 하드코딩 금지 | 참고자료 1항 |
| companion 도구 요구(Buildah 1.44, Skopeo 1.23, Netavark/Aardvark 2.0) | - | - | 6.0 부터(2차 보도) | 6.x 채택 시 확인 | 참고자료 2-1 |

### 14.1 버전별 권고

| 버전 | 판단 | 조건 |
|---|---|---|
| **5.4 이상 (RHEL 9.6 기본 5.4.0)** | **기준선(권고)** | 8.9절 dryrun 통과가 합격 조건. `[확인 필요]` 키가 해석되지 않으면 8.9절 대체 표 적용 |
| 6.x | 허용 | 6.0 변경(slirp4netns·CNI·BoltDB·cgroups v1 제거, nftables)이 호스트 구성과 맞는지, companion 도구 버전이 함께 맞는지 확인. 5.x 에서 올릴 때는 5.8 경유(11.6절) |
| 4.9 | **비권장** | `[확인 필요]` 가 많고 rootless 네트워크가 pasta 가 아닐 수 있다. 쓸 수밖에 없다면 4.9 에서 `Notify=healthy`·`.network`·`Secret=` 옵션을 시험으로 증명하고 증명 못 한 키는 `podman run` 래퍼 스크립트(수동 systemd 유닛)로 대체한다 |

### 14.2 운영 호스트 확정 결과 기록

| 항목 | 값 | 확인자·일자 |
|---|---|---|
| `podman --version` | | |
| `netavark` / `aardvark-dns` / `passt` / `systemd` | | |
| dryrun 이 모르는 키 | | |
| 대체한 키 | | |
| `rootlessport` 원 IP 보존 | 보존 / 미보존 | |
| `Internal` 네트워크 게시 경로(참고 시험) | 동작 / 미동작 / 미시험 | |

---

## 15. 수용 시험 체크리스트

운영 호스트에서 구축 완료 후(그리고 릴리스마다 핵심 항목) 수행한다. 각 항목의 결과(통과/실패, 일시, 담당자, 증빙 파일)를 점검표에 기록한다. "클라이언트"는 사용자 대역의 별도 PC 이다. 합격은 **전 항목 통과**이며, 예외는 승인 근거와 함께 기록한다.

### 15.1 설치·반입

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-01 | 호스트 사전 점검 | 2.9절 `pps-preflight.sh`, 기록표 작성 | FAIL 0, 6443 미사용 확인 | CON-04 |
| AT-02 | 6443 단독 점유와 기존 서비스 무영향 | 구축 전후 `ss -ltn` 목록 비교(2.6절 기준선) | 새로 생긴 리슨이 6443 하나(`rootlessport`), 기존 포트 변화 없음 | CON-03, CON-04 |
| AT-03 | Quadlet 해석 | 8.9절 dryrun | 오류·모르는 키 0, 유닛 전부 생성, 대응표의 인자가 모두 확인 | NFR-C-03 |
| AT-04 | 반입 검증 | 10.4~10.5절 | 서명·체크섬 통과, 이미지 ID 일치, 다이제스트 일치 여부 기록 | NFR-S-06, CON-05 |
| AT-05 | 외부 레지스트리 차단 | `podman pull docker.io/library/alpine:latest` | 실패(정책 거부/차단). 실패 시점 외부 연결 시도 없음. 검증된 tar 의 `podman load` 는 성공 | CON-01, NFR-S-06 |
| AT-06 | 전체 기동과 순서 | 8.9절 기동 시험 | 컨테이너 4(또는 5)개 healthy, 시작 시각 `db < web < proxy`, 3분 이내 | NFR-O-01 |
| AT-32 | 컨테이너 보안 설정 | `podman info`(rootless true), `podman inspect <이름> --format '{{.HostConfig.CapDrop}} {{.HostConfig.ReadonlyRootfs}} {{.Config.User}} {{.HostConfig.SecurityOpt}}'` | rootless, `ALL` 드롭, 읽기 전용, 비루트 UID(10001/999), `no-new-privileges` | NFR-S-05, CON-02 |
| AT-33 | 시크릿 비노출 | `podman inspect pps-web --format '{{.Config.Env}}'`, `podman exec pps-web env`, 이미지 `podman history --no-trunc` | 비밀 값이 환경 변수·이미지 레이어·유닛 파일에 없음. 시크릿은 `/run/secrets/*`(0400) | NFR-S-05 |

### 15.2 6443 접속·TLS·헤더

| ID | 시험 | 절차 | 합격 기준 | 관련 |
|---|---|---|---|---|
| AT-07 | 6443 접속 | 클라이언트 `curl --cacert ca-root.pem https://<호스트 FQDN>:6443/pps-industry/` 와 브라우저 | 200, 대시보드 표시, 자물쇠 정상 | CON-03, NFR-S-01 |
| AT-08 | TLS 버전 | `openssl s_client -tls1_2`/`-tls1_3` 성공, `-tls1_1`/`-tls1` 실패 | 1.2·1.3 만 허용 | NFR-S-01 |
| AT-09 | 인증서 | `openssl s_client -showcerts`, `openssl x509 -noout -ext subjectAltName` | 내부 CA 체인 검증 OK, SAN 에 접속 FQDN, 유효기간 정상 | NFR-S-01 |
| AT-10 | 평문 접근 | 클라이언트 `curl -i http://<호스트 FQDN>:6443/` | 301 → `https://…:6443/` 또는 오류. 평문 응답 본문 없음 | NFR-S-01 |
| AT-11 | OCSP 비활성 | `openssl s_client -connect … -status </dev/null` | "no response sent"(stapling 없음), 연결 지연 없음(1초 이내) | CON-01 |
| AT-12 | 게시 포트 단일 | 호스트 `ss -ltnp`, 가능하면 클라이언트에서 5432·8080·8000·8443 접속 | `ppsrun` 의 리슨은 6443 하나, 나머지 접속 불가 | CON-03 |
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
| AT-21 | 재부팅 후 자동 기동 | 관리자가 `reboot`, **누구도 로그인하지 않음** | 10분 이내 전체 healthy, 6443 응답 200 | NFR-O-01 |
| AT-22 | 장애 주입: 웹 프로세스 종료 | `podman kill pps-web` | 60초 이내 재기동·healthy, 프록시 요청 복구 | NFR-O-01 |
| AT-23 | 장애 주입: DB 정지·복구 | `systemctl --user stop pps-db` 후 시작 | 정지 중 화면은 요청 번호가 있는 오류, 복구 후 재시작 없이(또는 자동) 정상 | NFR-O-01 |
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
| AT-30 | 업그레이드·롤백 | 새 태그 적용 → 직전 태그로 롤백(11.6절) | 롤백 15분 이내, 롤백 후 AT-07 통과 | NFR-O-04 |
| AT-31 | 반입 위변조 거부 | 패키지 tar 1바이트 변경 또는 `SHA256SUMS.asc` 삭제 후 `pps-import-release.sh` | 실패로 중단, `rejected/` 기록, 이미지 적재 없음 | NFR-S-06, FR-J-01 |
| AT-36 | 오프라인 점검 | 호스트의 외부 경로를 앞단에서 차단한 상태로 전체 재기동·접속·배치 실행, `ss -tn state syn-sent`·방화벽 drop 카운터 관찰 | 기능 정상, 허용 목록 밖 연결 시도 0 | CON-01, NFR-O-05 |

총 41개(요청 25개 이상). 실패 항목은 12절 문제 해결표를 먼저 본다.

---

## 16. 추적 표

이 문서가 충족하는 요구사항과 해당 절이다. (ID 는 [00 문서 7절](00_설계_전제_결정사항.md) 목록 기준. "일부"는 이 문서가 배포·운영 측면만 담당하고 나머지는 다른 문서가 담당한다는 뜻이다.)

| 요구사항 ID | 충족 내용 | 절 |
|---|---|---|
| CON-01 | 설치·기동·운영 어느 단계도 인터넷 접근 없음. 외부 의존 표, 레지스트리 차단, OCSP 비활성, 내부 NTP | 0, 2.8, 6.6, 7.3, 10.6, AT-05·11·36 |
| CON-02 | rootless Podman(`ppsrun`), 비루트 컨테이너 | 3, 8, AT-32 |
| CON-03 | 호스트 게시 6443 단일, 프록시 한 곳, 비게시 포트 시험 | 1, 5, V-NET-06, AT-02·12·20 |
| CON-04 | 6443 충돌 점검, 기존 서비스 기준선, 방화벽 규칙 무변경 확인, 자원 한도 | 2.6, 5.2, 8, AT-01·02 |
| CON-05 | 이미지·패키지 반입 절차, 서명·체크섬 검증, 보관 | 10, AT-04·31 |
| NFR-S-01 | TLS 1.2+, 6443 단일 포트, CSR·교체 절차 | 5, 6, AT-07~11 |
| NFR-S-02 | `X-Forwarded-Proto` 전달, Secure 쿠키 시험, 세션 키 시크릿(일부) | 6.5, 7.5, 9, AT-15 |
| NFR-S-03 | 프록시 보안 응답 헤더·CSP·Cache-Control·비노출 경로·메서드 제한 | 7.5, AT-14·16·39 |
| NFR-S-04 | 원 IP 보존, 접근 로그 보존·회전, 감사 HMAC 키 시크릿(일부) | 5.6, 9, 11.3, AT-13·40 |
| NFR-S-05 | rootless, cap-drop, read-only, no-new-privileges, podman secret, 네트워크 격리 | 4, 8, 9, AT-17~19·32·33 |
| NFR-S-06 | 서명·SBOM·취약점 검사 후 반입, 정책 차단 | 10, AT-04·05·31 |
| NFR-O-01 | systemd 자동 기동·재시작·헬스체크 | 8, 11.1~11.2, AT-06·21~25 |
| NFR-O-02 | 일 1회 백업, 복구 절차·훈련, RPO/RTO 검증 | 11.5, AT-27·28 |
| NFR-O-03 | journald·프록시 접근 로그·요청 번호 | 3.2, 11.3, AT-34 |
| NFR-O-04 | 롤백 15분 이내 절차와 시간 예산 | 10.7, 11.6, AT-30 |
| NFR-O-05 | 오프라인 설치·업그레이드, 런타임 외부 의존 0 | 7.3, 10, 11.6, AT-29·36 |
| NFR-O-06 | 디스크·메모리 임계 경보 | 11.4, 11.7, AT-24·26·41 |
| NFR-C-03 | 운영 Podman 버전에서 해석되는 유닛, dryrun, 호환 매트릭스 | 8.9, 13, 14, AT-03 |
| NFR-P-01 | 수용 시험의 성능 스모크(일부: 프록시 압축·캐시 포함) | 7.5, AT-35 |
| NFR-P-03 | 배치 2시간 완료 확인(일부: 컨테이너 자원·헬스 설정) | 8.6, AT-38 |
| NFR-M-01 | 설정 외부화(환경 파일·시크릿·릴리스 매니페스트), 운영 문서(일부) | 7.4, 9, 10.3, 11 |
| FR-J-01 | 반입 패키지 서명 공개키 시크릿, 검증 후 적재(일부: 서명 검증 앱 로직은 04) | 9.1, 10.5, AT-31 |
| FR-J-06 | `pps-egress` 와 호스트 방화벽 허용 대상 하나(옵션 B, 일부) | 4.7 |
| FR-R-09 | pdf.js 번들·CSP 지원(일부: 화면 동작은 02·08) | 7.3, 7.5, AT-37 |
| FR-R-11, FR-I-04, FR-H-02, FR-L-02, FR-X-01 | 엑셀 즉석 생성용 프록시 읽기 제한 시간·버퍼링 해제(일부) | 7.5 |

---

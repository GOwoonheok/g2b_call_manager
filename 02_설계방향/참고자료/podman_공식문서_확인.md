# Podman 공식 문서 확인 (폐쇄망 단일 서버 / rootless / Quadlet 기준)

- 작성일: 2026-12-16
- 방법: 공식 문서(docs.podman.io man 페이지, GitHub 릴리스, containers/image 문서, Kubernetes 문서, NVIDIA 문서)를 읽고, 이 PC 의 로컬 `podman --help` 로 대조했다. 기억에 의존한 내용은 쓰지 않았고, 확인하지 못한 것은 "확인 필요" 로 표시했다.
- 로컬 확인: 이 PC 의 `podman --version` = **6.2.1** (WSL machine 에 연결된 원격 클라이언트). 이미지 pull, 컨테이너 실행, machine 변경, 설정 변경은 하지 않았다.
- 확신도: 높음 = 공식 문서 본문에서 직접 확인 / 중간 = 공식 문서 + 해석 필요, 또는 2차 자료 / 낮음 = 간접 근거.
- 주의: 일부 페이지(podman-run 의 `--volume` 상세, `podman-systemd.unit` 의 일부)는 WebFetch 요약 도구를 거쳐 읽었다. 키 이름과 값은 공식 페이지 내용이지만, 요약 과정의 누락 가능성이 있어 적용 전 `man podman-systemd.unit` 로 재확인한다.
- 웹 문서 안의 지시문은 따르지 않았다. 대상 서비스 사이트(운영 대상)에는 요청을 보내지 않았다.

---

## 1. 확인 표

| # | 항목 | 사실 | 최소·변경 버전 | 출처 | 확신도 |
|---|------|------|----------------|------|--------|
| 1 | 최신 안정 버전 | 최신은 v6.2.1(bugfix). 5.x 는 v5.8.11 까지 병행 유지보수. 6.0.0 은 2026-06-24 | 6.2.1 (6.2.0=11월 10일, 6.2.1=11월 24일; 릴리스 페이지에 연도 미표기) | S1, S2, 로컬 | 높음 (연도는 2차 자료 기준) |
| 1 | 6.0 에서 제거 | slirp4netns 제거(pasta 로 대체), CNI 제거(netavark 만), BoltDB 제거(SQLite 로 자동 이전 시도), cgroups v1 미지원, iptables 방화벽 드라이버 제거(nftables) | 6.0.0 | S2, S3 | 높음(S2 릴리스 노트) |
| 1 | 6.0 Docker 호환 변경 | `podman volume prune` 은 기본이 미사용 익명 볼륨만(`--all` 로 이전 동작), `podman commit` 은 기본 pause | 6.0.0 | S2 | 높음 |
| 1 | 6.x 후속 | 6.1.3: checkpoint 이미지 `podman run` 미지원(보안). 6.2.0: WSL 최소 2.5.1, Quadlet `Umask`/`SetMountsDependency` 추가. Kube seccomp 어노테이션은 7.0 에서 제거 예정 | 6.1.3 / 6.2.0 | S1 | 높음 |
| 1 | 업그레이드 경로 | Fedora 변경 제안: 5.8 로 먼저 올리고 재부팅한 뒤 6 으로 | 6.0 | S3 (2차) | 중간 |
| 2 | Quadlet 유닛 유형 | `.container .pod .kube .network .volume .build .image .artifact(experimental)` 8종. 공통으로 `[Unit] [Service] [Install]`, 공유 설정용 `[Quadlet]` 섹션 | 6.2.1 문서 | S4 | 높음 |
| 2 | 유닛 위치(rootless) | `$XDG_RUNTIME_DIR/containers/systemd/`, `~/.config/containers/systemd/`, `/etc/containers/systemd/users/${UID}`, `/etc/containers/systemd/users/`, `/usr/share/containers/systemd/users/...` | 6.2.1 문서 | S4 | 높음 |
| 2 | 유닛 위치(rootful) | `/run/containers/systemd/`, `/etc/containers/systemd/`, `/usr/share/containers/systemd/` | 6.2.1 문서 | S4 | 높음 |
| 2 | 변환 결과 확인 | `/usr/lib/systemd/system-generators/podman-system-generator --user --dryrun`, 검증은 `systemd-analyze --user --generators=true verify x.service` | 6.2.1 문서 | S4 | 높음 |
| 2 | [Install] | 생성 시점에 적용되므로 `systemctl enable` 불필요. 지원 키는 `Alias`, `WantedBy`, `RequiredBy`, `UpheldBy` 만 | 6.2.1 문서 | S4 | 높음 |
| 2 | 기동 순서 | `[Unit]` 의 `After=/Requires=` 에 `x.container` 이름을 쓴다. `Pod=`, `Network=x.network`, `Volume=x.volume:`, `Image=x.image` 참조는 의존성이 자동 생성 | 6.2.1 문서 | S4 | 높음 |
| 2 | `podman quadlet` 명령 | `install / list(ls) / print / rm / exists` 하위 명령 존재(로컬 6.2.1 help 로 install/list/print/rm 확인) | 도입 버전 확인 필요 | S5, 로컬 | 높음(존재), 도입 버전 미확인 |
| 3 | rootless 기본 네트워크 | pasta 가 기본(5.0 부터). slirp4netns 는 6.0 에서 제거. 사용자 정의 브리지 네트워크의 포트 게시는 기본 `rootlessport` | 5.0 / 6.0 | S6, S2 | 높음 |
| 3 | 출발지 IP 보존 | rootlessport 는 원격 TCP 연결의 출발지 IP 를 보존(nft 또는 iptables 필요). UDP, loopback, 동일 호스트 연결은 보통 변환됨. `rootless_port_forwarder="pasta"` 는 실험적이며 TCP/UDP 모두 보존(특정 passt 버전 필요) | 6.0 에서 pasta 옵션 | S6, S2 | 높음 |
| 3 | 1024 미만 포트 | rootless 는 기본 바인딩 불가. `net.ipv4.ip_unprivileged_port_start` 로 낮춤. **6443 은 1024 이상이므로 이 sysctl 제한 대상이 아니다** | - | S6 | 높음 |
| 3 | 127.0.0.1 게시 | `-p 127.0.0.1:8080:80`. Quadlet 은 `PublishPort=127.0.0.1:8080:80`. IP 생략 시 전체 주소 | - | S7, S4 | 높음 |
| 3 | 이름 해석 | 사용자 정의 네트워크는 DNS 기본 활성(aardvark-dns). 컨테이너 이름과 12자 단축 ID 가 항상 등록. 별칭은 `alias=`/`NetworkAlias` | - | S8, S9 | 높음 |
| 3 | internal 네트워크 | `--internal` / Quadlet `Internal=`. bridge 는 해당 브리지의 IP 포워딩을 끄고 기본 경로를 안 넣는다. aardvark-dns 는 컨테이너 이름만 해석, 나머지는 NXDOMAIN | - | S9 | 높음 |
| 4 | linger | RHEL 문서가 `loginctl enable-linger <user>` 를 부팅 시 기동·로그아웃 후 유지의 전제로 안내 | - | S10 (2차: RH/Oracle 가이드) | 중간 |
| 4 | Notify=healthy | 헬스 상태가 healthy 가 될 때까지 기동 알림을 지연. `HealthCmd` 필요. Quadlet 은 `.container` 에 `Type=notify` 설정 | - | S4 | 높음 |
| 4 | auto-update | 정책 `registry`(원격 다이제스트 비교, 레지스트리 접근 필요, 완전한 이미지 이름 필요) / `local`(로컬 저장소 비교, 레지스트리 불필요). `--dry-run`, `--rollback`(기본 true). 타이머 `podman-auto-update.timer` 매일 자정 | - | S11 | 높음 |
| 5 | save/load | `podman save --format` 은 `docker-archive`(기본), `oci-archive`, `oci-dir`, `docker-dir`. `podman load -i` 로 복원, 태그·레이어·히스토리 유지 | - | S12, S13 | 높음 |
| 5 | skopeo copy | `docker://`, `dir:`, `docker-archive:`, `oci:`, `containers-storage:` 예시 확인. `--preserve-digests`(보존 불가 시 실패), `--all`, `--sign-by`, `--sign-by-sigstore`, `--remove-signatures`, `--format` | - | S14 | 높음 (`oci-archive:` 는 해당 페이지에서 미확인) |
| 5 | policy.json | `default` 를 `reject` 로 두고 scope 별 `signedBy`(GPG) 또는 `sigstoreSigned` 허용을 권장. 위치는 `~/.config/containers/policy.json` 이 있으면 그것, 없으면 `/etc/containers/policy.json` | - | S15 | 높음 |
| 5 | registries.conf | `[[registry]] prefix/location/blocked/insecure`, `[[registry.mirror]] location/pull-from-mirror`. 위치는 `~/.config/containers/registries.conf` 우선, 없으면 `/etc/containers/registries.conf`. 짧은 이름은 `short-name-mode` | - | S16 | 높음 |
| 6 | podman secret | `secret create [--driver file\|pass\|shell] [--replace\|--ignore] [--env] [-l]`, 최대 512 kB. `--replace` 는 실행 중 컨테이너에 영향 없고 새 컨테이너부터 적용. `inspect --showsecret` 로 값 표시(로컬 help 확인) | - | S17, 로컬 | 높음 |
| 6 | secret 주입 | `--secret name,type=mount\|env,target=...,uid=,gid=,mode=`. mount 는 기본 `/run/secrets/<target>`, uid/gid 기본 0, mode 기본 0444. Quadlet `Secret=` 은 같은 형식(`secret[,opt=opt]`) | - | S7(podman-run), S4 | 높음 (Quadlet 쪽 세부 옵션 목록은 미확인) |
| 7 | 볼륨 라벨 | `z`=공유 라벨, `Z`=비공유(컨테이너 전용) 라벨, 전체 트리 재귀 relabel. 시스템·홈 디렉터리 relabel 금지, 대신 `label=disable`. Pod 안 컨테이너는 라벨 공유 | - | S7 | 높음 |
| 7 | semanage port / firewalld | 이번 조사에서 공식 문서로 확인하지 못함 | - | - | 확인 필요 |
| 8 | 볼륨 export/import | `podman volume export VOL -o x.tar`, `podman volume import VOL x.tar`(볼륨이 먼저 존재해야 함, 기존 내용과 병합되며 tar 쪽이 우선) | 도입 버전 확인 필요 | S18, S19 | 높음 |
| 8 | 저장소 위치 | rootless 기본 `~/.local/share/containers/storage`. rootless 는 `/etc/containers/storage.conf` 의 graphroot/runroot 를 무시, 사용자별 `~/.config/containers/storage.conf` 로 재정의 | - | S20 | 높음 |
| 8 | `system df` | 이미지·컨테이너·볼륨 사용량. 이미지 reclaimable 값은 공유 레이어를 중복 계산해 과대 표시될 수 있음 | - | S21 | 높음 |
| 9 | 자원·보안 옵션 | `--memory`, `--cpus`, `--pids-limit`, `--read-only`(+`--read-only-tmpfs` 기본 true), `--cap-drop`, `--security-opt no-new-privileges / label=disable / seccomp=`, `--tmpfs`, `--userns=auto\|keep-id\|nomap\|host` | - | S7 | 높음 |
| 9 | Quadlet 대응 키 | `Memory`, `PidsLimit`, `ReadOnly`, `ReadOnlyTmpfs`, `DropCapability`, `AddCapability`, `NoNewPrivileges`, `SeccompProfile`, `SecurityLabelDisable`, `SecurityLabelType`, `Tmpfs`, `UserNS`, `User`, `Group`, `Ulimit`, `Sysctl`. `--cpus` 의 직접 대응 키는 확인 못 함(`PodmanArgs=--cpus=2` 로 우회) | - | S4 | 높음 / `--cpus` 대응은 미확인 |
| 10 | GPU(CDI) | `nvidia-ctk cdi generate --output=...`, `podman run --device nvidia.com/gpu=all --security-opt=label=disable`. Podman 4.1.0 이상이 CDI 이름을 `--device` 로 받음. CDI 스펙은 `/etc/cdi`, `/var/run/cdi` 에서 로드 | 4.1.0 / toolkit 1.18.0 (자동 갱신 서비스) | S22 | 높음 |
| 10 | rootless GPU 제약 | NVIDIA 문서는 CDI 가 rootless 호환성을 높인다고만 언급. toolkit v1.20.2 로 만든 스펙은 사용자 네임스페이스 컨테이너 기동을 막는 문제가 있어 업그레이드 후 재생성 필요. 그 외 rootless 설정 절차는 문서에서 확인 못 함 | toolkit 1.20.2 문제 | S22, S23 | 중간 |
| 10 | Quadlet GPU | `AddDevice=` 형식은 `HOST-DEVICE[:CONTAINER-DEVICE][:PERMISSIONS]`. CDI 이름(`nvidia.com/gpu=all`) 사용이 문서에 명시되지는 않음 | - | S4 | 낮음(동작은 로컬 검증 필요) |
| 11 | 도구 선택 | `podman generate systemd` 는 "Quadlet 사용을 권장", 신규 기능 없음. `podman compose` 는 외부 provider(docker-compose / podman-compose)를 호출하는 얇은 래퍼. `podman kube play` 는 K8s YAML 일부만 지원 | - | S24, S25, S26 | 높음 |
| 12 | 6443 | Kubernetes 컨트롤 플레인 인바운드 TCP 6443 = Kubernetes API server | - | S27 | 높음 |
| 13 | 배포판 기본 버전 | RHEL 9.6 / RHEL 10.0: podman 5.4.0 (Red Hat 에라타 RHSA-2025:9144, 9146 의 패키지 버전, 검색 결과 기준). Ubuntu 24.04: 4.9.3+ds1. 그 외는 아래 표 | - | S28, S29, S30 | 중간 |
| 14 | podman machine | `podman machine set --cpus N -m MiB --disk-size GiB`, `init` 기본값 cpus 8 / 메모리 2048 MiB / 디스크 100 GiB(로컬 help). 로컬 6.2.1 help 의 `set` 에서 provider 제한 문구 없음 | - | 로컬, S31 | 높음(명령), 문서 `set` 페이지는 QEMU 만이라 하나 로컬 help 와 불일치 |
| 14 | host.containers.internal | host-gateway 주소로 추가. `--no-hosts` 나 containers.conf 로 끔. podman machine 에서는 gvproxy DNS 가 해석 | - | S7 | 높음 |

### 배포판별 기본 Podman 버전 (항목 13, 공식 근거가 있는 것만)

| 배포판 | 기본 버전 | 근거 | 확신도 |
|--------|-----------|------|--------|
| RHEL 8 | 확인 필요. Red Hat 문서는 container-tools 스트림(rhel8 rolling 등)만 설명하고 podman 버전 번호는 명시하지 않음. AlmaLinux 8 AppStream 에 4.9.4 가 보인다는 Repology 정보가 있으나 2차 자료 | S28, S32 | 낮음 |
| RHEL 9 | 9.6 에서 podman 5.4.0. RHEL 9/10 은 단일 rolling 스트림(연 최대 4회 rebase) 이라 마이너 버전에 따라 달라짐 | S28, S29 | 중간 |
| RHEL 10 | 10.0 에서 podman 5.4.0. Repology: CentOS Stream 10 에 6.2.0/6.1.0 | S28, S29, S32 | 중간 |
| Rocky / Alma 8,9,10 | 업스트림 RHEL 추종. Alma 9 AppStream 5.8.5, Alma 8 4.9.4(Repology, 2차). Rocky 는 확인 못 함 | S32 | 낮음 |
| Ubuntu 22.04 | 확인 필요(packages.ubuntu.com 접속 실패) | - | 확인 필요 |
| Ubuntu 24.04 | 4.9.3+ds1 (universe, security 4.9.3+ds1-1ubuntu0.1 이상) | S30 | 높음 |
| Ubuntu 26.04(resolute) | 5.7.0+ds2 (패키지 페이지 검색 결과) | S30 | 중간 |

위 표에서 Ubuntu 24.04 의 4.9.3 은 Quadlet 의 6.x 신규 키(예: `Umask`, `.artifact`)와 pasta 기본값 등을 갖지 못할 수 있다는 점이 중요하다. 폐쇄망에서는 배포판 패키지가 사실상 고정이므로 "설치될 버전에서 쓰는 키가 지원되는지" 를 반드시 대상 서버에서 확인해야 한다.

---

## 2. 항목별 설명

### 2-1. 버전과 5.x -> 6.x 변화 (항목 1)
- 로컬 PC 와 공식 릴리스 페이지가 모두 6.2.1 을 최신으로 가리킨다. 5.x 는 5.8.11 까지 병행 보안·버그 수정이 나온다(6.1.3 과 5.8.8 에 같은 보안 수정 및 checkpoint 이미지 제한).
- 폐쇄망 운영에 직접 영향이 큰 6.0 변경: (a) slirp4netns 제거로 rootless 네트워크는 pasta 하나, (b) CNI 제거로 netavark/aardvark-dns 만, (c) cgroups v2 필수(Quadlet 도 cgroup v2 필요), (d) 방화벽 드라이버는 nftables, (e) 저장소 DB 는 SQLite(BoltDB 발견 시 자동 이전 시도), (f) Quadlet 설치물이 하위 디렉터리로 추적되며 Quadlet 을 지워도 연관 파일이 자동 삭제되지 않음, (g) 6.0 부터 companion 도구 버전(Buildah 1.44, Skopeo 1.23, Netavark/Aardvark 2.0)이 요구된다는 2차 자료 보도가 있다(S3, 공식 릴리스 본문 직접 확인은 못 함).
- 5.x 에서 6.x 로 넘어갈 때는 대상 서버의 netavark, aardvark-dns, pasta(passt), systemd 버전이 함께 맞아야 한다. `SetMountsDependency=Wants` 는 systemd 256 이상이 필요하다.
- 6.2.0 의 "healthcheck systemd 유닛 이름 변경" 은 모니터링 스크립트에서 유닛 이름을 하드코딩했다면 영향이 있다.

### 2-2. Quadlet (항목 2)
- `.container` 의 Type 은 Quadlet 이 `notify` 로 설정한다. 이미지 pull 이 90초를 넘기면 `[Service] TimeoutStartSec=` 을 늘리거나 미리 pull(폐쇄망에서는 `podman load` 로 미리 적재)한다.
- 컨테이너 기본 이름은 `systemd-%N` 이다. 다른 컨테이너가 이름으로 접근하려면 `ContainerName=` 을 지정하거나 네트워크 별칭을 쓴다.
- 의존성은 `After=pps-db.container` + `Requires=pps-db.container` 처럼 쓴다. 단 이것은 "기동 순서" 이지 "DB 가 쿼리 가능" 을 보장하지 않는다. DB 가 준비된 뒤 기동하려면 DB 쪽에 `HealthCmd` + `Notify=healthy` 를 걸어 서비스가 healthy 때 started 되게 하는 구성이 문서상 가능하다(이 조합의 정확한 시퀀스는 대상 서버에서 확인 필요).
- 로컬 파일 제공: `Volume=./conf:/etc/app:ro,z` 처럼 `.` 로 시작하는 원본 경로는 유닛 파일 기준 상대 경로로 해석된다. `EnvironmentFile=` 도 절대 경로 또는 유닛 기준 상대 경로. `.build` 는 `File=`, `SetWorkingDirectory=`, `.kube` 는 `Yaml=`.
- 변환 확인: 먼저 `podman-system-generator --user --dryrun` 로 생성 결과와 오류를 본다. 유닛이 `not found` 이면 문법 오류이거나 설치된 Podman 이 해당 키를 모르는 경우다(공식 문서의 안내).
- `[Install]` 은 생성 시점에 적용되어 `systemctl enable` 이 필요 없다(문서). rootless 부팅 자동 기동에는 문서 예시대로 `WantedBy=default.target` 을 쓴다. 기본 사용법 페이지의 팁은 `multi-user.target` 도 언급하나, 사용자 매니저에서의 의미는 이번에 확인하지 못했다.
- `/etc/containers/systemd/users/` 에 두면 모든 사용자 세션에서 실행되고, `users/${UID}/` 하위에 두면 해당 사용자만 대상이다(문서).
- rootless 에서는 Quadlet 이 `podman-user-wait-network-online.service` 에 After/Wants 를 자동 추가한다(문서).

### 2-3. rootless 네트워킹 (항목 3)
- 공개 포트 6443 은 1024 이상이므로 `ip_unprivileged_port_start` 를 건드릴 필요가 없다. 443 같은 낮은 포트를 쓰려면 sysctl(예: 443 이상으로 낮춤)이 필요하다(공식 rootless.md).
- 출발지 IP: 리버스 프록시가 접근 로그나 IP 제한에 클라이언트 IP 를 써야 한다면, 사용자 정의 브리지에서는 rootlessport 가 원격 TCP 에 대해 보존한다(nft/iptables 필요). 실제 환경에서 `X-Forwarded-For`/로그에 원 IP 가 찍히는지는 반드시 시험해야 한다. 같은 호스트에서 시험하면 변환된 IP 가 나올 수 있다.
- 기본 pasta 는 호스트의 주 인터페이스 IP 를 컨테이너에 복사하므로 컨테이너가 그 호스트 IP 로 호스트에 접속하지 못하고, 컨테이너 간 통신에는 별도 네트워크가 필요하다(문서). 따라서 여러 컨테이너는 사용자 정의 네트워크(`.network`) 에 올린다.
- `Internal=true` 네트워크는 외부 접근을 막는다. DB 와 배치만 internal 네트워크에 두고, 프록시만 외부 게시 네트워크에도 연결하는 구성이 가능하다. 단 internal 네트워크의 컨테이너는 포트 게시 경로가 어떻게 동작하는지(프록시가 internal 과 일반 네트워크 둘 다 붙는 경우) 대상 서버에서 확인해야 한다.
- 이름 해석은 사용자 정의 네트워크에서만 기본 동작한다. 같은 Pod 의 컨테이너는 Pod 이름으로 등록되며 localhost 로도 통신한다.

### 2-4. systemd 연동 (항목 4)
- 명령: `systemctl --user daemon-reload`, `systemctl --user start x.service`, `journalctl --user -u x.service`. 서비스 이름은 `x.container` -> `x.service`, `x.network` -> `x-network.service`, `x.volume` -> `x-volume.service`(문서의 `$name-network.service` 표기).
- linger: 로그인 없이 부팅 시 사용자 서비스를 올리려면 `loginctl enable-linger <user>` 가 필요하다는 것이 RHEL 가이드다. Podman 공식 man 페이지에서는 이 명령을 직접 확인하지 못했다(Podman 쪽 문서에 없음).
- 헬스체크: `HealthCmd`, `HealthInterval`, `HealthRetries`, `HealthStartPeriod`, `HealthTimeout`, `HealthOnFailure`. `--health-on-failure` 는 systemd 하에서 `restart` 대신 `kill` 또는 `stop` 을 쓰라고 안내한다(podman-run). Quadlet 문서는 `kill` 이면 systemd 가 서비스를 재시작한다고 설명한다.
- auto-update 를 폐쇄망에서 쓸 조건: (a) `AutoUpdate=registry` 는 내부 레지스트리가 접근 가능하고 이미지 참조가 완전한 이름(내부 레지스트리 호스트 포함)일 때만 의미가 있고, 인증은 `auth.json` 또는 라벨/환경변수로 지정한다. (b) 레지스트리가 없으면 `AutoUpdate=local`: 새 이미지를 `podman load` 로 같은 이름에 적재한 뒤 `podman auto-update` 를 실행하면 로컬 저장소 이미지와 비교해 유닛을 재시작한다. (c) 태그를 다이제스트로 고정하면 갱신되지 않으므로 고정(재현성)과 자동 갱신은 양립하기 어렵다. (d) 실패 시 롤백은 컨테이너가 READY 알림을 보낼 때 가장 신뢰할 수 있다(`Notify=healthy` 와 조합).
- 서명·검사 후 반입이라는 요구 때문에 자동 갱신보다 "반입 -> 검증 -> 명시적 재시작" 이 통제하기 쉽다. 선택은 설계 결정 사항이다.

### 2-5. 폐쇄망 이미지 공급망 (항목 5)
- 반입 포맷: `podman save --format oci-archive -o x.tar IMAGE` 또는 `skopeo copy docker://... oci-archive:x.tar` / `dir:/path`. 반입 서버에서는 `podman load -i x.tar` 또는 `skopeo copy dir:/path docker://내부레지스트리/...`.
- 다이제스트: skopeo 의 `--preserve-digests` 는 보존할 수 없으면 실패한다. 형식 변환(예: v2s2 -> oci)이 개입하면 다이제스트가 달라질 수 있다는 것은 해당 페이지의 간접 해석이다(문서가 직접 서술하진 않음). 따라서 "반입 전 다이제스트" 를 기록하고 반입 후에도 같은지 비교하는 절차를 둔다.
- 서명: 서명 정책은 `policy.json`. 문서가 `default` 를 `reject` 로 두기를 강하게 권장한다. 사설 키를 쓰는 GPG(`signedBy`) 와 sigstore(`sigstoreSigned`, 키 기반 또는 fulcio/rekor) 둘 다 지원한다. 인터넷 없이 검증하려면 키 기반(GPG 공개키 또는 sigstore 공개키 `keyPath`)이 현실적이다(Fulcio 는 Rekor 공개키 등 추가 요건이 있음을 문서에서 확인; 오프라인 가능 여부는 확인 필요).
- 차단/미러: `registries.conf` 에서 외부 레지스트리를 `blocked = true` 로 막고, `prefix`/`location` 으로 내부 레지스트리로 재작성하거나 `[[registry.mirror]]` 로 미러링한다. `short-name-mode` 와 `unqualified-search-registries` 를 제한해 짧은 이름 pull 을 막는다.
- 내부 레지스트리(Harbor, Nexus, registry:2)와 오프라인 빌드의 의존성 미러(pip/npm/apt 미러)는 Podman 문서의 범위가 아니라 각 제품 문서의 범위이며, 이번 조사에서는 확인하지 않았다.

### 2-6. 시크릿과 TLS (항목 6)
- `podman secret create name file` 또는 `-` 로 stdin. 기본 드라이버 `file` 은 "읽기 보호된 파일" 이라고만 설명하고 암호화한다고는 하지 않는다. 암호화 저장은 `pass` 드라이버(GPG).
- `inspect` 는 기본으로 값을 보이지 않고 `--showsecret` 으로만 값을 표시한다(로컬 help). 접근 가능한 사용자는 값을 읽을 수 있으므로 계정 권한 설계가 중요하다.
- 교체: `podman secret create --replace` 는 실행 중 컨테이너에는 반영되지 않고 새로 만들어진 컨테이너부터 적용된다. 유닛을 `systemctl --user restart` 해야 반영된다.
- 인증서 교체 시 프록시 reload: 시크릿(mount)을 쓴다면 `--replace` 후 프록시 컨테이너 재시작. 인증서를 볼륨/바인드 마운트 파일로 두는 경우에는 파일 교체 후 `podman exec 프록시컨테이너 <프록시의 reload 명령>` 또는 `systemctl --user reload` 를 쓸 수 있으나, Quadlet 의 `ExecReload` 사용 패턴이나 프록시별 reload 명령은 이번에 공식 문서로 확인하지 못했다.

### 2-7. SELinux 와 방화벽 (항목 7)
- 바인드 마운트는 `:z`(공유) 또는 `:Z`(비공유)로 relabel 한다. Quadlet 의 `Volume=` 도 같은 옵션 문자열을 전달한다고 기대되나 Quadlet 문서가 `z/Z/U` 를 서술하지는 않으므로 대상 서버에서 `--dryrun` 으로 변환 결과를 확인한다.
- 홈 디렉터리 같은 시스템 영역을 `:Z` 로 relabel 하지 말라는 경고가 공식 문서에 있다. 컨테이너 라벨 타입 `container_file_t` 와 `semanage port` 의 구체 절차는 이번 조사에서 공식 문서로 확인하지 못했다.
- rootless 로 6443 을 바인딩할 때의 SELinux 이슈: **근거 없음**. 6443 은 sysctl 제한 대상이 아니다. 검색에서는 특정 포트 바인딩 거부(`avc: denied { name_bind }`)와 `semanage port` 해결책의 일반적 설명만 나왔고 6443 고유 근거는 없었다. 6443 의 SELinux 포트 타입은 확인하지 못했다. 현장에서는 `ausearch -m avc` 로 직접 검증한다.
- firewalld 에서 6443/tcp 개방: 공식 문서 접속 실패(403)로 확인하지 못했다. 일반적 명령(`firewall-cmd --permanent --add-port=6443/tcp`, `--reload`)은 기억이므로 근거 있는 사실로 취급하지 않는다. 6.0 에서 nftables 로 바뀐 것과 firewalld 의 상호작용도 확인 필요.

### 2-8. 볼륨·백업·저장소 (항목 8)
- `podman volume export` 는 tar 를 stdout 또는 `-o` 로 낸다. DB 컨테이너가 쓰는 중인 볼륨을 export 하면 일관성이 보장되지 않는다. PostgreSQL 은 `pg_dump` 를 쓰고 볼륨 export 는 정지 상태 백업용으로 구분한다(일반 원칙이며 Podman 문서의 서술은 아님).
- `import` 는 기존 볼륨이 있어야 하고 병합한다.
- `podman system df` 는 사용량 파악, 정리는 `podman system prune`. 6.0 부터 `podman volume prune` 은 익명 볼륨만 기본 대상이다(실수로 이름 있는 볼륨을 지우는 위험이 줄었다). `system prune` 의 세부 옵션은 이번에 확인하지 못했다.
- PostgreSQL 데이터 디렉터리 권한: 문서 근거는 "이미지의 프로세스가 root 가 아니면 호스트 디렉터리에 쓸 수 없으니 `--userns=keep-id` 를 쓰라"는 안내(podman-troubleshooting 2차 보도)와 `:U` 옵션의 정의(컨테이너 UID/GID 로 호스트 소유자를 재귀 변경, 느릴 수 있음)다. 이름 있는 볼륨(Podman 이 관리)은 권한 문제가 적다. 공식 postgres 이미지의 UID(알려진 값은 999)와 `PGDATA` 설정은 Podman 문서가 아닌 이미지 문서 사항이며 이번에 확인하지 않았다.

### 2-9. 자원 제한·보안 강화 (항목 9)
- `--pids-limit` 기본값: 문서는 pids 컨트롤러 지원 시 2048 이라고 쓰지만, 로컬 6.2.1 클라이언트의 help 는 기본 -1(무제한)로 표기한다(원격 클라이언트 표기일 가능성). 명시적으로 `PidsLimit=` 을 지정한다.
- `--read-only` 이면 `/run`, `/tmp`, `/var/tmp` 에 tmpfs 가 기본으로 붙는다(`ReadOnlyTmpfs=true` 기본). PostgreSQL 같이 쓰기 경로가 많은 컨테이너는 `Tmpfs=`, `Volume=` 으로 쓰기 경로를 따로 지정한다.
- `NoNewPrivileges` 기본은 containers.conf 값(기본 false)이므로 명시해야 한다.
- `--userns=auto` 는 subuid 범위에서 고유 범위를 할당하고, `keep-id` 가 있거나 `nomap` 컨테이너가 있으면 실패한다(문서). 같은 서버에서 DB 는 `keep-id`, 다른 것은 `auto` 로 섞어 쓸 때 주의한다.

### 2-10. GPU (항목 10)
- NVIDIA 문서: Podman 에는 CDI 를 권장한다. CDI 스펙은 `nvidia-ctk cdi generate` 로 만들고, toolkit 1.18.0 부터 `nvidia-cdi-refresh.path/.service` 가 `/var/run/cdi/nvidia.yaml` 을 재생성한다. 드라이버 제거나 MIG 재구성은 수동 재생성.
- rootless 는 CDI 가 호환성을 높인다는 문장 외에 설정 절차를 문서에서 확인하지 못했다. 예제는 `--security-opt=label=disable` 을 쓴다. Quadlet 에서는 `SecurityLabelDisable=true` 로 대응된다고 보이나, GPU 컨테이너의 정확한 Quadlet 구성(`AddDevice=nvidia.com/gpu=all`)은 문서에 명시가 없어 **검증 필요**.
- 폐쇄망: NVIDIA 문서에 오프라인 설치 안내는 없다. 드라이버와 toolkit 패키지는 인터넷 영역에서 받아 반입해야 한다.
- Podman 6.0 은 `--gpus` 의 AMD 지원을 추가했다(S2). NVIDIA 는 CDI 이름이 문서의 권장 방식이다.

### 2-11. 도구 선택 (항목 11)
- 공식 문서의 직접 권고는 "systemd 로 실행할 때는 Quadlet" 이다(generate systemd 문서). `podman kube play` 는 Pod/Deployment/PVC/ConfigMap/Secret/DaemonSet/Job 일부만 지원하는 "완전한 Kubernetes 가 아님" 이다. `podman compose` 는 외부 provider 를 호출하는 래퍼이므로 provider(docker-compose 또는 podman-compose)를 폐쇄망에 따로 반입하고 관리해야 한다.
- 단일 서버 + systemd 자동 기동 + 의존성/헬스/재시작의 일관성 때문에, 공식 권장에 가장 가까운 것은 Quadlet(`.container/.network/.volume/.pod`)이다. `.kube` 는 이미 K8s YAML 이 있을 때의 선택지다. "폐쇄망 단일 서버 운영에 공식적으로 권한다" 는 문장 자체는 문서에서 찾지 못했다(Quadlet 권고만 확인).

### 2-12. 6443 (항목 12)
- Kubernetes 포트 문서의 컨트롤 플레인 표에 TCP 6443 이 "Kubernetes API server" 로 나온다. 같은 서버에 kube-apiserver 가 있을 가능성은 낮지만 충돌 점검: `ss -ltnp | grep ':6443'`. 같은 서버에서 K3s, kubeadm, minikube 류가 쓰이는지도 함께 본다. 사용 중인 도메인이나 클라이언트가 6443 을 쿠버네티스로 오인해 방화벽 정책에서 막힐 가능성은 조직 정책 확인 사항이다.

### 2-14. Windows 개발 환경 (항목 14)
- 로컬 확인: machine 이름 `podman-machine-default`, VM 종류 `wsl`, CPU 8, 메모리 2GiB, 디스크 100GiB. 조정: `podman machine set --cpus N --memory MiB --disk-size GiB [NAME]`(로컬 help). `init` 시 `-v` 기본 마운트에 `C:\:/mnt/c` 가 포함되어 있다(로컬 help). 문서(`set` 페이지)는 cpus/memory 가 "QEMU 전용" 이라고 쓰지만 6.2.1 help 에는 그런 제한이 없다. WSL 에서 실제 적용되는지는 변경하지 않았으므로 미확인.
- WSL 은 모든 배포판이 CPU/메모리를 공유하고, Hyper-V 는 개별 설정이다(공식 Windows 튜토리얼). Windows 파일시스템 마운트의 성능 주의는 공식 튜토리얼에서 찾지 못했다(EXT4 성능이 필요한 작업은 Linux 쪽에서 하라는 정도).
- rootless 기본, `--rootful` 은 `set` 으로 전환. 게시된 포트는 127.0.0.1 에 바인딩된다. machine 에서 `host.containers.internal` 은 gvproxy DNS 가 해석한다.
- WSL machine 에서 rootless 라는 점은 서버(리눅스 호스트)와 동일한 네트워크/SELinux 동작을 보장하지 않는다. 6443 바인딩, SELinux, firewalld, pasta 동작은 Windows 개발 환경에서 재현되지 않으므로 대상 리눅스 서버에서 별도로 확인한다.

---

## 3. Quadlet 예시 조각 (공식 문서에서 키 이름을 확인한 것만 사용)

아래는 구성 예시이며 값(이미지 다이제스트, 경로, 비밀 이름 등)은 가상이다. 컨테이너·네트워크 이름과 포트는 00 문서의 고정 규약에 맞췄다. 모든 키는 podman-systemd.unit 6.2.1 문서에 존재하는 키다. 대상 서버의 Podman 이 이 키를 모르면 `--dryrun` 에서 오류가 난다. 파일 위치(rootless): `~/.config/containers/systemd/`.

### 3-1. 네트워크 `pps-front.network` / `pps-back.network`
```ini
# pps-front.network : 프록시 <-> 앱 (일반 bridge)
[Network]
NetworkName=pps-front

# pps-back.network : 앱/배치 <-> DB, 외부 접근 차단
[Network]
NetworkName=pps-back
Internal=true
```

### 3-2. 볼륨 `pgdata.volume`
```ini
[Volume]
VolumeName=pgdata
```

### 3-3. PostgreSQL `pps-db.container`
```ini
[Unit]
Description=PostgreSQL

[Container]
Image=registry.internal/pps/db@sha256:<확인한 다이제스트>
ContainerName=pps-db
Network=pps-back.network
Volume=pgdata.volume:/var/lib/postgresql/data
Secret=pg_password,type=mount,target=pg_password
HealthCmd=pg_isready -U app
HealthInterval=30s
HealthRetries=3
HealthStartPeriod=30s
HealthTimeout=5s
HealthOnFailure=kill
Notify=healthy
NoNewPrivileges=true
DropCapability=ALL
Memory=2g
PidsLimit=512

[Service]
Restart=always
TimeoutStartSec=300

[Install]
WantedBy=default.target
```
- `DropCapability=ALL` 은 postgres 이미지가 기동 시 chown/gosu 에 필요한 capability 를 요구할 수 있어 `AddCapability=` 가 필요할 수 있다(이미지 동작, 이번에 미확인). 
- 시크릿 mount 의 기본 위치는 `/run/secrets/<target>`(podman-run). 이미지가 `*_FILE` 환경변수를 지원하는지는 이미지 문서 사항이다.
- `Secret=` 의 `type`, `target` 옵션은 `--secret` 옵션과 동일하다고 문서가 형식을 `secret[,opt=opt ...]` 로 서술한다. 세부 옵션 목록은 Quadlet 페이지에서 확인하지 못했다.

### 3-4. 웹 컨테이너 `pps-web.container`
```ini
[Unit]
Description=Web/API
After=pps-db.container
Requires=pps-db.container

[Container]
Image=registry.internal/pps/web@sha256:<다이제스트>
ContainerName=pps-web
Network=pps-front.network
Network=pps-back.network
EnvironmentFile=./pps-web.env
Secret=pg_password,type=env,target=DB_PASSWORD
ReadOnly=true
Tmpfs=/tmp
User=10001
NoNewPrivileges=true
DropCapability=ALL
Memory=1g
PidsLimit=256
HealthCmd=/app/healthcheck
Notify=healthy

[Service]
Restart=always

[Install]
WantedBy=default.target
```

### 3-5. 리버스 프록시 `pps-proxy.container` (외부에는 6443 하나)
```ini
[Unit]
After=pps-web.container
Requires=pps-web.container

[Container]
Image=registry.internal/pps/proxy@sha256:<다이제스트>
ContainerName=pps-proxy
Network=pps-front.network
PublishPort=6443:8443
Volume=./proxy/certs:/etc/proxy/certs:ro,z
Volume=./proxy/conf:/etc/proxy/conf:ro,z
ReadOnly=true
NoNewPrivileges=true
DropCapability=ALL
AddCapability=NET_BIND_SERVICE
AutoUpdate=local

[Service]
Restart=always

[Install]
WantedBy=default.target
```
- 컨테이너 내부 포트를 8443 처럼 1024 이상으로 두면 rootless 에서 `NET_BIND_SERVICE` 도 필요 없다(`AddCapability` 줄은 내부 포트가 1024 미만일 때만 의미). 
- 호스트의 특정 인터페이스에만 열려면 `PublishPort=127.0.0.1:6443:8443` 형식. 외부 공개이므로 위 예시는 IP 를 생략했다.
- `Volume=...:ro,z` 의 옵션이 Quadlet 에서 그대로 전달되는지는 문서에 서술이 없다. `--dryrun` 출력으로 확인한다.

### 3-6. Pod 구성(선택) `webpod.pod`
```ini
[Pod]
PodName=webpod
Network=pps-front.network
PublishPort=6443:8443
```
컨테이너 쪽에서는 `Pod=webpod.pod` 를 쓴다. Pod 안 컨테이너는 SELinux 라벨을 공유한다(podman-run 문서). Pod 서비스의 기본 Restart 는 `on-failure` 라고 문서에 나온다.

---

## 4. 확인하지 못한 것 (또는 확인이 불충분한 것)

1. firewalld 에서 6443/tcp 를 여는 공식 절차와 nftables(6.0) 와 firewalld 의 상호작용 (RHEL 문서 403).
2. rootless 6443 바인딩 시 SELinux 이슈 유무와 6443 의 포트 타입. `semanage port` 사용 절차의 공식 문서 확인. `container_file_t` 의 공식 설명.
3. Ubuntu 22.04 의 Podman 버전(packages.ubuntu.com 503), RHEL 8 의 podman 버전, Rocky 의 버전, RHEL 10 의 최신 마이너별 버전(6.x 를 기본으로 하는지).
4. `podman quadlet` 하위 명령의 도입 버전, `volume export/import` 도입 버전, Quadlet 개별 키의 "Added in" (문서에 표기 없음).
5. Quadlet `Volume=` 의 `z/Z/U` 옵션 전달 동작, `Secret=` 의 세부 옵션 목록, `AddDevice=` 에서 CDI 이름 사용 가능 여부(검증 필요).
6. `--cpus` 에 직접 대응하는 Quadlet 키(`PodmanArgs=` 우회로 가능하나 문서 확인 못 함).
7. Notify=healthy 와 `After/Requires` 조합으로 DB 준비 후 앱이 기동되는 정확한 시퀀스.
8. rootless 에서 NVIDIA CDI 구성 절차 전체(cgroup, SELinux), 폐쇄망 NVIDIA 패키지 반입 방법.
9. sigstore(Fulcio/Rekor) 오프라인 검증 가능 여부. GPG/sigstore 키 기반 정책의 skopeo 사용 예시.
10. Harbor/Nexus/registry:2 사용법, 오프라인 빌드 의존성 미러 개념(Podman 문서 범위 밖이라 조사하지 않음).
11. PostgreSQL 공식 이미지의 UID, `PGDATA` 설정, `:U` 와 `keep-id` 의 실제 동작(로컬에서 컨테이너를 실행하지 않았음).
12. 인증서 교체 시 프록시 reload 의 Podman 측 공식 절차(프록시 제품별).
13. 6.0.0 릴리스 본문에서 5.x 대비 변경된 Quadlet 기본 동작 전체(검색 결과에는 저장소 주소가 `podman-container-tools/podman` 으로도 나타나, `containers/podman` 과의 이전/미러 관계는 미확인).
14. 로컬 `podman machine set` 의 WSL 에서의 실제 적용 가능 여부(변경 금지 조건으로 실행하지 않음). 문서의 "QEMU 전용" 표기와 로컬 help 의 불일치.
15. 릴리스 날짜의 연도: GitHub 릴리스 페이지는 월/일만 표기. 6.0.0 의 2026-06-24 는 2차 자료(Linuxiac 등)와 일치, 이 PC 의 현재일 기준으로 6.2.1 이 최신.

### 4.1 2026-12-16 추가 확인: 로컬 Quadlet 변환(dryrun)

이 PC 의 Podman machine(WSL, Fedora 45, Podman 6.2.1, systemd 262)에서 `QUADLET_UNIT_DIRS=<유닛 폴더> /usr/libexec/podman/quadlet -dryrun -user` 로 설계 문서 03 의 8절 유닛 10개를 변환했다. 컨테이너·네트워크를 만들거나 기동하지 않았고, 오류·경고는 없었다(종료 코드 0). 위 목록 중 **일부는 "번역이 된다"까지만** 확인됐다.

| 위 항목 | 확인된 것 | 여전히 미확인 |
|---|---|---|
| 5번 | `Volume=…:Z`, `:z`, `:ro,z` 가 `-v` 인자로 전달됨. `Secret=…,type=mount,uid=,gid=,mode=` 옵션이 `--secret` 로 전달됨. `AddDevice=nvidia.com/gpu=all` 이 `--device nvidia.com/gpu=all` 로 변환됨 | `,U` 옵션, Secret 파일의 실제 권한, GPU 실제 사용 |
| 6번 | `PodmanArgs=--cpus=2` 가 `podman run` 에 그대로 전달됨 | cpu 컨트롤러 위임(사용자 슬라이스) |
| 문서에 없던 키 | `Subnet=`, `Gateway=`(`.network`), `UserNS=keep-id:uid=,gid=`, `Pull=never`, `LogDriver=journald`, `SecurityLabelDisable=true` 가 각각 `podman network create --subnet/--gateway`, `--userns keep-id:uid=,gid=`, `--pull never`, `--log-driver journald`, `--security-opt label=disable` 로 변환됨 | 5.4·4.9 에서의 지원, `keep-id` 의 실제 소유자 대응 |
| 11번 | 변화 없음(컨테이너 미실행) | 전부 |
| 기타 | `/usr/lib/systemd/system-generators/podman-system-generator` 는 `/usr/libexec/podman/quadlet` 의 심볼릭 링크. `[Unit]` 안의 `After=x.container` 는 `x.service` 로 바뀜 | - |

---

## 5. 출처 목록

| 번호 | URL |
|------|-----|
| S1 | https://github.com/containers/podman/releases |
| S2 | https://github.com/containers/podman/releases/tag/v6.0.0 |
| S3 | https://fedoraproject.org/wiki/Changes/Podman6 , https://linuxiac.com/podman-6-0-lands-with-breaking-changes-amd-gpus-support/ (2차) |
| S4 | https://docs.podman.io/en/latest/markdown/podman-systemd.unit.5.html |
| S5 | https://docs.podman.io/en/latest/markdown/podman-quadlet.1.html , https://docs.podman.io/en/latest/markdown/podman-quadlet-basic-usage.7.html |
| S6 | https://github.com/containers/podman/blob/main/rootless.md |
| S7 | https://docs.podman.io/en/latest/markdown/podman-run.1.html |
| S8 | https://docs.podman.io/en/latest/markdown/podman-network.1.html |
| S9 | https://docs.podman.io/en/latest/markdown/podman-network-create.1.html |
| S10 | https://docs.redhat.com/en/documentation/red_hat_enterprise_linux/10/html/building_running_and_managing_containers/porting-containers-to-systemd-using-podman (검색 결과 요약, 2차) |
| S11 | https://docs.podman.io/en/latest/markdown/podman-auto-update.1.html |
| S12 | https://docs.podman.io/en/latest/markdown/podman-save.1.html |
| S13 | https://docs.podman.io/en/latest/markdown/podman-load.1.html |
| S14 | https://github.com/containers/skopeo/blob/main/docs/skopeo-copy.1.md |
| S15 | https://github.com/containers/image/blob/main/docs/containers-policy.json.5.md |
| S16 | https://github.com/containers/image/blob/main/docs/containers-registries.conf.5.md |
| S17 | https://docs.podman.io/en/latest/markdown/podman-secret-create.1.html |
| S18 | https://docs.podman.io/en/latest/markdown/podman-volume-export.1.html |
| S19 | https://docs.podman.io/en/latest/markdown/podman-volume-import.1.html |
| S20 | https://github.com/containers/podman/blob/main/docs/tutorials/rootless_tutorial.md |
| S21 | https://docs.podman.io/en/latest/markdown/podman-system-df.1.html |
| S22 | https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/cdi-support.html |
| S23 | https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/install-guide.html |
| S24 | https://docs.podman.io/en/latest/markdown/podman-generate-systemd.1.html |
| S25 | https://docs.podman.io/en/latest/markdown/podman-compose.1.html |
| S26 | https://docs.podman.io/en/latest/markdown/podman-kube-play.1.html |
| S27 | https://kubernetes.io/docs/reference/networking/ports-and-protocols/ |
| S28 | https://access.redhat.com/support/policy/updates/containertools , RHSA-2025:9144 / 9146 (검색 결과로 확인) |
| S29 | https://docs.oracle.com/en/operating-systems/oracle-linux/10/relnotes10.0/ol10-features-Containers.html (2차) |
| S30 | https://packages.ubuntu.com/noble/podman , https://packages.ubuntu.com/resolute/podman (검색 결과로 확인) |
| S31 | https://docs.podman.io/en/latest/markdown/podman-machine-set.1.html , https://github.com/containers/podman/blob/main/docs/tutorials/podman-for-windows.md |
| S32 | https://repology.org/project/podman/versions (2차) |
| 로컬 | 이 PC `podman --version`(6.2.1), `podman machine set/init --help`, `podman run --help`, `podman quadlet --help`, `podman secret inspect --help`, `podman network create --help`, `podman machine list` (읽기 전용) |

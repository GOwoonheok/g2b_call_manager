# 호환성 확인 — Podman 4.9 · Rocky(RHEL) 8 · GPU(CDI) · 프로파일 R

- 작성일: 2026-12-16
- 범위: ① [03 배포설계](../03_Podman_폐쇄망_배포설계.md) 가 쓰는 Quadlet 키 전체의 **도입 버전**과 Podman 4.9.x 사용 가능 여부 ② RHEL 8 계열(Rocky 8.10)의 특이점 ③ NVIDIA GPU + Podman(CDI) ④ rootful 프로파일 R(ADR-15)의 권장 형태. 선행 자료 [podman_공식문서_확인.md](podman_공식문서_확인.md)(6.2.1 중심)에서 이미 확인된 것은 반복하지 않고 4.9 열만 채운다.
- 읽는 법: 맨 앞 "결론"만 읽어도 설계 변경 지점을 알 수 있다. 세부는 §1(키 목록) → §2(도입 버전 표) → §3(4.9 에서 달라지는 것) → §4(RHEL 8 특이점) → §5(GPU) → §6(프로파일 R) 순서. 03 문서에 옮길 것은 §7, 서버에서 한 줄씩 칠 읽기 전용 명령은 §8, 못 한 것은 §9, 출처는 §10.
- 표기: **[확인]** 이번 세션에 원문(태그가 붙은 man 페이지 원본, 소스 코드, 릴리스 노트, 제조사 문서)을 직접 읽었다. **[확인-2차]** 검색 결과 요약이나 제3자(Oracle Linux 등) 문서로만 봤다. **[확인 필요]** 읽지 못했거나 기억·추정이다. **[인접 기록]** 사용자의 다른 프로젝트 서버 기록(이 서버와 같은지 미확인, Q-28).
- 방법과 한계
  - 웹 도구(WebFetch, WebSearch)를 **사용했다.** 버전별 man 페이지·소스는 GitHub 의 `containers/podman` **태그별 원본 파일**(v4.4.0 ~ v5.8.0)을 내려받아 대조했다. 이 PC 의 Podman(6.2.1)은 쓰지 않았다.
  - Red Hat 고객 포털·`docs.redhat.com` 본문은 열람이 거부되어(403) 직접 읽지 못했다. Red Hat 문서 내용은 검색 결과 요약으로만 봤으므로 **[확인-2차]** 로 표시한다. 대신 RHEL 8 의 podman 패키지 정의(AlmaLinux 가 공개하는 RHEL 8 소스 spec)를 읽었다.
  - **Rocky Linux 의 저장소·패키지는 직접 보지 못했다.** Rocky 는 RHEL 소스를 다시 빌드하므로 같을 가능성이 높지만 **[확인 필요]**(§8 의 `rpm` 명령으로 서버에서 확인).
  - **서버 실측은 없다.** 이 문서의 모든 "동작한다"는 문서·소스 근거이며, 실제 Rocky 8.10 서버에서 기동해 본 것이 아니다. 최종 합격은 03 §15 수용 시험과 §8 의 읽기 전용 점검으로 한다.
  - 대상 사이트와 서버에는 어떤 요청도 보내지 않았다. 검색어에 이 프로젝트의 이름·주소·내부 정보를 넣지 않았다. 내부 IP·호스트명·계정·키는 쓰지 않았다.

---

## 결론 (먼저 읽는 요약)

1. **Podman 4.9.4 는 03 의 Quadlet 키 대부분을 해석한다.** 해석하지 못하거나 **의미가 달라지는 것은 세 가지**다 [확인: 4.9.4 소스·man].
   - `Memory=` — 5.5.0 에서 추가됨. 4.9 에서는 **알 수 없는 키라 유닛이 생성되지 않는다.** 대체: `PodmanArgs=--memory=<값>`.
   - `Notify=healthy` — 5.0.0 에서 추가됨. 4.9.4 의 `Notify` 는 불리언이라 `healthy` 는 **오류 없이 거짓으로 처리**되어 `--sdnotify=conmon` 으로 바뀐다. 즉 "DB 가 healthy 일 때까지 기동 완료를 미룬다"는 설계 전제가 **조용히 사라진다.** 대체 후보: `PodmanArgs=--sdnotify=healthy`([확인 필요: 실측]).
   - `[Unit]` 의 `After=pps-db.container`·`Requires=pps-db.container` — `.container` 이름이 서비스 이름으로 자동 번역되는 것은 **5.5.0 부터**다. 4.9 에서는 `After=pps-db.service` 로 써야 한다(man 4.9.4 의 NOTE). 03 의 유닛 그대로면 4.9 에서 **기동 순서 의존이 생기지 않는다.**
2. **Rocky(RHEL) 8 은 cgroup v1 이 기본이다**(Red Hat 블로그 [확인]). cgroup v1 + rootless 에서는 Podman 4.9.4 가 **모든 자원 제한(Memory, PidsLimit, CPU)을 경고만 남기고 버린다**(소스 [확인]). 업스트림 문서도 "cgroup v1 은 rootless 를 지원하지 않는다"고 적는다([확인]). Oracle Linux 8 문서는 "Quadlet 은 root 권한으로만 실행된다, 일반 사용자에서는 cgroup 오류로 실패한다"고 알린다([확인]). → **프로파일 Q(rootless Quadlet)는 호스트를 cgroup v2 로 바꾸지 않는 한 Rocky 8 에서 기대하기 어렵다.** 인접 서버 기록(rootful)과 같은 서버라면 프로파일 R 이 맞다.
3. **Quadlet 자체는 RHEL 8 의 podman 4.9.4 패키지에 들어 있다**([확인]: RHEL 8 소스 spec 이 `quadlet` 실행 파일과 시스템·사용자 생성기를 설치). 따라서 **rootful Quadlet(`/etc/containers/systemd/`)** 이 가능하다. 프로파일 R 을 "systemd 서비스 + `podman run`" 대신 "rootful Quadlet"으로 하면 03 §8 유닛을 거의 그대로 쓸 수 있다(위 1 의 세 가지만 고침). 선택은 설계 결정(ADR-15 에 후보로 추가 권고).
4. **네트워크 백엔드가 설계의 전제를 깰 수 있다.** RHEL 8 의 podman 패키지는 CNI 플러그인을 필수, netavark 를 선택으로 둔다([확인]). 4.9.4 man 은 "CNI 백엔드에서 `--internal` 네트워크는 DNS 가 자동으로 꺼진다"고 한다([확인]). 설계의 `pps-back`(`Internal=true`)에서 `pps-web` → `pps-db` 이름 해석이 되려면 **netavark + aardvark-dns 가 백엔드여야 한다.** 서버에서 `podman info` 의 `networkBackend` 를 먼저 본다.
5. **GPU(CDI)는 4.9 에서 쓸 수 있다.** CDI 이름을 `--device` 로 받는 것은 Podman 4.1.0 이상(NVIDIA 문서 [확인]). Quadlet `AddDevice=` 는 4.9.4 소스에서 값을 **그대로 `--device=` 로 넘긴다**([확인]) — CDI 이름이 막히지 않는다. SELinux enforcing 에서는 `SecurityLabelDisable=true`(= `label=disable`) 또는 `container_use_devices` 불리언이 필요할 수 있다(§5).
6. **프로파일 R 의 권장 형태**는 Quadlet 이 만드는 서비스 모양(`Type=notify`, `--sdnotify=conmon`, `--replace`, `--rm`, `--cgroups=split`, `Delegate=yes`, `KillMode=mixed`)이다. 인접 관행(`Type=oneshot` + `--restart unless-stopped`)은 동작하지만 4.9.4 man 이 "systemd 아래에서는 `--restart` 를 쓰지 말고 `Restart=` 를 쓰라"고 적는다(§6). `podman generate systemd` 는 4.7.0 부터 deprecated 다.
7. **고쳐야 할 03 의 기준**: 2.1 의 "cgroup 은 `cgroup2fs` 여야 통과" 는 Rocky 8 기본값에서 실패한다. 2.2 의 "4.9 비권장" 은 "4.9.4(RHEL 8 빌드)는 §7 의 대체 표기를 적용하면 사용 가능"으로 구체화한다. 14 절 4.9 열은 §2 로 채운다.

---

## 1. 03 문서에서 쓰는 Quadlet 키 전체 목록

03 의 4.2절·8절 유닛에서 **실제로 쓰였거나**(코드 블록의 비주석 줄), **주석·대체표에 나온** 키를 모았다. systemd 자체 키(`[Unit]`·`[Service]`·`[Install]`)는 Quadlet 이 그대로 넘기는 것이라 표 끝에 따로 둔다.

### 1.1 `[Container]` (`*.container`)

| 키 | 03 에서의 사용 | 비고 |
|---|---|---|
| `Image` | 8.4~8.8 전부(`...@sha256:<다이제스트>`) | 다이제스트 참조와 `podman load` 의 관계는 §6.6 |
| `ContainerName` | 전부 | |
| `Network` | `pps-back.network`, `pps-front.network`, `pps-egress.network`(선택) | 같은 키를 여러 번 |
| `PublishPort` | `pps-proxy` 의 `6443:8443` | |
| `EnvironmentFile` | db·web·worker·llm | 절대 경로 |
| `Volume` | 호스트 경로 `…:Z`, `:z`, `:ro,z`, `:ro,Z` / 이름 있는 볼륨 `pps-worktmp.volume:/work` | `,U` 는 8.4 의 대안 설명에만 나옴 |
| `Secret` | `…,type=mount,uid=,gid=,mode=` | |
| `UserNS` | `keep-id:uid=<n>,gid=<n>` | |
| `User`, `Group` | 999 / 10001 | `Group` 은 `User` 가 있어야 함(소스) |
| `ReadOnly`, `Tmpfs` | 전부 | |
| `NoNewPrivileges`, `DropCapability` | 전부(`ALL`) | `AddCapability` 는 8.2 목록과 참고자료 예시에만 있음 |
| `Memory`, `PidsLimit` | 전부 | **`Memory` 는 4.9 에서 미지원(§2)** |
| `HealthCmd`, `HealthInterval`, `HealthRetries`, `HealthStartPeriod`, `HealthTimeout`, `HealthOnFailure` | db·web·worker·proxy·llm | `HealthOnFailure=kill` |
| `Notify` | `healthy` | **4.9 에서 의미가 달라짐(§3.1)** |
| `LogDriver` | `journald` | 대체표에 `PodmanArgs=--log-driver=journald` |
| `Pull` | 주석 처리(`#Pull=never`) | |
| `AddDevice` | 8.8 주석(`nvidia.com/gpu=all`) | GPU(CDI) |
| `SecurityLabelDisable` | 8.8 주석(`true`) | GPU 예제의 `label=disable` |
| `PodmanArgs` | 8.9 대체표(`--log-driver`), 3.2·8.2 의 `--cpus` 우회 | |
| `ShmSize`, `Timezone` | 03 유닛에는 아직 없음. **vLLM(pps-llm)과 컨테이너 시간대에 쓸 후보**(§8.8 개정, R-2) | 도입 버전은 §2 |

### 1.2 `[Network]`·`[Volume]`

| 유닛 | 키 | 03 에서의 사용 |
|---|---|---|
| `*.network` | `NetworkName`, `Internal`, `Subnet`, `Gateway` | 4.2절(`pps-front`, `pps-back`, `pps-egress`) |
| `*.volume` | `VolumeName` | 8.3절(`pps-worktmp`, `pps-llmcache`) |

### 1.3 systemd 가 직접 해석하는 키(Quadlet 이 넘김)

`[Unit]` `Description`, `After`, `Requires`, `Wants` / `[Service]` `Restart`, `RestartSec`, `TimeoutStartSec`, `TimeoutStopSec` / `[Install]` `WantedBy=default.target`.
- `After`·`Requires`·`Wants` 의 **값에 `.container` 이름을 쓰는 것은 Quadlet 의 번역 기능**이라 버전을 탄다(§3.1).
- `[Install]` 은 생성기가 직접 적용한다. 지원 키는 4.9.4 man 에서 `Alias`, `WantedBy`, `RequiredBy` 뿐이다(`UpheldBy` 는 5.5.0 man 부터) [확인].

---

## 2. 키별 도입 버전과 Podman 4.9 사용 가능 여부

- 방법: 태그별 `podman-systemd.unit.5.md` 원본(v4.4.0, 4.4.4, 4.5.0, 4.5.1, 4.6.0, 4.6.2, 4.7.0, 4.7.2, 4.8.0, 4.8.3, 4.9.0, 4.9.4, 5.0.0, 5.1.0, 5.2.0, 5.3.0, 5.4.0, 5.5.0, 5.6.0, 5.8.0)에서 키 제목(`### \`Key=\``)이 **처음 나타나는 태그**를 뽑았다. 공식 문서에는 "Added in" 표기가 **없다**(4.9.4 man 확인). 그래서 "도입 버전"은 "그 태그의 man 에 처음 실린 버전"이며, 릴리스 노트(`RELEASE_NOTES.md`)에 문구가 있으면 함께 적는다. 4.9.4 소스(`pkg/systemd/quadlet/quadlet.go`)의 "지원 키 목록"과도 대조했다.
- 같은 방법으로 4.8.0·4.8.3·4.9.0·4.9.4 의 man 은 **내용이 같다**(파일 크기 동일). 즉 4.8 이후 4.9.4 까지 Quadlet 키는 변하지 않았다.
- 열: **4.9 사용** = 예 / 아니오 / 예(의미 다름). 근거 약호: [M]=그 태그의 man 원본, [R]=릴리스 노트 줄, [S]=4.9.4 소스.

### 2.1 `[Container]`

| 키 | 도입 버전 | 4.9 사용 | 4.9 에서의 표기·비고 | 근거 |
|---|---|---|---|---|
| `Image`, `ContainerName`, `Network`, `PublishPort`, `Volume`, `Environment`, `EnvironmentFile`, `User`, `Group`, `ReadOnly`, `DropCapability`, `AddCapability`, `NoNewPrivileges`, `AddDevice`, `Timezone`, `PodmanArgs`, `Exec`, `Label`, `RunInit`, `SeccompProfile` | **4.4.0** (Quadlet 도입 릴리스) | 예 | 그대로 쓴다 | [M] v4.4.0, [R] 4.4.0 "Introduce Quadlet" |
| `Notify`(값 `true`/`false`) | 4.4.0 | 예(불리언만) | `Notify=healthy` 는 아래 별도 행 | [M], [S] `LookupBooleanWithDefault` |
| `Secret` | **4.5.0** | 예 | 값은 `--secret` 인자로 그대로 전달(`type=mount,uid=,gid=,mode=` 포함) | [R] 4.5.0, [S] `podman.add("--secret", secret)` |
| `UserNS` | 4.5.0 | 예 | 값을 `--userns` 로 그대로 전달. `keep-id:uid=,gid=` 의 uid/gid 지정은 4.5.0 릴리스 노트에 명시 | [R] 4.5.0, [S], man options/userns.container.md(4.9.4) |
| `Tmpfs` | 4.5.0 | 예 | `Tmpfs=/tmp` | [R] 4.5.0 |
| `HealthCmd`, `HealthInterval`, `HealthRetries`, `HealthStartPeriod`, `HealthTimeout`, `HealthOnFailure` | 4.5.0 | 예 | `HealthOnFailure=kill` 은 man(4.9.4 options/health-on-failure.md)이 systemd 아래에서 권하는 값 | [R] 4.5.0 "health check configuration", [M] |
| `LogDriver` | 4.5.0 | 예 | `PodmanArgs=--log-driver=journald` 로도 가능 | [R] 4.5.0, [S] `handleLogDriver` |
| `SecurityLabelDisable` | 4.5.0 | 예 | 소스가 `--security-opt label:disable` 로 변환. (4.5.0 릴리스 노트 한 줄에 "SELinux label types 를 forbid"라는 문구가 있으나 같은 버전 man·4.9.4 소스는 지원하므로 **man·소스를 따른다**) | [M] v4.5.0, [S] 줄 523 부근, [R] 4.5.0 |
| `Pull` | **4.6.0** | 예 | `Pull=never` → `--pull never` | [R] 4.6.0, [S] |
| `PidsLimit`, `ShmSize`, `Ulimit` | **4.7.0** | 예 | `PidsLimit=512`. 단 **cgroup v1 + rootless 에서는 무시됨**(§4.2) | [R] 4.7.0, [S] |
| `ReadOnlyTmpfs`, `GlobalArgs` | 4.8.0 | 예 | 03 은 쓰지 않음 | [R] 4.8.0, [M] |
| **`Notify=healthy`** | **5.0.0** | **예(의미 다름)** | 4.9.4 는 `healthy` 를 거짓으로 보고 `--sdnotify=conmon` 으로 만든다(오류·경고 없음). 대체: §3.1 | [R] 5.0.0, [M] v5.0.0, [S] 줄 499~503, 파서 `LookupBoolean` |
| **`Memory`** | **5.5.0** | **아니오** | 알 수 없는 키 → 유닛 생성 실패(`unsupported key 'Memory'`). 대체: `PodmanArgs=--memory=<값>` | [R] 5.5.0, [S] `checkForUnknownKeys` |
| `Entrypoint`, `StopTimeout`, `Pod`(`.pod` 유닛 연결) | 5.0.0 | 아니오 | 03 은 쓰지 않음. `StopTimeout` 은 `PodmanArgs=--stop-timeout=` 로 대체 가능 | [R] 5.0.0, [M] |
| `CgroupsMode`, `AddHost` | 5.3.0 | 아니오 | 03 은 쓰지 않음 | [R] 5.3.0 |
| `[Unit]` 의 `x.container` 이름 번역(`After=`, `Requires=`, `Wants=`) | **5.5.0** | **아니오** | `x.service` 로 쓴다 | [R] 5.5.0 "automatically translated", [M] 4.9.4 NOTE |

### 2.2 `[Network]`·`[Volume]`

| 키 | 도입 버전 | 4.9 사용 | 비고 | 근거 |
|---|---|---|---|---|
| `.network` 유닛, `Internal`, `Subnet`, `Gateway`, `DisableDNS`, `Driver`, `IPRange`, `IPv6`, `Label`, `Options` | **4.4.0 man 에 이미 있음** | 예 | 릴리스 노트에 `.network` 도입 문구는 없다. 같은 4.4.0 노트에 `podman network create --ignore`(생성기가 쓰는 옵션) 추가가 있다. Red Hat 문서(2차)는 RHEL 8 에서 "Quadlet 은 Podman v4.6 이상에서 사용 가능"이라 적는다 | [M] v4.4.0, [R] 4.4.0, [확인-2차] |
| `NetworkName` | **4.7.0** | 예 | 없으면 podman 네트워크 이름이 `systemd-<파일명>` 이 된다. 4.9.4 소스는 컨테이너의 `Network=x.network` 를 **`NetworkName` 으로 정한 이름으로** 풀어 준다 | [R] 4.7.0, [S] `addNetworks` |
| `.volume` 유닛, `Copy`, `Device`, `Group`, `User`, `Label`, `Options`, `Type` | 4.4.0 | 예 | | [M] v4.4.0 |
| `VolumeName` | **4.7.0** | 예 | | [R] 4.7.0 |
| `Driver`, `Image`(볼륨) | 4.8.0 | 예 | 03 은 쓰지 않음 | [M] v4.8.0 |

### 2.3 한 줄 판정

03 의 유닛 10개를 4.9.4 에 넣으면 `unsupported key 'Memory'` 로 **`.container` 5개가 모두 생성 실패**한다(`Memory` 가 5개 모두에 있음). `.network` 3개·`.volume` 2개는 생성된다. 이 오류는 dryrun 출력에서 `unsupported key` 로 찾는다(§8).

---

## 3. 4.9 에서 달라지는 것(상세)

### 3.1 03 의 유닛에 필요한 수정(4.9.4 용)

| 03 의 줄 | 4.9.4 에서 일어나는 일 | 고친 형태 | 상태 |
|---|---|---|---|
| `Memory=8g` | 유닛 생성 실패 | `PodmanArgs=--memory=8g` | [확인: `PodmanArgs` 는 `podman run` 의 이미지 이름 바로 앞에 붙는다(소스 `handlePodmanArgs`)]. rootless+cgroup v1 이면 무시됨(§4.2) |
| `Notify=healthy` | 거짓 처리, `--sdnotify=conmon` 으로 변환. **의존 서비스가 DB 의 healthy 를 기다리지 않는다** | `Notify=healthy` 줄을 지우고 `PodmanArgs=--sdnotify=healthy` | `--sdnotify=healthy` 자체는 **4.7.0** 에서 추가([R] 4.7.0, man 4.9.4 options/sdnotify.md [확인]). Quadlet 이 앞에 `--sdnotify=conmon` 을 넣고 `PodmanArgs` 를 뒤에 붙이므로 뒤의 값이 이길 것으로 보이나 **[확인 필요: dryrun 출력과 실제 기동으로 확인]**. 또 rootless 에서 `healthy` 가 panic 하던 버그가 5.2.0 에서 고쳐졌다([R] 5.2.0) → 4.9 에서는 **rootful 에서 먼저 시험**하고 백포트 여부는 [확인 필요] |
| `After=pps-db.container`, `Requires=pps-db.container` | 번역되지 않은 채 `.container` 확장자가 남음 → systemd 가 알지 못하는 유닛 형식이라 **순서 의존이 걸리지 않는다** | `After=pps-db.service`, `Requires=pps-db.service` | [확인: man 4.9.4 NOTE, 릴리스 노트 5.5.0]. 남은 동작(경고 문구)은 [확인 필요] |
| `#After=pps-llm.container`, `#Wants=pps-llm.container` | 위와 같음 | `pps-llm.service` | 같음 |
| `Network=pps-back.network` | 정상. `Requires=`/`After=` 로 `pps-back-network.service` 가 자동 추가됨 | 변경 없음 | [확인: 소스 `addNetworks`] |
| `Volume=pps-worktmp.volume:/work` | 정상 | 변경 없음 | [확인: man 4.9.4 `Volume=`] |

`Notify=healthy` 를 쓸 수 없을 때의 **차선**(둘 다 [확인 필요: 서버 실측]).

- (a) 웹·워커 유닛의 `[Service]` 에 `ExecStartPre` 로 DB 헬스를 기다리게 한다. 예: `ExecStartPre=/usr/bin/podman healthcheck run pps-db` 를 재시도하는 한 줄 쉘. 접근제어 환경에서 "스크립트 실행 제한"에 걸리면 못 쓴다.
- (b) 앱의 DB 연결 풀이 재시도·재연결하도록 06 에 요구한다(03 8.5절이 이미 요구사항으로 전달한 항목과 같다). 이것이 **환경에 의존하지 않는 기본 안전망**이다.

### 3.2 4.9.4 Quadlet 이 만드는 서비스의 모양(소스에서 확인)

03 8.9절의 "대응표"에 4.9 열로 쓸 수 있다. `.container` 한 개당 다음이 생성된다 [확인: `ConvertContainer`].

| 항목 | 내용 |
|---|---|
| `[Service]` | `Type=notify`, `NotifyAccess=all`, `KillMode=mixed`, `Delegate=yes`, `SyslogIdentifier=%N`, `Environment=PODMAN_SYSTEMD_UNIT=%n` |
| `[Unit]` | `RequiresMountsFor=%t/containers` |
| `ExecStart` | `podman run --name=<이름> --cidfile=%t/%N.cid --replace --rm --cgroups=split [--log-driver …] --network=… -d --sdnotify=conmon …` + 키에서 온 인자 + `PodmanArgs` + 이미지 |
| `ExecStop`, `ExecStopPost` | `podman rm -v -f -i --cidfile=%t/%N.cid` (둘째 줄은 앞에 `-`) |
| `ContainerName` 미지정 | 컨테이너 이름 `systemd-%N` |
| 네트워크·볼륨 유닛 | `Type=oneshot`, 네트워크는 `podman network create --ignore …`. 서비스를 멈춰도 네트워크는 지워지지 않는다(4.9.4 man) |

이 모양은 §6 의 프로파일 R 권장 형태의 근거다. 또 `--rm` 때문에 컨테이너 안에 쌓인 데이터는 서비스 정지 시 사라진다 → 데이터는 반드시 `Volume=` 으로 밖에 둔다(03 은 이미 그렇게 함).

### 3.3 생성기·dryrun 명령(4.9.4)

| 항목 | 4.9.4 | 근거 |
|---|---|---|
| 실행 파일 | `/usr/libexec/podman/quadlet`. 옵션 `-dryrun`, `-user`, `-v`, `-no-kmsg-log`, `-version` | [확인: `cmd/quadlet/main.go`] |
| 생성기 경로 | `/usr/lib/systemd/system-generators/podman-system-generator`(root), `/usr/lib/systemd/user-generators/podman-user-generator`(사용자). man 은 `podman-system-generator {--user} --dryrun` 을 안내 | [확인: man 4.9.4, RHEL 8 spec] |
| 한 폴더만 시험 | `QUADLET_UNIT_DIRS=<절대 경로>` (콜론 구분). **상대 경로는 거부**("not a valid file path") | [확인: `getUnitDirs`] |
| rootful 검색 경로 | `/etc/containers/systemd/`, `/usr/share/containers/systemd/` **두 곳**(하위 폴더도 재귀). `/run/containers/systemd/` 는 4.9.4 에 없음(5.x man 에서 추가) | [확인: man 4.9.4, `getUnitDirs`] |
| rootless 검색 경로 | `$XDG_CONFIG_HOME/containers/systemd/`(= `~/.config/containers/systemd/`), `/etc/containers/systemd/users/`, `/etc/containers/systemd/users/<UID>/` | [확인] |
| 요구 조건 | man 4.9.4: "Quadlet requires the use of cgroup v2" | [확인: man 4.9.4 줄 70] |
| 오류 표시 | 알 수 없는 키·잘못된 값은 변환 실패로 보고되고, 그 유닛만 생성되지 않는다. 메시지는 `/dev/kmsg` 와 dryrun 화면에 나온다(`-no-kmsg-log` 로 끔) | [확인: 소스] |

주의: 03 8.9절의 `systemd-analyze --user --generators=true verify …` 는 **systemd 239(RHEL 8)에서 옵션이 있는지 확인하지 못했다.** systemd 의 NEWS 에서 `verify` 의 `--generators` 도입 문구를 찾지 못했다 → **[확인 필요: 서버의 `systemd-analyze --help`]**. 없으면 03 8.9절 (3)의 이 줄은 건너뛰고 `systemctl cat <서비스>` 로 생성 결과를 본다.

---

## 4. RHEL 8 계열(Rocky 8.10)의 특이점

### 4.1 패키지 구성 — RHEL 8 의 podman 4.9.4 spec 에서 읽은 것

출처: AlmaLinux 가 공개하는 RHEL 8 소스(`c8-stream-rhel8` 브랜치의 `podman.spec`, 버전 `4.9.4-39`, Epoch 4, 변경 이력 날짜 2026-11-06) [확인]. Rocky 의 동일 패키지는 직접 보지 못했다 **[확인 필요: 서버의 `rpm` 명령, §8]**.

| 사실 | spec 근거 | 설계 영향 |
|---|---|---|
| Quadlet 실행 파일 `/usr/libexec/podman/quadlet` 이 **`podman` 본 패키지**에 들어 있다 | `%files` 의 `%{_libexecdir}/%{name}/quadlet`, 빌드 단계 `build quadlet` | Quadlet 별도 설치 불필요 |
| 시스템·사용자 **생성기** `/usr/lib/systemd/system-generators/podman-system-generator`, `/usr/lib/systemd/user-generators/podman-user-generator` 는 **`podman-catatonit` 하위 패키지**에 들어 있다 | `%files catatonit` | `podman` 이 `podman-catatonit` 를 필수로 요구하므로 보통 같이 설치된다. **RPM 을 따로 반입할 때 `podman-catatonit` 를 빼지 않는다** |
| `Requires: containernetworking-plugins`(CNI), `Suggests: netavark`(선택), `Requires: slirp4netns`, `Requires: fuse-overlayfs`, `Requires: (container-selinux if selinux-policy)`, `Requires: podman-plugins`(dnsname, dnsmasq 필요), `Requires: iptables`, `nftables` | `Requires:`/`Suggests:` 줄. 변경 이력에 "Require CNI and make netavark optional"(4.1.0-3) | **netavark·aardvark-dns 가 자동으로 깔리지 않을 수 있다**(§4.4). `passt`(pasta) 요구는 없다 → rootless 네트워크는 `slirp4netns` |
| `podman-restart.service`, `podman.socket`, `podman-auto-update.*` 등 유닛 파일을 설치한다. spec 에는 설치 시 **활성화하는 스크립트가 없다**(`%preun` 에서 정지·비활성만 있음). 시스템 프리셋으로 켜지는지는 확인하지 못했다 | `%{_unitdir}/*.service`, `%{_userunitdir}/*`, `%preun` | 03 2.8절의 `podman-auto-update.timer` 비활성 점검과 §6.5 참조. 활성 여부는 `systemctl is-enabled`(§8) |
| 이 podman 은 RHEL 8.10 의 `container-tools:rhel8` 모듈 빌드 | 검색 결과의 Red Hat 오류정정 공지에 `podman-4.9.4-NN.module+el8.10.0…` 형식 [확인-2차] | `dnf module list container-tools` 로 스트림 확인(§8) |

### 4.2 cgroup — rootless 자원 제한과 Quadlet

| 항목 | 사실 | 상태·근거 |
|---|---|---|
| 기본값 | RHEL 8 은 **cgroup v1 이 기본**이다. v2 로 바꾸는 "유일하게 완전히 지원되는 방법"은 커널 부팅 인자 `systemd.unified_cgroup_hierarchy=1` 이고 재부팅이 필요하다 | [확인: Red Hat 블로그 "World domination with cgroups in RHEL 8"], Oracle Linux 8 문서도 같음(`grubby` 로 인자 추가) [확인] |
| 확인 방법 | `stat -fc %T /sys/fs/cgroup` 이 `tmpfs` 면 v1(하이브리드), `cgroup2fs` 면 v2. 또는 `podman info` 의 `cgroupVersion` | 03 2.1절의 명령. 03 의 "통과 기준 `cgroup2fs`" 가 **Rocky 8 기본 상태에서는 실패**한다 |
| Podman 쪽 | 4.8.0 릴리스 노트: "CNI 백엔드와 **cgroups V1 은 deprecated**, 빌드 태그로 막힐 예정" | [확인: 릴리스 노트 4.8.0]. 6.0 에서 제거(참고자료 1항) |
| rootless + v1 | 업스트림 `rootless.md`(4.9.4): "No cgroup V1 Support — cgroup V1 does not safely support cgroup delegation" | [확인] |
| 자원 제한이 **버려짐** | 4.9.4 소스 `verifyContainerResourcesCgroupV1`: rootless 이고 v1 이면 `ResourceLimits = nil` 로 지우고 경고 "Resource limits are not supported and ignored on cgroups V1 rootless systems". `--memory` man 에도 같은 문장 | [확인: `validate.go`, man options/memory.md]. **Memory·PidsLimit·CPU 전부** 해당. 03 의 NFR 중 자원 상한은 프로파일 Q+v1 에서 적용되지 않음 |
| rootful + v1 | 위 조기 반환은 rootless 에만 해당. rootful 은 커널이 지원하면 memory·pids 제한이 적용된다(없으면 경고 후 해당 제한만 버림) | [확인: `validate.go`] |
| Quadlet 과 v1 | man 4.9.4: "Quadlet requires the use of cgroup v2". 그런데 Oracle Linux 8(v1 기본) 문서는 "Quadlet 은 **root 권한으로만** 실행된다. 일반 사용자는 `mkdir /sys/fs/cgroup/blkio/user.slice/runtime: permission denied` 또는 crun 의 `the requested cgroup controller 'pids' is not available` 오류로 실패한다"고 알린다(해결책 없음) | [확인: Oracle Linux Podman 문서 "Quadlets"·"Known issues"]. 생성기는 `--cgroups=split` 과 `Delegate=yes` 를 쓰는데(§3.2) 이것이 v1 의 사용자 세션에서 막히는 것으로 **보인다**[추정]. Red Hat 도 시스템 롤 문서에서 "RHEL 8 에서 Quadlet 은 rootful 컨테이너에서만 동작, rootless 는 RHEL 9 부터"라고 안내한다 [확인-2차: 검색 요약] |
| 위임 | rootless 에서 v2 라도 `memory`·`pids`(·`cpu`) 컨트롤러가 사용자 슬라이스에 위임되어야 한다(03 3.2절의 `Delegate=` 드롭인). RHEL 8.3 에서 pids 컨트롤러가 일반 사용자에게 켜지지 않았던 보고와 RHEL 8 에서 v2 + 사용자 슬라이스 메모리 제한이 안 먹는다는 Red Hat 지식 문서가 있다 | [확인-2차: Red Hat 버그 1897579, KB 7003914 의 검색 요약]. 8.10 에서의 현재 상태는 [확인 필요] |
| v2 전환의 비용 | 호스트 전체 재부팅과 변경 승인이 필요하다. Red Hat KB 는 "v1·v2 혼용은 미지원, v2 에는 cpu·io·memory·pid 컨트롤러만"이라 한다. 같은 호스트의 다른 서비스(인접 컨테이너 등)에 영향 | [확인-2차]. **공유 서버라면 현실적이지 않을 수 있다** |

판정(설계용): Rocky 8.10 + 기본 cgroup v1 이면 **프로파일 Q 는 (1) 자원 제한 미적용, (2) rootless Quadlet 기동 실패 위험** 때문에 보류하고 **프로파일 R(rootful)** 로 간다. 호스트가 이미 cgroup v2 이거나 v2 전환이 승인되면 Q 를 다시 평가한다. 이 판정은 §8 의 읽기 전용 명령 4~5개(`stat -fc %T /sys/fs/cgroup`, `podman info`)로 서버에서 확정한다.

### 4.3 rootless 네트워킹과 포트

| 항목 | 4.9.4 | 상태·근거 |
|---|---|---|
| rootless 기본 도구 | **`slirp4netns`**. 기본이 `pasta` 로 바뀐 것은 **5.0.0** | [확인: man podman-network 4.9.4 "rootless … slirp4netns by default", 릴리스 노트 5.0.0] |
| `pasta` 사용 | 4.9 에서도 `--network=pasta` 로 쓸 수 있으나(4.6.0 `podman info` 에 pasta 정보 출력, `pasta_options` 도입) RHEL 8 podman 패키지는 `passt` 를 요구하지 않는다 | [확인: 릴리스 노트 4.6.0, spec]. RHEL 8.10 저장소에 `passt` 가 있는지는 [확인 필요] |
| 포트 게시 | rootless 는 `rootlessport`(podman 패키지에 포함)가 담당. 6443 ≥ 1024 이므로 `net.ipv4.ip_unprivileged_port_start` 변경은 필요 없다 | [확인: spec `rootlessport`, 업스트림 `rootless.md` 줄 9] |
| 원 출발지 IP 보존 | 4.9 에서 사용자 정의 네트워크 + rootlessport 가 TCP 출발지 IP 를 보존하는지는 이 조사에서 원문으로 확인하지 못했다 | **[확인 필요]** 03 5.6절 시험으로 판정. rootful(브리지 + 방화벽 DNAT)에서의 보존도 같은 시험으로 확인 |
| 저장소 드라이버 | rootless 는 RHEL 8 이 `fuse-overlayfs` 를 필수 의존으로 둔다 | [확인: spec]. 커널 4.18 에서 네이티브 overlay 가 되는지는 [확인 필요: `podman info` 의 `graphDriverName`, `graphOptions`]. DB 데이터는 바인드 마운트라 영향이 작으나 이미지 레이어 읽기 성능은 `fuse-overlayfs` 가 낮다 [추정] |

### 4.4 네트워크 백엔드(CNI / netavark) — 설계의 이름 해석이 걸린 부분

| 항목 | 사실 | 상태·근거 |
|---|---|---|
| 업스트림 기본 | 4.0.0 에서 netavark 도입, 4.4.0 에서 "netavark 가 기본, CNI 는 deprecated". man(4.9.4): "새 시스템은 netavark 기본. 확인은 `podman info --format {{.Host.NetworkBackend}}`", "CNI 와 netavark 는 설정 파일이 달라 **백엔드를 바꾸면 네트워크를 다시 만들어야 한다**" | [확인: 릴리스 노트 4.0.0·4.4.0, man podman-network 4.9.4] |
| RHEL 8 | RHEL 8 의 podman 패키지는 CNI 플러그인을 **필수**, netavark 를 **선택**으로 둔다. Red Hat 문서(RHEL 9 도입 안내)는 "RHEL 8 은 CNI 가 기본, RHEL 9 새 설치는 netavark 가 기본"이라 적는다. RHEL 8.10 오류정정에 `netavark-1.10.3` 이 보인다(RHEL 8 에도 netavark 패키지는 있음) | [확인: spec], [확인-2차: 검색 요약] |
| **`Internal=true` + CNI** | man(4.9.4) `podman network create --internal`: "**CNI 백엔드에서는 DNS 가 자동으로 비활성**된다" | [확인: man podman-network-create 4.9.4] |
| 결과 | 03 의 `pps-back`(`Internal=true`)에서 `pps-web`·`pps-worker` 가 `pps-db` 를 **이름으로 찾지 못한다**(CNI 일 때). 03 4.3절의 "internal 의 aardvark-dns 는 컨테이너 이름만 해석"은 **netavark 일 때만 맞다** | 설계 가정이 백엔드에 의존 |
| 해결 후보 | (1) 호스트 백엔드를 netavark 로 바꾼다(`containers.conf` 의 `[network] network_backend = "netavark"`, `netavark`·`aardvark-dns` 설치). Red Hat 문서(2차)는 전환 시 **저장소 초기화(`podman system reset`)와 재부팅**이 필요하다고 안내한다 → **같은 호스트의 기존 컨테이너·이미지가 지워지므로 공유 서버에서는 승인 없이 할 수 없다.** (2) `pps-back` 에서 `Internal=true` 를 빼고(DNS 유지) **호스트 방화벽으로 아웃바운드를 막는다**(03 4.6절의 nftables 방식). (3) 컨테이너 IP 를 `--ip`·`/etc/hosts`(`AddHost` 는 5.3.0+, 4.9 는 `PodmanArgs=--add-host=`)로 고정. (4) 프로파일 R 에서 `podman pod create` 한 Pod 안에 db·web 을 두고 localhost 로 연결 | (1)~(4) 모두 [확인 필요: 서버 실측]. (1)의 Red Hat 문서 본문은 열람하지 못했다 |

### 4.5 systemd·Quadlet 지원 상태·linger·네임스페이스·SELinux

| 항목 | 사실 | 상태·근거 |
|---|---|---|
| systemd 버전 | RHEL 8 의 systemd 는 239 계열로 알려져 있다 | **[확인 필요: 기억]** `systemctl --version`. Quadlet 생성 서비스는 `Type=notify`·`Delegate`·`%t` 지정자를 쓴다. 239 에서의 문제는 보고된 것을 찾지 못했으나 시험 전에는 단정하지 않는다 |
| 사용자 유닛이 되는가 | 생성기 파일(사용자용)은 패키지에 있다. 그러나 §4.2 의 cgroup 문제로 일반 사용자 Quadlet 은 실패할 수 있다 | 생성기 존재 [확인: spec], 실패 위험 [확인: Oracle] |
| RHEL 8 의 Quadlet 지원 등급 | Red Hat RHEL 8 문서(2차)는 "Quadlet 은 Podman v4.6 이상에서 사용 가능", 시스템 롤 문서는 "RHEL 8 은 rootful 만". 지원 등급(정식/기술 미리보기)은 확인하지 못했다 | **[확인-2차]** / 등급은 [확인 필요] |
| rootful Quadlet 경로 | `/etc/containers/systemd/`(관리자), `/usr/share/containers/systemd/`(배포판). 변경 후 `systemctl daemon-reload`(root). `systemctl enable` 은 필요 없고 `[Install]` 을 생성기가 적용 | [확인: man 4.9.4, 소스] |
| 생성기·quadlet 위치 | `/usr/lib/systemd/system-generators/podman-system-generator`, `/usr/libexec/podman/quadlet`. 03 8.9절의 "위 경로가 없는 구버전" 문구는 4.9.4 에서는 해당 없음 | [확인: spec] |
| linger | `loginctl enable-linger <사용자>` 가 있어야 로그아웃 후·부팅 시 사용자 서비스가 남는다. 4.9.4 의 `podman generate systemd` man 이 이 명령을 직접 안내한다 | [확인: man podman-generate-systemd 4.9.4, Oracle Linux 문서]. 참고자료의 "공식 man 에서 확인 못 함"은 이 항목으로 보완됨 |
| subuid·사용자 네임스페이스 | `/etc/subuid`·`/etc/subgid` 범위와 setuid `newuidmap`·`newgidmap` 필요. `keep-id` 는 사용자의 **모든 subuid/subgid 를 쓰고**, `--userns=auto` 는 `keep-id` 컨테이너가 있으면 실패한다 | [확인: 업스트림 `rootless.md`, man options/userns.container.md 4.9.4]. RHEL 8 의 `user.max_user_namespaces` 기본값은 [확인 필요: 명령 §8] |
| SELinux 볼륨 라벨 | `:Z`(전용)·`:z`(공유)·`:U`(컨테이너 UID 로 소유자 재귀 변경). 4.9.4 소스는 `Volume=` 의 옵션 부분을 **가공 없이** `-v` 로 넘긴다 | [확인: man podman-run 4.9.4, `quadlet.go` 줄 649~675]. 즉 `:Z`, `:ro,Z`, `:Z,U` 모두 4.9 Quadlet 에서 그대로 전달됨 |
| 라벨 변경 접미사 금지 대상 | 인접 기록은 인증서 원본 경로를 `:ro`(라벨 변경 접미사 없이)로 마운트한다. 원본 파일의 SELinux 타입을 컨테이너가 읽을 수 있는지는 확인하지 못했다 | **[확인 필요]** `ls -Zd <원본 경로>` 와 `ausearch` 로 시험(03 5.3절) |

### 4.6 `podman load` 로 반입한 이미지와 다이제스트 참조

03 은 `Image=…@sha256:<다이제스트>` 로 고정한다. 폐쇄망에서는 `podman load -i <tar>` 로 적재한다. **`podman load` 로 들어온 이미지가 저장소에서 "그 다이제스트로" 조회되는지**는 4.9.4 man(`podman-load`)에 서술이 없다 **[확인 필요]**. 서버에서 `podman image inspect --format '{{.Digest}} {{.RepoDigests}}' <이미지>` 로 확인하고, 비어 있으면 (a) `skopeo copy … containers-storage:` 로 적재하거나 (b) 태그(`localhost/pps/web:<태그>`)로 참조하고 이미지 ID(`.Id`)를 기록해 대조한다.

---

## 5. GPU(NVIDIA) + Podman(CDI)

GPU 호스트 점검은 **LLM 을 같은 호스트에서 서빙하는 배치(a)** 에만 필요하다. 기존 vLLM 호스트를 쓰는 배치(b)이면 이 절은 앱 서버에서 하지 않는다(ADR-05, Q-27). vLLM 이미지·실행 인자는 [R-2](vLLM_법제처API_공개문서_확인.md) 소관이다.

### 5.1 흐름(4단계)

1. 호스트에 NVIDIA **드라이버**가 설치되어 `nvidia-smi` 가 동작한다.
2. **NVIDIA Container Toolkit** 을 설치한다(CDI 사양 생성 도구 `nvidia-ctk` 포함).
3. **CDI 사양**(YAML)을 만든다: `nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml` (root). 목록 확인: `nvidia-ctk cdi list` → `nvidia.com/gpu=all`, `nvidia.com/gpu=0` 처럼 이름이 나온다.
4. 컨테이너는 `podman run --device nvidia.com/gpu=all …` 로 쓴다. Quadlet 은 `AddDevice=nvidia.com/gpu=all`.

### 5.2 확인된 사실

| 항목 | 사실 | 상태·근거 |
|---|---|---|
| Podman 최소 버전 | "Podman v4.1.0 이상은 `--device` 에 CDI 장치를 지정하는 것을 지원한다." Podman 쪽 릴리스 노트에는 CDI 지원이 **3.2.0** 에 처음 기록됨(`--device` 이름 지정은 4.1.0 이라는 NVIDIA 설명과 함께 읽는다) | [확인: NVIDIA CDI 문서, 릴리스 노트 3.2.0]. **4.9.4 는 충족** |
| 사양 생성 | `sudo nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml`. CDI 사양의 일반 위치는 `/etc/cdi/`, `/var/run/cdi/`. 드라이버·CUDA 구성이나 MIG 가 바뀌면 **다시 생성**해야 하고, `/var/run/cdi` 는 재부팅 때 지워진다 | [확인: NVIDIA CDI 문서(1.17.7 판)] |
| 자동 갱신 | Toolkit **1.18.0** 부터 `nvidia-cdi-refresh.service`/`.path` 가 설치·드라이버 변경·재부팅 때 `/var/run/cdi/nvidia.yaml` 을 생성한다. 드라이버 제거·MIG 재구성은 처리하지 못한다 | [확인: NVIDIA CDI 문서(최신 판)]. 이 유닛이 RHEL 8 의 systemd 239 에서 동작하는지는 [확인 필요] |
| 사양 생성 최소 Toolkit | 1.12.0 부터 CDI 사양 생성 지원 | [확인: NVIDIA CDI 문서(1.17.7 판)] |
| **피해야 할 버전** | "Toolkit **1.20.2** 가 만든 사양은 **사용자 네임스페이스 안의 컨테이너가 시작되지 못하게** 한다." 설치 안내 예시는 1.20.3-1 을 고정 | [확인: NVIDIA 문서]. rootless·`keep-id` 에서 중요. 반입할 버전을 1.20.2 로 하지 않는다 |
| Quadlet `AddDevice` | 4.9.4 소스가 값을 **그대로** `--device=<값>` 으로 넘긴다(앞에 `-` 가 있으면 "장치가 없어도 무시" 의미로 `-` 를 떼고 존재 확인). 따라서 `AddDevice=nvidia.com/gpu=all` → `--device=nvidia.com/gpu=all` | [확인: `quadlet.go` 줄 559~568]. 실제 GPU 인식은 서버 실측 [확인 필요] |
| 레거시 방식 | OCI hook 방식(`oci-nvidia-hook.json`)은 CDI 사양과 충돌할 수 있어 남아 있으면 지운다. rootless 에서는 hook 방식 대신 CDI 를 권한다 | [확인-2차: 검색 요약]. NVIDIA 문서는 "Podman 에는 CDI 를 권장"(설치 안내) [확인] |

### 5.3 SELinux(enforcing)에서 GPU 컨테이너가 막힐 때

| 수단 | 내용 | 상태·근거 | 비고 |
|---|---|---|---|
| (1) 컨테이너 한 개의 라벨 분리 해제 | `--security-opt=label=disable`. NVIDIA 의 Podman 예제가 모두 이 옵션을 쓴다. Quadlet: `SecurityLabelDisable=true`(→ `--security-opt label:disable`) | [확인: NVIDIA 문서, 4.9.4 소스 줄 523] | 가장 단순하지만 그 컨테이너의 SELinux 분리를 끈다 → **보안 담당 승인 사항**(03 8.8절과 같음). 03 에 이미 주석으로 있다 |
| (2) 불리언 | `sudo setsebool -P container_use_devices=true`. 4.9.4 man(`podman run --device`)이 직접 안내한다: "rootless 에서는 장치가 바인드 마운트되어 호스트의 SELinux 라벨을 유지하므로 컨테이너가 permission denied 를 받을 수 있다" | [확인: man options/device.md 4.9.4] | **호스트 전체 컨테이너**에 모든 호스트 장치 접근을 허용한다(Kata 이슈의 경고 [확인-2차]). `-P` 는 영구 설정 = **변경 작업**이므로 승인 필요 |
| (3) GPU 전용 불리언 | `container_use_xserver_devices`(기본 꺼짐, "GPU 가속에 주로 쓰임"). `setsebool -P container_use_xserver_devices 1` | [확인: container_selinux(8) man] | NVIDIA 장치 파일이 `xserver_misc_device_t` 로 라벨링되는 호스트에서 쓰임 [확인 필요: `ls -Z /dev/nvidia*`] |
| 알려진 정책 결함 | RHEL 9.2 의 container-selinux 2.205.0 에서 `container_use_devices` 가 켜져 있어도 `container_t` 의 `xserver_misc_device_t` **`map` 거부**로 `nvidia-smi` 가 세그폴트. **container-selinux 2.218.0** 에서 수정 | [확인: Red Hat 버그 2214569] | RHEL 8 의 container-selinux 버전·수정 포함 여부는 **[확인 필요]**(`rpm -q container-selinux`). 막히면 (1) 이나 사용자 정의 정책 모듈이 필요할 수 있음 |

운영 원칙: `setenforce 0` 은 쓰지 않는다(03 2.3절). 막힘은 `ausearch -m avc -ts recent` 로 거부 항목(타입·허용 필요한 권한)을 먼저 적은 뒤 (3) → (2) → (1) 순으로 **가장 좁은 것부터** 승인받는다. 이 순서는 설계 권고이며 서버 실측으로 확정한다.

### 5.4 rootless 에서의 제약

- NVIDIA 는 "CDI 는 rootless 컨테이너 같은 기능과의 호환성을 높인다"고만 하고 별도 절차는 적지 않는다 [확인]. 1.20.2 사양 결함은 위 표. 예전 방식(`/etc/nvidia-container-runtime/config.toml` 의 `no-cgroups = true`)은 CDI 에서는 쓰지 않으며, 같은 설정 파일이 root·rootless 에 동시에 맞지 않는다는 보고가 있다 [확인-2차].
- rootless 에서 장치는 **바인드 마운트**되므로 호스트 장치 파일의 권한(DAC)과 SELinux 라벨을 그대로 받는다(위 man). `/dev/nvidia*` 의 소유자·모드와 `ppsrun`(또는 서비스 계정)의 접근은 `ls -lZ /dev/nvidia*` 로 본다.
- 그러나 **Rocky 8 기본(cgroup v1)에서는 rootless Quadlet 자체가 기대하기 어렵다**(§4.2). GPU 를 쓰는 `pps-llm` 은 프로파일 R(rootful)로 두는 것이 현실적이다. rootful 은 SELinux 설정(§5.3)만 맞으면 된다 [추정].
- 드라이버·사양 갱신 순서: 드라이버 설치/갱신 → 재부팅 또는 `nvidia-ctk cdi generate` 재실행 → `nvidia-ctk cdi list` → 컨테이너 재기동. 오래된 사양이 남으면 장치가 보이지 않거나 라이브러리 경로가 어긋난다 [확인: NVIDIA 문서의 "새 사양을 만들어야 하는 경우"].

### 5.5 오프라인 설치(RPM 반입) 시 필요한 패키지 이름

| 구분 | 패키지 | 상태·근거 |
|---|---|---|
| Toolkit(RPM 계열) | `nvidia-container-toolkit`, `nvidia-container-toolkit-base`, `libnvidia-container-tools`, `libnvidia-container1` — 설치 안내가 **네 개를 같은 버전으로 함께** 고정해 설치한다(예: `1.20.3-1`). 저장소 정의는 `https://nvidia.github.io/libnvidia-container/stable/rpm/nvidia-container-toolkit.repo` | [확인: NVIDIA 설치 안내]. 이 안내는 RHEL/CentOS·Fedora 등을 명시하고 Rocky 는 명시하지 않는다("대부분의 RPM 계열에서 동작") |
| 오프라인 안내 | NVIDIA 설치 안내에는 **오프라인 설치 절차가 없다**. 인터넷 영역에서 RPM 과 의존 패키지를 내려받아 반입하고(`dnf download --resolve --alldeps` 또는 `reposync` 류), 폐쇄망에서 로컬 저장소를 만든다 | 오프라인 부재 [확인]. 구체 명령은 [확인 필요: 기억] |
| 드라이버 | NVIDIA 문서: 배포판 패키지 관리자로 설치하거나 `.run` 설치 파일. 모듈 빌드에 쓰는 커널 개발 패키지(`kernel-devel`, `gcc` 등)·DKMS 사용 여부는 드라이버 배포 방식에 따라 다르다 | 드라이버 필요성 [확인]. 패키지 세부(스트림 이름, DKMS) [확인 필요] |
| 호스트 기본 | `container-selinux`(이미 podman 이 요구), CDI 사양 디렉터리 `/etc/cdi` | [확인: spec] |
| 서명 | 반입 시 NVIDIA 저장소의 RPM 서명 키 지문을 별도 경로로 확인(03 10절 서명 반입 원칙) | 설계 권고 |

### 5.6 4.9 에서 쓸 `pps-llm` 유닛 조각(03 8.8절 개정안)

`Memory=` 와 `Notify=healthy` 를 4.9 형태로 바꾼 예다. 값은 자리표시자다. `Image` 다이제스트 대신 태그 참조가 필요할 수 있다(§4.6).

```ini
# pps-llm.container  (Podman 4.9.4 용 조각, rootful 권장)
[Unit]
Description=PPS LLM server (pps-llm, optional)

[Container]
ContainerName=pps-llm
Image=<로컬 이미지 참조>
Pull=never
Network=pps-back.network
EnvironmentFile=/srv/pps/app/env/pps-llm.env
Volume=/srv/pps/models:/models:ro,z
Volume=pps-llmcache.volume:/cache
AddDevice=nvidia.com/gpu=all
# 아래 둘 중 필요한 것만(승인 사항): 라벨 분리 해제 또는 불리언(setsebool)
#SecurityLabelDisable=true
NoNewPrivileges=true
DropCapability=ALL
# Memory= 는 4.9 미지원(5.5.0+). 4.9 에서는 PodmanArgs 로
PodmanArgs=--memory=<모델에 맞춰 설정>
PidsLimit=1024
ShmSize=<vLLM 요구 크기>
HealthCmd=curl -fsS --max-time 4 http://127.0.0.1:8000/health
HealthInterval=30s
HealthRetries=5
HealthStartPeriod=300s
HealthTimeout=5s
HealthOnFailure=kill
# Notify=healthy 는 4.9 에서 무시됨. 쓰려면 PodmanArgs 에 --sdnotify=healthy 를 더한다(§3.1, 실측 필요)
LogDriver=journald

[Service]
Restart=always
RestartSec=10s
TimeoutStartSec=600

[Install]
WantedBy=default.target
```

- `PodmanArgs=` 는 한 줄에 공백으로 여러 인자를 쓰거나 여러 번 쓴다(man 4.9.4 "space separated list … can be listed multiple times").
- rootful Quadlet 으로 두면 `WantedBy=default.target` 은 `multi-user.target` 으로도 쓴다(4.9.4 man 예시는 둘을 함께 적음).

---

## 6. 프로파일 R(rootful systemd + `podman run`)을 위한 사실

### 6.1 네 가지 형태 비교

| 형태 | 모양 | 장점 | 단점·주의 | 상태 |
|---|---|---|---|---|
| **A. rootful Quadlet** | `/etc/containers/systemd/*.container` + `daemon-reload` | 03 8절 유닛을 거의 그대로(§3.1 의 세 가지만 고침), 생성기가 의존·네트워크·볼륨 서비스를 만들어 준다 | cgroup v1 에서 Quadlet 이 실제 기동되는지는 실측 필요(man 은 v2 요구, Oracle 은 root 는 됨). 접근제어 환경에서도 "파일 배치 + `daemon-reload`"만 필요 | 생성기 존재 [확인], 동작 [확인 필요] |
| **B. 서비스 + `podman run` (Quadlet 모양 모방)** | `Type=notify`, `--sdnotify=conmon`, `-d --replace --rm --cgroups=split`, `Delegate=yes`, `KillMode=mixed`, `Restart=always` | systemd 가 컨테이너 종료를 알고 재시작한다. 업스트림이 권하는 구조(Quadlet 이 만드는 것과 같음) | 유닛을 손으로 유지. `--cgroups=split` 의 v1 동작은 실측 필요 | 모양 [확인: 소스], 동작 [확인 필요] |
| **C. 서비스 + `podman run` (인접 관행)** | `Type=oneshot`, `RemainAfterExit=yes`, `podman run -d --replace --pull=never --restart unless-stopped …`, `ExecStop=podman stop -t <초>` | 인접 서버에서 쓰는 방식이라 운영자에게 익숙, cgroup v1 에서도 동작 [인접 기록] | systemd 가 컨테이너 상태를 모른다(`active (exited)` 인데 컨테이너는 죽어 있을 수 있음) → 인접 관행은 `podman ps`·버전·`/readyz` 세 줄로 판정. 4.9.4 man 이 "systemd 서비스에서는 `--restart` 를 쓰지 말라"고 안내(§6.3) | 인접 기록, man 안내 [확인] |
| **D. `podman generate systemd`** | `Type=forking`, `PIDFile`, `KillMode=none`, `--cgroups=no-conmon`, `--conmon-pidfile`, `--cidfile` | 오래된 방식 | **4.7.0 부터 deprecated**(릴리스 노트), 4.9.4 man 첫머리에 `[DEPRECATED]`, "Quadlet 사용을 권장". 새 기능 없음 | [확인: 릴리스 노트 4.7.0, man 4.9.4] |

권고: 승인된 변경 범위에서 **A → B → C 순으로 시험**하고 03 §17(프로파일 R)에는 **B 를 기본 템플릿, C 를 호환 안내**로 둔다. A 는 "03 §8 유닛 재사용" 장점이 커서 ADR-15 의 후보에 올릴 만하다(§7).

### 6.2 권장 템플릿(B) — 항목별 근거

```ini
# /etc/systemd/system/pps-<이름>.service   (root)  — Quadlet 4.9.4 가 만드는 모양을 따른 예
[Unit]
Description=PPS <이름> (podman run)
Wants=network-online.target
After=network-online.target pps-db.service
Requires=pps-db.service
RequiresMountsFor=%t/containers

[Service]
Type=notify
NotifyAccess=all
Delegate=yes
KillMode=mixed
Environment=PODMAN_SYSTEMD_UNIT=%n
SyslogIdentifier=%N
Restart=always
RestartSec=5s
TimeoutStartSec=300
TimeoutStopSec=120
ExecStart=/usr/bin/podman run \
    --name=pps-<이름> --cidfile=%t/%N.cid --replace --rm \
    --cgroups=split --sdnotify=conmon -d \
    --pull=never --network=pps-back \
    --user 10001:10001 --read-only --cap-drop=all --security-opt=no-new-privileges \
    --memory=<값> --pids-limit=512 \
    --log-driver=journald \
    -v /srv/pps/<경로>:/data:Z,U \
    <이미지 참조>
ExecStop=/usr/bin/podman rm -v -f -i --cidfile=%t/%N.cid
ExecStopPost=-/usr/bin/podman rm -v -f -i --cidfile=%t/%N.cid

[Install]
WantedBy=multi-user.target
```

| 항목 | 값과 이유 | 상태·근거 |
|---|---|---|
| `Type=notify`, `NotifyAccess=all`, `--sdnotify=conmon`, `-d` | Podman 이 `-d` 로 분리되고 conmon 이 "시작됨" 을 알린다. 컨테이너 앱이 sd_notify 를 보내지 않으면 `container`(기본) 대신 `conmon` 을 써야 systemd 가 영원히 기다리지 않는다 | [확인: `quadlet.go`, man podman-generate-systemd 4.9.4 의 `--sdnotify` 주석, man options/sdnotify.md] |
| 기동 순서 "healthy" | `--sdnotify=healthy`(4.7.0+, `--health-cmd` 필요)면 healthy 가 될 때 알린다. 4.9 의 안정성은 [확인 필요: 5.2.0 에서 rootless panic·조기 종료 버그 수정 기록] | [확인: man, 릴리스 노트 4.7.0·5.2.0] |
| `--replace` | 같은 이름의 이전 컨테이너를 지우고 새로 만든다(재기동·재배포 시 이름 충돌 방지) | [확인: man options/replace.md] |
| `--rm` + `ExecStop=podman rm -f -i --cidfile` | 서비스가 정지·실패할 때 컨테이너를 제거해 상태를 남기지 않는다. 데이터는 볼륨에만 둔다 | [확인: 소스] |
| `--cgroups=split` + `Delegate=yes` | conmon 과 컨테이너 payload 를 서비스 cgroup 아래 두 하위 cgroup 으로 나눈다. `KillMode=mixed` 와 함께 쓴다 | [확인: man options/cgroups.md, 소스]. cgroup v1 rootful 동작은 [확인 필요] |
| `KillMode` | Quadlet 은 `mixed` 또는 `control-group` 만 허용("그 외는 잘 동작하지 않는다"). `generate systemd` 방식은 `none` 이다 | [확인: 소스, man 4.9.4 예시] |
| `--pull=never` | 폐쇄망에서 레지스트리 접속 시도를 막는다. 기본은 `missing`, 값 `always`·`missing`·`never`·`newer` | [확인: man options/pull.md 4.9.4] |
| `--memory`, `--pids-limit` | **rootful 이면 cgroup v1 에서도 적용**(커널 지원 시). rootless+v1 이면 무시(§4.2) | [확인: `validate.go`]. `--pids-limit` 기본은 문서상 2048(pids 컨트롤러 지원 시) |
| `--user 10001:10001` + `:Z,U` | rootful 에서는 `UserNS=keep-id` 대신 컨테이너 사용자를 지정하고 바인드 마운트를 `:U` 로 컨테이너 UID 로 소유자 변경하는 인접 관행을 따른다. rootful 의 `keep-id` 는 "현재 매핑을 새 사용자 네임스페이스로 복사"하는 동작이라(4.5.0) 의미가 달라 권하지 않는다 | `:U` 설명 [확인: man podman-run 4.9.4], 인접 관행 [인접 기록], rootful `keep-id` [확인: 릴리스 노트 4.5.0 / 실측 필요] |
| `--log-driver` | 인접 관행은 `json-file`(크기 제한). `journald` 는 05 §8.1 의 중앙 수집과 맞는다. 둘 다 4.9 에서 가능 | [확인: 소스 `LogDriver`, man], 인접 관행 [인접 기록] |
| `WantedBy=multi-user.target` | rootful 서비스의 부팅 자동 기동 | systemd 일반 |
| 의존 | `After=`/`Requires=` 는 `.service` 이름. 의존 대상이 `Type=notify` 이므로 대상이 "시작 완료"를 알린 뒤에 시작 | systemd 일반 |

### 6.3 `--restart` 와 systemd 의 상호작용

| 사실 | 상태·근거 |
|---|---|
| 4.9.4 man: "systemd 서비스로 컨테이너를 돌릴 때는 systemd 의 재시작 기능을 쓴다. 컨테이너 유닛에서 `--restart` 를 쓰지 말고 `[Service]` 의 `Restart=` 를 써라" | [확인: man options/restart.md 4.9.4] |
| 재시작 정책은 `podman stop`·`podman kill` 로 멈춘 컨테이너에는 적용되지 않는다(= `systemctl stop` 이 `podman stop` 을 부르면 정책이 되살리지 않는다) | [확인: man options/restart.md] |
| `unless-stopped` 는 문서상 `always` 와 같다. 재부팅 뒤 재시작은 Podman 이 제공하는 `podman-restart.service`(`podman start --all --filter restart-policy=always`)가 한다. 이 유닛이 `unless-stopped` 도 잡는지, 이 서버에서 활성인지는 확인하지 못했다 | 문서 [확인: man, 유닛 원본 4.9.4], 동작 [확인 필요: `systemctl is-enabled podman-restart.service`] |
| 형태 C(`oneshot` + `--restart unless-stopped`)에서는 **재부팅 때 서비스의 `podman run --replace` 와 `podman-restart.service` 가 같은 컨테이너를 두고 겹칠 수 있다** | [추정]. 인접 서버에서 `podman-restart.service` 가 꺼져 있는지 확인 |
| 헬스 실패 동작: `--health-on-failure=restart` 와 `--restart` 를 함께 쓰지 말고, systemd 아래에서는 `kill` 또는 `stop` 을 써서 systemd 의 재시작 정책을 이용하라 | [확인: man options/health-on-failure.md 4.9.4] |
| `--rm` 과 `--restart` 를 함께 쓸 때의 동작 | **[확인 필요]**. 형태 B 는 `--restart` 를 쓰지 않으므로 해당 없음 |

### 6.4 오프라인 이미지 적재와 `--pull=never`

- `podman save --format oci-archive|docker-archive -o <tar> <이미지>` → 반입 → `podman load -i <tar>`. `podman load` 는 oci-archive·docker-archive 를 받는다 [확인: man podman-load, podman-save 4.9.4].
- 적재 후 `Loaded image: <이름>` 이 출력된다 [확인: man 예시]. 다이제스트 참조 문제는 §4.6.
- `--pull=never`(또는 Quadlet `Pull=never`, 4.6.0+)로 레지스트리 접근을 막는다. 이미지가 없으면 오류가 난다("Throw an error if no image is found") [확인: man options/pull.md].
- **공유 서버 주의**: rootful 저장소(`podman info` 의 `graphRoot`)와 컨테이너 이름·네트워크 서브넷은 **같은 호스트의 다른 서비스와 공유**된다. 이름은 `pps-` 접두사, 서브넷은 인접 서비스와 겹치지 않게(03 4.1절 점검), `podman system prune -a`·`podman image prune -a` 같은 **전역 정리 명령은 쓰지 않는다**(다른 서비스의 이미지·네트워크가 지워질 수 있음) [추정: 인접 서버가 같은 호스트일 때].

### 6.5 프로파일 Q 와 R 의 차이(03 §17 의 재료)

| 항목 | Q(rootless Quadlet) | R(rootful) |
|---|---|---|
| 서비스 계정 | `ppsrun`(로그인 셸 필요, linger) | root 서비스. 컨테이너 안은 비권한 `USER` 필수(컨테이너 탈출 = 호스트 root) |
| 유닛 위치 | `~/.config/containers/systemd/` | A: `/etc/containers/systemd/`, B·C: `/etc/systemd/system/` |
| 관리 명령 | `systemctl --user …`(03 의 `pps-as` 는 `sudo` 전제 → **sudo 금지 호스트에서는 못 쓴다**, `machinectl shell`·`ssh` 등 대안은 [확인 필요]) | `systemctl …`(root) |
| 자원 제한(cgroup v1) | **무시됨** | 적용(커널 지원 시) |
| 네트워크 | slirp4netns + rootlessport(4.9) | 브리지 + 방화벽(netavark/CNI), 출발지 IP 보존 시험(03 5.6) |
| 네트워크 생성 | Quadlet `.network` | A: `.network`. B·C: `podman network create --ignore --subnet … [--internal] <이름>`(멱등) |
| 시크릿 | 사용자의 podman 저장소 | root 저장소(`podman secret create`) |
| 로그 | 사용자 저널 | 시스템 저널 또는 `json-file`(크기 제한) |
| 기동 순서 증거 | `systemctl --user show -p ActiveEnterTimestamp` | `systemctl show -p ActiveEnterTimestamp` |
| 6443 게시 | rootlessport(≥1024 라 sysctl 불필요) | iptables/nft DNAT. firewalld 와의 상호작용은 [확인 필요: 참고자료 4항 1번] |

---

## 7. 03 문서에 반영할 것

03 의 소유자(deploy 작성자)가 옮긴다. 이 참고자료는 03 을 고치지 않는다. 03 의 유닛 코드 블록은 "첫 줄 주석 `# <이름>.container`, 코드 펜스" 형식을 유지해야 하므로(운영자가 추출해 dryrun), **본문 유닛은 5.x/6.x 표기를 유지하고 4.9 변형은 03 §8.10(신설) 표로 병기**하는 방식을 권한다. 단 아래 "공통 표기"는 모든 버전에서 되므로 본문에 바로 쓴다.

### 7.1 절별 변경

| 03 절 | 변경 | 근거 |
|---|---|---|
| §0.1 결정표 | P-08 이상 추가 제안: ① Quadlet 키는 **4.9.4 교집합 표기**(아래)를 우선 ② 프로파일 R 의 기본 형태(§6.2 B)와 후보 A(rootful Quadlet) ③ 호스트 cgroup 이 v1 이면 프로파일 Q 를 기본에서 내린다 | §3, §4.2, §6.1 |
| §2.1 표 "cgroup" | 통과 기준 `cgroup2fs` 를 **"cgroup2fs 이면 프로파일 Q·R 모두, `tmpfs`(v1)이면 프로파일 R 만(자원 제한은 rootful 에서만 적용)"** 으로. 실패 시 조치를 "부팅 인자 `systemd.unified_cgroup_hierarchy=1` + 재부팅(변경 계획서, 공유 서버 영향)" 또는 "프로파일 R 로 전환"으로 | §4.2 |
| §2.1 표 "user namespace" | 프로파일 R 에서는 해당 없음(rootful) 한 줄. `user.max_user_namespaces` 의 RHEL 8 기본값은 [확인 필요] | §4.5 |
| §2.2 점검 명령 | `rpm -q` 목록에 `podman-catatonit`, `containernetworking-plugins`, `podman-plugins`, `slirp4netns`, `fuse-overlayfs`, `crun`, `runc` 를 더하고 `podman info` 필드를 `networkBackend`·`cgroupVersion`·`graphDriverName`·`ociRuntime` 로(§8) | §4.1 |
| §2.2 표 "Podman" 행 | "4.9(Ubuntu 24.04) 비권장" → "**4.9.4(RHEL 8 빌드)는 03 §8.10 의 대체 표기를 적용하면 사용 가능**. 단 프로파일 Q 는 cgroup v2 필요". RHEL 8.10 기본이 4.9.4 임을 적는다([인접 기록]과 일치) | §4.1 |
| §2.2 표 "네트워킹"·"rootless 네트워크" | `networkBackend: netavark` 필요 이유를 "`Internal` 네트워크의 이름 해석(CNI 에서는 DNS 자동 비활성)"으로 구체화. 4.x rootless 는 slirp4netns(4.9.4 man 확인) | §4.3, §4.4 |
| §2.2 표 "quadlet 생성기" | 경로 확정: 4.9.4(RHEL 8)는 `/usr/lib/systemd/system-generators/podman-system-generator` 와 `/usr/libexec/podman/quadlet` 둘 다 있음(생성기는 `podman-catatonit` RPM) | §4.1 |
| §2.2 "systemd" 행 | `systemd-analyze … --generators=true` 가 systemd 239 에서 되는지 [확인 필요] 표시 | §3.3 |
| §2.3 SELinux | GPU 사용 시 `container_use_devices`·`container_use_xserver_devices` 불리언 값 조회 추가, `container-selinux` 버전 기록(§5.3의 정책 결함) | §5.3 |
| §2.8 | `podman-restart.service`·`podman-auto-update.timer`(rootful 은 `systemctl is-enabled`) 점검 추가 | §4.1, §6.3 |
| §2 신설(제안 §2.10) | **GPU 점검**: `nvidia-smi -L`, `nvidia-ctk cdi list`, `/etc/cdi`, `ls -Z /dev/nvidia*`, `rpm -q container-selinux`(읽기 전용만) → §8 H 열 | §5, §8 |
| §3.2 linger | 근거 문장에 "4.9.4 `podman generate systemd` man 이 `loginctl enable-linger` 를 직접 안내(Oracle Linux 문서도 같음)" 추가. "(선택) cgroup 자원 제한" 단락을 "**cgroup v1 + rootless 에서는 `Memory=`/`PidsLimit=` 가 경고 후 버려진다(4.9.4 소스)**" 로 바꾸고 위임 드롭인은 v2 일 때만 | §4.2, §4.5 |
| §3.4 `pps-as`(sudo 전제) | **sudo 금지 호스트(Q-28)에서는 못 쓴다** 표시. 대안(`machinectl shell`, 서비스 계정으로 직접 로그인)은 [확인 필요] | §6.5 |
| §4.2 네트워크 유닛 | `Subnet=`/`Gateway=`/`Internal=` 은 4.4.0 man 부터, `NetworkName=` 은 4.7.0 부터(4.9 사용 가능)로 "[확인 필요]" 를 "[확인: 4.9.4 man·소스]" 로 | §2.2 |
| §4.3 이름 해석 | "`Internal` 네트워크는 aardvark-dns 가 컨테이너 이름을 해석" 에 **조건 "백엔드가 netavark 일 때"** 추가. CNI 일 때 해결 후보 4가지(§4.4) | §4.4 |
| §4.6~4.7 | `Internal=true` 를 못 쓰는 경우의 대안으로 "일반 bridge + 호스트 방화벽 아웃바운드 차단"을 이미 있는 nftables 설명과 연결 | §4.4 |
| §5.6 원 IP 보존 시험 | 4.9 rootlessport 보존은 미확인 → 이 시험이 판정 근거임을 명시. 프로파일 R 도 같은 시험 | §4.3 |
| §8.1 | 유닛 위치에 프로파일 R-A 의 `/etc/containers/systemd/` 추가 | §3.3 |
| §8.2 키 표 "확인" 열 | `Subnet`, `Gateway`, `Pull`, `LogDriver`, `Secret` 옵션, `Volume` 옵션, `UserNS`, `AddDevice` 의 4.9 칸을 §2 로 채움(전부 4.9.4 소스·man 근거). `Memory`, `Notify=healthy`, `.container` 의존 이름만 4.9 불가 | §2 |
| §8.2 "호환" 원칙 행 | "모르는 키가 있으면 유닛이 생성되지 않는다" 옆에 **dryrun 메시지가 `unsupported key '<키>' in group '<그룹>'`** 임을 적는다 | §3.3 |
| §8.4~8.8 유닛 | **공통 표기로 바로 고칠 것**: `After=pps-db.container` → `After=pps-db.service`(모든 버전에서 유효), `Requires=`·`Wants=` 도 같다. `Memory=8g` → `PodmanArgs=--memory=8g`(모든 버전에서 유효, 4.4+). **버전별로 다른 것**: `Notify=healthy`(5.0.0+) → 03 §8.10 표 | §2.1, §3.1 |
| §8.5의 설명 "`After=`/`Requires=` 에 `.container` 이름을 쓴다(참고자료 2항)" | 위 변경에 맞게 "**서비스 이름**(`pps-db.service`)을 쓴다. `.container` 이름 번역은 5.5.0+" 로 | 릴리스 노트 5.5.0 |
| §8.8 `pps-llm` | §5.6 의 조각으로 대체. `ShmSize=`(4.7.0+) 사용 가능. SELinux 선택지(§5.3) 표를 붙인다. "참고자료 10항: CDI 이름을 `AddDevice` 에 쓰는 것은 문서에 명시가 없어 검증 필요" 를 "4.9.4 소스가 `--device=` 로 그대로 전달(확인), 실제 GPU 인식만 서버 실측"으로 | §5.2 |
| §8.9 dryrun 명령 | "위 경로가 없는 구버전" 문구를 "4.9.4(RHEL 8)에서도 두 경로 모두 있음"으로. `QUADLET_UNIT_DIRS` 는 **절대 경로·콜론 구분**임을 추가. 마지막 `grep` 에 `unsupported key` 추가. `--dryrun` 결과에서 `--sdnotify=conmon` 이 나오면 `Notify=healthy` 가 무시된 것임을 점검 항목으로 | §3.3 |
| §8.9 "대체" 표 | 행 추가: `Memory=` → `PodmanArgs=--memory=`, `Notify=healthy` → `PodmanArgs=--sdnotify=healthy` 또는 앱 재연결, `x.container` 의존 이름 → `x.service` | §3.1 |
| §8.9 "개발 PC 변환 확인 결과" 한계 | "6.2.1 만 확인" 에 "**4.9.4 의 키 지원은 소스·man 으로 확인(§2)**, 실제 기동은 미확인"을 덧붙인다. 개발 PC(6.2.1)로는 4.9 의 `unsupported key` 를 재현할 수 없다 | §2 |
| §11 운영 절차 | 프로파일 R 에서 정지·재시작·상태·로그 명령 병기(`systemctl …`, `journalctl -u`), `podman volume prune`·`system prune -a` 금지(4.9.4 의 prune 은 미사용 **이름 있는 볼륨 전부** 대상) | §6.4, man podman-volume-prune 4.9.4 |
| §12 문제 해결표 | 행 추가: "dryrun 에 `unsupported key`", "서비스는 떴는데 DB 가 아직인데 웹이 시작함(`Notify=healthy` 무시)", "`pps-db` 이름 해석 실패(CNI + Internal)", "컨테이너에서 GPU 가 안 보임: ① CDI 사양 낡음/없음 ② SELinux AVC ③ toolkit 1.20.2", "rootless 에서 `Resource limits are not supported and ignored` 경고" | §3~§5 |
| §14 매트릭스 | 4.9 열 채움(§7.2). **열 머리를 "4.9(RHEL 8.10 빌드 4.9.4)"로**, 근거 열에 이 참고자료 절 번호. §14.1 의 4.9 "비권장" → "조건부 사용(03 §8.10 대체 표기, cgroup 판정)". §14.2 기록표에 `cgroupVersion`, `networkBackend`, 생성기 경로, `unsupported key` 목록 추가 | §2~§4 |
| §15 수용 시험 | "cgroup v1 rootful 에서 `--memory` 가 `podman stats`·`/sys/fs/cgroup/memory/…` 에 반영", "dryrun 에 `unsupported key` 0건", "DB 재시작 시 웹이 연결을 되찾음", "GPU 컨테이너에서 `nvidia-smi -L`" | §4.2, §3.1, §5 |
| §17(신설) 프로파일 R | §6.1 비교(A/B/C), §6.2 템플릿 B, §6.3 재시작 상호작용, §6.4 오프라인 적재·공유 서버 주의, §6.5 차이표를 재료로 사용 | §6 |

### 7.2 §14 매트릭스 "4.9" 열 채움(03 §14 의 행 순서)

| 03 §14 행 | 4.9 (4.9.4 기준) 값 |
|---|---|
| 배포판 기본 버전 | RHEL 8.10 `container-tools:rhel8` = 4.9.4(빌드 `4.9.4-NN.module+el8.10.0`) [확인-2차/spec]. Ubuntu 24.04 는 4.9.3(참고자료) |
| Quadlet `.container` `.network` `.volume` | **4.4.0 부터**(man v4.4.0). RHEL 8 패키지에 포함(spec). RHEL 문서는 "v4.6 이상" 안내 [확인-2차] |
| `.pod` `.kube` `.build` `.image` `.artifact` | `.kube` 4.4.0, `.image` 4.8.0, `.pod` 5.0.0, `.build` 5.2.0. `.artifact` 는 [확인 필요]. 4.9 에서 03 이 쓰지 않으므로 영향 없음 |
| `[Install]` | 4.4.0 부터. 지원 키 `Alias`·`WantedBy`·`RequiredBy`(4.9.4) |
| `HealthCmd` 류 + `Notify=healthy` | Health 키 **4.5.0**. `Notify=healthy` **5.0.0 → 4.9 불가(조용히 무시)**. 대체 `PodmanArgs=--sdnotify=healthy`(`--sdnotify=healthy` 는 4.7.0) |
| `Secret=name,type=mount,uid=,gid=,mode=` | **4.5.0**, 옵션은 `--secret` 로 그대로 전달(소스). 파일 권한 동작은 [확인 필요] |
| `UserNS=keep-id` | **4.5.0**(uid/gid 지정 포함), `--userns` 로 그대로 전달. rootless 에서만 의미가 있음(rootful 은 §6.2) |
| `Subnet=`, `Gateway=` | **4.4.0 man 부터**(4.9 사용 가능) |
| `Pull=` | **4.6.0** |
| `LogDriver=` | **4.5.0** |
| `PodmanArgs=--cpus` 우회 | **4.4.0** 부터 `PodmanArgs`. cgroup v1+rootless 에서는 무시 |
| 생성기 dryrun | `/usr/lib/systemd/system-generators/podman-system-generator --dryrun` 와 `/usr/libexec/podman/quadlet -dryrun [-user]` 둘 다 4.9.4 에 있음. `QUADLET_UNIT_DIRS`(절대 경로) 지원 |
| `podman quadlet install/list/print/rm` | **4.9.4 에 없음**(man 404). 5.6.0 에는 있음. 03 은 쓰지 않음 |
| `Umask`, `SetMountsDependency` | 없음(6.2.0 에만) |
| rootless 기본 네트워크 | **slirp4netns**(4.9.4 man). pasta 기본은 5.0.0 |
| 네트워크 백엔드 | RHEL 8: CNI 필수·netavark 선택, 기본 CNI [확인: spec/확인-2차]. Internal+CNI → DNS 자동 비활성(man) |
| 방화벽 드라이버 | [확인 필요: 4.9 netavark 의 nftables/iptables 선택은 확인하지 못함] |
| rootlessport 원 IP 보존 | [확인 필요] |
| cgroups | v1 기본(RHEL 8). 4.8.0 에서 v1 deprecated. rootless+v1 자원 제한 무시 |
| 저장소 DB | 4.8.0 부터 신규 설치 기본 SQLite, 기존 BoltDB 는 유지(릴리스 노트). RHEL 8 의 실제 값은 [확인 필요] |
| `volume prune` 기본 | **미사용 볼륨 전부**(4.9.4 man). 6.0 에서 익명만으로 바뀜 |
| `secret create --replace`, `inspect --showsecret` | `--replace` **4.7.0**. `--showsecret` 의 도입은 [확인 필요] |
| `skopeo copy dir:`, `podman save --format oci-archive`, `podman load -i` | `save`/`load` 의 oci-archive·docker-archive 는 4.9.4 man 확인. skopeo 는 [확인 필요: RHEL 8 `skopeo` 버전] |
| `podman volume export/import` | **3.4.0** |
| CDI GPU(`--device nvidia.com/gpu=all`) | **4.1.0 이상**(NVIDIA), 릴리스 노트상 CDI 는 3.2.0 부터 |
| Quadlet `AddDevice=` 에 CDI 이름 | 4.9.4 소스가 `--device=` 로 그대로 전달 → 사용 가능(실제 GPU 인식은 서버 실측) |
| `podman auto-update`(`registry`/`local`) | `local` 정책은 3.x 부터(릴리스 노트), 03 은 미사용 |
| 헬스 systemd 유닛 이름 | 6.2.0 변경 사항이므로 4.9 에는 해당 없음(이름 하드코딩 금지 원칙은 유지) |
| companion 도구 요구(Buildah 1.44 등) | 6.0 부터. 4.9 는 RHEL 8 패키지 세트(`podman` 의 `Requires`)를 따른다 |

---

## 8. 서버에서 한 줄씩 확인하는 읽기 전용 명령

규칙(Q-28 의 접근제어 환경 가정)

- **한 줄씩 손으로 친다.** 스크립트로 묶지 않는다. 차단되면 **같은 명령을 반복하지 않고** 멈춰 담당자에게 알린다(차단 명령 반복 시 계정 잠금 정책이 있다고 기록됨 [인접 기록]).
- 등급: **[안전]** = 상태를 바꾸지 않고 출력에 비밀이 없다. **[확인]** = 읽기 전용이지만 root 가 필요하거나, 출력에 다른 서비스의 컨테이너·경로·프로세스 이름이 섞일 수 있어 **결과를 문서에 옮기기 전에 가려야** 하거나, 정책상 차단될 수 있어 담당자에게 먼저 알려야 한다.
- 이 표에는 **변경하는 명령을 넣지 않았다**: `nvidia-ctk cdi generate`, `setsebool -P …`, `grubby …`, `loginctl enable-linger`, `dnf install`, `podman system reset`, `podman network create`, `systemctl enable/start` 등은 변경 작업이므로 각 절차(변경 계획서)에서 따로 다룬다.
- 파이프(`|`)를 쓰지 않았다. 필터가 필요하면 출력에서 해당 줄을 눈으로 찾는다.
- 명령의 `<…>` 는 자리표시자다. 서비스 계정 이름 등 실제 값은 현장에서 채우고 문서에는 옮기지 않는다.
- 아래 `podman` 명령은 **root(프로파일 R)** 로 친 결과가 rootful 저장소 기준이다. rootless 확인이 필요하면 서비스 계정으로 같은 명령을 친다.

### 8.A 호스트·패키지·버전

| ID | 명령(실행 계정) | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| A1 | `cat /etc/os-release` (아무나) | OS 이름·버전 | Rocky Linux 8.10 이면 이 문서의 RHEL 8 항목이 적용 | [안전] |
| A2 | `uname -r` | 커널 | 4.18 계열 [인접 기록] | [안전] |
| A3 | `systemctl --version` | systemd 버전 | 239 계열 예상([확인 필요]). 기록 | [안전] |
| A4 | `rpm -q podman podman-catatonit podman-plugins netavark aardvark-dns containernetworking-plugins slirp4netns passt fuse-overlayfs crun runc conmon container-selinux skopeo` | 설치된 패키지와 정확한 버전(NVR) | `podman-4.9.4-NN.module+el8.10.0…` 형식 예상. "is not installed" 는 미설치. **netavark·aardvark-dns 가 없으면 §4.4** | [안전] |
| A5 | `podman --version` | 버전 | 4.9.4 | [안전] |
| A6 | `rpm -qf /usr/libexec/podman/quadlet` | Quadlet 실행 파일의 소속 패키지 | `podman` | [안전] |
| A7 | `rpm -qf /usr/lib/systemd/system-generators/podman-system-generator` | 생성기의 소속 패키지 | `podman-catatonit` 예상(spec) | [안전] |
| A8 | `ls -l /usr/libexec/podman/quadlet /usr/lib/systemd/system-generators/podman-system-generator /usr/lib/systemd/user-generators/podman-user-generator` | 세 파일 존재와 심볼릭 링크 대상 | 모두 존재 → Quadlet 가능. 없으면 형태 B·C | [안전] |
| A9 | `/usr/libexec/podman/quadlet -version` | Quadlet 버전 | 4.9.4 | [안전] |
| A10 | `systemctl is-enabled podman-restart.service podman-auto-update.timer podman.socket` | 부팅 시 자동 동작 여부 | `disabled` 기대(03 P-02: auto-update 미사용). `podman-restart` 가 enabled 면 §6.3 | [안전] |
| A11 | `dnf module list --enabled container-tools` | 모듈 스트림 | `rhel8` 스트림. 저장소 접근이 필요해 내부 저장소가 아니면 실패할 수 있음 | [확인] |

### 8.B cgroup(프로파일 Q/R 판정의 핵심)

| ID | 명령 | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| B1 | `stat -fc %T /sys/fs/cgroup` | cgroup 버전 | `cgroup2fs` = v2. **`tmpfs` = v1(하이브리드)** → §4.2, 프로파일 R | [안전] |
| B2 | `podman info --format '{{.Host.CgroupsVersion}}'` | Podman 이 본 버전 | `v1` 또는 `v2` | [안전] |
| B3 | `podman info --format '{{.Host.CgroupManager}} {{.Host.OCIRuntime.Name}}'` | cgroup 관리자·OCI 런타임 | `systemd`, `crun` 또는 `runc`. 기록 | [안전] |
| B4 | `podman info --format '{{.Host.CgroupControllers}}'` | 사용 가능한 컨트롤러 | memory·pids 포함 여부. v1 에서는 비어 있을 수 있음 | [안전] |
| B5 | `cat /proc/self/cgroup` | 현재 프로세스의 cgroup 목록 | 여러 줄이면 v1 | [안전] |
| B6 | `cat /sys/fs/cgroup/user.slice/user-<UID>.slice/user@<UID>.service/cgroup.controllers` | (v2 일 때만) 서비스 계정에 위임된 컨트롤러 | `memory pids` 포함(프로파일 Q) | [확인] |

### 8.C 네트워크

| ID | 명령 | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| C1 | `podman info --format '{{.Host.NetworkBackend}}'` | 백엔드 | **`netavark` 이면 `Internal` 네트워크 이름 해석 가능.** `cni` 이면 §4.4 | [안전] |
| C2 | `command -v netavark aardvark-dns slirp4netns pasta` | 도구 존재 | netavark·aardvark-dns 경로가 나와야 함 | [안전] |
| C3 | `podman network ls` | 이 호스트의 Podman 네트워크 | 인접 서비스의 네트워크가 보이면 서브넷 겹침 점검(03 4.1절). 이름은 가려서 기록 | [확인] |
| C4 | `ls /etc/cni/net.d` | CNI 설정 파일 | 파일이 있으면 CNI 사용 이력 | [확인] |
| C5 | `ss -ltn` | 열린 포트 | 6443 이 없어야 함(03 2.6절). `-p` 를 붙이면 프로세스 이름이 나오고 root 가 필요 → [확인] | [안전] |

### 8.D 저장소·이미지·다른 서비스와의 공유

| ID | 명령 | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| D1 | `podman info --format '{{.Store.GraphDriverName}} {{.Store.GraphRoot}}'` | 저장 드라이버·위치 | rootful 은 `overlay`. 위치의 디스크 여유는 D2 | [확인: 경로 노출] |
| D2 | `df -hT /var/lib/containers` | 저장소 디스크 | 이미지 반입에 충분한지 | [안전] |
| D3 | `podman ps -a --format '{{.Names}} {{.Image}} {{.Status}}'` | 이미 도는 컨테이너 | **다른 서비스의 이름과 겹치지 않는지**(`pps-` 접두사). 이름은 가려서 기록 | [확인] |
| D4 | `podman images --digests` | 적재된 이미지·다이제스트 | 다른 서비스 이미지는 건드리지 않는다 | [확인] |
| D5 | `podman image inspect --format '{{.Digest}} {{.RepoDigests}}' <이미지>` | `podman load` 후 다이제스트 참조 가능 여부(§4.6) | `RepoDigests` 가 비면 `@sha256:` 참조 불가 | [안전] |

### 8.E Quadlet 생성 결과(키 지원)

| ID | 명령 | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| E1 | `systemd-analyze --help` | `verify` 의 `--generators` 옵션 유무 | 없으면 03 8.9절 `systemd-analyze … --generators=true verify` 줄을 건너뜀 | [안전] |
| E2 | `QUADLET_UNIT_DIRS=<절대 경로> /usr/libexec/podman/quadlet -dryrun -no-kmsg-log` (유닛 파일을 임시 폴더에 둔 뒤. 서비스 계정 확인은 끝에 `-user` 추가) | 생성될 서비스와 오류 | 출력에 **`unsupported key`** 가 없어야 한다. `--sdnotify=conmon` 이 나오면 `Notify=healthy` 가 무시된 것. `After=…container` 가 그대로 남았는지도 본다 | [확인: 임시 폴더에 파일을 둠, 서비스·네트워크는 만들지 않음] |
| E3 | `systemctl list-unit-files 'podman*' --no-pager` | Podman 관련 유닛 목록 | `podman-restart.service` 등 | [안전] |

### 8.F SELinux·네임스페이스·linger·subuid

| ID | 명령 | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| F1 | `getenforce` | SELinux 모드 | `Enforcing` 유지(03 2.3절) | [안전] |
| F2 | `podman info --format '{{.Host.Security.SELinuxEnabled}} {{.Host.Security.Rootless}}'` | Podman 이 본 SELinux·rootless 여부 | rootful 이면 `Rootless=false` | [안전] |
| F3 | `getsebool container_use_devices container_use_xserver_devices` | GPU 관련 불리언 현재값 | `off` 가 기본. GPU 에서 막히면 §5.3 | [안전] |
| F4 | `rpm -q container-selinux selinux-policy-targeted` | 정책 패키지 버전 | container-selinux 버전 기록(§5.3 정책 결함: 2.218.0 에서 수정, RHEL 8 은 별도 확인) | [안전] |
| F5 | `ausearch -m avc -ts boot` | 부팅 이후 AVC 거부 | 기준선으로 건수 기록(03 2.3절) | [확인: root, 다른 서비스 정보 포함 가능] |
| F6 | `semanage port -l` | 포트 타입(6443 라벨 확인) | 출력이 길다. 6443 이 어느 타입인지 눈으로 찾는다 | [확인: root] |
| F7 | `sysctl user.max_user_namespaces` | 사용자 네임스페이스 상한 | rootless 필요조건 0 이 아니어야 함 | [안전] |
| F8 | `ls -l /usr/bin/newuidmap /usr/bin/newgidmap` | setuid 도구 | `-rwsr-xr-x` | [안전] |
| F9 | `grep <서비스 계정> /etc/subuid /etc/subgid` | subuid 범위 | 65,536 이상, 겹침 없음(03 3.1절) | [확인] |
| F10 | `loginctl show-user <서비스 계정>` | linger 상태 | `Linger=yes` | [안전] |

### 8.G GPU(배치 (a) 에서만)

| ID | 명령 | 보는 것 | 기대·판정 | 등급 |
|---|---|---|---|---|
| G1 | `nvidia-smi -L` | GPU 목록 | GPU 모델이 보임(드라이버 동작). 오류면 드라이버 문제 | [안전] |
| G2 | `nvidia-smi --query-gpu=name,driver_version,memory.total --format=csv` | 모델·드라이버·메모리 | vLLM 이미지의 CUDA 요구와 대조(R-2) | [안전] |
| G3 | `cat /proc/driver/nvidia/version` | 커널 모듈 버전 | `nvidia-smi` 의 드라이버 버전과 같아야 함 | [안전] |
| G4 | `ls -lZ /dev/nvidia*` | 장치 파일 소유자·모드·SELinux 라벨 | 라벨이 `xserver_misc_device_t` 인지(§5.3) | [안전] |
| G5 | `rpm -qa 'nvidia*' 'libnvidia*'` | 설치된 NVIDIA 패키지 | toolkit 네 개가 **같은 버전**, 1.20.2 아님 | [안전] |
| G6 | `nvidia-ctk --version` | toolkit 버전 | 1.12.0 이상, 1.20.2 아님 | [안전] |
| G7 | `ls -l /etc/cdi /var/run/cdi` | CDI 사양 파일 존재 | `nvidia.yaml` 이 있어야 함(없으면 생성은 변경 작업) | [안전] |
| G8 | `nvidia-ctk cdi list` | 사양에서 읽은 CDI 장치 이름 | `nvidia.com/gpu=all`, `nvidia.com/gpu=0` … (읽기만 하고 파일을 만들지 않음) | [안전] |
| G9 | `systemctl is-enabled nvidia-cdi-refresh.path nvidia-cdi-refresh.service` | 자동 갱신(1.18.0+) | `enabled` 면 재부팅 때 사양이 다시 만들어짐 | [안전] |

### 8.H 결과로 갈리는 판정(요약)

| 결과 | 판정 |
|---|---|
| B1 = `tmpfs`(v1) 이고 A5 = 4.9.4 | **프로파일 R**(Q 보류). 자원 제한은 rootful 에서만 적용 |
| B1 = `cgroup2fs` | Q·R 모두 가능. Q 는 B6 으로 위임 확인 |
| C1 = `cni` | `Internal=true` 이름 해석 불가 → §4.4 의 해결 후보를 승인 절차에 올림 |
| A8 에서 생성기 파일 없음 | Quadlet 불가 → 프로파일 R 형태 B·C |
| E2 에 `unsupported key` | 해당 키를 §2·03 §8.10 의 대체 표기로 |
| F1 = `Enforcing` 이고 GPU 컨테이너가 막힘 | §5.3 의 순서(G4 라벨 → 불리언 → 라벨 분리 해제) |
| D3 에서 `pps-` 이름 충돌 | 컨테이너·네트워크 이름 변경, 전역 정리 명령 금지(§6.4) |

---

## 9. 확인하지 못한 것(확인할 목록)

| # | 항목 | 왜 못 했나·다음 확인 |
|---|---|---|
| 1 | **Rocky 8.10 자체의 패키지** 버전·구성(spec 은 AlmaLinux 의 RHEL 8 소스) | Rocky 저장소를 열람하지 못함 → §8 A4~A9 |
| 2 | RHEL 8 의 **systemd 버전**(239 로 알려짐)과 Quadlet 생성 서비스의 호환 | 근거 문서를 찾지 못함 → A3, 03 §15 시험 |
| 3 | RHEL 8 에서 **Quadlet 의 지원 등급**(정식/기술 미리보기)과 "rootful 만" 안내의 원문 | `docs.redhat.com` 열람 거부(403). 검색 요약과 Oracle Linux 문서만 확인 |
| 4 | **cgroup v1 rootful 에서 Quadlet 의 실제 기동**(`--cgroups=split`, `Delegate=yes`) | man 은 v2 요구, Oracle 은 root 가능이라 하여 서로 어긋남 → 실측 |
| 5 | RHEL 8.10 의 **기본 네트워크 백엔드**와 **netavark 전환 절차의 정확한 범위**(저장소 초기화 필요 여부) | Red Hat 문서 본문 미열람 → C1, 변경 계획서 |
| 6 | rootless 에서 **rootlessport 의 원 출발지 IP 보존**(4.9) | 원문 미확인 → 03 5.6절 시험 |
| 7 | **`Notify=healthy` 대체**(`PodmanArgs=--sdnotify=healthy`)의 4.9 동작과 안정성 | 소스상 가능하나 실행해 보지 않음. 5.2.0 의 rootless 버그 수정이 4.9.4 RHEL 빌드에 포함되었는지 미확인 |
| 8 | `--rm` 과 `--restart` 동시 사용, `podman-restart.service` 가 `unless-stopped` 를 다루는지 | 원문 미확인 |
| 9 | `podman load` 이미지의 **다이제스트 참조** 가능 여부 | man 에 서술 없음 → D5 |
| 10 | RHEL 8 의 container-selinux 버전과 **GPU 정책 결함 수정 포함 여부**, NVIDIA 장치의 SELinux 타입 | RHEL 9 버그만 확인 → F4, G4 |
| 11 | RHEL 8.10 에 `passt` 가 있는지, rootless 에서 pasta 사용 가능 여부 | 미확인 → A4 |
| 12 | RHEL 8 의 `user.max_user_namespaces` 기본값, 커널 4.18 에서 rootless 네이티브 overlay 가능 여부 | 미확인 → F7, D1 |
| 13 | NVIDIA 드라이버의 **Rocky 8 용 패키지 구성**(DKMS 여부, 스트림 이름), 오프라인 반입 명령(`dnf download --resolve` 등) | 기억 의존 → 오프라인 반입 계획에서 확정 |
| 14 | `nvidia-cdi-refresh` 가 systemd 239 에서 동작하는지 | 미확인 → G9 |
| 15 | `systemd-analyze verify --generators` 의 systemd 239 지원 | NEWS 에서 도입 문구를 찾지 못함 → E1 |
| 16 | netavark 의 방화벽 드라이버(nftables/iptables) 선택, 4.9 에서의 nftables 지원 | 릴리스 노트에서 근거 없음 |
| 17 | 인증서 원본 경로를 `:ro` 만으로 마운트할 때 SELinux 로 읽히는지(인접 관행) | 미확인 → 03 5.3절 시험 |
| 18 | rootful 에서 `UserNS=keep-id` 의 실제 동작(여기서는 `--user` + `:U` 를 권함) | 릴리스 노트 문구만 확인 |
| 19 | 이 서버가 인접 서버와 같은 호스트인지·정책(sudo 금지, PAM, 스크립트 제한) | Q-28 |
| 20 | 서버 실측 전부 | 서버 접속·시험은 이번 범위가 아님 |

---

## 10. 출처 목록

공식 문서의 **태그별 원본**은 `https://raw.githubusercontent.com/containers/podman/<태그>/<경로>` 형식이며, 이 PC 의 스크래치 폴더에 내려받아 대조했다(열람일 2026-12-16). 문서 렌더링 주소(`docs.podman.io/en/vX.Y.Z/…`)는 같은 파일이지만 4.9.4 렌더링 주소가 404 라서 원본을 썼다.

### 10.1 Podman (태그별 원본)

| ID | 내용 | URL |
|---|---|---|
| P1 | Quadlet man 원본. 사용 태그: v4.4.0, v4.4.4, v4.5.0, v4.5.1, v4.6.0, v4.6.2, v4.7.0, v4.7.2, v4.8.0, v4.8.3, v4.9.0, v4.9.4, v5.0.0, v5.1.0, v5.2.0, v5.3.0, v5.4.0, v5.5.0, v5.6.0, v5.8.0 | `https://raw.githubusercontent.com/containers/podman/v4.9.4/docs/source/markdown/podman-systemd.unit.5.md` (태그만 바꿈) |
| P2 | 릴리스 노트(4.9.4 기준 전체, 5.5.0 기준 전체) | `https://raw.githubusercontent.com/containers/podman/v4.9.4/RELEASE_NOTES.md`, `…/v5.5.0/RELEASE_NOTES.md` |
| P3 | Quadlet 변환 소스 | `…/v4.9.4/pkg/systemd/quadlet/quadlet.go`, `…/v4.9.4/pkg/systemd/parser/unitfile.go`, `…/v4.9.4/cmd/quadlet/main.go` |
| P4 | cgroup v1 자원 제한 무시 | `…/v4.9.4/pkg/specgen/generate/validate.go` |
| P5 | rootless 제약 | `…/v4.9.4/rootless.md` |
| P6 | 옵션 문서 | `…/v4.9.4/docs/source/markdown/options/{restart,sdnotify,cgroups,replace,pull,memory,pids-limit,device,health-on-failure,secret,userns.container}.md` |
| P7 | 명령 문서 | `…/v4.9.4/docs/source/markdown/podman-{network,network-create,generate-systemd,load,save.1.md.in,run.1.md.in,volume-prune}…` |
| P8 | `podman info` 필드 | `…/v4.9.4/libpod/define/info.go` |
| P9 | `podman-restart.service` 원본 | `…/v4.9.4/contrib/systemd/system/podman-restart.service.in` |
| P10 | `podman quadlet` 명령 존재 확인(4.9.4: 404, 5.6.0: 200) | `…/v4.9.4/docs/source/markdown/podman-quadlet.1.md`, `…/v5.6.0/…` |

### 10.2 RHEL 8 계열

| ID | 내용 | URL |
|---|---|---|
| R1 | RHEL 8 podman 소스 spec(`4.9.4-39`, AlmaLinux 공개 미러). **Rocky 아님** | `https://git.almalinux.org/rpms/podman/raw/branch/c8-stream-rhel8/SPECS/podman.spec` |
| R2 | Red Hat 블로그: RHEL 8 의 cgroups v1 기본·v2 전환 | `https://www.redhat.com/en/blog/world-domination-cgroups-rhel-8-welcome-cgroups-v2` |
| R3 | Oracle Linux Podman 문서: Quadlet(OL8 은 root 만, 경로·linger·dryrun) | `https://docs.oracle.com/en/operating-systems/oracle-linux/podman/quadlets.html` |
| R4 | Oracle Linux Podman 알려진 문제: "Quadlets Fail For An Unprivileged User" | `https://docs.oracle.com/en/operating-systems/oracle-linux/podman/issues.html` |
| R5 | Oracle Linux 8 cgroups v2 활성화 | `https://docs.oracle.com/en/operating-systems/oracle-linux/8/boot/cgroups-EnableCGrp2.html` |
| R6 | Oracle Linux 8.10 릴리스 노트(Podman 4.9, CNI deprecated) | `https://docs.oracle.com/en/operating-systems/oracle-linux/8/relnotes8.10/ol8-features-Containers.html`, `…/ol8-deprecated-Containers.html` |
| R7 | **[확인-2차]** Red Hat 문서(검색 요약만, 본문 403): RHEL 8 "Porting containers to systemd using Podman"(14장), RHEL 시스템 롤 podman 안내(Quadlet 은 RHEL 8 rootful 만), RHEL 9 도입 안내(RHEL 8 은 CNI 기본), RHEL 8.10 릴리스 노트(CNI deprecated, 컨테이너 도구 갱신), 버그 1897579·2156620, KB 7003914·6127051 | `https://docs.redhat.com/en/documentation/red_hat_enterprise_linux/8/html/building_running_and_managing_containers/assembly_porting-containers-to-systemd-using-podman_building-running-and-managing-containers` 외(검색 결과) |
| R8 | **[확인-2차]** 오류정정 공지에 나타난 `podman-4.9.4-NN.module+el8.10.0` 빌드, `netavark-1.10.3` | `https://access.redhat.com/errata/RHSA-2024:2988`, `…/RHSA-2024:4246` 등(검색 결과) |

### 10.3 GPU·SELinux

| ID | 내용 | URL |
|---|---|---|
| G1 | NVIDIA Container Toolkit CDI 지원(최신 판: `nvidia-cdi-refresh`, 1.20.2 결함) | `https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/cdi-support.html` |
| G2 | 같은 문서 1.17.7 판(`/etc/cdi/nvidia.yaml`, 1.12.0, `cdi list` 출력) | `https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/1.17.7/cdi-support.html` |
| G3 | NVIDIA 설치 안내(RPM 패키지 이름 4개, 저장소 정의, 드라이버 전제) | `https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/install-guide.html` |
| G4 | container_selinux(8): `container_use_xserver_devices` | `https://manpages.opensuse.org/Tumbleweed/container-selinux/container_selinux.8.en.html` |
| G5 | Red Hat 버그 2214569: `container_use_devices` 가 NVIDIA 에서 `map` 을 막음(container-selinux 2.218.0 에서 수정) | `https://bugzilla.redhat.com/show_bug.cgi?id=2214569` |
| G6 | **[확인-2차]** rootless·CDI·`label=disable`·`no-cgroups` 에 관한 검색 요약(Fedora 토론, NVIDIA 이슈, Kata 이슈 등) | 검색 결과 |

### 10.4 기타

| ID | 내용 | URL |
|---|---|---|
| X1 | systemd NEWS(`systemd-analyze verify --generators` 도입 문구를 찾지 못함) | `https://raw.githubusercontent.com/systemd/systemd/main/NEWS` |
| X2 | 선행 참고자료 | [podman_공식문서_확인.md](podman_공식문서_확인.md) |
| X3 | 대상 문서 | [03_Podman_폐쇄망_배포설계.md](../03_Podman_폐쇄망_배포설계.md) |

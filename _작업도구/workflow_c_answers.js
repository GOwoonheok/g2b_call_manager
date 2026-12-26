export const meta = {
  name: 'pps-docs-answers-apply',
  description: '사용자 답변 5건(소스 인수 가능·6443 변경 가능·법제처 직접 조회·vLLM·추가 수집 허락)을 02_설계방향 문서군에 반영: 조사 3 → 작성 11 → 검토 4 → 교차 점검 2 → 교정',
  phases: [
    { title: '조사', detail: '참고자료 3건: Podman 4.9·Rocky 8·GPU / vLLM·법제처 공개 문서 / 인접 폐쇄망 교훈' },
    { title: '작성', detail: '문서 11건 병렬 수정·신설(파일별 소유권)' },
    { title: '검토', detail: '그룹별 검토·직접 수정(지시서 반영, 낡은 문구, ID·이름·숫자, 링크·Mermaid)' },
    { title: '교차 점검', detail: '문서 간 모순 사냥 2건(보고만)' },
    { title: '교정', detail: '교차 점검 결과를 파일별로 수정' },
  ],
}

const ROOT = 'C:/0_dev/03_업종DB관리'
const D1 = ROOT + '/01_소스분석'
const D2 = ROOT + '/02_설계방향'
const SP = 'C:/Users/whko3/AppData/Local/Temp/claude/s/162141990983/scratchpad'
const SPEC = SP + '/change_spec.md'
const BACKUP = SP + '/backup_pre_answers'
const TOOLS = SP + '/tools'
const REF1 = D2 + '/참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md'
const REF2 = D2 + '/참고자료/vLLM_법제처API_공개문서_확인.md'
const REF3 = D2 + '/참고자료/인접_폐쇄망_운영_교훈.md'
const ADJ = 'C:/0_dev/01_first-app/STT_manager'

// ---------------------------------------------------------------- 스키마
const RESEARCH_SCHEMA = {
  type: 'object',
  properties: {
    file: { type: 'string' },
    summary: { type: 'string' },
    webTools: { type: 'string', description: '웹 열람 도구를 썼는지: used / unavailable / partial' },
    confirmedFacts: { type: 'array', items: { type: 'string' } },
    unknowns: { type: 'array', items: { type: 'string' } },
    designImplications: {
      type: 'array',
      items: {
        type: 'object',
        properties: { doc: { type: 'string' }, section: { type: 'string' }, change: { type: 'string' } },
        required: ['doc', 'change'],
      },
    },
  },
  required: ['file', 'summary', 'confirmedFacts', 'unknowns', 'designImplications'],
}

const WRITER_SCHEMA = {
  type: 'object',
  properties: {
    file: { type: 'string' },
    summary: { type: 'string' },
    changedSections: { type: 'array', items: { type: 'string' } },
    newIdsUsed: { type: 'array', items: { type: 'string' } },
    staleLeft: { type: 'array', items: { type: 'string' } },
    conflicts: { type: 'array', items: { type: 'string' } },
    openQuestions: { type: 'array', items: { type: 'string' } },
    newCounts: { type: 'object', additionalProperties: { type: 'number' } },
    verification: { type: 'string' },
    docLines: { type: 'number' },
  },
  required: ['file', 'summary', 'changedSections', 'staleLeft', 'conflicts', 'verification'],
}

const REVIEW_SCHEMA = {
  type: 'object',
  properties: {
    group: { type: 'string' },
    filesChecked: { type: 'array', items: { type: 'string' } },
    checks: {
      type: 'array',
      items: { type: 'object', properties: { name: { type: 'string' }, result: { type: 'string' } }, required: ['name', 'result'] },
    },
    fixes: {
      type: 'array',
      items: { type: 'object', properties: { file: { type: 'string' }, what: { type: 'string' } }, required: ['file', 'what'] },
    },
    crossFileIssues: {
      type: 'array',
      items: {
        type: 'object',
        properties: { files: { type: 'array', items: { type: 'string' } }, issue: { type: 'string' }, suggestedFix: { type: 'string' } },
        required: ['files', 'issue'],
      },
    },
    remaining: { type: 'array', items: { type: 'string' } },
  },
  required: ['group', 'checks', 'fixes', 'crossFileIssues', 'remaining'],
}

const HUNT_SCHEMA = {
  type: 'object',
  properties: {
    scope: { type: 'string' },
    checked: { type: 'array', items: { type: 'string' } },
    issues: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          severity: { type: 'string', description: 'high / medium / low' },
          files: { type: 'array', items: { type: 'string' }, description: '고쳐야 할 파일 이름(예: 03_Podman_폐쇄망_배포설계.md)' },
          location: { type: 'string' },
          problem: { type: 'string' },
          suggestedFix: { type: 'string' },
        },
        required: ['severity', 'files', 'problem', 'suggestedFix'],
      },
    },
  },
  required: ['scope', 'checked', 'issues'],
}

const FIX_SCHEMA = {
  type: 'object',
  properties: {
    file: { type: 'string' },
    fixed: { type: 'array', items: { type: 'string' } },
    notFixed: { type: 'array', items: { type: 'string' } },
    verification: { type: 'string' },
  },
  required: ['file', 'fixed', 'notFixed'],
}

// ---------------------------------------------------------------- 조사
const R_COMMON = `
## 상황
- 사용자는 조달청 「업종 DB 관리 시스템」과 같은 서비스를 폐쇄망의 Podman 컨테이너(6443/tcp)로 구축하는 설계 문서군(${D2})을 만들고 있다. 오늘(2026-12-16) 사용자가 5개 질문에 답했다. 그 내용과 해석, 확인된 사실, 확인하지 못한 것은 지시서 ${SPEC} 의 1~2절에 있다. 먼저 그 1~3절을 읽는다.
- 너는 **조사 담당**이다. 설계 문서를 고치지 않는다. 결과를 참고자료 md 한 개로 쓰고, 구조화 출력으로 요약을 돌려준다. 다른 조사 담당 둘이 동시에 다른 참고자료를 쓰는 중이다.

## 규칙
- 대상 사이트에는 요청을 보내지 않는다. 공개 문서만 열람하고, 검색어·URL 에 이 프로젝트의 이름·주소·내부 정보를 넣지 않는다. 법제처 데이터 호출 주소(lawSearch.do·lawService.do)를 실제로 호출하지 않는다(가이드 페이지 열람만).
- 비밀·내부 IP·실제 호스트명·계정·실명·키·OC 값·인증서 내용을 문서나 보고에 옮기지 않는다. 필요하면 <내부-IP> 같은 자리표시자.
- 사실마다 출처(URL 또는 파일:줄)와 상태를 붙인다: [확인] = 이번 세션에 원문을 읽었다, [확인 필요] = 읽지 못했거나 기억에 의존한다. 웹 도구(WebSearch, WebFetch)가 바로 보이지 않으면 ToolSearch 로 찾아본다. 그래도 없으면 "웹 도구 없음" 을 문서에 적고, 기억으로 단정하지 말고 "확인할 목록"으로 남긴다. 버전별로 달라지는 것은 버전을 명시한다.
- md 는 UTF-8(BOM 없음), LF. 한 번의 도구 호출 본문은 20KB 이하: 처음 Write, 이어서 Bash 의 cat >> 파일 <<'EOF'. 문서 맨 위에 작성일(2026-12-16)·범위·읽는 법, 맨 끝에 "확인하지 못한 것" 절과 출처 목록을 둔다.
- 쓴 뒤 코드 펜스 짝, 링크 대상 존재(${TOOLS}/check_links.pl)를 확인한다.
`

const researchTasks = [
  {
    key: 'R1',
    label: 'research:podman49-rocky8-gpu',
    prompt: `${R_COMMON}
# 과제 R-1: Podman 4.9 · Rocky(RHEL) 8 · GPU(CDI) 호환성 확인
쓸 파일: ${REF1}
배경: 사용자의 인접 프로젝트 서버 기록이 Rocky Linux 8.10 + Podman 4.9.4(RHEL 빌드), rootful, sudo 금지, compose provider 없음이다(지시서 2.2). 이 프로젝트 서버가 같을 수 있어 설계(03 문서)는 rootless Quadlet(프로파일 Q)와 rootful systemd+podman run(프로파일 R) 둘을 준비한다. 03 문서 14절의 호환 매트릭스는 4.9 열이 대부분 [확인 필요]다.
할 일:
1. ${D2}/03_Podman_폐쇄망_배포설계.md 8절(8.3~8.8 유닛)과 4.2절(네트워크 유닛), 14절을 읽고, 유닛에서 쓰는 Quadlet 키 전체 목록을 만든다(Image, ContainerName, Network, PublishPort, Volume, Environment, EnvironmentFile, Secret, UserNS, User, Group, ReadOnly, DropCapability, NoNewPrivileges, SecurityLabelDisable, AddDevice, Tmpfs, Health*, Notify, Pull, LogDriver, PodmanArgs, Memory, PidsLimit, ShmSize, Timezone, Internal, Subnet, Gateway 등 실제로 쓰인 것 전부). ${D2}/참고자료/podman_공식문서_확인.md 도 읽는다(이미 확인된 것은 중복 조사하지 않는다).
2. 공식 문서·릴리스 노트로 **키별 도입 버전**을 확인해 표로 만든다: 키 / 도입 버전 / 4.9 에서 사용 가능(예·아니오·확인 불가) / 안 되면 대체 표기(예: PodmanArgs=--키). 근거 URL 은 docs.podman.io 의 버전별 podman-systemd.unit(5) 페이지와 GitHub 릴리스 노트.
3. RHEL 8 계열 특이점: cgroup v1 기본이라 rootless 자원 제한(Memory, PidsLimit, CPU)이 되는지, 네트워크 백엔드(netavark/CNI, aardvark-dns, 이름 해석)와 rootless 네트워킹(slirp4netns/pasta) 기본값, systemd 버전과 Quadlet(사용자 유닛·시스템 유닛) 가능 여부, RHEL 8.10 의 Quadlet 지원 상태, rootful Quadlet 경로(/etc/containers/systemd/), podman-system-generator 위치, loginctl enable-linger, 사용자 네임스페이스·subuid, SELinux 컨테이너 라벨·볼륨 :Z/:z.
4. GPU(NVIDIA) + Podman: NVIDIA Container Toolkit 의 CDI 사양 생성(nvidia-ctk cdi generate), --device nvidia.com/gpu=all 사용 조건(Podman 최소 버전), Quadlet AddDevice 로 CDI 이름이 되는지, SELinux 에서 GPU 컨테이너가 막힐 때의 설정(container_use_devices 불리언 또는 라벨 비활성), rootless 에서의 제약, 오프라인 설치(RPM 반입) 시 필요한 패키지 이름. 서버에서 **읽기 전용으로** 확인하는 명령 목록(nvidia-smi, nvidia-ctk cdi list, podman info 의 필드, getenforce, stat -fc %T /sys/fs/cgroup 등)을 [안전] 등급으로 만든다.
5. rootful 프로파일 R 을 위한 사실: systemd 서비스에서 podman run 을 감쌀 때의 권장 형태(Type=, KillMode, --cgroups=…, --rm, --replace, --sdnotify, podman generate systemd 의 상태(4.9 에서 deprecated 여부)), 재기동 정책(--restart)과 systemd 의 상호작용, 이미지 오프라인 적재(podman load), --pull=never.
산출: 위 표와 설명, "03 문서에 반영할 것" 표(절 번호 → 변경), "서버에서 한 줄씩 확인하는 읽기 전용 명령" 표.
`,
  },
  {
    key: 'R2',
    label: 'research:vllm-lawapi-public',
    prompt: `${R_COMMON}
# 과제 R-2: vLLM(OpenAI 호환 서버) 과 법제처 Open API 공개 문서 확인
쓸 파일: ${REF2}
배경: 사용자가 "법제처 API 는 폐쇄망 내부에서 이용 가능", "GPU·vLLM 이용 가능" 이라고 답했다. 설계(04, 03 문서)는 vLLM 을 OpenAI 호환 서버로 쓰는 어댑터와, 법제처를 직접 조회하는 LawGateway 를 둔다.
할 일 A — vLLM (공식 문서 docs.vllm.ai, GitHub 문서):
1. OpenAI 호환 서버: 제공 엔드포인트(/v1/models, /v1/chat/completions, /v1/completions, /health, /metrics 등), /v1/models 응답에 컨텍스트 길이(max_model_len)가 들어 있는지, 오류 응답 본문 형식(JSON 이 아닌 평문이 올 수 있는 경우).
2. 서버 실행 인자와 환경 변수: --model, --served-model-name, --max-model-len, --gpu-memory-utilization, --tensor-parallel-size, --api-key(또는 환경 변수), --host, --port, --dtype, --download-dir, --max-num-seqs 등 우리가 쓸 것. 오프라인 구동(HF_HUB_OFFLINE, TRANSFORMERS_OFFLINE 등), **사용 통계 전송 끄기**(환경 변수 이름), 모델 디렉터리 로컬 경로 사용법.
3. 출력 제어: JSON 출력 강제(response_format, 구조화 출력/guided decoding 의 현재 이름과 버전 차이), chat_template_kwargs, 추론형 모델의 reasoning 파서 옵션, stop 토큰·skip_special_tokens 같은 샘플링 인자, temperature=0 결정성 한계.
4. 컨테이너 실행: 공식 이미지 이름·태그 정책, 필요한 공유 메모리(--shm-size 또는 --ipc=host), GPU 노출 방식(Docker --gpus 대 CDI), Podman 에서 쓸 때의 주의, 모델 캐시 위치, 이미지 크기 대략.
5. GPU 메모리 사이징: 가중치 + KV 캐시 계산에 쓰는 공식 문서의 설명이 있으면 인용(04 문서 7.4절 계산식과 대조해 틀린 점이 있으면 알린다: ${D2}/04_데이터_AI파이프라인_설계.md 7.4).
할 일 B — 법제처 국가법령정보 공동활용 Open API (open.law.go.kr 가이드 페이지, 열람만):
1. 인증값 OC 의 의미와 발급·사용 신청 절차, **서버 IP/도메인 등록** 요구 여부, 호출 한도·약관·이용 조건, 지원 응답 형식(XML/JSON/HTML), **https 지원 여부**, 데이터 갱신 주기·지연. ${D1}/09_업무도메인_사업맥락.md 6절에 이미 정리된 것은 반복하지 말고 비어 있는 부분을 채운다.
2. 폐쇄망에서 호출할 때 설계에 영향이 있는 사항: 응답 크기, 페이지네이션, 첨부(HWP/PDF) 다운로드 경로(/LSW/flDownload.do 계열)의 호출 방식, 오류 코드·실패 응답 형식.
산출: 항목별 사실 표(출처·상태), "04·03·09 문서에 반영할 것" 표, 확인하지 못한 것.
`,
  },
  {
    key: 'R3',
    label: 'research:adjacent-closed-network',
    prompt: `${R_COMMON}
# 과제 R-3: 인접 프로젝트(평가 공정성)와 PPS_Flash 기록에서 얻는 폐쇄망 운영 교훈
쓸 파일: ${REF3}
배경: 사용자는 "법제처 API 는 현재 내부망에서 이용 가능 (기존 PPS_flash 기능 체크)" 라고 했다. PPS_flash 소스·문서는 이 PC 에 없고, 사용자의 다른 프로젝트 ${ADJ} 의 문서에 "기존 PPS_Flash(PPS AI Flash) 관련 포털"로 언급된다(지시서 2.1~2.2 가 지금까지 확인한 요약이다). 그 프로젝트는 같은 종류의 폐쇄망에 배포된다.
**읽기 전용**이다. 다음 위치를 훑어(Glob/Grep 으로 파일을 찾는다) 우리 설계에 도움이 되는 **일반화된 교훈**만 뽑는다. 실제 .env, certs/, 키 파일, 전사·개인정보 데이터는 열지 않는다. 내부 IP·호스트명·계정·실명·비밀은 옮기지 않는다.
- ${ADJ}/_project_평가공정성/_design/H_폐쇄망_서버환경_설계.md (반입·게이트·서버 지형·단일 컨테이너 포팅·점검 포인트), _design/J_LLM_다중모델_설계.md, _design/ 안의 질의문·점검 문서
- ${ADJ}/_project_평가공정성/app/deploy/ 의 README.md, 반입검증_런북.md, 반입보안검토_*.md, .env.example(자리표시자 파일만), fair.service(이미 읽음), scripts/ 파일 이름과 머리 주석
- ${ADJ}/_project_평가공정성/docs/ 의 SECURITY-GUIDE.md, 인증서갱신_절차서_*.md, 운영자런북_*.md, 설정값가이드_*.txt, 설치가이드_*.txt, 회사PC_검토반입_순서_*.md, 폐쇄망반영_현황과계획_*.md
- ${ADJ}/_project_평가공정성/_env/ 의 README.md, P1-P2_외부점검_*.md, 기본환경설정_*.txt, 개발착수전_점검표_*.txt
- LLM 연동 구현: ${ADJ}/_project_평가공정성/app/api/analysis/llm_layer.py, app/api/settings_store/store.py, app/api/routes/llm_settings.py, app/api/analysis/sizing.py, ${ADJ}/fairness-review/server/lib/llm.mjs, ${ADJ}/fairness-review/docs/closed-network-carryover.md
- PPS_Flash·법제처·범정부 LLM·vLLM 에 대한 모든 언급: grep -rniE 'pps[_ -]?flash|pps-ai-flash|법제처|범정부|clova|vllm' 로 모아 출처 파일만 정리(문장을 길게 옮기지 않는다).
정리할 것:
1. 환경 기록 요약(OS, Podman, 권한 모델, 접근제어·금지 명령 정책, 포트 지형, 인증서 공유, 반입 절차·검사 도구, 기동·롤백·반영 확인 방식, 로그·재기동 정책). 각 항목에 출처 파일 종류와 날짜, 신뢰도(직접 실측 / 근거 약함 / 정정됨)를 붙인다. 정정·반증된 기록(예: 도메인 정정, 근거가 흔들린 vLLM 주소)은 그 사실을 적는다.
2. 운영 제약과 사고 사례에서 나온 교훈(접근제어가 스크립트·특정 명령을 차단, 반복 시도 금지, 작업 결재, 판 지문·반영 확인 3줄, 옛 코드가 번들에 섞이는 경로 5가지와 관문, HSTS 금지 사유, 인증서 원본 :ro·라벨 변경 금지, 볼륨 :U, 비권한 USER·cap-drop, Trivy 로 반려된 사례 등) — 우리 설계가 같은 함정에 빠지지 않게 "교훈 → 우리 설계 반영 절" 표로.
3. LLM 연동 교훈: 연결 프로필 모델(어댑터), 연결 시험·신뢰 상태 진단(신뢰하는 CA 수·상대 인증서 발급자), 컨텍스트 길이 자동 조회, JSON 출력 실패 복구 순서, 추론형 모델의 토큰 예산·stop 토큰·특수 토큰, 비JSON 오류 본문, 결정성(temperature 0), 검증 게이트(원문 밖 인용·단정 문언·규약 밖 코드·대상 밖 화자를 버리고 폐기 건수를 결과에 싣는다), 불통이어도 죽지 않고 규칙층만으로 계속하며 사실을 고지하는 방식, 범정부 LLM 게이트웨이 사용 시 정부 CA 번들과 SSL_CERT_FILE 덮어쓰기/NODE_EXTRA_CA_CERTS 추가 차이, 사이드카 단방향 ACL.
4. 법제처 연계: 기록이 있는 것과 **없는 것**을 정확히 구분한다(예: 외부 호출 예외 두 건이라는 서술만 있고 호출 경로·인증 방식 기록은 없다). 이 PC 에서 알 수 없는 것을 사용자가 **서버에서 확인할 수 있는 체크리스트**로 바꾼다: PPS_flash 가 법제처를 어디로 어떻게 호출하는지(설정 파일에서 확인할 **키 이름**, 존재 여부만 기록 — 값은 적지 않는다), 허용 목록·프록시·CA, OC 소유, 호출 로그 위치. 읽기 전용 명령 [안전]/[확인] 등급.
5. 우리 설계에 반영할 항목 표(교훈 → 03/04/05/09/10 의 어느 절).
`,
  },
]

phase('조사')
log('조사 3건 시작: R-1 Podman4.9/Rocky8/GPU, R-2 vLLM/법제처 공개문서, R-3 인접 폐쇄망 교훈')
const research = await parallel(
  researchTasks.map(t => () => agent(t.prompt, { label: t.label, phase: '조사', schema: RESEARCH_SCHEMA, effort: 'high' }))
)
const researchOk = research.filter(Boolean)
log('조사 완료 ' + researchOk.length + '/3: ' + researchOk.map(r => r.file).join(' | '))

// ---------------------------------------------------------------- 작성
const W_COMMON = `
# 공통 지시 — 02_설계방향 문서군 2차 개정 작성자
사용자가 5개 질문에 답했다(소스 인수 가능 / 6443 사용 가능·변경 가능 / 법제처 API 폐쇄망 이용 가능 / GPU·vLLM 가능 / 추가 수집 허락). 그에 따라 폐쇄망 Podman(6443) 업종 DB 관리 시스템 설계 문서군을 고친다. 너는 그중 **하나의 소유 파일**을 맡는다(다른 작성자 10명이 동시에 다른 파일을 고친다).

## 먼저 읽을 것 (순서대로)
1. 지시서 ${SPEC} — **전부**. 이 지시서가 00 문서보다 우선한다. 1~3절이 결정, 4절이 파일별 지시, 5~8절이 규칙·검산·출력 형식이다.
2. 자기 소유 파일의 현재판(신규 문서는 없다). 큰 파일이므로 grep -n '^#' 로 목차를 보고 구간별로(offset/limit) 읽는다. 개정 전 원본은 ${BACKUP}/<파일명> 에 있어 비교할 수 있다.
3. 00 문서 ${D2}/00_설계_전제_결정사항.md (개정 중일 수 있다. 지시서와 다르면 지시서를 따른다).
4. 필요한 분석 문서(${D1}/…)와 다른 설계 문서의 해당 절(다른 작성자가 고치는 중이라 지시서와 다를 수 있다).
5. 조사 결과 참고자료(조사 단계가 만든 것): ${REF1} , ${REF2} , ${REF3}. 읽고 인용한다. 거기서 [확인 필요]인 것은 단정하지 않는다.

## 지킬 것
- 지시서 0절 하드 규칙 8개(대상 사이트 요청 금지, 비밀·내부 정보 금지, 소유 파일만 수정, 기존 내용 보존·국소 수정, 사실/추정 구분, 인접 프로젝트 읽기 전용, 도구는 Perl 등, 한국어)와 5절 공통 규칙, 6절 낡은 문구 grep, 7절 검산.
- 작업 순서: (1) 정합성에 필수인 변경(ID·ADR·이름·숫자·낡은 문구)을 먼저 끝낸다 (2) 새 절·보강 (3) 검산. 수정은 즉시 파일에 반영하고(Edit 국소 수정), 길면 나눠서 한다. 한 번의 도구 호출 본문은 20KB 이하. 큰 절을 통째로 바꾸기 전에 그 절의 원문을 읽었는지 확인한다.
- 폐쇄망·6443·Podman 이라는 문서의 정체성과 기존 표기 규칙([확정]/[가정]/[권고]/[관찰]/[추정]/[확인 필요] + 이번에 추가된 [인접 기록])을 유지한다.
- 문서 안의 약속(다른 문서의 절 번호)은 지시서 3.5 의 "새 절 번호(고정)" 를 따른다. 아직 없는 문서·절을 가리켜도 되지만, 이름·번호는 지시서와 정확히 같아야 한다.
- 자기 파일 밖을 고쳐야 한다고 판단되면 고치지 말고 conflicts 에 적는다.

## 최종 출력
지시서 8절 형식의 구조화 출력.
`

const writerTasks = [
  { key: 'core', files: '00_설계_전제_결정사항.md 와 00_README.md', label: 'write:00-core+readme',
    extra: `# 과제: core — 00 설계 전제 + README\n지시서 4.1 절. 두 파일을 모두 네가 소유한다. 00 문서를 먼저 끝내고(다른 작성자들이 참조한다) README 를 쓴다. 00 문서의 §5 ADR 표, §6 Q 표, §7 ID 표는 지시서 3.1~3.3 의 문구를 그대로 쓴다. README 의 줄 수 표기는 작업 끝에 wc -l 로 실제 값을 쓴다.` },
  { key: 'plan', files: '01_기획서_폐쇄망_Podman_6443.md', label: 'write:01-plan',
    extra: `# 과제: plan — 01 기획서\n지시서 4.2 절. §7 요구사항 표는 00 문서(지시서 3.3)와 같은 ID 집합(FR 44, NFR 25, CON 7)을 빠짐없이 상세화한다. §7.7 집계는 처음부터 다시 센다. KPI-14~16, S-09~S-11 만 추가한다. 문서 안 카운터(AT, RSK, S, KPI) 새 총수를 newCounts 에 적는다.` },
  { key: 'arch', files: '02_아키텍처_설계.md', label: 'write:02-arch',
    extra: `# 과제: arch — 02 아키텍처\n지시서 4.3 절. 도면(D-01~D-05, D-08)은 Mermaid 와 텍스트 그림이 있는 것은 둘 다 고친다. 새 테이블 3개(law_api_cache, external_call_log, integration_profile)를 D-08 ER 과 §7.2 설명표에 넣고, 속성은 지시서 3.5 에 맞춘다.` },
  { key: 'deploy', files: '03_Podman_폐쇄망_배포설계.md', label: 'write:03-deploy',
    extra: `# 과제: deploy — 03 Podman 배포설계\n지시서 4.4 절. 가장 큰 문서(약 2,800줄)다. 아래 순서로 나눠 처리하고 단계마다 저장한다: (a) 0.1·1절·낡은 문구 (b) 2절 점검·4절 네트워크·5.7 신설 (c) 6.5·7절 (d) 8절 유닛(형식 유지) (e) 9~12절 (f) 14절 매트릭스 + 17절 프로파일 R 신설 (g) 15·16절. 유닛 블록은 지금과 같은 형식(코드 펜스, 첫 줄 "# <이름>.container")을 유지한다 — 최종 출력의 changedSections 에 바꾼·신설한 유닛 파일명을 적는다(조정자가 Quadlet dry-run 을 돌린다). 유닛 파일에서 주석은 반드시 줄 맨 앞에 쓴다(줄 끝 주석은 값에 포함된다).` },
  { key: 'data', files: '04_데이터_AI파이프라인_설계.md', label: 'write:04-data',
    extra: `# 과제: data — 04 데이터·AI 파이프라인\n지시서 4.5 절. §3.3 은 "직접 조회(LawGateway) = 기본 경로"로 재작성하고 D-11 시퀀스를 넣는다. §7 은 vLLM 확정 + 연결 프로필 + 어댑터 견고성(조사 R-3, R-2 인용)으로 재작성하고 D-12 시퀀스를 넣는다. 목차(문서 맨 위 "목차")도 갱신한다.` },
  { key: 'sec', files: '05_보안_운영_설계.md', label: 'write:05-sec',
    extra: `# 과제: sec — 05 보안·운영\n지시서 4.6 절. §7.8 을 신설한다(외부 호출 통제와 신뢰 번들). 접근제어(PAM)·금지 명령 환경의 운영 절차는 R-3 를 인용한다. 잔여 위험 R-nn 은 기존 번호 뒤로 잇는다.` },
  { key: 'road', files: '06_개발방향_로드맵.md', label: 'write:06-roadmap',
    extra: `# 과제: road — 06 개발 방향·로드맵\n지시서 4.7 절. **이 문서가 일정·인력·WBS 머리 숫자의 소유자**다(지시서 3.6). S 열 WBS 를 아래에서부터 다시 계산해 머리 숫자(16주(14~20), 7 FTE(6~8), 85~125 인주)에 맞춘다. §7 로드맵은 지시서 3.7 의 S 단계를 기본으로 쓰고 종전 Phase 0~6 은 폴백 요약으로 보존한다. 간트(Mermaid gantt)도 S 기준으로 고치고 H/C 는 표로 보존한다.` },
  { key: 'clone', files: '07_클론_접근_점검.md', label: 'write:07-clone',
    extra: `# 과제: clone — 07 클론 접근 점검\n지시서 4.8 절. 숫자는 06 §8(지시서 3.6)을 인용한다. §4.7 을 신설한다(경로 S 보조 수집 계획: Q-16 허락 + 안전 규칙). 법률 자문이 아니라는 고지를 유지한다.` },
  { key: 'ui', files: '08_UI_핸드오프_스펙.md', label: 'write:08-ui',
    extra: `# 과제: ui — 08 UI 핸드오프\n지시서 4.9 절. 외부 연동 관리 화면은 §3.15 에 신설하고 기존 화면 스펙 형식(레이아웃·컴포넌트·상태·접근성·문구)을 따른다. 토큰 값은 새로 만들지 않고 기존 토큰을 쓴다.` },
  { key: 'link', files: '09_폐쇄망_연계_점검.md (신규)', label: 'write:09-link',
    extra: `# 과제: link — 09 폐쇄망 연계 점검 (신규 문서)\n지시서 4.10 절. 파일이 아직 없다. 제목은 "# 09. 폐쇄망 연계 점검 — 법제처 API · LLM(vLLM) · 인접 서비스(PPS_flash) · 호스트 환경". 다른 설계 문서와 같은 머리 인용문 형식(작성일·상태·00 문서 규약 따름·표기)을 쓴다. 초안(뼈대)을 먼저 저장하고 보강한다. D-14 도면(Mermaid + 텍스트 그림)을 넣는다. 점검 체크리스트는 읽기 전용 명령과 [안전]/[확인] 등급을 쓴다.` },
  { key: 'intake', files: '10_소스_인수_이식_계획.md (신규)', label: 'write:10-intake',
    extra: `# 과제: intake — 10 소스 인수·이식 계획 (신규 문서)\n지시서 4.11 절. 파일이 아직 없다. 제목은 "# 10. 소스 인수·이식 계획 (경로 S)". 관찰 사실(엔드포인트 26개, 쓰기 4개, 데이터 건수, 기술 스택 단서)은 ${D1}/ 문서에서 읽어 인용한다(특히 07, 10 문서). D-13 도면(Mermaid + 텍스트 그림)을 넣는다. 법률 자문이 아니라는 고지를 둔다. 초안(뼈대)을 먼저 저장하고 보강한다.` },
]

phase('작성')
log('작성 11건 시작(파일별 소유권)')
const writers = await parallel(
  writerTasks.map(t => () =>
    agent(`${W_COMMON}\n\n소유 파일: ${t.files}\n폴더: ${D2}\n\n${t.extra}\n`, { label: t.label, phase: '작성', schema: WRITER_SCHEMA })
      .then(r => ({ key: t.key, result: r }), e => ({ key: t.key, error: String(e && e.message || e) }))
  )
)
const writersOk = writers.filter(w => w && w.result)
const writersFailed = writers.filter(w => !w || !w.result).map(w => (w && w.key) || '?')
log('작성 완료 ' + writersOk.length + '/11' + (writersFailed.length ? ' · 실패: ' + writersFailed.join(',') : ''))
const writerConflicts = writersOk.map(w => ({ key: w.key, conflicts: w.result.conflicts, staleLeft: w.result.staleLeft, newCounts: w.result.newCounts }))

// ---------------------------------------------------------------- 검토
const REVIEW_COMMON = `
# 공통 지시 — 2차 개정 검토자
${D2}/ 의 문서군을 사용자 답변 5건에 맞게 개정하는 작업의 **검토** 단계다. 작성자 11명이 방금 끝냈다. 너는 아래 **자기 그룹 파일만** 고칠 수 있다(다른 그룹 파일은 읽기만 하고, 문제는 crossFileIssues 로 보고).
먼저 지시서 ${SPEC} 를 전부 읽는다(이 지시서가 기준이다). 개정 전 원본은 ${BACKUP}/<파일명> 에 있어 diff 로 무엇이 바뀌었는지 볼 수 있다(예: diff <(원본) <(현재) | head). 조사 참고자료: ${REF1} , ${REF2} , ${REF3}.
작성자들이 보고한 conflicts·staleLeft·newCounts: ${JSON.stringify(writerConflicts)}
도구는 perl, grep, awk, sed 뿐(Python·Node 없음). 검산 스크립트: ${TOOLS}/check_links.pl , ${TOOLS}/mermaid_lint.pl .
수정은 최소로, 의미를 바꾸지 말 것. 지시서(3절)와 다른 값은 지시서가 옳다. 지시서 자체가 틀렸다고 판단하면 고치지 말고 remaining 에 이유와 함께 적는다. 비밀·내부 IP·실명을 보고에 쓰지 않는다.

## 점검 항목
1. **지시서 반영 완전성**: 지시서 4절에서 이 파일에 요구한 변경이 모두 있는가(없으면 직접 채우되 분량은 필요한 만큼). 새 절 번호가 지시서 3.5 와 같은가.
2. **낡은 문구**: 지시서 6절의 grep 을 돌려 남은 것을 고친다(맞는 문맥이면 둔다).
3. **ID·이름·숫자**: FR/NFR/CON/Q/ADR/D ID 가 00 문서(지시서 3절)에 있는 것만인가, 합계(FR 44·NFR 25·CON 7=76), 머리 숫자(S 16주(14~20)/7 FTE/85~125 인주, H 24~30주·9.5 FTE·127~186 인주, C 28~36주), 컨테이너·네트워크·포트·설정 키·비밀 이름·테이블 이름(지시서 3.5)이 같은가.
4. **사실 대조**: 원본 관찰값(엔드포인트 26·쓰기 4, 업종 2,922(+삭제 774), 분류코드 43, 히스토리 2,297, 포함관계 이벤트 740 등)이 ${D1} 와 일치하는가. 인접 기록은 [인접 기록] 표기와 "미확인(Q-28)" 단서가 있는가. 확인하지 못한 기능·명령을 단정하지 않았는가.
5. **형식**: 링크(check_links.pl), 코드 펜스 짝, Mermaid(mermaid_lint.pl + 직접 읽기: 따옴표, end 금지, participant 표기), 표 열 수, 제목 번호, 목차, 빈 절, 오탈자.
6. **보안·프라이버시**: 비밀·키·내부 IP·실제 호스트·실명이 없는가(grep -nE '([0-9]{1,3}\\.){3}[0-9]{1,3}' 로 IP 후보를 보고 설계용 예시 대역·127.0.0.1 만 남기는지).
7. **정합**: 그룹 안의 문서끼리, 그리고 00 문서와 모순이 없는가. 그룹 밖 문서와의 모순은 crossFileIssues.
`

const reviewGroups = [
  { key: 'A', files: ['00_설계_전제_결정사항.md', '00_README.md', '01_기획서_폐쇄망_Podman_6443.md'],
    extra: `이 그룹의 고유 점검: 00 문서가 지시서 3절과 문자 그대로 일치하는지(ADR 표, Q 표, ID 표, 도면 표, 문서 지도), 01 §7 이 00 §7 의 모든 ID(FR 44·NFR 25·CON 7)를 빠짐없이·중복 없이 상세화하는지와 §7.7 집계 산술, 01 의 KPI·AT·RSK·S 카운터와 README 가 인용하는 총수가 같은지, README 의 줄 수·읽는 순서·요청 대조표.` },
  { key: 'B', files: ['02_아키텍처_설계.md', '03_Podman_폐쇄망_배포설계.md', '참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md'],
    extra: `이 그룹의 고유 점검: 03 의 유닛 블록(8절)이 지시서 3.5 의 이름·키·비밀과 맞는지, 03 §5.7 변경 지점 목록이 빠짐없는지, 03 §17 프로파일 R 이 Q 와 일관된지, 02 의 도면(D-01~D-05, D-08)이 새 구성(8081, pps-egress 기본, 신규 테이블 3개)과 맞는지, 02 ER 과 04(링크로 확인)의 테이블 정의가 같은지, 03 §14 매트릭스가 참고자료 R-1 결과와 일치하는지, 명령·키를 단정한 곳에 [확인 필요]가 붙었는지.` },
  { key: 'C', files: ['04_데이터_AI파이프라인_설계.md', '05_보안_운영_설계.md', '09_폐쇄망_연계_점검.md', '참고자료/vLLM_법제처API_공개문서_확인.md', '참고자료/인접_폐쇄망_운영_교훈.md'],
    extra: `이 그룹의 고유 점검: 04 §3.3 이 기본 경로로 재작성됐는지와 D-07(폴백)·D-11 의 일관, 04 §7 의 vLLM 설정이 참고자료 R-2 와 맞는지, 05 §7.8 의 외부 호출 통제가 NFR-S-09 와 03 의 방화벽·유닛과 맞는지, 09 의 체크리스트가 읽기 전용이고 비밀 값을 요구하지 않는지, 참고자료 R-3 에 내부 IP·호스트·계정·비밀이 없는지(있으면 지운다).` },
  { key: 'D', files: ['06_개발방향_로드맵.md', '07_클론_접근_점검.md', '08_UI_핸드오프_스펙.md', '10_소스_인수_이식_계획.md'],
    extra: `이 그룹의 고유 점검: 06 §8 WBS 합계가 머리 숫자 범위 안인지(산술 재계산)와 07·10·01 이 같은 숫자를 인용하는지, 06 §7 단계 이름·주차가 지시서 3.7 과 같은지, 간트(Mermaid gantt) 문법, 10 문서의 인수 완전성 대조표 수치가 ${D1} 와 같은지, 07 §4.7 의 안전 규칙(GET 전용, ≤60건, 간격≥2초, 쓰기 4개 금지)이 HANDOFF 규칙과 같은지, 08 외부 연동 관리 화면이 FR-A-05 와 05 의 감사·비밀 정책과 맞는지.` },
]

phase('검토')
log('검토 4그룹 시작')
const reviews = await parallel(
  reviewGroups.map(g => () =>
    agent(`${REVIEW_COMMON}\n# 너의 그룹: ${g.key}\n수정 가능한 파일(폴더 ${D2}/): ${g.files.join(' , ')}\n\n${g.extra}\n`, { label: 'review:' + g.key, phase: '검토', schema: REVIEW_SCHEMA, effort: 'high' })
  )
)
const reviewsOk = reviews.filter(Boolean)
log('검토 완료 ' + reviewsOk.length + '/4')

// ---------------------------------------------------------------- 교차 점검 (보고만)
const HUNT_COMMON = `
# 공통 지시 — 문서 간 모순 사냥 (보고만, 파일을 고치지 않는다)
${D2}/ 의 00~10 문서와 참고자료를 대상으로, **서로 다른 문서가 같은 사실을 다르게 적은 곳**과 지시서(${SPEC})와 다른 곳을 찾는다. 문서가 크므로(합계 약 1.5MB) 전부 읽지 말고 grep/awk 로 사실을 추출해 문서별로 비교하고, 의심 지점만 앞뒤를 읽는다. 개정 전 원본은 ${BACKUP}/ 에 있다. 도구는 perl, grep, awk, sed. 파일을 수정하지 않는다. 비밀·내부 IP·실명을 보고에 쓰지 않는다.
검토 단계가 방금 끝났으며 그 보고(이미 고친 것): ${JSON.stringify(reviewsOk.map(r => ({ group: r.group, fixes: r.fixes, crossFileIssues: r.crossFileIssues, remaining: r.remaining })))}
이미 고쳐진 것은 다시 보고하지 않는다. 각 이슈에 고쳐야 할 파일(들), 위치(절 번호 또는 줄), 문제, 제안 수정을 쓴다. severity: high=설계 모순·ID/숫자 불일치·잘못된 사실, medium=표현·참조 불일치, low=사소.
`

phase('교차 점검')
log('교차 점검 2건 시작')
const hunts = await parallel([
  () => agent(`${HUNT_COMMON}
# 범위 HA: 경로·일정·ID·ADR·Q·숫자·문서 지도
1. 기본 경로(S 잠정, G0 확정, H/C 폴백)가 모든 문서에서 같은 표현·같은 조건인가(01 §4.3·§10, 06 §2, 07 §1, 10 §0, 00 ADR-13, README).
2. 머리 숫자(S 16주(14~20)/7 FTE/85~125 인주, H 24~30주·9.5 FTE·127~186 인주, C 28~36주)가 01·06·07·10·README 에서 같은가. 종전 값(기준 24주 등)이 S 의 기본값처럼 남아 있지 않은가.
3. 요구사항 ID: 00 §7 의 ID 집합(FR 44, NFR 25, CON 7)과 01 §7 표가 같은가. 합계 서술, FR-J-06 우선순위(Must) 일관, NFR-S-09·NFR-O-07·CON-07 이 설계 문서에서 인용되는지. 모든 문서의 ID 가 00 에 있는지(grep -ohE 로 추출해 comm).
4. ADR(04·05·07·11 개정, 13~16 신설)과 Q(01·02·03·04·05·07·09·11·16 상태, 25~28 신설)의 표기가 문서마다 같은가.
5. 단계(Phase) 이름·주차(지시서 3.7)가 01 §10, 06 §7·§8, 10 에서 같은가. 게이트 G0~G6 정의가 같은가.
6. 문서 지도·링크: README·00 §10·각 문서의 "상세 문서 안내"가 09, 10, 참고자료 3개를 포함하는가. 줄 수 서술이 실제와 같은가.
7. 지시서 6절 낡은 문구가 전 문서에 남아 있는지(맥락 읽고 판정).
`, { label: 'hunt:HA-path-ids', phase: '교차 점검', schema: HUNT_SCHEMA, effort: 'high' }),
  () => agent(`${HUNT_COMMON}
# 범위 HB: 네트워크·포트·유닛·설정 키·테이블·도면·프로파일
1. pps-worker 8081(LawGateway), pps-egress 기본 연결, pps-web 은 egress 없음(ADR-16)이 00·02·03·04·05·09·10 에서 같은가. 네트워크 대역 예시, 방화벽 허용 목록 서술.
2. 설정 키 철자(LAW_API_*, LLM_*, PPS_PUBLIC_PORT, APP_*, LAW_GATEWAY_URL)와 비밀 이름(pps_law_oc, pps_llm_key), 신뢰 번들 경로가 문서·유닛 예시에서 같은가. 기본값(LAW_API_MODE=hybrid 등)이 같은가.
3. 테이블 이름(law_api_cache, external_call_log, integration_profile)·감사 이벤트 이름이 02(ER)·04·05·08 에서 같은가.
4. 도면: D-01~D-14 가 00 §8 의 위치와 실제 위치가 같은가. Mermaid 와 텍스트 그림(D-01, D-03)이 서로 같은 구성인가. 06 gantt 문법.
5. 프로파일 Q/R: 03 §17 과 00·05·09·06 의 서술이 같은가(계정, 유닛 위치, 6443 변경 시 차이). 03 §5.7 변경 지점이 05·06·08·01 에서 인용되는 방식과 같은가.
6. vLLM·GPU: 03 §8.8 유닛, 04 §7, 09 §4, 참고자료 R-2 의 설정(포트 8000, 모델 마운트, 오프라인·통계 끄기 환경 변수, CDI)이 같은가.
7. 인접 기록 사실(Rocky 8.10·Podman 4.9.4·rootful·sudo 금지·점유 포트 등)이 문서마다 [인접 기록] 표기와 "미확인(Q-28)" 단서를 갖는가, 내부 IP·실제 호스트·키가 새어 들어가지 않았는가(grep).
8. 4.9/5.x/6.x 키 지원 서술이 03 §14 와 참고자료 R-1 과 모순되지 않는가.
`, { label: 'hunt:HB-network-units', phase: '교차 점검', schema: HUNT_SCHEMA, effort: 'high' }),
])
const huntsOk = hunts.filter(Boolean)
const allIssues = []
for (const h of huntsOk) for (const i of (h.issues || [])) allIssues.push(i)
for (const r of reviewsOk) for (const i of (r.crossFileIssues || [])) allIssues.push({ severity: 'medium', files: (i.files || []).map(f => f.split('/').pop()), location: '(검토 보고)', problem: i.issue, suggestedFix: i.suggestedFix || '' })
log('교차 점검 완료: 이슈 ' + allIssues.length + '건 (high ' + allIssues.filter(i => i.severity === 'high').length + ')')

// ---------------------------------------------------------------- 교정 (파일별)
const byFile = {}
for (const i of allIssues) {
  for (const f of (i.files || [])) {
    const name = String(f).split('/').pop()
    if (!/\.md$/.test(name)) continue
    ;(byFile[name] = byFile[name] || []).push(i)
  }
}
const fixTargets = Object.keys(byFile)
log('교정 대상 파일 ' + fixTargets.length + '개: ' + fixTargets.join(', '))

phase('교정')
const fixes = fixTargets.length
  ? await parallel(
      fixTargets.map(name => () =>
        agent(`# 교정 — ${name}\n지시서 ${SPEC} 를 먼저 읽는다(기준). 아래는 교차 점검·검토가 이 파일에서 고치라고 보고한 이슈다. 각 이슈를 파일(${D2}/${name} 또는 ${D2}/참고자료/${name})에서 직접 확인한 뒤, 맞으면 최소로 고치고, 이미 고쳐졌거나 틀린 보고면 notFixed 에 이유와 함께 적는다. **이 파일만** 고친다. 수정 후 ${TOOLS}/check_links.pl, ${TOOLS}/mermaid_lint.pl 과 코드 펜스 짝을 확인한다. 비밀·내부 IP 를 쓰지 않는다.\n이슈 목록:\n${JSON.stringify(byFile[name], null, 1)}\n`, { label: 'fix:' + name, phase: '교정', schema: FIX_SCHEMA, effort: 'high' })
      )
    )
  : []

return {
  research: researchOk.map(r => ({ file: r.file, summary: r.summary, webTools: r.webTools, unknowns: r.unknowns, designImplications: r.designImplications })),
  writers: writers.map(w => (w && w.result) ? { key: w.key, file: w.result.file, summary: w.result.summary, changedSections: w.result.changedSections, newIdsUsed: w.result.newIdsUsed, staleLeft: w.result.staleLeft, conflicts: w.result.conflicts, openQuestions: w.result.openQuestions, newCounts: w.result.newCounts, verification: w.result.verification, docLines: w.result.docLines } : { key: (w && w.key) || '?', error: (w && w.error) || 'no result' }),
  reviews: reviewsOk,
  hunts: huntsOk,
  fixes: fixes.filter(Boolean),
}

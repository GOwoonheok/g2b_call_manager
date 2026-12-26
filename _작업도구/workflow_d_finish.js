export const meta = {
  name: 'pps-docs-finish',
  description: '2차 개정 마무리: 01 기획서·02 아키텍처 작성 + 이미 쓴 문서 8건 정합 교정 → 검토 4 → 교차 점검 2 → 교정 (실패 시 3회 재시도)',
  phases: [
    { title: '작성·정합', detail: '01·02 작성 2건 + 정합 교정 8건(파일별 소유)' },
    { title: '검토', detail: '그룹별 검토·직접 수정(부록 결정 D-01~D-14 포함)' },
    { title: '교차 점검', detail: '문서 간 모순 사냥 2건(보고만)' },
    { title: '교정', detail: '교차 점검 결과를 파일별로 수정' },
  ],
}

const ROOT = 'C:/0_dev/03_업종DB관리'
const D1 = ROOT + '/01_소스분석'
const D2 = ROOT + '/02_설계방향'
const WK = ROOT + '/_작업도구'
const SPEC = WK + '/change_spec.md'
const ADD = WK + '/change_spec_addendum.md'
const BACKUP = WK + '/backup_pre_answers'
const TOOLS = WK + '/tools'
const REF1 = D2 + '/참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md'
const REF2 = D2 + '/참고자료/vLLM_법제처API_공개문서_확인.md'
const REF3 = D2 + '/참고자료/인접_폐쇄망_운영_교훈.md'

// ---------------------------------------------------------------- 스키마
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

// ---------------------------------------------------------------- 도우미
const cut = (s, n) => { const t = String(s == null ? '' : s); return t.length > n ? t.slice(0, n) + '…' : t }

const RETRY_NOTE = n => '\n\n# 재시도 안내 (시도 ' + n + ')\n이전 시도가 중간에 끊겼다(네트워크 오류·시간 초과·사용량 제한). 파일은 일부만 고쳐졌을 수 있다. **처음부터 다시 하지 말고** 현재 파일을 읽어 이미 적용된 것을 확인한 뒤(개정 전 백업과 diff, grep) 남은 것만 이어서 한다. 같은 절·표 행을 두 번 넣지 않는다.\n'

async function run(prompt, opts, tries) {
  const max = tries || 3
  let last = ''
  for (let i = 1; i <= max; i++) {
    try {
      const r = await agent(i === 1 ? prompt : prompt + RETRY_NOTE(i), opts)
      if (r) return { ok: true, result: r, attempts: i }
      last = '결과 없음(null)'
    } catch (e) {
      last = String((e && e.message) || e)
    }
    log('[' + opts.label + '] 시도 ' + i + '/' + max + ' 실패: ' + cut(last, 140))
  }
  return { ok: false, error: last }
}

// ---------------------------------------------------------------- 작성·정합
const W_COMMON = `
# 공통 지시 — 설계 문서 작성자 (2차 개정 마무리)
사용자가 5개 질문에 답했고(소스 인수 가능 / 6443 사용 가능·변경 가능 / 법제처 API 폐쇄망 이용 가능 / GPU·vLLM 가능 / 추가 수집 허락), 폐쇄망 Podman(6443) 업종 DB 관리 시스템 설계 문서군(${D2})을 그에 맞게 고치고 있다. 다른 문서 9개는 이미 개정됐고, **네가 맡은 파일 하나만 개정되지 않은 원본이다**(이전 작성자가 두 번 실패했다). 이번에는 반드시 끝낸다. 지금 다른 에이전트 8명이 이미 쓴 다른 문서를 정합 교정하는 중이므로 **다른 파일은 읽기만 한다.**

## 먼저 읽을 것 (순서대로)
1. 지시서 ${SPEC} — 전부. 0절 하드 규칙, 3절 결정, 4절 파일별 지시, 5~8절 규칙·검산·출력 형식이 들어 있다.
2. 지시서 부록 ${ADD} — 전부. 지시서와 다르면 부록이 우선한다. 특히 2절 결정 D-01~D-14, 3절의 네 파일 절, 5절 작업 방식.
3. 자기 소유 파일의 현재판. 큰 파일이므로 grep -n '^#' 로 목차를 보고 구간별(offset/limit)로 읽는다. 개정 전 원본은 ${BACKUP}/<파일명> 이다.
4. 00 문서 ${D2}/00_설계_전제_결정사항.md (개정 완료, 정본).
5. 필요한 절만: 부록 4절이 가리키는 다른 문서의 절, 분석 문서 ${D1}/ 아래, 참고자료 ${REF1} , ${REF2} , ${REF3}.

## 지킬 것
- 지시서 0절 하드 규칙 8개(대상 사이트 요청 금지, 비밀·내부 정보 금지, 소유 파일만 수정, 기존 내용 보존·국소 수정, 사실/추정 구분, 인접 프로젝트 읽기 전용, 도구는 Perl 등, 한국어)와 5절 공통 규칙, 6절 낡은 문구 grep, 7절 검산. 도구 위치는 ${TOOLS}/ 이다(지시서의 임시 폴더 경로 대신).
- 작업 순서: (1) 정합에 필수인 변경(ID·ADR·이름·숫자·낡은 문구)을 먼저 끝낸다 (2) 새 절·보강 (3) 검산. **수정은 즉시 파일에 반영하고(Edit 국소 수정), 한 번의 도구 호출 본문은 12KB 이하로 나눠서 한다.** Write 로 문서 전체를 다시 쓰지 않는다. 큰 절을 바꾸기 전에 그 절의 원문을 읽는다.
- 폐쇄망·6443·Podman 이라는 문서의 정체성과 표기 규칙([확정]/[가정]/[권고]/[관찰]/[추정]/[확인 필요]/[인접 기록])을 유지한다.
- 이미 개정된 다른 문서가 정본이다. 숫자·ID·이름·절 번호는 그 문서에서 읽어 옮긴다(상상하지 않는다).
- 자기 파일 밖을 고쳐야 한다고 판단되면 고치지 말고 conflicts 에 적는다.
- 끝내기 전에 perl ${TOOLS}/dup_check.pl ${D2} 로 자기 파일의 같은 절 번호 중복이 없는지, check_links.pl·mermaid_lint.pl·코드 펜스 짝을 확인한다.

## 최종 출력
지시서 8절 형식의 구조화 출력.
`

const writerTasks = [
  { key: 'plan', file: '01_기획서_폐쇄망_Podman_6443.md', label: 'write:01-plan',
    extra: '# 과제: plan — 01 기획서\n지시서 4.2 절과 부록 3.9 절을 전부 수행한다. 파일은 개정 전 원본이다(2차 개정 0%). 부록 3.9 의 순서(a)~(m)를 따르고, 절 하나를 끝낼 때마다 저장한다. §7 요구사항은 00 §7 과 같은 ID 집합(FR 44, NFR 25, CON 7 = 76)을 빠짐없이 상세화한다. 새 카운터(AT, RSK, S, KPI 총수)는 newCounts 에 적는다.' },
  { key: 'arch', file: '02_아키텍처_설계.md', label: 'write:02-arch',
    extra: '# 과제: arch — 02 아키텍처\n지시서 4.3 절과 부록 3.10 절을 전부 수행한다. 파일은 개정 전 원본이다(2차 개정 0%). 부록 3.10 의 순서 (a)~(l)을 따르고, 절 하나를 끝낼 때마다 저장한다. 도면 D-01~D-05, D-08 은 Mermaid 와 텍스트 그림이 있는 것은 둘 다 고친다. 새 테이블 3개와 열은 부록 D-11 과 04 §4.1·§4.2, 05 §13.1 의 이름을 그대로 쓴다.' },
]

const ALIGN_COMMON = `
# 정합 교정 — 2차 개정 마무리
폐쇄망 Podman(6443) 업종 DB 관리 시스템 설계 문서군(${D2})이 사용자 답변 5건에 맞춰 개정됐다. 이 파일은 이미 개정됐다. 이번 일은 **다른 문서와 어긋난 곳을 정리하는 것**이다. 다른 에이전트 9명이 동시에 다른 파일을 고치므로 **자기 파일만** 고친다.

## 순서
1. 지시서 ${SPEC} 에서 0절(하드 규칙)과 5절(공통 규칙)을 읽는다.
2. 부록 ${ADD} 의 0~2절(상황, 정본, 결정 D-01~D-14)과 3절의 **자기 파일 절**을 읽고, 그 절의 작업 목록을 모두 수행한다.
3. 각 항목을 먼저 파일에서 확인한다(grep -n 으로 위치를 찾아 앞뒤만 읽는다. 파일이 크다). 이미 반영돼 있으면 fixed 에 "이미 반영됨: …" 으로 적는다. 다른 파일에서 고쳐야 할 것은 notFixed 에 파일·절과 함께 적는다.

## 규칙
- 의미를 바꾸는 큰 개정이 아니라, 부록의 결정을 이 문서에 맞게 반영하는 **최소 수정**이다. Edit 로 국소 수정하고 한 번의 도구 호출 본문은 12KB 이하.
- 다른 문서가 정본인 값(숫자, ID, 절 번호, 이름)은 그 문서에서 읽어 옮긴다.
- 수정 뒤 ${TOOLS}/check_links.pl <이 파일>, ${TOOLS}/mermaid_lint.pl <이 파일>, 코드 펜스 짝, ${TOOLS}/dup_check.pl ${D2} 의 이 파일 항목을 확인한다. 비밀·내부 IP 를 쓰지 않는다. 대상 사이트에 요청하지 않는다. 도구는 perl, grep, awk, sed 뿐이다.
`

const alignFiles = [
  '00_설계_전제_결정사항.md',
  '03_Podman_폐쇄망_배포설계.md',
  '04_데이터_AI파이프라인_설계.md',
  '05_보안_운영_설계.md',
  '06_개발방향_로드맵.md',
  '07_클론_접근_점검.md',
  '09_폐쇄망_연계_점검.md',
  '10_소스_인수_이식_계획.md',
]
const shortName = n => n.replace(/\.md$/, '').replace(/^(\d+)_.*/, '$1')

// 실행 모드(args): { mode: 'all' | 'align' | 'review', files: ['03','04'], writers: false, phase1Brief: [...] }
//  all    = 작성(01·02) + 정합 교정 + 검토 + 교차 점검 + 교정
//  align  = 정합 교정만(files 로 대상 지정) 하고 끝낸다
//  review = 작성·정합을 건너뛰고 검토부터(phase1Brief 는 args 로 받는다)
const A = (typeof args === 'object' && args) ? args : {}
const MODE = A.mode || 'all'
const alignList = A.files ? alignFiles.filter(n => A.files.some(k => n.startsWith(k))) : alignFiles
const writerList = (MODE === 'all' && A.writers !== false) ? writerTasks : []

let phase1 = []
if (MODE !== 'review') {
phase('작성·정합')
log('작성 ' + writerList.length + '건 + 정합 교정 ' + alignList.length + '건 시작 (모드 ' + MODE + ')')
phase1 = await parallel([
  ...writerList.map(t => () =>
    run(W_COMMON + '\n소유 파일: ' + t.file + '\n폴더: ' + D2 + '\n\n' + t.extra + '\n',
        { label: t.label, phase: '작성·정합', schema: WRITER_SCHEMA, effort: 'high' })
      .then(r => ({ kind: 'write', key: t.key, file: t.file, ...r }))),
  ...alignList.map(name => () =>
    run(ALIGN_COMMON + '\n# 자기 파일: ' + name + ' (폴더 ' + D2 + '/). 부록 3절에서 이 파일의 절을 찾는다.\n',
        { label: 'align:' + shortName(name), phase: '작성·정합', schema: FIX_SCHEMA, effort: 'high' })
      .then(r => ({ kind: 'align', key: name, file: name, ...r }))),
])
}
const p1ok = phase1.filter(x => x && x.ok)
const p1fail = phase1.filter(x => !x || !x.ok).map(x => (x && x.key) || '?')
if (MODE !== 'review') log('작성·정합 완료 ' + p1ok.length + '/' + phase1.length + (p1fail.length ? ' · 실패: ' + p1fail.join(',') : ''))

if (MODE === 'align') {
  return { mode: MODE, phase1: phase1.map(x => x ? { kind: x.kind, key: x.key, ok: x.ok, attempts: x.attempts, error: x.error, result: x.result } : { error: 'null' }) }
}

const phase1Brief = MODE === 'review' ? (A.phase1Brief || []) : phase1.filter(Boolean).map(x => {
  if (!x.ok) return { kind: x.kind, key: x.key, failed: cut(x.error, 160) }
  const r = x.result
  return x.kind === 'write'
    ? { kind: 'write', key: x.key, summary: cut(r.summary, 300), conflicts: (r.conflicts || []).map(c => cut(c, 260)), staleLeft: (r.staleLeft || []).map(c => cut(c, 160)), newCounts: r.newCounts }
    : { kind: 'align', key: x.key, fixed: (r.fixed || []).length, notFixed: (r.notFixed || []).map(c => cut(c, 260)) }
})

// ---------------------------------------------------------------- 검토
const REVIEW_COMMON = `
# 공통 지시 — 2차 개정 검토자
${D2}/ 의 문서군을 사용자 답변 5건에 맞게 개정하는 작업의 **검토** 단계다. 이 단계는 지난 워크플로에서 한 번도 실행되지 못했다(검토자가 네트워크 오류로 실패). 방금 01·02 작성과 8개 문서의 정합 교정이 끝났다. 너는 아래 **자기 그룹 파일만** 고칠 수 있다(다른 그룹 파일은 읽기만 하고, 문제는 crossFileIssues 로 보고).
먼저 지시서 ${SPEC} 의 0절·3절·5절·6절을 읽고, 부록 ${ADD} 를 전부 읽는다(부록이 우선). 개정 전 원본은 ${BACKUP}/<파일명> 에 있어 diff 로 무엇이 바뀌었는지 볼 수 있다. 조사 참고자료: ${REF1} , ${REF2} , ${REF3}.
작성·정합 단계 보고(작성자 충돌, 정합 교정자가 못 고친 것): ${JSON.stringify(phase1Brief)}
도구는 perl, grep, awk, sed 뿐(Python·Node 없음). 검산 스크립트: ${TOOLS}/check_links.pl , ${TOOLS}/mermaid_lint.pl , ${TOOLS}/dup_check.pl , ${TOOLS}/final_check.pl .
수정은 최소로, 의미를 바꾸지 말 것. 지시서(3절)·부록과 다른 값은 지시서·부록이 옳다. 비밀·내부 IP·실명을 보고에 쓰지 않는다. 파일은 크다: 전부 읽지 말고 grep 으로 위치를 찾아 앞뒤만 읽는다. 수정은 Edit 로 국소적으로, 도구 호출 본문 12KB 이하.

## 점검 항목
1. **지시서 반영 완전성**: 지시서 4절에서 이 파일에 요구한 변경이 모두 있는가(없으면 직접 채우되 분량은 필요한 만큼). 새 절 번호가 지시서 3.5·부록 1절과 같은가.
2. **낡은 문구**: 지시서 6절의 grep 을 돌려 남은 것을 고친다(맞는 문맥이면 둔다).
3. **ID·이름·숫자**: FR/NFR/CON/Q/ADR/D ID 가 00 문서에 있는 것만인가, 합계(FR 44·NFR 25·CON 7=76), 머리 숫자(S 16주(14~20)/7 FTE/85~125 인주, H 24~30주·9.5 FTE·127~186 인주, C 28~36주), 컨테이너·네트워크·포트·설정 키·비밀 이름·테이블 이름이 같은가.
4. **사실 대조**: 원본 관찰값(엔드포인트 26·쓰기 4, 업종 2,922(+삭제 774), 분류코드 43, 히스토리 2,297, 포함관계 이벤트 740 등)이 ${D1} 와 일치하는가. 인접 기록은 [인접 기록] 표기와 "미확인(Q-28)" 단서가 있는가. 확인하지 못한 기능·명령을 단정하지 않았는가.
5. **형식**: 링크(check_links.pl), 코드 펜스 짝, Mermaid(mermaid_lint.pl + 직접 읽기: 따옴표, end 금지, participant 표기), 표 열 수, 제목 번호, 목차, 빈 절, 오탈자, **중복**(dup_check.pl: 같은 절 번호가 있으면 두 번 들어간 것이다).
6. **보안·프라이버시**: 비밀·키·내부 IP·실제 호스트·실명이 없는가(grep -nE '([0-9]{1,3}\\.){3}[0-9]{1,3}' 로 IP 후보를 보고 설계용 예시 대역·127.0.0.1 만 남기는지).
7. **정합**: 그룹 안의 문서끼리, 그리고 00 문서와 모순이 없는가. 그룹 밖 문서와의 모순은 crossFileIssues.
8. **부록 결정 D-01~D-14 반영**: grep 으로 확인한다. 예: 줄임말 헬스 경로(/healthz, /readyz)가 pps-web 맥락에 남았는지, pps_llm_api_key 잔존, LAW_API_DAILY_CAP·MAX_BYTES·CONCURRENCY 의 취급, 외부 주소로 curl·openssl s_client·ping 을 직접 치라는 서술, '폐기된 건수', 위험 번호 인용 규칙, 게이트 번호 구분.
`

const reviewGroups = [
  { key: 'A', files: ['00_설계_전제_결정사항.md', '00_README.md', '01_기획서_폐쇄망_Podman_6443.md'],
    extra: '이 그룹의 고유 점검: 00 문서가 지시서 3절과 문자 그대로 일치하는지(ADR 표, Q 표, ID 표, 도면 표, 문서 지도), 01 §7 이 00 §7 의 모든 ID(FR 44·NFR 25·CON 7)를 빠짐없이·중복 없이 상세화하는지와 §7.7 집계 산술, 01 의 KPI·AT·RSK·S 카운터와 README 가 인용하는 총수가 같은지, 01 §10 단계표가 06 §7 과 같은 이름·주차·게이트인지, 01 의 숫자(16주·7 FTE·85~125 인주)가 06 §8 과 같은지. README 의 줄 수·읽는 순서·요청 대조표는 모든 작업이 끝난 뒤 조정자가 다시 센다(여기서는 구조와 인용만 본다).' },
  { key: 'B', files: ['02_아키텍처_설계.md', '03_Podman_폐쇄망_배포설계.md', '참고자료/호환성_Podman4.9_Rocky8_GPU_확인.md'],
    extra: '이 그룹의 고유 점검: 02 의 도면(D-01~D-05, D-08)이 새 구성(8081, pps-egress 기본, 신규 테이블 3개)과 Mermaid·텍스트 그림 모두에서 맞는지, 02 ER 과 04(링크로 확인)·05 §13.1 의 테이블·열 정의가 같은지, 02 §9.6 F 목록·§8 인터페이스·§10 비기능이 부록 D-01·D-02 와 맞는지, 02 의 ADR 인용과 추적표, 03 의 유닛 블록(8절)이 지시서 3.5 의 이름·키·비밀과 맞는지, 03 §5.7 변경 지점 목록, 03 §17 프로파일 R 이 Q 와 일관된지, 03 §14 매트릭스가 참고자료 R-1 결과와 일치하는지, 명령·키를 단정한 곳에 [확인 필요]가 붙었는지.' },
  { key: 'C', files: ['04_데이터_AI파이프라인_설계.md', '05_보안_운영_설계.md', '09_폐쇄망_연계_점검.md', '참고자료/vLLM_법제처API_공개문서_확인.md', '참고자료/인접_폐쇄망_운영_교훈.md'],
    extra: '이 그룹의 고유 점검: 04 §3.3 이 기본 경로로 재작성됐는지와 D-07(폴백)·D-11 의 일관, 04 §9.9 신설이 10 §7 과 맞는지, 04 §7 의 vLLM 설정이 참고자료 R-2 와 맞는지, 05 §7.8 의 외부 호출 통제가 NFR-S-09 와 03 의 방화벽·유닛과 맞는지, 05 와 04 의 호출 기록·연결 시험·오류 분류가 부록 D-05 로 일치하는지, 09 의 체크리스트가 읽기 전용이고 비밀 값·직접 접속 명령을 요구하지 않는지, 참고자료 R-3 에 내부 IP·호스트·계정·비밀이 없는지(있으면 지운다).' },
  { key: 'D', files: ['06_개발방향_로드맵.md', '07_클론_접근_점검.md', '08_UI_핸드오프_스펙.md', '10_소스_인수_이식_계획.md'],
    extra: '이 그룹의 고유 점검: 06 §8 WBS 합계가 머리 숫자 범위 안인지(산술 재계산)와 07·10·01 이 같은 숫자를 인용하는지, 06 §7 단계 이름·주차가 지시서 3.7 과 같은지, 간트(Mermaid gantt) 문법, 10 문서의 인수 완전성 대조표 수치가 ' + D1 + ' 와 같은지, 07 §4.7 의 안전 규칙(GET 전용, 60건 이하, 간격 2초 이상, 쓰기 4개 금지)이 HANDOFF 규칙과 같은지, 07 의 DIFF-10~15 와 10 §8.3 의 인용, 08 외부 연동 관리 화면이 FR-A-05 와 04·05 의 상태 이름·감사·비밀 정책과 맞는지(부록 D-05·D-06·D-10).' },
]

phase('검토')
log('검토 4그룹 시작')
const reviews = await parallel(
  reviewGroups.map(g => () =>
    run(REVIEW_COMMON + '\n# 너의 그룹: ' + g.key + '\n수정 가능한 파일(폴더 ' + D2 + '/): ' + g.files.join(' , ') + '\n\n' + g.extra + '\n',
        { label: 'review:' + g.key, phase: '검토', schema: REVIEW_SCHEMA, effort: 'high' }))
)
const reviewsOk = reviews.filter(r => r && r.ok).map(r => r.result)
log('검토 완료 ' + reviewsOk.length + '/4')

// ---------------------------------------------------------------- 교차 점검 (보고만)
const HUNT_COMMON = `
# 공통 지시 — 문서 간 모순 사냥 (보고만, 파일을 고치지 않는다)
${D2}/ 의 00~10 문서와 참고자료를 대상으로, **서로 다른 문서가 같은 사실을 다르게 적은 곳**과 지시서(${SPEC})·부록(${ADD})과 다른 곳을 찾는다. 먼저 부록 0~2절을 읽는다. 문서가 크므로(합계 약 2.5MB) 전부 읽지 말고 grep/awk 로 사실을 추출해 문서별로 비교하고, 의심 지점만 앞뒤를 읽는다. 개정 전 원본은 ${BACKUP}/ 에 있다. 도구는 perl, grep, awk, sed 이고 ${TOOLS}/ 의 스크립트를 쓸 수 있다. 파일을 수정하지 않는다. 비밀·내부 IP·실명을 보고에 쓰지 않는다.
검토 단계가 방금 끝났으며 그 보고(이미 고친 것): ${JSON.stringify(reviewsOk.map(r => ({ group: r.group, fixes: (r.fixes || []).map(f => ({ file: f.file, what: cut(f.what, 140) })), crossFileIssues: (r.crossFileIssues || []).map(i => ({ files: i.files, issue: cut(i.issue, 220) })), remaining: (r.remaining || []).map(x => cut(x, 200)) })))}
이미 고쳐진 것은 다시 보고하지 않는다. 각 이슈에 고쳐야 할 파일(들), 위치(절 번호 또는 줄), 문제, 제안 수정을 쓴다. severity: high=설계 모순·ID/숫자 불일치·잘못된 사실, medium=표현·참조 불일치, low=사소.
`

phase('교차 점검')
log('교차 점검 2건 시작')
const hunts = await parallel([
  () => run(HUNT_COMMON + `
# 범위 HA: 경로·일정·ID·ADR·Q·숫자·문서 지도
1. 01·02 가 개정됐는가(개정 전 백업과 cmp). 개정됐다면 머리 개정줄, 경로 S 잠정 기본, 숫자(S 16주(14~20)/7 FTE/85~125 인주, H 24~30주·9.5 FTE·127~186 인주, C 28~36주), 단계표(06 §7 과 같은 이름·주차·게이트)가 00·06·07·10·README 와 같은가. 종전 값이 S 의 기본값처럼 남아 있지 않은가.
2. 요구사항 ID: 00 §7 의 ID 집합(FR 44, NFR 25, CON 7)과 01 §7 표가 같은가. 합계 서술, FR-J-06 우선순위(Must) 일관, NFR-S-09·NFR-O-07·CON-07 이 설계 문서에서 인용되는지. 모든 문서의 ID 가 00 에 있는지(grep -ohE 로 추출해 comm).
3. ADR(04·05·07·11 개정, 13~16 신설)과 Q(01·02·03·04·05·07·09·11·16 상태, 25~28 신설)의 표기가 문서마다 같은가.
4. 게이트 G0~G6 정의가 같은가. 05 §7.2·07 §4.4 의 다른 목록에 구분 주석이 있는가(부록 D-08). 위험 번호 인용 규칙(부록 D-07)이 01·06·10 에서 지켜지는가.
5. 문서 지도·링크: README·00 §10·각 문서의 "상세 문서 안내"가 09, 10, 참고자료 3개를 포함하는가. (README 줄 수는 조정자가 마지막에 다시 센다: 보고하지 않는다.)
6. 지시서 6절 낡은 문구가 전 문서에 남아 있는지(맥락 읽고 판정).
7. 부록 결정 D-01~D-14 가 문서마다 같게 반영됐는가(grep 으로 확인).
`, { label: 'hunt:HA-path-ids', phase: '교차 점검', schema: HUNT_SCHEMA, effort: 'high' }),
  () => run(HUNT_COMMON + `
# 범위 HB: 네트워크·포트·유닛·설정 키·테이블·도면·프로파일
1. pps-worker 8081(LawGateway), pps-egress 기본 연결, pps-web 은 egress 없음(ADR-16)이 00·01·02·03·04·05·09·10 에서 같은가. 네트워크 대역 예시, 방화벽 허용 목록 서술.
2. 설정 키 철자(LAW_API_*, LLM_*, PPS_PUBLIC_PORT, PPS_PUBLIC_BASE_URL, APP_CONTEXT_PATH, LAW_GATEWAY_URL)와 비밀 이름(pps_law_oc, pps_llm_key), 신뢰 번들 경로가 문서·유닛 예시에서 같은가. 기본값이 같은가. 세 키(LAW_API_DAILY_CAP, LAW_API_MAX_BYTES, LAW_API_CONCURRENCY)가 00·03·04·05·06·09 에서 같은 이름·같은 값인가.
3. 테이블 이름(law_api_cache, external_call_log, integration_profile)과 열, 감사 이벤트 이름이 02(ER, §7.3 권한)·04·05·08 에서 같은가. 02 가 05 §13.1 의 반영 요청(audit_log 열, batch_job 종류, F 목록)을 반영했는가.
4. 도면: D-01~D-14 가 00 §8 의 위치와 실제 위치가 같은가. Mermaid 와 텍스트 그림(D-01, D-03)이 서로 같은 구성인가. 06 gantt 문법.
5. 프로파일 Q/R: 03 §17 과 00·02·05·09·06 의 서술이 같은가(계정, 유닛 위치, 6443 변경 시 차이). 03 §5.7 변경 지점이 05·06·08·01·02 에서 인용되는 방식과 같은가.
6. 헬스: pps-web 의 HealthCmd·준비 점검·반영 확인 세 줄이 02·03·05·06·09 에서 부록 D-01·D-02 와 같은가.
7. vLLM·GPU: 03 §8.8 유닛, 04 §7, 09 §4, 참고자료 R-2 의 설정(포트 8000, 모델 마운트, 오프라인·통계 끄기 환경 변수, CDI)이 같은가.
8. 인접 기록 사실(Rocky 8.10·Podman 4.9.4·rootful·sudo 금지·점유 포트 등)이 문서마다 [인접 기록] 표기와 "미확인(Q-28)" 단서를 갖는가, 내부 IP·실제 호스트·키가 새어 들어가지 않았는가(grep).
9. 4.9/5.x/6.x 키 지원 서술이 03 §14 와 참고자료 R-1 과 모순되지 않는가.
`, { label: 'hunt:HB-network-units', phase: '교차 점검', schema: HUNT_SCHEMA, effort: 'high' }),
])
const huntsOk = hunts.filter(h => h && h.ok).map(h => h.result)
const allIssues = []
for (const h of huntsOk) for (const i of (h.issues || [])) allIssues.push(i)
for (const r of reviewsOk) for (const i of (r.crossFileIssues || [])) allIssues.push({ severity: 'medium', files: (i.files || []).map(f => String(f).split('/').pop()), location: '(검토 보고)', problem: i.issue, suggestedFix: i.suggestedFix || '' })
log('교차 점검 완료 ' + huntsOk.length + '/2: 이슈 ' + allIssues.length + '건 (high ' + allIssues.filter(i => i.severity === 'high').length + ')')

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
        run('# 교정 — ' + name + '\n지시서 ' + SPEC + ' 의 0절·5절과 부록 ' + ADD + ' 의 0~2절을 먼저 읽는다(기준). 아래는 교차 점검·검토가 이 파일에서 고치라고 보고한 이슈다. 각 이슈를 파일(' + D2 + '/' + name + ' 또는 ' + D2 + '/참고자료/' + name + ')에서 직접 확인한 뒤, 맞으면 최소로 고치고, 이미 고쳐졌거나 틀린 보고면 notFixed 에 이유와 함께 적는다. **이 파일만** 고친다. 파일이 크므로 grep 으로 위치를 찾아 앞뒤만 읽고, 수정은 Edit 로 국소적으로(도구 호출 본문 12KB 이하) 한다. 수정 후 ' + TOOLS + '/check_links.pl, ' + TOOLS + '/mermaid_lint.pl, ' + TOOLS + '/dup_check.pl 과 코드 펜스 짝을 확인한다. 비밀·내부 IP 를 쓰지 않는다.\n이슈 목록:\n' + JSON.stringify(byFile[name], null, 1) + '\n',
            { label: 'fix:' + shortName(name), phase: '교정', schema: FIX_SCHEMA, effort: 'high' })
      )
    )
  : []

const pack = x => x ? (x.ok ? { attempts: x.attempts, result: x.result } : { error: x.error }) : { error: 'null' }
return {
  phase1: phase1.map(x => x ? { kind: x.kind, key: x.key, ...pack(x) } : { error: 'null' }),
  reviews: reviews.map((x, i) => ({ group: reviewGroups[i].key, ...pack(x) })),
  hunts: hunts.map((x, i) => ({ which: i === 0 ? 'HA' : 'HB', ...pack(x) })),
  fixTargets,
  fixes: fixes.map((x, i) => ({ file: fixTargets[i], ...pack(x) })),
}

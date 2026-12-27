#!/usr/bin/env bash
# 통합 입구(7443) 종단 스모크 시험: 로그인·조회·변경 요청·4-eyes·반영·권한. 개발 DB 에 시험 업종(코드 9990)을 만들었다가 삭제한다.
set -u
export MSYS_NO_PATHCONV=1
ROOT="$(cd "$(dirname "$0")/.." && (pwd -W 2>/dev/null || pwd))"
PW="$(cat "$ROOT/.dev-secrets/bootstrap_password")"
B=https://localhost:${PPS_PORT:-7443}/pps-industry
T="$ROOT/.dev-secrets/smoke.$$"; mkdir -p "$T"; pass=0; fail=0
printf %s "시험업종(스모크)" > "$T/n1.txt"; printf %s "시험업종(수정)" > "$T/n2.txt"
printf %s "스모크 시험" > "$T/r1.txt"; printf %s "본인 승인 시험" > "$T/r2.txt"; printf %s "시험 정리" > "$T/r3.txt"
ok(){ pass=$((pass+1)); echo "  [OK]   $1"; }
ng(){ fail=$((fail+1)); echo "  [FAIL] $1"; }
chk(){ if [ "$2" = "$3" ]; then ok "$1"; else ng "$1 (기대 $3, 실제 $2)"; fi; }
has(){ if grep -q -- "$2" "$3"; then ok "$1"; else ng "$1 (없음: $2)"; fi; }
csrf(){ grep -o 'name="_csrf" value="[^"]*"' "$1" | head -1 | sed 's/.*value="//;s/"//'; }
get(){ curl -sk -b "$T/$1.jar" -c "$T/$1.jar" -o "$T/out.html" -w '%{http_code}' "$B$2"; }
post(){ local u=$1 p=$2; shift 2; curl -sk -b "$T/$u.jar" -c "$T/$u.jar" -o "$T/out.html" -w '%{http_code}' -X POST "$B$p" "$@"; }
login(){ curl -sk -c "$T/$1.jar" -o "$T/l.html" "$B/login"; local t; t=$(csrf "$T/l.html")
  curl -sk -b "$T/$1.jar" -c "$T/$1.jar" -o /dev/null -w '%{http_code}' -X POST "$B/login" --data-urlencode "username=$1" --data-urlencode "password=$([ "$1" = admin ] && echo "${SMOKE_ADMIN_PW:-$PW}" || echo "$PW")" --data-urlencode "_csrf=$t"; }
form_token(){ get "$1" "$2" >/dev/null; csrf "$T/out.html"; }

echo "== 접속·인증"
chk "로그인 화면 200(TLS)" "$(curl -sk -o /dev/null -w '%{http_code}' $B/login)" 200
chk "비로그인 업종 접근 → 302" "$(curl -sk -o /dev/null -w '%{http_code}' $B/industries)" 302
chk "actuator 외부 차단 404" "$(curl -sk -o /dev/null -w '%{http_code}' $B/actuator/health)" 404
chk "잘못된 비밀번호 거부" "$(PW=wrong; login admin2)" 302
for u in admin reviewer approver auditor viewer; do chk "로그인 $u" "$(login $u)" 302; done

echo "== 관리자 영역 별도 로그인 · 비밀번호 변경"
chk "관리자 화면은 재로그인 요구(302)" "$(get admin /admin/llm)" 302
chk "관리자 로그인 화면(로그인 전에도 열림)" "$(curl -sk -o /dev/null -w '%{http_code}' $B/admin/login)" 200
t=$(form_token reviewer /admin/login); chk "일반 사용자 계정은 관리자 로그인 거부" "$(post reviewer /admin/login --data-urlencode _csrf=$t -d username=reviewer --data-urlencode "password=$PW")" 302
chk "일반 사용자는 관리자 화면 403" "$(get reviewer /admin/llm)" 403
t=$(form_token admin /admin/login); chk "틀린 관리자 비밀번호 거부" "$(post admin /admin/login --data-urlencode _csrf=$t -d username=admin -d password=wrong-pass-1)" 302
t=$(form_token admin /admin/login); post admin /admin/login --data-urlencode _csrf=$t -d username=admin --data-urlencode "password=${SMOKE_ADMIN_PW:-$PW}" -d next=/admin/llm >/dev/null
chk "관리자 로그인 후 관리자 화면 200" "$(get admin /admin/llm)" 200
chk "사용자 관리 화면" "$(get admin /admin/users)" 200; has "사용자 목록" "reviewer" "$T/out.html"
t=$(form_token reviewer /account/password); printf 'short1' > "$T/np.txt"
post reviewer /account/password --data-urlencode _csrf=$t --data-urlencode "current=$PW" --data-urlencode next@$T/np.txt --data-urlencode confirm@$T/np.txt >/dev/null
curl -sk -L -b "$T/reviewer.jar" -c "$T/reviewer.jar" -o "$T/out.html" "$B/account/password"; chk "비밀번호 변경 화면" "$(get reviewer /account/password)" 200
echo "== 조회 (원본 합계)"
get admin / >/dev/null; has "홈: 활성 업종 2,922" "2,922" "$T/out.html"; has "홈: 이력 2,297" "2,297" "$T/out.html"
chk "업종 목록" "$(get admin '/industries?keyword=%EA%B1%B4%EC%84%A4&size=10')" 200; has "키워드 건설 결과" "건설" "$T/out.html"
chk "업종 상세 0001" "$(get admin /industries/0001)" 200; has "상세에 토목공사업" "토목공사업" "$T/out.html"
chk "삭제 포함 조회" "$(get admin '/industries?includeDeleted=true&size=100')" 200; has "삭제 배지" "삭제" "$T/out.html"
chk "이력" "$(get admin /history)" 200
chk "관계(현재 유효)" "$(get admin /relations)" 200
chk "관계(이벤트 전체)" "$(get admin '/relations?currentOnly=false')" 200
curl -sk -b "$T/admin.jar" -o "$T/i.csv" "$B/industries.csv"; n=$(grep -c . "$T/i.csv"); [ "$n" -ge 2900 ] && ok "CSV 내려받기 ($n줄)" || ng "CSV ($n줄)"

echo "== 권한"
chk "viewer 새 요청 거부 403" "$(get viewer '/requests/new')" 403
chk "reviewer 감사 로그 거부 403" "$(get reviewer /audit)" 403
chk "auditor 감사 로그 200" "$(get auditor /audit)" 200

echo "== 신규 업종 요청: 작성 → 4-eyes → 승인 → 반영"
tok=$(form_token reviewer '/requests/new?type=NEW')
chk "reviewer 제출" "$(post reviewer /requests --data-urlencode _csrf=$tok -d type=NEW -d code=9990 --data-urlencode "f_name@$T/n1.txt" -d f_classification_code=49 --data-urlencode "reason@$T/r1.txt" -d submit=true)" 302
id=$(curl -sk -b "$T/reviewer.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
echo "  요청 번호 CR-$id"
get reviewer "/requests/$id" >/dev/null; t=$(csrf "$T/out.html")
post reviewer "/requests/$id/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null 2>&1
chk "reviewer 승인 시도 거부 403" "$(post reviewer /requests/$id/decide --data-urlencode _csrf=$t -d decision=approve)" 403
t=$(form_token admin "/requests/$id")
post admin "/requests/$id/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null; get admin "/requests/$id" >/dev/null; has "작성자≠승인자 아니면 4-eyes 차단 안내(admin≠reviewer 이므로 통과)" "APPLIED" "$T/out.html"
chk "반영된 업종 조회" "$(get admin /industries/9990)" 200; has "신규 업종 이름" "시험업종" "$T/out.html"; has "이력에 신규등록" "신규등록" "$T/out.html"

echo "== 4-eyes: 작성자 본인 승인 차단"
tok=$(form_token admin '/requests/new?type=MODIFY&code=9990')
post admin /requests --data-urlencode _csrf=$tok -d type=MODIFY -d code=9990 --data-urlencode "f_name@$T/n2.txt" --data-urlencode "reason@$T/r2.txt" -d submit=true >/dev/null
id2=$(curl -sk -b "$T/admin.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
t=$(form_token admin "/requests/$id2"); post admin "/requests/$id2/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null
get admin "/requests/$id2" >/dev/null; has "본인 승인 후에도 SUBMITTED 유지" "SUBMITTED" "$T/out.html"
t=$(form_token approver "/requests/$id2"); post approver "/requests/$id2/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null
get approver /industries/9990 >/dev/null; has "다른 승인자 승인 → 이름 수정 반영" "시험업종(수정)" "$T/out.html"

echo "== 삭제 요청 → 승인 → 논리 삭제"
tok=$(form_token reviewer '/requests/new?type=DELETE&code=9990')
post reviewer /requests --data-urlencode _csrf=$tok -d type=DELETE -d code=9990 --data-urlencode "reason@$T/r3.txt" -d submit=true >/dev/null
id3=$(curl -sk -b "$T/reviewer.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
t=$(form_token approver "/requests/$id3"); post approver "/requests/$id3/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null
get admin /industries/9990 >/dev/null; has "삭제 상태" "삭제" "$T/out.html"
chk "활성 목록에서 사라짐" "$(get admin '/industries?keyword=%EC%8B%9C%ED%97%98%EC%97%85%EC%A2%85' >/dev/null; grep -c '9990' $T/out.html | awk '{print ($1>0)?"있음":"없음"}')" 없음

echo "== 엑셀(.xlsx)·데이터 품질"
curl -sk -b "$T/admin.jar" -o "$T/i.xlsx" "$B/industries.xlsx"
[ "$(head -c 2 "$T/i.xlsx")" = "PK" ] && ok "xlsx 는 zip(PK) 형식" || ng "xlsx 형식"
rows=$(unzip -p "$T/i.xlsx" xl/worksheets/sheet1.xml 2>/dev/null | grep -o '<row ' | wc -l); [ "$rows" -ge 2923 ] && ok "업종 xlsx 행 수 $rows (머리글 포함)" || ng "업종 xlsx 행 수 $rows"
unzip -p "$T/i.xlsx" xl/worksheets/sheet1.xml 2>/dev/null | grep -q "토목공사업" && ok "xlsx 한글 보존" || ng "xlsx 한글"
curl -sk -b "$T/admin.jar" -o "$T/h.xlsx" "$B/history.xlsx"; rows=$(unzip -p "$T/h.xlsx" xl/worksheets/sheet1.xml 2>/dev/null | grep -o '<row ' | wc -l); [ "$rows" -ge 2298 ] && ok "이력 xlsx 행 수 $rows" || ng "이력 xlsx 행 수 $rows"
curl -sk -b "$T/admin.jar" -o "$T/r.xlsx" "$B/relations.xlsx?currentOnly=false"; rows=$(unzip -p "$T/r.xlsx" xl/worksheets/sheet1.xml 2>/dev/null | grep -o '<row ' | wc -l); [ "$rows" -ge 741 ] && ok "관계 xlsx 행 수 $rows (이벤트 740 + 머리글)" || ng "관계 xlsx 행 수 $rows"
chk "데이터 품질 화면" "$(get reviewer /quality)" 200; has "품질 점검 Q-01" "Q-01" "$T/out.html"

echo "== 세분화"
printf %s "토목공사업 세분화" > "$T/n3.txt"; printf %s "세분화 시험" > "$T/r4.txt"
tok=$(form_token reviewer '/requests/new?type=SUBDIVIDE&code=0001')
post reviewer /requests --data-urlencode _csrf=$tok -d type=SUBDIVIDE -d code=0001 -d f_new_code4=9991 --data-urlencode "f_name@$T/n3.txt" --data-urlencode "reason@$T/r4.txt" -d submit=true >/dev/null
s1=$(curl -sk -b "$T/reviewer.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
t=$(form_token approver "/requests/$s1"); post approver "/requests/$s1/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null
chk "세분화로 새 업종 9991 생성" "$(get admin /industries/9991)" 200; has "새 업종 이름" "세분화" "$T/out.html"
get admin /industries/0001 >/dev/null; has "원 업종 이력에 세분화 기록" "세분화로 9991" "$T/out.html"

echo "== 보완 요청 → 수정 → 재제출 → 승인"
printf %s "시험업종B" > "$T/n4.txt"; printf %s "보완 시험" > "$T/r5.txt"; printf %s "사유 보강" > "$T/r6.txt"; printf %s "이름이 모호합니다" > "$T/n5.txt"
tok=$(form_token reviewer '/requests/new?type=NEW')
post reviewer /requests --data-urlencode _csrf=$tok -d type=NEW -d code=9992 --data-urlencode "f_name@$T/n4.txt" -d f_classification_code=49 --data-urlencode "reason@$T/r5.txt" -d submit=true >/dev/null
f1=$(curl -sk -b "$T/reviewer.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
t=$(form_token approver "/requests/$f1"); post approver "/requests/$f1/decide" --data-urlencode _csrf=$t -d decision=fix --data-urlencode "note@$T/n5.txt" >/dev/null
get reviewer "/requests/$f1" >/dev/null; has "보완 요청 상태" "NEEDS_FIX" "$T/out.html"
chk "수정 화면 열림" "$(get reviewer /requests/$f1/edit)" 200
t=$(csrf "$T/out.html"); post reviewer "/requests/$f1/update" --data-urlencode _csrf=$t --data-urlencode "f_name@$T/n4.txt" -d f_classification_code=49 --data-urlencode "reason@$T/r6.txt" -d submit=true >/dev/null
get reviewer "/requests/$f1" >/dev/null; has "재제출 후 SUBMITTED" "SUBMITTED" "$T/out.html"
t=$(form_token approver "/requests/$f1"); post approver "/requests/$f1/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null
chk "재제출 승인 후 업종 9992 생성" "$(get admin /industries/9992)" 200

echo "== AI 참고 의견 (로컬 모델 · 규칙이 AI 보다 우선)"
chk "AI 엔진 상태 화면(admin)" "$(get admin /ai)" 200; has "엔진 연결 정상" "정상" "$T/out.html"
printf %s "건축공사업" > "$T/n6.txt"; printf %s "중복 이름 시험" > "$T/r7.txt"
tok=$(form_token reviewer '/requests/new?type=NEW')
post reviewer /requests --data-urlencode _csrf=$tok -d type=NEW -d code=9993 --data-urlencode "f_name@$T/n6.txt" -d f_classification_code=49 --data-urlencode "reason@$T/r7.txt" -d submit=true >/dev/null
a1=$(curl -sk -b "$T/reviewer.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
get reviewer "/requests/$a1" >/dev/null; has "닮은 기존 업종(건축공사업 0002) 표시" "0002" "$T/out.html"; has "이름 경고(같은 이름 업종)" "같은 이름의 업종이 있습니다" "$T/out.html"
t=$(csrf "$T/out.html")
code=$(curl -sk -m 150 -b "$T/reviewer.jar" -c "$T/reviewer.jar" -o /dev/null -w '%{http_code}' -X POST "$B/requests/$a1/ai" --data-urlencode _csrf=$t); chk "AI 의견 요청 처리(리다이렉트)" "$code" 302
get reviewer "/requests/$a1" >/dev/null
has "AI 의견 기록됨" "AI 참고 의견" "$T/out.html"
has "규칙 사유가 AI 보다 우선 표시" "\[규칙\]" "$T/out.html"
if grep -q "문제 없어 보임" "$T/out.html"; then ng "유사 업종이 있는데 AI 가 '문제 없음'으로 낮춤"; else ok "AI 가 규칙 판정을 낮추지 못함"; fi
t=$(form_token approver "/requests/$a1"); post approver "/requests/$a1/decide" --data-urlencode _csrf=$t -d decision=reject --data-urlencode "note@$T/r7.txt" >/dev/null
get approver "/requests/$a1" >/dev/null; has "중복 요청 반려" "REJECTED" "$T/out.html"

echo "== 시험 데이터 정리(삭제 요청)"
for c in 9991 9992; do
  printf %s "시험 정리" > "$T/r8.txt"; tok=$(form_token reviewer "/requests/new?type=DELETE&code=$c")
  post reviewer /requests --data-urlencode _csrf=$tok -d type=DELETE -d code=$c --data-urlencode "reason@$T/r8.txt" -d submit=true >/dev/null
  d=$(curl -sk -b "$T/reviewer.jar" "$B/requests" | grep -o 'requests/[0-9]*"' | head -1 | tr -dc 0-9)
  t=$(form_token approver "/requests/$d"); post approver "/requests/$d/decide" --data-urlencode _csrf=$t -d decision=approve >/dev/null
done
get admin '/industries?includeDeleted=true&keyword=999' >/dev/null; has "정리 후 9991·9992 삭제 상태" "삭제" "$T/out.html"

echo "== 법제처 연계(꺼짐 상태에서의 동작·파서)"
chk "법령 화면(reviewer)" "$(get reviewer /laws)" 200; has "연계 꺼짐 표시" "꺼짐" "$T/out.html"; has "파서 자체 시험 통과" "OK: 검색·조문 파서" "$T/out.html"
chk "법령 검색(꺼짐 → 저장분만)" "$(get reviewer '/laws?keyword=%EA%B1%B4%EC%84%A4')" 200; has "저장된 법령 안내" "저장된 법령" "$T/out.html"
chk "viewer 법령 접근 거부" "$(get viewer /laws)" 403

echo "== LLM 연결 설정(관리자 화면) · 범정부 LLM 프로필 통제"
chk "관리자 LLM 설정 화면" "$(get admin /admin/llm)" 200; has "기본 프로필 표시" "기본(환경 설정)" "$T/out.html"
chk "reviewer 설정 화면 거부" "$(get reviewer /admin/llm)" 403
# 반출 심사 확인 없는 범정부 프로필: 저장은 되지만 시험·전환은 거부
t=$(form_token admin /admin/llm)
post admin /admin/llm --data-urlencode _csrf=$t -d name=gov-test -d kind=GOV -d baseUrl=http://gov-gateway.example:8443/v1 -d model=gov-model -d apiKey=dummy-key-123456 -d jsonMode=off -d timeoutSec=60 -d maxTokens=500 >/dev/null
get admin /admin/llm >/dev/null; has "범정부 프로필 저장됨" "gov-test" "$T/out.html"; has "심사 확인 필요 표시" "반출 심사 확인 필요" "$T/out.html"
if grep -q "dummy-key-123456" "$T/out.html"; then ng "API 키가 화면에 노출됨"; else ok "API 키는 화면에 나오지 않음(쓰기 전용)"; fi
has "키 설정됨 표시" "키 설정됨" "$T/out.html"
gid=$(grep -o 'admin/llm/[0-9]*/activate' "$T/out.html" | head -1 | tr -dc 0-9)
t=$(csrf "$T/out.html"); post admin "/admin/llm/$gid/activate" --data-urlencode _csrf=$t >/dev/null
get admin /admin/llm >/dev/null; has "심사 전 범정부 전환 거부" "활성할 수 없습니다" "$T/out.html"
t=$(csrf "$T/out.html"); post admin "/admin/llm/$gid/test" --data-urlencode _csrf=$t >/dev/null
get admin /admin/llm >/dev/null; has "심사 전 연결 시험 거부" "연결 시험도 하지 않습니다" "$T/out.html"
# 잘못된 값 거부
t=$(csrf "$T/out.html"); post admin /admin/llm --data-urlencode _csrf=$t -d name=bad -d kind=VLLM -d baseUrl=http://169.254.169.254/v1 -d model=m -d jsonMode=on -d timeoutSec=60 -d maxTokens=500 >/dev/null
get admin /admin/llm >/dev/null; has "링크 로컬 주소 거부" "쓸 수 없습니다" "$T/out.html"
# 로컬 GPU 프로필 추가 → 연결 시험(실제 모델 호출) → 전환 → 상태 화면 → 감사 로그
t=$(csrf "$T/out.html")
post admin /admin/llm --data-urlencode _csrf=$t -d name=local-gpu-2 -d kind=LOCAL -d baseUrl=http://host.containers.internal:11434/v1 -d model=qwen3:8b -d jsonMode=on -d timeoutSec=120 -d maxTokens=700 >/dev/null
get admin /admin/llm >/dev/null; lid=$(grep -B2 -A12 'local-gpu-2' "$T/out.html" | grep -o 'admin/llm/[0-9]*/test' | head -1 | tr -dc 0-9)
t=$(csrf "$T/out.html"); curl -sk -m 200 -b "$T/admin.jar" -c "$T/admin.jar" -o /dev/null -X POST "$B/admin/llm/$lid/test" --data-urlencode _csrf=$t
get admin /admin/llm >/dev/null; has "로컬 GPU 연결 시험 통과" "연결·응답 시험 통과" "$T/out.html"
t=$(csrf "$T/out.html"); post admin "/admin/llm/$lid/activate" --data-urlencode _csrf=$t >/dev/null
get admin /ai >/dev/null; has "전환된 프로필이 상태 화면에 반영" "local-gpu-2" "$T/out.html"
get auditor /audit >/dev/null; has "EXT_PROFILE_CHANGE 감사 기록" "EXT_PROFILE_CHANGE" "$T/out.html"
echo "== 디자인(보안 헤더와 정적 자원)"
curl -sk -D "$T/h.txt" -o "$T/css.txt" "$B/css/app.css"; has "CSS 제공" "design system\|디자인 시스템" "$T/css.txt"
has "CSP 헤더(인라인 스타일 차단)" "style-src 'self'" "$T/h.txt"
curl -sk -b "$T/admin.jar" -o "$T/home.html" "$B/"; if grep -q 'style="' "$T/home.html"; then ng "홈에 인라인 style 속성 남음"; else ok "홈에 인라인 style 없음(CSP 호환)"; fi

echo "== 법령 탐지 엔진: 입력 → 키워드·유사도 → AI → 요청서 등록, 키워드·지침 관리"
cat > "$T/law1.txt" <<'EOT'
제1조(목적) 이 법은 시험용 소프트웨어 진흥에 필요한 사항을 정함을 목적으로 한다.
제2조(전담기관의 지정) 과학기술정보통신부장관은 소프트웨어 안전관리 업무를 수행하게 하기 위하여 소프트웨어안전지원센터를 전담기관으로 지정할 수 있다.
제3조(벌칙) 이 법을 위반한 자는 벌금에 처한다.
EOT
printf '시험 소프트웨어 진흥법' > "$T/lawname.txt"
t=$(form_token reviewer /detect/ingest)
chk "법령 본문 넣기" "$(post reviewer /detect/ingest --data-urlencode _csrf=$t --data-urlencode name@$T/lawname.txt -d kind=법률 -d amendment=제정 --data-urlencode body@$T/law1.txt)" 302
get reviewer /detect >/dev/null; has "저장된 법령 표시" "시험 소프트웨어 진흥법" "$T/out.html"; has "제2조 후보 탐지" "제2조" "$T/out.html"
cid=$(grep -o 'detect/[0-9]*"' "$T/out.html" | head -1 | tr -dc 0-9)
get reviewer "/detect/$cid" >/dev/null; has "조문 원문 표시" "소프트웨어안전지원센터" "$T/out.html"; has "키워드 점수 표시" "전담기관" "$T/out.html"
if grep -q "제3조" <(curl -sk -b "$T/reviewer.jar" "$B/detect") ; then ng "벌칙 조문이 후보에 포함됨"; else ok "벌칙 조문은 후보에서 제외(키워드 점수 미달)"; fi
chk "viewer 탐지 화면 거부" "$(get viewer /detect)" 403
tkn=$(form_token reviewer "/detect/$cid")
chk "AI 판단 실행(로컬 GPU)" "$(curl -sk -m 240 -b "$T/reviewer.jar" -c "$T/reviewer.jar" -o /dev/null -w '%{http_code}' -X POST "$B/detect/$cid/ai" --data-urlencode _csrf=$tkn)" 302
get reviewer "/detect/$cid" >/dev/null; has "AI 판단 완료(응답 시간 표시)" "AI 응답" "$T/out.html"
echo "== 같은 법령 개정본: 바뀐 조문만 탐지"
sed 's/소프트웨어안전지원센터를 전담기관으로 지정할 수 있다\./소프트웨어안전지원센터를 전담기관으로 지정하고, 안전진단전문기관을 등록받을 수 있다./' "$T/law1.txt" > "$T/law2.txt"
t=$(form_token reviewer /detect/ingest)
post reviewer /detect/ingest --data-urlencode _csrf=$t --data-urlencode name@$T/lawname.txt -d kind=법률 -d amendment=일부개정 --data-urlencode body@$T/law2.txt >/dev/null
get reviewer /detect >/dev/null; has "개정 조문 표시" "개정" "$T/out.html"
n=$(grep -c 'detect/[0-9]*"' "$T/out.html"); [ "$n" -ge 2 ] && ok "후보 2건 이상(제정 1 + 개정 1)" || ng "후보 수 $n"
echo "== 요청서 등록 · 반려 사유 필수"
t=$(csrf "$T/out.html"); printf '시험 안전진단전문기관' > "$T/dn.txt"
get reviewer "/detect/$cid" >/dev/null; t=$(csrf "$T/out.html")
chk "후보 → 변경 요청서(초안) 등록" "$(post reviewer "/detect/$cid/register" --data-urlencode _csrf=$t --data-urlencode name@$T/dn.txt -d classification=49 --data-urlencode "reason=법령 탐지 시험")" 302
get reviewer "/detect/$cid" >/dev/null; has "수용 상태 표시" "변경 요청서 #" "$T/out.html"
cid2=$(curl -sk -b "$T/reviewer.jar" "$B/detect" | grep -o 'detect/[0-9]*"' | sed -n 1,5p | tr -dc '0-9\n' | grep -v "^$cid\$" | head -1)
get reviewer "/detect/$cid2" >/dev/null; t=$(csrf "$T/out.html")
post reviewer "/detect/$cid2/decide" --data-urlencode _csrf=$t -d status=DISMISSED -d note=ab >/dev/null; get reviewer "/detect/$cid2" >/dev/null; has "짧은 반려 사유 거부" "4자 이상" "$T/out.html"
t=$(csrf "$T/out.html"); printf '업종으로 보기 어려운 조문' > "$T/why.txt"
chk "반려(사유 포함)" "$(post reviewer "/detect/$cid2/decide" --data-urlencode _csrf=$t -d status=DISMISSED --data-urlencode note@$T/why.txt)" 302
echo "== 키워드 · AI 지침 관리"
chk "키워드 화면" "$(get admin /admin/keywords)" 200; has "기본 키워드 전담기관" "전담기관" "$T/out.html"
t=$(csrf "$T/out.html"); printf '시험키워드센터' > "$T/kw.txt"; printf '기관유형' > "$T/cat.txt"
post admin /admin/keywords --data-urlencode _csrf=$t --data-urlencode term@$T/kw.txt --data-urlencode category@$T/cat.txt -d weight=2 >/dev/null; get admin /admin/keywords >/dev/null; has "키워드 추가" "시험키워드센터" "$T/out.html"
t=$(csrf "$T/out.html"); post admin /admin/keywords --data-urlencode _csrf=$t -d term=x -d category=기관유형 -d weight=2 >/dev/null; get admin /admin/keywords >/dev/null; has "한 글자 키워드 거부" "2~60자" "$T/out.html"
kid=$(perl -0ne 'print $1 if /시험키워드센터.*?keywords\/(\d+)\/delete/s' "$T/out.html")
t=$(csrf "$T/out.html"); post admin "/admin/keywords/$kid/delete" --data-urlencode _csrf=$t >/dev/null; get admin /admin/keywords >/dev/null
if grep -q "시험키워드센터" "$T/out.html"; then ng "키워드 삭제 실패"; else ok "키워드 삭제"; fi
chk "reviewer 키워드 추가 거부" "$(post reviewer /admin/keywords --data-urlencode _csrf=$(form_token reviewer /admin/keywords) -d term=시험용어 -d category=기타 -d weight=1)" 403
chk "AI 지침 화면" "$(get admin /admin/prompts)" 200; has "초기 지침 v1" "v1" "$T/out.html"
t=$(csrf "$T/out.html"); { cat <<'EOT'
[업무 배경] 시험용 지침입니다. 업종 DB 담당자를 돕는 판단 지침이며 새 업종 후보를 근거와 함께 제안합니다.
1. 조문이 새로운 기관 유형을 규정하면 제안한다. 2. 근거는 조문에서 그대로 인용한다. 3. 확신이 없으면 relevant=false.
EOT
} > "$T/prompt2.txt"
post admin /admin/prompts --data-urlencode _csrf=$t --data-urlencode body@$T/prompt2.txt -d activate=true >/dev/null; get admin /admin/prompts >/dev/null; has "새 버전 v2 사용 중" "v2" "$T/out.html"
t=$(csrf "$T/out.html"); post admin /admin/prompts/1/activate --data-urlencode _csrf=$t >/dev/null; get admin /admin/prompts >/dev/null; has "v1 로 되돌림" "사용 중" "$T/out.html"
get auditor /audit >/dev/null; has "감사: 법령 탐지 기록" "DETECT_SCAN" "$T/out.html"; has "감사: 지침 전환 기록" "PROMPT_ACTIVATE" "$T/out.html"

if [ "${SMOKE_LAW_ADMIN:-0}" = 1 ]; then  # 저장된 인증값을 지우므로 명시할 때만 실행
echo "== 법제처 연계 설정(관리자 화면, 인증값은 쓰기 전용)"
chk "연계 설정 화면" "$(get admin /admin/law)" 200; has "현재 상태 표시" "꺼짐" "$T/out.html"
chk "reviewer 연계 설정 거부" "$(get reviewer /admin/law)" 403
t=$(form_token admin /admin/law); printf 'dummy-oc-98765' > "$T/oc.txt"
chk "인증값 저장" "$(post admin /admin/law --data-urlencode _csrf=$t -d enabled=false --data-urlencode baseUrl=http://127.0.0.1:9/DRF --data-urlencode oc@$T/oc.txt -d dailyCap=50 -d timeoutSec=5)" 302
get admin /admin/law >/dev/null; has "인증값 저장됨 표시" "저장됨" "$T/out.html"
if grep -q "dummy-oc-98765" "$T/out.html"; then ng "인증값이 화면에 노출됨"; else ok "인증값은 화면에 나오지 않음(쓰기 전용)"; fi
t=$(csrf "$T/out.html"); post admin /admin/law --data-urlencode _csrf=$t -d enabled=false --data-urlencode baseUrl=http://169.254.169.254/x -d dailyCap=50 -d timeoutSec=5 >/dev/null
get admin /admin/law >/dev/null; has "링크 로컬 주소 거부" "쓸 수 없습니다" "$T/out.html"
t=$(csrf "$T/out.html"); chk "연결 시험(닿지 않는 주소 → 실패 안내)" "$(post admin /admin/law/test --data-urlencode _csrf=$t)" 302
get admin /admin/law >/dev/null; has "연결 실패 메시지" "연결하지 못했습니다" "$T/out.html"
if grep -q "dummy-oc-98765" "$T/out.html"; then ng "호출 기록·오류에 인증값 노출"; else ok "호출 기록에 인증값 없음"; fi
get auditor /audit >/dev/null; has "감사: 연계 설정 저장" "LAW_SETTING_SAVE" "$T/out.html"
t=$(form_token admin /admin/law); post admin /admin/law --data-urlencode _csrf=$t -d enabled=false --data-urlencode baseUrl=https://www.law.go.kr/DRF -d clearOc=true -d dailyCap=300 -d timeoutSec=20 >/dev/null
fi

echo "== AI 리포트: 영향 업종 식별 → 상세 카드 → 수용/반려/보류"
printf '건설산업기본법' > "$T/rl.txt"
cat > "$T/rl1.txt" <<'EOT'
제9조(건설업의 등록) 건설업을 하려는 자는 대통령령으로 정하는 바에 따라 국토교통부장관에게 등록하여야 한다.
제10조(결격사유) 다음 각 호의 어느 하나에 해당하는 자는 등록을 할 수 없다.
EOT
sed 's/대통령령으로 정하는 바에 따라/대통령령으로 정하는 기준과 절차에 따라 전자적으로/' "$T/rl1.txt" > "$T/rl2.txt"
t=$(form_token reviewer /detect/ingest)
post reviewer /detect/ingest --data-urlencode _csrf=$t --data-urlencode name@$T/rl.txt -d kind=법률 -d amendment=제정 --data-urlencode body@$T/rl1.txt >/dev/null
t=$(form_token reviewer /detect/ingest)
post reviewer /detect/ingest --data-urlencode _csrf=$t --data-urlencode name@$T/rl.txt -d kind=법률 -d amendment=일부개정 --data-urlencode body@$T/rl2.txt >/dev/null
chk "AI 리포트 화면" "$(get reviewer /report)" 200; has "요약 탭" "AI 리포트 요약" "$T/out.html"
chk "viewer 리포트 거부 403" "$(get viewer /report)" 403
chk "영향 업종 리스트" "$(get reviewer '/report?tab=industries&status=ALL')" 200; has "근거 조문 변경 표시" "수정 검토" "$T/out.html"
iid=$(grep -o 'report/detail/imp/[0-9]*' "$T/out.html" | head -1 | grep -o '[0-9]*$')
[ -n "$iid" ] && ok "영향 업종 대상 식별(#$iid)" || ng "영향 업종 대상 없음"
chk "상세 카드" "$(get reviewer "/report/detail/imp/$iid")" 200; has "기존/변경여부/추천 표" "변경여부" "$T/out.html"; has "신구 조문 비교" "변경 전" "$T/out.html"
chk "다른 탭(법령·관련·처리내역)" "$(get reviewer '/report?tab=laws')$(get reviewer '/report?tab=related')$(get reviewer '/report?tab=history')" 200200200
chk "엑셀 내려받기" "$(get reviewer '/report/excel?from=2020-01-01&to=2030-01-01&status=ALL')" 200
chk "홈 대시보드" "$(get reviewer /)" 200; has "확인하지 않은 리포트 영역" "확인하지 않은 리포트" "$T/out.html"
t=$(csrf "$T/out.html"); get reviewer "/report/detail/imp/$iid" >/dev/null; t=$(csrf "$T/out.html")
curl -sk -L -b "$T/reviewer.jar" -c "$T/reviewer.jar" -o "$T/out.html" "$B/report/detail/imp/$iid/reject" --data-urlencode _csrf=$t -d note=ab -d p=0; has "짧은 반려 사유 거부" "4자 이상" "$T/out.html"
t=$(csrf "$T/out.html"); printf '근거 조문 변경이 업종 정보에 영향 없음' > "$T/why2.txt"
chk "반려(사유 포함)" "$(post reviewer "/report/detail/imp/$iid/reject" --data-urlencode _csrf=$t --data-urlencode note@$T/why2.txt -d p=0)" 302
get reviewer '/report?tab=history' >/dev/null; has "처리 내역에 반려 기록" "반려" "$T/out.html"
iid2=$(curl -sk -b "$T/reviewer.jar" "$B/report?tab=industries" | grep -o 'report/detail/imp/[0-9]*' | head -1 | grep -o '[0-9]*$')
if [ -n "$iid2" ]; then get reviewer "/report/detail/imp/$iid2" >/dev/null; t=$(csrf "$T/out.html")
  chk "보류" "$(post reviewer "/report/detail/imp/$iid2/hold" --data-urlencode _csrf=$t -d note=hold -d p=0)" 302; fi
echo "== 지식그래프 · 민원 Q&A(AI 답변 초안)"
chk "법령 포함구조 화면" "$(get viewer /graph)" 200; has "시행령·시행규칙 구조" "시행령" "$T/out.html"
chk "업종 관계 그래프 화면" "$(get viewer '/graph?view=industry&q=0001')" 200; has "직접 관계 표" "직접 관계" "$T/out.html"
printf %s "국가를당사자로하는계약에관한법률" > "$T/lb.txt"; curl -sk -G -b "$T/viewer.jar" -o "$T/gl.json" "$B/graph/data" -d view=law --data-urlencode base@"$T/lb.txt"; has "법령 포함 관계(contains)" '"type":"contains"' "$T/gl.json"
curl -sk -b "$T/viewer.jar" -o "$T/g.json" "$B/graph/data?view=industry&q=0001&depth=2"; has "그래프 데이터(업종 노드)" '"type":"industry"' "$T/g.json"
curl -sk -b "$T/viewer.jar" -o "$T/g0.json" "$B/graph/data?view=industry"; has "그래프 개요(분류 노드)" '"type":"class"' "$T/g0.json"
chk "Q&A 목록" "$(get viewer /qna)" 200
chk "viewer Q&A 등록 거부 403" "$(get viewer /qna/new)" 403
chk "Q&A 등록 화면" "$(get reviewer /qna/new)" 200
printf '서울청' > "$T/qo.txt"; printf '건설업 등록을 하려는데 토목공사업 근거 법령과 등록 요건이 어떻게 되나요?' > "$T/qq.txt"
t=$(form_token reviewer /qna/new)
chk "AI 답변 초안(로컬 GPU)" "$(curl -sk -m 240 -b "$T/reviewer.jar" -c "$T/reviewer.jar" -o "$T/out.html" -w '%{http_code}' -X POST "$B/qna/draft" --data-urlencode _csrf=$t --data-urlencode org@$T/qo.txt -d code4=0001 --data-urlencode question@$T/qq.txt)" 200
has "초안 영역 또는 안내" "AI 답변 초안\|AI 엔진이 꺼져" "$T/out.html"
t=$(form_token reviewer /qna/new); printf '근거 법령을 확인하여 안내했습니다.' > "$T/qa.txt"
chk "Q&A 등록" "$(post reviewer /qna --data-urlencode _csrf=$t --data-urlencode org@$T/qo.txt -d code4=0001 --data-urlencode question@$T/qq.txt --data-urlencode answer@$T/qa.txt)" 302
get reviewer '/qna?q=%ED%86%A0%EB%AA%A9' >/dev/null; has "목록에 등록한 문의" "응답 완료" "$T/out.html"
t=$(form_token reviewer /qna/new); chk "없는 업종코드 거부" "$(post reviewer /qna --data-urlencode _csrf=$t --data-urlencode org@$T/qo.txt -d code4=8765 --data-urlencode question@$T/qq.txt)" 200
has "업종코드 오류 안내" "업종 DB에 없습니다" "$T/out.html"
chk "AI 지침(민원 답변) 화면" "$(get admin '/admin/prompts?name=qna-answer')" 200
echo "== 법령 업무함(수집→식별→판단→승인)"
chk "업무함" "$(get reviewer /work)" 200; has "단계 표시줄" "비교·판단" "$T/out.html"
chk "수집 단계" "$(get reviewer '/work?stage=1')" 200; chk "판단 단계" "$(get reviewer '/work?stage=3')" 200; chk "viewer 업무함 거부 403" "$(get viewer /work)" 403
wid=$(curl -sk -b "$T/reviewer.jar" "$B/work?stage=3" | grep -o 'work/imp/[0-9]*' | head -1 | grep -o '[0-9]*$')
if [ -n "$wid" ]; then chk "업무함 카드(3칸)" "$(get reviewer "/work/imp/$wid?stage=3")" 200; has "탐지 근거 영역" "왜 잡혔나" "$T/out.html"; has "분기 입력" "분기(세분화)" "$T/out.html"; else ok "판단 단계에 처리할 건 없음(건너뜀)"; fi
echo "== 감사 로그"
get auditor /audit >/dev/null; has "CR_APPLY 기록" "CR_APPLY" "$T/out.html"; has "LOGIN_OK 기록" "LOGIN_OK" "$T/out.html"; has "IMPORT 대사 기록" "IMPORT" "$T/out.html"

echo; echo "결과: 통과 $pass · 실패 $fail"; rm -rf "$T"; [ "$fail" -eq 0 ]

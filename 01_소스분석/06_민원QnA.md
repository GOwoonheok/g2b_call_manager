# 06. 민원 Q&A 분석

> 작성일: 2026-12-16
> 근거 범위: 대상 사이트(`/pps-industry/qna/*`) 화면 HTML 19건(목록 기본 1·실험 8, 상세 8, 등록 1, 수정 1), JS(`qna.js`, `qna-list.js`, `report-law-modal.js`), CSS(`qna.css`), 규정 API(JSON) 응답 3건, 업종·법령 검색 API 응답 4건. 모두 `_수집원본` 기준이며 새로 보낸 요청은 GET 1건이다(수정 화면 1개). 쓰기 엔드포인트는 호출하지 않았고 코드로만 분석했다.
> 표기: [관찰] = 직접 확인한 사실(근거 표기), [추정] = 근거에서 이끈 추정(확신도 표기), [미확인] = 확인하지 못함.
> 근거 표기: `파일:줄`은 `_수집원본` 기준. `a_qna/` 와 `b_qna/` 는 하위 폴더.
> 개인 정보: 화면에서 개인 이름·연락처·이메일 값은 발견하지 못했다(2.3 참조). 법령 응답에 담당 부서 전화번호가 있으나 값은 옮기지 않았다.

## 1. 요약

- [관찰] 민원 Q&A 는 "문의처(지방조달청·업체 등) + 업종 + 문의 사항 + 응답 내용 + 참고 법령" 한 묶음을 쌓는 게시판형 지식베이스다. 목록·상세·등록·수정·삭제 5개 화면 흐름이다. 근거: `qnaList.html:128-168`, `qnaRegist.html:119-259`, `b_qna/modify_sample1.html:119-124`.
- [관찰] 등록된 글은 총 8건(`qnaList.html:175`의 "총 8건"). 식별자가 `qna-sample-1~5` 인 표본 5건, `qna-<UUID>` 인 3건이다. UUID 3건 중 1건(`qna-fe8eae0b-…`)은 질문 "hwhgwhwwhwhwhwhw", 응답 "hello world" 인 시험 글이다. 사실상 의미 있는 실제 글은 2건(7603, 97fc)뿐이다.
- [관찰] AI 기능은 이 메뉴에 없다. 요약·추천·자동 답변·의미 검색 코드와 화면이 없고 AI 리포트와는 부품만 공유한다(3.2).
- [관찰] 목록 검색은 문의사항·업종(코드 또는 이름)·수정일자 기간 3가지이고 문의사항 검색은 질문 글자만 본다. "포함관계" 는 답변에만 있어 0건, 문장형 질의도 0건이었다(4.2).
- [관찰] 낙관적 잠금은 `if_seq_no` + `if_primary_term` 두 값(Elasticsearch/OpenSearch 의 문서 버전 방식과 같은 이름)을 상세·수정 화면 속성에 넣어 두었다가 삭제·수정 요청에 실어 보내는 방식이다(5.4). [추정: 저장소는 Elasticsearch/OpenSearch 계열, 확신도 높음]
- [관찰] 업종 연결은 `industry_id`(`industry-<UUIDv5>`) 하나이고, 상세 화면 왼쪽 패널이 `qnaRegulations.do?industryId=` 로 업종의 근거규정·관련규정·기타메모를 가져와 보여 준다. 참고 법령 추가 모달은 AI 리포트의 `report-law-modal.js` 를 그대로 재사용한다(6장).
- [관찰] 법령 원문·별표 파일은 서버가 법제처 API(`source: law_api`)에서 받아 넘기고, 연결이 안 되면 "수집 중인 원문"(`source: local`)을 보인다. 폐쇄망에서는 법제처 연결이 없으므로 법령 데이터의 사전 적재가 필요하다(11장).
- [관찰] 쓰기에 로그인·권한 확인 흔적이 화면·JS 에 없다. 작성자 열은 `pps-dev`(7건)·`pps-reviewer`(1건)이다(4.1, QNA-01).

## 2. 범위와 근거

### 2.1 사용한 파일

| 구분 | 파일 | 용도 |
|---|---|---|
| 화면 | `qnaList.html`(목록 기본), `a_qna/list_*.html` 7건 | 검색·정렬 동작 관찰 |
| 화면 | `qnaDetail_sample1.html`, `a_qna/detail_sample2~5.html`, `a_qna/detail_uuid_7603/97fc/fe8e.html` | 상세 8건 |
| 화면 | `qnaRegist.html`, `b_qna/modify_sample1.html`(새로 받음) | 등록·수정 폼 |
| JS/CSS | `qna.js`(817줄), `qna-list.js`(109줄), `report-law-modal.js`(602줄), `qna.css` | 동작 재구성 |
| JSON | `a_qna/reg_0001·3935·6943.json` | `qnaRegulations.do` 응답 3건 |
| JSON | `a_qna/indsearch_medical.json`, `lawsearch_medical.json`, `lawoutline_9740.json`, `lawunit_9740_B000700.json` | 업종 선택·법령 모달 API 응답 |

### 2.2 새로 보낸 요청

- 1건: `GET /pps-industry/qna/qnaModify.do?qnaId=qna-sample-1` → 200, 20,798 B. 수정 화면이 `qnaUpdate.do` 를 쓴다는 것과 수정 화면 구성을 확인하려는 목적이다. 이 URL 은 상세 화면의 [수정] 링크(`qnaDetail_sample1.html:216`)에 실제로 있다. 기록: `b_qna/requests.log`.
- 쓰기 호출 없음: `qnaInsert.do`, `qnaUpdate.do`, `qnaDelete.do` 는 호출하지 않았다.

### 2.3 한계

- [미확인] `a_qna/` 에는 요청 로그가 없다. 목록 검색 조건은 응답 HTML 의 입력값(`value="의료기기"` 등)과 정렬 링크의 쿼리에서 역으로 확인했다. `question=`·`industry=`·`from=`·`to=` 이름은 폼 `name` 속성(`qnaList.html:134,140,147,153`)과 `a_qna/list_period_dec.html:221` 의 정렬 링크 쿼리(`from=2026-12-01&to=2026-12-15&size=10&sort=no&order=desc`)로 확인했다.
- [미확인] 서버 측 검증(필수·길이·충돌 시 응답 문구·삭제가 물리 삭제인지), 쓰기 응답의 실제 본문. 코드는 "API 가 다시 본다"고만 적었다(`qna.js:8`).
- [미확인] 목록 2쪽 이상 동작(8건뿐이라 쪽 이동이 한 번도 나타나지 않았다). 쪽 번호 파라미터 이름은 업종 DB 목록의 `page` 와 같을 것으로 [추정, 중간]한다(`industryList.html` 의 `...&page=2` 링크).
- 개인 정보: 상세 8건·목록의 본문에서 이메일·전화·주민번호 형식 값은 정규식으로 찾지 못했다. 규정 응답(`reg_*.json`)에는 법령 소관 부서 전화번호가 있다(공공기관 대표번호로 보이며 값은 옮기지 않음). 문의처 열에는 업체명 형태("대한건설(업체)")가 있다.

## 3. 이 메뉴의 목적과 AI 활용

### 3.1 누구를 위해 무엇을 쌓는가

- [관찰] 메뉴는 "민원 Q&A"(상위) 아래 "민원 Q&A 조회"·"신규 Q&A 등록" 둘이다. 근거: `qnaList.html:89-108`.
- [관찰] 입력 항목이 "문의처 / 업종명 / 업종코드 / 문의 사항 / 응답 내용 / 참고 법령"이다. 문의처 입력 예시는 `ex) 서울청, 인천청, 업체...`(`qnaRegist.html:168`). 즉 지방조달청 직원이나 업체가 물어 온 내용을 정리해 두는 곳이다.
- [관찰] 응답 문구가 과거형 "안내했다"로 끝난다(`a_qna/detail_sample2.html` 응답: "추가 서류는 관할 기관에 다시 확인하도록 안내했습니다."). 상담 결과 기록이다.
- [관찰] 상세 화면의 응답 칸 아래 [복사하기] 버튼이 있다(`qnaDetail_sample1.html:188`). `qna.js:255-276` 에서 응답 텍스트를 클립보드로 복사한다. 사내 http 주소에서 Clipboard API 가 없을 때를 대비한 대체 복사 코드까지 있다(`qna.js:230-253`).
- [추정] 대상 사용자는 조달청 업종 DB 담당자·심사자이고, 새 민원이 오면 비슷한 과거 답변을 찾아 복사해 쓰는 내부 지식베이스다. 근거: 작성자 `pps-dev`/`pps-reviewer`(`qnaList.html:367,…`), 복사하기 버튼, 업종·법령 연결. 확신도 중간(외부 민원인에게 공개되는지는 접근 통제 정보가 없어 확인 불가).
- [관찰] 대상 사이트 전체에 로그인이 없다(`README.md`). Q&A 역시 인증 화면·토큰이 없다(QNA-01).

### 3.2 AI 활용 여부

- [관찰] Q&A 화면·JS·CSS 에서 "AI" 문자열은 사이드 메뉴의 "AI 리포트" 링크(`qnaList.html:60`)와, AI 리포트의 업종 선택·모달 부품을 재사용한다는 주석뿐이다(`qna.js:6,83,593,668`, `qna.css:6`). 생성·요약·추천 호출은 없다.
- [관찰] 목록 검색은 사전 형태소 처리 없는 단순 일치로 보인다. "화장품 등록증을 써도 되나요" → 0건(`a_qna/list_q_natural.html`: `<td class="pps-table__empty" colspan="7">데이터가 없습니다.`), 같은 글 제목은 "화장품책임판매업 등록증 사용 가능 여부 문의합니다". [추정: 글자 포함 일치, 확신도 중간]
- [추정] 응답 내용은 사람이 작성한다. 근거: 응답이 상담 결과 서술체이고, 저장 JSON 에 모델·생성 여부 필드가 없다(`qna.js:793-801`). 확신도 높음.
- 시사점: 폐쇄망 재구축에서 Q&A 에 AI 를 새로 넣을 필요는 요구사항에서 나오지 않는다. 필요 시 별도 결정 사항이다(11장).

## 4. 목록 화면 (`/pps-industry/qna/qnaList.do`)

### 4.1 열과 행 구성

[관찰] 표는 7열이다(`qnaList.html:193-353`). 열 너비는 `qna.css:19-25` 의 비율이다.

| 열 | 정렬 키(`sort=`) | 너비 | 값 예 | 비고 |
|---|---|---|---|---|
| No | `no` | 4% | 1~8 | 등록 역순 번호(4.4) |
| 문의처 | `contact` | 8% | 서울청, 인천청, 업체 문의, 농업기술센터, 대한건설(업체) | 자유 입력, 최대 100자 |
| 업종코드 | `code_4` | 6% | 6943, 0001, `-` | 업종 없으면 `-` |
| 업종명 | `industry_name` | 16% | 화장품책임판매업 | 업종 없으면 `-` |
| 문의 사항 | `question` | 50% | 질문 전체 | 한 줄 말줄임(`qna.css:29`), 링크 |
| 작성자 | `created_by` | 8% | pps-dev, pps-reviewer | 계정 문자열 |
| 수정일자 | `updated_date` | 8% | 2026-12-08 | 등록일은 없음 |

- [관찰] 정렬 키 이름이 `code_4`, `industry_name`, `created_by`, `updated_date` 같은 snake_case 이다(`qnaList.html:221-347` 정렬 링크). 저장 필드 이름과 같을 것으로 [추정, 중간].
- [관찰] 목록에 등록일·답변 요약·참고 법령 수는 없다. 답변 내용도 목록에는 나오지 않는다.
- [관찰] 하단 오른쪽에 [신규등록] 버튼이 있다(`qnaList.html:457-458`, 링크 `qnaRegist.do`).
- [관찰] 작성자는 8건 중 7건 `pps-dev`, 1건(`qna-sample-3`) `pps-reviewer`다. 근거: `qnaList.html:367-` 및 `a_qna/list_sort_no_desc.html` 행. 로그인이 없는데 작성자 계정 문자열이 있다는 점에서 서버가 고정 계정 또는 요청 헤더·설정으로 채운다고 [추정, 낮음]한다.

### 4.2 검색과 필터

[관찰] 폼은 GET `qnaList.do`, 필드 3종 + 숨은 정렬 2개 + 보기 건수(`qnaList.html:128-189`).

| 필드 | `name` | 제한 | 설명 |
|---|---|---|---|
| 문의사항 | `question` | maxlength 100 | placeholder "원하시는 내용을 자유롭게 입력해주세요." |
| 업종명 | `industry` | maxlength 100 | placeholder "업종코드 또는 업종명을 입력해주세요." |
| 기간 시작/끝 | `from`, `to` | `YYYY-MM-DD`, `max=2026-12-15`(조회 당일) | 접근성 이름이 "수정일자 시작/끝 날짜"(`qnaList.html:149,155`). 화면 라벨은 "기간" |
| 정렬 | `sort`, `order` | 숨은 값 기본 `no`/`asc` | `qnaList.html:166-167` |
| 보기 건수 | `size` | 10(기본)·30·50·100 | 바꾸면 즉시 제출(`qna-list.js:86-89`) |

수집한 결과로 확인한 동작은 다음과 같다. 근거는 각 파일의 총 건수와 행이다.

| 조건 | 파일 | 결과 | 해석 |
|---|---|---|---|
| `industry=3935` | `a_qna/list_ind_code3935.html` | 2건(fe8e…, sample-2) | 코드 일치 |
| `industry=의료기기` | `list_ind_name_medical.html` | 2건(7603…, sample-5) | 업종명 부분 일치(의료기기제조업·의료기기판매업) |
| `question=의료기기` | `list_q_medical.html` | 2건(위와 같은 글) | 질문 글자 일치. 위 파일과 입력칸·정렬 링크만 다르다 |
| `question=포함관계` | `list_q_inclusion.html` | 0건 | 답변에 "포함관계"가 있는 `sample-3`(`a_qna/detail_sample3.html` 응답 첫 줄)이 잡히지 않음 → 답변은 검색 대상이 아님 |
| `question=화장품 등록증을 써도 되나요` | `list_q_natural.html` | 0건 | 문장형 질의 미지원 |
| `from=2026-12-01&to=2026-12-15` | `list_period_dec.html` | 3건(12-08, 12-02, 12-02) | 수정일자 포함 구간 |
| 정렬 `no desc` | `list_sort_no_desc.html` | 8건, No 8→1 | 오래된 글부터 |
| 정렬 `updated_date asc` | `list_sort_updated_asc.html` | 8건, 11-18 → 12-08 | No 열은 7,6,8,5,4,3,2,1 로 바뀌지 않고 따라옴 |

(조회 키워드는 과제 문구상 영문 `medical`/`inclusion`/`natural` 이며 실제 입력은 한글 "의료기기"/"포함관계"/"화장품 등록증을 써도 되나요"였다. 입력값은 각 HTML 의 `value` 로 확인했다.)

- [관찰] 클라이언트 검증은 시작일이 끝일보다 늦으면 제출을 막고 "끝 날짜는 시작 날짜와 같거나 뒤여야 합니다."를 보인다(`qna-list.js:65-71`, `qnaList.html:156`). 시작일의 `max` 는 끝일 또는 오늘, 끝일의 `min` 은 시작일로 서로 묶는다(`qna-list.js:47-56`).
- [관찰] 빈 칸은 `disabled` 로 만들어 보내지 않는다(`qna-list.js:72-77`) → 주소에 `question=&industry=` 가 붙지 않는다. 뒤로 가기(`pageshow`)로 오면 다시 켠다(`qna-list.js:79-83`).
- [관찰] 업종 입력 한 칸이 코드와 이름을 모두 받는다. 응답 목록에 `code_4`, `industry_name` 둘 다 있다.
- [미확인] 문의사항·업종명 두 조건이 AND 인지, 질문 단어 여럿이 AND/OR 인지, 대소문자·공백 무시 여부. 데이터가 8건뿐이라 구분되지 않았다.

### 4.3 정렬, 쪽, 보기 건수

- [관찰] 정렬 헤더는 링크이고 `aria-sort` 를 갖는다. 현재 열을 누르면 반대 방향, 다른 열은 `asc` 로 간다(`qnaList.html:219-351`). 정렬 링크는 현재 검색어(`question`/`industry`/`from`/`to`)와 `size` 를 이어 붙이고 `page` 는 붙이지 않는다(`list_q_medical.html:221` 형태) → 정렬하면 1쪽으로 돌아간다. 근거: `list_q_medical.html:221,242`.
- [관찰] 기본 정렬 `sort=no&order=asc` 에서 No 1 이 가장 최근(12-08) 글이다. 즉 "No 오름차순 = 최신순". 라벨(오름차순)과 체감(최신 먼저)이 반대라 헷갈릴 수 있다(QNA-12).
- [관찰] 쪽 표시는 `industry-pager` 부품(업종 DB 조회와 같다)이다. 총 8건·10개씩이라 `1` 하나만 표시되고 이전/다음은 비활성이다(`qnaList.html:464-484`).

### 4.4 No 번호와 식별자

- [관찰] No 는 행 순번이 아니다. 정렬을 바꿔도 같은 글은 같은 No 를 유지한다(`list_sort_updated_asc.html` 에서 sample-2 가 No 7, 첫 행). 오래된 글일수록 큰 번호다.
- [관찰] No 순서는 상세 화면 숨은 버전값 `data-if-seq-no` 의 역순과 일치한다. sample-1=17, sample-2=18, 3=19, 4=20, 5=21, 97fc=29, 7603=31, fe8e=34 ↔ No 8~1. 근거: `qnaDetail_sample1.html:121`, `a_qna/detail_*.html` 의 같은 속성.
- [미확인] No 가 저장 값인지 등록 시각 순위로 계산하는 값인지. 글을 삭제하면 번호가 당겨지는지 알 수 없다.
- [관찰] `qnaId` 형태 두 가지: `qna-sample-<N>`(N=1~5, 표본)과 `qna-<UUID v4 형태>`(예: `qna-7603e8d1-cd99-4771-a5bb-2bd9a15ed060`, 3건). UUID 버전 자리가 4(`-4771-`, `-4c63-`, `-4ee2-`)로 임의 생성이다. 업종 식별자 `industry-<UUID>` 는 버전 자리가 5(`-54cd-5e19-`, `-5ca8-`)로 이름 기반 결정적 생성으로 보인다 [추정, 높음].
- [관찰] 표본 5건은 qna-sample-1~5 가 No 8~4 로 모두 더 오래된 번호를 가지며 수정일자 11-18~11-21 에 몰려 있다. 단 sample-1 은 No 8(가장 오래됨, 버전 17)인데 수정일자 11-20 으로 sample-2(No 7, 11-18)·sample-3(No 6, 11-19)보다 늦다. 시드 입력 시 날짜를 직접 지정했을 가능성이 있다 [추정, 중간].

### 4.5 행 클릭

[관찰] `qna-list.js:92-108`.
- 각 행 `tr.qna-list__row` 의 `data-href`(`/pps-industry/qna/qnaDetail.do?qnaId=…`)를 쓴다.
- 일반 클릭: `window.location.href` 로 같은 창 이동. Ctrl/Meta/Shift 클릭: `window.open(…, '_blank')` 새 탭/창.
- 링크(문의 사항 셀의 `<a>`)를 직접 누르면 브라우저에 맡긴다. 글자를 드래그해 선택 중이면 이동하지 않는다.
- 목록을 열 때마다 현재 주소를 `sessionStorage['ppsQnaListUrl']` 에 저장한다(`qna-list.js:17`). 상세·수정의 [목록으로]가 같은 검색·정렬·쪽으로 돌아가게 하려는 것이다(`qna.js:100-125`, 이동은 `window.location.href`, 저장·삭제 후는 `replace`).
- [관찰] 주석은 "가운데 버튼은 브라우저에 맡긴다"고 하나(`qna-list.js:4`), `click` 이벤트는 가운데 버튼에서 발생하지 않으므로 문의 사항 링크가 아닌 다른 셀에서는 가운데 클릭이 동작하지 않는다 [추정, 중간]. 행에 `tabindex` 가 없어 키보드로는 문의 사항 링크만 접근된다(QNA-11).

## 5. 상세·등록·수정·삭제

### 5.1 상세 화면 구성 (`qnaDetail.do?qnaId=…`)

[관찰] 좌우 2단이다(`qna.css:38`, 왼쪽 320~420px).
- 왼쪽: 정보 3행(문의처, 업종명, 업종코드) + "업종 관련 규정" 패널(탭 3개: 근거규정·관련규정·기타메모). 근거: `qnaDetail_sample1.html:128-170`.
- 오른쪽: "문의 사항" 상자, "응답 내용" 상자(+[복사하기]), "참고 법령" 태그 상자, [목록으로]·[수정]·[삭제] 버튼(`qnaDetail_sample1.html:175-218`). 질문·응답은 `white-space:pre-wrap` 이라 줄바꿈이 보존된다(`qna.css:97-99`).
- [관찰] 상세에 등록일·수정일·작성자·조회수는 표시되지 않는다(8건 모두 `등록일|수정일|작성자|version` 문자열 없음). 수정일자는 목록에만 있다. 버전은 `#qna-page` 의 `data-if-seq-no`, `data-if-primary-term` 숨은 속성이다(`qnaDetail_sample1.html:121`).
- [관찰] 없는 글이면 `data-mode` 가 없고 [목록으로]만 있는 화면이 된다(`qna.js:127-131` 주석). 실제 호출은 하지 않았다.

상세 8건(순서는 목록 No 의 역순).

| 식별자 | 문의처 | 업종(코드) | 참고 법령 | 버전(seq/term) | 질문 요지 | 응답 길이·특징 |
|---|---|---|---|---|---|---|
| qna-sample-1 | 서울청 | 화장품책임판매업(6943) | 화장품법 제3조, 화장품법 시행규칙 제4조 (2) | 17/1 | 등록증 사용 가능 여부 | 1~3단계 안내 |
| qna-sample-2 | 인천청 | 비료생산업(보통비료-질소질비료)(3935) | 비료관리법 제4조의2, 비료관리법 시행규칙 별표 1 (2) | 18/1 | 시험연구기관 지정도 받아야 하는지 | 목록 3개 |
| qna-sample-3 | 대한건설(업체) | 토목공사업(0001) | 없음 (0) | 19/1 | 토목공사업·토목건축공사업 동시 등록 시 실적 중복 | 2문장. 업종 DB 기타메모와 내용이 같다(6.2) |
| qna-sample-4 | 부산청 | 없음(`-`) | 없음 (0) | 20/1 | 새 사업이 어느 업종에 해당하는지 | "업종이 정해지지 않은 일반 문의" |
| qna-sample-5 | 대전청 | 의료기기판매업(5312) | 의료기기법 제17조 (1) | 21/1 | 신고증 주소가 사업자등록증 주소와 달라도 되는지 | 2문장 |
| qna-97fccd8f-… | 인천청 | 경량항공기 전문교육기관(6048) | 초경량비행장치 신고요령 제1~3조 + 자격기준·전문교육기관 지정요령 제1~2조 (5) | 29/2 | 수강생 1명 이하인 경우 전문교육기관 등록 가능한지 | 응답이 한 문장("…지정요령은 아래와 같습니다.")뿐 |
| qna-7603e8d1-… | 업체 문의 | 의료기기제조업(5309) | 의료기기법 시행규칙 별표 7, 별표 7의3 (2) | 31/2 | 광고 심의를 지키지 않으면 면허가 취소되나요 | 1,231자(엔티티 복원 후), 별표 7 본문 붙여넣기, 18번 항목 중간 "재"에서 끊김 |
| qna-fe8eae0b-… | 농업기술센터 | 비료생산업(보통비료-질소질비료)(3935) | 비료생산업의 시설 기타 등록기준 …시설기준 제2조·제3조 (2) | 34/2 | "hwhgwhwwhwhwhwhw" | "hello\nworld" (시험 글) |

근거: 각 `a_qna/detail_*.html`(sample1 은 `qnaDetail_sample1.html`)의 `qna-info__value`, `qna-block__box--question`, `id="qna-answer"`, `report-detail__tag`. 참고 법령 합계는 2+2+0+0+1+5+2+2 = 14개.

- [관찰] 참고 법령 태그 형식은 `법령명 - 조문표시(제목)`(예: "화장품법 - 제3조(영업의 등록)"). 별표는 `별표 1(제조원료 투입비율, …)`. 행정규칙(고시·요령)도 같은 형식(`a_qna/detail_uuid_97fc.html`).
- [관찰] 7603 의 응답은 원문 줄바꿈 폭이 그대로다("…부당하게 안전성을 강조하는 표\n현의 광고"). PDF/HWP 에서 복사해 붙인 흔적이다 [추정, 높음]. 입력 한도 10,000자(`qnaRegist.html:230`)보다 훨씬 짧은 곳에서 끊겼으므로 붙여넣기가 불완전했거나 서버가 잘랐을 수 있다 [미확인].
- [관찰] 7603 은 질문이 "면허가 취소되나요"인데 응답은 "벌금형이 나옵니다"로 시작한다. 질문이 묻는 처분(면허 취소)과 응답이 다룬 처분(벌금)이 다르다.
- [관찰] 업종 6048 이름은 "경량항공기 전문교육기관"인데 연결된 법령은 "초경량비행장치 …" 요령이다(`detail_uuid_97fc.html`). 업종 DB 의 명칭과 법령 명칭이 다르다.

### 5.2 `qnaRegulations.do` 응답 구조

[관찰] 요청: `GET /pps-industry/qna/qnaRegulations.do?industryId=<industry-uuid>` (`qna.js:450`, `Accept: application/json`). `Content-Type: application/json;charset=UTF-8`(`a_qna/reg_3935.hdr`). 업종이 없으면 호출하지 않고 "등록된 업종이 없습니다."(상세) 또는 "업종명을 선택하시면 내용이 나타납니다."(폼)를 보인다(`qna.js:442-445`).

최상위 키(3건 공통, `a_qna/reg_0001.json`·`reg_3935.json`·`reg_6943.json`):

| 키 | 형 | 내용 |
|---|---|---|
| `industry` | 객체 | `industry_id`, `code_4`, `name`, `status`(`active`, JS 는 `deleted` 도 처리) |
| `basis` | 객체 | `label`("건설산업기본법 제9조"), `unit_key`("1808:000900::"), `law`, `unit` — 근거규정 1건 |
| `related_regulations` | 배열 | 항목마다 `label`, `unit_key`, `law`, `unit`. 0001=21건, 3935=3건, 6943=2건 |
| `related_text` | 문자열 | 관련규정 원본 글. 예 "건설산업기본법 시행령 제7조 내지 제16조; 동 시행규칙 제2조 내지 제10조의2" |
| `notes` | 문자열/null | 기타메모. 0001 만 값이 있음 |
| `source` | 문자열 | 3건 모두 `law_api`. JS 는 `local` 도 처리 |

- `law`: `law_id`, `law_name`, `kind`("법률"·"대통령령"), `mst`, `effective_date`, `promulgation_date`, `promulgation_no`, `amendment_type`, `authority`, `contacts[{department, phone}]`.
- `unit`: `unit_key`, `section`("본문"), `label`("제9조"), `title`, `text`(개정 표시 `<개정 2013.3.23>` 포함 원문). 저장된 응답 파일 크기는 0001=46,288 B, 3935=8,054 B, 6943=6,783 B.
- [관찰] `3935` 의 관련규정 3건 중 3번째는 `unit_key:"adm:35327"`(비료 공정규격 설정, 행정규칙)이고 `unit` 이 없다. JS 는 `entry.unit_key === law.law_id` 인 경우를 "법령 전체 키"로 보아 머리말만 그리고 "원문을 찾을 수 없습니다"를 숨긴다(`qna.js:347-357`). 즉 `unit` 이 비는 것이 정상인 경우가 있다.
- [관찰] 표시 규칙(`qna.js:296-371`): 머리말 `[시행 2026. 4. 2.] [법률 제20901호, 2025. 4. 1., 일부개정]`, 소관 부서·전화 줄, 본문. 조는 "제3조(영업의 등록)"로 시작하면 그 머리를 굵게. `section` 이 별표·서식이면 표 스타일.
- [관찰] 탭별 빈 문구: "근거규정이 없습니다." / "관련규정이 없습니다." / "기타메모가 없습니다."(`qnaDetail_sample1.html:149-163`). `related_regulations` 가 비면 `related_text` 글을 그대로 보인다(`qna.js:376-379`). 관련규정이 여럿이면 위에 항목 버튼 목록, 고른 하나의 원문만 아래에 보인다(`qna.js:388-406`).
- [관찰] 삭제된 업종이면 "업종 DB에서 삭제된 업종입니다.", `source=local` 이면 "법제처에 연결하지 못해 수집 중인 원문을 보입니다."를 알림으로 덧붙인다(`qna.js:417-422`).
- [관찰] 같은 업종을 다시 고르면 응답을 캐시해 재요청하지 않는다(`panelCache`, `qna.js:449-451`). 실패하면 캐시에서 지운다(`qna.js:459`).

### 5.3 등록·수정 폼

[관찰] 등록 `qnaRegist.do`(`data-mode="regist"`, 저장 `qnaInsert.do`)와 수정 `qnaModify.do?qnaId=`(`data-mode="modify"`, 저장 `qnaUpdate.do`)는 같은 화면 부품이다(`qnaRegist.html:119-124`, `b_qna/modify_sample1.html:119-125`). 수정 화면은 값이 채워져 있고 [삭제] 버튼이 하나 더 있다(`modify_sample1.html:266`).

| 항목 | 컨트롤 | 필수 | 길이 | 비고 |
|---|---|---|---|---|
| 문의처 | 텍스트 `#qna-contact` | 아니오 | 100자 | placeholder `ex) 서울청, 인천청, 업체...`. 비면 `null` 로 저장(`qna.js:792,794`) |
| 업종명 | 조회 상자 + 검색 팝업 | 아니오 | 검색어 100자 | 단일 선택. 지우기(x) 가능. 업종코드는 선택 시 오른쪽 읽기 전용 표시 |
| 문의 사항 | `textarea#qna-question` | 예(공백만이면 불가) | maxlength 2000 | `qnaRegist.html:222` |
| 응답 내용 | `textarea#qna-answer-input` | 예 | maxlength 10000 | 같은 칸에 [복사하기] |
| 참고 법령 | 태그 + [추가] | 아니오 | 최대 30 | 법령 모달(5.3.2) |

- [관찰] 필수는 클라이언트에서 문의 사항·응답 내용 둘뿐이다. 둘 중 하나라도 `trim()` 후 비면 [게시글 등록] 버튼이 `disabled` 이고 title 에 "문의 사항과 응답 내용을 입력하면 등록할 수 있습니다."가 뜬다(`qna.js:510-522`, `qnaRegist.html:254-255`). 업종·문의처·참고 법령은 없어도 저장된다(sample-3·4 가 참고 법령 0건, sample-4 가 업종 없음).
- [관찰] 서버 검증은 JS 주석에 "필수, 글자 수, 업종, 참고 법령, 동시 수정은 API 가 다시 본다"로만 있다(`qna.js:8`). 응답 문구는 서버가 정한다 [미확인].

#### 5.3.1 업종 선택 부품 (`qna.js:584-729`)

- [관찰] AI 리포트 직접 수정의 업종명 단일 선택 폼과 같은 모양(`.report-picker`)을 `qna-picker` 로 붙인다. 호출: `GET /pps-industry/report/aiReportIndustrySearch.do?keyword=<검색어>` → `{keyword, total, items:[{industry_id, name, code_4, classification_name}]}`(`a_qna/indsearch_medical.json`: "의료기기" → 20건, total 20).
- [관찰] 입력 후 300ms 지연 검색(디바운스), Enter·돋보기로 즉시 검색. 결과 클릭은 선택, 더블클릭은 바로 확정, [취소]/[확인] 버튼, Esc 로 닫기. 검색어가 비면 지금 고른 업종만 보인다. `total` 이 `items` 보다 크면 "앞의 N건만 보입니다. 검색어를 더 넣어 주세요."(`qna.js:589,685`, 문구 `qnaRegist.html:142`). 항목 표시는 "코드 업종명".
- [관찰] 선택이 바뀌면 곧바로 규정 패널을 다시 불러온다(`qna.js:542-549`). 즉 폼에서도 업종 DB 의 근거규정을 옆에 띄워 보며 쓰게 한 것이다.

#### 5.3.2 참고 법령 추가 모달 (`report-law-modal.js`)

- [관찰] [추가] → `PPS.lawModal.open({field:'reference_laws', max:30, multi:true, picked:laws, onConfirm})`(`qna.js:763-775`). 모달 `#report-law` 는 `qnaRegist.html:264-` 에 인라인으로 들어 있다.
- 흐름: 법령명 입력 → `aiReportLawSearch.do?keyword=` → 법령 목록 → 법령 선택 시 `aiReportLawOutline.do?lawId=&mst=&field=reference_laws` 로 목차(본문/부칙/별표 구분) → 항목 체크 → `aiReportLawUnit.do?lawId=&mst=&unitKey=` 로 원문 미리보기(`report-law-modal.js:1-10,217-226,457-470,490-526`).
- [관찰] 응답 예: `lawsearch_medical.json` — "의료기기법" 검색 → 6건(의료기기법·시행령·시행규칙, 체외진단의료기기법·시행령·시행규칙), `truncated:0`, `source:"law_api"`. `lawoutline_9740.json` — 의료기기법 시행규칙: 본문 97건, 부칙 30건, 별표 13건(합 140건). `lawunit_9740_B000700.json` — 별표 7: `text` + `files.hwp`, `files.pdf` URL(law.go.kr 주소).
- [관찰] 별표·서식은 PDF 가 있으면 PDF.js 뷰어(`/js/pdfjs/web/viewer.html`), HWP 만 있으면 내려받기 버튼. 파일은 `aiReportLawFile.do?lawId=&mst=&unitKey=&type=hwp|pdf` 로 서버가 대신 받아 준다(`report-law-modal.js:383-392,435`). 주석: "브라우저는 law.go.kr을 직접 읽지 못한다 (CORS 없음, 폐쇄망)"(`report-law-modal.js:7`).
- [관찰] 확정 시 알림 두 가지: 0건이면 "참고법령을 선택해주세요."(`qnaRegist.html:159`), 30건 초과면 "참고법령은 최대 30개 지정할 수 있습니다."(`qnaRegist.html:160`)(`report-law-modal.js:539-553`). 폼 자체는 0건 저장을 허용하는데 모달은 0건 확정을 막는다 → 모달로 법령을 모두 지우려면 불가능하고 태그의 x 로만 가능하다(QNA-07).
- [관찰] 저장된 법령은 `mst`(법령 개정판 번호)를 다시 알 수 없어 `{unit_key}` 만 보낸다. 모달에서 새로 고른 법령은 `{unit_key, mst}` 를 보낸다(`qna.js:736-740,798-800`).

#### 5.3.3 저장 JSON 과 수정 진입

[관찰] [게시글 등록](등록·수정 공통 라벨) 클릭 시(`qna.js:788-816`):

```json
{
  "contact": "서울청 또는 null",
  "industry_id": "industry-<uuid> 또는 null",
  "question": "…(trim 전 원문)",
  "answer": "…(trim 전 원문)",
  "reference_laws": [ {"unit_key": "2015:000300::"}, {"unit_key": "…", "mst": "…"} ],
  "qna_id": "수정일 때만",
  "if_seq_no": 17,
  "if_primary_term": 1
}
```

- `POST <data-save-url>` (`Content-Type: application/json`), 응답은 `{ok, message, qna_id, gone}`. `ok` 이면 알림 후 `qna_id` 상세로 `location.replace`(뒤로 가기로 폼에 돌아와 중복 등록되지 않게). 실패면 `message` 알림, `gone` 이면 목록으로(`qna.js:807-815`). JSON 이 아닌 응답은 "서버에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요."로 처리(`qna.js:183-200`).
- [관찰] 수정 진입: 상세의 [수정] 링크(`qnaModify.do?qnaId=…`)로 간다(`qnaDetail_sample1.html:216`). 서버가 `data-if-seq-no`/`data-if-primary-term` 을 폼에 다시 렌더링한다(`modify_sample1.html:120`, 상세와 같은 17/1).
- [관찰] 취소: "취소 되었습니다." 알림 후 수정이면 상세로, 등록이면 목록으로(`qna.js:778-786`). 확인 없이 취소가 즉시 일어난다(입력한 내용이 있어도 경고 없음).
- [관찰] 길이 제한은 화면의 `maxlength`(문의처 100, 문의 사항 2,000, 응답 10,000)뿐이다. 서버 측 한도는 [미확인].

### 5.4 삭제 흐름과 버전(낙관적 잠금)

[관찰] 상세·수정 화면의 [삭제] → 확인 대화상자 "삭제 하시겠습니까?" [확인]/[취소] → [취소]는 "삭제 취소 되었습니다." 알림, [확인]은 `POST qnaDelete.do` 본문 `{qna_id, if_seq_no, if_primary_term}`(`qna.js:203-217`, 대화상자 `qnaDetail_sample1.html:232-243`). 진행 중 표시는 "게시글을 삭제하고 있습니다."(`PPS.progress.track`). 응답 `{ok, message, gone}` 이면 메시지를 알리고 `ok` 또는 `gone` 인 경우 목록으로 간다. 그 외(예: 충돌)는 알림만 보이고 화면에 남는다(`qna.js:211-213`).

- [관찰] 낙관적 잠금: 읽은 시점의 `if_seq_no`/`if_primary_term` 을 그대로 보낸다. 다른 사람이 그 글을 먼저 고치면 값이 달라져 서버가 거절하는 방식이다 [추정, 높음 — 이름이 Elasticsearch/OpenSearch 의 `if_seq_no`/`if_primary_term` 과 같음]. 실제 충돌 응답은 쓰기 호출 금지로 [미확인].
- [관찰] 버전 값 분포: seq 17~21 연속(표본 5건), 29·31·34(UUID 3건), primary_term 1→2 로 바뀐다. 사이의 22~28, 30, 32~33 은 다른 쓰기(삭제된 시험 글·수정 등)가 있었음을 시사한다 [추정, 낮음].
- [관찰] 삭제 시 목록의 No 재번호·실제 물리 삭제 여부는 [미확인].

### 5.5 화면 흐름과 업종 패널 호출

```mermaid
flowchart LR
    L["목록 qnaList.do"] -->|"행 클릭 (data-href)"| D["상세 qnaDetail.do"]
    L -->|"신규등록"| R["등록 qnaRegist.do"]
    D -->|"수정"| M["수정 qnaModify.do"]
    D -->|"삭제 확인 후 POST qnaDelete.do"| L
    R -->|"POST qnaInsert.do 후 replace"| D
    M -->|"POST qnaUpdate.do 후 replace"| D
    D -->|"목록으로 (sessionStorage)"| L
    M -->|"삭제"| L
    R -->|"취소"| L
    M -->|"취소"| D
```

```mermaid
sequenceDiagram
    participant U as 사용자 브라우저
    participant Q as qna.js
    participant S as 서버 (qna/report)
    participant LAW as 법제처 API 또는 로컬 법령
    U->>Q: 업종 선택 (등록 폼) 또는 상세 열기
    Q->>S: GET qnaRegulations.do?industryId=
    S->>LAW: 근거·관련규정 조문 조회
    LAW-->>S: 원문 (law_api) 또는 수집본 (local)
    S-->>Q: industry, basis, related_regulations, notes, source
    Q-->>U: 근거규정·관련규정·기타메모 탭
    U->>Q: 참고 법령 추가
    Q->>S: GET aiReportLawSearch.do, LawOutline.do, LawUnit.do
    S-->>Q: 법령 목록, 목차, 원문
    U->>Q: 게시글 등록
    Q->>S: POST save-url (JSON)
    S-->>Q: ok, message, qna_id, gone
```

## 6. 업종 DB·AI 리포트와의 연결

### 6.1 연결 지점

| 연결 | 방식 | 근거 |
|---|---|---|
| 업종 선택 | AI 리포트 직접 수정과 같은 업종 검색 API `aiReportIndustrySearch.do` 와 같은 팝업 모양(`report-picker`) | `qna.js:6,593`, `qnaRegist.html:7` 속성 `data-search-url` |
| 업종 저장 | `industry_id`(`industry-<UUIDv5>`) 하나를 저장. 업종 코드·이름은 화면에서 업종 DB 값을 보임 | `qna.js:795`, `qnaDetail_sample1.html:122` |
| 업종별 규정 | `qnaRegulations.do` 가 업종 DB 의 근거규정(basis)·관련규정(related)·기타메모(notes)를 법령 원문과 합쳐 돌려줌 | `a_qna/reg_*.json`, `qna.js:450` |
| 참고 법령 추가 | AI 리포트 `report-law-modal.js` 와 `aiReportLaw*.do` 4개를 그대로 사용(모달 마크업도 폼 화면에 복제) | `report-law-modal.js:8-9`, `qnaRegist.html:126-130,264-` |
| 스타일 | `report.css` 의 모달·태그·picker 클래스 사용 | `qna.css:6` |

- [관찰] 반대 방향 연결은 없다. 업종 DB 조회·AI 리포트·대시보드 화면 어디에도 Q&A 로 가는 링크·건수·"관련 질의" 표시가 없다. 전체 HTML/JS 에서 `qnaList.do`/`qnaRegist.do` 링크는 사이드 메뉴에만 있다(`root.html:83-97`, `qnaList.html` 등). [관찰, 중간 — 수집한 화면 범위 내]
- [관찰] 상세의 "참고 법령"은 업종 DB 의 근거·관련규정과 별개로 글마다 따로 저장한다(sample-1 의 참고 법령 2건은 6943 의 근거(화장품법 제3조)와 관련규정(시행규칙 제4조)에 해당하나 저장 구조상 독립). 근거: `qnaDetail_sample1.html:204-206` 와 `a_qna/reg_6943.json` 의 `unit_key` "2015:000300::", "8741:000400::"(`b_qna/modify_sample1.html:251,253` 에서 같은 unit_key 확인).
- [관찰] 업종이 업종 DB 에서 삭제되면 Q&A 는 그대로 남고 패널에 "업종 DB에서 삭제된 업종입니다."를 보인다(`qna.js:417-419`). 즉 Q&A 는 업종 DB 의 삭제(비활성)를 따라 사라지지 않는 약한 참조다.
- [미확인] 업종명이 바뀌었을 때 목록의 업종명이 새 이름으로 보이는지(저장 시점 이름을 복사해 두는지, 매번 업종 DB 와 조인하는지). 코드상 저장 JSON 에는 `industry_id` 만 있고 이름·코드는 없다(`qna.js:793-801`)이므로 조인 방식일 가능성이 높다 [추정, 중간]. 목록 검색이 이름·코드를 모두 받으므로 서버가 업종 DB 와 조인하거나 이름을 문서에 함께 넣어 두는 것 중 하나다.

### 6.2 Q&A 가 업종 DB 의 지식을 재사용한 사례

- [관찰] `qna-sample-3`(토목공사업 0001)의 응답 "토목공사업은 토목건축공사업과 포함관계입니다. 등록수첩에 토목공사업과 건축공사업의 시공능력평가액이 각각 있으면 중복으로 보지 않도록…"은 `reg_0001.json` 의 `notes`(기타메모 "*토목건축공사업과 포함관계의 업종이나, 등록수첩 상 토목송사업, 건축공사업의 각각 시평액이 잡힐 경우 중복하여 등록 가능함". "토목송사업"은 원문 그대로이며 "토목공사업"의 오탈자로 보인다)와 같은 내용을 풀어 쓴 것이다. 업종 DB 의 포함관계·기타메모가 민원 답변의 근거가 되는 흐름이다 [추정, 높음].
- [관찰] 같은 업종 3935 의 Q&A 두 건(sample-2, 시험 글 fe8e)은 업종 DB 의 근거규정(비료관리법 제11조)과 다른 조문(제4조의2 등)을 참고 법령으로 단다. 즉 업종 DB 의 근거·관련규정에 없는 조문도 질의에서는 필요하다는 뜻이다.

## 7. Q&A 내용의 성격, 개인 정보, 표본 잔존

### 7.1 질문 유형

| 유형 | 건 | 글 |
|---|---|---|
| 업종 등록·신고 요건·서류(주소·자격·지정) | 4 | sample-1(등록증), sample-2(시험연구기관 지정), sample-5(신고증 주소), 97fc(전문교육기관 등록 가능성) |
| 업종 간 관계·실적 처리 | 1 | sample-3(포함관계, 시공능력평가액 중복) |
| 업종 분류·신규 사업 | 1 | sample-4(어느 업종인지) |
| 영업 중 의무·제재(등록 이후) | 1 | 7603(광고 심의 위반의 처분) |
| 시험 글 | 1 | fe8e |

- [관찰] 입찰참가자격, 입찰, 계약이라는 단어는 8건 어디에도 없다(`입찰` 검색 0건). 업종 등록·신고 요건에 관한 문의가 중심이다. 조달청 업종 DB 가 입찰참가자격 등록의 업종 기준을 관리한다는 맥락에서, 이 질의들은 "해당 업종으로 등록·신고하는 요건과 그 증빙"을 묻는 것이다 [추정, 중간 — 시스템 목적은 다른 영역 문서 참조]. 입찰 자격으로 직접 이어지는 문구는 sample-3 의 시공능력평가액·실적 정도다 [관찰].
- [관찰] 응답은 법령 조문을 근거로 한 안내 + "관할 기관에 다시 확인하도록 안내" 같은 위임 문구다. 판단을 단정하는 유권해석이 아니다 [추정, 중간].

### 7.2 개인 정보

- [관찰] 목록·상세 본문에서 이름·전화·이메일·주민번호로 보이는 값은 찾지 못했다(정규식 3종 검사: 이메일·`0\d{1,2}-\d{3,4}-\d{4}`·`\d{6}-[1-4]\d{6}`, 결과 없음).
- [관찰] 자유 입력 칸(문의처 100자, 문의 사항 2,000자, 응답 10,000자)에 개인 정보 입력 금지 안내나 마스킹이 없다(`개인정보|주민|연락처` 검색: 입력 화면에 0건. `qna.js` 의 "연락처"는 법령 소관 부서 연락처). 문의처에는 업체명(예: 대한건설(업체))이 들어갈 수 있다. 개인이 쓰는 경우 이름·번호가 본문에 섞일 위험이 있다 [추정, 낮음].
- [관찰] `qnaRegulations.do` 응답의 `contacts` 에는 법령 소관 부서와 전화번호가 있다(0001 은 88건의 전화번호 문자열, 공공기관 부서 번호로 보임). 값은 이 문서에 옮기지 않았다.
- 작성자 열(`pps-dev`)은 계정 식별자로 개인 이름이 아니다.

### 7.3 표본·시험 데이터 잔존

- [관찰] 총 8건 중 `qna-sample-1~5` 5건은 표본(식별자 규칙 + 수정일자 11-18~11-21 연속 + 서술이 시나리오형). `qna-fe8eae0b-…` 는 질문 "hwhgwhwwhwhwhwhw"·응답 "hello\nworld"의 시험 글이다. 두 글(7603, 97fc)만 실제 업무형 입력으로 보이지만 [추정, 중간] 응답이 끊기거나 질문에 답하지 않아 완결 글이 아니다.
- [관찰] 표본 응답에는 "안내했다"는 가상의 상담 기록 어투가 있어 실제 상담 기록과 구분되지 않는다. 표본임을 알려 주는 표시(배지·컬럼)가 없다.
- [관찰] 운영 시스템 목록 첫 화면에 시험 글이 가장 위(No 1)에 있다(`qnaList.html:361-369`).

### 7.4 어색한 문구·동작

| 항목 | 내용 | 근거 |
|---|---|---|
| 수정 화면 제목 | 수정 화면 제목과 `<title>` 이 "민원 Q&A 조회"이고 버튼이 "게시글 등록", 안내가 "…입력하면 등록할 수 있습니다." | `b_qna/modify_sample1.html:23,117,262-263` |
| 라벨 철자 | 목록 필터 "문의사항", 열 "문의 사항", 폼 "문의 사항"으로 띄어쓰기가 다르다. "응답 내용"(폼)과 "문의처"(열)는 일치. 검색 라벨 "업종명"이 코드도 받는다 | `qnaList.html:133,306`, `qnaRegist.html` |
| 기간 라벨 | 화면 라벨은 "기간"인데 대상은 수정일자(접근성 이름에만 표시) | `qnaList.html:145,149` |
| 날짜선택기 | 월·요일이 영문("Jan…", "Su…")이고 나머지는 한국어 | `qnaList.html:506-507` |
| 확인 문구 | "삭제 하시겠습니까?", "삭제 취소 되었습니다.", "취소 되었습니다." — "하시겠습니까"는 붙여 쓰나 "삭제 취소 되었습니다"는 띄어 쓴 형태 | `qnaDetail_sample1.html:238`, `qna.js` 속성 `data-text-*` |
| 취소 확인 | 취소 시 입력한 내용이 있어도 경고 없이 "취소 되었습니다." 후 이동 | `qna.js:778-786` |
| 모달 확정 | 참고 법령 0건 확정 불가(폼은 0건 허용) | `qnaRegist.html:159`, `report-law-modal.js:541-544` |
| 정렬 방향 | "No 오름차순"이 최신순이라 일반 직관과 반대 | `list_sort_no_desc.html`, `qnaList.html:166-167` |
| 행 클릭 | 가운데 클릭은 문의 사항 링크에서만 동작, 행은 키보드 포커스 불가 | `qna-list.js:92-108` |
| 질문 줄바꿈 | 질문 안의 줄바꿈이 `title` 속성에 그대로 들어가고 목록은 한 줄 말줄임 | `qnaList.html:388-390`, `qna.css:29` |

## 8. 엔드포인트·파라미터

| 경로(`/pps-industry` 기준) | 메서드 | 파라미터 | 응답 | 쓰기 | 근거 |
|---|---|---|---|---|---|
| `/qna/qnaList.do` | GET | `question`, `industry`, `from`, `to`(YYYY-MM-DD), `sort`(no, contact, code_4, industry_name, question, created_by, updated_date), `order`(asc/desc), `size`(10/30/50/100), `page`[추정] | HTML | 아니오 | `qnaList.html:128-189,219-351` |
| `/qna/qnaDetail.do` | GET | `qnaId` | HTML (숨은 `data-if-*`) | 아니오 | `qnaDetail_sample1.html:121` |
| `/qna/qnaRegist.do` | GET | 없음 | HTML | 아니오 | `qnaRegist.html:119` |
| `/qna/qnaModify.do` | GET | `qnaId` | HTML (값 채움) | 아니오 | `b_qna/modify_sample1.html:119-125` |
| `/qna/qnaRegulations.do` | GET | `industryId` | JSON(5.2) | 아니오 | `qna.js:450` |
| `/qna/qnaInsert.do` | POST | JSON(5.3.3) | JSON `{ok,message,qna_id,gone}` | 예 | `qnaRegist.html:124`, `qna.js:807` — 호출 안 함 |
| `/qna/qnaUpdate.do` | POST | JSON + `qna_id`,`if_seq_no`,`if_primary_term` | 같음 | 예 | `modify_sample1.html:124` — 호출 안 함 |
| `/qna/qnaDelete.do` | POST | JSON `{qna_id, if_seq_no, if_primary_term}` | `{ok,message,gone}` | 예 | `qna.js:207-211` — 호출 안 함 |
| `/report/aiReportIndustrySearch.do` | GET | `keyword` | `{keyword,total,items[]}` | 아니오 | `qna.js:585`, `indsearch_medical.json` |
| `/report/aiReportLawSearch.do` | GET | `keyword` | `{keyword,items[],truncated,source}` | 아니오 | `report-law-modal.js:501` |
| `/report/aiReportLawOutline.do` | GET | `lawId`, `mst`, `field` | `{law, sections[{section, items[]}], source}` | 아니오 | `report-law-modal.js:220` |
| `/report/aiReportLawUnit.do` | GET | `lawId`, `mst`, `unitKey` | `{unit_key,label,title,section,text,files{hwp,pdf},source}` | 아니오 | `report-law-modal.js:463` |
| `/report/aiReportLawFile.do` | GET | `lawId`, `mst`, `unitKey`, `type`(hwp/pdf) | 파일(서버 중계) | 아니오 | `report-law-modal.js:383-385` |

- [관찰] 요청 헤더는 JSON GET 에 `Accept: application/json`, `credentials: same-origin`(`qna.js:68`). 세션 쿠키 `JSESSIONID`(Path=/pps-industry, HttpOnly)가 응답 헤더에 있다(`a_qna/detail_sample2.hdr`).
- [관찰] 쓰기 응답 계약: `{ok:boolean, message:string, qna_id:string, gone:boolean}`(`qna.js:183`). 오류도 JSON 이어야 하고 아니면 연결 실패 문구가 나온다.

## 9. 데이터 모델과 재구축용 스키마 초안

관찰한 필드(저장 JSON·화면·정렬 키)에서 재구성한 것이다. 칼럼 이름·형은 제안이며 [추정]이다.

```mermaid
erDiagram
    QNA_POST {
        string qna_id PK "qna-uuid 또는 qna-sample-N"
        int no "목록 번호 (등록 순)"
        string contact "문의처, 최대 100, null 허용"
        string industry_id FK "industry-uuid, null 허용"
        string question "필수, 최대 2000"
        string answer "필수, 최대 10000"
        string created_by "작성자 계정"
        date updated_date "수정일자"
        int version "낙관적 잠금 (if_seq_no 대체)"
        boolean is_sample "표본/시험 구분 (신규)"
    }
    QNA_REFERENCE_LAW {
        string qna_id FK
        int ord "표시 순서"
        string unit_key "법령ID:조번호 형식"
        string mst "법령 개정판, null 허용"
        string label "법령명 - 조문표시"
    }
    INDUSTRY {
        string industry_id PK
        string code_4
        string name
        string status "active 또는 deleted"
        string notes "기타메모"
        string related_text "관련규정 원본 글"
    }
    INDUSTRY_REGULATION {
        string industry_id FK
        string kind "basis 또는 related"
        string unit_key
        string label
    }
    LAW_UNIT {
        string unit_key PK
        string law_id
        string mst
        string section "본문 부칙 별표 서식"
        string label
        string title
        text body
    }
    LAW {
        string law_id PK
        string mst
        string law_name
        string kind
        date effective_date
        string authority
    }
    QNA_POST }o--o| INDUSTRY : "업종 연결"
    QNA_POST ||--o{ QNA_REFERENCE_LAW : "참고 법령"
    QNA_REFERENCE_LAW }o--|| LAW_UNIT : "조문 참조"
    INDUSTRY ||--o{ INDUSTRY_REGULATION : "근거 관련규정"
    INDUSTRY_REGULATION }o--|| LAW_UNIT : "조문 참조"
    LAW ||--o{ LAW_UNIT : "조문"
```

설계 메모:
- [관찰] `unit_key` 형식: 본문 `<law_id>:<6자리 조번호>::`(예 `1808:000900::` = 제9조, `…:000602` = 제6조의2 로 보임), 별표 `<law_id>:B<6자리>`(예 `9740:B000700` = 별표 7), 행정규칙 `adm:<번호>`(`a_qna/reg_*.json`, `lawunit_9740_B000700.json`). 별표 7의3 등의 가지 번호 규칙은 [미확인].
- [관찰] 참고 법령은 태그 라벨(`법령명 - 조문표시(제목)`)이 화면에 쓰이므로 `label` 을 저장 시점 복사본으로 두거나 `LAW_UNIT` 과 조인해 그린다. 원본은 어느 쪽인지 [미확인](상세 HTML 에는 라벨만, 수정 폼에는 `data-unit-key` + `data-label` 둘 다 있다 — `modify_sample1.html:251`).
- `QNA_POST.version` 은 정수 증가(수정 때마다 +1). 원본의 `if_seq_no`+`if_primary_term` 두 값 대신 하나로 단순화할 수 있다. 화면 호환을 위해 필드명을 유지할지는 결정 사항이다.
- 인덱스: 정렬 키 7개 + 검색 대상(질문, 업종 코드·이름, 수정일자). 검색 범위를 답변까지 넓힐지는 결정 사항이다(11장).

## 10. 점검 결과·이슈

| ID | 심각도 | 내용 | 근거 | 권고 |
|---|---|---|---|---|
| QNA-01 | high | 등록·수정·삭제에 로그인·권한 확인이 화면·JS 에 없다. 삭제는 확인 대화상자 하나뿐이고 작성자 `pps-dev`·`pps-reviewer` 는 고정 문자열로 보인다. 서버 측 확인 여부는 쓰기 금지로 미확인 | `qna.js:203-217`, `README.md`(로그인 없음), `qnaList.html:367-` | 재구축은 폐쇄망이라도 작성·수정·삭제를 역할로 나누고 작성자·수정자·시각을 서버가 기록 |
| QNA-02 | high | 규정 패널·법령 모달이 법제처 API(`source:law_api`)에 의존하고, 실패 시 서버 수집본(`local`)을 보인다. 별표·서식 파일은 서버가 중계한다. 폐쇄망에는 외부 연결이 없다 | `a_qna/reg_*.json`, `lawsearch_medical.json`, `report-law-modal.js:7`, `qna.js:420` | 법령·조문·별표 파일을 사전 적재한 로컬 법령 저장소를 제공(11장) |
| QNA-03 | medium | 8건 중 5건은 표본, 1건은 시험 글이다. 표본 표시가 없고 시험 글이 목록 맨 위(No 1)에 있다 | `qnaList.html:361-369`, `a_qna/detail_uuid_fe8e.html` | 이관하지 말고 새 시스템은 빈 상태로 시작하거나 시드는 `is_sample` 표시. 필요하면 표본만 개발용으로 분리 |
| QNA-04 | medium | 실제 글 2건이 미완결이다. 7603 응답은 1,231자에서 문장 중간("재")에 끊겼고 질문(면허 취소)과 응답(벌금형)이 어긋난다. 97fc 응답은 도입 한 문장뿐으로 "수강생 1명 이하" 질문에 답이 없다. 업종명(경량항공기)과 법령명(초경량비행장치)도 다르다 | `a_qna/detail_uuid_7603.html`, `detail_uuid_97fc.html` | 응답 길이·미완결 점검, 저장 전 미리보기, 답변 상태(초안/확정) 도입 검토 |
| QNA-05 | medium | 검색이 질문 글자만 대상이고 답변·참고 법령·업종 DB 기타메모는 보지 않는다. 문장형 질의는 0건이다. 지식베이스 용도 대비 찾기 어렵다 | `list_q_inclusion.html`(0건), `list_q_natural.html`(0건), `detail_sample3.html` | 질문+응답(+법령명) 통합 검색, 형태소/부분 일치 도입 여부를 결정(11장) |
| QNA-06 | low | 상세 화면에 등록일·수정일·작성자·버전이 보이지 않는다. 수정일자는 목록에만 있고 등록일은 어디에도 없다 | `qnaDetail_sample1.html:128-218` | 상세에 작성자·등록일·수정일 표시 |
| QNA-07 | medium | 참고 법령 모달은 0건 [선택]을 막는데(알림 "참고법령을 선택해주세요.") 폼은 0건 저장을 허용한다. 최대 30개는 모달에서만 검사한다 | `qnaRegist.html:159-160`, `report-law-modal.js:539-553`, `qna.js:769` | 한쪽으로 규칙 통일. 서버가 최대 30개를 다시 검사 |
| QNA-08 | low | 수정 화면 제목·`<title>` 이 "민원 Q&A 조회", 버튼이 "게시글 등록" | `b_qna/modify_sample1.html:23,117,262-263` | 수정 화면에는 "민원 Q&A 수정", "저장" |
| QNA-09 | low | 낙관적 잠금 값 `if_seq_no`/`if_primary_term` 이 HTML 에 노출되고 Elasticsearch/OpenSearch 용어다. 충돌·삭제 응답 문구는 미확인 | `qnaDetail_sample1.html:121`, `qna.js:204-211,802-806` | 정수 `version` 하나로 단순화, 충돌 시 409 + 안내 문구 정의 |
| QNA-10 | low | 자유 입력 칸에 개인 정보 입력 금지 안내와 마스킹이 없다 | `qnaRegist.html:166,222,230` | 안내 문구와 저장 전 정규식 경고(전화·이메일·주민번호) 검토 |
| QNA-11 | low | 행 클릭의 가운데 버튼은 링크 셀에서만 되고, `tr` 은 키보드 포커스가 안 된다 | `qna-list.js:4,92-108` | 모든 행에 실제 링크, 또는 행 전체를 `<a>` 로 |
| QNA-12 | low | "No 오름차순 = 최신순"이라 정렬 라벨이 직관과 반대. 기본 정렬이 수정일 순도 아니다 | `qnaList.html:166-167`, `list_sort_no_desc.html` | 기본 최신순을 "최신순" 으로 명시하거나 기본 정렬을 수정일 내림차순으로 |
| QNA-13 | low | 날짜선택기 월·요일이 영문이다(공용 부품) | `qnaList.html:506-507` | 한글 월·요일 문구 |
| QNA-14 | info | Q&A 가 업종 DB·AI 리포트·대시보드와 단방향이다. 업종 상세에서 관련 Q&A 로 가는 길이 없다. 업종이 삭제돼도 Q&A 는 남는다 | `root.html:83-97`, `qna.js:417-419` | 업종 상세에 "관련 Q&A" 링크 검토. 업종 삭제 시 처리 규칙 결정 |
| QNA-15 | low | 취소가 입력 내용이 있어도 확인 없이 "취소 되었습니다." 후 이동한다(저장되지 않은 내용 손실) | `qna.js:778-786` | 변경이 있을 때만 이탈 확인 |
| QNA-16 | info | 업종 DB 기타메모에 오탈자("토목송사업")가 있고 Q&A 응답이 그 내용을 푼 글이다 | `a_qna/reg_0001.json` `notes` | 이관 시 업종 DB 데이터 교정 대상으로 전달 |

## 11. 폐쇄망 재구축 시사점

### 11.1 반드시 제공할 것

1. 게시판형 Q&A CRUD 5화면(목록·상세·등록·수정·삭제)과 쓰기 계약 `{ok, message, qna_id, gone}`. 필드는 문의처(≤100), 업종(선택), 문의 사항(필수 ≤2,000), 응답 내용(필수 ≤10,000), 참고 법령(≤30), 작성자, 수정일자, 버전.
2. 목록: 문의사항·업종(코드/이름 한 칸)·수정일자 기간 필터, 7개 열 정렬, 보기 건수 10/30/50/100, 쪽 이동, 행 클릭 이동(Ctrl/Meta/Shift 는 새 탭), 이전 검색 상태로 [목록으로] 복귀.
3. 업종 연결: 업종 선택 검색 팝업(코드+이름), `industry_id` 저장, 상세·등록·수정 화면에서 업종별 근거규정·관련규정·기타메모 패널. 업종 DB 의 데이터와 연결되므로 업종 DB 영역 문서와 키(`industry_id`) 정합이 필요하다.
4. 참고 법령 추가 모달: 법령 검색 → 목차(본문/부칙/별표) → 조문 체크 → 원문 미리보기 + 별표·서식 PDF/HWP. 이 모달은 AI 리포트와 공용이므로 한 번 구현해 두 곳에서 쓴다.
5. 낙관적 잠금(버전 비교)과 삭제 확인·취소·알림 흐름, 응답 복사하기(http 사내 주소에서도 동작하는 대체 복사).
6. 법령 데이터의 로컬 저장소: 법령 목록·개정판(`mst`)·조문 본문·별표 텍스트·PDF/HWP 파일·소관 부서 정보. 규정 패널·모달 모두 이것으로 동작하게 하고 `source` 는 항상 `local` 이다.

### 11.2 피할 것

- 표본 5건과 시험 글을 운영 데이터로 가져오지 않는다(QNA-03). 시드가 필요하면 표시를 달거나 분리한다.
- 외부 인터넷(법제처, CDN, 웹 폰트)을 런타임에 호출하지 않는다. 상세 법령 파일 링크 `files.hwp/pdf` 가 law.go.kr 주소로 내려오므로 그대로 노출하지 않고 로컬 파일로 바꾼다(`lawunit_9740_B000700.json`).
- Elasticsearch 용어(`if_seq_no`, `if_primary_term`)를 API 계약에 그대로 복제하지 않는다. 저장소 변경에 종속되게 된다(QNA-09).
- 인증 없는 쓰기(QNA-01)와 글자만 맞추는 질문 전용 검색(QNA-05)을 그대로 이식하지 않는다.
- 원본 JS·CSS·HTML 은 개발사·발주기관 산출물이다. 복사해 쓰지 않고 동작·마크업 요구만 참고한다(`README.md`).

### 11.3 결정이 필요한 것

| 결정 | 선택지 | 근거·영향 |
|---|---|---|
| 저장소 | 관계형 DB(Podman 의 PostgreSQL 등)로 단순화 vs 원본처럼 검색 엔진 | 글 수가 적은 지식베이스(8건)지만 검색 확장을 고려하면 전문 검색 필요. `version` 컬럼으로 잠금 대체 가능 |
| 검색 범위 | 질문만(현행) vs 질문+응답+법령명 | QNA-05. 형태소 분석기 포함 여부 |
| 인증·권한 | 로그인 도입, 역할(작성자/검토자/조회) | QNA-01. 작성자 계정 값 `pps-dev`/`pps-reviewer` 의 의미를 확인해야 한다 |
| 법령 데이터 공급 | 사전 덤프 적재 vs 주기 반입 | QNA-02. 개정 반영 주기, `mst` 개정판 이력 보존 여부 |
| 표본 이관 | 이관 안 함 vs 개발용 시드 | QNA-03 |
| 업종 삭제 시 Q&A | 남김(현행, 경고 문구) vs 연결 해제 | QNA-14 |
| 참고 법령 저장 | 조문 참조만(현행 `unit_key` + 선택적 `mst`) vs 라벨·본문 스냅샷 | 법령 개정 시 과거 답변의 근거 보존 여부 |
| AI 활용 | 도입 안 함(현행) vs 유사 질문 추천·답변 초안 | 폐쇄망 모델 운용 여부와 연동. 본 영역은 현재 AI 없음 |
| 번호 체계 | `no` 저장 값 vs 목록 순번 | 4.4 [미확인]. 삭제 후 번호 정책 |

## 12. 미확인·열린 질문

1. 서버 측 검증(필수·길이·참고 법령 개수), 충돌·이미 삭제된 글에 대한 응답 문구, 삭제가 논리 삭제인지(쓰기 금지로 확인 불가).
2. No 번호가 저장 값인지 계산 값인지, 삭제 시 재번호 여부.
3. 질문 검색의 정확한 일치 방식(AND/OR, 공백·대소문자, 형태소 처리 여부)과 업종 입력 칸이 코드 부분 일치까지 되는지.
4. 목록 2쪽 이상의 쪽 번호 파라미터 이름(`page` 추정)과 보기 건수별 동작.
5. 업종 이름·코드를 목록이 저장 값으로 보이는지 업종 DB 와 조인해 보이는지(업종명 변경 시 반영 여부).
6. 작성자(`pps-dev`/`pps-reviewer`)가 어디서 채워지는지. 로그인이 없는데 작성자가 있는 이유.
7. 7603 응답이 끊긴 것이 입력 때문인지 서버 절단 때문인지.
8. 수정 화면의 저장 동작이 변경 없는 글에도 `수정일자`·버전을 올리는지.
9. 이 메뉴의 이용 대상(조달청 내부 담당자만인지, 지방조달청·업체 담당자도인지). 접근 통제 정보가 없다.
10. 업종 삭제 상태(`deleted`)의 업종으로 연결된 Q&A 실제 사례(수집 범위에서는 없음).

## 부록. 근거 파일 목록

`_수집원본` 기준.

- 화면: `qnaList.html`, `qnaDetail_sample1.html`, `qnaRegist.html`, `a_qna/detail_sample2~5.html`, `a_qna/detail_uuid_7603.html`, `a_qna/detail_uuid_97fc.html`, `a_qna/detail_uuid_fe8e.html`, `b_qna/modify_sample1.html`(이번에 수집)
- 목록 실험: `a_qna/list_ind_code3935.html`, `list_ind_name_medical.html`, `list_period_dec.html`, `list_q_inclusion.html`, `list_q_medical.html`, `list_q_natural.html`, `list_sort_no_desc.html`, `list_sort_updated_asc.html`
- JSON: `a_qna/reg_0001.json`, `reg_3935.json`, `reg_6943.json`, `indsearch_medical.json`, `lawsearch_medical.json`, `lawoutline_9740.json`, `lawunit_9740_B000700.json`
- 코드: `qna.js`, `qna-list.js`, `report-law-modal.js`, `qna.css`
- 기타: `README.md`(수집 규칙·로그인 없음), `root.html`(메뉴), `b_qna/requests.log`(이번 요청 1건)
- 응답 헤더: `a_qna/*.hdr`(세션 쿠키, `application/json;charset=UTF-8`)

-- AI 리포트 '업종 관련 법령' 탭의 제정ㆍ개정 이유. 법제처 본문 응답에 들어 있으면 조문을 가져올 때 함께 저장한다.
alter table law_version add column if not exists revision_reason text;

-- 업종 이름의 뜻 벡터(임베딩). 바뀐 조문과 뜻이 가까운 업종을 찾는 데 쓴다.
-- 업종 2,900여 건이라 벡터 확장 없이 bytea 로 두고 프로그램에서 비교한다.
create table industry_embed (
    code4      char(4)      primary key,
    model      varchar(100) not null,
    text_hash  char(32)     not null,
    vec        bytea        not null,
    updated_at timestamptz  not null default now()
);

-- 가족 계정: 사람마다 좋아요 · 보고 싶어요 · 봤어요 · 구독 OTT를 따로 둔다.
-- 지금까지 쌓인 표시는 첫 계정(id 1, 주인)으로 옮긴다. 주인 아이디 · 비밀번호는 서버가 뜰 때 정한다(OwnerAccountInitializer).
create table app_user (
    id            bigserial   primary key,
    username      text        not null unique,     -- 소문자 · 숫자 · _
    display_name  text        not null,
    password_hash text,                            -- null이면 아직 로그인할 수 없다
    created_at    timestamptz not null default now()
);
insert into app_user (id, username, display_name) values (1, 'owner', '나');
select setval('app_user_id_seq', 1);

alter table user_reaction add column user_id bigint not null default 1 references app_user (id) on delete cascade;
alter table user_reaction alter column user_id drop default;
alter table user_reaction drop constraint user_reaction_pkey, add primary key (user_id, title_id);

alter table user_watchlist add column user_id bigint not null default 1 references app_user (id) on delete cascade;
alter table user_watchlist alter column user_id drop default;
alter table user_watchlist drop constraint user_watchlist_pkey, add primary key (user_id, title_id);

alter table user_watched add column user_id bigint not null default 1 references app_user (id) on delete cascade;
alter table user_watched alter column user_id drop default;
alter table user_watched drop constraint user_watched_pkey, add primary key (user_id, title_id);

alter table user_subscription add column user_id bigint not null default 1 references app_user (id) on delete cascade;
alter table user_subscription alter column user_id drop default;
alter table user_subscription drop constraint user_subscription_pkey, add primary key (user_id, provider_id);

-- "로그인 상태 유지" 토큰 (Spring Security JdbcTokenRepositoryImpl 형식). 서버를 다시 켜도 로그인이 풀리지 않는다.
create table persistent_logins (
    username  varchar(64) not null,
    series    varchar(64) primary key,
    token     varchar(64) not null,
    last_used timestamp   not null
);

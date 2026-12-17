-- 새 로컬 볼륨에서만 실행한다. 앱에는 클러스터 관리자 권한을 부여하지 않는다.
\getenv app_password BATON_DB_PASSWORD
CREATE ROLE baton LOGIN PASSWORD :'app_password';
ALTER DATABASE baton OWNER TO baton;

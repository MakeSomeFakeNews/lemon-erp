-- 由官方 PostgreSQL 容器在空数据卷中执行。后端使用独立的普通角色建表和运行工作流。
\set ON_ERROR_STOP on
\getenv app_password DB_PASSWORD
BEGIN;
CREATE ROLE lemon LOGIN PASSWORD :'app_password';
GRANT USAGE, CREATE ON SCHEMA public TO lemon;
SET LOCAL ROLE lemon;
\ir ../sql/init-postgresql.sql
COMMIT;

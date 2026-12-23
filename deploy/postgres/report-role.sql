-- The read-only role of «گزارش‌های سفارشی» (docs/sql-reports.md). Run once, as a superuser, in the
-- application's own database, then set the password below in app.env:
--
--   psql -U postgres -d offline_first_db -v app=offline_first_app -v password='…' -f report-role.sql
--
--   app       the role the application connects as (SPRING_DATASOURCE_USERNAME)
--   password  the new role's password (APP_SQL_REPORTS_DATASOURCE_PASSWORD)
--
-- Safe to run again: it changes the password and repeats the grants. It gives the new role nothing
-- but the right to connect; the application itself grants it the views, one by one.
\set ON_ERROR_STOP on
\if :{?app}
\else
  \echo 'Give the application role: -v app=offline_first_app'
  \quit 1
\endif
\if :{?password}
\else
  \echo 'Give the new password: -v password=...'
  \quit 1
\endif

BEGIN;

SELECT NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'offline_first_report') AS missing \gset
\if :missing
  CREATE ROLE offline_first_report LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
\endif
ALTER ROLE offline_first_report PASSWORD :'password' CONNECTION LIMIT 10;

-- A second wall behind the application's own limits.
ALTER ROLE offline_first_report SET default_transaction_read_only = on;
ALTER ROLE offline_first_report SET statement_timeout = '10min';
ALTER ROLE offline_first_report SET temp_file_limit = '4GB';
ALTER ROLE offline_first_report SET search_path = report, pg_catalog;

SELECT current_database() AS db \gset
GRANT CONNECT ON DATABASE :"db" TO offline_first_report;

-- The schema belongs to whoever runs the migrations, because that role has to be able to empty it
-- before one (the owner of public.users); the application may create in it.
SELECT pg_get_userbyid(relowner) AS owner FROM pg_class WHERE oid = 'public.users'::regclass \gset
CREATE SCHEMA IF NOT EXISTS report AUTHORIZATION :"owner";
ALTER SCHEMA report OWNER TO :"owner";
REVOKE ALL ON SCHEMA report FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA report TO :"app";

COMMIT;
\echo 'Done. Set APP_SQL_REPORTS_ENABLED=true and APP_SQL_REPORTS_DATASOURCE_PASSWORD, then restart the application.'

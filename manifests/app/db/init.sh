#!/usr/bin/env bash
set -euo pipefail

# Terraform이 넘긴 주소와 포트로 접속하고, 관리자의 초기 접속에는 설정된 DB를 사용한다. 기본값은 shop이다.
export PGHOST="$RDS_HOST" PGPORT="$RDS_PORT" PGSSLMODE=require PGCONNECT_TIMEOUT=10
admin_user=$(cat /bootstrap/admin-username)
admin_password=$(cat /bootstrap/admin-password)

# RDS가 접속 요청을 받을 수 있을 때까지 확인한다.
ready=false
for attempt in {1..20}; do
  if PGPASSWORD="$admin_password" psql -XqAt -U "$admin_user" -d "$RDS_BOOTSTRAP_DB" \
      -c 'SELECT 1' >/dev/null 2>&1; then
    ready=true
    break
  fi
  sleep 3
done
if [[ "$ready" == false ]]; then
  echo "Could not sign in to the RDS bootstrap database" >&2
  exit 1
fi

for password_file in /bootstrap/eks_shop_*.password; do
  database=$(basename "$password_file" .password)
  export SHOP_DB_PASSWORD
  SHOP_DB_PASSWORD=$(cat "$password_file")

  # 기존 DB의 소유자를 확인하고, 빠진 DB와 계정만 만든다.
  if ! PGPASSWORD="$admin_password" psql -XqAt -U "$admin_user" -d "$RDS_BOOTSTRAP_DB" \
      --set=ON_ERROR_STOP=1 --set=database="$database" >/dev/null 2>&1 <<'SQL'
\getenv database_password SHOP_DB_PASSWORD
SELECT COALESCE(
  (SELECT pg_get_userbyid(datdba) = :'database' FROM pg_database WHERE datname = :'database'),
  true
) AS expected_owner \gset
\if :expected_owner
\else
  SELECT 1 / 0;
\endif

SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'database', :'database_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'database') \gexec

-- PostgreSQL 17에서 관리자가 서비스 계정을 DB 소유자로 지정할 수 있게 한다.
GRANT :"database" TO CURRENT_USER WITH INHERIT FALSE, SET TRUE;
SELECT format('CREATE DATABASE %I OWNER %I', :'database', :'database')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = :'database') \gexec

-- 서비스 계정이 자기 DB에만 접속할 수 있도록 일반 접속 권한을 제거한다.
SET ROLE :"database";
REVOKE CONNECT ON DATABASE :"database" FROM PUBLIC;
RESET ROLE;
SQL
  then
    echo "Could not prepare DB or role for $database" >&2
    exit 1
  fi

  # 앱이 실제로 사용할 계정으로 접속할 수 있어야 Job이 성공한다.
  result=$(PGPASSWORD="$SHOP_DB_PASSWORD" psql -XqAt -U "$database" -d "$database" \
    --set=ON_ERROR_STOP=1 -c 'SELECT 1')
  if [[ "$result" != 1 ]]; then
    echo "Could not verify the service account for $database" >&2
    exit 1
  fi
  unset SHOP_DB_PASSWORD
  echo "Database connection verified for $database"
done

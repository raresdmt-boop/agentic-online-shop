#!/usr/bin/env bash
set -eo pipefail

if [ "$#" -ne 0 ] && [ "$#" -ne 2 ]; then
  echo "usage: init-env.sh                      (local .env)" >&2
  echo "       init-env.sh <public-ip> <email>  (server .env, hosts shop.<ip>.sslip.io; <email> is the optional Let's Encrypt contact, \"\" for none)" >&2
  exit 1
fi

cd "$(dirname "$0")"
if [ -f .env ]; then
  echo "$(pwd)/.env already exists, not overwriting it (it holds the generated secrets); move or delete it first, then run this again" >&2
  exit 1
fi

hex() { openssl rand -hex "$1"; }

sed -e "s|<parola-root>|$(hex 16)|" \
    -e "s|<utilizator-admin-keycloak>|admin|" \
    -e "s|<parola-admin-keycloak>|$(hex 16)|" \
    -e "s|<parola-pgvector>|$(hex 16)|" \
    -e "s|<secretul-clientului-online-shop-docs>|$(hex 24)|" \
    -e "s|<secretul-cookie-oauth2-proxy>|$(openssl rand -base64 32 | tr -- '+/' '-_')|" \
    -e "s|<secretul-clientului-online-shop-grafana>|$(hex 24)|" \
    .env.example > .env

if [ "$#" -eq 2 ]; then
  DASHED=${1//./-}
  sed -i.bak \
    -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(hex 16)|" \
    -e "s|^# COMPOSE_FILE=|COMPOSE_FILE=|" \
    -e "s|^# PUBLIC_HOST=.*|PUBLIC_HOST=shop.$DASHED.sslip.io|" \
    -e "s|^# REACT_HOST=.*|REACT_HOST=react.$DASHED.sslip.io|" \
    -e "s|^# CERTBOT_EMAIL=.*|CERTBOT_EMAIL=$2|" \
    -e "s|^# CERTBOT_STAGING=|CERTBOT_STAGING=|" \
    .env
  rm .env.bak
fi

echo ".env created in $(pwd); the generated Keycloak admin password is the KEYCLOAK_ADMIN_PASSWORD line"

#!/usr/bin/env bash
set -eo pipefail

cd "$(dirname "$0")/.."
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi
: "${KEYCLOAK_ADMIN:?set KEYCLOAK_ADMIN in .env}"
: "${KEYCLOAK_ADMIN_PASSWORD:?set KEYCLOAK_ADMIN_PASSWORD in .env}"
: "${PUBLIC_HOST:?set PUBLIC_HOST in .env}"
: "${REACT_HOST:?set REACT_HOST in .env}"

REALM=online-shop
SHOP=https://$PUBLIC_HOST
KCADM=(docker compose exec -T keycloak /opt/keycloak/bin/kcadm.sh)
export MSYS_NO_PATHCONV=1

"${KCADM[@]}" config credentials --server http://localhost:8180 --realm master \
  --user "$KEYCLOAK_ADMIN" --password "$KEYCLOAK_ADMIN_PASSWORD" >/dev/null \
  || { echo "cannot log in to Keycloak: is it running and are KEYCLOAK_ADMIN / KEYCLOAK_ADMIN_PASSWORD from .env the right ones?" >&2; exit 1; }

kc() { "${KCADM[@]}" "$@" | tr -d '\r'; }
id_of() { kc get "$1" -r "$REALM" -q "$2" --fields id --format csv --noquotes | head -n 1; }
json_array() { local out item; for item in "$@"; do out+="${out:+,}\"$item\""; done; printf '[%s]' "$out"; }
set_urls() {
  local client=$1 redirects=$2 origins=$3 logout=$4 id
  local logout_args=()
  [ -z "$logout" ] || logout_args=(-s "attributes.\"post.logout.redirect.uris\"=$logout")
  id=$(id_of clients "clientId=$client")
  [ -n "$id" ] || { echo "client $client is missing in realm $REALM; run the add-*.sh script for it first" >&2; exit 1; }
  kc update "clients/$id" -r "$REALM" -s "redirectUris=$redirects" -s "webOrigins=$origins" "${logout_args[@]}" >/dev/null
  echo "$client: $redirects"
}

SPA_REDIRECTS=$(json_array "https://$REACT_HOST/*")
SPA_ORIGINS=$(json_array "https://$REACT_HOST")

set_urls online-shop-client "$SPA_REDIRECTS" "$SPA_ORIGINS" "https://$REACT_HOST/*"
set_urls online-shop-docs "$(json_array "$SHOP/oauth2/callback")" '[]' "$SHOP/swagger-ui/index.html"
set_urls online-shop-swagger "$(json_array "$SHOP/swagger-ui/oauth2-redirect.html")" "$(json_array "$SHOP")" ''
set_urls online-shop-grafana "$(json_array "$SHOP/grafana/login/generic_oauth")" '[]' "$SHOP/grafana/"
set_urls online-shop-mcp-client "$(json_array "http://localhost/*" "http://127.0.0.1/*" "$SHOP/*")" '[]' ''

echo "Public URLs are in place in realm $REALM for $SHOP"

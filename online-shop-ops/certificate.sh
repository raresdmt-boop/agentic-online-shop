#!/usr/bin/env bash
set -eo pipefail

cd "$(dirname "$0")"
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi
: "${PUBLIC_HOST:?set PUBLIC_HOST in .env}"
: "${REACT_HOST:?set REACT_HOST in .env}"

COMPOSE=(docker compose -f docker-compose.yaml -f docker-compose.server.yaml)
DEPLOY_HOOK='cp "$RENEWED_LINEAGE/fullchain.pem" /tls/fullchain.pem && cp "$RENEWED_LINEAGE/privkey.pem" /tls/privkey.pem'

case "${1:-}" in
  obtain)
    CONTACT=(--register-unsafely-without-email)
    [ -n "${CERTBOT_EMAIL:-}" ] && CONTACT=(--email "$CERTBOT_EMAIL")
    STAGING=()
    [ "${CERTBOT_STAGING:-0}" = 1 ] && STAGING=(--staging)
    "${COMPOSE[@]}" run --rm -T certbot certonly --webroot -w /var/www/certbot \
      --cert-name "$PUBLIC_HOST" -d "$PUBLIC_HOST" -d "$REACT_HOST" \
      "${CONTACT[@]}" --agree-tos --no-eff-email --non-interactive --force-renewal \
      --deploy-hook "$DEPLOY_HOOK" "${STAGING[@]}"
    ;;
  renew)
    "${COMPOSE[@]}" run --rm -T certbot renew --no-random-sleep-on-renew "${@:2}"
    ;;
  *)
    echo "usage: certificate.sh obtain | renew [certbot options, e.g. --dry-run]" >&2
    exit 1
    ;;
esac

"${COMPOSE[@]}" exec -T nginx nginx -s reload
echo "nginx reloaded with the certificate for $PUBLIC_HOST"

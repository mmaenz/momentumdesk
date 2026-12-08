#!/bin/sh
# Certificate for the IBKR login port. Your own: put cert.pem + key.pem into the ibkr-login-tls volume
# (/etc/nginx/ibkr-tls). Otherwise a self-signed one is created once (the browser asks you to accept it).
set -e
d=/etc/nginx/ibkr-tls
if [ ! -s "$d/cert.pem" ] || [ ! -s "$d/key.pem" ]; then
  mkdir -p "$d"
  hosts="DNS:localhost,IP:127.0.0.1"
  for h in $IBKR_LOGIN_HOSTS; do
    case "$h" in
      *[!0-9.]*) hosts="$hosts,DNS:$h" ;;
      *) hosts="$hosts,IP:$h" ;;
    esac
  done
  openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -subj "/CN=MomentumDesk IBKR login" \
    -addext "subjectAltName=$hosts" -keyout "$d/key.pem" -out "$d/cert.pem" 2>/dev/null
  chmod 600 "$d/key.pem"
  echo "ibkr-tls: created a self-signed certificate for $hosts"
fi

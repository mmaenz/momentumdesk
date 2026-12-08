#!/bin/sh
# MomentumDesk installer (macOS / Linux). Downloads the code and runs ./setup.sh, or updates an existing installation:
#
#   curl -fsSL https://raw.githubusercontent.com/mmaenz/momentumdesk/main/install.sh | sh
#
# Needs only curl, tar and Docker (no git). Settings, as environment variables before `sh`:
#   MOMENTUMDESK_DIR    where to install (default: ~/momentumdesk)
#   MOMENTUMDESK_REF    branch or tag to install (default: main)
#   MOMENTUMDESK_REPO   GitHub repository "owner/name" (default: below)
#   MOMENTUMDESK_SETUP  0 = only download, don't run setup / rebuild
# e.g.  curl -fsSL …/install.sh | MOMENTUMDESK_DIR=/opt/momentumdesk sh
#
# An existing installation (with .env) is updated in place: .env, secrets/ and the database volume are kept, the
# containers are rebuilt. Everything runs inside main(), so a download cut off halfway executes nothing.
set -eu

REPO="${MOMENTUMDESK_REPO:-mmaenz/momentumdesk}"
REF="${MOMENTUMDESK_REF:-main}"
DIR="${MOMENTUMDESK_DIR:-$HOME/momentumdesk}"
SETUP="${MOMENTUMDESK_SETUP:-1}"
# for testing: a local .tar.gz or other URL instead of the GitHub tarball
TARBALL="${MOMENTUMDESK_TARBALL:-https://codeload.github.com/$REPO/tar.gz/$REF}"

if [ -t 1 ]; then bold=$(printf '\033[1m'); red=$(printf '\033[31m'); green=$(printf '\033[32m'); dim=$(printf '\033[2m'); off=$(printf '\033[0m')
else bold=; red=; green=; dim=; off=; fi
say()  { printf '%s\n' "$*"; }
fail() { printf '%sError:%s %s\n' "$red" "$off" "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || fail "$2"; }

main() {
  say "${bold}MomentumDesk installer${off}"

  need curl "curl is not installed."
  need tar "tar is not installed."
  need bash "bash is not installed (setup.sh needs it)."
  need docker "Docker is not installed: https://docs.docker.com/get-docker/"
  docker compose version >/dev/null 2>&1 || fail "'docker compose' is not available. Install Docker Desktop or the compose plugin."
  docker info >/dev/null 2>&1 || fail "Docker is not running. Start it and run the installer again."

  update=false
  if [ -f "$DIR/.env" ]; then
    [ -f "$DIR/docker-compose.yml" ] && [ -f "$DIR/setup.sh" ] || fail "$DIR has an .env but is not a MomentumDesk installation."
    update=true
  elif [ -e "$DIR" ] && [ -n "$(ls -A "$DIR" 2>/dev/null)" ]; then
    fail "$DIR exists and is not empty. Choose another folder with MOMENTUMDESK_DIR=…"
  fi

  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT INT TERM
  say "Downloading ${REPO} (${REF})…"
  case "$TARBALL" in
    http://*|https://*) curl -fsSL "$TARBALL" -o "$tmp/src.tar.gz" || fail "Download failed: $TARBALL" ;;
    *) cp "$TARBALL" "$tmp/src.tar.gz" ;;
  esac
  mkdir "$tmp/src"
  tar -xzf "$tmp/src.tar.gz" -C "$tmp/src" --strip-components=1 || fail "The download is not a valid archive."
  [ -f "$tmp/src/setup.sh" ] && [ -f "$tmp/src/docker-compose.yml" ] || fail "The download does not contain MomentumDesk."
  # never overwrite local secrets, even if a published archive contained some by mistake
  rm -rf "$tmp/src/.env" "$tmp/src/secrets"

  mkdir -p "$DIR"
  # copy over the existing files (an update keeps .env, secrets/ and other local files)
  (cd "$tmp/src" && tar -cf - .) | (cd "$DIR" && tar -xf -)
  chmod +x "$DIR/setup.sh" 2>/dev/null || true

  if [ "$update" = true ]; then
    say "${green}Updated the code in $DIR${off} ${dim}(.env, secrets/ and the database are kept)${off}"
    if [ "$SETUP" = 0 ]; then say "Rebuild with: cd $DIR && docker compose up -d --build"; return; fi
    say "Rebuilding and restarting the containers (the first native build takes several minutes)…"
    (cd "$DIR" && docker compose up -d --build)
    say "${green}Done.${off} User management: cd $DIR && ./setup.sh users"
    return
  fi

  say "${green}Downloaded to $DIR${off}"
  if [ "$SETUP" = 0 ]; then say "Set up with: cd $DIR && ./setup.sh"; return; fi
  # setup.sh asks for the administrator's login and password: it needs the terminal, not the piped download
  if [ -r /dev/tty ] && (: < /dev/tty) 2>/dev/null; then
    cd "$DIR" && exec bash ./setup.sh < /dev/tty
  fi
  say "No terminal available for the setup questions. Finish with: cd $DIR && ./setup.sh"
}

main "$@"

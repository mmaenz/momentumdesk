#!/usr/bin/env bash
# MomentumDesk setup (macOS / Linux): creates .env with fresh secrets, builds the containers and
# interactively creates the first administrator. API keys can be added or changed later under Profile.
#
#   ./setup.sh          first-time setup (on an instance that is already set up: user management)
#   ./setup.sh users    user management: list, add, reset password, change email, delete
#   ./setup.sh port [N] change the web port (default 4217) and restart the web server
#
# Accounts can only be managed here, never from the web app.
set -euo pipefail
cd "$(dirname "$0")"

bold=$'\e[1m'; dim=$'\e[2m'; red=$'\e[31m'; green=$'\e[32m'; off=$'\e[0m'
[ -t 1 ] || { bold=; dim=; red=; green=; off=; }
say()  { printf '%s\n' "$*"; }
fail() { printf '%sError:%s %s\n' "$red" "$off" "$*" >&2; exit 1; }

command -v docker >/dev/null 2>&1 || fail "Docker is not installed (https://docs.docker.com/get-docker/)."
docker compose version >/dev/null 2>&1 || fail "'docker compose' is not available. Install Docker Desktop or the compose plugin."
docker info >/dev/null 2>&1 || fail "Docker is not running."

rand_b64() { head -c "$1" /dev/urandom | base64 | tr -d '\n'; }
rand_hex() { head -c "$1" /dev/urandom | od -An -tx1 | tr -d ' \n'; }
b64() { printf '%s' "$1" | base64 | tr -d '\n'; }

say "${bold}MomentumDesk setup${off}"
say ""

# --- 1. secrets ----------------------------------------------------------------------------------
HAD_ENV=false
if [ -f .env ]; then
  HAD_ENV=true
  say "Using existing .env"
else
  sed -e "s|^POSTGRES_PASSWORD=.*|POSTGRES_PASSWORD=$(rand_hex 24)|" \
      -e "s|^JWT_SECRET=.*|JWT_SECRET=$(rand_b64 48)|" \
      .env.example > .env
  chmod 600 .env
  say "${green}Created .env with random secrets${off}"
fi

# Docker secret files (not environment variables, which `docker inspect` shows). The folder is private (700); the
# files are readable (644) so the non-root backend user in the container can read its bind mount.
mkdir -p secrets
chmod 700 secrets
if [ ! -s secrets/credentials_key ]; then
  old_key=$(grep -E '^CREDENTIALS_KEY=.+' .env | head -1 | cut -d= -f2- || true)
  if [ -n "$old_key" ]; then
    printf '%s\n' "$old_key" > secrets/credentials_key
    say "${green}Moved CREDENTIALS_KEY from .env to secrets/credentials_key${off}"
  else
    rand_b64 32 > secrets/credentials_key
    say "${green}Created secrets/credentials_key${off} ${dim}(back it up: it decrypts all stored API keys)${off}"
  fi
  unset old_key
fi
# never in both places: the environment would also expose it
if grep -qE '^CREDENTIALS_KEY=.+' .env; then
  sed -i.bak -e 's|^CREDENTIALS_KEY=.*|CREDENTIALS_KEY=|' .env && rm -f .env.bak
fi
[ -s secrets/gateway_manager_token ] || rand_b64 48 > secrets/gateway_manager_token
chmod 644 secrets/credentials_key secrets/gateway_manager_token

# --- 2. questions --------------------------------------------------------------------------------
ask() { # ask VAR "Prompt" [default] [validator-regex] [error]
  local __var=$1 prompt=$2 def=${3:-} re=${4:-} err=${5:-invalid value} v
  while true; do
    if [ -n "$def" ]; then read -r -p "$prompt [$def]: " v || exit 1; v=${v:-$def}
    else read -r -p "$prompt: " v || exit 1; fi
    v=$(printf '%s' "$v" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')
    if [ -z "$re" ] || [[ $v =~ $re ]]; then printf -v "$__var" '%s' "$v"; return; fi
    say "  ${red}$err${off}"
  done
}
ask_secret() { # ask_secret VAR "Prompt"   (optional, hidden)
  local __var=$1 v; read -r -s -p "$2: " v || exit 1; echo; printf -v "$__var" '%s' "$v"
}
yes_no() { # yes_no "Prompt" default(y/n)
  local a; read -r -p "$1 [$2]: " a || exit 1; a=${a:-$2}; [[ $a =~ ^[YyJj] ]]
}

# --- user management (./setup.sh users) -----------------------------------------------------------
EMAIL_RE='^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$'
LOGIN_RE='^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$'

# 24 characters from A-Z a-z 0-9 ? ! - _ * = with at least one of each kind
gen_password() {
  local p
  while :; do
    p=$(head -c 4096 /dev/urandom | LC_ALL=C tr -dc 'A-Za-z0-9?!_*=-')
    p=${p:0:24}
    if [ ${#p} -eq 24 ] && [[ $p == *[[:upper:]]* && $p == *[[:lower:]]* && $p == *[[:digit:]]* && $p == *[_?!*=-]* ]]; then
      printf '%s' "$p"; return
    fi
  done
}

# runs "momentum-desk users" with key=value lines from stdin; prints its OK/ERROR lines, returns its exit code
users_cmd() {
  local out rc=0
  out=$(docker compose run --rm -T --no-deps backend users 2>&1) || rc=$?
  printf '%s\n' "$out" | grep -E '^(USER|OK|ERROR|WARNING)' | while IFS= read -r line; do
    case $line in
      OK:*) say "${green}${line}${off}" ;;
      ERROR:*|WARNING:*) say "${red}${line}${off}" ;;
      *) printf '%s\n' "$line" ;;
    esac
  done || true
  return $rc
}

list_users() {
  local out
  out=$(printf 'action=%s\n' "$(b64 list)" | docker compose run --rm -T --no-deps backend users 2>&1 | grep '^USER' || true)
  if [ -z "$out" ]; then say "  ${dim}(no users)${off}"; return; fi
  printf '  %s%-20s %-30s %-6s %-11s %s%s\n' "$bold" "LOGIN" "EMAIL" "ROLE" "CREATED" "NAME" "$off"
  printf '%s\n' "$out" | while IFS=$'\t' read -r _ login email role name must created; do
    printf '  %-20s %-30s %-6s %-11s %s%s\n' "$login" "$email" "$role" "$created" "$name" \
      "$([ "$must" = yes ] && printf ' %s(must change password)%s' "$dim" "$off")"
  done
}

show_password() { # show_password login password
  say ""
  say "  ${bold}Initial password for $1:${off}  ${bold}$2${off}"
  say "  ${dim}Shown only now. Hand it over securely (not by plain e-mail); it must be changed at the first login.${off}"
  say ""
}

add_user() {
  local login name email role=USER pw
  ask login "Login name" "" "$LOGIN_RE" "3-32 characters: letters, digits, . _ -"
  login=$(printf '%s' "$login" | tr '[:upper:]' '[:lower:]')
  ask name "Name" "" '^.{1,100}$' "required (max. 100 characters)"
  ask email "Email" "" "$EMAIL_RE" "not a valid email address"
  yes_no "Administrator (can manage instance API keys and news sources)?" n && role=ADMIN
  pw=$(gen_password)
  if { echo "action=$(b64 add)"; echo "username=$(b64 "$login")"; echo "displayName=$(b64 "$name")"
       echo "email=$(b64 "$email")"; echo "role=$(b64 "$role")"; echo "password=$(b64 "$pw")"; } | users_cmd; then
    show_password "$login" "$pw"
  fi
  pw=""
}

reset_password() {
  local login pw
  ask login "Login name of the user" "" "$LOGIN_RE" "3-32 characters: letters, digits, . _ -"
  login=$(printf '%s' "$login" | tr '[:upper:]' '[:lower:]')
  say "${red}Note:${off} broker API keys are encrypted with the user's own password. A reset ${bold}deletes${off} the stored"
  say "broker keys of '$login'; they are told at their next login to enter them again (Profile → Broker connections)."
  yes_no "Reset the password of '$login'? They are signed out everywhere" n || return 0
  pw=$(gen_password)
  if { echo "action=$(b64 edit)"; echo "username=$(b64 "$login")"; echo "password=$(b64 "$pw")"; } | users_cmd; then
    show_password "$login" "$pw"
  fi
  pw=""
}

change_email() {
  local login email
  ask login "Login name of the user" "" "$LOGIN_RE" "3-32 characters: letters, digits, . _ -"
  login=$(printf '%s' "$login" | tr '[:upper:]' '[:lower:]')
  ask email "New email" "" "$EMAIL_RE" "not a valid email address"
  { echo "action=$(b64 edit)"; echo "username=$(b64 "$login")"; echo "email=$(b64 "$email")"; } | users_cmd || true
}

delete_user() {
  local login confirm
  ask login "Login name of the user to delete" "" "$LOGIN_RE" "3-32 characters: letters, digits, . _ -"
  login=$(printf '%s' "$login" | tr '[:upper:]' '[:lower:]')
  say "${red}This deletes '$login' with all of their data (journal, broker connections, alerts, AI settings).${off}"
  read -r -p "Type the login name again to confirm: " confirm || return 0
  if [ "$confirm" != "$login" ]; then say "  ${dim}not deleted${off}"; return 0; fi
  { echo "action=$(b64 delete)"; echo "username=$(b64 "$login")"; } | users_cmd || true
}

user_menu() {
  docker compose up -d --wait db >/dev/null
  while :; do
    say ""
    say "${bold}User management${off}"
    say "  1) List users   2) Add user   3) Reset password   4) Change email   5) Delete user   q) Quit"
    local choice
    read -r -p "Choose: " choice || exit 0
    case $choice in
      1) list_users ;;
      2) add_user ;;
      3) reset_password ;;
      4) change_email ;;
      5) delete_user ;;
      q|Q|"") exit 0 ;;
      *) say "  ${red}enter 1-5 or q${off}" ;;
    esac
  done
}

# --- web port (./setup.sh port [N]) --------------------------------------------------------------
DEFAULT_PORT=4217
env_get() { { grep -E "^$1=" .env 2>/dev/null || true; } | tail -1 | cut -d= -f2-; }
env_set() { # env_set KEY VALUE: replace the line in .env, or append it
  local tmp; tmp=$(mktemp "${TMPDIR:-/tmp}/md-env.XXXXXX")
  if grep -qE "^$1=" .env; then
    awk -v k="$1" -v v="$2" 'index($0, k "=") == 1 { print k "=" v; next } { print }' .env > "$tmp"
  else
    cat .env > "$tmp"; printf '%s=%s\n' "$1" "$2" >> "$tmp"
  fi
  cat "$tmp" > .env; rm -f "$tmp"   # rewrite in place: keeps the file's owner and 600 permissions
}
port_in_use() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
ask_port() { # ask_port VAR current
  local __var=$1 cur=$2 p
  while true; do
    ask p "Web port (browser: http://localhost:PORT)" "$cur" '^[0-9]{1,5}$' "enter a number"
    if [ "$p" -lt 1024 ] || [ "$p" -gt 65535 ]; then say "  ${red}choose a port between 1024 and 65535${off}"; continue; fi
    # the running web server of this instance may hold the current port itself
    if [ "$p" != "$cur" ] && port_in_use "$p"; then say "  ${red}port $p is already used by another program${off}"; continue; fi
    printf -v "$__var" '%s' "$p"; return
  done
}
change_port() { # change_port [N]
  local cur new; cur=$(env_get HTTP_PORT); cur=${cur:-$DEFAULT_PORT}
  if [ -n "${1:-}" ]; then
    new=$1
    [[ $new =~ ^[0-9]{1,5}$ ]] && [ "$new" -ge 1024 ] && [ "$new" -le 65535 ] || fail "port must be a number between 1024 and 65535"
    [ "$new" = "$cur" ] || ! port_in_use "$new" || fail "port $new is already used by another program"
  else
    say "Current web port: ${bold}${cur}${off}"
    ask_port new "$cur"
  fi
  if [ "$new" = "$cur" ]; then say "Port unchanged: ${bold}http://localhost:${cur}${off}"; return; fi
  env_set HTTP_PORT "$new"
  say "${green}OK:${off} web port set to ${bold}${new}${off} in .env"
  if [ -n "$(docker compose ps -q ingress 2>/dev/null)" ]; then
    docker compose up -d --no-deps ingress >/dev/null   # only the web server; never restarts the backend
    say "Web server restarted: open ${bold}http://localhost:${new}${off}"
  else
    say "Takes effect at the next start (docker compose up -d): ${bold}http://localhost:${new}${off}"
  fi
}

if [ "${1:-}" = port ]; then
  [ -f .env ] || fail "not set up yet: run ./setup.sh first"
  change_port "${2:-}"
  exit 0
fi
if [ "${1:-}" = users ]; then
  [ -f .env ] || fail "not set up yet: run ./setup.sh first"
  user_menu
fi
if [ "$HAD_ENV" = true ]; then
  docker compose up -d --wait db >/dev/null 2>&1 || true
  existing=$(printf 'action=%s\n' "$(b64 list)" | docker compose run --rm -T --no-deps backend users 2>/dev/null | grep -c '^USER' || true)
  if [ "${existing:-0}" -gt 0 ]; then
    say "This instance is already set up (${existing} user(s))."
    say "  1) User management   2) Change web port (now $(env_get HTTP_PORT))   q) Quit"
    ask CHOICE "Choice" "1" '^[12qQ]$' "enter 1, 2 or q"
    case $CHOICE in
      1) user_menu ;;
      2) change_port ;;
    esac
    exit 0
  fi
fi

say ""
say "${bold}Web${off}"
cur_port=$(env_get HTTP_PORT); cur_port=${cur_port:-$DEFAULT_PORT}
ask_port HTTP_PORT_NEW "$cur_port"
[ "$HTTP_PORT_NEW" = "$(env_get HTTP_PORT)" ] || env_set HTTP_PORT "$HTTP_PORT_NEW"

say ""
say "${bold}Administrator account${off}"
ask NAME     "Name" "" '.+' "required"
ask USERNAME "Login name" "" '^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$' "3-32 characters: letters, digits, . _ -"
USERNAME=$(printf '%s' "$USERNAME" | tr '[:upper:]' '[:lower:]')
ask EMAIL    "Email" "" '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$' "not a valid email address"
while true; do
  read -r -s -p "Password (min. 12 characters): " PASSWORD || exit 1; echo
  if [ ${#PASSWORD} -lt 12 ]; then say "  ${red}too short${off}"; continue; fi
  read -r -s -p "Repeat password: " PASSWORD2 || exit 1; echo
  [ "$PASSWORD" = "$PASSWORD2" ] && break
  say "  ${red}passwords do not match${off}"
done

say ""
say "${bold}API keys${off} ${dim}(press Enter to skip; add or change them later under Settings → API keys)${off}"
say "${dim}Alpaca (free): market data, scanners and paper trading — https://alpaca.markets → API keys${off}"
ask ALPACA_KEY "Alpaca API key ID" ""
ALPACA_SECRET=""; ALPACA_PAPER=true
if [ -n "$ALPACA_KEY" ]; then
  while [ -z "$ALPACA_SECRET" ]; do ask_secret ALPACA_SECRET "Alpaca secret key"; done
  yes_no "Are these paper-trading keys?" y || ALPACA_PAPER=false
fi
say "${dim}Financial Modeling Prep (free): real float numbers — https://site.financialmodelingprep.com${off}"
ask_secret FMP_KEY "FMP API key"
say "${dim}Finnhub (free): shares outstanding fallback — https://finnhub.io${off}"
ask_secret FINNHUB_KEY "Finnhub API key"
say "${dim}SEC EDGAR asks every client for a contact email${off}"
ask SEC_CONTACT "Contact email for SEC requests" "$EMAIL" '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$' "not a valid email address"
say "${dim}Interactive Brokers (optional, needs the IBKR gateway container)${off}"
ask IBKR_ACCOUNT "IBKR account ID, e.g. DU1234567" "" '^([A-Za-z0-9]{4,20})?$' "letters and digits only"

say ""
say "${bold}AI news rating${off} ${dim}(reads every press release / filing and scores it 1 very negative … 5 very positive;${off}"
say "${dim} change it later under Profile → AI news rating)${off}"
say "  1) Claude (Anthropic)   2) ChatGPT (OpenAI)   3) Gemini (Google)   4) Grok (xAI)   5) Qwen (Alibaba Cloud)"
say "  6) Hugging Face   7) Brave AI (Answers API)   8) Local AI (Ollama, LM Studio)   9) Amazon Comprehend (AWS sentiment)"
say "  10) OpenRouter (many models, one key)"
say "  0) none"
say "${dim}More services can be added later under Profile → AI news rating; they are used in turn to stay within limits.${off}"
ask AI_CHOICE "Which AI should rate news?" "0" '^([0-9]|10)$' "enter 0-10"
AI_PROVIDER=none; AI_KEY=""; AI_MODEL=""; AI_BASE_URL=""; AWS_KEY_ID=""; AWS_REGION=""
case $AI_CHOICE in
  1) AI_PROVIDER=claude
     say "${dim}API key: https://console.anthropic.com/settings/keys${off}"
     say "${dim}Default model claude-opus-5-5 (most careful); claude-haiku-5-5 is much cheaper for many items.${off}"
     ask AI_MODEL "Model" "claude-opus-5-5" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name" ;;
  2) AI_PROVIDER=openai
     say "${dim}API key: https://platform.openai.com/api-keys${off}"
     ask AI_MODEL "Model" "gpt-5-mini" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name" ;;
  3) AI_PROVIDER=gemini
     say "${dim}API key: https://aistudio.google.com/apikey${off}"
     ask AI_MODEL "Model (auto = newest Gemini Flash for your key)" "auto" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name" ;;
  4) AI_PROVIDER=grok
     say "${dim}API key: https://console.x.ai (prepaid credit). grok-4.3 is cheaper, grok-4.7 most capable.${off}"
     ask AI_MODEL "Model" "grok-4.3" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name" ;;
  5) AI_PROVIDER=qwen
     say "${dim}API key: https://modelstudio.console.alibabacloud.com (international / Singapore; free quota per model for new accounts).${off}"
     ask AI_MODEL "Model" "qwen-plus" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name" ;;
  6) AI_PROVIDER=huggingface
     say "${dim}Token: https://huggingface.co/settings/tokens with 'Make calls to Inference Providers' (free: about \$0.10 per month).${off}"
     ask AI_MODEL "Model" "openai/gpt-oss-20b" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name" ;;
  10) AI_PROVIDER=openrouter
     say "${dim}API key: https://openrouter.ai/settings/keys (prepaid credit; models ending in :free cost nothing, limited per day).${off}"
     ask AI_MODEL "Model" "openai/gpt-5-mini" '^[A-Za-z0-9._:/@+~-]{1,100}$' "invalid model name" ;;
  7) AI_PROVIDER=brave
     say "${dim}API key: https://api-dashboard.search.brave.com (Answers plan). Each rating runs one billed web search.${off}"
     AI_MODEL=brave ;;
  8) AI_PROVIDER=local
     say "${dim}Any OpenAI-compatible server. Ollama on this computer: http://host.docker.internal:11434/v1${off}"
     ask AI_BASE_URL "Server URL" "http://host.docker.internal:11434/v1" '^https?://[^[:space:]]+$' "must start with http:// or https://"
     ask AI_MODEL "Model (as installed on the server, e.g. ollama pull llama3.1:8b)" "llama3.1:8b" '^[A-Za-z0-9._:/@+-]{1,100}$' "invalid model name"
     ask_secret AI_KEY "API key (Enter if the server needs none)" ;;
  9) AI_PROVIDER=comprehend
     say "${dim}Sentiment of the release text (tone, not market impact); dilution news is capped at negative.${off}"
     say "${dim}Use an IAM user with only the comprehend:DetectSentiment permission.${off}"
     ask AWS_KEY_ID "AWS access key ID" "" '^[A-Za-z0-9]{16,128}$' "letters and digits, e.g. AKIA..."
     AWS_KEY_ID=$(printf '%s' "$AWS_KEY_ID" | tr '[:lower:]' '[:upper:]')
     ask AWS_REGION "AWS region" "us-east-1" '^(us-east-1|us-east-2|us-west-2|ca-central-1|eu-west-1|eu-west-2|eu-central-1|ap-south-1|ap-southeast-1|ap-southeast-2|ap-northeast-1|ap-northeast-2)$' "Comprehend is not offered there; e.g. us-east-1, eu-central-1, eu-west-1"
     while [ -z "$AI_KEY" ]; do ask_secret AI_KEY "AWS secret access key"; done ;;
esac
if [ "$AI_PROVIDER" != none ] && [ "$AI_PROVIDER" != local ]; then
  while [ -z "$AI_KEY" ]; do ask_secret AI_KEY "API key"; done
fi

# --- 3. build and create the administrator -------------------------------------------------------
say ""
say "${bold}Building containers${off} ${dim}(a few minutes the first time)${off}"
docker compose build
docker compose up -d --wait db

say ""
say "${bold}Creating administrator${off}"
set +e
{
  echo "displayName=$(b64 "$NAME")"
  echo "username=$(b64 "$USERNAME")"
  echo "email=$(b64 "$EMAIL")"
  echo "password=$(b64 "$PASSWORD")"
  echo "secContact=$(b64 "$SEC_CONTACT")"
  echo "alpacaKey=$(b64 "$ALPACA_KEY")"
  echo "alpacaSecret=$(b64 "$ALPACA_SECRET")"
  echo "alpacaPaper=$(b64 "$ALPACA_PAPER")"
  echo "fmpKey=$(b64 "$FMP_KEY")"
  echo "finnhubKey=$(b64 "$FINNHUB_KEY")"
  echo "ibkrAccountId=$(b64 "$IBKR_ACCOUNT")"
  echo "aiProvider=$(b64 "$AI_PROVIDER")"
  echo "aiModel=$(b64 "$AI_MODEL")"
  echo "aiKey=$(b64 "$AI_KEY")"
  echo "aiBaseUrl=$(b64 "$AI_BASE_URL")"
  echo "awsKeyId=$(b64 "$AWS_KEY_ID")"
  echo "awsRegion=$(b64 "$AWS_REGION")"
} | docker compose run --rm -T --no-deps backend setup
rc=$?
set -e
unset PASSWORD PASSWORD2 ALPACA_SECRET FMP_KEY FINNHUB_KEY AI_KEY
case $rc in
  0) ;;
  3) say "${dim}Nothing changed: the instance already has users.${off}" ;;
  *) fail "creating the administrator failed (exit $rc)" ;;
esac

# --- 4. start ------------------------------------------------------------------------------------
docker compose up -d
port=$(grep -E '^HTTP_PORT=' .env | cut -d= -f2); port=${port:-$DEFAULT_PORT}
say ""
say "${green}${bold}Done.${off} Open ${bold}http://localhost:${port}${off} and sign in as ${bold}${USERNAME}${off}."
[ "$AI_PROVIDER" = local ] && say "Local AI: make sure the server is running and reachable from Docker (Ollama: OLLAMA_HOST=0.0.0.0)."
[ -n "$IBKR_ACCOUNT" ] && say "IBKR: each user gets an own gateway while signed in. Use ${bold}Log in to IBKR${off} on the dashboard (port ${IBKR_LOGIN_PORT:-4218}, self-signed certificate)."
exit 0

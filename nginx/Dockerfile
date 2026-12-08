# Build the Svelte UI, then serve it from nginx, which also acts as the ingress for /api and /ws.
FROM node:22-alpine AS ui
WORKDIR /ui
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build
# Content-Security-Policy with the hash of this build's inline bootstrap script
COPY nginx/csp-hash.mjs /csp-hash.mjs
RUN node /csp-hash.mjs build/index.html /ui/security_headers.inc

FROM nginx:1.27-alpine
RUN apk add --no-cache openssl
COPY --chmod=755 nginx/ibkr-tls.sh /docker-entrypoint.d/40-ibkr-tls.sh
COPY nginx/nginx.conf /etc/nginx/conf.d/default.conf
COPY nginx/proxy_headers.inc /etc/nginx/conf.d/proxy_headers.inc
COPY --from=ui /ui/security_headers.inc /etc/nginx/conf.d/security_headers.inc
COPY --from=ui /ui/build /usr/share/nginx/html
EXPOSE 80 443

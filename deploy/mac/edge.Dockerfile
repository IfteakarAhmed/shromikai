# Edge of the MacBook deployment (ADR-0037): nginx with the built frontend and a proxy to the backend,
# the only service with a published port (127.0.0.1:8088, which Tailscale Funnel forwards to).
FROM --platform=$BUILDPLATFORM node:24-bookworm-slim AS frontend
WORKDIR /src/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
COPY docs /src/docs
COPY eval/reports /src/eval/reports
ARG SITE_URL=
ENV SITE_URL=$SITE_URL VITE_LIVE_FALLBACK=1
RUN npx tsc --noEmit && npx vite build

FROM nginx:1.27-alpine
ARG RELEASE=dev
LABEL org.opencontainers.image.revision=$RELEASE
RUN rm -f /etc/nginx/conf.d/default.conf && mkdir -p /etc/nginx/probe /tmp/nginx
COPY --from=frontend /src/frontend/dist /usr/share/nginx/html
COPY deploy/mac/edge/nginx.conf /etc/nginx/nginx.conf
COPY deploy/mac/edge/docker-entrypoint.sh /docker-entrypoint.d/40-shromikai-probe.sh
RUN chmod +x /docker-entrypoint.d/40-shromikai-probe.sh
EXPOSE 8080

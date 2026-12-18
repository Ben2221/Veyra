# Builds the single-page application, then serves it with Nginx, which also
# forwards /api to the gateway so that the browser sees one origin.

FROM node:24.18.1-alpine3.24 AS build
WORKDIR /app
# Browsers are only needed by the end-to-end tests, which do not run here.
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
COPY package.json package-lock.json ./
# No dependency needs an install script on Linux (only fsevents, for macOS, has one).
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.30.6-alpine3.24
# The browser's only other destination: the payment provider's checkout page.
# Empty unless a provider is configured, as in the development overlay.
ENV PAYMENT_CHECKOUT_ORIGIN="" \
    GATEWAY_UPSTREAM="api-gateway:8080"
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY nginx/security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --retries=5 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1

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

# The official image, made to run without root as nginx-unprivileged does,
# because that image's releases trail the official ones by weeks.
FROM nginx:1.30.7-alpine3.24
# Security fixes of Alpine packages published since the image was built.
RUN apk upgrade --no-cache \
 && sed -i -e '/^user /d' -e 's#^pid .*#pid /tmp/nginx.pid;#' /etc/nginx/nginx.conf \
 && printf '%s\n' \
      'client_body_temp_path /tmp/client_temp;' 'proxy_temp_path /tmp/proxy_temp;' \
      'fastcgi_temp_path /tmp/fastcgi_temp;' 'uwsgi_temp_path /tmp/uwsgi_temp;' 'scgi_temp_path /tmp/scgi_temp;' \
      > /etc/nginx/conf.d/00-temp-paths.conf \
 && rm /etc/nginx/conf.d/default.conf \
 && chown -R nginx:nginx /etc/nginx/conf.d /var/cache/nginx
# The browser's only other destination: the payment provider's checkout page.
# Empty unless a provider is configured, as in the development overlay.
ENV PAYMENT_CHECKOUT_ORIGIN="" \
    GATEWAY_UPSTREAM="api-gateway:8080"
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY nginx/security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html
USER nginx
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --retries=5 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1

# Stage 1: Build
FROM node:24-alpine AS builder
WORKDIR /app
COPY package*.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VITE_API_URL
ARG VITE_ACCOUNT_LOGIN
ENV VITE_API_URL=$VITE_API_URL
ENV VITE_ACCOUNT_LOGIN=$VITE_ACCOUNT_LOGIN
RUN npm run build

# Stage 2: Serve
FROM nginx:alpine
COPY --from=builder /app/dist /usr/share/nginx/html

# The backend addresses are filled in at container start, not baked in, so the
# same image serves Compose and Kubernetes. The defaults below are the Compose
# ones, so an unchanged `docker compose up` behaves exactly as before.
#
# Against a Kubernetes cluster, where every service answers on port 80 behind
# one ingress and the ingress routes on Host: localhost:
#
#   docker run -d --name cyf-frontend --network cyf \
#     -p 5173:80 \
#     -e CYF_ACCOUNT_MANAGER=http://host.docker.internal \
#     -e CYF_GATEWAY=http://host.docker.internal \
#     -e CYF_UPSTREAM_HOST=localhost \
#     choose-your-fate-frontend
#
# --network matters: Docker only runs its DNS on a user-defined network, and
# the addresses are resolved per request. Port 5173 matters too, because
# Keycloak accepts exactly http://localhost:5173/* as the redirect address and
# account-manager builds that address from ACCOUNT_WEB_ORIGIN. Changing the
# port means changing both.
ENV CYF_ACCOUNT_MANAGER=http://account-manager:8092
ENV CYF_GATEWAY=http://gateway:8080
# Escaped, so Docker leaves it alone and nginx sees its own $proxy_host - which
# is what nginx uses when no Host header is set, i.e. the previous behaviour.
ENV CYF_UPSTREAM_HOST="\$proxy_host"
ENV CYF_RESOLVER=127.0.0.11
ENV NGINX_ENVSUBST_FILTER=^CYF_

COPY nginx.conf.template /etc/nginx/templates/default.conf.template
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]

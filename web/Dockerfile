# Build and test the app, then serve it from the unprivileged nginx image that is also the edge gateway.
FROM node:26-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm test && npm run build

FROM nginxinc/nginx-unprivileged:stable-alpine
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
# Required at start-up; see docker-compose.yml and the Helm chart for values.
# NGINX_ENTRYPOINT_LOCAL_RESOLVERS makes the image pass the container's DNS servers to the config.
ENV OIDC_AUTHORITY="" OIDC_ORIGIN="" OIDC_CLIENT_ID="forgeflow-web" \
    MACHINE_HEALTH_UPSTREAM="machine-health:8080" ASSET_REGISTRY_UPSTREAM="asset-registry:8081" \
    MAINTENANCE_UPSTREAM="maintenance:8082" NOTIFICATION_UPSTREAM="notification:8083" \
    RELIABILITY_UPSTREAM="reliability:8084" INVENTORY_UPSTREAM="inventory:8085" \
    NGINX_ENTRYPOINT_LOCAL_RESOLVERS="1"
EXPOSE 8080

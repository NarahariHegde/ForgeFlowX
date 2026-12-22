import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// In development the Vite server plays the role of the edge gateway (see nginx/default.conf.template).
const routes: Record<string, string> = {
  "/api/v1/machines": "http://localhost:8080",
  "/api/v1/recommendations": "http://localhost:8080",
  "/api/v1/assets": "http://localhost:8081",
  "/api/v1/work-orders": "http://localhost:8082",
  "/api/v1/notifications": "http://localhost:8083",
  "/api/v1/reliability": "http://localhost:8084",
  "/api/v1/parts": "http://localhost:8085",
  "/api/v1/reservations": "http://localhost:8085",
};

export default defineConfig({
  plugins: [react(), tailwindcss()],
  build: {
    // The gateway's CSP is default-src 'self': fonts and images must be files, never data: URIs.
    assetsInlineLimit: 0,
    rolldownOptions: {
      output: {
        // Libraries change less often than the app: their own chunks stay cached across releases.
        codeSplitting: {
          groups: [
            { name: "react", test: /node_modules[\\/](react|react-dom|scheduler|react-router|react-router-dom)[\\/]/, priority: 3 },
            { name: "auth", test: /node_modules[\\/](oidc-client-ts|react-oidc-context|jwt-decode)[\\/]/, priority: 2 },
            { name: "vendor", test: /node_modules[\\/]/, priority: 1 },
          ],
        },
      },
    },
  },
  server: {
    port: 3000,
    proxy: Object.fromEntries(Object.entries(routes).map(([path, target]) => [path, { target, changeOrigin: true }])),
  },
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.{ts,tsx}"],
  },
});

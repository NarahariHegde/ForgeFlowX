import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { WebStorageStateStore } from "oidc-client-ts";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { AuthProvider } from "react-oidc-context";
import { BrowserRouter } from "react-router-dom";
import { App } from "./App";
import { ApiError } from "./api/client";
import { FullPageMessage } from "./features/auth/SignInPage";
import { initTheme } from "./lib/theme";
import { ToastProvider } from "./ui/Toast";
import { TooltipProvider } from "./ui/Tooltip";
import "./styles.css";

interface RuntimeConfig {
  oidc_authority: string;
  oidc_client_id: string;
}

// Before the first paint, so a dark-mode user never sees a white flash.
initTheme();

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // Everything on screen stays current without a reload.
      refetchInterval: 15_000,
      // A 4xx will not get better by asking again.
      retry: (failures, error) => !(error instanceof ApiError && error.status < 500) && failures < 2,
    },
  },
});

async function start() {
  const root = createRoot(document.getElementById("root")!);
  try {
    // Environment-specific settings are served by the gateway, so one image runs everywhere.
    const response = await fetch("/config.json", { cache: "no-store" });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const config = (await response.json()) as RuntimeConfig;
    root.render(
      <StrictMode>
        <AuthProvider
          authority={config.oidc_authority}
          client_id={config.oidc_client_id}
          redirect_uri={window.location.origin + "/"}
          post_logout_redirect_uri={window.location.origin + "/"}
          scope="openid profile"
          automaticSilentRenew
          // Tokens live for the browser tab only; they are not written to localStorage.
          userStore={new WebStorageStateStore({ store: window.sessionStorage })}
          onSigninCallback={() => window.history.replaceState({}, document.title, window.location.pathname)}
        >
          <QueryClientProvider client={queryClient}>
            <TooltipProvider delayDuration={300}>
              <ToastProvider>
                <BrowserRouter>
                  <App />
                </BrowserRouter>
              </ToastProvider>
            </TooltipProvider>
          </QueryClientProvider>
        </AuthProvider>
      </StrictMode>,
    );
  } catch (error) {
    root.render(
      <FullPageMessage title="ForgeFlow X could not load its configuration">
        {String(error)}. Check that the gateway serves <code>/config.json</code>, then reload.
      </FullPageMessage>,
    );
  }
}

void start();

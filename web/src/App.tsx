import { LoaderCircle } from "lucide-react";
import { Suspense, lazy } from "react";
import { useAuth } from "react-oidc-context";
import { Navigate, Route, Routes } from "react-router-dom";
import { FullPageMessage, SignInPage } from "./features/auth/SignInPage";
import { AppShell } from "./layout/AppShell";
import { Skeleton } from "./ui/States";

// Each page is its own chunk: the first screen does not wait for the code of the others.
const OverviewPage = lazy(() => import("./features/overview/OverviewPage").then((m) => ({ default: m.OverviewPage })));
const MachinesPage = lazy(() => import("./features/machines/MachinesPage").then((m) => ({ default: m.MachinesPage })));
const MachinePage = lazy(() => import("./features/machines/MachinePage").then((m) => ({ default: m.MachinePage })));
const MaintenancePage = lazy(() => import("./features/maintenance/MaintenancePage").then((m) => ({ default: m.MaintenancePage })));
const AssetsPage = lazy(() => import("./features/assets/AssetsPage").then((m) => ({ default: m.AssetsPage })));
const PartsPage = lazy(() => import("./features/parts/PartsPage").then((m) => ({ default: m.PartsPage })));
const ReportsPage = lazy(() => import("./features/reports/ReportsPage").then((m) => ({ default: m.ReportsPage })));

export function App() {
  const auth = useAuth();

  if (auth.isLoading || auth.activeNavigator === "signinRedirect") {
    return (
      <FullPageMessage title="Signing in…">
        <LoaderCircle className="mx-auto size-5 animate-spin text-fg-subtle" aria-hidden />
      </FullPageMessage>
    );
  }
  if (!auth.isAuthenticated) {
    return <SignInPage onSignIn={() => void auth.signinRedirect()} error={auth.error?.message} />;
  }
  return (
    <AppShell>
      <Suspense fallback={<PageSkeleton />}>
        <Routes>
          <Route path="/" element={<OverviewPage />} />
          <Route path="/machines" element={<MachinesPage />} />
          <Route path="/machines/:machineId" element={<MachinePage />} />
          <Route path="/maintenance" element={<MaintenancePage />} />
          <Route path="/assets" element={<AssetsPage />} />
          <Route path="/parts" element={<PartsPage />} />
          <Route path="/reports" element={<ReportsPage />} />
          {/* Addresses of the previous version keep working. */}
          <Route path="/fleet" element={<Navigate to="/machines" replace />} />
          <Route path="/recommendations" element={<Navigate to="/maintenance" replace />} />
          <Route path="/work-orders" element={<Navigate to="/maintenance" replace />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </Suspense>
    </AppShell>
  );
}

function PageSkeleton() {
  return (
    <div aria-busy="true" aria-label="Loading page">
      <Skeleton className="mb-2 h-7 w-56" />
      <Skeleton className="mb-8 h-4 w-96 max-w-full" />
      <Skeleton className="h-64 w-full" />
    </div>
  );
}

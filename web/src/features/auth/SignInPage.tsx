import { CalendarClock, CircleExclamationPoint, LogIn, Siren, ThumbsUp, Wrench } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "../../ui/Button";

const STEPS = [
  { icon: Siren, title: "Detect", text: "An anomaly model watches every machine's sensors and raises an alarm when a pattern lasts." },
  { icon: ThumbsUp, title: "Decide", text: "A maintenance planner reviews the evidence and approves or rejects the recommendation." },
  { icon: CalendarClock, title: "Plan", text: "The work order is prioritised by the machine's criticality and scheduled for a technician." },
  { icon: Wrench, title: "Fix", text: "The technician starts and completes the job. Every step is recorded with who and when." },
];

/** The signed-out landing page: what the product does, and one way in. */
export function SignInPage({ onSignIn, error, busy = false }: { onSignIn: () => void; error?: string; busy?: boolean }) {
  return (
    <main className="grid min-h-dvh grid-cols-1 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]">
      <section className="flex flex-col justify-center bg-surface px-8 py-16 sm:px-16">
        <div className="mx-auto w-full max-w-sm">
          <div className="mb-10 flex items-center gap-2.5">
            <span className="grid size-9 place-items-center rounded-xl bg-accent text-sm font-bold text-accent-fg shadow-card">FX</span>
            <span className="text-lg font-semibold tracking-tight text-fg">ForgeFlow X</span>
          </div>
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Predictive maintenance, from alarm to finished work</h1>
          <p className="mt-2 text-sm text-fg-muted">Sign in with your company account. What you can do depends on your role: planners decide and schedule, technicians do the work, administrators keep the asset register.</p>
          {error && (
            <div role="alert" className="mt-6 flex gap-2.5 rounded-xl border border-danger/25 bg-danger-subtle px-4 py-3 text-sm text-danger-text">
              <CircleExclamationPoint className="mt-0.5 size-4 shrink-0" aria-hidden />
              <span>
                <span className="font-medium">Sign-in did not complete.</span> {error}
              </span>
            </div>
          )}
          <Button variant="primary" size="lg" className="mt-8 w-full" onClick={onSignIn} loading={busy}>
            <LogIn className="size-4" aria-hidden /> {error ? "Try again" : "Sign in"}
          </Button>
        </div>
      </section>
      <section className="hidden border-l border-border bg-surface-2/60 px-16 py-16 lg:flex lg:flex-col lg:justify-center">
        <p className="mb-6 text-xs font-semibold tracking-wider text-fg-muted uppercase">How it works</p>
        <ol className="relative max-w-md space-y-7">
          <span className="absolute top-5 bottom-5 left-[19px] w-px bg-border" aria-hidden />
          {STEPS.map((s, i) => (
            <li key={s.title} className="relative flex gap-4">
              <span className="z-10 grid size-10 shrink-0 place-items-center rounded-full border border-border bg-surface text-fg-muted shadow-card">
                <s.icon className="size-4.5" aria-hidden />
              </span>
              <div className="pt-1">
                <p className="text-sm font-semibold text-fg">
                  <span className="mr-1.5 text-fg-subtle tabular">{i + 1}</span>
                  {s.title}
                </p>
                <p className="mt-0.5 text-sm text-fg-muted">{s.text}</p>
              </div>
            </li>
          ))}
        </ol>
      </section>
    </main>
  );
}

export function FullPageMessage({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <main className="grid min-h-dvh place-items-center px-6">
      <div className="max-w-md text-center">
        <p className="text-sm font-medium text-fg">{title}</p>
        {children && <div className="mt-2 text-sm text-fg-muted">{children}</div>}
      </div>
    </main>
  );
}

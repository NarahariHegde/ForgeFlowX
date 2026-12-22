# Contributing

## Set up

You need Docker, Java 25, Maven, Node 24 and (for the intelligence plane) Python 3.12.

```sh
docker compose up -d --build --wait     # the whole stack, see README "Run it"
cd web && npm ci && npm run dev         # the web app with hot reload on http://localhost:3000
```

## Before you open a pull request

```sh
cd services && mvn verify                                  # Java unit and integration tests (needs Docker)
cd web && npm run typecheck && npm test && npm run build   # web
docker build --target test intelligence                    # Python
scripts/e2e-smoke.sh                                       # the whole flow against the running stack
```

CI runs the same checks on every pull request, plus code scanning.

## Conventions

- **Services** keep the hexagonal shape: `domain/` has no framework imports, `application/` holds use cases and ports,
  `adapter/` holds web, persistence and messaging. Business rules live in the domain and are repeated as database constraints.
- **Database changes** are new Flyway migrations (`V<n>__<what>.sql`); a released migration is never edited.
- **APIs and events** change compatibly: add fields, do not rename or remove them. Events carry a `schema_version`.
- **The web app** keeps workflow rules in `web/src/lib/cases.ts` (tested) and mirrors the services' role rules in
  `web/src/auth.ts`; screens only display what those modules decide. No inline styles or scripts: the gateway's CSP forbids them.
- **Line endings** are LF (enforced by `.gitattributes`).
- **Commits** say what changed and why, in the imperative ("Add work order history endpoint").

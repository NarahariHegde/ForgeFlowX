## What and why

<!-- What changes for a planner, technician, administrator or operator, and why it is needed. -->

## How it was checked

- [ ] Tests added or updated for the changed behaviour
- [ ] `mvn verify` (services), `npm run typecheck && npm test` (web) or the Python tests pass locally
- [ ] Database changes are a new Flyway migration (existing migrations are never edited)
- [ ] API or event changes are backwards compatible, or the README says how to roll them out
- [ ] Screenshots attached for UI changes (light and dark)

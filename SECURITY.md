# Security policy

## Reporting a vulnerability

Please report security problems privately through
[GitHub security advisories](https://github.com/NarahariHegde/ForgeFlowX/security/advisories/new), not as public issues.
Include what is affected, how to reproduce it, and the impact you expect. You will get an answer within a few working days.

## What is in place

- Every API call needs a signed OAuth2 access token; roles are checked by each service, not only by the UI.
- Who did something is taken from the token, never from the request body.
- The edge gateway sets a strict Content-Security-Policy and rate-limits the API.
- CI runs CodeQL, dependency review, secret scanning and an image vulnerability scan; Dependabot proposes updates weekly.
- Images run as non-root users and carry an SBOM and build provenance.

## Not for production as is

The Compose stack (`docker-compose.yml`) is a development environment: development passwords, Keycloak in dev mode,
no TLS, unauthenticated metrics and model API bound to localhost. See *Known limits* in the README.

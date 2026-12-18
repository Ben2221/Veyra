# 0014: One frontend, served by Nginx on the API's origin

**Status:** Proposed, for review by the project owner
**Date:** 2026-12-18

## Context

The brief asks for a storefront and an administrative dashboard in React and TypeScript, served by Nginx in Docker Compose. Three questions follow:

1. One application or two?
2. How does the browser reach the API, and where does it keep the access token?
3. How are the dashboard's charts drawn?

The gateway already sets a refresh cookie that is `HttpOnly`, `Secure`, `SameSite=Strict` and limited to `/api/v1/auth` ([ADR 0008](0008-token-strategy.md)). Each refresh replaces the cookie, and using a replaced one is treated as theft.

## Decision

**One application with two areas.** `/` is the storefront and `/admin` the dashboard. They share the design system, the API client and the session. The admin pages are loaded only when an administrator or warehouse manager opens them, so customers do not download them. The router refuses `/admin` to other roles, but this is a convenience: the gateway and the services enforce every role.

**Same origin through Nginx.** The frontend's Nginx serves the files and forwards `/api/` to the gateway. The Vite development server does the same. The browser therefore never makes a cross-origin call to the API, and the `SameSite=Strict` cookie works without CORS. The payment simulator is the only other origin the page may contact, which the Content-Security-Policy names explicitly.

**The access token stays in memory.** It is lost on reload, and the page then gets a new one with the refresh cookie. Because the cookie rotates, the client makes at most one refresh at a time: requests that need a token wait for the refresh in progress instead of starting their own.

**Nginx is a trusted proxy.** Behind Nginx every request reaches the gateway from one address. Nginx sends the client's address in `X-Real-IP`, and the gateway uses that header only when the connection comes from an address in `veyra.gateway.trusted-proxies`. Compose gives Nginx a fixed address on its own network for this purpose.

**Charts are written by hand in SVG.** The dashboard needs column charts and horizontal bars. A charting library would add weight and its own visual language. Each chart has a tooltip, keyboard focus and a table view.

## Consequences

- One build, one image and one set of dependencies. A storefront release also redeploys the dashboard.
- The first visit after a reload makes a refresh call before anything personal appears.
- A cross-site script could still use the API while the page is open, but it cannot steal a token that outlives the page. The Content-Security-Policy allows no inline or external scripts.
- The trusted-proxy address must be changed together with the edge network's address range.
- More chart types mean more code of our own. The two kinds in use are enough for the reports that exist.

## Alternatives considered

- **Two applications.** Separate deployments, but duplicated components and session code, and a second origin to manage. Not worth it for one team.
- **Token in `localStorage`.** Survives reloads, but any script on the page can read it.
- **The browser calls the gateway on its own origin.** Needs CORS, and the refresh cookie would become a cross-site cookie.
- **Trust `X-Forwarded-For`.** A client can write the header itself, and a proxy only appends to it, so choosing the right entry depends on the number of proxies.
- **A charting library.** Faster to start, but most of its features would be unused, and its styling would have to be overridden to match the rest of the interface.

# Public reverse-proxy deployment configuration

The existing `compose.release.yaml` still starts the localhost-only private
demonstration. The public profile is a **separate Compose project and fresh
database volume**, with no port published on the host. Nothing in either
configuration creates a DNS record or public route.

## Topology and trust

| Component | Private network(s) | Address involved in the trusted path |
| --- | --- | --- |
| PostgreSQL | database only (internal) | automatic |
| Spring Boot | database and application (internal) | 172.30.240.3 |
| Nginx | application and ingress (internal) | 172.30.240.2 / 172.30.240.18 |
| Optional Cloudflare connector | ingress and separate outbound egress | 172.30.240.19 |

The two fixed, disjoint subnets are 172.30.240.0/28 and 172.30.240.16/28.
**Check host routes and existing Docker network allocations at deployment time**;
the local verification script also rejects overlaps before creating a stack.
If they conflict, update the addresses consistently in the Compose overlays,
Nginx template and verification script.

Nginx accepts requests only from the original TCP peer 172.30.240.19. It
resolves CF-Connecting-IP only from that peer, rejects missing/malformed
addresses, wrong Host, or a visitor scheme other than HTTPS. It forwards an
explicit allowlist of app headers and its own reconstructed forwarding headers;
all other supplied headers are dropped. Tomcat trusts only the exact
172.30.240.2 source, with an explicit regex and no other trusted proxies.
The backend and DB do not publish ports. Nginx is not reachable from the LAN.

The public backend forces the exact HTTPS relying party/origin, Secure cookie
and public demo policy. Its heap/container limits, DB/connection pool sizes,
Tomcat thread/connection bounds, plus per-IP and aggregate Nginx limits protect
a resource-constrained host. CSRF session allocation is separately limited to 20/minute per
IP and 120/minute globally, with short bursts for normal login/logout/token
rotation. This does not replace the backend's independent quotas and PIN/login
limits. Approximate container memory ceilings: backend 1.5 GiB, DB 768 MiB,
Nginx 256 MiB, connector 192 MiB. Image builds are separate from runtime caps,
so use `COMPOSE_PARALLEL_LIMIT=1` on the small host.

## Reproducible private verification

On the Ubuntu host, after the complete candidate source is present:

```bash
python3 deploy/verify-public-proxy.py
```

If the local account lacks Docker access, the owner may run the **same**
command with sudo after inspecting this file; the script never invokes sudo.
It uses a generated, disposable project name, temporary test-only DB password,
fresh database volume and reserved hostname. It builds the public overlay
**without** the tunnel file, checks no host ports are bound, validates Nginx,
and runs two temporary official Python containers on the private ingress
network. The trusted mock connector has the exact connector IP; the other peer
does not. No tunnel credentials or real account information are needed.
It tests reject paths, HTTPS/cookie/CSP/cache headers, CSRF, real backend
client-specific login throttles (a test-only stricter two-failure threshold),
separate anonymous session limits, per-client/aggregate 429 responses, and the
isolated 30-minute guest flow implemented in this source release.
It also checks that an ingress-only peer cannot directly reach the backend.
No session credentials or CSRF values are printed. Cleanup is restricted to
the temporary probe containers, unique test project and its disposable volume.

The test may download official base/dependency images on the host; it never
connects to a public application endpoint. Do not run if the fixed subnets are
occupied (the script checks this before starting). Other running projects are
not stopped or modified.

## Future authorized deployment

1. Complete the private verification and review its results. Choose a real,
   exact lowercase hostname (without scheme/path/port) and ensure it matches
   the intended HTTPS WebAuthn RP. Reserve a new public-only DB password.
2. Create `.env.release` for the public project using the example, with
   `NIMBO_PUBLIC_HOST` set. Do not reuse development data. Render and validate:

   ```bash
   docker compose --env-file .env.release -f compose.release.yaml -f deploy/compose.public.yaml config --quiet
   ```

   This overlay has no external ingress or host port, and deliberately has no
   connector. The existing private project remains separate.
3. **Only after the user explicitly approves external exposure**, configure
   Cloudflare's HTTPS policy and origin route to `http://172.30.240.18:8080`
   on the connector-only network. Set origin Host header to the exact public
   hostname. Enforce HTTPS at the edge; do not attach a Worker that can alter
   trusted identity headers, and do not remove CF-Connecting-IP or enable
   Pseudo IPv4 header overwrite. Keep API and HTML responses out of CDN caches.
4. Use the authorized tunnel's official cloudflared container image pinned
   by its verified digest, with token file kept outside the repository and
   readable only by the intended container operator (0600). The connector runs
   as uid/gid 1000:1000; verify that identity matches the token owner on the
   target host rather than broadening token-file permissions. Set
   `NIMBO_CLOUDFLARED_IMAGE` to that exact digest and
   `NIMBO_TUNNEL_TOKEN_FILE` to its private path. The separate
   `deploy/compose.tunnel.yaml` file and `tunnel` profile are intentionally
   not included in the private verification or default release.
   The image and token path must be chosen by the authorized operator.
5. Before sending a link to recruiters, verify HTTPS security headers, Secure
   host-only cookie, WebAuthn origin, client separation with two remote clients,
   forged forwarded headers, 429/limit behavior, and no public backend or DB
   ports. Open the actual browser and verify login, Pix/QR camera/file import,
   credit card, loan and score screens under CSP. Review proxy errors and
   backup/restore procedures. Do not declare the public deployment ready until
   the real tunnel path and browser checks pass.

Reference: [NGINX Real IP](https://nginx.org/en/docs/http/ngx_http_realip_module.html),
[request limits](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html),
[connection limits](https://nginx.org/en/docs/http/ngx_http_limit_conn_module.html),
[Spring Boot proxy handling](https://docs.spring.io/spring-boot/how-to/webserver.html),
[Cloudflare headers](https://developers.cloudflare.com/fundamentals/reference/http-headers/)
and [origin parameters](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/configure-tunnels/origin-parameters/).

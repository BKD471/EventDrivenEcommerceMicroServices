# Optional Apigee partner catalog demonstration

This example adds an API-management boundary for portfolio learning while keeping the existing Spring Cloud Gateway and local application workflow. It does not provision an Apigee organization, enable billing, deploy a hybrid runtime, or change the application Helm releases.

## Scope and request flow

```mermaid
flowchart LR
    Partner[Registered partner application] --> Apigee[Apigee catalog proxy]
    Apigee --> Origin[Protected HTTPS gateway origin]
    Origin --> Gateway[Spring Cloud Gateway]
    Gateway --> Product[Product service]
```

The public base path is `/partners/catalog/v1`. Only `GET /products` and `GET /products/{numeric-id}` are accepted. All other paths and methods are rejected before routing. Query parameters are limited to `page` (1–10000), `size` (1–100) and `signedUrl`; duplicate/invalid query parameters are rejected. The proxy always sends `signedUrl=false` to the backend, regardless of the requested value. Pagination defaults to page 1, size 20.

Every request needs both:

- An Apigee application API key in `X-API-Key`, associated with one of the catalog API products.
- An RS256 OIDC access token in `Authorization: Bearer ...`, with the configured issuer/audience, `sub`, `exp` and an exact `catalog:read` scope in its space-separated `scope` claim.

`VerifyAPIKey` identifies the registered application and selected product. `VerifyJWT` checks the external token; it does not independently associate that token with an Apigee product. A JavaScript policy checks the verified claims and product configuration before the native Quota policy executes. The backend still validates the bearer token and enforces its own scope/ownership contract. See [backend access controls](api-security.md).

The source defines two private products over the same proxy: `catalog-starter` (10 calls/minute) and `catalog-partner` (100 calls/minute). Each demonstration app has exactly one product and an operator-assigned `quota_id` attribute. The quota identifier combines the verified product and verified application attribute, providing separate buckets without trusting caller-supplied IDs or resetting on ordinary key rotation. Operators must keep `quota_id` unique and stable, and must not override it on individual keys. Native counters use synchronous distributed enforcement and product-level configuration shared across the proxy's operations. No claim of an exact multi-region global ceiling is made.

Before forwarding, the proxy removes the original headers, query parameters and payload, then restores only the verified bearer token, JSON Accept header, generated correlation ID and bounded query values. API keys, cookies and client-supplied identity/forwarding headers are not forwarded. Responses include a generated `X-Correlation-Id` and `Cache-Control: no-store`; policy faults return a small JSON error without raw internal fault text. There is no response cache, payment retry policy, internal Saga routing, or Kafka/batch integration.

## Source and build

- `deploy/apigee/catalog/apiproxy`: reviewable proxy XML and ES5 JavaScript policies.
- `deploy/apigee/catalog/plans.json`: two product plans and application definitions; no credentials.
- `deploy/apigee/catalog/config.example.json`: non-secret endpoint settings.
- `scripts/apigee/build.py`: reproducible ZIP and optional Cloud Code workspace generation.
- `scripts/apigee/validate.sh`: offline tests and example packaging.

From the repository root, with Python 3.10+ and Node 20+:

```sh
scripts/apigee/validate.sh
python3 scripts/apigee/build.py \
  --config deploy/apigee/catalog/config.example.json \
  --output target/apigee/partner-catalog.zip \
  --workspace target/apigee/workspace
```

The ZIP has sorted entries, fixed timestamps and file permissions. A sibling SHA-256 file identifies the exact artifact. The build makes no network calls. Generated output is under the ignored `target/` directory; do not commit generated credentials or local configuration.

Copy the example configuration to a local file under `target/apigee/`, replace every `.invalid` endpoint and rebuild. `gateway_origin` is an origin such as `https://private-gateway.example.com`, without `/api/v1` or another path; the proxy appends `/api/v1` and the already-validated `/products` suffix. Issuer and JWKS URLs must come from the actual identity provider. The normal build requires HTTPS and rejects credentials/query strings/fragments in endpoint URLs. `--local` permits HTTP only for localhost, 127.0.0.1 and `host.docker.internal`, for disposable local fixtures. A local bundle must never be deployed to a managed environment.

## Local emulator workflow

The generated `target/apigee/workspace` is a Cloud Code single-repository workspace. It contains the rendered proxy, a `demo` environment, credential debug masks and a `catalog-consumers` test-resource bundle. Follow Google's supported [Cloud Code workspace](https://docs.cloud.google.com/apigee/docs/api-platform/local-development/vscode/manage-apigee-workspace) and [emulator setup](https://docs.cloud.google.com/apigee/docs/api-platform/local-development/vscode/manage-apigee-emulator) instructions:

1. Configure a reachable local gateway and test OIDC provider/JWKS. For a containerized emulator, `localhost` inside the container is not the host gateway; use Docker networking or `host.docker.internal` as appropriate. The bearer token's issuer must still match the configured issuer exactly.
2. Render with those fixture endpoints, using `--local` only if HTTP loopback/Docker-host fixtures are needed.
3. Open `target/apigee/workspace` as an Apigee workspace in Cloud Code. Add a compatible emulator version with control/traffic ports bound only to loopback.
4. Deploy the `demo` environment and export the generated `catalog-consumers` test resources. Retrieve the locally generated app keys through the emulator/Cloud Code workflow; never paste them into source files.
5. Exercise the verification matrix below against the emulator traffic endpoint and record the emulator version, configuration, tests and observed results.

The public emulator image `gcr.io/apigee-release/hybrid/apigee-emulator:2.0.4` was downloaded during implementation, with digest `sha256:42bbf1f1f66e78d0afb97e8eb0cbb4966053f2ea1a62bc0758bcb5766bc36993`. A successful image download is **not runtime verification**. The implementation host did not have VS Code/Cloud Code available for the documented deployment workflow, so no emulator container was started and no native-policy execution is claimed. Google's emulator has different functionality from a real organization and does not replace managed-platform testing.

## Evaluation organization and release workflow

Use an existing disposable evaluation organization when ready to test the real platform. No organization, environment or billable resource is created by repository scripts. Google's evaluation organizations last 60 days, are deleted afterwards, cannot be converted in place to paid organizations, and are unsuitable for production or sensitive data. See [evaluation limitations](https://docs.cloud.google.com/apigee/docs/api-platform/get-started/overview-eval).

Perform these steps in the Apigee console or an explicitly authorized deployment pipeline:

1. Replace local/placeholder configuration and build the HTTPS bundle. Review its SHA-256 and the source diff.
2. Import `target/apigee/partner-catalog.zip` as a new `partner-catalog` revision. Import does not deploy it. Record the returned revision.
3. Create two API products using the generated `products.json` as configuration, replacing `demo` with the actual environment. Preserve `quotaCounterScope: PROXY`, the GET operations and the quota values.
4. Register a dedicated demonstration developer and two applications from the generated app definitions. Use an actual controlled developer address in the managed organization, not the local `.invalid` fixture. Keep each application associated with only its intended product, preserve its unique `quota_id`, and store generated keys in a secret store. Product creation alone does not enforce quotas: the deployed `VerifyAPIKey` and `Quota` policies do.
5. Deploy the reviewed revision to the selected evaluation environment. Run the matrix below before directing any external demo client to it.
6. For rollback, redeploy the previously recorded proxy revision and rerun smoke tests. Application Helm releases and product/application configuration have separate histories; rolling back a proxy revision does not revert those resources.

See Google's [proxy import](https://docs.cloud.google.com/apigee/docs/api-platform/develop/ui-create-proxy) and [revision deployment](https://docs.cloud.google.com/apigee/docs/api-platform/deploy/ui-deploy-new) guides. Private products are intentionally provisioned explicitly; this example does not expose a developer portal or implement automated registration.

Pay-as-you-go API products/portals and extensible policies require capabilities beyond the Base environment, and analytics can be an add-on. Review [current pricing](https://cloud.google.com/apigee/pricing) before creating a paid organization. A permanent paid deployment and operating Apigee hybrid are outside this portfolio demonstration.

## Required origin protection

Managed Apigee cannot be assumed to resolve a Kubernetes `.svc.cluster.local` name. Establish a reachable, protected target using an appropriate private connection or authenticated HTTPS/mTLS ingress. Restrict the original public gateway ingress so clients cannot bypass Apigee quotas and product restrictions. This cannot be achieved by copying proxy files into a Helm directory. See [Google's southbound networking patterns](https://docs.cloud.google.com/apigee/docs/api-platform/architecture/southbound-networking-patterns-endpoints).

The current Helm charts do not automatically enforce an Apigee-only origin. Network configuration, certificate trust, origin authentication and bypass tests remain deployment prerequisites. JWT checks at the backend remain enabled; never replace them with trust in arbitrary `X-Customer-Id`, `X-User` or forwarded headers. Treat the public partner boundary as incomplete until its origin is protected.

## Verification matrix and evidence

| Check | Expected result |
|---|---|
| Approved app key + valid catalog token, list or numeric product | Backend success; bearer preserved; API key not forwarded |
| Missing/revoked key or wrong product association | Authentication rejection; target not invoked |
| Invalid signature, expired token, wrong issuer/audience, missing required claims | Authentication rejection; target not invoked |
| Valid token without exact `catalog:read` | 403; target not invoked |
| POST/DELETE, arbitrary signed URL routes, reservations, payments or unknown path | 404; target not invoked |
| Duplicate/out-of-range/unknown query parameters | 400; target not invoked |
| `signedUrl=true` | Backend still receives `signedUrl=false` |
| Starter app exceeds 10 requests/minute | 429; partner app has its own quota bucket |
| New key for the same app | Same `quota_id` bucket; verify native counter behavior |
| Caller supplies identity or correlation headers | Identity headers removed; correlation ID regenerated |
| Upstream unavailable/timeout | Bounded connection/response timeout and safe fault response |
| Call the gateway origin directly | Network/origin authentication rejects the bypass |
| Redeploy previous proxy revision | Previous behavior restored without a Helm service rollout |

**Executed locally:** eight Python tests validate reproducible ZIP output, policy references/order, JWT configuration, quota wiring, sanitization, config rejection and Cloud Code workspace generation. All 61 Node tests passed, executing the real JavaScript policy source against controlled flow-variable fixtures, including path/verb/query denial, scope/subject validation, quota identity separation and safe faults. Example bundle generation passed. These tests do not implement or simulate Apigee's native JWT/API-key/quota policies.

The rendered bundle also passed `apigeelint@2.85.1` with zero errors. Remaining warnings concern the direct target URL, absent explicit `SSLInfo`, unnamed current-message assignments, API-key policy naming and JavaScript outside the linter's base path. The source JavaScript is exercised separately by the Node tests. Lint is an additional static check, not evidence that Apigee accepted or executed the policies; target TLS trust must be configured and verified for the chosen runtime.

**Not yet executed:** proxy import/deployment, native policy execution, quota exhaustion against a running Apigee runtime, managed analytics, protected-origin bypass tests, key rotation or p95/p99 comparison against the direct gateway. Report those as pending in the portfolio until the corresponding evidence exists. Do not describe the proxy as deployed to Apigee based on offline tests alone.

Policy behavior is based on the official [VerifyJWT](https://docs.cloud.google.com/apigee/docs/api-platform/reference/policies/verify-jwt-policy), [VerifyAPIKey](https://docs.cloud.google.com/apigee/docs/api-platform/reference/policies/verify-api-key-policy), [Quota](https://docs.cloud.google.com/apigee/docs/api-platform/reference/policies/quota-policy) and [AssignMessage](https://docs.cloud.google.com/apigee/docs/api-platform/reference/policies/assign-message-policy) references. In particular, `decoded.claim.*` is JSON-parsable, custom verified app attributes use the `verifyapikey.<policy>.<attribute>` prefix, and `UseQuotaConfigInAPIProduct` explicitly references `VAK-Partner`.

# API access controls

The `k8s` profile uses an explicit external API allowlist at Spring Cloud Gateway and validates bearer tokens again in Customer, Order, Product and Payment. Local profiles retain their development behavior; do not expose them as a production security configuration. Apigee is an [optional catalog API demonstration](apigee.md), with a separate proxy lifecycle.

## Identity contract

Configure `OIDC_ISSUER_URI` and `OIDC_AUDIENCE` (default `ecommerce-api`) consistently on the gateway and four HTTP services. Tokens must have a valid signature, matching issuer/audience, an expiration and a nonblank subject. The identity provider's space-separated `scope` claim becomes Spring `SCOPE_` authorities. A normal customer token additionally needs the signed string claim `customer_id`, containing the existing application customer ID. Bind this claim through trusted identity-provider administration; never let users choose it during registration or derive it from request headers.

Example claims, not a usable token:

```json
{
  "iss": "https://identity.example.invalid/realms/ecommerce",
  "aud": ["ecommerce-api"],
  "sub": "identity-provider-user-id",
  "exp": 2000000000,
  "customer_id": "existing-customer-id",
  "scope": "catalog:read customers:read customers:write orders:read orders:write"
}
```

Grant scopes per client and user; the example does not mean every caller should receive all scopes. `ecommerce:admin` is a privileged backend authority for operators. It bypasses customer ownership restrictions on authorized administrative operations, but does not expose administrative routes through the public gateway. An API key in the Apigee demonstration identifies an application; it does not replace user authorization.

## External HTTP surface

The following gateway routes require the listed scope (or `ecommerce:admin`). Everything else is denied before routing, including payment APIs and administrative routes even for admin tokens.

| Method | Path | Scope | Backend ownership |
|---|---|---|---|
| GET | `/api/v1/products`, `/api/v1/products/{numeric-id}`, `/api/v1/products/findAll`, `/api/v1/products/category/{numeric-id}` | `catalog:read` | Catalog access |
| GET | `/api/v1/customers/id/{id}`, `/api/v1/customers/exists/{id}` | `customers:read` | ID matches signed `customer_id` |
| PUT | `/api/v1/customers` | `customers:write` | Body customer ID matches signed `customer_id` |
| POST | `/api/v1/orders` | `orders:write` | Body customer ID matches signed `customer_id` |
| GET | `/api/v1/orders/id/{numeric-id}` | `orders:read` | Persisted order belongs to signed `customer_id` |
| GET | `/api/v1/orders/customer/{id}` | `orders:read` | ID matches signed `customer_id` |
| GET | `/api/v1/order-lines/order/{reference}` | `orders:read` | Persisted order belongs to signed `customer_id` |

Ownership is checked in the backend request layer before calling cached business methods. A warmed cache therefore cannot grant another customer access. Missing customer claims fail closed. The gateway's coarse scopes complement these checks; a client-supplied ID is never proof of ownership.

Customer creation, customer listings/email search/deletion, product writes/arbitrary S3 URL generation, order listings and financial reports are operator/backend operations. Bootstrap an application customer through an authorized private administrative endpoint, then bind its generated ID at the identity provider. Automated self-service registration is not implemented by this change.

## Internal service calls

Internal HTTP operations remain direct Kubernetes service calls. `ORDER_SERVICE_PASSWORD` is a shared service credential stored in the existing Kubernetes Secret, including the Customer chart's required reference. The `order-service` Basic principal is restricted to the internal operations it needs: customer lookup; product purchase/reservation/reconciliation; payment creation/confirmation/cancellation/status/reconciliation; and order Saga-status lookup for inventory cleanup. It is not a customer or administrator identity. Preserve the internal CSRF header contract where enforced by the existing Product and Payment configuration.

The public gateway does not accept Basic credentials. Do not route internal service calls through Apigee. Use TLS or a trusted encrypted service transport for credentials and rotate the shared secret with coordinated service restarts. Per-workload identities are a future improvement over a shared credential.

## Deployment and compatibility

This is an intentional tightening of the Kubernetes API contract. Previously authenticated tokens without scopes will now receive 403. Existing clients must obtain the appropriate scopes and, for customer resources, a trusted customer mapping. Reports and administrative commands must use private operator access rather than the public ingress. Product and Payment service credentials continue to support Saga recovery and reconciliation.

For an existing Kubernetes installation, first configure the issuer/audience and issue the new scopes/customer mappings. Upgrade **Product before Order** so inventory cleanup sends Basic credentials before Order starts requiring them. Upgrade **Order before Customer** so customer lookups carry Basic credentials before Customer starts requiring them. Payment's Order client already supplies the existing Basic/CSRF credentials. Upgrade the gateway after client and backend validation. Smoke-test checkout and reservation reconciliation between stages. For a rollback to the previous unauthenticated backend version, reverse the dependent transitions: restore Customer before rolling back Order, and restore Order before rolling back Product. Helm resource isolation does not make an authorization contract change automatically compatible across versions.

JWT validation requires identity-provider discovery/JWKS connectivity. Gateway and backend services share issuer/audience configuration; the Helm defaults are placeholders. Health/readiness and metrics endpoints remain usable within the cluster. The gateway Ingress only exposes `/api/v1`; do not extend it to `/actuator`.

The optional Apigee path requires a protected backend connection and ingress rules preventing direct origin access. Merely deploying a proxy does not close an existing public ingress. See the Apigee guide for those deployment gates and the distinction between source validation, local emulation and real organization verification.

## Validation

Run the unit/slice suite from the repository root with Java 21 and Docker available (the suite includes PostgreSQL Testcontainers tests):

```sh
./mvnw -B -ntp -Dtest='*Test' -Dsurefire.failIfNoSpecifiedTests=false \
  -Dspring.cloud.config.enabled=false -Deureka.client.enabled=false clean verify
```

Security tests cover the external method/path allowlist, exact scopes, backend credential separation, signed JWT rejection cases and cross-customer denial before cached data can be returned. These tests use local/mocked infrastructure. An actual identity-provider and Kubernetes checkout, secret rotation, network bypass controls and real Apigee quota behavior remain deployment validations.

Executed on 13 December 2026 after rebasing onto the PostgreSQL outbox verification changes: the complete `clean verify` suite passed **496 tests, zero test failures/errors/skips**, including four real PostgreSQL tests. The executable archive check passed for all eight applications and the common library. The inherited PostgreSQL test lifecycle produced a Surefire shutdown timeout after its passing tests: the container stopped before the cached Spring context closed its connection pool. Maven completed successfully; this cleanup issue remains separate from the API-security checks.

All seven Helm charts passed 21 dev/test/production renders plus packaging, release isolation, migration/report, credential-reference and rejection checks. GitHub Actions runs these checks and publishes the JUnit reports and example proxy ZIP as validation artifacts; the example ZIP still uses placeholder endpoints until explicitly configured.

# students-web-A

The confidential-client middle tier ("A") in the Entra ID On-Behalf-Of (OBO) walkthrough:

```
students-client --(delegated token for A)--> students-web-A --(OBO exchange)--> students-api-B
     (public client, PKCE)                  (this module)                    (dcentb-students-demo)
```

Deliberately **not** built on the `dcentb` framework - it's a plain Spring Boot OAuth2 resource
server plus one outbound HTTP call. Its only two jobs are: verify the token it's called with, and
exchange it for a token for B. It never gets to decide what the caller is allowed to see - that's
still enforced independently by B's own `PreOperationAccessController`, which is the whole point
of the OBO demo: B does not have to trust A's own authorization logic.

## The three app registrations

| Application | Client ID |
|---|---|
| `students-client` | `dcb3bd36-0b24-471a-b317-910127dda947` |
| `students-web-A` (this app) | `9a796ca8-c9f3-4834-8ec3-0e3b36761621` |
| `students-api-B` (`dcentb-students-demo`) | `9b29509f-ddb2-4b8f-9148-bea05a70c00a` |

Tenant ID: `d7ab9c65-82f9-483d-96bb-43098b26dd3e`

These are already configured in Entra ID (app registrations, redirect URI, delegated
`access_as_user` permissions, admin consent). See `public/dcentb/docs/oidc-providers-tutorial.md`
§13 for how B (`dcentb-students-demo`) accepts the resulting access token via its `EntraOBO`
security scheme.

## Configuration

`src/main/resources/application.properties` already has the tenant/client IDs and target scope
(none of those are secret). The one thing you must supply yourself is **A's own client secret**
(create one under students-web-A's "Certificates & secrets" in the Entra portal):

```bash
export AZURE_STUDENTS_WEB_A_CLIENT_SECRET="your-students-web-a-client-secret"
```

## Running locally

```bash
mvn -pl public/students-web-a -am spring-boot:run
```

Starts on `http://localhost:8081`. `dcentb-students-demo` ("B") needs to be running separately on
`http://localhost:8080` (see its own README) with the `EntraOBO` security scheme already present
in `students-demo.openapi.json`.

## Getting a token from students-client to test with

`students-client` is a public client (Authorization Code + PKCE, redirect URI
`http://localhost`), so the simplest way to exercise it from a terminal - no extra app needed -
is Entra's device code flow, which that app registration already supports as a public client:

```bash
TENANT_ID=d7ab9c65-82f9-483d-96bb-43098b26dd3e
CLIENT_ID=dcb3bd36-0b24-471a-b317-910127dda947   # students-client
SCOPE="api://9a796ca8-c9f3-4834-8ec3-0e3b36761621/access_as_user offline_access"

# 1. Start the device-code flow
curl -s -X POST "https://login.microsoftonline.com/$TENANT_ID/oauth2/v2.0/devicecode" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "scope=$SCOPE"
# -> prints a "message" telling you to open https://microsoft.com/devicelogin and enter a code.
#    Sign in as Anna (or Erik) there.

# 2. Poll the token endpoint with the "device_code" from step 1's response until you're signed in
curl -s -X POST "https://login.microsoftonline.com/$TENANT_ID/oauth2/v2.0/token" \
  --data-urlencode "grant_type=urn:ietf:params:oauth:grant-type:device_code" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "device_code=<device_code from step 1>"
# -> once approved, returns {"access_token": "...", ...} - a token for A, representing Anna.
```

Then call A with it:

```bash
curl -s http://localhost:8081/students -H "Authorization: Bearer <access_token from above>"
```

A verifies that token, exchanges it On-Behalf-Of for a token for B, calls B's `/students`, and
returns B's response. Signing in as a different user (Erik) and repeating should only ever see
that user's own data - enforced by B, not by anything A does.

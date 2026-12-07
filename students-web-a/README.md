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

This README is a complete runbook: setting up all three Entra ID app registrations from scratch,
running all three pieces, and the exact errors you'll hit if a step is missed (all three were hit
and fixed for real while writing this - they're not hypothetical).

---

## 0. Set up the three Entra ID app registrations from scratch

Skip this section if they already exist (e.g. you're reusing the IDs in the table below). All
three live in one Entra ID tenant - no paid resources or extra subscriptions needed.

### 0.1. `students-api-B` (the resource API - `dcentb-students-demo`)

1. **Entra portal → App registrations → New registration.** Name: `students-api-B`. Single
   tenant. No redirect URI needed (it never redirects anyone).
2. **Expose an API** (left nav) → **Add a scope.** Accept the default Application ID URI
   (`api://<students-api-B's client ID>`) when prompted → **Save and continue.** Scope name:
   `access_as_user`. Who can consent: *Admins and users*. Fill in the admin/user consent display
   name and description (anything descriptive, e.g. "Access students-api-B as the signed-in
   user"). **Add scope.**
3. Note the **Application (client) ID** - this is `students-api-B`'s client ID, used below as
   `{students-api-b-client-id}`.

Nothing else needed on this app - it only ever has a token presented *to* it, never acquires one
itself.

### 0.2. `students-web-A` (this module)

1. **New registration.** Name: `students-web-A`. Single tenant. No redirect URI needed either
   (A has no interactive login of its own - it's a pure API-to-API hop).
2. **Expose an API** → **Add a scope**, same as above: accept the default `api://<students-web-A's
   client ID>` Application ID URI, scope name `access_as_user`, *Admins and users* can consent.
3. **API permissions** (left nav) → **Add a permission → My APIs** → `students-api-B` →
   **Delegated permissions** → check `access_as_user` → **Add permissions**. Then **Grant admin
   consent for \<tenant\>** → confirm. This is what lets A's OBO exchange actually succeed - without
   admin consent here, Entra refuses the On-Behalf-Of grant for `students-api-B`'s scope.
4. **Certificates & secrets** (left nav) → **New client secret** → any description, any expiry →
   **Add**. **Copy the value from the "Value" column immediately** - it's shown exactly once.
   > **Gotcha we actually hit:** copying the **Secret ID** column instead of **Value** looks
   > identical at a glance (both are random-looking strings) but fails at the token endpoint with
   > `AADSTS7000215: Invalid client secret provided... not the client secret ID`. If you've lost
   > the Value (navigated away, etc.), don't try to recover it - delete that secret and create a
   > new one.
5. Note the **Application (client) ID** - `students-web-A`'s client ID, `{students-web-a-client-id}`
   below - and the secret Value you just copied.

### 0.3. `students-client` (the public/native caller used for testing)

1. **New registration.** Name: `students-client`. Single tenant. Platform: under
   **Authentication → Add a platform → Mobile and desktop applications**, add redirect URI
   `http://localhost`.
2. **Authentication** (left nav) → scroll to **Advanced settings** → set **"Allow public client
   flows"** to **Yes** → **Save**.
   > **Gotcha we actually hit:** this is a *separate* setting from the platform configuration
   > above - a redirect URI of `http://localhost` under "Mobile and desktop applications" looks
   > like a fully-configured public client, but without this toggle, Entra still demands a
   > client secret on token requests and fails with `AADSTS7000218: The request body must
   > contain the following parameter: 'client_assertion' or 'client_secret'` the moment you try
   > the device-code flow below. `students-client` needs **no client secret at all** - if you
   > created one, delete it; this toggle is the actual fix.
3. **API permissions → Add a permission → My APIs** → `students-web-A` → **Delegated
   permissions** → check `access_as_user` → **Add permissions** → **Grant admin consent for
   \<tenant\>**.
4. Note the **Application (client) ID** - `{students-client-client-id}` below.

### 0.4. Summary

| Application | Client ID (this demo's actual values) |
|---|---|
| `students-client` | `dcb3bd36-0b24-471a-b317-910127dda947` |
| `students-web-A` (this app) | `9a796ca8-c9f3-4834-8ec3-0e3b36761621` |
| `students-api-B` (`dcentb-students-demo`) | `9b29509f-ddb2-4b8f-9148-bea05a70c00a` |

Tenant ID: `d7ab9c65-82f9-483d-96bb-43098b26dd3e`

If you registered your own apps, substitute your own IDs everywhere below (and in
`public/dcentb-students-demo/src/main/resources/students-demo.openapi.json`'s `EntraOBO` scheme
and `public/students-web-a/src/main/resources/application.properties`).

See `public/dcentb/docs/oidc-providers-tutorial.md` §13 for how B (`dcentb-students-demo`)
accepts the resulting access token via its `EntraOBO` security scheme - that side needs no Entra
portal work beyond what's above; B only ever validates a token, never acquires one.

---

## 1. Configuration

`src/main/resources/application.properties` already has the tenant/client IDs and target scope
(none of those are secret - tenant IDs and client IDs are public identifiers, not credentials).
The one thing you must supply yourself is **A's own client secret** from step 0.2.4 above - the
**Value**, not the Secret ID:

```bash
export AZURE_STUDENTS_WEB_A_CLIENT_SECRET="your-students-web-a-client-secret-VALUE"
```

> **Gotcha we actually hit:** `aud` on an issued access token is the bare **Application (client)
> ID GUID** (e.g. `9a796ca8-c9f3-4834-8ec3-0e3b36761621`), *not* `api://9a796ca8-...` - even
> though the *scope* you request (below, and in `students-web-a.obo.target-scope`) correctly uses
> the `api://` form to address the resource. `application.properties`' `students-web-a.entra.
> audience` and the `EntraOBO` scheme's `x-dcentb.audience` in `students-demo.openapi.json` are
> both already set to the bare GUID form for this reason - if you ever see A return 401 with a
> logged audience mismatch, this is the first thing to check.

---

## 2. Running locally

```bash
mvn -pl public/students-web-a -am spring-boot:run
```

Starts on `http://localhost:8081`. `dcentb-students-demo` ("B") needs to be running separately on
`http://localhost:8080` (see its own README) with the `EntraOBO` security scheme already present
in `students-demo.openapi.json` (checked in by default - see step 0.1).

---

## 3. Getting a token from students-client to test with

`students-client` is a public client (Authorization Code + PKCE, redirect URI
`http://localhost`), so the simplest way to exercise it from a terminal - no extra app needed -
is Entra's device code flow, which that app registration already supports (once "Allow public
client flows" is on - step 0.3.2):

```bash
TENANT_ID=d7ab9c65-82f9-483d-96bb-43098b26dd3e
CLIENT_ID=dcb3bd36-0b24-471a-b317-910127dda947   # students-client
SCOPE="api://9a796ca8-c9f3-4834-8ec3-0e3b36761621/access_as_user offline_access"

# 1. Start the device-code flow
curl -s -X POST "https://login.microsoftonline.com/$TENANT_ID/oauth2/v2.0/devicecode" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "scope=$SCOPE"
# -> prints a "message" telling you to open https://microsoft.com/devicelogin (or
#    https://login.microsoft.com/device) and enter a code. Sign in as Anna (or Erik) there.

# 2. Poll the token endpoint with the "device_code" from step 1's response once you've signed in
curl -s -X POST "https://login.microsoftonline.com/$TENANT_ID/oauth2/v2.0/token" \
  --data-urlencode "grant_type=urn:ietf:params:oauth:grant-type:device_code" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "device_code=<device_code from step 1>"
# -> once approved, returns {"access_token": "...", ...} - a token for A, representing you.
```

> **Gotcha we actually hit:** the device code expires in `expires_in` seconds (900 = 15 minutes)
> from when you requested it, *including* the time you spend reading this and opening the sign-in
> page. Wait too long between step 1 and approving in the browser, and step 2 fails with
> `AADSTS70008: The provided authorization code or refresh token has expired due to inactivity` -
> just restart from step 1 with a fresh device code, no portal changes needed.

If pasting the long `device_code`/`access_token` values into your terminal introduces stray line
breaks (a common artifact of copying long strings out of a chat or browser), read them from the
clipboard instead of pasting inline (macOS):
```bash
DEVICE_CODE=$(pbpaste)
ACCESS_TOKEN=$(pbpaste)   # after copying just the access_token value
```

---

## 4. Granting yourself (or anyone else) permissions on B

A verified token only proves *who you are* (your Entra `oid`) - it says nothing about what
`dcentb-students-demo` lets you do. Decode your token's `oid` claim:

```bash
echo "$ACCESS_TOKEN" | cut -d. -f2 | tr '_-' '/+' | base64 -d 2>/dev/null | python3 -m json.tool
```

Then add an entry to `public/dcentb-students-demo/src/main/resources/students-demo.openapi.json`'s
`x-dcentb.oidcUserGeneration` array (it ships empty - deliberately no example with a real
person's `oid` baked in; see `oidc-providers-tutorial.md` §9):

```json
{
  "id": "<your oid>",
  "userId": "admin-you",
  "permissions": ["admin"]
}
```

Restart `dcentb-students-demo` - the `[dcentb] oidc user provisioned ...` log line confirms it.
This is a *local* edit for testing; don't commit your own real `oid` into this file (it's a
personal identifier with no reuse value to anyone else - each person who runs this tutorial has
their own tenant and their own `oid` anyway).

---

## 5. Calling A, which calls B

```bash
curl -s http://localhost:8081/students -H "Authorization: Bearer $ACCESS_TOKEN"
```

A verifies that token, exchanges it On-Behalf-Of for a token for B, calls B's `/students`, and
returns B's response. Signing in as a different user and repeating should only ever see that
user's own data (once that user is provisioned in step 4) - enforced by B, not by anything A does.

---

## 6. Troubleshooting quick reference

| Symptom | Cause | Fix |
|---|---|---|
| `AADSTS7000218: ... must contain 'client_assertion' or 'client_secret'` on the device-code token request | `students-client`'s "Allow public client flows" is off | Step 0.3.2 |
| `AADSTS7000215: Invalid client secret provided... not the client secret ID` | Copied the Secret ID instead of the Value | Create a new secret (step 0.2.4), copy the **Value** column |
| `AADSTS70008: ... expired due to inactivity` on the device-code poll | Took too long between requesting the device code and approving it | Restart from step 3.1 with a fresh device code |
| A returns `401` with an audience-mismatch logged | `audience` configured as `api://{client-id}` instead of the bare client-id GUID | Step 1's note - check `application.properties` and `students-demo.openapi.json`'s `EntraOBO` scheme |
| A returns `500` with `On-Behalf-Of token exchange failed: HTTP 401 invalid_client` | `AZURE_STUDENTS_WEB_A_CLIENT_SECRET` wasn't actually set in the process A is running in (e.g. set in your shell, but A was started from a different shell/process) | Re-export it in the exact shell/command that starts A |
| B returns `403 "not provisioned"` | Your `oid` isn't in `oidc-users` yet | Step 4 |

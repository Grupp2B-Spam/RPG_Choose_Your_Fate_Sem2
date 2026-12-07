# API gateway

The gateway proxies the frontend and is where a browser session becomes a bearer token.

A browser holds a session cookie and nothing else — no token is ever exposed to
JavaScript. On a request to `/admin/`, nginx asks AccountManager to check that session
with an `auth_request`. AccountManager answers with the user's access token, and nginx
sets it as `Authorization: Bearer` on the way in.

This hop grants nothing on its own. StoryContentManager validates the token in full —
signature, issuer, audience and the `ADMIN` role — exactly as it would for any other
caller. The gateway cannot make an unauthorized request authorized; it can only carry a
credential the user already has.

```
browser  --cookie-->  gateway  --auth_request-->  AccountManager
                         |                             |
                         |<--------- token ------------|
                         |
                         +--Bearer-->  StoryContentManager  (validates it itself)
```

## Why no identity header

An earlier version forwarded a verified account ID in `X-Account-Manager-Id`. That is an
assertion the receiving service cannot check: it has to trust whatever reached it, which
means the gateway becomes a part of the system that can never be bypassed or misconfigured
without a hole opening. A token is checkable by the receiver, so trust stops being
positional. The header, and the test route that existed to demonstrate it, are gone.

`proxy_pass_request_headers off` on the protected route drops everything the browser sent
before the few headers the service needs are put back deliberately. A smuggled
`Authorization` header is therefore impossible rather than merely unlikely.

## CSRF

The session cookie is *ambient* authority: the browser attaches it to any request to this
origin, including one a hostile page triggered. So writes have to prove they came from our
own code. A cross-site form cannot set a custom header — trying it starts a CORS preflight,
and nothing here answers one — so `/admin/` requires `X-Requested-With: XMLHttpRequest` on
anything that is not a `GET`, `HEAD` or `OPTIONS`. With `SameSite` on the cookie, that is
what stops a forged write arriving with the user's credentials.

StoryContentManager needs no CSRF protection of its own: it accepts only bearer tokens,
which a browser never attaches by itself.

## Run locally

Set `ACCOUNT_OIDC_CLIENT_SECRET` as described in the
[AccountManager setup](../accountManager/README.md#run-locally). Generate a separate
secret for the gateway and keep both values in the gitignored `.env` at the repository
root.

```powershell
$env:ACCOUNT_GATEWAY_SECRET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
```

Enter the app through the gateway from the start, so the cookie's origin and the gateway's
origin are the same:

```powershell
$env:ACCOUNT_WEB_ORIGIN = "http://localhost:8083"
docker compose --profile gateway --profile prod up --build -d
```

On an existing Keycloak realm, also allow `http://localhost:8083/login/oauth2/code/keycloak`
as a redirect URI for the `account-manager` client. The realm file already does.

## Checking it

Sign in through Keycloak at [localhost:8083](http://localhost:8083). AccountManager
redirects to `/account`; no separate display-name profile is required. Then:

| Request | `author` | `player` | no session |
|---|---|---|---|
| `GET /admin/races` with `X-API-VERSION: 1` | `200` | `403` | `401` |
| `POST /admin/races` with `X-Requested-With` | reaches validation | `403` | `401` |
| `POST /admin/races` without `X-Requested-With` | `403` | `403` | `403` |

`403` for `player` comes from StoryContentManager: the token is valid, the `ADMIN` role is
missing. `401` with no session comes from the gateway, because the session check failed
before anything was forwarded. The last row never reaches a service at all — nginx refuses
it as a cross-site write.

`GET /api/accounts/gateway-session` returns `404` through the gateway. The session check is
internal, and answering it to the outside would hand out access tokens.

If AccountManager is unreachable the gateway answers `503`, not `401`: an outage is not an
authentication failure, and conflating them makes an incident look like a login bug.

## Not production

The shared `ACCOUNT_GATEWAY_SECRET` protects the session check on a local network. A real
deployment needs encrypted, authenticated connections between services instead. Sessions
live in AccountManager's memory, so there can be only one instance of it — see
`Rapportnoter/plan-bff-token-sammenkobling.md` for what horizontal scaling would require.

# The Keycloak realm

`choose-your-fate-realm.json` is the realm, as code. It is imported by the `keycloak`
service in the root `docker-compose.yml`.

Everything the system needs from Keycloak is in this file: the `USER`, `ADMIN` and
`ACCOUNT_DELETION` roles, the client the API is called through, the audience mapper,
GitHub as a brokered identity provider, the service account the account deletion saga
runs as, and two seeded users for local work.

> **The import runs only when Keycloak's data directory is empty.** Editing this file
> changes nothing until the volume is removed:
>
> ```powershell
> docker compose rm -sf keycloak; docker volume rm rpg_choose_your_fate_sem2_keycloak-data; docker compose up -d keycloak
> ```
>
> This is the single most common reason a change here appears not to work.

## What is in it

| | |
|---|---|
| Realm roles | `USER`, `ADMIN` and `ACCOUNT_DELETION`. `USER` is in the default-roles composite, so anyone who registers gets it. `ADMIN` is assigned by hand. `ACCOUNT_DELETION` belongs to a machine and never to a person |
| `service-account-account-manager` | AccountManager's own identity, used by the account deletion saga. It holds `ACCOUNT_DELETION`, which every participant's `/internal/deletion` endpoint requires, and `realm-management:manage-users`, which is what lets it disable a user while a deletion is pending and remove the user once the grace period has run out. Enabling service accounts on the `account-manager` client is what creates it |
| `account-manager` | Confidential client, authorization code + PKCE. AccountManager's login, and the client whose tokens the gateway relays inward |
| `choose-your-fate-web` | Public client with PKCE. How the API is called — today from Postman with a password grant, later from a browser with authorization code. Same client either way |
| Audience mapper | On **both** clients. Puts `choose-your-fate-api` in `aud`, so services can check a token was meant for this system. A token from a client without it is rejected by every service, which looks like a broken login |
| `fullScopeAllowed` | `true` on both. With `false` and no scope mappings, `realm_access` comes back empty and every role check fails while the login itself looks perfectly fine |
| `github` | Brokered identity provider — see below |
| `author`, `player` | Seeded users, so the 403 path can be shown and not just claimed |

Seeded passwords are `author-local-only` and `player-local-only`. They are deliberately
obvious: this realm is for local work, and anything reachable from outside a laptop needs
its own.

## Secrets

The file references `${ACCOUNT_OIDC_CLIENT_SECRET}`, `${GITHUB_CLIENT_ID}` and
`${GITHUB_CLIENT_SECRET}`. Keycloak expands those from its environment, and compose takes
them from a `.env` in the repository root, which is gitignored.

```
KC_BOOTSTRAP_ADMIN_USERNAME=admin
KC_BOOTSTRAP_ADMIN_PASSWORD=<yours>
ACCOUNT_OIDC_CLIENT_SECRET=<any value, must match AccountManager>
GITHUB_CLIENT_ID=<from the GitHub OAuth App>
GITHUB_CLIENT_SECRET=<from the GitHub OAuth App>
```

Never put the values in this file or in `docker-compose.yml`. Both are committed.

## Setting up GitHub login

Keycloak brokers GitHub rather than any service integrating with it directly. That matters:
one issuer, one set of roles, and **no service changes at all** — the GitHub button simply
appears on Keycloak's own login page.

### 1. Create a GitHub OAuth App

GitHub → Settings → Developer settings → OAuth Apps → New OAuth App.

| Field | Value |
|---|---|
| Application name | anything, e.g. `Choose Your Fate (local)` |
| Homepage URL | `http://localhost:5173` |
| Authorization callback URL | `http://localhost:8082/realms/choose-your-fate/broker/github/endpoint` |

The callback URL must match exactly. The pattern is
`{keycloak}/realms/{realm}/broker/{alias}/endpoint`, and the alias is `github` because
that is what this realm calls it.

### 2. Put the credentials in `.env`

Generate a client secret on the app's page and copy both values into `.env` as above.

### 3. Recreate Keycloak

Using the command at the top of this file, because the realm only imports into an empty
volume.

### 4. Check it

Open the login page and look for a GitHub button:

```
http://localhost:8082/realms/choose-your-fate/account
```

> **The login page cannot be fetched with a plain `curl`.** `choose-your-fate-web`
> requires PKCE, so a request to the authorization endpoint without `code_challenge` and
> `code_challenge_method` is rejected before any page is rendered — you get a 302 back to
> the redirect URI carrying `error=invalid_request`, not a login form. It looks exactly
> like the page having no GitHub button or no registration link, and it is neither.
>
> To test from a script, generate a challenge first:
>
> ```powershell
> node -e "const c=require('crypto');const v=c.randomBytes(32).toString('base64url');console.log(c.createHash('sha256').update(v).digest('base64url'))"
> ```
>
> and pass it as `&code_challenge=<value>&code_challenge_method=S256`. A browser does this
> for you, so the page is fine to open by hand — this only bites automated checks.

## What a user must supply

The realm carries a declarative user profile, under `components` in the realm file:

| Attribute | Required |
|---|---|
| `username` | yes |
| `email` | yes |
| `firstName` | no |
| `lastName` | no |

**Usernames are unique whether or not anything says so.** It is the realm's identifier, so
Keycloak rejects a duplicate at registration without needing a validator.

Names are optional on purpose. GitHub has a single free-text name field that is often
empty, so requiring a first and last name made every brokered sign-in stop at a form
asking a player for their legal name — which a game has no use for. A username is what the
game shows.

That form is Keycloak's `Review Profile` step. It still appears on a first brokered login
if anything required is missing, which now means only a username or an email. It does not
appear again afterwards.

Editing this is awkward by hand: the profile is a **JSON document stored as a string**
inside `kc.user.profile.config`. The least error-prone way is to change it in the admin
console, read it back from `GET /admin/realms/choose-your-fate/users/profile`, and paste
the result in — which is how the current one was produced.

## Two things to decide, not yet decided

**Account linking.** Someone registers with a password using an email, then later signs in
with GitHub using the same one. By default the `first broker login` flow stops and offers
to link the accounts after verification. Without linking you get two Keycloak users, two
subjects, and therefore two separate game profiles. Worth agreeing deliberately rather
than discovering.

**Email.** GitHub does not return an address if the user keeps it private. The realm asks
for `read:user user:email` for that reason, but a user can still refuse. `trustEmail` is
on, so Keycloak accepts what GitHub reports without a second verification — reasonable for
a brokered provider that verifies its own, and worth knowing it is a choice.

## Risk worth knowing before a demo

A brokered provider calls out to GitHub during login. No internet, no GitHub login. The
password login keeps working, so there is a fallback — but it is better to know that in
advance than to find out in front of an examiner.

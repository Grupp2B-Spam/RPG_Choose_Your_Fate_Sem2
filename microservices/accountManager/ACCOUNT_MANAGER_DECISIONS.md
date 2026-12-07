# AccountManager decisions

## 2026-12-04 Match RecapManager's database connection handling

At the user's request, replace the auto-configured Hikari datasource with an
explicit, unpooled `DriverManagerDataSource`, matching RecapManager. Use the existing
database URL, username and password. Spring's JDBC transaction management still
uses the datasource, so a repository transaction keeps its connection until completion.

The purpose is to remove retained idle application connections while comparing
the account vault's memory usage. Opening a connection for each operation adds
connection overhead and does not impose a concurrency limit. This is a local
memory experiment, not evidence that pooling caused the earlier MySQL OOM kills;
those logs showed connection failures before application SQL could run.

Keep the account vault's previously working 512 MiB cap while evaluating this
single change. Existing tables, records, credentials, login/session behavior and
startup SQL initialization remain unchanged. Review pooling again if concurrent
traffic makes connection creation expensive.

## 2026-12-04 Retry the 448 MiB vault limit

The user confirmed AccountManager still runs with the unpooled datasource and
requested another memory-limit trial. Lower only account-vault from 512 to 448 MiB.
Keep the application limit and MySQL buffer-pool configuration unchanged. Compose
validation checks configuration only; startup and sustained usage at the lower cap
must be verified locally. Preserve the existing database volume during recreation.

## 2026-12-04 Retry the original 384 MiB vault limit

The user confirmed the 448 MiB trial runs successfully with the unpooled datasource
and requested the original limit. Lower only account-vault to 384 MiB, retaining
the existing MySQL buffer pool and application settings. This trial still requires
local startup and sustained-use verification; earlier success does not establish
that the datasource change caused the difference. Preserve the database volume.


## 2026-12-07 Direct account-page entry and email display

Keycloak replaces the old game login completely. Successful OIDC callbacks now
redirect to `/account`; failures return to a retry screen rather than looping.
AccountManager keeps its HttpOnly session cookie and server-held tokens. The
gateway session check still requires its own credential and a valid authenticated
Keycloak session/access token, but no longer requires a separately saved profile.

The account page uses the email claim from Keycloak. The OIDC client requests
`openid profile email`, and `/api/accounts/me` returns that email. No new display
name, account record or database migration is needed for entry. Existing profile
and legacy-link APIs/data remain intact, but are not part of player onboarding or
character ownership. Gameplay services continue to authorize the verified token's
subject; email is only a display value.

A test executes the authorization callback against a local test identity provider,
checks `/account` redirection and signed email retrieval without a profile, and
confirms that the gateway can obtain the server-held token from that session.

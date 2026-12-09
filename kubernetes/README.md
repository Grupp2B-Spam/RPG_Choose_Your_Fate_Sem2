# Running Choose Your Fate on Kubernetes

Everything needed to bring the system up on a local cluster: the services, a
database for each of them, the message broker, and one gateway in front of it
all.

If you get stuck on something that is not written down here, that is a gap in
this file — say so.

---

## Before you start

| What | Why |
|---|---|
| **Docker Desktop, running** | It hosts both the container runtime and the cluster. |
| **Kubernetes enabled in Docker Desktop** | Settings → Kubernetes → *Enable Kubernetes*, provisioner **Kubeadm**. |
| **kubectl** | Docker Desktop installs one; any recent version works. |
| **PowerShell** | The scripts are `.ps1`. Windows PowerShell 5.1 is enough; nothing needs PowerShell 7. |
| **Memory for the Docker Desktop VM** | The namespace requests 7.3 GiB before anything of the platform's is counted. Settings → Resources → Memory. |
| **`core.longpaths` in git** | Two files in `postman/` sit deeper than Windows' 260-character path limit. Without it, cloning or pulling this repository fails. |

Nothing else. No Maven, no JDK, no Helm — the scripts run Maven inside a
container so the only tool you need on your machine is Docker.

That memory figure is worth taking seriously, because the way it fails does
not look like a memory problem. Requests are what the
scheduler reads, and they total 7.3 GiB across this namespace; the limits add
up to 20.6 GiB, but a limit is only a ceiling and the scheduler ignores it.
Give the VM less than the requests and pods simply sit in `Pending` -- not
`CrashLoopBackOff`, not an error in any log, just nothing happening. The host
having plenty of RAM does not help: the VM gets what Docker Desktop allocates
to it, which defaults to half the machine.

One command says whether that is what you are looking at:

```powershell
kubectl get events -n choose-your-fate --sort-by=.lastTimestamp | Select-Object -Last 25
```

`Insufficient memory` is this. `ImagePullBackOff` is a missing GHCR credential.
`Access denied` from a vault is an old data directory still holding the
password from a previous setup.

**If Kubernetes will not start in Docker Desktop**, the cause on this course has
consistently been an out-of-date WSL:

```powershell
wsl -v
wsl --update
```

Then restart Docker Desktop and let Kubernetes come up again.

**If `git pull` or `git clone` fails with `Filename too long`**, that is
Windows' 260-character path limit, and it has nothing to do with the cluster:

```powershell
git config --global core.longpaths true
```

Worth knowing what it looks like, because the message does not suggest the
fix and the symptom is misleading. Git names the first file it cannot write,
then rolls the whole merge back -- so nothing arrives at all, not even
directories that would have collided with nothing. `kubernetes/` is new to
anybody pulling it for the first time and could not conflict with anything
they have, and it still will not appear until this setting is on.

The paths are under `postman/postman/collections/`, where a doubled directory
name meets collection names like `Character Manager (local direct API)`.
Shortening them would remove the need for the setting; until somebody does,
it is a prerequisite rather than a workaround.

[Lens](https://lenshq.io/) is a free GUI for browsing the cluster and is worth
having, but nothing here depends on it — every step is a `kubectl` command.

---

## Running it

Two commands. The first is once per machine; the second is the one you use from
then on.

```powershell
.\kubernetes\scripts\setup.ps1
```

```powershell
.\kubernetes\scripts\deploy.ps1
```

### What `setup.ps1` does

Once per machine, and safe to re-run:

- checks that Docker is up, that the context is `docker-desktop`, and that the
  cluster answers
- creates the `choose-your-fate` namespace
- installs **ingress-nginx** (pinned to `controller-v1.15.1`), turns on its
  metrics and waits for it
- generates **secrets** — one database password per database, a broker password,
  an RSA keypair for JWT verification, and a self-signed TLS certificate for the
  gateway
- builds the database schema **ConfigMaps** by reading the SQL out of each
  service's own folder

Secrets are created only when missing, never replaced. A database bakes its root
password into its data directory the first time it starts, so regenerating one
against an existing volume locks the service out of its own database, with an
error that looks nothing like the cause.

It also installs **KEDA**, which is no longer optional: the tree contains
ScaledObjects, and a ScaledObject is a custom resource. Without KEDA's CRDs in
place first, `deploy.ps1` fails on a kind the cluster has never heard of. That
is the one ordering dependency here that a readiness probe cannot solve — the
API has to know the type before the object can exist.

One optional extra:

| Switch | What it adds |
|---|---|
| `-WithDashboard` | The Kubernetes Dashboard, a read-only web UI. Five containers in their own namespace. See **Looking at the cluster** below. |

### What `deploy.ps1` does

1. builds a container image per service
2. runs `kubectl apply -R -f kubernetes`
3. waits for every rollout and tells you what did not come up

Step 2 is the whole deploy, and it works on its own once the images exist:

```powershell
kubectl apply -R -f kubernetes
```

Nothing has to be applied by hand first and nothing has to be applied in a
particular order. Where ordering matters — a service must not start before its
database — an `initContainer` waits on the port, and the readiness probes do the
rest.

Useful flags:

```powershell
.\kubernetes\scripts\deploy.ps1 -SkipBuild                       # manifest-only change
.\kubernetes\scripts\deploy.ps1 -Only scene-manager, scene-indexer
.\kubernetes\scripts\deploy.ps1 -Push                            # also push to the registry
```

### Checking that it works

```powershell
.\kubernetes\scripts\verify.ps1
```

Green pods only prove that processes started. This sends a real request through
the gateway, inspects what the broker actually has, and then takes RabbitMQ away
to confirm that readiness drops while liveness holds. See
[What verification actually proves](#what-verification-actually-proves).

It stops the broker for about a minute and puts it back. Pass `-SkipDisruptive`
to leave it alone.

### Getting a session to test with

```powershell
.\kubernetes\scripts\get-session.ps1
```

Signs in as a seeded user and prints the `ACCOUNT_SESSION` cookie, so a request
through the front door can be made from a terminal or from Postman without
clicking through DevTools to copy one out. `-Quiet` prints the value alone:

```powershell
$c = .\kubernetes\scripts\get-session.ps1 -Quiet
curl.exe -H "X-API-VERSION: 1" -H "Cookie: ACCOUNT_SESSION=$c" http://localhost/admin/scenes/1
```

An API client cannot obtain one by itself. Postman's OAuth helper hands Postman
a token, not AccountManager's session, and a bearer token is discarded at the
front door by design -- see [Showing the flow](#showing-the-flow), step 4.

### Taking it down

```powershell
.\kubernetes\scripts\teardown.ps1                 # workloads go, data stays
.\kubernetes\scripts\teardown.ps1 -IncludeData    # volumes and secrets go too
```

The volumes use the `Retain` reclaim policy, so an ordinary teardown does not
destroy authored content. Use `-IncludeData` when a schema has changed: MySQL and
MongoDB run their init scripts **only** against an empty data directory.

### Resetting one database

`teardown.ps1 -IncludeData` wipes everything. When only one schema has changed,
this resets a single vault. The example is `story-content-vault`; the same works
for any of the five by changing the two names.

**Look before you run it.** A reset destroys whatever is in that database. The
seed files in the services' `db-init/` directories rebuild demo content, but they
do not rebuild anything anyone authored through the API.

```powershell
kubectl -n choose-your-fate scale deployment/story-content-vault --replicas=0
```

```powershell
kubectl -n choose-your-fate wait --for=delete pod -l app.kubernetes.io/name=story-content-vault --timeout=120s
```

With the database stopped, its `ReadWriteOnce` volume is free, so a throwaway pod
can mount the same claim and empty it:

```powershell
@'
apiVersion: v1
kind: Pod
metadata: { name: wipe-vault, namespace: choose-your-fate }
spec:
  restartPolicy: Never
  containers:
    - name: wipe
      image: busybox:1.37.0
      command: ["sh", "-c", "rm -rf /data/* /data/.[!.]*"]
      volumeMounts: [{ name: data, mountPath: /data }]
  volumes:
    - name: data
      persistentVolumeClaim: { claimName: story-content-vault-data }
'@ | kubectl apply -f -
```

```powershell
kubectl -n choose-your-fate delete pod wipe-vault --wait=false; kubectl -n choose-your-fate scale deployment/story-content-vault --replicas=1
```

MySQL now finds an empty data directory and runs everything in
`/docker-entrypoint-initdb.d`, which is the ConfigMap `setup.ps1` built from the
service's `db-init/`. Restart the service afterwards so its schema validation
runs against the rebuilt database:

```powershell
kubectl -n choose-your-fate rollout restart deployment/storycontent-manager
```

**This recipe has not been executed.** It is written from how the objects are
defined, not from a run. The one part that is certain is the constraint it works
around: MySQL checks for its own system tables in the data directory and skips
every init script if they are there, so adding a schema to a database that
already exists changes nothing and says nothing.

Neither form touches the Kubernetes Dashboard, which lives in its own namespace
and belongs to the machine rather than to this project. Remove it with:

```powershell
kubectl delete namespace kubernetes-dashboard; kubectl delete clusterrolebinding dashboard-viewer kubernetes-dashboard-metrics-scraper; kubectl delete clusterrole kubernetes-dashboard-metrics-scraper
```

---

## What you get

| | Address |
|---|---|
| **Front door** | <http://localhost/> -- and <https://localhost/> with a self-signed certificate |
| Sign in | <http://localhost/oauth2/authorization/keycloak> |
| Keycloak | <http://localhost/auth> -- admin console at <http://localhost/auth/admin> |
| RabbitMQ management UI | <http://localhost:31672> |
| Service NodePorts | 30081 storycontent, 30090 recap, 30091 storypath, 30080 scene, 30092 account, 30010 character |

The NodePorts are **debugging doors, not the way in**. When a request through
the gateway fails, hitting the service directly says whether the fault is in the
service or in the routing. They also reach `/actuator`, which the gateway does
not expose. Each one is a single file you can delete.

The broker credentials for the management UI are in the cluster, not in this
repository:

```powershell
kubectl -n choose-your-fate get secret rabbitmq-credentials -o jsonpath='{.data.password}' | % { [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($_)) }
```

### Getting in: Keycloak and a token

Deployed 4 December. Everything the system needs from it is in
`microservices/auth/choose-your-fate-realm.json`, which `setup.ps1` wraps in a
ConfigMap -- the realm stays one file owned by the group, used by Compose and
here, so the two cannot drift.

`/admin/**` requires the `ADMIN` role. Two users are seeded: `author` has
`ADMIN` and `USER`, `player` has only `USER`. Their passwords are deliberately
obvious (`author-local-only`, `player-local-only`): this realm is for local
work, and anything reachable from outside a laptop needs its own.

To get a token and use it:

```powershell
$body = @{ grant_type='password'; client_id='choose-your-fate-web'; username='author'; password='author-local-only' }
$token = (Invoke-RestMethod -Method Post -Uri 'http://localhost/auth/realms/choose-your-fate/protocol/openid-connect/token' -Body $body).access_token
Invoke-RestMethod -Uri 'http://localhost/admin/scenes/1' -Headers @{ Authorization = "Bearer $token"; 'X-API-VERSION' = '1' }
```

`X-API-VERSION` is not optional: the API is versioned by header, and without it
the service answers 400 before it looks at anything else.

What that proves, and `verify.ps1` check 6 asserts all three:

| | |
|---|---|
| no token | 401 |
| `player`, a valid token without `ADMIN` | 403 |
| `author` | 200, with content |

The 403 is the one worth having. A 401 only shows that a lock exists; a 403
shows the service reading the role inside the token and acting on it.

The admin console password is in the cluster, not in this repository:

```powershell
kubectl -n choose-your-fate get secret keycloak-credentials -o jsonpath='{.data.admin-password}' | % { [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($_)) }
```

**Two addresses, and they are not interchangeable.** A service validating a
token compares the `iss` claim against a string *and* fetches signing keys over
the network. The first is `http://localhost/auth/realms/choose-your-fate`, the
address outside the cluster, because that is what Keycloak minted into the
token. The second is `http://keycloak:8080/auth/realms/...`, because the fetch
happens from inside. Setting both to the same value fails every request with
`An error occurred while attempting to decode the Jwt`, which names neither.

**Changing the realm needs the volume emptied.** Keycloak imports a realm only
when its data directory holds none, so editing
`choose-your-fate-realm.json` does nothing to a Keycloak that has already
started. Same shape as the database reset above: scale to zero, clear
`/var/lib/choose-your-fate/keycloak`, scale back up.

---

### Getting in: the browser route

Deployed 5 December. A browser has a session cookie, not a token, and the piece
that turns one into the other is the nginx BFF the group already wrote, in
`microservices/gateway/gateway.conf.template`. It ran under Compose from the
start; it was missing here because when this cluster was built its routing was
translated into Ingress objects and the container was dropped. The routing came
across. The token exchange and the cross-site write guard did not, because the
ingress controller cannot do either.

It now runs as a pod *behind* the ingress controller:

```
browser -> ingress-nginx (routing) -> gateway (cookie -> token) -> service
```

Two nginx processes in a row, which reads like duplication and is not. The
ingress controller belongs to the platform and knows where Services live; the
BFF belongs to the application and knows how a session becomes a token.

Sign in at <http://localhost/oauth2/authorization/keycloak> with either seeded
user. The redirect chain ends at `/player-profile`, which belongs to a frontend
that is not deployed, so the last hop is a 404 from the ingress controller --
**the login still worked**. The session cookie is set one hop earlier, on the
callback, and `/admin` works from that point on.

**A first-time user needs an account profile before `/admin` works.** This one
is worth knowing before it happens to you, because the symptom points the wrong
way. AccountManager refuses to mint a token for a session with no account row
behind it:

```java
profiles.find(identity.issuerBytes(), identity.subjectBytes())
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
```

The BFF passes that 403 straight through, so a freshly seeded `author` who has
signed in correctly still gets 403 from `/admin` -- which reads exactly like
"the ADMIN role is missing" and is not. `/api/accounts/me` tells them apart: it
answers 200 with `"profile": null`. Create one from the signed-in page:

```js
const c = await (await fetch("/api/accounts/csrf")).json();
await fetch("/api/accounts/me", { method: "PUT", credentials: "same-origin",
  headers: { "Content-Type": "application/json", [c.headerName]: c.token,
             "X-Requested-With": "XMLHttpRequest" },
  body: JSON.stringify({ displayName: "Author" }) });
```

A frontend would do this as part of onboarding. With none deployed, it is a
manual step on a fresh `account-vault`.

**The annotation route does not work, and it is worth knowing why.** Expressing
the exchange as ingress annotations would avoid running a container, but it
needs `configuration-snippet` to copy the token into an `Authorization` header,
and the admission webhook refuses it outright:

```
admission webhook "validate.nginx.ingress.kubernetes.io" denied the request:
nginx.ingress.kubernetes.io/configuration-snippet annotation cannot be used.
Snippet directives are disabled by the Ingress administrator
```

`auth-response-headers` cannot stand in: it copies a header under the same
name and cannot rename `X-Access-Token` to `Authorization`. Having
AccountManager send both headers would not close it either, because
`/api/accounts/gateway-session` requires `X-Gateway-Secret`, and the controller
cannot put a header on an `auth-url` subrequest without `auth-snippet` -- the
same webhook, the same refusal. Snippets have been off by default since
ingress-nginx 1.9.

**A bearer token no longer works through the front door, by design.** The BFF
answers with `proxy_pass_request_headers off` and then puts back only what the
service needs, which is what makes a smuggled `Authorization` header impossible
rather than merely unlikely. A client presenting its own token to
`http://localhost/admin` has it discarded and gets 401. That is the intended
shape -- under Compose the BFF is the only front door -- but it does mean API
clients have to reach the service directly. The NodePort on 30081 is there for
that, and `verify.ps1` uses it to check the service's own authorization apart
from this route.

**`ACCOUNT_WEB_ORIGIN` is set in two places and they must agree.** The realm
builds AccountManager's allowed redirect URI from it; AccountManager builds the
redirect it asks for from its own copy. Disagreement fails the login with
`Invalid parameter: redirect_uri` and names neither side. Both are
`http://localhost:5173` here. And because a realm is imported only into an
empty data directory, changing it does not reach a Keycloak that has already
started -- see the reset above.

**Why 5173 and not the ingress.** The frontend is not a workload in this
cluster. It stays on the host, so the browser's origin is the dev server's and
not the front door's: the SPA fetches relative paths, which means whatever
serves the SPA also has to carry the API to it. 5173 is Vite's port and
`vite.config.ts` sets `strictPort`, so Vite will fail rather than move to 5174
and break the redirect.

### Reaching the cluster from a browser

Three things have to line up, and the first two are easy to forget.

1. The realm has to know the origin. If `ACCOUNT_WEB_ORIGIN` changed since
   Keycloak first started, empty its volume -- scale to zero, clear
   `/var/lib/choose-your-fate/keycloak`, scale back up.
2. The dev server has to proxy to the cluster rather than to Compose:

   ```powershell
   $env:CYF_API = 'cluster'; npm run dev
   ```

   Without it the SPA talks to Compose on 8083 and 8092 while the login
   redirect comes back to 5173, which is the confusing half-state: the sign-in
   succeeds and every call afterwards goes somewhere else.
3. The certificate is self-signed. The proxy is told to accept it; the browser
   is not, and it never sees it anyway, because the only thing the browser
   loads over TLS is nothing -- it talks to the dev server over plain HTTP, and
   the dev server talks to the ingress.

### Reaching the cluster from an API client

A browser is not needed to get a token. `choose-your-fate-web` is a public
client with direct access grants enabled, so the password grant works against
the realm's own seeded users:

```powershell
curl.exe -s -X POST "http://localhost/auth/realms/choose-your-fate/protocol/openid-connect/token" -H "Content-Type: application/x-www-form-urlencoded" -d "grant_type=password&client_id=choose-your-fate-web&username=player&password=<from the realm file>&scope=openid"
```

**That token does not work through the front door, and it is not meant to.**
The BFF asks for a session and discards whatever `Authorization` header came
in, so the ingress answers 401 with a perfectly valid token in hand. Use the
service's own NodePort instead -- CharacterManager 30010, RecapManager 30090,
SceneManager 30080, StoryContentManager 30081, StoryPathManager 30091,
AccountManager 30092.

Measured on 9 December, CharacterManager on 30010:

| | no token | `player` | `author` |
|---|---|---|---|
| `/choose-your-fate/characters` | 401 | 403 | 200 |
| `/choose-your-fate/characters/all/view` | 401 | 200 | 200 |
| `/choose-your-fate/race-details` | 401 | 200 | 200 |

The 403 is the interesting column: the service is reading the role inside the
token, not merely checking that a token exists.

`postman/choose-your-fate-cluster.postman_collection.json` is that table as a
runnable collection, plus the front-door half. Import it, fill in the two
password variables from the realm file, and turn off SSL certificate
verification -- the ingress certificate is self-signed. Every request asserts
its status code, so the Collection Runner gives a pass or a fail rather than
thirteen bodies to read.

**To exercise the cookie path instead**, Postman has to do what a browser does
-- follow `/oauth2/authorization/keycloak`, post the Keycloak login form, and
keep `ACCOUNT_SESSION` in its cookie jar. There is no shortcut: AccountManager
keeps sessions in the pod's own memory, with no Spring Session store behind
them, so there is no row anywhere to read a session id out of, and an invented
one just starts an empty unauthenticated session. It also means a restart of
AccountManager signs everybody out, and that `replicas: 1` is load-bearing.

**Every browser-reachable path goes through the BFF.** `ingress-public.yaml`
lists four prefixes and sends all of them to the `gateway` Service, which owns
the route table. The services' own addresses appear only in
`gateway.conf.template`. The one exception is `/ws`, AccountManager's SOAP
endpoint for the JWT verification key: no browser, no cookie, nothing to
exchange.

---

### TextToSpeechManager, and what it brought with it

Added 1 December, when `main` gained the service. It is three objects, not one:
`text-to-speech-manager`, a MySQL `tts-vault` for job metadata, and
`tts-audio-store` — MinIO — for the audio itself. Audio and metadata are kept
apart deliberately; the service's own `SERVERLESS_GUIDE.md` explains why.

Neither has a route through the gateway and neither has a NodePort. The
service speaks GraphQL over HTTP since the merge on 4 December -- it spoke gRPC
before, and `speech.proto` and `GrpcSpeechClient.java` are both gone -- so a
debugging door would now be plain `curl` against `/graphql`. The audio store is
an administrative interface. Both are reached with a port-forward:

```powershell
kubectl -n choose-your-fate port-forward svc/tts-audio-store 9002:9000 9003:9001
```

**It runs the service's `local` profile, and that is a deliberate departure
from the accepted design.** The guide specifies Knative scaling the application
to zero with authenticated CloudEvent delivery. This cluster has no Knative, so
the service consumes RabbitMQ directly instead. Installing Knative Serving and
Eventing would add a second control plane to a single-node laptop cluster, and
the delivery half -- a RabbitMQ source that mints its own authenticated
CloudEvents -- is a project of its own that exists only to turn a queue the
service already reads into HTTP requests. KEDA, which is installed, scales a
queue consumer on the same signal. The manifest says all of this at the top of
the file.

**Synthesis does not work in this cluster.** It did until 4 December, with
`TTS_PROVIDER_MODE=mock` playing a bundled tone. That merge deleted the mock
provider, the bundled tone and the mode switch: the service now calls
ElevenLabs over the network, always, and refuses to start without a key --
`tts.provider-key must be configured`, at bean creation. `setup.ps1` writes a
visibly fake placeholder when no real key is in the environment, so the pod
runs and every synthesis fails into the dead-letter queue rather than the pod
crash-looping. Set `ELEVEN_LABS_API_KEY` in the shell before running
`setup.ps1` for real audio. It belongs in the Secret and nowhere else. A key
baked into an image is readable by anyone who can pull that image, and an image
layer keeps it even after a later layer deletes the file. The GHCR packages are
private today, but that is a setting somebody can change in two clicks, and the
repository itself is already public.

To watch the whole path work, publish a recap event and look at what appears:

```powershell
kubectl -n choose-your-fate exec deploy/rabbitmq -- rabbitmqadmin -u <user> -p <pass> --non-interactive publish message --exchange choose-your-fate.recap --routing-key recap.generated.v2 --payload '{"eventType":"RecapGenerated","eventVersion":2,"eventId":"probe-1","text":"The party crossed the bridge at dusk."}'
```

Before 4 December that drained the queue to zero and left
`speech/v1/<sha256>.mp3` in MinIO with a `speech_job` row in state `READY` --
broker, consumer, synthesis, object store, metadata, in one pass.

With the placeholder key in place it was run again on 4 December, and this is
what it does now:

```
text-to-speech-manager.recap-generated       0 messages
text-to-speech-manager.recap-generated.dlq   1 message
speech_job   state=FAILED  attempts=3  error_code=GENERATION_FAILED
```

So the event path is still worth probing this way, and it still proves most of
what it used to: the exchange routed, the consumer picked the message up, the
job row was created and leased, the retry ran its three attempts, and the
failure dead-lettered instead of vanishing or looping. Only the synthesis call
and the object write are missing, and the `READY` row from 1 December is still
in the table next to it as evidence that those worked when there was something
to call.

### Routes through the gateway

| Path | Service | Route group |
|---|---|---|
| `/admin/...` | **gateway** (BFF) -> storycontent-manager | admin, 5 rps |
| `/oauth2/authorization/keycloak` | **gateway** -> account-manager | session |
| `/login/oauth2/code/keycloak` | **gateway** -> account-manager | session |
| `/auth/keycloak/logout` | **gateway** -> account-manager | session |
| `/api/accounts/{me,csrf}` | **gateway** -> account-manager | session |
| `/auth/...` | keycloak | auth |
| `/scenes/...` | scene-manager | public, 50 rps |
| `/choose-your-fate/ai/...` | recap-manager | public |
| `/choose-your-fate/{characters,inventories,items,loadout,quests,race-details}` | character-manager | public |
| `/api/{character-details,equipment}` | character-manager | public |
| `/ws/...` | account-manager | public |

`/choose-your-fate` is listed prefix by prefix rather than as one catch-all:
two services share that root, and a catch-all would hand one of them the other's
traffic.

The session routes are `Exact`, not `Prefix`, for a related reason: the BFF
matches exactly those five paths and sends everything else to the frontend, so
a prefix would route paths it has no rule for and collect a 502. They also go
through the BFF rather than straight to account-manager on purpose. That
service also serves `/api/accounts/gateway-session`, which hands a real access
token to anyone holding the shared gateway secret; the BFF answers 404 for it,
so it stays reachable only from inside the cluster. A `/api/accounts` prefix
pointed at the service would publish it.

`/auth/keycloak/logout` is the odd one out. `/auth` belongs to Keycloak, but
Spring Security's logout URL sits under the same prefix. An `Exact` path wins
over a `Prefix` path in nginx, so that one entry reaches the BFF while the rest
of `/auth` still reaches Keycloak. It works; the collision is the
application's, not the cluster's.

To see the table as the cluster has it, with the pod addresses each route
actually resolves to:

```powershell
kubectl describe ingress -n choose-your-fate
```

An empty backend there — `<error: endpoints "x" not found>`, or nothing in the
parentheses — means the Service selector or the readiness probe is the problem,
not the route. It is the first thing to look at when a path returns 503.

---

## Looking at the cluster

There is no web UI for the gateway itself: the controller is a reconcile loop
over your Ingress objects, so a UI with buttons would be a second source of truth
that the next `kubectl apply` would overwrite. Three things instead.

### Lens

A desktop app, not a website. It reads the kubeconfig you already have, so
nothing is installed into the cluster. It shows the Ingress objects, live pod
logs and a terminal that exec's into a pod. If you have it, it covers most of
what follows.

One warning: Lens offers to install its own bundled Prometheus ("Lens Metrics")
into a `lens-metrics` namespace. Do not accept it on a cluster where someone else
is setting up monitoring — two Prometheus installs scrape the same targets with
no sign of which one a graph came from.

### The Kubernetes Dashboard

Installed only by `setup.ps1 -WithDashboard`. Two commands, in two terminals:

```powershell
kubectl -n kubernetes-dashboard port-forward svc/kubernetes-dashboard-kong-proxy 8443:443
```

```powershell
kubectl -n kubernetes-dashboard create token dashboard-viewer
```

Then open <https://localhost:8443/>, accept the self-signed certificate, and
paste the token. It expires after an hour; mint another with the same command.

The dashboard is **read-only**. It logs in as a ServiceAccount bound to the
built-in `view` role, which cannot change anything and cannot read Secrets. Most
guides bind `cluster-admin` instead. The `roleRef` in `setup.ps1` is a one-line
change if the group wants more.

CPU and memory graphs will be empty. That needs `metrics-server`, which is not
installed — see **Metrics** below for why.

### The gateway's own config

When you want to see what nginx is actually running rather than what you asked
for:

```powershell
kubectl exec -it -n ingress-nginx deploy/ingress-nginx-controller -- /bin/bash
```

`/etc/nginx/nginx.conf` inside that pod is generated from `/etc/nginx/template/
nginx.tmpl` every time an Ingress object changes. Never edit it — it is
overwritten on the next reload. Two things in it are worth reading once:

- Both Ingress objects are merged into a **single `server` block** for
  `localhost`. The route groups are not separate servers; they are per-location
  `limit_req` zones inside one.
- Each `Prefix` path becomes **two** locations, `location = "/scenes"` and
  `location "/scenes/"`. Kubernetes defines `Prefix` as matching whole path
  segments, so `/scenesfoo` must not match — and a bare `location /scenes` would,
  because nginx matches characters.

You will not find pod addresses in that file. Upstreams are resolved at request
time by a Lua balancer, which is why replacing a pod does not reload nginx. The
live list is:

```powershell
kubectl exec -n ingress-nginx deploy/ingress-nginx-controller -- curl -s http://127.0.0.1:10246/configuration/backends
```

And the access log, which names the upstream that served each request:

```powershell
kubectl logs -n ingress-nginx deploy/ingress-nginx-controller -f
```

---

## How it is laid out

One folder per service, each holding its `deployment.yaml` and `service.yaml`,
with a `persistentvolume.yaml` where there is a database. That is what makes
`kubectl apply -R -f kubernetes` a single command.

```
kubernetes/
  00-namespace/          the namespace, named 00- so apply -R creates it first,
                         plus the default ServiceAccount carrying the pull secret
  rabbitmq/              broker + volume + management NodePort
  storycontent-manager/  }
  recap-manager/         }  one folder per service:
  account-manager/       }  deployment.yaml, service.yaml, nodeport.yaml
  character-manager/     }
  scene-manager/         }
  storypath-manager/     }
  scene-indexer/         deployment only -- nothing calls a projector
  story-content-vault/   }
  recap-vault/           }  one folder per database:
  character-vault/       }  deployment, service, persistentvolume
  storypath-vault/       }
  scene-read-model/      }
  ingress/               the two route groups
  prometheus/            the autoscaler's metrics input, not group monitoring
  alloy/                 DaemonSet shipping pod logs to the Loki in monitoring/
  scripts/               setup, deploy, verify, get-session, loadtest, teardown, set-registry
    lib/                 shared by the scripts: env-file.ps1 reads .local/ghcr.env and .env
```

### Adding a service

Copy the folder of the service that resembles yours and change the names. In
practice:

1. `mkdir kubernetes/<your-service>`, then copy `deployment.yaml`,
   `service.yaml` and `nodeport.yaml` from `character-manager/` — or from
   `storycontent-manager/` if your service has Actuator.
2. Replace every occurrence of the old name. One name per service: the
   Deployment, the Service, the image and ideally the Maven artifact all use the
   same string.
3. Set `containerPort` and the NodePort to yours. NodePorts have to be in
   30000–32767 and unique; the ones in use are listed above.
4. If it needs a database, copy a `*-vault/` folder too and add its secret to
   `setup.ps1`.
5. Add a path to `ingress/ingress-public.yaml`.
6. Add it to the `$Services` list in `deploy.ps1`.

Nothing else. No change to any existing service, and no change to the deploy
command.

---

## Names

Kubernetes names become DNS names, so they have to be agreed rather than chosen
independently. Lowercase with hyphens, and the same string for the Deployment,
the Service and the image.

Several folders in `microservices/` do not match, which is why the table is
here rather than left implicit:

| Folder in `microservices/` | Name here | Note |
|---|---|---|
| `storycontent-manager` | `storycontent-manager` | matches |
| `recapManager` | `recap-manager` | folder is camelCase; the Maven artifact is already `recap-manager` |
| `accountManager` | `account-manager` | folder is camelCase; the Maven artifact is already `account-manager` |
| `character-manager-service` | `character-manager` | the `-service` suffix says nothing the rest of the name does not; its Maven artifact is still `choose-your-fate-backend`, left over from the monolith |
| `Scenes/scene-manager` | `scene-manager` | matches |
| `Scenes/scene-indexer` | `scene-indexer` | matches |
| `gateway` | `gateway` | matches, and see the warning below |

Renaming a folder or a Maven artifact is the owner's call, so the Kubernetes
names were chosen to be right and the mismatches are recorded here instead.

**"Gateway" means two things in this repository, and the older meaning is the
looser one.** Most of the prose here, and `$Gateway` in `verify.ps1`, means the
front door -- the ingress controller on `localhost:80`. Since 5 December there
is also a pod, a Deployment and a Service literally called `gateway`: the BFF
from `microservices/gateway/`, which sits behind the ingress controller and
exchanges session cookies for tokens. Where it matters the text says "the BFF"
or "the front door" instead. `kubectl -n choose-your-fate get deploy gateway`
is always the BFF; the ingress controller lives in the `ingress-nginx`
namespace.

Databases are named after what they hold, following the names already in the
compose files: `story-content-vault`, `recap-vault`, `character-vault`, and
`scene-read-model` for the Mongo instance behind the scene services.

---

## Images and the registry

**The images are named for GHCR**, under the repository's own namespace:

```
ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2/<service>
```

That was settled on 6 December, when PR #34 added a GitHub Actions workflow per
service. Each builds its service and publishes two tags, `:main` and the commit
sha. The namespace here is the one those workflows produce, so the manifests
name images CI is already building.

The references said `registry.invalid` until then. `.invalid` is reserved by
RFC 2606 and can never resolve, so a missing image failed loudly rather than
pulling whatever stranger owned that name on Docker Hub. `set-registry.ps1`
rewrites all nine, and takes `registry.invalid` to put the placeholder back.

**Naming a registry is not the same as pulling from one, and this cluster still
does not.** `deploy.ps1` builds every image locally, and `imagePullPolicy` is
`IfNotPresent`, so a locally built image of that name wins before the kubelet
ever asks GHCR. Kubernetes cannot use local images on kind or minikube, but it
**can** on Docker Desktop, which is the runtime this group chose:

```
Normal  Pulled  kubelet  Container image "ghcr.io/.../storycontent-manager:1.0.3"
                         already present on machine and can be accessed by the pod
```

Two things make that work and both are in the manifests: an explicit version tag
rather than `:latest`, and `imagePullPolicy: IfNotPresent`. With `:latest` the
default policy is `Always`, which forces a registry lookup.

That is deliberate rather than unfinished. The cluster has to come up on a
laptop with no network and with nobody having pushed, because that is what
`verify.ps1` and the demo rest on.

### Pulling from GHCR

**The access half is done, and it is in files rather than in commands you have
to remember.** The packages CI publishes are private -- a GHCR package stays
private even when its repository is public, which is the case here, and GHCR's
anonymous token endpoint says so plainly:

```
{"errors":[{"code":"UNAUTHORIZED","message":"authentication required"}]}
```

A private registry needs an `imagePullSecret`, and the tempting place to put one
is in every Deployment. `00-namespace/serviceaccount.yaml` puts it in one place
instead: the namespace's `default` ServiceAccount, which every pod here uses
because none of them names another. One file, nine Deployments that stay free of
registry credentials, and nothing to forget when a tenth service arrives.

The Secret it names is not in this repository and must not be, because it holds
a GitHub token. `setup.ps1` creates it the way it creates every other
credential -- from the environment:

```powershell
$env:GHCR_USER = 'your-github-username'
$env:GHCR_PAT  = '<a PAT with read:packages, and nothing else>'
.\kubernetes\scripts\setup.ps1
```

Retyping that every session gets old, so both scripts read these four files,
nearest first, and merge them -- `scripts/lib/env-file.ps1` is the one place
that knows the list:

```
.local/ghcr.env                  this working tree
<main checkout>/.local/ghcr.env  when this is a git worktree
.env                             this working tree
<main checkout>/.env
```

All four take the same `KEY=value` shape. They are merged rather than
first-one-wins, so a token can live in `.local/` while `CYF_IMAGES` lives in
`.env` and neither has to move; where the same key appears twice, the nearer
file wins. For the credential the environment still beats all of them, which
keeps a one-off override and a CI runner working unchanged:

```
GHCR_USER=your-github-username
GHCR_PAT=ghp_...
```

**Why four and not one.** A git worktree is its own working directory and
`.local/` is gitignored, so it is not shared -- each worktree would otherwise
need its own copy of a token that expires. The main checkout is found with
`git rev-parse --git-common-dir`, which points at the real `.git` from anywhere
in the repository, unlike `--git-dir`. And `.env` is read because the
repository already has one that `docker-compose.yml` uses, and somebody who
keeps every other local setting there should not have to keep one apart.

**Why one shared file and not a parser in each script.** `setup.ps1` and
`deploy.ps1` both need this, and two copies of the same twelve lines drift:
one learns about `.env`, the other does not, and the difference only shows up
when a value lands in the file the wrong script reads.

**`.local/ghcr.env` is still the better of the two**, which is why it is looked
at first. Not for a technical reason -- `docker-compose.yml` declares no
`env_file:`, so `.env` is used for substitution in the compose file and is never
injected into a container -- but because `.env` has a committed `.env.example`
beside it. That makes it the file whose *shape* the group shares, and a GitHub
token does not belong in a shape anybody publishes. `.local/` has no committed
counterpart and means this machine only, which is what a personal pull
credential is.

Use a PAT scoped to `read:packages` alone and give it an expiry -- it is a pull
credential, and nothing here needs it to write. GHCR only accepts a classic
token for this; fine-grained tokens are not supported for the container
registry.

Leave both unset and setup says so and continues. A ServiceAccount naming a
Secret that does not exist is harmless: the kubelet notes it has no credential
for that registry and carries on, which is exactly the situation while images
are built locally.

**Run end to end on 7 December, not assumed.** `deploy.ps1 -Images Auto`
resolved seven digests from GHCR, built the two that have nothing published,
and the kubelet pulled the seven itself:

```
Successfully pulled ".../scene-manager@sha256:dd87fb36985a..." in 6.646s. Image size: 519218658 bytes.
Successfully pulled ".../recap-manager@sha256:4d2a18665194..." in 15.767s. Image size: 497498482 bytes.
    ... five more ...
Container image ".../tts-audio-store:0.1.0" already present on machine
Container image ".../keycloak:26.8.2" already present on machine
```

`verify.ps1` then passed 24 of 24 against those images, so what CI builds and
what this directory builds are interchangeable rather than merely similar.

One detail worth keeping: `scene-manager` runs two replicas, and the events
show the first pulling while the second reports `already present on machine`.
That is a registry pull and local reuse inside one Deployment, which is what
`IfNotPresent` against a digest is supposed to look like.

### Choosing where the images come from: `-Images`

`deploy.ps1 -Images <Local|Registry|Auto>`.

| | What it does |
|---|---|
| `Local` | Builds every image on this machine. **The default.** |
| `Registry` | Pulls every image from GHCR. Builds nothing. Fails, naming them, if any service has nothing published. |
| `Auto` | Per service: registry where there is something to use, local build where there is not. |

**Why a switch and not an automatic fallback.** The intuitive wish is "pull from
GHCR, and build locally if that fails". Kubernetes cannot express it. There are
three pull policies and no more: `Always` asks the registry every time and
fails the pod if it does not answer, `IfNotPresent` takes a local image if there
is one and otherwise pulls, `Never` never pulls. None of them means "registry
first, local second". That was measured, not assumed -- a pod was given an image
that **was** in the local store under exactly the right name, with `Always` and
no credential, and went to `ImagePullBackOff` with a usable copy sitting beside
it.

So nothing falls back on its own. The decision has to be taken before the
manifest reaches the cluster, and `deploy.ps1` is the only thing in this
repository that can take it: it runs on a machine that knows whether it has a
network and can ask GHCR what exists. Kubernetes then gets one unambiguous
answer either way.

**Registry and Auto pin a digest, not a tag.** A tag moves -- `:main` is
rewritten whenever anyone merges, and the group's shared publisher bumps a
version tag by itself -- so a manifest naming a tag describes a different image
on different days. `deploy.ps1` asks the registry what `:main` points at,
renders a throwaway copy of `kubernetes/` with `repository@sha256:...` in place
of the tag, and applies that. The committed manifests are never rewritten: a
digest belongs to one deploy, not to the repository.

The lookup uses `docker buildx imagetools inspect`, which asks the registry and
downloads nothing. `docker pull` would also yield the digest, but it would put
the image in Docker Desktop's store -- and its Kubernetes shares that store, so
the kubelet would find the image "already present on machine" and never contact
GHCR. The pull being demonstrated would silently not happen.

**Local stays the default** because the cluster has to come up on a laptop with
no network, which is what `verify.ps1` and the demo rest on. `-Images Registry`
is the one to run when the point is to show the CI path.

**Setting it once instead of every run.** Put `CYF_IMAGES` in any of the files
below and it becomes the default:

```
CYF_IMAGES=Auto
```

Order of precedence: the command line, then `CYF_IMAGES`, then `Local`. So
`-Images Local` on a single run still overrides a file that says `Registry`,
without editing anything. The script prints which value it used and where it
came from:

```
[ok]   images: Registry (from ...\.local\ghcr.env)
[ok]   images: Local (from the command line)
```

That line is not decoration. A setting read silently out of a file nobody
remembers writing is worse than no setting at all, and a deploy you cannot
explain afterwards is what this whole section exists to prevent. A value that
is not one of the three is refused by name, with the file it came from.

### What is covered, and the two names that do not line up

As of 8 December, all ten images resolve from GHCR: storycontent-manager,
recap-manager, account-manager, character-manager, scene-manager, scene-indexer,
text-to-speech-manager, storypath-manager, keycloak and tts-audio-store. Each is
a package of its own under `ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2/`, so
`-Images Registry` now has every image it asks for.

Eight of them were published by the shared workflow, with a
`<service>/v<version>` git tag beside each. The last two were not, and the
difference matters the next time either has to go up. `keycloak` and
`tts-audio-store` were pushed by hand on 8 December, under the tags the
manifests already name -- `keycloak:26.8.2` and `tts-audio-store:0.1.0`. Their
workflow runs had been failing at the very last step: every layer uploaded, and
then the manifest push came back `denied`. That is what leaves a package holding
nothing, which is how both looked on the packages page -- present, private,
zero downloads, no version. A push from a personal access token carrying
`write:packages` created the first version in each, and `read:packages` is not
enough: the attempt before it came back `permission_denied: The token provided
does not match expected scopes`.

Whether their workflows can publish now is untested. `GITHUB_TOKEN` can push to
a package that already exists and is linked to the repository, so a run may well
work now that each holds a version -- but nobody has tried, so treat these two
as the ones to check by hand after a change. Both trigger only on their own
narrow path (`kubernetes/keycloak/Dockerfile`, and the MinIO tools directory
under `microservices/textToSpeechManager/`), so most merges do not touch them at
all, and a run that never starts looks exactly like one that failed.

One thing to watch if a run does succeed: the hand-pushed tags are not the ones
the workflow uses. It derives its version from `<service>/v<version>` git tags,
and both services already have a `v1.0.0` tag left behind by a failed run, so
the next successful run publishes `1.0.1` beside the `26.8.2` and `0.1.0` that
are there now. The manifests would need repinning to match.

Neither is a service of ours -- one is MinIO compiled from source, the other is
Keycloak with its build-time configuration baked in -- which is why the group
has not had to decide who owns their release cadence.

The frontend has no image and no workflow at all; it is not deployed here.

Two mismatches are worth knowing about, because both are the kind that only
surface as `ImagePullBackOff`:

1. **`text-to-speech-manager` is published as `tts-manager`.** The group's
   `tts-manager.yml` passes `service-name: tts-manager` to the shared
   publisher, while the Deployment, the Service and this directory all use the
   longer name. The manifest names the image CI actually publishes; `deploy.ps1`
   and `set-registry.ps1` both carry the pair explicitly rather than assuming
   the two names are the same. Renaming either side is the group's call.

2. **Every service is on a different version, and the manifests say which.**
   Until 7 December all nine pinned `:0.1.0`, a tag nobody had ever published.
   Nothing broke -- `Local` builds under whatever name the manifest gives, and
   `Registry` substitutes a digest -- but a plain `kubectl apply -R -f
   kubernetes` could not pull anything, and the file read as though a version
   had been chosen.

   The shared publisher derives a version from git tags named
   `<service>/v<version>`, starting at `1.0.0` and bumping the patch on every
   release that touches the service. They therefore drift apart, and the tempting
   assumption -- that they are all on the same number -- is wrong. As of
   8 December:

   | Image | Version |
   |---|---|
   | `recap-manager` | 1.0.7 |
   | `account-manager` | 1.0.5 |
   | `character-manager` | 1.0.4 |
   | `tts-manager` | 1.0.4 |
   | `storycontent-manager` | 1.0.3 |
   | `storypath-manager` | 1.0.2 |
   | `scene-manager` | 1.0.1 |
   | `scene-indexer` | 1.0.1 |

   `1.0.3` does not exist for `scene-manager`, `scene-indexer` or
   `storypath-manager`, so pinning one number across the board would be
   `ImagePullBackOff` on three of them.

   These numbers go stale as soon as somebody merges, and that is tolerable:
   `deploy.ps1` resolves `:main` to a digest and substitutes it, so the tag in
   the file is what a bare `kubectl apply` would pull, not what a normal deploy
   uses. Re-reading them is one command:

   ```powershell
   git fetch --tags; git tag --list "*/v*" --sort=-version:refname
   ```

   `tts-audio-store` and `keycloak` keep the tags they have -- `0.1.0` and
   `26.8.2` -- because neither is published. The second is Keycloak's own
   version, which is worth keeping as it is.

`deploy.ps1 -Push` still exists for pushing a locally built image up, which
needs `docker login ghcr.io` first.

### Everything that is not committed, in one list

Two directories hold what a working cluster needs and the repository must not:

| | What is in it |
|---|---|
| `.local/` | the JWT keypair, the gateway TLS pair, and `ghcr.env` if you keep the token there |
| `.env` | what `docker-compose.yml` reads, and `CYF_IMAGES` if you keep it there |

Both are gitignored -- `.local/` twice over, by `.local/` and `**/.local/`.
`.env.example` is committed and is the template for the second; there is
deliberately no committed template for the first, because its contents are
per-person rather than per-project.

### Two kinds of Dockerfile

Two services -- `storycontent-manager` and `character-manager` -- have a
Dockerfile starting with `COPY target/*.jar` and expect the jar to exist
already. The other five run Maven themselves in a build stage. `deploy.ps1`
handles both: it runs Maven in a container for the first kind, driven by the
`NeedsJar` flag in its service table.

That flag has to match the Dockerfile, and on 4 December both values had
drifted. `recap-manager` and `account-manager` had moved to the self-building
pattern on main, so Maven ran twice for them -- slow, but it worked.
`character-manager` was the other way round and that one bites: it needs a jar
and was marked as not needing one. It worked anyway for as long as a `target/`
directory happened to be left over from an earlier build, and since `target/`
is gitignored, nothing showed it. On a clean checkout the build fails with
`lstat /target: no such file or directory`.

If a service's Dockerfile changes shape, this flag changes with it.

---

## Probes: what is wired up, and what is not

Each service should have **both** probes. Liveness asks whether the process is
alive; a failure restarts the pod. Readiness asks whether it can serve; a failure
takes it out of the Service without restarting it. A service that cannot reach
RabbitMQ should not be restarted — that will not bring the broker back — but it
must not receive traffic either.

Where it stands:

| Service | Liveness / readiness | Readiness reflects |
|---|---|---|
| `storycontent-manager` | `/actuator/health/liveness` and `/actuator/health/readiness` | process state **and the broker** |
| `recap-manager` | TCP on 8090 | the port being open |
| `scene-manager` | TCP on 8080 | the port being open |
| `account-manager` | TCP on 8092 | the port being open |
| `character-manager` | TCP on 8010 | the port being open |
| `scene-indexer` | **none** | — |

**Why four services are on TCP probes.** `spring-boot-starter-actuator` appears
in exactly one pom in this repository. Without it there is no `/actuator/health`
to ask, so the probe only asks whether the port is open. That is weaker: a pod
whose connection pool is exhausted still accepts TCP, and still gets traffic.

**Why `scene-indexer` has none at all.** It sets
`spring.main.web-application-type: none`, so there is no listening port for a
probe to ask. Kubernetes restarts it if the process exits and does nothing if it
hangs with its broker connection gone.

None of this is fixed here, because four of those five services belong to other
people. The fix is written out below so the group can decide on it.

### The proposed fix, for the group

Per service, two changes:

**1. Add the dependency** (`pom.xml`):

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

**2. Expose the health endpoint** (`application.properties` / `.yml`):

```properties
management.endpoints.web.exposure.include=health,info
management.endpoint.health.probes.enabled=true
```

Spring Boot detects that it is running on Kubernetes and splits
`/actuator/health/liveness` from `/actuator/health/readiness` by itself. Then
in this repository, swap `tcpSocket` for `httpGet` in that service's
`deployment.yaml`.

**Two services need something extra.**

`recap-manager`: its `SecurityConfig` ends in `anyRequest().authenticated()`, so
an unauthenticated probe gets `401`, which counts as a failed probe. Adding the
dependency alone makes things *worse* — the pod starts failing probes it
currently passes. `/actuator/health/**` has to be permitted:

```java
authorize.requestMatchers("/actuator/health/**").permitAll();
```

`scene-indexer`: drop `spring.main.web-application-type: none`. It then starts a
web server that nothing routes to, which is fine — what makes the indexer
unreachable is that no Service object points at it, not that no port is open.

**What readiness should include** differs per service, and is worth deciding
rather than copying:

| Service | Readiness group | Why |
|---|---|---|
| `storycontent-manager` | `readinessState, rabbit, db` | every write both persists and publishes |
| `scene-manager` | `readinessState, mongo` | serves reads; does not publish on the read path |
| `scene-indexer` | `readinessState, rabbit, mongo` | consumes and projects, so it needs both |
| `recap-manager` | `readinessState, db` | serves from its own store |
| `character-manager` | `readinessState, db` | same |

Including a dependency the service does not need makes a pod drop out of the
Service for an outage it could have survived. Leaving out one it does need means
Kubernetes keeps routing requests to a pod that will fail every one of them.
Both are silent until the cluster is under load.

**You do not have to change code to set this.** Every Spring property can come
from the environment, so a readiness group is one entry in `deployment.yaml`:

```yaml
- name: MANAGEMENT_ENDPOINT_HEALTH_GROUP_READINESS_INCLUDE
  value: readinessState,rabbit
```

That is how `storycontent-manager` gets its broker-aware readiness here without
a line of source being touched, and it is how graceful shutdown is turned on for
every service in this tree:

```yaml
- name: SERVER_SHUTDOWN
  value: graceful
- name: SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE
  value: 30s
```

with `terminationGracePeriodSeconds: 45` on the pod, which must be the larger of
the two or Kubernetes kills the process in the middle of the work the setting
gave it time to finish.

---

## Showing the flow

Six steps that demonstrate the authentication path, in an order that builds an
argument rather than just producing green ticks. Each was measured on
5 December; the status codes below are what they actually returned.

Nothing here can be shown from the logs. The BFF marks the session subrequest
`access_log off`, and neither AccountManager nor StoryContentManager logs
incoming requests, so the internal hop is invisible by design. Every step below
therefore demonstrates it by consequence instead, which is the more convincing
evidence anyway: a log line can be written by anything, but a route that stops
working when you remove one pod proves what it depends on.

`get-session.ps1` signs in and prints a session cookie, so the terminal steps
need no browser:

```powershell
.\kubernetes\scripts\get-session.ps1
```

### 1. The browser holds nothing

Sign in at <http://localhost/oauth2/authorization/keycloak> as
`author` / `author-local-only`. The chain ends on a 404 at `/player-profile`:
that is the missing frontend, not a failed login.

In DevTools, **Application → Cookies → `http://localhost`**: there is one
cookie, `ACCOUNT_SESSION`, with **HttpOnly** ticked. In the console:

```js
document.cookie   // ""
```

*The page cannot read its own credential. An XSS on this origin has nothing to
steal.*

### 2. The request carries no token

In the console, with the Network tab open:

```js
await (await fetch("/admin/scenes/1", { headers: { "X-API-VERSION": "1" } })).text()
```

Returns `200` and the scene. Open that request in the Network tab: the request
headers contain `Cookie: ACCOUNT_SESSION=...` and **no `Authorization`**.

*The browser asked with a cookie and got authored content back. It never held a
token at any point.*

### 3. The token is real, and the service checks it

The BFF grants nothing on its own. StoryContentManager does full OAuth2
validation, and that is visible on the NodePort, which bypasses the front door
entirely:

```powershell
$t = curl.exe -s -X POST http://localhost/auth/realms/choose-your-fate/protocol/openid-connect/token -d grant_type=password -d client_id=choose-your-fate-web -d username=author -d password=author-local-only | ConvertFrom-Json
curl.exe -s -o NUL -w "%{http_code}`n" -H "Authorization: Bearer $($t.access_token)" -H "X-API-VERSION: 1" http://localhost:30081/admin/scenes/1
```

`200`. The same request with a `player` token gives `403`, and with no token at
all `401`.

*Signature, issuer, audience and role are all checked by the service. The 403 is
the one worth pointing at: 401 only proves a lock exists, 403 proves the role
inside the token was read and acted on.*

### 4. The exchange cannot be bypassed

Send that same valid author token to the **front door**:

```powershell
curl.exe -s -o NUL -w "%{http_code}`n" -H "Authorization: Bearer $($t.access_token)" -H "X-API-VERSION: 1" http://localhost/admin/scenes/1
```

`401`.

*This is the step worth dwelling on. The BFF answers `proxy_pass_request_headers
off` and then puts back only the headers the service needs, so a client-supplied
`Authorization` is discarded before it goes anywhere. That is what makes "the
browser never sees a token" a guarantee rather than a decoration: if the gateway
forwarded a header the caller chose, a stolen token would work through the front
door and the whole design would be theatre.*

*It also explains why an API client has to use the NodePort, or borrow a session
cookie. It is not that Postman is blocked. It is that nobody can supply that
header there, which is the point.*

### 5. The exchange happens on every request

```powershell
kubectl -n choose-your-fate scale deployment/account-manager --replicas=0
kubectl -n choose-your-fate wait --for=delete pod -l app.kubernetes.io/name=account-manager --timeout=90s
```

The same request now answers `503`, from the BFF's own `/_session_unavailable`
handler. Bring it back:

```powershell
kubectl -n choose-your-fate scale deployment/account-manager --replicas=1
```

It returns to `401` on its own within about ten seconds -- the `resolver`
directive has `valid=10s`, so the BFF re-resolves the new pod without being
touched. The measured sequence is `401 -> 503 -> 401`.

*Nothing was cached and no token was held anywhere. Every single request to
`/admin` re-asks AccountManager whether the session is still good, which is also
what makes a logout take effect immediately rather than when a token expires.*

### 6. The cross-site write guard

From the signed-in page:

```js
// without the header
(await fetch("/admin/verify-csrf-probe", { method: "POST", headers: { "X-API-VERSION": "1" } })).status   // 403
// with it
(await fetch("/admin/verify-csrf-probe", { method: "POST", headers: { "X-API-VERSION": "1", "X-Requested-With": "XMLHttpRequest" } })).status   // 404
```

The 403 body is an nginx page; the 404 comes from the service. So the first
request was stopped at the BFF and the second reached StoryContentManager.

The same thing from a terminal, which gives the identical pair:

```powershell
$c = .\kubernetes\scripts\get-session.ps1 -Quiet
curl.exe -s -o NUL -w "%{http_code}`n" -X POST -H "X-API-VERSION: 1" -H "Cookie: ACCOUNT_SESSION=$c" http://localhost/admin/verify-csrf-probe
curl.exe -s -o NUL -w "%{http_code}`n" -X POST -H "X-API-VERSION: 1" -H "X-Requested-With: XMLHttpRequest" -H "Cookie: ACCOUNT_SESSION=$c" http://localhost/admin/verify-csrf-probe
```

*A cross-site form cannot set a custom header -- trying starts a CORS preflight
that nothing here answers. That, with SameSite on the session cookie, is what
stops a forged write arriving with the user's credentials. Reads are exempt
because they change nothing.*

### What to say about step 4 and step 5

If there is time for only two, use those. The others show that it works;
those two show **what it protects against**, and step 5 proves the architecture
behaves the way the diagram claims rather than merely being configured to look
that way.

---

## What verification actually proves

`verify.ps1` runs nine checks -- 0 to 7, with a 1b -- and currently makes
twenty-four assertions, all of which pass on this cluster. What each one establishes:

**1 — Gateway routing.** `GET /admin/scenes/<unknown>` through the ingress is
answered by the BFF with 401. That confirms the ingress is listening on
`localhost:80`, the route matches, the Service selector finds the pod and the
container port is right. A second request to `/scenes/...` confirms a different
route group reaches a different service, and there the check reads the body to
tell the service apart from nginx.

This check used to demand that nginx *not* answer `/admin`, which was right
while that path went straight to StoryContentManager. Once the BFF went in
front of it on 5 December it was wrong -- the BFF is nginx, and refusing an
anonymous request is its job -- and the old wording would have failed a working
cluster. It now checks the first hop only; check 7 covers the rest.

This check used to POST to a stub on the skeleton, which answered `202` and
published an event for check 3 to find. The merge on 1 December replaced the
skeleton with the real implementation and the stub went with it — so the check
failed on a cluster that was working. Check 3 no longer watches a message
travel; it asserts on the bindings instead, which is what actually goes wrong.

**2 — Route groups.** Both Ingress objects are admitted at the same address with
different `limit-rps` values: same controller, same address, different policy.

**3 — Queue topology.** Lists the exchanges, queues and bindings the broker
actually has, and asserts that `scene-indexer` is bound to `storycontent.events`.

That assertion exists because of a bug that lived for weeks. StoryContentManager
published `scene-content.updated` to `storycontent.events` while `scene-indexer`
consumed `scene.changed` from `game.events`. Neither half logged an error,
neither was broken on its own, and the queue simply stayed empty — in separate
compose files both sides look healthy. `main` fixed it on 1 December. A binding
is the only evidence either way, which is why the check reads one rather than
watching a queue depth.

**4 — Readiness is real.** Scales RabbitMQ to zero and watches
`storycontent-manager`. Readiness should go false, the pod should leave the
Service endpoints, and the restart count should **not** change. That last part is
what proves the broker is in readiness and not in liveness. RabbitMQ is then
scaled back and readiness should recover on its own.

**5 — Autoscaling wiring.** Walks the chain from the gateway's counter through
Prometheus to KEDA and insists on a number arriving at the far end. It generates
no load; `loadtest.ps1` does that. The point is that autoscaling fails *quietly* —
every link can be healthy while the chain carries nothing, and the only symptom
is a service that never scales. A current value of `0` is a pass when nothing is
sending traffic. An empty query result is not.

It waits up to 90 seconds for every ScaledObject to report Ready, and that is not
padding. Check 4 takes RabbitMQ down and brings it back, and the queue-based
ScaledObject correctly goes not-ready while the broker is gone. Asserting
immediately after check 4 failed a healthy cluster — which is the worst kind of
check, because it teaches you to ignore the output.

**6 — Authentication and authorization.** Takes a token from Keycloak for each
seeded user and sends three requests to the service **on its NodePort**, not
through the front door: no token, a player's token, an author's token. The
answers have to be 401, 403 and 200. The 403 is the one worth having — 401 only
proves a lock exists, while 403 proves the service reads the role inside the
token and acts on it. It also asserts that the issuer Keycloak advertises is
character-for-character what StoryContentManager was configured with, which is
the single most common way the whole thing fails.

It goes to the NodePort deliberately. Through the front door the BFF discards a
client's `Authorization` header by design, so this check would fail on a
healthy cluster if it used `localhost:80`.

This check exists because of a gap the others left. Before Keycloak was
deployed, `/admin` answered 401 to everything and this script still reported
everything green: check 1 asks only whether the service or nginx answered, and
a 401 answers that perfectly well. The route was unusable and nothing said so.

**7 — The browser route.** Five assertions about the path a person takes:
`/admin` with no session is refused by the BFF with 401 rather than 503, which
also proves the BFF can reach AccountManager; `/api/accounts/me` is routed and
refuses an anonymous caller; `/api/accounts/gateway-session` is not reachable
from outside; AccountManager asks Keycloak for the redirect URI the front door
actually answers on; and Keycloak accepts that URI and serves a login form
rather than an error page.

**It stops at the password, on purpose.** Three things block a script from
completing the login over http, and all three are in the client:

- Keycloak marks `AUTH_SESSION_ID`, `KC_AUTH_SESSION_HASH` and `KC_RESTART`
  `Secure; SameSite=None`. A conforming client will not send a `Secure` cookie
  over http, so the credential POST arrives without them and Keycloak answers
  400. Browsers work because they treat `localhost` as a trustworthy origin and
  exempt it. .NET and curl do not.
- Running the Keycloak leg over https fixes that and breaks the next hop: .NET
  refuses to follow a redirect from https down to http, which is exactly what
  the callback to `ACCOUNT_WEB_ORIGIN` is.
- Windows PowerShell 5.1 then fails the TLS handshake against the ingress
  controller's self-signed certificate.

What is left unasserted is the password itself, and check 6 already proves the
realm accepts both seeded users. A check that fails on a working cluster is
worse than one that admits its limits — check 1 used to be exactly that, and
this is the same mistake one layer up.

The full path **was** verified by hand in a browser on 5 December: signed in as
`author`, then `/admin/scenes/1` returned 200 with scene content on nothing but
the session cookie; as `player` the same request returned 403 from the service;
a write without `X-Requested-With` was stopped by the BFF with 403 while the
same write with it reached the service; and `document.cookie` showed nothing,
so the token is never exposed to the page. The check prints the steps to repeat
that.

Checks 6 and 7 go through different code and both are needed. Check 6 reaches
the service straight from the ingress controller. Check 7 goes through the BFF,
which calls AccountManager to exchange the session for a token, strips every
header the browser sent and puts the token back. Any of those three steps can
break while check 6 stays green.

---

## Autoscaling

Three services scale automatically, on two different signals:

| Service | Floor | Ceiling | Scales at | Signal |
|---|---|---|---|---|
| `scene-manager` | 2 | 5 | 10 requests/second per pod | gateway request rate |
| `character-manager` | 1 | 5 | 10 requests/second per pod | gateway request rate |
| `text-to-speech-manager` | 1 | 4 | 5 queued messages per pod | RabbitMQ queue depth |

The first two run on `gateway counter → Prometheus → KEDA →
HorizontalPodAutoscaler`. KEDA runs a PromQL query every 15 seconds, divides the
result by the threshold and rounds up.

The third skips Prometheus entirely: KEDA asks RabbitMQ how deep the queue is.
Two signals rather than one is the point, not an inconsistency — the rule is to
scale on the signal closest to the work, and for a queue consumer no request
ever arrives at the gateway to count.

The broker scaler needs credentials as one URI, which a `TriggerAuthentication`
cannot assemble from two Secret keys. `setup.ps1` therefore reads
`rabbitmq-credentials` and writes the joined URI to `keda-rabbitmq-credentials`
on every run, so rotating the broker password cannot leave the autoscaler
authenticating with an old one.

### Watching it work

```powershell
.\kubernetes\scripts\loadtest.ps1
```

Runs k6 in a container — nothing to install — and prints the replica count
while the load runs. `-Service character-manager`, `-Rate 30` and `-Duration 2m`
all work. A measured run against `scene-manager` at 45 requests/second:

```
   t=0s     load starts, 2 pods
   t=86s    KEDA raises desired replicas 2 -> 5
   t=225s   all 5 pods ready and serving
   10668 requests, 0 failed, 0 rate-limited, p95 196ms
```

**The number that matters is 225, not 86.** Deciding to scale took 86 seconds;
the capacity took another 139. That is Spring Boot starting — about 20 seconds
of scheduling and init container, then a minute before the readiness probe
passes.

So autoscaling here does not rescue a sudden spike: by the time the pods are
ready, a burst is over. It handles a *rising* load, which is what this system
would actually see. It is also why `scene-manager` has a floor of 2 rather
than 1.

### Do not put `replicas` back

`scene-manager`'s Deployment deliberately has no `replicas` field. Once a
ScaledObject owns the count, a number there makes every `kubectl apply` reset
what the autoscaler decided — scaling the service down mid-load with nothing in
any log to explain it.

### Why request rate and not CPU

Short version, because it comes up:

- **CPU measures a symptom.** These services wait on a database, so requests
  queue long before CPU moves.
- **Memory is worse.** A JVM takes heap and keeps it, so the number plateaus
  near the limit whatever the load.
- **This needs no change to anyone's code.** The gateway already counts every
  request by backend service.
- **CPU scaling would need `metrics-server`**, which on Docker Desktop means
  turning off a certificate check — a decision the group has not taken.

None of this says CPU is wrong in general. The rule is to scale on the signal
closest to the work: request rate for HTTP services, queue depth for consumers,
CPU for something genuinely CPU-bound like text-to-speech. KEDA does all three,
so starting here locks nothing in.

### The ceiling is the rate limit

The public route group allows 50 requests/second per client IP, and a load
generator is one client. At a threshold of 10 that is exactly 5 replicas, so the
load test cannot demonstrate anything above its own ceiling. Real traffic from
many clients would not hit that wall.

Rate-limited requests are correctly not counted: the gateway's counter records
the backend it routed to, and a rejected request was never routed anywhere.
Autoscaling responds to work that arrived, not work that was turned away.

---

## Metrics: what is exposed, and what collects it

There is **one Prometheus**, and it exists to feed the autoscaler. It is not the
monitoring system: 10 second scrape interval, two hour retention, `emptyDir`
storage, no Grafana, no Loki, no alerting. If the group builds real monitoring,
this is the thing to replace, and the ScaledObjects only need their
`serverAddress` repointed.

Look at it with:

```powershell
kubectl -n choose-your-fate port-forward svc/prometheus 9090:9090
```

Two sources, both annotated with `prometheus.io/scrape`, `prometheus.io/port`
and `prometheus.io/path` — the convention Prometheus discovers targets by, so
adding a target is a change to that service's own manifest and not to a central
list:

| Source | Address | What it gives you |
|---|---|---|
| Gateway | `ingress-nginx-controller-metrics.ingress-nginx:10254` | requests, latencies, status codes, per ingress and per path |
| Broker | `rabbitmq.choose-your-fate:15692` | queue depths, publish and deliver rates, connections |

A Prometheus Operator install would want `ServiceMonitor` objects instead, which
need a CRD this cluster does not have. The annotations work either way.

### Never call a scrape label `namespace` or `service`

This cost a debugging session and generalises. Prometheus attaches the
*target's* labels to everything it scrapes, and when a target label collides
with one the metric already has, the target's wins and the metric's own is
renamed to `exported_<name>`.

`nginx_ingress_controller_requests` carries `namespace` and `service` labels
meaning the backend the gateway routed to — which is exactly what the autoscaler
queries on. The obvious scrape config overwrites both, and then the query
matches nothing at all: a valid query over a valid metric returning an empty
result, with no error anywhere.

The config in `kubernetes/prometheus/configmap.yaml` therefore calls its own
labels `scrape_namespace` and `scrape_target`. Check 5 in `verify.ps1` exists to
catch this exact failure.

### One thing to know about the gateway's metrics

`--enable-metrics` is **off by default** in this controller version, and port
10254 answers `200` either way. Without the flag the body is 128 lines of the Go
runtime describing itself — a collector pointed at it scrapes successfully,
graphs cleanly, and shows nothing about HTTP traffic. `setup.ps1` sets the flag.
If you rebuild the controller by hand, set it too:

```powershell
kubectl -n ingress-nginx exec deploy/ingress-nginx-controller -- curl -s http://127.0.0.1:10254/metrics | Select-String nginx_ingress_controller_requests
```

An empty result means the flag is missing. The `ingress` label is the useful
part: it makes the two route groups separable in a query.

```
nginx_ingress_controller_requests{ingress="choose-your-fate-public",
  path="/scenes", service="scene-manager", status="404"} 30
```

### What is not exposed, and cannot be from here

**No service produces application metrics.** `spring-boot-starter-actuator` is
in one of six `pom.xml` files, and `micrometer-registry-prometheus` — which turns
Actuator into a Prometheus endpoint — is in none. So there are no per-service
request rates, no JVM heap numbers, no consumer lag. No cluster configuration can
produce them; it is two lines per service, and it belongs with each owner:

```xml
<dependency>
  <groupId>io.micrometer</groupId>
  <artifactId>micrometer-registry-prometheus</artifactId>
</dependency>
```

plus `management.endpoints.web.exposure.include=health,prometheus`. The same
`spring-boot-starter-actuator` the probes section asks for covers the first half,
so the two requests are really one.

### Looking at Prometheus directly

`kubernetes/prometheus/nodeport.yaml` publishes it on **30909**, so
`http://localhost:30909` opens the Prometheus UI without a port-forward. Useful
for trying a query before putting it on a dashboard, and for the Targets page
when a scrape is not arriving.

### `metrics-server` is not installed, on purpose

`kubectl top`, the CPU and memory graphs in Lens and the Dashboard, and any
future HorizontalPodAutoscaler all need `metrics-server`. It is not here,
because on Docker Desktop it cannot work without turning off a certificate
check.

The kubelet serves its metrics over TLS with a certificate issued by its own
self-signed CA (`CN=docker-desktop-ca@…`), not by the cluster CA, and with no IP
SANs. `metrics-server` trusts the cluster CA, so the scrape fails with:

```
x509: cannot validate certificate for 192.168.65.3 because it doesn't contain any IP SANs
```

No configuration makes verification succeed: the certificate is not one the
cluster can vouch for. The options are to skip verification or to do without. On
a single-node cluster the risk is close to nothing, but disabling a certificate
check is the group's decision, not the setup script's.

If you take it, it is two commands:

```powershell
kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/download/v0.9.1/components.yaml
```

```powershell
kubectl patch deployment metrics-server -n kube-system --type=json -p '[{\"op\":\"add\",\"path\":\"/spec/template/spec/containers/0/args/-\",\"value\":\"--kubelet-insecure-tls\"}]'
```

Without the second one the pod runs but never becomes ready, and the logs fill
with the x509 error above. To undo both, `kubectl delete -f` the same URL.

---

## Logs: Alloy in the cluster, Loki outside it

`kubernetes/alloy/` runs Grafana Alloy as a DaemonSet. It reads each node's own
pod log files and pushes the lines to the Loki in
`monitoring/monitoring-compose.yml` — which runs in docker compose, not in the
cluster. Start that end first, or there is nothing listening:

```powershell
docker compose -f monitoring/monitoring-compose.yml up -d
```

Grafana then answers on `http://localhost:3000`, with both datasources and
three dashboards already provisioned — see **Dashboards** below. If something
else on your machine already holds 3000, publish Grafana somewhere else with a
local override file rather than editing the committed compose file, and tell
`verify.ps1` where it went with `-Grafana http://localhost:3001`.

While Loki is down Alloy keeps tailing and retrying, and logs the failures. It
does not crash and nothing else in the cluster notices.

### Why a DaemonSet, and why the Alloy in `monitoring/` cannot do this

That compose stack already has an Alloy, and it collects nothing from the
cluster. Not because of its filter — because of how Docker service discovery
works.

`discovery.docker` produces one target per network a container is attached to.
Kubernetes pod containers run with `NetworkMode=container:<sandbox>`: they share
the pod sandbox's network namespace and have no network of their own. Zero
networks, zero targets. Measured on 7 December: `docker ps` lists every
container in this cluster, and Alloy's Docker discovery found five of them —
every one an ordinary Docker container, not one a pod. No change to
`alloy-config.alloy` can fix that.

So the collector has to be inside the cluster, where it can use
`discovery.kubernetes` and read the files directly. A DaemonSet rather than a
Deployment because log files live on the node: one Alloy per node reads that
node's own files. Reading files also keeps the traffic off the control plane —
`kubectl logs` goes through the API server, so an API-based collector sends
every log line in the cluster through it.

Both Alloys push to the same Loki and tag their lines with a `source` label,
`compose` or `kubernetes`, so the two systems stay apart in a query.

### Two things the node's file layout forces

**Two hostPath mounts, not one.** The files under `/var/log/pods/` are symlinks
into `/var/lib/docker/containers/`. Mount only the first and every file resolves
to nothing, which looks exactly like a cluster where nothing logs.

**`stage.docker`, not `stage.cri`.** Docker Desktop's kubelet points those
symlinks at dockerd's own log, so the lines are Docker JSON:

```
{"log":"...
","stream":"stdout","time":"2026-12-07T08:54:47.536887355Z"}
```

A containerd cluster writes the CRI text format instead and needs `stage.cri`.
Get it wrong and nothing fails — Loki fills with rows, and every row is a JSON
blob with the real message buried in it. Check 8 in `verify.ps1` asserts a
sampled line is not raw Docker JSON, which is the only way this gets caught.

### Positions live on the node

Alloy remembers how far it has read in a `hostPath`, not an `emptyDir`.
Measured: with an `emptyDir` a restarted Alloy starts at the top of every file,
and Loki rejects the replay — `entry too far behind`, because those timestamps
are outside its out-of-order window. Every rollout produced a burst of
dropped-data errors. With the `hostPath` a restart resumes where it stopped, and
the same restart produces zero errors.

### What it collects

Three namespaces: `choose-your-fate`, `ingress-nginx` and `keda` — the system,
the gateway in front of it, and the autoscaler that resizes it. `kube-system`
and the dashboard are the platform talking to itself and are filtered out, which
on a laptop Loki is not a cosmetic saving.

Each line carries `namespace`, `pod`, `container`, `app` and `source`. Use `app`
rather than `pod` in a query: it comes from `app.kubernetes.io/name`, so it
survives a redeploy, while `pod` carries the ReplicaSet hash and changes on
every rollout.

### What this still is not

It is logs. There is no tracing, so a request that goes gateway → scene-manager
→ RabbitMQ → text-to-speech-manager cannot be followed as one trace, and no
amount of log collection produces that. There are still no application metrics
either — see above. Loki's retention is whatever the default is in
`monitoring/loki-config.yaml`, which sets none, so on a long-running machine it
grows until the volume is full.

---

## Dashboards

Grafana comes up with everything already in place: nothing is clicked together
by hand, because nothing clicked together by hand survives a teardown. The
files are in `monitoring/grafana/`:

```
monitoring/grafana/
  datasources.yaml       Loki and Prometheus, with fixed uids
  dashboards.yaml        tells Grafana where to find the JSON below
  dashboards/
    gateway.json         what came in through ingress-nginx
    messaging.json       RabbitMQ per queue, and what the autoscaler acts on
    logs.json            pod logs, rates and the lines themselves
    timing.json          how long one service takes to answer
    scaling.json         pods, replicas and what the autoscalers decided
```

They land in a **Choose Your Fate** folder. Every panel on all five was
checked against this cluster on 7 December: 52 of 52 returned data.

### How Grafana reaches Prometheus

Prometheus is in the cluster; Grafana is not. `kubernetes/prometheus/nodeport.yaml`
opens 9090 on the node as **30909**, and the datasource points at
`host.docker.internal:30909`. The same NodePort is the quickest way to try a
query by hand, at `http://localhost:30909`.

KEDA does not use it — it reaches Prometheus by ClusterIP from inside the
cluster — so deleting that file blanks the dashboards and changes nothing else.

### What is on them

**gateway** — request rate, split by service, by status and by route group;
p95 latency overall and per service; the ten busiest paths; open connections.
All of it from `nginx_ingress_controller_*`, which is the only place in this
system that measures HTTP traffic, because no service of ours exposes metrics
of its own.

**messaging** — depth per queue, unacknowledged per queue, publish and deliver
rates, and a dead-letter panel. Plus the queue the TTS autoscaler watches, with
its threshold of 5 drawn as a line across it. KEDA reads that number from
RabbitMQ's management API rather than from Prometheus, so the panel is a
picture of the same number, not the number itself.

**logs** — lines per second by app, stdout against stderr, an error count, and
two log panels: errors and exceptions, and everything newest-first.

**timing** — average, p50, p95 and p99 for one service, picked at the top of
the page. Average is `rate(..._sum) / rate(..._count)`, which is an average
rather than a percentile; both are there because they answer different
questions. Measured under load on 7 December, `scene-manager` averaged 6.6ms
with a p95 of 17.1ms at 45 requests a second.

The service list is a fixed list rather than a query, on purpose: a query
variable only offers services that have already been called, so the one you
most want to look at -- because it is not answering -- would be missing.

Two things worth knowing before quoting a number off it, both written on the
dashboard itself. It measures at the gateway, so it cannot separate a service
that is slow from one waiting on something else. And **recap-manager generates
no recaps in this cluster**: `AI_ENABLED=false` because there is no Ollama, and
`STORYPATH_GRAPHQL_URL` points at a service that is not deployed. The timing
shown for it is the timing of a refusal. The **Answered 2xx** panel is next to
the timing panels so that is visible rather than assumed.

**scaling** — pods running, pods not running, container restarts, ready
replicas per deployment, and what each autoscaler has decided. The two panels
in the middle are the point: replicas on the left, the request rate that caused
them on the right, on a shared crosshair. That is the autoscaling story in one
screen, which it was not before -- the traffic was on one dashboard and the
pods were nowhere.

Timing inside a service needs the service to measure itself --
`spring-boot-starter-actuator` plus `micrometer-registry-prometheus` and a
timer around the work. One of six services has Actuator, none has Micrometer,
and `recapManager` is mostly Sekionn's, so that is a change for its owner
rather than one to make from here.

### Pod counts needed something new in the cluster

Kubernetes does not export how many pods exist. The kubelet does not have it,
Prometheus cannot ask the API for it, and KEDA's own HPA state is invisible
from outside. `kubernetes/kube-state-metrics/` fills that gap: it watches the
API and turns objects into metrics -- `kube_pod_status_phase`,
`kube_deployment_status_replicas_ready`, `kube_horizontalpodautoscaler_*`.

It is scoped to `--namespaces=choose-your-fate`. Unbounded it exports every
object in the cluster, which is thousands of series against two hours of
retention on a laptop. KEDA puts its HPAs in this namespace, so autoscaling is
still covered.

**This is not `metrics-server`.** There is still no `kubectl top`, no CPU graph
and no memory graph -- that needs metrics-server, which cannot verify the
kubelet's certificate on Docker Desktop (see above). kube-state-metrics reads
the API like any other client, so it has none of that problem. Counts and
states, not resource usage.

### The one change this needed in the cluster

`kubernetes/rabbitmq/service.yaml` now asks Prometheus to scrape
`/metrics/per-object` instead of `/metrics`.

The plain endpoint aggregates across every queue and **drops the queue label**,
so `rabbitmq_queue_messages_ready` arrives as one number for the whole broker.
A per-queue depth graph is not possible from it, and nothing about it looks
broken: the scrape succeeds, the metric exists, and it is simply the wrong
number. The per-object endpoint costs about six times the series — 4354 lines
a scrape against roughly 700 — which on ten queues and two hours of retention
is not worth optimising.

Check 9 in `verify.ps1` asserts per-queue depth is actually there, because this
is the kind of mistake that shows up as a flat zero rather than as an error.

### Editing them

`allowUiUpdates` is on, so a dashboard can be changed in the browser while
working something out. Those edits live in Grafana's own volume and are **not**
written back to this repository. To keep one: *Export → Save to file*, and
replace the JSON in `monitoring/grafana/dashboards/`.

### If Grafana will not start

A provisioning mistake does not make Grafana return an error — it makes it exit
and restart, so the port stops answering altogether. `docker logs grafana` has
the reason. The one already hit and fixed here:

```
Datasource provisioning error: data source not found
```

That is Grafana refusing to change the uid of a datasource it provisioned
earlier. `datasources.yaml` carries a `deleteDatasources` entry for exactly
that case, so the old entry is removed and rebuilt on the same startup.

---

## StoryPathManager, and the two things it needed

It arrived on main on 7 December and went into the cluster the same day. Most of
it was ordinary -- a Deployment, a Service, a database, the same shapes as every
other service here. Two things were not.

**Its database is the first vault with no init ConfigMap.** Every other service
here hands this cluster a schema file, which `setup.ps1` turns into a ConfigMap
that MySQL runs once. StoryPathManager owns its schema through Flyway instead,
in `src/main/resources/db/migration/`, so the vault only has to make an empty
database and a user exist. Copying the tables into a ConfigMap would have given
them two owners that drift apart on the first migration nobody copied.

It also connects as `storypath` rather than as root, like AccountManager and
TextToSpeechManager and unlike the older three, so `storypath-vault-credentials`
holds two passwords.

**Its security settings moved while it was being deployed.** The service shipped
on 7 December reading `STORYPATH_JWT_ISSUER`, `STORYPATH_JWK_SET_URI` and
`STORYPATH_JWT_AUDIENCE`, the last defaulting to `storypathmanager` -- an
audience no token in this cluster carries, so left alone it rejected every valid
token as `invalid_token` without the log ever saying the word audience. Later the
same day the service was realigned onto the same names and the same validation
StoryContentManager and RecapManager use: `KEYCLOAK_ISSUER_URI`,
`KEYCLOAK_JWK_SET_URI`, `KEYCLOAK_AUDIENCE`, and roles from the realm.

The manifest sets all three explicitly. There is no default for the audience any
more, and a blank issuer or audience now stops the service at startup rather than
letting it run and refuse everything -- a crash loop that names the variable is
the better of the two failures.

Nothing had to be done about RabbitMQ. The service declares its own queue, its
dead-letter companion and the binding to `scenemanager.events` when it starts,
so the broker's topology follows the service rather than this repository. Check
3 asserts the binding exists, which doubles as evidence that the service got as
far as the broker.

**Both queries take the same credential now, and that is new.** The service
originally authenticated `getChoicesAfter`, the query RecapManager calls, with a
pair of headers -- `X-Gateway-Secret` and `X-Account-Manager-Id` -- and refused
any request that also carried `Authorization`. RecapManager had decided the
opposite: forward the player's token unchanged, send no account header, and its
connection test asserted exactly that. Both sides were internally consistent and
the two could not talk. The fix on 7 December removed the header scheme
altogether, so ownership now comes from the token's issuer and subject on both
queries. Check 10 in `verify.ps1` asks `getChoicesAfter` with a real player
token and asserts it is not refused.

### What it returns, and how to make it return something

Nothing, until someone binds a character to an owner by hand. That is the
design, not an omission -- the service will not infer who owns a character --
but it means a demo needs one row first. Without it both queries answer
`FORBIDDEN`, which is a 200 with an error in the body rather than a 401.

The whole path was run on 7 December and works. Three steps.

**1. Publish choices.** Nothing in this cluster publishes `player-choice.made`
yet, so send them yourself through RabbitMQ's management API on 31672. The
envelope is version 1, `sceneVersion` must be positive, `eventId` must be a
UUID, and `choiceId` must be a positive integer *as a string* if RecapManager is
ever going to read it -- its GraphQL `Int` cannot hold anything else.

```powershell
$u  = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String((kubectl -n choose-your-fate get secret rabbitmq-credentials -o jsonpath='{.data.username}')))
$pw = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String((kubectl -n choose-your-fate get secret rabbitmq-credentials -o jsonpath='{.data.password}')))
$auth = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("$u`:$pw")) }
$event = @{
  eventId = [guid]::NewGuid().ToString(); eventType = 'player-choice.made'
  occurredAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ss.fffZ')
  schemaVersion = 1
  payload = @{ characterId = '1'; sceneId = 'inn'; sceneVersion = 1
               choiceId = '11'; choiceLabel = 'Trust the innkeeper'
               beat = 'You chose to trust the innkeeper.'; destinationSceneId = 'road' }
} | ConvertTo-Json -Depth 5 -Compress
$body = @{ properties = @{delivery_mode=2}; routing_key = 'player-choice.made'
           payload = $event; payload_encoding = 'string' } | ConvertTo-Json -Depth 5
Invoke-RestMethod -Method Post -Headers $auth -ContentType 'application/json' -Body $body `
  -Uri 'http://localhost:31672/api/exchanges/%2F/scenemanager.events/publish'
```

`routed: True` means the binding matched. The row is in the database before the
call returns.

**2. Bind the character to a player.** The subject is the `sub` claim in the
token, not the username:

```powershell
$t = (Invoke-RestMethod -Method Post -Uri 'http://localhost/auth/realms/choose-your-fate/protocol/openid-connect/token' -Body @{grant_type='password';client_id='choose-your-fate-web';username='player';password='player-local-only'}).access_token
$p = $t.Split('.')[1].Replace('-','+').Replace('_','/'); while ($p.Length % 4) { $p += '=' }
([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($p)) | ConvertFrom-Json).sub
```

```sql
INSERT INTO character_owner (character_id, issuer, subject)
VALUES ('1', 'http://localhost/auth/realms/choose-your-fate', '<that sub>');
```

**3. Read it back.** Both queries answer, on the same token:

```powershell
$q = '{"query":"query($c:ID!,$a:ID!){storyPath(characterId:$c,afterSequence:$a,limit:100){snapshotSequence hasMore choices{sequence sceneId choiceLabel beat}}}","variables":{"c":"1","a":"0"}}'
(Invoke-WebRequest -Uri 'http://localhost:30091/graphql' -Method POST -Headers @{Authorization="Bearer $t"} -ContentType 'application/json' -Body $q -UseBasicParsing).Content
```

Swap `storyPath` for `getChoicesAfter` -- `characterId` as an `Int`, cursors as
decimal strings -- to ask the same question the way RecapManager asks it. It
returns the verified `ownerSubject` alongside the choices, which is how
RecapManager knows whose journey it was given.

None of this is in the repository, and should not be: it is three rows in a
database on one laptop. What is written down is how to recreate them.

---

## Known gaps

- **The public routes carry no identity at all, and routing cannot fix it.**
  Everything under `choose-your-fate-public` goes from ingress-nginx straight to
  the service. It does not pass the BFF, so no session is exchanged for a token
  and nothing downstream is told who is asking. This is not a decision anybody
  made about those routes: the Compose gateway published them directly and that
  shape was carried over when the routing became Ingress objects.

  The obvious repair -- point them at the BFF the way `/admin` is pointed at it
  -- does not work, for a different reason per service. Measured anonymously
  through the front door on 5 December:

  | Route | Service | Answer with no session |
  |---|---|---|
  | `/choose-your-fate/ai` | recap-manager | 401 |
  | `/choose-your-fate/{characters,inventories,items,loadout,quests,race-details}` | character-manager | 200 |
  | `/api/character-details`, `/api/equipment` | character-manager | 200 |
  | `/scenes/{id}` | scene-manager | 404 (no such scene) |

  **character-manager has no authentication of any kind.** No
  `spring-boot-starter-security`, no `oauth2-resource-server`, no
  `SecurityConfig`. The writes are open too -- `DELETE
  /choose-your-fate/characters/{id}`, `PUT /api/character-details/{characterId}`,
  `POST /choose-your-fate/loadout/{characterId}/equip` -- and the controllers
  take an id in the path and nothing else, so there is no owner check to fail.
  `GET /choose-your-fate/characters` returns every character in the system.
  Putting it behind the BFF would hand it a bearer token it has no code to read.
  The gap is in the service.

  **recap-manager is already built for exactly this pattern, and still cannot be
  reached.** Its `GatewayIdentityFilter` wants `X-Gateway-Secret` and
  `X-Account-Manager-Id` from the gateway and refuses everything else, which is
  why it answers 401 rather than 200. But AccountManager's `gateway-session`
  returns only `X-Access-Token`, and its own test asserts that
  `X-Account-Manager-Id` does *not* exist, on the stated grounds that an
  identity header would be an assertion the receiving service cannot check. The
  two contracts disagree. A BFF location block cannot invent an account id it is
  never given. Either recap-manager reads the account out of the JWT the way
  StoryContentManager does, or AccountManager starts asserting one against its
  own test.

  **scene-manager** has no security either. For reads that is arguable --
  scenes are shared story content, not player-owned data -- but `POST
  /scenes/{id}/choices/{choiceId}` is a write.

  So the order matters, and it is the opposite of the intuitive one: the service
  has to validate a credential before the gateway has any reason to carry one.
  `/admin` works today precisely because StoryContentManager is the only service
  that validates a token. Routing the rest through the BFF first would produce
  the appearance of a session-to-token exchange with nothing on the other end
  checking it, which is worse than the honest gap, because it would read as
  solved.

  Nothing here is this directory's to fix. When the owning services validate
  tokens, the change on this side is small: a `location` block per route group
  in `microservices/gateway/gateway.conf.template` doing the same
  `auth_request` subrequest `/admin/` does, and the public Ingress repointed at
  `gateway` instead of at each service.
- **No service exposes application metrics.** Missing Micrometer. So the
  autoscaler can see how much traffic a service receives, but nothing about what
  happens inside it. See above.
- **`metrics-server` is not installed**, so there are no CPU or memory numbers
  anywhere, including in Lens and the Dashboard. See above for why and how.
- **`scene-indexer` has no probes.** No listening port to probe. See above.
- **Four of five services have TCP probes only.** No Actuator. See above.
- **Recap generation still produces nothing, but only because there is no
  Ollama.** `AI_ENABLED=false` on `recap-manager`, because nothing in this
  cluster serves a model, so `AiService` refuses as soon as there is anything to
  summarise. The rest of the path is in place now: StoryPathManager is deployed,
  its queue is bound, and the query RecapManager calls accepts the credential
  RecapManager sends.

  It also returns nothing until someone inserts an ownership row by hand. That
  is the design rather than a gap -- the service will not infer who owns a
  character -- but it means a demo needs one SQL statement first. See the
  section above.
- **No frontend is deployed.** This is what is left of the largest gap, and
  the gap itself is closed: Keycloak went in on 4 December and the nginx BFF on
  5 December, so a browser can now sign in at
  `/oauth2/authorization/keycloak` and reach `/admin` with nothing but its
  session cookie. What it cannot do is land anywhere afterwards. The login
  redirects to `/player-profile`, which belongs to `choose-your-fate-frontend`,
  and that is not in this cluster -- so the last hop of a successful login is a
  404 from the ingress controller. The BFF's own `location /` points at a
  `frontend` Service that does not exist, which answers 502 rather than
  silently going somewhere else. Everything behind the login works; there is
  just no page to look at it with.

  The history below is kept because it explains the shape of what is deployed.
  It changed shape on 4 December. RecapManager and TextToSpeechManager no
  longer verify a bearer token at all -- both moved to shared secrets compared
  as whole strings (`INTERNAL_GATEWAY_SECRET`, and `TTS_EVENT_SECRET` for the
  event path), and the RSA-key workaround this cluster used for them is gone
  along with the need for it.

  Both are a stopgap and their owners know it. RecapManager's is being
  aligned onto the same validation StoryContentManager does, which is where
  the whole system is going: one bearer token, checked the same way
  everywhere. Until that lands, the manifests configure what the code reads.

  StoryContentManager went the other way first: it became an OAuth2 resource
  server, and `/admin/**` requires the `ADMIN` role from `realm_access.roles`.
  For a few hours there was no Keycloak to issue one, and the result was a
  confusing pair to look at: the pod healthy and ready -- the signing key is
  fetched lazily and `/actuator/health` is exempt -- while every request to
  `/admin` got 401. That is what the Keycloak deployment closed.

- **TextToSpeechManager cannot synthesize audio.** The mock provider and its
  bundled tone were deleted on 4 December; the service calls ElevenLabs over
  the network now, with no mode switch. A blank key does not merely fail at
  synthesis -- the service refuses to start, with `tts.provider-key must be
  configured` -- so `setup.ps1` writes a visibly fake placeholder when no real
  key is in the environment. The pod then runs and every job fails three times
  and dead-letters. Set `ELEVEN_LABS_API_KEY` before `setup.ps1` for real
  audio. Everything around the synthesis call -- queue, consumer, job table,
  lease, object store, retry and dead-letter -- still works and can still be
  shown.
- **TextToSpeechManager does not scale to zero**, which is what the serverless
  requirement actually asks for. It runs as an ordinary Deployment with a floor
  of one. The accepted design is Knative; KEDA can also do it for a queue
  consumer, far more cheaply, with the caveat that there is no activator to hold
  a message while a pod starts. Unresolved, and the one gap that is a
  requirement rather than a nicety.
- **No Ollama in the cluster**, so `recap-manager` runs with `AI_ENABLED=false`
  rather than failing at call time with a connection error.
- **The demo seed is in the content database.** `story-content-vault` is loaded
  from `db-init/`, which is a schema plus `02_seed_demo_content.sql`. Fine for a
  demo; it is not authored content and should not be mistaken for any.
- **Prometheus is still sized as a scaling input, not as monitoring.** It has
  two hours of retention on an emptyDir, no alerting rules and no Alertmanager.
  Grafana now reads from it, which makes the short window the visible limit:
  the dashboards cannot show yesterday, because yesterday is gone. The only
  targets up are ingress-nginx, RabbitMQ and CoreDNS -- no service of ours
  exposes application metrics at all, so every HTTP number on the dashboards is
  measured at the gateway rather than inside the service.
- **Nothing alerts.** The dashboards have thresholds drawn on them -- a
  dead-letter queue above zero, the autoscaler's queue length of 5 -- and
  crossing one does nothing except change a colour on a screen nobody is
  watching. Alerting needs Alertmanager and somewhere to send to, which is a
  decision about who is on call, not a configuration gap.
- **Logs are collected; traces are not.** `kubernetes/alloy/` ships pod logs to
  the Loki in `monitoring/`, which is covered above. There is no tracing of any
  kind, so a request crossing four services cannot be followed end to end. That
  needs instrumentation in each service, not cluster configuration.
- **The observability stack runs outside the cluster.** Loki and Grafana are
  docker compose containers and the cluster reaches them over
  `host.docker.internal`. That works on Docker Desktop and nowhere else, and it
  means the logs survive only as long as that compose project does.
- **`scene-indexer` still does not autoscale**, and now it could. The exchange
  mismatch that kept its queue permanently empty was fixed on `main`, and its
  handler is guarded by an atomic `version < sceneVersion` predicate, which is
  exactly the commutativity test the group's scaling rule sets. It wants the
  same queue-depth ScaledObject TextToSpeechManager has. Not done here because
  adding a service to the scaling scheme is a decision that rule should record
  by name, and it does not name the indexer.
- **The TLS certificate is self-signed**, and HTTP→HTTPS redirect is off so that
  `curl` and browsers do not stop to complain about it. TLS still terminates at
  the gateway, which is the part that matters.
- **`recapManager`'s schema file starts with a UTF-8 BOM**, which MySQL reads as
  the first token of the first statement. `setup.ps1` drops it when building the
  ConfigMap and says so. Worth fixing at the source.
- **One replica of RabbitMQ and one of each database.** A second replica of
  either would be a second independent instance, not a cluster. Real clustering
  needs stable network identities, which means a StatefulSet.

---

## When something is wrong

```powershell
kubectl -n choose-your-fate get pods                    # what is running
kubectl -n choose-your-fate describe pod <name>         # why it is not
kubectl -n choose-your-fate logs <name>                 # what it said
kubectl -n choose-your-fate logs <name> -c wait-for-rabbitmq   # stuck in an initContainer
kubectl -n choose-your-fate get endpoints               # is anything behind the Services
kubectl -n ingress-nginx logs deploy/ingress-nginx-controller  # gateway
```

| Symptom | Usually |
|---|---|
| `CreateContainerConfigError` | a secret is missing — run `setup.ps1` |
| `ErrImagePull` or `ImagePullBackOff` on a `ghcr.io/...` image | the image was not built locally — run `deploy.ps1` without `-SkipBuild`. The cluster does not pull from GHCR; see **Images and the registry** |
| Stuck in `Init:0/1` | the dependency it is waiting for is not up; look at the database or broker pod |
| `503` from the gateway | the route matched but no ready endpoint was behind it — check the pod's readiness |
| `404` with an nginx body | no route matched that path — check `ingress/ingress-public.yaml` |
| MySQL authentication failures after a teardown | the volume survived with the old password while the secret was regenerated — `teardown.ps1 -IncludeData` and start over |
| `Probe failed: command timed out` | see below |
| `NoClassDefFoundError` for a class you cannot find in the source | a stale `target/` — see below |

### Keycloak, which cost an evening

Three separate failures, in the order they appeared. None of them says what is
actually wrong, which is why they are written down.

**`Failed to save truststore: .../data/keycloak-truststore.p12 (Permission
denied)`.** The same hostPath problem `tts-audio-store` has. The kubelet
creates the directory owned by root; the image runs as uid 1000, group 0, and
writes a truststore into its data directory on every boot. `fsGroup` does not
help -- the kubelet does not apply group ownership to a hostPath volume. A root
init container that `chown`s it does.

**A half-migrated database that survives the fix.** The crash above interrupts
Keycloak's Liquibase migration partway. Every later boot then fails with
`Duplicate column name "POST_BROKER_LOGIN_FLOW_ID"` -- a changeset trying to add
a column an earlier run already added. Fixing the permission does not fix this,
because the broken database is still on the volume. It has to be emptied; the
reset recipe is the same shape as the one for a database vault above.

**`CrashLoopBackOff` with a server that is running perfectly.** Keycloak 26
serves `/health/ready` on a **separate management interface on port 9000**, not
on the HTTP port that serves the realm. A probe pointed at 8080 gets a 404
forever. The relative path applies to it too, so with
`KC_HTTP_RELATIVE_PATH=/auth` the path is `/auth/health/ready`. Checked against
the running pod rather than assumed:

```
404  :9000/health/ready
200  :9000/auth/health/ready    <- this one
404  :8080/auth/health/ready
```

**And the one underneath all of it: `start-dev` rebuilds on every boot.**
Several of Keycloak's options are build-time, `KC_HEALTH_ENABLED` and
`KC_HTTP_RELATIVE_PATH` among them. Set as environment variables on the stock
image they work, but the server re-runs Quarkus augmentation at startup and
caches the result in the container's writable layer -- which a restart throws
away. On an idle machine that is fifteen seconds and invisible. With the rest
of this cluster running it took over twenty minutes, and the startup probe
killed the container mid-build with SIGTERM (exit 143), which starts the next
attempt from the beginning. **A tight probe budget there does not fail fast, it
fails forever.**

Raising the budget treats the symptom. `kubernetes/keycloak/Dockerfile` treats
the cause: it runs `kc.sh build` once at image build time and the Deployment
runs `start --optimized`, which is the promise that the build already happened.
The cost is that changing a build-time option now means rebuilding the image --
which is the right way round, because the slow step is visible once instead of
hidden on every pod start.

---

### The BFF, and two ways nginx hides a DNS problem

**`503` from `/admin` with the BFF running.** The pod is healthy, the route is
admitted, and the log says:

```
account-manager could not be resolved (2: Server failure)
```

nginx's `resolver` does not use the search list in `/etc/resolv.conf`. It asks
for the name exactly as written, so a bare `account-manager` reaches kube-dns
as a top-level name and comes back SERVFAIL. Compose hides this completely,
because Docker's embedded resolver does resolve bare container names. The
upstreams in `gateway-config` must be fully qualified --
`account-manager.choose-your-fate.svc.cluster.local` -- and `setup.ps1` writes
them that way when it builds the ConfigMap from the owner's template.

What makes it expensive is the shape of the failure. The BFF maps 5xx from the
session subrequest onto its own `503 {"error":"Session check unavailable"}`,
which is a good error for a human and says nothing about DNS. Check 7 now
separates the two: 401 means the BFF reached AccountManager and was told there
is no session, 503 means it could not reach it at all.

**A scripted login gets 400 from Keycloak.** Not a credential problem. Keycloak
marks its session cookies `Secure; SameSite=None`, and over plain http a
conforming client will not send them back, so the credential POST arrives
without them. Browsers exempt `localhost`; .NET and curl do not. See check 7
above for why this is documented rather than worked around.

### A migration that never runs, and says nothing about it

Symptom: a service answers 500 with `Unknown column '...'` for a column its
entity clearly has, and its log says

```
Successfully baselined schema with version: 1
Current version of schema `character-vault`: 1
Migrating schema `character-vault` to version "2 - ..."
```

V2 ran. V1 did not, and nothing called that an error.

This is `spring.flyway.baseline-on-migrate=true` meeting a database that is not
empty. Flyway's rule is that a non-empty schema gets a baseline row at
`baseline-version`, and migrations at or below that version are then considered
already applied. CharacterManager sets `baseline-version=1`, so a schema that
already had tables in it marked V1 as done without reading it.

What made it non-empty was this repository, not the service. `setup.ps1` used to
build a `character-vault-init` ConfigMap from the service's old
`character-vault/01_create_schema.sql` and mount it at
`/docker-entrypoint-initdb.d`. The service later moved its schema into Flyway
and deleted that file. `Set-SqlConfigMap` skips a source that does not exist —
but skipping does not remove a ConfigMap that is already in the cluster, so a
nine-day-old copy of the schema kept being mounted, kept creating the tables
first, and kept winning. Wiping the volume did not help: the init script simply
recreated the same stale schema on the next start.

The fix here was to stop mounting anything into that container and set
`MYSQL_DATABASE` instead, so the server creates the database empty and Flyway
finds nothing. `setup.ps1` now deletes `character-vault-init` rather than
merely not creating it, because an existing cluster still has one.

recap-vault keeps its init script and is fine, for a reason worth knowing:
RecapManager sets `baseline-version=0` and writes every migration as
`CREATE TABLE IF NOT EXISTS`, so V1 to V4 all execute either way. If you add an
init script to a vault, check the owning service's `baseline-version` first.
With `0` the two can coexist; with `1` one of them is silently disabled.

Two commands tell you which happened:

```powershell
kubectl -n choose-your-fate exec deploy/character-vault -- sh -c 'mysql -u root -p"$MYSQL_ROOT_PASSWORD" -e "SELECT version, description, type FROM `character-vault`.flyway_schema_history"'
```

A row of type `BASELINE` where you expected `SQL` is the whole diagnosis.

### Two that cost real time while this was built

**A healthy container in a restart loop caused by its own probe.** Watch for
`Liveness probe failed: command timed out` while the container's own log says it
started fine. An `exec` probe that starts a runtime — `rabbitmq-diagnostics`
boots a second Erlang VM, `mongosh` is a Node process — can take longer than the
probe's timeout, and **`timeoutSeconds` defaults to 1 second**. A probe that
times out counts as failed, so Kubernetes kills a healthy process.

It bites hardest under load, which is when restarting the broker is the worst
thing to do. RabbitMQ here logged `Time to start RabbitMQ: 129435 ms` on a laptop
that was also building six images.

The fix in this tree: RabbitMQ is probed over HTTP on the Prometheus endpoint at
15692 and over TCP on 5672, and `scene-read-model`'s liveness is a TCP probe on
27017.

A generous timeout was tried first and was not enough. `scene-read-model` kept
its `mongosh` liveness probe with `timeoutSeconds: 15`, and on 5 December it
reached 43 restarts on a loaded laptop -- every one of them a clean `exitCode 0`
shutdown of a MongoDB that was answering queries throughout, and every one of
them taking `/scenes/...` down with it, because scene-manager reads from there.
Raising the number again would only have moved it. The lesson is sharper than
"set a timeout": **liveness should not start a runtime at all.** It has one
question to answer -- is this process alive -- and a TCP connection answers it
for the cost of a connection.

Startup and readiness are different. They ask whether the credentials work and
the database responds, which TCP cannot tell you, and a slow answer there costs
traffic rather than a restart. Those stay on `mongosh`, with explicit timeouts.
The MySQL vaults keep their `exec` probes too: `mysqladmin` is a small C binary,
not a runtime.

If you add a service, prefer HTTP or TCP for liveness. If you must exec
something, measure what it costs before choosing a timeout -- and ask first
whether liveness needs to know what the exec would tell it.

**A jar containing classes from a branch you are not on.** `target/` is in
`.gitignore`, so it survives `git checkout` and git shows nothing. `mvn package`
without `clean` keeps whatever is in `target/classes` and packages it next to the
current sources, producing a jar that holds two branches at once. It surfaces as
a `NoClassDefFoundError` at startup, naming a class whose source file is not in
your checkout.

`deploy.ps1` always runs `clean package` for this reason. If you build by hand,
do the same.

**Kubernetes rewriting your environment variables.** A pod gets a Docker-link
compatibility variable for every Service in the namespace, so a Service named
`rabbitmq` puts `RABBITMQ_PORT=tcp://10.98.153.38:5672` into every container.
Any service reading `${RABBITMQ_PORT:5672}` and expecting a number dies before
anything else can go wrong:

```
Failed to bind properties under 'spring.rabbitmq.port' to java.lang.Integer:
    Value: "${RABBITMQ_PORT:5672}"
    Reason: For input string: "tcp://10.98.153.38:5672"
```

Setting the variable explicitly in the Deployment wins, because a container's own
environment overrides the injected one. `enableServiceLinks: false` turns the
injection off wholesale. The trap waits for any variable named `<SERVICE>_HOST`
or `<SERVICE>_PORT`, and the service name is not under your control once someone
else picks it.

**MySQL ignoring a schema you just added.** Init scripts in
`/docker-entrypoint-initdb.d` run only against an *empty data directory*. Adding
a ConfigMap to a database that already exists changes nothing, with no warning —
the application just reports a missing table. Either apply the schema by hand or
delete the volume's contents and let the database rebuild. This is also why
editing a schema file and redeploying does not migrate anything.

**A durable queue that refuses to come back.** RabbitMQ rejects a redeclaration
of an existing durable queue whose arguments differ, and a changed dead-letter
exchange counts. Renaming the topology on `main` left
`scene-indexer.scene-changed` declared with the old dead-letter settings, and the
new consumer could not start. Check the depth first, then delete the queue and
let the service redeclare it:

```powershell
kubectl -n choose-your-fate exec deploy/rabbitmq -- rabbitmqctl list_queues name messages
kubectl -n choose-your-fate exec deploy/rabbitmq -- rabbitmqctl delete_queue scene-indexer.scene-changed
```

`rabbitmqctl` can delete a queue but not an exchange. For a leftover exchange use
the management CLI in the same image: `rabbitmqadmin -u <user> -p <pass> delete
exchange name=game.events`.

**A hostPath volume the container cannot write.** MinIO runs as uid 100 and the
kubelet creates a hostPath directory owned by root, so the server exits with
`Unable to initialize backend: file access denied` naming a path under
`.minio.sys` — which reads like a failing disk. `fsGroup` does not help, because
the kubelet does not apply group ownership to hostPath volumes. `tts-audio-store`
solves it with a one-line init container that chowns the directory, which keeps
the server itself unprivileged.

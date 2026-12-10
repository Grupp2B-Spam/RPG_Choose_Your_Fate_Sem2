# Kubernetes setup

Getting Choose Your Fate running on a local cluster. Two commands, about ten
minutes on a cold machine.

This is the short version. Everything else — why each piece is wired the way it
is, every failure that cost an evening, the full route table — is in
[kubernetes/README.md](kubernetes/README.md).

---

## Before you start

| What | Why |
|---|---|
| **Docker Desktop, running** | It hosts both the container runtime and the cluster. |
| **Kubernetes enabled** | Settings → Kubernetes → *Enable Kubernetes*, provisioner **Kubeadm**. |
| **At least 8 GiB for the VM** | The namespace requests 7.3 GiB before the platform's own pods are counted. Settings → Resources → Memory. |
| **`git config --global core.longpaths true`** | Two files under `postman/` are deeper than Windows' 260-character limit. Without it the clone itself fails. |

No Maven, no JDK, no Helm. The scripts run Maven inside a container, so Docker is
the only tool you need.

---

## Run it

```powershell
.\kubernetes\scripts\setup.ps1
```

```powershell
.\kubernetes\scripts\deploy.ps1
```

`setup.ps1` is once per machine: namespace, secrets, storage, ingress controller.
`deploy.ps1` is the one you use from then on.

Then open **<http://app.localhost>** and sign in:

| User | Password | What it gets you |
|---|---|---|
| `player` | `player-local-only` | the game |
| `author` | `author-local-only` | the admin routes as well |

**Not plain `localhost`.** That host carries the API, auth and admin routes and
has no page at `/`, so it answers 404. The frontend has a host of its own. Same
ingress controller, two hosts.

---

## Check it actually works

```powershell
.\kubernetes\scripts\verify.ps1
```

Green pods only prove that processes started. This sends a real request through
the gateway, inspects what the broker holds, then takes RabbitMQ away to confirm
readiness drops while liveness holds. It stops the broker for about a minute and
puts it back — pass `-SkipDisruptive` to leave it alone.

---

## Take it down

```powershell
.\kubernetes\scripts\teardown.ps1
```

```powershell
.\kubernetes\scripts\teardown.ps1 -IncludeData
```

The volumes use `Retain`, so an ordinary teardown keeps authored content. Use
`-IncludeData` when a schema changed: MySQL and MongoDB run their init scripts
**only** against an empty data directory.

One trap worth knowing: `-IncludeData` deletes the volumes and secrets, but not
the files they pointed at. Those live inside the Docker Desktop VM and have to go
separately, or the next start comes up looking fine and then login does not work.
The command is under **Taking it down** in the long README (kubernetes/README.md).

---

## When it will not start

Three things go wrong on a new machine, and none of them says what it is:

| Symptom | Cause |
|---|---|
| Pods stuck `Pending` | Not enough memory given to the Docker Desktop VM. |
| `ImagePullBackOff` | A missing GHCR credential — see below. |
| `Access denied` from a vault | An old data directory from a previous schema. |

**If it will not start** in the long README covers each one.

---

## Credentials, and when you need them

**For the default path: none.** `deploy.ps1` runs `-Images Local`, which builds
from source and never contacts a registry. A fresh machine with no network and no
tokens still comes up.

You only need a GitHub token if you pass `-Images Registry` or `-Images Auto`,
because the packages CI publishes are private even though the repository is
public:

```powershell
$env:GHCR_USER = '<your github username>'
$env:GHCR_PAT  = '<a PAT with read:packages, and nothing else>'
```

Or keep it in a file, which is what the scripts look for first:

```
.local/ghcr.env     then     .env
```

Both are gitignored. `.env.example` is the committed template; `.local/` has
none on purpose, because what goes in it is per-person. `.local/` also holds the
JWT keypair and the gateway TLS pair.

**Pulling from GHCR** in the long README has the search order in full, including
how it behaves in a git worktree.

---

## Monitoring, which is optional

Grafana and Loki run in docker compose rather than in the cluster, so the
dashboards survive a teardown:

```powershell
docker compose -f monitoring/monitoring-compose.yml up -d
```

Grafana is then on <http://localhost:3000>. The system itself does not need any
of it.

---

## Where to read more

All of it is in [kubernetes/README.md](kubernetes/README.md):

| If you want | Look for |
|---|---|
| What the two scripts actually do | **What `setup.ps1` does**, **What `deploy.ps1` does** |
| A token to test the API with | **Getting in: Keycloak and a token** |
| Which URL reaches which service | **Routes through the gateway** |
| Choosing local images or the registry | **Choosing where the images come from** |
| What the cluster scales on, and why not CPU | **Autoscaling** |
| What is deliberately missing | **Known gaps** |
| Something is broken | **When something is wrong** |

Diagrams of the cluster are in
[final-diagrams/kubernetes/](final-diagrams/kubernetes/) — one overview and six
detail views, each answering a single question.

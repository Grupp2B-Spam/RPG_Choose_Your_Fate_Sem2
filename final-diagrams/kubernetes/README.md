# Cluster diagrams

Seven draw.io diagrams of the local Kubernetes deployment. One overview and six
detail views, each answering a single question about how the cluster is wired.

| File | Question it answers |
| --- | --- |
| `00-cluster-overview.drawio` | What is in the cluster, and what talks to what? |
| `01-request-path.drawio` | Which component answers which URL? |
| `02-messaging.drawio` | Which exchange, queue and binding carries each event? |
| `03-autoscaling.drawio` | What does KEDA scale on, and why not CPU? |
| `04-storage.drawio` | Where does each service keep its data? |
| `05-delivery.drawio` | How does a push on `main` become a running pod? |
| `06-observability.drawio` | What runs in the cluster, and what runs beside it? |

Every claim in these diagrams was read out of the manifests in `kubernetes/`,
the service sources in `microservices/`, and the workflows in `.github/`.

Each diagram is committed twice: the `.drawio` source and an `.svg` beside it.
The `.svg` carries a copy of its own source, so it can be opened and edited in
draw.io like the `.drawio` file.

## Editing

Open a file in the draw.io desktop app or at <https://app.diagrams.net>. The
icons are loaded from `icons.diagrams.net` and `app.diagrams.net`, so editing
needs a network connection.

## Regenerating the SVG files

Export from the draw.io desktop app, from this folder:

```powershell
& "$env:ProgramFiles\draw.io\draw.io.exe" --export --format svg --embed-diagram --crop --border 10 <file>.drawio
```

The export leaves the Kubernetes and vendor icons as `https://` references, so
the result needs a network connection to render and the icons stay blank on
GitHub. The committed files have those references replaced with base64 data
URIs, which is why they are around 1.5 MB each and render offline. Redo that
replacement after any re-export, or the icons disappear.

## Conventions

- Solid arrow: synchronous HTTP.
- Dashed arrow: asynchronous or out-of-band.
- Red: autoscaling.
- Grey: present but not reachable, or not consumed.

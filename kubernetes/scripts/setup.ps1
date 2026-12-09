<#
.SYNOPSIS
    One-time setup for the Choose Your Fate cluster.

.DESCRIPTION
    Everything here is done once per machine. Separate from the deploy step
    because it creates things that must NOT be in version control (passwords,
    keys, certificates) and installs a controller outside this namespace.

    Safe to re-run. Secrets are created only when missing and never overwritten:
    a database bakes its root password into the data directory on first start, so
    regenerating one against an existing volume locks the service out of its own
    database, with an error that looks nothing like the cause.

.PARAMETER WithDashboard
    Also install the Kubernetes Dashboard, a read-only web UI. Off by default:
    five more containers for a view Lens already gives.

    It is upstream's Helm chart rendered to YAML inside a container, so Helm is
    not a prerequisite on the machine.

.EXAMPLE
    .\kubernetes\scripts\setup.ps1
#>
[CmdletBinding()]
param(
    [switch]$WithDashboard
)

. (Join-Path $PSScriptRoot 'lib\env-file.ps1')

$ErrorActionPreference = 'Stop'

$Namespace         = 'choose-your-fate'
$IngressVersion    = 'controller-v1.15.1'
$KedaVersion       = 'v2.17.2'
$DashboardVersion  = '7.14.0'
$HelmImage         = 'alpine/helm:3.16.3'
$RepoRoot          = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$LocalDir          = Join-Path $RepoRoot '.local'

function Write-Step  { param([string]$Text) Write-Host ''; Write-Host "==> $Text" -ForegroundColor Cyan }
function Write-Ok    { param([string]$Text) Write-Host "    [ok]   $Text" -ForegroundColor Green }
function Write-Kept  { param([string]$Text) Write-Host "    [keep] $Text" -ForegroundColor DarkGray }
function Write-Note  { param([string]$Text) Write-Host "    [note] $Text" -ForegroundColor Yellow }

function New-RandomPassword {
    param([int]$Length = 28)
    # Letters and digits only. These travel through JDBC URLs, MongoDB connection
    # strings, shell quoting and YAML, and a slash or an at-sign breaks in exactly
    # one of those places.
    $alphabet = [char[]]((48..57) + (65..90) + (97..122))
    $bytes = New-Object byte[] $Length
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $chars = foreach ($b in $bytes) { $alphabet[$b % $alphabet.Length] }
    return (-join $chars)
}

function Get-OpenSslPath {
    $onPath = Get-Command openssl -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }
    # Git for Windows ships one, but it is not on PATH in every shell.
    $candidates = @(
        (Join-Path $env:ProgramFiles 'Git\usr\bin\openssl.exe'),
        (Join-Path $env:ProgramFiles 'Git\ucrt64\bin\openssl.exe'),
        (Join-Path $env:ProgramFiles 'Git\mingw64\bin\openssl.exe')
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    return $null
}

function Invoke-Quietly {
    <#
        Runs a native command purely for its exit code.

        $ErrorActionPreference is lowered for the duration: Windows PowerShell
        turns anything a native executable writes to stderr into a
        NativeCommandError, which with Stop aborts the script -- so an ordinary
        "not found" from kubectl would read as a crash.
    #>
    param([scriptblock]$Command)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $Command 2>$null | Out-Null
        return ($LASTEXITCODE -eq 0)
    } finally {
        $ErrorActionPreference = $previous
    }
}

function Test-SecretExists {
    param([string]$Name)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $found = & kubectl get secret $Name -n $Namespace --ignore-not-found -o name 2>$null
        return [bool]$found
    } finally {
        $ErrorActionPreference = $previous
    }
}

function Invoke-Kubectl {
    param([string[]]$Arguments, [string]$What)
    & kubectl @Arguments
    if ($LASTEXITCODE -ne 0) { throw "kubectl failed while $What (exit code $LASTEXITCODE)" }
}

# ---------------------------------------------------------------------------
# 1. The cluster
# ---------------------------------------------------------------------------
Write-Step 'Checking the cluster'

if (-not (Get-Command kubectl -ErrorAction SilentlyContinue)) {
    throw 'kubectl is not on PATH. Install it, then run this again.'
}

if (-not (Invoke-Quietly { docker version --format '{{.Server.Version}}' })) {
    throw 'Docker Desktop is not running. Start it, wait for the whale to settle, then run this again.'
}

$context = kubectl config current-context 2>$null
if ($LASTEXITCODE -ne 0) { throw 'kubectl has no current context.' }
if ($context -ne 'docker-desktop') {
    Write-Note "The current context is '$context', not 'docker-desktop'."
    Write-Note 'Switch with:  kubectl config use-context docker-desktop'
    throw 'Refusing to install into a context this project does not own.'
}

if (-not (Invoke-Quietly { kubectl get nodes })) {
    Write-Note 'The cluster did not answer. In Docker Desktop: Settings > Kubernetes > Enable Kubernetes (Kubeadm).'
    Write-Note 'If it will not come up, the usual cause on this course is WSL being out of date:'
    Write-Note '    wsl -v'
    Write-Note '    wsl --update'
    throw 'No reachable Kubernetes cluster.'
}
Write-Ok "context $context, node reachable"

# ---------------------------------------------------------------------------
# 2. The namespace
# ---------------------------------------------------------------------------
Write-Step 'Creating the namespace'
Invoke-Kubectl @('apply', '-f', (Join-Path $PSScriptRoot '..\00-namespace\namespace.yaml')) 'creating the namespace'

# The default ServiceAccount, carrying the GHCR pull secret for every pod in the
# namespace. The Secret itself is made further down, from the environment; see
# 00-namespace/serviceaccount.yaml for why it hangs here rather than in nine
# Deployments.
Invoke-Kubectl @('apply', '-f', (Join-Path $PSScriptRoot '..\00-namespace\serviceaccount.yaml')) 'configuring the default ServiceAccount'

# ---------------------------------------------------------------------------
# 3. The ingress controller
# ---------------------------------------------------------------------------
# Pinned to a version so everyone gets the same controller. It goes in its own
# namespace because it is cluster infrastructure and outlives this project.
#
# The "cloud" provider manifest asks for a LoadBalancer Service, which Docker
# Desktop binds to localhost -- that is why the gateway is at http://localhost/
# with no port and no tunnel.
Write-Step "Installing ingress-nginx ($IngressVersion)"
$ingressUrl = "https://raw.githubusercontent.com/kubernetes/ingress-nginx/$IngressVersion/deploy/static/provider/cloud/deploy.yaml"

# The manifest contains two one-shot Jobs that generate the admission webhook's
# certificate. A finished Job's spec is immutable, so applying the manifest a
# second time -- while those Jobs still exist -- is rejected with
# "The request is invalid: the server rejected our request due to an error in
# our request", which names nothing and explains less.
#
# They have already done their work by then, and the apply recreates them, so
# removing them first is what makes this script safe to re-run. Whether that
# apply happens to land before or after the Jobs' own TTL deletes them is not a
# good thing to depend on.
Invoke-Quietly { kubectl delete job --namespace ingress-nginx --selector app.kubernetes.io/component=admission-webhook --ignore-not-found } | Out-Null

Invoke-Kubectl @('apply', '-f', $ingressUrl) 'installing ingress-nginx'

# --enable-metrics is off by default in this controller version, and port 10254
# answers 200 either way -- without the flag it serves only the Go runtime's own
# numbers, nothing about the gateway's traffic.
#
# Patched rather than edited into the upstream manifest, which is applied from a
# pinned URL. Done before the readiness wait, so the controller starts once with
# the flag instead of being restarted into it.
#
# It has to run after every apply, not once at install time. A client-side apply
# reconciles against its own last-applied annotation, which knows nothing about
# an argument added afterwards, so each re-run of the apply above strips the flag
# back out. Re-adding it here is what makes this converge rather than oscillate.
# It is also why autoscaling quietly stops working if someone applies the
# ingress manifest by hand without running this script afterwards.
$controllerArgs = kubectl get deployment ingress-nginx-controller --namespace ingress-nginx `
    -o jsonpath='{.spec.template.spec.containers[0].args}' 2>$null
if ($controllerArgs -and $controllerArgs -notmatch '--enable-metrics') {
    # --patch-file, not -p. Windows PowerShell strips the embedded double quotes
    # when it builds a native command line, so a JSON patch passed inline
    # arrives at kubectl as invalid JSON and comes back as "The request is
    # invalid: the server rejected our request due to an error in our request"
    # -- which names neither the field nor the reason. A file never touches the
    # command line. Same trap as the jsonpath queries in verify.ps1.
    $patchFile = Join-Path ([System.IO.Path]::GetTempPath()) 'cyf-ingress-metrics-patch.json'
    $patchJson = '[{"op":"add","path":"/spec/template/spec/containers/0/args/-","value":"--enable-metrics=true"}]'
    [System.IO.File]::WriteAllText($patchFile, $patchJson, (New-Object System.Text.UTF8Encoding $false))
    try {
        Invoke-Kubectl @('patch', 'deployment', 'ingress-nginx-controller', '--namespace', 'ingress-nginx',
            '--type=json', "--patch-file=$patchFile") 'enabling controller metrics'
        Write-Ok 'metrics enabled on the controller'
    } finally {
        Remove-Item -LiteralPath $patchFile -Force -ErrorAction SilentlyContinue
    }
} else {
    Write-Kept 'controller metrics already enabled'
}

# Our own Service rather than a port added to the upstream one: that Service is
# replaced wholesale every time the pinned manifest is re-applied, so an added
# port would disappear with it.
$ingressMetricsService = @'
apiVersion: v1
kind: Service
metadata:
  name: ingress-nginx-controller-metrics
  namespace: ingress-nginx
  labels:
    app.kubernetes.io/name: ingress-nginx
    app.kubernetes.io/component: controller-metrics
  annotations:
    prometheus.io/scrape: "true"
    prometheus.io/port: "10254"
    prometheus.io/path: /metrics
spec:
  type: ClusterIP
  selector:
    app.kubernetes.io/name: ingress-nginx
    app.kubernetes.io/component: controller
  ports:
    - name: metrics
      port: 10254
      targetPort: 10254
      protocol: TCP
'@
$ingressMetricsService | kubectl apply -f -
if ($LASTEXITCODE -ne 0) { throw 'could not create the ingress metrics Service' }
Write-Ok 'ingress-nginx-controller-metrics (nothing scrapes it yet)'

Write-Host '    waiting for the controller to become ready (up to 5 minutes)...'
# rollout status, not "wait --for=condition=Ready pod". The apply returns before
# the controller has created any pod, and a pod selector that matches nothing
# fails immediately instead of waiting for one to appear.
kubectl rollout status deployment/ingress-nginx-controller --namespace ingress-nginx --timeout=300s
if ($LASTEXITCODE -ne 0) {
    Write-Note 'The controller did not become ready in time. Look at:  kubectl -n ingress-nginx get pods'
} else {
    Write-Ok 'ingress-nginx is ready'
}

# ---------------------------------------------------------------------------
# 4. Secrets
# ---------------------------------------------------------------------------
# None of this is committed. The passwords exist only inside the cluster; the JWT
# keypair goes to .local/ at the repository root, which .gitignore excludes.
Write-Step 'Creating secrets (only the ones that are missing)'

if (-not (Test-Path -LiteralPath $LocalDir)) {
    New-Item -ItemType Directory -Path $LocalDir | Out-Null
}

# -- the GHCR pull credential, if there is one -------------------------------
# 00-namespace/serviceaccount.yaml names this Secret on the default
# ServiceAccount, so every pod in the namespace gets it without any Deployment
# mentioning a registry. The packages CI publishes are private, and a GHCR
# package stays private even when its repository is public.
#
# Optional on purpose. The cluster builds its images locally and never pulls
# from GHCR, so a missing credential changes nothing -- the kubelet simply has
# none for that registry. Set GHCR_USER and GHCR_PAT to put a real one in; the
# token needs read:packages and nothing more.
#
# Two places to set them, and the environment wins. Exporting them in the shell
# suits a one-off or a CI runner. For day-to-day use there is .local/ghcr.env,
# read below: KEY=value a line, # for comments. It sits next to the JWT keypair
# in a directory .gitignore excludes twice over (.local/ and **/.local/), which
# is why it is that file and not a .env at the root -- the root .env patterns
# are just as thorough, but .local/ is already the place this script keeps
# things that must not be committed, and one such place is easier to check than
# two. Nothing reads it but this block.
#
# One file serves every worktree, and the repository's own .env is read as well:
# see the candidate list below.
#
# Rebuilt on every run rather than kept, so rotating the token is one rerun and
# not a delete-then-rerun. That is the opposite of the rule the other secrets
# follow, and deliberately so: those hold passwords this script invented and
# nothing else knows, while this one mirrors a credential that lives on GitHub.
$ghcrUser = $env:GHCR_USER
$ghcrToken = $env:GHCR_PAT
# Both .local directories, nearest first.
#
# Where the files are and how they are parsed lives in lib/env-file.ps1, which
# deploy.ps1 uses as well, so the two cannot drift apart about it.
$repoEnv = Get-RepoEnvironment $RepoRoot
if (-not $ghcrUser)  { $ghcrUser  = $repoEnv.Values['GHCR_USER'] }
if (-not $ghcrToken) { $ghcrToken = $repoEnv.Values['GHCR_PAT'] }
if ($ghcrToken -and $repoEnv.Sources['GHCR_PAT']) {
    Write-Note "Read GHCR credentials from $($repoEnv.Sources['GHCR_PAT'])."
}
if ($ghcrUser -and $ghcrToken) {
    $rendered = kubectl create secret docker-registry ghcr-pull `
        -n $Namespace `
        --docker-server=ghcr.io `
        "--docker-username=$ghcrUser" `
        "--docker-password=$ghcrToken" `
        --dry-run=client -o yaml
    if ($LASTEXITCODE -ne 0) { throw 'could not render the ghcr-pull secret' }
    $rendered | kubectl apply -f - | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'could not apply the ghcr-pull secret' }
    Write-Ok "ghcr-pull (as $ghcrUser)"
} elseif (Test-SecretExists 'ghcr-pull') {
    Write-Kept 'ghcr-pull already exists'
} else {
    Write-Note 'No GHCR_USER/GHCR_PAT in the environment, in .local/ghcr.env or in .env, so ghcr-pull was not created. Nothing needs it while deploy.ps1 runs with -Images Local.'
}

# -- broker ------------------------------------------------------------------
if (Test-SecretExists 'rabbitmq-credentials') {
    Write-Kept 'rabbitmq-credentials already exists'
} else {
    $rabbitPassword = New-RandomPassword
    Invoke-Kubectl @('create', 'secret', 'generic', 'rabbitmq-credentials',
        '-n', $Namespace,
        '--from-literal=username=choose-your-fate',
        "--from-literal=password=$rabbitPassword") 'creating rabbitmq-credentials'
    Write-Ok 'rabbitmq-credentials'
}

# -- one password per database, because there is one database per service ----
foreach ($vault in @('story-content-vault', 'recap-vault', 'character-vault')) {
    $secretName = "$vault-credentials"
    if (Test-SecretExists $secretName) {
        Write-Kept "$secretName already exists"
        continue
    }
    $vaultPassword = New-RandomPassword
    Invoke-Kubectl @('create', 'secret', 'generic', $secretName,
        '-n', $Namespace,
        "--from-literal=root-password=$vaultPassword") "creating $secretName"
    Write-Ok $secretName
}

# -- the speech vault, which needs two passwords -----------------------------
# TextToSpeechManager connects as tts_local rather than root, so this one has an
# application password as well as a root password. It is outside the loop above
# for that reason alone.
if (Test-SecretExists 'tts-vault-credentials') {
    Write-Kept 'tts-vault-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'tts-vault-credentials',
        '-n', $Namespace,
        "--from-literal=root-password=$(New-RandomPassword)",
        "--from-literal=app-password=$(New-RandomPassword)") 'creating tts-vault-credentials'
    Write-Ok 'tts-vault-credentials'
}

# -- the audio store ---------------------------------------------------------
# MinIO calls these a root user and password; the application calls them an
# access key and a secret key. Same pair, and the names here follow the
# application, because that is what has to match.
if (Test-SecretExists 'tts-audio-store-credentials') {
    Write-Kept 'tts-audio-store-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'tts-audio-store-credentials',
        '-n', $Namespace,
        '--from-literal=access-key=choose-your-fate',
        "--from-literal=secret-key=$(New-RandomPassword)") 'creating tts-audio-store-credentials'
    Write-Ok 'tts-audio-store-credentials'
}

# AccountManager gained a database of its own on 4 December. It connects as
# account_manager, not root, so both passwords are generated here.
if (Test-SecretExists 'account-vault-credentials') {
    Write-Kept 'account-vault-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'account-vault-credentials',
        '-n', $Namespace,
        "--from-literal=root-password=$(New-RandomPassword)",
        "--from-literal=app-password=$(New-RandomPassword)") 'creating account-vault-credentials'
    Write-Ok 'account-vault-credentials'
}

# StoryPathManager arrived with main on 7 December and brought a database with
# it. Like AccountManager it connects under its own name rather than as root --
# "storypath", set in the service's application.yml -- so this vault needs an
# application password as well as a root one.
if (Test-SecretExists 'storypath-vault-credentials') {
    Write-Kept 'storypath-vault-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'storypath-vault-credentials',
        '-n', $Namespace,
        "--from-literal=root-password=$(New-RandomPassword)",
        "--from-literal=app-password=$(New-RandomPassword)") 'creating storypath-vault-credentials'
    Write-Ok 'storypath-vault-credentials'
}

# Keycloak's own administrator. This is the account that opens the admin
# console at /auth/admin -- not a realm user, and not something any service
# authenticates with. Generated rather than defaulted so there is no published
# password in the repository.
if (Test-SecretExists 'keycloak-credentials') {
    Write-Kept 'keycloak-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'keycloak-credentials',
        '-n', $Namespace,
        '--from-literal=admin-username=admin',
        "--from-literal=admin-password=$(New-RandomPassword)") 'creating keycloak-credentials'
    Write-Ok 'keycloak-credentials'
    Write-Note 'Read the admin password with: kubectl -n choose-your-fate get secret keycloak-credentials -o jsonpath="{.data.admin-password}" | base64 -d'
}

# The GitHub OAuth app Keycloak brokers logins through. Applied rather than
# created-if-missing, for the same reason as the GHCR one above: these mirror a
# credential that lives on github.com, so the file on this machine is the truth
# and re-running has to pick up a change.
#
# Empty is a supported state and the common one. Keycloak then creates the
# provider without a client id, the GitHub button appears, and pressing it ends
# in "Could not send authentication request to identity provider" -- which is
# the realm saying the OAuth app was never registered, not a fault.
#
# These reach a realm only at import time, into an empty data directory. On a
# Keycloak that has already imported, this secret changes nothing; set the
# values in the admin console under Identity Providers instead.
$githubId     = $env:GITHUB_CLIENT_ID
$githubSecret = $env:GITHUB_CLIENT_SECRET
if (-not $githubId)     { $githubId     = $repoEnv.Values['GITHUB_CLIENT_ID'] }
if (-not $githubSecret) { $githubSecret = $repoEnv.Values['GITHUB_CLIENT_SECRET'] }
if ($githubId -and $repoEnv.Sources['GITHUB_CLIENT_ID']) {
    Write-Note "Read the GitHub OAuth app from $($repoEnv.Sources['GITHUB_CLIENT_ID'])."
}
$rendered = kubectl create secret generic github-oidc `
    -n $Namespace `
    "--from-literal=client-id=$githubId" `
    "--from-literal=client-secret=$githubSecret" `
    --dry-run=client -o yaml
if ($LASTEXITCODE -ne 0) { throw 'could not render the github-oidc secret' }
$rendered | kubectl apply -f - | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'could not apply the github-oidc secret' }
if ($githubId) {
    Write-Ok 'github-oidc'
} else {
    Write-Ok 'github-oidc (empty -- the GitHub button will not complete a login)'
    Write-Note 'To enable it, put GITHUB_CLIENT_ID and GITHUB_CLIENT_SECRET in .local/github.env and run this again.'
}

# AccountManager refuses to start without this: it builds the Keycloak client
# registration at startup and fails with "Set ACCOUNT_OIDC_CLIENT_SECRET to the
# Keycloak client secret". The value is arbitrary but shared -- the realm in
# microservices/auth/ expands the same name at import time -- so it is
# generated once here and will serve both when Keycloak is deployed.
if (Test-SecretExists 'account-oidc-credentials') {
    Write-Kept 'account-oidc-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'account-oidc-credentials',
        '-n', $Namespace,
        "--from-literal=client-secret=$(New-RandomPassword)") 'creating account-oidc-credentials'
    Write-Ok 'account-oidc-credentials'
}

# -- the shared internal secrets ---------------------------------------------
# The merge on 4 December replaced RSA token verification in RecapManager and
# TextToSpeechManager with shared secrets compared as whole strings. One pair of
# services has to agree on the gateway secret, so it is generated once here and
# read by both; the event secret is TextToSpeechManager's alone. A blank value
# rejects every request, which is why these are generated rather than defaulted.
if (Test-SecretExists 'internal-gateway-credentials') {
    Write-Kept 'internal-gateway-credentials already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'internal-gateway-credentials',
        '-n', $Namespace,
        "--from-literal=gateway-secret=$(New-RandomPassword)",
        "--from-literal=tts-event-secret=$(New-RandomPassword)") 'creating internal-gateway-credentials'
    Write-Ok 'internal-gateway-credentials'
}

# -- the speech provider key -------------------------------------------------
# TextToSpeechManager lost its mock provider in the same merge and now calls
# ElevenLabs for real. The service refuses to start on a blank key -- it fails
# at bean creation with "tts.provider-key must be configured", not at the first
# synthesis -- so a placeholder goes in when there is no real key. That is the
# difference between a pod that runs and dead-letters its jobs, which still
# demonstrates the queue, the lease, the job table and the retry path, and a
# pod in CrashLoopBackOff, which demonstrates nothing.
#
# Set ELEVEN_LABS_API_KEY in the shell before running this to put a real key
# in. It is never written to a file and never baked into an image: anyone who
# can pull the image can read it, and a layer keeps it even after a later layer
# deletes the file.
if (Test-SecretExists 'tts-provider-credentials') {
    Write-Kept 'tts-provider-credentials already exists'
} else {
    $elevenLabsKey = $env:ELEVEN_LABS_API_KEY
    $isPlaceholder = -not $elevenLabsKey
    if ($isPlaceholder) { $elevenLabsKey = 'not-a-real-key-synthesis-will-fail' }
    Invoke-Kubectl @('create', 'secret', 'generic', 'tts-provider-credentials',
        '-n', $Namespace,
        "--from-literal=eleven-labs-api-key=$elevenLabsKey") 'creating tts-provider-credentials'
    if ($isPlaceholder) {
        Write-Note 'tts-provider-credentials holds a placeholder; the pod starts but every synthesis fails.'
    } else {
        Write-Ok 'tts-provider-credentials'
    }
}

# -- the broker URI KEDA needs -----------------------------------------------
# KEDA's RabbitMQ scaler wants one string with the credentials inside it, and a
# TriggerAuthentication cannot assemble one from two secret keys. So this reads
# the broker secret back out and writes the joined URI into its own secret.
#
# It is rebuilt on every run rather than created once, so that rotating the
# broker password cannot leave the autoscaler authenticating with the old one --
# which would show up as a ScaledObject that is simply never Ready, with the
# reason buried in the KEDA operator log.
$rabbitUser = kubectl get secret rabbitmq-credentials -n $Namespace -o "jsonpath={.data.username}" 2>$null
$rabbitPass = kubectl get secret rabbitmq-credentials -n $Namespace -o "jsonpath={.data.password}" 2>$null
if ($rabbitUser -and $rabbitPass) {
    $decodedUser = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String($rabbitUser))
    $decodedPass = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String($rabbitPass))
    # The password is generated, but it still goes through URI escaping: a single
    # stray "@" or "/" would silently truncate the host.
    $escapedUser = [uri]::EscapeDataString($decodedUser)
    $escapedPass = [uri]::EscapeDataString($decodedPass)
    $amqpUri = "amqp://${escapedUser}:${escapedPass}@rabbitmq.$Namespace.svc.cluster.local:5672/"

    $rendered = kubectl create secret generic keda-rabbitmq-credentials -n $Namespace `
        "--from-literal=host=$amqpUri" --dry-run=client -o yaml
    if ($LASTEXITCODE -eq 0 -and $rendered) {
        $rendered | kubectl apply -f - | Out-Null
        Write-Ok 'keda-rabbitmq-credentials'
    } else {
        Write-Note 'keda-rabbitmq-credentials could not be rendered; the queue-based ScaledObject will not become Ready.'
    }
} else {
    Write-Note 'rabbitmq-credentials could not be read, so keda-rabbitmq-credentials was skipped.'
}

# -- mongo, which needs whole connection strings -----------------------------
# The whole URI lives in the secret: assembling it in the Deployment would put
# the password there in plain text.
if (Test-SecretExists 'scene-read-model-credentials') {
    Write-Kept 'scene-read-model-credentials already exists'
} else {
    $mongoRoot    = New-RandomPassword
    $mongoIndexer = New-RandomPassword
    $mongoManager = New-RandomPassword
    Invoke-Kubectl @('create', 'secret', 'generic', 'scene-read-model-credentials',
        '-n', $Namespace,
        '--from-literal=root-username=root',
        "--from-literal=root-password=$mongoRoot",
        "--from-literal=indexer-password=$mongoIndexer",
        "--from-literal=manager-password=$mongoManager",
        "--from-literal=indexer-uri=mongodb://indexer:$mongoIndexer@scene-read-model:27017/scenes?authSource=scenes",
        "--from-literal=manager-uri=mongodb://manager:$mongoManager@scene-read-model:27017/scenes?authSource=scenes") 'creating scene-read-model-credentials'
    Write-Ok 'scene-read-model-credentials'
}

# -- the JWT verification key ------------------------------------------------
# One keypair for the system: AccountManager hands out the public half over SOAP
# and RecapManager verifies tokens against it. The private half goes to .local/
# so tokens can be minted by hand until AccountManager can sign them itself.
$openssl    = Get-OpenSslPath
$privatePem = Join-Path $LocalDir 'jwt-private.pem'
$publicPem  = Join-Path $LocalDir 'jwt-public.pem'

if (-not (Test-Path -LiteralPath $publicPem)) {
    if (-not $openssl) {
        throw "openssl was not found, so the JWT keypair cannot be generated. Install Git for Windows or OpenSSL, or put an RSA public key at $publicPem yourself."
    }
    Write-Host '    generating a 2048-bit RSA keypair...'
    # Through Invoke-Quietly: openssl writes its progress dots to stderr, which
    # PowerShell would otherwise treat as a failure.
    if (-not (Invoke-Quietly { & $openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out $privatePem })) {
        throw 'openssl could not generate the private key.'
    }
    if (-not (Invoke-Quietly { & $openssl rsa -pubout -in $privatePem -out $publicPem })) {
        throw 'openssl could not derive the public key.'
    }
    Write-Ok "keypair written to $LocalDir (the private half never leaves that folder)"
} else {
    Write-Kept 'a JWT keypair already exists in .local'
}

if (Test-SecretExists 'jwt-public-key') {
    Write-Kept 'jwt-public-key already exists'
} else {
    Invoke-Kubectl @('create', 'secret', 'generic', 'jwt-public-key',
        '-n', $Namespace,
        "--from-file=public.pem=$publicPem") 'creating jwt-public-key'
    Write-Ok 'jwt-public-key'
}

# The same public key, where the two compose files expect to bind-mount it. Both
# point at a path that need not exist, and a missing file there fails confusingly.
$keyTargets = @(
    @{ Dir = (Join-Path $RepoRoot 'microservices\recapManager\.local');   File = 'recap-jwt-public.pem' },
    @{ Dir = (Join-Path $RepoRoot 'microservices\accountManager\.local'); File = 'account-jwt-public.pem' }
)
foreach ($target in $keyTargets) {
    if (-not (Test-Path -LiteralPath $target.Dir)) {
        New-Item -ItemType Directory -Path $target.Dir | Out-Null
    }
    $destination = Join-Path $target.Dir $target.File
    if (-not (Test-Path -LiteralPath $destination)) {
        Copy-Item -LiteralPath $publicPem -Destination $destination
        Write-Ok "public key copied to $destination"
    } else {
        Write-Kept "$destination already exists"
    }
}

# -- TLS for the gateway -----------------------------------------------------
# Self-signed, for localhost. What matters is that TLS terminates at the gateway
# and not in the services; a certificate browsers trust is a different problem.
$tlsCrt = Join-Path $LocalDir 'gateway-tls.crt'
$tlsKey = Join-Path $LocalDir 'gateway-tls.key'

if (Test-SecretExists 'choose-your-fate-tls') {
    Write-Kept 'choose-your-fate-tls already exists'
} else {
    if (-not (Test-Path -LiteralPath $tlsCrt)) {
        if (-not $openssl) { throw 'openssl was not found, so the gateway certificate cannot be generated.' }
        Write-Host '    generating a self-signed certificate for localhost...'
        $opensslArgs = @(
            'req', '-x509', '-nodes', '-newkey', 'rsa:2048', '-days', '365',
            '-keyout', $tlsKey, '-out', $tlsCrt,
            '-subj', '/CN=localhost/O=choose-your-fate',
            '-addext', 'subjectAltName=DNS:localhost,IP:127.0.0.1'
        )
        if (-not (Invoke-Quietly { & $openssl @opensslArgs })) {
            throw 'openssl could not generate the certificate.'
        }
    }
    Invoke-Kubectl @('create', 'secret', 'tls', 'choose-your-fate-tls',
        '-n', $Namespace,
        "--cert=$tlsCrt", "--key=$tlsKey") 'creating choose-your-fate-tls'
    Write-Ok 'choose-your-fate-tls'
}

# ---------------------------------------------------------------------------
# 5. Database schemas, as ConfigMaps built from the service folders
# ---------------------------------------------------------------------------
# The SQL is not copied into kubernetes/. There is one schema file per service,
# in that service's own folder, and this reads it from there.
#
# Refreshed on every run, unlike the secrets: they hold no credentials. MySQL
# runs init scripts only against an empty data directory, so refreshing the
# ConfigMap does not apply a changed schema to an existing database. The README
# says how to reset one.
Write-Step 'Building database schema ConfigMaps from the service folders'

function Set-SqlConfigMap {
    param(
        [string]$Name,
        [string]$SourcePath,
        [string]$KeyName
    )
    if (-not (Test-Path -LiteralPath $SourcePath)) {
        Write-Note "$SourcePath does not exist, so $Name was skipped. That database will start empty."
        return
    }

    # MySQL feeds init scripts straight into its client, which reads a BOM as the
    # first token of the first statement and fails with a syntax error pointing at
    # a line that looks fine. recapManager's schema file has one.
    #
    # ReadAllText drops the BOM and WriteAllText with UTF8Encoding($false) does not
    # put one back, so the rewrite below removes it. This check only reports it.
    $firstBytes = [System.IO.File]::ReadAllBytes($SourcePath) | Select-Object -First 3
    if ($firstBytes.Count -eq 3 -and $firstBytes[0] -eq 0xEF -and $firstBytes[1] -eq 0xBB -and $firstBytes[2] -eq 0xBF) {
        $fileName = [System.IO.Path]::GetFileName($SourcePath)
        Write-Note "$fileName starts with a UTF-8 BOM, which MySQL chokes on. It is left out of the ConfigMap -- worth fixing at the source."
    }

    $text = [System.IO.File]::ReadAllText($SourcePath)
    $temp = Join-Path ([System.IO.Path]::GetTempPath()) $KeyName
    [System.IO.File]::WriteAllText($temp, $text, (New-Object System.Text.UTF8Encoding $false))

    $rendered = kubectl create configmap $Name -n $Namespace "--from-file=$KeyName=$temp" --dry-run=client -o yaml
    if ($LASTEXITCODE -ne 0) { throw "could not render ConfigMap $Name" }
    $rendered | kubectl apply -f -
    if ($LASTEXITCODE -ne 0) { throw "could not apply ConfigMap $Name" }
    Remove-Item -LiteralPath $temp -Force
    Write-Ok $Name
}

# -- the Keycloak realm ------------------------------------------------------
# The realm is one file owned by the group in microservices/auth/, used both by
# Compose and here. This wraps it in a ConfigMap rather than copying it, so the
# two cannot drift.
#
# Refreshed on every run, like the schema ConfigMaps -- and with the same
# caveat, for the same kind of reason: Keycloak imports a realm only when its
# data directory holds no realm yet, so a changed file here does not reach a
# Keycloak that has already started once. The README says how to reset it.
$realmSource = Join-Path $RepoRoot 'microservices\auth\choose-your-fate-realm.json'
if (Test-Path -LiteralPath $realmSource) {
    $rendered = kubectl create configmap keycloak-realm -n $Namespace `
        "--from-file=choose-your-fate-realm.json=$realmSource" --dry-run=client -o yaml
    if ($LASTEXITCODE -ne 0) { throw 'could not render ConfigMap keycloak-realm' }
    $rendered | kubectl apply -f -
    if ($LASTEXITCODE -ne 0) { throw 'could not apply ConfigMap keycloak-realm' }
    Write-Ok 'keycloak-realm'
} else {
    Write-Note "$realmSource does not exist, so keycloak-realm was skipped. Keycloak will start with no realm and every /admin request stays 401."
}

# -- the BFF's nginx config --------------------------------------------------
# Built from the service owner's own template rather than from a copy kept
# under kubernetes/, so a change to the BFF reaches the cluster without anyone
# remembering to mirror it. Two things in that file are written for compose and
# have to be adjusted on the way in:
#
#   resolver   compose resolves service names through Docker's embedded DNS at
#              127.0.0.11. Nothing answers on that address inside a pod. nginx
#              needs a resolver at all because the config proxies to variables,
#              and that is deliberate on the owner's part: it makes a missing
#              backend a 502 at request time instead of a container that
#              refuses to start.
#
#   upstreams  the template addresses services on their container ports, which
#              is what compose exposes. Here they sit behind Services, and the
#              web-facing ones are on 80.
#
# The rewrite is a fixed table, and any address in the template that is not in
# it stops this script. A silent miss would show up much later as a 502 on one
# route, which is a poor way to find out.
$gatewaySource = Join-Path $RepoRoot 'microservices\gateway\gateway.conf.template'
if (-not (Test-Path -LiteralPath $gatewaySource)) {
    Write-Note "$gatewaySource does not exist, so gateway-config was skipped. The gateway pod will not start without it, and /admin stays on a bearer token."
} else {
    $clusterDns = (kubectl get svc kube-dns -n kube-system -o json | ConvertFrom-Json).spec.clusterIP
    if ($LASTEXITCODE -ne 0 -or -not $clusterDns) {
        throw 'could not read the cluster DNS address from kube-system/kube-dns'
    }

    # Fully qualified, and that is the whole point of this table rather than a
    # detail of it. nginx's resolver does not read the search list in
    # /etc/resolv.conf -- it asks for the name exactly as written. A bare
    # "account-manager" therefore goes to kube-dns as a top-level name, which
    # answers SERVFAIL, and nginx logs
    #
    #   account-manager could not be resolved (2: Server failure)
    #
    # while the client sees 503 from the BFF's own session-unavailable page.
    # Nothing in that chain mentions DNS. Compose hides this because Docker's
    # embedded resolver does resolve bare container names.
    $upstreams = @{
        'account-manager:8092'      = "account-manager.$Namespace.svc.cluster.local:80"
        'storycontent-manager:8081' = "storycontent-manager.$Namespace.svc.cluster.local:80"
        # Three routes the gateway grew after this table was first written:
        # /choose-your-fate/ai/ask, the character and loadout paths, and
        # /scenes/. Each addresses the port that service listens on under
        # Compose; in the cluster all three answer on 80, because the Service
        # is what is being addressed and not the container.
        'recap-manager:8090'        = "recap-manager.$Namespace.svc.cluster.local:80"
        'character-manager:8010'    = "character-manager.$Namespace.svc.cluster.local:80"
        'scene-manager:8080'        = "scene-manager.$Namespace.svc.cluster.local:80"
        # No Service by this name yet: the frontend is not deployed. Left in
        # the table so the check below passes, and left pointing at a name that
        # does not resolve on purpose -- that route answers 502 rather than
        # silently going somewhere else.
        'frontend:80'               = "frontend.$Namespace.svc.cluster.local:80"
    }

    $conf = Get-Content -LiteralPath $gatewaySource -Raw

    $addressed = [regex]::Matches($conf, 'http://([a-z0-9.-]+:[0-9]+)') |
        ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
    $unknown = @($addressed | Where-Object { -not $upstreams.ContainsKey($_) })
    if ($unknown.Count -gt 0) {
        throw "gateway.conf.template addresses $($unknown -join ', '), which this script has no cluster address for. Add it to the `$upstreams table in setup.ps1."
    }

    foreach ($from in @($upstreams.Keys)) {
        $conf = $conf.Replace("http://$from", "http://$($upstreams[$from])")
    }
    $conf = [regex]::Replace($conf, 'resolver\s+\S+', "resolver $clusterDns")

    # Written without a byte order mark. Set-Content -Encoding UTF8 adds one on
    # Windows PowerShell, and nginx reads those three bytes as the start of a
    # directive: "unknown directive" on line 1, for a file that looks correct
    # in every editor.
    $temp = Join-Path ([System.IO.Path]::GetTempPath()) 'choose-your-fate-gateway.conf.template'
    [System.IO.File]::WriteAllText($temp, $conf, (New-Object System.Text.UTF8Encoding($false)))
    try {
        $rendered = kubectl create configmap gateway-config -n $Namespace `
            "--from-file=default.conf.template=$temp" --dry-run=client -o yaml
        if ($LASTEXITCODE -ne 0) { throw 'could not render ConfigMap gateway-config' }
        $rendered | kubectl apply -f -
        if ($LASTEXITCODE -ne 0) { throw 'could not apply ConfigMap gateway-config' }
        Write-Ok "gateway-config (cluster DNS $clusterDns)"
    } finally {
        Remove-Item -LiteralPath $temp -ErrorAction SilentlyContinue
    }
}

Set-SqlConfigMap -Name 'recap-vault-init' -KeyName '01_schema_recap_vault.sql' `
    -SourcePath (Join-Path $RepoRoot 'microservices\recapManager\src\main\resources\01_schema_recap_vault.sql')

# Use the same development scene seed as Compose on first MongoDB initialization.
Set-SqlConfigMap -Name 'scene-demo-seed' -KeyName '02-seed-demo-scenes.js' `
    -SourcePath (Join-Path $RepoRoot 'microservices\Scenes\mongo\seed-demo-scenes.js')

# -- character-vault gets no init script, deliberately -----------------------
# CharacterManager moved to Flyway and carries its own migrations in
# src/main/resources/db/migration. An init script would beat Flyway to the
# empty database; Flyway would then find a non-empty schema, baseline it at
# version 1 and never apply V1. The service would run against whatever the
# init script said, with the migrations skipped and nothing said about it.
#
# This block used to create character-vault-init from a file that no longer
# exists. Set-SqlConfigMap skips a missing source, but skipping does not remove
# a ConfigMap already in the cluster, so a nine-day-old copy of the schema kept
# being mounted and kept winning -- the equipment table had no mainhand column
# and /api/equipment answered 500. Hence the delete rather than simply dropping
# the call: re-running setup on an existing cluster has to take it away.
Invoke-Kubectl @('delete', 'configmap', 'character-vault-init',
    '-n', $Namespace, '--ignore-not-found') 'removing character-vault-init'

# -- story content, which is two files ---------------------------------------
# db-init/ was empty while main carried only the skeleton. The merge on
# 1 December brought the real implementation, and with it a schema of thirteen
# tables and a demo seed. MySQL runs everything in that directory in filename
# order, which is what the 01_/02_ prefixes are for.
#
# This is a separate block rather than two Set-SqlConfigMap calls because the
# second call would replace the ConfigMap the first one made, not add to it.
$storyContentInit = @(
    (Join-Path $RepoRoot 'microservices\storycontent-manager\db-init\01_schema.sql'),
    (Join-Path $RepoRoot 'microservices\storycontent-manager\db-init\02_seed_demo_content.sql')
)
$missing = $storyContentInit | Where-Object { -not (Test-Path -LiteralPath $_) }
if ($missing) {
    Write-Note 'storycontent-manager\db-init is incomplete, so story-content-vault-init was skipped. That database will start empty.'
} else {
    $fromFileArgs = @()
    $temps = @()
    foreach ($file in $storyContentInit) {
        $keyName = [System.IO.Path]::GetFileName($file)
        $temp = Join-Path ([System.IO.Path]::GetTempPath()) $keyName
        # Same BOM rewrite as Set-SqlConfigMap does, for the same reason.
        [System.IO.File]::WriteAllText($temp, [System.IO.File]::ReadAllText($file), (New-Object System.Text.UTF8Encoding $false))
        $fromFileArgs += "--from-file=$keyName=$temp"
        $temps += $temp
    }
    $rendered = kubectl create configmap story-content-vault-init -n $Namespace @fromFileArgs --dry-run=client -o yaml
    if ($LASTEXITCODE -ne 0) { throw 'could not render ConfigMap story-content-vault-init' }
    $rendered | kubectl apply -f - | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'could not apply ConfigMap story-content-vault-init' }
    $temps | ForEach-Object { Remove-Item -LiteralPath $_ -Force -ErrorAction SilentlyContinue }
    Write-Ok 'story-content-vault-init'
}

# ---------------------------------------------------------------------------
# 6. KEDA
# ---------------------------------------------------------------------------
# No longer optional. kubernetes/ now contains ScaledObjects, and a ScaledObject
# is a custom resource -- without KEDA's CRDs installed first, deploy.ps1 fails
# on a kind the cluster has never heard of.
#
# This is the one ordering dependency in the whole setup that a readiness probe
# cannot solve, because it is not about a service being slow to start. The API
# has to know the type before the object can exist.
Write-Step "Installing KEDA ($KedaVersion)"
$kedaPlain = $KedaVersion.TrimStart('v')
$kedaUrl = "https://github.com/kedacore/keda/releases/download/$KedaVersion/keda-$kedaPlain.yaml"
# Server-side apply: the KEDA CRDs have annotations too large for client-side
# apply.
Invoke-Kubectl @('apply', '--server-side', '-f', $kedaUrl) 'installing KEDA'
kubectl wait --namespace keda --for=condition=Available deployment --all --timeout=300s
if ($LASTEXITCODE -ne 0) {
    Write-Note 'KEDA did not become available in time. Look at:  kubectl -n keda get pods'
} else {
    Write-Ok 'KEDA is ready'
}

# ---------------------------------------------------------------------------
# 7. The Kubernetes Dashboard, on request
# ---------------------------------------------------------------------------
# Upstream stopped shipping a plain manifest after 2.7.0; everything since is a
# Helm chart. Rather than make Helm a prerequisite for the whole project over one
# optional dev tool, the chart is rendered to YAML in a container and applied with
# kubectl.
#
# "helm template" is a local text transformation and needs no cluster access, so
# the container never talks to the API server. The rendered file is ordinary YAML
# that can be read and diffed before it is applied.
if ($WithDashboard) {
    Write-Step "Installing the Kubernetes Dashboard ($DashboardVersion)"

    if (-not (Invoke-Quietly { docker version --format '{{.Server.Version}}' })) {
        throw 'Docker is needed to render the dashboard chart, and it is not running.'
    }

    $chartDir = Join-Path ([System.IO.Path]::GetTempPath()) "cyf-dashboard-$DashboardVersion"
    New-Item -ItemType Directory -Force -Path $chartDir | Out-Null
    $chartFile    = Join-Path $chartDir 'chart.tgz'
    $renderedFile = Join-Path $chartDir 'rendered.yaml'
    $helmErrFile  = Join-Path $chartDir 'helm-stderr.txt'

    if (-not (Test-Path -LiteralPath $chartFile)) {
        $chartUrl = "https://github.com/kubernetes/dashboard/releases/download/kubernetes-dashboard-$DashboardVersion/kubernetes-dashboard-$DashboardVersion.tgz"
        Write-Host '    downloading the chart...'
        Invoke-WebRequest -Uri $chartUrl -OutFile $chartFile
    }

    Write-Host '    rendering it to YAML...'
    # docker writes its pull progress to stderr, which with Stop ends the script
    # even when the command succeeds. Same trap as openssl and kubectl above.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & docker run --rm -v "${chartDir}:/chart" $HelmImage `
            template kubernetes-dashboard /chart/chart.tgz `
            --namespace kubernetes-dashboard 1>$renderedFile 2>$helmErrFile
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($LASTEXITCODE -ne 0) {
        Get-Content -LiteralPath $helmErrFile -ErrorAction SilentlyContinue | Select-Object -First 10 | ForEach-Object { Write-Note $_ }
        throw "rendering the dashboard chart failed (exit code $LASTEXITCODE)"
    }

    kubectl create namespace kubernetes-dashboard --dry-run=client -o yaml | kubectl apply -f -
    if ($LASTEXITCODE -ne 0) { throw 'could not create the kubernetes-dashboard namespace' }

    # --namespace on the apply is not optional. "helm template --namespace X"
    # does not write metadata.namespace into the objects it renders unless the
    # chart templates it, and kubectl then puts them wherever the current context
    # points.
    #
    # This chart templates the namespace on its Kong subchart and nowhere else,
    # so without the flag Kong lands in kubernetes-dashboard and the other four
    # deployments in default, looking healthy. The only symptom is Kong stuck on
    # a ConfigMap "not found" that exists -- in the other namespace.
    Invoke-Kubectl @('apply', '--namespace', 'kubernetes-dashboard', '-f', $renderedFile) 'installing the dashboard'

    # The dashboard has no users of its own: you log in with a ServiceAccount
    # token and see what that account may see, so the role is the choice.
    #
    # This binds the built-in "view" role: read-only across the cluster, and it
    # cannot read Secrets. Most guides use cluster-admin instead. Changing the
    # roleRef below to cluster-admin would hand anyone holding a token full
    # control of the cluster, Secrets included.
    $dashboardAccount = @'
apiVersion: v1
kind: ServiceAccount
metadata:
  name: dashboard-viewer
  namespace: kubernetes-dashboard
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRoleBinding
metadata:
  name: dashboard-viewer
roleRef:
  apiGroup: rbac.authorization.k8s.io
  kind: ClusterRole
  name: view
subjects:
  - kind: ServiceAccount
    name: dashboard-viewer
    namespace: kubernetes-dashboard
'@
    $dashboardAccount | kubectl apply -f -
    if ($LASTEXITCODE -ne 0) { throw 'could not create the dashboard-viewer account' }

    kubectl wait --namespace kubernetes-dashboard --for=condition=Available deployment --all --timeout=300s
    if ($LASTEXITCODE -ne 0) {
        Write-Note 'The dashboard did not become available in time. Look at:  kubectl -n kubernetes-dashboard get pods'
    } else {
        Write-Ok 'the dashboard is ready (read-only, as the dashboard-viewer account)'
        Write-Host ''
        Write-Host '    Open it with these two commands, in two terminals:' -ForegroundColor DarkGray
        Write-Host '        kubectl -n kubernetes-dashboard port-forward svc/kubernetes-dashboard-kong-proxy 8443:443' -ForegroundColor DarkGray
        Write-Host '        kubectl -n kubernetes-dashboard create token dashboard-viewer' -ForegroundColor DarkGray
        Write-Host '    then https://localhost:8443/ and paste the token. See kubernetes/README.md.' -ForegroundColor DarkGray
    }
} else {
    Write-Host ''
    Write-Host '    The dashboard was not installed. Add -WithDashboard if you want a web UI.' -ForegroundColor DarkGray
}

Write-Host ''
Write-Host 'Setup complete.' -ForegroundColor Green
Write-Host 'Next:  .\kubernetes\scripts\deploy.ps1' -ForegroundColor Green

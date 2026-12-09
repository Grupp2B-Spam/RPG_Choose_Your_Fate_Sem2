<#
.SYNOPSIS
    Build the images and deploy the whole system.

.DESCRIPTION
    This is the command to run day to day. It does two things:

        1. builds a container image for each service
        2. kubectl apply -R -f kubernetes

    Step 2 is the whole deploy and works on its own once the images exist.
    Nothing has to be applied by hand first or in a particular order: where
    ordering matters it is handled by readiness probes and initContainers.

    IMAGES AND THE REGISTRY
    Docker Desktop's Kubernetes can use a locally built image, which is not true
    of kind or minikube. Two things make it work: an explicit version tag rather
    than :latest, and imagePullPolicy: IfNotPresent. The kubelet then reports the
    image as "already present on machine" and never contacts a registry.

    The images are named for GHCR -- ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2
    -- because that is where the group's CI publishes. Naming is not pulling,
    though: -Images decides which it is.

    WHY A SWITCH AND NOT A FALLBACK
    The obvious wish is "pull from GHCR, and build locally if that fails".
    Kubernetes cannot express it. There are three pull policies: Always asks the
    registry every time and fails the pod if it does not answer, IfNotPresent
    takes a local image if there is one and otherwise pulls, Never never pulls.
    None of them means "registry first, local second" -- measured on 6 December
    with an image that was in the local store under exactly the right name, a
    policy of Always and no credential: ImagePullBackOff, with a usable copy
    sitting beside it.

    So nothing falls back on its own. The choice has to be made before the
    manifest reaches the cluster, which is what this script does -- it runs on a
    machine that knows whether it has a network and can ask GHCR what exists.
    Kubernetes then gets one unambiguous answer either way.

.PARAMETER Images
    Where the images come from.

        Local     Build every image on this machine. The default, and what a
                  demo on a laptop with no network needs.

        Registry  Resolve each image's digest from GHCR and let the kubelet
                  pull it. Nothing is built. Fails, naming them, if any service
                  has nothing published.

        Auto      Per service: use the registry where there is something to use,
                  build locally where there is not. Says which it did for each.

    Registry and Auto pin the digest rather than the tag. A tag is mutable --
    :main moves whenever someone merges -- so a deploy named by tag cannot be
    explained afterwards. A digest can.

.PARAMETER RegistryTag
    The tag to resolve a digest from. Defaults to main, which CI always writes.

.NOTES
    SETTING -Images ONCE INSTEAD OF EVERY RUN
    Put CYF_IMAGES in .local/ghcr.env or in the repository's .env and it
    becomes the default:

        CYF_IMAGES=Auto

    lib/env-file.ps1 lists the files that are read and in what order. The
    command line still wins, so -Images on a single run overrides it without
    editing anything, and the script always prints which value it used and
    where it came from -- a deploy you cannot explain afterwards is the thing
    this whole file is trying to avoid.

.PARAMETER SkipBuild
    Apply the manifests without rebuilding. Useful when only a manifest changed.

.PARAMETER Push
    Also push each image to the registry named in the manifests. Fails early if
    that is still the placeholder.

.PARAMETER Only
    Build only the named services. Accepts several.

.EXAMPLE
    .\kubernetes\scripts\deploy.ps1

.EXAMPLE
    .\kubernetes\scripts\deploy.ps1 -Only scene-manager, scene-indexer

.EXAMPLE
    .\kubernetes\scripts\deploy.ps1 -Push

.EXAMPLE
    .\kubernetes\scripts\deploy.ps1 -Images Registry

.EXAMPLE
    .\kubernetes\scripts\deploy.ps1 -Images Auto
#>
[CmdletBinding()]
param(
    # No default here on purpose. It is resolved below, so that a value from a
    # file can be told apart from one the caller actually typed: a parameter
    # default would look identical to an explicit -Images Local.
    [ValidateSet('Local', 'Registry', 'Auto')]
    [string]$Images,

    [string]$RegistryTag = 'main',

    [switch]$SkipBuild,
    [switch]$Push,
    [string[]]$Only
)

. (Join-Path $PSScriptRoot 'lib\env-file.ps1')

$ErrorActionPreference = 'Stop'

$Namespace     = 'choose-your-fate'
$RepoRoot      = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$KubernetesDir = Join-Path $RepoRoot 'kubernetes'
$MavenImage    = 'maven:3.9-eclipse-temurin-21'
$MavenCache    = 'choose-your-fate-m2'

function Write-Step { param([string]$Text) Write-Host ''; Write-Host "==> $Text" -ForegroundColor Cyan }
function Write-Ok   { param([string]$Text) Write-Host "    [ok]   $Text" -ForegroundColor Green }
function Write-Note { param([string]$Text) Write-Host "    [note] $Text" -ForegroundColor Yellow }

# -Images, in order of precedence: the command line, then CYF_IMAGES in one of
# the files lib/env-file.ps1 reads, then Local. Local is the fallback because
# the cluster has to come up on a laptop with no network.
$imagesSource = 'the default'
if (-not $PSBoundParameters.ContainsKey('Images')) {
    $repoEnv = Get-RepoEnvironment $RepoRoot
    $fromFile = $repoEnv.Values['CYF_IMAGES']
    if ($fromFile) {
        if ($fromFile -notin @('Local', 'Registry', 'Auto')) {
            throw "CYF_IMAGES in $($repoEnv.Sources['CYF_IMAGES']) is '$fromFile'. It has to be Local, Registry or Auto."
        }
        $Images = $fromFile
        $imagesSource = $repoEnv.Sources['CYF_IMAGES']
    } else {
        $Images = 'Local'
    }
} else {
    $imagesSource = 'the command line'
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

function Test-KubeObject {
    param([string]$Kind, [string]$Name)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $found = & kubectl get $Kind $Name -n $Namespace --ignore-not-found -o name 2>$null
        return [bool]$found
    } finally {
        $ErrorActionPreference = $previous
    }
}

# Each service, where its Dockerfile lives, and whether a jar has to exist
# before the image can be built.
#
# NeedsJar must match the first COPY in the service's Dockerfile. Two of them
# start with "COPY target/*.jar" and need the jar to exist first; the rest run
# Maven in a build stage and build themselves. Checked against the Dockerfiles
# on 4 December rather than from memory -- both values had drifted:
#
#   recap-manager and account-manager moved to the self-building pattern on
#   main. Left at $true they still produced working images, but Maven ran twice
#   -- once on the host for a jar the Dockerfile then ignored, and once inside
#   the build stage.
#
#   character-manager was at $false and has always needed a jar. It only ever
#   worked because target/ happened to be left behind by an earlier build, and
#   target/ is gitignored, so git showed nothing and the mistake survived every
#   run that followed one. On a clean checkout it fails at
#   "COPY target/*.jar": lstat /target: no such file or directory.
$Services = @(
    @{ Name = 'storycontent-manager'; Path = 'microservices\storycontent-manager';      NeedsJar = $true  },
    @{ Name = 'recap-manager';        Path = 'microservices\recapManager';              NeedsJar = $false },
    @{ Name = 'account-manager';      Path = 'microservices\accountManager';            NeedsJar = $false },
    @{ Name = 'character-manager';    Path = 'microservices\character-manager-service'; NeedsJar = $true  },
    @{ Name = 'scene-manager';        Path = 'microservices\Scenes\scene-manager';      NeedsJar = $false },
    @{ Name = 'scene-indexer';        Path = 'microservices\Scenes\scene-indexer';      NeedsJar = $false },
    # Directory name is camelCase where everything around it is not. That is
    # what the service ships as on main, and renaming a classmate's directory
    # to make a table tidier is not worth the merge conflict.
    @{ Name = 'storypath-manager';    Path = 'microservices\storyPathManager';         NeedsJar = $false },
    # ImageName differs from Name here, and only here. The group's CI publishes
    # this service as "tts-manager" -- .github/workflows/tts-manager.yml passes
    # service-name: tts-manager to the shared publisher -- while the Deployment,
    # the Service and this directory all call it text-to-speech-manager.
    # Renaming either side is somebody else's call, so the table carries the
    # difference rather than hiding it: the manifest names the image CI actually
    # publishes, and everything else keeps the longer name.
    @{ Name = 'text-to-speech-manager'; ImageName = 'tts-manager'; Path = 'microservices\textToSpeechManager'; NeedsJar = $false },
    # Not a service of ours: MinIO, the object store TextToSpeechManager writes
    # audio into. It is built rather than pulled because "minio/minio" refuses
    # anonymous pulls from Docker Hub, which is presumably why the service ships
    # this Dockerfile in the first place. It compiles MinIO from the tagged
    # source release, so the first build takes minutes; after that it is cached.
    @{ Name = 'tts-audio-store';      Path = 'microservices\textToSpeechManager\tools\local\minio'; NeedsJar = $false },
    # Not a service of ours either: Keycloak, with its build-time configuration
    # baked in. The Dockerfile lives under kubernetes/ rather than in
    # microservices/ because it configures a product the group runs, it does
    # not build code the group wrote. The first build runs Keycloak's own
    # augmentation step and takes minutes; after that it is cached.
    @{ Name = 'keycloak';             Path = 'kubernetes\keycloak';                     NeedsJar = $false },
    # The browser's entry point. Not under microservices/ because it is not one:
    # it is the page the system is used through. Its Dockerfile runs npm ci and
    # the Vite build itself, so nothing has to be built on the host first.
    #
    # The group publishes no image for it, so the registry lookup finds nothing
    # and the plan falls back to building it here. That is the intended path
    # rather than a failure, and it is why a fresh checkout still ends up with a
    # working frontend.
    @{ Name = 'frontend';             Path = 'choose-your-fate-frontend';               NeedsJar = $false }
)

function Get-ImageReference {
    <#
        Reads the image reference straight out of the service's deployment.yaml,
        so that what gets built is by construction what the cluster will run.
        Keeping the tag in a variable here instead would be a second place to
        edit, and the two would eventually disagree.
    #>
    param([hashtable]$Service)

    $name = $Service.Name
    $imageName = if ($Service.ImageName) { $Service.ImageName } else { $name }

    $manifest = Join-Path $KubernetesDir "$name\deployment.yaml"
    if (-not (Test-Path -LiteralPath $manifest)) {
        throw "No deployment.yaml for $name at $manifest"
    }
    $content = Get-Content -LiteralPath $manifest -Raw
    # Anchored on the image name, so the busybox initContainer image is not
    # mistaken for the application image.
    $pattern = 'image:\s*(\S+/' + [regex]::Escape($imageName) + ':\S+)'
    $match = [regex]::Match($content, $pattern)
    if (-not $match.Success) {
        throw "Could not find an image reference for $imageName in $manifest"
    }
    return $match.Groups[1].Value
}

function Split-ImageReference {
    <#
        Splits "host/path/name:tag" into its repository and its tag.

        Not a plain split on ":" -- a registry host may carry a port, and
        "localhost:5000/foo" would lose its host that way. The last colon only
        introduces a tag when it comes after the last slash.
    #>
    param([string]$Image)

    $slash = $Image.LastIndexOf('/')
    $colon = $Image.LastIndexOf(':')
    if ($colon -gt $slash) {
        return @{ Repository = $Image.Substring(0, $colon); Tag = $Image.Substring($colon + 1) }
    }
    return @{ Repository = $Image; Tag = 'latest' }
}

function Resolve-RegistryDigest {
    <#
        Asks GHCR what a tag points at right now and returns a digest reference
        -- repository@sha256:... -- or $null when there is nothing there, no
        network, or no credential. The three are deliberately not told apart:
        every one of them means the same thing to the caller, which is that this
        image cannot come from the registry on this run.

        Why a digest and not the tag. A tag moves. :main is rewritten whenever
        somebody merges, and the group's shared publisher also writes a version
        tag that it bumps itself. A manifest naming a tag therefore describes a
        different image on different days, which is the one thing you cannot
        afford to discover during a demo. A digest is the only name in Docker
        that means the same bytes every time.

        Why buildx imagetools and not docker pull. A pull would give the digest
        too, but it would also put the image into Docker Desktop's store -- and
        its Kubernetes shares that store. The kubelet would then find the image
        "already present on machine" and never contact GHCR, so the pull this
        mode exists to perform would silently not happen. imagetools asks the
        registry and downloads nothing.
    #>
    param([string]$Repository, [string]$Tag)

    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $digest = & docker buildx imagetools inspect "$($Repository):$Tag" --format '{{.Manifest.Digest}}' 2>$null
        if ($LASTEXITCODE -ne 0) { return $null }
        $digest = ($digest | Out-String).Trim()
        if ($digest -notmatch '^sha256:[0-9a-f]{64}$') { return $null }
        return "$Repository@$digest"
    } finally {
        $ErrorActionPreference = $previous
    }
}

function New-RenderedManifests {
    <#
        Copies kubernetes/ to a temporary directory and rewrites the image
        references in it, returning the directory to apply from.

        The manifests on disk are left alone on purpose. They are the committed
        description of the system and they name a tag, which is the right thing
        for a human to read and for set-registry.ps1 to rewrite. A digest
        belongs to one deploy, not to the repository, and writing one back into
        a tracked file would leave the working tree dirty after every run from
        the registry.

        kubectl apply -R only reads .yaml, .yml and .json, so the Dockerfile and
        the scripts that get copied along are ignored, exactly as they are when
        applying from kubernetes/ itself.
    #>
    param([hashtable]$Substitutions)

    $directory = Join-Path ([System.IO.Path]::GetTempPath()) ('cyf-deploy-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
    Copy-Item -LiteralPath $KubernetesDir -Destination $directory -Recurse

    foreach ($file in Get-ChildItem -LiteralPath $directory -Recurse -File -Include '*.yaml', '*.yml') {
        $text = Get-Content -LiteralPath $file.FullName -Raw
        $changed = $false
        foreach ($from in $Substitutions.Keys) {
            if ($text.Contains($from)) {
                $text = $text.Replace($from, $Substitutions[$from])
                $changed = $true
            }
        }
        if ($changed) {
            Set-Content -LiteralPath $file.FullName -Value $text -NoNewline -Encoding utf8
        }
    }
    return $directory
}

# ---------------------------------------------------------------------------
# Preflight
# ---------------------------------------------------------------------------
Write-Step 'Checking prerequisites'

if (-not (Invoke-Quietly { docker version --format '{{.Server.Version}}' })) {
    throw 'Docker Desktop is not running. Start it, wait for the whale to settle, then run this again.'
}

if (-not (Invoke-Quietly { kubectl get namespace $Namespace })) {
    throw "The namespace '$Namespace' does not exist. Run .\kubernetes\scripts\setup.ps1 first."
}

# The manifests reference secrets by name. Without them the pods stop at
# CreateContainerConfigError.
$requiredSecrets = @(
    'rabbitmq-credentials',
    'story-content-vault-credentials',
    'recap-vault-credentials',
    'character-vault-credentials',
    'scene-read-model-credentials',
    'jwt-public-key',
    'choose-your-fate-tls'
)
$missingSecrets = @()
foreach ($secret in $requiredSecrets) {
    if (-not (Test-KubeObject 'secret' $secret)) { $missingSecrets += $secret }
}
if ($missingSecrets.Count -gt 0) {
    throw "Missing secrets: $($missingSecrets -join ', '). Run .\kubernetes\scripts\setup.ps1 first."
}
Write-Ok 'docker, namespace and secrets are in place'
Write-Ok "images: $Images (from $imagesSource)"


# ---------------------------------------------------------------------------
# Build
# ---------------------------------------------------------------------------
$toBuild = $Services
if ($Only) {
    $toBuild = $Services | Where-Object { $Only -contains $_.Name }
    $unknown = $Only | Where-Object { ($Services.Name) -notcontains $_ }
    if ($unknown) { throw "Unknown service(s): $($unknown -join ', ')" }
}

# ---------------------------------------------------------------------------
# Where each image comes from
# ---------------------------------------------------------------------------
# Decided here, once, before anything is built or applied -- because Kubernetes
# will not decide it later. See the WHY A SWITCH AND NOT A FALLBACK note at the
# top of this file.
$plan = @()
foreach ($service in $toBuild) {
    $manifestImage = Get-ImageReference $service
    $entry = @{
        Service       = $service
        ManifestImage = $manifestImage
        Source        = 'local'
        Image         = $manifestImage
    }

    if ($Images -ne 'Local') {
        $parts = Split-ImageReference $manifestImage
        $resolved = Resolve-RegistryDigest -Repository $parts.Repository -Tag $RegistryTag
        if ($resolved) {
            $entry.Source = 'registry'
            $entry.Image = $resolved
        }
    }
    $plan += $entry
}

if ($Images -ne 'Local') {
    Write-Step "Resolving images from the registry (:$RegistryTag)"
    foreach ($entry in $plan) {
        if ($entry.Source -eq 'registry') {
            $digest = ($entry.Image -split '@')[1]
            Write-Ok "$($entry.Service.Name) <- $($digest.Substring(0, 19))..."
        } else {
            Write-Note "$($entry.Service.Name): nothing published, building locally"
        }
    }
}

# -Images Registry is a promise that nothing gets built. If some service has no
# image to pull, quietly building it would break that promise without saying so,
# so this stops and names them instead.
if ($Images -eq 'Registry') {
    $unavailable = @($plan | Where-Object { $_.Source -ne 'registry' } | ForEach-Object { $_.Service.Name })
    if ($unavailable.Count -gt 0) {
        throw "-Images Registry, but nothing is published at :$RegistryTag for: $($unavailable -join ', '). Use -Images Auto to build those locally and pull the rest."
    }
}

$toBuildLocally = @($plan | Where-Object { $_.Source -eq 'local' })

if ($Push -and $toBuildLocally.Count -eq 0) {
    Write-Note '-Push has nothing to do: every image is coming from the registry.'
}

if (-not $SkipBuild -and $toBuildLocally.Count -gt 0) {
    Write-Step 'Building images'

    $needsMaven = @($toBuildLocally.Service | Where-Object { $_.NeedsJar })
    if ($needsMaven.Count -gt 0) {
        # Maven runs in a container, so the only tool this script needs is
        # Docker. The named volume keeps the dependency cache between runs.
        Invoke-Quietly { docker volume create $MavenCache } | Out-Null
        Write-Note 'The first run fills the Maven cache and can take ten minutes or more.'
        Write-Note 'Maven and docker build are quiet here, so a long pause is normal, not a hang.'
    }

    foreach ($entry in $toBuildLocally) {
        $service = $entry.Service
        $serviceDir = Join-Path $RepoRoot $service.Path
        if (-not (Test-Path -LiteralPath $serviceDir)) {
            throw "$($service.Name): $serviceDir does not exist"
        }
        $image = $entry.Image

        if ($service.NeedsJar) {
            Write-Host "    [maven] $($service.Name)"
            # "clean package", never bare "package". target/ is in .gitignore, so
            # it survives a branch switch and git shows nothing. Without clean,
            # Maven packages whatever is already in target/classes alongside the
            # current sources, and the jar holds two branches at once.
            #
            # It surfaces at runtime as a NoClassDefFoundError for a class whose
            # source file is not in the checkout. That happened here.
            $mavenArgs = @(
                'run', '--rm',
                '-v', "$($serviceDir):/workspace",
                '-v', "$($MavenCache):/root/.m2",
                '-w', '/workspace',
                $MavenImage,
                'mvn', '-B', '-q', 'clean', 'package', '-DskipTests'
            )
            & docker @mavenArgs
            if ($LASTEXITCODE -ne 0) { throw "$($service.Name): maven package failed" }
        }

        Write-Host "    [image] $image"
        & docker build -q -t $image $serviceDir | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "$($service.Name): docker build failed" }
        Write-Ok $image

        if ($Push) {
            if ($image -like 'registry.invalid/*') {
                throw 'The manifests still use the registry.invalid placeholder. Run .\kubernetes\scripts\set-registry.ps1 ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2 first.'
            }
            & docker push $image
            if ($LASTEXITCODE -ne 0) { throw "$($service.Name): docker push failed. Are you logged in? (docker login)" }
            Write-Ok "pushed $image"
        }
    }
} elseif ($SkipBuild) {
    Write-Step 'Skipping the build (-SkipBuild)'
} else {
    Write-Step 'Nothing to build: every image is coming from the registry'
}

# ---------------------------------------------------------------------------
# Deploy
# ---------------------------------------------------------------------------
Write-Step 'Applying the manifests'

$substitutions = @{}
foreach ($entry in $plan) {
    if ($entry.Source -eq 'registry') { $substitutions[$entry.ManifestImage] = $entry.Image }
}

$rendered = $null
if ($substitutions.Count -gt 0) {
    $rendered = New-RenderedManifests $substitutions
    Write-Host "    kubectl apply -R -f <rendered copy of kubernetes/, $($substitutions.Count) image(s) pinned to a digest>" -ForegroundColor DarkGray
} else {
    Write-Host "    kubectl apply -R -f kubernetes" -ForegroundColor DarkGray
}

try {
    if ($rendered) {
        kubectl apply -R -f $rendered
    } else {
        Push-Location $RepoRoot
        try { kubectl apply -R -f kubernetes } finally { Pop-Location }
    }
    if ($LASTEXITCODE -ne 0) { throw 'kubectl apply failed' }
} finally {
    if ($rendered) { Remove-Item -LiteralPath $rendered -Recurse -Force -ErrorAction SilentlyContinue }
}

# Rebuilt images keep the same tag, so apply sees an unchanged Deployment and
# creates no new pod: the old one keeps running the old code and the deploy
# silently does nothing. A rollout restart is what makes the new image take
# effect.
#
# A unique tag per build is what a real pipeline does, and what this should move
# to once CI pushes images.
# Only the locally built ones. An image that came from the registry is named by
# its digest, so if it changed the Deployment changed and apply has already
# rolled it; if it did not change, there is nothing to restart and a restart
# would only throw away a running pod.
if (-not $SkipBuild -and $toBuildLocally.Count -gt 0) {
    Write-Step 'Restarting the deployments whose images were rebuilt'
    foreach ($entry in $toBuildLocally) {
        kubectl rollout restart "deployment/$($entry.Service.Name)" -n $Namespace | Out-Null
        if ($LASTEXITCODE -ne 0) { Write-Note "could not restart $($entry.Service.Name)" }
    }
    Write-Ok "$($toBuildLocally.Count) deployment(s) restarted"
}

# ---------------------------------------------------------------------------
# Wait
# ---------------------------------------------------------------------------
# Databases and the broker first, then the services. Not because the order is
# required -- the initContainers handle that -- but so the output reads as
# progress rather than a list of things that are not ready.
Write-Step 'Waiting for rollouts'

# keycloak counts as infrastructure here: nothing authenticates until it
# answers, so waiting for it after the services would report success on a
# cluster where every /admin request is still 401.
#
# gateway comes last because it fronts the others. It is stock nginx with a
# ConfigMap, so it is not in the build table above -- there is no image to
# make -- but it still has to be up before verify.ps1 tests the admin route.
$infrastructure = @('rabbitmq', 'story-content-vault', 'recap-vault', 'character-vault', 'storypath-vault', 'scene-read-model', 'keycloak')
$applications   = @('storycontent-manager', 'recap-manager', 'account-manager', 'character-manager', 'scene-manager', 'scene-indexer', 'storypath-manager', 'gateway', 'frontend')
$failed = @()

foreach ($deployment in ($infrastructure + $applications)) {
    Write-Host "    waiting for $deployment..."
    kubectl rollout status "deployment/$deployment" -n $Namespace --timeout=300s
    if ($LASTEXITCODE -ne 0) {
        $failed += $deployment
        Write-Note "$deployment did not finish rolling out"
    }
}

Write-Host ''
if ($failed.Count -eq 0) {
    Write-Host 'Everything is up.' -ForegroundColor Green
} else {
    Write-Host "These did not come up: $($failed -join ', ')" -ForegroundColor Yellow
    Write-Host "Look at:  kubectl -n $Namespace describe pod -l app.kubernetes.io/name=$($failed[0])" -ForegroundColor Yellow
}

Write-Host ''
Write-Host 'The front door is on http://localhost/ (and https://localhost/ with a self-signed certificate).' -ForegroundColor Cyan
Write-Host 'Sign in at  http://localhost/oauth2/authorization/keycloak  -- it lands on a 404 because no frontend is deployed, but the session cookie is set and /admin works from there.' -ForegroundColor Cyan
Write-Host 'Check it with:  .\kubernetes\scripts\verify.ps1' -ForegroundColor Cyan

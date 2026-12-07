<#
.SYNOPSIS
    Point every image reference at a real registry.

.DESCRIPTION
    The manifests ship with registry.invalid as the registry. .invalid is
    reserved by RFC 2606 and can never resolve, so a missing image fails loudly
    instead of being pulled from whichever stranger owns that name on Docker Hub.
    A friendlier-looking placeholder would be squattable.

    This rewrites the registry in every deployment.yaml. deploy.ps1 reads its
    build and push tags from there, so changing it here changes it everywhere.

    The group settled this on 6 December: images go to GHCR, under the
    repository's own namespace. The CI workflows added in PR #34 publish
    ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2/<service>, which is the name
    these manifests get when that namespace is passed here.

    Pointing at a registry does not by itself make the cluster pull from it.
    deploy.ps1 still builds locally and imagePullPolicy is IfNotPresent, so a
    locally built image of the same name wins. That is deliberate: the cluster
    has to come up without a network and without anyone having pushed.

.PARAMETER Registry
    The registry namespace, for example
    ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2. Pass registry.invalid to go
    back to the placeholder.

.EXAMPLE
    .\kubernetes\scripts\set-registry.ps1 ghcr.io/grupp2b-spam/rpg_choose_your_fate_sem2

.EXAMPLE
    .\kubernetes\scripts\set-registry.ps1 -Registry registry.invalid
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$Registry
)

$ErrorActionPreference = 'Stop'

$KubernetesDir = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
# Every image this repository builds. Three of these have no CI workflow yet
# (recap-manager, text-to-speech-manager, tts-audio-store) and keycloak is a
# custom build of the official image; they still belong in the same namespace,
# built locally with deploy.ps1 -Push until a workflow covers them.
$Services = @(
    'storycontent-manager',
    'recap-manager',
    'account-manager',
    'character-manager',
    'scene-manager',
    'scene-indexer',
    'text-to-speech-manager',
    'tts-audio-store',
    'keycloak'
)

$Registry = $Registry.TrimEnd('/')
if ($Registry -notmatch '^[a-z0-9][a-z0-9._/-]*$') {
    throw "'$Registry' does not look like a registry namespace. Docker requires lowercase letters, digits, dots, dashes, underscores and slashes."
}

$changed = 0
foreach ($service in $Services) {
    $manifest = Join-Path $KubernetesDir "$service\deployment.yaml"
    if (-not (Test-Path -LiteralPath $manifest)) {
        Write-Host "    [skip] no deployment.yaml for $service" -ForegroundColor DarkGray
        continue
    }

    $content = Get-Content -LiteralPath $manifest -Raw
    # Anchored on the service name, so the busybox initContainer image is left
    # alone.
    $pattern = '(image:\s*)\S+/(' + [regex]::Escape($service) + ':\S+)'
    $updated = [regex]::Replace($content, $pattern, ('${1}' + $Registry + '/${2}'))

    if ($updated -eq $content) {
        Write-Host "    [same] $service" -ForegroundColor DarkGray
        continue
    }

    # Written without a BOM. kubectl copes either way, but a BOM shows up as a
    # mystery character in every later diff.
    [System.IO.File]::WriteAllText($manifest, $updated, (New-Object System.Text.UTF8Encoding $false))
    $match = [regex]::Match($updated, 'image:\s*(\S+/' + [regex]::Escape($service) + ':\S+)')
    Write-Host "    [set]  $($match.Groups[1].Value)" -ForegroundColor Green
    $changed++
}

Write-Host ''
Write-Host "$changed manifest(s) updated." -ForegroundColor Green
if ($Registry -ne 'registry.invalid') {
    if ($Registry -like 'ghcr.io/*') {
        Write-Host 'The manifests now name GHCR images. Nothing pulls from there yet:' -ForegroundColor Cyan
        Write-Host 'deploy.ps1 builds locally and imagePullPolicy is IfNotPresent, so the' -ForegroundColor Cyan
        Write-Host 'local build keeps winning. To pull from GHCR instead, the packages have' -ForegroundColor Cyan
        Write-Host 'to be public, or the cluster needs a pull secret (one line each):' -ForegroundColor Cyan
        Write-Host ''
        Write-Host '  kubectl -n choose-your-fate create secret docker-registry ghcr-pull --docker-server=ghcr.io --docker-username=<github-user> --docker-password=<PAT with read:packages>' -ForegroundColor Cyan
        Write-Host '  kubectl -n choose-your-fate patch serviceaccount default -p ''{"imagePullSecrets":[{"name":"ghcr-pull"}]}''' -ForegroundColor Cyan
        Write-Host ''
        Write-Host 'Patching the ServiceAccount rather than every Deployment keeps the nine' -ForegroundColor Cyan
        Write-Host 'manifests free of registry credentials.' -ForegroundColor Cyan
        Write-Host ''
        Write-Host 'To push from here instead:  docker login ghcr.io, then  .\kubernetes\scripts\deploy.ps1 -Push' -ForegroundColor Cyan
    } else {
        Write-Host 'Next:  docker login, then  .\kubernetes\scripts\deploy.ps1 -Push' -ForegroundColor Cyan
    }
}
Write-Host 'Remember to commit the change, so everyone builds and pulls the same images.' -ForegroundColor Cyan

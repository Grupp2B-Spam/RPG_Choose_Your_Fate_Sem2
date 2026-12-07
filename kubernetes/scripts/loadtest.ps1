<#
.SYNOPSIS
    Drive load through the gateway and watch KEDA scale a service.

.DESCRIPTION
    Runs the k6 load test in a container -- k6 does not have to be installed --
    and prints the replica count every few seconds while it runs, so the
    scaling can be watched rather than inferred afterwards.

    Nothing here changes the cluster. It sends HTTP requests to paths that do
    not exist, so no data is written and no database is touched.

.PARAMETER Service
    Which service to load: scene-manager or character-manager.

.PARAMETER Rate
    Requests per second. Keep this under the gateway's public limit of 50, or
    the surplus comes back as 503 from nginx and never reaches the service.

.PARAMETER Duration
    How long to sustain the load. The autoscaler reads a one minute rate, so
    anything under about 90 seconds mostly measures the ramp-up.

.EXAMPLE
    .\kubernetes\scripts\loadtest.ps1
    .\kubernetes\scripts\loadtest.ps1 -Service character-manager -Rate 30
#>
[CmdletBinding()]
param(
    [ValidateSet('scene-manager', 'character-manager')]
    [string]$Service = 'scene-manager',
    [ValidateRange(1, 200)]
    [int]$Rate = 45,
    [string]$Duration = '3m'
)

$ErrorActionPreference = 'Stop'

$Namespace = 'choose-your-fate'
$K6Image   = 'grafana/k6:1.8.3'
$RepoRoot  = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$Script    = Join-Path $RepoRoot 'k6\tests\load-tests\gateway-scaling-load-test.js'

$paths = @{
    'scene-manager'     = '/scenes/load-test'
    'character-manager' = '/choose-your-fate/items'
}

function Write-Step { param([string]$Text) Write-Host ''; Write-Host "==> $Text" -ForegroundColor Cyan }
function Write-Note { param([string]$Text) Write-Host "    [note] $Text" -ForegroundColor Yellow }

if (-not (Test-Path -LiteralPath $Script)) {
    throw "the k6 script is missing: $Script"
}

Write-Step "Loading $Service at $Rate requests/second for $Duration"

if ($Rate -gt 45) {
    Write-Note "The public route group allows 50 requests/second per client IP."
    Write-Note "Above that the gateway answers 503 and the test measures nothing useful."
}

# Before: what the autoscaler currently sees.
Write-Host ''
kubectl get scaledobject $Service --namespace $Namespace
kubectl get hpa "keda-hpa-$Service" --namespace $Namespace

# k6 runs in a container and reaches the gateway through host.docker.internal,
# which is how a container addresses the machine it is running on. The gateway
# itself is a LoadBalancer bound to localhost, so there is no port number.
$k6Args = @(
    'run', '--rm', '-i',
    '-e', "BASE_URL=http://host.docker.internal",
    '-e', "TARGET_PATH=$($paths[$Service])",
    '-e', "RATE=$Rate",
    '-e', "DURATION=$Duration",
    $K6Image,
    # --quiet drops the per-second progress bar. The replica counts printed by
    # this script are the interesting output; k6's own summary still comes out
    # at the end.
    'run', '--quiet', '-'
)

Write-Host ''
Write-Host "    starting k6 (replica counts are printed below as it runs)" -ForegroundColor DarkGray
Write-Host ''

# Start k6 in the background so this script can poll the replica count while
# the load is running. Reading the file into docker's stdin is what "run -"
# expects.
$k6Job = Start-Job -ScriptBlock {
    param($k6Args, $script)
    Get-Content -LiteralPath $script -Raw | & docker @k6Args 2>&1
} -ArgumentList $k6Args, $Script

$started = Get-Date
$lastLine = ''
while ($k6Job.State -eq 'Running') {
    Start-Sleep -Seconds 5
    $replicas = kubectl get deployment $Service --namespace $Namespace -o jsonpath='{.status.readyReplicas}' 2>$null
    if (-not $replicas) { $replicas = 0 }
    $desired = kubectl get hpa "keda-hpa-$Service" --namespace $Namespace -o jsonpath='{.status.desiredReplicas}' 2>$null
    $elapsed = [int]((Get-Date) - $started).TotalSeconds
    $line = "    {0,4}s   ready {1}   desired {2}" -f $elapsed, $replicas, $desired
    if ($line -ne $lastLine) {
        Write-Host $line -ForegroundColor Green
        $lastLine = $line
    }
}

Write-Host ''
Receive-Job $k6Job | ForEach-Object { $_ }
Remove-Job $k6Job

Write-Step 'After the run'
kubectl get hpa "keda-hpa-$Service" --namespace $Namespace
Write-Host ''
Write-Host "    Scale-down takes about a minute once the load stops." -ForegroundColor DarkGray
Write-Host "    Watch it with:  kubectl get deployment $Service -n $Namespace -w" -ForegroundColor DarkGray

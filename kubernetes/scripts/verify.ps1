<#
.SYNOPSIS
    Check that the system works, not just that the pods are green.

.DESCRIPTION
    Green pods prove that processes started. They do not prove that a request
    reaches a service through the gateway, that the broker has the topology the
    design assumes, or that readiness means anything.

        1  Gateway routing      a request through the ingress reaches a service
        2  Route groups         the admin group is a separate policy, not a
                                separate gateway
        3  Queue topology       what the broker actually has, against what the
                                contract says it should have
        4  Readiness is real    take RabbitMQ away and watch readiness fall
                                while liveness holds
        5  Autoscaling wiring   the chain from the gateway's counter through
                                Prometheus to KEDA actually carries a number

    Check 4 stops the broker for about a minute and then puts it back. It is the
    only one that proves the probes are wired to anything, which is why it is on
    by default. Use -SkipDisruptive to leave the broker alone.

    Check 5 does not generate load -- it checks that every link in the chain is
    connected and carrying a value, which is where autoscaling fails silently.
    To watch it actually scale, use loadtest.ps1.

.PARAMETER SkipDisruptive
    Skip check 4, which scales RabbitMQ to zero and back.

.EXAMPLE
    .\kubernetes\scripts\verify.ps1
#>
[CmdletBinding()]
param(
    [switch]$SkipDisruptive
)

$ErrorActionPreference = 'Continue'

$Namespace = 'choose-your-fate'
$Gateway   = 'http://localhost'

$script:Passed = 0
$script:Failed = 0

function Write-Check { param([string]$Text) Write-Host ''; Write-Host "--- $Text" -ForegroundColor Cyan }
function Write-Pass  { param([string]$Text) Write-Host "    PASS  $Text" -ForegroundColor Green; $script:Passed++ }
function Write-Fail  { param([string]$Text) Write-Host "    FAIL  $Text" -ForegroundColor Red;   $script:Failed++ }
function Write-Info  { param([string]$Text) Write-Host "          $Text" -ForegroundColor DarkGray }
function Write-Flag  { param([string]$Text) Write-Host "    NOTE  $Text" -ForegroundColor Yellow }

function Invoke-Http {
    <#
        Invoke-WebRequest throws on any non-2xx status, which makes a 404 and a
        connection refusal look the same to the caller. One is a service
        answering, the other is nothing answering. This flattens both into an
        object so the checks can tell them apart.
    #>
    param(
        [string]$Uri,
        [string]$Method = 'GET',
        [hashtable]$Headers = @{}
    )
    try {
        $response = Invoke-WebRequest -Uri $Uri -Method $Method -Headers $Headers -UseBasicParsing -TimeoutSec 20
        return [pscustomobject]@{
            Reached    = $true
            StatusCode = [int]$response.StatusCode
            Body       = $response.Content
            Server     = $response.Headers['Server']
        }
    } catch [System.Net.WebException] {
        $webResponse = $_.Exception.Response
        if ($webResponse) {
            $reader = New-Object System.IO.StreamReader($webResponse.GetResponseStream())
            $body = $reader.ReadToEnd()
            $reader.Close()
            return [pscustomobject]@{
                Reached    = $true
                StatusCode = [int]$webResponse.StatusCode
                Body       = $body
                Server     = $webResponse.Headers['Server']
            }
        }
        return [pscustomobject]@{ Reached = $false; StatusCode = 0; Body = $_.Exception.Message; Server = $null }
    } catch {
        return [pscustomobject]@{ Reached = $false; StatusCode = 0; Body = $_.Exception.Message; Server = $null }
    }
}

function Invoke-InBroker {
    param([string[]]$Arguments)
    $pod = kubectl get pod -n $Namespace -l app.kubernetes.io/name=rabbitmq -o jsonpath='{.items[0].metadata.name}'
    if (-not $pod) { return $null }
    return (& kubectl exec -n $Namespace $pod -- @Arguments 2>$null)
}

Write-Host 'Verifying the Choose Your Fate cluster' -ForegroundColor White
Write-Host "Namespace: $Namespace   Gateway: $Gateway"

# ===========================================================================
# 0. What is actually running
# ===========================================================================
Write-Check '0. Pods'
$notReady = kubectl get pods -n $Namespace --no-headers 2>$null |
    Where-Object { $_ -notmatch '\s+([0-9]+)/\1\s+Running' }
if ($notReady) {
    Write-Flag 'Not every pod is ready. The checks below may fail for that reason rather than their own.'
    $notReady | ForEach-Object { Write-Info $_.Trim() }
} else {
    Write-Pass 'every pod is Running and ready'
}

# ===========================================================================
# 1. A request through the gateway reaches a service
# ===========================================================================
# This used to POST /admin/v1/test-events/scene-content, a stub on the skeleton
# that published a message and answered 202. The merge on 1 December replaced the
# skeleton with the real implementation, and the stub went with it -- so the check
# started failing on a cluster that was working perfectly.
#
# The replacement asks for a scene that does not exist. A 404 is the pass, for the
# same reason as check 1b below: StoryContentManager is the only thing that can
# say a scene is missing, so a 404 in its own error format proves the request got
# all the way to it. nginx answers 404 too, with a different body, which is what
# the test distinguishes on.
#
# One consequence, and it is why check 3 reads the way it does: nothing publishes
# a message any more. Check 3 reports the topology rather than watching a message
# travel through it.
Write-Check '1. Gateway routing (ingress-nginx -> storycontent-manager)'
$adminProbe = Invoke-Http -Uri "$Gateway/admin/scenes/00000000-0000-0000-0000-000000000000" -Method GET

if (-not $adminProbe.Reached) {
    Write-Fail "nothing answered on $Gateway"
    Write-Info $adminProbe.Body
    Write-Info 'Is the ingress controller up?  kubectl -n ingress-nginx get svc'
} elseif ($adminProbe.StatusCode -eq 503) {
    Write-Fail '503 from the gateway: it routed, but no ready endpoint was behind the route'
    Write-Info 'kubectl -n choose-your-fate get endpoints storycontent-manager'
} elseif ($adminProbe.Body -match 'nginx') {
    Write-Fail 'nginx answered, so the request never reached StoryContentManager'
    Write-Info "body: $($adminProbe.Body)"
} elseif ($adminProbe.StatusCode -in 200, 400, 401, 403, 404) {
    Write-Pass "GET /admin/scenes/<unknown> -> $($adminProbe.StatusCode) from StoryContentManager, not from nginx"
    Write-Info "body: $($adminProbe.Body)"
    Write-Info 'This travelled localhost:80 -> ingress-nginx -> Service -> pod, so routing, the'
    Write-Info 'Service selector and the container port are all confirmed in one request.'
} else {
    Write-Fail "unexpected status $($adminProbe.StatusCode)"
    Write-Info "body: $($adminProbe.Body)"
}

# The query side, through the same gateway on a different prefix. A 404 here is a
# pass: scene-manager cannot say the scene does not exist unless the request got
# to it. A failure is nginx answering instead, so the body distinguishes them,
# not the status code.
Write-Check '1b. Gateway routing (ingress-nginx -> scene-manager)'
$scene = Invoke-Http -Uri "$Gateway/scenes/verification-probe"
if (-not $scene.Reached) {
    Write-Fail "nothing answered on $Gateway/scenes/..."
} elseif ($scene.Body -match 'nginx') {
    Write-Fail "nginx answered, not scene-manager -- the route is not matching (status $($scene.StatusCode))"
} else {
    Write-Pass "GET /scenes/verification-probe -> $($scene.StatusCode) from scene-manager, not from nginx"
    Write-Info 'A 404 is the expected answer: no such scene. The point is which process said it.'
}

# ===========================================================================
# 2. One gateway, three route groups
# ===========================================================================
Write-Check '2. Route groups'
# -o json and ConvertFrom-Json, not -o jsonpath. This expression needs embedded
# double quotes, and Windows PowerShell 5.1 eats those when building the command
# line for a native executable: the expression arrives malformed, matches nothing
# and returns empty, which reads like "there are no Ingress objects". The other
# jsonpath queries here have no embedded quotes.
$ingressJson = kubectl get ingress -n $Namespace -o json 2>$null | ConvertFrom-Json
$items = @()
if ($ingressJson -and $ingressJson.items) { $items = @($ingressJson.items) }

if ($items.Count -eq 0) {
    Write-Fail 'no Ingress objects found'
} else {
    $rows = foreach ($item in $items) {
        [pscustomobject]@{
            Name    = $item.metadata.name
            Limit   = $item.metadata.annotations.'nginx.ingress.kubernetes.io/limit-rps'
            Address = $item.status.loadBalancer.ingress[0].hostname
        }
    }
    $rows = @($rows)
    foreach ($row in $rows) {
        Write-Info "$($row.Name): limit-rps=$($row.Limit) address=$($row.Address)"
    }
    $addresses = @($rows | ForEach-Object { $_.Address } | Where-Object { $_ } | Sort-Object -Unique)
    $limits    = @($rows | ForEach-Object { $_.Limit } | Sort-Object -Unique)
    if ($rows.Count -ge 2 -and $addresses.Count -eq 1 -and $limits.Count -ge 2) {
        Write-Pass "$($rows.Count) route groups, all admitted at the same address ($($addresses[0])), with different limits"
        Write-Info 'Same controller, same address, different rate limits. That is the claim the'
        Write-Info 'design makes -- one gateway with route groups, not three gateways -- and this'
        Write-Info 'is what it looks like from outside.'
        Write-Info 'The auth group carries no limit on purpose: throttling the login route is a'
        Write-Info 'denial of service against your own users, and failed-password throttling is'
        Write-Info "Keycloak's own brute-force detection rather than nginx's counter."
    } else {
        Write-Fail "expected at least two Ingress objects sharing one address with different limits; found $($rows.Count) across $($addresses.Count) address(es) and $($limits.Count) distinct limit(s)"
    }
}

# ===========================================================================
# 3. Queue topology in the broker
# ===========================================================================
Write-Check '3. Queue topology in RabbitMQ'
$exchanges = Invoke-InBroker @('rabbitmqctl', '-q', 'list_exchanges', 'name')
$queues    = Invoke-InBroker @('rabbitmqctl', '-q', 'list_queues', 'name', 'messages')
$bindings  = Invoke-InBroker @('rabbitmqctl', '-q', 'list_bindings', 'source_name', 'routing_key', 'destination_name')

if (-not $exchanges) {
    Write-Fail 'could not reach the broker'
} else {
    $declared = @($exchanges | Where-Object { $_ -and $_ -notmatch '^amq\.' -and $_.Trim() -ne '' })
    Write-Info 'exchanges (excluding the amq.* defaults):'
    $declared | ForEach-Object { Write-Info "  $_" }
    Write-Info 'queues:'
    if ($queues) { $queues | ForEach-Object { Write-Info "  $_" } } else { Write-Info '  (none)' }
    Write-Info 'bindings:'
    if ($bindings) { $bindings | ForEach-Object { Write-Info "  $_" } } else { Write-Info '  (none)' }

    $hasStoryContent = [bool]($declared | Where-Object { $_ -match 'storycontent\.events' })
    $hasGameEvents   = [bool]($declared | Where-Object { $_ -match 'game\.events' })

    if ($hasStoryContent) {
        Write-Pass 'storycontent.events exists -- StoryContentManager declared its exchange on startup'
    } else {
        Write-Fail 'storycontent.events is missing'
    }

    # The exchange split is fixed. Until 1 December, StoryContentManager published
    # scene-content.updated to storycontent.events while scene-indexer consumed
    # scene.changed from game.events: neither side was broken on its own, neither
    # logged anything, and the queue simply never filled. main now has the indexer
    # bound to storycontent.events with the contract's routing key.
    #
    # What this checks is that it stays fixed, because the failure is silent. A
    # binding is the only evidence either way.
    $indexerBound = $bindings | Where-Object { $_ -match 'storycontent\.events' -and $_ -match 'scene-indexer' }
    if ($indexerBound) {
        Write-Pass 'scene-indexer is bound to storycontent.events -- the old exchange split is closed'
        Write-Info ($indexerBound -join '; ')
    } else {
        Write-Fail 'scene-indexer is not bound to storycontent.events'
        Write-Info 'This is the silent failure: the indexer runs, reports healthy, and never'
        Write-Info 'receives anything. Check RabbitConfig in scene-indexer against the contract.'
    }

    if ($hasGameEvents) {
        Write-Flag 'game.events still exists, and nothing is bound to it.'
        Write-Info 'It is a leftover from before the rename, not something in use. RabbitMQ keeps'
        Write-Info 'a durable exchange until it is deleted explicitly, so it survives a redeploy.'
        Write-Info 'Harmless, but it makes the topology read as though two schemes were live.'
        Write-Info 'rabbitmqctl has no delete_exchange; the management CLI in the image does:'
        Write-Info '  kubectl exec -n choose-your-fate deploy/rabbitmq -- rabbitmqadmin -u <user> -p <pass> delete exchange name=game.events'
    }

    $sceneQueue = $queues | Where-Object { $_ -match 'scene' }
    if ($sceneQueue) {
        Write-Info "scene queues and their depth: $($sceneQueue -join '; ')"
        Write-Info 'These sit at 0 unless something published while this ran. Depth is not the'
        Write-Info 'check here -- the binding above is.'
    }
}

# ===========================================================================
# 4. Readiness means something
# ===========================================================================
if ($SkipDisruptive) {
    Write-Check '4. Readiness (skipped)'
    Write-Info 'Run without -SkipDisruptive to actually test it.'
} else {
    Write-Check '4. Readiness falls when the broker goes away, and liveness does not'
    Write-Info 'Scaling RabbitMQ to zero. It goes back up at the end of this check.'

    $pod = kubectl get pod -n $Namespace -l app.kubernetes.io/name=storycontent-manager -o jsonpath='{.items[0].metadata.name}' 2>$null
    if (-not $pod) {
        Write-Fail 'no storycontent-manager pod to observe'
    } else {
        $restartsBefore = [int](kubectl get pod $pod -n $Namespace -o jsonpath='{.status.containerStatuses[0].restartCount}' 2>$null)
        Write-Info "watching pod $pod (restarts so far: $restartsBefore)"

        kubectl scale deployment/rabbitmq -n $Namespace --replicas=0 | Out-Null

        $wentNotReady = $false
        for ($i = 1; $i -le 30; $i++) {
            Start-Sleep -Seconds 2
            $ready = kubectl get pod $pod -n $Namespace -o jsonpath='{.status.containerStatuses[0].ready}' 2>$null
            if ($ready -eq 'false') { $wentNotReady = $true; break }
        }

        if ($wentNotReady) {
            Write-Pass "readiness went false after about $($i * 2)s without the broker"
            $endpoints = kubectl get endpoints storycontent-manager -n $Namespace -o jsonpath='{.subsets[*].addresses[*].ip}' 2>$null
            if (-not $endpoints) {
                Write-Pass 'the pod was removed from the Service endpoints, so it receives no traffic'
            } else {
                Write-Flag "the pod is still in the endpoints list ($endpoints) -- give it another moment"
            }
        } else {
            Write-Fail 'readiness never went false, so it is not reflecting the broker at all'
            Write-Info 'Check that MANAGEMENT_ENDPOINT_HEALTH_GROUP_READINESS_INCLUDE reached the app:'
            Write-Info "  kubectl -n $Namespace exec $pod -- wget -qO- localhost:8081/actuator/health/readiness"
        }

        $restartsDuring = [int](kubectl get pod $pod -n $Namespace -o jsonpath='{.status.containerStatuses[0].restartCount}' 2>$null)
        if ($restartsDuring -eq $restartsBefore) {
            Write-Pass "liveness held: still $restartsDuring restart(s), so the pod was not killed"
            Write-Info 'This is the distinction the conventions are built on. A dependency being'
            Write-Info 'down is a reason to stop sending the pod traffic, and not a reason to'
            Write-Info 'restart it -- restarting would not bring the broker back, and a restart'
            Write-Info 'loop would turn one outage into two.'
        } else {
            Write-Fail "the pod restarted ($restartsBefore -> $restartsDuring): the broker is in liveness, and it should not be"
        }

        Write-Info 'Putting RabbitMQ back...'
        kubectl scale deployment/rabbitmq -n $Namespace --replicas=1 | Out-Null
        kubectl rollout status deployment/rabbitmq -n $Namespace --timeout=180s | Out-Null

        $recovered = $false
        for ($i = 1; $i -le 45; $i++) {
            Start-Sleep -Seconds 2
            $ready = kubectl get pod $pod -n $Namespace -o jsonpath='{.status.containerStatuses[0].ready}' 2>$null
            if ($ready -eq 'true') { $recovered = $true; break }
        }
        if ($recovered) {
            Write-Pass 'readiness recovered on its own once the broker came back'
        } else {
            Write-Fail 'readiness did not recover. Look at the pod logs.'
        }
    }
}

# ===========================================================================
# 5. Autoscaling: is the chain connected?
# ===========================================================================
# Autoscaling fails quietly. Every link can be healthy on its own while the
# chain carries nothing: Prometheus scrapes successfully but the query matches
# no series, or KEDA reads a metric that is always zero. In every one of those
# cases the pods look fine, the ScaledObject says Ready, and the service simply
# never scales.
#
# So this walks the chain and insists on a number at the end of it:
#
#   gateway counter  ->  Prometheus  ->  KEDA  ->  HPA
#
# Checks 1 and 1b above have already put traffic through the gateway, which is
# what gives the query something to match.
Write-Check '5. Autoscaling wiring'

function Invoke-PromQuery {
    <#
        Reaches Prometheus through the API server's service proxy rather than a
        port-forward or a throwaway curl pod -- no extra process, no extra
        image, and it works the same from any machine with a kubeconfig.

        The query is URL-encoded, which also keeps its double quotes off the
        command line. Windows PowerShell eats embedded quotes when it builds a
        native command, and a PromQL query is almost entirely quotes.
    #>
    param([string]$Query)
    $encoded = [uri]::EscapeDataString($Query)
    $path = "/api/v1/namespaces/$Namespace/services/prometheus:9090/proxy/api/v1/query?query=$encoded"
    $raw = kubectl get --raw $path 2>$null
    if ($LASTEXITCODE -ne 0 -or -not $raw) { return $null }
    try { return ($raw | ConvertFrom-Json) } catch { return $null }
}

$scaledObjects = kubectl get scaledobject -n $Namespace -o json 2>$null | ConvertFrom-Json
if (-not $scaledObjects -or $scaledObjects.items.Count -eq 0) {
    Write-Fail 'no ScaledObjects found. KEDA may not be installed: setup.ps1 -WithKeda'
} else {
    # Retried rather than read once, and check 4 is the reason. That check takes
    # RabbitMQ down and brings it back, and a ScaledObject whose trigger is the
    # broker goes Ready=False while it is gone -- correctly. Asserting
    # immediately afterwards failed a cluster that was fine, which is the worst
    # kind of check: it trains you to ignore it.
    #
    # KEDA re-evaluates on the ScaledObject's own pollingInterval, so the wait is
    # a few of those at most.
    $deadline = (Get-Date).AddSeconds(90)
    do {
        $notReady = @()
        foreach ($so in $scaledObjects.items) {
            $ready = ($so.status.conditions | Where-Object { $_.type -eq 'Ready' }).status
            if ($ready -ne 'True') { $notReady += $so.metadata.name }
        }
        if ($notReady.Count -eq 0) { break }
        Write-Info "waiting for $($notReady -join ', ') to become Ready..."
        Start-Sleep -Seconds 10
        $scaledObjects = kubectl get scaledobject -n $Namespace -o json 2>$null | ConvertFrom-Json
    } while ((Get-Date) -lt $deadline)

    if ($notReady.Count -eq 0) {
        Write-Pass "$($scaledObjects.items.Count) ScaledObject(s), all Ready"
        foreach ($so in $scaledObjects.items) {
            Write-Info ("{0}: {1} to {2} replicas" -f $so.metadata.name, $so.spec.minReplicaCount, $so.spec.maxReplicaCount)
        }
    } else {
        Write-Fail "ScaledObject(s) not ready: $($notReady -join ', ')"
    }

    # The link that breaks silently. If the scrape config labels its targets
    # "namespace" or "service", Prometheus keeps the target's value and renames
    # the metric's own to exported_namespace -- and this query, which is the one
    # in the ScaledObject, matches nothing at all. No error, no warning, just an
    # autoscaler that reads zero for ever.
    $query = 'count(nginx_ingress_controller_requests{namespace="' + $Namespace + '",service="scene-manager"})'
    $result = Invoke-PromQuery $query
    if (-not $result) {
        Write-Fail 'Prometheus did not answer. Is the prometheus pod running?'
    } elseif ($result.status -ne 'success') {
        Write-Fail "Prometheus rejected the query: $($result.error)"
    } elseif (-not $result.data.result -or $result.data.result.Count -eq 0) {
        Write-Fail 'the gateway metric has no series matching the labels the ScaledObject queries on'
        Write-Info 'Most likely the scrape config overwrote the metric namespace/service labels.'
        Write-Info 'Check for exported_namespace with:'
        Write-Info '  kubectl -n choose-your-fate port-forward svc/prometheus 9090:9090'
        Write-Info '  then query  nginx_ingress_controller_requests  in the browser'
    } else {
        Write-Pass "Prometheus has the gateway's request counter, labelled as the ScaledObject expects"
        Write-Info "series matching namespace=$Namespace, service=scene-manager: $($result.data.result[0].value[1])"
    }

    # KEDA publishes what it read as an external metric, and the HPA shows it.
    # "<unknown>" here means KEDA has not managed to get a number yet, which is
    # what a wrong serverAddress or an unreachable Prometheus looks like.
    $hpas = kubectl get hpa -n $Namespace -o json 2>$null | ConvertFrom-Json
    $withValue = @($hpas.items | Where-Object { $_.status.currentMetrics })
    if ($withValue.Count -gt 0) {
        Write-Pass "KEDA is delivering a value to $($withValue.Count) of $($hpas.items.Count) HPA(s)"
        foreach ($h in $hpas.items) {
            $cur = $h.status.currentMetrics.external.current.averageValue
            if (-not $cur) { $cur = 'none yet' }
            Write-Info ("{0}: current {1}, replicas {2}" -f $h.metadata.name, $cur, $h.status.currentReplicas)
        }
        Write-Info 'A value of 0 is correct when nothing is sending traffic. What matters'
        Write-Info 'is that a number arrives at all -- that is the whole chain working.'
        Write-Info 'To watch it scale:  .\kubernetes\scripts\loadtest.ps1'
    } else {
        Write-Fail 'no HPA has a metric value yet. KEDA cannot read Prometheus.'
        Write-Info 'Look at:  kubectl -n keda logs deploy/keda-operator --tail=50'
    }
}

# ===========================================================================
# 6. Authentication and authorization, end to end
# ===========================================================================
# This check exists because of a gap the others left. Before Keycloak was
# deployed, /admin answered 401 to everything and this script still reported
# everything green: check 1 asks only "did the service answer, or did nginx?",
# and a 401 answers that perfectly well. The route was unusable and nothing
# said so.
#
# So this one asks the question that matters: can an administrator actually
# get in, and is anyone else actually kept out? Three requests, three
# different answers, and all three have to be right.
Write-Check '6. Authentication and authorization'

$realmUrl = "$Gateway/auth/realms/choose-your-fate"
$tokenUrl = "$realmUrl/protocol/openid-connect/token"
# The endpoint takes an integer id, and 1 is the first scene of the demo seed.
# A header-versioned API: without X-API-VERSION the service answers 400 before
# it looks at anything else.
$adminUrl = "$Gateway/admin/scenes/1"
$versionHeader = @{ 'X-API-VERSION' = '1' }

function Get-RealmToken {
    param([string]$Username, [string]$Password)
    try {
        $body = @{
            grant_type = 'password'
            client_id  = 'choose-your-fate-web'
            username   = $Username
            password   = $Password
        }
        $response = Invoke-RestMethod -Method Post -Uri $tokenUrl -Body $body -TimeoutSec 20 -ErrorAction Stop
        return $response.access_token
    } catch {
        return $null
    }
}

function Get-StatusCode {
    param([string]$Url, [hashtable]$Headers)
    try {
        $r = Invoke-WebRequest -Uri $Url -Headers $Headers -TimeoutSec 20 -UseBasicParsing -ErrorAction Stop
        return [int]$r.StatusCode
    } catch {
        if ($_.Exception.Response) { return [int]$_.Exception.Response.StatusCode }
        return 0
    }
}

$discovery = Get-StatusCode -Url "$realmUrl/.well-known/openid-configuration" -Headers @{}
if ($discovery -ne 200) {
    Write-Fail "Keycloak's discovery document is not reachable at $realmUrl (HTTP $discovery)"
    Write-Info 'Everything below depends on it, so the rest of this check is skipped.'
    Write-Info 'Look at:  kubectl -n choose-your-fate logs deploy/keycloak --tail=50'
} else {
    Write-Pass 'Keycloak answers through the gateway'

    # The issuer Keycloak advertises has to be character-for-character what the
    # services compare against. This is the single most common way the whole
    # thing fails, and the error it produces names neither value.
    $issuer = (Invoke-RestMethod -Uri "$realmUrl/.well-known/openid-configuration" -TimeoutSec 20).issuer
    # -o json and ConvertFrom-Json, for the same reason check 2 does it: a
    # jsonpath filter needs embedded double quotes, and Windows PowerShell 5.1
    # eats those when building the command line for a native executable. The
    # expression arrives malformed, matches nothing, and returns empty -- which
    # reads like "the service has no issuer configured" rather than like a
    # quoting bug. This script warned about it once already and I still walked
    # into it, so here it is a second time.
    $scDeploy = kubectl get deploy storycontent-manager -n $Namespace -o json 2>$null | ConvertFrom-Json
    $configured = $null
    if ($scDeploy) {
        $configured = ($scDeploy.spec.template.spec.containers[0].env |
            Where-Object { $_.name -eq 'KEYCLOAK_ISSUER_URI' } |
            Select-Object -First 1).value
    }
    if ($issuer -eq $configured) {
        Write-Pass "the issuer Keycloak mints matches what StoryContentManager expects"
        Write-Info "  $issuer"
    } else {
        Write-Fail 'issuer mismatch -- every request will fail to decode the JWT'
        Write-Info "  Keycloak mints : $issuer"
        Write-Info "  service expects: $configured"
    }

    $authorToken = Get-RealmToken -Username 'author' -Password 'author-local-only'
    $playerToken = Get-RealmToken -Username 'player' -Password 'player-local-only'

    if (-not $authorToken -or -not $playerToken) {
        Write-Fail 'could not get tokens for the seeded users'
        Write-Info 'The realm import may not have run. It only runs against an empty data'
        Write-Info 'directory -- see the README.'
    } else {
        Write-Pass 'the realm issues tokens for both seeded users'

        $anonymous = Get-StatusCode -Url $adminUrl -Headers $versionHeader
        $asPlayer  = Get-StatusCode -Url $adminUrl -Headers ($versionHeader + @{ Authorization = "Bearer $playerToken" })
        $asAuthor  = Get-StatusCode -Url $adminUrl -Headers ($versionHeader + @{ Authorization = "Bearer $authorToken" })

        Write-Info "no token -> $anonymous   player (USER) -> $asPlayer   author (ADMIN) -> $asAuthor"

        if ($anonymous -eq 401) {
            Write-Pass 'an unauthenticated request to /admin is refused (401)'
        } else {
            Write-Fail "/admin answered $anonymous without a token; expected 401"
        }

        if ($asPlayer -eq 403) {
            Write-Pass 'a valid token without the ADMIN role is refused (403)'
            Write-Info 'This is the one worth having. 401 only proves a lock exists; 403 proves'
            Write-Info 'the service reads the role inside the token and acts on it, which is'
            Write-Info 'what separates authorization from authentication.'
        } else {
            Write-Fail "/admin answered $asPlayer for a USER token; expected 403"
        }

        if ($asAuthor -eq 200) {
            Write-Pass 'an ADMIN token gets through and the service answers with content (200)'
        } else {
            Write-Fail "/admin answered $asAuthor for an ADMIN token; expected 200"
            if ($asAuthor -eq 500) {
                Write-Info 'A 500 here is usually the JWKS URL: the service fetches signing keys'
                Write-Info 'over the network, and that URL must resolve inside the cluster while'
                Write-Info 'the issuer above stays the outside address. They are not the same.'
            }
        }
    }
}

# ===========================================================================
Write-Host ''
Write-Host "$script:Passed passed, $script:Failed failed." -ForegroundColor White
if ($script:Failed -gt 0) { exit 1 }

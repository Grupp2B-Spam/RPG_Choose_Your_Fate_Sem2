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
        8  Log collection       Alloy is on every node and Loki has readable
                                lines from this cluster
        9  Grafana              both datasources answer, the dashboards are
                                provisioned, and the pod and queue metrics that
                                feed them are actually there
       10  StoryPathManager     it is running, refuses an anonymous caller, and
                                accepts the credential RecapManager sends

    Check 4 stops the broker for about a minute and then puts it back. It is the
    only one that proves the probes are wired to anything, which is why it is on
    by default. Use -SkipDisruptive to leave the broker alone.

    Check 5 does not generate load -- it checks that every link in the chain is
    connected and carrying a value, which is where autoscaling fails silently.
    To watch it actually scale, use loadtest.ps1.

.PARAMETER SkipDisruptive
    Skip check 4, which scales RabbitMQ to zero and back.

.PARAMETER Grafana
    Where Grafana is, for check 9. Defaults to http://localhost:3000, which is
    what monitoring/monitoring-compose.yml publishes. Pass another address if
    something else on the machine holds that port.

.EXAMPLE
    .\kubernetes\scripts\verify.ps1
#>
[CmdletBinding()]
param(
    [switch]$SkipDisruptive,
    [string]$Grafana = 'http://localhost:3000'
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
# This check used to read "nginx answered, so the request never reached
# StoryContentManager" as a failure, which was right while /admin went straight
# to the service. Since the BFF was deployed on 5 December it is wrong: /admin
# goes to the BFF first, the BFF is nginx, and an anonymous request is supposed
# to stop there. The old wording would have failed on a working cluster.
#
# So what this proves is now the first hop only -- localhost:80 reaches the
# ingress controller, which routes /admin to a ready BFF endpoint. Check 7
# proves the hops beyond it, by logging in and getting content back.
Write-Check '1. Gateway routing (ingress-nginx -> BFF)'
$adminProbe = Invoke-Http -Uri "$Gateway/admin/scenes/00000000-0000-0000-0000-000000000000" -Method GET

if (-not $adminProbe.Reached) {
    Write-Fail "nothing answered on $Gateway"
    Write-Info $adminProbe.Body
    Write-Info 'Is the ingress controller up?  kubectl -n ingress-nginx get svc'
} elseif ($adminProbe.StatusCode -eq 503) {
    Write-Fail '503: the ingress controller routed, but no ready endpoint was behind the route'
    Write-Info 'kubectl -n choose-your-fate get endpoints gateway'
} elseif ($adminProbe.StatusCode -eq 404) {
    Write-Fail '404: nothing is routed for /admin at all'
    Write-Info 'kubectl -n choose-your-fate get ingress choose-your-fate-admin'
} elseif ($adminProbe.StatusCode -eq 401) {
    Write-Pass 'GET /admin/... with no session -> 401 from the BFF'
    Write-Info 'This travelled localhost:80 -> ingress-nginx -> Service -> BFF pod, so routing,'
    Write-Info 'the Service selector and the container port are all confirmed in one request.'
    Write-Info 'The BFF asked AccountManager whether there was a session, was told no, and'
    Write-Info 'refused. Check 7 does the same thing with a session and expects content.'
} elseif ($adminProbe.StatusCode -eq 502) {
    Write-Fail '502: the BFF answered but could not reach AccountManager'
    Write-Info 'kubectl -n choose-your-fate logs deploy/gateway --tail=30'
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

    # StoryPathManager declares its own queue, its dead-letter companion and
    # this binding at startup, so the binding existing is also evidence that the
    # service got far enough to talk to the broker. Nothing in this repository
    # creates it.
    $storyPathBound = $bindings | Where-Object { $_ -match 'scenemanager\.events' -and $_ -match 'storypathmanager' }
    if ($storyPathBound) {
        Write-Pass 'storypathmanager.history is bound to scenemanager.events -- StoryPathManager is listening for choices'
        Write-Info ($storyPathBound -join '; ')
    } else {
        Write-Fail 'storypathmanager.history is not bound to scenemanager.events'
        Write-Info 'Either StoryPathManager is not running, or it never reached the broker.'
        Write-Info "  kubectl -n $Namespace logs deploy/storypath-manager"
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
#
# Deliberately the NodePort and not $Gateway. Since the BFF went in front of
# /admin on 5 December, a request through the front door has its Authorization
# header stripped and replaced with whatever the session exchange produced --
# that is the BFF's whole point. A bearer token sent to http://localhost/admin
# is therefore discarded and answered 401, and this check would fail on a
# perfectly healthy cluster.
#
# So this check reaches the service directly, which keeps it testing what it
# was written to test: that StoryContentManager itself validates a token and
# reads the role inside it. Check 7 covers the route through the BFF.
$adminUrl = 'http://localhost:30081/admin/scenes/1'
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
# 7. The browser route: a session cookie becomes a bearer token
# ===========================================================================
# Check 6 proves the admin route works for a caller holding a token. This one
# proves it works for a browser holding nothing but a cookie, which is the
# path a person actually takes.
#
# It is worth checking separately because the two go through different code.
# Check 6 reaches StoryContentManager straight from the ingress controller.
# This one goes through the BFF, which calls AccountManager to exchange the
# session for a token, strips every header the browser sent, and puts the
# token back as an Authorization header. Any of those three steps can be
# broken while check 6 stays green.
#
# Note on names: $Gateway below is the front door -- the ingress controller --
# and has meant that since this script was written. The BFF deployed on
# 5 December is a pod also called "gateway". Two different things, one word.
Write-Check '7. The browser route through the BFF'

# The BFF lets reads through on their own, but demands this header on writes.
# A cross-site form cannot set it: trying starts a CORS preflight that nothing
# answers. That, plus SameSite on the cookie, is the forgery defence.
$browserHeaders = $versionHeader + @{ 'X-Requested-With' = 'XMLHttpRequest' }

# The front door this time: ingress-nginx, then the BFF.
$adminViaGateway = "$Gateway/admin/scenes/1"

# -- what a headless client can prove -----------------------------------------
# Not the credential exchange itself. Three things stop a script from logging
# in over http, and all three are in the client, not in the cluster:
#
#   Keycloak sets AUTH_SESSION_ID, KC_AUTH_SESSION_HASH and KC_RESTART with
#   Secure and SameSite=None. A conforming client will not send a Secure cookie
#   over http, so the credential POST arrives without them and Keycloak answers
#   400. Browsers work because they treat localhost as a trustworthy origin and
#   exempt it; .NET and curl do not.
#
#   Running the Keycloak leg over https fixes that and breaks the next step:
#   .NET will not follow a redirect from https down to http, which is what the
#   callback to ACCOUNT_WEB_ORIGIN is.
#
#   Windows PowerShell 5.1 then fails the TLS handshake against the ingress
#   controller self-signed certificate.
#
# So this check asserts everything up to the password, which is enough to catch
# every configuration fault that has actually happened here, and tells you how
# to do the last step by hand. A check that fails on a working cluster is worse
# than one that admits its limits -- check 1 used to be exactly that.

$noSession = Get-StatusCode -Url $adminViaGateway -Headers $browserHeaders
if ($noSession -eq 401) {
    Write-Pass 'a browser with no session is refused at the BFF (401)'
    Write-Info 'A 401 also proves the BFF reached AccountManager and was told there is no'
    Write-Info 'session. When it cannot reach it at all the answer is 503, not 401.'
} elseif ($noSession -eq 503) {
    Write-Fail '503: the BFF could not reach AccountManager'
    Write-Info 'Most likely DNS. nginx does not use the search list in /etc/resolv.conf, so'
    Write-Info 'the upstreams in gateway-config must be fully qualified. setup.ps1 writes'
    Write-Info 'them that way; check what actually landed:'
    Write-Info '  kubectl -n choose-your-fate get cm gateway-config -o yaml'
    Write-Info '  kubectl -n choose-your-fate logs deploy/gateway --tail=30'
} else {
    Write-Fail "/admin answered $noSession with no session; expected 401"
}

# The session routes exist at all. 401 means routed and refused; 404 means the
# Ingress rule is missing, which is a different problem with the same symptom
# from a browser.
$meAnonymous = Get-StatusCode -Url "$Gateway/api/accounts/me" -Headers @{}
if ($meAnonymous -eq 401) {
    Write-Pass '/api/accounts/me is routed and refuses an anonymous caller (401)'
} else {
    Write-Fail "/api/accounts/me answered $meAnonymous; expected 401"
    if ($meAnonymous -eq 404) {
        Write-Info 'Nothing is routed there:'
        Write-Info '  kubectl -n choose-your-fate get ingress choose-your-fate-session'
    }
}

# The token-minting endpoint must NOT be reachable from outside. Publishing it
# would let anyone holding the shared gateway secret exchange a stolen cookie
# for a real access token.
#
# Two things keep it in: the Ingress routes no rule for that path, and the BFF
# returns 404 for it even if one were added. This assertion cannot tell which
# of the two answered -- both are 404 -- and does not need to. What it catches
# is someone later pointing a /api/accounts prefix at account-manager, which
# would publish it through either gap.
$gatewaySession = Get-StatusCode -Url "$Gateway/api/accounts/gateway-session" -Headers @{}
if ($gatewaySession -eq 404) {
    Write-Pass '/api/accounts/gateway-session is not reachable from outside (404)'
} else {
    Write-Fail "/api/accounts/gateway-session answered $gatewaySession; expected 404"
    Write-Info 'That endpoint hands an access token to anyone presenting the gateway'
    Write-Info 'secret. It has to stay inside the cluster.'
}

# -- the login, as far as a script can take it --------------------------------
# This is where ACCOUNT_WEB_ORIGIN mismatches show up, and that has been the
# most expensive misconfiguration in this cluster. Two assertions: the redirect
# AccountManager asks for, and whether Keycloak accepts it.
function Get-RedirectTarget {
    <#
        Reads a redirect without following it.

        Not Invoke-WebRequest -MaximumRedirection 0: in Windows PowerShell 5.1
        that throws an InvalidOperationException carrying no Response at all,
        so the Location is simply unreachable from the catch block. The failure
        looks identical to "the service did not redirect", which is the wrong
        diagnosis and cost a round of debugging here. HttpWebRequest with
        AllowAutoRedirect off behaves the way the name suggests.
    #>
    param([string]$Url)
    $request = [System.Net.HttpWebRequest]::Create($Url)
    $request.AllowAutoRedirect = $false
    $request.Timeout = 20000
    $request.UserAgent = 'choose-your-fate-verify'
    try {
        $response = $request.GetResponse()
        $result = @{ Code = [int]$response.StatusCode; Location = $response.Headers['Location'] }
        $response.Close()
        return $result
    } catch [System.Net.WebException] {
        if ($_.Exception.Response) {
            $response = $_.Exception.Response
            $result = @{ Code = [int]$response.StatusCode; Location = $response.Headers['Location'] }
            $response.Close()
            return $result
        }
        return @{ Code = 0; Location = $null }
    }
}

$authorizeUrl = (Get-RedirectTarget -Url "$Gateway/oauth2/authorization/keycloak").Location

if (-not $authorizeUrl) {
    Write-Fail 'GET /oauth2/authorization/keycloak did not redirect to Keycloak'
    Write-Info '  kubectl -n choose-your-fate logs deploy/account-manager --tail=30'
} else {
    $redirectUri = $null
    $m = [regex]::Match($authorizeUrl, 'redirect_uri=([^&]+)')
    if ($m.Success) { $redirectUri = [System.Net.WebUtility]::UrlDecode($m.Groups[1].Value) }

    # Read the origin from the Deployment rather than assuming the gateway's own
    # address. The browser is sent back to wherever the frontend is served, which
    # is app.localhost -- its own route group, on its own host. What has to hold
    # is that AccountManager and the realm agree -- the next check proves that.
    # Read it back as JSON rather than with a jsonpath filter: the ?(@.name==...)
    # syntax needs quoting that does not survive PowerShell, and it fails to the
    # empty string rather than to an error, which looked exactly like a real
    # mismatch here.
    $accountDeploy = kubectl -n $Namespace get deploy account-manager -o json 2>$null | ConvertFrom-Json
    $webOrigin = ($accountDeploy.spec.template.spec.containers[0].env |
        Where-Object { $_.name -eq 'ACCOUNT_WEB_ORIGIN' }).value
    if (-not $webOrigin) { $webOrigin = $Gateway }

    if ($redirectUri -eq "$webOrigin/login/oauth2/code/keycloak") {
        Write-Pass "AccountManager asks Keycloak to redirect to $redirectUri"
    } else {
        Write-Fail "AccountManager asks for redirect_uri $redirectUri"
        Write-Info "Expected $webOrigin/login/oauth2/code/keycloak. It is built from"
        Write-Info 'ACCOUNT_WEB_ORIGIN on the account-manager Deployment.'
    }

    # Does Keycloak accept it? An accepted request renders the login form; a
    # rejected one renders an error page and never shows a form. This is the
    # assertion that catches a realm imported with a different origin.
    $page = $null
    try { $page = Invoke-WebRequest -Uri $authorizeUrl -UseBasicParsing -TimeoutSec 20 -ErrorAction Stop } catch { }

    if ($page -and $page.Content -match 'login-actions/authenticate') {
        Write-Pass 'Keycloak accepts that redirect URI and serves the login form'
        Write-Info 'Everything up to the password is confirmed, and check 6 already proves'
        Write-Info 'the realm accepts both seeded users.'
    } elseif ($page -and $page.Content -match 'Invalid parameter') {
        Write-Fail 'Keycloak rejects the redirect URI (Invalid parameter: redirect_uri)'
        Write-Info 'The realm whitelisted a different address. It is built from'
        Write-Info 'ACCOUNT_WEB_ORIGIN on the keycloak Deployment, and a realm is imported'
        Write-Info 'only into an empty data directory -- changing that variable on a Keycloak'
        Write-Info 'that has already started does nothing. The README says how to reset it.'
    } else {
        Write-Fail 'Keycloak did not serve a login form at the authorization URL'
    }
}

Write-Info ''
# The block above sets this, but it only runs when the realm answered. Fall
# back rather than printing "open " with nothing after it.
if (-not $webOrigin) { $webOrigin = $Gateway }
Write-Info 'The last step needs a browser:'
Write-Info "  open $webOrigin"
Write-Info '  sign in as author / author-local-only'
Write-Info '  the chain ends on the account page, served by the frontend pod.'
Write-Info '  Signing in at the gateway directly still lands on a 404: that route'
Write-Info '  has no page behind it, which is not a failed login.'
Write-Info 'A first-time user needs an account profile before /admin works. Without one'
Write-Info 'the BFF answers 403, because AccountManager will not mint a token for a'
Write-Info 'session with no account behind it -- which looks exactly like a role failure'
Write-Info 'and is not. In that page console:'
Write-Info '  const c = await (await fetch("/api/accounts/csrf")).json();'
Write-Info '  await fetch("/api/accounts/me", {method:"PUT", credentials:"same-origin",'
Write-Info '    headers:{"Content-Type":"application/json", [c.headerName]:c.token,'
Write-Info '    "X-Requested-With":"XMLHttpRequest"}, body:JSON.stringify({displayName:"Author"})});'
Write-Info '  await (await fetch("/admin/scenes/1", {headers:{"X-API-VERSION":"1"}})).text()'

# ===========================================================================
# 8. Log collection
# ===========================================================================
Write-Check '8. Logs leave the cluster and land in Loki'

$loki = 'http://localhost:3100'

$alloyWanted = kubectl get daemonset alloy -n $Namespace -o jsonpath='{.status.desiredNumberScheduled}' 2>$null
$alloyReady  = kubectl get daemonset alloy -n $Namespace -o jsonpath='{.status.numberReady}' 2>$null

if (-not $alloyWanted) {
    Write-Fail 'there is no alloy DaemonSet'
    Write-Info 'kubectl apply -R -f kubernetes creates it from kubernetes/alloy/.'
} elseif ($alloyReady -ne $alloyWanted) {
    Write-Fail "alloy is ready on $alloyReady of $alloyWanted node(s)"
} else {
    Write-Pass "alloy runs on $alloyReady of $alloyWanted node(s)"
}

# Loki is in docker compose, outside the cluster, so it is legitimately absent.
# That is a skip and not a failure -- the cluster is fine either way.
$lokiReady = Invoke-Http "$loki/ready"
if (-not $lokiReady.Reached) {
    Write-Flag 'Loki is not answering on localhost:3100, so the rest of this check is skipped'
    Write-Info 'It runs in docker compose, not in the cluster:'
    Write-Info '  docker compose -f monitoring/monitoring-compose.yml up -d'
    Write-Info 'Alloy keeps tailing and retrying while it is down. Nothing in the cluster'
    Write-Info 'breaks, and no log lines are lost -- it resumes from where it stopped.'
} else {
    $endNs   = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() * 1000000000
    $startNs = ([DateTimeOffset]::UtcNow.ToUnixTimeSeconds() - 3600) * 1000000000
    $selector = [uri]::EscapeDataString('{namespace="choose-your-fate", source="kubernetes"}')

    $series = Invoke-Http "$loki/loki/api/v1/series?match[]=$selector&start=$startNs&end=$endNs"
    $apps = @()
    if ($series.Reached -and $series.StatusCode -eq 200) {
        $apps = ($series.Body | ConvertFrom-Json).data |
                ForEach-Object { $_.app } |
                Where-Object { $_ } |
                Sort-Object -Unique
    }

    if ($apps.Count -eq 0) {
        Write-Fail 'Loki has no streams from this cluster in the last hour'
        Write-Info 'Alloy is running but nothing arrived. Look at:'
        Write-Info "  kubectl logs -n $Namespace -l app.kubernetes.io/name=alloy --tail=50"
    } else {
        Write-Pass "$($apps.Count) workload(s) are shipping logs"
        Write-Info ($apps -join ', ')
    }

    # The lines have to be readable, not Docker's JSON envelope around them.
    # Getting this wrong is silent: Loki fills up, Grafana shows rows, and
    # every row is a blob with the real message buried inside it.
    $query = [uri]::EscapeDataString('{namespace="choose-your-fate", source="kubernetes"}')
    $range = Invoke-Http "$loki/loki/api/v1/query_range?query=$query&limit=1&start=$startNs&end=$endNs"
    if ($range.Reached -and $range.StatusCode -eq 200) {
        $result = ($range.Body | ConvertFrom-Json).data.result
        $line = if ($result -and $result[0].values) { $result[0].values[0][1] } else { $null }
        if (-not $line) {
            Write-Flag 'no log line to inspect in the last hour'
        } elseif ($line -match '^\s*\{"log":') {
            Write-Fail 'lines arrive as raw Docker JSON -- stage.docker is not unwrapping them'
            Write-Info "example: $($line.Substring(0, [Math]::Min(100, $line.Length)))"
        } else {
            Write-Pass 'lines arrive unwrapped, not as Docker JSON'
        }
    }
}

# ===========================================================================
# 9. Grafana
# ===========================================================================
Write-Check '9. Grafana has its datasources and dashboards'

$auth = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
              [Text.Encoding]::ASCII.GetBytes('admin:admin')) }

# Something answering is not the same as Grafana answering. Port 3000 is popular
# -- open-webui holds it on at least one machine in this group -- and the old
# version of this check read "it answered" as "Grafana is up", then threw a wall
# of ConvertFrom-Json errors when the body turned out to be a web page. Asking
# /api/health for Grafana's own fields tells the two apart.
$health = Invoke-Http "$Grafana/api/health"
$isGrafana = $false
if ($health.Reached) {
    try { $isGrafana = [bool]((ConvertFrom-Json $health.Body).database) } catch { $isGrafana = $false }
}
if ($health.Reached -and -not $isGrafana) {
    Write-Flag "Something is answering on $Grafana, but it is not Grafana, so this check is skipped"
    Write-Info 'Whatever holds that port, Grafana is published somewhere else. Tell this'
    Write-Info 'check where:'
    Write-Info '  .\kubernetes\scripts\verify.ps1 -Grafana http://localhost:3001'
} elseif (-not $health.Reached) {
    Write-Flag "Grafana is not answering on $Grafana, so this check is skipped"
    Write-Info 'It runs in docker compose, not in the cluster:'
    Write-Info '  docker compose -f monitoring/monitoring-compose.yml up -d'
    Write-Info 'If something else on this machine holds 3000, Grafana is published'
    Write-Info 'somewhere else and this check needs telling:'
    Write-Info '  .\kubernetes\scripts\verify.ps1 -Grafana http://localhost:3001'
} else {
    # A provisioning mistake does not make Grafana refuse a request -- it makes
    # it exit and restart, so the port stops answering entirely. Reaching this
    # line at all is most of the check.
    $expected = @{
        'prometheus' = 'the cluster Prometheus, through its NodePort'
        'loki'       = 'the log store'
    }
    foreach ($uid in $expected.Keys) {
        $ds = Invoke-Http -Uri "$Grafana/api/datasources/uid/$uid/health" -Headers $auth
        if ($ds.Reached -and $ds.StatusCode -eq 200 -and
            ($ds.Body | ConvertFrom-Json).status -eq 'OK') {
            Write-Pass "datasource '$uid' answers -- $($expected[$uid])"
        } elseif ($ds.StatusCode -eq 404) {
            Write-Fail "datasource '$uid' is not provisioned"
            Write-Info 'Check monitoring/grafana/datasources.yaml is mounted.'
        } else {
            Write-Fail "datasource '$uid' is provisioned but does not answer"
            if ($uid -eq 'prometheus') {
                Write-Info 'Grafana reaches it at host.docker.internal:30909. That needs'
                Write-Info 'kubernetes/prometheus/nodeport.yaml applied:'
                Write-Info "  kubectl -n $Namespace get svc prometheus-nodeport"
            }
        }
    }

    $wanted = @('cyf-gateway', 'cyf-messaging', 'cyf-logs', 'cyf-timing', 'cyf-scaling')
    $found  = @()
    $search = Invoke-Http -Uri "$Grafana/api/search?type=dash-db" -Headers $auth
    if ($search.Reached -and $search.StatusCode -eq 200) {
        $found = ($search.Body | ConvertFrom-Json) | ForEach-Object { $_.uid }
    }
    $missing = $wanted | Where-Object { $_ -notin $found }
    if ($missing.Count -eq 0) {
        Write-Pass "all $($wanted.Count) dashboards are provisioned"
        Write-Info ($wanted -join ', ')
    } else {
        Write-Fail "missing dashboard(s): $($missing -join ', ')"
        Write-Info 'They come from monitoring/grafana/dashboards/. Check that'
        Write-Info 'directory and dashboards.yaml are both mounted into Grafana.'
    }

    # The queue panels are the ones that silently show a flat zero if the
    # scrape path is wrong, because the aggregated endpoint answers happily
    # and just has no queue label.
    $podQuery = 'sum(kube_pod_status_phase{namespace="choose-your-fate", phase="Running"})'
    $pods = Invoke-Http "http://localhost:30909/api/v1/query?query=$([uri]::EscapeDataString($podQuery))"
    if ($pods.Reached -and $pods.StatusCode -eq 200) {
        $result = ($pods.Body | ConvertFrom-Json).data.result
        if ($result) {
            Write-Pass "kube-state-metrics reports $([int]$result[0].value[1]) running pod(s)"
        } else {
            Write-Fail 'no pod counts in Prometheus'
            Write-Info 'kube-state-metrics is what produces them. Kubernetes does not'
            Write-Info 'export pod or replica counts on its own:'
            Write-Info "  kubectl -n $Namespace get deploy kube-state-metrics"
        }
    }

    $promQuery = 'count(rabbitmq_queue_messages_ready)'
    $prom = Invoke-Http "http://localhost:30909/api/v1/query?query=$([uri]::EscapeDataString($promQuery))"
    if ($prom.Reached -and $prom.StatusCode -eq 200) {
        $result = ($prom.Body | ConvertFrom-Json).data.result
        if ($result -and [int]$result[0].value[1] -gt 1) {
            Write-Pass "Prometheus has per-queue depth for $($result[0].value[1]) queues"
        } else {
            Write-Fail 'Prometheus has no per-queue depth, only an aggregate'
            Write-Info 'The rabbitmq Service must be annotated with'
            Write-Info '  prometheus.io/path: /metrics/per-object'
            Write-Info 'The plain /metrics endpoint drops the queue label.'
        }
    }
}

# ===========================================================================
# 10. StoryPathManager
# ===========================================================================
# It joined the cluster on 7 December. Two things are worth asserting: that it
# is running at all, and that it refuses an anonymous caller -- because every
# query it serves is behind a credential, and a service that answered one
# without a token would be the interesting failure.
Write-Check '10. StoryPathManager answers, and RecapManager can reach it'

$storyPathReady = kubectl get deployment storypath-manager -n $Namespace -o jsonpath='{.status.readyReplicas}' 2>$null
if ($storyPathReady -and [int]$storyPathReady -ge 1) {
    Write-Pass "storypath-manager has $storyPathReady ready replica(s)"
} else {
    Write-Fail 'storypath-manager is not ready'
    Write-Info "  kubectl -n $Namespace describe deploy storypath-manager"
}

# Through the NodePort rather than the ClusterIP, so this runs from the machine
# without a port-forward. The service is ClusterIP for real callers.
$storyPath = Invoke-Http -Uri 'http://localhost:30091/graphql' -Method GET
if (-not $storyPath.Reached) {
    Write-Fail 'nothing answered on localhost:30091'
    Write-Info 'That is storypath-manager-nodeport, a debugging door. Deleting it breaks'
    Write-Info 'this check and nothing else.'
} elseif ($storyPath.StatusCode -eq 401) {
    Write-Pass 'an anonymous GraphQL request is refused with 401'
} else {
    Write-Fail "an anonymous GraphQL request got $($storyPath.StatusCode), expected 401"
    Write-Info 'SecurityConfig ends in anyRequest().authenticated(). Anything other than'
    Write-Info '401 means either the filter chain changed or STORYPATH_JWT_ISSUER is unset.'
}

# The query RecapManager calls, asked with the credential RecapManager sends.
#
# Until 7 December this could not work: getChoicesAfter wanted a pair of headers
# that RecapManager had decided never to send, and refused any request carrying
# Authorization. The fix dropped that scheme, so both queries now take a
# Keycloak token and read ownership from its issuer and subject.
#
# A 200 with a FORBIDDEN error in the body is the pass. The token is accepted
# and the caller is identified; the refusal is about owning character 1, which
# nobody does until a row is inserted by hand. A 401 would mean the credential
# itself was rejected, which is the regression worth catching.
$playerForStoryPath = Get-RealmToken -Username 'player' -Password 'player-local-only'
if (-not $playerForStoryPath) {
    Write-Flag 'no player token from the realm, so the credential check is skipped'
} else {
    $query = '{"query":"query($c:Int!,$a:Long!,$p:Int!,$s:Long!){getChoicesAfter(characterId:$c,afterSequence:$a,pageSize:$p,snapshotSequence:$s){characterId ownerSubject hasMore}}","variables":{"c":1,"a":"0","p":10,"s":"0"}}'
    try {
        $answer = Invoke-WebRequest -Uri 'http://localhost:30091/graphql' -Method POST `
            -Headers @{ Authorization = "Bearer $playerForStoryPath" } `
            -ContentType 'application/json' -Body $query -TimeoutSec 20 -UseBasicParsing -ErrorAction Stop
        $status = [int]$answer.StatusCode
        $body = $answer.Content
    } catch {
        $status = if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { 0 }
        $body = $_.Exception.Message
    }

    if ($status -eq 200) {
        Write-Pass 'getChoicesAfter accepts a Keycloak bearer token -- the recap path is wired'
        if ($body -match 'FORBIDDEN') {
            Write-Info 'It answered FORBIDDEN, which is correct: nobody owns character 1 yet.'
            Write-Info 'Ownership is a row a trusted operator inserts into character_owner;'
            Write-Info "the service's own README has the SQL."
        }
    } elseif ($status -eq 401) {
        Write-Fail 'getChoicesAfter refused a valid Keycloak token (401)'
        Write-Info 'This is the contract that was broken until 7 December. Check that'
        Write-Info 'KEYCLOAK_ISSUER_URI, KEYCLOAK_JWK_SET_URI and KEYCLOAK_AUDIENCE are set on'
        Write-Info 'storypath-manager, and that the running image is new enough to read them.'
    } else {
        Write-Fail "getChoicesAfter answered $status, expected 200"
    }
}

# ===========================================================================
Write-Host ''
Write-Host "$script:Passed passed, $script:Failed failed." -ForegroundColor White
if ($script:Failed -gt 0) { exit 1 }

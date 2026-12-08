<#
    Signs in as one of the seeded users and prints the session cookie.

    This exists for two reasons. The demo in the README needs a session
    without clicking through DevTools to copy one out, and an API client such
    as Postman cannot get one on its own -- its OAuth helper hands the client
    a token, not AccountManager's session.

    Why curl.exe rather than Invoke-WebRequest: the Keycloak leg has to run
    over https, because Keycloak marks AUTH_SESSION_ID, KC_AUTH_SESSION_HASH
    and KC_RESTART as Secure and a conforming client will not send a Secure
    cookie over http. Browsers exempt localhost; nothing else does. Windows
    PowerShell 5.1 then fails the TLS handshake against the ingress
    controller's self-signed certificate, and .NET additionally refuses to
    follow the redirect from https back down to http that the callback to
    ACCOUNT_WEB_ORIGIN is. curl.exe ships with Windows and does both.

    The credentials are the realm's seeded local-only ones. They are in
    microservices/auth/choose-your-fate-realm.json and are not secret.
#>
[CmdletBinding()]
param(
    [string]$Username = 'author',
    [string]$Password = 'author-local-only',
    [string]$Gateway  = 'http://localhost',
    # Prints the cookie only, nothing else, so it can be assigned:
    #   $c = .\get-session.ps1 -Quiet
    [switch]$Quiet
)

$ErrorActionPreference = 'Stop'
$secureGateway = $Gateway -replace '^http://', 'https://'

function Write-Step { param([string]$Text) if (-not $Quiet) { Write-Host "    $Text" } }

$curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
if (-not $curl) { throw 'curl.exe was not found. It ships with Windows 10 1803 and later.' }

$jar = Join-Path ([System.IO.Path]::GetTempPath()) ("cyf-session-" + [guid]::NewGuid().ToString('N') + ".txt")

try {
    # 1. Start the login. Not followed, so the Location can be read and the
    #    scheme swapped before Keycloak is asked for anything.
    $headers = & $curl -sk -c $jar -b $jar -D - -o NUL "$Gateway/oauth2/authorization/keycloak"
    $location = ($headers | Where-Object { $_ -match '^(?i)location:' } |
        Select-Object -First 1) -replace '^(?i)location:\s*', ''
    $location = $location.Trim()
    if (-not $location) { throw "no redirect from $Gateway/oauth2/authorization/keycloak -- is account-manager up?" }
    Write-Step "authorize -> $(($location -split '\?')[0])"

    # 2. Fetch the login page over https so the Secure cookies are stored.
    $page = (& $curl -sk -c $jar -b $jar ($location -replace '^http://', 'https://')) -join "`n"
    $match = [regex]::Match($page, 'action="([^"]*login-actions/authenticate[^"]*)"')
    if (-not $match.Success) {
        if ($page -match 'Invalid parameter') {
            throw 'Keycloak rejected the redirect URI. ACCOUNT_WEB_ORIGIN disagrees between the account-manager and keycloak Deployments, or the realm was imported with an older value.'
        }
        throw 'Keycloak did not serve a login form.'
    }
    $action = [System.Net.WebUtility]::HtmlDecode($match.Groups[1].Value) -replace '^http://', 'https://'
    Write-Step 'login form found'

    # 3. Post the credentials. Also not followed: the callback is http, and
    #    reading the Location keeps control of the downgrade.
    $headers = & $curl -sk -c $jar -b $jar -D - -o NUL -X POST $action `
        --data-urlencode "username=$Username" --data-urlencode "password=$Password"
    $callback = ($headers | Where-Object { $_ -match '^(?i)location:' } |
        Select-Object -First 1) -replace '^(?i)location:\s*', ''
    $callback = $callback.Trim()
    if (-not $callback -or $callback -notmatch 'code=') {
        throw "Keycloak did not issue an authorization code. Wrong password for '$Username'?"
    }
    Write-Step "callback -> $(($callback -split '\?')[0])"

    # 4. Follow the callback. AccountManager exchanges the code and sets the
    #    session cookie here. The chain then ends on a 404 at /player-profile,
    #    which is the missing frontend and not a failed login.
    & $curl -s -c $jar -b $jar -o NUL -L $callback | Out-Null

    $cookie = (Get-Content -LiteralPath $jar |
        Where-Object { $_ -match 'ACCOUNT_SESSION' } |
        Select-Object -First 1) -split "`t" | Select-Object -Last 1
    if (-not $cookie) { throw 'no ACCOUNT_SESSION cookie was set.' }

    if ($Quiet) {
        $cookie
    } else {
        Write-Step "signed in as $Username"
        Write-Host ''
        Write-Host "  ACCOUNT_SESSION=$cookie" -ForegroundColor Green
        Write-Host ''
        Write-Host '  Use it from any client, for example:' -ForegroundColor Cyan
        Write-Host "    curl.exe -H `"X-API-VERSION: 1`" -H `"Cookie: ACCOUNT_SESSION=$cookie`" $Gateway/admin/scenes/1"
        Write-Host ''
        Write-Host '  In Postman: Headers -> Cookie -> the value above. A first-time user also' -ForegroundColor Cyan
        Write-Host '  needs an account profile, or the BFF answers 403 rather than minting a' -ForegroundColor Cyan
        Write-Host '  token -- see the README.' -ForegroundColor Cyan
    }
} finally {
    Remove-Item -LiteralPath $jar -ErrorAction SilentlyContinue
}

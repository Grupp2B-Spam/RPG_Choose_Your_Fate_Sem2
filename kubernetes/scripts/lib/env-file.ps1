<#
    One place to read local settings from, shared by setup.ps1 and deploy.ps1.

    WHY THIS FILE EXISTS
    Both scripts need values that must not be committed, and both would
    otherwise grow their own copy of the same twelve-line parser pointed at a
    different set of paths. Two copies drift: one learns about .env, the other
    does not, and the difference only shows up when somebody puts a value in
    the file that happens to be read by the wrong script.

    WHERE IT LOOKS, NEAREST FIRST
        <tree>/.local/ghcr.env
        <main checkout>/.local/ghcr.env     when <tree> is a git worktree
        <tree>/.env
        <main checkout>/.env

    All four are read and merged, and the nearest definition of a key wins. So
    a GHCR token can live in .local/ while a deploy setting lives in .env, and
    neither has to move for the other to be found.

    Two of those paths exist because a git worktree does not share gitignored
    files with its checkout: without the fallback, every worktree needs its own
    copy of a token that expires. The main checkout is located with
    git rev-parse --git-common-dir, which points at the real .git from anywhere
    in the repository, unlike --git-dir.

    .env is read because the repository already has one that docker-compose.yml
    uses. It comes last: .env has a committed .env.example beside it, so it is
    the file whose shape the group shares, and a credential does not belong in
    a shape anybody publishes. .local/ has no committed counterpart and means
    this machine only.

    An environment variable always beats all of them. That is the caller's job,
    not this file's -- see how both scripts use it.
#>

function Get-RepoEnvironment {
    <#
        Returns @{ Values = @{ KEY = 'value' }; Sources = @{ KEY = 'path' } }.

        Sources is what lets a script say where a value came from. A setting
        read silently out of a file nobody remembers writing is worse than no
        setting at all, so both callers print it.

        Format: KEY=value, one per line. Blank lines and lines starting with #
        are skipped, as is any line without an "=". Surrounding whitespace and
        one layer of single or double quotes are stripped so a pasted value
        survives either style; nothing else is interpreted -- no escapes, no
        variable expansion.
    #>
    param([Parameter(Mandatory)][string]$RepoRoot)

    $roots = @($RepoRoot)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $commonGitDir = & git -C $RepoRoot rev-parse --git-common-dir 2>$null
        if ($LASTEXITCODE -eq 0 -and $commonGitDir) {
            $resolved = Resolve-Path -LiteralPath $commonGitDir.Trim() -ErrorAction SilentlyContinue
            if ($resolved) {
                $mainCheckout = Split-Path -Parent $resolved.Path
                if ($mainCheckout -and $mainCheckout -ne $RepoRoot) { $roots += $mainCheckout }
            }
        }
    } finally {
        $ErrorActionPreference = $previous
    }

    # Every .env in .local/, not one named file. The directory already means
    # "this machine only, never committed", so a second credential should not
    # have to be pasted into a file named after the first one. Sorted, so two
    # files defining the same key resolve the same way on every machine.
    $candidates = @()
    foreach ($root in $roots) {
        $localDir = Join-Path $root '.local'
        if (Test-Path -LiteralPath $localDir) {
            $candidates += (Get-ChildItem -LiteralPath $localDir -Filter '*.env' -File |
                Sort-Object Name | ForEach-Object { $_.FullName })
        }
    }
    foreach ($root in $roots) { $candidates += (Join-Path $root '.env') }

    $values = @{}
    $sources = @{}
    foreach ($file in $candidates) {
        if (-not (Test-Path -LiteralPath $file)) { continue }
        foreach ($line in (Get-Content -LiteralPath $file)) {
            $trimmed = $line.Trim()
            if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
            $split = $trimmed.IndexOf('=')
            if ($split -lt 1) { continue }
            $key = $trimmed.Substring(0, $split).Trim()
            # Nearest file wins, so a key already seen is not overwritten.
            if ($values.ContainsKey($key)) { continue }
            $values[$key] = $trimmed.Substring($split + 1).Trim().Trim('"').Trim("'")
            $sources[$key] = $file
        }
    }

    return @{ Values = $values; Sources = $sources }
}

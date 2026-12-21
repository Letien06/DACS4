param([Parameter(Mandatory=$true)][string]$Destination)
. "$PSScriptRoot/mysql-backup-common.ps1"
$dest = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination).TrimEnd('\')
Assert-NewFolder $dest
& "$PSScriptRoot/start-mysql.ps1"
$lock = [IO.File]::Open("$project/data/.server.lock",'OpenOrCreate','ReadWrite','None')
try {
    New-Item -Path $dest -ItemType Directory | Out-Null
    & "$mysqlBin/mysqldump.exe" "--defaults-file=$localDir/admin.local" --single-transaction --no-tablespaces --skip-lock-tables --skip-add-drop-table --skip-add-locks --skip-disable-keys --set-gtid-purged=OFF --hex-blob --default-character-set=utf8mb4 "--result-file=$dest/safechat.sql" safechat
    if ($LASTEXITCODE -ne 0) { throw 'MySQL backup failed.' }
    if (Test-Path -LiteralPath "$project/data/media") {
        Copy-Item -LiteralPath "$project/data/media" -Destination "$dest/media" -Recurse -Force
    } else { New-Item -ItemType Directory -Path "$dest/media" | Out-Null }
    Get-ArchiveHashes $dest | Set-Content -LiteralPath "$dest/checksums.sha256" -Encoding UTF8
    Write-Output "Backup verified files: $dest"
} finally { $lock.Dispose() }

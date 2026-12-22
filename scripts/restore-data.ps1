param([Parameter(Mandatory=$true)][string]$Backup,[Parameter(Mandatory=$true)][string]$NewDataRoot)
. "$PSScriptRoot/mysql-backup-common.ps1"
$source = (Resolve-Path -LiteralPath $Backup).Path.TrimEnd('\')
$dest = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($NewDataRoot).TrimEnd('\')
Assert-NewFolder $dest
if ($dest.StartsWith("$source\",[StringComparison]::OrdinalIgnoreCase)) { throw 'Use a separate restore directory.' }
if (Compare-Object @(Get-Content -LiteralPath "$source/checksums.sha256" -Encoding UTF8) @(Get-ArchiveHashes $source)) { throw 'Backup checksum mismatch.' }
& "$PSScriptRoot/start-mysql.ps1"
$token = [Guid]::NewGuid().ToString('N').Substring(0,16)
$schema = "safechat_restore_$token"
$user = "restore_$token"
$secret = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$defaults = "$localDir/$user.local"
function Invoke-RestoreAdmin([string]$Sql) {
    $Sql | & "$mysqlBin/mysql.exe" "--defaults-file=$localDir/admin.local" -B
    if ($LASTEXITCODE -ne 0) { throw 'MySQL restore setup or cleanup failed.' }
}
Invoke-RestoreAdmin "CREATE DATABASE $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin"
try {
    Invoke-RestoreAdmin "CREATE USER '$user'@'localhost' IDENTIFIED BY '$secret'; GRANT SELECT, INSERT, CREATE, INDEX, REFERENCES ON $schema.* TO '$user'@'localhost';"
    try {
        (Get-Content -LiteralPath "$localDir/client.local") -replace '^user=.*$',"user=$user" -replace '^password=.*$',"password=$secret" -replace '^database=.*$',"database=$schema" | Set-Content -LiteralPath $defaults -Encoding ASCII
        $proc = Start-Process -FilePath "$mysqlBin/mysql.exe" -ArgumentList @("--defaults-file=""$defaults""",'--binary-mode=1','--local-infile=0') -RedirectStandardInput "$source/safechat.sql" -Wait -WindowStyle Hidden -PassThru
        if ($proc.ExitCode -ne 0) { throw 'SQL import failed.' }
        $shape = & "$mysqlBin/mysql.exe" "--defaults-file=$defaults" -N -B -e "SELECT CONCAT(version, '/', (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE())) FROM schema_migrations"
        if ($LASTEXITCODE -ne 0 -or @($shape).Count -ne 1 -or $shape -notin @('1/21','2/18')) { throw 'Incomplete SafeChat schema.' }
    } finally {
        if (Test-Path -LiteralPath $defaults) { Remove-Item -LiteralPath $defaults }
        Invoke-RestoreAdmin "DROP USER '$user'@'localhost'"
    }
    New-Item -ItemType Directory -Path $dest | Out-Null
    Copy-Item -LiteralPath "$source/media" -Destination "$dest/media" -Recurse -Force
    Set-Content -LiteralPath "$dest/schema.txt" -Value $schema -Encoding ASCII
    Invoke-RestoreAdmin "GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, REFERENCES ON $schema.* TO 'safechat_user'@'localhost'"
    Write-Output "Restored to $schema and $dest. Live database unchanged."
} catch {
    Invoke-RestoreAdmin "DROP DATABASE $schema"
    throw
}

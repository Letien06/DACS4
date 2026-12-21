$ErrorActionPreference = 'Stop'
$project = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$localDir = Join-Path $project 'data/mysql-local'
$mysqlBin = $env:SAFECHAT_MYSQL_BIN
if (!$mysqlBin) {
    $mysqlBin = (Get-ChildItem "$env:ProgramFiles\MySQL\MySQL Server *\bin\mysqld.exe" | Sort-Object FullName -Descending | Select-Object -First 1).Directory.FullName
}
function Get-ArchiveHashes([string]$Root) {
    $files = @(Get-Item -LiteralPath "$Root/safechat.sql") + @(Get-ChildItem -LiteralPath "$Root/media" -Recurse -Force -File)
    foreach ($file in ($files | Sort-Object FullName)) {
        $relative = $file.FullName.Substring($Root.Length + 1).Replace('\','/')
        (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash + '  ' + $relative
    }
}
function Assert-NewFolder([string]$Folder) {
    if (Test-Path -LiteralPath $Folder) { throw 'Choose a new directory. Existing data will not be overwritten.' }
    if ($Folder.StartsWith("$project\data\",[StringComparison]::OrdinalIgnoreCase)) { throw 'Use a destination outside the live data directory.' }
}

param([switch]$Offline, [switch]$SmokeOnly)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Join-Path $PSScriptRoot '..')
& "$PSScriptRoot/start-mysql.ps1"
$mysqlBin = $env:SAFECHAT_MYSQL_BIN
if (!$mysqlBin) {
    $mysqlBin = (Get-ChildItem "$env:ProgramFiles\MySQL\MySQL Server *\bin\mysqld.exe" | Sort-Object FullName -Descending | Select-Object -First 1).Directory.FullName
}
$dir = (Resolve-Path -LiteralPath 'data/mysql-local').Path
function Invoke-TestAdmin([string]$Sql) {
    & "$mysqlBin/mysql.exe" "--defaults-file=$dir/admin.local" -e $Sql
    if ($LASTEXITCODE -ne 0) { throw 'MySQL test setup or cleanup failed.' }
}
function Invoke-MySqlFixture([scriptblock]$Test) {
    $schema = 'safechat_qa_' + [Guid]::NewGuid().ToString('N')
    $client = Join-Path $dir "$schema.local"
    Invoke-TestAdmin "CREATE DATABASE $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin"
    try {
        Invoke-TestAdmin "GRANT ALL ON $schema.* TO 'safechat_user'@'localhost'"
        (Get-Content -LiteralPath "$dir/client.local") -replace '^database=.*$',"database=$schema" | Set-Content -Encoding ASCII -LiteralPath $client
        $env:SAFECHAT_TEST_CLIENT = $client
        & $Test
        if ($LASTEXITCODE -ne 0) { throw "Test process failed ($LASTEXITCODE)." }
    } finally {
        Remove-Item Env:SAFECHAT_TEST_CLIENT -ErrorAction SilentlyContinue
        if (Test-Path -LiteralPath $client) { Remove-Item -LiteralPath $client }
        Invoke-TestAdmin "REVOKE ALL ON $schema.* FROM 'safechat_user'@'localhost'"
        Invoke-TestAdmin "DROP DATABASE $schema"
    }
}
if (!$SmokeOnly) {
    Invoke-MySqlFixture { & "$PSScriptRoot/build-all.ps1" -Offline:$Offline }
}
$cp = 'qa;server/target/server-1.0.0-SNAPSHOT-shaded.jar;client/target/client-1.0.0-SNAPSHOT-shaded.jar'
New-Item -ItemType Directory -Path qa -Force | Out-Null
javac --release 17 -encoding UTF-8 -cp $cp -d qa scripts/qa/SafeChatSmoke.java scripts/qa/ProductionAiSmoke.java
if ($LASTEXITCODE -ne 0) { throw 'Smoke test compilation failed' }
$originalKey = $env:OPENAI_API_KEY
try {
    Remove-Item Env:OPENAI_API_KEY -ErrorAction SilentlyContinue
    Invoke-MySqlFixture { java '-Dfile.encoding=UTF-8' -cp $cp ProductionAiSmoke . }
    Invoke-MySqlFixture { java '-Dfile.encoding=UTF-8' -cp $cp SafeChatSmoke . }
} finally {
    if ($originalKey) { $env:OPENAI_API_KEY = $originalKey }
}

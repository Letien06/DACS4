$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
& (Join-Path $PSScriptRoot 'start-mysql.ps1')

$jar = 'server/target/server-1.0.0-SNAPSHOT-shaded.jar'
if (-not (Test-Path -LiteralPath $jar)) {
    throw 'Chưa có server JAR. Hãy chạy scripts/build-all.ps1 trước.'
}

java '-Dfile.encoding=UTF-8' -jar $jar 'server/config/social.properties' @args
